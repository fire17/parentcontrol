package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Device
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RulesEngine
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.TrustedTime
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.core.WireFormatException
import com.fire17.parentcontrol.core.ZoneTime
import com.fire17.parentcontrol.parent.logic.AddParentResult
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.NowAction
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesNotice
import com.fire17.parentcontrol.parent.logic.WeeklyCheck
import com.fire17.parentcontrol.parent.logic.WeeklyEdit
import com.fire17.parentcontrol.parent.logic.WeeklyProblem
import com.fire17.parentcontrol.parent.logic.WindowForm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** The weekly schedule editor (WeeklyEdit) as pure functions. */
class WeeklyEditTest {
    private val base = PassiveRules(base = Base(Access.OPEN, Calls.ANYONE))
    private fun h(hh: Int, mm: Int = 0) = hh * 60 + mm
    private val school = setOf(7, 1, 2, 3, 4)

    private fun form(name: String = "שיעורי בית", days: Set<Int> = school, from: Int = h(16), to: Int = h(18),
                     others: Access? = Access.LOCKED, calls: Calls? = null, apps: List<AppAccess> = emptyList(), id: String? = null) =
        WindowForm(id, name, days, from, to, others, calls, apps)

    private fun ok(p: PassiveRules, f: WindowForm, gen: () -> String = { "w1" }): Weekly =
        (WeeklyEdit.check(p, f, gen) as? WeeklyCheck.Ok)?.weekly ?: run { fail("expected Ok, got ${WeeklyEdit.check(p, f, gen)}"); error("") }

    private fun bad(p: PassiveRules, f: WindowForm): List<WeeklyProblem> =
        (WeeklyEdit.check(p, f) as? WeeklyCheck.Bad)?.problems ?: run { fail("expected Bad"); error("") }

    // ------------------------------------------------------------ building

    @Test fun a_routine_becomes_a_weekly_window_with_a_fresh_id_and_a_trimmed_name() {
        val w = ok(base, form(name = "  שיעורי בית  ", apps = listOf(AppAccess("com.example.books", Access.OPEN))))
        assertEquals("w1", w.id); assertEquals("שיעורי בית", w.name)
        assertEquals(school, w.days); assertEquals(h(16), w.from); assertEquals(h(18), w.to)
        assertEquals(Change(Access.LOCKED, null, listOf(AppAccess("com.example.books", Access.OPEN))), w.change)
        val p = WeeklyEdit.upsert(base, w)
        assertEquals(listOf(w), p.weekly)
        // Round trip into the form and back gives the same window (editing keeps the id).
        assertEquals(w, ok(p, WeeklyEdit.of(w)))
    }

    @Test fun editing_replaces_in_place_and_remove_takes_only_that_routine() {
        val a = ok(base, form(name = "שינה", from = h(21), to = h(7)), gen = { "aa" })
        val p1 = WeeklyEdit.upsert(base, a)
        val b = ok(p1, form(name = "שיעורי בית"), gen = { "bb" })
        val p2 = WeeklyEdit.upsert(p1, b)
        val a2 = ok(p2, WeeklyEdit.of(a).copy(to = h(6, 30)))
        val p3 = WeeklyEdit.upsert(p2, a2)
        assertEquals(listOf("aa", "bb"), p3.weekly.map { it.id }) // order kept, no duplicate
        assertEquals(h(6, 30), p3.weekly[0].to)
        assertEquals(listOf("bb"), WeeklyEdit.remove(p3, "aa").weekly.map { it.id })
        assertEquals(p3, WeeklyEdit.remove(p3, "zz"))
    }

    @Test fun duplicate_ids_never_happen_a_clashing_new_id_is_drawn_again() {
        val p = WeeklyEdit.upsert(base, ok(base, form(), gen = { "aa" }))
        val ids = ArrayDeque(listOf("aa", "Bad-Id", "bb"))
        val w = ok(p, form(name = "ארוחת ערב"), gen = { ids.removeFirst() })
        assertEquals("bb", w.id)
        // And core itself refuses two routines with one id (so a bug here could not reach the child).
        try { p.copy(weekly = p.weekly + p.weekly[0].copy(name = "אחר")); fail("duplicate ids accepted") } catch (e: WireFormatException) { }
    }

    // ------------------------------------------------------------ problems

