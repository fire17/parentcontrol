package com.fire17.parentcontrol.kid

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import com.fire17.parentcontrol.kid.logic.PermPlan.Perm as SetupPerm
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.KidOptsPatch
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.kid.logic.AskCard
import com.fire17.parentcontrol.kid.logic.BlockReason
import com.fire17.parentcontrol.kid.logic.LauncherLayout
import com.fire17.parentcontrol.kid.logic.Why
import com.fire17.parentcontrol.kid.ui.KidScreen
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * PNGs of what the CHILD sees, drawn on the Mac by Robolectric's native graphics (no device):
 * the block card (the real HomeActivity, every reason and every "ask permission" state), the
 * launcher, the parent-switch cards and "what your parent can see".
 * Placeholder data only: invented apps (coloured squares as icons), invented parents and numbers.
 *
 * Off by default. Regenerate: bin/gb.sh kidshots-N --offline --continue :kid:testDebugUnitTest -Pshots --tests '*ShotsTest*'
 * Output: notes/verify/shots/kid-<screen>.png (1080 px wide). Dialogs are separate windows: not captured.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "iw-rIL-w360dp-h800dp-xxhdpi")
class KidShotsTest {
    private val outDir = File(System.getProperty("pc.shots.dir") ?: "build/shots")

    @Before fun onlyWhenAsked() {
        assumeTrue("screenshots only with -Pshots", System.getProperty("pc.shots") == "true")
        outDir.mkdirs()
    }

    // ------------------------------------------------------------ capture

    private fun idle(ms: Long = 2000) {
        val looper = shadowOf(Looper.getMainLooper())
        var left = ms
        while (left > 0) { looper.idleFor(Duration.ofMillis(50)); left -= 50 }
        looper.idle()
    }

    private val HE = "iw-rIL-ldrtl"
    private val EN = "en-rUS-ldltr"

    private fun capture(name: String, locale: String, heightDp: Int, start: () -> ActivityController<out ComponentActivity>) {
        RuntimeEnvironment.setQualifiers("+$locale-h${heightDp}dp")
        val ctl = start()
        val act = ctl.get()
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
        val f = File(outDir, "kid-$name.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val colors = HashSet<Int>()
        for (y in 0 until bmp.height step 7) for (x in 0 until bmp.width step 7) colors += bmp.getPixel(x, y)
        val rtl = act.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        println("SHOT ${f.name} ${bmp.width}x${bmp.height} via=$how colors=${colors.size} rtl=$rtl locale=${act.resources.configuration.locales[0]}")
        ctl.pause().stop().destroy()
    }

    /** Any composable, inside the kid theme. */
    private fun shot(name: String, locale: String = HE, heightDp: Int = 800, content: @Composable () -> Unit) =
        capture(name, locale, heightDp) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().also { c ->
                c.get().setContent { KidTheme { content() } }
            }
        }

    /** The REAL block card: HomeActivity started the way the guard starts it (EXTRA_BLOCKED). */
    private fun blockShot(name: String, locale: String = HE) = capture(name, locale, 800) {
        val i = Intent(app, HomeActivity::class.java).putExtra(HomeActivity.EXTRA_BLOCKED, true)
        Robolectric.buildActivity(HomeActivity::class.java, i).setup()
    }

    // ------------------------------------------------------------ placeholder world

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val kid: Kid get() = Kid.get(app)

    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val now = at(2, 15, 10)

    private val blocked = "com.example.video" // "סרטונים": the app the card covers (must NEVER appear on it)
    private val parents = listOf(Contact("אמא", "050-000-0001"), Contact("אבא", "050-000-0002"))

    /** An invented parent node id (syntax only: 16+ letters/digits). Pinned as "אמא" once the phone is paired. */
    private val momId = "aaaa1111bbbb2222cccc3333"

    /**
     * v2 rules: everything locked except two apps; the parents' buttons; asking on or off. Stamped with the
     * FIXED time [now] (the card's "since" line), set by [momId] once paired, else by nobody (unpaired).
     */
    private fun setRules(mayAsk: Boolean, paired: Boolean = true) {
        val base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.example.math", Access.OPEN), AppCard("com.example.draw", Access.OPEN)))
        val r = kid.rules.setRules(kid.rules.current().baseRev, PassiveRules(contacts = parents, base = base, look = Look(childMayAsk = mayAsk)),
            if (paired) momId else "", now, kid.alwaysAllowed())
        check(r.applied) { "rules not stored" }
        kid.changed()
    }

