package com.fire17.parentcontrol.kid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.kid.logic.BlockReason
import com.fire17.parentcontrol.kid.logic.GuardBlock
import com.fire17.parentcontrol.kid.logic.GuardStep
import com.fire17.parentcontrol.kid.logic.SwitcherGuard
import com.fire17.parentcontrol.kid.logic.KidDecision
import com.fire17.parentcontrol.kid.logic.Ledger
import com.fire17.parentcontrol.kid.logic.RulesDisplay
import com.fire17.parentcontrol.kid.logic.TimerWarnings
import com.fire17.parentcontrol.kid.logic.CallState
import com.fire17.parentcontrol.kid.logic.ForegroundTracker
import com.fire17.parentcontrol.kid.logic.GuardThrottle
import com.fire17.parentcontrol.kid.logic.PolicyHealth
import com.fire17.parentcontrol.kid.logic.PollWindow
import com.fire17.parentcontrol.kid.logic.SetBy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service (type `specialUse`, lead review point 2): hosts the iroh listener and the T1
 * guard, and keeps the persistent notification (current mode + who set it) up to date.
 *
 * The foreground package / activity class seen by the guard lives in [tracker] only: never
 * stored, logged or sent (DESIGN D7).
 */
class GuardService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tracker = ForegroundTracker()
    private val throttle = GuardThrottle()
    private var started = false
    private var lastNotified: String? = null
    private var lastPollEnd = 0L

    private val packagesChanged = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = Kid.get(c).invalidatePackages()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        if (!started) {
            started = true
            val kid = Kid.get(this)
            registerPackageReceiver()
            scope.launch(Dispatchers.IO) {
                kid.transport.listen(::admit) { remote, wire -> kid.loop.run(remote, wire) }
            }
            scope.launch { guardLoop(kid) }
            scope.launch { kid.version.collect { refreshNotification() } }
            // Device owner only (does nothing otherwise): keep the paused apps in step with the rules.
            scope.launch(Dispatchers.IO) { kid.version.collect { KidOwner.sync(this@GuardService) } }
            // rules.enforce <-> our home screen (HomeEnforce.kt): acts only on a parent's CHANGE; first run reads the phone.
            scope.launch(Dispatchers.IO) { kid.version.collect { kid.home.reconcile() } }
            scope.launch { // the override can expire without any write: re-check once a minute
                while (isActive) {
                    delay(60_000)
                    runCatching { kid.trust.checkpoint() } // §7: trusted-time checkpoint, every minute
                    // A window starting or ending (trusted time) changes what is open without any write:
                    // the guard re-evaluates every tick anyway; the grid and notification need a bump.
                    if (runCatching { gridChanged(kid) }.getOrDefault(false)) kid.changed()
                    refreshNotification(); KidOwner.sync(this@GuardService)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        try { unregisterReceiver(packagesChanged) } catch (t: Throwable) { /* not registered */ }
        super.onDestroy()
    }

    /** Lead review point 5: cap sessions BEFORE any byte is read. */
    private fun admit(remoteId: String): (() -> Unit)? {
        val kid = Kid.get(this)
        val pinned = try { kid.parents.isPinned(remoteId) } catch (t: Throwable) { false }
        val ticket = kid.gate.tryEnter(pinned) ?: return null
        return { kid.gate.release(ticket) }
    }

    // ---- T1 guard ------------------------------------------------------------------------------

    private suspend fun guardLoop(kid: Kid) {
        val usm = getSystemService(UsageStatsManager::class.java)
        while (scope.isActive) {
            val screenOn = Platform.screenOn(this)
            if (!screenOn) {
                tracker.clear()
                throttle.reset()
                lastPollEnd = 0L
                try { ledgerTick(kid, null, null, false, false) } catch (t: Throwable) { /* never crash the guard */ }
                delay(2_000)
                continue
            }
            try {
                poll(usm)
                val view = kid.decisionView()
                val fg = tracker.current
                val call = CallState.isCallActive(Platform.audioMode(this))
                ledgerTick(kid, view, fg, call, true)
                // Regular / ours / blocked for the phone's switcher screen (SwitcherMode.kt); everything open = NONE.
                val step = SwitcherGuard.step(view.openAll(), kid.switcherMode(), fg, tracker.currentClass, packageName, call, kid.homeScreens()) { bs ->
                    GuardBlock.shouldBlock(
                        decider = kid.decider,
                        foreground = fg,
                        foregroundClass = tracker.currentClass,
                        underneath = tracker.underneath,
                        ownPackage = packageName,
                        callActive = call,
                        pinGranted = kid.pinGranted(),
                        alertApps = kid.alertApps(),
                        blockSwitcher = bs,
                        homeScreens = kid.homeScreens(),
                    ) { view.allowed(it) }
                }
                if (step == GuardStep.SHOW_OURS && fg != null && throttle.shouldFire(fg, SystemClock.elapsedRealtime())) {
                    OurSwitcherActivity.show(this)
                }
                if (step == GuardStep.BLOCK) {
                    if (fg != null && throttle.shouldFire(fg, SystemClock.elapsedRealtime())) {
                        // What the block card says (why + until). Memory only; the app is never named.
                        // [fg] is for "ask permission" only (AskUi); never shown; it leaves the phone only inside a request the child chose to send.
                        kid.setBlock(BlockReason.of(view.app(fg), view.zone(), view.input.time.wallMs), fg)
                        block()
                    }
                }
            } catch (t: Throwable) {
                // usage access revoked / platform quirk: keep looping, never crash (nothing logged).
            }
            delay(POLL_MS)
        }
    }

    // ---- timers: the kid-local ledger (RULES-V2 §4.8, §9). Nothing here is ever sent. -------------

    private var lastTick = -1L
    private var lastSave = 0L
    private var wasOn = true
    private val warnings = TimerWarnings()

    /**
     * One ledger step: monotonic time since the last step; the app in front counts only when the
     * rules say its time counts ([AppVerdict.counted]: a timed app, open, no PIN override), the
     * screen is on and no call is active. Saved every 30 s and at screen-off. Warns 5 and 1 minute
     * before the time runs out (kid-only notification).
     */
    private fun ledgerTick(kid: Kid, given: KidDecision.View?, fg: String?, call: Boolean, screenOn: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val dt = if (lastTick < 0 || now < lastTick) 0L else now - lastTick
        lastTick = now
        val view = given ?: kid.decisionView()
        val counting = fg?.takeIf { screenOn && !call && view.app(it).counted }
        val changed = kid.ledger.tick(dt, if (counting != null) dt else 0L, counting, view.input.time.wallMs, view.timedApps()) { p, u -> view.periodEnded(p, u) }
        val turnedOff = !screenOn && wasOn
        wasOn = screenOn
        if (turnedOff || (changed && now - lastSave >= Ledger.SAVE_EVERY_MS)) {
            kid.saveLedger()
            lastSave = now
        }
        if (counting != null) {
            val left = view.app(counting).leftMs
            val u = kid.ledger.usage(counting)
            if (left != null && u != null) RulesDisplay.warning(warnings.check(counting, u.periodStart, left), kid.timerWarnings())?.let { warn(it) }
        }
    }

    private fun warn(minutes: Int) {
        try {
            val n = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(getString(if (minutes <= 1) R.string.rules_warn_1 else R.string.rules_warn_5))
                .setAutoCancel(true)
                .setTimeoutAfter(5 * 60_000L)
                .build()
            getSystemService(NotificationManager::class.java).notify(WARN_ID, n)
        } catch (t: Throwable) { /* notifications off */ }
    }

    /** Apps on the home grid right now: a weekly window or one-time change starting/ending changes it without any write. */
    private var lastGrid: Set<String>? = null

    private fun gridChanged(kid: Kid): Boolean {
        val v = kid.decisionView()
        val grid = kid.catalogue.launchableApps().map { it.pkg }.filter { v.app(it).visible }.toSet()
        val changed = lastGrid != null && grid != lastGrid
        lastGrid = grid
        return changed
    }

    private fun poll(usm: UsageStatsManager?) {
        if (usm == null) return
        val end = System.currentTimeMillis()
        val begin = PollWindow.begin(lastPollEnd, end)
        lastPollEnd = end
        val events = usm.queryEvents(begin, end + 1_000) ?: return
        val e = UsageEvents.Event()
        tracker.startBatch()
        while (events.hasNextEvent()) {
            if (!events.getNextEvent(e)) break
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) tracker.onResumed(e.packageName, e.timeStamp, e.className)
        }
    }

    /**
     * Lead review point 3: bring OUR Home up by explicit component (never ACTION_MAIN + HOME,
     * which would open another launcher or the chooser). Allowed from the background only while
     * the overlay permission is granted; without it the guard cannot act (tier 0).
     */
    private fun block() {
        // 0.2.0: as the active assistant, ask the system to bring the block screen up (no overlay
        // permission needed). The direct start below still runs when the overlay permission exists,
        // because a refused session gives no signal before Android 14. Both land on the same Home.
        BlockCover.show(this) // at once, before any screen of ours has had time to open
        val viaAssistant = KidAssistService.showBlock()
        if (!Settings.canDrawOverlays(this)) return
        val i = Intent(this, HomeActivity::class.java)
            .putExtra(HomeActivity.EXTRA_BLOCKED, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try { startActivity(i) } catch (t: Throwable) { /* background start refused */ }
    }

    // ---- notification ---------------------------------------------------------------------------

    private fun goForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun refreshNotification() {
        val n = buildNotification()
        val key = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() + "|" +
            n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        if (key == lastNotified) return
        lastNotified = key
        try { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n) } catch (t: Throwable) { /* notifications off */ }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val kid = Kid.get(this)
        val text = Texts.statusLine(this, kid)
        val title = when {
            PolicyHealth.isCorrupt(kid.loadSource()) -> getString(R.string.notif_title_corrupt)
            else -> getString(R.string.notif_title, Texts.modeName(this, kid.displayMode()))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    private fun registerPackageReceiver() {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(packagesChanged, f, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(packagesChanged, f)
        } catch (t: Throwable) { /* best effort */ }
    }

    companion object {
        private const val CHANNEL = "guard"
        private const val NOTIF_ID = 17
        private const val WARN_ID = 18
        // 0.4.1: five looks a second instead of ~1.4, so a blocked app shows for a much shorter moment
        // (owner, 16:27: "I see a glimpse of the app"). Battery cost of this rate is NOT measured.
        private const val POLL_MS = 200L

        fun start(ctx: Context) {
            try {
                ctx.startForegroundService(Intent(ctx, GuardService::class.java))
            } catch (t: Throwable) { /* start not allowed right now; Home retries on next resume */ }
        }
    }
}

/** Status texts shared by the notification and Home. Never contain a node id. */
object Texts {
    fun modeName(ctx: Context, m: Mode): String = ctx.getString(
        when (m) {
            Mode.FULL -> R.string.mode_full
            Mode.PARTIAL -> R.string.mode_partial
            Mode.LIMITED -> R.string.mode_limited
        },
    )

    fun whoSet(ctx: Context, who: SetBy.Who): String = when (who) {
        SetBy.Who.Unpaired -> ctx.getString(R.string.set_by_unpaired)
        SetBy.Who.UnknownParent -> ctx.getString(R.string.set_by_unknown)
        is SetBy.Who.Parent -> ctx.getString(R.string.set_by_parent, who.name)
    }

    fun statusLine(ctx: Context, kid: Kid): String {
        if (PolicyHealth.isCorrupt(kid.loadSource())) return ctx.getString(R.string.status_corrupt)
        if (kid.released()) return ctx.getString(R.string.status_released)
        if (kid.overrideActive()) return ctx.getString(R.string.status_override, modeName(ctx, kid.displayMode()))
        val p = kid.storedPolicy()
        val since = if (p.ts > 0) android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(p.ts)) else null
        val who = whoSet(ctx, kid.whoSet())
        return if (since != null) ctx.getString(R.string.status_line_since, who, since) else who
    }
}
