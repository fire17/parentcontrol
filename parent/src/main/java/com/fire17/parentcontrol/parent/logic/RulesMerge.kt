package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.PassiveRules

/**
 * "Apply my change on top of what is in force" (review 2026-12-03). This phone's edit lost to another
 * parent's. What goes back to the child's phone is NOT this phone's old copy of the rules (that would
 * silently undo the other parent's lock, timer, schedule or message): it is the rules in force now, with
 * only what THIS phone changed laid on top.
 *
 * Three inputs: [from] = the rules my edit was built from, [mine] = my edit, [theirs] = what is in force.
 * - A field, an app's card or a routine I did not change stays as it is in force.
 * - What I changed and the other parent did not becomes mine (a card or routine I removed is removed).
 * - Both changed the same thing: mine, because pressing the button is my explicit choice about it. One
 *   exception: if I REMOVED a card or routine that the other parent changed meanwhile, theirs stays.
 * - Inside one app's card the same rule applies per choice (open/locked, show, tap, message, daily time),
 *   so my timer and their lock on the same app both hold.
 * Pure. Null when the result cannot be valid rules (for example too many cards): then nothing is sent.
 */
object RulesMerge {
    fun onTop(from: PassiveRules, mine: PassiveRules, theirs: PassiveRules): PassiveRules? = try {
        PassiveRules(
            tz = pick(from.tz, mine.tz, theirs.tz),
            enforce = pick(from.enforce, mine.enforce, theirs.enforce),
            contacts = pick(from.contacts, mine.contacts, theirs.contacts),
            base = Base(
                others = pick(from.base.others, mine.base.others, theirs.base.others),
                calls = pick(from.base.calls, mine.base.calls, theirs.base.calls),
                apps = keyed(from.base.apps, mine.base.apps, theirs.base.apps, { it.pkg }, ::card),
            ),
            weekly = keyed(from.weekly, mine.weekly, theirs.weekly, { it.id }) { _, m, _ -> m },
            look = Look(
                style = pick(from.look.style, mine.look.style, theirs.look.style),
                childMayChoose = pick(from.look.childMayChoose, mine.look.childMayChoose, theirs.look.childMayChoose),
                childMayAsk = pick(from.look.childMayAsk, mine.look.childMayAsk, theirs.look.childMayAsk),
            ),
            msg = pick(from.msg, mine.msg, theirs.msg),
        )
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Mine if I changed it, else what is in force. */
    private fun <T> pick(from: T, mine: T, theirs: T): T = if (mine != from) mine else theirs

    /** One app's card changed on both sides: choice by choice. The daily time and its reset are one choice. */
    private fun card(from: AppCard?, mine: AppCard, theirs: AppCard): AppCard {
        if (from == null) return mine // both added a card for this app: mine
        val myTimer = (mine.minutes to mine.resetAt) != (from.minutes to from.resetAt)
        return AppCard(
            pkg = mine.pkg,
            access = pick(from.access, mine.access, theirs.access),
            show = pick(from.show, mine.show, theirs.show),
            tap = pick(from.tap, mine.tap, theirs.tap),
            msg = pick(from.msg, mine.msg, theirs.msg),
            minutes = if (myTimer) mine.minutes else theirs.minutes,
            resetAt = if (myTimer) mine.resetAt else theirs.resetAt,
        )
    }

    /** A list of things with an id (cards by package, routines by id). Order: as in force, then what I added. */
    private fun <T : Any> keyed(from: List<T>, mine: List<T>, theirs: List<T>, key: (T) -> String, both: (T?, T, T) -> T): List<T> {
        val f = from.associateBy(key)
        val m = mine.associateBy(key)
        val t = theirs.associateBy(key)
        val out = ArrayList<T>()
        for (x in theirs) {
            val k = key(x)
            val fx = f[k]
            val mx = m[k]
            when {
                mx == fx -> out += x                    // I did not touch it (or never had it): as in force
                x == fx -> if (mx != null) out += mx    // only I changed it: mine; I removed it: removed
                mx == null -> out += x                  // I removed it, they changed it: theirs stays
                else -> out += both(fx, mx, x)          // both changed it
            }
        }
        for (x in mine) {
            val k = key(x)
            if (t.containsKey(k)) continue
            val fx = f[k]
            if (fx == null || x != fx) out += x         // I added it; or they removed it but I changed it: mine
        }
        return out
    }
}
