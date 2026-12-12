package com.fire17.parentcontrol.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyStoreTest {
    private val s = MemStorage()
    private val store = PolicyStore(s)
    private val now = 1_800_000_000_000L

    @Test fun nothingStoredMeansFull() {
        assertEquals(Policy.UNPAIRED, store.load())
        assertEquals(Mode.FULL, store.current().mode)
        assertEquals(LoadSource.NONE, store.source())
    }

    @Test fun appliesOnlyStrictlyGreaterRev() {
        val r1 = store.propose(policy(Mode.PARTIAL, rev = 1), PARENT_A, now)
        assertTrue(r1.applied); assertEquals(1, store.current().rev)

        val same = store.propose(policy(Mode.LIMITED, rev = 1), PARENT_A, now)
        assertEquals(ApplyResult.Status.STALE, same.status)
        assertEquals(Mode.PARTIAL, same.policy.mode)

        val older = store.propose(policy(Mode.LIMITED, rev = 0), PARENT_A, now)
        assertFalse(older.applied); assertEquals(Mode.PARTIAL, store.current().mode)

        val jump = store.propose(policy(Mode.LIMITED, rev = 7), PARENT_B, now + 1)
        assertTrue(jump.applied); assertEquals(7, store.current().rev)
        assertFalse(store.propose(policy(Mode.FULL, rev = 6), PARENT_A, now).applied)
    }

    @Test fun revZeroNeverAppliesOverUnpaired() {
        assertFalse(store.propose(policy(Mode.LIMITED, rev = 0), PARENT_A, now).applied)
        assertEquals(Mode.FULL, store.current().mode)
    }

    @Test fun kidStampsSetByAndTsIgnoringSender() {
        val forged = Policy(1, Mode.LIMITED, emptyList(), emptyList(), PARENT_B, 42)
        val r = store.propose(forged, PARENT_A, now)
        assertEquals(PARENT_A, r.policy.setBy)
        assertEquals(now, r.policy.ts)
    }

    @Test fun appliedPolicyIsPersistedToBothSlotsAndReloads() {
        store.propose(policy(Mode.LIMITED, rev = 3), PARENT_A, now)
        assertEquals(s.slots[PolicyStorage.Slot.PRIMARY], s.slots[PolicyStorage.Slot.LAST_GOOD])
        val fresh = PolicyStore(s)
        assertEquals(3, fresh.load().rev)
        assertEquals(LoadSource.PRIMARY, fresh.source())
    }

    @Test fun corruptPrimaryFallsBackToLastGoodAndRepairsPrimary() {
        store.propose(policy(Mode.PARTIAL, rev = 4, allow = listOf("com.whatsapp")), PARENT_A, now)
        s.slots[PolicyStorage.Slot.PRIMARY] = "{\"rev\": 5, \"mode\": \"PAR" // torn write
        val fresh = PolicyStore(s)
        assertEquals(4, fresh.load().rev)
        assertEquals(LoadSource.LAST_GOOD, fresh.source())
        assertEquals(s.slots[PolicyStorage.Slot.LAST_GOOD], s.slots[PolicyStorage.Slot.PRIMARY])
    }

    @Test fun unreadablePrimaryFallsBackToLastGood() {
        store.propose(policy(Mode.LIMITED, rev = 2), PARENT_A, now)
        s.throwOnRead += PolicyStorage.Slot.PRIMARY
        val fresh = PolicyStore(s)
        assertEquals(Mode.LIMITED, fresh.load().mode)
        assertEquals(LoadSource.LAST_GOOD, fresh.source())
    }

    @Test fun corruptReloadKeepsInMemoryLastKnownGood() {
        store.propose(policy(Mode.LIMITED, rev = 9), PARENT_A, now)
        s.slots[PolicyStorage.Slot.PRIMARY] = "garbage"
        s.slots[PolicyStorage.Slot.LAST_GOOD] = "{}"
        val p = store.load()
        assertEquals(9, p.rev); assertEquals(Mode.LIMITED, p.mode)
        assertEquals(LoadSource.PRIMARY, store.source())
    }

    @Test fun contractViolationInStorageCountsAsCorrupt() {
        store.propose(policy(Mode.PARTIAL, rev = 2), PARENT_A, now)
        s.slots[PolicyStorage.Slot.PRIMARY] = s.slots[PolicyStorage.Slot.PRIMARY]!!.replace("PARTIAL", "STRICT")
        assertEquals(Mode.PARTIAL, PolicyStore(s).load().mode)
    }

    @Test fun corruptEverywhereOnColdStartIsFullAndFlagged() {
        s.slots[PolicyStorage.Slot.PRIMARY] = "garbage"
        s.throwOnRead += PolicyStorage.Slot.LAST_GOOD
        val p = store.load()
        assertEquals(Mode.FULL, p.mode)
        assertEquals(LoadSource.CORRUPT_NO_GOOD, store.source())
    }

    @Test fun primaryWriteFailureKeepsCurrentPolicy() {
        store.propose(policy(Mode.PARTIAL, rev = 1), PARENT_A, now)
        s.throwOnWrite += PolicyStorage.Slot.PRIMARY
        val r = store.propose(policy(Mode.LIMITED, rev = 2), PARENT_A, now)
        assertEquals(ApplyResult.Status.WRITE_FAILED, r.status)
        assertEquals(Mode.PARTIAL, r.policy.mode)
        assertEquals(Mode.PARTIAL, store.current().mode)
        // rev 2 is still available for a retry once storage works
        s.throwOnWrite.clear()
        assertTrue(store.propose(policy(Mode.LIMITED, rev = 2), PARENT_A, now).applied)
    }

    @Test fun lastGoodWriteFailureStillApplies() {
        s.throwOnWrite += PolicyStorage.Slot.LAST_GOOD
        assertTrue(store.propose(policy(Mode.LIMITED, rev = 1), PARENT_A, now).applied)
        assertEquals(Mode.LIMITED, PolicyStore(s).load().mode)
    }
}
