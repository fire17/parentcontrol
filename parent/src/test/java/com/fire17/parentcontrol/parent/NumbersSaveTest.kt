package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.NumbersSave
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Parent v2, the numbers page opened from Settings: "save the numbers only" keeps the mode / the normal day
 * exactly; the "Limited with no parent's number" jump keeps today's "save and switch to Limited". Against core's
 * real KidSession (FakeKid).
 */
class NumbersSaveTest {
    private val transport = FakeTransport()
    private var ids = 0
    private val mum = Contact("אמא", "050-000-0001")
    private val dad = Contact("אבא", "050-000-0002")

    private fun controller() = ParentController(
        store = MemVaultStore(), transport = transport, clock = { T0 },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
    )

    private fun paired(kid: FakeKid): Pair<ParentController, String> = runBlocking {
        val c = controller()
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c to id
    }

    /** A custom day: every other app OPEN, one app LOCKED, one timed; calls to parents only; one routine. Matches no preset. */
    private val custom = PassiveRules(
        contacts = listOf(mum),
        base = Base(Access.OPEN, Calls.PARENTS, listOf(AppCard("com.example.game", Access.LOCKED), AppCard("com.example.video", Access.OPEN, minutes = 45))),
        weekly = listOf(Weekly("sleep", "שינה", setOf(1, 2, 3, 4, 7), 21 * 60, 7 * 60, Change(others = Access.LOCKED))),
    )

    // ---------------------------------------------------------------- v1 child (an older kid app)