    private fun reason(why: Why, name: String?, until: Long?) {
        kid.setBlock(BlockReason(why, name, until, zone, now), blocked)
        kid.changed()
    }

    /** Two pictures this run wrote, compared on every 5th pixel: the same when under 0.2% of them differ. */
    private fun samePicture(a: String, b: String): Boolean {
        val x = android.graphics.BitmapFactory.decodeFile(File(outDir, "kid-$a.png").path)
        val y = android.graphics.BitmapFactory.decodeFile(File(outDir, "kid-$b.png").path)
        if (x.width != y.width || x.height != y.height) return false
        var n = 0
        var d = 0
        for (yy in 0 until x.height step 5) for (xx in 0 until x.width step 5) { n++; if (x.getPixel(xx, yy) != y.getPixel(xx, yy)) d++ }
        println("SAME $a vs $b: $d of $n sampled pixels differ")
        return d * 500 < n
    }

    private fun icon(color: Int) = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also {
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        Canvas(it).drawRoundRect(8f, 8f, 136f, 136f, 36f, 36f, p)
    }.asImageBitmap()

    // ------------------------------------------------------------ screens
    //
    // ONE test method on purpose (parent ShotsTest, shots-5/6/7: LaunchedEffects ran only in the
    // first test of the JVM). The Kid object is process-wide, so the order below matters.

