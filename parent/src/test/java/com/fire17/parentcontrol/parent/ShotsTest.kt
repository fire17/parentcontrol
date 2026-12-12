package com.fire17.parentcontrol.parent

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.ui.AddParentScreen
import com.fire17.parentcontrol.parent.ui.AppsScreen
import com.fire17.parentcontrol.parent.ui.AppsTimeScreen
import com.fire17.parentcontrol.parent.logic.NowAction
import com.fire17.parentcontrol.parent.logic.RulesEdit
import com.fire17.parentcontrol.parent.ui.ChildScreen
import com.fire17.parentcontrol.parent.ui.ContactsScreen
import com.fire17.parentcontrol.parent.ui.HomeScreen
import com.fire17.parentcontrol.parent.ui.KidOptsScreen
import com.fire17.parentcontrol.parent.ui.PairScreen
import com.fire17.parentcontrol.parent.ui.ParentTheme
import com.fire17.parentcontrol.parent.ui.PinScreen
import com.fire17.parentcontrol.parent.ui.QrScanner
import com.fire17.parentcontrol.parent.ui.WelcomeScreen
import com.fire17.parentcontrol.parent.ui.WeeklyScreen
import com.fire17.parentcontrol.parent.ui2.onboarding.ConnectAskStep
import com.fire17.parentcontrol.parent.ui2.onboarding.ConnectState
import com.fire17.parentcontrol.parent.ui2.onboarding.InstallState
import com.fire17.parentcontrol.parent.ui2.onboarding.InstallStep
import com.fire17.parentcontrol.parent.ui2.onboarding.ConnectStep
import com.fire17.parentcontrol.parent.ui2.onboarding.ConnectedInfo
import com.fire17.parentcontrol.parent.ui2.onboarding.ConnectedStep
import com.fire17.parentcontrol.parent.ui2.onboarding.LockAnswer
import com.fire17.parentcontrol.parent.ui2.onboarding.NameStep
import com.fire17.parentcontrol.parent.ui2.onboarding.NotifAnswer
import com.fire17.parentcontrol.parent.ui2.onboarding.PermsState
import com.fire17.parentcontrol.parent.ui2.onboarding.PermsStep
import com.fire17.parentcontrol.parent.ui2.onboarding.SignInStep
import com.fire17.parentcontrol.parent.ui2.onboarding.TryItCard
import com.fire17.parentcontrol.parent.ui2.onboarding.WelcomeStep
import com.fire17.parentcontrol.parent.ui2.onboarding.connectedInfo
import com.fire17.parentcontrol.parent.logic.WeeklyCheck
import com.fire17.parentcontrol.parent.logic.WeeklyEdit
import com.fire17.parentcontrol.parent.logic.WindowForm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * Real PNGs of the parent screens, drawn on the Mac by Robolectric's native graphics (no device).
 * Placeholder data only: invented children and apps, the fake kid phones from Fakes.kt.
 *
 * Off by default. Regenerate: bin/gb.sh shots-N --offline --continue :parent:testDebugUnitTest -Pshots --tests '*ShotsTest*'
 * Output: notes/verify/shots/parent-<screen>-<light|dark>.png (1080 px wide).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "iw-rIL-w360dp-h800dp-xxhdpi")
@org.junit.FixMethodOrder(org.junit.runners.MethodSorters.NAME_ASCENDING) // allScreens first (see the note above it)
class ShotsTest {
    private val outDir = File(System.getProperty("pc.shots.dir") ?: "build/shots")

    @Before fun onlyWhenAsked() {
        assumeTrue("screenshots only with -Pshots", System.getProperty("pc.shots") == "true")
        outDir.mkdirs()
    }

    // ------------------------------------------------------------ placeholder world

    private class World(val c: ParentController, val noa: FakeKid, val itai: FakeKid, val noaId: String, val itaiId: String)

    private fun controller(store: MemVaultStore, t: FakeTransport): ParentController {
        var ids = 0
        return ParentController(store = store, transport = t, clock = { T0 },
            backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
            newId = { "child${++ids}" }, io = Dispatchers.Unconfined)
    }

    /** Two children. נועה: FULL now, PARTIAL waiting (her phone is off), warnings on PARTIAL/LIMITED. איתי: LIMITED. */
    private fun world(): World = runBlocking {
        val t = FakeTransport()
        val noa = t.add(FakeKid(KID_ID))
        noa.health = Health(defaultHome = false, usageAccess = true, overlay = true, notifications = true, batteryExempt = true, callRedirection = false)
        noa.apps = listOf(
            AppInfo("com.example.math", "משחק חשבון"), AppInfo("com.example.draw", "צייר לי"),
            AppInfo("com.example.books", "ספריה"), AppInfo("com.example.music", "מוזיקה"),
            AppInfo("com.example.maps", "מפות"), AppInfo("com.example.classchat", "קבוצת הכיתה"),
            AppInfo("com.example.camera", "מצלמה"), AppInfo("com.example.clock", "שעון מעורר"),
            AppInfo("com.example.weather", "מזג אוויר"), AppInfo("com.example.video", "סרטונים"),
        )
        val itai = t.add(FakeKid(KID2_ID))
        val c = controller(MemVaultStore(), t)
        check(c.setParentName("אמא"))
        val noaId = (c.pair(noa.pairingText()) as PairResult.Paired).childId
        val itaiId = (c.pair(itai.pairingText()) as PairResult.Paired).childId
        c.renameChild(noaId, "נועה"); c.renameChild(itaiId, "איתי")
        c.applyChange(itaiId, PolicyDraft(Mode.LIMITED, emptyList(), listOf(Contact("אמא", "050-000-0001"), Contact("אבא", "050-000-0002"))))
        noa.reachable = false
        c.applyChange(noaId, PolicyDraft(Mode.PARTIAL, listOf("com.example.math", "com.example.books", "com.example.clock"), emptyList()))
        World(c, noa, itai, noaId, itaiId)
    }

    /** A child whose phone speaks rules v2: timers on two apps, one locked app, and one "right now" lock. */
    private class World2(val c: ParentController, val kid: FakeKid, val id: String)

    private fun world2(): World2 = runBlocking {
        val t = FakeTransport()
        val kid = t.add(FakeKid(KID_ID, v2 = true))
        kid.apps = listOf(
            AppInfo("com.example.math", "משחק חשבון"), AppInfo("com.example.draw", "צייר לי"),
            AppInfo("com.example.books", "ספריה"), AppInfo("com.example.video", "סרטונים"),
            AppInfo("com.example.classchat", "קבוצת הכיתה"), AppInfo("com.example.camera", "מצלמה"),
            AppInfo("com.example.longname", "אפליקציה עם שם ארוך מאוד שלא נגמר אף פעם"),
        )
        val c = controller(MemVaultStore(), t)
        check(c.setParentName("אמא"))
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        c.renameChild(id, "נועה")
        c.refresh(id)
        var d = c.vault.value.child(id)!!.v2.editBase()!!
        d = RulesEdit.setOthers(d, com.fire17.parentcontrol.core.Access.LOCKED)
        d = RulesEdit.setAccess(d, "com.example.math", com.fire17.parentcontrol.core.Access.OPEN)
        d = RulesEdit.setAccess(d, "com.example.books", com.fire17.parentcontrol.core.Access.OPEN)
        d = RulesEdit.setMinutes(d, "com.example.video", 45)
        d = RulesEdit.setMinutes(d, "com.example.draw", 90)
        d = RulesEdit.setResetAt(d, "com.example.draw", null)
        c.applyRules(id, d)
        c.act(id, NowAction.LockAll("ארוחת ערב", forMin = 30))
        World2(c, kid, id)
    }

