package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

class CallRuleTest {
    private val r = CallRule()

    @Test fun limitedPlacesParentsInAnyFormatAndCancelsOthers() {
        val p = policy(Mode.LIMITED)
        assertEquals(CallVerdict.PLACE, r.decide(p, DAD, false))
        assertEquals(CallVerdict.PLACE, r.decide(p, "050-123-4567", false))
        assertEquals(CallVerdict.PLACE, r.decide(p, "00972501234567", false))
        assertEquals(CallVerdict.CANCEL, r.decide(p, "0509999999", false))
        assertEquals(CallVerdict.CANCEL, r.decide(p, "*21*0509999999#", false)) // USSD forward: not a contact
    }

    @Test fun emergencyAlwaysPlacedInLimited() {
        val p = policy(Mode.LIMITED, contacts = emptyList())
        for (n in listOf("100", "101", "102", "112", "911")) assertEquals(n, CallVerdict.PLACE, r.decide(p, n, false))
        assertEquals(CallVerdict.PLACE, r.decide(p, "1201", true)) // platform says emergency
    }

    @Test fun otherModesPlaceEverything() {
        assertEquals(CallVerdict.PLACE, r.decide(policy(Mode.FULL), "0509999999", false))
        assertEquals(CallVerdict.PLACE, r.decide(policy(Mode.PARTIAL), "0509999999", false))
    }

    @Test fun missingNumberIsPlaced() {
        assertEquals(CallVerdict.PLACE, r.decide(policy(Mode.LIMITED), null, false))
        assertEquals(CallVerdict.PLACE, r.decide(policy(Mode.LIMITED), "", false))
    }
}
