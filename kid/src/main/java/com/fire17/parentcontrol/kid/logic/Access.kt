package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.PolicyEngine

/**
 * Who may create a pairing code FROM THE KID UI (lead review stage c, point 1).
 *
 * - Not paired yet → the setup screen issues the first code freely.
 * - Paired (at least one pinned parent, or the parent store is unreadable: fail closed) → the
 *   kid UI may issue a code only after a correct parent PIN ([PinGrant]); with no PIN set, never.
 *   A pinned parent can always get one with `add_parent` (core's KidSession, not this class).
 *
 * Otherwise the child opens setup, pairs a second phone of their own as a "parent", and sets FULL.
 */
object CodeIssuePolicy {
    enum class Decision { ALLOW, NEED_PIN, NO_PIN_SET }

    fun fromKidUi(paired: Boolean, pinSet: Boolean, pinGranted: Boolean): Decision = when {
        !paired -> Decision.ALLOW
        !pinSet -> Decision.NO_PIN_SET
        pinGranted -> Decision.ALLOW
        else -> Decision.NEED_PIN
    }
}

/**
 * A short-lived "the parent PIN was just entered correctly" grant, in memory only. Needed for the
 * PIN-gated actions (local override, new pairing code). Monotonic time + boot marker, like
 * [LocalOverride]: moving the clock cannot extend it, a reboot ends it.
 */
data class PinGrant(val startElapsedMs: Long, val boot: Int, val lengthMs: Long = DEFAULT_MS) {
    fun isValid(now: MonoTime): Boolean =
        now.boot == boot && now.elapsedMs >= startElapsedMs && now.elapsedMs - startElapsedMs < lengthMs

    companion object {
        const val DEFAULT_MS: Long = 3L * 60_000L
        fun start(now: MonoTime): PinGrant = PinGrant(now.elapsedMs, now.boot)
    }
}

/**
 * How a call is started (lead review stage c, points 2 + 3). Emergency numbers NEVER use
 * ACTION_CALL (Android does not let a normal app place them): the system emergency dialer if it
 * resolves, else ACTION_DIAL pre-filled (no permission needed). Parent numbers: ACTION_CALL only
 * with CALL_PHONE granted, else ACTION_DIAL pre-filled.
 */
object Dialing {
    enum class How { CALL, DIAL, EMERGENCY_DIALER }

    fun parent(callPhoneGranted: Boolean): How = if (callPhoneGranted) How.CALL else How.DIAL

    fun emergency(emergencyDialerResolves: Boolean): How =
        if (emergencyDialerResolves) How.EMERGENCY_DIALER else How.DIAL
}

/**
 * The emergency sheet's buttons. Which numbers to offer is an owner decision still open (lead);
 * for now Israel's police, MDA and fire. Every one must be in core's emergency list.
 */
object EmergencyButtons {
    enum class Kind { POLICE, AMBULANCE, FIRE }
    data class Button(val kind: Kind, val number: String)

    val ALL: List<Button> = listOf(
        Button(Kind.POLICE, "100"),
        Button(Kind.AMBULANCE, "101"),
        Button(Kind.FIRE, "102"),
    )

    fun allAreEmergency(engine: PolicyEngine = PolicyEngine()): Boolean = ALL.all { engine.isEmergency(it.number) }
}
