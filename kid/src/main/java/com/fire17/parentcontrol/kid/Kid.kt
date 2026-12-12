package com.fire17.parentcontrol.kid

import android.content.Context
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.LoadSource
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PinHash
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesStore
import com.fire17.parentcontrol.kid.logic.AlertChoice
import com.fire17.parentcontrol.kid.logic.AppSwitcher
import com.fire17.parentcontrol.kid.logic.RulesDisplay
import com.fire17.parentcontrol.kid.logic.CodeIssuePolicy
import com.fire17.parentcontrol.kid.logic.ControlAccess
import com.fire17.parentcontrol.kid.logic.Released
import com.fire17.parentcontrol.kid.logic.FileKv
import com.fire17.parentcontrol.kid.logic.GuardDecider
import com.fire17.parentcontrol.kid.logic.KvPairingCodeStore
import com.fire17.parentcontrol.kid.logic.KvParentStore
import com.fire17.parentcontrol.kid.logic.KvPolicyStorage
import com.fire17.parentcontrol.kid.logic.KvRulesStorage
import com.fire17.parentcontrol.kid.logic.DecisionInput
import com.fire17.parentcontrol.kid.logic.KidDecision
import com.fire17.parentcontrol.kid.logic.KidRulesDevice
import com.fire17.parentcontrol.kid.logic.NotifyingRulesStorage
import com.fire17.parentcontrol.kid.logic.TrustKeeper
import com.fire17.parentcontrol.kid.logic.LocalOverride
import com.fire17.parentcontrol.kid.logic.NotifyingCodeStore
import com.fire17.parentcontrol.kid.logic.NotifyingParentStore
import com.fire17.parentcontrol.kid.logic.NotifyingPolicyStorage
import com.fire17.parentcontrol.kid.logic.PinGrant
import com.fire17.parentcontrol.kid.logic.PinLimiter
import com.fire17.parentcontrol.kid.logic.ProtectedPackages
import com.fire17.parentcontrol.kid.logic.SessionGate
import com.fire17.parentcontrol.kid.logic.SessionLoop
import com.fire17.parentcontrol.kid.logic.SetBy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The kid app's single object graph (process-wide). Every component (Home, GuardService, the call
 * rule, the boot receiver) uses this one instance, so a parent's change is seen everywhere at once.
 */
class Kid private constructor(private val app: Context) {
    private val kv = FileKv(File(app.filesDir, "pcontrol"))
    private val parentsRaw = KvParentStore(kv)

    /** Bumped on every stored change; the UI and the notification observe it. */
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version
    fun changed() {
        _version.value = _version.value + 1
    }

    val policies = PolicyStore(NotifyingPolicyStorage(KvPolicyStorage(kv)) { changed() })
    val parents = NotifyingParentStore(parentsRaw) { changed() }
    val codes = NotifyingCodeStore(KvPairingCodeStore(kv)) { changed() }
    /** Rules v2 (RULES-V2 §4.1) on their own keys; the v1 policy files above stay as the fallback. */
    val rules = RulesStore(NotifyingRulesStorage(KvRulesStorage(kv)) { changed() }, policies)

    /** Trusted time (§7), kid-local only. */
    val trust = TrustKeeper(kv, AndroidClockPort(app))
    /** The child's "ask permission" outbox (AskOutbox.kt): kid-local; only its waiting requests are ever sent. */
    val ask = com.fire17.parentcontrol.kid.logic.AskOutbox(kv, { Platform.monoNow(app) }, { trust.now() }, { mayAsk() }, { pkg -> decisionView().allowed(pkg) })
    val rulesDevice = KidRulesDevice({ alwaysAllowed() - protectedPackages() }, trust, ask)
    val transport = IrohTransport(app)
    val device = AndroidDevice(app, transport, kv)
    val catalogue = AndroidCatalogue(app)
    /** The three switches below, for the parent app (opts_state / set_opts): same keys, no PIN (the pinned parent decides). */
    val opts = com.fire17.parentcontrol.kid.logic.KvKidOpts(kv, KEY_BLOCK_SWITCHER, KEY_BLOCK_REASONS, KEY_TIMER_WARNINGS) { changed() }
    /** The switcher mode for the parent app (prefs_state / set_prefs): the SAME key as [blockSwitcher], no PIN. */
    val prefs = com.fire17.parentcontrol.kid.logic.KvKidPrefs(kv, KEY_BLOCK_SWITCHER) { changed() }
    val session = KidSession(policies, parents, codes, catalogue, device, { System.currentTimeMillis() }, rules = rules, rulesDevice = rulesDevice, optsDevice = opts, prefsDevice = prefs)
    val gate = SessionGate(maxTotal = 8, maxUnpinned = 2)
    val loop = SessionLoop(session, { parents.isPinned(it) }, { codes.load() != null })
    val decider = GuardDecider()

