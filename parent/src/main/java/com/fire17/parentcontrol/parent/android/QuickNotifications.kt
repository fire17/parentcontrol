package com.fire17.parentcontrol.parent.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.MainActivity
import com.fire17.parentcontrol.parent.QuickChangeActivity
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.QuickGate
import com.fire17.parentcontrol.parent.logic.Vault
import com.fire17.parentcontrol.parent.ui.Words
import kotlinx.coroutines.launch

/**
 * One ongoing, low-importance notification per paired child with three buttons (one per mode).
 *
 * SECURITY: every button is an explicit, IMMUTABLE PendingIntent.getActivity to the non-exported
 * [QuickChangeActivity]; nothing here changes a mode. API 31+: setAuthenticationRequired(true) makes
 * the OS ask for the phone's unlock first. VISIBILITY_PRIVATE with a neutral public version: the
 * version shown on a secure lock screen that hides sensitive content has no child name and no mode.
 */
object QuickNotifications {
    const val CHANNEL = "quick_modes"
    private const val TAG_PREFIX = "quick:"
    private const val ID = 1701

    @Volatile private var watching = false

    /** Explicit intent to the quick screen. Both null = the chooser (Quick Settings tile). */
    fun quickIntent(ctx: Context, childId: String?, mode: Mode?): Intent =
        Intent(ctx, QuickChangeActivity::class.java).apply {
            if (childId != null) putExtra(QuickChangeActivity.EXTRA_CHILD, childId)
            if (mode != null) putExtra(QuickChangeActivity.EXTRA_MODE, mode.name)
            // Makes each child/mode PendingIntent distinct (filterEquals) without a mutable flag.
            identifier = "quick/${childId ?: "-"}/${mode?.name ?: "-"}"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun quickPendingIntent(ctx: Context, childId: String?, mode: Mode?): PendingIntent =
        PendingIntent.getActivity(ctx, 0, quickIntent(ctx, childId, mode), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /**
     * Keeps the notifications in step with the vault (children added/removed, mode or pending
     * changed) for the rest of the process. Started when the app's home screen is shown and by the
     * quick screen; safe to call many times.
     */
    fun ensureWatching(ctx: Context) {
        val app = ctx.applicationContext as? ParentApp ?: return
        synchronized(this) {
            if (watching) return
            watching = true
        }
        app.scope.launch { app.controller.vault.collect { refresh(app, it) } }
    }

    /** Posts / updates one notification per child, removes those of removed children (or all when OFF). */
    fun refresh(ctx: Context, vault: Vault? = null) {
        val app = ctx.applicationContext as? ParentApp ?: return
        val v = vault ?: app.controller.vault.value
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        val on = QuickPrefs.isEnabled(app)
        val keep = if (on) v.children.map { TAG_PREFIX + it.id }.toSet() else emptySet()
        try {
            for (sbn in nm.activeNotifications) {
                val tag = sbn.tag ?: continue
                if (sbn.id == ID && tag.startsWith(TAG_PREFIX) && tag !in keep) nm.cancel(tag, ID)
            }
        } catch (e: Exception) {
            // Listing failed: nothing else to clean up with.
        }
        if (!on || !nm.areNotificationsEnabled()) return
        ensureChannel(app, nm)
        for (c in v.children) {
            try { nm.notify(TAG_PREFIX + c.id, ID, build(app, c)) } catch (e: Exception) { }
        }
    }

    private fun ensureChannel(ctx: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, ctx.getString(R.string.quick_channel_name), NotificationManager.IMPORTANCE_LOW)
        ch.description = ctx.getString(R.string.quick_channel_desc)
        ch.setShowBadge(false)
        ch.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        nm.createNotificationChannel(ch)
    }

    private fun build(ctx: Context, c: Child): Notification {
        val name = c.name.ifBlank { ctx.getString(R.string.child_default_name) }
        val now = c.known?.policy?.mode
        val waiting = c.pending?.draft?.mode?.takeIf { it != now }
        val text = when {
            now == null -> ctx.getString(R.string.quick_notif_unknown)
            waiting != null -> ctx.getString(R.string.quick_notif_text_pending, ctx.getString(Words.mode(now)), ctx.getString(Words.mode(waiting)))
            else -> ctx.getString(R.string.quick_notif_text, ctx.getString(Words.mode(now)))
        }
        // Lock-screen version: no child name, no current mode. Same three buttons (mode names only):
        // each still needs the phone unlock + a fresh app lock, and the confirm screen names the child.
        val public = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_quick_mode)
            .setContentTitle(ctx.getString(R.string.quick_notif_title_public))
            .setContentText(ctx.getString(R.string.quick_notif_text_public))
            .setShowWhen(false)
            .apply { for (a in actions(ctx, c.id)) addAction(a) }
            .build()
        return Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_quick_mode)
            .setContentTitle(name)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(openApp(ctx))
            .apply { for (a in actions(ctx, c.id)) addAction(a) }
            .build()
    }

    private fun actions(ctx: Context, childId: String): List<Notification.Action> =
        QuickGate.ACTION_ORDER.map { m ->
            val b = Notification.Action.Builder(
                Icon.createWithResource(ctx, R.drawable.ic_quick_mode),
                ctx.getString(Words.mode(m)),
                quickPendingIntent(ctx, childId, m),
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setAuthenticationRequired(true)
            b.build()
        }

    private fun openApp(ctx: Context): PendingIntent =
        PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
