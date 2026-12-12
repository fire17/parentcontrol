package com.fire17.parentcontrol.parent.genie

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.fire17.parentcontrol.parent.MainActivity
import com.fire17.parentcontrol.parent.R
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * Keeps the Genie link listening while the parent app is closed (the owner's "immediate, one command").
 * Storage Genie's LinkService.kt, renamed.
 *
 * Runs ONLY while [GenieRules.shouldRun]: the Genie switch is on, Stop was not pressed, and a Genie is
 * bound or a pairing code is live. While unbound it re-checks that once a minute and stops by itself when the
 * 30-minute pairing window ends (or the fifth wrong code closed it). Nothing about it is hidden: a persistent notification says the Genie
 * can change the children's mode, shows the LAST command (action, child slot, outcome, time) and has Stop.
 * Stop = the endpoint closes; the Genie gets "offline" until the parent opens the Genie page again.
 *
 * Declared only in the -Pnext manifest overlay (src/next/AndroidManifest.xml).
 */
class GenieLinkService : Service() {
    companion object {
        private const val CH = "pc-genie-link"
        private const val ID = 4207
        private const val STOP = "com.fire17.parentcontrol.parent.genie.STOP"
        private const val PREFS = "pc.genie.service"
        private const val RECHECK_MS = 60_000L
        @Volatile var running = false
            private set

        fun shouldRun(ctx: Context) = GenieRules.shouldRun(
            switchOn = GenieBinding.switchOn(ctx), paused = GenieBinding.paused(ctx),
            bound = GenieBinding.isBound(ctx), pairingOpen = GenieBinding.isPairingOpen(ctx),
        )

        /** Start if the rules allow it, else make sure it is stopped. Safe to call any time. */
        fun sync(ctx: Context) {
            if (!shouldRun(ctx)) { stop(ctx); return }
            val i = Intent(ctx, GenieLinkService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Throwable) { /* background start refused: the page starts it when opened */ }
        }

        fun stop(ctx: Context) {
            GenieLink.stop()
            if (running) try { ctx.stopService(Intent(ctx, GenieLinkService::class.java)) } catch (_: Throwable) {}
        }

        /** Called after every `set` (GenieRouter.onSet): the notification shows the last command. */
        fun lastCommand(ctx: Context, row: JSONObject) {
            prefs(ctx).edit().putString("last", row.toString()).commit()
            refresh(ctx)
        }

        fun refresh(ctx: Context) {
            if (!running) return
            try { ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx)) } catch (_: Throwable) {}
        }

        private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** "נעילה מלאה → ילד 1: נשלח · 14:05" (no names: slot numbers only). */
        fun lastLine(ctx: Context): String? {
            val r = try { JSONObject(prefs(ctx).getString("last", null) ?: return null) } catch (_: Throwable) { return null }
            val action = GenieWords.action(ctx, r.optString("action"))
            val who = if (r.isNull("slot")) ctx.getString(R.string.genie_all_children) else ctx.getString(R.string.genie_child_n, r.optInt("slot"))
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.optLong("t")))
            return ctx.getString(R.string.genie_n_last, action, who, GenieWords.outcome(ctx, r.optString("outcome")), time)
        }

        private fun build(ctx: Context): Notification {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, ctx.getString(R.string.genie_n_channel), NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(ctx, 1, Intent(ctx, GenieLinkService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
            val body = lastLine(ctx) ?: ctx.getString(
                if (GenieBinding.isBound(ctx)) R.string.genie_n_body_paired else R.string.genie_n_body_pairing)
            return Notification.Builder(ctx, CH).setSmallIcon(R.drawable.ic_quick_mode)
                .setContentTitle(ctx.getString(R.string.genie_n_title)).setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(open).setOngoing(true)
                .addAction(Notification.Action.Builder(null, ctx.getString(R.string.genie_n_stop), stop).build())
                .build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            GenieBinding.setPaused(this, true)
            halt()
            return START_NOT_STICKY
        }
        val n = build(this)
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
        running = true
        if (!shouldRun(this)) { halt(); return START_NOT_STICKY }
        GenieLink.start(this)
        GenieLink.onChange?.invoke()
        watchWindow()
        return START_STICKY
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val recheck = object : Runnable {
        override fun run() {
            if (!running) return
            // While unbound the link listens only for a live pairing window: when its 30 minutes end, stop.
            if (!shouldRun(this@GenieLinkService)) { halt(); return }
            if (!GenieBinding.isBound(this@GenieLinkService)) handler.postDelayed(this, RECHECK_MS)
        }
    }

    /** Once a minute while unbound (bound = the window plays no part; Stop / switch off / forget call [sync]). */
    private fun watchWindow() {
        handler.removeCallbacks(recheck)
        if (!GenieBinding.isBound(this)) handler.postDelayed(recheck, RECHECK_MS)
    }

    private fun halt() {
        handler.removeCallbacks(recheck)
        GenieLink.stop()
        running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        GenieLink.onChange?.invoke()
    }

    override fun onDestroy() { handler.removeCallbacks(recheck); running = false; GenieLink.stop(); super.onDestroy() }
}

/** After a restart: start the link ONLY if the parent had the Genie switch on (and the rules allow it). */
class GenieBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!GenieBinding.switchOn(context)) return
        GenieLinkService.sync(context)
    }
}

/** The Genie words, shared by the notification and the page. */
object GenieWords {
    fun action(ctx: Context, a: String): String = ctx.getString(when (a) {
        "FULL" -> R.string.genie_a_full
        "PARTIAL" -> R.string.genie_a_partial
        "LIMITED" -> R.string.genie_a_limited
        "LOCK_ALL" -> R.string.genie_a_lock
        "END_LOCK" -> R.string.genie_a_unlock
        else -> R.string.genie_a_other
    })

    fun outcome(ctx: Context, o: String): String = ctx.getString(when (o) {
        "SENT" -> R.string.genie_o_sent
        "WAITING" -> R.string.genie_o_waiting
        "NEEDS_APP" -> R.string.genie_o_needs_app
        "OFF" -> R.string.genie_o_off
        else -> R.string.genie_o_failed
    })
}
