package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.Request
import com.fire17.parentcontrol.kid.logic.CodeIssuePolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessTest {
    @Test fun firstCodeIsFreeBeforePairing() {
        assertEquals(Decision.ALLOW, CodeIssuePolicy.fromKidUi(paired = false, pinSet = false, pinGranted = false))
        assertEquals(Decision.ALLOW, CodeIssuePolicy.fromKidUi(paired = false, pinSet = true, pinGranted = false))
    }

    @Test fun afterPairingTheKidUiNeedsTheParentPin() {
        assertEquals(Decision.NEED_PIN, CodeIssuePolicy.fromKidUi(paired = true, pinSet = true, pinGranted = false))
        assertEquals(Decision.ALLOW, CodeIssuePolicy.fromKidUi(paired = true, pinSet = true, pinGranted = true))
    }

    @Test fun afterPairingWithNoPinSetOnlyAddParentWorks() {
        assertEquals(Decision.NO_PIN_SET, CodeIssuePolicy.fromKidUi(paired = true, pinSet = false, pinGranted = false))
        assertEquals(Decision.NO_PIN_SET, CodeIssuePolicy.fromKidUi(paired = true, pinSet = false, pinGranted = true))
    }

    /** End to end with core: after pairing, the code is burned; only add_parent from a pinned parent mints one. */
    @Test fun addParentFromPinnedParentStillMintsACode() {
        val kv = FileKv(tempDir())
        val parents = KvParentStore(kv)
        val codes = KvPairingCodeStore(kv)
        val s = KidSession(PolicyStore(KvPolicyStorage(kv)), parents, codes, TestCatalogue(), TestDevice(), TestClock())
        val first = s.issueCode()
        assertTrue(s.handle(PARENT_A, Request.Pair(first, "אבא")).reply is Reply.Paired)
        assertEquals(null, codes.load())
        val paired = parents.all().isNotEmpty()
        assertEquals(Decision.NO_PIN_SET, CodeIssuePolicy.fromKidUi(paired, pinSet = false, pinGranted = false))
        val minted = (s.handle(PARENT_A, Request.AddParent).reply as Reply.NewCode).code
        assertNotEquals(first, minted)
        assertEquals(minted, codes.load())
        assertTrue(s.handle(STRANGER, Request.AddParent).reply is Reply.Error)
    }

    @Test fun pinGrantExpiresAndDiesOnReboot() {
        val g = PinGrant.start(MonoTime(1_000, 3))
        assertTrue(g.isValid(MonoTime(1_000 + PinGrant.DEFAULT_MS - 1, 3)))
        assertFalse(g.isValid(MonoTime(1_000 + PinGrant.DEFAULT_MS, 3)))
        assertFalse(g.isValid(MonoTime(2_000, 4)))
        assertFalse(g.isValid(MonoTime(500, 3)))
    }

    @Test fun emergencyNeverUsesActionCall() {
        assertEquals(Dialing.How.EMERGENCY_DIALER, Dialing.emergency(true))
        assertEquals(Dialing.How.DIAL, Dialing.emergency(false))
        assertEquals(Dialing.How.CALL, Dialing.parent(true))
        assertEquals(Dialing.How.DIAL, Dialing.parent(false))
    }

    @Test fun emergencyButtonsAreEmergencyAndAlwaysCallable() {
        assertTrue(EmergencyButtons.allAreEmergency())
        val limitedNoContacts = policy(Mode.LIMITED, contacts = emptyList())
        for (b in EmergencyButtons.ALL) assertEquals(CallVerdict.PLACE, CallRule().decide(limitedNoContacts, b.number, false))
        assertEquals(listOf("100", "101", "102"), EmergencyButtons.ALL.map { it.number })
    }
}