    /** [world2] plus a weekly schedule: "שיעורי בית" Sun–Thu 16:00–18:00 and "ארוחת ערב" every day 19:00–19:45. */
    private fun world2Weekly(): World2 = runBlocking {
        val w = world2()
        var d = w.c.vault.value.child(w.id)!!.v2.editBase()!!
        fun add(f: WindowForm, id: String) { d = WeeklyEdit.upsert(d, (WeeklyEdit.check(d, f, gen = { id }) as WeeklyCheck.Ok).weekly) }
        add(WindowForm(null, "שיעורי בית", WeeklyEdit.SCHOOL_DAYS, 16 * 60, 18 * 60, com.fire17.parentcontrol.core.Access.LOCKED, null,
            listOf(com.fire17.parentcontrol.core.AppAccess("com.example.books", com.fire17.parentcontrol.core.Access.OPEN))), "homework")
        add(WindowForm(null, "ארוחת ערב", WeeklyEdit.EVERY_DAY, 19 * 60, 19 * 60 + 45, com.fire17.parentcontrol.core.Access.LOCKED,
            com.fire17.parentcontrol.core.Calls.PARENTS), "dinner")
        check(w.c.applyRules(w.id, d) == com.fire17.parentcontrol.parent.logic.NetResult.OK)
        w
    }

    // ------------------------------------------------------------ parent v2 (ui2/, the -Pnext variant)

    /** A v2 child "נועה": the normal day = Partial (two apps open, two with a daily time). [lockNow] adds "ארוחת ערב" for 30 min. */
    private fun v2Noa(t: FakeTransport = FakeTransport(), c: ParentController = controller(MemVaultStore(), t), lockNow: Boolean = false): World2 = runBlocking {
        val kid = t.add(FakeKid(KID_ID, v2 = true))
        kid.version = com.fire17.parentcontrol.parent.logic.StylePick.FIRST_KID_CHOOSE
        kid.apps = listOf(AppInfo("com.example.math", "משחק חשבון"), AppInfo("com.example.draw", "צייר לי"),
            AppInfo("com.example.books", "ספריה"), AppInfo("com.example.video", "סרטונים"))
        if (c.vault.value.parentName == null) check(c.setParentName("אמא"))
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        c.renameChild(id, "נועה")
        c.refresh(id)
        var d = c.vault.value.child(id)!!.v2.editBase()!!
        d = RulesEdit.setOthers(d, com.fire17.parentcontrol.core.Access.LOCKED)
        d = RulesEdit.setAccess(d, "com.example.math", com.fire17.parentcontrol.core.Access.OPEN)
        d = RulesEdit.setAccess(d, "com.example.books", com.fire17.parentcontrol.core.Access.OPEN)
        d = RulesEdit.setMinutes(d, "com.example.video", 45)
        d = RulesEdit.setMinutes(d, "com.example.draw", 90)
        d = d.copy(contacts = listOf(Contact("אמא", "050-000-0001")))
        check(c.applyRules(id, d) == com.fire17.parentcontrol.parent.logic.NetResult.OK)
        if (lockNow) c.act(id, NowAction.LockAll("ארוחת ערב", forMin = 30))
        World2(c, kid, id)
    }

    @Composable
    private fun Shell2(c: ParentController, a: ComponentActivity, tab: String = com.fire17.parentcontrol.parent.ui2.V2_TABS.first().id,
                       stack: List<com.fire17.parentcontrol.parent.ui2.Route> = emptyList(), child: String? = null, daySheet: String? = null,
                       nowSheet: String? = null) {
        com.fire17.parentcontrol.parent.ui2.ParentShell(c, AppLock(a), onChanged = {}, initialTab = tab, initialStack = stack, initialChild = child,
            initialDaySheet = daySheet, initialNowSheet = nowSheet)
    }

    // ------------------------------------------------------------ capture

    private fun idle(ms: Long = 2000) {
        val looper = shadowOf(Looper.getMainLooper())
        var left = ms
        while (left > 0) { looper.idleFor(Duration.ofMillis(50)); left -= 50 }
        looper.idle()
    }

