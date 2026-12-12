package com.fire17.parentcontrol.parent.android

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.R

/**
 * Home-screen widget (and the lock-screen widget area on Android 16+ phones whose maker ships it):
 * a neutral title and three mode buttons. No child name, no current mode: the widget never reads
 * the vault. Each button is an explicit, IMMUTABLE PendingIntent.getActivity to the non-exported
 * QuickChangeActivity carrying ONLY the mode; there the phone unlock, a fresh app lock, the child
 * choice (skipped when there is one child) and a confirm come before anything is applied.
 * This receiver applies nothing and has no other job than drawing the buttons.
 */
class QuickWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        // One-tap ON (parent v2 only, default OFF): the chosen buttons apply in one tap (OneTapWidget.kt).
        if (OneTapPrefs.isOn(context)) { val v = OneTapWidget.views(context); for (id in appWidgetIds) manager.updateAppWidget(id, v); return }
        val views = RemoteViews(context.packageName, R.layout.quick_widget)
        views.setOnClickPendingIntent(R.id.quick_widget_limited, QuickNotifications.quickPendingIntent(context, null, Mode.LIMITED))
        views.setOnClickPendingIntent(R.id.quick_widget_partial, QuickNotifications.quickPendingIntent(context, null, Mode.PARTIAL))
        views.setOnClickPendingIntent(R.id.quick_widget_full, QuickNotifications.quickPendingIntent(context, null, Mode.FULL))
        // The title opens the chooser (child, then mode).
        views.setOnClickPendingIntent(R.id.quick_widget_title, QuickNotifications.quickPendingIntent(context, null, null))
        for (id in appWidgetIds) manager.updateAppWidget(id, views)
    }
}
