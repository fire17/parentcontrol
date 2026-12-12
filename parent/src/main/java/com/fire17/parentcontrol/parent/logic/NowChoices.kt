package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.Rules

/*
 * The "right now" choices as values (PARENT-V2-DESIGN §5.1 H6/H7). MOVED, not rewritten, out of the old RightNow
 * (ui/RulesUi.kt): the same expressions, so the old rows and the v2 sheets build exactly the same NowAction for the
 * same choice. Each choice is still ONE `act` (or `actLater`) sent by the caller behind the app lock.
 */
object NowChoices {
    /** The localized names the actions carry (rn_name_lock, rn_name_calls, rn_name_open with "%s", rl_name_later). */
    data class Names(val lock: String, val calls: String, val openFmt: String, val later: String)

    /** "Lock everything": 30 min, 60 min, until I end it (null). */
    val LOCK_MINUTES: List<Int?> = listOf(30, 60, null)

    /** "Open one app": 15, 30, 60 min. */
    val OPEN_MINUTES: List<Int> = listOf(15, 30, 60)

    fun lock(n: Names, minutes: Int?): NowAction = NowAction.LockAll(n.lock, forMin = minutes)

    /** "Calls only": until the next 07:00 in the rules' zone, or until I end it (null). */
    fun callsUntil(rules: Rules, now: Long): List<Long?> = listOf(NowOps.nextAt(rules, 7 * 60, now), null)

    fun calls(n: Names, untilAt: Long?): NowAction = NowAction.CallsOnly(n.calls, untilAt = untilAt)

    fun open(n: Names, app: AppInfo, minutes: Int): NowAction =
        NowAction.OpenApp(n.openFmt.replace("%s", app.label.ifBlank { app.pkg }), app.pkg, minutes)

    fun end(once: Once): NowAction = NowAction.End(once.id)

    /** The name a "start later" form is sent with ([pick] = the app picked in "open one app", if any). */
    fun laterName(f: LaterForm, n: Names, pick: AppInfo?): String = when (f.kind) {
        LaterKind.LOCK -> if (f.day == StartDay.NOW) n.lock else n.later
        LaterKind.CALLS -> n.calls
        LaterKind.OPEN -> n.openFmt.replace("%s", pick?.takeIf { it.pkg == f.pkg }?.label?.ifBlank { null } ?: f.pkg ?: "")
    }
}

/**
 * §5.1: on a quiet day Home shows no H7 (the active and scheduled list). Quiet = nothing active, nothing scheduled
 * for later, no "right now" act still on its way, and no normal-day change still waiting for the phone.
 */
object QuietDay {
    fun of(rules: Rules, v: ChildV2, now: Long): Boolean =
        LaterEdit.rows(rules, now).isEmpty() && v.acts.isEmpty() && v.pending == null
}
