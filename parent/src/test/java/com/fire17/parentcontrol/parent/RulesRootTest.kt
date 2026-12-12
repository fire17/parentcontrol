package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.core.ZoneTime
import com.fire17.parentcontrol.parent.logic.BarKind
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.ChildV2
import com.fire17.parentcontrol.parent.logic.DayPart
import com.fire17.parentcontrol.parent.logic.DaySummary
import com.fire17.parentcontrol.parent.logic.RoutineRef
import com.fire17.parentcontrol.parent.logic.RulesKnown
import com.fire17.parentcontrol.parent.logic.RulesRootState
import com.fire17.parentcontrol.parent.logic.RulesSupport
import com.fire17.parentcontrol.parent.logic.RulesWaiting
import com.fire17.parentcontrol.parent.logic.StripBar
import com.fire17.parentcontrol.parent.logic.WaitPlace
import com.fire17.parentcontrol.parent.logic.WeekStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The Rules root's decisions (PARENT-V2-DESIGN §5.2): the week strip, the summary lines, the waiting line, the states. */
class RulesRootTest {
    private val L = Access.LOCKED
    private val O = Access.OPEN
    private val SUN = 7; private val MON = 1; private val FRI = 5; private val SAT = 6

    private fun w(id: String, days: Set<Int>, from: Int, to: Int, change: Change = Change(others = L)) = Weekly(id, id, days, from, to, change)
    private fun h(hour: Int, min: Int = 0) = hour * 60 + min
    private fun rules(weekly: List<Weekly> = emptyList(), base: Base = Base(L, Calls.ANYONE)) =
        Rules(rev = 3, baseRev = 3, setBy = "", ts = 0, base = base, weekly = weekly)

    // ------------------------------------------------------------ the week strip

    @Test fun rows_run_sunday_first_like_the_week_is_read() {
        assertEquals(listOf(SUN, MON, 2, 3, 4, FRI, SAT), WeekStrip.ROWS)
        assertEquals(0, WeekStrip.row(SUN)); assertEquals(6, WeekStrip.row(SAT))
    }

    @Test fun a_routine_inside_one_day_is_one_bar_per_day_at_its_fractions() {
        val bars = WeekStrip.bars(listOf(w("hw", setOf(SUN, MON), h(16), h(18))))
        assertEquals(listOf(StripBar(0, 16 / 24f, 18 / 24f, BarKind.SOLID, "hw"), StripBar(1, 16 / 24f, 18 / 24f, BarKind.SOLID, "hw")), bars)
    }

    @Test fun a_routine_crossing_midnight_continues_on_the_next_row() {
        val bars = WeekStrip.bars(listOf(w("sleep", setOf(MON), h(21, 30), h(7))))
        assertEquals(2, bars.size)
        assertEquals(StripBar(1, h(21, 30) / 1440f, 1f, BarKind.SOLID, "sleep", continues = true), bars[0])
        assertEquals(StripBar(2, 0f, h(7) / 1440f, BarKind.SOLID, "sleep", continued = true), bars[1])
    }

    @Test fun saturday_night_continues_on_sunday_the_week_wraps() {
        val bars = WeekStrip.bars(listOf(w("late", setOf(SAT), h(22), h(2))))
        assertEquals(setOf(6 to false, 0 to true), bars.map { it.row to it.continued }.toSet())
    }

    @Test fun ending_exactly_at_midnight_has_no_empty_continuation() {
        val bars = WeekStrip.bars(listOf(w("eve", setOf(MON), h(20), 0)))
        assertEquals(listOf(StripBar(1, h(20) / 1440f, 1f, BarKind.SOLID, "eve")), bars)
    }

    @Test fun from_equal_to_is_twenty_four_hours_from_its_start() {
        val all = WeekStrip.bars(listOf(w("day", setOf(MON), 0, 0)))
        assertEquals(listOf(StripBar(1, 0f, 1f, BarKind.SOLID, "day")), all)
        val shifted = WeekStrip.bars(listOf(w("d6", setOf(MON), h(6), h(6))))
        assertEquals(listOf(StripBar(1, 0.25f, 1f, BarKind.SOLID, "d6", continues = true), StripBar(2, 0f, 0.25f, BarKind.SOLID, "d6", continued = true)), shifted)
    }

