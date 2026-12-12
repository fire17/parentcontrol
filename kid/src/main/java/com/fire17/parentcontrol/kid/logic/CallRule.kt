package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.PolicyEngine

enum class CallVerdict { PLACE, CANCEL }

/**
 * DESIGN D10: LIMITED's "calls to parents only", decided for the CallRedirectionService.
 * Emergency numbers always pass (core's list + the platform's own check). Any doubt → PLACE:
 * a failure must never leave the child unable to call.
 */
class CallRule(private val engine: PolicyEngine = PolicyEngine()) {
    fun decide(policy: Policy, number: String?, platformSaysEmergency: Boolean): CallVerdict = try {
        when {
            platformSaysEmergency -> CallVerdict.PLACE
            number.isNullOrBlank() -> CallVerdict.PLACE
            policy.mode != Mode.LIMITED -> CallVerdict.PLACE
            engine.mayCall(policy, number) -> CallVerdict.PLACE
            else -> CallVerdict.CANCEL
        }
    } catch (e: Exception) {
        CallVerdict.PLACE
    }
}
