package com.fire17.parentcontrol.core

import com.fire17.parentcontrol.core.Fam.MON
import com.fire17.parentcontrol.core.Fam.TUE
import com.fire17.parentcontrol.core.Fam.at
import com.fire17.parentcontrol.core.Fam.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** §7 and E4: the clock moved back / forward, reboots. */
class TrustClockTest {
    private val engine = RulesEngine()
    private val t2130 = at(MON, "21:30")

    /** Anchored by the parent at 21:30 when elapsedRealtime was 5 000 000 on boot 3. */
    private val anchored = TrustClock.anchor(ClockState(), Anchor(t2130, 5_000_000, 3, AnchorSource.PARENT), ClockReading(5_000_000, 3, t2130, autoTimeOn = false))

    @Test fun sameBootIgnoresClockMovedBack() {
        val r = ClockReading(5_000_000 + min(1), 3, systemWallMs = at(MON, "20:00"), autoTimeOn = false)
        val now = TrustClock.now(anchored, r)
        assertEquals(t2130 + min(1), now.wallMs)
        assertTrue(now.ok)
        assertEquals("שינה", engine.decide(Fam.rules(), Fam.WA, now, null, null, Fam.device).reason)
    }

    @Test fun sameBootIgnoresClockMovedForward() {
        val r = ClockReading(5_000_000 + min(2), 3, systemWallMs = at(TUE, "06:01"), autoTimeOn = true)
        assertEquals(t2130 + min(2), TrustClock.now(anchored, r).wallMs) // even with auto time on: anchor first
    }

    @Test fun rebootNoAnchorAutoTimeOffIsLowConfidenceAndNeverBelowFloor() {
        // Checkpoint written at 21:30, then reboot (boot 4), 3 minutes since boot, clock set to 20:00.
        val cp = TrustClock.checkpoint(anchored, ClockReading(5_000_000, 3, 0, false))
        val r = ClockReading(min(3), 4, systemWallMs = at(MON, "20:00"), autoTimeOn = false)
        val now = TrustClock.now(cp, r)
        assertFalse(now.ok)
        assertEquals(t2130 + min(3), now.wallMs) // max(floor, checkpoint + time since boot)
        assertTrue(now.wallMs >= cp.floorWallMs)
        assertEquals("שינה", engine.decide(Fam.rules(), Fam.WA, now, null, null, Fam.device).reason)
    }

    @Test fun rebootForwardClockIsNotAcceptedSoNoRefill() {
        val cp = TrustClock.checkpoint(anchored, ClockReading(5_000_000, 3, 0, false))
        val r = ClockReading(min(1), 4, systemWallMs = at(TUE, "06:01"), autoTimeOn = false)
        val now = TrustClock.now(cp, r)
        assertFalse(now.ok)
        assertTrue(now.wallMs < at(TUE, "06:00")) // resetAt 06:00 not crossed
        val used = Usage(at(MON, "06:00"), min(45), min(16 * 60))
        assertEquals(Verdict.TIME_UP, engine.decide(Fam.rules().copy(weekly = emptyList()), Fam.YT, now, used, null, Fam.device).reason)
    }

    @Test fun rebootWithAutoTimeOnUsesSystemClockButNeverBelowFloor() {
        val cp = TrustClock.checkpoint(anchored, ClockReading(5_000_000, 3, 0, false))
        val back = TrustClock.now(cp, ClockReading(min(1), 4, at(MON, "20:00"), autoTimeOn = true))
        assertEquals(cp.floorWallMs, back.wallMs); assertTrue(back.ok)
        val fwd = TrustClock.now(cp, ClockReading(min(1), 4, at(MON, "23:00"), autoTimeOn = true))
        assertEquals(at(MON, "23:00"), fwd.wallMs)
    }

    @Test fun unknownBootMarkerNeverTrustsTheAnchor() {
        val s = anchored.copy(anchor = anchored.anchor!!.copy(boot = ClockState.UNKNOWN))
        assertFalse(TrustClock.now(s, ClockReading(5_000_000 + min(5), ClockState.UNKNOWN, 0, false)).ok)
        // Monotonic clock below the anchor = a reboot even if the marker matches.
        assertFalse(TrustClock.anchorValid(anchored.anchor, ClockReading(1_000, 3, 0, false)))
    }

    @Test fun floorOnlyRisesAtCheckpointsAndParentAnchorRepairsIt() {
        val cp1 = TrustClock.checkpoint(anchored, ClockReading(5_000_000 + min(10), 3, 0, false))
        assertEquals(t2130 + min(10), cp1.floorWallMs)
        // A low-confidence reboot ran ahead (phone was off 0 s, but say the floor is wrong by +1 h):
        val wrong = cp1.copy(floorWallMs = t2130 + min(70))
        val repaired = TrustClock.anchor(wrong, Anchor(t2130 + min(11), 100, 5, AnchorSource.PARENT), ClockReading(100, 5, 0, false))
        assertEquals(t2130 + min(11), repaired.floorWallMs)
        // An anchor from another boot is ignored.
        assertSame(wrong, TrustClock.anchor(wrong, Anchor(0, 0, 9, AnchorSource.PARENT), ClockReading(100, 5, 0, false)))
    }

    @Test fun networkWinsWhenAnchorsDisagreeByMoreThanTwoMinutes() {
        val parent = Anchor(t2130, 1_000, 3, AnchorSource.PARENT)
        val closeNet = Anchor(t2130 + 10_000 + min(1), 11_000, 3, AnchorSource.NETWORK)
        assertSame(parent, TrustClock.choose(parent, closeNet))
        val farNet = Anchor(t2130 + 10_000 + min(3), 11_000, 3, AnchorSource.NETWORK)
        assertSame(farNet, TrustClock.choose(parent, farNet))
        assertSame(farNet, TrustClock.choose(null, farNet))
        assertSame(parent, TrustClock.choose(parent, null))
    }

    @Test fun lowConfidenceAutoResetNeeds12hRealTime() {
        assertTrue(TrustClock.autoResetAllowed(TrustedTime(0, ok = true), 0))
        assertFalse(TrustClock.autoResetAllowed(TrustedTime(0, ok = false), TrustClock.AUTO_RESET_MIN_REAL_MS - 1))
        assertTrue(TrustClock.autoResetAllowed(TrustedTime(0, ok = false), TrustClock.AUTO_RESET_MIN_REAL_MS))
    }
}
