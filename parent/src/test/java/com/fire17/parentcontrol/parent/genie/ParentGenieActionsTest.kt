package com.fire17.parentcontrol.parent.genie

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.parent.FakeKid
import com.fire17.parentcontrol.parent.FakeTransport
import com.fire17.parentcontrol.parent.KID2_ID
import com.fire17.parentcontrol.parent.MemVaultStore
import com.fire17.parentcontrol.parent.T0
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.OneTapApply
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The merge point: a Genie `set` through the router and the REAL adapter, the real controller and core's real
 * KidSession (FakeKid), exactly as OneTapApplyTest drives one-tap. No Android, no prefs, no link.
 */
class ParentGenieActionsTest {
    private val lockName = "נעול עכשיו"

    /** One parent phone with one paired child, built the same way every time (same clock, same op ids). */
    private class Phone(v2: Boolean = true) {
        val transport = FakeTransport()
        val kid = transport.add(if (v2) FakeKid(v2 = true) else FakeKid(KID2_ID, v2 = false))
        val store = MemVaultStore()
        private var ops = 0
        val c = ParentController(
            store = store, transport = transport, clock = { T0 },
            backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
            newId = { "child1" }, io = Dispatchers.Unconfined, newOpId = { "op${++ops}" },
        )
        val id: String = runBlocking {
            c.setParentName("אמא")
            val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
            val r = c.refresh(id)
            if (v2) assertEquals(NetResult.OK, r) // an old kid app is refreshed as OneTapApplyTest does, unchecked
            id
        }
        var kicks = 0
    }

    /** Counts every call that reaches the adapter's apply (and so OneTapApply). */
    private class Counting(val inner: GenieActions) : GenieActions {
        var applies = 0
        override fun status() = inner.status()
        override suspend fun apply(action: GenieAction, childSlot: Int): Applied { applies++; return inner.apply(action, childSlot) }
    }

    private fun router(p: Phone, switchOn: Boolean = true): Pair<GenieRouter, Counting> {
        val actions = Counting(ParentGenieActions(controller = { p.c }, lockName = { lockName }, afterWaiting = { p.kicks++ }))
        val log = object : GenieLogBook {
            val rows = mutableListOf<JSONObject>()
            override fun append(row: JSONObject) { rows += row }
            override fun last(n: Int) = rows.takeLast(n)
            override fun total() = rows.size
        }
        return GenieRouter(actions, { true }, { switchOn }, { JSONObject() }, log, { T0 }) to actions
    }

    private fun send(r: GenieRouter, json: String) = runBlocking { r.handle(json.toByteArray()).json }

    @Test fun lockAllIsExactlyTheCallOneTapApplyMakes() {
        val genie = Phone(); val tap = Phone()
        val (r, _) = router(genie)
        genie.kid.requests.clear(); tap.kid.requests.clear()
        val reply = send(r, """{"cmd":"set","action":"LOCK_ALL","slot":1}""")
        val direct = runBlocking { OneTapApply.run(tap.c, switchOn = true, action = OneTap.Action.LOCK_ALL, childId = tap.id, lockName = lockName) }
        assertEquals(OneTap.Outcome.SENT, direct.outcome)
        assertEquals("SENT", reply.getString("outcome"))
        // The same requests reach the child's phone, and it ends up holding the same one-time change.
        assertEquals(tap.kid.requests, genie.kid.requests)
        assertEquals(1, genie.kid.requests.count { it == "act" })
        assertEquals(tap.kid.rules!!.current(), genie.kid.rules!!.current())
        assertEquals(lockName, genie.kid.rules!!.current().once.single().name)
        // The reply's slot is read back through OneTap.now: the lock is in force.
        assertTrue(reply.getJSONArray("slots").getJSONObject(0).getBoolean("lock_on"))
        // And END_LOCK ends it the same way.
        genie.kid.requests.clear(); tap.kid.requests.clear()
        assertEquals("SENT", send(r, """{"cmd":"set","action":"END_LOCK","slot":1}""").getString("outcome"))
        runBlocking { OneTapApply.run(tap.c, true, OneTap.Action.END_LOCK, tap.id, lockName) }
        assertEquals(tap.kid.requests, genie.kid.requests)
        assertEquals(tap.kid.rules!!.current(), genie.kid.rules!!.current())
        assertTrue(genie.kid.rules!!.current().once.isEmpty())
    }

