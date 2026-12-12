package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable text storage for [RulesStore] (same contract as [PolicyStorage], different keys: the kid
 * keeps its v1 policy files untouched as the fallback). Either call may throw.
 */
public interface RulesStorage {
    public fun read(slot: PolicyStorage.Slot): String?
    public fun write(slot: PolicyStorage.Slot, text: String)
}

/** Result of [RulesStore.proposeV1] (an old parent's `set_policy`). [policy] = the v1 view afterwards. */
public data class V1Result(val status: Status, val policy: Policy) {
    public enum class Status {
        APPLIED, STALE, WRITE_FAILED,

        /** A `set_rules` was applied once: v1 edits are refused (§6.3) → `bad_request`. */
        REFUSED_V2,
    }
}

/** Result of [RulesStore.setRules]: [rules] = the rules in force afterwards, applied or not. */
public data class SetRulesResult(val applied: Boolean, val rules: Rules)

/**
 * Result of [RulesStore.act]. [status] null = the write failed (nothing changed; the session replies
 * `internal`). [answered] = the request id this op answered (the kid drops it from its outbox).
 */
public data class ActOutcome(val status: ActStatus?, val rules: Rules, val answered: String? = null, val yes: Boolean = false)

/**
 * The kid's Rules state machine (RULES-V2 §4.1, §6). Pure over [RulesStorage]; thread-safe.
 *
 * Stored form (one envelope per slot, written PRIMARY then LAST_GOOD, exactly like [PolicyStore]):
 * `{"rules": Rules, "v1": Policy?, "ops": [op ids], "answered": [request ids]}`.
 * - `v1` = the exact v1 policy an old parent last set, kept while NO `set_rules` was ever applied.
 *   While it is present, `state`/`set_policy` answer with it (rev/setBy/ts from the rules), so an
 *   old parent gets back byte-for-byte what it sent (the projection alone would drop a LIMITED
 *   allowlist and sort, which old parents read as a conflict). Null = v2 rules exist → the v1 view
 *   is [RulesMigration.project] and `set_policy` is refused.
 * - `ops` = the last [OP_MEMORY] applied `act` op ids (§4.8), `answered` = the last [OP_MEMORY]
 *   answered request ids; both written in the SAME write as the rules they changed.
 *
 * Failure rule (§5): PRIMARY → LAST_GOOD (PRIMARY repaired) → the in-memory copy → the stored v1
 * Policy migrated with the SAME rev ([LoadSource.NONE] when nothing was ever stored = first run,
 * [LoadSource.CORRUPT_NO_GOOD] when something was stored but nothing decodes). The first run is
 * not written until the first change.
 *
 * The rev counter is shared with v1: every applied change sets `rev = old + 1` (a v1 `set_policy`
 * uses its own proposed rev, which must be greater, as in v1). After every applied write the v1
 * view is mirrored into [policies] (best effort), so the v1 fallback never has a lower rev and a
 * guard still reading [PolicyStore] keeps enforcing the normal day.
 *
 * Validation happens BEFORE any write: constructors (caps, ids, packages) and the device's
 * always-allowed set; a rules text bigger than [MAX_RULES_BYTES] is refused so replies always fit
 * one frame. Invalid input throws [WireFormatException] and stores nothing.
 */
public class RulesStore(private val storage: RulesStorage, private val policies: PolicyStore) {
    private data class Held(val rules: Rules, val v1: Policy?, val ops: List<String>, val answered: List<String>)

    private val lock = Any()
    private var held: Held? = null
    private var source: LoadSource = LoadSource.NONE

    /** (Re)loads per the failure rule and returns the rules in force. */
    public fun load(): Rules = synchronized(lock) { loadHeld().rules }

    /** The rules in force (loads on first use). Not pruned: callers prune for display. */
    public fun current(): Rules = synchronized(lock) { h().rules }

    /** Where [current] came from. */
    public fun source(): LoadSource = synchronized(lock) { h(); source }

    /** True once a `set_rules` was applied (v1 edits are refused from then on). */
    public fun v2Set(): Boolean = synchronized(lock) { h().v1 == null }

    /** What `state` / `set_policy` report to an old parent (§6.3). */
    public fun v1View(): Policy = synchronized(lock) { view(h()) }

    /** Request ids already answered (the session hides them from `requests` until the kid drops them). */
    public fun answered(): Set<String> = synchronized(lock) { h().answered.toSet() }

