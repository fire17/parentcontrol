package com.fire17.parentcontrol.parent.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.AtomicFile
import com.fire17.parentcontrol.parent.MainActivity
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.RequestNews
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * The OPTIONAL background check for the child's requests (RULES-V2 §6.4 pull; the doorbell is NOT built).
 * A parent setting, OFF by default. When on: a periodic JobScheduler job (platform API, no library, no new
 * permission; Android runs it about every 15 minutes, when it chooses) reads `rules_state` of every v2
 * child (nothing is sent or changed) and posts ONE notification per child with a NEW waiting request.
 *
 * Honest limits: not instant (≥15 min, Android may delay it more in Doze); the job is NOT persisted across
 * a reboot (that needs RECEIVE_BOOT_COMPLETED, which this app does not have): after a restart it runs again
 * from the next time the app is opened. The notification never names the app the child asked for; on a
 * secure lock screen only a neutral line shows. Seen request ids (random hex, no content) are remembered in
 * [SEEN_FILE] so the same request is announced once.
 */
object RequestCheck {
    private const val FLAG_FILE = "request_check.flag"
    private const val SEEN_FILE = "request_check.seen"
    const val JOB_ID = 4711
    const val CHANNEL = "child_requests"
    private const val NOTIF_ID = 1801
    private const val PERIOD_MS = 15 * 60_000L

    fun isEnabled(ctx: Context): Boolean = decode(read(ctx, FLAG_FILE))

    /** Only the exact word "on" enables it: nothing stored, unreadable or anything else = OFF (the default). */
    fun decode(raw: String?): Boolean = raw?.trim() == "on"

    /** Saves the switch and (un)schedules the job. False if it could not be saved. */
    fun setEnabled(ctx: Context, on: Boolean): Boolean {
        if (!write(ctx, FLAG_FILE, if (on) "on" else "off")) return false
        if (on) schedule(ctx) else cancel(ctx)
        return true
    }

    /** Called when the app starts: keeps the job in step with the switch (a reboot drops it). */
    fun sync(ctx: Context) {
        try { if (isEnabled(ctx)) schedule(ctx) else cancel(ctx) } catch (e: Exception) { /* next start retries */ }
    }

    private fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB_ID) != null) return
        js.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(ctx, RequestCheckJob::class.java))
                .setPeriodic(PERIOD_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build(),
        )
    }

    private fun cancel(ctx: Context) {
        ctx.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        write(ctx, SEEN_FILE, null)
    }

    /** One background look: pull, then announce what is new. */
    suspend fun runOnce(app: ParentApp) {
        val waiting = app.controller.checkRequests()
        val seen = read(app, SEEN_FILE)?.lines()?.filter { it.isNotBlank() }.orEmpty()
        val now = waiting.values.flatten().map { it.id }
        val fresh = RequestNews.fresh(seen.toSet(), now)
        write(app, SEEN_FILE, RequestNews.remember(seen, now).joinToString("\n").ifEmpty { null })
        if (fresh.isEmpty() || !canNotify(app)) return
        val names = app.controller.vault.value.children
        for ((childId, list) in waiting) {
            if (list.none { it.id in fresh }) continue
            val name = names.firstOrNull { it.id == childId }?.name?.ifBlank { null } ?: app.getString(R.string.child_default_name)
            notify(app, childId, name)
        }
    }

    private fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(ctx: Context, childId: String, name: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(CHANNEL, ctx.getString(R.string.rq_notif_channel), NotificationManager.IMPORTANCE_DEFAULT)
        ch.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        nm.createNotificationChannel(ch)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_quick_mode)
            .setContentTitle(ctx.getString(R.string.rq_notif_public)).build()
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_quick_mode)
            .setContentTitle(ctx.getString(R.string.rq_notif_title, name))
            .setContentText(ctx.getString(R.string.rq_notif_text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { nm.notify("request:$childId", NOTIF_ID, n) } catch (e: SecurityException) { /* permission withdrawn */ }
    }

    private fun read(ctx: Context, name: String): String? = try {
        val f = File(ctx.filesDir, name)
        if (f.exists()) AtomicFile(f).readFully().decodeToString() else null
    } catch (e: Exception) {
        null
    }

    private fun write(ctx: Context, name: String, text: String?): Boolean {
        val file = AtomicFile(File(ctx.filesDir, name))
        if (text == null) { file.delete(); return true }
        val out = try { file.startWrite() } catch (e: Exception) { return false }
        return try {
            out.write(text.encodeToByteArray())
            file.finishWrite(out)
            true
        } catch (e: Exception) {
            file.failWrite(out)
            false
        }
    }
}

/** The JobScheduler entry point (declared in the manifest, guarded by BIND_JOB_SERVICE, not exported). */
class RequestCheckJob : JobService() {
    @Volatile private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!RequestCheck.isEnabled(this)) return false
        val app = applicationContext as? ParentApp ?: return false
        job = app.scope.launch {
            try { RequestCheck.runOnce(app) } catch (e: Exception) { /* next period tries again */ }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return false // periodic: the next period runs anyway
    }
}
