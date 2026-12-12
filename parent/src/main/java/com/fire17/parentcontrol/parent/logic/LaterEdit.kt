package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.ZoneTime
import java.time.LocalDate
import java.time.ZoneId

/*
 * "Start later" for the three "right now" actions (RULES-V2 §4.5, §11 step 7; owner 2026-12-02 14:44:
 * "exceptions on top: now or scheduled, a moment or a range, loosen OR tighten").
 *
 * Pure functions over the rules the kid last confirmed. A one-time change gets an absolute `from`
 * (today / tomorrow at HH:mm, 24h, 5-minute steps) and an absolute `until` (a length, or "until HH:mm"),
 * or no end. Start NOW keeps today's exact shape (`from = ARRIVAL`, `until = now + length`), so the
 * default path sends byte-for-byte what NowOps sends.
 *
 * Times are read in `rules.tz` (the parent's zone, §7), never the phone's default zone.
 * Nothing here reads or carries anything about the child's usage.
 */

/** Which of the three "right now" actions. */
enum class LaterKind { LOCK, CALLS, OPEN }

/** When it starts: now (default, as today), or today / tomorrow at [LaterForm.startMin] in the rules' zone. */
enum class StartDay { NOW, TODAY, TOMORROW }

/** How it ends. */
sealed interface LaterEnd {
    /** A length in minutes from the start (1..MAX_FOR_MIN). */
    data class For(val minutes: Int) : LaterEnd

    /** "Until HH:mm" ([minuteOfDay] in the rules' zone). Earlier than (or before) the start time = the next day. */
    data class Until(val minuteOfDay: Int) : LaterEnd

    /** Until a parent ends it. */
    object NoEnd : LaterEnd
}

/** What the parent chose in the "start later" form. [pkg] only for [LaterKind.OPEN]. */
data class LaterForm(
    val kind: LaterKind,
    val day: StartDay = StartDay.NOW,
    val startMin: Int = 0,
    val end: LaterEnd,
    val pkg: String? = null,
)

/** Why a change is refused (one plain sentence each, strings `rl_err_*`). Nothing is sent. */
enum class LaterProblem {
    /** The start time today has already passed. */
    START_PAST,

    /** "Until HH:mm" is the same moment as the start (or falls inside a DST gap right after it). */
    END_NOT_AFTER_START,

    /** A length over [RulesLimits.MAX_FOR_MIN] (or under 1). */
    TOO_LONG,

    /** [RulesLimits.MAX_ONCE] one-time changes are already on the phone or on their way. */
    TOO_MANY,

    /** "Open one app" without an app. */
    NO_APP,
}

/** The resolved times: [from] null = ARRIVAL (start now); [until] null = no end. */
sealed interface LaterPlan {
    data class Ok(val from: Long?, val until: Long?) : LaterPlan
    data class Refused(val problem: LaterProblem) : LaterPlan
}

/** One row of the "active and scheduled" list: [scheduled] = it has not started at the time asked. */
data class LaterRow(val once: Once, val scheduled: Boolean, val start: Long, val end: Long?)

object LaterEdit {
    const val MINUTE_STEP: Int = WeeklyEdit.MINUTE_STEP
    private const val MIN_MS = 60_000L

    /** Lengths offered per action (the same as today's quick choices, plus two hours for a scheduled lock). */
    fun lengths(kind: LaterKind): List<Int> = when (kind) {
        LaterKind.LOCK, LaterKind.CALLS -> listOf(30, 60, 120)
        LaterKind.OPEN -> listOf(15, 30, 60)
    }

    /**
     * The form when the parent opens "start later": the next whole hour in the rules' zone (tomorrow if
     * that is past midnight), ending after the first length; "calls only" ends at 07:00 as today.
     */
    fun begin(kind: LaterKind, rules: Rules, now: Long, pkg: String? = null): LaterForm {
        val zone = rules.zone
        val next = ZoneTime.nextAfter(now, nextHourMinute(now, zone), zone)
        val day = if (ZoneTime.date(next, zone) == ZoneTime.date(now, zone)) StartDay.TODAY else StartDay.TOMORROW
        val start = minuteOfDay(next, zone)
        val end = if (kind == LaterKind.CALLS) LaterEnd.Until(7 * 60) else LaterEnd.For(lengths(kind).first())
        return LaterForm(kind, day, start, end, pkg)
    }

    /** The default "until" time when the parent switches to "until HH:mm": one hour after the start. */
    fun defaultUntil(f: LaterForm, rules: Rules, now: Long): Int =
        Math.floorMod((if (f.day == StartDay.NOW) minuteOfDay(now, rules.zone) - Math.floorMod(minuteOfDay(now, rules.zone), MINUTE_STEP) else f.startMin) + 60, RulesLimits.MINUTES_PER_DAY)

    /** One-time changes on the phone that have not ended at [now], plus those still on their way to it. */
    fun count(rules: Rules, v: ChildV2?, now: Long): Int =
        rules.once.count { !it.hasEndedAt(now) } + (v?.acts.orEmpty().count { a ->
            when (val op = a.op) {
                is ActOp.AddOnce -> true
                is ActOp.Answer -> op.once != null
                else -> false
            }
        })

