package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Usage

/**
 * The kid-local usage ledger (RULES-V2 §4.8, §9). KID-ONLY: it is never sent, never part of a reply,
 * never shown to a parent, and has no wire form (LedgerPrivacyTest fails if that changes).
 *
 * One entry per TIMED app only: when its current period started (trusted time), the foreground ms
 * counted in it (monotonic clock), and the real time elapsed since its last reset (for the 12-hour
 * rule at low clock confidence). Overwritten when a period ends; no history.
 *
 * Counting is fed by the guard's tick: [tick] adds a monotonic delta, so moving the wall clock can
 * never add or remove used time. Thread-safe.
 */
class Ledger(initial: Map<String, Usage> = emptyMap()) {
    private val lock = Any()
    private val entries = LinkedHashMap(initial)

    fun usage(pkg: String): Usage? = synchronized(lock) { entries[pkg] }

    /** For tests and the store. */
    fun snapshot(): Map<String, Usage> = synchronized(lock) { LinkedHashMap(entries) }

    /**
     * One guard tick.
     * @param realMs monotonic time since the previous tick (screen on or off).
     * @param usedMs foreground time to count for [counting] (0 when nothing counts).
     * @param counting the timed app in front whose time counts now (screen on, no call), or null.
     * @param now trusted wall time (a new or rolled entry's period starts here).
     * @param timed the apps that have a timer in the rules in force; null = the rules are not
     *   readable now (keep every entry as it is).
     * @param periodEnded true when the entry's period is over (a reset time was crossed, or a parent reset it).
     * @return true when something changed.
     */
    fun tick(
        realMs: Long,
        usedMs: Long,
        counting: String?,
        now: Long,
        timed: Set<String>?,
        periodEnded: (String, Usage) -> Boolean,
    ): Boolean = synchronized(lock) {
        var changed = false
        if (timed != null) {
            val gone = entries.keys.filter { it !in timed }
            gone.forEach { entries.remove(it) }
            changed = gone.isNotEmpty()
        }
        val real = realMs.coerceAtLeast(0L)
        for ((pkg, u) in entries.entries.toList()) {
            val next = if (periodEnded(pkg, u)) Usage(now, 0L, 0L) else u.copy(realElapsedSinceResetMs = u.realElapsedSinceResetMs + real)
            if (next != u) { entries[pkg] = next; changed = true }
        }
        if (counting != null && (timed == null || counting in timed)) {
            val add = usedMs.coerceIn(0L, MAX_TICK_MS)
            val u = entries[counting] ?: Usage(now, 0L, 0L)
            val next = u.copy(usedMs = u.usedMs + add)
            if (next != entries[counting]) { entries[counting] = next; changed = true }
        }
        changed
    }

    /** Kid-local storage text (FileKv key [KEY]): one `pkg|periodStart|usedMs|realMs` line per timed app. */
    fun storeText(): String = synchronized(lock) {
        entries.entries.joinToString("\n") { (p, u) -> "$p|${u.periodStart}|${u.usedMs}|${u.realElapsedSinceResetMs}" }
    }

    companion object {
        /** FileKv key: app-private storage on the kid phone only. */
        const val KEY = "ledger"

        /** A guard tick never counts more than this (a frozen or delayed loop must not invent usage). */
        const val MAX_TICK_MS = 5_000L

        /** Every 30 s and on screen-off (§4.8): a reboot gives back at most 30 s. */
        const val SAVE_EVERY_MS = 30_000L

        /** Reads [storeText]; malformed lines are dropped (that app starts its period again from 0). */
        fun fromStoreText(raw: String?): Map<String, Usage> {
            val out = LinkedHashMap<String, Usage>()
            for (line in raw?.lines() ?: emptyList()) {
                val p = line.split('|')
                if (p.size != 4 || !com.fire17.parentcontrol.core.Packages.isValid(p[0])) continue
                val start = p[1].toLongOrNull()?.takeIf { it >= 0 } ?: continue
                val used = p[2].toLongOrNull()?.takeIf { it >= 0 } ?: continue
                val real = p[3].toLongOrNull()?.takeIf { it >= 0 } ?: continue
                out[p[0]] = Usage(start, used, real)
            }
            return out
        }
    }
}
