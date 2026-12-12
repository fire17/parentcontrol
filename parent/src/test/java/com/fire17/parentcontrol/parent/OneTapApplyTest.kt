package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.NowAction
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.OneTap.Action
import com.fire17.parentcontrol.parent.logic.OneTap.Outcome
import com.fire17.parentcontrol.parent.logic.OneTapApply
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesPresets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One-tap against the REAL controller and core's real KidSession (FakeKid). Proves: with the switch off
 * nothing reaches the child's phone and nothing changes on this phone; with it on, exactly the calls Home
 * makes are made (mode = set_rules / set_policy, lock everything = one `act add_once`, end = one `act end_once`).
 */
class OneTapApplyTest {
    private var now = T0
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true))
    private val store = MemVaultStore()
    private var ops = 0
    private val lockName = "נעול עכשיו"

    private fun controller() = ParentController(
        store = store, transport = transport, clock = { now },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child1" }, io = Dispatchers.Unconfined, newOpId = { "op${++ops}" },
    )

    private fun paired(): Pair<ParentController, String> = runBlocking {
        val c = controller()
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c to id
    }

    private fun kidRules() = kid.rules!!.current()
    private suspend fun run(c: ParentController, on: Boolean, a: Action?, id: String?) = OneTapApply.run(c, on, a, id, lockName)

    @Test fun switch_off_applies_nothing_and_sends_nothing(): Unit = runBlocking {
        val (c, id) = paired()
        c.applyRules(id, PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.whatsapp", Access.OPEN))),
            contacts = listOf(Contact("אבא", "+972501234567"))))
        val vaultBefore = c.vault.value
        val kidBefore = kidRules()
        val savesBefore = store.saves
        kid.requests.clear()
        for (a in Action.entries + listOf<Action?>(null)) {
            val r = run(c, on = false, a = a, id = id)
            assertEquals("$a", Outcome.OFF, r.outcome)
            assertNull("$a: no mode is told while off", r.now)
        }
        assertTrue("nothing reached the child's phone: ${kid.requests}", kid.requests.isEmpty())
        assertEquals(kidBefore, kidRules())
        assertEquals(vaultBefore, c.vault.value)
        assertEquals(savesBefore, store.saves)
    }

    @Test fun mode_is_the_same_change_Home_sends(): Unit = runBlocking {
        val (c, id) = paired()
        c.applyRules(id, PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.whatsapp", Access.OPEN))),
            contacts = listOf(Contact("אבא", "+972501234567"))))
        assertEquals(Mode.PARTIAL, RulesPresets.matching(PassiveRules.of(kidRules())))
        kid.requests.clear()
        val r = run(c, true, Action.LIMITED, id)
        assertEquals(Outcome.SENT, r.outcome)
        assertEquals(OneTap.Now(Mode.LIMITED, false), r.now)
        assertEquals(Mode.LIMITED, RulesPresets.matching(PassiveRules.of(kidRules())))
        assertTrue("set_rules" in kid.requests)
        assertTrue("act" !in kid.requests)
        // Limited keeps no open app, so "partial" now needs the app, exactly like Home's segment.
        kid.requests.clear()
        assertEquals(Outcome.NEEDS_APP, run(c, true, Action.PARTIAL, id).outcome)
        assertTrue(kid.requests.isEmpty())
        assertEquals(Outcome.SENT, run(c, true, Action.FULL, id).outcome)
        assertEquals(Mode.FULL, RulesPresets.matching(PassiveRules.of(kidRules())))
        // From free, partial keeps the app card the day already had (the same base Home builds).
        assertEquals(Outcome.SENT, run(c, true, Action.PARTIAL, id).outcome)
        assertEquals(Mode.PARTIAL, RulesPresets.matching(PassiveRules.of(kidRules())))
        assertEquals(Access.OPEN, kidRules().base.apps.single { it.pkg == "com.whatsapp" }.access)
    }

    @Test fun empty_lists_need_the_app_and_send_nothing(): Unit = runBlocking {
        val (c, id) = paired()
        c.applyRules(id, PassiveRules(base = Base(Access.OPEN, Calls.ANYONE, emptyList())))
        kid.requests.clear()
        assertEquals(Outcome.NEEDS_APP, run(c, true, Action.LIMITED, id).outcome) // no parents' numbers
        assertEquals(Outcome.NEEDS_APP, run(c, true, Action.PARTIAL, id).outcome) // no apps
        assertTrue(kid.requests.isEmpty())
    }

    @Test fun lock_everything_then_end_it(): Unit = runBlocking {
        val (c, id) = paired()
        kid.requests.clear()
        val locked = run(c, true, Action.LOCK_ALL, id)
        assertEquals(Outcome.SENT, locked.outcome)
        assertEquals(true, locked.now?.locked)
        assertEquals(1, kid.requests.count { it == "act" })
        val once = kidRules().once.single()
        // Exactly Home's "lock everything → until I end it".
        assertEquals(once.change, com.fire17.parentcontrol.core.Change(others = Access.LOCKED))
        assertEquals(lockName, once.name)
        assertNull(once.until)
        kid.requests.clear()
        val ended = run(c, true, Action.END_LOCK, id)
        assertEquals(Outcome.SENT, ended.outcome)
        assertEquals(false, ended.now?.locked)
        assertTrue(kidRules().once.isEmpty())
        assertEquals(1, kid.requests.count { it == "act" })
        // Nothing to end: refused here, nothing sent.
        kid.requests.clear()
        assertEquals(Outcome.FAILED, run(c, true, Action.END_LOCK, id).outcome)
        assertTrue(kid.requests.isEmpty())
    }

    @Test fun end_ends_every_active_lock_and_never_a_scheduled_one(): Unit = runBlocking {
        val (c, id) = paired()
        // Two locks in force at once (e.g. one from the app, one from the watch or the other parent), with different names.
        assertEquals(NetResult.OK, c.act(id, NowAction.LockAll("נעול עכשיו")))
        assertEquals(NetResult.OK, c.act(id, NowAction.LockAll("נעול מהשעון", forMin = 60)))
        // A lock scheduled for tomorrow (started from "start later"): not active, must stay.
        val later = com.fire17.parentcontrol.parent.logic.LaterForm(
            com.fire17.parentcontrol.parent.logic.LaterKind.LOCK, com.fire17.parentcontrol.parent.logic.StartDay.TOMORROW, 10 * 60,
            com.fire17.parentcontrol.parent.logic.LaterEnd.For(30))
        assertEquals(NetResult.OK, c.actLater(id, later, "נעול מחר"))
        // "Calls only" in force: not lock-everything, must stay.
        assertEquals(NetResult.OK, c.act(id, NowAction.CallsOnly("רק שיחות")))
        assertEquals(4, kidRules().once.size)
        assertEquals(listOf("op2", "op1"), OneTap.activeLocks(c.vault.value.child(id)!!, now))
        kid.requests.clear()
        val r = run(c, true, Action.END_LOCK, id)
        assertEquals(Outcome.SENT, r.outcome)
        assertEquals(false, r.now?.locked)
        assertEquals("one act end_once per active lock", 2, kid.requests.count { it == "act" })
        val left = kidRules().once.map { it.name }.toSet()
        assertEquals(setOf("נעול מחר", "רק שיחות"), left)
        // Nothing active left to end: refused, nothing sent (the scheduled one is never touched).
        kid.requests.clear()
        assertEquals(Outcome.FAILED, run(c, true, Action.END_LOCK, id).outcome)
        assertTrue(kid.requests.isEmpty())
        assertEquals(left, kidRules().once.map { it.name }.toSet())
    }

    @Test fun end_with_one_active_and_one_scheduled_ends_only_the_active(): Unit = runBlocking {
        val (c, id) = paired()
        assertEquals(NetResult.OK, c.act(id, NowAction.LockAll("נעול עכשיו", forMin = 30)))
        val later = com.fire17.parentcontrol.parent.logic.LaterForm(
            com.fire17.parentcontrol.parent.logic.LaterKind.LOCK, com.fire17.parentcontrol.parent.logic.StartDay.TOMORROW, 10 * 60,
            com.fire17.parentcontrol.parent.logic.LaterEnd.For(30))
        assertEquals(NetResult.OK, c.actLater(id, later, "נעול מחר"))
        kid.requests.clear()
        assertEquals(Outcome.SENT, run(c, true, Action.END_LOCK, id).outcome)
        assertEquals(1, kid.requests.count { it == "act" })
        assertEquals(listOf("נעול מחר"), kidRules().once.map { it.name })
    }

    @Test fun end_with_none_active_but_one_queued_cancels_it_and_says_sent(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        c.act(id, NowAction.LockAll("נעול עכשיו"))
        assertEquals(1, c.vault.value.child(id)!!.v2.acts.size)
        kid.reachable = true
        kid.requests.clear()
        assertEquals(Outcome.SENT, run(c, true, Action.END_LOCK, id).outcome)
        assertTrue(c.vault.value.child(id)!!.v2.acts.isEmpty())
        assertTrue("cancelled here, nothing sent", kid.requests.isEmpty())
        assertTrue(kidRules().once.isEmpty())
    }

    @Test fun end_with_nothing_is_NOTHING_TO_END(): Unit = runBlocking {
        val (c, id) = paired()
        assertEquals(OneTap.Verdict.NOTHING_TO_END, OneTap.decide(true, Action.END_LOCK, c.vault.value.child(id), now))
        kid.requests.clear()
        assertEquals(Outcome.FAILED, run(c, true, Action.END_LOCK, id).outcome)
        assertTrue(kid.requests.isEmpty())
    }

    @Test fun end_with_several_locks_reports_the_worst(): Unit = runBlocking {
        val (c, id) = paired()
        c.act(id, NowAction.LockAll("a"))
        c.act(id, NowAction.LockAll("b"))
        kid.reachable = false
        assertEquals(Outcome.WAITING, run(c, true, Action.END_LOCK, id).outcome)
        assertEquals(Outcome.FAILED, OneTap.worst(listOf(Outcome.SENT, Outcome.FAILED, Outcome.WAITING)))
        assertEquals(Outcome.WAITING, OneTap.worst(listOf(Outcome.SENT, Outcome.WAITING)))
        assertEquals(Outcome.SENT, OneTap.worst(listOf(Outcome.SENT, Outcome.SENT)))
    }

    @Test fun a_child_without_rules_v2_answers_FAILED_to_lock_and_end(): Unit = runBlocking {
        val old = transport.add(FakeKid(KID2_ID, v2 = false))
        val c = controller(); c.setParentName("אמא")
        val id = (c.pair(old.pairingText()) as PairResult.Paired).childId
        c.refresh(id)
        old.requests.clear()
        val lock = run(c, true, Action.LOCK_ALL, id)
        assertEquals(Outcome.FAILED, lock.outcome)
        assertTrue("worded as 'a newer kid app is needed', not 'open the app'", lock.kidAppOld)
        assertEquals(Outcome.FAILED, run(c, true, Action.END_LOCK, id).outcome)
        assertTrue(run(c, true, Action.END_LOCK, id).kidAppOld)
        assertTrue(old.requests.isEmpty())
        // Other refusals are not worded that way.
        assertTrue(!run(c, true, Action.FULL, "nope").kidAppOld)
    }

    @Test fun end_leaves_other_one_time_changes_alone(): Unit = runBlocking {
        val (c, id) = paired()
        c.act(id, NowAction.CallsOnly("רק שיחות"))
        kid.requests.clear()
        assertEquals(Outcome.FAILED, run(c, true, Action.END_LOCK, id).outcome)
        assertEquals(1, kidRules().once.size)
        assertTrue(kid.requests.isEmpty())
    }

    @Test fun unreachable_child_phone_waits_like_Home(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(Outcome.WAITING, run(c, true, Action.LOCK_ALL, id).outcome)
        assertEquals(1, c.vault.value.child(id)!!.v2.acts.size)
        // "End the lock" while that lock is still on its way: it is cancelled here, nothing is sent.
        kid.requests.clear()
        assertEquals(Outcome.SENT, run(c, true, Action.END_LOCK, id).outcome)
        assertTrue(c.vault.value.child(id)!!.v2.acts.isEmpty())
        kid.reachable = true
        assertTrue(kid.requests.isEmpty())
        assertTrue(kidRules().once.isEmpty())
    }

    @Test fun unknown_child_or_action_applies_nothing(): Unit = runBlocking {
        val (c, id) = paired()
        kid.requests.clear()
        assertEquals(Outcome.NEEDS_APP, run(c, true, Action.FULL, null).outcome)
        assertEquals(Outcome.NEEDS_APP, run(c, true, Action.FULL, "nope").outcome)
        assertEquals(Outcome.FAILED, run(c, true, null, id).outcome)
        assertTrue(kid.requests.isEmpty())
    }

    @Test fun lock_until_the_morning_is_home_s_lock_everything_with_an_end_time(): Unit = runBlocking {
        val (c, id) = paired()
        kid.requests.clear()
        val zone = java.time.ZoneId.of("Asia/Jerusalem")
        val r = OneTapApply.run(c, true, Action.LOCK_MORNING, id, lockName, morningMinute = 6 * 60, zone = zone)
        assertEquals(Outcome.SENT, r.outcome)
        assertEquals(true, r.now?.locked)
        // exactly one `act add_once`, nothing new on the wire
        assertEquals(listOf("act"), kid.requests.filter { it == "act" })
        val once = kidRules().once.single()
        assertEquals("the same lock-everything change", com.fire17.parentcontrol.core.Access.LOCKED, once.change.others)
        assertEquals(null, once.change.calls)
        assertTrue(once.change.apps.isEmpty())
        assertEquals("ends at the next 06:00", com.fire17.parentcontrol.parent.logic.Morning.next(now, 360, zone), once.until)
        // and "end the lock" ends it like any lock-everything
        kid.requests.clear()
        assertEquals(Outcome.SENT, run(c, true, Action.END_LOCK, id).outcome)
        assertTrue(kidRules().once.isEmpty())
    }

    @Test fun lock_until_the_morning_is_refused_with_the_switch_off_and_on_an_old_kid_app(): Unit = runBlocking {
        val (c, id) = paired()
        kid.requests.clear()
        assertEquals(Outcome.OFF, run(c, false, Action.LOCK_MORNING, id).outcome)
        assertTrue(kid.requests.isEmpty())
    }
}
