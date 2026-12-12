package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.core.ZoneTime
import com.fire17.parentcontrol.parent.logic.NowView
import com.fire17.parentcontrol.parent.logic.NowView.Head
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Parent v2 Home: the state card's headline (PARENT-V2-DESIGN §5.1), incl. RULES-V2 §5 E2 and E5. */
class NowViewTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val wed = LocalDate.of(2026, 12, 2) // ISO 3
    private val thu = LocalDate.of(2026, 12, 3) // ISO 4
    private val fri = LocalDate.of(2026, 12, 4) // ISO 5
    private fun at(d: LocalDate, h: Int, m: Int = 0): Long = ZoneTime.instant(d, h * 60 + m, zone)

    private val partial = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.example.math", Access.OPEN)))
    private val full = Base(Access.OPEN, Calls.ANYONE, listOf(AppCard("com.example.video", Access.OPEN, minutes = 45)))
    private val limited = Base(Access.LOCKED, Calls.PARENTS, listOf(AppCard("com.example.math", Access.LOCKED)))
    private val custom = Base(Access.LOCKED, Calls.PARENTS, listOf(AppCard("com.example.math", Access.OPEN)))

    private fun rules(base: Base = partial, weekly: List<Weekly> = emptyList(), once: List<Once> = emptyList()) =
        Rules(rev = 7, baseRev = 3, setBy = "", ts = 0, base = base, weekly = weekly, once = once)

    private val lockAll = Change(others = Access.LOCKED)
    private val callsOnly = Change(others = Access.LOCKED, calls = Calls.PARENTS)
    private val openOne = Change(apps = listOf(AppAccess("com.example.video", Access.OPEN)))

    private fun once(id: String, name: String, from: Long, until: Long?, change: Change = lockAll, createdAt: Long = from) =
        Once(id, name, from, until, null, createdAt, "", change)

    private fun weekly(id: String, name: String, days: Set<Int>, from: Int, to: Int, change: Change = lockAll) =
        Weekly(id, name, days, from, to, change)

    // ---------------------------------------------------------------- 3. the normal day

    @Test fun normal_day_names_the_matching_preset_or_a_custom_day() {
        val t = at(thu, 10)
        assertEquals(NowView(Head.NormalDay(Mode.PARTIAL), null), NowView.of(rules(partial), t))
        assertEquals(Head.NormalDay(Mode.FULL), NowView.of(rules(full), t).head)
        assertEquals(Head.NormalDay(Mode.LIMITED), NowView.of(rules(limited), t).head)
        assertEquals(Head.NormalDay(null), NowView.of(rules(custom), t).head)
    }

    // ---------------------------------------------------------------- 1. one-time changes

    @Test fun a_started_lock_everything_is_the_headline_with_its_end_and_what_follows() {
        val dinner = once("dinner", "ארוחת ערב", at(thu, 17, 11), at(thu, 17, 45))
        val v = NowView.of(rules(once = listOf(dinner)), at(thu, 17, 20))
        assertEquals(Head.OneTime("dinner", "ארוחת ערב", at(thu, 17, 45)), v.head)
        assertEquals(Head.NormalDay(Mode.PARTIAL), v.after)
    }

    @Test fun calls_only_locks_every_other_app_so_it_is_a_headline() {
        val c = once("calls", "רק שיחות", at(thu, 20), null, callsOnly)
        val v = NowView.of(rules(once = listOf(c)), at(thu, 21))
        assertEquals(Head.OneTime("calls", "רק שיחות", null), v.head)
        // No end: what follows = the same rules without it, now.
        assertEquals(Head.NormalDay(Mode.PARTIAL), v.after)
    }

    @Test fun a_one_time_change_that_only_opens_an_app_is_never_the_headline() {
        val open = once("open", "סרטונים", at(thu, 16), at(thu, 16, 30), openOne)
        assertEquals(NowView(Head.NormalDay(Mode.PARTIAL), null), NowView.of(rules(once = listOf(open)), at(thu, 16, 10)))
    }

    @Test fun a_one_time_change_not_started_yet_or_already_ended_is_not_the_headline() {
        val later = once("later", "בוקר", at(fri, 7), at(fri, 8))
        val ended = once("ended", "צהריים", at(thu, 12), at(thu, 13))
        val r = rules(once = listOf(later, ended))
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(thu, 13)).head) // until is exclusive
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(fri, 6, 59)).head)
        assertEquals(Head.OneTime("later", "בוקר", at(fri, 8)), NowView.of(r, at(fri, 7)).head)
    }

    @Test fun the_newest_of_two_locking_one_time_changes_wins_and_the_older_follows() {
        val older = once("older", "עד שנדבר", at(thu, 15), at(thu, 19), createdAt = at(thu, 15))
        val newer = once("newer", "ארוחת ערב", at(thu, 17), at(thu, 17, 30), createdAt = at(thu, 17))
        val v = NowView.of(rules(once = listOf(older, newer)), at(thu, 17, 10))
        assertEquals(Head.OneTime("newer", "ארוחת ערב", at(thu, 17, 30)), v.head)
        assertEquals(Head.OneTime("older", "עד שנדבר", at(thu, 19)), v.after)
        // Same createdAt: the later arrival (position in the list) is newer, as in the engine.
        val a = once("a", "א", at(thu, 17), null, createdAt = at(thu, 17))
        val b = once("b", "ב", at(thu, 17), null, createdAt = at(thu, 17))
        assertEquals("b", (NowView.of(rules(once = listOf(a, b)), at(thu, 18)).head as Head.OneTime).id)
    }

    @Test fun e2_a_locking_one_time_change_beats_an_active_routine() {
        // Fri 17:10, "שישי חופשי" (others OPEN) is active; "ארוחת ערב" locks everything until 17:45.
        val free = weekly("free", "שישי חופשי", setOf(5), 14 * 60, 20 * 60, Change(others = Access.OPEN))
        val dinner = once("dinner", "ארוחת ערב", at(fri, 17, 11), at(fri, 17, 45))
        val r = rules(weekly = listOf(free), once = listOf(dinner))
        val v = NowView.of(r, at(fri, 17, 20))
        assertEquals(Head.OneTime("dinner", "ארוחת ערב", at(fri, 17, 45)), v.head)
        assertEquals(Head.Routine("free", "שישי חופשי", at(fri, 20)), v.after) // at 17:45 the routine is in force again
        assertEquals(Head.Routine("free", "שישי חופשי", at(fri, 20)), NowView.of(r, at(fri, 17, 45)).head)
    }

    // ---------------------------------------------------------------- 2. weekly routines

    @Test fun a_routine_active_now_is_the_headline_until_its_end_then_the_normal_day() {
        val homework = weekly("homework", "שיעורי בית", setOf(7, 1, 2, 3, 4), 16 * 60, 18 * 60)
        val r = rules(weekly = listOf(homework))
        assertEquals(NowView(Head.Routine("homework", "שיעורי בית", at(thu, 18)), Head.NormalDay(Mode.PARTIAL)), NowView.of(r, at(thu, 16)))
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(thu, 18)).head) // end is exclusive
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(fri, 17)).head) // Friday is not one of its days
    }

    @Test fun a_routine_that_crosses_midnight_belongs_to_the_day_it_starts() {
        // "שינה" on Thursdays only, 21:00 → 07:00.
        val sleep = weekly("sleep", "שינה", setOf(4), 21 * 60, 7 * 60)
        val r = rules(weekly = listOf(sleep))
        assertEquals(Head.Routine("sleep", "שינה", at(fri, 7)), NowView.of(r, at(thu, 23, 30)).head)
        assertEquals(Head.Routine("sleep", "שינה", at(fri, 7)), NowView.of(r, at(fri, 6, 30)).head) // Friday morning: Thursday's
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(fri, 7)).head)
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(fri, 22)).head) // Friday evening: not one of its days
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(thu, 1)).head) // Thursday 01:00 belongs to Wednesday
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(wed, 23, 30)).head)
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(thu, 20, 59)).head)
    }

    @Test fun e5_two_overlapping_routines_the_one_that_locks_wins_then_the_other_follows() {
        // "בית ספר" locks every other app 08:00–13:00; "שיעורים" (12:00–15:00) only names one app.
        val school = weekly("school", "בית ספר", setOf(7, 1, 2, 3, 4), 8 * 60, 13 * 60,
            Change(others = Access.LOCKED, apps = listOf(AppAccess("com.example.calc", Access.OPEN))))
        val lessons = weekly("lessons", "שיעורים", setOf(7, 1, 2, 3, 4), 12 * 60, 15 * 60,
            Change(apps = listOf(AppAccess("com.example.game", Access.LOCKED))))
        val r = rules(weekly = listOf(lessons, school))
        assertEquals(NowView(Head.Routine("school", "בית ספר", at(thu, 13)), Head.Routine("lessons", "שיעורים", at(thu, 15))),
            NowView.of(r, at(thu, 12, 30)))
        assertEquals(Head.Routine("lessons", "שיעורים", at(thu, 15)), NowView.of(r, at(thu, 13, 30)).head)
    }

    @Test fun two_overlapping_routines_that_both_lock_the_one_that_ends_last_wins() {
        val a = weekly("a", "חוג", setOf(4), 16 * 60, 17 * 60)
        val b = weekly("b", "שיעורי בית", setOf(4), 16 * 60 + 30, 18 * 60)
        assertEquals(Head.Routine("b", "שיעורי בית", at(thu, 18)), NowView.of(rules(weekly = listOf(a, b)), at(thu, 16, 45)).head)
        assertEquals(Head.Routine("b", "שיעורי בית", at(thu, 18)), NowView.of(rules(weekly = listOf(b, a)), at(thu, 16, 45)).head)
        // Neither locks: still the one that ends last.
        val c = weekly("c", "פתוח", setOf(4), 16 * 60, 17 * 60, Change(others = Access.OPEN))
        val d = weekly("d", "פתוח יותר", setOf(4), 16 * 60, 19 * 60, Change(others = Access.OPEN))
        assertEquals("d", (NowView.of(rules(weekly = listOf(c, d)), at(thu, 16, 30)).head as Head.Routine).id)
    }

    @Test fun a_routine_inside_the_spring_gap_does_not_occur_that_day() {
        // 2027-03-26 (Friday), Asia/Jerusalem: 02:00 → 03:00. A 02:10–02:50 routine has no instant that day.
        val gapDay = LocalDate.of(2027, 3, 26)
        val r = rules(weekly = listOf(weekly("gap", "לילה", setOf(5), 2 * 60 + 10, 2 * 60 + 50)))
        assertEquals(Head.NormalDay(Mode.PARTIAL), NowView.of(r, at(gapDay, 3)).head)
        assertNull(NowView.of(r, at(gapDay, 3)).after)
    }
}
