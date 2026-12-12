package com.fire17.parentcontrol.kid

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.fire17.parentcontrol.kid.logic.ControlAccess
import com.fire17.parentcontrol.kid.logic.OwnerPlan
import com.fire17.parentcontrol.kid.logic.OwnerPort
import com.fire17.parentcontrol.kid.logic.OwnerRelease
import com.fire17.parentcontrol.kid.logic.OwnerSync

/** Required by Android for an app that may be made device owner. It does nothing by itself. */
class KidAdminReceiver : DeviceAdminReceiver()

/**
 * The Android side of device-owner support. See logic/Owner.kt for the rules and what is used.
 * Inert unless a person made this app device owner from a computer. NOT verified on a device.
 */
object KidOwner {
    private val lock = Any()
    @Volatile private var lastWant: Set<String>? = null

    fun isOwner(ctx: Context): Boolean = port(ctx).isOwner()

    /** Is this the build that can be made device owner at all (the receiver is declared in it)? */
    fun supported(ctx: Context): Boolean = try {
        ctx.packageManager.getReceiverInfo(ComponentName(ctx, KidAdminReceiver::class.java), 0)
        true
    } catch (t: Throwable) {
        false
    }

    /**
     * Pause exactly the apps the parent's rules refuse right now; un-pause the rest. Cheap when
     * nothing changed. Called by the guard service whenever the rules, an override or the installed
     * apps change. Any failure leaves the screen guard as the fallback.
     */
    fun sync(ctx: Context) {
        val app = ctx.applicationContext
        try {
            val p = port(app)
            if (!p.isOwner()) return
            val kid = Kid.get(app)
            val view = kid.decisionView()
            val want = OwnerPlan.toPause(
                openAll = view.openAll(),
                alwaysAllowed = kid.alwaysAllowed(),
                protectedPackages = kid.protectedPackages(),
                ownPackage = app.packageName,
                neverPause = keyboards(app) + Platform.homeScreens(app) + kid.alertApps(), // hidden or shown, never paused
                launchable = kid.catalogue.launchableApps().map { it.pkg },
                allowed = { view.allowed(it) },
            )
            synchronized(lock) {
                if (want == lastWant) return
                val record = kid.ownerPaused()
                kid.setOwnerPaused(record + want) // written first: a crash can never lose track of a paused app
                kid.setOwnerPaused(OwnerSync.apply(p, want, record))
                lastWant = want
            }
        } catch (t: Throwable) { /* never crash the guard: the block screen still works */ }
    }

    /**
     * Give the device-owner status back. Refused unless the parent switches are allowed
     * ([Kid.controlDecision]: free before pairing, parent PIN after).
     */
    fun release(ctx: Context): OwnerRelease.Result? {
        val app = ctx.applicationContext
        val kid = Kid.get(app)
        if (kid.controlDecision() != ControlAccess.Decision.ALLOW) return null
        return synchronized(lock) {
            val candidates = kid.ownerPaused() + kid.catalogue.launchableApps().map { it.pkg }
            val r = try { OwnerRelease.run(port(app), candidates) } catch (t: Throwable) { OwnerRelease.Result.StillOwner }
            if (r == OwnerRelease.Result.Done) kid.setOwnerPaused(emptySet())
            lastWant = null
            kid.changed()
            r
        }
    }

    /** Keyboards must keep working, or the parent PIN could not be typed. */
    private fun keyboards(ctx: Context): Set<String> {
        val out = HashSet<String>()
        try {
            ctx.getSystemService(InputMethodManager::class.java).enabledInputMethodList.forEach { out += it.packageName }
        } catch (t: Throwable) { /* unknown */ }
        try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')?.takeIf { it.isNotBlank() }?.let { out += it }
        } catch (t: Throwable) { /* unknown */ }
        return out
    }

    private fun port(ctx: Context): OwnerPort = AndroidOwnerPort(ctx.applicationContext)

    private class AndroidOwnerPort(private val ctx: Context) : OwnerPort {
        private val dpm: DevicePolicyManager? = try { ctx.getSystemService(DevicePolicyManager::class.java) } catch (t: Throwable) { null }
        private val admin = ComponentName(ctx, KidAdminReceiver::class.java)

        override fun isOwner(): Boolean = try { dpm?.isDeviceOwnerApp(ctx.packageName) == true } catch (t: Throwable) { false }

        override fun setSuspended(pkgs: Set<String>, suspended: Boolean): Set<String> = try {
            dpm!!.setPackagesSuspended(admin, pkgs.toTypedArray(), suspended).toSet()
        } catch (t: Throwable) {
            pkgs // nothing changed
        }

        override fun isSuspended(pkg: String): Boolean = try {
            dpm!!.isPackageSuspended(admin, pkg)
        } catch (t: Throwable) {
            false // not installed, or no longer ours to ask
        }

        override fun clearOwner() {
            try { dpm!!.clearDeviceOwnerApp(ctx.packageName) } catch (t: Throwable) { /* checked by the caller through isOwner() */ }
            try { dpm!!.removeActiveAdmin(admin) } catch (t: Throwable) { /* already inactive */ }
        }
    }
}
