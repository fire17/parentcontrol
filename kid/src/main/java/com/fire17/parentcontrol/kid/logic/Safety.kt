package com.fire17.parentcontrol.kid.logic

/**
 * System apps that show government emergency alerts (cell broadcast: in Israel also the Home Front
 * Command's national alerts).
 *
 * Whether the child sees them is the PARENT'S decision, not this app's (owner, 2026-12-02 17:28:
 * his child is frightened by them; he tells the child himself when needed). See [AlertChoice]:
 * hidden unless the parent switches them on. They are never paused in any case (KidOwner).
 *
 * The Android side also adds every package that holds the system-only permission for receiving
 * these broadcasts, so a phone maker's own alert app is covered too. The names below are the AOSP,
 * Google and Samsung ones as far as known; NOT verified on a device.
 */
object EmergencyAlerts {
    val KNOWN: Set<String> = setOf(
        "com.android.cellbroadcastreceiver",
        "com.android.cellbroadcastreceiver.module",
        "com.google.android.cellbroadcastreceiver",
        "com.android.cellbroadcastservice",
        "com.google.android.cellbroadcastservice",
        "com.sec.android.app.cmas",
    )

    /** Held only by system alert apps; used to find them on this phone. */
    const val SYSTEM_PERMISSION: String = "android.permission.RECEIVE_EMERGENCY_BROADCAST"
}

/**
 * The parent's switch for government emergency alerts on this phone. DEFAULT: hidden. Only a parent
 * can change it (same gate as the other parent switches: free before pairing, parent PIN after).
 */
object AlertChoice {
    /** Stored as "1" = show. Anything else, or an unreadable value, means hidden (the default). */
    const val SHOW = "1"
    fun decode(raw: String?): Boolean = raw == SHOW

    /** Shown → the alert apps join the always-allowed set (never covered, never closed). Hidden → nothing is added. */
    fun alwaysAllowedExtra(show: Boolean, alertApps: Set<String>): Set<String> = if (show) alertApps else emptySet()
}

/**
 * The phone's OWN wireless-emergency-alert settings screen: the only place where KINDS of alerts
 * (extreme, severe, child abduction / public assistance, tests...) can be switched on or off, sound
 * included. This app cannot tell kinds apart (it reads only the posting package; the kind is in the
 * notification itself) and cannot change those settings (system-only). It can only open the screen.
 *
 * AOSP (CellBroadcastReceiver AndroidManifest.xml, main): activity
 * `com.android.cellbroadcastreceiver.CellBroadcastSettings` is `android:exported="true"`, in the
 * module package `com.android.cellbroadcastreceiver.module`; Google builds ship it as
 * `com.google.android.cellbroadcastreceiver` (UNVERIFIED on a device). Other makers (Samsung) may
 * use another class: those simply do not resolve and the caller falls back to general Settings.
 */
object AlertSettingsScreen {
    const val ACTIVITY: String = "com.android.cellbroadcastreceiver.CellBroadcastSettings"

    /** Most likely to hold the screen first. */
    val PREFERRED: List<String> = listOf(
        "com.google.android.cellbroadcastreceiver",
        "com.android.cellbroadcastreceiver.module",
        "com.android.cellbroadcastreceiver",
    )

    /** Packages to try, in order: the preferred ones found on this phone, then the rest, sorted. */
    fun candidates(alertApps: Set<String>): List<String> =
        PREFERRED.filter { it in alertApps } + alertApps.filter { it !in PREFERRED && it.isNotBlank() }.sorted()
}

/**
 * Closing an alert app's notice when the parent keeps alerts hidden. Applies in EVERY mode,
 * including full; never on a released phone. Sees only the posting package name and whether the
 * item can be cleared, like [NotifRule].
 */
object AlertRule {
    fun hide(show: Boolean, released: Boolean, pkg: String?, alertApps: Set<String>, clearable: Boolean): Boolean =
        !show && !released && clearable && pkg != null && pkg in alertApps
}

/**
 * The phone's alert-settings screen is let through the block screen while the parent-PIN window is
 * open (a parent just pressed "open the phone's emergency alert settings"). Only that one screen of
 * an alert app, nothing else; without a PIN window it stays covered like the rest of the alert app.
 */
object AlertSettingsPass {
    fun allows(pinGranted: Boolean, pkg: String?, cls: String?, alertApps: Set<String>): Boolean =
        pinGranted && pkg != null && pkg in alertApps && cls == AlertSettingsScreen.ACTIVITY
}