    private fun shot(name: String, heightDp: Int = 800, prefix: String = "parent", widthDp: Int = 360, content: @Composable (ComponentActivity) -> Unit) {
        for (night in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("+w${widthDp}dp-h${heightDp}dp-${if (night) "night" else "notnight"}")
            val ctl = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            val act = ctl.get()
            act.setContent {
                ParentTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content(act) } }
            }
            idle()
            act.window.decorView.invalidate()
            idle()
            val root = act.window.decorView
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            var how = "pixelcopy"
            var rc = -1
            try {
                PixelCopy.request(act.window, bmp, { rc = it }, Handler(Looper.getMainLooper()))
                idle(200)
            } catch (e: Throwable) { how = "pixelcopy failed: $e" }
            if (rc != PixelCopy.SUCCESS) { how += " rc=$rc -> view.draw"; root.draw(Canvas(bmp)) }
            val f = File(outDir, "$prefix-$name-${if (night) "dark" else "light"}.png")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val colors = HashSet<Int>()
            for (y in 0 until bmp.height step 7) for (x in 0 until bmp.width step 7) colors += bmp.getPixel(x, y)
            val rtl = act.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
            println("SHOT ${f.name} ${bmp.width}x${bmp.height} via=$how colors=${colors.size} rtl=$rtl locale=${act.resources.configuration.locales[0]}")
            ctl.pause().stop().destroy()
        }
    }

    private fun iconPng(color: Int): ByteArray {
        val b = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        android.graphics.Canvas(b).drawRoundRect(0f, 0f, 108f, 108f, 28f, 28f, p)
        return java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    // ------------------------------------------------------------ screens
    //
    // ONE test method on purpose. Observed (shots-5/6): with one @Test per screen, LaunchedEffects ran
    // only in the first test of the JVM; in later tests the refresh and the apps list never started
    // and the screens stayed on "loading". Likely Compose's frame clock/dispatcher staying tied to the
    // first test's main looper (cause not confirmed). One method with all screens fixed it (shots-7).

    @Test fun allScreens() {
        run {
            val w = world()
            shot("home") { HomeScreen(w.c, onOpen = {}, onAdd = {}) }
        }
        run {
            val c = controller(MemVaultStore(), FakeTransport())
            c.setParentName("אבא")
            shot("home-empty") { HomeScreen(c, onOpen = {}, onAdd = {}) }
        }
        run {
            val c = controller(MemVaultStore(), FakeTransport())
            shot("welcome") { WelcomeScreen(c) }
        }
        run {
            // נועה: FULL now, PARTIAL waiting (her phone is off, so the refresh on open says so), warnings.
            val w = world()
            shot("child", heightDp = 1700) { a -> ChildScreen(w.c, AppLock(a), w.noaId, onBack = {}, onChanged = {}, go = {}) }
        }
        run {
            val w = world()
            shot("child-limited", heightDp = 1500) { a -> ChildScreen(w.c, AppLock(a), w.itaiId, onBack = {}, onChanged = {}, go = {}) }
        }
        run {
            val c = controller(MemVaultStore(), FakeTransport())
            c.setParentName("אמא")
            shot("pair") { PairScreen(c, QrScanner.NotAvailable, null, onBack = {}, onPaired = {}) }
        }
        run {
            val w = world()
            w.noa.reachable = true // the list comes from her phone
            // Placeholder icons (coloured squares), already in the memory cache, so the screen draws them
            // and fetches none. (FakeKid's icons are 33-byte PNG headers that do not decode to a picture.)
            val hues = intArrayOf(0xFF0B7A5E.toInt(), 0xFF9A5C00.toInt(), 0xFF5B3FD1.toInt(), 0xFFB3261E.toInt(), 0xFF1E6BB3.toInt())
            w.noa.apps.forEachIndexed { i, app -> w.c.icons.put(w.noaId, app.pkg, iconPng(hues[i % hues.size])) }
            shot("apps") { a -> AppsScreen(w.c, AppLock(a), w.noaId, onBack = {}, onChanged = {}) }
        }
        run {
            // Rules v2: apps and time, with one app's card open and one unsaved edit.
            val w = world2()
            val hues = intArrayOf(0xFF0B7A5E.toInt(), 0xFF9A5C00.toInt(), 0xFF5B3FD1.toInt(), 0xFFB3261E.toInt(), 0xFF1E6BB3.toInt())
            w.kid.apps.forEachIndexed { i, app -> w.c.icons.put(w.id, app.pkg, iconPng(hues[i % hues.size])) }
            shot("rules-apps-time", heightDp = 1500) { a -> AppsTimeScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, initialOpen = "com.example.video",
                initialEdit = { RulesEdit.setMinutes(it, "com.example.video", 30) }) }
        }
        run {
            // NEW (cards): a locked app's card open with the three choices ("always", "nothing happens", a message), kid 0.9.1.
            val w = world2()
            w.kid.version = com.fire17.parentcontrol.parent.logic.CardOptions.FIRST_KID
            runBlocking { w.c.refresh(w.id) }
            val hues = intArrayOf(0xFF0B7A5E.toInt(), 0xFF9A5C00.toInt(), 0xFF5B3FD1.toInt(), 0xFFB3261E.toInt(), 0xFF1E6BB3.toInt())
            w.kid.apps.forEachIndexed { i, app -> w.c.icons.put(w.id, app.pkg, iconPng(hues[i % hues.size])) }
            shot("cards-app-open", heightDp = 2000) { a -> AppsTimeScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, initialOpen = "com.example.classchat",
                initialEdit = { d ->
                    var e = com.fire17.parentcontrol.parent.logic.CardOptions.setShow(d, "com.example.classchat", com.fire17.parentcontrol.core.Show.ALWAYS)
                    e = com.fire17.parentcontrol.parent.logic.CardOptions.setTap(e, "com.example.classchat", com.fire17.parentcontrol.core.Tap.NOTHING)
                    com.fire17.parentcontrol.parent.logic.CardOptions.setMsg(e, "com.example.classchat", "אחרי שיעורי הבית")
                }) }
            // the same child with the phone's own home screen (lock-only): the note next to the two choices.
            val r = w.kid.rules!!
            val cur = r.current()
            check(r.setRules(cur.baseRev, com.fire17.parentcontrol.core.PassiveRules.of(cur).copy(enforce = com.fire17.parentcontrol.core.Enforce.LOCK_ONLY), cur.setBy, cur.ts, emptySet()).applied)
            runBlocking { w.c.refresh(w.id) }
            shot("cards-lock-only", heightDp = 2000) { a -> AppsTimeScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, initialOpen = "com.example.classchat") }
            // an older kid app: one calm line instead of the choices.
            w.kid.version = "0.9.0"
            runBlocking { w.c.refresh(w.id) }
            shot("cards-needs-update", heightDp = 1500) { a -> AppsTimeScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, initialOpen = "com.example.classchat") }
        }
        run {
            // Rules v2 child screen: right now (one active lock), the normal day as presets, settings.
            val w = world2()
            shot("rules-child", heightDp = 2100) { a -> ChildScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, go = {}) }
        }
        run {
            // "Start later": the lock's form open, today 18:00 until 19:00 (the clock on the child's phone is not verified).
            val w = world2()
            val child = w.c.vault.value.child(w.id)!!
            val form = com.fire17.parentcontrol.parent.logic.LaterForm(com.fire17.parentcontrol.parent.logic.LaterKind.LOCK,
                com.fire17.parentcontrol.parent.logic.StartDay.TODAY, 18 * 60, com.fire17.parentcontrol.parent.logic.LaterEnd.Until(19 * 60))
            shot("rules-later-pick", heightDp = 1700) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.RulesBlock(w.c, child, busy = false, run = {}, initialLater = form) } }
        }
        run {
            // The list: one active (the 30-minute lock) and one scheduled for tomorrow morning, sorted by start.
            val w = world2()
            runBlocking {
                check(w.c.actLater(w.id, com.fire17.parentcontrol.parent.logic.LaterForm(com.fire17.parentcontrol.parent.logic.LaterKind.CALLS,
                    com.fire17.parentcontrol.parent.logic.StartDay.TOMORROW, 7 * 60, com.fire17.parentcontrol.parent.logic.LaterEnd.Until(8 * 60)), "בוקר בלי מסכים")
                    == com.fire17.parentcontrol.parent.logic.NetResult.OK)
            }
            val child = w.c.vault.value.child(w.id)!!
            shot("rules-later-list", heightDp = 1100) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.RulesBlock(w.c, child, busy = false, run = {}) } }
        }
        run {
            // Weekly schedule: two saved routines and one new one not saved yet (crosses midnight).
            val w = world2Weekly()
            shot("rules-weekly", heightDp = 1000) { a -> WeeklyScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {},
                initialEdit = { p -> WeeklyEdit.upsert(p, (WeeklyEdit.check(p, WindowForm(null, "שינה", WeeklyEdit.EVERY_DAY, 21 * 60, 7 * 60,
                    com.fire17.parentcontrol.core.Access.LOCKED, com.fire17.parentcontrol.core.Calls.PARENTS), gen = { "sleep" }) as WeeklyCheck.Ok).weekly) }) }
        }
        run {
            // One routine open in the editor: name, days, hours, what changes, one app named.
            val w = world2Weekly()
            val hues = intArrayOf(0xFF0B7A5E.toInt(), 0xFF9A5C00.toInt(), 0xFF5B3FD1.toInt(), 0xFFB3261E.toInt(), 0xFF1E6BB3.toInt())
            w.kid.apps.forEachIndexed { i, app -> w.c.icons.put(w.id, app.pkg, iconPng(hues[i % hues.size])) }
            shot("rules-weekly-edit", heightDp = 2300) { a -> WeeklyScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, initialOpen = "homework") }
        }
        run {
            // The child screen with the weekly schedule below "Right now".
            val w = world2Weekly()
            shot("rules-child-weekly", heightDp = 2500) { a -> ChildScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, go = {}) }
        }
        run {
            // A child whose phone still runs the old app: today's screen plus one calm line.
            val w = world()
            w.itai.requests.clear()
            shot("rules-child-v1only", heightDp = 1500) { a -> ChildScreen(w.c, AppLock(a), w.itaiId, onBack = {}, onChanged = {}, go = {}) }
        }
        run {
            // The switches on the child's phone: supported (the app switcher blocked, warnings off).
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID, v2 = true, opts = true))
            kid.kidOpts.now = com.fire17.parentcontrol.core.KidOpts(blockSwitcher = true, blockReasons = true, timerWarnings = false)
            val c = controller(MemVaultStore(), t)
            c.setParentName("אמא")
            val id = runBlocking { (c.pair(kid.pairingText()) as PairResult.Paired).childId.also { c.renameChild(it, "נועה"); c.refresh(it) } }
            shot("kid-opts", heightDp = 1000) { a -> KidOptsScreen(c, AppLock(a), id, onBack = {}, onChanged = {}) }
        }
        run {
            // The app switcher, three-way: a kid that speaks prefs, "ours" chosen.
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID, v2 = true, opts = true, prefs = true))
            kid.kidPrefs.setPrefs(com.fire17.parentcontrol.core.KidPrefsPatch(com.fire17.parentcontrol.core.SwitcherMode.OURS))
            val c = controller(MemVaultStore(), t)
            c.setParentName("אמא")
            val id = runBlocking { (c.pair(kid.pairingText()) as PairResult.Paired).childId.also { c.renameChild(it, "נועה"); c.refresh(it) } }
            shot("kid-opts-switcher", heightDp = 1200) { a -> KidOptsScreen(c, AppLock(a), id, onBack = {}, onChanged = {}) }
        }
        run {
            // kid 0.8.1 (opts, no prefs): regular / blocked offered, "ours" greyed with the update line.
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID, v2 = true, opts = true, prefs = false))
            val c = controller(MemVaultStore(), t)
            c.setParentName("אמא")
            val id = runBlocking { (c.pair(kid.pairingText()) as PairResult.Paired).childId.also { c.renameChild(it, "נועה"); c.refresh(it) } }
            shot("kid-opts-switcher-update", heightDp = 1200) { a -> KidOptsScreen(c, AppLock(a), id, onBack = {}, onChanged = {}) }
        }
        run {
            // The child's phone runs kid 0.7.0 (rules v2, no switches yet): one calm line, no toggles.
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID, v2 = true, opts = false))
            val c = controller(MemVaultStore(), t)
            c.setParentName("אמא")
            val id = runBlocking { (c.pair(kid.pairingText()) as PairResult.Paired).childId.also { c.renameChild(it, "נועה"); c.refresh(it) } }
            shot("kid-opts-update") { a -> KidOptsScreen(c, AppLock(a), id, onBack = {}, onChanged = {}) }
        }
        run {
            // Requests: the child may ask; two requests waiting (invented apps), above "Right now"; and the home line.
            val waiting = mutableListOf<com.fire17.parentcontrol.core.ChildRequest>()
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID, v2 = true, rulesDevice = object : com.fire17.parentcontrol.core.RulesDevice {
                override fun waitingRequests() = waiting.toList()
            }))
            kid.apps = listOf(AppInfo("com.example.video", "סרטונים"), AppInfo("com.example.math", "משחק חשבון"), AppInfo("com.example.draw", "צייר לי"))
            val c = controller(MemVaultStore(), t)
            val id = runBlocking {
                check(c.setParentName("אמא"))
                val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
                c.renameChild(id, "נועה")
                c.refresh(id)
                val d = c.vault.value.child(id)!!.v2.editBase()!!
                val L = com.fire17.parentcontrol.core.Access.LOCKED
                c.applyRules(id, d.copy(
                    base = com.fire17.parentcontrol.core.Base(L, com.fire17.parentcontrol.core.Calls.ANYONE, listOf(
                        com.fire17.parentcontrol.core.AppCard("com.example.video", L), com.fire17.parentcontrol.core.AppCard("com.example.draw", L),
                        com.fire17.parentcontrol.core.AppCard("com.example.math", com.fire17.parentcontrol.core.Access.OPEN))),
                    look = d.look.copy(childMayAsk = true)))
                val m = (T0 / 60_000L) * 60_000L
                val app = com.fire17.parentcontrol.core.RequestKind.APP
                waiting += com.fire17.parentcontrol.core.ChildRequest("00000000000000a1", app, pkg = "com.example.video", wantMin = 30, at = m - 4 * 60_000L)
                waiting += com.fire17.parentcontrol.core.ChildRequest("00000000000000b2", app, pkg = "com.example.draw", wantMin = 15, at = m - 60_000L)
                c.refresh(id)
                id
            }
            shot("requests-child", heightDp = 2400) { a -> ChildScreen(c, AppLock(a), id, onBack = {}, onChanged = {}, go = {}) }
            shot("requests-home") { HomeScreen(c, onOpen = {}, onAdd = {}) }
        }
        run {
            // The home screen choice (HomeChoiceUi.kt): "ours" in force, then "the phone's own" waiting (the phone is off).
            val w = world2()
            w.kid.version = "0.8.1"
            runBlocking { w.c.refresh(w.id) }
            val child = w.c.vault.value.child(w.id)!!
            shot("home-choice-ours", heightDp = 600) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.HomeChoiceSection(w.c, child, busy = false) {} } }
            w.kid.reachable = false
            runBlocking { w.c.applyRules(w.id, com.fire17.parentcontrol.parent.logic.HomeChoice.draft(child, com.fire17.parentcontrol.core.Enforce.LOCK_ONLY)!!) }
            val waiting = w.c.vault.value.child(w.id)!!
            shot("home-choice-waiting", heightDp = 600) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.HomeChoiceSection(w.c, waiting, busy = false) {} } }
        }
        run {
            // The look picker (StylePickerUi.kt): closed, open with "default" in force, then "clay" waiting (phone off), then "update the app".
            val w = world2()
            w.kid.version = com.fire17.parentcontrol.parent.logic.StylePick.FIRST_KID
            runBlocking { w.c.refresh(w.id) }
            val child = w.c.vault.value.child(w.id)!!
            shot("style-picker-closed", heightDp = 400) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, child, busy = false) {} } }
            shot("style-picker", heightDp = 900) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, child, busy = false, initialOpen = true) {} } }
            w.kid.reachable = false
            runBlocking { w.c.applyRules(w.id, com.fire17.parentcontrol.parent.logic.StylePick.draft(child, "clay")!!) }
            val waiting = w.c.vault.value.child(w.id)!!
            shot("style-picker-waiting", heightDp = 900) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, waiting, busy = false, initialOpen = true) {} } }
            w.kid.version = "0.8.1"
            w.kid.reachable = true
            runBlocking { w.c.refresh(w.id) }
            val old = w.c.vault.value.child(w.id)!!
            shot("style-picker-update", heightDp = 300) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, old, busy = false) {} } }
        }
        run {
            // "The child may choose the look himself": a kid app that acts on it, switch off, then on (closed and open).
            val w = world2()
            w.kid.version = com.fire17.parentcontrol.parent.logic.StylePick.FIRST_KID_CHOOSE
            runBlocking { w.c.refresh(w.id) }
            val off = w.c.vault.value.child(w.id)!!
            shot("style-choose-off", heightDp = 1000) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, off, busy = false, initialOpen = true) {} } }
            runBlocking { w.c.applyRules(w.id, com.fire17.parentcontrol.parent.logic.StylePick.draft(off, "clay")!!) }
            runBlocking { w.c.applyRules(w.id, com.fire17.parentcontrol.parent.logic.StylePick.draftMayChoose(w.c.vault.value.child(w.id)!!, true)!!) }
            val on = w.c.vault.value.child(w.id)!!
            shot("style-choose-on", heightDp = 1100) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, on, busy = false, initialOpen = true) {} } }
            shot("style-choose-on-closed", heightDp = 400) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, on, busy = false) {} } }
            // a kid app that picks looks but does not act on the switch yet: the calm "update" line
            w.kid.version = com.fire17.parentcontrol.parent.logic.StylePick.FIRST_KID
            runBlocking { w.c.refresh(w.id) }
            val older = w.c.vault.value.child(w.id)!!
            shot("style-choose-update", heightDp = 1000) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.StylePickerSection(w.c, older, busy = false, initialOpen = true) {} } }
        }
        run {
            // A lock-only child (switched on her phone with the PIN; the "set by" stamp kept): not the home screen, not flagged as a problem.
            val w = world2()
            w.kid.version = "0.8.1"
            w.kid.health = Health(defaultHome = false, usageAccess = true, overlay = true, notifications = true, batteryExempt = true, callRedirection = true)
            val r = w.kid.rules!!
            val cur = r.current()
            check(r.setRules(cur.baseRev, com.fire17.parentcontrol.core.PassiveRules.of(cur).copy(enforce = com.fire17.parentcontrol.core.Enforce.LOCK_ONLY), cur.setBy, cur.ts, emptySet()).applied)
            runBlocking { w.c.refresh(w.id) }
            shot("child-lock-only", heightDp = 2700) { a -> ChildScreen(w.c, AppLock(a), w.id, onBack = {}, onChanged = {}, go = {}) }
        }
        run {
            // Two parents whose names start with the same letter (אמא, אבא): the badges read "אמ" and "אב".
            val w = world()
            shot("contacts") { a -> ContactsScreen(w.c, AppLock(a), w.itaiId, onBack = {}, onChanged = {}) }
        }
        run {
            // "Open one app" open: the same search field and app tiles (icons) as "apps and time".
            val w = world2()
            val hues = intArrayOf(0xFF0B7A5E.toInt(), 0xFF9A5C00.toInt(), 0xFF5B3FD1.toInt(), 0xFFB3261E.toInt(), 0xFF1E6BB3.toInt())
            w.kid.apps.forEachIndexed { i, app -> w.c.icons.put(w.id, app.pkg, iconPng(hues[i % hues.size])) }
            val child = w.c.vault.value.child(w.id)!!
            shot("polish-open-app", heightDp = 1500) { com.fire17.parentcontrol.parent.ui.Page {
                com.fire17.parentcontrol.parent.ui.RulesBlock(w.c, child, busy = false, initialOpenApp = true, run = {}) } }
        }
        run {
            val w = world()
            shot("pin") { a -> PinScreen(w.c, AppLock(a), w.itaiId, onBack = {}) }
        }
        run {
            val w = world()
            shot("add-parent") { a -> AddParentScreen(w.c, AppLock(a), w.itaiId, onBack = {}) }
        }
        // ============================================================ parent v2 (parent2-*.png)
        run {
            // A quiet day: the normal day (Partial) in force, nothing waiting, nothing to answer.
            val w = v2Noa()
            shot("home-quiet", prefix = "parent2") { a -> Shell2(w.c, a) }
            shot("home-quiet-long", heightDp = 1300, prefix = "parent2") { a -> Shell2(w.c, a) }
        }
        run {
            // A one-time lock in force: the card is neutral (padlock), "until 10:56 · afterwards: Partial".
            val w = v2Noa(lockNow = true)
            shot("home-lock", heightDp = 1300, prefix = "parent2") { a -> Shell2(w.c, a) }
        }
        run {
            // A weekly routine in force now (Wed 10:26 inside "בית ספר" 08:00-13:00): NowView case 2.
            val w = v2Noa()
            var d = w.c.vault.value.child(w.id)!!.v2.editBase()!!
            d = WeeklyEdit.upsert(d, (WeeklyEdit.check(d, WindowForm(null, "בית ספר", WeeklyEdit.SCHOOL_DAYS, 8 * 60, 13 * 60,
                com.fire17.parentcontrol.core.Access.LOCKED, null), gen = { "school" }) as WeeklyCheck.Ok).weekly)
            check(runBlocking { w.c.applyRules(w.id, d) } == com.fire17.parentcontrol.parent.logic.NetResult.OK)
            shot("home-routine", prefix = "parent2") { a -> Shell2(w.c, a) }
        }
        run {
            // A request on top (the child may ask; one request waits).
            val waiting = mutableListOf<com.fire17.parentcontrol.core.ChildRequest>()
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID, v2 = true, rulesDevice = object : com.fire17.parentcontrol.core.RulesDevice {
                override fun waitingRequests() = waiting.toList()
            }))
            kid.apps = listOf(AppInfo("com.example.video", "סרטונים"), AppInfo("com.example.math", "משחק חשבון"))
            val c = controller(MemVaultStore(), t)
            val id = runBlocking {
                check(c.setParentName("אמא"))
                val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
                c.renameChild(id, "נועה")
                c.refresh(id)
                val d = c.vault.value.child(id)!!.v2.editBase()!!
                val L = com.fire17.parentcontrol.core.Access.LOCKED
                c.applyRules(id, d.copy(base = com.fire17.parentcontrol.core.Base(L, com.fire17.parentcontrol.core.Calls.ANYONE, listOf(
                    com.fire17.parentcontrol.core.AppCard("com.example.video", L),
                    com.fire17.parentcontrol.core.AppCard("com.example.math", com.fire17.parentcontrol.core.Access.OPEN))),
                    look = d.look.copy(childMayAsk = true)))
                val m = (T0 / 60_000L) * 60_000L
                waiting += com.fire17.parentcontrol.core.ChildRequest("00000000000000a1", com.fire17.parentcontrol.core.RequestKind.APP,
                    pkg = "com.example.video", wantMin = 30, at = m - 4 * 60_000L)
                c.refresh(id)
                id
            }
            shot("home-request", heightDp = 1500, prefix = "parent2") { a -> Shell2(c, a) }
        }
        run {
            // Waiting: "Full" tapped while the phone is off; the strip, the segment's clock. The refresh on open also gets no answer.
            val w = v2Noa()
            w.kid.reachable = false
            runBlocking {
                val ch = w.c.vault.value.child(w.id)!!
                w.c.applyRules(w.id, com.fire17.parentcontrol.parent.logic.RulesPresets.apply(ch.v2.editBase()!!, PolicyDraft(Mode.FULL, emptyList(), ch.v2.editBase()!!.contacts)), ch.v2.editFrom())
            }
            shot("home-waiting", heightDp = 1300, prefix = "parent2") { a -> Shell2(w.c, a) }
        }
        run {
            // The child's phone did not answer the refresh: one muted line, the last state received stays.
            val w = v2Noa()
            w.kid.reachable = false
            shot("home-no-answer", prefix = "parent2") { a -> Shell2(w.c, a) }
        }
        run {
            // Conflict: another parent changed the normal day while this phone's change waited.
            val t = FakeTransport()
            val w = v2Noa(t)
            val otherT = FakeTransport(PARENT_OTHER).also { it.kids[KID_ID] = w.kid }
            val other = controller(MemVaultStore(), otherT)
            runBlocking {
                other.setParentName("אבא")
                val otherId = (other.pair((w.c.addParent(w.id) as com.fire17.parentcontrol.parent.logic.AddParentResult.Code).pairingText) as PairResult.Paired).childId
                other.refresh(otherId)
                w.kid.reachable = false
                val mine = w.c.vault.value.child(w.id)!!.v2.editBase()!!
                w.c.applyRules(w.id, RulesEdit.setMinutes(mine, "com.example.video", 30))
                w.kid.reachable = true
                val theirs = other.vault.value.child(otherId)!!.v2.editBase()!!
                check(other.applyRules(otherId, RulesEdit.setMinutes(theirs, "com.example.video", 90)) == com.fire17.parentcontrol.parent.logic.NetResult.OK)
                check(w.c.refresh(w.id) == com.fire17.parentcontrol.parent.logic.NetResult.CONFLICT)
            }
            shot("home-conflict", heightDp = 1300, prefix = "parent2") { a -> Shell2(w.c, a) }
        }
        run {
            // Empty: no child yet. The mark, one line, one button; the tab bar stays.
            val c = controller(MemVaultStore(), FakeTransport())
            c.setParentName("אבא")
            shot("home-empty", prefix = "parent2") { a -> Shell2(c, a) }
            // Home's empty state → the v2 connect page (its question), as "+" and Settings › connect open it.
            shot("connect-from-home", prefix = "parent2") { a -> Shell2(c, a,
                stack = listOf(com.fire17.parentcontrol.parent.ui2.Route(com.fire17.parentcontrol.parent.ui2.Kind.CONNECT))) }
        }
        run {
            // Two children: the chips (Noa: Partial, Itai: Limited, a change of Itai's waiting).
            val t = FakeTransport()
            val w = v2Noa(t)
            val itai = t.add(FakeKid(KID2_ID, v2 = true))
            val itaiId = runBlocking {
                val id = (w.c.pair(itai.pairingText()) as PairResult.Paired).childId
                w.c.renameChild(id, "איתי")
                w.c.refresh(id)
                w.c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), listOf(Contact("אמא", "050-000-0001"))))
                itai.reachable = false
                w.c.applyChange(id, PolicyDraft(Mode.FULL, emptyList(), listOf(Contact("אמא", "050-000-0001"))))
                id
            }
            check(itaiId.isNotEmpty())
            shot("home-two-children", heightDp = 1300, prefix = "parent2") { a -> Shell2(w.c, a, child = w.id) }
        }
        run {
            // An older kid app (rules v1 only): the modes only, labelled "מצב", and the muted update line.
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID2_ID))
            val c = controller(MemVaultStore(), t)
            runBlocking {
                c.setParentName("אמא")
                val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
                c.renameChild(id, "איתי")
                c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), listOf(Contact("אמא", "050-000-0001"))))
            }
            shot("home-older-kid", prefix = "parent2") { a -> Shell2(c, a) }
            // Its chevron opens the install page in its "update" form (no kid file is carried in a unit test: the fallback line).
            shot("install-update-from-home", prefix = "parent2") { a -> Shell2(c, a,
                stack = listOf(com.fire17.parentcontrol.parent.ui2.Route(com.fire17.parentcontrol.parent.ui2.Kind.INSTALL_UPDATE))) }
        }
        run {
            // Rules root (§5.2, slice 4): a custom day (every other app open, one locked, one with a daily time) and two
            // routines: "שינה" Sun–Thu 21:30–07:00 locks (crosses midnight, continues on the next row) and "סרטים בסופ״ש"
            // Fri–Sat 10:00–12:00 only opens one app (outlined). Now = Wednesday 10:26 (T0): the line on the Wednesday row.
            val w = v2Noa()
            runBlocking {
                var d = w.c.vault.value.child(w.id)!!.v2.editBase()!!
                d = RulesEdit.setOthers(d, com.fire17.parentcontrol.core.Access.OPEN)
                d = RulesEdit.setAccess(d, "com.example.video", com.fire17.parentcontrol.core.Access.LOCKED)
                fun add(f: WindowForm, id: String) { d = WeeklyEdit.upsert(d, (WeeklyEdit.check(d, f, gen = { id }) as WeeklyCheck.Ok).weekly) }
                add(WindowForm(null, "שינה", WeeklyEdit.SCHOOL_DAYS, 21 * 60 + 30, 7 * 60, com.fire17.parentcontrol.core.Access.LOCKED,
                    com.fire17.parentcontrol.core.Calls.PARENTS), "sleep")
                add(WindowForm(null, "סרטים בסופ\"ש", WeeklyEdit.WEEKEND, 10 * 60, 12 * 60, null, null,
                    listOf(com.fire17.parentcontrol.core.AppAccess("com.example.video", com.fire17.parentcontrol.core.Access.OPEN))), "movies")
                check(w.c.applyRules(w.id, d) == com.fire17.parentcontrol.parent.logic.NetResult.OK)
            }
            shot("rules", heightDp = 1100, prefix = "parent2") { a -> Shell2(w.c, a, tab = "A-rules") }
            // Waiting: a third routine added while the phone is off. The line with "cancel the change" is under the strip.
            w.kid.reachable = false
            runBlocking {
                val ch = w.c.vault.value.child(w.id)!!
                var d = ch.v2.editBase()!!
                d = WeeklyEdit.upsert(d, (WeeklyEdit.check(d, WindowForm(null, "שיעורי בית", WeeklyEdit.SCHOOL_DAYS, 16 * 60, 18 * 60,
                    com.fire17.parentcontrol.core.Access.LOCKED, null), gen = { "homework" }) as WeeklyCheck.Ok).weekly)
                w.c.applyRules(w.id, d, ch.v2.editFrom())
                check(w.c.vault.value.child(w.id)!!.v2.pending != null)
            }
            shot("rules-waiting", heightDp = 1300, prefix = "parent2") { a -> Shell2(w.c, a, tab = "A-rules") }
        }
        run {
            // Rules with no child: one line.
            val c = controller(MemVaultStore(), FakeTransport())
            c.setParentName("אבא")
            shot("rules-empty", prefix = "parent2") { a -> Shell2(c, a, tab = "A-rules") }
        }
        run {
            // Rules for an older kid app (rules v1 only): the "choose apps" door, and the update line instead of the week.
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID2_ID))
            val c = controller(MemVaultStore(), t)
            runBlocking {
                c.setParentName("אמא")
                val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
                c.renameChild(id, "איתי")
                c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), listOf(Contact("אמא", "050-000-0001"))))
            }
            shot("rules-older-kid", prefix = "parent2") { a -> Shell2(c, a, tab = "A-rules") }
        }
        run {
            // Rules and Settings roots, and one child's settings page.
            val w = v2Noa()
            // Rules root (slice 4) with no routine yet: the summary (Partial), "no set times yet", "add a routine".
            shot("rules-no-routines", prefix = "parent2") { a -> Shell2(w.c, a, tab = "A-rules") }
            shot("settings", prefix = "parent2") { a -> Shell2(w.c, a, tab = "A-settings") }
            shot("settings-child", heightDp = 1200, prefix = "parent2") { a -> Shell2(w.c, a, tab = "A-settings",
                stack = listOf(com.fire17.parentcontrol.parent.ui2.Route(com.fire17.parentcontrol.parent.ui2.Kind.CHILD, w.id))) }
            // The watch / one-tap page (ui2/WatchPage.kt), as it opens: the switch OFF (its default). The page reads its
            // own small files in this phone's files dir; none exist here, so this IS the default state.
            val watch = listOf(com.fire17.parentcontrol.parent.ui2.Route(com.fire17.parentcontrol.parent.ui2.Kind.WATCH))
            shot("watch-off", heightDp = 1100, prefix = "parent2") { a -> Shell2(w.c, a, tab = "A-settings", stack = watch) }
            // The same page with one-tap ON and the default buttons (the files are written before it is drawn and removed
            // right after, so every other picture keeps the default OFF).
            shot("watch-on", heightDp = 1300, prefix = "parent2") { a ->
                androidx.compose.runtime.remember { com.fire17.parentcontrol.parent.android.OneTapPrefs.setOn(a, true) }
                Shell2(w.c, a, tab = "A-settings", stack = watch) }
            org.robolectric.RuntimeEnvironment.getApplication().let { app ->
                com.fire17.parentcontrol.parent.android.OneTapPrefs.setOn(app, false)
                com.fire17.parentcontrol.parent.android.OneTapPrefs.clearOffOwed(app)
            }
        }
        // ---- band B (§4.8): the setup card. Its flags live in this phone's files dir (guide-<id>.flag); each picture
        // writes them at its first composition, so light and dark start from the same state.
        fun guided(a: ComponentActivity, id: String, f: com.fire17.parentcontrol.parent.logic.GuideFlags) {
            val st = com.fire17.parentcontrol.parent.android.GuideFlag.store(a.applicationContext)
            if (f == com.fire17.parentcontrol.parent.logic.GuideFlags.NONE) st.delete(id) else st.write(id, f.encode())
        }
        run {
            // 0 of 5, and G3's "something is missing" form: Partial with no home-screen role, no parents' number.
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID, v2 = true))
            kid.health = Health(defaultHome = false, usageAccess = true, overlay = true, notifications = true, batteryExempt = true, callRedirection = true)
            kid.apps = listOf(AppInfo("com.example.math", "משחק חשבון"), AppInfo("com.example.books", "ספריה"))
            val c = controller(MemVaultStore(), t)
            val id = runBlocking {
                c.setParentName("אמא")
                val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
                c.renameChild(id, "נועה")
                c.refresh(id)
                var d = c.vault.value.child(id)!!.v2.editBase()!!
                d = RulesEdit.setOthers(d, com.fire17.parentcontrol.core.Access.LOCKED)
                d = RulesEdit.setAccess(d, "com.example.math", com.fire17.parentcontrol.core.Access.OPEN)
                check(c.applyRules(id, d) == com.fire17.parentcontrol.parent.logic.NetResult.OK)
                id
            }
            shot("guide-0-missing", heightDp = 1300, prefix = "parent2") { a ->
                androidx.compose.runtime.remember { guided(a, id, com.fire17.parentcontrol.parent.logic.GuideFlags.NONE) }; Shell2(c, a) }
        }
        run {
            val w = v2Noa()
            val none = com.fire17.parentcontrol.parent.logic.GuideFlags.NONE
            // 2 of 5: the phone is ready and a parents' number is in the rules; "first try" is next.
            shot("guide-2", heightDp = 1300, prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, none) }; Shell2(w.c, a) }
            // 5 of 5: "setup complete" shows once (this visit); the card is gone.
            shot("guide-5", prefix = "parent2") { a ->
                androidx.compose.runtime.remember { guided(a, w.id, com.fire17.parentcontrol.parent.logic.GuideFlags(tried = true, day = true, pin = true)) }
                Shell2(w.c, a) }
            // 4 of 5, out of order (the day and the code done, "first try" still open).
            shot("guide-4", heightDp = 1300, prefix = "parent2") { a ->
                androidx.compose.runtime.remember { guided(a, w.id, com.fire17.parentcontrol.parent.logic.GuideFlags(day = true, pin = true)) }
                Shell2(w.c, a) }
            // Hidden: Home without the card, and the one row at the top of the child's settings page.
            val hidden = com.fire17.parentcontrol.parent.logic.GuideFlags(hidden = true)
            shot("guide-hidden-home", prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, hidden) }; Shell2(w.c, a) }
            shot("guide-hidden-row", heightDp = 1200, prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, hidden) }
                Shell2(w.c, a, tab = "A-settings", stack = listOf(com.fire17.parentcontrol.parent.ui2.Route(com.fire17.parentcontrol.parent.ui2.Kind.CHILD, w.id))) }
            // A-guide-day: the normal-day sheet over Home.
            shot("guide-day-sheet", prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, none) }; Shell2(w.c, a, daySheet = w.id) }
            // ---- slice 3: the "just for now" sheets (with the card hidden so the sheet's top shows Home's state).
            val off = com.fire17.parentcontrol.parent.logic.GuideFlags(hidden = true)
            for (k in listOf("LOCK", "CALLS", "OPEN"))
                shot("now-sheet-${k.lowercase()}", prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, off) }
                    Shell2(w.c, a, nowSheet = "$k|${w.id}") }
            shot("now-sheet-lock-later", prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, off) }
                Shell2(w.c, a, nowSheet = "LOCK|${w.id}|later") }
            // The quiet day: tiles, no H7.
            shot("now-quiet", prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, off) }; Shell2(w.c, a) }
            // Not quiet: scheduled for later (H7 shows it, "מתוכנן").
            runBlocking {
                val rules = w.c.vault.value.child(w.id)!!.v2.known!!.rules
                check(w.c.actLater(w.id, com.fire17.parentcontrol.parent.logic.LaterEdit.begin(com.fire17.parentcontrol.parent.logic.LaterKind.LOCK, rules, T0), "נעילה מתוכננת")
                    == com.fire17.parentcontrol.parent.logic.NetResult.OK)
            }
            shot("now-scheduled", heightDp = 1300, prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, off) }; Shell2(w.c, a) }
            // Not quiet: an act on its way (the phone is off).
            runBlocking {
                w.c.act(w.id, com.fire17.parentcontrol.parent.logic.NowAction.End(w.c.vault.value.child(w.id)!!.v2.known!!.rules.once.single().id))
                w.kid.reachable = false
                w.c.act(w.id, com.fire17.parentcontrol.parent.logic.NowAction.LockAll("נעול עכשיו", forMin = 30))
            }
            shot("now-on-its-way", heightDp = 1300, prefix = "parent2") { a -> androidx.compose.runtime.remember { guided(a, w.id, off) }; Shell2(w.c, a) }
            // Leave no flag behind for later pictures (the controllers reuse child ids).
            com.fire17.parentcontrol.parent.android.GuideFlag.store(RuntimeEnvironment.getApplication()).delete(w.id)
        }
    }

    // ------------------------------------------------------------ parent v2: the first run (ui2/onboarding)
    // Its own method: these pages take every state as a parameter (no LaunchedEffect), so they draw in any test.

    @Test fun firstRun() {
        val ob = "parent2-first"
        // Pictures of the first run are taken in inspection mode: spinners stand still (see onboarding Working()).
        fun still(content: @Composable () -> Unit): @Composable (ComponentActivity) -> Unit = {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) { content() }
        }
        for ((p, n) in listOf(0f to "000", 0.35f to "035", 0.60f to "060", 1f to "100")) {
            shot("welcome-$n", prefix = ob) { WelcomeStep(progress = p, onSkipToEnd = {}, onStart = {}) }
        }
        shot("welcome-100-short", heightDp = 640, prefix = ob) { WelcomeStep(progress = 1f, onSkipToEnd = {}, onStart = {}) }
        shot("signin", prefix = ob) { SignInStep(notYet = false, onAccount = {}, onContinue = {}) }
        shot("signin-not-yet", prefix = ob) { SignInStep(notYet = true, onAccount = {}, onContinue = {}) }
        shot("name-empty", prefix = ob) { NameStep(name = "", invalid = false, showDots = true, onName = {}, onContinue = {}) }
        shot("name-chip", prefix = ob) { NameStep(name = "אמא", invalid = false, showDots = true, onName = {}, onContinue = {}) }
        val perms = listOf(
            "pending" to PermsState(),
            "notif-allowed" to PermsState(NotifAnswer.ALLOWED, LockAnswer.PENDING, current = 1),
            "notif-refused" to PermsState(NotifAnswer.REFUSED, LockAnswer.PENDING, current = 1),
            "lock-cancelled" to PermsState(NotifAnswer.ALLOWED, LockAnswer.CANCELLED, current = null),
            "no-lock" to PermsState(NotifAnswer.REFUSED, LockAnswer.NO_LOCK, current = null),
            "all-good" to PermsState(NotifAnswer.ALLOWED, LockAnswer.ON, current = null),
        )
        for ((n, st) in perms) shot("perms-$n", prefix = ob) {
            PermsStep(st, continueEnabled = st.notifDone && st.lockDone, onRetryLock = {}, onContinue = {}, onSkip = {})
        }
        val scannedText = "pcontrol:1:placeholder"
        val conns = listOf(
            "before" to ConnectState(),
            "field" to ConnectState(fieldOpen = true),
            "scanned" to ConnectState(text = scannedText, scanned = true),
            "working" to ConnectState(text = scannedText, scanned = true, busy = true),
            "failure" to ConnectState(text = scannedText, fieldOpen = true, failure = R.string.pair_fail_UNREACHABLE),
            "no-camera" to ConnectState(cameraMissing = true),
        )
        for ((n, st) in conns) shot("connect-$n", prefix = ob, content = still {
            ConnectStep(st, later = true, onText = {}, onPaste = {}, onOpenField = {}, onCamera = {}, onConnect = {}, onLater = {})
        })
        // "connected": what a real pairing with a fake phone returns (its name, its mode, its setup health).
        fun paired(health: Health, mode: Mode?): ConnectedInfo = runBlocking {
            val t = FakeTransport()
            val kid = t.add(FakeKid(KID_ID))
            kid.health = health
            val c = controller(MemVaultStore(), t)
            check(c.setParentName("אמא"))
            connectedInfo(c, c.pair(kid.pairingText()) as PairResult.Paired)
        }
        val healthy = paired(Health(true, true, true, true, true, true), Mode.FULL)
        shot("connected-healthy", prefix = ob) { ConnectedStep(healthy, name = healthy.deviceName, nameInvalid = false, ring = 1f, onName = {}, onHome = {}) }
        val missing = paired(Health(defaultHome = false, usageAccess = false, overlay = true, notifications = true, batteryExempt = false, callRedirection = false), Mode.FULL)
        shot("connected-missing", prefix = ob) { ConnectedStep(missing, name = "נועה", nameInvalid = false, ring = 1f, onName = {}, onHome = {}) }
        shot("connected-ring-half", prefix = ob) { ConnectedStep(healthy, name = healthy.deviceName, nameInvalid = false, ring = 0.36f, onName = {}, onHome = {}) }
        shot("connect-ask", prefix = ob) { ConnectAskStep(later = true, onYes = {}, onNotYet = {}, onPastedText = {}, onLater = {}) }
        val carried = com.fire17.parentcontrol.parent.logic.KidApp("0.9.3", 27_565_093L)
        shot("install-carried", heightDp = 1000, prefix = ob) { InstallStep(InstallState(app = carried, loaded = true), forUpdate = false, onBack = {}, onShare = {}, onInstalled = {}) }
        shot("install-sent", heightDp = 1000, prefix = ob) { InstallStep(InstallState(app = carried, loaded = true, shared = true), forUpdate = false, onBack = {}, onShare = {}, onInstalled = {}) }
        shot("install-none", prefix = ob) { InstallStep(InstallState(app = null, loaded = true), forUpdate = false, onBack = {}, onShare = {}, onInstalled = {}) }
        shot("install-update", heightDp = 1000, prefix = ob) { InstallStep(InstallState(app = carried, loaded = true), forUpdate = true, onBack = {}, onShare = {}, onInstalled = {}) }
        shot("tryit", heightDp = 400, prefix = ob) { com.fire17.parentcontrol.parent.ui.Page { TryItCard(rulesV2 = true, onDismiss = {}); TryItCard(rulesV2 = false, onDismiss = {}) } }
        genie()
    }

    // ------------------------------------------------------------ parent v2: the Genie link page (genie/GeniePage.kt)
    // Stateless view from an invented state: an invented code and Genie id, three invented log rows. No prefs, no link.
    private fun genie() {
        val g = "parent2-genie"
        val at = T0 - 3 * 3600_000L
        fun set(t: Long, action: String, slot: Int?, outcome: String) = org.json.JSONObject().put("t", t).put("by", "genie")
            .put("cmd", "set").put("action", action).put("slot", slot ?: org.json.JSONObject.NULL).put("outcome", outcome)
        val rows = listOf(   // newest first, as the page shows them
            set(T0 - 5 * 60_000L, "END_LOCK", 1, "SENT"),
            set(T0 - 65 * 60_000L, "LOCK_ALL", null, "WAITING"),
            org.json.JSONObject().put("t", at).put("by", "link").put("event", "paired"),
        )
        val base = com.fire17.parentcontrol.parent.genie.GenieViewState(on = false, bound = false, genie = null, pairedAt = 0L,
            online = false, code = "", rows = emptyList())
        fun page(s: com.fire17.parentcontrol.parent.genie.GenieViewState): @Composable (ComponentActivity) -> Unit = {
            com.fire17.parentcontrol.parent.ui2.ParentThemeV2 {
                com.fire17.parentcontrol.parent.genie.GenieView(s, onBack = {}, onSwitch = {}, onShare = {}, onForget = {})
            }
        }
        shot("off", prefix = g, content = page(base))
        shot("pairing", prefix = g, content = page(base.copy(on = true, code = "K7MPQ2")))
        shot("paired", prefix = g, content = page(base.copy(on = true, bound = true, genie = "agent:parentcontrol", pairedAt = at, online = true)))
        shot("log", heightDp = 1000, prefix = g, content = page(base.copy(on = true, bound = true, genie = "agent:parentcontrol",
            pairedAt = at, online = true, rows = rows)))
    }
}
