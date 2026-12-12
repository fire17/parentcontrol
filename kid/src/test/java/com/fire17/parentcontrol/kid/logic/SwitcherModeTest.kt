package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.KidOpts
import com.fire17.parentcontrol.core.KidOptsPatch
import com.fire17.parentcontrol.core.KidPrefs
import com.fire17.parentcontrol.core.KidPrefsPatch
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.OptsRequest
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.PrefsRequest
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.SwitcherMode
import com.fire17.parentcontrol.core.SwitcherMode.BLOCKED
import com.fire17.parentcontrol.core.SwitcherMode.OURS
import com.fire17.parentcontrol.core.SwitcherMode.REGULAR
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The switcher mode (SwitcherMode.kt): one stored value, the guard's three answers, which apps our switcher lists. */
class SwitcherModeTest {
    private val kv = FileKv(tempDir())
    private var changes = 0
    private val prefs = KvKidPrefs(kv, "block_switcher") { changes++ }
    private val opts = KvKidOpts(kv, "block_switcher", "block_reasons", "timer_warnings") { changes++ }

    private val homes = setOf("com.sec.android.app.launcher", "com.google.android.apps.nexuslauncher")
    private val recents = "com.android.quickstep.RecentsActivity"
    private val own = "com.fire17.parentcontrol.kid"

    // ---- one stored value, defaults, the old boolean ------------------------------------------

    @Test fun defaultIsRegularAndNothingIsStored() {
        assertEquals(KidPrefs(REGULAR), prefs.prefs())
        assertNull(kv.read("block_switcher"))
        for (bad in listOf(null, "", "0", "true", "OURS", " 1", "blocked")) assertEquals("'$bad'", REGULAR, SwitcherStore.decode(bad))
    }

    @Test fun aPhoneBlockedTodayStaysBlockedAfterTheUpdate() {
        kv.write("block_switcher", AppSwitcher.BLOCK) // what kid 0.8.1's "block" wrote
        assertEquals(BLOCKED, prefs.prefs().switcher)
        assertTrue(opts.opts().blockSwitcher)
    }

    @Test fun encodingRoundTripsAndRegularLeavesTheKeyEmpty() {
        for (m in SwitcherMode.entries) assertEquals(m, SwitcherStore.decode(SwitcherStore.encode(m)))
        assertNull(SwitcherStore.encode(REGULAR))
        assertEquals(AppSwitcher.BLOCK, SwitcherStore.encode(BLOCKED))
    }

    @Test fun theOldBooleanIsAViewBlockedIffTrue() {
        for (m in SwitcherMode.entries) {
            prefs.setPrefs(KidPrefsPatch(m))
            assertEquals(m.name, m == BLOCKED, opts.opts().blockSwitcher)
            assertEquals(m.name, m == BLOCKED, AppSwitcher.decodeBlock(kv.read("block_switcher")))
        }
    }

    @Test fun anOldParentsOnOffMapsOntoTheModeWithoutDroppingOurs() {
        // on → blocked, from anything
        for (m in SwitcherMode.entries) {
            prefs.setPrefs(KidPrefsPatch(m)); opts.setOpts(KidOptsPatch(blockSwitcher = true))
            assertEquals(BLOCKED, prefs.prefs().switcher)
        }
        // off → regular from blocked; regular and ours stay
        prefs.setPrefs(KidPrefsPatch(BLOCKED)); opts.setOpts(KidOptsPatch(blockSwitcher = false)); assertEquals(REGULAR, prefs.prefs().switcher)
        prefs.setPrefs(KidPrefsPatch(OURS)); opts.setOpts(KidOptsPatch(blockSwitcher = false)); assertEquals(OURS, prefs.prefs().switcher)
        // changing ANOTHER switch from an old parent never touches the mode
        opts.setOpts(KidOptsPatch(blockReasons = false, timerWarnings = false)); assertEquals(OURS, prefs.prefs().switcher)
        assertEquals(REGULAR, SwitcherStore.fromOldSwitch(false, REGULAR))
    }

    @Test fun aRemoteChangeTakesEffectAtOnce() {
        val before = changes
        prefs.setPrefs(KidPrefsPatch(OURS))
        assertEquals(before + 1, changes)
        prefs.setPrefs(KidPrefsPatch(null, setOf("switcher"))) // refused value: nothing written, no change call
        assertEquals(before + 1, changes)
        assertEquals(OURS, prefs.prefs().switcher)
    }

