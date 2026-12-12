package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.core.Enforce.LAUNCHER
import com.fire17.parentcontrol.core.Enforce.LOCK_ONLY
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.RulesStore
import com.fire17.parentcontrol.kid.logic.HomeEnforce.Act
import com.fire17.parentcontrol.kid.logic.HomeEnforce.Local
import com.fire17.parentcontrol.kid.logic.HomeEnforce.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** `rules.enforce` <-> our home alias (HomeEnforce.kt): the war-game table first, then the syncer over a REAL RulesStore. */
class HomeEnforceTest {

    // ------------------------------------------------------------ the decision table (pure)

    private fun p(rules: Enforce?, v2: Boolean, phone: Enforce, acted: Enforce?, released: Boolean = false) =
        HomeEnforce.plan(rules, v2, phone, acted, released)

    @Test fun `released - release wins, nothing at all, nothing remembered`() {
        for (r in listOf(null, LAUNCHER, LOCK_ONLY)) for (v2 in listOf(true, false)) for (ph in Enforce.entries) for (a in listOf(null, LAUNCHER, LOCK_ONLY))
            assertEquals(Plan(Act.NOTHING), p(r, v2, ph, a, released = true))
    }

    @Test fun `rules unreadable - nothing`() {
        for (ph in Enforce.entries) for (a in listOf(null, LAUNCHER, LOCK_ONLY)) assertEquals(Plan(Act.NOTHING), p(null, true, ph, a))
    }

    @Test fun `v1-only rules - never written, phone never touched, only their value remembered`() {
        for (ph in Enforce.entries) for (a in listOf(null, LAUNCHER, LOCK_ONLY))
            assertEquals(Plan(Act.NOTHING, LAUNCHER), p(LAUNCHER, false, ph, a))
    }

    @Test fun `first sight, they agree - remember, touch nothing`() {
        assertEquals(Plan(Act.NOTHING, LAUNCHER), p(LAUNCHER, true, LAUNCHER, null))
        assertEquals(Plan(Act.NOTHING, LOCK_ONLY), p(LOCK_ONLY, true, LOCK_ONLY, null))
    }

    @Test fun `first sight, they disagree - the phone wins, the RULES are corrected`() {
        // The common case after this update: a lock-only phone whose v2 rules say LAUNCHER (the field was never written).
        assertEquals(Plan(Act.WRITE_RULES, LOCK_ONLY), p(LAUNCHER, true, LOCK_ONLY, null))
        assertEquals(Plan(Act.WRITE_RULES, LAUNCHER), p(LOCK_ONLY, true, LAUNCHER, null))
    }

    @Test fun `a parent changed it - followed once`() {
        assertEquals(Plan(Act.HOME_OFF, LOCK_ONLY), p(LOCK_ONLY, true, LAUNCHER, LAUNCHER))
        assertEquals(Plan(Act.OFFER_HOME, LAUNCHER), p(LAUNCHER, true, LOCK_ONLY, LOCK_ONLY))
        // already there (e.g. the switch on the phone and the parent agreed): just remember
        assertEquals(Plan(Act.NOTHING, LOCK_ONLY), p(LOCK_ONLY, true, LOCK_ONLY, LAUNCHER))
        assertEquals(Plan(Act.NOTHING, LAUNCHER), p(LAUNCHER, true, LAUNCHER, LOCK_ONLY))
    }

    @Test fun `the first set_rules after v1 rules - LAUNCHER is no change, LOCK_ONLY is followed`() {
        // v1 rules remembered LAUNCHER; a parent's unrelated edit carries LAUNCHER: a lock-only phone stays lock-only and corrects the rules
        assertEquals(Plan(Act.WRITE_RULES, LOCK_ONLY), p(LAUNCHER, true, LOCK_ONLY, LAUNCHER))
        // a parent deliberately chose lock-only
        assertEquals(Plan(Act.HOME_OFF, LOCK_ONLY), p(LOCK_ONLY, true, LAUNCHER, LAUNCHER))
    }

    @Test fun `nothing changed in the rules but the phone moved (restoreAll) - the phone goes into the rules`() {
        assertEquals(Plan(Act.WRITE_RULES, LAUNCHER), p(LOCK_ONLY, true, LAUNCHER, LOCK_ONLY))
        assertEquals(Plan(Act.WRITE_RULES, LOCK_ONLY), p(LAUNCHER, true, LOCK_ONLY, LAUNCHER))
    }

