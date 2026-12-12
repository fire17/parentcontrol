package com.fire17.parentcontrol.kid.logic

/**
 * The permission steps of first setup (KID-V2-DESIGN §4.4, slice 2), as a pure list. The nine items are the
 * setup page's `Checklist` rows; this only decides WHICH are asked for and in what order. Nothing here reads
 * the phone: the caller passes the real granted state ([Granted]) and what applies on this phone ([Applies]).
 * The screens that use it are NOT built yet (slice 2).
 */
object PermPlan {
    enum class Perm { NOTIFICATIONS, HOME, USAGE, ASSISTANT, OVERLAY, BATTERY, CALL_FILTER, CALL_PHONE, NOTIF_HIDE }

    data class Granted(
        val notifications: Boolean = false,
        val home: Boolean = false,
        val usage: Boolean = false,
        val assistant: Boolean = false,
        val overlay: Boolean = false,
        val battery: Boolean = false,
        val callFilter: Boolean = false,
        val callPhone: Boolean = false,
        val notifHide: Boolean = false,
    ) {
        fun has(p: Perm): Boolean = when (p) {
            Perm.NOTIFICATIONS -> notifications
            Perm.HOME -> home
            Perm.USAGE -> usage
            Perm.ASSISTANT -> assistant
            Perm.OVERLAY -> overlay
            Perm.BATTERY -> battery
            Perm.CALL_FILTER -> callFilter
            Perm.CALL_PHONE -> callPhone
            Perm.NOTIF_HIDE -> notifHide
        }
    }

    /**
     * What applies on this phone. [home]: the launcher form is offered (lock-only: false, no home-screen step).
     * [callFilter]: Android offers the call-redirection role here.
     */
    data class Applies(val home: Boolean = true, val callFilter: Boolean = true)

    /**
     * The required steps still missing, in the design's order. The assistant step is asked for unless the
     * assistant is already chosen; when the parent picks "without the assistant" ([withoutAssistant]) its two
     * replacements (overlay, battery) take its place. Assistant granted → those two are never asked.
     */
    fun steps(g: Granted, applies: Applies = Applies(), withoutAssistant: Boolean = false): List<Perm> {
        val out = mutableListOf<Perm>()
        out += Perm.NOTIFICATIONS
        if (applies.home) out += Perm.HOME
        out += Perm.USAGE
        if (!g.assistant) {
            if (withoutAssistant) { out += Perm.OVERLAY; out += Perm.BATTERY } else out += Perm.ASSISTANT
        }
        if (applies.callFilter) out += Perm.CALL_FILTER
        return out.filterNot { g.has(it) }
    }

    /** The optional page's rows still missing (one-tap calling, hiding locked apps' notifications). */
    fun optional(g: Granted): List<Perm> = listOf(Perm.CALL_PHONE, Perm.NOTIF_HIDE).filterNot { g.has(it) }

    /** "n of total" for a step; null if [p] is not in [plan]. */
    fun position(plan: List<Perm>, p: Perm): Pair<Int, Int>? = plan.indexOf(p).takeIf { it >= 0 }?.let { it + 1 to plan.size }
}
