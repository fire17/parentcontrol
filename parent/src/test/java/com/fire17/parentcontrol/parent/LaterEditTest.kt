package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Device
import com.fire17.parentcontrol.core.Layer
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesEngine
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.TrustedTime
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.ChildV2
import com.fire17.parentcontrol.parent.logic.ClockNote
import com.fire17.parentcontrol.parent.logic.LaterEdit
import com.fire17.parentcontrol.parent.logic.LaterEnd
import com.fire17.parentcontrol.parent.logic.LaterForm
import com.fire17.parentcontrol.parent.logic.LaterKind
import com.fire17.parentcontrol.parent.logic.LaterPlan
import com.fire17.parentcontrol.parent.logic.LaterProblem
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.NowAction
import com.fire17.parentcontrol.parent.logic.NowOps
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PendingAct
import com.fire17.parentcontrol.parent.logic.RulesNotice
import com.fire17.parentcontrol.parent.logic.StartDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** "Start later" (LaterEdit.kt): pure times in the rules' zone, and through core's REAL KidSession. */
class LaterEditTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(date: String, hm: String): Long =
        LocalDate.parse(date).atTime(LocalTime.parse(hm)).atZone(zone).toInstant().toEpochMilli()
    private fun hm(h: Int, m: Int = 0) = h * 60 + m
    private val H = 3_600_000L
    private val M = 60_000L

    private val rules = Rules(1, 1, "", 0, base = Base(Access.OPEN, Calls.ANYONE))
    private fun lock(day: StartDay, start: Int, end: LaterEnd) = LaterForm(LaterKind.LOCK, day, start, end)
    private fun ok(p: LaterPlan) = p as LaterPlan.Ok
    private fun refused(p: LaterPlan) = (p as LaterPlan.Refused).problem

    // ------------------------------------------------------------ times

    @Test fun start_today_vs_tomorrow_across_midnight() {
        val now = at("2026-12-02", "23:50")
        // Today 23:55: 5 minutes from now, the same date.
        assertEquals(at("2026-12-02", "23:55"), ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(23, 55), LaterEnd.For(30)), rules, now, 0)).from)
        // Tomorrow 00:10 is the next date; "today 00:10" already passed.
        val t = ok(LaterEdit.resolve(lock(StartDay.TOMORROW, hm(0, 10), LaterEnd.For(30)), rules, now, 0))
        assertEquals(at("2026-12-03", "00:10"), t.from); assertEquals(at("2026-12-03", "00:40"), t.until)
        assertEquals(LaterProblem.START_PAST, refused(LaterEdit.resolve(lock(StartDay.TODAY, hm(0, 10), LaterEnd.For(30)), rules, now, 0)))
        // Today 23:55 for an hour ends after midnight: one hour, the end on the next date.
        assertEquals(at("2026-12-03", "00:55"), ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(23, 55), LaterEnd.For(60)), rules, now, 0)).until)
        // The form opens on the next whole hour: 00:00 is tomorrow.
        val f = LaterEdit.begin(LaterKind.LOCK, rules, at("2026-12-02", "23:20"))
        assertEquals(StartDay.TOMORROW, f.day); assertEquals(0, f.startMin)
        val g = LaterEdit.begin(LaterKind.CALLS, rules, at("2026-12-02", "10:26"))
        assertEquals(StartDay.TODAY, g.day); assertEquals(hm(11), g.startMin); assertEquals(LaterEnd.Until(hm(7)), g.end)
        // Days in words are read in the rules' zone.
        assertEquals(0L, LaterEdit.dayOffset(rules, at("2026-12-02", "23:59"), now))
        assertEquals(1L, LaterEdit.dayOffset(rules, at("2026-12-03", "00:00"), now))
    }

    @Test fun the_zone_is_the_rules_zone_not_the_phone_default() {
        val ny = rules.copy(tz = "America/New_York")
        val now = at("2026-12-02", "10:00") // 03:00 in New York
        val p = ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(4), LaterEnd.For(30)), ny, now, 0))
        assertEquals(LocalDate.parse("2026-12-02").atTime(4, 0).atZone(ZoneId.of("America/New_York")).toInstant().toEpochMilli(), p.from)
    }

    @Test fun dst_spring_night_in_jerusalem_2027_03_26() {
        // Clocks jump 02:00 → 03:00 on Friday 2027-03-26.
        val now = at("2027-03-25", "20:00")
        // Thursday 22:00 until 07:00 = next morning, and that night is 8 real hours, not 9.
        val night = ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(22), LaterEnd.Until(hm(7))), rules, now, 0))
        assertEquals(at("2027-03-25", "22:00"), night.from); assertEquals(at("2027-03-26", "07:00"), night.until)
        assertEquals(8 * H, night.until!! - night.from!!)
        // A start inside the gap (02:30) starts at the first instant after it (03:00), as the engine reads it.
        val gap = ok(LaterEdit.resolve(lock(StartDay.TOMORROW, hm(2, 30), LaterEnd.For(60)), rules, now, 0))
        assertEquals(at("2027-03-26", "03:00"), gap.from); assertEquals(at("2027-03-26", "04:00"), gap.until)
        // "02:30 until 03:00" is no time at all that night: refused, nothing sent.
        assertEquals(LaterProblem.END_NOT_AFTER_START, refused(LaterEdit.resolve(lock(StartDay.TOMORROW, hm(2, 30), LaterEnd.Until(hm(3))), rules, now, 0)))
        // A length is real minutes: 01:30 + 60 min = 03:30 on the clock.
        assertEquals(at("2027-03-26", "03:30"), ok(LaterEdit.resolve(lock(StartDay.TOMORROW, hm(1, 30), LaterEnd.For(60)), rules, now, 0)).until)
    }

    @Test fun dst_autumn_night_in_jerusalem_2027_10_31() {
        // 02:00 → 01:00 on Sunday 2027-10-31: 01:00–02:00 happens twice; the earlier one counts.
        val now = at("2027-10-30", "20:00")
        val p = ok(LaterEdit.resolve(lock(StartDay.TOMORROW, hm(1, 30), LaterEnd.Until(hm(2))), rules, now, 0))
        assertEquals(1_824_935_400_000L, p.from) // 01:30 at +03:00
        assertEquals(90 * M, p.until!! - p.from!!) // until 02:00 (+02:00): 90 real minutes
        assertEquals(11 * H, ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(21), LaterEnd.Until(hm(7))), rules, now, 0)).let { it.until!! - it.from!! })
    }

    @Test fun start_in_the_past_is_refused_and_nothing_is_built() {
        val now = at("2026-12-02", "10:26")
        assertEquals(LaterProblem.START_PAST, refused(LaterEdit.resolve(lock(StartDay.TODAY, hm(10, 25), LaterEnd.For(30)), rules, now, 0)))
        // The exact minute it is now is also "past" (it would not be later).
        assertEquals(LaterProblem.START_PAST, refused(LaterEdit.resolve(lock(StartDay.TODAY, hm(10, 26), LaterEnd.For(30)), rules, now, 0)))
        assertNull(LaterEdit.op(lock(StartDay.TODAY, hm(9), LaterEnd.For(30)), rules, null, now, "a1", "x"))
    }

    @Test fun end_not_after_start_and_until_earlier_than_start_means_the_next_day() {
        val now = at("2026-12-02", "10:00")
        // Same minute as the start: refused.
        assertEquals(LaterProblem.END_NOT_AFTER_START, refused(LaterEdit.resolve(lock(StartDay.TODAY, hm(18), LaterEnd.Until(hm(18))), rules, now, 0)))
        // Pinned choice: "until 07:00" with a start of 18:00 is 07:00 the NEXT day (like a weekly window).
        val p = ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(18), LaterEnd.Until(hm(7))), rules, now, 0))
        assertEquals(at("2026-12-03", "07:00"), p.until)
        // Later than the start: the same day.
        assertEquals(at("2026-12-02", "19:00"), ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(18), LaterEnd.Until(hm(19))), rules, now, 0)).until)
        // No end: until a parent ends it.
        assertNull(ok(LaterEdit.resolve(lock(StartDay.TODAY, hm(18), LaterEnd.NoEnd), rules, now, 0)).until)
    }

    @Test fun a_length_over_the_limit_or_no_app_is_refused() {
        val now = at("2026-12-02", "10:00")
        assertEquals(LaterProblem.TOO_LONG, refused(LaterEdit.resolve(lock(StartDay.TODAY, hm(18), LaterEnd.For(RulesLimits.MAX_FOR_MIN + 1)), rules, now, 0)))
        assertEquals(LaterProblem.TOO_LONG, refused(LaterEdit.resolve(lock(StartDay.NOW, 0, LaterEnd.For(0)), rules, now, 0)))
        assertTrue(LaterEdit.resolve(lock(StartDay.TODAY, hm(18), LaterEnd.For(RulesLimits.MAX_FOR_MIN)), rules, now, 0) is LaterPlan.Ok)
        assertEquals(LaterProblem.NO_APP, refused(LaterEdit.resolve(LaterForm(LaterKind.OPEN, StartDay.TODAY, hm(18), LaterEnd.For(30)), rules, now, 0)))
    }

    @Test fun max_once_counts_live_and_on_their_way_not_ended() {
        val now = at("2026-12-02", "10:00")
        val c = Change(others = Access.LOCKED)
        fun o(i: Int, until: Long?) = Once("o$i", "n", now - H, until, null, now - H, "", c)
        val live63 = rules.copy(once = (1..63).map { o(it, null) })
        val f = lock(StartDay.TODAY, hm(18), LaterEnd.For(30))
        assertNotNull(LaterEdit.op(f, live63, ChildV2(), now, "a1", "x")) // 63 + this one = 64: allowed
        val waiting = ChildV2(acts = listOf(PendingAct(ActOp.AddOnce("w1", Once("w1", "n", null, null, null, now, "", c)), now)))
        assertEquals(64, LaterEdit.count(live63, waiting, now))
        assertEquals(LaterProblem.TOO_MANY, refused(LaterEdit.resolve(f, live63, now, LaterEdit.count(live63, waiting, now))))
        assertNull(LaterEdit.op(f, live63, waiting, now, "a1", "x"))
        // Ended ones do not count (the kid prunes them); an "end" on its way is not a new one.
        val withEnded = live63.copy(once = live63.once.dropLast(1) + o(99, now - 1))
        assertEquals(62, LaterEdit.count(withEnded, ChildV2(acts = listOf(PendingAct(ActOp.EndOnce("e1", "o1"), now))), now))
    }

    // ------------------------------------------------------------ the default path is unchanged

    @Test fun start_now_sends_exactly_what_today_sends() {
        val now = at("2026-12-02", "10:26")
        val v = ChildV2()
        // Lock for 30 min / until I end it.
        assertEquals(NowOps.op(NowAction.LockAll("נעול עכשיו", forMin = 30), "a1", now),
            LaterEdit.op(lock(StartDay.NOW, 0, LaterEnd.For(30)), rules, v, now, "a1", "נעול עכשיו"))
        assertEquals(NowOps.op(NowAction.LockAll("נעול עכשיו"), "a1", now),
            LaterEdit.op(lock(StartDay.NOW, 0, LaterEnd.NoEnd), rules, v, now, "a1", "נעול עכשיו"))
        // Calls only until 07:00 (the next 07:00 after now).
        assertEquals(NowOps.op(NowAction.CallsOnly("רק שיחות", untilAt = NowOps.nextAt(rules, hm(7), now)), "a2", now),
            LaterEdit.op(LaterForm(LaterKind.CALLS, StartDay.NOW, 0, LaterEnd.Until(hm(7))), rules, v, now, "a2", "רק שיחות"))
        // Open one app for 15 min.
        assertEquals(NowOps.op(NowAction.OpenApp("פתוח: חשבון", "com.example.math", 15), "a3", now),
            LaterEdit.op(LaterForm(LaterKind.OPEN, StartDay.NOW, 0, LaterEnd.For(15), "com.example.math"), rules, v, now, "a3", "פתוח: חשבון"))
        // ARRIVAL on the wire, as today.
        val once = (LaterEdit.op(lock(StartDay.NOW, 0, LaterEnd.For(30)), rules, v, now, "a1", "x") as ActOp.AddOnce).once
        assertEquals(Once.ARRIVAL, once.toJson().getString("from"))
    }

    // ------------------------------------------------------------ the list

    @Test fun the_list_is_active_and_scheduled_sorted_by_start_without_ended_ones() {
        val now = at("2026-12-02", "17:00")
        val c = Change(others = Access.LOCKED)
        val r = rules.copy(once = listOf(
            Once("tmrw", "מחר", at("2026-12-03", "07:00"), at("2026-12-03", "08:00"), null, now, "", c),
            Once("eve", "ערב", at("2026-12-02", "18:00"), at("2026-12-02", "19:00"), null, now, "", c),
            Once("now1", "עכשיו", now - 5 * M, now + 25 * M, null, now, "", c),
            Once("gone", "נגמר", now - H, now - M, null, now, "", c),
        ))
        val rows = LaterEdit.rows(r, now)
        assertEquals(listOf("now1", "eve", "tmrw"), rows.map { it.once.id })
        assertEquals(listOf(false, true, true), rows.map { it.scheduled })
        assertEquals(at("2026-12-02", "18:00"), rows[1].start)
    }

    @Test fun the_clock_note_covers_a_scheduled_change() {
        val now = at("2026-12-02", "10:00")
        val scheduled = (LaterEdit.op(lock(StartDay.TODAY, hm(18), LaterEnd.For(30)), rules, null, now, "a1", "x") as ActOp.AddOnce).once.arrive(now)!!
        val r = rules.copy(once = listOf(scheduled))
        assertTrue(ClockNote.show(false, r)) // the existing line below "Right now" shows for it
        assertFalse(ClockNote.show(true, r))
        // Nothing time-based yet: the line below does not show, so the form shows it while scheduling.
        assertFalse(ClockNote.show(false, rules))
        assertTrue(LaterEdit.formClockNote(false, rules))
        assertFalse(LaterEdit.formClockNote(false, r)) // not twice
        assertFalse(LaterEdit.formClockNote(true, rules))
    }

    // ------------------------------------------------------------ through the real kid

    private var now = T0
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true))
    private var ops = 0

    private fun paired(): Pair<ParentController, String> = runBlocking {
        val c = ParentController(store = MemVaultStore(), transport = transport, clock = { now },
            backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
            newId = { "child1" }, io = Dispatchers.Unconfined, newOpId = { "op${++ops}" })
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c.applyRules(id, PassiveRules(base = Base(Access.OPEN, Calls.ANYONE, listOf(AppCard("com.whatsapp", Access.OPEN)))))
        c to id
    }

    private fun kidRules() = kid.rules!!.current()
    private fun tick(to: Long) { now = to; kid.now = to }

    @Test fun a_scheduled_lock_reaches_the_kid_starts_later_and_can_be_cancelled_before_it_starts(): Unit = runBlocking {
        val (c, id) = paired() // T0 = 2026-12-02 10:26:40 in Jerusalem
        assertEquals(NetResult.OK, c.actLater(id, lock(StartDay.TODAY, hm(18), LaterEnd.Until(hm(19))), "נעול"))
        val o = kidRules().once.single()
        assertEquals(at("2026-12-02", "18:00"), o.from); assertEquals(at("2026-12-02", "19:00"), o.until)
        // The kid's engine does not act on it before 18:00, and does at 18:00.
        val engine = RulesEngine()
        val dev = Device(emptySet())
        assertTrue(engine.decide(kidRules(), "com.example.game", TrustedTime(at("2026-12-02", "17:59")), null, null, dev).allowed)
        val v = engine.decide(kidRules(), "com.example.game", TrustedTime(at("2026-12-02", "18:00")), null, null, dev)
        assertFalse(v.allowed); assertEquals(Layer.ONCE, v.layer); assertEquals(at("2026-12-02", "19:00"), v.until)
        // The parent's list says it is scheduled.
        assertTrue(LaterEdit.rows(c.vault.value.child(id)!!.v2.known!!.rules, now).single().scheduled)
        // Cancelled before it starts: the same end_once, and it is gone from the kid.
        tick(at("2026-12-02", "12:00"))
        assertEquals(NetResult.OK, c.act(id, NowAction.End(o.id)))
        assertTrue(kidRules().once.isEmpty())
        assertTrue(engine.decide(kidRules(), "com.example.game", TrustedTime(at("2026-12-02", "18:30")), null, null, dev).allowed)
    }

    @Test fun a_refused_form_sends_nothing(): Unit = runBlocking {
        val (c, id) = paired()
        kid.requests.clear()
        assertEquals(NetResult.REJECTED, c.actLater(id, lock(StartDay.TODAY, hm(9), LaterEnd.For(30)), "נעול"))
        assertTrue(kid.requests.isEmpty())
        assertTrue(c.vault.value.child(id)!!.v2.acts.isEmpty())
    }

    @Test fun a_retry_after_a_lost_reply_applies_once(): Unit = runBlocking {
        val (c, id) = paired()
        kid.dropReplyTo = "act" // the kid applies it, the reply never arrives
        assertEquals(NetResult.BROKEN, c.actLater(id, lock(StartDay.TOMORROW, hm(7), LaterEnd.For(60)), "נעול"))
        assertEquals(1, kidRules().once.size)
        val rev = kidRules().rev
        tick(now + 1000)
        assertEquals(0, c.retryDue())
        assertTrue(c.vault.value.child(id)!!.v2.acts.isEmpty())
        assertNull(c.vault.value.child(id)!!.v2.notice) // DUP = success
        assertEquals(1, kidRules().once.size)
        assertEquals(rev, kidRules().rev)
        assertEquals(at("2026-12-03", "07:00"), kidRules().once.single().from)
    }

    @Test fun a_scheduled_change_whose_end_passed_before_it_reached_the_phone_is_expired(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.actLater(id, lock(StartDay.TODAY, hm(11), LaterEnd.For(30)), "נעול"))
        tick(at("2026-12-02", "11:40"))
        kid.reachable = true
        assertEquals(0, c.retryDue())
        val v = c.vault.value.child(id)!!.v2
        assertEquals(RulesNotice.EXPIRED, v.notice)
        assertNotNull(v.expired)
        assertTrue(kidRules().once.isEmpty())
        // One that arrives late but before its end does only what remains (core's arrive), never shifted.
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.actLater(id, lock(StartDay.TODAY, hm(12), LaterEnd.For(60)), "נעול"))
        tick(at("2026-12-02", "12:30"))
        kid.reachable = true
        assertEquals(0, c.retryDue())
        val o = kidRules().once.single()
        assertEquals(at("2026-12-02", "12:00"), o.from); assertEquals(at("2026-12-02", "13:00"), o.until)
    }
}
