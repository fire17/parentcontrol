package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.Mode

/** One guard permission that is missing on the kid phone (see strings `health_*`). */
enum class HealthIssue {
    NOT_DEFAULT_HOME,
    NO_USAGE_ACCESS,
    NO_OVERLAY,
    NO_NOTIFICATIONS,
    NOT_BATTERY_EXEMPT,

    /** No call-redirection role: LIMITED's "calls to parents only" is NOT enforced. */
    NO_CALL_REDIRECTION,
}

/** How much a missing permission matters for the mode the kid is in now. */
enum class Impact {
    /** The chosen mode is not enforced in an important way. */
    CRITICAL,

    /** Enforcement or reachability is weaker. */
    WEAKER,

    /** Does not matter in this mode (it will matter in a stricter one). */
    INFO,
}

data class HealthLine(val issue: HealthIssue, val impact: Impact)

/** Overall health of the kid phone for its current mode. */
enum class Overall { OK, DEGRADED, CRITICAL }

/**
 * Maps the kid's `health` booleans + mode + tier to plain-word lines for the parent.
 * Tier 0 = launcher hides apps; 1 = guard also blocks apps opened another way; 2 = device owner.
 */
object HealthMapper {

    /** [lockOnly] = the child's rules say lock-only on purpose (HomeChoice.lockOnly): not being the home screen is then not a problem (RULES-V2 §8). */
    fun lines(h: Health, mode: Mode, tier: Int, lockOnly: Boolean = false): List<HealthLine> {
        val strict = mode != Mode.FULL
        val out = mutableListOf<HealthLine>()
        fun add(missing: Boolean, issue: HealthIssue, impact: Impact) { if (missing) out += HealthLine(issue, impact) }

        // The launcher is the base of every tier below device owner.
        add(!h.defaultHome, HealthIssue.NOT_DEFAULT_HOME, when {
            !strict || lockOnly -> Impact.INFO
            tier >= 2 -> Impact.WEAKER
            else -> Impact.CRITICAL
        })
        // The guard (tier 1) needs both to block apps opened from outside the launcher.
        val guardImpact = when {
            !strict || tier >= 2 -> Impact.INFO
            else -> Impact.WEAKER
        }
        add(!h.usageAccess, HealthIssue.NO_USAGE_ACCESS, guardImpact)
        add(!h.overlay, HealthIssue.NO_OVERLAY, guardImpact)
        // DESIGN D10: only the call-redirection role enforces LIMITED's parents-only calls.
        add(!h.callRedirection, HealthIssue.NO_CALL_REDIRECTION, if (mode == Mode.LIMITED) Impact.CRITICAL else Impact.INFO)
        // Battery optimisation can stop the kid app: changes may not reach it, guard may stop.
        add(!h.batteryExempt, HealthIssue.NOT_BATTERY_EXEMPT, if (strict) Impact.WEAKER else Impact.INFO)
        add(!h.notifications, HealthIssue.NO_NOTIFICATIONS, Impact.INFO)
        return out.sortedBy { it.impact.ordinal }
    }

    fun overall(lines: List<HealthLine>): Overall = when {
        lines.any { it.impact == Impact.CRITICAL } -> Overall.CRITICAL
        lines.any { it.impact == Impact.WEAKER } -> Overall.DEGRADED
        else -> Overall.OK
    }
}

/** A warning shown ON a mode button (and on the child screen while that mode is in force). */
enum class ModeWarning {
    /** The kid app is not the phone's home screen: apps are not even hidden. */
    NOT_HOME,

    /** No usage access / no draw-over-apps: apps are only hidden, an app opened another way is not blocked. */
    HIDE_ONLY,

    /** No call-redirection role: in LIMITED the child can still call ANY number. */
    CALLS_NOT_LIMITED,
}

object ModeWarnings {
    /** What would NOT be enforced if [mode] were chosen on a kid phone with [h] at [tier]. */
    fun of(h: Health, mode: Mode, tier: Int, lockOnly: Boolean = false): List<ModeWarning> {
        if (mode == Mode.FULL) return emptyList()
        val out = mutableListOf<ModeWarning>()
        if (tier < 2 && !h.defaultHome && !lockOnly) out += ModeWarning.NOT_HOME
        if (tier < 2 && (!h.usageAccess || !h.overlay)) out += ModeWarning.HIDE_ONLY
        if (mode == Mode.LIMITED && !h.callRedirection) out += ModeWarning.CALLS_NOT_LIMITED
        return out
    }
}
