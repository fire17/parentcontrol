package com.fire17.parentcontrol.kid.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectCardTest {
    @Test fun cardShowsOnlyWhileNoParentIsConnected() {
        assertTrue(ConnectCard.visible(paired = false))
        assertFalse(ConnectCard.visible(paired = true))
    }

    @Test fun copyHintShowsOnlyWhileNoParentIsConnected() {
        assertTrue(ConnectCard.copyHintVisible(paired = false))
        assertFalse(ConnectCard.copyHintVisible(paired = true))
    }

    @Test fun shortScreensGetTheCompactCard() {
        assertTrue(ConnectCard.compact(screenHeightDp = 640))
        assertTrue(ConnectCard.compact(screenHeightDp = 719))
        assertFalse(ConnectCard.compact(screenHeightDp = 720))
        assertFalse(ConnectCard.compact(screenHeightDp = 800))
    }

    @Test fun anActiveCodeIsShownAndNoNewOneIsMinted() {
        var minted = 0
        val shown = ConnectCard.codeToShow("A") { minted++; "B" }
        assertEquals("A", shown)
        assertEquals(0, minted)
    }

    @Test fun withNoActiveCodeExactlyOneIsMinted() {
        var minted = 0
        val shown = ConnectCard.codeToShow(null) { minted++; "B" }
        assertEquals("B", shown)
        assertEquals(1, minted)
    }

    @Test fun aRefusedIssueShowsNothing() {
        assertNull(ConnectCard.codeToShow(null) { null })
    }

    /** The card's tap goes through the same policy as the setup button: unpaired is always ALLOW. */
    @Test fun unpairedPolicyAllowsTheCardsCode() {
        assertEquals(CodeIssuePolicy.Decision.ALLOW, CodeIssuePolicy.fromKidUi(paired = false, pinSet = false, pinGranted = false))
        assertEquals(CodeIssuePolicy.Decision.ALLOW, CodeIssuePolicy.fromKidUi(paired = false, pinSet = true, pinGranted = false))
    }
}