    /**
     * Resolves [f] at [now]. [inFlight] = [count] (live + on their way). Refused when: the start today has
     * passed; the end is not after the start; a length is over the limit; MAX_ONCE is reached; no app.
     */
    fun resolve(f: LaterForm, rules: Rules, now: Long, inFlight: Int): LaterPlan {
        if (f.kind == LaterKind.OPEN && f.pkg.isNullOrBlank()) return LaterPlan.Refused(LaterProblem.NO_APP)
        val end = f.end
        if (end is LaterEnd.For && end.minutes !in 1..RulesLimits.MAX_FOR_MIN) return LaterPlan.Refused(LaterProblem.TOO_LONG)
        val zone = rules.zone
        val plan: LaterPlan = if (f.day == StartDay.NOW) {
            // Exactly today's shape: ARRIVAL, an absolute end from this phone's clock.
            val until = when (end) {
                is LaterEnd.For -> now + end.minutes * MIN_MS
                is LaterEnd.Until -> NowOps.nextAt(rules, end.minuteOfDay, now)
                LaterEnd.NoEnd -> null
            }
            LaterPlan.Ok(null, until)
        } else {
            val date = startDate(f.day, now, zone)
            val from = ZoneTime.instant(date, f.startMin, zone)
            if (from <= now) return LaterPlan.Refused(LaterProblem.START_PAST)
            val until = when (end) {
                is LaterEnd.For -> from + end.minutes * MIN_MS
                is LaterEnd.Until -> {
                    if (end.minuteOfDay == f.startMin) return LaterPlan.Refused(LaterProblem.END_NOT_AFTER_START)
                    // Earlier than the start time = the next day ("21:00 until 07:00").
                    ZoneTime.instant(if (end.minuteOfDay > f.startMin) date else date.plusDays(1), end.minuteOfDay, zone)
                }
                LaterEnd.NoEnd -> null
            }
            if (until != null && until <= from) return LaterPlan.Refused(LaterProblem.END_NOT_AFTER_START)
            LaterPlan.Ok(from, until)
        }
        if (inFlight >= RulesLimits.MAX_ONCE) return LaterPlan.Refused(LaterProblem.TOO_MANY)
        return plan
    }

    /** What the change does: the same three shapes NowOps sends. */
    fun change(kind: LaterKind, pkg: String?): Change = when (kind) {
        LaterKind.LOCK -> Change(others = Access.LOCKED)
        LaterKind.CALLS -> Change(others = Access.LOCKED, calls = Calls.PARENTS)
        LaterKind.OPEN -> Change(apps = listOf(AppAccess(requireNotNull(pkg) { "no app" }, Access.OPEN)))
    }

    /**
     * The `act add_once` for [f], or null when it is refused (nothing is sent). [opId] is also the one-time
     * change's id. [name] is shown to the child (≤ 32 chars). [v] = the child's v2 state, for the MAX_ONCE count.
     */
    fun op(f: LaterForm, rules: Rules, v: ChildV2?, now: Long, opId: String, name: String): ActOp? {
        val p = resolve(f, rules, now, count(rules, v, now)) as? LaterPlan.Ok ?: return null
        val once = Once(opId, name.trim().take(RulesLimits.MAX_WINDOW_NAME_LEN), p.from, p.until, null, now, "", change(f.kind, f.pkg))
        return ActOp.AddOnce(opId, once)
    }

    /** The length kept with the pending change for "send again" after EXPIRED (as today: only a length). */
    fun forMin(f: LaterForm): Int? = (f.end as? LaterEnd.For)?.minutes

    /**
     * Everything on the phone that has not ended at [now]: scheduled ones (start in the future) and active
     * ones, sorted by start (then by arrival order). The kid's `from`/`until` are authoritative.
     */
    fun rows(rules: Rules, now: Long): List<LaterRow> =
        rules.once.withIndex().filterNot { it.value.hasEndedAt(now) }
            .sortedWith(compareBy({ it.value.from ?: now }, { it.index }))
            .map { (_, o) -> val start = o.from ?: now; LaterRow(o, start > now, start, o.end) }

    /** Which day [t] is relative to [now] in the rules' zone: 0 = today, 1 = tomorrow, else days apart. */
    fun dayOffset(rules: Rules, t: Long, now: Long): Long =
        java.time.temporal.ChronoUnit.DAYS.between(ZoneTime.date(now, rules.zone), ZoneTime.date(t, rules.zone))

    /**
     * The calm "clock not verified" line inside the form: whenever the kid's clock is not verified and the
     * line below "Right now" ([ClockNote]) is not already showing. A scheduled change always depends on time.
     */
    fun formClockNote(timeOk: Boolean, rules: Rules): Boolean = !timeOk && !ClockNote.show(timeOk, rules)

    // ------------------------------------------------------------ internals

    private fun startDate(day: StartDay, now: Long, zone: ZoneId): LocalDate =
        ZoneTime.date(now, zone).let { if (day == StartDay.TOMORROW) it.plusDays(1) else it }

    private fun minuteOfDay(t: Long, zone: ZoneId): Int =
        java.time.Instant.ofEpochMilli(t).atZone(zone).let { it.hour * 60 + it.minute }

    private fun nextHourMinute(now: Long, zone: ZoneId): Int = Math.floorMod((minuteOfDay(now, zone) / 60 + 1) * 60, RulesLimits.MINUTES_PER_DAY)
}
