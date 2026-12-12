package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.LaterEdit
import com.fire17.parentcontrol.parent.logic.LaterKind
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.NowAction
import com.fire17.parentcontrol.parent.logic.NowChoices
import com.fire17.parentcontrol.parent.logic.NowOps
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.QuietDay
import com.fire17.parentcontrol.parent.logic.StartDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Slice 3: the "just for now" sheets and the old rows build their actions in ONE place (NowChoices, moved out of
 * RightNow). These pin each choice's NowAction and arguments exactly as the old row built them, and what counts as
 * a quiet day (no H7 on Home).
 */
class NowChoicesTest {
    private val names = NowChoices.Names(lock = "נעול עכשיו", calls = "רק שיחות", openFmt = "פתוח: %s", later = "נעילה מתוכננת")
    private var now = T0
    private val transport = FakeTransport()
    private var ids = 0
    private val store = MemVaultStore()
    private val c = ParentController(store = store, transport = transport, clock = { now },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0), newId = { "child${++ids}" }, io = Dispatchers.Unconfined)

    private fun v2Child(): Pair<FakeKid, String> = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        assertTrue(c.setParentName("אמא"))
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        c.refresh(id)
        kid to id
    }

    // ------------------------------------------------------------ each choice = the old row's action

    @Test fun lock_choices_are_30_60_and_until_i_end() {
        assertEquals(listOf(30, 60, null), NowChoices.LOCK_MINUTES)
        assertEquals(NowAction.LockAll("נעול עכשיו", forMin = 30), NowChoices.lock(names, 30))
        assertEquals(NowAction.LockAll("נעול עכשיו", forMin = 60), NowChoices.lock(names, 60))
        assertEquals(NowAction.LockAll("נעול עכשיו", forMin = null), NowChoices.lock(names, null))
    }

    @Test fun calls_choices_are_next_seven_and_until_i_end(): Unit = runBlocking {
        val (_, id) = v2Child()
        val rules = c.vault.value.child(id)!!.v2.known!!.rules
        assertEquals(listOf(NowOps.nextAt(rules, 7 * 60, now), null), NowChoices.callsUntil(rules, now))
        val seven = NowChoices.callsUntil(rules, now)[0]
        assertEquals(NowAction.CallsOnly("רק שיחות", untilAt = seven), NowChoices.calls(names, seven))
        assertEquals(NowAction.CallsOnly("רק שיחות", untilAt = null), NowChoices.calls(names, null))
    }

    @Test fun open_choices_name_the_app_or_its_package() {
        assertEquals(listOf(15, 30, 60), NowChoices.OPEN_MINUTES)
        assertEquals(NowAction.OpenApp("פתוח: WhatsApp", "com.whatsapp", 30), NowChoices.open(names, AppInfo("com.whatsapp", "WhatsApp"), 30))
        assertEquals(NowAction.OpenApp("פתוח: com.x", "com.x", 15), NowChoices.open(names, AppInfo("com.x", ""), 15))
    }

    @Test fun later_names_follow_the_old_rules(): Unit = runBlocking {
        val (_, id) = v2Child()
        val rules = c.vault.value.child(id)!!.v2.known!!.rules
        val lockLater = LaterEdit.begin(LaterKind.LOCK, rules, now)
        assertEquals("נעילה מתוכננת", NowChoices.laterName(lockLater, names, null))
        assertEquals("נעול עכשיו", NowChoices.laterName(lockLater.copy(day = StartDay.NOW), names, null))
        assertEquals("רק שיחות", NowChoices.laterName(LaterEdit.begin(LaterKind.CALLS, rules, now), names, null))
        val open = LaterEdit.begin(LaterKind.OPEN, rules, now, "com.whatsapp")
        assertEquals("פתוח: WhatsApp", NowChoices.laterName(open, names, AppInfo("com.whatsapp", "WhatsApp")))
        assertEquals("פתוח: com.whatsapp", NowChoices.laterName(open, names, AppInfo("com.whatsapp", "")))
        assertEquals("פתוח: com.whatsapp", NowChoices.laterName(open, names, AppInfo("com.other", "Other")))
    }

    @Test fun a_choice_reaches_the_kid_as_one_act_with_these_arguments(): Unit = runBlocking {
        val (kid, id) = v2Child()
        assertEquals(NetResult.OK, c.act(id, NowChoices.lock(names, 30)))
        val once = kid.rules!!.current().once.single()
        assertEquals("נעול עכשיו", once.name)
        assertTrue(once.end != null && once.end!! > now)
        assertEquals(1, kid.requests.count { it == "act" })
        // "End" on that row is one act too, and leaves nothing active.
        assertEquals(NetResult.OK, c.act(id, NowChoices.end(once)))
        assertTrue(kid.rules!!.current().once.none { !it.hasEndedAt(now) })
    }

    // ------------------------------------------------------------ the quiet day (§5.1: no H7)

    @Test fun quiet_day_is_nothing_active_scheduled_waiting_or_pending(): Unit = runBlocking {
        val (kid, id) = v2Child()
        fun quiet() = c.vault.value.child(id)!!.v2.let { QuietDay.of(it.known!!.rules, it, now) }
        assertTrue(quiet())

        // Active: a lock in force.
        c.act(id, NowChoices.lock(names, 30))
        assertFalse(quiet())
        val once = c.vault.value.child(id)!!.v2.known!!.rules.once.single()
        c.act(id, NowChoices.end(once))
        assertTrue(quiet())

        // Scheduled for later: not active yet, still not quiet.
        val rules = c.vault.value.child(id)!!.v2.known!!.rules
        val f = LaterEdit.begin(LaterKind.LOCK, rules, now)
        assertEquals(NetResult.OK, c.actLater(id, f, "נעילה מתוכננת"))
        assertTrue(c.vault.value.child(id)!!.v2.known!!.rules.once.single().let { (it.from ?: 0) > now })
        assertFalse(quiet())
        c.act(id, NowChoices.end(c.vault.value.child(id)!!.v2.known!!.rules.once.single()))
        assertTrue(quiet())

        // An act still on its way (the phone is off).
        kid.reachable = false
        c.act(id, NowChoices.lock(names, 60))
        assertFalse(quiet())
        c.cancelAct(id, c.vault.value.child(id)!!.v2.acts.single().opId)
        assertTrue(quiet())

        // A normal-day change still waiting for the phone.
        val d = c.vault.value.child(id)!!.v2.editBase()!!
        c.applyRules(id, com.fire17.parentcontrol.parent.logic.RulesEdit.setMinutes(d, "com.whatsapp", 30))
        assertTrue(c.vault.value.child(id)!!.v2.pending != null)
        assertFalse(quiet())
    }
}
