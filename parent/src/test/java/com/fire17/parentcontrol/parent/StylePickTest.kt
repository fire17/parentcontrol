package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RuleIds
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesNotice
import com.fire17.parentcontrol.parent.logic.StylePick
import com.fire17.parentcontrol.parent.logic.StylePickView
import com.fire17.parentcontrol.parent.ui.STYLE_SWATCHES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The look picker (StylePick.kt) against core's REAL KidSession + RulesStore (FakeKid(v2 = true)). */
class StylePickTest {
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true)).also { it.version = StylePick.FIRST_KID }
    private var ids = 0

    private fun controller() = ParentController(
        store = MemVaultStore(), transport = transport, clock = { T0 },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
    )

    private fun paired(): Pair<ParentController, String> = runBlocking {
        val c = controller()
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c to id
    }

    private fun child(c: ParentController, id: String) = c.vault.value.child(id)!!

    private fun kidStyle() = kid.rules!!.current().look.style

    @Test fun nothing_changes_until_a_parent_picks(): Unit = runBlocking {
        val (c, id) = paired()
        assertEquals("default", kidStyle())
        assertEquals(StylePickView.Pick("default", null), StylePick.view(child(c, id)))
        assertNull(child(c, id).v2.pending) // opening the page sends nothing
    }

    @Test fun a_pick_is_a_passive_edit_that_changes_only_the_style(): Unit = runBlocking {
        val (c, id) = paired()
        // the parent allowed asking earlier: a pick must keep it
        val withAsk = child(c, id).v2.editBase()!!.let { it.copy(look = it.look.copy(childMayAsk = true)) }
        assertEquals(NetResult.OK, c.applyRules(id, withAsk))
        val before = PassiveRules.of(kid.rules!!.current())
        val d = StylePick.draft(child(c, id), "clay")!!
        assertEquals(before.copy(look = before.look.copy(style = "clay")), d)
        assertEquals(NetResult.OK, c.applyRules(id, d))
        assertEquals("clay", kidStyle())
        assertEquals(before.copy(look = Look(style = "clay", childMayAsk = true)), PassiveRules.of(kid.rules!!.current()))
        assertEquals(StylePickView.Pick("clay", null), StylePick.view(child(c, id)))
        // every look, and back to the main one
        for (s in StylePick.IDS) {
            assertEquals(NetResult.OK, c.applyRules(id, StylePick.draft(child(c, id), s)!!))
            assertEquals(s, kidStyle())
        }
        assertEquals(NetResult.OK, c.applyRules(id, StylePick.draft(child(c, id), "default")!!))
        assertEquals("default", kidStyle())
    }

    @Test fun phone_off_the_pick_waits_and_is_shown_waiting(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, StylePick.draft(child(c, id), "crisp")!!))
        val v = StylePick.view(child(c, id)) as StylePickView.Pick
        assertEquals("default", v.now); assertEquals("crisp", v.waiting); assertEquals("crisp", v.shown)
        assertEquals("default", kidStyle())
        kid.reachable = true
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals("crisp", kidStyle())
        assertNull(child(c, id).v2.pending)
        assertEquals(StylePickView.Pick("crisp", null), StylePick.view(child(c, id)))
    }

    @Test fun a_pick_while_an_edit_is_waiting_builds_on_that_edit(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        // "apps and time" waits (every other app locked), then the look is picked on top of it
        val mine = child(c, id).v2.editBase()!!.let { it.copy(base = it.base.copy(others = com.fire17.parentcontrol.core.Access.LOCKED)) }
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, mine))
        val d = StylePick.draft(child(c, id), "light")!!
        assertEquals(mine.copy(look = mine.look.copy(style = "light")), d) // the waiting edit is kept, not lost
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, d))
        assertEquals(StylePickView.Pick("default", "light"), StylePick.view(child(c, id)))
        kid.reachable = true
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals("light", kidStyle())
        assertEquals(com.fire17.parentcontrol.core.Access.LOCKED, kid.rules!!.current().base.others)
    }

    @Test fun a_waiting_pick_over_a_newer_kid_write_ends_in_the_existing_conflict_flow(): Unit = runBlocking {
        val (c, id) = paired()
        val d0 = child(c, id).v2.editBase()!!
        assertEquals(NetResult.OK, c.applyRules(id, d0.copy(msg = "שלי"))) // rules now "set by me"
        kid.reachable = false
        val pick = StylePick.draft(child(c, id), "plain")!!
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, pick))
        kid.reachable = true
        // meanwhile another parent changes the rules on the phone (a newer baseRev, set by someone else)
        val r = kid.rules!!
        val cur = r.current()
        assertTrue(r.setRules(cur.baseRev, PassiveRules.of(cur).copy(msg = "אבא שינה"), "ab".repeat(32), cur.ts + 1, emptySet()).applied)
        val sets = kid.requests.count { it == "set_rules" }
        assertEquals(NetResult.CONFLICT, c.refresh(id))
        val v = child(c, id).v2
        assertEquals(RulesNotice.CONFLICT, v.notice); assertNull(v.pending); assertEquals(pick, v.discarded) // not lost
        assertEquals(sets, kid.requests.count { it == "set_rules" }) // nothing sent over the other write
        assertEquals("default", kidStyle())
        assertEquals(StylePickView.Pick("default", null), StylePick.view(child(c, id)))
    }

    @Test fun an_older_kid_app_gets_update_the_app_and_a_v1_kid_nothing(): Unit = runBlocking {
        kid.version = "0.8.1" // installed today: ignores the style
        val (c, id) = paired()
        assertEquals(StylePickView.NeedsKidUpdate, StylePick.view(child(c, id)))
        val old = transport.add(FakeKid(KID2_ID, v2 = false))
        val id2 = (c.pair(old.pairingText()) as PairResult.Paired).childId
        c.refresh(id2)
        assertEquals(StylePickView.Hidden, StylePick.view(child(c, id2)))
        assertNull(StylePick.draft(child(c, id2), "clay"))
    }

    @Test fun version_gate() {
        assertEquals("0.9.0", StylePick.FIRST_KID)
        for (v in listOf("0.9.0", "0.9.0-owner", "0.9.1", "0.10.0", "1.0", "1", "0.9.0+2")) assertTrue(v, StylePick.kidActs(v))
        for (v in listOf("0.8.1", "0.8.9", "0.8.1-owner", "0.8", "", "x", "0.9.x", "-1")) assertFalse(v, StylePick.kidActs(v))
    }

    @Test fun ids_are_valid_on_the_wire_and_the_unknown_is_shown_as_default(): Unit = runBlocking {
        assertEquals(listOf("default", "light", "clay", "plain", "crisp"), StylePick.IDS)
        for (s in StylePick.IDS) assertTrue(s, RuleIds.isStyle(s))
        assertEquals(StylePick.IDS, STYLE_SWATCHES.map { it.id }) // one miniature per look, same order
        assertEquals("default", StylePick.shownBy("neon-2049"))
        val (c, id) = paired()
        assertNull(StylePick.draft(child(c, id), "neon-2049")) // never sends an id the kid does not ship
        // a stored id this parent does not know (a newer parent sent it) is shown as what the kid shows: default
        val r = kid.rules!!
        val cur = r.current()
        assertTrue(r.setRules(cur.baseRev, PassiveRules.of(cur).copy(look = Look(style = "neon-2049")), cur.setBy, cur.ts, emptySet()).applied)
        c.refresh(id)
        assertEquals(StylePickView.Pick("default", null), StylePick.view(child(c, id)))
    }

    // ---- "the child may choose the look himself" (look.childMayChoose) ------------------------------------

    @Test fun version_gate_child_may_choose() {
        assertEquals("0.9.2", StylePick.FIRST_KID_CHOOSE) // kid 0.9.0 and 0.9.1 shipped WITHOUT it
        for (v in listOf("0.9.2", "0.9.2-owner", "0.9.10", "0.10.0", "1.0", "1", "0.9.2+2")) assertTrue(v, StylePick.kidActsChoose(v))
        for (v in listOf("0.9.0", "0.9.1", "0.9.1-owner", "0.9", "", "x", "0.9.x", "-1")) assertFalse(v, StylePick.kidActsChoose(v))
    }

    @Test fun switch_is_off_by_default_and_an_older_kid_gets_no_switch(): Unit = runBlocking {
        val (c, id) = paired() // kid at StylePick.FIRST_KID: picks the look, does not act on childMayChoose
        assertEquals(StylePickView.Pick("default", null, null), StylePick.view(child(c, id)))
        kid.version = StylePick.FIRST_KID_CHOOSE
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(StylePickView.Pick("default", null, StylePickView.MayChoose(on = false, waiting = false)), StylePick.view(child(c, id)))
        assertFalse(kid.rules!!.current().look.childMayChoose)
        assertNull(child(c, id).v2.pending) // showing the switch sends nothing
    }

    @Test fun the_switch_is_a_passive_edit_that_changes_only_childMayChoose(): Unit = runBlocking {
        kid.version = StylePick.FIRST_KID_CHOOSE
        val (c, id) = paired()
        assertEquals(NetResult.OK, c.applyRules(id, StylePick.draft(child(c, id), "clay")!!))
        val withAsk = child(c, id).v2.editBase()!!.let { it.copy(look = it.look.copy(childMayAsk = true)) }
        assertEquals(NetResult.OK, c.applyRules(id, withAsk))
        val before = PassiveRules.of(kid.rules!!.current())
        val on = StylePick.draftMayChoose(child(c, id), true)!!
        assertEquals(before.copy(look = before.look.copy(childMayChoose = true)), on) // style, asking, apps, time: kept
        assertEquals(NetResult.OK, c.applyRules(id, on))
        assertEquals(Look(style = "clay", childMayChoose = true, childMayAsk = true), kid.rules!!.current().look)
        assertEquals(StylePickView.Pick("clay", null, StylePickView.MayChoose(on = true, waiting = false)), StylePick.view(child(c, id)))
        // a pick while it is on keeps it on
        assertEquals(NetResult.OK, c.applyRules(id, StylePick.draft(child(c, id), "plain")!!))
        assertTrue(kid.rules!!.current().look.childMayChoose)
        // and off again
        assertEquals(NetResult.OK, c.applyRules(id, StylePick.draftMayChoose(child(c, id), false)!!))
        assertEquals(Look(style = "plain", childMayChoose = false, childMayAsk = true), kid.rules!!.current().look)
        assertEquals(before.base, kid.rules!!.current().base) // what is allowed never moved
    }

    @Test fun phone_off_the_switch_waits_and_is_shown_waiting(): Unit = runBlocking {
        kid.version = StylePick.FIRST_KID_CHOOSE
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, StylePick.draftMayChoose(child(c, id), true)!!))
        assertEquals(StylePickView.MayChoose(on = true, waiting = true), (StylePick.view(child(c, id)) as StylePickView.Pick).choose)
        assertFalse(kid.rules!!.current().look.childMayChoose)
        kid.reachable = true
        assertEquals(NetResult.OK, c.refresh(id))
        assertTrue(kid.rules!!.current().look.childMayChoose)
        assertEquals(StylePickView.MayChoose(on = true, waiting = false), (StylePick.view(child(c, id)) as StylePickView.Pick).choose)
    }

    @Test fun no_edit_without_a_known_v2_state(): Unit = runBlocking {
        val c = controller()
        c.setParentName("אמא")
        val old = transport.add(FakeKid(KID2_ID, v2 = false))
        val id2 = (c.pair(old.pairingText()) as PairResult.Paired).childId
        c.refresh(id2)
        assertNull(StylePick.draftMayChoose(child(c, id2), true))
    }

    @Test fun miniatures_use_each_looks_own_tokens_and_keep_the_emergency_red() {
        // the copies in StylePickerUi.kt must match the kid's tokens (kid ui/Styles.kt): page, text, emergency
        val want = mapOf(
            "default" to Triple(0xFF070B1E, 0xFFF4F7FF, 0xFFD42A3B),
            "light" to Triple(0xFFF6F5F1, 0xFF17191E, 0xFFD32F3A),
            "clay" to Triple(0xFFFFF3E8, 0xFF3B2F45, 0xFFD43C45),
            "plain" to Triple(0xFF121316, 0xFFECEDF0, 0xFFD23A3D),
            "crisp" to Triple(0xFF000000, 0xFFF4F4F6, 0xFFD8333D),
        )
        for (s in STYLE_SWATCHES) {
            val (page, text, red) = want.getValue(s.id)
            assertEquals(s.id, androidx.compose.ui.graphics.Color(page), s.page)
            assertEquals(s.id, androidx.compose.ui.graphics.Color(text), s.text)
            assertEquals(s.id, androidx.compose.ui.graphics.Color(red), s.emergency)
        }
    }
}