    // ---- end to end over core's real session ---------------------------------------------------

    @Test fun theParentsPrefsAndOptsSeeTheSameValueOverTheRealSession() {
        val parents = KvParentStore(kv).apply { pin(PinnedParent(PARENT_A, "אבא", 0)) }
        val s = KidSession(PolicyStore(KvPolicyStorage(kv)), parents, KvPairingCodeStore(kv), TestCatalogue(), TestDevice(), TestClock(), optsDevice = opts, prefsDevice = prefs)
        fun send(o: JSONObject, who: String = PARENT_A) = s.handleFrame(who, JSONObject(o.toString()))
        assertEquals(Reply.PrefsResult(KidPrefs(OURS), true), send(PrefsRequest.SetPrefs(1, KidPrefsPatch(OURS)).toJson()).reply)
        assertEquals(Reply.OptsResult(KidOpts(blockSwitcher = false)), send(OptsRequest.OptsState(1).toJson()).reply)
        assertEquals(Reply.OptsResult(KidOpts(blockSwitcher = true)), send(OptsRequest.SetOpts(1, KidOptsPatch(blockSwitcher = true)).toJson()).reply)
        assertEquals(Reply.PrefsResult(KidPrefs(BLOCKED)), send(PrefsRequest.PrefsState(1).toJson()).reply)
        // an unknown value from a newer parent: refused, the kid's value echoed, nothing stored
        assertEquals(Reply.PrefsResult(KidPrefs(BLOCKED), false), send(JSONObject("""{"cmd":"set_prefs","now":1,"prefs":{"switcher":"bubbles"}}""")).reply)
        // a stranger changes nothing
        assertTrue(send(PrefsRequest.SetPrefs(1, KidPrefsPatch(REGULAR)).toJson(), STRANGER).close)
        assertEquals(BLOCKED, prefs.prefs().switcher)
    }

    // ---- the guard: 3 modes × restricted/unrestricted × PIN override × call -----------------------

    private fun step(open: Boolean, mode: SwitcherMode, fg: String?, cls: String?, call: Boolean = false, block: (Boolean) -> Boolean) =
        SwitcherGuard.step(open, mode, fg, cls, own, call, homes, block)

    /** Today's rule for the switcher screen: blocked only when "block the switcher" is on. */
    private val today: (Boolean) -> Boolean = { bs -> bs }

    @Test fun everythingOpenMeansRegularForEveryMode() {
        for (m in SwitcherMode.entries) {
            assertEquals(GuardStep.NONE, step(true, m, homes.first(), recents, block = { true }))
        }
    }

    @Test fun restrictedSwitcherScreenPerMode() {
        for (h in homes) {
            assertEquals(GuardStep.NONE, step(false, REGULAR, h, recents, block = today))
            assertEquals(GuardStep.SHOW_OURS, step(false, OURS, h, recents, block = today))
            assertEquals(GuardStep.BLOCK, step(false, BLOCKED, h, recents, block = today))
        }
    }

    @Test fun aPinOverrideToFullOpensEverythingAndOtherwiseTheModeStill() {
        // An override to FULL makes the view openAll() → NONE for every mode (as for every app).
        for (m in SwitcherMode.entries) assertEquals(GuardStep.NONE, step(true, m, homes.first(), recents, block = { true }))
        // A stricter override (PARTIAL/LIMITED) is still restricted: the mode applies as usual.
        assertEquals(GuardStep.SHOW_OURS, step(false, OURS, homes.first(), recents, block = today))
    }

    @Test fun neverDuringACall() {
        assertEquals(GuardStep.NONE, step(false, OURS, homes.first(), recents, call = true, block = { false }))
    }

    @Test fun ourOwnActivityIsNeverTheSwitcherNoLoop() {
        val ourCls = "com.fire17.parentcontrol.kid.OurSwitcherActivity"
        assertEquals(GuardStep.NONE, step(false, OURS, own, ourCls, block = { false }))
        // even if our package were answering the home intent and the class said "Recents"
        assertEquals(GuardStep.NONE, SwitcherGuard.step(false, OURS, own, "x.RecentsActivity", own, false, homes + own) { false })
        assertFalse(AppSwitcher.isSwitcher(own, ourCls, homes))
    }

