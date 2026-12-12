package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.PolicyEngine

/**
 * DESIGN D11: in PARTIAL/LIMITED the guard also blocks Settings, package installers and app stores
 * unless the parent allowlisted them; in FULL nothing is blocked.
 *
 * [KNOWN] is a fixed list of AOSP + common OEM names; the Android side adds what it detects at
 * runtime (packages that handle the Settings / install / market intents). The always-allowed core
 * (system UI, telecom, phone, emergency info, own package, default dialer) can never be protected.
 */
object ProtectedPackages {
    val KNOWN: Set<String> = setOf(
        // Settings + the permission controller (revoking usage access / overlay / default home)
        "com.android.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        // Package installers (install AND uninstall dialogs)
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        // App stores
        "com.android.vending",
        "com.sec.android.app.samsungapps",
        "com.huawei.appmarket",
        "com.xiaomi.market",
        "com.heytap.market",
        "com.oppo.market",
        "com.bbk.appstore",
        "com.amazon.venezia",
        // OEM security centres that manage permissions / autostart
        "com.miui.securitycenter",
    )

    fun build(detected: Set<String>, ownPackage: String, defaultDialer: String?): Set<String> =
        (KNOWN + detected) - AlwaysAllowed.SYSTEM_PACKAGES - setOfNotNull(ownPackage, defaultDialer)
}

enum class GuardAction { NONE, BLOCK }

/**
 * System dialogs that sit ON TOP of an app (lead review, point 4): the runtime-permission dialog
 * (lives in the protected permission-controller package) and the chooser / "open with" dialogs
 * (package `android` or `com.android.intentresolver`). They pass only when the app UNDERNEATH is
 * allowed; every other activity in those packages keeps the normal rule.
 *
 * Matched by package AND activity class name. Class names differ per vendor and Android version:
 * this table is NOT verified on any real phone; extend it here, it is data.
 */
object PassThrough {
    data class Rule(val pkg: String, val cls: String)

    val RULES: List<Rule> = listOf(
        // Runtime permission grant dialog (Android 10+: permission controller; class keeps the AOSP name).
        Rule("com.google.android.permissioncontroller", "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity"),
        Rule("com.android.permissioncontroller", "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity"),
        // Android 10 builds that still host it in the package installer.
        Rule("com.google.android.packageinstaller", "com.android.packageinstaller.permission.ui.GrantPermissionsActivity"),
        Rule("com.android.packageinstaller", "com.android.packageinstaller.permission.ui.GrantPermissionsActivity"),
        // Chooser / resolver ("open with", share sheet).
        Rule("android", "com.android.internal.app.ResolverActivity"),
        Rule("android", "com.android.internal.app.ChooserActivity"),
        Rule("com.android.intentresolver", "com.android.intentresolver.ChooserActivity"),
        Rule("com.android.intentresolver", "com.android.intentresolver.ResolverActivity"),
        Rule("com.android.intentresolver", "com.android.intentresolver.ChooserActivityLauncher"),
    )

    fun isDialog(pkg: String?, cls: String?): Boolean =
        pkg != null && cls != null && RULES.any { it.pkg == pkg && it.cls == cls }
}

/**
 * One guard decision's inputs. [foreground] / [foregroundClass] are the current foreground
 * activity and [underneath] the last foreground package that was not a [PassThrough] dialog:
 * memory only, never stored, logged or sent (DESIGN D7).
 */
data class GuardInput(
    val policy: Policy,
    val alwaysAllowed: Set<String>,
    val protectedPackages: Set<String>,
    val ownPackage: String,
    val foreground: String?,
    val screenOn: Boolean,
    val callActive: Boolean,
    val foregroundClass: String? = null,
    val underneath: String? = null,
)

/** The T1 guard's pure decision (DESIGN §Modes, D10, D11). */
class GuardDecider(private val engine: PolicyEngine = PolicyEngine()) {

    /**
     * Is [pkg] allowed under [policy]? The single rule used by both the guard and the home grid:
     * protected packages are allowed only in FULL, or in PARTIAL when allowlisted (in LIMITED,
     * core's PolicyEngine ignores the allowlist, so they stay blocked); everything else is
     * [PolicyEngine.isAllowed] with protected packages removed from the always-allowed set.
     */
    fun isAllowed(policy: Policy, alwaysAllowed: Set<String>, protectedPackages: Set<String>, pkg: String): Boolean {
        if (policy.mode == Mode.FULL) return true
        if (pkg in protectedPackages) return policy.mode == Mode.PARTIAL && pkg in policy.allowlist
        return engine.isAllowed(policy, alwaysAllowed - protectedPackages, pkg)
    }

    fun decide(i: GuardInput): GuardAction =
        decide(i.foreground, i.foregroundClass, i.underneath, i.ownPackage, i.screenOn, i.callActive) {
            isAllowed(i.policy, i.alwaysAllowed, i.protectedPackages, it)
        }

