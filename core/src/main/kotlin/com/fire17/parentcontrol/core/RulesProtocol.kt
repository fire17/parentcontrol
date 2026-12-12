package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONObject

/*
 * Protocol v2 (notes/RULES-V2.md §6.2): `rules_state`, `set_rules`, `act`. Kept apart from the v1
 * [Cmd] / [Request] types on purpose: v1 is frozen (§6.1) and its enums and decoders do not change.
 * A kid without a [RulesStore] answers every v2 cmd with `bad_request` (the version probe, §6.3).
 */

/** The v2 commands. All are parent → kid and carry the parent's wall clock `now` (a time anchor, §7). */
public enum class RulesCmd(public val wire: String) {
    RULES_STATE("rules_state"),
    SET_RULES("set_rules"),
    ACT("act");

    public companion object {
        public fun fromWire(s: String): RulesCmd? = entries.firstOrNull { it.wire == s }
    }
}

/** What an `act` reports (§6.2 `st`). */
public enum class ActStatus {
    /** Stored and in force. */
    APPLIED,

    /** This op id (or this one-time change id) was already applied: nothing changed. */
    DUP,

    /** The one-time change had already ended when it reached the phone: nothing stored. */
    EXPIRED,

    /** The request was already answered or expired, or the one-time change to end is gone. */
    GONE;

    public companion object {
        public fun fromWire(s: String): ActStatus? = entries.firstOrNull { it.name == s }
    }
}

/**
 * The PASSIVE part of [Rules] that `set_rules` replaces (§6.2): `tz, enforce, contacts, base,
 * weekly, look, msg`. Never `once` or `resets`, so a schedule edit cannot erase a one-time change.
 * Valid by construction: it is checked by building a [Rules] from it.
 */
public data class PassiveRules(
    val tz: String = RulesLimits.DEFAULT_TZ,
    val enforce: Enforce = Enforce.LAUNCHER,
    val contacts: List<Contact> = emptyList(),
    val base: Base,
    val weekly: List<Weekly> = emptyList(),
    val look: Look = Look(),
    val msg: String? = null,
) {
    init {
        applyTo(Rules(rev = 0, baseRev = 0, setBy = "", ts = 0, base = base)) // throws WireFormatException
    }

    /** [r] with its passive part replaced (rev / stamps / once / resets untouched). */
    public fun applyTo(r: Rules): Rules =
        r.copy(tz = tz, enforce = enforce, contacts = contacts, base = base, weekly = weekly, look = look, msg = msg)

    public fun toJson(): JSONObject {
        val full = applyTo(Rules(rev = 0, baseRev = 0, setBy = "", ts = 0, base = base)).toJson()
        val o = JSONObject()
        for (k in REQUIRED + OPTIONAL) if (full.has(k)) o.put(k, full.get(k))
        return o
    }

    public companion object {
        public val REQUIRED: Set<String> = setOf("tz", "enforce", "contacts", "base", "weekly", "look")
        public val OPTIONAL: Set<String> = setOf("msg")

        public fun of(r: Rules): PassiveRules = PassiveRules(r.tz, r.enforce, r.contacts, r.base, r.weekly, r.look, r.msg)

        /** Strict: exactly the passive fields (no rev, once, resets, …); each decoded by the Rules codecs. */
        public fun fromJson(o: JSONObject): PassiveRules {
            StrictObj(o, "set_rules.rules").onlyKeys(REQUIRED, OPTIONAL)
            val full = JSONObject().put("rev", 0).put("baseRev", 0).put("setBy", "").put("ts", 0)
                .put("once", JSONArray()).put("resets", JSONArray())
            for (k in o.keys()) full.put(k, o.get(k))
            return of(Rules.fromJson(full))
        }
    }
}

/**
 * One ACTIVE edit (§6.2 `act`). [id] is the op id (`[a-z0-9]{1,16}`, parent-made, wire `opId`):
 * the kid remembers the last [RulesStore.OP_MEMORY] applied op ids, so a retried op applies once.
 * Wire: `{"op": "add_once", "opId", "once"}` · `{"op": "end_once", "opId", "id"}` (the once id) ·
 * `{"op": "reset_timer", "opId", "pkg"}` · `{"op": "answer", "opId", "request", "yes", "once"?}`.
 */
public sealed class ActOp {
    public abstract val id: String

    /** Add a one-time change. Its `setBy` is ignored (the kid stamps it); `createdAt` is clamped on arrival. */
    public data class AddOnce(override val id: String, val once: Once) : ActOp() {
        init { checkId(id) }
    }

    /** End (remove) the one-time change [onceId] now. */
    public data class EndOnce(override val id: String, val onceId: String) : ActOp() {
        init {
            checkId(id)
            if (!RuleIds.isWindowId(onceId)) throw WireFormatException("end_once: onceId invalid")
        }
    }

    /** Reset [pkg]'s timer now (its card must have a timer). */
    public data class ResetTimer(override val id: String, val pkg: String) : ActOp() {
        init {
            checkId(id)
            if (!Packages.isValid(pkg)) throw WireFormatException("reset_timer: pkg invalid")
        }
    }