    @Test fun otherScreensKeepTodaysRuleInEveryMode() {
        for (m in SwitcherMode.entries) {
            // a locked app is blocked, an allowed one is not, a launcher home (not Recents) follows the rule
            assertEquals(GuardStep.BLOCK, step(false, m, "com.example.video", "com.example.video.Main", block = { true }))
            assertEquals(GuardStep.NONE, step(false, m, "com.example.math", "com.example.math.Main", block = { false }))
            assertEquals(GuardStep.NONE, step(false, m, homes.first(), "com.android.launcher3.Launcher", block = { false }))
            // an ordinary app naming an activity "Recents" is not the switcher
            assertEquals(GuardStep.BLOCK, step(false, m, "com.evil.app", "com.evil.RecentsActivity", block = { true }))
        }
    }

    @Test fun regularAndBlockedAreExactlyTodaysOldSwitch() {
        // The guard passes blockSwitcher = (mode == BLOCKED) to GuardBlock: identical to the old boolean.
        var seen: Boolean? = null
        step(false, REGULAR, homes.first(), recents) { seen = it; false }; assertEquals(false, seen)
        step(false, BLOCKED, homes.first(), recents) { seen = it; true }; assertEquals(true, seen)
        step(false, OURS, "com.example.video", "x.Main") { seen = it; true }; assertEquals(false, seen)
    }

    // ---- which apps our switcher lists -------------------------------------------------------------

    private val now = 1_800_000_000_000L
    private val apps = listOf("com.example.math", "com.example.draw", "com.example.video", "com.example.music", own, "com.android.systemui", "com.example.dialer")
        .map { SwitcherList.Entry(it, it.substringAfterLast('.')) }

    @Test fun onlyAllowedNowExcludingOwnAndAlwaysAllowedMostRecentFirst() {
        val used = mapOf(
            "com.example.math" to now - 60_000,
            "com.example.draw" to now - 5_000,
            "com.example.video" to now - 1_000, // locked now: never listed, never named
            own to now - 10,
            "com.android.systemui" to now - 20,
            "com.example.dialer" to now - 30, // always-allowed
            "com.example.notlaunchable" to now - 40,
        )
        val allowed = setOf("com.example.math", "com.example.draw", own, "com.android.systemui", "com.example.dialer", "com.example.notlaunchable")
        val got = SwitcherList.build(used, apps, own, setOf("com.android.systemui", "com.example.dialer"), now, { it in allowed })
        assertEquals(listOf("com.example.draw", "com.example.math"), got.map { it.pkg })
    }

    @Test fun unusedOldOrFutureAppsAreLeftOutAndTheCapHolds() {
        val used = mapOf(
            "com.example.math" to now - SwitcherList.WINDOW_MS - 1, // too old
            "com.example.draw" to now + 3_600_000, // clock nonsense (future)
            "com.example.music" to 0L,
        )
        assertEquals(emptyList<SwitcherList.Entry>(), SwitcherList.build(used, apps, own, emptySet(), now, { true }))
        val many = (1..30).map { SwitcherList.Entry("com.example.a$it", "a$it") }
        val usedMany = many.associate { it.pkg to now - it.pkg.removePrefix("com.example.a").toLong() }
        val capped = SwitcherList.build(usedMany, many, own, emptySet(), now, { true })
        assertEquals(SwitcherList.CAP, capped.size)
        assertEquals("com.example.a1", capped.first().pkg)
        assertEquals(emptyList<SwitcherList.Entry>(), SwitcherList.build(usedMany, many, own, emptySet(), now, { true }, cap = 0))
    }