    /** `rules.enforce` <-> our home alias, both ways (HomeEnforce.kt). The remote path needs no PIN: the pinned parent decides. */
    val home = com.fire17.parentcontrol.kid.logic.HomeSyncer(rules, object : com.fire17.parentcontrol.kid.logic.HomePort {
        override fun phone() = com.fire17.parentcontrol.kid.logic.HomeEnforce.of(KidControl.offersHome(app))
        override fun setHome(e: com.fire17.parentcontrol.core.Enforce) = KidControl.applyHome(app, e)
        override fun acted() = com.fire17.parentcontrol.kid.logic.HomeEnforce.decode(readOrNull(KEY_HOME_ACTED))
        override fun setActed(e: com.fire17.parentcontrol.core.Enforce) = try { kv.write(KEY_HOME_ACTED, com.fire17.parentcontrol.kid.logic.HomeEnforce.encode(e)); true } catch (t: Throwable) { false }
        override fun released() = this@Kid.released()
        override fun afterLocalWrite(fromRev: Long, toRev: Long) = keepOverride(fromRev, toRev)
    })

    /** A kid-local rules write (rev +1) must not end the parent's PIN override on this phone. */
    private fun keepOverride(fromRev: Long, toRev: Long) {
        val o = override() ?: return
        if (o.isActive(Platform.monoNow(app), fromRev)) writeQuietly(KEY_OVERRIDE, o.copy(baseRev = toRev).encode())
    }

    /** THE rule in force (guard, grid, call rule, notification guard, device-owner plan). */
    val decision = KidDecision()
    val pinLimiter = PinLimiter()

    @Volatile private var protectedCache: Set<String>? = null
    @Volatile private var alwaysCache: Set<String>? = null

    /** Cached (the guard polls every 0.7 s); refreshed on package changes and on every Home resume. */
    fun alwaysAllowed(): Set<String> = alwaysCache
        ?: AlwaysAllowed.of(app.packageName, Platform.defaultDialer(app), Platform.emergencyDialers(app) + AlertChoice.alwaysAllowedExtra(showAlerts(), alertApps()) + otherHomes()).also { alwaysCache = it }

    /**
     * Lock-only: the phone's own home screen must stay usable, or the guard would cover it. Settings
     * also answers the home intent on some phones; it stays blocked, because protected packages are
     * checked first (GuardDecider.isAllowed).
     */
    private fun otherHomes(): Set<String> = if (KidControl.offersHome(app)) emptySet() else Platform.homeScreens(app)

    fun protectedPackages(): Set<String> = protectedCache ?: ProtectedPackages
        .build(Platform.detectedProtected(app), app.packageName, Platform.defaultDialer(app))
        .also { protectedCache = it }

    /** Call when packages change (install/uninstall), so new stores/settings apps are detected. */
    fun invalidatePackages() {
        protectedCache = null
        alwaysCache = null // the default dialer may have changed too
        alertCache = null
        homeCache = null
        changed()
    }

    // ---- rules in force ----------------------------------------------------------------------

    /** The v1 view of the rules in force (what an old parent sees): rev, setBy, ts, contacts, mode. */
    fun storedPolicy(): Policy = try {
        rules.v1View()
    } catch (t: Throwable) {
        try { policies.current() } catch (u: Throwable) { Policy.UNPAIRED }
    }

    /**
     * Where the rules came from. Before the first rules write (first run of this version) and when
     * the rules files are unreadable, the v1 policy files decide, as before; "corrupt" = nothing
     * readable anywhere (everything open).
     */
    fun loadSource(): LoadSource {
        val v1 = try { policies.source() } catch (t: Throwable) { LoadSource.CORRUPT_NO_GOOD }
        return when (try { rules.source() } catch (t: Throwable) { LoadSource.CORRUPT_NO_GOOD }) {
            LoadSource.NONE -> v1
            LoadSource.CORRUPT_NO_GOOD -> if (v1 == LoadSource.NONE) LoadSource.CORRUPT_NO_GOOD else v1
            LoadSource.LAST_GOOD -> LoadSource.LAST_GOOD
            LoadSource.PRIMARY -> LoadSource.PRIMARY
        }
    }

    fun override(): LocalOverride? = try { LocalOverride.decode(kv.read(KEY_OVERRIDE)) } catch (t: Throwable) { null }

