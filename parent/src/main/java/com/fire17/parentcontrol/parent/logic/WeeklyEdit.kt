package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RuleIds
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.core.WireFormatException

/*
 * The weekly schedule editor ("Weekly", RULES-V2 §4.4), as pure functions over [PassiveRules] (tested).
 * A "routine" (שגרה) is one weekly window: a name the child sees, days, from, to, and what changes
 * inside it (every other app, calls, single apps). The draft is edited locally and sent with ONE save
 * (set_rules, compare-and-swap on baseRev), exactly like "apps and time".
 *
 * Overlapping routines are allowed (§5 step 3: where they disagree, LOCKED wins); the editor only says so.
 * Nothing here knows anything about the child's usage.
 */

/** What the parent is editing: one routine. [id] null = a new one (an id is made when it is checked). */
data class WindowForm(
    val id: String?,
    val name: String,
    val days: Set<Int>,
    val from: Int,
    val to: Int,
    val others: Access?,
    val calls: Calls?,
    /** Apps named in this routine, in the order the parent named them. */
    val apps: List<AppAccess> = emptyList(),
) {
    fun named(pkg: String): Access? = apps.firstOrNull { it.pkg == pkg }?.access
}

/** Why a routine cannot be kept yet (strings `wk_err_*`). */
enum class WeeklyProblem { NAME_EMPTY, NAME_TOO_LONG, NAME_INVALID, NO_DAYS, NOTHING_CHANGES, TOO_MANY, TOO_MANY_APPS, INVALID }

sealed interface WeeklyCheck {
    data class Ok(val weekly: Weekly) : WeeklyCheck
    data class Bad(val problems: List<WeeklyProblem>) : WeeklyCheck
}

object WeeklyEdit {
    const val MINUTES_PER_DAY: Int = RulesLimits.MINUTES_PER_DAY
    private const val MINUTES_PER_WEEK: Int = 7 * MINUTES_PER_DAY

    /** Minute steps of the time stepper. */
    const val MINUTE_STEP: Int = 5

    /** Days in the order an Israeli week is read: Sunday first (ISO 7), then Monday (1) … Saturday (6). */
    val DAY_ORDER: List<Int> = listOf(7, 1, 2, 3, 4, 5, 6)

    /** Quick day sets: school days (Sun–Thu), every day, the weekend (Fri–Sat). */
    val SCHOOL_DAYS: Set<Int> = setOf(7, 1, 2, 3, 4)
    val EVERY_DAY: Set<Int> = (1..7).toSet()
    val WEEKEND: Set<Int> = setOf(5, 6)

    /** A new routine: school days 16:00–18:00, every other app locked. The parent names it. */
    fun blank(): WindowForm = WindowForm(null, "", SCHOOL_DAYS, 16 * 60, 18 * 60, Access.LOCKED, null)

    fun of(w: Weekly): WindowForm = WindowForm(w.id, w.name, w.days, w.from, w.to, w.change.others, w.change.calls, w.change.apps)

    fun canAdd(p: PassiveRules): Boolean = p.weekly.size < RulesLimits.MAX_WEEKLY

    // ------------------------------------------------------------ day / time maths

    /** Length in minutes. `to <= from` crosses midnight (the routine belongs to the day it STARTS); `to == from` = 24 hours. */
    fun durationMin(from: Int, to: Int): Int = if (to > from) to - from else to + MINUTES_PER_DAY - from

    /** Ends the next day (strictly crosses midnight; `to == from` is "all day", see [isAllDay]). */
    fun crossesMidnight(from: Int, to: Int): Boolean = to < from

    fun isAllDay(from: Int, to: Int): Boolean = to == from

    /**
     * [m] moved by [hours] and [minutes], wrapping around the day (23:55 + 5 min = 00:00). A minute step
     * also lands on the [MINUTE_STEP] grid (07:03 + 5 min = 07:05), so odd times set elsewhere tidy up.
     */
    fun step(m: Int, hours: Int = 0, minutes: Int = 0): Int {
        if (minutes == 0) return Math.floorMod(m + hours * 60, MINUTES_PER_DAY)
        val onGrid = m - Math.floorMod(m, MINUTE_STEP)
        // Off the grid, the first step back only lands on the grid (07:03 − 5 min = 07:00).
        val back = if (minutes < 0 && onGrid != m) MINUTE_STEP else 0
        return Math.floorMod(onGrid + hours * 60 + minutes + back, MINUTES_PER_DAY)
    }

