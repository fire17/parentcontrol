package com.fire17.parentcontrol.kid

import android.net.Uri
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import com.fire17.parentcontrol.kid.logic.CallVerdict

/**
 * DESIGN D10: LIMITED's "calls to parents only". Active only while the kid app holds
 * ROLE_CALL_REDIRECTION (setup checklist). The dialer package is never blocked; the system never
 * routes emergency calls through redirection, and we also pass anything the platform or core calls
 * an emergency number. Any error → the call goes out unmodified (never fail into "cannot call").
 *
 * The dialed number is used for this one decision only: never stored, logged or sent.
 */
class CallRuleService : CallRedirectionService() {
    override fun onPlaceCall(handle: Uri, initialPhoneAccount: PhoneAccountHandle, allowInteractiveResponse: Boolean) {
        val verdict = try {
            val number = handle.schemeSpecificPart
            val kid = Kid.get(this)
            val emergency = number != null && Platform.isEmergencyNumber(this, number)
            if (kid.decisionView().mayCall(number, emergency)) CallVerdict.PLACE else CallVerdict.CANCEL
        } catch (t: Throwable) {
            CallVerdict.PLACE
        }
        if (verdict == CallVerdict.CANCEL) cancelCall() else placeCallUnmodified()
    }
}