    @Test fun v1_numbers_only_keeps_the_mode_and_the_apps(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID2_ID))
        val (c, id) = paired(kid)
        assertEquals(NetResult.OK, c.applyChange(id, PolicyDraft(Mode.PARTIAL, listOf("com.example.math"), emptyList())))
        assertEquals(NetResult.OK, NumbersSave.save(c, id, listOf(mum, dad)))
        val p = kid.policies.current()
        assertEquals(Mode.PARTIAL, p.mode)
        assertEquals(listOf("com.example.math"), p.allowlist)
        assertEquals(listOf(mum, dad), p.contacts)
    }

    @Test fun v1_the_limited_jump_still_switches_to_limited(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID2_ID))
        val (c, id) = paired(kid)
        assertEquals(Mode.FULL, kid.policies.current().mode)
        // Today's ContactsScreen save (numbersOnly = false): base.withMode(LIMITED).withContacts(…).
        val base = c.vault.value.child(id)!!.editBase()!!
        assertEquals(NetResult.OK, c.applyChange(id, base.withMode(Mode.LIMITED).withContacts(listOf(mum))))
        assertEquals(Mode.LIMITED, kid.policies.current().mode)
        assertEquals(listOf(mum), kid.policies.current().contacts)
    }

    // ---------------------------------------------------------------- rules-v2 child

    @Test fun v2_numbers_only_keeps_a_custom_normal_day_exactly(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val (c, id) = paired(kid)
        val from = c.vault.value.child(id)!!.v2.editFrom()
        assertEquals(NetResult.OK, c.applyRules(id, custom, from))
        assertEquals(NetResult.OK, NumbersSave.save(c, id, listOf(mum, dad)))
        val now = PassiveRules.of(kid.rules!!.current())
        assertEquals(custom.copy(contacts = listOf(mum, dad)), now) // only the numbers changed
    }

    @Test fun v2_numbers_only_leaves_week_once_look_msg_enforce_untouched(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val (c, id) = paired(kid)
        val rich = custom.copy(enforce = com.fire17.parentcontrol.core.Enforce.LOCK_ONLY, msg = "אחרי שיעורי הבית",
            look = com.fire17.parentcontrol.core.Look("clay", childMayChoose = true, childMayAsk = true))
        assertEquals(NetResult.OK, c.applyRules(id, rich, c.vault.value.child(id)!!.v2.editFrom()))
        assertEquals(NetResult.OK, c.act(id, com.fire17.parentcontrol.parent.logic.NowAction.LockAll("ארוחת ערב", forMin = 30)))
        val before = kid.rules!!.current()
        assertEquals(1, before.once.size)
        assertEquals(NetResult.OK, NumbersSave.save(c, id, listOf(dad)))
        val after = kid.rules!!.current()
        assertEquals(before.weekly, after.weekly)
        assertEquals(before.once, after.once)
        assertEquals(before.look, after.look)
        assertEquals(before.msg, after.msg)
        assertEquals(before.enforce, after.enforce)
        assertEquals(before.base, after.base)
        assertEquals(before.tz, after.tz)
        assertEquals(listOf(dad), after.contacts)
    }

    @Test fun v2_numbers_only_on_top_of_a_waiting_edit_keeps_that_edit(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val (c, id) = paired(kid)
        assertEquals(NetResult.OK, c.applyRules(id, custom, c.vault.value.child(id)!!.v2.editFrom()))
        // The phone is off: a timer change waits on this phone.
        kid.reachable = false
        val waiting = custom.copy(base = custom.base.copy(apps = listOf(AppCard("com.example.game", Access.LOCKED),
            AppCard("com.example.video", Access.OPEN, minutes = 90))))
        c.applyRules(id, waiting, c.vault.value.child(id)!!.v2.editFrom())
        assertEquals(waiting, c.vault.value.child(id)!!.v2.pending!!.draft)
        // Numbers saved while it waits: the new pending draft = the waiting edit + the numbers.
        NumbersSave.save(c, id, listOf(mum, dad))
        assertEquals(waiting.copy(contacts = listOf(mum, dad)), c.vault.value.child(id)!!.v2.pending!!.draft)
        // The phone answers: both arrive, nothing else moved.
        kid.reachable = true
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(waiting.copy(contacts = listOf(mum, dad)), PassiveRules.of(kid.rules!!.current()))
    }

    @Test fun v2_numbers_only_keeps_a_preset_day_and_its_timers(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val (c, id) = paired(kid)
        val partial = PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE,
            listOf(AppCard("com.example.math", Access.OPEN), AppCard("com.example.video", Access.OPEN, minutes = 30, resetAt = 0))))
        assertEquals(NetResult.OK, c.applyRules(id, partial, c.vault.value.child(id)!!.v2.editFrom()))
        assertEquals(NetResult.OK, NumbersSave.save(c, id, listOf(dad)))
        assertEquals(partial.copy(contacts = listOf(dad)), PassiveRules.of(kid.rules!!.current()))
    }

    @Test fun v2_the_limited_jump_still_switches_the_normal_day_to_limited(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val (c, id) = paired(kid)
        val base = c.vault.value.child(id)!!.editBase()!!
        assertEquals(NetResult.OK, c.applyChange(id, base.withMode(Mode.LIMITED).withContacts(listOf(mum))))
        val b = kid.rules!!.current().base
        assertEquals(Access.LOCKED, b.others)
        assertEquals(Calls.PARENTS, b.calls)
        assertEquals(listOf(mum), kid.rules!!.current().contacts)
    }

    /**
     * Why "numbers only" does NOT go through applyChange: on a custom day, applyChange with the PROJECTED mode
     * unchanged still rewrites the normal day (the locked card opens, calls widen). Pinned so the reason stays on record.
     */
    @Test fun why_applyChange_is_not_used_it_would_rewrite_a_custom_day(): Unit = runBlocking {
        val kid = transport.add(FakeKid(KID_ID, v2 = true))
        val (c, id) = paired(kid)
        assertEquals(NetResult.OK, c.applyRules(id, custom, c.vault.value.child(id)!!.v2.editFrom()))
        val projected = c.vault.value.child(id)!!.editBase()!!
        assertEquals(Mode.FULL, projected.mode) // others OPEN projects to FULL
        assertEquals(NetResult.OK, c.applyChange(id, projected.withContacts(listOf(mum, dad))))
        val after = PassiveRules.of(kid.rules!!.current())
        assertNotEquals(custom.base, after.base)
        assertEquals(Access.OPEN, after.base.card("com.example.game")!!.access) // the locked app was opened
    }
}