    @Test fun genieSwitchOffReachesNothing() {
        val p = Phone()
        val (r, counting) = router(p, switchOn = false)
        val vaultBefore = p.c.vault.value
        val kidBefore = p.kid.rules!!.current()
        val savesBefore = p.store.saves
        p.kid.requests.clear()
        for (a in GenieAction.entries) {
            val reply = send(r, """{"cmd":"set","action":"${a.name}","slot":1}""")
            assertEquals("OFF", reply.getString("outcome"))
        }
        assertEquals("nothing reached the adapter (so nothing reached OneTapApply)", 0, counting.applies)
        assertTrue(p.kid.requests.isEmpty())
        assertEquals(kidBefore, p.kid.rules!!.current())
        assertEquals(vaultBefore, p.c.vault.value)
        assertEquals(savesBefore, p.store.saves)
    }

    @Test fun emptyListsAnswerNeedsAppAndSendNothing() {
        val p = Phone()
        runBlocking { p.c.applyRules(p.id, PassiveRules(base = Base(Access.OPEN, Calls.ANYONE, emptyList()))) }
        val (r, _) = router(p)
        val vaultBefore = p.c.vault.value
        p.kid.requests.clear()
        for (a in listOf("PARTIAL", "LIMITED")) { // no apps chosen / no parents' numbers
            val reply = send(r, """{"cmd":"set","action":"$a","slot":1}""")
            assertEquals(a, "NEEDS_APP", reply.getString("outcome"))
        }
        assertTrue("nothing reached the child's phone: ${p.kid.requests}", p.kid.requests.isEmpty())
        assertEquals("no controller change at all", vaultBefore, p.c.vault.value)
    }

