package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.Show
import com.fire17.parentcontrol.core.Tap
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.parent.logic.ChildV2
import com.fire17.parentcontrol.parent.logic.EditFrom
import com.fire17.parentcontrol.parent.logic.PendingRules
import com.fire17.parentcontrol.parent.logic.RulesKnown
import com.fire17.parentcontrol.parent.logic.RulesMerge
import com.fire17.parentcontrol.parent.logic.RulesSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "My change on top of what is in force": only what I changed moves; nothing of the other parent's is undone. */
class RulesMergeTest {
    private val yt = "com.google.android.youtube"
    private val tt = "com.example.clips"
    private val wa = "com.whatsapp"

    private fun week(id: String, from: Int = 21 * 60, to: Int = 7 * 60) = Weekly(id, id, setOf(1, 2, 3), from, to, Change(others = Access.LOCKED))

    private val from = PassiveRules(
        base = Base(Access.OPEN, Calls.ANYONE, listOf(AppCard(yt, Access.OPEN), AppCard(tt, Access.OPEN))),
        weekly = listOf(week("hw", 16 * 60, 18 * 60)),
    )

    private fun PassiveRules.card(pkg: String, f: (AppCard) -> AppCard) = copy(base = base.copy(apps = base.apps.map { if (it.pkg == pkg) f(it) else it }))
    private fun PassiveRules.get(pkg: String) = base.apps.single { it.pkg == pkg }

    @Test fun what_i_did_not_change_stays_as_the_other_parent_left_it() {
        val mine = from.card(tt) { it.copy(minutes = 30, resetAt = 0) }
        val theirs = from.card(yt) { it.copy(access = Access.LOCKED) }.copy(weekly = from.weekly + week("sleep"), msg = "אבא אמר",
            base = from.card(yt) { it.copy(access = Access.LOCKED) }.base.copy(calls = Calls.PARENTS), look = Look(style = "clay"))
        val r = RulesMerge.onTop(from, mine, theirs)!!
        assertEquals(theirs.card(tt) { it.copy(minutes = 30, resetAt = 0) }, r) // exactly theirs + my one timer
    }

    @Test fun nothing_of_mine_changed_gives_exactly_what_is_in_force_and_nothing_of_theirs_gives_exactly_mine() {
        val other = from.card(yt) { it.copy(access = Access.LOCKED) }.copy(msg = "x")
        assertEquals(other, RulesMerge.onTop(from, from, other))
        assertEquals(other, RulesMerge.onTop(from, other, from))
    }

    @Test fun the_same_app_my_timer_and_their_lock_both_hold() {
        val mine = from.card(yt) { it.copy(minutes = 45, resetAt = 360, msg = "אחרי שיעורים") }
        val theirs = from.card(yt) { it.copy(access = Access.LOCKED, show = Show.ALWAYS, tap = Tap.NOTHING) }
        assertEquals(AppCard(yt, Access.LOCKED, Show.ALWAYS, Tap.NOTHING, "אחרי שיעורים", 45, 360), RulesMerge.onTop(from, mine, theirs)!!.get(yt))
    }

    @Test fun the_very_same_choice_changed_by_both_is_mine() {
        val mine = from.card(yt) { it.copy(minutes = 30, resetAt = 0) }.copy(msg = "שלי", base = from.card(yt) { it.copy(minutes = 30, resetAt = 0) }.base.copy(others = Access.LOCKED))
        val theirs = from.card(yt) { it.copy(minutes = 90, resetAt = 360) }.copy(msg = "שלהם")
        val r = RulesMerge.onTop(from, mine, theirs)!!
        assertEquals(30, r.get(yt).minutes); assertEquals(0, r.get(yt).resetAt)
        assertEquals("שלי", r.msg); assertEquals(Access.LOCKED, r.base.others)
    }

