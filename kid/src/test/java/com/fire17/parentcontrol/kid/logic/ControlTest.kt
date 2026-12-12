package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlTest {
    private fun policy(mode: Mode) = Policy(rev = 7, mode = mode, allowlist = listOf("com.example.app"), contacts = emptyList(), setBy = "", ts = 5)

    @Test fun `before pairing the switches are free`() {
        assertEquals(ControlAccess.Decision.ALLOW, ControlAccess.of(paired = false, pinSet = false, pinGranted = false))
        assertEquals(ControlAccess.Decision.ALLOW, ControlAccess.of(paired = false, pinSet = true, pinGranted = false))
    }

    @Test fun `a paired phone with no PIN can never be switched from the kid phone`() {
        assertEquals(ControlAccess.Decision.NO_PIN_SET, ControlAccess.of(paired = true, pinSet = false, pinGranted = false))
        // a grant without a PIN cannot exist; even if claimed, the answer stays "no PIN"
        assertEquals(ControlAccess.Decision.NO_PIN_SET, ControlAccess.of(paired = true, pinSet = false, pinGranted = true))
    }

    @Test fun `a paired phone needs a fresh PIN grant`() {
        assertEquals(ControlAccess.Decision.NEED_PIN, ControlAccess.of(paired = true, pinSet = true, pinGranted = false))
        assertEquals(ControlAccess.Decision.ALLOW, ControlAccess.of(paired = true, pinSet = true, pinGranted = true))
    }

    @Test fun `released enforces FULL and keeps everything else the parent stored`() {
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) {
            val stored = policy(m)
            val enforced = Released.enforced(stored, released = true)
            assertEquals(Mode.FULL, enforced.mode)
            assertEquals(stored.copy(mode = Mode.FULL), enforced)
        }
    }

    @Test fun `not released changes nothing`() {
        for (m in Mode.entries) {
            val stored = policy(m)
            assertSame(stored, Released.enforced(stored, released = false))
        }
        val full = policy(Mode.FULL)
        assertSame(full, Released.enforced(full, released = true))
    }

    @Test fun `only the exact stored value means released`() {
        assertTrue(Released.decode(Released.ON))
        for (bad in listOf(null, "", "0", "true", " 1", "1\n", "11")) assertFalse("'$bad'", Released.decode(bad))
    }

    @Test fun `lock only is exactly not offering the home screen`() {
        assertEquals(Enforcement.LAUNCHER, Enforcement.of(offersHome = true))
        assertEquals(Enforcement.LOCK_ONLY, Enforcement.of(offersHome = false))
    }
}

class PollWindowTest {
    @Test fun `the first poll reads the full window`() {
        assertEquals(90_000L, PollWindow.begin(lastEndMs = 0L, nowMs = 100_000L))
    }

    @Test fun `a following poll reads only what is new plus the overlap`() {
        assertEquals(99_800L - PollWindow.OVERLAP_MS, PollWindow.begin(lastEndMs = 99_800L, nowMs = 100_000L))
    }

    @Test fun `after a long gap it never reads more than the full window`() {
        assertEquals(90_000L, PollWindow.begin(lastEndMs = 10_000L, nowMs = 100_000L))
    }

    @Test fun `a clock moved back cannot blind the guard`() {
        // last poll ended "in the future": read the full window before now
        assertEquals(40_000L, PollWindow.begin(lastEndMs = 100_000L, nowMs = 50_000L))
    }

    @Test fun `the window always ends at now and is never empty`() {
        for (last in listOf(0L, 1L, 49_999L, 50_000L, 50_001L, 999_999L)) {
            val b = PollWindow.begin(last, 50_000L)
            assertTrue("last=$last begin=$b", b < 50_000L && b >= 50_000L - PollWindow.FULL_MS)
        }
    }
}
