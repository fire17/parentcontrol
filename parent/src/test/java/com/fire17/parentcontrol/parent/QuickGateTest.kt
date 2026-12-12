package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.KnownState
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.PendingChange
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.QuickGate
import com.fire17.parentcontrol.parent.logic.QuickGate.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickGateTest {
    private val health = Health(true, true, true, true, true, true)
    private val dad = Contact("אבא", "+972501234567")

    private fun child(mode: Mode, allow: List<String> = emptyList(), contacts: List<Contact> = emptyList(), pending: PolicyDraft? = null) =
        Child(
            id = "c1", name = "נועה", nodeId = "n".repeat(64),
            known = KnownState(Policy(4, mode, allow, contacts, "", 0), 2, health, "0.2.0"),
            pending = pending?.let { PendingChange(it, 4, 0) },
        )

    @Test fun applies_only_when_every_condition_holds() {
        assertEquals(Verdict.APPLY, QuickGate.decide(keyguardLocked = false, freshPromptPassed = true, childKnown = true, modeValid = true))
        // Every combination with at least one condition failing is refused.
        for (mask in 0 until 16) {
            val locked = mask and 1 != 0
            val fresh = mask and 2 != 0
            val known = mask and 4 != 0
            val valid = mask and 8 != 0
            val v = QuickGate.decide(locked, fresh, known, valid)
            assertEquals("mask=$mask", !locked && fresh && known && valid, v == Verdict.APPLY)
        }
    }

    @Test fun locked_phone_or_no_prompt_never_applies() {
        assertEquals(Verdict.PHONE_LOCKED, QuickGate.decide(keyguardLocked = true, freshPromptPassed = true, childKnown = true, modeValid = true))
        assertEquals(Verdict.NO_FRESH_PROMPT, QuickGate.decide(keyguardLocked = false, freshPromptPassed = false, childKnown = true, modeValid = true))
        assertEquals(Verdict.UNKNOWN_CHILD, QuickGate.decide(keyguardLocked = false, freshPromptPassed = true, childKnown = false, modeValid = true))
        assertEquals(Verdict.INVALID_MODE, QuickGate.decide(keyguardLocked = false, freshPromptPassed = true, childKnown = true, modeValid = false))
    }

    @Test fun prompt_is_fresh_only_inside_the_window() {
        assertFalse(QuickGate.isFresh(null, 1_000))
        assertTrue(QuickGate.isFresh(1_000, 1_000))
        assertTrue(QuickGate.isFresh(1_000, 1_000 + QuickGate.FRESH_MS))
        assertFalse(QuickGate.isFresh(1_000, 1_001 + QuickGate.FRESH_MS))
        assertFalse("clock went backwards", QuickGate.isFresh(5_000, 4_999))
    }

    @Test fun mode_extra_is_parsed_strictly() {
        assertEquals(Mode.LIMITED, QuickGate.parseMode("LIMITED"))
        assertEquals(Mode.FULL, QuickGate.parseMode("FULL"))
        assertNull(QuickGate.parseMode(null))
        assertNull(QuickGate.parseMode("limited"))
        assertNull(QuickGate.parseMode("OFF"))
        assertNull(QuickGate.parseMode(""))
    }

    @Test fun draft_changes_only_the_mode_and_starts_from_pending() {
        val c = child(Mode.FULL, allow = listOf("a.b"), contacts = listOf(dad))
        assertEquals(PolicyDraft(Mode.LIMITED, listOf("a.b"), listOf(dad)), QuickGate.draftFor(c, Mode.LIMITED))
        val withPending = child(Mode.FULL, pending = PolicyDraft(Mode.PARTIAL, listOf("x.y"), listOf(dad)))
        assertEquals(PolicyDraft(Mode.LIMITED, listOf("x.y"), listOf(dad)), QuickGate.draftFor(withPending, Mode.LIMITED))
    }

    @Test fun empty_list_modes_are_refused_like_the_child_screen() {
        val c = child(Mode.FULL)
        assertNull("PARTIAL with no apps", QuickGate.draftFor(c, Mode.PARTIAL))
        assertNull("LIMITED with no parents' numbers", QuickGate.draftFor(c, Mode.LIMITED))
        assertEquals(Mode.FULL, QuickGate.draftFor(c, Mode.FULL)?.mode)
        val noState = Child(id = "c2", name = "", nodeId = "n".repeat(64))
        assertNull(QuickGate.draftFor(noState, Mode.LIMITED))
        assertEquals(Mode.FULL, QuickGate.draftFor(noState, Mode.FULL)?.mode)
    }

    @Test fun outcome_words() {
        assertEquals(QuickGate.Outcome.SENT, QuickGate.outcome(NetResult.OK, stillPending = false))
        assertEquals(QuickGate.Outcome.WAITING, QuickGate.outcome(NetResult.UNREACHABLE, stillPending = true))
        assertEquals(QuickGate.Outcome.WAITING, QuickGate.outcome(NetResult.OFFLINE, stillPending = true))
        assertEquals(QuickGate.Outcome.FAILED, QuickGate.outcome(NetResult.CONFLICT, stillPending = false))
        assertEquals(QuickGate.Outcome.FAILED, QuickGate.outcome(NetResult.NOT_PAIRED, stillPending = false))
    }

    @Test fun actions_cover_every_mode_once() {
        assertEquals(Mode.entries.toSet(), QuickGate.ACTION_ORDER.toSet())
        assertEquals(3, QuickGate.ACTION_ORDER.size)
    }
}
