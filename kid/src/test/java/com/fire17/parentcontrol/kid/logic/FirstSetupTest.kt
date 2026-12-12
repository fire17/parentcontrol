package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.kid.logic.FirstSetup.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSetupTest {
    private val everyActive = listOf(null) + Step.entries

    /** The lead's rule: connected when the app starts → exactly today's Root, in every state. */
    @Test fun connectedAtStartNeverSeesSetupInAnyState() {
        for (done in listOf(true, false, null)) assertNull(FirstSetup.autoStart(paired = true, done = done))
        for (active in everyActive) assertNull("active=$active", FirstSetup.screen(paired = true, pairedThisRun = false, active = active))
        // and the watch of a run that starts connected never says "paired here", whatever follows
        val w = PairWatch()
        listOf(true, true, true).forEach { assertFalse(w.observe(it)) }
    }

    @Test fun autoStartOnlyOnAnUnconnectedPhoneNotYetDone() {
        assertEquals(Step.HELLO, FirstSetup.autoStart(paired = false, done = false))
        assertNull(FirstSetup.autoStart(paired = false, done = true))
        assertNull("an unreadable flag opens nothing", FirstSetup.autoStart(paired = false, done = null))
    }

    @Test fun unconnectedKeepsThePageItWasOn() {
        assertEquals(Step.HELLO, FirstSetup.screen(paired = false, pairedThisRun = false, active = Step.HELLO))
        assertEquals(Step.CODE, FirstSetup.screen(paired = false, pairedThisRun = false, active = Step.CODE))
        assertNull(FirstSetup.screen(paired = false, pairedThisRun = false, active = null))
        assertNull("no parent any more: no 'connected' page", FirstSetup.screen(paired = false, pairedThisRun = true, active = Step.CONNECTED))
    }

    @Test fun connectingInThisRunMovesOnToConnected() {
        for (active in listOf(Step.HELLO, Step.CODE, Step.CONNECTED)) {
            assertEquals(Step.CONNECTED, FirstSetup.screen(paired = true, pairedThisRun = true, active = active))
        }
        // slice 2: the permission pages and "ready" show as they are, inside the same session
        assertEquals(Step.PERMS, FirstSetup.screen(paired = true, pairedThisRun = true, active = Step.PERMS))
        assertEquals(Step.READY, FirstSetup.screen(paired = true, pairedThisRun = true, active = Step.READY))
        assertNull("not in setup: the home screen stays as it is", FirstSetup.screen(paired = true, pairedThisRun = true, active = null))
    }

    /** Lead, 3 Dec (slice 2, point 4): the parent removes the phone while the permission pages are open → home. */
    @Test fun noParentAnyMoreDuringThePermissionPagesGoesHome() {
        val w = PairWatch()
        var saved: Step? = Step.CODE
        fun frame(paired: Boolean): Step? {
            val shown = FirstSetup.screen(paired, w.step(paired, saved), saved)
            if (FirstSetup.dropSaved(saved, shown)) { w.reset(); saved = null }
            return shown
        }
        assertEquals(Step.CODE, frame(paired = false))
        assertEquals(Step.CONNECTED, frame(paired = true))
        saved = Step.PERMS // "המשך"
        assertEquals(Step.PERMS, frame(paired = true))
        assertNull("no parent any more: home", frame(paired = false))
        assertNull("and the page is gone for good", saved)
        assertNull(frame(paired = true))
        for (s in listOf(Step.CONNECTED, Step.PERMS, Step.READY)) {
            assertNull("$s without a parent", FirstSetup.screen(paired = false, pairedThisRun = true, active = s))
            assertNull("$s without a parent", FirstSetup.screen(paired = false, pairedThisRun = false, active = s))
        }
    }

    /** A recreation with the process gone (watch new) on a permission page: today's Root, the page dropped. */
    @Test fun aPermissionPageAfterTheProcessDiedIsNeverShown() {
        for (s in listOf(Step.PERMS, Step.READY)) {
            val shown = FirstSetup.screen(paired = true, pairedThisRun = PairWatch().step(true, s), active = s)
            assertNull(shown)
            assertTrue(FirstSetup.dropSaved(s, shown))
        }
    }

    @Test fun pairWatchNeedsFalseThenTrueInTheSameRun() {
        val w = PairWatch()
        assertFalse(w.observe(false))
        assertFalse(w.observe(false))
        assertTrue(w.observe(true))
        assertTrue("stays true for the rest of the run", w.observe(true))
        assertTrue(PairWatch().let { it.observe(false); it.observe(true) })
        assertFalse("a new run (new process) starts over", PairWatch().observe(true))
    }

    /** Lead, 3 Dec: the process lives for weeks. Paired → unpaired → paired with no setup page open: no setup. */
    @Test fun aPairingOutsideSetupNeverCountsLater() {
        val w = PairWatch()
        // first life: unpaired, set up from the card, paired inside the session, then left
        assertFalse(w.step(false, Step.CODE))
        assertTrue(w.step(true, Step.CODE))
        w.reset()
        // days later, same process: parent removed and re-added, no setup page open
        assertFalse(w.step(true, null))
        assertFalse(w.step(false, null))
        assertFalse(w.step(true, null))
        // a stale saved page now (e.g. restored state): the watch starts fresh, so connected-at-start rules
        assertFalse(w.step(true, Step.CODE))
        assertNull(FirstSetup.screen(paired = true, pairedThisRun = w.step(true, Step.CODE), active = Step.CODE))
        assertNull(FirstSetup.screen(paired = true, pairedThisRun = false, active = null))
    }

    /** Lead, 3 Dec: a stale page on a connected phone is dropped, and stays dropped after unpairing. */
    @Test fun aStalePageOnAConnectedPhoneIsDroppedForGood() {
        val w = PairWatch()
        var saved: Step? = Step.CODE // restored state from long ago
        fun frame(paired: Boolean): Step? {
            val shown = FirstSetup.screen(paired, w.step(paired, saved), saved)
            if (FirstSetup.dropSaved(saved, shown)) { w.reset(); saved = null }
            return shown
        }
        assertNull(frame(paired = true)) // connected at start: nothing shown...
        assertNull(saved) // ...and the saved page is gone
        assertNull("the parent removes the phone: no code page by itself", frame(paired = false))
        assertNull(frame(paired = true))
        assertNull(saved)
    }

    @Test fun dropSavedOnlyWhenAPageIsSavedButNotShown() {
        assertTrue(FirstSetup.dropSaved(Step.CODE, null))
        assertFalse(FirstSetup.dropSaved(Step.CODE, Step.CODE))
        assertFalse(FirstSetup.dropSaved(Step.CODE, Step.CONNECTED))
        assertFalse(FirstSetup.dropSaved(null, null))
    }

    @Test fun pairingInsideTheSessionStillCounts() {
        val w = PairWatch()
        assertFalse(w.step(false, null)) // home with the card
        assertFalse(w.step(false, Step.CODE)) // card tapped: the code page
        assertTrue(w.step(true, Step.CODE)) // the parent scanned it
        assertEquals(Step.CONNECTED, FirstSetup.screen(paired = true, pairedThisRun = true, active = Step.CODE))
    }

    @Test fun watchActiveOnlyWithAPageOpen() {
        assertFalse(FirstSetup.watchActive(null))
        for (s in Step.entries) assertTrue(FirstSetup.watchActive(s))
    }

    /** "Where am I after Android's role dialog": the saved page name comes back as the same page. */
    @Test fun theSavedPageSurvivesARecreation() {
        for (s in Step.entries) assertEquals(s, FirstSetup.restore(s.name))
        assertNull(FirstSetup.restore(null))
        assertNull(FirstSetup.restore("SOMETHING_ELSE"))
        // recreated on the code page, still unconnected → the code page again
        assertEquals(Step.CODE, FirstSetup.screen(paired = false, pairedThisRun = false, active = FirstSetup.restore("CODE")))
        // recreated after the process died, already connected → today's Root (the watch is new)
        assertNull(FirstSetup.screen(paired = true, pairedThisRun = PairWatch().observe(true), active = FirstSetup.restore("CODE")))
    }
}
