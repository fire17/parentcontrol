package com.fire17.parentcontrol.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The kid's TRUSTED time (§7): what [TrustClock.now] returns. [ok] = false on the low-confidence
 * source (`timeOk` on the wire).
 */
public data class TrustedTime(val wallMs: Long, val ok: Boolean = true)

/**
 * Kid-local usage of ONE timed app for its current period (§4.8). An INPUT of [RulesEngine.decide]
 * only: it has no codec, is never part of [Rules], and is never sent anywhere.
 *
 * @property periodStart trusted time the current period began (or the timer was set).
 * @property usedMs foreground time counted in this period (monotonic clock).
 * @property realElapsedSinceResetMs summed elapsedRealtime since the last reset (the 12 h rule).
 */
public data class Usage(val periodStart: Long, val usedMs: Long, val realElapsedSinceResetMs: Long)

/** Device facts the engine needs but cannot know: both sets are built on the kid phone. */
public data class Device(
    /** [AlwaysAllowed.of]: own app, default dialer, in-call UI, system UI, emergency dialer. */
    val alwaysAllowed: Set<String>,
    /** D11: Settings, package installers, app stores (kid's ProtectedPackages.build). */
    val protectedPackages: Set<String> = emptySet(),
)

/** Which step of §5 decided. */
public enum class Layer { ALWAYS, OVERRIDE, ONCE, WEEKLY, BASE, TIMER, DEFAULT }

/**
 * One decision (§5). [reason] is the deciding window's name, [Verdict.LOCKED], [Verdict.TIME_UP]
 * or [Verdict.ALWAYS] (null when an app is simply open). [until] = when this verdict ends by itself
 * (null = no known end, or "when a parent resets"). [visible]/[tap]/[msg] are the display (§5
 * Display); [counted] = foreground time counts against the app's timer.
 */
public data class Verdict(
    val allowed: Boolean,
    val layer: Layer,
    val reason: String?,
    val until: Long?,
    val visible: Boolean,
    val tap: Tap,
    val msg: String?,
    val counted: Boolean = false,
) {
    public companion object {
        public const val ALWAYS: String = "always"
        public const val LOCKED: String = "locked"
        public const val TIME_UP: String = "time's up"
    }
}

/** Minutes of day in a zone, read with java.time (§5 E5 DST rules). */
public object ZoneTime {
    /**
     * The instant of local [date] at [minuteOfDay] in [zone]. In a spring gap: the first instant
     * after the gap. In an autumn overlap: the EARLIER offset.
     */
    public fun instant(date: LocalDate, minuteOfDay: Int, zone: ZoneId): Long {
        val ldt = LocalDateTime.of(date, LocalTime.of(minuteOfDay / 60, minuteOfDay % 60))
        val rules = zone.rules
        val offsets = rules.getValidOffsets(ldt)
        if (offsets.isEmpty()) return rules.getTransition(ldt).instant.toEpochMilli()
        return ldt.toInstant(offsets.first()).toEpochMilli() // first() = earlier offset (the pre-transition one)
    }

    public fun date(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /** The latest instant <= [t] at local [minuteOfDay], or null (never, in practice). */
    public fun lastAtOrBefore(t: Long, minuteOfDay: Int, zone: ZoneId): Long? {
        val d = date(t, zone)
        return listOf(d.plusDays(1), d, d.minusDays(1), d.minusDays(2)).map { instant(it, minuteOfDay, zone) }.filter { it <= t }.maxOrNull()
    }

    /** The first instant > [t] at local [minuteOfDay]. */
    public fun nextAfter(t: Long, minuteOfDay: Int, zone: ZoneId): Long {
        val d = date(t, zone)
        return listOf(d.minusDays(1), d, d.plusDays(1), d.plusDays(2)).map { instant(it, minuteOfDay, zone) }.filter { it > t }.min()
    }
}

/**
 * The pure resolver of §5. No I/O, no Android, no clock: trusted time and usage are passed in.
 * A [Look] is deliberately NOT a parameter of anything here (§4.6: looks cannot change abilities).
 */
public class RulesEngine(private val countryCode: String = PhoneNumbers.DEFAULT_COUNTRY_CODE) {

    private val v1 = PolicyEngine(countryCode)

    /** A weekly window's occurrence `[start, end)` that contains [t], or null. Midnight-crossing windows belong to the day they start. */
    public fun occurrenceAt(w: Weekly, t: Long, zone: ZoneId): LongRange? {
        val d = ZoneTime.date(t, zone)
        for (day in listOf(d.minusDays(1), d)) {
            if (day.dayOfWeek.value !in w.days) continue
            val start = ZoneTime.instant(day, w.from, zone)
            val end = ZoneTime.instant(if (w.to > w.from) day else day.plusDays(1), w.to, zone)
            if (start < end && t in start until end) return start until end
        }
        return null
    }

