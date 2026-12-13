package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.Diag
import com.fire17.parentcontrol.parent.logic.WatchAutoUpdate
import com.fire17.parentcontrol.parent.logic.WatchAutoUpdate.Decision
import com.fire17.parentcontrol.parent.logic.WatchAutoUpdate.Last
import com.fire17.parentcontrol.parent.logic.WatchAutoUpdate.Skip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The automatic-update rule: pure, with the clock passed in. Every "no" has its own reason. */
class WatchAutoUpdateTest {
    private val t0 = 1_800_000_000_000L
    private val h = 60L * 60 * 1000

    /** A paired, set-up phone carrying 26, the watch last said 25, never tried, switch on, idle. */
    private fun decide(
        supported: Boolean = true, setUp: Boolean = true, paired: Boolean = true, switchOn: Boolean = true, busy: Boolean = false,
        carried: Long? = 26, lastSeen: Long? = 25, lastAttemptAt: Long? = null, lastAttemptCode: Long? = null,
        triedThisStart: Boolean = false, now: Long = t0,
    ) = WatchAutoUpdate.decide(supported, setUp, paired, switchOn, busy, carried, lastSeen, lastAttemptAt, lastAttemptCode, triedThisStart, now)

    @Test fun newerCarriedVersionIsTried() {
        assertEquals(Decision.Attempt, decide())
        assertEquals("the watch never reported a version: an attempt finds out", Decision.Attempt, decide(lastSeen = null))
    }

    @Test fun everyNoHasItsReason() {
        assertEquals(Decision.No(Skip.UNSUPPORTED), decide(supported = false))
        assertEquals(Decision.No(Skip.NOT_SET_UP), decide(setUp = false))
        assertEquals(Decision.No(Skip.NOT_PAIRED), decide(paired = false))
        assertEquals(Decision.No(Skip.SWITCH_OFF), decide(switchOn = false))
        assertEquals(Decision.No(Skip.BUSY), decide(busy = true))
        assertEquals(Decision.No(Skip.NOTHING_CARRIED), decide(carried = null))
        assertEquals(Decision.No(Skip.SAME_VERSION), decide(lastSeen = 26))
        assertEquals(Decision.No(Skip.NEWER_ON_WATCH), decide(lastSeen = 27))
        assertEquals(Decision.No(Skip.ALREADY_THIS_START), decide(triedThisStart = true))
        assertEquals(Decision.No(Skip.TRIED_RECENTLY), decide(lastAttemptAt = t0 - 1 * h, lastAttemptCode = 26))
    }

    @Test fun beforeSetUpAndPairingNothingElseMatters() {
        // even with everything else pointing at "try", no set-up / no pairing wins
        assertEquals(Decision.No(Skip.NOT_SET_UP), decide(setUp = false, paired = false, lastSeen = null))
        assertEquals(Decision.No(Skip.NOT_PAIRED), decide(paired = false, lastSeen = null))
        assertEquals(Decision.No(Skip.SWITCH_OFF), decide(switchOn = false, lastSeen = null, busy = true))
    }

    @Test fun sixHoursPerCarriedVersion() {
        val gap = WatchAutoUpdate.MIN_GAP_MS
        assertEquals(6 * h, gap)
        assertEquals(Decision.No(Skip.TRIED_RECENTLY), decide(lastAttemptAt = t0, lastAttemptCode = 26))
        assertEquals(Decision.No(Skip.TRIED_RECENTLY), decide(lastAttemptAt = t0 - gap + 1, lastAttemptCode = 26))
        assertEquals("exactly 6 hours later it may try again", Decision.Attempt, decide(lastAttemptAt = t0 - gap, lastAttemptCode = 26))
        assertEquals(Decision.Attempt, decide(lastAttemptAt = t0 - gap - 1, lastAttemptCode = 26))
        // a NEWER carried version does not wait for the previous version's 6 hours
        assertEquals(Decision.Attempt, decide(lastAttemptAt = t0 - 1, lastAttemptCode = 25))
        // a clock set backwards (last attempt "in the future") does not block forever
        assertEquals(Decision.Attempt, decide(lastAttemptAt = t0 + 3 * h, lastAttemptCode = 26))
    }

    @Test fun theSwitchIsOnUnlessTurnedOff() {
        assertTrue(WatchAutoUpdate.switchFrom(null))
        assertTrue(WatchAutoUpdate.switchFrom("on"))
        assertTrue(WatchAutoUpdate.switchFrom(""))
        assertFalse(WatchAutoUpdate.switchFrom("off"))
        assertFalse(WatchAutoUpdate.switchFrom("off\n"))
    }

    @Test fun lastAttemptRoundTripsAndRejectsJunk() {
        for (l in listOf(Last.NotFound(t0), Last.Updated("0.4.0"), Last.Updated("0.4.0-next"), Last.AlreadyCurrent("0.4.0"), Last.Failed(t0, "TLS_FAILED")))
            assertEquals(l, WatchAutoUpdate.decode(WatchAutoUpdate.encode(l)))
        for (junk in listOf(null, "", "X|1", "N|", "N|abc", "U|", "U|<b>", "U|" + "9".repeat(41), "C|", "C|a b", "F|1", "F|1|lower", "F|x|TLS_FAILED", "F|1|"))
            assertNull(junk, WatchAutoUpdate.decode(junk))
    }

    @Test fun alreadyCurrentIsNotCalledUpdated() {
        assertTrue(WatchAutoUpdate.decode("C|0.4.0") is Last.AlreadyCurrent)
        assertTrue(WatchAutoUpdate.decode("U|0.4.0") is Last.Updated)
        val he = java.io.File(listOf(java.io.File("."), java.io.File("parent")).first { java.io.File(it, "src/next").isDirectory },
            "src/main/res/values/strings_watchinstall.xml").readText()
        assertTrue(he.contains("<string name=\"wi_auto_last_current\">עדכון אוטומטי: השעון כבר בגרסה %1\$s</string>"))
        assertTrue(he.contains("<string name=\"wi_auto_last_updated\">עדכון אוטומטי: עודכן ל-%1\$s</string>"))
    }

    @Test fun eachAttemptIsATypedDiagLine() {
        assertEquals("+0s auto_update started why=- carried=26 watch_last=25",
            Diag.line(Diag.Event.AutoUpdate("started", null, 26, 25), 0))
        assertEquals("+0s auto_update skipped why=TRIED_RECENTLY carried=26 watch_last=-",
            Diag.line(Diag.Event.AutoUpdate("skipped", Skip.TRIED_RECENTLY.name, 26, null), 0))
        assertEquals("+7s auto_update result why=WATCH_NOT_FOUND carried=26 watch_last=25",
            Diag.line(Diag.Event.AutoUpdate("result", "WATCH_NOT_FOUND", 26, 25), 7))
    }
}