    /** One resolved view of the rules in force right now (see [KidDecision]). Never throws. */
    fun decisionView(): KidDecision.View {
        val current: Rules? = try { rules.current() } catch (t: Throwable) { null }
        val exact: Policy? = try { if (rules.v2Set()) null else rules.v1View() } catch (t: Throwable) { null }
        return decision.view(
            DecisionInput(
                rules = current,
                lastGood = { KvRulesStorage.rulesOf(kv.read(KvRulesStorage.LAST_GOOD)) },
                v1 = { policies.current() },
                v1Exact = exact,
                released = released(),
                override = override(),
                mono = Platform.monoNow(app),
                alwaysAllowed = alwaysAllowed(),
                protectedPackages = protectedPackages(),
                time = trust.now(),
                usage = { pkg -> usage(pkg) },
            ),
        )
    }

    /** Kid-local usage of a timed app (the ledger, RULES-V2 §4.8). Never sent anywhere. */
    fun usage(pkg: String): com.fire17.parentcontrol.core.Usage? = ledger.usage(pkg)

    /** The usage ledger: kid-local only, in this app's private storage (key [Ledger.KEY]), no wire form. */
    val ledger = com.fire17.parentcontrol.kid.logic.Ledger(com.fire17.parentcontrol.kid.logic.Ledger.fromStoreText(readOrNull(com.fire17.parentcontrol.kid.logic.Ledger.KEY)))

    fun saveLedger() = writeQuietly(com.fire17.parentcontrol.kid.logic.Ledger.KEY, ledger.storeText().ifEmpty { null })

    /** The app the block card covers (set by the guard with the reason). Memory only, never shown; it leaves the phone only inside a request the child chose to send. */
    @Volatile var blockedPkg: String? = null

    /** The parent allowed asking (`look.childMayAsk`, off by default) in the rules the engine reads now. */
    fun mayAsk(): Boolean = ((try { decisionView() } catch (t: Throwable) { null })?.source as? KidDecision.Source.V2)?.rules?.look?.childMayAsk == true

    /** What the block card shows about asking for [pkg] (AskGate: only when the parent allowed it). Never throws. */
    fun askCard(pkg: String?): com.fire17.parentcontrol.kid.logic.AskCard = try {
        val v = decisionView()
        val s = v.source as? KidDecision.Source.V2
        val offer = com.fire17.parentcontrol.kid.logic.AskGate.offer(pkg, s?.rules, s?.override != null, pkg?.let { v.app(it) }, protectedPackages())
        ask.card(pkg, offer)
    } catch (t: Throwable) {
        com.fire17.parentcontrol.kid.logic.AskCard.Hidden
    }

    /** Why the block card is up (set by the guard just before it shows the card). Memory only, never sent. */
    @Volatile var lastBlock: com.fire17.parentcontrol.kid.logic.BlockReason? = null

    private val _blockSeq = MutableStateFlow(0L)

    /** Bumped by [setBlock]: a block card that is ALREADY on screen re-reads the reason, the parent's note and the ask target. */
    val blockSeq: StateFlow<Long> = _blockSeq

    /**
     * What the block card is about NOW (the guard, or a tap on a dimmed icon). Memory only. Always through
     * here, never by writing the two fields: the card may already be up for another app, and it must not
     * keep that app's reason, that app's note from the parent, or ask permission for that app.
     */
    fun setBlock(reason: com.fire17.parentcontrol.kid.logic.BlockReason?, pkg: String?) {
        lastBlock = reason
        blockedPkg = pkg
        synchronized(_blockSeq) { _blockSeq.value = _blockSeq.value + 1 }
    }

    /** The mode name the notification, chip and colours show (released / unreadable = FULL, as before). */
    fun displayMode(): Mode = when (val s = decisionView().source) {
        KidDecision.Source.Open -> Mode.FULL
        is KidDecision.Source.V1 -> s.effective.mode
        is KidDecision.Source.V2 -> s.override ?: storedPolicy().mode
    }

    /** The parents' numbers (call buttons). */
    fun contacts(): List<Contact> = storedPolicy().contacts

    // ---- parent switches on this phone (KidControl) -------------------------------------------

    /** A parent, with the PIN, switched the guarding off on this phone. Unreadable → not released. */
    fun released(): Boolean = Released.decode(readOrNull(KEY_RELEASED))

    /** Who may use the parent switches now: free before pairing, PIN grant after (see [ControlAccess]). */
    fun controlDecision(): ControlAccess.Decision = ControlAccess.of(isPaired(), hasPin(), pinGranted())

