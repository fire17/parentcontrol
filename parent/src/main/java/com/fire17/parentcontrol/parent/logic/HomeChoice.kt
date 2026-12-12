package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.core.PassiveRules

/*
 * "מסך הבית בטלפון של הילד" (owner, 2026-12-02 14:44): the parent chooses whether the kid app is the
 * phone's home screen ("שלנו") or the phone keeps its own and the guard only locks ("של הטלפון, נעילה
 * בלבד"). It is `rules.enforce`, saved as a normal passive edit (applyRules: same pending / conflict
 * handling as "apps and time"). No wire change.
 *
 * Only a kid app that ACTS on `rules.enforce` is offered the choice ([FIRST_KID]). Kid 0.8.0 stores it and
 * does nothing to the home screen, while its rules engine then treats the phone as lock-only (every app
 * shown in our launcher, "nothing" taps become a message): sending it LOCK_ONLY would weaken a phone that
 * is still our home screen, so that phone gets "update the app" instead.
 */

/** What the choice shows for one child. */
sealed interface HomeChoiceView {
    /** [now] = what the child's phone has; [waiting] = this phone's edit not confirmed yet (null = none, or same). */
    data class Pick(val now: Enforce, val waiting: Enforce?) : HomeChoiceView {
        val shown: Enforce get() = waiting ?: now
    }

    /** The child's app is too old to act on this: one calm line, no choice. */
    object NeedsKidUpdate : HomeChoiceView

    /** Not a rules-v2 phone, or not known yet: nothing (the child page already says why). */
    object Hidden : HomeChoiceView
}

object HomeChoice {
    /** The first kid app version that acts on `rules.enforce` (kid 0.8.0 does not). */
    const val FIRST_KID = "0.8.1"

    fun view(c: Child): HomeChoiceView {
        val known = c.v2.known?.takeIf { c.v2.isV2 } ?: return HomeChoiceView.Hidden
        val version = c.known?.appVersion ?: return HomeChoiceView.Hidden
        if (!kidActs(version)) return HomeChoiceView.NeedsKidUpdate
        val now = known.rules.enforce
        val waiting = c.v2.pending?.draft?.enforce?.takeIf { it != now }
        return HomeChoiceView.Pick(now, waiting)
    }

    /** The passive edit for [e], on top of what a new edit starts from (a waiting edit, else the rules in force). */
    fun draft(c: Child, e: Enforce): PassiveRules? = c.v2.editBase()?.copy(enforce = e)

    /**
     * Lock-only on purpose (what the child's phone reports in its rules): "not the home screen" is not a
     * problem then (RULES-V2 §8). Only the KID's rules count, never a waiting edit.
     */
    fun lockOnly(c: Child): Boolean = c.v2.isV2 && c.v2.known?.rules?.enforce == Enforce.LOCK_ONLY

    /** "0.8.1", "0.9.0-owner", "1.0" ≥ [FIRST_KID]? Unreadable → false (the choice is not offered). */
    fun kidActs(appVersion: String): Boolean {
        val have = parse(appVersion) ?: return false
        val need = parse(FIRST_KID) ?: return false
        for (i in 0 until maxOf(have.size, need.size)) {
            val a = have.getOrElse(i) { 0 }
            val b = need.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return true
    }

    private fun parse(v: String): List<Int>? {
        val core = v.trim().substringBefore('-').substringBefore('+')
        if (core.isEmpty()) return null
        return core.split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    }
}
