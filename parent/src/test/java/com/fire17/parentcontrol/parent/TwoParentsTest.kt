package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.parent.logic.AddParentResult
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Two parents, one child (review 2026-12-03): what one parent locked, timed or scheduled must never be
 * undone by the other parent's save unless that parent changed the very same thing. Against core's REAL
 * KidSession and RulesStore (FakeKid(v2 = true)), as RulesControllerTest.
 */
class TwoParentsTest {
    private var now = T0
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true))
    private var ids = 0
    private var ops = 0

    private fun controller(s: MemVaultStore = MemVaultStore(), t: FakeTransport = transport) = ParentController(
        store = s, transport = t, clock = { now },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
        newOpId = { "op${++ops}" },
    )

    private val yt = "com.google.android.youtube"
    private val tt = "com.example.clips"

    /** The normal day both parents start from: everything open, two apps with a card. */
    private val start = PassiveRules(base = Base(Access.OPEN, Calls.ANYONE, listOf(AppCard(yt, Access.OPEN), AppCard(tt, Access.OPEN))))

    private fun kidRules() = kid.rules!!.current()
    private fun v2(c: ParentController, id: String) = c.vault.value.child(id)!!.v2
    private fun card(pkg: String) = kidRules().base.apps.single { it.pkg == pkg }

    /** Mum (this phone) paired and the start rules in force; dad paired on a second phone and up to date. */
    private fun family(): Family = runBlocking {
        val mine = controller()
        mine.setParentName("אמא")
        val id = (mine.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, mine.refresh(id))
        assertEquals(NetResult.OK, mine.applyRules(id, start))
        val other = controller(MemVaultStore(), FakeTransport(PARENT_OTHER).also { it.add(kid) })
        other.setParentName("אבא")
        val otherId = (other.pair((mine.addParent(id) as AddParentResult.Code).pairingText) as PairResult.Paired).childId
        assertEquals(NetResult.OK, other.refresh(otherId))
        assertEquals(NetResult.OK, mine.refresh(id))
        Family(mine, id, other, otherId)
    }

    private class Family(val mine: ParentController, val id: String, val other: ParentController, val otherId: String)

    /** What "apps and time" / "weekly" do: they take the rules when they open; Save sends the screen's draft. */
    private inner class Screen(val c: ParentController, val id: String) {
        private val opened = v2(c, id)
        val startedFrom: PassiveRules = opened.editBase()!!
        private val openedFrom = opened.editFrom()!! // taken once, when the screen opens (RulesUi / WeeklyUi)
        suspend fun save(draft: PassiveRules): NetResult = c.applyRules(id, draft, openedFrom)
    }

    private fun PassiveRules.withCard(pkg: String, f: (AppCard) -> AppCard) =
        copy(base = base.copy(apps = base.apps.map { if (it.pkg == pkg) f(it) else it }))

    /** Dad locks YouTube, adds a bedtime and a message. */
    private fun dadsEvening(p: PassiveRules) = p.withCard(yt) { it.copy(access = Access.LOCKED) }.copy(
        weekly = listOf(Weekly("sleep", "שינה", setOf(1, 2, 3, 4, 7), 21 * 60, 7 * 60, Change(others = Access.LOCKED))),
        msg = "אבא אמר",
    )

    private fun assertDadsEveningStands() {
        assertEquals(Access.LOCKED, card(yt).access)
        assertEquals(listOf("sleep"), kidRules().weekly.map { it.id })
        assertEquals("אבא אמר", kidRules().msg)
    }

    @Test fun apply_mine_on_top_keeps_everything_the_other_parent_changed(): Unit = runBlocking {
        val f = family()
        kid.reachable = false
        val mine = v2(f.mine, f.id).editBase()!!.withCard(tt) { it.copy(minutes = 30, resetAt = 0) } // mum: a timer on the clips app
        assertEquals(NetResult.UNREACHABLE, f.mine.applyRules(f.id, mine))
        kid.reachable = true
        assertEquals(NetResult.OK, f.other.applyRules(f.otherId, dadsEvening(v2(f.other, f.otherId).editBase()!!)))
        assertEquals(NetResult.CONFLICT, f.mine.refresh(f.id))
        assertDadsEveningStands()
        assertEquals(NetResult.OK, f.mine.redoRules(f.id)) // "apply my change on top of what is in force"
        assertEquals(30, card(tt).minutes) // mine went on top…
        assertDadsEveningStands() // …and nothing of dad's was undone
        assertNull(v2(f.mine, f.id).notice); assertNull(v2(f.mine, f.id).discarded)
    }

    @Test fun a_screen_opened_before_the_other_parents_save_can_never_overwrite_it_by_saving_again(): Unit = runBlocking {
        val f = family()
        val screen = Screen(f.mine, f.id) // mum opens "apps and time"…
        val draft = screen.startedFrom.withCard(tt) { it.copy(minutes = 30, resetAt = 0) }
        assertEquals(NetResult.OK, f.other.applyRules(f.otherId, dadsEvening(v2(f.other, f.otherId).editBase()!!))) // …dad saves meanwhile
        assertEquals(NetResult.CONFLICT, screen.save(draft))
        assertDadsEveningStands()
        assertNotEquals(NetResult.OK, screen.save(draft)) // the same Save button again
        assertDadsEveningStands()
        assertEquals(RulesNotice.CONFLICT, v2(f.mine, f.id).notice)
        assertEquals(NetResult.OK, f.mine.redoRules(f.id)) // the way forward: mine on top
        assertEquals(30, card(tt).minutes)
        assertDadsEveningStands()
    }

    @Test fun a_screen_whose_rules_went_stale_while_it_was_open_cannot_overwrite_the_newer_ones(): Unit = runBlocking {
        val f = family()
        val screen = Screen(f.mine, f.id)
        val draft = screen.startedFrom.withCard(tt) { it.copy(minutes = 30, resetAt = 0) }
        assertEquals(NetResult.OK, f.other.applyRules(f.otherId, dadsEvening(v2(f.other, f.otherId).editBase()!!)))
        assertEquals(NetResult.OK, f.mine.refresh(f.id)) // this phone learns dad's rules (a refresh, or "reset now" on the screen)
        assertEquals(NetResult.CONFLICT, screen.save(draft)) // the draft on screen is older than what is in force
        assertDadsEveningStands()
    }
}
