package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.parent.logic.AddParentResult
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.NowAction
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.RulesNotice
import com.fire17.parentcontrol.parent.logic.RulesSupport
import com.fire17.parentcontrol.parent.logic.VaultCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules v2 on the parent, against core's REAL KidSession with a real RulesStore (FakeKid(v2 = true)). */
class RulesControllerTest {
    private var now = T0
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true))
    private val store = MemVaultStore()
    private var ids = 0
    private var ops = 0

    private fun controller(s: MemVaultStore = store, t: FakeTransport = transport) = ParentController(
        store = s, transport = t, clock = { now },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
        newOpId = { "op${++ops}" },
    )

    private fun paired(c: ParentController = controller(), k: FakeKid = kid): Pair<ParentController, String> = runBlocking {
        c.setParentName("אמא")
        val id = (c.pair(k.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id)) // the child screen opens: state + probe
        c to id
    }

    private fun kidRules() = kid.rules!!.current()
    private fun v2(c: ParentController, id: String) = c.vault.value.child(id)!!.v2

    private val yt = "com.google.android.youtube"
    private fun timed(minutes: Int = 45) = PassiveRules(
        base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.whatsapp", Access.OPEN), AppCard(yt, Access.OPEN, minutes = minutes, resetAt = 0))),
    )

    // ------------------------------------------------------------ probe

    @Test fun probe_on_a_v2_kid_keeps_rules_baseRev_and_timeOk(): Unit = runBlocking {
        val (c, id) = paired()
        val v = v2(c, id)
        assertEquals(RulesSupport.V2, v.support)
        assertEquals(kidRules(), v.known!!.rules)
        assertEquals(kidRules().baseRev, v.known!!.rules.baseRev)
        assertFalse(v.known!!.timeOk) // this kid has no trusted clock wired → false, shown as such
        assertTrue("rules_state" in kid.requests)
    }

    @Test fun probe_on_a_v1_only_kid_keeps_the_pending_v1_change_and_is_not_repeated(): Unit = runBlocking {
        val old = transport.add(FakeKid(KID2_ID, v2 = false))
        val c = controller(); c.setParentName("אמא")
        val id = (c.pair(old.pairingText()) as PairResult.Paired).childId
        old.reachable = false
        c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList()))
        old.reachable = true
        old.requests.clear()
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(listOf("state", "rules_state", "set_policy"), old.requests) // bad_request did NOT drop it
        val child = c.vault.value.child(id)!!
        assertEquals(Mode.LIMITED, old.policies.current().mode)
        assertNull(child.pending); assertNull(child.notice); assertNull(child.discarded)
        assertEquals(RulesSupport.V1_ONLY, child.v2.support)
        old.requests.clear()
        c.refresh(id)
        assertEquals(listOf("state"), old.requests) // same app version: not probed again
        assertEquals(NetResult.REJECTED, c.act(id, NowAction.LockAll("נעול")))
        assertEquals(NetResult.REJECTED, c.applyRules(id, timed()))
    }

    // ------------------------------------------------------------ set_rules

    @Test fun set_rules_happy_path_shows_only_what_the_kid_confirmed(): Unit = runBlocking {
        val (c, id) = paired()
        val before = kidRules().baseRev
        assertEquals(NetResult.OK, c.applyRules(id, timed()))
        assertEquals(timed(), PassiveRules.of(kidRules()))
        assertTrue(kidRules().baseRev > before)
        val v = v2(c, id)
        assertNull(v.pending)
        assertEquals(kidRules(), v.known!!.rules)
        assertEquals(PARENT_ME, v.known!!.rules.setBy)
        // The same rules again: nothing is sent.
        val opens = transport.opens
        assertEquals(NetResult.OK, c.applyRules(id, timed()))
        assertEquals(opens, transport.opens)
    }

    @Test fun another_parent_changed_the_normal_day_first_conflict_then_reapply_on_top(): Unit = runBlocking {
        val (mine, id) = paired()
        val otherT = FakeTransport(PARENT_OTHER).also { it.add(kid) }
        val other = controller(MemVaultStore(), otherT)
        other.setParentName("אבא")
        val otherId = (other.pair((mine.addParent(id) as AddParentResult.Code).pairingText) as PairResult.Paired).childId
        assertEquals(NetResult.OK, other.refresh(otherId))
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, mine.applyRules(id, timed(30)))
        kid.reachable = true
        assertEquals(NetResult.OK, other.applyRules(otherId, timed(90)))
        assertEquals(NetResult.CONFLICT, mine.refresh(id))
        var v = v2(mine, id)
        assertEquals(RulesNotice.CONFLICT, v.notice)
        assertNull(v.pending)
        assertEquals(timed(30), v.discarded) // mine, kept for "apply again on top"
        assertEquals(timed(90), PassiveRules.of(v.known!!.rules)) // the rules now in force are shown
        assertEquals(PARENT_OTHER, v.known!!.rules.setBy)
        assertEquals(timed(90), PassiveRules.of(kidRules()))
        assertEquals(NetResult.OK, mine.redoRules(id))
        assertEquals(timed(30), PassiveRules.of(kidRules()))
        v = v2(mine, id)
        assertNull(v.notice); assertNull(v.discarded)
    }

    @Test fun applied_false_without_a_newer_baseRev_is_could_not_save_and_retried(): Unit = runBlocking {
        val (c, id) = paired()
        kid.rulesStorage.failWrites = true
        assertEquals(NetResult.KID_ERROR, c.applyRules(id, timed()))
        var v = v2(c, id)
        assertEquals(RulesNotice.KID_COULD_NOT_SAVE, v.notice)
        assertNotNull(v.pending)
        assertEquals(now + 1000, c.nextRetryAt())
        kid.rulesStorage.failWrites = false
        now += 1000
        assertEquals(0, c.retryDue())
        v = v2(c, id)
        assertNull(v.pending); assertNull(v.notice)
        assertEquals(timed(), PassiveRules.of(kidRules()))
    }

    @Test fun a_mode_card_on_a_v2_child_is_a_preset_of_the_normal_day_that_keeps_timers(): Unit = runBlocking {
        val (c, id) = paired()
        c.applyRules(id, timed())
        assertEquals(NetResult.OK, c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList())))
        val b = kidRules().base
        assertEquals(Access.LOCKED, b.others); assertEquals(Calls.PARENTS, b.calls)
        assertTrue(b.apps.all { it.access == Access.LOCKED })
        assertEquals(45, b.card(yt)!!.minutes) // the timer is kept for when the app is open again
        assertEquals(Mode.LIMITED, c.vault.value.child(id)!!.known!!.policy.mode) // home card follows
        assertNull(c.vault.value.child(id)!!.pending) // nothing sent through set_policy
    }

    // ------------------------------------------------------------ act

    @Test fun each_act_op_is_one_act_and_the_kid_reply_is_authoritative(): Unit = runBlocking {
        val (c, id) = paired()
        c.applyRules(id, timed())
        // Lock everything for 30 minutes.
        kid.requests.clear()
        assertEquals(NetResult.OK, c.act(id, NowAction.LockAll("נעול עכשיו", forMin = 30)))
        assertEquals(1, kid.requests.count { it == "act" })
        val lock = kidRules().once.single()
        assertEquals("op1", lock.id)
        assertEquals(T0 + 30 * 60_000L, lock.until)
        assertEquals(Access.LOCKED, lock.change.others)
        assertEquals(kidRules(), v2(c, id).known!!.rules)
        assertTrue(v2(c, id).acts.isEmpty())
        // Open one app for 15 minutes.
        assertEquals(NetResult.OK, c.act(id, NowAction.OpenApp("פתוח: יוטיוב", yt, 15)))
        assertEquals(Access.OPEN, kidRules().once.last().change.named(yt))
        // Calls only until a given time.
        assertEquals(NetResult.OK, c.act(id, NowAction.CallsOnly("רק שיחות", untilAt = T0 + 3_600_000L)))
        assertEquals(Calls.PARENTS, kidRules().once.last().change.calls)
        // End the lock.
        assertEquals(NetResult.OK, c.act(id, NowAction.End("op1")))
        assertTrue(kidRules().once.none { it.id == "op1" })
        // Reset a timer.
        assertEquals(NetResult.OK, c.act(id, NowAction.ResetTimer(yt)))
        assertEquals(T0, kidRules().resetOf(yt))
        // Ending something that already ended: GONE, said in words, nothing changed.
        val rev = kidRules().rev
        assertEquals(NetResult.GONE, c.act(id, NowAction.End("op1")))
        assertEquals(RulesNotice.GONE, v2(c, id).notice)
        assertEquals(rev, kidRules().rev)
        // Reset of an app without a timer is refused by the kid: REJECTED, not retried.
        assertEquals(NetResult.REJECTED, c.act(id, NowAction.ResetTimer("com.whatsapp")))
        assertTrue(v2(c, id).acts.isEmpty())
    }

    @Test fun a_lost_act_reply_is_retried_with_the_same_op_id_after_restart_and_dup_is_success(): Unit = runBlocking {
        val (c, id) = paired()
        kid.dropReplyTo = "act" // the kid applies it, the reply never arrives
        assertEquals(NetResult.BROKEN, c.act(id, NowAction.LockAll("נעול עכשיו")))
        assertEquals(1, kidRules().once.size) // applied on the kid…
        val pend = v2(c, id).acts.single() // …but still waiting here, op id saved with it
        assertEquals("op1", pend.opId)
        // App restart: the waiting op comes back from the vault with the same op id.
        val c2 = controller(MemVaultStore(store.text))
        assertEquals("op1", v2(c2, id).acts.single().opId)
        val rev = kidRules().rev
        now += 1000
        assertEquals(0, c2.retryDue())
        assertTrue(v2(c2, id).acts.isEmpty())
        assertNull(v2(c2, id).notice) // DUP = success, nothing to tell
        assertEquals(1, kidRules().once.size)
        assertEquals(rev, kidRules().rev) // the retry changed nothing on the kid
    }

    @Test fun a_change_that_arrives_after_its_end_is_expired_and_can_be_sent_again(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.act(id, NowAction.LockAll("נעול", forMin = 15)))
        now += 20 * 60_000L; kid.now = now
        kid.reachable = true
        assertEquals(0, c.retryDue())
        var v = v2(c, id)
        assertEquals(RulesNotice.EXPIRED, v.notice)
        assertNotNull(v.expired)
        assertTrue(v.acts.isEmpty())
        assertTrue(kidRules().once.isEmpty())
        assertEquals(NetResult.OK, c.sendExpiredAgain(id))
        val o = kidRules().once.single()
        assertEquals("op2", o.id) // a NEW op id
        assertEquals(now + 15 * 60_000L, o.until) // a fresh end from now
        v = v2(c, id)
        assertNull(v.notice); assertNull(v.expired)
    }

    // ------------------------------------------------------------ vault

    @Test fun a_vault_written_by_0_4_0_still_loads_and_its_pending_change_goes_out_as_v2(): Unit = runBlocking {
        val c = controller(MemVaultStore(VAULT_0_4_0))
        val child = c.vault.value.children.single()
        assertEquals("נועה", child.name)
        assertEquals(KID_ID, child.nodeId)
        assertEquals(Mode.PARTIAL, child.known!!.policy.mode)
        assertEquals(Mode.LIMITED, child.pending!!.draft.mode)
        assertEquals(2, child.pending!!.attempts)
        assertEquals(RulesSupport.UNKNOWN, child.v2.support)
        assertEquals("אמא", c.vault.value.parentName)
        // The kid it belongs to was updated to v2 and accepts this phone.
        kid.parents.pin(com.fire17.parentcontrol.core.PinnedParent(PARENT_ME, "אמא", T0))
        assertEquals(NetResult.OK, c.refresh(child.id))
        val after = c.vault.value.child(child.id)!!
        assertEquals(RulesSupport.V2, after.v2.support)
        assertNull(after.pending); assertNull(after.v2.pending)
        assertEquals(Calls.PARENTS, kidRules().base.calls) // the old LIMITED change, sent as the preset
        assertTrue("set_policy" !in kid.requests)
    }

    @Test fun v2_state_round_trips_through_the_vault(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        c.applyRules(id, timed())
        c.act(id, NowAction.OpenApp("פתוח", yt, 30))
        val back = VaultCodec.decode(store.text!!)
        assertEquals(c.vault.value, back)
        assertTrue(back.child(id)!!.v2.pending != null && back.child(id)!!.v2.acts.size == 1)
    }

    companion object {
        /** A vault as parent 0.4.0 wrote it (VaultCodec v1, no "v2"): frozen, never regenerated. */
        val VAULT_0_4_0: String = """{"v":1,"parentName":"אמא","myNodeId":"$PARENT_ME","key":"AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",""" +
            """"children":[{"id":"c7","name":"נועה","nodeId":"$KID_ID","addr":{"relay":"https://relay.example.org/"},""" +
            """"known":{"policy":{"rev":3,"mode":"PARTIAL","allowlist":["com.whatsapp"],"contacts":[{"name":"אבא","number":"+972501234567"}],"setBy":"$PARENT_ME","ts":1796200000000},""" +
            """"tier":1,"health":{"defaultHome":true,"usageAccess":true,"overlay":true,"notifications":true,"batteryExempt":true,"callRedirection":true},"appVersion":"0.2.0"},""" +
            """"pending":{"mode":"LIMITED","allowlist":[],"contacts":[{"name":"אבא","number":"+972501234567"}],"baseRev":3,"createdAt":1796200000000,"attempts":2,"nextAttemptAt":1796200000000,"blocked":false},""" +
            """"notice":"KID_COULD_NOT_SAVE",""" +
            """"lost":{"mode":"FULL","allowlist":[],"contacts":[]}}]}"""
    }
}