    @Test fun `steady state - nothing`() {
        assertEquals(Plan(Act.NOTHING), p(LAUNCHER, true, LAUNCHER, LAUNCHER))
        assertEquals(Plan(Act.NOTHING), p(LOCK_ONLY, true, LOCK_ONLY, LOCK_ONLY))
    }

    @Test fun `the local switch`() {
        for (r in listOf(null, LAUNCHER, LOCK_ONLY)) for (t in Enforce.entries) for (v2 in listOf(true, false))
            assertEquals(Local.REFUSE, HomeEnforce.local(v2, released = true, rules = r, target = t))
        assertEquals(Local.SWITCH_ONLY, HomeEnforce.local(v2 = false, released = false, rules = LAUNCHER, target = LOCK_ONLY))
        assertEquals(Local.WRITE_THEN_SWITCH, HomeEnforce.local(v2 = true, released = false, rules = LAUNCHER, target = LOCK_ONLY))
        assertEquals(Local.WRITE_THEN_SWITCH, HomeEnforce.local(v2 = true, released = false, rules = LOCK_ONLY, target = LAUNCHER))
        assertEquals(Local.SWITCH_ONLY, HomeEnforce.local(v2 = true, released = false, rules = LOCK_ONLY, target = LOCK_ONLY))
    }

    @Test fun `remembered value codec - anything unreadable is first sight again`() {
        for (e in Enforce.entries) assertEquals(e, HomeEnforce.decode(HomeEnforce.encode(e)))
        assertNull(HomeEnforce.decode(null)); assertNull(HomeEnforce.decode("")); assertNull(HomeEnforce.decode("launcher"))
    }


    // ------------------------------------------------------------ the syncer over a real RulesStore

    private class Phone(var home: Enforce = LAUNCHER) : HomePort {
        var acted: Enforce? = null
        var released = false
        var homeFails = false
        var switches = 0
        val localWrites = mutableListOf<Pair<Long, Long>>()
        override fun phone() = home
        override fun setHome(e: Enforce): Boolean { if (homeFails) return false; switches++; home = e; return true }
        override fun acted() = acted
        override fun setActed(e: Enforce): Boolean { acted = e; return true }
        override fun released() = released
        override fun afterLocalWrite(fromRev: Long, toRev: Long) { localWrites += fromRev to toRev }
    }

    /** Rules slots in memory; [failWrite] = the disk refuses (RulesStore then applies nothing). */
    private class Slots : com.fire17.parentcontrol.core.RulesStorage {
        val slots = mutableMapOf<com.fire17.parentcontrol.core.PolicyStorage.Slot, String>()
        var failWrite = false
        override fun read(slot: com.fire17.parentcontrol.core.PolicyStorage.Slot): String? = slots[slot]
        override fun write(slot: com.fire17.parentcontrol.core.PolicyStorage.Slot, text: String) {
            if (failWrite) throw java.io.IOException("disk full")
            slots[slot] = text
        }
    }

