package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.Weekly
import java.time.Instant
import java.time.ZoneId

/*
 * The Rules tab's root (PARENT-V2-DESIGN §5.2, slice 4), as pure decisions (tested). The composables in
 * ui2/RulesRoot.kt only draw what these return. Nothing here sends anything or knows anything about usage:
 * it restates the rules the parents wrote.
 */

/** What the Rules root shows for the chosen child (the states table of §5.2). */
enum class RulesRootState {
    /** No child connected: one line. */
    EMPTY,

    /** A rules-v2 phone: the summary, the week strip, the routines. */
    V2,

    /** An older kid app (rules v1 state known): the "choose apps" door, the update line instead of the week. */
    OLDER,

    /** Nothing read from the child's phone yet. */
    NO_STATE;

    companion object {
        fun of(child: Child?): RulesRootState = when {
            child == null -> EMPTY
            child.v2.isV2 -> V2
            child.known != null -> OLDER
            else -> NO_STATE
        }
    }
}

// ------------------------------------------------------------------------------------ R3: the summary

/** One part of the summary's second line. */
enum class DayPart {
    /** n apps open while every other app is locked (`wk_sum_open*`). */
    OPEN,

    /** n apps locked while every other app is open (`wk_sum_locked*`). */
    LOCKED,

    /** n of them with a daily time: only after OPEN (the timed apps ARE among the open ones). */
    TIMED,

    /** n apps with a daily time, named in full: alone, or after LOCKED (they are not among the locked ones). */
    TIMED_APPS,
}

/**
 * The normal day in two lines. Line 1: [mode] (null = a custom day) and whether every other app is locked.
 * Line 2: [parts] in order, each with its count; empty = no second line. Only the apps that differ from
 * "every other app" are counted, so "5 apps open" always means five exceptions to a locked day.
 */
data class DaySummary(val mode: Mode?, val othersLocked: Boolean, val parts: List<Pair<DayPart, Int>>) {
    companion object {
        fun of(p: PassiveRules): DaySummary {
            val b = p.base
            val exceptions = b.apps.count { it.access != b.others }
            // A daily time counts only on an open app (a locked app keeps its timer for later, unused).
            val timed = b.apps.count { it.access == Access.OPEN && it.minutes != null }
            val parts = ArrayList<Pair<DayPart, Int>>()
            if (exceptions > 0) parts += (if (b.others == Access.LOCKED) DayPart.OPEN else DayPart.LOCKED) to exceptions
            if (timed > 0) parts += (if (parts.firstOrNull()?.first == DayPart.OPEN) DayPart.TIMED else DayPart.TIMED_APPS) to timed
            return DaySummary(RulesPresets.matching(p), b.others == Access.LOCKED, parts)
        }
    }
}

// ------------------------------------------------------------------------------------ waiting

/** Where the waiting line goes: under the summary (the normal day) or under the strip (the week). */
enum class WaitPlace { DAY, WEEK }

object RulesWaiting {
    /**
     * Only the routines differ from what is in force → WEEK; anything else (the day, the look, the numbers,
     * or both) → DAY. One waiting change is one line with one "cancel", never two.
     */
    fun place(inForce: Rules, draft: PassiveRules): WaitPlace =
        if (PassiveRules.of(inForce).copy(weekly = draft.weekly) == draft && inForce.weekly != draft.weekly) WaitPlace.WEEK else WaitPlace.DAY
}

// ------------------------------------------------------------------------------------ R6: the week strip

/** Solid = the routine takes something away (locks); outlined = it only opens. Told by shape, not by hue. */
enum class BarKind { SOLID, OUTLINED }

/**
 * One bar on one row of the strip. [row] 0..6 in [WeeklyEdit.DAY_ORDER] (Sunday first). [start] < [end],
 * both fractions of the day (0 = 00:00, 1 = 24:00). [continued] = the part after midnight of a routine that
 * started the day before; [continues] = it goes on after midnight on the next row. Those ends are drawn square.
 */
data class StripBar(
    val row: Int, val start: Float, val end: Float, val kind: BarKind, val routineId: String,
    val continued: Boolean = false, val continues: Boolean = false,
)

/** The present: its row and its place along the day. */
data class StripNow(val row: Int, val at: Float)

data class WeekStripView(val bars: List<StripBar>, val now: StripNow?)

object WeekStrip {
    /** Rows, top to bottom: the days in the order an Israeli week is read. */
    val ROWS: List<Int> = WeeklyEdit.DAY_ORDER

    private const val DAY: Float = RulesLimits.MINUTES_PER_DAY.toFloat()

    fun row(isoDay: Int): Int = ROWS.indexOf(isoDay)

    fun kind(c: Change): BarKind = if (c.restrictsAnything()) BarKind.SOLID else BarKind.OUTLINED

    /**
     * The bars of [weekly] (rules.weekly alone), sorted by row then start; outlined before solid at the same
     * place, so a solid bar is drawn on top. A routine with `to <= from` belongs to the day it starts and
     * continues on the next row (Saturday continues on Sunday, the week wraps); `to == from` is 24 hours.
     */
    fun bars(weekly: List<Weekly>): List<StripBar> {
        val out = ArrayList<StripBar>()
        for (w in weekly) {
            val k = kind(w.change)
            for (d in w.days) {
                val r = row(d)
                if (r < 0) continue
                if (w.to > w.from) {
                    out += StripBar(r, w.from / DAY, w.to / DAY, k, w.id)
                } else {
                    out += StripBar(r, w.from / DAY, 1f, k, w.id, continues = w.to > 0)
                    if (w.to > 0) out += StripBar((r + 1) % ROWS.size, 0f, w.to / DAY, k, w.id, continued = true)
                }
            }
        }
        return out.sortedWith(compareBy<StripBar>({ it.row }, { it.kind != BarKind.OUTLINED }, { it.start }, { it.routineId }))
    }

    /** [now] (this phone's clock) placed in [zone], the zone the routines are written in. */
    fun now(now: Long, zone: ZoneId): StripNow {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        return StripNow(row(t.dayOfWeek.value), (t.hour * 60 + t.minute) / DAY)
    }

    fun of(rules: Rules, now: Long?): WeekStripView = WeekStripView(bars(rules.weekly), now?.let { now(it, rules.zone) })
}

// ------------------------------------------------------------------------------------ R7 / R8: which routine to open

/**
 * The route id of "open routine X of child C" ([routine] = a weekly id, or the editor's "new" marker), as one
 * string "C/X". Routine ids are `[a-z0-9]`, so the last '/' separates them.
 */
object RoutineRef {
    fun encode(childId: String, routine: String): String = "$childId/$routine"

    fun decode(s: String): Pair<String, String>? {
        val i = s.lastIndexOf('/')
        if (i <= 0 || i == s.length - 1) return null
        return s.substring(0, i) to s.substring(i + 1)
    }
}