    @Test fun i_removed_my_timer_while_they_changed_only_its_reset_no_broken_card() {
        val timed = from.card(yt) { it.copy(minutes = 60, resetAt = 0) }
        val mine = timed.card(yt) { it.copy(minutes = null, resetAt = null) }
        val theirs = timed.card(yt) { it.copy(resetAt = 360) }
        val c = RulesMerge.onTop(timed, mine, theirs)!!.get(yt)
        assertNull(c.minutes); assertNull(c.resetAt)
    }

    @Test fun cards_and_routines_added_and_removed_on_either_side() {
        val mine = from.copy(weekly = listOf(week("sleep")), base = from.base.copy(apps = listOf(from.get(yt), AppCard(wa, Access.LOCKED)))) // -hw +sleep, -tt card +wa card
        val theirs = from.copy(weekly = from.weekly + week("dinner", 19 * 60, 20 * 60), base = from.base.copy(apps = from.base.apps + AppCard("com.example.new", Access.LOCKED)))
        val r = RulesMerge.onTop(from, mine, theirs)!!
        assertEquals(listOf("dinner", "sleep"), r.weekly.map { it.id }) // my removal of hw holds, their dinner stays, my sleep is added
        assertEquals(listOf(yt, "com.example.new", wa), r.base.apps.map { it.pkg }) // my removal of the tt card holds
    }

    @Test fun i_removed_something_they_changed_meanwhile_theirs_stays() {
        val mine = from.copy(weekly = emptyList(), base = from.base.copy(apps = listOf(from.get(tt))))
        val theirs = from.copy(weekly = listOf(week("hw", 15 * 60, 18 * 60)), base = from.base.copy(apps = listOf(from.get(yt).copy(access = Access.LOCKED), from.get(tt))))
        val r = RulesMerge.onTop(from, mine, theirs)!!
        assertEquals(15 * 60, r.weekly.single().from)
        assertEquals(Access.LOCKED, r.get(yt).access)
    }

    @Test fun they_removed_something_i_changed_mine_is_back_and_what_i_left_alone_stays_removed() {
        val mine = from.card(yt) { it.copy(access = Access.LOCKED) }
        val theirs = from.copy(weekly = emptyList(), base = from.base.copy(apps = emptyList()))
        val r = RulesMerge.onTop(from, mine, theirs)!!
        assertEquals(listOf(yt), r.base.apps.map { it.pkg })
        assertEquals(emptyList<Weekly>(), r.weekly)
    }

    @Test fun the_look_is_merged_choice_by_choice() {
        val mine = from.copy(look = Look(style = "crisp"))
        val theirs = from.copy(look = Look(childMayChoose = true, childMayAsk = true))
        assertEquals(Look("crisp", childMayChoose = true, childMayAsk = true), RulesMerge.onTop(from, mine, theirs)!!.look)
    }

    @Test fun a_result_that_cannot_be_valid_rules_is_not_built() {
        val many = (1..RulesLimits.MAX_APP_CARDS).map { AppCard("com.example.a$it", Access.LOCKED) }
        val empty = PassiveRules(base = Base(Access.OPEN, Calls.ANYONE))
        val mine = empty.copy(base = empty.base.copy(apps = listOf(AppCard(wa, Access.LOCKED))))
        assertNull(RulesMerge.onTop(empty, mine, empty.copy(base = empty.base.copy(apps = many))))
    }

    // ---- what a new edit is built from (ChildV2.editFrom): never a newer rev than its content -------------

    @Test fun a_new_edit_on_top_of_a_waiting_one_keeps_the_waiting_ones_rev_and_base() {
        val r6 = Rules(rev = 6, baseRev = 6, setBy = PARENT_OTHER, ts = T0, base = from.base, msg = "חדש")
        val waiting = PendingRules(from.copy(msg = "שלי"), 5, T0, blocked = true, base = from)
        val v = ChildV2(support = RulesSupport.V2, known = RulesKnown(r6, true), pending = waiting)
        assertEquals(EditFrom(5, from), v.editFrom()) // NOT rev 6: the waiting edit never saw rev 6
        assertEquals(EditFrom(6, PassiveRules.of(r6)), v.copy(pending = null).editFrom())
        assertNull(ChildV2().editFrom())
    }
}