    @Test fun empty_days_no_name_nothing_changing_and_a_long_name_are_problems() {
        assertEquals(listOf(WeeklyProblem.NO_DAYS), bad(base, form(days = emptySet())))
        assertEquals(listOf(WeeklyProblem.NAME_EMPTY), bad(base, form(name = "   ")))
        assertEquals(listOf(WeeklyProblem.NAME_TOO_LONG), bad(base, form(name = "א".repeat(RulesLimits.MAX_WINDOW_NAME_LEN + 1))))
        assertEquals(listOf(WeeklyProblem.NAME_INVALID), bad(base, form(name = "שינה\u0007")))
        assertEquals(listOf(WeeklyProblem.NOTHING_CHANGES), bad(base, form(others = null)))
        // Exactly 32 characters is fine.
        ok(base, form(name = "א".repeat(RulesLimits.MAX_WINDOW_NAME_LEN)))
        // Several at once are all reported.
        assertEquals(setOf(WeeklyProblem.NAME_EMPTY, WeeklyProblem.NO_DAYS, WeeklyProblem.NOTHING_CHANGES),
            bad(base, form(name = "", days = emptySet(), others = null)).toSet())
        assertTrue(WeeklyEdit.dayRuns(emptySet()).isEmpty())
    }

    @Test fun max_count_blocks_a_new_routine_but_not_editing_one() {
        var p = base
        repeat(RulesLimits.MAX_WEEKLY) { i -> p = WeeklyEdit.upsert(p, ok(p, form(name = "שגרה $i"), gen = { "w$i" })) }
        assertEquals(RulesLimits.MAX_WEEKLY, p.weekly.size)
        assertFalse(WeeklyEdit.canAdd(p))
        assertEquals(listOf(WeeklyProblem.TOO_MANY), bad(p, form(name = "עוד אחת")))
        // Editing the last one is still fine.
        val edited = ok(p, WeeklyEdit.of(p.weekly.last()).copy(from = h(17)))
        assertEquals(h(17), WeeklyEdit.upsert(p, edited).weekly.last().from)
        try { WeeklyEdit.upsert(p, edited.copy(id = "new")); fail("65th routine accepted") } catch (e: IllegalArgumentException) { }
        // Deleting one makes room again.
        assertTrue(WeeklyEdit.canAdd(WeeklyEdit.remove(p, "w0")))
    }

    // ------------------------------------------------------------ day / time maths

    @Test fun a_window_that_crosses_midnight_and_from_equal_to() {
        assertEquals(h(10), WeeklyEdit.durationMin(h(21), h(7)))
        assertTrue(WeeklyEdit.crossesMidnight(h(21), h(7)))
        assertFalse(WeeklyEdit.crossesMidnight(h(8), h(13)))
        assertEquals(h(5), WeeklyEdit.durationMin(h(8), h(13)))
        // from == to = all day (24 h), as core reads it; it is a valid routine.
        assertTrue(WeeklyEdit.isAllDay(h(7), h(7)))
        assertFalse(WeeklyEdit.crossesMidnight(h(7), h(7)))
        assertEquals(24 * 60, WeeklyEdit.durationMin(h(7), h(7)))
        ok(base, form(from = h(7), to = h(7)))
        // 00:00–00:00 too; 23:55–00:00 is five minutes.
        assertEquals(5, WeeklyEdit.durationMin(h(23, 55), 0))
    }

    @Test fun the_window_the_parent_builds_is_read_by_the_engine_as_the_parent_meant() {
        // "שינה" Thursday 21:00–07:00 belongs to Thursday and still holds Friday 06:59 (spec §4.4, E5).
        val zone = ZoneId.of("Asia/Jerusalem")
        val w = ok(base, form(name = "שינה", days = setOf(4), from = h(21), to = h(7)))
        val thu = LocalDate.of(2027, 1, 7) // a Thursday
        val engine = RulesEngine()
        assertNull(engine.occurrenceAt(w, ZoneTime.instant(thu, h(20, 59), zone), zone))
        assertTrue(engine.occurrenceAt(w, ZoneTime.instant(thu, h(21), zone), zone) != null)
        assertTrue(engine.occurrenceAt(w, ZoneTime.instant(thu.plusDays(1), h(6, 59), zone), zone) != null)
        assertNull(engine.occurrenceAt(w, ZoneTime.instant(thu.plusDays(1), h(7), zone), zone))
        // Not on Friday evening: Friday was not chosen.
        assertNull(engine.occurrenceAt(w, ZoneTime.instant(thu.plusDays(1), h(22), zone), zone))
        // from == to: all of Thursday from 07:00 to Friday 07:00.
        val all = ok(base, form(days = setOf(4), from = h(7), to = h(7)))
        assertTrue(engine.occurrenceAt(all, ZoneTime.instant(thu.plusDays(1), h(6, 59), zone), zone) != null)
    }

