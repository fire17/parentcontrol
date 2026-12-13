package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.ActStatus
import com.fire17.parentcontrol.core.ChildRequest
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.ErrorCode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.KidOptsPatch
import com.fire17.parentcontrol.core.OptsRequest
import com.fire17.parentcontrol.core.KidPrefsPatch
import com.fire17.parentcontrol.core.PrefsRequest
import com.fire17.parentcontrol.core.SwitcherMode
import com.fire17.parentcontrol.core.PairingPayload
import com.fire17.parentcontrol.core.PinHash
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.Request
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesMigration
import com.fire17.parentcontrol.core.RulesRequest
import com.fire17.parentcontrol.parent.net.DialTarget
import com.fire17.parentcontrol.parent.net.KidLink
import com.fire17.parentcontrol.parent.net.Transport
import com.fire17.parentcontrol.parent.net.TransportException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Result of one network action, in terms the UI can put into plain words. */
enum class NetResult {
    OK,

    /** This phone has no network. */
    OFFLINE,

    /** This phone has a network but the app could not start its connection (never shown as "no internet"). */
    START_FAILED,

    /** The kid phone did not answer (off, no network, app stopped). */
    UNREACHABLE,

    /** Something answered that is not the paired kid phone. Nothing was sent to it. */
    WRONG_PHONE,

    /** The conversation broke or the answer was not understood. */
    BROKEN,

    /** The kid phone no longer accepts this phone. */
    NOT_PAIRED,

    /** The kid phone refused the request as invalid. */
    REJECTED,

    /** The kid phone failed internally. */
    KID_ERROR,

    /** Another parent changed the rules first. */
    CONFLICT,

    /** The kid phone does not have it (e.g. an icon). */
    NOT_FOUND,

    /** A "right now" change reached the child's phone only after it would have ended: nothing changed. */
    EXPIRED,

    /** Already answered / already ended (by the other parent, or it ran out). Nothing changed. */
    GONE,

    /** No such child on this phone. */
    NO_CHILD,
}

sealed interface PairResult {
    data class Paired(val childId: String, val alreadyPaired: Boolean) : PairResult
    data class Failed(val why: PairFailure) : PairResult
}

enum class PairFailure {
    NO_PARENT_NAME, TEXT_EMPTY, NOT_A_PAIRING_TEXT, OTHER_VERSION, INVALID_TEXT,

    /** The kid refused the code: wrong, already used, or replaced after too many tries. */
    CODE_REJECTED,
    OFFLINE, START_FAILED, UNREACHABLE, WRONG_PHONE, BROKEN,
}

sealed interface AppsResult {
    data class Ok(val apps: List<AppInfo>) : AppsResult
    data class Failed(val result: NetResult) : AppsResult
}

sealed interface AddParentResult {
    /** SECRET: [pairingText] contains the kid's endpoint id; [toString] hides it. */
    class Code(val pairingText: String, val code: String) : AddParentResult {
        override fun toString(): String = "AddParentResult.Code(<hidden>)"
    }

    data class Failed(val result: NetResult) : AddParentResult
}

/** Icons (PNG bytes) in memory only, never on disk (brief). LRU, bounded. */
class IconCache(private val max: Int = 400) {
    private val map = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > max
    }

    fun get(childId: String, pkg: String): ByteArray? = synchronized(map) { map["$childId/$pkg"] }
    fun put(childId: String, pkg: String, png: ByteArray) { synchronized(map) { map["$childId/$pkg"] = png } }
    fun clear(childId: String) { synchronized(map) { map.keys.removeAll { it.startsWith("$childId/") } } }
}

/**
 * Everything the parent app does, without Android: pairing, reading the kid's state, the
 * pending-change queue with rev handling and backoff, the PARTIAL/LIMITED editors' sends, PIN,
 * second parent. One network conversation at a time ([net]); vault changes are saved at once.
 *
 * Honesty rule: a change is shown as applied only when the kid's own reply contains it
 * ([Reconcile.result]); until then it is [Child.pending].
 */
