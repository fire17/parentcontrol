package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy

/**
 * "Device owner" support (owner's request, 2026-12-02 16:30: he saw a glimpse of a blocked app
 * before the block screen and asked for the status that prevents the opening itself).
 *
 * The app NEVER makes itself device owner. Android grants that status only through a command a
 * person runs from a computer, on a phone with no accounts. Until then everything here does nothing.
 *
 * As device owner the app uses exactly ONE ability: pausing ("suspending") the apps the parent has
 * not allowed, so their icons are greyed and a tap does not open them. No wipe, no reset, no forced
 * lock, no password change: the admin declaration requests no policies, and a test scans the code.
 *
 * Everything that touches Android goes through [OwnerPort], so the rules below are unit-tested.
 */
interface OwnerPort {
    fun isOwner(): Boolean

    /** Returns the packages that could NOT be changed. */
    fun setSuspended(pkgs: Set<String>, suspended: Boolean): Set<String>

    /** False for a package that is not installed. */
    fun isSuspended(pkg: String): Boolean

    /** Give the status back: the app becomes an ordinary app again. */
    fun clearOwner()
}

object OwnerPlan {
    /**
     * Which apps to pause now: launchable apps the existing allow rule ([GuardDecider.isAllowed])
     * refuses. Never paused, whatever the mode:
     *  - this app, and everything always allowed (dialer, emergency dialer, system UI, telecom);
     *  - protected packages (Settings, installers, stores): the screen guard keeps covering those,
     *    because a parent may need Settings to get out of a bad state;
     *  - [neverPause]: keyboards (pausing the keyboard would make the parent PIN impossible to type)
     *    and every home screen on the phone.
     * FULL (which includes "released" and "the parent's settings could not be read") pauses nothing.
     */
    fun toPause(
        decider: GuardDecider,
        policy: Policy,
        alwaysAllowed: Set<String>,
        protectedPackages: Set<String>,
        ownPackage: String,
        neverPause: Set<String>,
        launchable: Collection<String>,
    ): Set<String> {
        return toPause(policy.mode == Mode.FULL, alwaysAllowed, protectedPackages, ownPackage, neverPause, launchable) {
            decider.isAllowed(policy, alwaysAllowed, protectedPackages, it)
        }
    }

    /** The same over any allow rule: [openAll] = nothing is blocked now; [allowed] = the kid's [KidDecision]. */
    fun toPause(
        openAll: Boolean,
        alwaysAllowed: Set<String>,
        protectedPackages: Set<String>,
        ownPackage: String,
        neverPause: Set<String>,
        launchable: Collection<String>,
        allowed: (String) -> Boolean,
    ): Set<String> {
        if (openAll) return emptySet()
        return launchable.filterTo(LinkedHashSet()) { pkg ->
            pkg != ownPackage &&
                pkg !in alwaysAllowed &&
                pkg !in protectedPackages &&
                pkg !in neverPause &&
                !allowed(pkg)
        }
    }
}

object OwnerSync {
    /**
     * Make the phone match [want]. [record] is what this app paused earlier. Returns the new record:
     * what is paused by us now, plus anything we failed to un-pause (so it is retried, never forgotten).
     * Not device owner → nothing is touched.
     */
    fun apply(port: OwnerPort, want: Set<String>, record: Set<String>): Set<String> {
        if (!port.isOwner()) return record
        val letGo = record - want
        val stillHeld = if (letGo.isEmpty()) emptySet() else port.setSuspended(letGo, false)
        val refused = if (want.isEmpty()) emptySet() else port.setSuspended(want, true)
        return (want - refused) + stillHeld
    }
}

object OwnerRelease {
    sealed interface Result {
        /** The app is not device owner: nothing to give back. */
        object NotOwner : Result

        /** Every app is un-paused and the status is given back. */
        object Done : Result

        /** Some apps would stay paused, so the status was KEPT: the parent can try again. */
        data class StillPaused(val pkgs: Set<String>) : Result

        /** Android did not take the status back. */
        object StillOwner : Result
    }

    /**
     * Give the device-owner status back, safely: first un-pause everything in [candidates] (what we
     * recorded plus every launchable app), check that nothing is still paused, and only then clear
     * the status. If an app would stay paused the status is kept, because without it this app could
     * no longer un-pause that app.
     */
    fun run(port: OwnerPort, candidates: Set<String>): Result {
        if (!port.isOwner()) return Result.NotOwner
        if (candidates.isNotEmpty()) port.setSuspended(candidates, false)
        var stuck = candidates.filterTo(LinkedHashSet()) { port.isSuspended(it) }
        if (stuck.isNotEmpty()) {
            port.setSuspended(stuck, false) // one more try
            stuck = stuck.filterTo(LinkedHashSet()) { port.isSuspended(it) }
            if (stuck.isNotEmpty()) return Result.StillPaused(stuck)
        }
        port.clearOwner()
        return if (port.isOwner()) Result.StillOwner else Result.Done
    }
}
