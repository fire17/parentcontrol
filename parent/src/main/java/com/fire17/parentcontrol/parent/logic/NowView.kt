package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesEngine

/**
 * What the state card on Home (parent v2, PARENT-V2-DESIGN §5.1) says is in force, from the rules the
 * child's phone last sent. Pure: the rules and the clock are passed in. It restates the PARENTS' OWN
 * rules only; nothing here knows what the child is doing (no usage, no timers counted, no "last seen").
 *
 * Order of precedence (the owner's):
 * 1. the newest one-time change that has started, has not ended, and locks every other app
 *    (`others = LOCKED`, e.g. "lock everything", "calls only") → its name. A one-time change that only
 *    opens a named app is never the headline;
 * 2. else a weekly routine active at this moment (the rules' time zone; a routine that crosses midnight
 *    belongs to the day it starts: core's [RulesEngine.occurrenceAt]). Several: the ones that lock every
 *    other app first, and among those the one that ends last;
 * 3. else the normal day → the matching preset ([RulesPresets.matching]) or null = a custom day.
 *
 * [after] = what the same rules say is in force once [head] ends (null when [head] is the normal day).
 */
data class NowView(val head: Head, val after: Head?) {

    sealed interface Head {
        /** A started, not ended one-time change that locks every other app. [until] null = until a parent ends it. */
        data class OneTime(val id: String, val name: String, val until: Long?) : Head

        /** A weekly routine active now; [until] = the end of this occurrence. */
        data class Routine(val id: String, val name: String, val until: Long) : Head

        /** The normal day: [mode] = the preset it matches exactly, null = a custom day. */
        data class NormalDay(val mode: Mode?) : Head
    }

    companion object {
        private val engine = RulesEngine()

        fun of(rules: Rules, now: Long): NowView {
            val head = headAt(rules, now)
            val after = when (head) {
                is Head.OneTime ->
                    if (head.until != null) headAt(rules, head.until)
                    else headAt(rules.copy(once = rules.once.filterNot { it.id == head.id }), now)
                is Head.Routine -> headAt(rules, head.until)
                is Head.NormalDay -> null
            }
            return NowView(head, after)
        }

        /** The headline alone at instant [t]. */
        fun headAt(rules: Rules, t: Long): Head {
            // 1. Newest = the engine's own order (createdAt, then arrival order = position in the list).
            rules.once.withIndex()
                .filter { it.value.isActiveAt(t) && it.value.change.others == Access.LOCKED }
                .maxWithOrNull(compareBy<IndexedValue<com.fire17.parentcontrol.core.Once>>({ it.value.createdAt }, { it.index }))
                ?.let { return Head.OneTime(it.value.id, it.value.name, it.value.end) }

            // 2. Weekly routines whose occurrence contains t. maxBy keeps the first of equal ends (list order).
            val zone = rules.zone
            val active = rules.weekly.mapNotNull { w -> engine.occurrenceAt(w, t, zone)?.let { w to (it.last + 1) } }
            if (active.isNotEmpty()) {
                val locking = active.filter { it.first.change.others == Access.LOCKED }
                val pick = locking.ifEmpty { active }.maxBy { it.second }
                return Head.Routine(pick.first.id, pick.first.name, pick.second)
            }

            // 3. The normal day.
            return Head.NormalDay(RulesPresets.matching(PassiveRules.of(rules)))
        }
    }
}
