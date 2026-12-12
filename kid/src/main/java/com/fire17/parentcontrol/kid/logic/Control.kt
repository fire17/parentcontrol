package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy

/**
 * Who may change HOW this phone is guarded, from the kid phone itself (owner's request,
 * 2026-12-02 15:08): stop being the home screen, stop being the assistant, switch to lock-only,
 * release the phone, and bring all of it back.
 *
 * Same rule as a new pairing code ([CodeIssuePolicy]):
 * - not paired yet → free (this is the parent setting the phone up);
 * - paired → only inside a correct-parent-PIN grant ([PinGrant]); with no PIN set, never.
 *
 * Otherwise the child opens this screen and releases the phone.
 */
object ControlAccess {
    enum class Decision { ALLOW, NEED_PIN, NO_PIN_SET }

    fun of(paired: Boolean, pinSet: Boolean, pinGranted: Boolean): Decision = when {
        !paired -> Decision.ALLOW
        !pinSet -> Decision.NO_PIN_SET
        pinGranted -> Decision.ALLOW
        else -> Decision.NEED_PIN
    }
}

/**
 * "Released": a parent, with the PIN, switched the guarding off on this phone. The stored policy
 * is kept untouched (so bringing the guard back restores exactly what the parent set); only what
 * is ENFORCED becomes FULL: the guard, the home grid and the call rule all read the enforced policy.
 */
object Released {
    fun enforced(stored: Policy, released: Boolean): Policy =
        if (released && stored.mode != Mode.FULL) stored.copy(mode = Mode.FULL) else stored

    /** Stored as "1". Anything else, or an unreadable value, means NOT released (the guard stays on). */
    fun decode(raw: String?): Boolean = raw == ON
    const val ON = "1"
}

/** How the phone is guarded: we are the home screen, or we only lock what is not allowed. */
enum class Enforcement {
    /** The kid app is the phone's home screen: the child sees only what is allowed. */
    LAUNCHER,

    /** The phone keeps its own home screen; an app that is not allowed is covered when opened. */
    LOCK_ONLY;

    companion object {
        /** Lock-only is simply "we do not offer ourselves as the home screen". */
        fun of(offersHome: Boolean): Enforcement = if (offersHome) LAUNCHER else LOCK_ONLY
    }
}
