package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.HealthIssue
import com.fire17.parentcontrol.parent.logic.HealthMapper
import com.fire17.parentcontrol.parent.logic.HomeChoice
import com.fire17.parentcontrol.parent.logic.HomeChoiceView
import com.fire17.parentcontrol.parent.logic.Impact
import com.fire17.parentcontrol.parent.logic.ModeWarning
import com.fire17.parentcontrol.parent.logic.ModeWarnings
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.Overall
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The home screen choice (HomeChoice.kt) against core's REAL KidSession + RulesStore (FakeKid(v2 = true)). */
class HomeChoiceTest {
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true)).also { it.version = "0.8.1" }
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

    /** The kid phone's own switch (HomeSyncer.write): a kid-local set_rules keeping setBy and ts, baseRev = current. */
    private fun kidSwitches(e: Enforce) {
        val r = kid.rules!!
        val cur = r.current()
        assertTrue(r.setRules(cur.baseRev, PassiveRules.of(cur).copy(enforce = e), cur.setBy, cur.ts, emptySet()).applied)
    }

    /** This parent saves an edit, so the kid's rules carry setBy = this phone (as after any normal save). */
    private suspend fun mineLast(c: ParentController, id: String) {
        val d = child(c, id).v2.editBase()!!
        assertEquals(NetResult.OK, c.applyRules(id, d.copy(msg = "שיעורי בית קודם")))
        assertEquals(PARENT_ME, kid.rules!!.current().setBy)
    }

    @Test fun choosing_lock_only_is_a_passive_edit_the_kid_stores_and_back(): Unit = runBlocking {
        val (c, id) = paired()
        assertEquals(HomeChoiceView.Pick(Enforce.LAUNCHER, null), HomeChoice.view(child(c, id)))
        val before = PassiveRules.of(kid.rules!!.current())
        assertEquals(NetResult.OK, c.applyRules(id, HomeChoice.draft(child(c, id), Enforce.LOCK_ONLY)!!))
        assertEquals(Enforce.LOCK_ONLY, kid.rules!!.current().enforce)
        assertEquals(before.copy(enforce = Enforce.LOCK_ONLY), PassiveRules.of(kid.rules!!.current())) // only enforce changed
        assertEquals(HomeChoiceView.Pick(Enforce.LOCK_ONLY, null), HomeChoice.view(child(c, id)))
        assertTrue(HomeChoice.lockOnly(child(c, id)))
        assertEquals(NetResult.OK, c.applyRules(id, HomeChoice.draft(child(c, id), Enforce.LAUNCHER)!!))
        assertEquals(Enforce.LAUNCHER, kid.rules!!.current().enforce)
        assertFalse(HomeChoice.lockOnly(child(c, id)))
    }

    @Test fun phone_off_the_choice_waits_and_shows_waiting(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, HomeChoice.draft(child(c, id), Enforce.LOCK_ONLY)!!))
        val v = HomeChoice.view(child(c, id)) as HomeChoiceView.Pick
        assertEquals(Enforce.LAUNCHER, v.now); assertEquals(Enforce.LOCK_ONLY, v.waiting); assertEquals(Enforce.LOCK_ONLY, v.shown)
        assertFalse(HomeChoice.lockOnly(child(c, id))) // health follows the kid, never a waiting edit
        kid.reachable = true
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(Enforce.LOCK_ONLY, kid.rules!!.current().enforce)
        assertNull(child(c, id).v2.pending)
    }

    @Test fun switched_on_the_kid_phone_the_parent_shows_it(): Unit = runBlocking {
        val (c, id) = paired()
        mineLast(c, id)
        kidSwitches(Enforce.LOCK_ONLY)
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(HomeChoiceView.Pick(Enforce.LOCK_ONLY, null), HomeChoice.view(child(c, id)))
        assertEquals(PARENT_ME, child(c, id).v2.known!!.rules.setBy) // "set by you" stays, as on the child's phone
        assertTrue(HomeChoice.lockOnly(child(c, id)))
    }

    @Test fun a_waiting_edit_based_on_the_old_baseRev_ends_in_the_existing_conflict_flow_once(): Unit = runBlocking {
        val (c, id) = paired()
        mineLast(c, id) // the kid's rules say "set by me": the kid's write keeps that stamp
        kid.reachable = false
        // an "apps and time" edit waits (every other app locked), made while the phone was off
        val mine = child(c, id).v2.editBase()!!.let { it.copy(base = it.base.copy(others = com.fire17.parentcontrol.core.Access.LOCKED)) }
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, mine))
        kid.reachable = true
        kidSwitches(Enforce.LOCK_ONLY) // the parent with the PIN on the child's phone, meanwhile (setBy kept = me)
        val sets = kid.requests.count { it == "set_rules" }
        assertEquals(NetResult.CONFLICT, c.refresh(id))
        val v = child(c, id).v2
        assertEquals(RulesNotice.CONFLICT, v.notice); assertNull(v.pending); assertEquals(mine, v.discarded) // not lost
        assertEquals(sets, kid.requests.count { it == "set_rules" }) // nothing sent over the kid's write
        assertEquals(NetResult.OK, c.refresh(id)) // no loop: the next refresh is quiet
        assertEquals(RulesNotice.CONFLICT, child(c, id).v2.notice)
        assertEquals(sets, kid.requests.count { it == "set_rules" })
        assertEquals(Enforce.LOCK_ONLY, kid.rules!!.current().enforce) // the kid's switch was NOT overwritten
    }

    @Test fun after_a_kid_local_write_the_status_line_who_and_time_are_unchanged(): Unit = runBlocking {
        val (c, id) = paired()
        mineLast(c, id)
        assertEquals(NetResult.OK, c.refresh(id))
        val before = child(c, id).known!!.policy
        val who = com.fire17.parentcontrol.parent.logic.SetByMapper.of(before, c.vault.value.myNodeId)
        assertEquals(com.fire17.parentcontrol.parent.logic.SetBy.ME, who)
        kidSwitches(Enforce.LOCK_ONLY)
        assertEquals(NetResult.OK, c.refresh(id))
        val after = child(c, id).known!!.policy
        assertTrue(after.rev > before.rev) // the kid did write…
        assertEquals(who, com.fire17.parentcontrol.parent.logic.SetByMapper.of(after, c.vault.value.myNodeId)) // …"set by you"
        assertEquals(before.ts, after.ts) // …at the same time
    }

    @Test fun my_own_earlier_save_with_a_lost_reply_still_sends_on_top_when_enforce_is_the_same() {
        // RulesReconcile.plan case (b): the kid's rules were last written by me (rev == baseRev, setBy me),
        // newer than my waiting edit's baseRev, same home-screen choice → Send (unchanged behaviour).
        val base = com.fire17.parentcontrol.core.Base(com.fire17.parentcontrol.core.Access.LOCKED, com.fire17.parentcontrol.core.Calls.ANYONE)
        val kidNow = com.fire17.parentcontrol.core.Rules(rev = 7, baseRev = 7, setBy = PARENT_ME, ts = T0, base = base)
        val mine = PassiveRules(base = base, msg = "עוד שינוי שלי")
        val plan = com.fire17.parentcontrol.parent.logic.RulesReconcile.plan(com.fire17.parentcontrol.parent.logic.PendingRules(mine, 5, T0), kidNow, PARENT_ME)
        assertEquals(com.fire17.parentcontrol.parent.logic.RulesReconcile.Plan.Send(7), plan)
        // case (c): same stamps, but the kid's home choice differs from my stale draft → Conflict (draft kept by the caller)
        val switched = kidNow.copy(enforce = Enforce.LOCK_ONLY)
        assertTrue(com.fire17.parentcontrol.parent.logic.RulesReconcile.plan(com.fire17.parentcontrol.parent.logic.PendingRules(mine, 5, T0), switched, PARENT_ME)
            is com.fire17.parentcontrol.parent.logic.RulesReconcile.Plan.Conflict)
        // case (a): content equal → AlreadyApplied
        assertEquals(com.fire17.parentcontrol.parent.logic.RulesReconcile.Plan.AlreadyApplied,
            com.fire17.parentcontrol.parent.logic.RulesReconcile.plan(com.fire17.parentcontrol.parent.logic.PendingRules(PassiveRules.of(switched), 5, T0), switched, PARENT_ME))
    }

    @Test fun the_same_choice_made_on_both_phones_is_simply_done(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.applyRules(id, HomeChoice.draft(child(c, id), Enforce.LOCK_ONLY)!!))
        kid.reachable = true
        kidSwitches(Enforce.LOCK_ONLY)
        assertEquals(NetResult.OK, c.refresh(id))
        val v = child(c, id).v2
        assertNull(v.pending); assertNull(v.notice)
        assertEquals(Enforce.LOCK_ONLY, kid.rules!!.current().enforce)
    }

    @Test fun kid_0_8_0_and_older_get_update_the_app_not_the_choice(): Unit = runBlocking {
        kid.version = "0.8.0"
        val (c, id) = paired()
        assertEquals(HomeChoiceView.NeedsKidUpdate, HomeChoice.view(child(c, id)))
        // a v1-only kid: nothing at all (the child page already says "update")
        val old = transport.add(FakeKid(KID2_ID, v2 = false))
        val id2 = (c.pair(old.pairingText()) as PairResult.Paired).childId
        c.refresh(id2)
        assertEquals(HomeChoiceView.Hidden, HomeChoice.view(child(c, id2)))
        assertFalse(HomeChoice.lockOnly(child(c, id2)))
    }

    @Test fun version_gate() {
        for (v in listOf("0.8.1", "0.8.1-owner", "0.8.2", "0.9.0", "1.0", "1", "0.10.0", "0.8.1+3")) assertTrue(v, HomeChoice.kidActs(v))
        for (v in listOf("0.8.0", "0.8.0-owner", "0.8", "0.7.9", "0.1.0", "", "0", "x", "0.8.x", "-1")) assertFalse(v, HomeChoice.kidActs(v))
    }

    @Test fun lock_only_on_purpose_is_not_a_home_screen_problem(): Unit = runBlocking {
        val noHome = Health(defaultHome = false, usageAccess = true, overlay = true, notifications = true, batteryExempt = true, callRedirection = true)
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) {
            // as before when not lock-only
            assertEquals(Impact.CRITICAL, HealthMapper.lines(noHome, m, 1).single().impact)
            assertEquals(listOf(ModeWarning.NOT_HOME), ModeWarnings.of(noHome, m, 1))
            // lock-only: information only, and no warning on the mode cards
            val l = HealthMapper.lines(noHome, m, 1, lockOnly = true).single()
            assertEquals(HealthIssue.NOT_DEFAULT_HOME, l.issue); assertEquals(Impact.INFO, l.impact)
            assertEquals(Overall.OK, HealthMapper.overall(listOf(l)))
            assertEquals(emptyList<ModeWarning>(), ModeWarnings.of(noHome, m, 1, lockOnly = true))
        }
        // everything else in the health section stays: missing usage access is still a problem on a lock-only phone
        val noUsage = noHome.copy(usageAccess = false)
        val lines = HealthMapper.lines(noUsage, Mode.PARTIAL, 1, lockOnly = true)
        assertEquals(Impact.WEAKER, lines.single { it.issue == HealthIssue.NO_USAGE_ACCESS }.impact)
        assertEquals(Overall.DEGRADED, HealthMapper.overall(lines))
        assertEquals(listOf(ModeWarning.HIDE_ONLY), ModeWarnings.of(noUsage, Mode.PARTIAL, 1, lockOnly = true))

        // from the controller: the kid's rules say LOCK_ONLY → lockOnly(child)
        val (c, id) = paired()
        assertFalse(HomeChoice.lockOnly(child(c, id)))
        kidSwitches(Enforce.LOCK_ONLY)
        c.refresh(id)
        assertTrue(HomeChoice.lockOnly(child(c, id)))
    }
}