    private val slots = Slots()
    private val store = RulesStore(slots, PolicyStore(MemSlots()))
    private val day = PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE))

    /** A parent's set_rules (setBy = PARENT_A), on top of what is stored. */
    private fun parentSets(e: Enforce, base: Long = store.current().baseRev) =
        store.setRules(base, PassiveRules.of(store.current()).copy(enforce = e, base = day.base), PARENT_A, 1_800_000_000_000L, emptySet())

    /** Runs the reconciler until it settles; fails on a loop. */
    private fun settle(s: HomeSyncer): List<Act> {
        val acts = mutableListOf<Act>()
        repeat(6) { val a = s.reconcile(); if (a == Act.NOTHING) return acts; acts += a }
        throw AssertionError("did not settle: $acts")
    }

    @Test fun `defaults - a launcher phone stays on our launcher, a lock-only phone stays lock-only`() {
        // fresh install of this version, v1-only rules (migrated): nothing written, nothing switched
        for (home in Enforce.entries) {
            val st = RulesStore(Slots(), PolicyStore(MemSlots()))
            val ph = Phone(home)
            assertEquals(emptyList<Act>(), settle(HomeSyncer(st, ph)))
            assertEquals(home, ph.home); assertEquals(0, ph.switches); assertFalse(st.v2Set())
        }
        // v2 rules that never carried the field (LAUNCHER): a launcher phone stays, a lock-only phone stays and the rules follow it
        for (home in Enforce.entries) {
            val st = RulesStore(Slots(), PolicyStore(MemSlots()))
            st.setRules(st.current().baseRev, day, PARENT_A, 1L, emptySet())
            val ph = Phone(home)
            settle(HomeSyncer(st, ph))
            assertEquals(home, ph.home); assertEquals(0, ph.switches)
            assertEquals(home, st.current().enforce)
            assertEquals(home, ph.acted)
        }
    }

    @Test fun `first sight with disagreeing v2 rules - one local write, setBy and ts kept, baseRev bumped, no switch`() {
        parentSets(LAUNCHER)
        val before = store.current()
        val ph = Phone(LOCK_ONLY)
        assertEquals(listOf(Act.WRITE_RULES), settle(HomeSyncer(store, ph)))
        val after = store.current()
        assertEquals(LOCK_ONLY, after.enforce)
        assertEquals(PARENT_A, after.setBy); assertEquals(before.ts, after.ts)
        assertEquals(before.rev + 1, after.rev); assertEquals(after.rev, after.baseRev)
        assertEquals(PassiveRules.of(before).copy(enforce = LOCK_ONLY), PassiveRules.of(after)) // nothing else changed
        assertEquals(0, ph.switches); assertEquals(LOCK_ONLY, ph.acted)
        assertEquals(listOf(before.rev to after.rev), ph.localWrites)
    }

    @Test fun `a parent chooses lock-only, then ours again - each followed once, never loops`() {
        parentSets(LAUNCHER)
        val ph = Phone(LAUNCHER)
        val s = HomeSyncer(store, ph)
        settle(s)
        parentSets(LOCK_ONLY)
        assertEquals(listOf(Act.HOME_OFF), settle(s))
        assertEquals(LOCK_ONLY, ph.home); assertEquals(1, ph.switches)
        assertEquals(PARENT_A, store.current().setBy) // the parent's write is kept, no echo write
        parentSets(LAUNCHER)
        assertEquals(listOf(Act.OFFER_HOME), settle(s))
        assertEquals(LAUNCHER, ph.home); assertEquals(2, ph.switches)
        // an unrelated parent edit later (enforce unchanged) does nothing to the phone
        parentSets(LAUNCHER)
        assertEquals(emptyList<Act>(), settle(s)); assertEquals(2, ph.switches)
    }

    @Test fun `the switch fails - nothing remembered, tried again on the next change, no busy loop`() {
        parentSets(LAUNCHER)
        val ph = Phone(LAUNCHER)
        val s = HomeSyncer(store, ph)
        settle(s)
        parentSets(LOCK_ONLY)
        ph.homeFails = true
        assertEquals(Act.HOME_OFF, s.reconcile())
        assertEquals(LAUNCHER, ph.acted) // not remembered: the next run tries again
        ph.homeFails = false
        assertEquals(listOf(Act.HOME_OFF), settle(s))
        assertEquals(LOCK_ONLY, ph.home)
    }

    @Test fun `released - the parent's choice waits, then is followed after restore`() {
        parentSets(LAUNCHER)
        val ph = Phone(LAUNCHER)
        val s = HomeSyncer(store, ph)
        settle(s)
        ph.released = true; ph.home = LOCK_ONLY // releaseAll took the alias off
        parentSets(LOCK_ONLY)
        assertEquals(emptyList<Act>(), settle(s)); assertEquals(LAUNCHER, ph.acted)
        ph.released = false; ph.home = LAUNCHER // restoreAll offered it again
        assertEquals(listOf(Act.HOME_OFF), settle(s)) // the parent's newer choice is applied, once
        assertEquals(LOCK_ONLY, ph.home)
    }

    @Test fun `released, no parent change - restoreAll's home goes into the rules`() {
        parentSets(LOCK_ONLY)
        val ph = Phone(LOCK_ONLY)
        val s = HomeSyncer(store, ph)
        settle(s)
        ph.released = true
        assertEquals(emptyList<Act>(), settle(s))
        ph.released = false; ph.home = LAUNCHER // restoreAll offers every role again
        assertEquals(listOf(Act.WRITE_RULES), settle(s))
        assertEquals(LAUNCHER, store.current().enforce); assertEquals(PARENT_A, store.current().setBy)
    }

    @Test fun `local switch with v2 rules - rules first, then the phone, remembered, no echo`() {
        parentSets(LAUNCHER)
        val ph = Phone(LAUNCHER)
        val s = HomeSyncer(store, ph)
        settle(s)
        val rev = store.current().rev
        assertTrue(s.local(LOCK_ONLY))
        assertEquals(LOCK_ONLY, store.current().enforce); assertEquals(rev + 1, store.current().rev); assertEquals(PARENT_A, store.current().setBy)
        assertEquals(LOCK_ONLY, ph.home); assertEquals(LOCK_ONLY, ph.acted)
        assertEquals(emptyList<Act>(), settle(s)) // the reconciler sees nothing to do
    }

    @Test fun `the child's set-by line and its time stay exactly as they were - first-sight correction and local switch`() {
        val parents = listOf(PinnedParent(PARENT_A, "אמא", 1))
        parentSets(LAUNCHER)
        val first = store.current()
        val who = SetBy.of(store.v1View(), parents)
        assertEquals(SetBy.Who.Parent("אמא"), who)
        val ph = Phone(LOCK_ONLY)
        val s = HomeSyncer(store, ph)
        assertEquals(listOf(Act.WRITE_RULES), settle(s)) // the automatic first-sight correction
        assertEquals(first.rev + 1, store.current().rev) // it was written…
        assertEquals(who, SetBy.of(store.v1View(), parents)) // …and the line is unchanged
        assertEquals(first.ts, store.current().ts); assertEquals(first.ts, store.v1View().ts)
        assertTrue(s.local(LAUNCHER)) // the parent's PIN-gated switch on this phone
        assertEquals(first.rev + 2, store.current().rev)
        assertEquals(who, SetBy.of(store.v1View(), parents))
        assertEquals(first.ts, store.current().ts); assertEquals(first.ts, store.v1View().ts)
    }

    @Test fun `local switch - the rules write fails, the switch is refused, the two never disagree`() {
        parentSets(LAUNCHER)
        val ph = Phone(LAUNCHER)
        val s = HomeSyncer(store, ph)
        settle(s)
        slots.failWrite = true
        assertFalse(s.local(LOCK_ONLY))
        slots.failWrite = false
        assertEquals(LAUNCHER, ph.home); assertEquals(0, ph.switches)
        assertEquals(LAUNCHER, store.current().enforce)
    }

    @Test fun `local switch with v1-only rules - switches as today, writes nothing, v1 stays v1`() {
        val ph = Phone(LAUNCHER)
        val s = HomeSyncer(store, ph)
        settle(s)
        val before = slots.slots.toMap()
        assertTrue(s.local(LOCK_ONLY))
        assertEquals(LOCK_ONLY, ph.home)
        assertFalse(store.v2Set()); assertEquals(before, slots.slots.toMap())
        assertEquals(emptyList<Act>(), settle(s))
        assertEquals(LOCK_ONLY, ph.home) // the reconciler does not switch it back
    }

    @Test fun `local switch while released - refused`() {
        parentSets(LAUNCHER)
        val ph = Phone(LAUNCHER).also { it.released = true }
        assertFalse(HomeSyncer(store, ph).local(LOCK_ONLY))
        assertEquals(LAUNCHER, ph.home); assertEquals(LAUNCHER, store.current().enforce)
    }

    @Test fun `a parent edit based on the old baseRev is refused by the store after a kid-local write`() {
        parentSets(LAUNCHER)
        val seen = store.current().baseRev // what the parent app was looking at
        val ph = Phone(LAUNCHER)
        val s = HomeSyncer(store, ph)
        settle(s)
        assertTrue(s.local(LOCK_ONLY))
        val late = parentSets(LAUNCHER, base = seen)
        assertFalse(late.applied) // the parent's existing conflict flow takes it from here (parent tests)
        assertEquals(LOCK_ONLY, late.rules.enforce)
        assertEquals(emptyList<Act>(), settle(s)); assertEquals(LOCK_ONLY, ph.home)
    }
}
