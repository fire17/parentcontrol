package com.fire17.parentcontrol.core

import org.json.JSONObject

/** A parent phone the kid trusts, identified by its iroh node id (DESIGN D5). */
public data class PinnedParent(val nodeId: String, val name: String, val pairedAt: Long)

/** Durable set of pinned parents (kid side). Writes must be durable before returning. */
public interface ParentStore {
    public fun isPinned(nodeId: String): Boolean
    public fun pin(parent: PinnedParent)
    public fun all(): List<PinnedParent>
}

/** Durable slot for the currently active single-use pairing code (null = none active). */
public interface PairingCodeStore {
    public fun load(): String?
    public fun save(code: String?)
}

/** The kid's launchable apps and their icons (PackageManager on Android). */
public interface AppCatalogue {
    /** Launchable apps only (DESIGN `apps`). */
    public fun launchableApps(): List<AppInfo>

    /** A PNG ≤ [Icons.MAX_PX] px for [pkg], or null if it is not a launchable app here. */
    public fun iconPng(pkg: String): ByteArray?
}

/** Facts about the kid phone that `state` / `pair` report, plus the PIN-hash sink for `set_pin`. */
public interface KidDevice {
    public fun deviceName(): String
    public fun tier(): Int
    public fun health(): Health
    public fun appVersion(): String

    /** The kid's current relay URL / direct addresses for the `state` reply; null = omit. */
    public fun addr(): KidAddr? = null

    /** Durably stores the parent PIN hash (a [PinHash] string) for the local override. */
    public fun storePinHash(pinHash: String)
}

/**
 * Device facts the v2 rules commands need (RULES-V2 §6.2, §7, §4.7). Every method has a SAFE
 * default so a kid that has not wired v2 yet still compiles: system always-allowed set only, time
 * NOT trusted (the session falls back to [Clock] and reports `timeOk: false`), no waiting requests.
 */
public interface RulesDevice {
    /** [AlwaysAllowed.of] on this phone (own app, default dialer, …): no rule may name these. */
    public fun alwaysAllowed(): Set<String> = AlwaysAllowed.SYSTEM_PACKAGES

    /** Called first on every v2 command with the parent's wall clock (§7 parent anchor). */
    public fun anchor(parentNow: Long) {}

    /** [TrustClock.now] right now, or null when the kid has no trusted clock wired. */
    public fun trustedTime(): TrustedTime? = null

    /** The child's requests that are waiting right now (kid outbox; ≤ 3 are reported). */
    public fun waitingRequests(): List<ChildRequest> = emptyList()

    /** A parent answered request [id] (after the answer was stored): drop it from the outbox, tell the child. */
    public fun onAnswered(id: String, yes: Boolean) {}
}

/** Epoch millis. */
public fun interface Clock {
    public fun now(): Long
}

/** What the transport must do after sending [reply]. */
public data class Outcome(val reply: Reply, val close: Boolean)

/**
 * The kid-side `pcontrol/1` request handler (DESIGN §Protocol). Pure over its injected interfaces;
 * the transport (iroh, in the kid app) reads a frame, calls [handleFrame], writes [Outcome.reply],
 * and closes the connection if [Outcome.close]. Thread-safe (one lock for all callers).
 *
 * Auth rules, exactly:
 * - Any cmd other than `pair` from a node id that is not pinned → `{"ok":false,"error":"auth"}`, close.
 * - `pair` with no active code, a wrong code, or a used (burned) code → auth error, close. Each
 *   wrong code counts toward [MAX_WRONG_TRIES]; on the 5th the active code is rotated (replaced
 *   by a fresh one the kid shows on its setup screen) and the counter resets.
 * - `pair` with the active code → the caller is pinned, the code is burned (no code is active
 *   afterwards), the counter resets; reply `deviceName`. The connection stays open.
 * - `add_parent` (pinned only) → a new single-use code replaces any active one; the second parent
 *   pairs with it exactly like the first.
 * - A frame that is not a valid request: pinned caller → `bad_request` (stay open);
 *   unpinned caller → auth error, close (nothing is revealed to strangers).
 * - A pinned parent re-sending `pair` (e.g. its reply was lost) gets an auth error because the
 *   code is burned; the parent app should then try `state` — success means it is already paired.
 *
 * The kid app calls [issueCode] to create the first code on the setup screen and [activeCode] to
 * display it. Codes are persisted through [PairingCodeStore]; the wrong-try counter is in memory.
 */