    /**
     * §5 step 4 exception kept from v1: TRUE when the rules restrict nothing at all (base others
     * OPEN, calls ANYONE, no LOCKED card, no timer, no weekly window or not-yet-ended one-time
     * change that takes anything away). Only then do protected packages open through `others`.
     */
    public fun restrictsNothing(rules: Rules, t: Long): Boolean =
        rules.base.others == Access.OPEN && rules.base.calls == Calls.ANYONE &&
            rules.base.apps.none { it.access == Access.LOCKED || it.minutes != null } &&
            rules.weekly.none { it.change.restrictsAnything() } &&
            rules.once.none { !it.hasEndedAt(t) && it.change.restrictsAnything() }

    /** A change's opinion about [pkg] (§4.3), with the protected rule: `others OPEN` never opens a protected package. */
    private fun opinion(c: Change, pkg: String, guarded: Boolean): Pair<Access, Boolean>? {
        c.named(pkg)?.let { return it to true }
        val o = c.others ?: return null
        if (o == Access.OPEN && guarded) return null
        return o to false
    }

    /**
     * §5 steps 0..6. [override] = the mode of an ACTIVE PIN override (the kid checks
     * `LocalOverride.isActive`), else null. [usage] = this app's ledger entry, if it is timed.
     */
    public fun decide(
        rules: Rules,
        pkg: String,
        t: TrustedTime,
        usage: Usage?,
        override: Mode?,
        device: Device,
        callActive: Boolean = false,
    ): Verdict {
        val card = rules.base.card(pkg)
        val tap = if (rules.enforce == Enforce.LOCK_ONLY && (card?.tap ?: Tap.ASK) == Tap.NOTHING) Tap.MESSAGE else card?.tap ?: Tap.ASK
        val msg = card?.msg ?: rules.msg
        fun verdict(allowed: Boolean, layer: Layer, reason: String?, until: Long?, counted: Boolean = false): Verdict {
            val show = card?.show ?: Show.WHEN_OPEN
            val visible = when {
                rules.enforce == Enforce.LOCK_ONLY -> true // §8: show is ignored, the phone's launcher shows everything
                allowed -> show != Show.NEVER
                else -> show == Show.ALWAYS
            }
            return Verdict(allowed, layer, reason, until, visible, tap, msg, counted)
        }

        // 0. Safety floor. As v1 GuardDecider: a protected package is never always-allowed (an OEM
        // `extra` that is also Settings/installer/store follows the protected rule instead).
        if ((pkg in device.alwaysAllowed && pkg !in device.protectedPackages) || callActive) return verdict(true, Layer.ALWAYS, Verdict.ALWAYS, null)

        // 1. PIN override.
        when (override) {
            Mode.FULL -> return verdict(true, Layer.OVERRIDE, null, null)
            Mode.PARTIAL -> return if (card?.access == Access.OPEN) verdict(true, Layer.OVERRIDE, null, null)
            else verdict(false, Layer.OVERRIDE, Verdict.LOCKED, null)
            Mode.LIMITED -> return verdict(false, Layer.OVERRIDE, Verdict.LOCKED, null)
            null -> Unit
        }

        val now = t.wallMs
        val zone = rules.zone
        val guarded = pkg in device.protectedPackages && !restrictsNothing(rules, now)

        // 2. One-time layer: newest (createdAt, arrival order) with an opinion decides.
        val onceHit = rules.once.withIndex()
            .filter { it.value.isActiveAt(now) }
            .mapNotNull { iv -> opinion(iv.value.change, pkg, guarded)?.let { Triple(iv.index, iv.value, it) } }
            .maxWithOrNull(compareBy<Triple<Int, Once, Pair<Access, Boolean>>>({ it.second.createdAt }, { it.first }))
        if (onceHit != null) {
            val (_, once, op) = onceHit
            val (access, named) = op
            if (access == Access.LOCKED) return verdict(false, Layer.ONCE, once.name, once.end)
            if (named) return verdict(true, Layer.ONCE, once.name, once.end) // named OPEN: timer ignored, not counted
            return timer(rules, card, pkg, t, usage, once.end, Layer.ONCE, ::verdict)
        }

        // 3. Weekly layer: any LOCKED wins (stricter), else any OPEN is a candidate.
        val weeklyHits = rules.weekly.mapNotNull { w ->
            val occ = occurrenceAt(w, now, zone) ?: return@mapNotNull null
            val op = opinion(w.change, pkg, guarded) ?: return@mapNotNull null
            Triple(w, occ.last + 1, op.first)
        }
        val locking = weeklyHits.filter { it.third == Access.LOCKED }
        if (locking.isNotEmpty()) {
            val latest = locking.maxBy { it.second }
            return verdict(false, Layer.WEEKLY, latest.first.name, latest.second)
        }
        if (weeklyHits.isNotEmpty()) {
            return timer(rules, card, pkg, t, usage, weeklyHits.maxOf { it.second }, Layer.WEEKLY, ::verdict)
        }

        // 4. Normal day.
        val access = card?.access ?: if (rules.base.others == Access.OPEN && guarded) Access.LOCKED else rules.base.others
        if (access == Access.LOCKED) return verdict(false, Layer.BASE, Verdict.LOCKED, null)
        return timer(rules, card, pkg, t, usage, null, Layer.BASE, ::verdict)
    }