    @Test fun modeIsSentAndReadBack() {
        val p = Phone()
        runBlocking {
            p.c.applyRules(p.id, PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.whatsapp", Access.OPEN))),
                contacts = listOf(Contact("אבא", "+972501234567"))))
        }
        val (r, _) = router(p)
        val reply = send(r, """{"cmd":"set","action":"LIMITED"}""")
        assertEquals("SENT", reply.getString("outcome"))
        assertEquals("LIMITED", reply.getJSONArray("slots").getJSONObject(0).getString("mode"))
    }

    @Test fun endLockWithNothingToEndIsSentNoLockAndSendsNothing() {
        val p = Phone()
        val (r, _) = router(p)
        p.kid.requests.clear()
        val s = send(r, """{"cmd":"set","action":"END_LOCK","slot":1}""").getJSONArray("slots").getJSONObject(0)
        assertEquals("SENT", s.getString("outcome"))
        assertEquals("no_lock", s.getString("note"))
        assertTrue(p.kid.requests.isEmpty())
    }

    @Test fun endLockCancelsALockStillWaitingToBeDelivered() {
        val p = Phone()
        val (r, _) = router(p)
        p.kid.reachable = false
        assertEquals("WAITING", send(r, """{"cmd":"set","action":"LOCK_ALL","slot":1}""").getString("outcome"))
        assertEquals(1, p.kicks) // a waiting change restarts the app's retry loop
        p.kid.reachable = true
        p.kid.requests.clear()
        val s = send(r, """{"cmd":"set","action":"END_LOCK","slot":1}""").getJSONArray("slots").getJSONObject(0)
        assertEquals("SENT", s.getString("outcome"))
        assertFalse(s.has("note"))
        assertTrue("cancelled here, nothing sent", p.kid.requests.isEmpty())
        assertTrue(p.c.vault.value.child(p.id)!!.v2.acts.isEmpty())
    }

    @Test fun allChildrenWithOneAwayIsTheWorstAndTheOtherWaits() {
        // Two real rules-v2 kids paired to one parent phone: child 1 reachable, child 2 not.
        val transport = FakeTransport()
        val k1 = transport.add(FakeKid(v2 = true))
        val k2 = transport.add(FakeKid(KID2_ID, v2 = true))
        var ids = 0; var ops = 0; var kicks = 0
        val c = ParentController(
            store = MemVaultStore(), transport = transport, clock = { T0 },
            backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
            newId = { "child${++ids}" }, io = Dispatchers.Unconfined, newOpId = { "op${++ops}" },
        )
        val (id1, id2) = runBlocking {
            c.setParentName("אמא")
            val a = (c.pair(k1.pairingText()) as PairResult.Paired).childId
            val b = (c.pair(k2.pairingText()) as PairResult.Paired).childId
            assertEquals(NetResult.OK, c.refresh(a)); assertEquals(NetResult.OK, c.refresh(b))
            a to b
        }
        assertEquals(listOf(id1, id2), c.vault.value.children.map { it.id }) // slot 1 = k1, slot 2 = k2
        k2.reachable = false
        k1.requests.clear(); k2.requests.clear()
        val actions = ParentGenieActions(controller = { c }, lockName = { lockName }, afterWaiting = { kicks++ })
        val log = object : GenieLogBook {
            val rows = mutableListOf<JSONObject>()
            override fun append(row: JSONObject) { rows += row }
            override fun last(n: Int) = rows.takeLast(n)
            override fun total() = rows.size
        }
        val r = GenieRouter(actions, { true }, { true }, { JSONObject() }, log, { T0 })
        val reply = send(r, """{"cmd":"set","action":"LOCK_ALL"}""")

        assertEquals("the worst of SENT and WAITING", "WAITING", reply.getString("outcome"))
        val slots = reply.getJSONArray("slots")
        assertEquals(2, slots.length())
        assertEquals("SENT", slots.getJSONObject(0).getString("outcome"))
        assertTrue(slots.getJSONObject(0).getBoolean("lock_on"))
        assertEquals("WAITING", slots.getJSONObject(1).getString("outcome"))
        assertTrue(slots.getJSONObject(1).getBoolean("waiting"))
        assertFalse(slots.getJSONObject(1).getBoolean("lock_on"))
        // One request to the reachable kid (the controller's sync reads state / rules_state first, as on Home's
        // path; nothing else is written); the other kid got nothing and its lock waits on the parent phone.
        assertEquals(1, k1.requests.count { it == "act" })
        assertEquals(listOf("act"), k1.requests.filterNot { it == "state" || it == "rules_state" })
        assertTrue(k2.requests.isEmpty())
        assertEquals(lockName, k1.rules!!.current().once.single().name)
        assertTrue(k2.rules!!.current().once.isEmpty())
        assertEquals(1, c.vault.value.child(id2)!!.v2.acts.size)
        assertTrue(c.vault.value.child(id1)!!.v2.acts.isEmpty())
        assertEquals("the retry loop is kicked for the waiting one", 1, kicks)
        assertTrue(log.rows.last().isNull("slot"))
        assertEquals("WAITING", log.rows.last().getString("outcome"))
    }

    @Test fun oldKidAppAnswersFailedWithANoteAndSendsNothing() {
        val p = Phone(v2 = false)
        val (r, _) = router(p)
        p.kid.requests.clear()
        for (a in listOf("LOCK_ALL", "END_LOCK")) {
            val s = send(r, """{"cmd":"set","action":"$a","slot":1}""").getJSONArray("slots").getJSONObject(0)
            assertEquals(a, "FAILED", s.getString("outcome"))
            assertEquals(a, "kid_app_old", s.getString("note"))
        }
        assertTrue(p.kid.requests.isEmpty())
    }
}
