package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.kid.logic.PermPlan.Applies
import com.fire17.parentcontrol.kid.logic.PermPlan.Granted
import com.fire17.parentcontrol.kid.logic.PermPlan.Perm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermPlanTest {
    private val all = Granted(true, true, true, true, true, true, true, true, true)

    @Test fun nothingGrantedAsksTheFiveInOrder() {
        assertEquals(listOf(Perm.NOTIFICATIONS, Perm.HOME, Perm.USAGE, Perm.ASSISTANT, Perm.CALL_FILTER), PermPlan.steps(Granted()))
    }

    @Test fun aGrantedPermissionIsNotShown() {
        assertEquals(listOf(Perm.NOTIFICATIONS, Perm.ASSISTANT, Perm.CALL_FILTER), PermPlan.steps(Granted(home = true, usage = true)))
        assertTrue(PermPlan.steps(all).isEmpty())
    }

    @Test fun assistantGrantedHidesTheTwoOthers() {
        val plan = PermPlan.steps(Granted(assistant = true), withoutAssistant = true)
        assertTrue(Perm.OVERLAY !in plan && Perm.BATTERY !in plan && Perm.ASSISTANT !in plan)
    }

    @Test fun withoutTheAssistantTwoTakeItsPlace() {
        assertEquals(
            listOf(Perm.NOTIFICATIONS, Perm.HOME, Perm.USAGE, Perm.OVERLAY, Perm.BATTERY, Perm.CALL_FILTER),
            PermPlan.steps(Granted(), withoutAssistant = true),
        )
        assertEquals(listOf(Perm.BATTERY), PermPlan.steps(all.copy(battery = false, assistant = false), withoutAssistant = true))
    }

    @Test fun aStepThatDoesNotApplyIsNotInThePlan() {
        val lockOnly = PermPlan.steps(Granted(), Applies(home = false))
        assertTrue(Perm.HOME !in lockOnly)
        val noRole = PermPlan.steps(Granted(), Applies(callFilter = false))
        assertTrue(Perm.CALL_FILTER !in noRole)
    }

    @Test fun countsComeFromThePlan() {
        val plan = PermPlan.steps(Granted(notifications = true, home = true))
        assertEquals(1 to 3, PermPlan.position(plan, Perm.USAGE))
        assertEquals(3 to 3, PermPlan.position(plan, Perm.CALL_FILTER))
        assertNull(PermPlan.position(plan, Perm.HOME))
    }

    @Test fun optionalRows() {
        assertEquals(listOf(Perm.CALL_PHONE, Perm.NOTIF_HIDE), PermPlan.optional(Granted()))
        assertEquals(listOf(Perm.NOTIF_HIDE), PermPlan.optional(Granted(callPhone = true)))
        assertTrue(PermPlan.optional(all).isEmpty())
    }
}