    /** Steps 5 and 6 for a candidate OPEN. */
    private fun timer(
        rules: Rules,
        card: AppCard?,
        pkg: String,
        t: TrustedTime,
        usage: Usage?,
        until: Long?,
        layer: Layer,
        verdict: (Boolean, Layer, String?, Long?, Boolean) -> Verdict,
    ): Verdict {
        val open = { verdict(true, if (layer == Layer.BASE) Layer.DEFAULT else layer, null, until, false) }
        val c: AppCard = card ?: return open()
        val minutes: Int = c.minutes ?: return open()
        val used = usedInPeriod(rules, c, pkg, t, usage)
        if (used >= minutes * 60_000L) {
            val next = c.resetAt?.let { ZoneTime.nextAfter(t.wallMs, it, rules.zone) }
            return verdict(false, Layer.TIMER, Verdict.TIME_UP, next, false)
        }
        return verdict(true, layer, null, until, true)
    }

    /**
     * Used ms in the current period (§5 step 5). The period starts at the latest of: the last
     * `resetAt` crossed (only at high confidence, or after >= [TrustClock.AUTO_RESET_MIN_REAL_MS]
     * real elapsed since the last reset), the last manual reset, the ledger's own start (the moment
     * the timer was set). Usage from before that start belongs to an old period: 0.
     */
    public fun usedInPeriod(rules: Rules, card: AppCard, pkg: String, t: TrustedTime, usage: Usage?): Long {
        if (usage == null) return 0L
        val auto = card.resetAt?.let { ZoneTime.lastAtOrBefore(t.wallMs, it, rules.zone) }
            ?.takeIf { TrustClock.autoResetAllowed(t, usage.realElapsedSinceResetMs) }
        val start = listOfNotNull(auto, rules.resetOf(pkg)).maxOrNull() ?: return usage.usedMs
        return if (usage.periodStart < start) 0L else usage.usedMs
    }

    /** The `calls` value in force (steps 1..4 for calls). */
    public fun callsInForce(rules: Rules, t: TrustedTime, override: Mode?): Calls {
        when (override) {
            Mode.FULL, Mode.PARTIAL -> return Calls.ANYONE
            Mode.LIMITED -> return Calls.PARENTS
            null -> Unit
        }
        val now = t.wallMs
        rules.once.withIndex().filter { it.value.isActiveAt(now) && it.value.change.calls != null }
            .maxWithOrNull(compareBy<IndexedValue<Once>>({ it.value.createdAt }, { it.index }))
            ?.let { return it.value.change.calls!! }
        val weekly = rules.weekly.filter { it.change.calls != null && occurrenceAt(it, now, rules.zone) != null }.map { it.change.calls!! }
        if (Calls.PARENTS in weekly) return Calls.PARENTS
        if (weekly.isNotEmpty()) return Calls.ANYONE
        return rules.base.calls
    }

    /**
     * May the child call [number]? Step 0: an emergency number or a [Rules.contacts] number is
     * ALWAYS callable, in every state. Anything else follows [callsInForce].
     */
    public fun mayCall(rules: Rules, number: String, t: TrustedTime, override: Mode?, extraEmergency: Set<String> = emptySet()): Boolean {
        if (v1.isEmergency(number, extraEmergency)) return true
        val n = PhoneNumbers.normalize(number, countryCode)
        if (n != null && rules.contacts.any { PhoneNumbers.normalize(it.number, countryCode) == n }) return true
        return callsInForce(rules, t, override) == Calls.ANYONE
    }
}
