package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.GuideBook
import com.fire17.parentcontrol.parent.logic.GuideFlags
import com.fire17.parentcontrol.parent.logic.GuideNav
import com.fire17.parentcontrol.parent.logic.GuideState
import com.fire17.parentcontrol.parent.logic.GuideStep
import com.fire17.parentcontrol.parent.logic.GuideStore
import com.fire17.parentcontrol.parent.logic.GuideTarget
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Band B (PARENT-V2-DESIGN §4.8): the five-step setup card's logic, its flag file, and "the card never sends". */
class GuideTest {
    private class MemGuideStore : GuideStore {
        val files = mutableMapOf<String, String>()
        var failWrites = false
        var writes = 0
        override fun read(childId: String) = files[childId]
        override fun write(childId: String, text: String): Boolean {
            if (failWrites) return false
            writes++; files[childId] = text; return true
        }
        override fun delete(childId: String) { files.remove(childId) }
    }

    private val transport = FakeTransport()
    private var ids = 0
    private val vaultStore = MemVaultStore()
    private val controller = ParentController(store = vaultStore, transport = transport, clock = { T0 },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0), newId = { "child${++ids}" }, io = Dispatchers.Unconfined)

    private fun paired(kid: FakeKid): String = runBlocking {
        if (controller.vault.value.parentName == null) assertTrue(controller.setParentName("אמא"))
        val id = (controller.pair(kid.pairingText()) as PairResult.Paired).childId
        controller.refresh(id)
        id
    }

    // ------------------------------------------------------------ GuideState

    @Test fun nothing_done_counts_zero_and_the_next_is_the_phone() {
        val s = GuideState.of(ready = false, numbers = false, flags = GuideFlags.NONE)
        assertEquals(0, s.count)
        assertEquals(GuideStep.READY, s.next)
        assertFalse(s.complete)
        assertTrue(s.showCard)
        assertFalse(s.showRow)
    }

    @Test fun each_input_ticks_exactly_its_step() {
        assertEquals(setOf(GuideStep.READY), GuideState.of(true, false, GuideFlags.NONE).done)
        assertEquals(setOf(GuideStep.TRY), GuideState.of(false, false, GuideFlags(tried = true)).done)
        assertEquals(setOf(GuideStep.NUMBERS), GuideState.of(false, true, GuideFlags.NONE).done)
        assertEquals(setOf(GuideStep.DAY), GuideState.of(false, false, GuideFlags(day = true)).done)
        assertEquals(setOf(GuideStep.PIN), GuideState.of(false, false, GuideFlags(pin = true)).done)
    }

    @Test fun the_next_step_is_the_first_not_done_in_order() {
        val s = GuideState.of(ready = true, numbers = true, flags = GuideFlags.NONE)
        assertEquals(2, s.count)
        assertEquals(GuideStep.TRY, s.next)
        assertEquals(GuideStep.DAY, GuideState.of(true, true, GuideFlags(tried = true)).next)
        // Steps can be done out of order: the next is still the first open one.
        assertEquals(GuideStep.READY, GuideState.of(false, true, GuideFlags(pin = true, day = true)).next)
    }

    @Test fun five_done_is_complete_and_neither_card_nor_row_shows() {
        val s = GuideState.of(true, true, GuideFlags(tried = true, day = true, pin = true))
        assertEquals(5, s.count)
        assertTrue(s.complete)
        assertNull(s.next)
        assertFalse(s.showCard)
        assertFalse(s.showRow)
        // Hidden and complete: the row is gone too.
        assertFalse(GuideState.of(true, true, GuideFlags(tried = true, day = true, pin = true, hidden = true)).showRow)
    }

    @Test fun hidden_moves_the_card_to_one_row() {
        val s = GuideState.of(true, false, GuideFlags(hidden = true))
        assertFalse(s.showCard)
        assertTrue(s.showRow)
        assertEquals(1, s.count)
    }

    @Test fun finished_means_gone_for_good() {
        val s = GuideState.of(false, false, GuideFlags(finished = true))
        assertFalse(s.showCard)
        assertFalse(s.showRow)
    }

    @Test fun from_a_child_g3_is_the_health_lines_without_info_and_g5_the_numbers(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val id = paired(kid)
        val fresh = GuideState.of(controller.vault.value.child(id)!!, GuideFlags.NONE)
        // Healthy kid in FULL: ready; a fresh phone holds no parents' number.
        assertTrue(fresh.isDone(GuideStep.READY))
        assertFalse(fresh.healthMissing)
        assertFalse(fresh.isDone(GuideStep.NUMBERS))

        // A number in the rules ticks G5 (here through Limited, which needs one).
        controller.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), listOf(Contact("אמא", "050-000-0001"))))
        assertTrue(GuideState.of(controller.vault.value.child(id)!!, GuideFlags.NONE).isDone(GuideStep.NUMBERS))

        // Limited without the call-redirection role is a missing permission: G3 open, "missing" form.
        kid.health = Health(true, true, true, true, true, callRedirection = false)
        controller.refresh(id)
        val missing = GuideState.of(controller.vault.value.child(id)!!, GuideFlags.NONE)
        assertFalse(missing.isDone(GuideStep.READY))
        assertTrue(missing.healthMissing)
    }

    @Test fun an_info_only_line_does_not_open_g3(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        kid.health = Health(true, true, true, notifications = false, batteryExempt = true, callRedirection = false)
        val id = paired(kid)
        val s = GuideState.of(controller.vault.value.child(id)!!, GuideFlags.NONE)
        assertTrue(s.isDone(GuideStep.READY))
        assertFalse(s.healthMissing)
    }

    @Test fun never_read_is_not_ready_and_not_missing() {
        val c = com.fire17.parentcontrol.parent.logic.Child(id = "x", name = "נועה", nodeId = KID_ID)
        val s = GuideState.of(c, GuideFlags.NONE)
        assertFalse(s.isDone(GuideStep.READY))
        assertFalse(s.healthMissing)
        assertEquals(GuideTarget.HEALTH, GuideNav.target(GuideStep.READY, s, hasLockRow = false))
    }

    // ------------------------------------------------------------ where a step leads

    @Test fun each_step_opens_its_place() {
        val open = GuideState.of(false, false, GuideFlags.NONE)
        assertEquals(GuideTarget.HEALTH, GuideNav.target(GuideStep.READY, open, true))
        assertEquals(GuideTarget.NONE, GuideNav.target(GuideStep.READY, GuideState.of(true, false, GuideFlags.NONE), true))
        assertEquals(GuideTarget.LOCK_ROW, GuideNav.target(GuideStep.TRY, open, hasLockRow = true))
        assertEquals(GuideTarget.MODES, GuideNav.target(GuideStep.TRY, open, hasLockRow = false))
        assertEquals(GuideTarget.NUMBERS, GuideNav.target(GuideStep.NUMBERS, open, true))
        assertEquals(GuideTarget.DAY_SHEET, GuideNav.target(GuideStep.DAY, open, true))
        assertEquals(GuideTarget.PIN, GuideNav.target(GuideStep.PIN, open, true))
    }

    // ------------------------------------------------------------ the flag file

    @Test fun flags_round_trip_and_unknown_words_are_ignored() {
        val f = GuideFlags(tried = true, day = false, pin = true, hidden = true, finished = false)
        assertEquals(f, GuideFlags.decode(f.encode()))
        assertEquals(GuideFlags.NONE, GuideFlags.decode(null))
        assertEquals(GuideFlags.NONE, GuideFlags.decode(""))
        assertEquals(GuideFlags(day = true), GuideFlags.decode("  day   later-word\n"))
        assertEquals(GuideFlags(tried = true, day = true, pin = true, hidden = true, finished = true),
            GuideFlags.decode(GuideFlags(true, true, true, true, true).encode()))
    }

    @Test fun the_file_is_named_per_child_and_safe() {
        assertEquals("guide-child1.flag", GuideFlags.fileName("child1"))
        assertEquals("guide-abc.flag", GuideFlags.fileName("../a/b/c"))
    }

    @Test fun the_book_keeps_each_child_apart_and_forgets_on_remove() {
        val s = MemGuideStore()
        val b = GuideBook(s)
        b.markDay("a"); b.hide("a"); b.markPin("b")
        assertEquals(GuideFlags(day = true, hidden = true), b.flags("a"))
        assertEquals(GuideFlags(pin = true), b.flags("b"))
        b.show("a")
        assertEquals(GuideFlags(day = true), b.flags("a"))
        b.forget("a")
        assertEquals(GuideFlags.NONE, b.flags("a"))
        assertEquals(GuideFlags(pin = true), b.flags("b"))
        // Writing the same flags again does not touch the file.
        val n = s.writes
        b.markPin("b")
        assertEquals(n, s.writes)
    }

    @Test fun a_failed_save_still_returns_the_new_flags_for_this_visit() {
        val s = MemGuideStore().also { it.failWrites = true }
        val b = GuideBook(s)
        assertEquals(GuideFlags(hidden = true), b.hide("a"))
        assertEquals(GuideFlags.NONE, b.flags("a"))
    }

    // ------------------------------------------------------------ THE CARD NEVER SENDS (owner's rule)

    /**
     * Hiding the card, bringing it back, opening and closing every step, and "leave it as it is" make no call that
     * reaches the child's phone and change nothing the controller holds: no frame to the kid, no connection opened,
     * no vault save, the same vault. The card's own effects are this phone's flag file only.
     */
    @Test fun hiding_showing_and_every_step_make_no_controller_call(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val id = paired(kid)
        val requests = kid.requests.toList()
        val opens = transport.opens
        val saves = vaultStore.saves
        val vault = controller.vault.value
        val kidRules = kid.rules!!.current()

        val book = GuideBook(MemGuideStore())
        // S-guide-skip: hide at once, then bring it back from the child's page.
        book.hide(id)
        assertTrue(GuideState.of(controller.vault.value.child(id)!!, book.flags(id)).showRow)
        book.show(id)
        assertTrue(GuideState.of(controller.vault.value.child(id)!!, book.flags(id)).showCard)
        // Every step's tap: where it leads (the UI only opens that place), for both forms of G4.
        val st = GuideState.of(controller.vault.value.child(id)!!, book.flags(id))
        for (step in GuideStep.entries) for (lockRow in listOf(true, false)) GuideNav.target(step, st, lockRow)
        // The normal-day sheet: "leave it as it is" and closing it.
        book.markDay(id)
        // Hide again: a parent who hides at once has changed nothing.
        book.hide(id)

        assertEquals(requests, kid.requests)
        assertEquals(opens, transport.opens)
        assertEquals(saves, vaultStore.saves)
        assertEquals(vault, controller.vault.value)
        assertEquals(kidRules, kid.rules!!.current())
    }
}
