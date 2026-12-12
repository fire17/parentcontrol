package com.fire17.parentcontrol.kid

import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import com.fire17.parentcontrol.core.AppCatalogue
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.Icons
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.KidDevice
import com.fire17.parentcontrol.core.Limits
import com.fire17.parentcontrol.core.Packages
import com.fire17.parentcontrol.core.PinHash
import com.fire17.parentcontrol.kid.logic.AlertSettingsScreen
import com.fire17.parentcontrol.kid.logic.EmergencyAlerts
import com.fire17.parentcontrol.kid.logic.FileKv
import com.fire17.parentcontrol.kid.logic.MonoTime
import com.fire17.parentcontrol.kid.logic.Tiers
import com.fire17.parentcontrol.kid.logic.Transport
import java.io.ByteArrayOutputStream

/** Thin Android facts. Every call is wrapped: a platform quirk must never crash the guard or a call. */
object Platform {

    fun health(ctx: Context): Health = Health(
        defaultHome = roleHeld(ctx, RoleManager.ROLE_HOME),
        usageAccess = usageAccess(ctx),
        // 0.2.0: "overlay" now means: the guard CAN bring its block screen over other apps, either as
        // the active assistant or through the overlay permission (core and the parent app are unchanged).
        overlay = KidAssistService.isLive() || overlayPermission(ctx),
        notifications = safe { ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled() },
        batteryExempt = safe { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) },
        callRedirection = roleHeld(ctx, RoleManager.ROLE_CALL_REDIRECTION),
    )

    /** The "display over other apps" permission itself (the fallback when not the assistant). */
    fun overlayPermission(ctx: Context): Boolean = safe { Settings.canDrawOverlays(ctx) }

    /** This app is the phone's digital assistant: bound by the system now, or holding the role. */
    fun isAssistant(ctx: Context): Boolean = KidAssistService.isLive() || roleHeld(ctx, RoleManager.ROLE_ASSISTANT)

    fun roleHeld(ctx: Context, role: String): Boolean = safe {
        val rm = ctx.getSystemService(RoleManager::class.java)
        rm.isRoleAvailable(role) && rm.isRoleHeld(role)
    }

    fun usageAccess(ctx: Context): Boolean = safe {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun defaultDialer(ctx: Context): String? = try {
        ctx.getSystemService(TelecomManager::class.java).defaultDialerPackage
    } catch (t: Throwable) {
        null
    }

    /** Packages that handle the emergency-dial intent (OEM emergency dialers), always allowed. */
    fun emergencyDialers(ctx: Context): Set<String> =
        resolvers(ctx, Intent("com.android.phone.EmergencyDialer.DIAL")) +
            resolvers(ctx, Intent("android.intent.action.DIAL_EMERGENCY"))

    /** D11: Settings / installers / stores detected on THIS phone (added to ProtectedPackages.KNOWN). */
    fun detectedProtected(ctx: Context): Set<String> {
        val apk = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/y.apk"), "application/vnd.android.package-archive")
        return resolvers(ctx, Intent(Settings.ACTION_SETTINGS)) +
            resolvers(ctx, apk) +
            resolvers(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.example")))
    }

    /** 0.9.6: the Settings app(s) on this phone: the same lookup as the first line of [detectedProtected]. */
    fun settingsApps(ctx: Context): Set<String> = resolvers(ctx, Intent(Settings.ACTION_SETTINGS))

    /** System apps that show government emergency alerts on this phone (see [EmergencyAlerts]). */
    fun emergencyAlertApps(ctx: Context): Set<String> {
        val held = try {
            ctx.packageManager.getPackagesHoldingPermissions(arrayOf(EmergencyAlerts.SYSTEM_PERMISSION), 0)
                .mapNotNull { it.packageName }.toSet()
        } catch (t: Throwable) {
            emptySet()
        }
        return held + EmergencyAlerts.KNOWN
    }

    /**
     * The phone's own emergency-alert settings screen, if one of [alertApps] has it exported
     * ([AlertSettingsScreen]); null → the caller opens general Settings instead.
     */
    fun alertSettingsIntent(ctx: Context, alertApps: Set<String>): Intent? {
        for (pkg in AlertSettingsScreen.candidates(alertApps)) {
            val i = Intent(Intent.ACTION_MAIN).setClassName(pkg, AlertSettingsScreen.ACTIVITY)
            val ok = try {
                ctx.packageManager.resolveActivity(i, 0)?.activityInfo?.exported == true
            } catch (t: Throwable) {
                false
            }
            if (ok) return i
        }
        return null
    }

    /** Home-screen apps on this phone other than ours. In lock-only mode the child lives on one of them. */
    fun homeScreens(ctx: Context): Set<String> =
        resolvers(ctx, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))

    private fun resolvers(ctx: Context, intent: Intent): Set<String> = try {
        ctx.packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != "android" && it != ctx.packageName }
            .toSet()
    } catch (t: Throwable) {
        emptySet()
    }

    fun isEmergencyNumber(ctx: Context, number: String): Boolean = safe {
        ctx.getSystemService(TelephonyManager::class.java).isEmergencyNumber(number)
    }

    /** Ringing / in call / VoIP: anything but MODE_NORMAL (see CallState). Unknown → "in a call". */
    fun audioMode(ctx: Context): Int = try {
        ctx.getSystemService(AudioManager::class.java).mode
    } catch (t: Throwable) {
        -2
    }

    fun screenOn(ctx: Context): Boolean = safe { ctx.getSystemService(PowerManager::class.java).isInteractive }

    /** Monotonic time + boot marker (lead review, point 1). */
    fun monoNow(ctx: Context): MonoTime {
        val boot = try {
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT)
        } catch (t: Throwable) {
            MonoTime.UNKNOWN_BOOT
        }
        return MonoTime(SystemClock.elapsedRealtime(), boot)
    }

    private inline fun safe(f: () -> Boolean): Boolean = try { f() } catch (t: Throwable) { false }
}