    /** An old parent's `set_policy` (§6.3): v1 rev rule, the preset replaces `base` and `contacts`. */
    public fun proposeV1(proposed: Policy, setBy: String, now: Long, alwaysAllowed: Set<String>): V1Result = synchronized(lock) {
        val h = h()
        if (h.v1 == null) return V1Result(V1Result.Status.REFUSED_V2, view(h))
        if (proposed.rev <= h.rules.rev) return V1Result(V1Result.Status.STALE, view(h))
        val stamped = proposed.copy(setBy = setBy, ts = now)
        val next = RulesMigration.applyV1(h.rules, stamped).let { r ->
            r.copy(base = r.base.copy(apps = r.base.apps.filter { it.pkg !in alwaysAllowed }))
        }
        val n = Held(next, stamped, h.ops, h.answered)
        if (!commit(n)) return V1Result(V1Result.Status.WRITE_FAILED, view(h))
        V1Result(V1Result.Status.APPLIED, view(n))
    }

    /**
     * `set_rules` (§6.2): applied only if [baseRev] equals the current baseRev; replaces the passive
     * part, keeps `once`/`resets`, `rev = baseRev = old rev + 1`, stamps [setBy]/[t], prunes ended
     * one-time changes. A write failure is `applied = false` with the old rules.
     */
    public fun setRules(baseRev: Long, passive: PassiveRules, setBy: String, t: Long, alwaysAllowed: Set<String>): SetRulesResult = synchronized(lock) {
        val h = h()
        if (baseRev != h.rules.baseRev) return SetRulesResult(false, h.rules)
        val rev = h.rules.rev + 1
        val next = passive.applyTo(h.rules).copy(rev = rev, baseRev = rev, setBy = setBy, ts = t).pruned(t)
        next.requireNoAlwaysAllowed(alwaysAllowed)
        checkSize(next)
        if (!commit(h.copy(rules = next, v1 = null))) return SetRulesResult(false, h.rules)
        SetRulesResult(true, next)
    }

    /**
     * One `act` op (§6.2) at trusted time [t]. [waiting] = the ids of the child's requests that are
     * waiting right now (kid outbox). Throws [WireFormatException] (nothing stored) when the op is
     * invalid here: a one-time change naming an always-allowed package, reset of an app without a
     * timer, a once id already in use by an answer, too many one-time changes.
     */
    public fun act(op: ActOp, setBy: String, t: Long, alwaysAllowed: Set<String>, waiting: Set<String>): ActOutcome = synchronized(lock) {
        val h = h()
        if (op.id in h.ops) return ActOutcome(ActStatus.DUP, h.rules)
        val live = h.rules.pruned(t)

        fun arrive(o: Once): Once? {
            if (o.change.apps.any { it.pkg in alwaysAllowed }) throw WireFormatException("once names an always-allowed package")
            return o.copy(setBy = setBy).arrive(t)
        }

        fun commitWith(next: Rules, answered: List<String> = h.answered, req: String? = null, yes: Boolean = false): ActOutcome {
            val stamped = next.copy(rev = h.rules.rev + 1, setBy = setBy, ts = t)
            checkSize(stamped)
            val n = h.copy(rules = stamped, ops = (h.ops + op.id).takeLast(OP_MEMORY), answered = answered)
            return if (commit(n)) ActOutcome(ActStatus.APPLIED, stamped, req, yes) else ActOutcome(null, h.rules)
        }

        when (op) {
            is ActOp.AddOnce -> {
                if (live.once.any { it.id == op.once.id }) return ActOutcome(ActStatus.DUP, h.rules)
                val o = arrive(op.once) ?: return ActOutcome(ActStatus.EXPIRED, h.rules)
                commitWith(live.copy(once = live.once + o))
            }
            is ActOp.EndOnce -> {
                if (live.once.none { it.id == op.onceId }) return ActOutcome(ActStatus.GONE, h.rules)
                commitWith(live.copy(once = live.once.filterNot { it.id == op.onceId }))
            }
            is ActOp.ResetTimer -> {
                if (live.base.card(op.pkg)?.minutes == null) throw WireFormatException("reset_timer: that app has no timer")
                val keep = live.resets.filter { it.pkg != op.pkg && live.base.card(it.pkg)?.minutes != null }
                commitWith(live.copy(resets = keep + TimerReset(op.pkg, t)))
            }
            is ActOp.Answer -> {
                if (op.request !in waiting || op.request in h.answered) return ActOutcome(ActStatus.GONE, h.rules)
                val add = op.once?.let { o ->
                    if (live.once.any { it.id == o.id }) throw WireFormatException("answer: once id already in use")
                    arrive(o) ?: return ActOutcome(ActStatus.EXPIRED, h.rules)
                }
                commitWith(live.copy(once = live.once + listOfNotNull(add)), (h.answered + op.request).takeLast(OP_MEMORY), op.request, op.yes)
            }
        }
    }