    /** Refused (false) unless [controlDecision] allows it, and if the value did not become durable. */
    fun setReleased(on: Boolean): Boolean {
        if (controlDecision() != ControlAccess.Decision.ALLOW) return false
        return try {
            kv.write(KEY_RELEASED, if (on) Released.ON else null)
            changed()
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun overrideActive(): Boolean = override()?.isActive(Platform.monoNow(app), storedPolicy().rev) == true

    fun whoSet(): SetBy.Who = SetBy.of(storedPolicy(), try { parents.all() } catch (t: Throwable) { emptyList() })

    // ---- parent PIN (local override) --------------------------------------------------------

    fun hasPin(): Boolean = device.pinHash() != null

    sealed interface PinResult {
        object Ok : PinResult
        object Wrong : PinResult
        object NoPin : PinResult
        data class Locked(val waitMs: Long) : PinResult
    }

    /** Verifies [pin] with core's PIN helper, rate-limited across restarts and reboots. Slow (PBKDF2): call off the main thread. */
    fun checkPin(pin: String): PinResult {
        val hash = device.pinHash() ?: return PinResult.NoPin
        val now = Platform.monoNow(app)
        val state = pinLimiter.rebase(PinLimiter.State.decode(readOrNull(KEY_PIN_LIMIT), now), now)
        writeQuietly(KEY_PIN_LIMIT, state.encode())
        if (!pinLimiter.canTry(state, now)) return PinResult.Locked(pinLimiter.waitMs(state, now))
        return if (PinHash.verify(pin, hash)) {
            writeQuietly(KEY_PIN_LIMIT, pinLimiter.onSuccess(now).encode())
            pinGrant = PinGrant.start(Platform.monoNow(app))
            changed()
            PinResult.Ok
        } else {
            writeQuietly(KEY_PIN_LIMIT, pinLimiter.onFailure(state, Platform.monoNow(app)).encode())
            PinResult.Wrong
        }
    }

    /** Set by a correct [checkPin]; memory only, ~3 min, ends on reboot. */
    @Volatile private var pinGrant: PinGrant? = null

    fun pinGranted(): Boolean = pinGrant?.isValid(Platform.monoNow(app)) == true

    /** Requires a valid PIN grant (enforced here, not only in the UI). Returns false if refused. */
    fun startOverride(mode: Mode, minutes: Int): Boolean {
        if (!pinGranted()) return false
        val o = LocalOverride.start(mode, minutes, Platform.monoNow(app), storedPolicy().rev)
        kv.write(KEY_OVERRIDE, o.encode())
        changed()
        return true
    }

    // ---- pairing codes from the kid UI (lead review stage c, point 1) -------------------------

    /** Paired = any pinned parent, or the parent store is unreadable (fail closed). */
    fun isPaired(): Boolean = try { parents.all().isNotEmpty() || parentsRaw.isCorrupt() } catch (t: Throwable) { true }

    fun codeIssueDecision(): CodeIssuePolicy.Decision = CodeIssuePolicy.fromKidUi(isPaired(), hasPin(), pinGranted())

    /** The ONLY kid-UI path to `issueCode()`. Null if [CodeIssuePolicy] refuses. */
    fun issueCodeFromUi(): String? =
        if (codeIssueDecision() == CodeIssuePolicy.Decision.ALLOW) session.issueCode() else null

    /** The code to show now (also picks up codes minted by `add_parent` or a 5-wrong-tries rotation). */
    fun activeCode(): String? = try { session.activeCode() } catch (t: Throwable) { null }

    /**
     * Requires a valid PIN grant, like [startOverride]: an override may be STRICTER than the
     * stored policy (a parent tightening locally), so ending it can loosen. Returns false if refused.
     */
    fun endOverride(): Boolean {
        if (!pinGranted()) return false
        writeQuietly(KEY_OVERRIDE, null)
        changed()
        return true
    }

    // ---- the phone's app switcher (recents): its own switch, not blocked by default (AppSwitcher) ----

    @Volatile private var homeCache: Set<String>? = null

    /** The phone's own home-screen apps (they also draw the app switcher). */
    fun homeScreens(): Set<String> = homeCache ?: Platform.homeScreens(app).also { homeCache = it }

    fun blockSwitcher(): Boolean = AppSwitcher.decodeBlock(readOrNull(KEY_BLOCK_SWITCHER))

    /** Regular / ours / blocked (SwitcherMode.kt): the same key, so [blockSwitcher] ⇔ BLOCKED. */
    fun switcherMode(): com.fire17.parentcontrol.core.SwitcherMode = com.fire17.parentcontrol.kid.logic.SwitcherStore.decode(readOrNull(KEY_BLOCK_SWITCHER))

    /** The old on/off: on = blocked; off ends "blocked" and keeps "ours". Refused like [setSwitcherMode]. */
    fun setBlockSwitcher(on: Boolean): Boolean = setSwitcherMode(com.fire17.parentcontrol.kid.logic.SwitcherStore.fromOldSwitch(on, switcherMode()))

    /** Refused (false) unless [controlDecision] allows it, or if the value did not become durable. */
    fun setSwitcherMode(m: com.fire17.parentcontrol.core.SwitcherMode): Boolean {
        if (controlDecision() != ControlAccess.Decision.ALLOW) return false
        return try {
            kv.write(KEY_BLOCK_SWITCHER, com.fire17.parentcontrol.kid.logic.SwitcherStore.encode(m))
            changed()
            true
        } catch (t: Throwable) {
            false
        }
    }

    // ---- rules display: the owner decides (both ON by default). Words only, never decisions. ----

    /** Block card says why and until when (RulesDisplay.title). On by default; off → the plain title. */
    fun blockReasons(): Boolean = RulesDisplay.decode(readOrNull(KEY_BLOCK_REASONS))

    /** 5- and 1-minute timer warnings (RulesDisplay.warning). On by default; off → none. */
    fun timerWarnings(): Boolean = RulesDisplay.decode(readOrNull(KEY_TIMER_WARNINGS))

    /** Refused (false) unless [controlDecision] allows it, or if the value did not become durable. */
    fun setBlockReasons(on: Boolean): Boolean = setSwitch(KEY_BLOCK_REASONS, on)

    /** Refused (false) unless [controlDecision] allows it, or if the value did not become durable. */
    fun setTimerWarnings(on: Boolean): Boolean = setSwitch(KEY_TIMER_WARNINGS, on)

    private fun setSwitch(key: String, on: Boolean): Boolean {
        if (controlDecision() != ControlAccess.Decision.ALLOW) return false
        return try {
            kv.write(key, if (on) null else RulesDisplay.OFF)
            changed()
            true
        } catch (t: Throwable) {
            false
        }
    }

    // ---- government emergency alerts: the parent's switch, hidden by default (AlertChoice) ----

    @Volatile private var alertCache: Set<String>? = null

    /** The system apps that show government emergency alerts on this phone. */
    fun alertApps(): Set<String> = alertCache ?: Platform.emergencyAlertApps(app).also { alertCache = it }

    fun showAlerts(): Boolean = AlertChoice.decode(readOrNull(KEY_SHOW_ALERTS))

    /** The phone's own alert-settings screen (where KINDS are chosen), or null if none is reachable. */
    fun alertSettingsIntent(): android.content.Intent? = Platform.alertSettingsIntent(app, alertApps())

    /** Refused (false) unless [controlDecision] allows it, or if the value did not become durable. */
    fun setShowAlerts(on: Boolean): Boolean {
        if (controlDecision() != ControlAccess.Decision.ALLOW) return false
        return try {
            kv.write(KEY_SHOW_ALERTS, if (on) AlertChoice.SHOW else null)
            invalidatePackages()
            true
        } catch (t: Throwable) {
            false
        }
    }

    // ---- device-owner bookkeeping (KidOwner): which apps THIS app paused. Never sent anywhere. ----

    fun ownerPaused(): Set<String> =
        readOrNull(KEY_OWNER_PAUSED)?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()

    fun setOwnerPaused(pkgs: Set<String>) =
        writeQuietly(KEY_OWNER_PAUSED, if (pkgs.isEmpty()) null else pkgs.sorted().joinToString("\n"))

    private fun readOrNull(k: String): String? = try { kv.read(k) } catch (t: Throwable) { null }
    private fun writeQuietly(k: String, v: String?) { try { kv.write(k, v) } catch (t: Throwable) { /* best effort */ } }

    companion object {
        private const val KEY_OVERRIDE = "local_override"
        private const val KEY_PIN_LIMIT = "pin_limit"
        private const val KEY_RELEASED = "released"
        private const val KEY_OWNER_PAUSED = "owner_paused"
        private const val KEY_SHOW_ALERTS = "show_alerts"
        private const val KEY_BLOCK_SWITCHER = "block_switcher"
        private const val KEY_BLOCK_REASONS = "block_reasons"
        private const val KEY_TIMER_WARNINGS = "timer_warnings"
        private const val KEY_HOME_ACTED = "home_enforce_acted"

        @Volatile private var instance: Kid? = null

        fun get(ctx: Context): Kid = instance ?: synchronized(this) {
            instance ?: Kid(ctx.applicationContext).also { instance = it }
        }
    }
}