    @Test fun aCachedListIsReCheckedBeforeItIsDrawn() {
        val cached = listOf("com.example.draw", "com.example.video", "com.example.math")
        // the video app's time ran out since the last opening: it is never drawn
        assertEquals(listOf("com.example.draw", "com.example.math"), SwitcherList.stillAllowed(cached, { it }, { it != "com.example.video" }))
        // the rule cannot be read: nothing drawn
        assertEquals(emptyList<String>(), SwitcherList.stillAllowed(cached, { it }, null))
        // nothing cached yet: nothing to draw (no spinner either)
        assertNull(SwitcherList.stillAllowed<String>(null, { it }, { true }))
        // one failing lookup leaves out only that app; at most CAP lookups
        assertEquals(listOf("com.example.draw"), SwitcherList.stillAllowed(cached, { it }, { if (it == "com.example.math") error("x") else it == "com.example.draw" }))
        var lookups = 0
        SwitcherList.stillAllowed((1..40).map { "a$it" }, { it }, { lookups++; true })
        assertEquals(SwitcherList.CAP, lookups)
        // the activity filters synchronously, on every version and resume, before drawing
        val act = File("src/main/java/com/fire17/parentcontrol/kid/OurSwitcherActivity.kt").readText()
        assertTrue(act.contains("remember(version, tick, fresh) { SwitcherList.stillAllowed(fresh ?: last, { it.pkg }, allowedNow(kid)) }"))
        assertTrue(act.substringAfter("override fun onResume()").substringBefore("}").contains("refresh.value++"))
    }

    @Test fun aFailingAllowRuleListsNothing() {
        val got = SwitcherList.build(mapOf("com.example.math" to now), apps, own, emptySet(), now, { error("boom") })
        assertTrue(got.isEmpty())
    }

    // ---- privacy and wiring on the source text -------------------------------------------------

    private fun src(p: String) = File("src/main/java/com/fire17/parentcontrol/kid/$p").readText()

    @Test fun theRecentListNeverLeavesThePhoneNorTouchesDisk() {
        for (f in listOf("OurSwitcherActivity.kt", "OurSwitcherUi.kt", "logic/SwitcherMode.kt")) {
            val s = src(f).lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }.joinToString("\n")
            for (bad in listOf("kv.write(KEY", "FileKv(", "openFileOutput", "SharedPreferences", "Log.", "println", "transport", "session.", "takeScreenshot", "MediaProjection", "PixelCopy", "AccessibilityService"))
                assertFalse("$f uses $bad", s.contains(bad))
        }
        // the only write in the logic file is the parent-chosen mode
        val logic = src("logic/SwitcherMode.kt")
        assertEquals(1, Regex("kv\\.write\\(").findAll(logic).count())
    }

    @Test fun kidKtKeepsOneSourceOfTruthAndThePinGate() {
        val kid = src("Kid.kt")
        assertTrue(kid.contains("KvKidPrefs(kv, KEY_BLOCK_SWITCHER) { changed() }"))
        assertTrue(kid.contains("prefsDevice = prefs"))
        val set = kid.substringAfter("fun setSwitcherMode(").substringBefore("kv.write(")
        assertTrue(set, set.contains("if (controlDecision() != ControlAccess.Decision.ALLOW) return false"))
        assertTrue(kid.contains("fun setBlockSwitcher(on: Boolean): Boolean = setSwitcherMode("))
        val guard = src("GuardService.kt")
        assertTrue(guard.contains("SwitcherGuard.step(view.openAll(), kid.switcherMode()"))
        // the remote path never asks for the PIN
        val wiring = src("logic/SwitcherMode.kt").substringAfter("class KvKidPrefs").substringBefore("enum class GuardStep")
        for (bad in listOf("controlDecision", "ControlAccess", "pinGranted")) assertFalse(bad, wiring.contains(bad))
    }

    @Test fun ourActivityIsNotExportedAndNoPermissionWasAdded() {
        val xml = File("src/main/AndroidManifest.xml").readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        val a = xml.substringAfter("android:name=\".OurSwitcherActivity\"").substringBefore("/>")
        assertTrue(a, a.contains("android:exported=\"false\""))
        assertTrue(a, a.contains("android:excludeFromRecents=\"true\""))
        assertFalse(a.contains("intent-filter"))
    }

    @Test fun childWordsExistInBothLanguagesAndNameNoApp() {
        val re = Regex("<string name=\"([a-z0-9_]+)\">([^<]*)</string>")
        fun read(d: String) = re.findAll(File("src/main/res/$d/strings_switcher2.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        val he = read("values")
        val en = read("values-en")
        assertEquals(he.keys, en.keys)
        assertEquals("בית", he["sw2_home"]); assertEquals("Home", en["sw2_home"])
        assertTrue(he.containsKey("sw2_empty"))
        assertFalse(he.containsKey("sw2_title")) // no title on our switcher
    }
}
