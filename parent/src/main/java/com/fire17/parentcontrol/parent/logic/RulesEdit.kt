package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RulesLimits

/*
 * The "apps and time" editor of the normal day, as pure functions over [PassiveRules] (tested).
 * The draft is edited locally and sent with ONE save (set_rules). Nothing here knows anything about
 * usage: a timer is a number of minutes the parent chose, counted on the child's phone only (§9).
 */

/** How one app stands in the draft. [card] null = it has no card of its own and follows "every other app". */
data class AppRule(val pkg: String, val label: String, val access: Access, val card: AppCard?, val changed: Boolean) {
    val minutes: Int? get() = card?.minutes?.takeIf { access == Access.OPEN }
    val resetAt: Int? get() = card?.resetAt
    val followsOthers: Boolean get() = card == null
}

object RulesEdit {
    /** Daily limits offered (owner: "a few sensible choices"). Any other value already set is shown too. */
    val MINUTE_CHOICES: List<Int> = listOf(15, 30, 45, 60, 90, 120)

    /** Owner decision Q4 (recommended answer): a new timer resets by itself every day at 00:00. */
    const val DEFAULT_RESET_AT: Int = 0

    /** Reset times offered: midnight, early morning; or null = only when a parent resets it. */
    val RESET_CHOICES: List<Int?> = listOf(0, 6 * 60, null)

    fun accessOf(p: PassiveRules, pkg: String): Access = p.base.card(pkg)?.access ?: p.base.others

    /** One row per installed app, matching [query] (label or package), sorted by label. */
    fun rows(apps: List<AppInfo>, base: PassiveRules, draft: PassiveRules, query: String): List<AppRule> {
        val q = query.trim()
        return apps.asSequence()
            .map { AppRule(it.pkg, it.label.ifBlank { it.pkg }, accessOf(draft, it.pkg), draft.base.card(it.pkg), changed(base, draft, it.pkg)) }
            .filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }
            .sortedWith(compareBy<AppRule>({ it.label.lowercase() }, { it.pkg }))
            .toList()
    }

    /** Did [pkg] change between [base] and [draft] in a way the child would feel (access or timer)? */
    fun changed(base: PassiveRules, draft: PassiveRules, pkg: String): Boolean =
        accessOf(base, pkg) != accessOf(draft, pkg) ||
            base.base.card(pkg)?.minutes != draft.base.card(pkg)?.minutes ||
            base.base.card(pkg)?.resetAt != draft.base.card(pkg)?.resetAt

    /** How many things differ: each app that changed, plus "every other app". */
    fun changeCount(base: PassiveRules, draft: PassiveRules): Int {
        val pkgs = (base.base.apps.map { it.pkg } + draft.base.apps.map { it.pkg }).toSet()
        return pkgs.count { changed(base, draft, it) } + (if (base.base.others != draft.base.others) 1 else 0)
    }

    fun setOthers(p: PassiveRules, a: Access): PassiveRules = p.copy(base = p.base.copy(others = a))

    /**
     * Open or locked. An app without a card gets one only when it differs from "every other app";
     * a timer is kept when an app is locked, so opening it again brings the same limit back.
     */
    fun setAccess(p: PassiveRules, pkg: String, a: Access): PassiveRules {
        val card = p.base.card(pkg)
        return when {
            card != null -> withCard(p, card.copy(access = a))
            a == p.base.others -> p
            else -> withCard(p, AppCard(pkg, a))
        }
    }

    /** A daily limit in minutes (1..720), or null = no limit. Opening a limit makes the app open. */
    fun setMinutes(p: PassiveRules, pkg: String, minutes: Int?): PassiveRules {
        val card = p.base.card(pkg)
        if (minutes == null) return if (card == null) p else withCard(p, card.copy(minutes = null, resetAt = null))
        require(minutes in 1..RulesLimits.MAX_TIMER_MIN) { "minutes out of range" }
        val c = card ?: AppCard(pkg, Access.OPEN)
        return withCard(p, c.copy(access = Access.OPEN, minutes = minutes, resetAt = if (c.minutes == null) DEFAULT_RESET_AT else c.resetAt))
    }

    /** When the timer starts over by itself (minute of day), or null = only when a parent resets it. */
    fun setResetAt(p: PassiveRules, pkg: String, resetAt: Int?): PassiveRules {
        val card = p.base.card(pkg) ?: return p
        if (card.minutes == null) return p
        return withCard(p, card.copy(resetAt = resetAt))
    }

    private fun withCard(p: PassiveRules, c: AppCard): PassiveRules {
        val apps = p.base.apps
        val next = if (apps.any { it.pkg == c.pkg }) apps.map { if (it.pkg == c.pkg) c else it } else apps + c
        return p.copy(base = p.base.copy(apps = next))
    }
}

/**
 * When to tell the parent that the clock on the child's phone is not verified: only when the rules
 * depend on time (a daily timer, a weekly window or a one-time change). Without any of those the
 * note would worry a parent for nothing. It is a fact about the device, never about use.
 */
object ClockNote {
    fun show(timeOk: Boolean, rules: com.fire17.parentcontrol.core.Rules): Boolean =
        !timeOk && (rules.base.apps.any { it.minutes != null } || rules.weekly.isNotEmpty() || rules.once.isNotEmpty())
}
