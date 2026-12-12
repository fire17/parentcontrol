package com.fire17.parentcontrol.parent.logic

/**
 * What the phone may do with Google Play services (the watch link) on each event. Pure, tested; WearLink
 * and the settings page do ONLY what [act] returns.
 *
 * RULE: with the one-tap switch off the v2 app behaves exactly as today, and today it never touches Play
 * services. So while off: NOTHING, for every event. The ONE exception: after the parent turned the switch
 * OFF, "0||-" is written ONCE so a watch that was showing buttons stops. Whether that write is still owed
 * comes from the SETTINGS FILE ([offOwed]: set by the switch going on → off, cleared by that one write or by
 * turning it on again), not from process memory, so it also works when the process died while on.
 */
object WearGate {
    enum class Event {
        /** The app process started (the watch link was installed). */
        APP_START,
        /** The parent changed a one-tap setting (switch, buttons, child). */
        SETTINGS_CHANGED,
        /** The children's data changed (a mode reached the phone, a lock started or ended). */
        VAULT_CHANGED,
        /** A one-tap was applied (watch or widget), whatever its outcome (OFF included). */
        AFTER_TAP,
        /** The "watch and one tap" page was opened (or its switch flipped while it is open). */
        PAGE_OPENED,
    }

    enum class Do {
        NOTHING,
        /** Write the state item (buttons, mode, on) and keep watching for changes. */
        SEND_STATE,
        /** Write "0||-" once, stop watching, clear [offOwed]. */
        SEND_OFF_ONCE,
        /** Ask Play services whether a watch is connected (the settings page's line). */
        ASK_CONNECTED,
    }

    fun act(event: Event, on: Boolean, offOwed: Boolean): Do = when {
        on && event == Event.PAGE_OPENED -> Do.ASK_CONNECTED
        on -> Do.SEND_STATE
        // Off: the owed "off" goes out on the first event that is not just looking at the page.
        offOwed && event != Event.PAGE_OPENED -> Do.SEND_OFF_ONCE
        else -> Do.NOTHING
    }

    /** The "off" write is owed after on → off; turning it on again (or that one write) clears it. */
    fun offOwedAfterSwitch(wasOn: Boolean, nowOn: Boolean, owedBefore: Boolean): Boolean = when {
        nowOn -> false
        wasOn -> true
        else -> owedBefore
    }
}
