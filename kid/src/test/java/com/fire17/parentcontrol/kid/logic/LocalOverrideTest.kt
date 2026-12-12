package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalOverrideTest {
    private fun t(ms: Long, boot: Int = 7) = MonoTime(ms, boot)

    @Test fun activeUntilExpiryOrNewerParentPolicy() {
        val o = LocalOverride.start(Mode.FULL, 60, t(1_000), currentRev = 5)
        assertTrue(o.isActive(t(1_000), 5))
        assertTrue(o.isActive(t(1_000 + 59 * 60_000L), 5))
        assertFalse(o.isActive(t(1_000 + 60 * 60_000L), 5))
        assertFalse(o.isActive(t(2_000), 6)) // parent applied a newer policy
    }

    @Test fun rebootEndsTheOverride() {
        val o = LocalOverride.start(Mode.FULL, 60, t(500_000), 5)
        assertFalse(o.isActive(t(600_000, boot = 8), 5)) // boot marker changed
        assertFalse(o.isActive(t(10_000), 5)) // same (unknown) marker, but monotonic clock went below start
        val u = LocalOverride.start(Mode.FULL, 60, t(500_000, MonoTime.UNKNOWN_BOOT), 5)
        assertFalse(u.isActive(t(10_000, MonoTime.UNKNOWN_BOOT), 5))
    }

    @Test fun effectivePolicyKeepsStoredRevAndOnlyChangesMode() {
        val stored = policy(Mode.LIMITED, rev = 5)
        val o = LocalOverride.start(Mode.FULL, 15, t(0), 5)
        val e = EffectivePolicy.of(stored, o, t(1))
        assertEquals(Mode.FULL, e.mode)
        assertEquals(5, e.rev)
        assertEquals(stored.contacts, e.contacts)
        assertEquals(stored, EffectivePolicy.of(stored, null, t(1)))
        assertEquals(stored, EffectivePolicy.of(stored, o, t(16 * 60_000L)))
    }

    @Test fun durationIsCappedAndTamperedDurationIsInactive() {
        val o = LocalOverride.start(Mode.FULL, 10_000, t(0), 0)
        assertEquals(180L * 60_000L, o.durationMs)
        assertFalse(LocalOverride(Mode.FULL, 0, Long.MAX_VALUE, 0, 7).isActive(t(1), 0))
        assertFalse(LocalOverride(Mode.FULL, 0, 0, 0, 7).isActive(t(0), 0))
    }

    @Test fun encodeDecodeRoundTripAndRejectsJunk() {
        val o = LocalOverride(Mode.PARTIAL, 123, 456, 4, 9)
        assertEquals(o, LocalOverride.decode(o.encode()))
        for (s in listOf(null, "", "x", "FULL|1|2|3", "full|1|2|3|4", "FULL|-1|2|3|4", "FULL|a|2|3|4", "FULL|1|2|3|4|5"))
            assertNull(s, LocalOverride.decode(s))
    }

    @Test fun pinLimiterFreeTriesThenDoublingLockCapped() {
        val l = PinLimiter(freeTries = 3, baseLockMs = 1_000, maxLockMs = 5_000)
        var s = PinLimiter.State.clear(7)
        repeat(2) { s = l.onFailure(s, t(0)); assertTrue(l.canTry(s, t(0))) }
        s = l.onFailure(s, t(0))
        assertFalse(l.canTry(s, t(0)))
        assertEquals(1_000, l.waitMs(s, t(0)))
        assertTrue(l.canTry(s, t(1_000)))
        s = l.onFailure(s, t(1_000))
        assertEquals(2_000, l.waitMs(s, t(1_000)))
        s = l.onFailure(s, t(3_000)); s = l.onFailure(s, t(10_000)); s = l.onFailure(s, t(20_000))
        assertEquals(5_000, l.waitMs(s, t(20_000)))
        assertEquals(PinLimiter.State.clear(7), l.onSuccess(t(0)))
    }

    @Test fun pinLockRestartsAtFullLengthAfterReboot() {
        val l = PinLimiter(freeTries = 1, baseLockMs = 4_000, maxLockMs = 60_000)
        val s = l.onFailure(PinLimiter.State.clear(7), t(1_000_000))
        assertEquals(4_000, l.waitMs(s, t(1_003_000)) + 3_000)
        // reboot: boot marker changes and the monotonic clock restarts near 0
        val r = l.rebase(s, t(5_000, boot = 8))
        assertEquals(4_000, l.waitMs(r, t(5_000, boot = 8)))
        assertTrue(l.canTry(r, t(9_000, boot = 8)))
        // same-boot rebase is a no-op
        assertEquals(s, l.rebase(s, t(1_001_000)))
    }

    @Test fun pinStateDecode() {
        val now = t(100)
        val s = PinLimiter.State(7, 99, 30_000, 7)
        assertEquals(s, PinLimiter.State.decode(s.encode(), now))
        assertEquals(PinLimiter.State.clear(7), PinLimiter.State.decode(null, now))
        val junk = PinLimiter.State.decode("junk", now)
        assertTrue(junk.lockLenMs > 0) // unreadable → locked (fail closed)
    }
}
