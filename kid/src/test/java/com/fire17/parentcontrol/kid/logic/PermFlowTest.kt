package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.kid.logic.PermFlow.Page
import com.fire17.parentcontrol.kid.logic.PermPlan.Granted
import com.fire17.parentcontrol.kid.logic.PermPlan.Perm
import com.fire17.parentcontrol.kid.logic.SetupBlock.Host
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermFlowTest {
    private val none = Granted()
    private val all = Granted(true, true, true, true, true, true, true, true, true)
    private val five = PermPlan.steps(none)

    @Test fun countsComeFromTheFrozenPlan() {
        val f = PermFlow.start(five, none)
        assertEquals(Page.Ask(Perm.NOTIFICATIONS, 1, 5), f.page())
        // shorter plan on a phone where two are granted: "1 of 3", never a fixed five
        val g = Granted(notifications = true, home = true)
        assertEquals(Page.Ask(Perm.USAGE, 1, 3), PermFlow.start(PermPlan.steps(g), g).page())
    }

    @Test fun aGrantMovesForwardButNeverRenumbers() {
        var f = PermFlow.start(five, none)
        f = f.next(Granted(notifications = true))
        assertEquals(Page.Ask(Perm.HOME, 2, 5), f.page())
        // usage granted elsewhere while on HOME: still "2 of 5" (frozen), and HOME stays on screen
        assertEquals(Page.Ask(Perm.HOME, 2, 5), f.next(Granted(notifications = true, usage = true)).page())
        // HOME granted: usage is skipped by itself, the count stays out of 5
        assertEquals(Page.Ask(Perm.ASSISTANT, 4, 5), f.next(Granted(notifications = true, home = true, usage = true)).page())
    }

    @Test fun currentGrantedOnlyForTheStepOnScreen() {
        val f = PermFlow.start(five, none)
        assertFalse(f.currentGranted(Granted(usage = true)))
        assertTrue(f.currentGranted(Granted(notifications = true)))
    }

    @Test fun skipIsNeverADeadEnd() {
        var f = PermFlow.start(five, none)
        repeat(5) { f = f.skip(none) }
        assertEquals(Page.Optional, f.page())
        assertEquals(five, f.skipped)
        assertEquals(Page.Done, f.optionalContinue().page())
        // skipping on the optional page or when done changes nothing
        assertEquals(f, f.skip(none))
    }

    @Test fun theLastPageNamesOnlyWhatIsStillMissing() {
        var f = PermFlow.start(five, none)
        f = f.skip(none).skip(none)
        assertEquals(listOf(Perm.NOTIFICATIONS, Perm.HOME), f.skipped)
        assertEquals(listOf(Perm.HOME), PermFlow.stillSkipped(f.skipped, Granted(notifications = true)))
    }

    @Test fun withoutTheAssistantTwoTakeItsPlace() {
        val g = Granted(notifications = true, home = true, usage = true)
        var f = PermFlow.start(PermPlan.steps(g), g)
        assertEquals(Page.Ask(Perm.ASSISTANT, 1, 2), f.page())
        f = f.withoutTheAssistant(g)
        assertTrue(f.withoutAssistant)
        assertEquals(Page.Ask(Perm.OVERLAY, 1, 3), f.page())
        assertEquals(listOf(Perm.OVERLAY, Perm.BATTERY, Perm.CALL_FILTER), f.plan)
        // overlay already granted: only battery replaces it
        val g2 = g.copy(overlay = true)
        assertEquals(listOf(Perm.BATTERY, Perm.CALL_FILTER), PermFlow.start(PermPlan.steps(g2), g2).withoutTheAssistant(g2).plan)
        // not on the assistant step: nothing changes
        val h = PermFlow.start(five, none)
        assertEquals(h, h.withoutTheAssistant(none))
    }

    @Test fun choosingTheAssistantLaterMakesTheTwoUnneeded() {
        val g = Granted(notifications = true, home = true, usage = true)
        val f = PermFlow.start(PermPlan.steps(g), g).withoutTheAssistant(g)
        assertEquals(Page.Ask(Perm.CALL_FILTER, 3, 3), f.next(g.copy(assistant = true)).page())
        assertTrue(PermFlow.stillSkipped(listOf(Perm.OVERLAY, Perm.BATTERY), g.copy(assistant = true)).isEmpty())
    }

    @Test fun theOptionalPageIsLeftOutWhenNothingOptionalIsMissing() {
        val g = all.copy(callFilter = false)
        val f = PermFlow.start(PermPlan.steps(g), g)
        assertEquals(Page.Ask(Perm.CALL_FILTER, 1, 1), f.page())
        assertEquals(Page.Done, f.next(all).page())
        assertEquals(Page.Optional, f.next(all.copy(callPhone = false)).page())
        assertEquals(Page.Done, PermFlow.start(emptyList(), all).page())
    }

    /** Lead, decision 4: "where am I after Android's role dialog" — save, restore → the same place. */
    @Test fun saveRestoreGivesTheSamePlace() {
        val g = Granted(notifications = true)
        val f = PermFlow.start(five, none).next(g).skip(g).withoutTheAssistant(g)
        val cases = listOf(
            PermFlow.start(five, none),
            PermFlow.start(five, none).next(g),
            PermFlow.start(five, none).next(g).skip(g),
            PermFlow.start(PermPlan.steps(g.copy(home = true, usage = true)), g.copy(home = true, usage = true)).withoutTheAssistant(g),
            f,
            PermFlow.start(emptyList(), none),
            PermFlow.start(emptyList(), none).optionalContinue(),
        )
        for (c in cases) {
            val back = PermFlow.restore(c.save())
            assertEquals(c, back)
            assertEquals(c.page(), back!!.page())
        }
    }

    @Test fun anUnreadableSaveStartsOver() {
        for (bad in listOf(null, "", "x", "p=NOPE;i=0;s=;w=0;o=0", "p=HOME;i=5;s=;w=0;o=0", "p=HOME;i=0;s=;w=2;o=0", "p=HOME,HOME;i=0;s=;w=0;o=0")) {
            assertNull("[$bad]", PermFlow.restore(bad))
        }
    }

    @Test fun whichScreenEachStepOpens() {
        assertEquals(Host.OWN_DIALOG, SetupBlock.host(Perm.NOTIFICATIONS, 33))
        assertEquals(Host.SETTINGS, SetupBlock.host(Perm.NOTIFICATIONS, 32))
        assertEquals(Host.ROLE_DIALOG, SetupBlock.host(Perm.HOME, 34))
        assertEquals(Host.ROLE_DIALOG, SetupBlock.host(Perm.CALL_FILTER, 34))
        for (p in listOf(Perm.USAGE, Perm.ASSISTANT, Perm.OVERLAY, Perm.BATTERY, Perm.NOTIF_HIDE)) assertEquals(Host.SETTINGS, SetupBlock.host(p, 34))
        assertEquals(Host.OWN_DIALOG, SetupBlock.host(Perm.CALL_PHONE, 34))
    }

    @Test fun theBlockedLineFollowsTheGuardsAnswer() {
        assertFalse(SetupBlock.blocked(Host.OWN_DIALOG, settingsOpen = false, controllerOpen = false))
        assertTrue(SetupBlock.blocked(Host.SETTINGS, settingsOpen = false, controllerOpen = true))
        assertFalse(SetupBlock.blocked(Host.SETTINGS, settingsOpen = true, controllerOpen = false))
        assertTrue(SetupBlock.blocked(Host.ROLE_DIALOG, settingsOpen = true, controllerOpen = false))
        assertFalse(SetupBlock.blocked(Host.ROLE_DIALOG, settingsOpen = false, controllerOpen = true))
        // no usage access yet: the guard sees nothing, so nothing is covered and no line shows
        for (h in Host.entries) assertFalse(SetupBlock.blocked(h, settingsOpen = false, controllerOpen = false, guardSees = false))
        // a parent's allowlist that holds the one this phone has opens it
        assertTrue(SetupBlock.open(SetupBlock.CONTROLLERS) { it == "com.google.android.permissioncontroller" })
        assertFalse(SetupBlock.open(SetupBlock.CONTROLLERS) { false })
        assertFalse(SetupBlock.open(emptyList()) { true })
    }
}