public class KidSession(
    private val policies: PolicyStore,
    private val parents: ParentStore,
    private val codes: PairingCodeStore,
    private val catalogue: AppCatalogue,
    private val device: KidDevice,
    private val clock: Clock,
    private val newCode: () -> String = { PairingCode.generate() },
    /** v2 rules (RULES-V2 §6). Null = this kid speaks v1 only: every v2 cmd gets `bad_request`. */
    private val rules: RulesStore? = null,
    private val rulesDevice: RulesDevice = object : RulesDevice {},
    /** The kid-phone switches (KidOpts.kt). Null = `opts_state` / `set_opts` get `bad_request` (the probe). */
    private val optsDevice: OptsDevice? = null,
    /** The kid-phone prefs (KidPrefs.kt). Null = `prefs_state` / `set_prefs` get `bad_request` (the probe). */
    private val prefsDevice: PrefsDevice? = null,
) {
    private val lock = Any()
    private var wrongTries = 0

    /** The active single-use code to show (QR + text), or null if none is active. */
    public fun activeCode(): String? = synchronized(lock) { codes.load() }

    /** Replaces any active code with a fresh one and returns it. */
    public fun issueCode(): String = synchronized(lock) { rotate() }

    /** Decodes [frame] and handles it. Never throws for any input. */
    public fun handleFrame(remoteNodeId: String, frame: JSONObject): Outcome = synchronized(lock) {
        if (rules != null && (frame.opt("cmd") as? String)?.let { RulesCmd.fromWire(it) } != null) {
            val v2 = try {
                RulesRequest.fromJson(frame)
            } catch (e: RuntimeException) {
                return if (pinned(remoteNodeId)) Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false) else AUTH_FAIL
            }
            return handle(remoteNodeId, v2)
        }
        if ((frame.opt("cmd") as? String)?.let { PrefsCmd.fromWire(it) } != null) {
            val p = try { PrefsRequest.fromJson(frame) } catch (e: RuntimeException) {
                return if (pinned(remoteNodeId)) Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false) else AUTH_FAIL
            }
            return handle(remoteNodeId, p)
        }
        if ((frame.opt("cmd") as? String)?.let { OptsCmd.fromWire(it) } != null) {
            val o = try { OptsRequest.fromJson(frame) } catch (e: RuntimeException) {
                return if (pinned(remoteNodeId)) Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false) else AUTH_FAIL
            }
            return handle(remoteNodeId, o)
        }
        val req = try {
            Request.fromJson(frame)
        } catch (e: RuntimeException) { // WireFormatException, or anything org.json throws on hostile input
            return if (pinned(remoteNodeId)) Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false) else AUTH_FAIL
        }
        handle(remoteNodeId, req)
    }

    /** Handles one decoded request from [remoteNodeId]. Never throws. */
    public fun handle(remoteNodeId: String, request: Request): Outcome = synchronized(lock) {
        if (!NodeIds.isValid(remoteNodeId)) return AUTH_FAIL
        if (request is Request.Pair) return pair(remoteNodeId, request)
        if (!pinned(remoteNodeId)) return AUTH_FAIL
        try {
            Outcome(serve(remoteNodeId, request), close = false)
        } catch (e: Exception) {
            Outcome(Reply.Error(ErrorCode.INTERNAL), close = false)
        }
    }

    /**
     * Handles one decoded v2 request (RULES-V2 §6.2). Same auth as v1. A kid without [rules] answers
     * `bad_request` (the version probe). An invalid change (caps, ids, an always-allowed package,
     * reset of an app without a timer) stores nothing and answers `bad_request`; a storage failure
     * on `act` answers `internal` (retry is safe: op ids dedupe). Never throws.
     */
    public fun handle(remoteNodeId: String, request: RulesRequest): Outcome = synchronized(lock) {
        if (!NodeIds.isValid(remoteNodeId) || !pinned(remoteNodeId)) return AUTH_FAIL
        val store = rules ?: return Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false)
        try {
            Outcome(serveRules(store, remoteNodeId, request), close = false)
        } catch (e: WireFormatException) {
            Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false)
        } catch (e: Exception) {
            Outcome(Reply.Error(ErrorCode.INTERNAL), close = false)
        }
    }

    /**
     * Handles one decoded opts request (KidOpts.kt). Same auth as every other cmd; no PIN (the pinned
     * parent is the authority). A kid without [optsDevice] answers `bad_request`. A storage failure on
     * `set_opts` answers `internal` (a retry is safe: it is idempotent). Never throws.
     */
    public fun handle(remoteNodeId: String, request: OptsRequest): Outcome = synchronized(lock) {
        if (!NodeIds.isValid(remoteNodeId) || !pinned(remoteNodeId)) return AUTH_FAIL
        val dev = optsDevice ?: return Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false)
        try {
            val opts = when (request) {
                is OptsRequest.OptsState -> dev.opts()
                is OptsRequest.SetOpts -> dev.setOpts(request.opts)
            }
            Outcome(Reply.OptsResult(opts), close = false)
        } catch (e: Exception) {
            Outcome(Reply.Error(ErrorCode.INTERNAL), close = false)
        }
    }

    /**
     * Handles one decoded prefs request (KidPrefs.kt). Same auth as every other cmd; no PIN. A kid
     * without [prefsDevice] answers `bad_request`. A refused value stores nothing and answers
     * `applied: false` with what the kid holds; a storage failure answers `internal`. Never throws.
     */
    public fun handle(remoteNodeId: String, request: PrefsRequest): Outcome = synchronized(lock) {
        if (!NodeIds.isValid(remoteNodeId) || !pinned(remoteNodeId)) return AUTH_FAIL
        val dev = prefsDevice ?: return Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false)
        try {
            val reply = when (request) {
                is PrefsRequest.PrefsState -> Reply.PrefsResult(dev.prefs())
                is PrefsRequest.SetPrefs -> {
                    val p = request.prefs
                    val now = if (p.writes) dev.setPrefs(KidPrefsPatch(p.switcher)) else dev.prefs()
                    Reply.PrefsResult(now, applied = p.refused.isEmpty())
                }
            }
            Outcome(reply, close = false)
        } catch (e: Exception) {
            Outcome(Reply.Error(ErrorCode.INTERNAL), close = false)
        }
    }

    private fun serveRules(store: RulesStore, remote: String, request: RulesRequest): Reply {
        runCatching { rulesDevice.anchor(request.now) }
        val tt = runCatching { rulesDevice.trustedTime() }.getOrNull()
        val t = tt?.wallMs ?: clock.now()
        val always = rulesDevice.alwaysAllowed()
        return when (request) {
            is RulesRequest.RulesState -> {
                val answered = store.answered()
                val waiting = runCatching { rulesDevice.waitingRequests() }.getOrDefault(emptyList())
                    .filter { it.id !in answered }.take(RulesLimits.MAX_WAITING_REQUESTS)
                Reply.RulesState(store.current().pruned(t), waiting, timeOk = tt?.ok ?: false)
            }
            is RulesRequest.SetRules -> {
                val r = store.setRules(request.baseRev, request.rules, setBy = remote, t = t, alwaysAllowed = always)
                Reply.RulesResult(r.applied, if (r.applied) r.rules else r.rules.pruned(t))
            }
            is RulesRequest.Act -> {
                val waiting = if (request.op is ActOp.Answer)
                    runCatching { rulesDevice.waitingRequests() }.getOrDefault(emptyList()).map { it.id }.toSet() else emptySet()
                val out = store.act(request.op, setBy = remote, t = t, alwaysAllowed = always, waiting = waiting)
                val st = out.status ?: return Reply.Error(ErrorCode.INTERNAL)
                out.answered?.let { id -> runCatching { rulesDevice.onAnswered(id, out.yes) } }
                Reply.ActResult(st, if (st == ActStatus.APPLIED) out.rules else out.rules.pruned(t))
            }
        }
    }

    private fun serve(remote: String, request: Request): Reply = when (request) {
        is Request.Pair -> error("unreachable")
        Request.State -> Reply.State(
            rules?.v1View() ?: policies.current(), device.tier(), device.health(), device.appVersion(),
            runCatching { device.addr() }.getOrNull(), // addr is best-effort; never fails `state`
        )
        Request.Apps -> Reply.Apps(catalogue.launchableApps().take(Limits.MAX_APPS))
        is Request.Icon -> catalogue.iconPng(request.pkg)?.let { Reply.Icon(it) } ?: Reply.Error(ErrorCode.NOT_FOUND)
        is Request.SetPolicy -> if (rules == null) {
            Reply.PolicyResult(policies.propose(request.policy, setBy = remote, now = clock.now()).policy)
        } else {
            // §6.3: works exactly as v1 until a set_rules was applied; then refused (old parent drops it).
            val r = rules.proposeV1(request.policy, setBy = remote, now = clock.now(), alwaysAllowed = rulesDevice.alwaysAllowed())
            if (r.status == V1Result.Status.REFUSED_V2) Reply.Error(ErrorCode.BAD_REQUEST) else Reply.PolicyResult(r.policy)
        }
        is Request.SetPin -> { device.storePinHash(request.pinHash); Reply.Ok }
        Request.AddParent -> Reply.NewCode(rotate())
    }

    private fun pair(remote: String, req: Request.Pair): Outcome {
        val active = try { codes.load() } catch (e: Exception) { null }
        if (active == null) return AUTH_FAIL
        if (!PairingCode.matches(active, req.code)) {
            wrongTries++
            if (wrongTries >= MAX_WRONG_TRIES) runCatching { rotate() }
            return AUTH_FAIL
        }
        return try {
            codes.save(null) // burn first: a crash after this can never leave the code reusable
            wrongTries = 0
            parents.pin(PinnedParent(remote, req.name, clock.now()))
            val name = runCatching { device.deviceName() }.getOrNull()
                ?.takeIf { Text.isCleanName(it, Limits.MAX_NAME_LEN) } ?: FALLBACK_DEVICE_NAME
            Outcome(Reply.Paired(name), close = false)
        } catch (e: Exception) {
            AUTH_FAIL // storage failed: the code is burned and nothing is pinned; the kid shows a new code
        }
    }

    private fun rotate(): String {
        val c = newCode()
        codes.save(c)
        wrongTries = 0
        return c
    }

    private fun pinned(nodeId: String): Boolean = try { parents.isPinned(nodeId) } catch (e: Exception) { false }

    public companion object {
        /** Wrong `pair` codes before the active code rotates (DESIGN: 5). */
        public const val MAX_WRONG_TRIES: Int = 5

        /** Sent as `deviceName` if the device's own name is unusable (blank / too long). */
        public const val FALLBACK_DEVICE_NAME: String = "Kid phone"

        private val AUTH_FAIL = Outcome(Reply.Error(ErrorCode.AUTH), close = true)
    }
}
