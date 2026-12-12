package com.fire17.parentcontrol.kid

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.fire17.parentcontrol.kid.logic.Dialing

/**
 * Starting calls (lead review stage c, points 2 + 3). Needs no stored state and no permission for
 * the emergency path, so it works unpaired, with corrupt storage and with nothing granted.
 */
object Dialer {
    /** Not public API (lead: unsure). The AOSP emergency dialer's action. */
    private const val EMERGENCY_DIAL = "com.android.phone.EmergencyDialer.DIAL"

    fun callParent(ctx: Context, number: String) {
        val granted = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val how = Dialing.parent(granted)
        val action = if (how == Dialing.How.CALL) Intent.ACTION_CALL else Intent.ACTION_DIAL
        if (!start(ctx, Intent(action, tel(number)))) start(ctx, Intent(Intent.ACTION_DIAL, tel(number)))
    }

    fun emergency(ctx: Context, number: String) {
        val ed = Intent(EMERGENCY_DIAL).setData(tel(number))
        val resolves = try { ed.resolveActivity(ctx.packageManager) != null } catch (t: Throwable) { false }
        val ok = when (Dialing.emergency(resolves)) {
            Dialing.How.EMERGENCY_DIALER -> start(ctx, ed)
            else -> false
        }
        if (!ok) start(ctx, Intent(Intent.ACTION_DIAL, tel(number)))
    }

    private fun tel(n: String): Uri = Uri.fromParts("tel", n, null)

    private fun start(ctx: Context, i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    } catch (t: Throwable) {
        false
    }
}
