package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Tap

/*
 * What the parent decides per app beyond Open / Locked (RULES-V2 §4.2, §5 Display, §8): "what is
 * visible, what can be tapped, and what is seen when it is tapped" (owner, 2026-12-02 14:44).
 *
 * Display only. Nothing here can open an app: whether an app runs is [AppVerdict.allowed] (the rules
 * engine), and the guard blocks every app that is not allowed, however it was opened. Pure, unit-tested
 * (CardRulesTest).
 *
 * With the defaults on every phone today (show = WHEN_OPEN, tap = ASK, no message) nothing changes:
 * no app is dimmed, the grid is exactly HomeGrid.visible, and a tap launches as before.
 */
object CardRules {
    /** How much of a dimmed icon shows: clearly "not available", same icon, same place. */
    const val DIM_ALPHA = 0.4f

    /** On our home grid: allowed and shown (`show != NEVER`), or blocked and dimmed (`show = ALWAYS`). */
    fun onGrid(v: AppVerdict): Boolean = v.visible || v.dimmed

    /** A tap on a dimmed icon does nothing at all (no screen, no sound, no press effect). */
    fun inert(v: AppVerdict): Boolean = !v.allowed && v.dimmed && v.tap == Tap.NOTHING

    enum class TapAction {
        /** Allowed now: launch it (the guard still checks, as for every app). */
        LAUNCH,

        /** Our block card for this app (with "ask" only when the parent allows it and its tap is ASK). */
        CARD,

        /** `tap = NOTHING` on a dimmed app. */
        NOTHING,
    }

    /**
     * What a tap on an icon of our grid does, decided again at the moment of the tap. Only a DIMMED app
     * takes the new paths; every other icon launches exactly as in kid 0.8.2 (if it became blocked in
     * the meantime, the guard blocks it as before).
     */
    fun tap(v: AppVerdict): TapAction = when {
        !v.dimmed || v.allowed -> TapAction.LAUNCH
        v.tap == Tap.NOTHING -> TapAction.NOTHING
        else -> TapAction.CARD
    }

    /** One app on our grid with its look. */
    data class GridApp<T>(val app: T, val dimmed: Boolean, val inert: Boolean)

    /** [installed] in order, as HomeGrid.visible, plus the blocked apps the parent wants shown dimmed. */
    fun <T> grid(view: KidDecision.View, ownPackage: String, installed: List<T>, pkgOf: (T) -> String): List<GridApp<T>> =
        installed.mapNotNull {
            val p = pkgOf(it)
            if (p == ownPackage) return@mapNotNull null
            val v = view.app(p)
            if (!onGrid(v)) null else GridApp(it, dimmed = v.dimmed && !v.visible, inert = inert(v))
        }
}