    @Test fun overlapping_windows_are_found_including_across_midnight_and_the_week_end() {
        val homework = ok(base, form(name = "שיעורי בית", from = h(12), to = h(16)), gen = { "hw" })
        val p = WeeklyEdit.upsert(base, homework)
        // School 08:00–13:00 Sun–Thu overlaps homework 12:00–16:00.
        assertEquals(listOf(homework), WeeklyEdit.overlapping(p, form(name = "בית ספר", from = h(8), to = h(13))))
        // Touching is not overlapping: 08:00–12:00.
        assertTrue(WeeklyEdit.overlapping(p, form(from = h(8), to = h(12))).isEmpty())
        // A routine never overlaps itself while being edited.
        assertTrue(WeeklyEdit.overlapping(p, WeeklyEdit.of(homework)).isEmpty())
        // Saturday 21:00–07:00 runs into Sunday morning: overlaps a Sunday 06:00–08:00 routine.
        assertTrue(WeeklyEdit.overlap(setOf(6), h(21), h(7), setOf(7), h(6), h(8)))
        // Monday 21:00–07:00 does not reach Wednesday.
        assertFalse(WeeklyEdit.overlap(setOf(1), h(21), h(7), setOf(3), h(6), h(8)))
        // Different days, same hours: no overlap.
        assertFalse(WeeklyEdit.overlap(setOf(5), h(14), h(18), setOf(6), h(14), h(18)))
        // An all-day routine overlaps anything on its day.
        assertTrue(WeeklyEdit.overlap(setOf(2), h(7), h(7), setOf(2), h(15), h(16)))
        // No days: nothing to overlap.
        assertTrue(WeeklyEdit.overlapping(p, form(days = emptySet())).isEmpty())
    }

    @Test fun day_runs_read_sunday_first() {
        assertEquals(listOf(7 to 4), WeeklyEdit.dayRuns(school))
        assertEquals(listOf(7 to 6), WeeklyEdit.dayRuns(WeeklyEdit.EVERY_DAY))
        assertEquals(listOf(5 to 6), WeeklyEdit.dayRuns(WeeklyEdit.WEEKEND))
        assertEquals(listOf(7 to 7, 2 to 2, 6 to 6), WeeklyEdit.dayRuns(setOf(7, 2, 6)))
        val f = WeeklyEdit.toggleDay(WeeklyEdit.toggleDay(form(), 3), 5)
        assertEquals(setOf(7, 1, 2, 4, 5), f.days)
    }

    @Test fun the_time_stepper_wraps_around_the_day_and_lands_on_five_minutes() {
        assertEquals(0, WeeklyEdit.step(h(23), hours = 1))
        assertEquals(h(23), WeeklyEdit.step(0, hours = -1))
        assertEquals(h(23, 55), WeeklyEdit.step(0, minutes = -5))
        assertEquals(0, WeeklyEdit.step(h(23, 55), minutes = 5))
        assertEquals(h(7, 5), WeeklyEdit.step(h(7, 3), minutes = 5))
        assertEquals(h(7), WeeklyEdit.step(h(7, 3), minutes = -5))
        assertEquals(h(8, 3), WeeklyEdit.step(h(7, 3), hours = 1)) // an hour step keeps the minutes
    }

    // ------------------------------------------------------------ what changes

    @Test fun apps_are_named_changed_and_unnamed_and_the_dialer_cannot_be_named() {
        var f = WeeklyEdit.setApp(form(), "com.example.books", Access.OPEN)
        f = WeeklyEdit.setApp(f, "com.example.games", Access.LOCKED)
        f = WeeklyEdit.setApp(f, "com.example.books", Access.LOCKED)
        assertEquals(listOf(AppAccess("com.example.books", Access.LOCKED), AppAccess("com.example.games", Access.LOCKED)), f.apps)
        f = WeeklyEdit.setApp(f, "com.example.books", null)
        assertEquals(listOf(AppAccess("com.example.games", Access.LOCKED)), f.apps)
        // A routine that only names apps is fine (no "every other app", no calls).
        ok(base, f.copy(others = null))
        // Calls only.
        assertEquals(Calls.PARENTS, ok(base, form(others = null, calls = Calls.PARENTS)).change.calls)
        val list = WeeklyEdit.nameable(listOf(AppInfo("com.android.systemui", "System"), AppInfo("com.example.b", "ב"), AppInfo("com.example.a", "א")))
        assertEquals(listOf("com.example.a", "com.example.b"), list.map { it.pkg })
    }