class ParentController(
    private val store: VaultStore,
    private val transport: Transport,
    private val clock: () -> Long = System::currentTimeMillis,
    private val backoff: Backoff = Backoff(),
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val callTimeoutMs: Long = 15_000,
    /** Op ids for "right now" actions (`[a-z0-9]{1,16}`); one per user action, kept for every retry. */
    private val newOpId: () -> String = OpIds::random,
) {
    private val lock = Any()
    private val net = Mutex()
    private val _vault: MutableStateFlow<Vault>
    private val _storageProblem = MutableStateFlow(false)

    val vault: StateFlow<Vault>
    /** True while the last SAVE failed (state is kept in memory and saved again by [retrySave]). */
    val storageProblem: StateFlow<Boolean> get() = _storageProblem
    val icons = IconCache()

    /** The child's waiting requests from the last `rules_state` (Requests.kt). Memory only, never saved. */
    val inbox = RequestInbox()

    private val _unreadableAtStart = MutableStateFlow(false)

    /**
     * The saved data existed but could not be read (Keystore key lost, file damaged). While true,
     * NOTHING is saved: the old file holds this phone's key and every child, and writing an empty
     * vault over it would destroy them for good. The UI shows one screen with two choices:
     * [retryLoad] (read again) or [startOver] (after the parent confirms: old file moved aside).
     */
    val unreadableAtStart: StateFlow<Boolean> get() = _unreadableAtStart

    init {
        val loaded = store.load()
        _vault = MutableStateFlow(loaded.vault)
        vault = _vault
        _unreadableAtStart.value = loaded.corrupt
    }

    /** Reads the saved data again. True if it is readable now. */
    fun retryLoad(): Boolean = synchronized(lock) {
        val loaded = store.load()
        if (loaded.corrupt) return false
        _vault.value = loaded.vault
        _unreadableAtStart.value = false
        true
    }

    /**
     * The parent confirmed: move the unreadable file aside (vault.bin.bad, kept) and start empty.
     * False (and nothing changes) if the file could not be moved.
     */
    fun startOver(): Boolean = synchronized(lock) {
        if (!store.quarantine()) return false
        _vault.value = Vault.EMPTY
        _unreadableAtStart.value = false
        _storageProblem.value = !store.save(Vault.EMPTY)
        true
    }

    /**
     * A failed SAVE (not a failed load): the state is kept in memory and saved again here. The app
     * calls this on resume and from the retry loop. True when everything is on disk.
     */
    fun retrySave(): Boolean = synchronized(lock) {
        if (_unreadableAtStart.value) return false
        if (!_storageProblem.value) return true
        val ok = store.save(_vault.value)
        _storageProblem.value = !ok
        ok
    }

    // ---------------------------------------------------------------- local state

    fun setParentName(name: String): Boolean {
        val n = name.trim()
        if (!ParentName.isValid(n)) return false
        mutate { it.copy(parentName = n) }
        return true
    }

    /** This phone's iroh secret key: loaded, or created once with [generate] and saved. */
    fun secretKey(generate: () -> ByteArray): ByteArray {
        synchronized(lock) {
            // While the saved data is unreadable the real key may still be in it: never mint and
            // use a throwaway key (the transport reports OFFLINE; the UI is on the unreadable screen).
            check(!_unreadableAtStart.value) { "saved data unreadable" }
            val saved = _vault.value.secretKeyB64
            if (saved != null) return java.util.Base64.getDecoder().decode(saved)
            val k = generate()
            mutate { it.copy(secretKeyB64 = java.util.Base64.getEncoder().encodeToString(k)) }
            return k
        }
    }

    /** Forgets a child on THIS phone only (the kid phone still accepts this phone until reset). */
    fun removeChild(id: String) {
        mutate { it.remove(id) }
        icons.clear(id)
        inbox.clear(id)
    }

    /** Hides the notice. Dismissing the "settings were reset" notice also forgets the re-apply offer. */
    fun dismissNotice(id: String) = updateChild(id) {
        it.copy(notice = null, lostPolicy = if (it.notice in RESET_NOTICES) null else it.lostPolicy)
    }

    /** Renames a child on THIS phone only (never sent to the kid). False if the name is not usable. */
    fun renameChild(id: String, name: String): Boolean {
        val n = name.trim()
        if (!ParentName.isValid(n)) return false
        updateChild(id) { it.copy(name = n) }
        return true
    }

    /**
     * The kid lost its settings: re-applies the rules it had before, as a normal change
     * (rev = the kid's current rev + 1, via [Reconcile.plan]). Only on the parent's tap.
     */
    suspend fun reapplyLost(id: String): NetResult {
        val lost = _vault.value.child(id)?.lostPolicy ?: return NetResult.NO_CHILD
        updateChild(id) { it.copy(lostPolicy = null) }
        return applyChange(id, lost)
    }

    fun forgetDiscarded(id: String) = updateChild(id) { it.copy(discarded = null, notice = null) }

    /** Earliest time a pending change (v1, or v2 rules / "right now") is due for a retry, or null if nothing is waiting. */
    fun nextRetryAt(): Long? =
        _vault.value.children.flatMap { c -> listOfNotNull(c.pending?.takeUnless { it.blocked }?.nextAttemptAt, c.v2.nextRetryAt()) }.minOrNull()

    fun hasRetryablePending(): Boolean = _vault.value.children.any { it.waitsForRetry() }

    private fun Child.waitsForRetry(): Boolean = pending?.blocked == false || v2.hasRetryable()

    // ---------------------------------------------------------------- pairing

    suspend fun pair(text: String): PairResult = withContext(io) {
        net.withLock { pairLocked(text) }
    }

    private suspend fun pairLocked(text: String): PairResult {
        val name = _vault.value.parentName ?: return PairResult.Failed(PairFailure.NO_PARENT_NAME)
        val payload = when (val r = PairingInput.parse(text)) {
            is PairingInput.Result.Ok -> r.payload
            is PairingInput.Result.Error -> return PairResult.Failed(
                when (r.reason) {
                    PairingInput.Reason.EMPTY -> PairFailure.TEXT_EMPTY
                    PairingInput.Reason.NOT_A_PAIRING_TEXT -> PairFailure.NOT_A_PAIRING_TEXT
                    PairingInput.Reason.OTHER_VERSION -> PairFailure.OTHER_VERSION
                    PairingInput.Reason.INVALID -> PairFailure.INVALID_TEXT
                },
            )
        }
        ensureMyId()?.let { } ?: return PairResult.Failed(myIdFailure ?: PairFailure.OFFLINE)
        val target = DialTarget(payload.nodeId, payload.addr)
        val request = try { Request.Pair(payload.code, name) } catch (e: IllegalArgumentException) {
            return PairResult.Failed(PairFailure.NO_PARENT_NAME)
        }
        val first: Pair<Reply, Reply?> = try {
            withLink(target) { link ->
                val r = link.call(request, callTimeoutMs)
                val st = if (r is Reply.Paired) runCatching { link.call(Request.State, callTimeoutMs) }.getOrNull() else null
                r to st
            }
        } catch (e: TransportException) {
            return PairResult.Failed(pairFailure(e.kind))
        }
        val existing = _vault.value.children.firstOrNull { it.nodeId.equals(payload.nodeId, ignoreCase = true) }
        return when (val r = first.first) {
            is Reply.Paired -> PairResult.Paired(savePaired(existing, payload, r.deviceName, first.second as? Reply.State), alreadyPaired = false)
            is Reply.Error -> if (r.error == ErrorCode.AUTH) {
                // DESIGN/KidSession: a parent whose pair reply was lost gets AUTH on a re-send (the
                // code is burned). If `state` works, this phone is already paired.
                val st = try { withLink(target) { it.call(Request.State, callTimeoutMs) } } catch (e: TransportException) { null }
                // No deviceName in this path: keep the known name, else "" (the UI shows a default label).
                if (st is Reply.State) PairResult.Paired(savePaired(existing, payload, existing?.name.orEmpty(), st), alreadyPaired = true)
                else PairResult.Failed(PairFailure.CODE_REJECTED)
            } else PairResult.Failed(PairFailure.BROKEN)
            else -> PairResult.Failed(PairFailure.BROKEN)
        }
    }

    private fun savePaired(existing: Child?, payload: PairingPayload, deviceName: String, st: Reply.State?): String {
        val id = existing?.id ?: newId()
        val c = Child(
            id = id,
            name = existing?.name?.takeIf { it.isNotBlank() } ?: deviceName,
            nodeId = payload.nodeId,
            addr = st?.addr ?: payload.addr,
            known = st?.let { KnownState(it.policy, it.tier, it.health, it.appVersion) } ?: existing?.known,
            pending = existing?.pending?.copy(blocked = false, nextAttemptAt = clock()),
            notice = null,
            discarded = existing?.discarded,
            v2 = existing?.v2?.let { v ->
                v.copy(
                    pending = v.pending?.copy(blocked = false, nextAttemptAt = clock()),
                    acts = v.acts.map { it.copy(blocked = false, nextAttemptAt = clock()) },
                )
            } ?: ChildV2(),
        )
        mutate { it.upsert(c) }
        return id
    }

    /** Why the last [ensureMyId] failed (OFFLINE only when the phone had no network). */
    private var myIdFailure: PairFailure? = null

    private suspend fun ensureMyId(): String? {
        _vault.value.myNodeId?.let { return it }
        val id = try { transport.localId() } catch (e: TransportException) { myIdFailure = pairFailure(e.kind); return null }
        mutate { it.copy(myNodeId = id) }
        return id
    }

    // ---------------------------------------------------------------- state + pending changes

    /** Reads the kid's state; pushes a pending change if one is waiting. */
    suspend fun refresh(id: String): NetResult = withContext(io) { net.withLock { sync(id) } }

    /**
     * Queues [draft] as the child's pending change (replacing an older one) and tries to send it
     * now. The kid's reply decides what is shown; if it cannot be reached the change stays pending
     * and is retried with backoff.
     */
    suspend fun applyChange(id: String, draft: PolicyDraft): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        try { draft.toPolicy(1) } catch (e: IllegalArgumentException) { return NetResult.REJECTED }
        // A v2 child: the three modes are presets that write the normal day (RULES-V2 §4.9), sent with set_rules.
        if (c.v2.isV2) {
            val from = c.v2.editFrom()
            val passive = try { RulesPresets.apply(c.v2.editBase()!!, draft) } catch (e: IllegalArgumentException) { return NetResult.REJECTED }
            return applyRules(id, passive, from)
        }
        val known = c.known?.policy
        if (c.pending == null && known != null && draft.sameAs(known)) return NetResult.OK
        updateChild(id) {
            it.copy(pending = Reconcile.newPending(draft, it.known?.policy?.rev ?: 0, clock()), notice = null, discarded = null)
        }
        return withContext(io) { net.withLock { sync(id) } }
    }

    /** Redo a change that lost to another parent (or was rejected), on top of the kid's current rules. */
    suspend fun redoDiscarded(id: String): NetResult {
        val d = _vault.value.child(id)?.discarded ?: return NetResult.NO_CHILD
        return applyChange(id, d)
    }

    /** Drops this phone's pending change (the parent changed their mind). */
    fun cancelPending(id: String) = updateChild(id) { it.copy(pending = null) }

    /** The network came back: makes every waiting change due now (keeps its attempt count). */
    suspend fun retryNow(): Int {
        val now = clock()
        mutate { v ->
            v.copy(children = v.children.map { c ->
                val p = c.pending
                val c1 = if (p != null && !p.blocked && p.nextAttemptAt > now) c.copy(pending = p.copy(nextAttemptAt = now)) else c
                val w = c1.v2
                c1.copy(v2 = w.copy(
                    pending = w.pending?.let { if (!it.blocked && it.nextAttemptAt > now) it.copy(nextAttemptAt = now) else it },
                    acts = w.acts.map { if (!it.blocked && it.nextAttemptAt > now) it.copy(nextAttemptAt = now) else it },
                ))
            })
        }
        return retryDue()
    }

    /** Background retry: syncs every child whose pending change is due. Returns how many still wait. */
    suspend fun retryDue(): Int = withContext(io) {
        val now = clock()
        for (c in _vault.value.children) {
            val v1Due = c.pending?.let { !it.blocked && it.nextAttemptAt <= now } == true
            val v2Due = c.v2.nextRetryAt()?.let { it <= now } == true
            if (!v1Due && !v2Due) continue
            net.withLock { sync(c.id) }
        }
        _vault.value.children.count { it.waitsForRetry() }
    }

    private suspend fun sync(id: String): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        val myId = _vault.value.myNodeId ?: ensureMyId()
        return try {
            withLink(c.target()) { link ->
                when (val st = link.call(Request.State, callTimeoutMs)) {
                    is Reply.State -> {
                        onState(id, st)
                        // The v2 probe comes first: it decides whether a pending mode change goes as v1 or v2.
                        val probed = probe(id, link, st.appVersion)
                        if (probed != NetResult.OK) {
                            // Nothing was sent: everything waiting is tried again later (never a busy loop).
                            val p = _vault.value.child(id)?.pending
                            if (p != null && !p.blocked) resolve(id, p) { it.copy(pending = Reconcile.reschedule(p, clock(), backoff)) }
                            rescheduleV2(id)
                            return@withLink probed
                        }
                        val p = _vault.value.child(id)?.pending
                        val v1 = if (p != null && !p.blocked) push(id, link, p, st.policy, myId) else NetResult.OK
                        val v2 = pushV2(id, link)
                        probeOpts(id, link, st.appVersion)
                        if (v1 != NetResult.OK) v1 else v2
                    }
                    is Reply.Error -> if (st.error == ErrorCode.AUTH) onErrorReply(id, st.error, null) else errorResult(id, st.error)
                    else -> NetResult.BROKEN
                }
            }
        } catch (e: TransportException) {
            val p = _vault.value.child(id)?.pending
            if (p != null && !p.blocked) resolve(id, p) { it.copy(pending = Reconcile.reschedule(p, clock(), backoff)) }
            rescheduleV2(id)
            netResultOf(e.kind)
        }
    }

    // ---------------------------------------------------------------- rules v2 (RULES-V2 §6)

    /**
     * The version probe (`rules_state`, with this phone's clock as `now`). `ok` with v >= 2 → v2: keep the
     * rules, baseRev and timeOk. `bad_request` → the kid speaks v1 only: remembered with its app version (a
     * new version is probed again) and NEVER routed through [Reconcile.onError], which would drop a v1 change.
     */
    private suspend fun probe(id: String, link: KidLink, appVersion: String): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        if (c.v2.support == RulesSupport.V1_ONLY && c.v2.v1OnlyVersion == appVersion) return NetResult.OK
        return when (val r = link.call(RulesRequest.RulesState(clock()), callTimeoutMs)) {
            is Reply.RulesState -> {
                updateV2(id) { it.copy(support = RulesSupport.V2, v1OnlyVersion = null, known = RulesKnown(r.rules, r.timeOk)) }
                inbox.put(id, r.requests)
                updateChild(id) { ch -> convertLegacyPending(ch) }
                NetResult.OK
            }
            is Reply.Error -> when (r.error) {
                ErrorCode.BAD_REQUEST -> {
                    inbox.clear(id)
                    updateV2(id) { v ->
                        // A v2 change can never reach a v1-only phone (it was downgraded): say so, keep nothing hidden.
                        val dropped = v.pending != null || v.acts.isNotEmpty()
                        v.copy(support = RulesSupport.V1_ONLY, v1OnlyVersion = appVersion, known = null, pending = null, acts = emptyList(),
                            notice = if (dropped) RulesNotice.REJECTED else v.notice)
                    }
                    NetResult.OK
                }
                ErrorCode.AUTH -> onErrorReply(id, r.error, null).also { blockV2(id) }
                ErrorCode.NOT_FOUND, ErrorCode.INTERNAL -> NetResult.KID_ERROR
            }
            else -> NetResult.BROKEN
        }
    }

    /** A v1 mode change still waiting from before the kid was known to speak v2: sent as the same preset, with set_rules. */
    private fun convertLegacyPending(c: Child): Child {
        val p = c.pending ?: return c
        val base = c.v2.editBase() ?: return c
        if (p.blocked || c.v2.pending != null) return c
        // Same rev rule as v1 first: another parent's newer change wins and this one is offered for a redo.
        when (c.known?.policy?.let { Reconcile.plan(p, it, _vault.value.myNodeId) }) {
            Reconcile.Plan.AlreadyApplied -> return c.copy(pending = null)
            is Reconcile.Plan.Conflict -> return c.copy(pending = null, discarded = p.draft, notice = Notice.CONFLICT)
            else -> Unit
        }
        val passive = try { RulesPresets.apply(base, p.draft) } catch (e: IllegalArgumentException) { return c }
        val known = c.v2.known ?: return c
        return c.copy(pending = null, v2 = c.v2.copy(pending = PendingRules(passive, known.rules.baseRev, p.createdAt, p.attempts, clock(), base = PassiveRules.of(known.rules))))
    }

    private suspend fun pushV2(id: String, link: KidLink): NetResult {
        val v = _vault.value.child(id)?.v2 ?: return NetResult.NO_CHILD
        if (!v.isV2) return NetResult.OK
        var result = NetResult.OK
        v.pending?.takeUnless { it.blocked }?.let { result = pushRules(id, link, it) }
        if (result == NetResult.NOT_PAIRED) return result
        for (a in _vault.value.child(id)?.v2?.acts.orEmpty()) {
            if (a.blocked) continue
            val r = pushAct(id, link, a)
            if (opResults.size > 256) opResults.clear()
            opResults[a.opId] = r
            if (result == NetResult.OK) result = r
            if (r == NetResult.NOT_PAIRED) break
        }
        return result
    }

    private suspend fun pushRules(id: String, link: KidLink, p: PendingRules): NetResult {
        val kid = _vault.value.child(id)?.v2?.known?.rules ?: return NetResult.OK
        return when (val plan = RulesReconcile.plan(p, kid, _vault.value.myNodeId)) {
            RulesReconcile.Plan.AlreadyApplied -> { doneRules(id, p); NetResult.OK }
            is RulesReconcile.Plan.Conflict -> { conflictRules(id, p); NetResult.CONFLICT }
            is RulesReconcile.Plan.Send -> when (val r = link.call(RulesRequest.SetRules(clock(), plan.baseRev, p.draft), callTimeoutMs)) {
                is Reply.RulesResult -> {
                    setKnownRules(id, r.rules)
                    when {
                        r.applied -> { doneRules(id, p); NetResult.OK }
                        // Not applied and the normal day moved: another parent got there first.
                        r.rules.baseRev != plan.baseRev -> { conflictRules(id, p); NetResult.CONFLICT }
                        // Not applied, same baseRev: the kid could not save. Retried.
                        else -> {
                            resolveRules(id, p) { v -> v.copy(pending = RulesReconcile.reschedule(p, clock(), backoff), notice = RulesNotice.KID_COULD_NOT_SAVE) }
                            NetResult.KID_ERROR
                        }
                    }
                }
                is Reply.Error -> when (r.error) {
                    ErrorCode.AUTH -> onErrorReply(id, r.error, null).also { blockV2(id) }
                    ErrorCode.BAD_REQUEST -> {
                        resolveRules(id, p) { v -> v.copy(pending = null, discarded = p.draft, discardedFrom = p.base, notice = RulesNotice.REJECTED) }
                        NetResult.REJECTED
                    }
                    ErrorCode.NOT_FOUND, ErrorCode.INTERNAL -> {
                        resolveRules(id, p) { v -> v.copy(pending = RulesReconcile.reschedule(p, clock(), backoff)) }
                        NetResult.KID_ERROR
                    }
                }
                else -> { resolveRules(id, p) { v -> v.copy(pending = RulesReconcile.reschedule(p, clock(), backoff)) }; NetResult.BROKEN }
            }
        }
    }

    private suspend fun pushAct(id: String, link: KidLink, a: PendingAct): NetResult =
        when (val r = link.call(RulesRequest.Act(clock(), a.op), callTimeoutMs)) {
            is Reply.ActResult -> {
                // The reply's rules are authoritative, incl. every rules.once[].until.
                setKnownRules(id, r.rules)
                (a.op as? ActOp.Answer)?.let { inbox.drop(id, it.request) } // handled either way: off the list until the next pull
                when (r.st) {
                    ActStatus.APPLIED, ActStatus.DUP -> { removeAct(id, a) { it }; NetResult.OK }
                    ActStatus.EXPIRED -> { removeAct(id, a) { it.copy(expired = a, notice = RulesNotice.EXPIRED) }; NetResult.EXPIRED }
                    ActStatus.GONE -> { removeAct(id, a) { it.copy(notice = RulesNotice.GONE) }; NetResult.GONE }
                }
            }
            is Reply.Error -> when (r.error) {
                ErrorCode.AUTH -> onErrorReply(id, r.error, null).also { blockV2(id) }
                ErrorCode.BAD_REQUEST -> { removeAct(id, a) { it.copy(notice = RulesNotice.REJECTED) }; NetResult.REJECTED }
                ErrorCode.NOT_FOUND, ErrorCode.INTERNAL -> { rescheduleAct(id, a); NetResult.KID_ERROR }
            }
            else -> { rescheduleAct(id, a); NetResult.BROKEN }
        }

    private fun rescheduleAct(id: String, a: PendingAct) =
        updateV2(id) { v -> v.copy(acts = v.acts.map { if (it.opId == a.opId) RulesReconcile.reschedule(it, clock(), backoff) else it }) }

    private val opResults = java.util.concurrent.ConcurrentHashMap<String, NetResult>()

    /**
     * A passive edit of the normal day (apps and time, a mode preset): queued as the child's one pending
     * rules edit (a newer one replaces it), then sent with `set_rules`.
     * [from] = what the edit was BUILT from (a screen takes [ChildV2.editFrom] when it opens and passes it
     * here with Save). The edit is stamped with THAT rev, so when another parent changed the normal day
     * meanwhile the kid's compare-and-set refuses it and the conflict flow runs: nothing of the other
     * parent's is overwritten by a copy that never saw it. Null = built right now from [ChildV2.editBase].
     * REJECTED if the child's phone is not known to speak v2 or the rules are invalid.
     */
    suspend fun applyRules(id: String, draft: PassiveRules, from: EditFrom? = null): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        val known = c.v2.known?.takeIf { c.v2.isV2 } ?: return NetResult.REJECTED
        if (c.v2.pending == null && PassiveRules.of(known.rules) == draft) return NetResult.OK
        val f = from ?: c.v2.editFrom() ?: return NetResult.REJECTED
        updateV2(id) {
            it.copy(pending = PendingRules(draft, f.baseRev, clock(), nextAttemptAt = clock(), base = f.rules), notice = null, discarded = null, discardedFrom = null)
        }
        return withContext(io) { net.withLock { sync(id) } }
    }

    /**
     * "Apply my change on top of what is in force": this phone's edit lost to another parent (or was
     * refused). Sent again as the rules in force now with ONLY this phone's change on top ([RulesMerge]),
     * never as this phone's old copy, so the other parent's lock, timer, schedule or message stays.
     * REJECTED (nothing sent, the notice stays) when what the edit was built from is not known or the two
     * do not fit into valid rules.
     */
    suspend fun redoRules(id: String): NetResult {
        val v = _vault.value.child(id)?.v2 ?: return NetResult.NO_CHILD
        val mine = v.discarded ?: return NetResult.NO_CHILD
        val from = v.discardedFrom ?: return NetResult.REJECTED
        val known = v.known?.rules ?: return NetResult.REJECTED
        val theirs = PassiveRules.of(known)
        val merged = RulesMerge.onTop(from, mine, theirs) ?: return NetResult.REJECTED
        if (merged == theirs) { updateV2(id) { it.copy(notice = null, discarded = null, discardedFrom = null) }; return NetResult.OK }
        return applyRules(id, merged, EditFrom(known.baseRev, theirs))
    }

    /** This phone's clock (the same one sent as `now`); the UI uses it to hide one-time changes that ended. */
    fun now(): Long = clock()

    fun cancelRulesPending(id: String) = updateV2(id) { it.copy(pending = null) }

    fun dismissRulesNotice(id: String) = updateV2(id) { it.copy(notice = null, discarded = null, discardedFrom = null, expired = null) }

    /**
     * One "right now" action = ONE `act` with ONE new op id. The op (with its id) is saved before it is
     * sent and reused on every retry: a retry after a lost reply comes back DUP, which is success.
     */
    suspend fun act(id: String, action: NowAction): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        if (!c.v2.isV2) return NetResult.REJECTED
        val opId = newOpId()
        val op = try { NowOps.op(action, opId, clock()) } catch (e: IllegalArgumentException) { return NetResult.REJECTED }
        return enqueue(id, PendingAct(op, clock(), NowOps.forMin(action), nextAttemptAt = clock()))
    }

    /**
     * A "right now" action that starts now or later (LaterEdit.kt): ONE `act add_once` with ONE new op id,
     * queued and retried exactly like [act]. REJECTED (nothing sent) when the form is refused: a start in
     * the past, an end not after the start, a length over the limit, MAX_ONCE reached, no app.
     */
    suspend fun actLater(id: String, form: LaterForm, name: String): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        val known = c.v2.known?.takeIf { c.v2.isV2 } ?: return NetResult.REJECTED
        val op = try { LaterEdit.op(form, known.rules, c.v2, clock(), newOpId(), name) } catch (e: IllegalArgumentException) { null }
            ?: return NetResult.REJECTED
        return enqueue(id, PendingAct(op, clock(), LaterEdit.forMin(form), nextAttemptAt = clock()))
    }

    /**
     * Answers the child's request [r] (`act answer`, Requests.kt): yes = open its app for [minutes] from
     * arrival, under [name]; no = just remove it. Queued and retried like any "right now" action (same op
     * id on every retry, so it applies once). GONE = already answered (the other parent) or expired.
     */
    suspend fun answer(id: String, r: ChildRequest, yes: Boolean, minutes: Int, name: String): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        if (!c.v2.isV2) return NetResult.REJECTED
        if (RequestOps.isAnswering(c.v2, r.id)) return NetResult.OK
        val opId = newOpId()
        val op = try { RequestOps.answer(opId, r, yes, minutes, name, clock()) } catch (e: IllegalArgumentException) { return NetResult.REJECTED }
        return enqueue(id, PendingAct(op, clock(), if (yes) minutes else null, nextAttemptAt = clock()))
    }

    /**
     * Pull for requests (§6.4): a normal refresh of every v2 child whose rules allow asking (the app opening,
     * or the optional background check). Nothing new is sent; changes already waiting are retried as on any
     * refresh. Returns each such child's waiting requests. Children that do not allow asking are not dialed.
     */
    suspend fun checkRequests(): Map<String, List<ChildRequest>> {
        val ids = _vault.value.children.filter { it.v2.isV2 && it.v2.known?.rules?.look?.childMayAsk == true }.map { it.id }
        for (id in ids) runCatching { refresh(id) }
        return ids.associateWith { inbox.of(it) }
    }

    /** "Did not reach the phone in time, send again?": the same change, a NEW op id, a fresh end. */
    suspend fun sendExpiredAgain(id: String): NetResult {
        val e = _vault.value.child(id)?.v2?.expired ?: return NetResult.NO_CHILD
        val opId = newOpId()
        val op = try { NowOps.again(e, opId, clock()) } catch (x: IllegalArgumentException) { null }
        updateV2(id) { it.copy(expired = null, notice = null) }
        op ?: return NetResult.REJECTED
        return enqueue(id, PendingAct(op, clock(), e.forMin, nextAttemptAt = clock()))
    }

    private suspend fun enqueue(id: String, a: PendingAct): NetResult {
        updateV2(id) { it.copy(acts = it.acts + a, notice = null, expired = null) }
        val r = withContext(io) { net.withLock { sync(id) } }
        return opResults.remove(a.opId) ?: r.takeUnless { it == NetResult.OK } ?: NetResult.REJECTED
    }

    /** Drops a "right now" action that has not reached the phone yet (the parent changed their mind). */
    fun cancelAct(id: String, opId: String) = updateV2(id) { v -> v.copy(acts = v.acts.filterNot { it.opId == opId }) }

    /**
     * The rules in the kid's reply become the known ones. The v1 view (home card, quick buttons) follows
     * with the kid's own projection of the normal day (RULES-V2 §6.3); the next `state` confirms it.
     */
    private fun setKnownRules(id: String, rules: Rules) = updateChild(id) { c ->
        val k = c.known
        c.copy(
            v2 = c.v2.copy(known = RulesKnown(rules, c.v2.known?.timeOk ?: false)),
            known = if (k != null && rules.rev > k.policy.rev) k.copy(policy = RulesMigration.project(rules)) else k,
        )
    }

    private fun doneRules(id: String, p: PendingRules) =
        resolveRules(id, p) { v -> v.copy(pending = null, notice = v.notice.takeUnless { it == RulesNotice.KID_COULD_NOT_SAVE }) }

    private fun conflictRules(id: String, p: PendingRules) =
        resolveRules(id, p) { v -> v.copy(pending = null, discarded = p.draft, discardedFrom = p.base, notice = RulesNotice.CONFLICT) }

    /** Applies [f] only if the pending rules edit is still [p] (a newer edit is never clobbered). */
    private fun resolveRules(id: String, p: PendingRules, f: (ChildV2) -> ChildV2) =
        updateV2(id) { v -> if (v.pending == p) f(v) else v }

    private fun removeAct(id: String, a: PendingAct, f: (ChildV2) -> ChildV2) =
        updateV2(id) { v -> if (v.acts.any { it.opId == a.opId }) f(v.copy(acts = v.acts.filterNot { it.opId == a.opId })) else v }

    private fun blockV2(id: String) = updateV2(id) { v ->
        v.copy(pending = v.pending?.copy(blocked = true), acts = v.acts.map { it.copy(blocked = true) })
    }

    private fun rescheduleV2(id: String) = updateV2(id) { v ->
        v.copy(
            pending = v.pending?.let { if (it.blocked) it else RulesReconcile.reschedule(it, clock(), backoff) },
            acts = v.acts.map { if (it.blocked) it else RulesReconcile.reschedule(it, clock(), backoff) },
        )
    }

    private fun updateV2(id: String, f: (ChildV2) -> ChildV2) = updateChild(id) { it.copy(v2 = f(it.v2)) }

    private fun onState(id: String, st: Reply.State) =
        updateChild(id) { c -> Reconcile.applyState(c, st, _vault.value.myNodeId) }

    private suspend fun push(id: String, link: KidLink, p: PendingChange, kid: Policy, myId: String?): NetResult =
        when (val plan = Reconcile.plan(p, kid, myId)) {
            Reconcile.Plan.AlreadyApplied -> { done(id, p); NetResult.OK }
            is Reconcile.Plan.Conflict -> { conflict(id, p); NetResult.CONFLICT }
            is Reconcile.Plan.Send -> when (val r = link.call(Request.SetPolicy(plan.policy), callTimeoutMs)) {
                is Reply.PolicyResult -> {
                    updateChild(id) { c -> c.copy(known = c.known?.copy(policy = r.policy)) }
                    when (Reconcile.result(plan.policy, p.draft, r.policy)) {
                        Reconcile.Result.APPLIED -> { done(id, p); NetResult.OK }
                        Reconcile.Result.CONFLICT -> { conflict(id, p); NetResult.CONFLICT }
                        Reconcile.Result.NOT_SAVED -> {
                            resolve(id, p) { it.copy(pending = Reconcile.reschedule(p, clock(), backoff), notice = Notice.KID_COULD_NOT_SAVE) }
                            NetResult.KID_ERROR
                        }
                    }
                }
                is Reply.Error -> onErrorReply(id, r.error, p)
                else -> NetResult.BROKEN
            }
        }

    /** The kid confirmed the change: clear it and any "could not save" notice about it. */
    private fun done(id: String, p: PendingChange) =
        resolve(id, p) { it.copy(pending = null, notice = it.notice.takeUnless { n -> n == Notice.KID_COULD_NOT_SAVE }) }

    private fun conflict(id: String, p: PendingChange) =
        resolve(id, p) { it.copy(pending = null, discarded = p.draft, notice = Notice.CONFLICT) }

    private fun onErrorReply(id: String, code: ErrorCode, p: PendingChange?): NetResult {
        val pending = p ?: _vault.value.child(id)?.pending
        return when (Reconcile.onError(code)) {
            Reconcile.ErrorEffect.STOP_NOT_PAIRED -> {
                updateChild(id) { c -> c.copy(pending = c.pending?.copy(blocked = true), notice = Notice.NOT_PAIRED_ANYMORE) }
                blockV2(id)
                NetResult.NOT_PAIRED
            }
            Reconcile.ErrorEffect.DROP_REJECTED -> {
                if (pending != null) resolve(id, pending) { it.copy(pending = null, discarded = pending.draft, notice = Notice.REJECTED) }
                NetResult.REJECTED
            }
            Reconcile.ErrorEffect.RETRY_LATER -> {
                if (pending != null) resolve(id, pending) { it.copy(pending = Reconcile.reschedule(pending, clock(), backoff)) }
                NetResult.KID_ERROR
            }
        }
    }

    /** Applies [f] only if the child's pending change is still [p] (a newer edit is never clobbered). */
    private fun resolve(id: String, p: PendingChange, f: (Child) -> Child) =
        updateChild(id) { c -> if (c.pending == p) f(c) else c }

    // ---------------------------------------------------------------- the switches on the child's phone (KidOpts.kt)

    /** `opts_state`, after the v2 probe and the pushes. Never changes the sync's result; a failure keeps what we had. */
    private suspend fun probeOpts(id: String, link: KidLink, appVersion: String) {
        val c = _vault.value.child(id) ?: return
        if (!KidOptsLogic.shouldProbe(c, appVersion)) return
        val r = try { link.call(OptsRequest.OptsState(clock()), callTimeoutMs) } catch (e: TransportException) { return }
        updateChild(id) { it.copy(opts = KidOptsLogic.onProbe(it.opts, r, appVersion)) }
        probePrefs(id, link, appVersion)
    }

    /** `prefs_state`, right after `opts_state` succeeded (KidPrefs.kt). A failure keeps what we had. */
    private suspend fun probePrefs(id: String, link: KidLink, appVersion: String) {
        val c = _vault.value.child(id) ?: return
        if (!KidPrefsLogic.shouldProbe(c, appVersion)) return
        val r = try { link.call(PrefsRequest.PrefsState(clock()), callTimeoutMs) } catch (e: TransportException) { return }
        updateChild(id) { it.copy(prefs = KidPrefsLogic.onProbe(it.prefs, r, appVersion)) }
    }

    /**
     * The three-way switcher choice. A kid that speaks prefs gets `set_prefs`; a kid that does not
     * (kid 0.8.1) gets the old on/off (`set_opts` blockSwitcher) for regular / blocked; "ours" there is
     * never sent (REJECTED; the screen shows "update the app on the child's phone" instead).
     */
    suspend fun setSwitcher(id: String, mode: SwitcherMode): NetResult {
        val c = _vault.value.child(id) ?: return NetResult.NO_CHILD
        return when (KidPrefsLogic.route(c, mode)) {
            KidPrefsLogic.Route.PREFS -> setPrefs(id, KidPrefsPatch(mode))
            KidPrefsLogic.Route.OLD_SWITCH -> setOpts(id, KidOptsPatch(blockSwitcher = mode == SwitcherMode.BLOCKED))
            KidPrefsLogic.Route.NONE -> NetResult.REJECTED
        }
    }

    private suspend fun setPrefs(id: String, patch: KidPrefsPatch): NetResult = withContext(io) {
        net.withLock {
            val c = _vault.value.child(id) ?: return@withLock NetResult.NO_CHILD
            if (!KidPrefsLogic.canSet(c)) return@withLock NetResult.REJECTED
            try {
                withLink(c.target()) { link ->
                    val (next, res) = KidPrefsLogic.onSet(c.prefs, link.call(PrefsRequest.SetPrefs(clock(), patch), callTimeoutMs), c.known?.appVersion)
                    updateChild(id) { ch ->
                        // keep the old switch's view in step with what the kid now holds (blocked ⇔ true)
                        val opts = next.known?.switcher?.let { k -> ch.opts.known?.let { o -> ch.opts.copy(known = o.copy(blockSwitcher = k == SwitcherMode.BLOCKED)) } } ?: ch.opts
                        ch.copy(prefs = next, opts = opts)
                    }
                    if (res == NetResult.NOT_PAIRED) onErrorReply(id, ErrorCode.AUTH, null) else res
                }
            } catch (e: TransportException) {
                netResultOf(e.kind)
            }
        }
    }

    /** One toggle on the "On the child's phone" screen: `set_opts` at once (never before `opts_state` succeeded), no queue. */
    suspend fun setOpts(id: String, patch: KidOptsPatch): NetResult = withContext(io) {
        net.withLock {
            val c = _vault.value.child(id) ?: return@withLock NetResult.NO_CHILD
            if (!KidOptsLogic.canSet(c)) return@withLock NetResult.REJECTED
            try {
                withLink(c.target()) { link ->
                    val (next, res) = KidOptsLogic.onSet(c.opts, link.call(OptsRequest.SetOpts(clock(), patch), callTimeoutMs), c.known?.appVersion)
                    updateChild(id) { it.copy(opts = next) }
                    // Not accepted anymore: the same handling as every other command (notice, waiting changes blocked).
                    if (res == NetResult.NOT_PAIRED) onErrorReply(id, ErrorCode.AUTH, null) else res
                }
            } catch (e: TransportException) {
                netResultOf(e.kind)
            }
        }
    }

    // ---------------------------------------------------------------- apps, icons, PIN, second parent

    suspend fun apps(id: String): AppsResult = withContext(io) {
        net.withLock {
            val c = _vault.value.child(id) ?: return@withLock AppsResult.Failed(NetResult.NO_CHILD)
            try {
                withLink(c.target()) { link ->
                    when (val r = link.call(Request.Apps, callTimeoutMs)) {
                        is Reply.Apps -> AppsResult.Ok(r.apps)
                        is Reply.Error -> AppsResult.Failed(errorResult(id, r.error))
                        else -> AppsResult.Failed(NetResult.BROKEN)
                    }
                }
            } catch (e: TransportException) {
                AppsResult.Failed(netResultOf(e.kind))
            }
        }
    }

    /**
     * Fetches icons not cached yet, one at a time (never in parallel), in batches of [ICON_BATCH]
     * per connection so other actions (a mode change) are not stuck behind a long icon list. A
     * dropped connection (e.g. the kid closed an idle session) is reopened once per batch.
     * Calls [onIcon] for each icon received. Icons stay in memory only.
     */
    suspend fun loadIcons(id: String, pkgs: List<String>, onIcon: (String) -> Unit): NetResult = withContext(io) {
        val todo = pkgs.distinct().filter { icons.get(id, it) == null }
        for (batch in todo.chunked(ICON_BATCH)) {
            var r = iconBatch(id, batch, onIcon)
            if (r == NetResult.BROKEN) r = iconBatch(id, batch.filter { icons.get(id, it) == null }, onIcon)
            if (r != NetResult.OK) return@withContext r
        }
        NetResult.OK
    }

    private suspend fun iconBatch(id: String, batch: List<String>, onIcon: (String) -> Unit): NetResult = net.withLock {
        val c = _vault.value.child(id) ?: return@withLock NetResult.NO_CHILD
        if (batch.isEmpty()) return@withLock NetResult.OK
        try {
            withLink(c.target()) { link ->
                for (pkg in batch) {
                    val req = try { Request.Icon(pkg) } catch (e: IllegalArgumentException) { continue }
                    when (val r = link.call(req, callTimeoutMs)) {
                        is Reply.Icon -> { icons.put(id, pkg, r.png); onIcon(pkg) }
                        is Reply.Error -> if (r.error == ErrorCode.AUTH) return@withLink errorResult(id, r.error)
                        else -> return@withLink NetResult.BROKEN
                    }
                }
                NetResult.OK
            }
        } catch (e: TransportException) {
            netResultOf(e.kind)
        }
    }

    /** Hashes [pin] here (core's slow salted hash) and sends only the hash. */
    suspend fun setPin(id: String, pin: String): NetResult = withContext(io) {
        if (!PinHash.isValidPin(pin)) return@withContext NetResult.REJECTED
        val hash = PinHash.hash(pin)
        net.withLock {
            val c = _vault.value.child(id) ?: return@withLock NetResult.NO_CHILD
            try {
                withLink(c.target()) { link ->
                    when (val r = link.call(Request.SetPin(hash), callTimeoutMs)) {
                        Reply.Ok -> NetResult.OK
                        is Reply.Error -> errorResult(id, r.error)
                        else -> NetResult.BROKEN
                    }
                }
            } catch (e: TransportException) {
                netResultOf(e.kind)
            }
        }
    }

    /**
     * Asks the kid for a new single-use code for a second parent and builds the pairing text for
     * the other parent's phone. The text carries the kid's id (the other phone must dial it) and
     * only the relay hint (direct addresses change and would make the text long).
     */
    suspend fun addParent(id: String): AddParentResult = withContext(io) {
        net.withLock {
            val c = _vault.value.child(id) ?: return@withLock AddParentResult.Failed(NetResult.NO_CHILD)
            try {
                withLink(c.target()) { link ->
                    when (val r = link.call(Request.AddParent, callTimeoutMs)) {
                        is Reply.NewCode -> AddParentResult.Code(PairingPayload(c.nodeId, r.code, KidAddr(c.addr.relayUrl)).format(), r.code)
                        is Reply.Error -> AddParentResult.Failed(errorResult(id, r.error))
                        else -> AddParentResult.Failed(NetResult.BROKEN)
                    }
                }
            } catch (e: TransportException) {
                AddParentResult.Failed(netResultOf(e.kind))
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun errorResult(id: String, code: ErrorCode): NetResult = when (code) {
        ErrorCode.AUTH -> { updateChild(id) { it.copy(notice = Notice.NOT_PAIRED_ANYMORE) }; NetResult.NOT_PAIRED }
        ErrorCode.BAD_REQUEST -> NetResult.REJECTED
        ErrorCode.NOT_FOUND -> NetResult.NOT_FOUND
        ErrorCode.INTERNAL -> NetResult.KID_ERROR
    }

    private suspend fun <T> withLink(target: DialTarget, block: suspend (KidLink) -> T): T {
        val link = transport.open(target)
        try {
            return block(link)
        } finally {
            link.close()
        }
    }

    private fun Child.target() = DialTarget(nodeId, addr)

    private fun mutate(f: (Vault) -> Vault): Vault = synchronized(lock) {
        val cur = _vault.value
        val next = f(cur)
        if (next != cur) {
            _vault.value = next
            if (!_unreadableAtStart.value && !store.save(next)) _storageProblem.value = true
        }
        next
    }

    private fun updateChild(id: String, f: (Child) -> Child) {
        mutate { v -> v.child(id)?.let { v.upsert(f(it)) } ?: v }
    }

    companion object {
        /** Icons fetched per connection (the kid closes a session after 120 s idle; 8 sessions max). */
        const val ICON_BATCH: Int = 16

        val RESET_NOTICES: Set<Notice> = setOf(Notice.POLICY_RESET, Notice.POLICY_RESET_SET_BY_OTHER)

        fun netResultOf(k: TransportException.Kind): NetResult = when (k) {
            TransportException.Kind.OFFLINE -> NetResult.OFFLINE
            TransportException.Kind.START_FAILED -> NetResult.START_FAILED
            TransportException.Kind.UNREACHABLE, TransportException.Kind.TIMEOUT -> NetResult.UNREACHABLE
            TransportException.Kind.WRONG_PEER -> NetResult.WRONG_PHONE
            TransportException.Kind.BROKEN -> NetResult.BROKEN
        }

        fun pairFailure(k: TransportException.Kind): PairFailure = when (k) {
            TransportException.Kind.OFFLINE -> PairFailure.OFFLINE
            TransportException.Kind.START_FAILED -> PairFailure.START_FAILED
            TransportException.Kind.UNREACHABLE, TransportException.Kind.TIMEOUT -> PairFailure.UNREACHABLE
            TransportException.Kind.WRONG_PEER -> PairFailure.WRONG_PHONE
            TransportException.Kind.BROKEN -> PairFailure.BROKEN
        }
    }
}
