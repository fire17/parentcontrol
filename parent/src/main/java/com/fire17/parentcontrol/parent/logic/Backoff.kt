package com.fire17.parentcontrol.parent.logic

/**
 * Retry delays for a pending change while the kid phone is unreachable: base · 2^attempt, capped,
 * with up to [jitterFraction] random spread so two parent phones do not retry in lock-step.
 * Pure: the random source is injected, so tests are deterministic.
 */
class Backoff(
    val baseMs: Long = 5_000,
    val maxMs: Long = 5 * 60_000,
    val jitterFraction: Double = 0.2,
    private val random: () -> Double = Math::random,
) {
    init {
        require(baseMs > 0 && maxMs >= baseMs) { "bad backoff bounds" }
        require(jitterFraction in 0.0..1.0) { "jitter must be 0..1" }
    }

    /** Delay before retry number [attempt] (0 = first retry). Never above [maxMs], never below 0. */
    fun delayMs(attempt: Int): Long {
        val a = attempt.coerceIn(0, 30)
        val raw = if (a >= 62) maxMs else (baseMs shl a).let { if (it <= 0 || it > maxMs) maxMs else it }
        val jitter = (raw * jitterFraction * random()).toLong()
        return (raw - jitter).coerceIn(0, maxMs)
    }
}