/** core's [AppCatalogue] over PackageManager (launchable apps only; icons ≤ 96 px PNG). */
class AndroidCatalogue(private val ctx: Context) : AppCatalogue {
    override fun launchableApps(): List<AppInfo> = try {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(main, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (!Packages.isValid(pkg) || pkg == ctx.packageName) return@mapNotNull null
                val label = cleanLabel(ri.loadLabel(pm)?.toString() ?: pkg)
                runCatching { AppInfo(pkg, label) }.getOrNull()
            }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
            .take(Limits.MAX_APPS)
    } catch (t: Throwable) {
        emptyList()
    }

    override fun iconPng(pkg: String): ByteArray? {
        if (launchableApps().none { it.pkg == pkg }) return null
        return try {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val px = Icons.MAX_PX
            val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, px, px)
            d.draw(c)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            out.toByteArray().also { Icons.requireValidPng(it) }
        } catch (t: Throwable) {
            null
        }
    }

    private fun cleanLabel(s: String): String =
        s.filterNot { it.isISOControl() }.trim().take(Limits.MAX_LABEL_LEN)
}

/** core's [KidDevice]: device facts for `pair` / `state`, and the PIN-hash sink for `set_pin`. */
class AndroidDevice(
    private val ctx: Context,
    private val transport: Transport,
    private val kv: FileKv,
) : KidDevice {
    override fun deviceName(): String {
        val n = try { Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME) } catch (t: Throwable) { null }
        return (n ?: android.os.Build.MODEL ?: "").filterNot { it.isISOControl() }.trim().take(Limits.MAX_NAME_LEN)
    }

    override fun tier(): Int = Tiers.of(health())
    override fun health(): Health = Platform.health(ctx)

    override fun appVersion(): String = try {
        val v = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        (v ?: "0").take(Limits.MAX_APP_VERSION_LEN)
    } catch (t: Throwable) {
        "0"
    }

    override fun addr(): KidAddr? = transport.ownAddr()

    override fun storePinHash(pinHash: String) {
        require(PinHash.isWellFormed(pinHash))
        kv.write(KEY_PIN, pinHash)
    }

    fun pinHash(): String? = try { kv.read(KEY_PIN)?.takeIf { PinHash.isWellFormed(it) } } catch (t: Throwable) { null }

    companion object {
        const val KEY_PIN = "pin_hash"
    }
}

/**
 * The phone's clocks for the trusted clock (RULES-V2 §7). elapsedRealtime + boot count as
 * [Platform.monoNow]; the system wall clock and the automatic-time switch (both readable without a
 * permission); network time through `SystemClock.currentNetworkTimeClock()` on API 33+ only (no
 * permission needed; it throws when the phone has no network time yet → null).
 */
class AndroidClockPort(private val ctx: android.content.Context) : com.fire17.parentcontrol.kid.logic.ClockPort {
    override fun reading(): com.fire17.parentcontrol.core.ClockReading {
        val mono = Platform.monoNow(ctx)
        val auto = try {
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.AUTO_TIME) == 1
        } catch (t: Throwable) {
            false
        }
        return com.fire17.parentcontrol.core.ClockReading(mono.elapsedMs, mono.boot, System.currentTimeMillis(), auto)
    }

    override fun network(): com.fire17.parentcontrol.core.Anchor? {
        if (android.os.Build.VERSION.SDK_INT < 33) return null
        return try {
            val wall = SystemClock.currentNetworkTimeClock().millis()
            val mono = Platform.monoNow(ctx)
            if (mono.boot == MonoTime.UNKNOWN_BOOT) null
            else com.fire17.parentcontrol.core.Anchor(wall, mono.elapsedMs, mono.boot, com.fire17.parentcontrol.core.AnchorSource.NETWORK)
        } catch (t: Throwable) {
            null
        }
    }
}
