package com.fire17.parentcontrol.kid

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.fire17.parentcontrol.kid.logic.AlertRule
import com.fire17.parentcontrol.kid.logic.NotifRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hides notifications posted by apps the parent has not allowed, while the phone is in PARTIAL or
 * LIMITED (owner-approved; research in notes/NOTIFICATIONS.md).
 *
 * PRIVACY (enforced by NotifRuleTest, which reads this file's text): from a posted item this
 * service reads ONLY its package name, its key and whether it is clearable / ongoing. It never
 * opens the content, keeps nothing, writes nothing down and sends nothing to the parent. The
 * decision is [NotifRule.shouldHide]; the only action is cancel-by-key.
 *
 * Every platform call is wrapped: a quirk on some phone must never crash this service.
 */
class KidNotificationGuard : NotificationListenerService() {
    @Volatile private var scope: CoroutineScope? = null

    override fun onListenerConnected() {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope?.cancel()
        scope = s
        val kid = try { Kid.get(this) } catch (t: Throwable) { return }
        // version emits its current value at once: that is the sweep on connect. After that, one
        // sweep per mode / allowlist / release change.
        s.launch {
            try { kid.version.collect { sweep(kid) } } catch (t: Throwable) { /* cancelled or quirk */ }
        }
        // A PIN override can expire without any write (no version bump): re-check once a minute.
        s.launch {
            while (isActive) {
                delay(60_000)
                sweep(kid)
            }
        }
    }

    override fun onListenerDisconnected() {
        scope?.cancel()
        scope = null
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val item = sbn ?: return
        val pkg: String?
        val key: String?
        val clearable: Boolean
        try {
            pkg = item.packageName
            key = item.key
            clearable = item.isClearable && !item.isOngoing
        } catch (t: Throwable) {
            return
        }
        if (pkg == null || key == null) return
        val s = scope
        if (s != null) s.launch { hideOne(pkg, key, clearable) } else hideOne(pkg, key, clearable)
    }

    private fun hideOne(pkg: String, key: String, clearable: Boolean) {
        try {
            val kid = Kid.get(this)
            // Government alert apps follow the parent's own switch, in every mode (see AlertRule).
            if (AlertRule.hide(kid.showAlerts(), kid.released(), pkg, kid.alertApps(), clearable)) {
                cancelNotification(key)
                return
            }
            val view = kid.decisionView()
            if (view.openAll()) return // released or nothing blocked: never act
            if (NotifRule.shouldHide(false, kid.alwaysAllowed(), packageName, pkg, clearable) { view.allowed(it) }) {
                cancelNotification(key)
            }
        } catch (t: Throwable) { /* not bound any more / platform quirk: do nothing */ }
    }

    /** Clears what is already showing. Reads the same three fields per item, nothing else. */
    private fun sweep(kid: Kid) {
        try {
            val view = kid.decisionView()
            val full = view.openAll()
            val show = kid.showAlerts()
            val released = kid.released()
            if (full && (show || released)) return // nothing to close: do not even list
            val alerts = kid.alertApps()
            val always = kid.alwaysAllowed()
            val own = packageName
            val keys = (activeNotifications ?: return)
                .filter {
                    val clearable = it.isClearable && !it.isOngoing
                    AlertRule.hide(show, released, it.packageName, alerts, clearable) ||
                        (!full && NotifRule.shouldHide(false, always, own, it.packageName, clearable) { p -> view.allowed(p) })
                }
                .mapNotNull { it.key }
            if (keys.isNotEmpty()) cancelNotifications(keys.toTypedArray())
        } catch (t: Throwable) { /* not bound (getActiveNotifications throws then) / quirk */ }
    }

    companion object {
        fun component(ctx: Context): ComponentName = ComponentName(ctx, KidNotificationGuard::class.java)

        /** Has a person switched on this app's notification access? */
        fun accessGranted(ctx: Context): Boolean = try {
            ctx.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(component(ctx))
        } catch (t: Throwable) {
            false
        }
    }
}
