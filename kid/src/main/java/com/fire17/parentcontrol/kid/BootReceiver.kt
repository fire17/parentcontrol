package com.fire17.parentcontrol.kid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts GuardService after a reboot or an app update (specialUse FGS may start from BOOT_COMPLETED). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> GuardService.start(context)
        }
    }
}