    /**
     * Answer the child's request [request]: removes it and, when [yes] and [once] is given, adds
     * [once] in the same durable write. A "no" never carries a once.
     */
    public data class Answer(override val id: String, val request: String, val yes: Boolean, val once: Once? = null) : ActOp() {
        init {
            checkId(id)
            if (!RuleIds.isRequestId(request)) throw WireFormatException("answer: request id invalid")
            if (!yes && once != null) throw WireFormatException("answer: a no carries no once")
        }
    }

    public val wire: String
        get() = when (this) {
            is AddOnce -> "add_once"
            is EndOnce -> "end_once"
            is ResetTimer -> "reset_timer"
            is Answer -> "answer"
        }

    public fun toJson(): JSONObject {
        val o = JSONObject().put("op", wire).put("opId", id)
        when (this) {
            is AddOnce -> o.put("once", once.toJson())
            is EndOnce -> o.put("id", onceId)
            is ResetTimer -> o.put("pkg", pkg)
            is Answer -> { o.put("request", request).put("yes", yes); once?.let { o.put("once", it.toJson()) } }
        }
        return o
    }

    public companion object {
        private fun checkId(id: String) {
            if (!RuleIds.isWindowId(id)) throw WireFormatException("act: op id invalid")
        }

        public fun fromJson(o: JSONObject): ActOp {
            val r = StrictObj(o, "act.op")
            return when (r.string("op", 16)) {
                "add_once" -> { r.onlyKeys(setOf("op", "opId", "once")); AddOnce(r.string("opId", RulesLimits.MAX_ID_LEN), Once.fromJson(r.obj("once"))) }
                "end_once" -> { r.onlyKeys(setOf("op", "opId", "id")); EndOnce(r.string("opId", RulesLimits.MAX_ID_LEN), r.string("id", RulesLimits.MAX_ID_LEN)) }
                "reset_timer" -> { r.onlyKeys(setOf("op", "opId", "pkg")); ResetTimer(r.string("opId", RulesLimits.MAX_ID_LEN), r.string("pkg", Limits.MAX_PKG_LEN)) }
                "answer" -> {
                    r.onlyKeys(setOf("op", "opId", "request", "yes"), setOf("once"))
                    Answer(
                        r.string("opId", RulesLimits.MAX_ID_LEN), r.string("request", 16), r.bool("yes"),
                        if (r.has("once")) Once.fromJson(r.obj("once")) else null,
                    )
                }
                else -> r.fail("unknown op")
            }
        }
    }
}

/** A v2 parent → kid request. Strict decode, like [Request]. [now] = the parent's wall clock (ms). */
public sealed class RulesRequest {
    public abstract val cmd: RulesCmd
    public abstract val now: Long

    /** `{cmd, now}`: read the rules (+ waiting requests, timeOk). Also the version probe. */
    public data class RulesState(override val now: Long) : RulesRequest() {
        override val cmd: RulesCmd get() = RulesCmd.RULES_STATE
        init { checkNow(now) }
    }

    /** `{cmd, now, baseRev, rules}`: replace the passive part iff [baseRev] equals the kid's baseRev. */
    public data class SetRules(override val now: Long, val baseRev: Long, val rules: PassiveRules) : RulesRequest() {
        override val cmd: RulesCmd get() = RulesCmd.SET_RULES
        init {
            checkNow(now)
            if (baseRev < 0) throw WireFormatException("set_rules: baseRev must be >= 0")
        }
    }

    /** `{cmd, now, op}`: one idempotent active edit. */
    public data class Act(override val now: Long, val op: ActOp) : RulesRequest() {
        override val cmd: RulesCmd get() = RulesCmd.ACT
        init { checkNow(now) }
    }

    public fun toJson(): JSONObject {
        val o = JSONObject().put("cmd", cmd.wire).put("now", now)
        when (this) {
            is RulesState -> Unit
            is SetRules -> o.put("baseRev", baseRev).put("rules", rules.toJson())
            is Act -> o.put("op", op.toJson())
        }
        return o
    }

    public companion object {
        private fun checkNow(now: Long) {
            if (now < 0) throw WireFormatException("now must be >= 0")
        }

        public fun fromJson(o: JSONObject): RulesRequest {
            val r = StrictObj(o, "request")
            val cmd = RulesCmd.fromWire(r.string("cmd", 32)) ?: r.fail("unknown cmd")
            return when (cmd) {
                RulesCmd.RULES_STATE -> { r.onlyKeys(setOf("cmd", "now")); RulesState(r.long("now")) }
                RulesCmd.SET_RULES -> {
                    r.onlyKeys(setOf("cmd", "now", "baseRev", "rules"))
                    SetRules(r.long("now"), r.long("baseRev"), PassiveRules.fromJson(r.obj("rules")))
                }
                RulesCmd.ACT -> { r.onlyKeys(setOf("cmd", "now", "op")); Act(r.long("now"), ActOp.fromJson(r.obj("op"))) }
            }
        }
    }
}