    // ---- internals ----

    private fun h(): Held = held ?: loadHeld()

    private fun view(h: Held): Policy =
        h.v1?.copy(rev = h.rules.rev, setBy = h.rules.setBy, ts = h.rules.ts) ?: RulesMigration.project(h.rules)

    private fun checkSize(r: Rules) {
        if (r.toJson().toString().toByteArray(Charsets.UTF_8).size > MAX_RULES_BYTES)
            throw WireFormatException("rules larger than $MAX_RULES_BYTES bytes")
    }

    private fun commit(n: Held): Boolean {
        val text = encode(n)
        try {
            storage.write(PolicyStorage.Slot.PRIMARY, text)
        } catch (e: Exception) {
            return false
        }
        runCatching { storage.write(PolicyStorage.Slot.LAST_GOOD, text) }
        held = n; source = LoadSource.PRIMARY
        runCatching { // best effort: keep the v1 fallback (and any v1 guard) current, never with a lower rev
            val v = view(n)
            if (v.rev > policies.current().rev) policies.propose(v, v.setBy, v.ts)
        }
        return true
    }

    private fun loadHeld(): Held {
        val p = read(PolicyStorage.Slot.PRIMARY)
        decode(p)?.let { held = it; source = LoadSource.PRIMARY; return it }
        val g = read(PolicyStorage.Slot.LAST_GOOD)
        decode(g)?.let { good ->
            runCatching { storage.write(PolicyStorage.Slot.PRIMARY, encode(good)) }
            held = good; source = LoadSource.LAST_GOOD; return good
        }
        held?.let { return it }
        val v1 = runCatching { policies.current() }.getOrDefault(Policy.UNPAIRED)
        val first = Held(RulesMigration.migrate(v1), v1, emptyList(), emptyList())
        source = if (p == Raw.Absent && g == Raw.Absent) LoadSource.NONE else LoadSource.CORRUPT_NO_GOOD
        held = first
        return first
    }

    private sealed interface Raw {
        object Absent : Raw
        object Unreadable : Raw
        class Text(val text: String) : Raw
    }

    private fun read(slot: PolicyStorage.Slot): Raw = try {
        storage.read(slot)?.let { Raw.Text(it) } ?: Raw.Absent
    } catch (e: Exception) {
        Raw.Unreadable
    }

    private fun decode(raw: Raw): Held? = if (raw !is Raw.Text) null else try {
        val r = StrictObj(StrictObj.parseObject(raw.text, "stored rules"), "stored rules")
        r.onlyKeys(setOf("rules", "ops", "answered"), setOf("v1"))
        fun ids(k: String) = r.array(k, OP_MEMORY).let { a -> (0 until a.length()).map { (a.opt(it) as? String) ?: r.fail("$k entries must be strings") } }
        Held(
            Rules.fromJson(r.obj("rules")),
            if (r.has("v1")) Policy.fromJson(r.obj("v1")) else null,
            ids("ops"), ids("answered"),
        )
    } catch (e: Exception) {
        null
    }

    private fun encode(h: Held): String {
        val o = JSONObject().put("rules", h.rules.toJson())
            .put("ops", JSONArray(h.ops)).put("answered", JSONArray(h.answered))
        h.v1?.let { o.put("v1", it.toJson()) }
        return o.toString()
    }

    public companion object {
        /** §4.8: the last 256 applied op ids (and answered request ids) are remembered. */
        public const val OP_MEMORY: Int = 256

        /** Rules text cap: a `rules_state` reply (rules + ≤3 requests) must fit one 1 MiB frame. */
        public const val MAX_RULES_BYTES: Int = Frames.MAX_FRAME_BYTES - 16 * 1024
    }
}