    fun toggleDay(f: WindowForm, day: Int): WindowForm {
        require(day in 1..7) { "day out of range" }
        return f.copy(days = if (day in f.days) f.days - day else f.days + day)
    }

    /**
     * Runs of consecutive days in Sunday-first order, as (first, last) ISO days: Sun–Thu = [(7, 4)],
     * Sun, Tue = [(7, 7), (2, 2)]. Empty days → empty list. Every day → one run (7, 6).
     */
    fun dayRuns(days: Set<Int>): List<Pair<Int, Int>> {
        val runs = mutableListOf<Pair<Int, Int>>()
        var start: Int? = null
        var prev: Int? = null
        for (d in DAY_ORDER) {
            if (d in days) { if (start == null) start = d; prev = d }
            else if (start != null) { runs += start to prev!!; start = null }
        }
        if (start != null) runs += start to prev!!
        return runs
    }

    /** Minute-of-week intervals [start, end) of a routine (Sunday 00:00 = 0). An interval may run past the week's end. */
    private fun intervals(days: Set<Int>, from: Int, to: Int): List<IntRange> {
        val len = durationMin(from, to)
        return days.map { d -> val s = DAY_ORDER.indexOf(d) * MINUTES_PER_DAY + from; s until s + len }
    }

    private fun meet(a: IntRange, b: IntRange): Boolean {
        // Compare on a circle of one week: shift b by -1, 0, +1 week.
        for (k in -1..1) {
            val s = b.first + k * MINUTES_PER_WEEK
            val e = b.last + 1 + k * MINUTES_PER_WEEK
            if (a.first < e && s < a.last + 1) return true
        }
        return false
    }

    /** Two routines are on at the same time at least once a week (time-zone shifts ignored: this is a note, not a rule). */
    fun overlap(aDays: Set<Int>, aFrom: Int, aTo: Int, bDays: Set<Int>, bFrom: Int, bTo: Int): Boolean {
        val a = intervals(aDays, aFrom, aTo)
        val b = intervals(bDays, bFrom, bTo)
        return a.any { x -> b.any { y -> meet(x, y) } }
    }

    /** The OTHER routines in [p] that overlap [f] (allowed; the screen says that LOCKED wins where they disagree). */
    fun overlapping(p: PassiveRules, f: WindowForm): List<Weekly> =
        if (f.days.isEmpty()) emptyList()
        else p.weekly.filter { it.id != f.id && overlap(f.days, f.from, f.to, it.days, it.from, it.to) }

    // ------------------------------------------------------------ what changes

    fun setOthers(f: WindowForm, a: Access?): WindowForm = f.copy(others = a)

    fun setCalls(f: WindowForm, c: Calls?): WindowForm = f.copy(calls = c)

    /** Name [pkg] OPEN or LOCKED in this routine, or null = not named (it follows "every other app" here, if set). */
    fun setApp(f: WindowForm, pkg: String, a: Access?): WindowForm {
        val rest = f.apps.filterNot { it.pkg == pkg }
        if (a == null) return f.copy(apps = rest)
        val i = f.apps.indexOfFirst { it.pkg == pkg }
        val next = AppAccess(pkg, a)
        return f.copy(apps = if (i < 0) f.apps + next else f.apps.toMutableList().also { it[i] = next })
    }

    /** Apps that can be named: installed ones, minus the always-allowed system set (the dialer can never be locked). */
    fun nameable(apps: List<AppInfo>): List<AppInfo> =
        apps.filter { it.pkg !in AlwaysAllowed.SYSTEM_PACKAGES }.sortedWith(compareBy<AppInfo>({ it.label.ifBlank { it.pkg }.lowercase() }, { it.pkg }))

    fun changesSomething(f: WindowForm): Boolean = f.others != null || f.calls != null || f.apps.isNotEmpty()