    /**
     * The guard's decision over any allow rule ([allowed]: the kid's [KidDecision] in production,
     * today's [isAllowed] in [decide] above). Screen off, a call, our own app, an unknown foreground:
     * never act. A [PassThrough] dialog passes when the app underneath is allowed.
     */
    fun decide(
        foreground: String?,
        foregroundClass: String?,
        underneath: String?,
        ownPackage: String,
        screenOn: Boolean,
        callActive: Boolean,
        allowed: (String) -> Boolean,
    ): GuardAction {
        if (!screenOn || callActive) return GuardAction.NONE // never act while a call rings / is active
        val fg = foreground?.takeIf { it.isNotBlank() } ?: return GuardAction.NONE
        if (fg == ownPackage) return GuardAction.NONE
        if (allowed(fg)) return GuardAction.NONE
        if (PassThrough.isDialog(fg, foregroundClass)) {
            val under = underneath?.takeIf { it.isNotBlank() } // never a dialog: see ForegroundTracker
            if (under != null && (under == ownPackage || allowed(under))) return GuardAction.NONE
        }
        return GuardAction.BLOCK
    }
}

/**
 * The guard tick's whole block decision (screen on): [GuardDecider] over the kid's allow rule, then
 * the passes that let one screen through: the alert-settings screen inside a PIN window
 * ([AlertSettingsPass]) and the phone's app switcher unless the parent blocks it ([AppSwitcher]).
 */
object GuardBlock {
    fun shouldBlock(
        decider: GuardDecider,
        foreground: String?,
        foregroundClass: String?,
        underneath: String?,
        ownPackage: String,
        callActive: Boolean,
        pinGranted: Boolean,
        alertApps: Set<String>,
        blockSwitcher: Boolean,
        homeScreens: Set<String>,
        allowed: (String) -> Boolean,
    ): Boolean =
        decider.decide(foreground, foregroundClass, underneath, ownPackage, true, callActive, allowed) == GuardAction.BLOCK &&
            foreground != null &&
            !AlertSettingsPass.allows(pinGranted, foreground, foregroundClass, alertApps) &&
            !AppSwitcher.allows(blockSwitcher, foreground, foregroundClass, homeScreens)
}

/** Fires at most once per [cooldownMs] for the same package (the block brings Home up; don't loop). */
class GuardThrottle(private val cooldownMs: Long = 1_500L) {
    private var lastPkg: String? = null
    private var lastAt = 0L

    fun shouldFire(pkg: String, now: Long): Boolean {
        if (pkg == lastPkg && now - lastAt in 0 until cooldownMs) return false
        lastPkg = pkg
        lastAt = now
        return true
    }

    fun reset() {
        lastPkg = null
        lastAt = 0L
    }
}

/**
 * Current foreground activity from UsageStats ACTIVITY_RESUMED events, fed in time order. Polls
 * overlap, so an event older than the last applied one is ignored. [underneath] is the last
 * foreground package that was not a [PassThrough] dialog. Memory only (DESIGN D7).
 */
class ForegroundTracker {
    var current: String? = null
        private set
    var currentClass: String? = null
        private set
    var underneath: String? = null
        private set
    private var lastTs = Long.MIN_VALUE

    /**
     * Start of one poll. Ordering is enforced only WITHIN a poll: UsageStats timestamps are wall
     * clock, and a child who moves the clock back must not make every later event look "older"
     * and blind the guard. The previous foreground is kept if the new window has no event.
     */
    fun startBatch() {
        lastTs = Long.MIN_VALUE
    }

    fun onResumed(pkg: String?, timestampMs: Long, cls: String? = null) {
        if (pkg.isNullOrBlank() || timestampMs < lastTs) return
        current = pkg
        currentClass = cls
        if (!PassThrough.isDialog(pkg, cls)) underneath = pkg
        lastTs = timestampMs
    }

    fun clear() {
        current = null
        currentClass = null
        underneath = null
        lastTs = Long.MIN_VALUE
    }
}

/**
 * "Never act while a call is active or ringing" without READ_PHONE_STATE (not in the permission
 * baseline): AudioManager's mode. Anything but MODE_NORMAL (0) — ringtone, in call, VoIP, call
 * screening, unknown — counts as a call, so the guard errs on the side of not acting.
 */
object CallState {
    const val AUDIO_MODE_NORMAL: Int = 0
    fun isCallActive(audioMode: Int): Boolean = audioMode != AUDIO_MODE_NORMAL
}

/**
 * Which stretch of usage events one guard poll reads. The first poll (and any poll after the wall
 * clock went backwards, or after a long gap) reads the full window; every other poll reads only
 * what is new plus an overlap, so the guard can look several times a second without re-reading
 * ten seconds of events each time. Pure: the clock is passed in.
 */
object PollWindow {
    const val FULL_MS: Long = 10_000L
    const val OVERLAP_MS: Long = 2_000L

    fun begin(lastEndMs: Long, nowMs: Long): Long {
        val full = nowMs - FULL_MS
        if (lastEndMs <= 0L || lastEndMs > nowMs) return full // first poll, or the clock moved back
        return maxOf(full, lastEndMs - OVERLAP_MS)
    }
}