    @Test fun allShots() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f) // still sky

        // ---- 3. parent switches (PinScreen: unpaired phone = switches open, no PIN asked) ----------
        shot("settings-default", heightDp = 2600) { PinScreen(onDone = {}) }
        check(kid.setBlockSwitcher(true) && kid.setBlockReasons(false) && kid.setTimerWarnings(false) && kid.setShowAlerts(true))
        shot("settings-switched", heightDp = 2600) { PinScreen(onDone = {}) }

        // ---- 4. what the parent can see ------------------------------------------------------------
        shot("privacy", heightDp = 5600) { PrivacyScreen(onBack = {}) }
        shot("privacy-top") { PrivacyScreen(onBack = {}) }

        // ---- 0.9.4: the REAL home screen (HomeActivity → LauncherHome) on an UNPAIRED phone: the "connect a
        // parent's phone" card above the launcher. Invented apps are registered with the package manager so the
        // grid under the card is filled the way a phone's would be. Names: kid-connect-*.png.
        fakeApps(listOf(
            "com.example.math" to "משחק חשבון", "com.example.draw" to "צייר לי", "com.example.app2" to "ספריה",
            "com.example.app3" to "מוזיקה", "com.example.app4" to "מפות", "com.example.app5" to "מצלמה",
            "com.example.app6" to "שעון מעורר", "com.example.app7" to "מזג אוויר", "com.example.app8" to "ציורים",
        ))
        // ---- 0.9.5 first setup. The REAL HomeActivity on a never-set-up, unconnected phone opens on hello by itself.
        println("FIRST autoStart=${com.fire17.parentcontrol.kid.logic.FirstSetup.autoStart(kid.isPaired(), com.fire17.parentcontrol.kid.ui2.SetupRun.done(app))}")
        homeShot("first-hello-real")
        // Every look, hello and the code page, 800 and 640. PLACEHOLDER code + node id only (cleared after).
        kid.codes.save("ABCDEF")
        setNodeId("aaaa1111bbbb2222cccc3333")
        for (id in com.fire17.parentcontrol.kid.ui.KidStyles.ALL.map { it.id }) {
            setUnpairedLook(id)
            for (h in listOf(800, 640)) {
                val sfx = if (h == 800) "" else "-640"
                shot("first-hello-$id$sfx", heightDp = h) { firstPage(com.fire17.parentcontrol.kid.logic.FirstSetup.Step.HELLO) }
                shot("first-code-$id$sfx", heightDp = h) { firstPage(com.fire17.parentcontrol.kid.logic.FirstSetup.Step.CODE) }
            }
        }
        setUnpairedLook("default")
        shot("first-hello-default-en", EN) { firstPage(com.fire17.parentcontrol.kid.logic.FirstSetup.Step.HELLO) }
        shot("first-code-default-en", EN) { firstPage(com.fire17.parentcontrol.kid.logic.FirstSetup.Step.CODE) }
        kid.codes.save(null)
        setNodeId(null)
        // "not now": from here the flag says dismissed, so the real home screen shows (with the connect card).
        com.fire17.parentcontrol.kid.ui2.SetupRun.markDone(app)

        println("CONNECT unpaired isPaired=${kid.isPaired()} visible=${com.fire17.parentcontrol.kid.logic.ConnectCard.visible(kid.isPaired())}")
        homeShot("connect-home-default")                    // no rules at all: a phone fresh out of the box
        homeShot("connect-home-default-640", heightDp = 640) // the smallest screen this test uses
        homeShot("connect-home-default-en", EN)
        setUnpairedLook("light")
        println("CONNECT look=${com.fire17.parentcontrol.kid.ui.KidStyles.current.id}")
        homeShot("connect-home-light")
        homeShot("connect-home-light-640", heightDp = 640)
        // The setup screen after the card's tap, unpaired: QR + code + Copy + the new hint line. PLACEHOLDERS only:
        // an invented code and an invented node id (the transport is not running here); both cleared right after.
        kid.codes.save("ABCDEF")
        setNodeId("aaaa1111bbbb2222cccc3333")
        shot("connect-setup-light", heightDp = 1500) { SetupScreen(onBack = {}, onPin = {}) }
        setUnpairedLook("default")
        shot("connect-setup-default", heightDp = 1500) { SetupScreen(onBack = {}, onPin = {}) }
        shot("connect-setup-default-en", EN, heightDp = 1500) { SetupScreen(onBack = {}, onPin = {}) }
        shot("connect-setup-default-top") { SetupScreen(onBack = {}, onPin = {}) } // what the first 800dp show
        kid.codes.save(null)
        setNodeId(null)

        // ---- 1. block card. First the one UNPAIRED picture (no parent yet: "not paired with a parent yet").
        check(kid.setBlockReasons(true) && kid.setBlockSwitcher(false) && kid.setTimerWarnings(true) && kid.setShowAlerts(false))
        setRules(mayAsk = false, paired = false)
        reason(Why.WINDOW, "שיעורי בית", at(2, 18))
        blockShot("block-unpaired")

        // From here a PAIRED phone: parent "אמא" pinned, the rules set by her at the fixed time.
        kid.parents.pin(PinnedParent(momId, "אמא", now))
        setRules(mayAsk = false)
        println("PAIRED isPaired=${kid.isPaired()} whoSet=${kid.whoSet()}")
        // 0.9.4: the same real home screen, PAIRED: no card (compare with kid-connect-home-default.png).
        println("CONNECT paired isPaired=${kid.isPaired()} visible=${com.fire17.parentcontrol.kid.logic.ConnectCard.visible(kid.isPaired())}")
        // 0.9.5 "connected" page (the name is the invented "אמא" pinned above), and the paired real home: no setup.
        shot("first-connected-default") { firstPage(com.fire17.parentcontrol.kid.logic.FirstSetup.Step.CONNECTED) }
        shot("first-connected-default-en", EN) { firstPage(com.fire17.parentcontrol.kid.logic.FirstSetup.Step.CONNECTED) }
        // 0.9.6 slice 2: each permission page drawn from fixed inputs (no live state), plus the blocked line,
        // "ניתן", the optional page and "ready" with two skipped steps.
        run {
            val plan = listOf(SetupPerm.NOTIFICATIONS, SetupPerm.HOME, SetupPerm.USAGE, SetupPerm.ASSISTANT, SetupPerm.CALL_FILTER)
            fun ask(p: SetupPerm, n: Int, total: Int, blocked: Boolean = false, granted: Boolean = false): @Composable () -> Unit = {
                com.fire17.parentcontrol.kid.ui2.AskPage(com.fire17.parentcontrol.kid.logic.PermFlow.Page.Ask(p, n, total), granted, blocked, onSkip = {}, onWithoutAssistant = {})
            }
            plan.forEachIndexed { i, p -> shot("first-perm-${p.name.lowercase()}", heightDp = 1000, content = ask(p, i + 1, plan.size)) }
            shot("first-perm-overlay", content = ask(SetupPerm.OVERLAY, 4, 6))
            shot("first-perm-battery", content = ask(SetupPerm.BATTERY, 5, 6))
            shot("first-perm-assistant-640", heightDp = 640, content = ask(SetupPerm.ASSISTANT, 4, 5))
            shot("first-perm-usage-800", content = ask(SetupPerm.USAGE, 3, 5))
            shot("first-perm-usage-640", heightDp = 640, content = ask(SetupPerm.USAGE, 3, 5))
            shot("first-perm-usage-blocked", heightDp = 1000, content = ask(SetupPerm.USAGE, 3, 5, blocked = true))
            shot("first-perm-home-granted", content = ask(SetupPerm.HOME, 2, 5, granted = true))
            shot("first-perm-usage-en", EN, heightDp = 1000, content = ask(SetupPerm.USAGE, 3, 5))
            shot("first-perm-assistant-en", EN, heightDp = 1000, content = ask(SetupPerm.ASSISTANT, 4, 5))
            shot("first-perm-optional") { com.fire17.parentcontrol.kid.ui2.OptionalPage(callPhone = true, notifHide = false, blocked = false, onContinue = {}) }
            shot("first-perm-optional-en", EN) { com.fire17.parentcontrol.kid.ui2.OptionalPage(callPhone = false, notifHide = false, blocked = false, onContinue = {}) }
            val skipped = com.fire17.parentcontrol.kid.logic.PermFlow(plan, plan.size, listOf(SetupPerm.HOME, SetupPerm.CALL_FILTER), optionalDone = true).save()
            shot("first-ready-default") { com.fire17.parentcontrol.kid.ui2.ReadyPage(skipped, onHome = {}) }
            shot("first-ready-default-en", EN) { com.fire17.parentcontrol.kid.ui2.ReadyPage(skipped, onHome = {}) }
            shot("first-ready-none") { com.fire17.parentcontrol.kid.ui2.ReadyPage(null, onHome = {}) }
            // the same pages in the light look (the parent's StylePick), then the rules exactly as before
            setStyle("light", mayAsk = false)
            shot("first-perm-usage-light", content = ask(SetupPerm.USAGE, 3, 5))
            shot("first-perm-usage-light-640", heightDp = 640, content = ask(SetupPerm.USAGE, 3, 5))
            shot("first-perm-assistant-light-640", heightDp = 640, content = ask(SetupPerm.ASSISTANT, 4, 5))
            shot("first-perm-usage-blocked-light", content = ask(SetupPerm.USAGE, 3, 5, blocked = true))
            shot("first-ready-light") { com.fire17.parentcontrol.kid.ui2.ReadyPage(skipped, onHome = {}) }
            setRules(mayAsk = false)
        }
        homeShot("connect-home-paired")
        homeShot("connect-home-paired-640", heightDp = 640)

        // reasons switch OFF → the plain title. Paired: the parent's own opts path (set_opts), no PIN screen.
        kid.opts.setOpts(KidOptsPatch(blockReasons = false))
        blockShot("block-switch-off")
        kid.opts.setOpts(KidOptsPatch(blockReasons = true))

        // reasons switch ON, each kind
        kid.setBlock(null, blocked); kid.changed()
        blockShot("block-plain")
        reason(Why.WINDOW, "שיעורי בית", at(2, 18))
        blockShot("block-window-until")
        reason(Why.WINDOW, "ארוחת ערב", null)
        blockShot("block-window")
        reason(Why.TIME_UP, null, at(3, 6))
        blockShot("block-timeup-tomorrow")
        reason(Why.TIME_UP, null, at(2, 17, 30))
        blockShot("block-timeup-today")
        reason(Why.TIME_UP, null, null)
        blockShot("block-timeup-parent")

        // ---- 1b. asking allowed: the full card with the ask section ---------------------------------
        setRules(mayAsk = true)
        reason(Why.WINDOW, "שיעורי בית", at(2, 18))
        println("ASKCARD canAsk=${kid.askCard(blocked)}")
        blockShot("block-ask")
        blockShot("block-ask-en", EN)
        val sent = kid.ask.submit(blocked, 30)
        kid.changed()
        println("ASKCARD after submit=$sent card=${kid.askCard(blocked)}")
        blockShot("block-ask-sent")

        // ---- 1d. NEW (cards): the parent's own text on the block card (card msg), as written, under the reason.
        kid.setBlock(BlockReason(Why.LOCKED, null, null, zone, now, msg = "אחרי שיעורי הבית אפשר לשחק"), blocked); kid.changed()
        blockShot("cards-block-msg-short")
        // the worst case: 120 characters (the cap), capped on the card at 4 lines so no button moves off screen
        val long = "אחרי שיעורי הבית ואחרי שמסדרים את החדר אפשר לשחק חצי שעה, ואם יש שאלה פשוט מתקשרים לאמא או לאבא ומדברים על זה ביחד בערב."
        check(long.length == 120) { "long text is ${long.length}" }
        kid.setBlock(BlockReason(Why.LOCKED, null, null, zone, now, msg = long), blocked); kid.changed()
        blockShot("cards-block-msg")
        blockShot("cards-block-msg-en", EN)

        // ---- 1e. the card is ALREADY up for one app and the guard blocks another (review, 3 Dec): it must show
        // the second app's text. No Kid.changed() here on purpose: the guard does not call it either.
        val noteA = "קודם שיעורי בית"
        val noteB = "רק אחרי ארוחת הערב"
        kid.setBlock(BlockReason(Why.LOCKED, null, null, zone, now, msg = noteA), blocked)
        blockShot("block-first")
        kid.setBlock(BlockReason(Why.LOCKED, null, null, zone, now, msg = noteB), blocked)
        blockShot("block-second-expected")
        capture("block-second", HE, 800) {
            kid.setBlock(BlockReason(Why.LOCKED, null, null, zone, now, msg = noteA), blocked)
            val first = Intent(app, HomeActivity::class.java).putExtra(HomeActivity.EXTRA_BLOCKED, true)
            Robolectric.buildActivity(HomeActivity::class.java, first).setup().also { c ->
                idle()
                kid.setBlock(BlockReason(Why.LOCKED, null, null, zone, now, msg = noteB), blocked)
                c.newIntent(Intent(app, HomeActivity::class.java).putExtra(HomeActivity.EXTRA_BLOCKED, true))
            }
        }
        check(!samePicture("block-first", "block-second-expected")) { "the two notes must draw differently, or this check proves nothing" }
        check(samePicture("block-second", "block-second-expected")) { "a block card already on screen kept the previous app's text" }

        // ---- 1c. every ask state, drawn directly (AskView is stateless) ----------------------------
        val clock: (Long) -> String = { "17:40" }
        fun ask(name: String, card: AskCard, choosing: Boolean = false, failed: Boolean = false) =
            shot("ask-$name") { KidScreen(mode = Mode.PARTIAL, scroll = false) { AskView(card, choosing, failed, clock, {}, {}) } }
        ask("button", AskCard.CanAsk)
        ask("choose", AskCard.CanAsk, choosing = true)
        ask("sent", AskCard.Waiting(noAnswerYet = false))
        ask("no-answer", AskCard.Waiting(noAnswerYet = true))
        ask("later", AskCard.Later(at(2, 17, 40)))
        ask("full", AskCard.Full)
        ask("failed", AskCard.CanAsk, failed = true)

        // ---- 2. the launcher (stateless), partial mode ---------------------------------------------
        val names = listOf("משחק חשבון", "צייר לי", "ספריה", "מוזיקה", "מפות", "מצלמה", "שעון מעורר", "מזג אוויר", "סרטונים", "טלפון")
        val hues = intArrayOf(0xFF0B7A5E.toInt(), 0xFF9A5C00.toInt(), 0xFF5B3FD1.toInt(), 0xFFB3261E.toInt(), 0xFF1E6BB3.toInt())
        val apps = names.mapIndexed { i, n ->
            LauncherApp(if (i == names.lastIndex) "com.example.dialer" else "com.example.app$i", n, icon(hues[i % hues.size]))
        }
        val data = LauncherData(Mode.PARTIAL, "מצב: חלקי", "נקבע ע״י אמא", false, parents)
        val noop = LauncherActions({}, {}, {}, {}, {}, {}, {}, {}, {})
        val home = LauncherLayout.default().forDisplay(apps.map { it.pkg }, setOf("com.example.dialer"))
        shot("launcher-home") {
            KidScreen(mode = Mode.PARTIAL, scroll = false) {
                Launcher(home, apps.associateBy { it.pkg }, data, false, LauncherMenu.NONE, noop, Modifier.weight(1f))
            }
        }

        // NEW (cards): one locked app the parent shows "always": same icon, same place, dimmed.
        // "משחק חשבון" (index 0, on the first page) is the dimmed one.
        val dimApps = apps.mapIndexed { i, a -> if (i == 0) LauncherApp(a.pkg, a.label, a.icon, dimmed = true) else a }
        shot("cards-launcher-dimmed") {
            KidScreen(mode = Mode.PARTIAL, scroll = false) {
                Launcher(home, dimApps.associateBy { it.pkg }, data, false, LauncherMenu.NONE, noop, Modifier.weight(1f))
            }
        }

        // ---- 6. every look (Styles.kt), switched the way the parent does it: stored rules with look.style ------
        // The block card is the REAL HomeActivity; the switch happens through Kid.changed() (KidTheme follows it).
        // Placeholder data only. Names: kid-style-<id>-<screen>.png. "default" is drawn too, for comparison.
        kid.device.storePinHash(com.fire17.parentcontrol.core.PinHash.hash("2468", iterations = com.fire17.parentcontrol.core.PinHash.MIN_ITERATIONS))
        for (id in com.fire17.parentcontrol.kid.ui.KidStyles.ALL.map { it.id }) {
            setStyle(id, mayAsk = true)
            println("STYLE $id current=${com.fire17.parentcontrol.kid.ui.KidStyles.current.id}")
            shot("style-$id-launcher") {
                KidScreen(mode = Mode.PARTIAL, scroll = false) {
                    Launcher(home, apps.associateBy { it.pkg }, data, false, LauncherMenu.NONE, noop, Modifier.weight(1f))
                }
            }
            shot("style-$id-launcher-full") {
                KidScreen(mode = Mode.FULL, scroll = false) {
                    Launcher(home, apps.associateBy { it.pkg }, data.let { LauncherData(Mode.FULL, "מצב: חופשי", it.modeLine, false, it.contacts) },
                        false, LauncherMenu.NONE, noop, Modifier.weight(1f))
                }
            }
            // (cards) the dimmed icon and the parent's 120-character message, in this look
            shot("style-$id-launcher-dimmed") {
                KidScreen(mode = Mode.PARTIAL, scroll = false) {
                    Launcher(home, dimApps.associateBy { it.pkg }, data, false, LauncherMenu.NONE, noop, Modifier.weight(1f))
                }
            }
            kid.setBlock(BlockReason(Why.LOCKED, null, null, zone, now, msg = long), blocked); kid.changed()
            blockShot("style-$id-block-msg")
            reason(Why.WINDOW, "שיעורי בית", at(2, 18))
            // the "ask" button state: no request waiting for this app (the earlier block-ask-sent shot sent one)
            com.fire17.parentcontrol.kid.logic.FileKv(File(app.filesDir, "pcontrol")).write(com.fire17.parentcontrol.kid.logic.AskOutbox.KEY, null)
            kid.changed()
            blockShot("style-$id-block-ask")
            reason(Why.TIME_UP, null, at(3, 6))
            blockShot("style-$id-block-timeup")
            shot("style-$id-ask-choose") { KidScreen(mode = Mode.PARTIAL, scroll = false) { AskView(AskCard.CanAsk, true, false, clock, {}, {}) } }
            // A paired phone shows the parent cards only behind the PIN: an invented PIN, entered right before the shot.
            check(kid.checkPin("2468") == Kid.PinResult.Ok)
            shot("style-$id-settings", heightDp = 2600) { PinScreen(onDone = {}) }
            shot("style-$id-privacy") { PrivacyScreen(onBack = {}) }
            shot("style-$id-setup", heightDp = 1500) { SetupScreen(onBack = {}, onPin = {}) }
        }
        setStyle("default", mayAsk = false)

        // ---- 5. OUR app switcher (switcher mode "ours"): invented apps, only allowed ones, most recent first ----
        val cards = listOf("צייר לי", "משחק חשבון", "ספריה", "מוזיקה").mapIndexed { i, n -> SwitcherCard("com.example.sw$i", n, icon(hues[i % hues.size])) }
        shot("switcher-ours") { OurSwitcher(Mode.PARTIAL, cards, onOpen = { _, _ -> }, onHome = {}) }
        shot("switcher-ours-en", EN) { OurSwitcher(Mode.PARTIAL, listOf(SwitcherCard("com.example.sw0", "Draw with me", icon(hues[0])), SwitcherCard("com.example.sw1", "Math game", icon(hues[1]))), onOpen = { _, _ -> }, onHome = {}) }
        shot("switcher-ours-limited") { OurSwitcher(Mode.LIMITED, cards.take(1), onOpen = { _, _ -> }, onHome = {}) }
        shot("switcher-empty") { OurSwitcher(Mode.LIMITED, emptyList(), onOpen = { _, _ -> }, onHome = {}) }
        shot("switcher-empty-en", EN) { OurSwitcher(Mode.LIMITED, emptyList(), onOpen = { _, _ -> }, onHome = {}) }
        // the kid phone's three-way card (PIN-gated in ControlSection), each value
        for (m in com.fire17.parentcontrol.core.SwitcherMode.entries) {
            shot("settings-switcher-${m.wire}", heightDp = 640) {
                KidScreen(mode = Mode.PARTIAL) { SwitcherModeCardView(m) {} }
            }
        }

        // ---- 7. "my look" (StyleChooserUi.kt): only while the parent lets the child choose -----------------
        // Dialogs are separate windows (not captured), so the menu's entries and the picker are drawn inline in
        // the same frame as the dialog. The look follows the REAL path: rules with childMayChoose + OwnLookStore.
        // the menu as every phone has it today (not allowed): no "my look" entry
        setStyle("default", mayAsk = false, mayChoose = false)
        shot("ownlook-menu-without", heightDp = 900) { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.launcher_menu_title) { MainMenuItems(noop, ownLook = false) } } }
        // allowed, nothing chosen, parent's look "default": the menu and the picker in the default look
        setStyle("default", mayAsk = false, mayChoose = true)
        shot("ownlook-menu-default", heightDp = 900) { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.launcher_menu_title) { MainMenuItems(noop, ownLook = true) } } }
        shot("ownlook-picker-default") { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.ownlook_title) { OwnLookPicker(lookInForce(app), {}) } } }
        // the picker at the narrowest real dialog: AlertDialog min 280dp, 24dp text padding each side = 232dp
        shot("ownlook-picker-232dp") { KidScreen(mode = Mode.PARTIAL) {
            androidx.compose.foundation.layout.Box(Modifier.width(232.dp)) {
                OwnLookPicker(lookInForce(app), {}, Modifier.onGloballyPositioned { c ->
                    println("OWNLOOK picker at 232dp: width=${c.size.width / app.resources.displayMetrics.density}dp height=${c.size.height / app.resources.displayMetrics.density}dp") })
            } } }
        setStyle("clay", mayAsk = false, mayChoose = true)
        shot("ownlook-menu", heightDp = 900) { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.launcher_menu_title) { MainMenuItems(noop, ownLook = true) } } }
        shot("ownlook-menu-en", EN, heightDp = 900) { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.launcher_menu_title) { MainMenuItems(noop, ownLook = true) } } }
        shot("ownlook-picker") { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.ownlook_title) { OwnLookPicker(lookInForce(app), {}) } } }
        shot("ownlook-picker-en", EN) { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.ownlook_title) { OwnLookPicker(lookInForce(app), {}) } } }
        check(OwnLookStore.get(app).write("light"))
        println("OWNLOOK chose light: in force=${lookInForce(app)}")
        shot("ownlook-picker-chose-light") { KidScreen(mode = Mode.PARTIAL) { MenuFrame(R.string.ownlook_title) { OwnLookPicker(lookInForce(app), {}) } } }
        shot("ownlook-launcher-chose-light") {
            KidScreen(mode = Mode.PARTIAL, scroll = false) { Launcher(home, apps.associateBy { it.pkg }, data, false, LauncherMenu.NONE, noop, Modifier.weight(1f)) }
        }
        // the parent turns it off: the parent's pick ("clay") shows again; his "light" stays stored
        setStyle("clay", mayAsk = false, mayChoose = false)
        println("OWNLOOK switched off: in force=${lookInForce(app)} stored=${OwnLookStore.get(app).read()}")
        shot("ownlook-launcher-switched-off") {
            KidScreen(mode = Mode.PARTIAL, scroll = false) { Launcher(home, apps.associateBy { it.pkg }, data, false, LauncherMenu.NONE, noop, Modifier.weight(1f)) }
        }
        com.fire17.parentcontrol.kid.logic.FileKv(File(app.filesDir, com.fire17.parentcontrol.kid.logic.OwnLook.DIR)).write(com.fire17.parentcontrol.kid.logic.OwnLook.KEY, null)
        setStyle("default", mayAsk = false)
    }

    /** The launcher menus' dialog frame, drawn inline (title + content), for the pictures only. */
    @Composable
    private fun MenuFrame(title: Int, content: @Composable () -> Unit) {
        androidx.compose.foundation.layout.Column(
            Modifier.fillMaxWidth().padding(top = 24.dp)
                .border(1.dp, com.fire17.parentcontrol.kid.ui.KidBrushes.GlassEdge, com.fire17.parentcontrol.kid.ui.KidShapes.Card)
                .clip(com.fire17.parentcontrol.kid.ui.KidShapes.Card)
                .background(com.fire17.parentcontrol.kid.ui.KidColors.Menu).padding(20.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(title), style = com.fire17.parentcontrol.kid.ui.KidType.Title,
                color = com.fire17.parentcontrol.kid.ui.KidColors.OnSurface, modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            content()
        }
    }

    /** The REAL home screen (HomeActivity, not blocked). Its app list loads on Dispatchers.IO: give it real time. */
    private fun homeShot(name: String, locale: String = HE, heightDp: Int = 800) = capture(name, locale, heightDp) {
        Robolectric.buildActivity(HomeActivity::class.java).setup().also { repeat(8) { idle(250); Thread.sleep(150) } }
    }

    /** One first-setup page, drawn as Root draws it (no-op actions). */
    @Composable
    private fun firstPage(step: com.fire17.parentcontrol.kid.logic.FirstSetup.Step) =
        com.fire17.parentcontrol.kid.ui2.FirstSetupPage(step, onStart = {}, onLater = {}, onContinue = {})

    /** Invented launchable apps, so the real launcher has something to show (labels only; default icons). */
    private fun fakeApps(list: List<Pair<String, String>>) {
        val pm = shadowOf(app.packageManager)
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for ((pkg, label) in list) {
            val ai = android.content.pm.ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label }
            pm.installPackage(android.content.pm.PackageInfo().apply { packageName = pkg; applicationInfo = ai })
            pm.addResolveInfoForIntent(main, android.content.pm.ResolveInfo().apply {
                activityInfo = android.content.pm.ActivityInfo().apply { packageName = pkg; name = "$pkg.Main"; applicationInfo = ai }
                nonLocalizedLabel = label
            })
        }
        kid.invalidatePackages()
        kid.changed()
    }

    /** Rules with NO parent behind them (unpaired: no one pinned), everything open, [id] as the look. */
    private fun setUnpairedLook(id: String) {
        val r = kid.rules.setRules(kid.rules.current().baseRev,
            PassiveRules(base = Base(Access.OPEN, Calls.ANYONE), look = Look(style = id)), "", now, kid.alwaysAllowed())
        check(r.applied) { "rules not stored" }
        kid.changed()
    }

    /** Test only: the transport's own node id, which the setup screen needs to draw a QR. Placeholder or null. */
    private fun setNodeId(id: String?) {
        IrohTransport::class.java.getDeclaredField("nodeId").apply { isAccessible = true }.set(kid.transport, id)
        kid.changed()
    }

    /** v2 rules as a parent sets them, with [id] as the look (the parent's StylePick edit). */
    private fun setStyle(id: String, mayAsk: Boolean, mayChoose: Boolean = false) {
        val cur = kid.rules.current()
        val r = kid.rules.setRules(cur.baseRev, PassiveRules.of(cur).copy(look = Look(style = id, childMayChoose = mayChoose, childMayAsk = mayAsk)), momId, now, kid.alwaysAllowed())
        check(r.applied) { "rules not stored" }
        kid.changed()
    }
}
