package com.fire17.parentcontrol.kid

import android.app.ActivityOptions
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.kid.logic.SwitcherList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Our own app switcher (SwitcherMode.OURS). The guard starts it when the phone's switcher screen
 * comes to the front while anything is restricted (GuardService). It lists only apps allowed right
 * now (the home grid's decision), most recently used first, and opens one with a zoom from its card.
 *
 * Fast: the list is prepared off the main thread and the last one is kept in memory ([last]), so the
 * screen opens with the previous cards at once and refreshes them in place: never a spinner.
 * Private: the last-use times come from UsageStats (the guard's existing permission), are read in
 * memory only, and are never stored, logged or sent. Our own package is never "the switcher", so
 * the guard cannot loop on this screen.
 */
class OurSwitcherActivity : ComponentActivity() {
    private val refresh = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val kid = Kid.get(this)
        setContent {
            KidTheme {
                com.fire17.parentcontrol.kid.ui.KidSystemBars(this) // light looks need dark bar icons, as in HomeActivity (Styles.kt)
                val version by kid.version.collectAsState()
                val tick by refresh
                val mode = remember(version) { kid.displayMode() }
                // The cached cards, re-checked SYNCHRONOUSLY against the rule in force before they are drawn
                // (an app whose time ran out since the last opening is never shown), on every version and
                // resume; then the fresh list replaces them.
                var fresh by remember { mutableStateOf<List<SwitcherCard>?>(null) }
                val cards = remember(version, tick, fresh) { SwitcherList.stillAllowed(fresh ?: last, { it.pkg }, allowedNow(kid)) }
                LaunchedEffect(version, tick) {
                    fresh = withContext(Dispatchers.Default) { prepare(this@OurSwitcherActivity, kid) }.also { last = it }
                }
                BackHandler { goHome() }
                OurSwitcher(mode, cards, onOpen = { pkg, bounds -> open(pkg, bounds) }, onHome = { goHome() })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        refresh.value++
    }

    override fun onResume() {
        super.onResume()
        BlockCover.hideSoon()
        refresh.value++
    }

    /** The phone's home: ours when we are the home screen (by component), else the phone's own. */
    private fun goHome() {
        try {
            if (KidControl.offersHome(this)) {
                startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            } else {
                KidControl.goSystemHome(this)
            }
        } catch (t: Throwable) { /* stay */ }
        finish()
    }

    /** Opens [pkg] with a zoom from its card (re-checked: only if it is still allowed right now). */
    private fun open(pkg: String, bounds: Rect?) {
        val kid = Kid.get(this)
        if (!runCatching { kid.decisionView().app(pkg).let { it.allowed && it.visible } }.getOrDefault(false)) { refresh.value++; return }
        val launch = runCatching { packageManager.getLaunchIntentForPackage(pkg) }.getOrNull() ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opts = bounds?.takeIf { it.width > 0 && it.height > 0 }?.let { b ->
            val v = window.decorView
            runCatching { ActivityOptions.makeScaleUpAnimation(v, b.left.toInt(), b.top.toInt(), b.width.toInt(), b.height.toInt()).toBundle() }.getOrNull()
        }
        try { startActivity(launch, opts) } catch (t: Throwable) { return }
        finish()
    }

    companion object {
        /** The last prepared list, memory only (cleared with the process). Never written anywhere. */
        @Volatile private var last: List<SwitcherCard>? = null

        /** Icon bitmaps by package, memory only: the second opening draws without decoding any icon. */
        private val icons = java.util.concurrent.ConcurrentHashMap<String, android.graphics.Bitmap>()

        /** The guard calls this to bring our switcher up (from the background: needs the overlay permission, as the block card). */
        fun show(ctx: Context): Boolean = try {
            ctx.startActivity(
                Intent(ctx, OurSwitcherActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
            true
        } catch (t: Throwable) {
            false
        }

        /** The home grid's decision right now, or null when the rule in force cannot be read (then nothing is drawn). */
        fun allowedNow(kid: Kid): ((String) -> Boolean)? = try {
            val view = kid.decisionView()
            val rule: (String) -> Boolean = { p -> view.app(p).let { it.allowed && it.visible } }
            rule
        } catch (t: Throwable) {
            null
        }

        /** Builds the cards off the main thread. Any failure = an empty list (the calm empty state). */
        fun prepare(ctx: Context, kid: Kid): List<SwitcherCard> = try {
            val now = System.currentTimeMillis()
            val usm = ctx.getSystemService(UsageStatsManager::class.java)
            val stats = usm?.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - SwitcherList.WINDOW_MS, now).orEmpty()
            val lastUsed = HashMap<String, Long>()
            for (s in stats) {
                val t = s.lastTimeUsed
                if (t > (lastUsed[s.packageName] ?: 0L)) lastUsed[s.packageName] = t
            }
            val view = kid.decisionView()
            val launchable = kid.catalogue.launchableApps().map { SwitcherList.Entry(it.pkg, it.label.ifBlank { it.pkg }) }
            val excluded = kid.alwaysAllowed() + AlwaysAllowed.SYSTEM_PACKAGES + kid.homeScreens()
            val entries = SwitcherList.build(lastUsed, launchable, ctx.packageName, excluded, now, { p -> view.app(p).let { it.allowed && it.visible } })
            lastUsed.clear()
            entries.map { e -> SwitcherCard(e.pkg, e.label, icon(ctx, e.pkg)?.asImageBitmap()) }
        } catch (t: Throwable) {
            emptyList()
        }

        private fun icon(ctx: Context, pkg: String): Bitmap? = icons[pkg] ?: try {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val px = 288
            Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also {
                d.setBounds(0, 0, px, px); d.draw(Canvas(it))
                if (icons.size > 24) icons.clear() // at most ~8 MB of 288 px icons (a card list holds 12)
                icons[pkg] = it
            }
        } catch (t: Throwable) {
            null
        }
    }
}
