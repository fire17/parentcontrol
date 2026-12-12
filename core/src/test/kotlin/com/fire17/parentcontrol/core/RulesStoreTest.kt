package com.fire17.parentcontrol.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesStoreTest {
    private val polStorage = MemStorage()
    private val policies = PolicyStore(polStorage)
    private val storage = MemRulesStorage()
    private val store = RulesStore(storage, policies)
    private val t = V2.T

    private fun set(baseRev: Long = store.current().baseRev, p: PassiveRules = V2.passive(), at: Long = t) =
        store.setRules(baseRev, p, PARENT_A, at, V2.always)

    private fun act(op: ActOp, at: Long = t, waiting: Set<String> = emptySet(), by: String = PARENT_A) =
        store.act(op, by, at, V2.always, waiting)

    @Test fun firstRunMigratesTheStoredV1PolicyWithTheSameRevAndWritesNothing() {
        val v1 = policy(Mode.PARTIAL, rev = 5, allow = listOf("com.whatsapp", "com.a"), contacts = listOf(Fam.dad))
        policies.propose(v1, PARENT_A, 77)
        val r = store.current()
        assertEquals(5, r.rev); assertEquals(5, r.baseRev); assertEquals(Access.LOCKED, r.base.others)
        assertEquals(LoadSource.NONE, store.source())
        assertEquals(policies.current(), store.v1View()) // byte-for-byte what the old parent set (unsorted allowlist kept)
        assertFalse(store.v2Set())
        assertEquals(0, storage.writes)
    }

    @Test fun nothingStoredAnywhereIsUnpairedFull() {
        assertEquals(Policy.UNPAIRED, store.v1View())
        assertEquals(RulesMigration.migrate(Policy.UNPAIRED), store.current())
    }

    @Test fun setRulesIsCompareAndSwapOnBaseRevAndKeepsOnceAndResets() {
        val first = set(baseRev = 0)
        assertTrue(first.applied); assertEquals(1, first.rules.rev); assertEquals(1, first.rules.baseRev)
        assertEquals(PARENT_A, first.rules.setBy); assertEquals(t, first.rules.ts)
        assertEquals(ActStatus.APPLIED, act(ActOp.AddOnce("op1", V2.once("dinner", forMin = 30))).status)
        assertEquals(ActStatus.APPLIED, act(ActOp.ResetTimer("op2", Fam.YT)).status)
        assertEquals(3, store.current().rev); assertEquals(1, store.current().baseRev) // act never moves baseRev
        // the other parent saw baseRev 1: its schedule edit applies and keeps the one-time change + reset
        val second = store.setRules(1, V2.passive(weekly = emptyList(), msg = "שלום"), PARENT_B, t + 1, V2.always)
        assertTrue(second.applied)
        assertEquals(4, second.rules.rev); assertEquals(4, second.rules.baseRev); assertEquals(PARENT_B, second.rules.setBy)
        assertEquals(listOf("dinner"), second.rules.once.map { it.id }); assertEquals(Fam.YT, second.rules.resets.single().pkg)
        assertEquals(emptyList<Weekly>(), second.rules.weekly)
        // a stale baseRev changes nothing and answers with the rules in force
        val writes = storage.writes
        val stale = set(baseRev = 1)
        assertFalse(stale.applied); assertEquals(second.rules, stale.rules); assertEquals(writes, storage.writes)
    }

    @Test fun setRulesPrunesEndedOnceWindows() {
        set(baseRev = 0)
        act(ActOp.AddOnce("op1", V2.once("dinner", forMin = 30)))
        val later = set(at = t + 31 * 60_000L)
        assertEquals(emptyList<Once>(), later.rules.once)
    }

    @Test fun invalidRulesAreRejectedBeforeAnythingIsStored() {
        val own = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(Fam.OWN, Access.LOCKED)))
        assertThrows(WireFormatException::class.java) { set(baseRev = 0, p = V2.passive(base = own)) }
        val onceOwn = V2.once("x", forMin = 5, change = Change(apps = listOf(AppAccess(Fam.DIALER, Access.LOCKED))))
        assertThrows(WireFormatException::class.java) { act(ActOp.AddOnce("op1", onceOwn)) }
        assertThrows(WireFormatException::class.java) { act(ActOp.ResetTimer("op2", Fam.WA)) } // WA has no timer
        assertEquals(0, storage.writes)
        assertEquals(0, store.current().rev)
        // and the op ids of rejected ops are not remembered
        set(baseRev = 0)
        assertEquals(ActStatus.APPLIED, act(ActOp.ResetTimer("op2", Fam.YT)).status)
    }

    @Test fun writeFailureKeepsTheOldRules() {
        storage.throwOnWrite += PolicyStorage.Slot.PRIMARY
        val r = set(baseRev = 0)
        assertFalse(r.applied); assertEquals(0, r.rules.rev)
        val a = act(ActOp.AddOnce("op1", V2.once("d", forMin = 5)))
        assertNull(a.status); assertEquals(0, a.rules.rev)
        storage.throwOnWrite.clear()
        assertEquals(ActStatus.APPLIED, act(ActOp.AddOnce("op1", V2.once("d", forMin = 5))).status) // retry works: not remembered
    }

    @Test fun failureRuleMirrorsPolicyStore() {
        set(baseRev = 0)
        val good = store.current()
        storage.slots[PolicyStorage.Slot.PRIMARY] = "{garbage"
        val s2 = RulesStore(storage, policies)
        assertEquals(good, s2.current()); assertEquals(LoadSource.LAST_GOOD, s2.source())
        assertEquals(storage.slots[PolicyStorage.Slot.LAST_GOOD], storage.slots[PolicyStorage.Slot.PRIMARY]) // repaired
        // both unreadable on a cold start → the stored v1 policy, flagged
        storage.throwOnRead += setOf(PolicyStorage.Slot.PRIMARY, PolicyStorage.Slot.LAST_GOOD)
        val s3 = RulesStore(storage, policies)
        assertEquals(LoadSource.CORRUPT_NO_GOOD, s3.source())
        assertEquals(RulesMigration.migrate(policies.current()), s3.current())
        // in memory = last known good: a failed reload keeps it
        assertEquals(good, s2.load())
    }

    @Test fun revIsSharedWithV1AndTheV1FallbackIsMirrored() {
        policies.propose(policy(Mode.PARTIAL, rev = 9, allow = listOf(Fam.WA)), PARENT_A, 1)
        val r = set(baseRev = 9)
        assertTrue(r.applied); assertEquals(10, r.rules.rev)
        assertEquals(RulesMigration.project(r.rules), store.v1View())
        assertEquals(10, policies.current().rev) // the v1 fallback never has a lower rev
        assertEquals(store.v1View(), policies.current())
        assertTrue(store.v2Set())
        assertEquals(V1Result.Status.REFUSED_V2, store.proposeV1(policy(Mode.FULL, rev = 11), PARENT_B, 2, V2.always).status)
    }

    @Test fun v1SetPolicyWorksAsBeforeUntilTheFirstSetRules() {
        val p = policy(Mode.LIMITED, rev = 1, allow = listOf("com.b", "com.a"), contacts = listOf(Fam.mom))
        val r = store.proposeV1(p, PARENT_A, 500, V2.always)
        assertEquals(V1Result.Status.APPLIED, r.status)
        assertEquals(p.copy(setBy = PARENT_A, ts = 500), r.policy) // LIMITED allowlist kept, order kept
        assertEquals(V1Result.Status.STALE, store.proposeV1(p, PARENT_A, 600, V2.always).status)
        assertEquals(Calls.PARENTS, store.current().base.calls)
        assertEquals(1, store.current().rev); assertEquals(1, store.current().baseRev)
        // survives a restart
        assertEquals(r.policy, RulesStore(storage, policies).v1View())
    }

    @Test fun actIsIdempotentByOpIdAndRemembersTheLast256() {
        set(baseRev = 0)
        val a = act(ActOp.ResetTimer("op0", Fam.YT))
        assertEquals(ActStatus.APPLIED, a.status)
        val dup = act(ActOp.ResetTimer("op0", Fam.YT), at = t + 5)
        assertEquals(ActStatus.DUP, dup.status); assertEquals(a.rules, dup.rules)
        // dedupe survives a restart
        assertEquals(ActStatus.DUP, RulesStore(storage, policies).act(ActOp.ResetTimer("op0", Fam.YT), PARENT_A, t, V2.always, emptySet()).status)
        repeat(RulesStore.OP_MEMORY) { act(ActOp.ResetTimer("op${it + 1}", Fam.YT)) }
        assertEquals(ActStatus.APPLIED, act(ActOp.ResetTimer("op0", Fam.YT)).status) // the 257th-oldest is forgotten
        assertEquals(ActStatus.DUP, act(ActOp.ResetTimer("op2", Fam.YT)).status)
    }

    @Test fun addOnceArrivesStampedAndClamped() {
        set(baseRev = 0)
        val r = act(ActOp.AddOnce("op1", V2.once("tiktok", forMin = 30, createdAt = t + 3_600_000)), by = PARENT_B)
        val o = r.rules.once.single()
        assertEquals(t, o.from); assertEquals(t + 30 * 60_000L, o.until); assertNull(o.forMin)
        assertEquals(t, o.createdAt) // a parent clock in the future cannot win forever
        assertEquals(PARENT_B, o.setBy); assertEquals(PARENT_B, r.rules.setBy)
        // the same once id again (another op id) = DUP, not a second window
        assertEquals(ActStatus.DUP, act(ActOp.AddOnce("op2", V2.once("tiktok", forMin = 30))).status)
    }

    @Test fun anAlreadyEndedOnceIsExpiredAndStoresNothing() {
        set(baseRev = 0)
        val w = storage.writes
        val r = act(ActOp.AddOnce("op1", V2.once("late", from = t - 3_600_000, until = t - 60_000)))
        assertEquals(ActStatus.EXPIRED, r.status); assertEquals(w, storage.writes)
    }

    @Test fun endOnce() {
        set(baseRev = 0)
        assertEquals(ActStatus.GONE, act(ActOp.EndOnce("op1", "nope")).status)
        act(ActOp.AddOnce("op2", V2.once("talk"))) // no end: until a parent removes it
        val r = act(ActOp.EndOnce("op3", "talk"))
        assertEquals(ActStatus.APPLIED, r.status); assertEquals(emptyList<Once>(), r.rules.once)
    }

    @Test fun answerAddsTheOnceInTheSameWriteAndASecondAnswerIsGone() {
        set(baseRev = 0)
        val waiting = setOf(V2.REQ1)
        assertEquals(ActStatus.GONE, act(ActOp.Answer("op1", V2.REQ2, true), waiting = waiting).status)
        val yes = ActOp.Answer("op2", V2.REQ1, true, V2.once("dadok", forMin = 30, change = Change(apps = listOf(AppAccess(Fam.TIKTOK, Access.OPEN)))))
        val w = storage.writes
        val r = act(yes, waiting = waiting)
        assertEquals(ActStatus.APPLIED, r.status); assertEquals(V2.REQ1, r.answered); assertTrue(r.yes)
        assertEquals(w + 2, storage.writes) // one durable write (PRIMARY + its LAST_GOOD copy)
        assertEquals(listOf("dadok"), store.current().once.map { it.id })
        assertTrue(V2.REQ1 in store.answered())
        // mom answers the same request: GONE even while the kid has not dropped it from its outbox yet
        assertEquals(ActStatus.GONE, act(ActOp.Answer("op3", V2.REQ1, false), waiting = waiting, by = PARENT_B).status)
    }

    @Test fun rulesTooBigForAFrameAreRefused() {
        set(baseRev = 0)
        val big = Change(apps = List(RulesLimits.MAX_CHANGE_APPS) { AppAccess("com." + "p".repeat(200) + it, Access.LOCKED) })
        val weekly = List(RulesLimits.MAX_WEEKLY) { Weekly("w$it", "w", setOf(1), 0, 60, big) }
        assertThrows(WireFormatException::class.java) { set(p = V2.passive(weekly = weekly)) }
        assertEquals(1, store.current().rev)
    }
}
