package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchInstall
import com.fire17.parentcontrol.parent.logic.WatchInstall.Button
import com.fire17.parentcontrol.parent.logic.WatchInstall.Event
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import com.fire17.parentcontrol.parent.logic.WatchInstall.State
import com.fire17.parentcontrol.parent.logic.WatchInstallGate
import com.fire17.parentcontrol.parent.logic.WatchInstallGate.Do
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchInstallTest {
    private val carried = WatchApp("0.3.0-next", 3, 4_000_000)

    private fun run(vararg events: Event, from: State = State.NotStarted) = events.fold(from) { s, e -> WatchInstall.next(s, e) }

    @Test fun firstTimeHappyPath() {
        val s = run(Event.SetUp, Event.PairStarted, Event.PairOk, Event.InstallStarted, Event.Found,
            Event.VersionKnown(null, carried), Event.Installed("0.3.0-next"))
        assertEquals(State.Done("0.3.0-next", installedNow = true), s)
    }

    @Test fun nothingButSetUpLeavesNotStarted() {
        for (e in listOf(Event.PairStarted, Event.PairOk, Event.InstallStarted, Event.Found, Event.VersionKnown(null, carried),
            Event.Installed("x"), Event.Failed(Reason.OTHER), Event.Forget, Event.PairFailed(Reason.WRONG_CODE))) {
            assertEquals(e.toString(), State.NotStarted, WatchInstall.next(State.NotStarted, e))
        }
        assertEquals(State.NotPaired, WatchInstall.next(State.NotStarted, Event.SetUp))
    }

    @Test fun installNeverStartsBeforePairing() {
        assertEquals(State.NotPaired, run(Event.InstallStarted, from = State.NotPaired))
        assertEquals(State.Failed(Reason.WRONG_CODE, false), run(Event.PairStarted, Event.PairFailed(Reason.WRONG_CODE), from = State.NotPaired))
        // a failed pairing allows another pairing, not an install
        val failed = State.Failed(Reason.WRONG_CODE, paired = false)
        assertEquals(failed, WatchInstall.next(failed, Event.InstallStarted))
        assertEquals(State.Pairing, WatchInstall.next(failed, Event.PairStarted))
    }

    @Test fun sameVersionIsDoneWithoutInstallingAndNewerIsNeverOverwritten() {
        assertEquals(State.Done("0.3.0-next", installedNow = false),
            run(Event.InstallStarted, Event.Found, Event.VersionKnown(3, carried), from = State.Paired(null)))
        assertEquals(State.Failed(Reason.NEWER_ON_WATCH, paired = true),
            run(Event.InstallStarted, Event.Found, Event.VersionKnown(4, carried), from = State.Paired(null)))
        assertEquals(State.Installing, run(Event.InstallStarted, Event.Found, Event.VersionKnown(2, carried), from = State.Paired(2)))
    }

    @Test fun wirelessDebuggingOffJustSaysSo() {
        val s = run(Event.InstallStarted, Event.Failed(Reason.WATCH_NOT_FOUND), from = State.Paired(2))
        assertEquals(State.Failed(Reason.WATCH_NOT_FOUND, paired = true), s)
        // and trying again is allowed
        assertEquals(State.Searching, WatchInstall.next(s, Event.InstallStarted))
    }

    @Test fun aWatchThatForgotThePhoneNeedsPairingAgain() {
        val s = run(Event.InstallStarted, Event.Found, Event.Failed(Reason.NOT_PAIRED_ANY_MORE), from = State.Paired(2))
        assertEquals(State.Failed(Reason.NOT_PAIRED_ANY_MORE, paired = false), s)
        assertEquals(s, WatchInstall.next(s, Event.InstallStarted))
        assertEquals(State.Pairing, WatchInstall.next(s, Event.PairStarted))
    }

    @Test fun forgetGoesBackToNotPaired() {
        assertEquals(State.NotPaired, WatchInstall.next(State.Done("x", true), Event.Forget))
        assertEquals(State.NotPaired, WatchInstall.next(State.Paired(3), Event.Forget))
    }

    @Test fun busyStatesIgnoreASecondStart() {
        for (busy in listOf(State.Pairing, State.Searching, State.Connecting, State.Installing)) {
            assertTrue(WatchInstall.busy(busy))
            assertEquals(busy, WatchInstall.next(busy, Event.InstallStarted))
            assertEquals(Button.NONE, WatchInstall.button(busy, carried, 2))
        }
        assertEquals(State.Searching, WatchInstall.next(State.Searching, Event.InstallStarted))
        assertEquals(State.Pairing, WatchInstall.next(State.Pairing, Event.PairStarted))
    }

    @Test fun theButtonSaysInstallOrUpdate() {
        assertEquals(Button.INSTALL, WatchInstall.button(State.Paired(null), carried, null))
        assertEquals(Button.UPDATE, WatchInstall.button(State.Paired(2), carried, null))
        assertEquals(Button.UPDATE, WatchInstall.button(State.Done("0.2", true), carried, 2))
        assertEquals(Button.NONE, WatchInstall.button(State.NotPaired, carried, null))
        assertEquals(Button.NONE, WatchInstall.button(State.NotStarted, carried, null))
        assertEquals(Button.NONE, WatchInstall.button(State.Paired(null), null, null))
        assertEquals(Button.NONE, WatchInstall.button(State.Failed(Reason.WRONG_CODE, false), carried, null))
        assertEquals(Button.INSTALL, WatchInstall.button(State.Failed(Reason.WATCH_NOT_FOUND, true), carried, null))
    }

    @Test fun theCodeIsExactlySixDigits() {
        assertEquals("123456", WatchInstall.cleanCode("123456"))
        assertEquals("123456", WatchInstall.cleanCode("123 456"))
        for (bad in listOf("", "12345", "1234567", "12345a", "١٢٣٤٥٦", "12-456")) assertNull(bad, WatchInstall.cleanCode(bad))
    }

    @Test fun theManualAddressIsAnIpv4AndAPort() {
        assertEquals("192.0.2.7" to 37000, WatchInstall.parseAddress(" 192.0.2.7:37000 "))
        for (bad in listOf("192.0.2.7", "192.0.2.256:5", "192.0.2.7:0", "192.0.2.7:70000", "watch.local:5555", "192.0.2.7:5555; x", ":5"))
            assertNull(bad, WatchInstall.parseAddress(bad))
    }

    // ---- the gate: nothing at all before "Set up"

    @Test fun beforeSetUpNothingRunsForAnyEvent() {
        for (e in WatchInstallGate.Event.entries) for (paired in listOf(false, true)) for (auto in listOf(false, true)) for (code in listOf(null, 3L)) {
            val d = WatchInstallGate.act(e, setUp = false, paired = paired, autoUpdate = auto, carriedCode = code, lastSeenCode = null)
            if (e == WatchInstallGate.Event.SETUP_PRESSED && !paired) assertEquals(Do.START_SETUP, d)
            else assertEquals("$e paired=$paired auto=$auto", Do.NOTHING, d)
        }
    }

    @Test fun autoUpdateIsOptInAndOnlyForANewerCarriedVersion() {
        fun open(auto: Boolean, paired: Boolean = true, carried: Long? = 3, seen: Long? = 2) =
            WatchInstallGate.act(WatchInstallGate.Event.APP_OPENED, setUp = true, paired = paired, autoUpdate = auto, carriedCode = carried, lastSeenCode = seen)
        assertEquals(Do.NOTHING, open(auto = false))
        assertEquals(Do.INSTALL, open(auto = true))
        assertEquals(Do.INSTALL, open(auto = true, seen = null))
        assertEquals(Do.NOTHING, open(auto = true, seen = 3))
        assertEquals(Do.NOTHING, open(auto = true, seen = 4))
        assertEquals(Do.NOTHING, open(auto = true, paired = false))
        assertEquals(Do.NOTHING, open(auto = true, carried = null))
    }

    @Test fun pageAndButtonsDoOnlyTheirOwnThing() {
        fun act(e: WatchInstallGate.Event, paired: Boolean, carried: Long? = 3) =
            WatchInstallGate.act(e, setUp = true, paired = paired, autoUpdate = false, carriedCode = carried, lastSeenCode = null)
        assertEquals(Do.SEARCH_PAIRING, act(WatchInstallGate.Event.PAGE_OPENED, paired = false))
        assertEquals(Do.NOTHING, act(WatchInstallGate.Event.PAGE_OPENED, paired = true))
        assertEquals(Do.PAIR, act(WatchInstallGate.Event.PAIR_PRESSED, paired = false))
        assertEquals(Do.NOTHING, act(WatchInstallGate.Event.PAIR_PRESSED, paired = true))
        assertEquals(Do.INSTALL, act(WatchInstallGate.Event.INSTALL_PRESSED, paired = true))
        assertEquals(Do.NOTHING, act(WatchInstallGate.Event.INSTALL_PRESSED, paired = false))
        assertEquals(Do.NOTHING, act(WatchInstallGate.Event.INSTALL_PRESSED, paired = true, carried = null))
        assertFalse(WatchInstall.busy(State.Paired(null)))
    }
}
