package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.kid.logic.PermPlan.Granted
import com.fire17.parentcontrol.kid.logic.PermPlan.Perm

/**
 * Where the parent is in the permission part of first setup (KID-V2-DESIGN §4.4–4.5, slice 2). Pure.
 *
 * The [plan] is FROZEN when the part opens (lead, 3 Dec, point 5): a grant elsewhere never renumbers the
 * pages. The live granted state is used only to move FORWARD past a step that is no longer missing, and by
 * the page to show "ניתן" for 600 ms. The whole position is [save]d as one String (rememberSaveable), so it
 * comes back after Android's role dialog recreates the activity ([restore]).
 */
data class PermFlow(
    val plan: List<Perm>,
    val index: Int = 0,
    val skipped: List<Perm> = emptyList(),
    val withoutAssistant: Boolean = false,
    val optionalDone: Boolean = false,
) {
    sealed interface Page {
        /** One permission: [n] of [total], both from the frozen plan. */
        data class Ask(val perm: Perm, val n: Int, val total: Int) : Page
        /** The one page for the two optional permissions. */
        data object Optional : Page
        /** Nothing left: "the phone is ready". */
        data object Done : Page
    }

    fun page(): Page = when {
        index < plan.size -> Page.Ask(plan[index], index + 1, plan.size)
        !optionalDone -> Page.Optional
        else -> Page.Done
    }

    /** The permission on screen now, or null on the optional page / when done. */
    fun current(): Perm? = plan.getOrNull(index)

    /**
     * Move forward past every step that is no longer missing (never backward, never renumbered), and past
     * the optional page when nothing optional is missing.
     */
    fun next(g: Granted): PermFlow {
        var i = index
        while (i < plan.size && !needed(plan[i], g)) i++
        val opt = optionalDone || (i >= plan.size && PermPlan.optional(g).isEmpty())
        return copy(index = i, optionalDone = opt)
    }

    /** "לדלג": the step is named on the last page; then on to the next missing one. Never a dead end. */
    fun skip(g: Granted): PermFlow {
        val p = current() ?: return this
        return copy(index = index + 1, skipped = if (p in skipped) skipped else skipped + p).next(g)
    }

    /**
     * "בלי העוזר" on the assistant step: the two replacements (overlay, battery, only the missing ones) take
     * its place in the plan. Anywhere else: nothing changes.
     */
    fun withoutTheAssistant(g: Granted): PermFlow {
        if (current() != Perm.ASSISTANT) return this
        val instead = listOf(Perm.OVERLAY, Perm.BATTERY).filter { !g.has(it) }
        val p = plan.take(index) + instead + plan.drop(index + 1)
        return copy(plan = p, withoutAssistant = true).next(g)
    }

    /** "המשך" on the optional page. */
    fun optionalContinue(): PermFlow = if (index >= plan.size) copy(optionalDone = true) else this

    /** The page shows "ניתן" for 600 ms and then moves on, only for the step on screen. */
    fun currentGranted(g: Granted): Boolean = current()?.let { !needed(it, g) } ?: false

    fun save(): String = listOf(
        "p=" + plan.joinToString(",") { it.name },
        "i=$index",
        "s=" + skipped.joinToString(",") { it.name },
        "w=" + (if (withoutAssistant) 1 else 0),
        "o=" + (if (optionalDone) 1 else 0),
    ).joinToString(";")

    companion object {
        /** The part opens: [plan] is PermPlan.steps(...) read right now; already-granted steps are not in it. */
        fun start(plan: List<Perm>, g: Granted): PermFlow = PermFlow(plan.distinct()).next(g)

        /**
         * Still needed? Missing, and for overlay / battery: only while the assistant is not chosen (assistant
         * granted makes both unnecessary, as in [PermPlan.steps]).
         */
        fun needed(p: Perm, g: Granted): Boolean =
            !g.has(p) && !((p == Perm.OVERLAY || p == Perm.BATTERY) && g.assistant)

        /** The skipped steps the last page names: only those still missing now. */
        fun stillSkipped(skipped: List<Perm>, g: Granted): List<Perm> = skipped.filter { needed(it, g) }

        /** Back from [save]; anything unreadable = null (the caller starts the part again from the real state). */
        fun restore(s: String?): PermFlow? = try {
            if (s == null) null else {
                val m = s.split(";").associate { part ->
                    val k = part.substringBefore("=", "")
                    require(k.isNotEmpty() && part.contains("="))
                    k to part.substringAfter("=")
                }
                fun perms(v: String?): List<Perm> =
                    if (v.isNullOrEmpty()) emptyList() else v.split(",").map { n -> Perm.entries.first { it.name == n } }
                fun flag(v: String?): Boolean = when (v) { "1" -> true; "0" -> false; else -> throw IllegalArgumentException() }
                val plan = perms(m["p"])
                val i = m["i"]!!.toInt()
                require(i in 0..plan.size && plan.distinct() == plan)
                PermFlow(plan, i, perms(m["s"]).distinct(), flag(m["w"]), flag(m["o"]))
            }
        } catch (t: Throwable) {
            null
        }
    }
}

/**
 * Which screen a step opens, and whether the guard would cover it now (§4.4: "the phone's settings are
 * blocked right now"). Decided from the guard's own allow rule over the Settings app and Android's permission
 * controller (which hosts the role dialogs); the caller passes those two answers. Nothing new is read.
 */
object SetupBlock {
    enum class Host {
        /** A runtime-permission dialog over our own app: the guard lets it through (PassThrough). */
        OWN_DIALOG,
        /** Android's Settings app. */
        SETTINGS,
        /** Android's role dialog (home screen, call filtering), in the permission controller. */
        ROLE_DIALOG,
    }

    /** [sdk]: Build.VERSION.SDK_INT (before 33 there is no notification dialog: Settings opens instead). */
    fun host(p: Perm, sdk: Int): Host = when (p) {
        Perm.NOTIFICATIONS -> if (sdk >= 33) Host.OWN_DIALOG else Host.SETTINGS
        Perm.CALL_PHONE -> Host.OWN_DIALOG
        Perm.HOME, Perm.CALL_FILTER -> Host.ROLE_DIALOG
        Perm.USAGE, Perm.ASSISTANT, Perm.OVERLAY, Perm.BATTERY, Perm.NOTIF_HIDE -> Host.SETTINGS
    }

    /**
     * [settingsOpen] / [controllerOpen]: the guard's allow rule says yes for that package now. [guardSees]:
     * usage access is granted (without it the guard cannot see what is open, so it covers nothing).
     */
    fun blocked(host: Host, settingsOpen: Boolean, controllerOpen: Boolean, guardSees: Boolean = true): Boolean = guardSees && when (host) {
        Host.OWN_DIALOG -> false
        Host.SETTINGS -> !settingsOpen
        Host.ROLE_DIALOG -> !controllerOpen
    }

    /** One of these packages allowed = that screen can open (a parent may allowlist the one this phone has). */
    fun open(candidates: Collection<String>, allowed: (String) -> Boolean): Boolean = candidates.any { allowed(it) }

    /** The permission controller's two names (AOSP and Google's). */
    val CONTROLLERS: List<String> = listOf("com.android.permissioncontroller", "com.google.android.permissioncontroller")
}