    @Test fun a_routine_that_takes_anything_away_is_solid_one_that_only_opens_is_outlined() {
        assertEquals(BarKind.SOLID, WeekStrip.kind(Change(others = L)))
        assertEquals(BarKind.SOLID, WeekStrip.kind(Change(calls = Calls.PARENTS)))
        assertEquals(BarKind.SOLID, WeekStrip.kind(Change(others = O, apps = listOf(AppAccess("com.example.video", L)))))
        assertEquals(BarKind.OUTLINED, WeekStrip.kind(Change(apps = listOf(AppAccess("com.example.video", O)))))
        assertEquals(BarKind.OUTLINED, WeekStrip.kind(Change(others = O, calls = Calls.ANYONE)))
    }

    @Test fun bars_are_sorted_by_row_and_outlined_first_so_solid_is_drawn_on_top() {
        val bars = WeekStrip.bars(listOf(
            w("lock", setOf(MON), h(10), h(12)),
            w("open", setOf(MON, SUN), h(11), h(13), Change(apps = listOf(AppAccess("com.example.video", O)))),
        ))
        assertEquals(listOf(0 to "open", 1 to "open", 1 to "lock"), bars.map { it.row to it.routineId })
        assertTrue(bars.all { it.start < it.end && it.start >= 0f && it.end <= 1f })
    }

    @Test fun no_routines_no_bars() {
        assertEquals(emptyList<StripBar>(), WeekStrip.bars(emptyList()))
    }

    @Test fun now_is_placed_in_the_rules_zone() {
        val z = ZoneId.of("Asia/Jerusalem")
        // T0 = Wednesday 2026-12-02 10:26:40 in Jerusalem: row 3 (Sun, Mon, Tue, Wed), 10:26.
        val n = WeekStrip.now(T0, z)
        assertEquals(3, n.row)
        assertEquals(h(10, 26) / 1440f, n.at, 1e-6f)
        // The same instant in another zone is another place: the routines are written in the rules' zone.
        val t = ZoneTime.instant(LocalDate.of(2026, 12, 5), h(23, 30), z) // Saturday 23:30 in Jerusalem
        assertEquals(6, WeekStrip.now(t, z).row)
        assertEquals(0, WeekStrip.now(t, ZoneId.of("Asia/Tokyo")).row) // already Sunday there
    }

    @Test fun the_view_draws_rules_weekly_alone() {
        val r = rules(listOf(w("hw", setOf(SUN), h(16), h(18))))
        val v = WeekStrip.of(r, T0)
        assertEquals(1, v.bars.size)
        assertEquals(3, v.now!!.row)
        assertNull(WeekStrip.of(r, null).now)
    }

    // ------------------------------------------------------------ the summary (R3)

    @Test fun partial_counts_open_apps_and_open_apps_with_a_time() {
        val b = Base(L, Calls.ANYONE, listOf(AppCard("a.one", O), AppCard("a.two", O, minutes = 45, resetAt = 0),
            AppCard("a.three", O, minutes = 90), AppCard("a.four", L)))
        val s = DaySummary.of(PassiveRules(base = b))
        assertEquals(Mode.PARTIAL, s.mode)
        assertTrue(s.othersLocked)
        assertEquals(listOf(DayPart.OPEN to 3, DayPart.TIMED to 2), s.parts)
    }

    @Test fun a_locked_app_keeps_its_timer_but_it_does_not_count() {
        val b = Base(L, Calls.ANYONE, listOf(AppCard("a.one", O), AppCard("a.two", L, minutes = 45)))
        assertEquals(listOf(DayPart.OPEN to 1), DaySummary.of(PassiveRules(base = b)).parts)
    }

    @Test fun full_with_timers_names_only_the_timed_apps() {
        val b = Base(O, Calls.ANYONE, listOf(AppCard("a.one", O, minutes = 30)))
        val s = DaySummary.of(PassiveRules(base = b))
        assertEquals(Mode.FULL, s.mode)
        assertEquals(false, s.othersLocked)
        assertEquals(listOf(DayPart.TIMED_APPS to 1), s.parts)
    }