    @Test fun unsaved_changes_are_counted_per_routine() {
        val a = ok(base, form(name = "שינה"), gen = { "aa" })
        val b = ok(base, form(name = "ארוחת ערב"), gen = { "bb" })
        val saved = WeeklyEdit.upsert(WeeklyEdit.upsert(base, a), b)
        assertEquals(0, WeeklyEdit.changeCount(saved, saved))
        val draft = WeeklyEdit.upsert(WeeklyEdit.remove(saved, "aa"), b.copy(to = h(19)))
        assertEquals(setOf("aa", "bb"), WeeklyEdit.changedIds(saved, draft))
        val c = ok(draft, form(name = "שיעורי בית"), gen = { "cc" })
        assertEquals(3, WeeklyEdit.changeCount(saved, WeeklyEdit.upsert(draft, c)))
    }

    // ------------------------------------------------------------ words

    /** §9 honesty on the words, and every key in both languages. */
    @Test fun strings_in_both_languages_and_none_about_usage() {
        val he = File("src/main/res/values/strings_weekly.xml")
        val en = File("src/main/res/values-en/strings_weekly.xml")
        assertTrue(he.exists() && en.exists())
        val key = Regex("<string name=\"([a-zA-Z0-9_]+)\"")
        val heKeys = key.findAll(he.readText()).map { it.groupValues[1] }.toList()
        val enKeys = key.findAll(en.readText()).map { it.groupValues[1] }.toList()
        assertEquals(heKeys.toSet().size, heKeys.size)
        assertEquals(heKeys.toSet(), enKeys.toSet())
        for (p in WeeklyProblem.entries) assertTrue("wk_err_${p.name}" in heKeys)
        val bad = listOf("נשאר", "נותר", "כמה השתמש", "how much was used", "used today", "left today", "time left", "minutes left", "remaining", "usage")
        for (f in listOf(he, en)) {
            val text = f.readText().lowercase()
            for (b in bad) assertFalse("${f.name} contains \"$b\"", text.contains(b.lowercase()))
        }
    }
}

