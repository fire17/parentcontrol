package com.fire17.parentcontrol.kid.logic

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What the block card says (RULES-V2 §5 lock card): WHY, in plain words, and until when. It never
 * names the blocked app. Kept in memory only (the guard sets it just before it shows the card).
 */
data class BlockReason(
    val why: Why, val name: String?, val until: Long?, val zone: ZoneId?, val at: Long,
    /** The parent's own text for this app (AppVerdict.msg); shown as written, never as a title. */
    val msg: String? = null,
) {
    /** Which sentence the card shows. */
    enum class Kind {
        /** The default sentence ("לא זמין עכשיו"): the normal day or the PIN override locks it. */
        PLAIN,

        /** "<window name> עד HH:mm" */
        WINDOW_UNTIL,

        /** "<window name>" (no end: until a parent ends it) */
        WINDOW,

        /** "נגמר הזמן להיום, מתאפס ב-HH:mm" (the reset is on a later day) */
        TIME_UP_TOMORROW,

        /** "נגמר הזמן, מתאפס ב-HH:mm" (later today) */
        TIME_UP_TODAY,

        /** "נגמר הזמן. הורה יכול לאפס" (no automatic reset) */
        TIME_UP_PARENT,
    }

    data class Text(val kind: Kind, val name: String? = null, val time: String? = null)

    fun text(): Text {
        val z = zone ?: ZoneId.of("Asia/Jerusalem")
        fun hhmm(t: Long): String {
            val local = Instant.ofEpochMilli(t).atZone(z)
            val sameDay = local.toLocalDate() == Instant.ofEpochMilli(at).atZone(z).toLocalDate()
            return local.format(DateTimeFormatter.ofPattern(if (sameDay || t - at < 24 * 3_600_000L) "HH:mm" else "d.M HH:mm"))
        }
        return when (why) {
            Why.WINDOW -> if (until != null) Text(Kind.WINDOW_UNTIL, name, hhmm(until)) else Text(Kind.WINDOW, name)
            Why.TIME_UP -> when {
                until == null -> Text(Kind.TIME_UP_PARENT)
                Instant.ofEpochMilli(until).atZone(z).toLocalDate() == Instant.ofEpochMilli(at).atZone(z).toLocalDate() -> Text(Kind.TIME_UP_TODAY, time = hhmm(until))
                else -> Text(Kind.TIME_UP_TOMORROW, time = hhmm(until))
            }
            else -> Text(Kind.PLAIN)
        }
    }

    companion object {
        fun of(v: AppVerdict, zone: ZoneId?, now: Long): BlockReason = BlockReason(v.why, v.name, v.until, zone, now, v.msg)
    }
}

/**
 * Presentation switches the OWNER decides (kid-local). Both ON by default: the owner said yes to both
 * on 2026-12-02. They change only words and notifications, never a
 * decision. Turning one off is behind the parent PIN.
 */
object RulesDisplay {
    /** Stored as "0" = off. Nothing stored, or anything else, means on (the owner's choice). */
    const val OFF = "0"
    fun decode(raw: String?): Boolean = raw != OFF

    /** Which title the block card shows: null = the plain `blocked_title` (switch off); else the reason's sentence. */
    fun title(reason: BlockReason.Text?, blockReasons: Boolean): BlockReason.Text? =
        if (!blockReasons) null else reason ?: BlockReason.Text(BlockReason.Kind.PLAIN)

    /** The warning to show now ([due] from [TimerWarnings.check]), or null: never with the switch off. */
    fun warning(due: Int?, timerWarnings: Boolean): Int? = if (timerWarnings) due else null
}

/**
 * Timer warnings 5 and 1 minute before an app's time runs out (§5 transitions): a kid-only
 * notification. Each fires once per app and period, when the time left crosses below it while the
 * app's time counts. Memory only.
 */
class TimerWarnings {
    private val fired = HashMap<String, Pair<Long, Int>>() // pkg → (periodStart, smallest threshold fired)

    /** Returns 5 or 1 (minutes) when a warning is due now, else null. */
    fun check(pkg: String, periodStart: Long, leftMs: Long): Int? {
        val due = when {
            leftMs <= 0L -> return null
            leftMs <= 60_000L -> 1
            leftMs <= 5 * 60_000L -> 5
            else -> return null
        }
        val prev = fired[pkg]?.takeIf { it.first == periodStart }?.second
        if (prev != null && prev <= due) return null
        fired[pkg] = periodStart to due
        return due
    }
}
