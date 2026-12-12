package com.fire17.parentcontrol.core

/** Where a time anchor came from (§4.8). */
public enum class AnchorSource { PARENT, NETWORK }

/**
 * A wall time known to be right at a monotonic instant of one boot: wall = [wallMs] when
 * `elapsedRealtime` was [elapsedMs] on boot [boot] (boot marker as in kid's MonoTime).
 */
public data class Anchor(val wallMs: Long, val elapsedMs: Long, val boot: Int, val src: AnchorSource) {
    /** This anchor's wall time projected to [elapsedMs] on the same boot. */
    public fun at(elapsedMs: Long): Long = wallMs + (elapsedMs - this.elapsedMs)
}

/**
 * The stored trusted-clock state (§4.8, kid-local only). [floorWallMs] = the highest trusted time
 * ever seen (lowered only by a fresh anchor: "a parent anchor also repairs the floor").
 * [checkpointWallMs] at [checkpointElapsedMs] on [checkpointBoot] = the last trusted time written
 * (every minute).
 */
public data class ClockState(
    val anchor: Anchor? = null,
    val floorWallMs: Long = 0L,
    val checkpointWallMs: Long = 0L,
    val checkpointElapsedMs: Long = 0L,
    val checkpointBoot: Int = UNKNOWN,
) {
    public companion object {
        public const val UNKNOWN: Int = -1
    }
}

/** What the platform says right now. Never stored. */
public data class ClockReading(
    /** `SystemClock.elapsedRealtime()`. */
    val elapsedMs: Long,
    /** Boot marker (`Settings.Global.BOOT_COUNT`, or [ClockState.UNKNOWN]). */
    val boot: Int,
    /** `System.currentTimeMillis()`: the child can move it. */
    val systemWallMs: Long,
    /** `Settings.Global.AUTO_TIME` is on. */
    val autoTimeOn: Boolean,
)

/**
 * Trusted time (§7), pure: every input is passed in, nothing reads a clock.
 *
 * 1. Same boot, anchored: `anchor.wallMs + (elapsed − anchor.elapsedMs)`. System clock changes are
 *    ignored (it is never read on this path).
 * 2. After a reboot, no anchor yet: the system clock only if automatic time is on, never below the floor.
 * 3. Otherwise (low confidence, `ok = false`): `max(floor, checkpoint + time since the checkpoint)`;
 *    after a reboot "time since the checkpoint" is the time since boot (the phone's off-time is
 *    unknowable, so the schedule can only be delayed, never moved forward).
 */
public object TrustClock {
    /** §7: at low confidence an automatic timer reset also needs this much real elapsed time. */
    public const val AUTO_RESET_MIN_REAL_MS: Long = 12L * 3_600_000L

    /** §7: a parent and a network anchor that differ by more than this → the network one wins. */
    public const val MAX_ANCHOR_DISAGREEMENT_MS: Long = 2L * 60_000L

    /** True when the anchor can be used at [r] (same boot, monotonic clock not below it). */
    public fun anchorValid(a: Anchor?, r: ClockReading): Boolean =
        a != null && r.boot != ClockState.UNKNOWN && a.boot == r.boot && r.elapsedMs >= a.elapsedMs

    public fun now(s: ClockState, r: ClockReading): TrustedTime {
        val a = s.anchor
        if (a != null && anchorValid(a, r)) return TrustedTime(a.at(r.elapsedMs), ok = true)
        if (r.autoTimeOn) return TrustedTime(maxOf(r.systemWallMs, s.floorWallMs), ok = true)
        val sameBoot = r.boot != ClockState.UNKNOWN && s.checkpointBoot == r.boot && r.elapsedMs >= s.checkpointElapsedMs
        val sinceCheckpoint = if (sameBoot) r.elapsedMs - s.checkpointElapsedMs else r.elapsedMs
        return TrustedTime(maxOf(s.floorWallMs, s.checkpointWallMs + sinceCheckpoint), ok = false)
    }

    /**
     * Pick between a parent anchor and a network anchor (either may be null): if both exist and
     * disagree by more than [MAX_ANCHOR_DISAGREEMENT_MS] (compared at the same monotonic instant)
     * the network clock wins; otherwise the parent's.
     */
    public fun choose(parent: Anchor?, network: Anchor?): Anchor? {
        if (parent == null) return network
        if (network == null || network.boot != parent.boot) return parent
        val diff = parent.at(network.elapsedMs) - network.wallMs
        return if (diff > MAX_ANCHOR_DISAGREEMENT_MS || diff < -MAX_ANCHOR_DISAGREEMENT_MS) network else parent
    }

    /** A fresh anchor: stored, and it repairs the floor (the floor becomes the anchored time). */
    public fun anchor(s: ClockState, a: Anchor, r: ClockReading): ClockState {
        if (a.boot != r.boot) return s
        val wall = a.at(r.elapsedMs)
        return s.copy(anchor = a, floorWallMs = wall, checkpointWallMs = wall, checkpointElapsedMs = r.elapsedMs, checkpointBoot = r.boot)
    }

    /** The every-minute checkpoint: the floor only ever rises here. */
    public fun checkpoint(s: ClockState, r: ClockReading): ClockState {
        val t = now(s, r).wallMs
        return s.copy(floorWallMs = maxOf(s.floorWallMs, t), checkpointWallMs = t, checkpointElapsedMs = r.elapsedMs, checkpointBoot = r.boot)
    }

    /** §7: an automatic reset fires at high confidence, or at low confidence after ≥ 12 h of real time since the last reset. */
    public fun autoResetAllowed(t: TrustedTime, realElapsedSinceResetMs: Long): Boolean =
        t.ok || realElapsedSinceResetMs >= AUTO_RESET_MIN_REAL_MS
}