    @Test fun every_other_app_open_with_locked_exceptions_is_a_custom_day() {
        val b = Base(O, Calls.ANYONE, listOf(AppCard("a.one", L), AppCard("a.two", L), AppCard("a.three", O, minutes = 20)))
        val s = DaySummary.of(PassiveRules(base = b))
        assertNull(s.mode)
        // "2 apps locked · 1 app with a daily time": the timed app is NOT one of the locked ones, so it is named in full.
        assertEquals(listOf(DayPart.LOCKED to 2, DayPart.TIMED_APPS to 1), s.parts)
    }

    @Test fun a_timed_app_after_locked_ones_is_named_in_full_because_it_is_not_one_of_them() {
        // Every other app open: the locked exceptions and the timed (open) apps are different apps, so "n of them" would lie.
        val oneEach = Base(O, Calls.ANYONE, listOf(AppCard("a.one", L), AppCard("a.two", O, minutes = 30)))
        assertEquals(listOf(DayPart.LOCKED to 1, DayPart.TIMED_APPS to 1), DaySummary.of(PassiveRules(base = oneEach)).parts)
        // Every other app locked: the timed apps ARE among the open exceptions, so "n of them" is true.
        val open = Base(L, Calls.ANYONE, listOf(AppCard("a.one", O), AppCard("a.two", O, minutes = 30)))
        assertEquals(listOf(DayPart.OPEN to 2, DayPart.TIMED to 1), DaySummary.of(PassiveRules(base = open)).parts)
    }

    @Test fun limited_and_plain_full_have_no_second_line() {
        assertEquals(emptyList<Pair<DayPart, Int>>(), DaySummary.of(PassiveRules(base = Base(L, Calls.PARENTS))).parts)
        assertEquals(Mode.LIMITED, DaySummary.of(PassiveRules(base = Base(L, Calls.PARENTS))).mode)
        assertEquals(emptyList<Pair<DayPart, Int>>(), DaySummary.of(PassiveRules(base = Base(O, Calls.ANYONE))).parts)
    }

    // ------------------------------------------------------------ the waiting line

    @Test fun a_change_to_the_routines_alone_waits_under_the_strip() {
        val r = rules()
        val draft = PassiveRules.of(r).copy(weekly = listOf(w("hw", setOf(SUN), h(16), h(18))))
        assertEquals(WaitPlace.WEEK, RulesWaiting.place(r, draft))
    }

    @Test fun a_change_to_the_day_or_to_both_waits_under_the_summary() {
        val r = rules()
        val day = PassiveRules.of(r).copy(base = Base(O, Calls.ANYONE))
        assertEquals(WaitPlace.DAY, RulesWaiting.place(r, day))
        assertEquals(WaitPlace.DAY, RulesWaiting.place(r, day.copy(weekly = listOf(w("hw", setOf(SUN), h(16), h(18))))))
        // Nothing differs any more (e.g. the kid already has it): never "the week".
        assertEquals(WaitPlace.DAY, RulesWaiting.place(r, PassiveRules.of(r)))
    }

    // ------------------------------------------------------------ states and routes

    @Test fun states_follow_the_child() {
        assertEquals(RulesRootState.EMPTY, RulesRootState.of(null))
        val none = Child("c1", "נועה", "node")
        assertEquals(RulesRootState.NO_STATE, RulesRootState.of(none))
        val v2 = none.copy(v2 = ChildV2(support = RulesSupport.V2, known = RulesKnown(rules(), timeOk = true)))
        assertEquals(RulesRootState.V2, RulesRootState.of(v2))
        // v2 support said, but nothing known yet: not v2 (nothing to draw from).
        assertEquals(RulesRootState.NO_STATE, RulesRootState.of(none.copy(v2 = ChildV2(support = RulesSupport.V2))))
    }

    @Test fun a_routine_ref_survives_the_round_trip() {
        val id = "0b6f3a3e-8a9e-4a33-9d1f-6e2a8f1c2d3e"
        assertEquals(id to "homework", RoutineRef.decode(RoutineRef.encode(id, "homework")))
        assertEquals(id to "+new", RoutineRef.decode(RoutineRef.encode(id, "+new")))
        assertNull(RoutineRef.decode("nothing"))
        assertNull(RoutineRef.decode("/x"))
        assertNull(RoutineRef.decode("c1/"))
    }
}
