package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KidSessionTest {
    private val storage = MemStorage()
    private val store = PolicyStore(storage)
    private val parents = MemParents()
    private val codes = MemCodes()
    private val device = FakeDevice()
    private val clock = FakeClock()
    private var seq = 0
    private val gen = { listOf("AAAAAA", "BBBBBB", "CCCCCC", "DDDDDD", "EEEEEE", "FFFFFF")[seq++ % 6] }
    private val s = KidSession(store, parents, codes, FakeCatalogue(), device, clock, gen)

    private val authFail = Outcome(Reply.Error(ErrorCode.AUTH), close = true)
    private val nonPair = listOf(
        Request.State, Request.Apps, Request.Icon("com.whatsapp"), Request.SetPolicy(policy(Mode.LIMITED, rev = 1)),
        Request.SetPin(PinHash.hash("1234", PinHash.MIN_ITERATIONS)), Request.AddParent,
    )

    private fun pairA(): String {
        val c = s.issueCode()
        assertEquals(Outcome(Reply.Paired(device.deviceName()), close = false), s.handle(PARENT_A, Request.Pair(c, "אבא")))
        return c
    }

    @Test fun unpinnedCallerGetsAuthErrorOnEveryNonPairCmd() {
        s.issueCode()
        for (r in nonPair) assertEquals(r.cmd.wire, authFail, s.handle(STRANGER, r))
        // and nothing changed
        assertEquals(Policy.UNPAIRED, store.current())
        assertNull(device.pinHash)
        assertEquals("AAAAAA", s.activeCode()) // add_parent from a stranger did not rotate
    }

    @Test fun unpinnedCallerStillLockedOutAfterAParentPaired() {
        pairA()
        for (r in nonPair) assertEquals(authFail, s.handle(STRANGER, r))
    }

    @Test fun successfulPairPinsCallerAndBurnsCode() {
        val c = pairA()
        assertTrue(parents.isPinned(PARENT_A))
        assertEquals("אבא", parents.all().single().name)
        assertEquals(clock.t, parents.all().single().pairedAt)
        assertNull(s.activeCode())
        // pinned parent can now use everything
        assertTrue(s.handle(PARENT_A, Request.State).reply is Reply.State)
        // reused code: auth error, even from another node
        assertEquals(authFail, s.handle(PARENT_B, Request.Pair(c, "אמא")))
        assertFalse(parents.isPinned(PARENT_B))
    }

    @Test fun pairWhenNoCodeIsActiveFails() {
        assertEquals(authFail, s.handle(PARENT_A, Request.Pair("AAAAAA", "x")))
        assertFalse(parents.isPinned(PARENT_A))
    }

    @Test fun wrongCodeIsAuthErrorAndCodeSurvivesFewerThanFiveTries() {
        s.issueCode()
        repeat(4) { assertEquals(authFail, s.handle(STRANGER, Request.Pair("ZZZZZZ", "x"))) }
        assertEquals("AAAAAA", s.activeCode())
        assertEquals(Reply.Paired(device.deviceName()), s.handle(PARENT_A, Request.Pair("AAAAAA", "אבא")).reply)
    }

    @Test fun fiveWrongTriesRotateTheCode() {
        s.issueCode()
        repeat(5) { assertEquals(authFail, s.handle(STRANGER, Request.Pair("ZZZZZZ", "x"))) }
        assertEquals("BBBBBB", s.activeCode())
        // old code is dead now
        assertEquals(authFail, s.handle(PARENT_A, Request.Pair("AAAAAA", "אבא")))
        // counter restarted: 4 more wrong tries do not rotate the new code
        repeat(3) { s.handle(STRANGER, Request.Pair("ZZZZZZ", "x")) }
        assertEquals("BBBBBB", s.activeCode())
        assertTrue(s.handle(PARENT_A, Request.Pair("BBBBBB", "אבא")).reply is Reply.Paired)
    }

    @Test fun codeComparisonNormalizesHumanTyping() {
        s.issueCode()
        assertTrue(s.handle(PARENT_A, Request.Pair("aaa-aaa", "אבא")).reply is Reply.Paired)
    }

    @Test fun secondParentViaAddParent() {
        pairA()
        val out = s.handle(PARENT_A, Request.AddParent)
        assertFalse(out.close)
        val code = (out.reply as Reply.NewCode).code
        assertEquals("BBBBBB", code)
        assertEquals(code, s.activeCode())
        assertTrue(s.handle(PARENT_B, Request.Pair(code, "אמא")).reply is Reply.Paired)
        assertEquals(setOf(PARENT_A, PARENT_B), parents.all().map { it.nodeId }.toSet())
        assertNull(s.activeCode())
        // both parents are authorised
        assertTrue(s.handle(PARENT_B, Request.State).reply is Reply.State)
        assertTrue(s.handle(PARENT_A, Request.State).reply is Reply.State)
        // and the second code is burned too
        assertEquals(authFail, s.handle(STRANGER, Request.Pair(code, "x")))
    }

    @Test fun addParentReplacesAPendingCode() {
        pairA()
        val first = (s.handle(PARENT_A, Request.AddParent).reply as Reply.NewCode).code
        val second = (s.handle(PARENT_A, Request.AddParent).reply as Reply.NewCode).code
        assertNotEquals(first, second)
        assertEquals(authFail, s.handle(PARENT_B, Request.Pair(first, "אמא")))
    }

    @Test fun pinnedParentRepairingWithBurnedCodeGetsAuthButStaysPinned() {
        val c = pairA()
        assertEquals(authFail, s.handle(PARENT_A, Request.Pair(c, "אבא")))
        assertTrue(parents.isPinned(PARENT_A))
    }

    @Test fun setPolicyAppliesWithRevRuleAndStamps() {
        pairA()
        clock.t = 5000
        val r1 = s.handle(PARENT_A, Request.SetPolicy(policy(Mode.LIMITED, rev = 1).copy(setBy = PARENT_B, ts = 1))).reply as Reply.PolicyResult
        assertEquals(Mode.LIMITED, r1.policy.mode); assertEquals(PARENT_A, r1.policy.setBy); assertEquals(5000, r1.policy.ts)
        val stale = s.handle(PARENT_A, Request.SetPolicy(policy(Mode.FULL, rev = 1))).reply as Reply.PolicyResult
        assertEquals(Mode.LIMITED, stale.policy.mode) // answers with the resulting policy either way
        assertEquals(1, stale.policy.rev)
    }

    @Test fun stateAppsIconSetPin() {
        pairA()
        val st = s.handle(PARENT_A, Request.State).reply as Reply.State
        assertEquals(1, st.tier); assertEquals(device.health(), st.health); assertEquals("0.1.0", st.appVersion)
        assertEquals(2, (s.handle(PARENT_A, Request.Apps).reply as Reply.Apps).apps.size)
        assertTrue(s.handle(PARENT_A, Request.Icon("com.whatsapp")).reply is Reply.Icon)
        assertEquals(Reply.Error(ErrorCode.NOT_FOUND), s.handle(PARENT_A, Request.Icon("com.not.here")).reply)
        val h = PinHash.hash("2468", PinHash.MIN_ITERATIONS)
        assertEquals(Reply.Ok, s.handle(PARENT_A, Request.SetPin(h)).reply)
        assertEquals(h, device.pinHash)
    }

    @Test fun stateCarriesOptionalAddrAndNeverFailsOnIt() {
        pairA()
        assertNull((s.handle(PARENT_A, Request.State).reply as Reply.State).addr)
        device.addr = KidAddr("https://relay.example/", listOf("10.0.0.5:4242"))
        assertEquals(device.addr, (s.handle(PARENT_A, Request.State).reply as Reply.State).addr)
        device.addrThrows = true
        val st = s.handle(PARENT_A, Request.State).reply as Reply.State
        assertNull(st.addr)
        assertTrue(st.health.callRedirection)
    }

    @Test fun malformedFrames() {
        pairA()
        val garbage = JSONObject("""{"cmd":"rm -rf"}""")
        assertEquals(Outcome(Reply.Error(ErrorCode.BAD_REQUEST), false), s.handleFrame(PARENT_A, garbage))
        assertEquals(authFail, s.handleFrame(STRANGER, garbage))
        assertTrue(s.handleFrame(PARENT_A, JSONObject("""{"cmd":"state"}""")).reply is Reply.State)
        assertEquals(authFail, s.handleFrame(STRANGER, JSONObject("""{"cmd":"state"}""")))
    }

    @Test fun invalidRemoteNodeIdIsAuthError() {
        s.issueCode()
        assertEquals(authFail, s.handle("", Request.Pair("AAAAAA", "x")))
        assertEquals("AAAAAA", s.activeCode())
    }

    @Test fun storageFailureDuringPairNeverLeavesCodeReusable() {
        s.issueCode()
        parents.failPin = true
        assertEquals(authFail, s.handle(PARENT_A, Request.Pair("AAAAAA", "אבא")))
        assertFalse(parents.isPinned(PARENT_A))
        assertNull(s.activeCode())
    }

    @Test fun internalErrorsBecomeInternalReplyNotCrash() {
        pairA()
        val broken = KidSession(store, parents, codes, object : AppCatalogue {
            override fun launchableApps(): List<AppInfo> = error("pm died")
            override fun iconPng(pkg: String): ByteArray? = null
        }, device, clock)
        assertEquals(Outcome(Reply.Error(ErrorCode.INTERNAL), false), broken.handle(PARENT_A, Request.Apps))
    }

    @Test fun defaultGeneratorProducesWellFormedCodes() {
        val real = KidSession(store, parents, MemCodes(), FakeCatalogue(), device, clock)
        assertTrue(PairingCode.isWellFormed(real.issueCode()))
    }
}