    // ------------------------------------------------------------ check + build

    /** A fresh routine id ([a-z0-9]{1,16}) not used by any routine in [taken]; [gen] is retried on a clash. */
    fun newId(taken: Set<String>, gen: () -> String): String {
        repeat(64) { val id = gen(); if (RuleIds.isWindowId(id) && id !in taken) return id }
        error("could not make a fresh routine id")
    }

    /**
     * Every problem with [f] as a routine of [p] (empty = fine). A new routine counts against
     * [RulesLimits.MAX_WEEKLY]; an edited one does not.
     */
    fun problems(p: PassiveRules, f: WindowForm): List<WeeklyProblem> {
        val out = mutableListOf<WeeklyProblem>()
        val name = f.name.trim()
        when {
            name.isEmpty() -> out += WeeklyProblem.NAME_EMPTY
            name.length > RulesLimits.MAX_WINDOW_NAME_LEN -> out += WeeklyProblem.NAME_TOO_LONG
            name.any { it.isISOControl() } -> out += WeeklyProblem.NAME_INVALID
        }
        if (f.days.isEmpty() || f.days.any { it !in 1..7 }) out += WeeklyProblem.NO_DAYS
        if (!changesSomething(f)) out += WeeklyProblem.NOTHING_CHANGES
        if (f.apps.size > RulesLimits.MAX_CHANGE_APPS) out += WeeklyProblem.TOO_MANY_APPS
        val isNew = f.id == null || p.weekly.none { it.id == f.id }
        if (isNew && !canAdd(p)) out += WeeklyProblem.TOO_MANY
        return out
    }

    /** [f] as a [Weekly] (a new one gets an id from [gen]), or the problems. Never throws. */
    fun check(p: PassiveRules, f: WindowForm, gen: () -> String = OpIds::random): WeeklyCheck {
        val problems = problems(p, f)
        if (problems.isNotEmpty()) return WeeklyCheck.Bad(problems)
        return try {
            val id = f.id?.takeIf { RuleIds.isWindowId(it) } ?: newId(p.weekly.map { it.id }.toSet(), gen)
            val w = Weekly(id, f.name.trim(), f.days, f.from, f.to, Change(f.others, f.calls, f.apps))
            upsert(p, w) // the whole passive part must still be valid
            WeeklyCheck.Ok(w)
        } catch (e: WireFormatException) {
            WeeklyCheck.Bad(listOf(WeeklyProblem.INVALID))
        } catch (e: IllegalArgumentException) {
            WeeklyCheck.Bad(listOf(WeeklyProblem.INVALID))
        } catch (e: IllegalStateException) {
            WeeklyCheck.Bad(listOf(WeeklyProblem.INVALID))
        }
    }

    /** [p] with [w] in place of the routine with the same id, or added at the end. Throws if that breaks a limit. */
    fun upsert(p: PassiveRules, w: Weekly): PassiveRules {
        val i = p.weekly.indexOfFirst { it.id == w.id }
        val next = if (i < 0) p.weekly + w else p.weekly.toMutableList().also { it[i] = w }
        if (next.size > RulesLimits.MAX_WEEKLY) throw IllegalArgumentException("more than ${RulesLimits.MAX_WEEKLY} routines")
        return p.copy(weekly = next)
    }

    fun remove(p: PassiveRules, id: String): PassiveRules = p.copy(weekly = p.weekly.filterNot { it.id == id })

    /** Routines added, removed or changed between [base] and [draft], by id. */
    fun changedIds(base: PassiveRules, draft: PassiveRules): Set<String> {
        val a = base.weekly.associateBy { it.id }
        val b = draft.weekly.associateBy { it.id }
        return (a.keys + b.keys).filterTo(mutableSetOf()) { a[it] != b[it] }
    }

    fun changeCount(base: PassiveRules, draft: PassiveRules): Int = changedIds(base, draft).size

    /** Shown order: by start time, then name (stored order is kept on the wire). */
    fun sorted(ws: List<Weekly>): List<Weekly> = ws.sortedWith(compareBy<Weekly>({ it.from }, { it.name }, { it.id }))
}