/** Saving routines through the controller, against core's REAL KidSession + RulesStore (FakeKid(v2 = true)). */
class WeeklyControllerTest {
    private var now = T0
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true))
    private var ids = 0
    private var ops = 0

    private fun controller(s: MemVaultStore = MemVaultStore(), t: FakeTransport = transport) = ParentController(
        store = s, transport = t, clock = { now },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
        newOpId = { "op${++ops}" },
    )

    private fun paired(c: ParentController = controller()): Pair<ParentController, String> = runBlocking {
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c to id
    }

    private fun kidRules() = kid.rules!!.current()
    private fun v2(c: ParentController, id: String) = c.vault.value.child(id)!!.v2

    private fun routine(p: PassiveRules, name: String, id: String, from: Int, to: Int, others: Access? = Access.LOCKED, calls: Calls? = null): PassiveRules {
        val w = (WeeklyEdit.check(p, WindowForm(null, name, setOf(7, 1, 2, 3, 4), from, to, others, calls), gen = { id }) as WeeklyCheck.Ok).weekly
        return WeeklyEdit.upsert(p, w)
    }

    @Test fun a_saved_routine_reaches_the_kid_and_the_kid_locks_by_it(): Unit = runBlocking {
        val (c, id) = paired()
        val start = v2(c, id).editBase()!!
        val draft = routine(start, "שיעורי בית", "hw", 16 * 60, 18 * 60, calls = Calls.PARENTS)
        val baseRevBefore = kidRules().baseRev
        assertEquals(NetResult.OK, c.applyRules(id, draft))
        assertEquals(draft, PassiveRules.of(kidRules()))
        assertNotEquals(baseRevBefore, kidRules().baseRev)
        assertTrue("set_rules" in kid.requests)
        // The kid's engine reads it: a Sunday 16:30 in the parent's zone, an app with no card → locked by "שיעורי בית".
        val zone = kidRules().zone
        val sunday = LocalDate.of(2027, 1, 3)
        val v = RulesEngine().decide(kidRules(), "com.example.games", TrustedTime(ZoneTime.instant(sunday, 16 * 60 + 30, zone)), null, null, Device(emptySet()))
        assertFalse(v.allowed); assertEquals("שיעורי בית", v.reason)
        val after = RulesEngine().decide(kidRules(), "com.example.games", TrustedTime(ZoneTime.instant(sunday, 18 * 60, zone)), null, null, Device(emptySet()))
        assertTrue(after.allowed)
    }

    @Test fun a_schedule_save_never_touches_a_one_time_change(): Unit = runBlocking {
        val (c, id) = paired()
        assertEquals(NetResult.OK, c.act(id, NowAction.LockAll("ארוחת ערב", forMin = 30)))
        val once = kidRules().once
        assertEquals(1, once.size)
        assertEquals(NetResult.OK, c.applyRules(id, routine(v2(c, id).editBase()!!, "שינה", "sleep", 21 * 60, 7 * 60)))
        assertEquals(once, kidRules().once)
        assertEquals(1, kidRules().weekly.size)
    }

    @Test fun editing_while_an_earlier_edit_is_still_waiting_builds_on_it_and_both_arrive(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        val first = routine(v2(c, id).editBase()!!, "שינה", "sleep", 21 * 60, 7 * 60)
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, first))
        val pending = v2(c, id).pending!!
        assertEquals(first, pending.draft)
        // The editor opens on the waiting edit, not on what the kid has.
        assertEquals(first, v2(c, id).editBase())
        val second = routine(v2(c, id).editBase()!!, "שיעורי בית", "hw", 16 * 60, 18 * 60)
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, second))
        assertEquals(second, v2(c, id).pending!!.draft) // replaced, one pending edit
        assertEquals(pending.baseRev, v2(c, id).pending!!.baseRev) // same compare-and-swap base
        assertTrue(kidRules().weekly.isEmpty())
        kid.reachable = true
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(listOf("sleep", "hw"), kidRules().weekly.map { it.id })
        assertNull(v2(c, id).pending)
    }

    @Test fun another_parent_changed_the_schedule_first_conflict_keeps_mine_for_reapply(): Unit = runBlocking {
        val (mine, id) = paired()
        val otherT = FakeTransport(PARENT_OTHER).also { it.add(kid) }
        val other = controller(MemVaultStore(), otherT)
        other.setParentName("אבא")
        val otherId = (other.pair((mine.addParent(id) as AddParentResult.Code).pairingText) as PairResult.Paired).childId
        assertEquals(NetResult.OK, other.refresh(otherId))
        kid.reachable = false
        val myDraft = routine(v2(mine, id).editBase()!!, "שינה", "sleep", 21 * 60, 7 * 60)
        assertEquals(NetResult.UNREACHABLE, mine.applyRules(id, myDraft))
        kid.reachable = true
        val theirs = routine(v2(other, otherId).editBase()!!, "ארוחת ערב", "dinner", 19 * 60, 20 * 60)
        assertEquals(NetResult.OK, other.applyRules(otherId, theirs))
        // The kid's baseRev moved: my waiting edit is NOT applied over theirs.
        assertEquals(NetResult.CONFLICT, mine.refresh(id))
        val v = v2(mine, id)
        assertEquals(RulesNotice.CONFLICT, v.notice)
        assertNull(v.pending)
        assertEquals(myDraft, v.discarded)
        assertEquals(listOf("dinner"), kidRules().weekly.map { it.id })
        assertEquals(theirs, PassiveRules.of(v.known!!.rules)) // the schedule now in force is what the editor opens on
        assertEquals(theirs, v.editBase())
        // "Apply mine on top" adds MY routine on top of what is in force: the other parent's routine stays.
        assertEquals(NetResult.OK, mine.redoRules(id))
        assertEquals(listOf("dinner", "sleep"), kidRules().weekly.map { it.id })
    }

    @Test fun an_invalid_schedule_never_leaves_the_phone(): Unit = runBlocking {
        val (c, id) = paired()
        val p = v2(c, id).editBase()!!
        kid.requests.clear()
        // Nothing changes inside the window: refused by the editor, nothing to send.
        assertTrue(WeeklyEdit.check(p, WindowForm(null, "ריק", setOf(1), 60, 120, null, null)) is WeeklyCheck.Bad)
        // A routine naming an always-allowed package cannot even be built (core refuses it).
        try { AppAccess("com.android.systemui", Access.LOCKED); fail("the system UI was nameable") } catch (e: WireFormatException) { }
        assertFalse("set_rules" in kid.requests)
    }
}
