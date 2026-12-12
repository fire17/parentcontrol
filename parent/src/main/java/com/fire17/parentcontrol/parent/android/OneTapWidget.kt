package com.fire17.parentcontrol.parent.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.OneTapApply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The home-screen widget while one-tap is ON: the chosen buttons (1 to 5), each an explicit IMMUTABLE
 * broadcast to the non-exported [OneTapReceiver] carrying ONLY the action name. While one-tap is OFF,
 * [QuickWidgetProvider] draws the old widget exactly as before (this object is not used).
 * No child name and no current mode on the widget (it can show on a lock screen).
 */
object OneTapWidget {
    const val ACTION_TAP = "com.fire17.parentcontrol.parent.action.ONETAP"
    const val EXTRA_ACTION = "com.fire17.parentcontrol.parent.extra.ONETAP_ACTION"

    private val SLOTS = listOf(R.id.onetap_b1, R.id.onetap_b2, R.id.onetap_b3, R.id.onetap_b4, R.id.onetap_b5)

    fun views(ctx: Context): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.onetap_widget)
        val chosen = OneTapPrefs.buttons(ctx)
        SLOTS.forEachIndexed { i, slot ->
            val a = chosen.getOrNull(i)
            if (a == null) { v.setViewVisibility(slot, View.GONE); return@forEachIndexed }
            v.setViewVisibility(slot, View.VISIBLE)
            v.setTextViewText(slot, ctx.getString(label(a)))
            v.setOnClickPendingIntent(slot, tapIntent(ctx, a))
        }
        return v
    }

    fun label(a: OneTap.Action): Int = when (a) {
        OneTap.Action.FULL -> R.string.mode_FULL
        OneTap.Action.PARTIAL -> R.string.mode_PARTIAL
        OneTap.Action.LIMITED -> R.string.mode_LIMITED
        OneTap.Action.LOCK_ALL -> R.string.rn_now_lock
        OneTap.Action.END_LOCK -> R.string.ot_end_lock
        OneTap.Action.LOCK_MORNING -> R.string.ot_lock_morning
    }

    private fun tapIntent(ctx: Context, a: OneTap.Action): PendingIntent {
        val i = Intent(ctx, OneTapReceiver::class.java).setAction(ACTION_TAP).putExtra(EXTRA_ACTION, a.name)
            .setIdentifier("onetap/${a.name}")
        return PendingIntent.getBroadcast(ctx, a.ordinal, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Redraws every placed widget (after the switch or the buttons changed). */
    fun refreshAll(ctx: Context) {
        try {
            val m = AppWidgetManager.getInstance(ctx) ?: return
            val ids = m.getAppWidgetIds(ComponentName(ctx, QuickWidgetProvider::class.java))
            if (ids.isNotEmpty()) QuickWidgetProvider().onUpdate(ctx, m, ids)
        } catch (e: Exception) {
            // No widget host: nothing to redraw.
        }
    }
}

/**
 * A one-tap widget button. Not exported (only this app's own immutable PendingIntents reach it). Applies
 * through [OneTapRunner] (which re-checks the switch) and shows the outcome as a short toast. The receiver
 * is released after at most 9 s; a change still being sent keeps going in the app's scope.
 */
class OneTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OneTapWidget.ACTION_TAP) return
        val app = context.applicationContext as? ParentApp ?: return
        val action = OneTap.parse(intent.getStringExtra(OneTapWidget.EXTRA_ACTION))
        val pending = goAsync()
        val released = AtomicBoolean(false)
        fun release() { if (released.compareAndSet(false, true)) pending.finish() }
        app.scope.launch {
            val guard = launch { delay(9_000); release() }
            val r = try { OneTapRunner.apply(app, action) } catch (e: Exception) { OneTapApply.Result(OneTap.Outcome.FAILED, null) }
            guard.cancel()
            // Switched off meanwhile: the old widget comes back.
            if (r.outcome == OneTap.Outcome.OFF) OneTapWidget.refreshAll(app)
            withContext(Dispatchers.Main) {
                Toast.makeText(app, app.getString(OneTapRunner.words(r)), Toast.LENGTH_SHORT).show()
            }
            release()
        }
    }
}
