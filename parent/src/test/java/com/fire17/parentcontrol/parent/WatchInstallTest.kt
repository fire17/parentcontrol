package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchInstall
import com.fire17.parentcontrol.parent.logic.WatchInstall.Button
import com.fire17.parentcontrol.parent.logic.WatchInstall.Event
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import com.fire17.parentcontrol.parent.logic.WatchInstall.State
import com.fire17.parentcontrol.parent.logic.WatchInstallFlow
import com.fire17.parentcontrol.parent.logic.WatchInstallGate
import com.fire17.parentcontrol.parent.logic.WatchInstallGate.Do
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    @Test fun aFailureAfterPairingKeepsThePairingAndOnlyRetriesTheConnect() {
        for (r in listOf(Reason.TLS_FAILED, Reason.CLIENT_KEY_FAILED, Reason.CONNECTION_LOST, Reason.WATCH_NOT_FOUND, Reason.KEY_REFUSED)) {
            val s = run(Event.InstallStarted, Event.Found, Event.Failed(r), from = State.Paired(2))
            assertEquals(State.Failed(r, paired = true), s)
            assertEquals("$r: the next press retries the connect", State.Searching, WatchInstall.next(s, Event.InstallStarted))
        }
        // only when the watch refused our key may the parent also pair again (without "forget")
        assertEquals(State.Pairing, WatchInstall.next(State.Failed(Reason.KEY_REFUSED, true), Event.PairStarted))
        assertEquals(State.Failed(Reason.TLS_FAILED, true), WatchInstall.next(State.Failed(Reason.TLS_FAILED, true), Event.PairStarted))
    }

    @Test fun thePercentIsWholeAndHundredOnlyWhenAllWasSent() {
        assertEquals(0, WatchInstall.percent(0, 1000)); assertEquals(49, WatchInstall.percent(499, 1000))
        assertEquals(99, WatchInstall.percent(999, 1000)); assertEquals(100, WatchInstall.percent(1000, 1000))
        assertEquals(0, WatchInstall.percent(5, 0))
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
        for (e in WatchInstallGate.Event.entries) for (paired in listOf(false, true)) for (code in listOf(null, 3L)) {
            val d = WatchInstallGate.act(e, setUp = false, paired = paired, carriedCode = code)
            if (e == WatchInstallGate.Event.SETUP_PRESSED && !paired) assertEquals(Do.START_SETUP, d)
            else assertEquals("$e paired=$paired", Do.NOTHING, d)
        }
    }

    @Test fun onAnAndroidOlderThan12NothingEverRuns() {
        for (e in WatchInstallGate.Event.entries) for (setUp in listOf(false, true)) for (paired in listOf(false, true))
            assertEquals("$e", Do.NOTHING, WatchInstallGate.act(e, setUp, paired, carriedCode = 3, supported = false))
    }

    @Test fun theConnectedRunsResultLandsInTheState() {
        val f = WatchInstallFlow.Result.Failed(Reason.INSTALL_REFUSED, "INSTALL_FAILED_VERSION_DOWNGRADE")
        assertEquals(State.Failed(Reason.INSTALL_REFUSED, true, "INSTALL_FAILED_VERSION_DOWNGRADE"), WatchInstall.next(State.Installing, Event.Finished(f)))
        assertEquals(State.Failed(Reason.NOT_A_WATCH, true), WatchInstall.next(State.Connecting, Event.Finished(WatchInstallFlow.Result.Failed(Reason.NOT_A_WATCH))))
        assertEquals(State.Failed(Reason.KEY_REFUSED, true), WatchInstall.next(State.Connecting, Event.Finished(WatchInstallFlow.Result.Failed(Reason.KEY_REFUSED))))
        assertEquals(State.Done("1", true), WatchInstall.next(State.Installing, Event.Finished(WatchInstallFlow.Result.Installed("1"))))
        assertEquals(State.Done("1", false), WatchInstall.next(State.Connecting, Event.Finished(WatchInstallFlow.Result.AlreadyCurrent("1"))))
        assertEquals(State.Paired(2), WatchInstall.next(State.Paired(2), Event.Finished(WatchInstallFlow.Result.Installed("1"))))
    }

    @Test fun everyFailureNamesItsStepOnThePage() {
        val he = File(moduleDir, "src/main/res/values/strings_watchinstall.xml").readText()
        val section = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/ui2/WatchInstallSection.kt").readText()
        // distinct sentences for the lead's steps
        for (r in listOf(Reason.PAIRING_NOT_FOUND, Reason.WATCH_NOT_FOUND, Reason.WRONG_CODE, Reason.PAIRING_PROTOCOL, Reason.TLS_FAILED,
            Reason.CLIENT_KEY_FAILED, Reason.KEY_REFUSED, Reason.INSTALL_REFUSED, Reason.CONNECTION_LOST, Reason.NOT_A_WATCH)) {
            val id = Regex("Reason\\.${r.name} -> R\\.string\\.(\\w+)").find(section)?.groupValues?.get(1)
            assertTrue("${r.name} has its own sentence", id != null && he.contains("name=\"$id\""))
        }
        val ids = Regex("Reason\\.\\w+ -> R\\.string\\.(\\w+)").findAll(section).map { it.groupValues[1] }.toList()
        assertEquals("no two reasons share a sentence", ids.size, ids.toSet().size)
        assertTrue("the detail (e.g. the watch's INSTALL_FAILED code) is shown", section.contains("R.string.wi_err_detail"))
    }

    @Test fun automaticUpdateOnlyWhenTheAppComesToTheForeground() {
        // the only new trigger is the app coming to the foreground; no service, no job, no alarm, no receiver
        val main = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/MainActivity.kt").readText()
        assertEquals(1, Regex("WatchInstallBridge\\.appForeground\\(").findAll(main).count())
        val onResume = main.substringAfter("override fun onResume()").substringBefore("override fun ")
        assertTrue("called from onResume", onResume.contains("WatchInstallBridge.appForeground(this)"))
        val installer = File(moduleDir, "src/next/java/com/fire17/parentcontrol/parent/watchinstall/WatchInstaller.kt").readText()
        for (bg in listOf("JobScheduler", "WorkManager", "AlarmManager", "Service()", "BroadcastReceiver", "startForeground"))
            assertTrue("no $bg", !installer.contains(bg))
        // main thread: onResume only posts to the worker; nothing else happens in appForeground itself
        val fg = installer.substringAfter("override fun appForeground(ctx: Context) {").substringBefore("\n    }")
        assertEquals("scope.launch { autoCheck(ctx) }", fg.trim())
        // on the worker: the gate first, then the pure rule, then the run is CLAIMED; the same flow (runInstall), no second path
        val check = installer.substringAfter("private fun autoCheck(ctx: Context) {").substringBefore("\n    }")
        val gate = check.indexOf("WatchInstallGate.Event.APP_FOREGROUND"); val decide = check.indexOf("WatchAutoUpdate.decide")
        val claim = check.indexOf("claim(Event.InstallStarted, State.Searching)"); val run = check.indexOf("runInstall(ctx, null, auto = before)")
        assertTrue("$gate < $decide < $claim < $run", gate in 0 until decide && decide < claim && claim < run)
        // every run starts through claim() (busy check + state change under one lock): manual install and pairing too
        assertTrue(installer.substringAfter("override fun install(").substringBefore("\n    }").contains("claim(Event.InstallStarted, State.Searching)"))
        assertTrue(installer.substringAfter("override fun pair(").substringBefore("\n    }").contains("claim(Event.PairStarted, State.Pairing)"))
        assertEquals("no run starts by setting the state directly", 0, Regex("event\\(Event\\.(InstallStarted|PairStarted)\\)").findAll(installer).count())
        // the switch is behind the app lock
        val section = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/ui2/WatchInstallSection.kt").readText()
        assertTrue(section.contains("guarded { if (WatchInstallBridge.setAutoUpdate(ctx, v))"))
    }

    @Test fun appForegroundIsGatedLikeEverythingElse() {
        fun act(setUp: Boolean, paired: Boolean, carried: Long? = 3, supported: Boolean = true) =
            WatchInstallGate.act(WatchInstallGate.Event.APP_FOREGROUND, setUp = setUp, paired = paired, carriedCode = carried, supported = supported)
        assertEquals(Do.NOTHING, act(setUp = false, paired = false))
        assertEquals("a pairing left over without set-up does nothing", Do.NOTHING, act(setUp = false, paired = true))
        assertEquals(Do.NOTHING, act(setUp = true, paired = false))
        assertEquals(Do.NOTHING, act(setUp = true, paired = true, carried = null))
        assertEquals(Do.NOTHING, act(setUp = true, paired = true, supported = false))
        assertEquals(Do.AUTO_CHECK, act(setUp = true, paired = true))
        // and no other event ever leads to the automatic check
        for (e in WatchInstallGate.Event.entries.filter { it != WatchInstallGate.Event.APP_FOREGROUND })
            for (p in listOf(true, false)) for (u in listOf(true, false))
                assertTrue(WatchInstallGate.act(e, setUp = u, paired = p, carriedCode = 3) != Do.AUTO_CHECK)
    }

    @Test fun pageAndButtonsDoOnlyTheirOwnThing() {
        fun act(e: WatchInstallGate.Event, paired: Boolean, carried: Long? = 3) =
            WatchInstallGate.act(e, setUp = true, paired = paired, carriedCode = carried)
        assertEquals(Do.SEARCH_PAIRING, act(WatchInstallGate.Event.PAGE_OPENED, paired = false))
        assertEquals(Do.NOTHING, act(WatchInstallGate.Event.PAGE_OPENED, paired = true))
        assertEquals(Do.PAIR, act(WatchInstallGate.Event.PAIR_PRESSED, paired = false))
        assertEquals("pairing again (e.g. after the watch refused our key) is allowed", Do.PAIR, act(WatchInstallGate.Event.PAIR_PRESSED, paired = true))
        assertEquals(Do.INSTALL, act(WatchInstallGate.Event.INSTALL_PRESSED, paired = true))
        assertEquals(Do.NOTHING, act(WatchInstallGate.Event.INSTALL_PRESSED, paired = false))
        assertEquals(Do.NOTHING, act(WatchInstallGate.Event.INSTALL_PRESSED, paired = true, carried = null))
        assertFalse(WatchInstall.busy(State.Paired(null)))
    }

    // ---- where the code lives: the old app (without -Pnext) never contains the installer, the key or the library

    private val moduleDir: File = listOf(File("."), File("parent")).first { File(it, "src/next").isDirectory && File(it, "build.gradle.kts").isFile }

    @Test fun theInstallerExistsOnlyInTheNextApp() {
        val next = File(moduleDir, "src/next/java/com/fire17/parentcontrol/parent/watchinstall")
        for (f in listOf("AdbLink.kt", "AdbKey.kt", "WatchInstaller.kt")) assertTrue(f, File(next, f).isFile)
        val main = File(moduleDir, "src/main/java")
        val inMain = main.walkTopDown().filter { it.isFile }.map { it.readText() }.toList()
        assertTrue("main never names the src/next installer", inMain.none { it.contains("watchinstall.WatchInstaller") || it.contains("AdbLink.") || it.contains("AdbKey.") })
        assertTrue("main never uses SPAKE2", inMain.none { it.contains("adb.spake2") || it.contains("dinbtechit") })
        assertTrue("SPAKE2 is vendored under src/next", File(moduleDir, "src/next/java/com/fire17/parentcontrol/parent/adb/spake2/Spake2.kt").isFile)
        val notice = File(moduleDir, "src/next/java/com/fire17/parentcontrol/parent/adb/spake2/NOTICE").readText()
        assertTrue(notice.contains("ab47412de612e583d38ad97e90979338b81041df") && notice.contains("https://github.com/dinbtechit/spake2-boringssl"))
        val hooks = File(moduleDir, "src/next/java/com/fire17/parentcontrol/parent/next/NextHooks.kt").readText()
        assertTrue(hooks.contains("WatchInstaller.start(app)"))
        val gradle = File(moduleDir, "build.gradle.kts").readText()
        assertTrue("no SPAKE2 artifact dependency (it is vendored)", !gradle.contains("io.github.dinbtechit:spake2"))
    }

    @Test fun theWatchPageGuardsEveryInstallerButtonWithTheAppLock() {
        val page = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/ui2/WatchInstallSection.kt").readText()
        // every call that changes something goes through guarded { ... }
        val lines = page.lines()
        for (call in listOf("WatchInstallBridge.setUp(", "WatchInstallBridge.pair(", "WatchInstallBridge.install(", "WatchInstallBridge.forget(")) {
            val hits = lines.filter { it.contains(call) }
            assertTrue(call, hits.isNotEmpty())
            for (l in hits) assertTrue("$call is behind guarded: $l", l.contains("guarded {"))
        }
        val watchPage = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/ui2/WatchPage.kt").readText()
        assertTrue(watchPage.contains("WatchInstallSection(guarded = { action -> lock.guard("))
    }

    @Test fun hebrewAndEnglishHaveTheSameStrings() {
        val re = Regex("<string name=\"(wi_[a-z0-9_]+)\"")
        val he = re.findAll(File(moduleDir, "src/main/res/values/strings_watchinstall.xml").readText()).map { it.groupValues[1] }.toSet()
        val en = re.findAll(File(moduleDir, "src/main/res/values-en/strings_watchinstall.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(he, en)
        assertTrue(he.size > 40)
        // every Reason has a sentence
        val section = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/ui2/WatchInstallSection.kt").readText()
        for (r in Reason.entries) assertTrue(r.name, section.contains("Reason.${r.name} ->"))
    }

    @Test fun onlyTheWatchPageAllowsScreenshots() {
        // FLAG_SECURE may be cleared in exactly ONE file (the watch page, while shown) and set back on dispose.
        val src = listOf("src/main/java", "src/next/java").map { File(moduleDir, it) }
            .flatMap { d -> d.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        val clearing = src.filter { it.readText().contains("clearFlags(") }.map { it.name }
        assertEquals(listOf("WatchPage.kt"), clearing)
        val page = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/ui2/WatchPage.kt").readText()
        assertTrue(page.contains("onDispose { activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }"))
        val main = File(moduleDir, "src/main/java/com/fire17/parentcontrol/parent/MainActivity.kt").readText()
        assertTrue("the app is still secure by default", main.contains("FLAG_SECURE"))
    }
}
