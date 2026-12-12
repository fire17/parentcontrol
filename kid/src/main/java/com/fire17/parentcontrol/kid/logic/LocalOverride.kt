package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy

/**
 * Tamper-resistant time for the override and the PIN lock (lead review, point 1). [elapsedMs] is
 * `SystemClock.elapsedRealtime()`: monotonic since boot; the child cannot move it from Settings.
 * [boot] is a boot marker (`Settings.Global.BOOT_COUNT`, or [UNKNOWN_BOOT] if unreadable).
 * Wall-clock time is never used for either decision.
 */
data class MonoTime(val elapsedMs: Long, val boot: Int) {
    companion object {
        const val UNKNOWN_BOOT: Int = -1
    }
}

/**
 * A local mode override the parent sets ON the kid phone with the parent PIN, for when the parent
 * phone is unreachable. It never changes the stored policy (rev stays the parent app's), and it is
 * over when ANY of these holds: its duration has elapsed (monotonic clock), the phone rebooted
 * (boot marker changed, or the monotonic clock is below the start), or the parent app applied a
 * newer policy (rev > [baseRev]).
 */
data class LocalOverride(
    val mode: Mode,
    val startElapsedMs: Long,
    val durationMs: Long,
    val baseRev: Long,
    val boot: Int,
) {
    fun isActive(now: MonoTime, currentRev: Long): Boolean =
        now.boot == boot &&
            now.elapsedMs >= startElapsedMs &&
            durationMs in 1..MAX_DURATION_MS &&
            now.elapsedMs - startElapsedMs < durationMs &&
            currentRev <= baseRev

    /** Remaining time, 0 if not active. */
    fun remainingMs(now: MonoTime, currentRev: Long): Long =
        if (!isActive(now, currentRev)) 0L else durationMs - (now.elapsedMs - startElapsedMs)

    fun encode(): String = "${mode.name}|$startElapsedMs|$durationMs|$baseRev|$boot"

    companion object {
        /** Durations offered on the PIN screen. */
        val DURATIONS_MIN: List<Int> = listOf(15, 60, 180)
        const val MAX_DURATION_MS: Long = 180L * 60_000L

        fun start(mode: Mode, minutes: Int, now: MonoTime, currentRev: Long): LocalOverride =
            LocalOverride(mode, now.elapsedMs, minutes.coerceIn(1, 180).toLong() * 60_000L, currentRev, now.boot)

        fun decode(s: String?): LocalOverride? {
            val p = s?.split('|') ?: return null
            if (p.size != 5) return null
            val mode = Mode.fromWire(p[0]) ?: return null
            val start = p[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val dur = p[2].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val rev = p[3].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val boot = p[4].toIntOrNull() ?: return null
            return LocalOverride(mode, start, dur, rev, boot)
        }
    }
}

/** The policy the guard, the home grid and the call rule enforce right now. */
object EffectivePolicy {
    fun of(stored: Policy, override: LocalOverride?, now: MonoTime): Policy =
        if (override != null && override.isActive(now, stored.rev) && override.mode != stored.mode) {
            stored.copy(mode = override.mode)
        } else {
            stored
        }
}

/**
 * Rate limit for parent-PIN tries on the kid phone: [freeTries] wrong tries are free, then each
 * further wrong try locks for [baseLockMs] doubling, capped at [maxLockMs]. Monotonic time only.
 * A reboot never shortens a lock: [rebase] restarts any lock in force at its FULL length (the
 * time spent before the reboot is unknowable without wall-clock time, which the child controls).
 */
class PinLimiter(
    private val freeTries: Int = 5,
    private val baseLockMs: Long = 30_000L,
    private val maxLockMs: Long = 15L * 60_000L,
) {
    /** [lockLenMs] 0 = no lock. The lock runs from [lockStartMs] (elapsed) for [lockLenMs]. */
    data class State(val failures: Int, val lockStartMs: Long, val lockLenMs: Long, val boot: Int) {
        fun encode(): String = "$failures|$lockStartMs|$lockLenMs|$boot"

        companion object {
            fun clear(boot: Int): State = State(0, 0L, 0L, boot)

            /**
             * Unreadable state reads as "one full lock" (fail closed for the PIN, never for calls),
             * except a missing value, which is a clean slate.
             */
            fun decode(s: String?, now: MonoTime, maxLockMs: Long = 15L * 60_000L): State {
                if (s == null) return clear(now.boot)
                val p = s.split('|')
                val f = p.getOrNull(0)?.toIntOrNull()?.takeIf { it >= 0 }
                val st = p.getOrNull(1)?.toLongOrNull()?.takeIf { it >= 0 }
                val len = p.getOrNull(2)?.toLongOrNull()?.takeIf { it in 0..maxLockMs }
                val b = p.getOrNull(3)?.toIntOrNull()
                if (p.size != 4 || f == null || st == null || len == null || b == null) return State(0, now.elapsedMs, maxLockMs, now.boot)
                return State(f, st, len, b)
            }
        }
    }

    /** Call before every use: after a reboot, a lock in force restarts at its full length. */
    fun rebase(s: State, now: MonoTime): State {
        val rebooted = s.boot != now.boot || now.elapsedMs < s.lockStartMs
        if (!rebooted) return s
        return if (s.lockLenMs > 0) State(s.failures, now.elapsedMs, s.lockLenMs, now.boot) else State(s.failures, 0L, 0L, now.boot)
    }

    fun waitMs(s: State, now: MonoTime): Long {
        if (s.lockLenMs <= 0) return 0L
        val r = rebase(s, now)
        return (r.lockStartMs + r.lockLenMs - now.elapsedMs).coerceIn(0L, r.lockLenMs.coerceAtMost(maxLockMs))
    }

    fun canTry(s: State, now: MonoTime): Boolean = waitMs(s, now) == 0L

    fun onFailure(s: State, now: MonoTime): State {
        val f = s.failures + 1
        if (f < freeTries) return State(f, 0L, 0L, now.boot)
        val shift = (f - freeTries).coerceAtMost(20)
        val lock = (baseLockMs shl shift).coerceAtMost(maxLockMs)
        return State(f, now.elapsedMs, lock, now.boot)
    }

    fun onSuccess(now: MonoTime): State = State.clear(now.boot)
}
