package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Show
import com.fire17.parentcontrol.core.Tap
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.CardOptions
import com.fire17.parentcontrol.parent.logic.CardOptionsView
import com.fire17.parentcontrol.parent.logic.MsgCheck
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** "What the child sees" per app (CardOptions.kt): pure edits, and the round trip through core's REAL kid session. */
class CardOptionsTest {
    private val GAME = "com.example.game"
    private val MATH = "com.example.math"
    private val p = PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(MATH, Access.OPEN))))

    // ---- edits -----------------------------------------------------------------------------------

    @Test fun a_choice_on_an_app_without_a_card_keeps_its_access() {
        val d = CardOptions.setShow(p, GAME, Show.ALWAYS)
        assertEquals(AppCard(GAME, Access.LOCKED, Show.ALWAYS), d.base.card(GAME))
        assertEquals(Access.LOCKED, RulesEdit.accessOf(d, GAME)) // never opens anything
        // back to the default on an app that had no card: no card at all
        assertSame(p, CardOptions.setShow(p, GAME, Show.WHEN_OPEN))
        assertSame(p, CardOptions.setTap(p, GAME, Tap.ASK))
        assertSame(p, CardOptions.setMsg(p, GAME, null))
    }

    @Test fun choices_keep_the_timer_and_access() {
        var d = RulesEdit.setMinutes(p, GAME, 30)
        d = CardOptions.setTap(CardOptions.setShow(d, GAME, Show.ALWAYS), GAME, Tap.NOTHING)
        d = CardOptions.setMsg(d, GAME, "אחרי שיעורי הבית")
        assertEquals(AppCard(GAME, Access.OPEN, Show.ALWAYS, Tap.NOTHING, "אחרי שיעורי הבית", 30, 0), d.base.card(GAME))
        // locking and opening again keeps the choices
        d = RulesEdit.setAccess(RulesEdit.setAccess(d, GAME, Access.LOCKED), GAME, Access.OPEN)
        assertEquals(Show.ALWAYS, CardOptions.showOf(d, GAME))
    }

    @Test fun which_choices_show() {
        assertFalse(CardOptions.applies(p, MATH)) // open, no timer, defaults
        assertTrue(CardOptions.applies(p, GAME)) // locked through "every other app"
        assertTrue(CardOptions.applies(RulesEdit.setMinutes(p, GAME, 30), GAME)) // a daily time
        assertTrue(CardOptions.applies(CardOptions.setShow(p, MATH, Show.NEVER), MATH)) // open but hidden: still visible to the parent
        assertFalse(CardOptions.showsTap(p, GAME, lockOnly = false)) // only when it can be shown locked
        assertTrue(CardOptions.showsTap(CardOptions.setShow(p, GAME, Show.ALWAYS), GAME, lockOnly = false))
        assertTrue(CardOptions.showsTap(p, GAME, lockOnly = true)) // lock-only: every block shows our card
    }

    // ---- the text --------------------------------------------------------------------------------

    @Test fun message_is_trimmed_capped_and_plain() {
        assertEquals(MsgCheck.Ok("אחרי שיעורי הבית"), CardOptions.checkMsg("  אחרי שיעורי הבית "))
        assertEquals(MsgCheck.Ok(null), CardOptions.checkMsg("   "))
        assertEquals(MsgCheck.Bad, CardOptions.checkMsg("שורה\nשנייה"))
        assertEquals(MsgCheck.Bad, CardOptions.checkMsg("a\tb"))
        assertEquals(MsgCheck.Bad, CardOptions.checkMsg("x".repeat(121)))
        assertEquals(MsgCheck.Ok("x".repeat(120)), CardOptions.checkMsg("x".repeat(120)))
        assertEquals(120, CardOptions.cap("x".repeat(200)).length)
        assertEquals(0, CardOptions.left("x".repeat(130)))
        assertEquals(103, CardOptions.left("שיעורי בית קודם!!"))
    }

    // ---- not saved yet ---------------------------------------------------------------------------

    @Test fun changes_are_counted_once() {
        var d = CardOptions.setShow(p, GAME, Show.ALWAYS)
        assertEquals(0, RulesEdit.changeCount(p, d)) // access and timer unchanged
        assertEquals(1, CardOptions.extraCount(p, d))
        d = CardOptions.setMsg(d, GAME, "נדבר בערב")
        assertEquals(1, CardOptions.extraCount(p, d)) // still one app
        d = RulesEdit.setAccess(d, MATH, Access.LOCKED)
        d = CardOptions.setShow(d, MATH, Show.ALWAYS)
        assertEquals(1, RulesEdit.changeCount(p, d))
        assertEquals(1, CardOptions.extraCount(p, d)) // MATH counted by RulesEdit only
        d = CardOptions.setGeneralMsg(d, "נדבר בערב")
        assertEquals(2, CardOptions.extraCount(p, d))
        assertTrue(CardOptions.changed(p, d, GAME))
    }

    // ---- versions --------------------------------------------------------------------------------

    @Test fun only_a_kid_that_acts_gets_the_choices() {
        // Kid 0.9.0 shipped WITHOUT this feature: it must never be offered the choices.
        assertEquals("0.9.1", CardOptions.FIRST_KID)
        assertFalse(CardOptions.kidActs("0.9.0"))
        assertFalse(CardOptions.kidActs("0.9.0-owner"))
        assertFalse(CardOptions.kidActs("0.8.2"))
        assertFalse(CardOptions.kidActs("0.8.9-owner"))
        assertTrue(CardOptions.kidActs(CardOptions.FIRST_KID))
        assertTrue(CardOptions.kidActs(CardOptions.FIRST_KID + "-owner"))
        assertTrue(CardOptions.kidActs("1.0"))
        assertFalse(CardOptions.kidActs("x"))
        assertFalse(CardOptions.kidActs(""))
    }

    // ---- round trip through the real kid session -------------------------------------------------

    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true))
    private var ids = 0

    private fun paired(version: String): Pair<ParentController, String> = runBlocking {
        kid.version = version
        val c = ParentController(
            store = MemVaultStore(), transport = transport, clock = { T0 },
            backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
            newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
        )
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c to id
    }

    @Test fun old_kid_gets_the_update_line(): Unit = runBlocking {
        val (c, id) = paired("0.8.2")
        assertSame(CardOptionsView.NeedsKidUpdate, CardOptions.view(c.vault.value.child(id)!!))
    }

    @Test fun choices_go_out_with_the_one_save_and_the_kid_stores_them(): Unit = runBlocking {
        val (c, id) = paired(CardOptions.FIRST_KID)
        val child = c.vault.value.child(id)!!
        assertEquals(CardOptionsView.Edit(lockOnly = false), CardOptions.view(child))
        var d = child.v2.editBase()!!
        d = RulesEdit.setAccess(d, GAME, Access.LOCKED)
        d = CardOptions.setTap(CardOptions.setShow(d, GAME, Show.ALWAYS), GAME, Tap.MESSAGE)
        d = CardOptions.setMsg(d, GAME, "אחרי שיעורי הבית")
        d = CardOptions.setGeneralMsg(d, "נדבר בערב")
        val before = kid.requests.count { it == "set_rules" }
        assertEquals(NetResult.OK, c.applyRules(id, d))
        assertEquals(before + 1, kid.requests.count { it == "set_rules" }) // one save, the existing path
        val stored = kid.rules!!.current()
        assertEquals(AppCard(GAME, Access.LOCKED, Show.ALWAYS, Tap.MESSAGE, "אחרי שיעורי הבית"), stored.base.card(GAME))
        assertEquals("נדבר בערב", stored.msg)
        // and back to the defaults
        var e = c.vault.value.child(id)!!.v2.editBase()!!
        e = CardOptions.setGeneralMsg(CardOptions.setMsg(CardOptions.setTap(CardOptions.setShow(e, GAME, Show.WHEN_OPEN), GAME, Tap.ASK), GAME, null), null)
        assertEquals(NetResult.OK, c.applyRules(id, e))
        assertEquals(AppCard(GAME, Access.LOCKED), kid.rules!!.current().base.card(GAME))
        assertNull(kid.rules!!.current().msg)
    }

    @Test fun lock_only_child_gets_the_note(): Unit = runBlocking {
        val (c, id) = paired(CardOptions.FIRST_KID)
        val r = kid.rules!!
        val cur = r.current()
        assertTrue(r.setRules(cur.baseRev, PassiveRules.of(cur).copy(enforce = Enforce.LOCK_ONLY), cur.setBy, cur.ts, emptySet()).applied)
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(CardOptionsView.Edit(lockOnly = true), CardOptions.view(c.vault.value.child(id)!!))
    }
}
