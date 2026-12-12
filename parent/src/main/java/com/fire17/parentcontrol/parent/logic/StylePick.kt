package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.PassiveRules

/*
 * "המראה בטלפון של הילד" (owner, 2026-12-02 14:44: the parent decides from his side which look his child
 * gets, and updates it live; 2026-12-03 02:29: the current look stays the main one). It is
 * `rules.look.style`, saved as a normal passive edit (applyRules: same pending / conflict handling as
 * "apps and time" and the home screen choice). No wire change: core already carries and validates the id.
 *
 * Only a kid app that ACTS on the style is offered the choice ([FIRST_KID]); an older one stores the id and
 * keeps its one look, so that phone gets one calm "update the app" line instead.
 */

/** What the look picker shows for one child. */
sealed interface StylePickView {
    /**
     * [now] = the parent's look in force; [waiting] = this phone's pick not confirmed yet (null = none, or same).
     * [choose] = the "child may choose" switch, or null when the child's app is too old to act on it.
     */
    data class Pick(val now: String, val waiting: String?, val choose: MayChoose? = null) : StylePickView {
        val shown: String get() = waiting ?: now
    }

    /** The switch: [on] as shown (a waiting edit's value, else the one in force); [waiting] = not confirmed yet. */
    data class MayChoose(val on: Boolean, val waiting: Boolean)

    /** The child's app is too old to act on a look: one calm line, no choice. */
    object NeedsKidUpdate : StylePickView

    /** Not a rules-v2 phone, or not known yet: nothing. */
    object Hidden : StylePickView
}

object StylePick {
    /** The first kid app version that acts on `look.style` (kid 0.9.0 shipped the five looks). */
    const val FIRST_KID = "0.9.0"

    /**
     * The first kid app version that acts on `look.childMayChoose` (the child's own look, kid OwnLook.kt).
     * Kid 0.9.0 and 0.9.1 shipped without it.
     */
    const val FIRST_KID_CHOOSE = "0.9.2"

    const val DEFAULT = "default"

    /** The looks a kid app of [FIRST_KID] or newer ships, in picker order (kid ui/Styles.kt KidStyles.ALL). */
    val IDS: List<String> = listOf(DEFAULT, "light", "clay", "plain", "crisp")

    fun view(c: Child): StylePickView {
        val known = c.v2.known?.takeIf { c.v2.isV2 } ?: return StylePickView.Hidden
        val version = c.known?.appVersion ?: return StylePickView.Hidden
        if (!kidActs(version)) return StylePickView.NeedsKidUpdate
        val now = shownBy(known.rules.look.style)
        val waiting = c.v2.pending?.draft?.look?.style?.let { shownBy(it) }?.takeIf { it != now }
        val choose = if (!kidActsChoose(version)) null else {
            val inForce = known.rules.look.childMayChoose
            val pending = c.v2.pending?.draft?.look?.childMayChoose
            StylePickView.MayChoose(pending ?: inForce, pending != null && pending != inForce)
        }
        return StylePickView.Pick(now, waiting, choose)
    }

    /**
     * The passive edit for "the child may choose the look himself" ([on]), on top of what a new edit starts
     * from: only `look.childMayChoose` changes. It changes only the look on his phone, never what is allowed.
     */
    fun draftMayChoose(c: Child, on: Boolean): PassiveRules? {
        val base = c.v2.editBase() ?: return null
        return base.copy(look = base.look.copy(childMayChoose = on))
    }

    /** "0.9.2", "1.0" ≥ [FIRST_KID_CHOOSE]? Unreadable → false (the switch is not offered). */
    fun kidActsChoose(appVersion: String): Boolean = atLeast(appVersion, FIRST_KID_CHOOSE)

    /**
     * The passive edit for [id], on top of what a new edit starts from (a waiting edit, else the rules in
     * force): only `look.style` changes, `childMayAsk` / `childMayChoose` and everything else are kept.
     * Null when there is nothing to edit yet, or for an id the kid app does not ship.
     */
    fun draft(c: Child, id: String): PassiveRules? {
        if (id !in IDS) return null
        val base = c.v2.editBase() ?: return null
        return base.copy(look = base.look.copy(style = id))
    }

    /** The look a kid of [FIRST_KID]+ shows for a stored id: an id it does not ship is shown as [DEFAULT]. */
    fun shownBy(id: String): String = if (id in IDS) id else DEFAULT

    /** "0.9.0", "0.9.1-owner", "1.0" ≥ [FIRST_KID]? Unreadable → false (the choice is not offered). */
    fun kidActs(appVersion: String): Boolean = atLeast(appVersion, FIRST_KID)

    private fun atLeast(appVersion: String, first: String): Boolean {
        val have = parse(appVersion) ?: return false
        val need = parse(first) ?: return false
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
