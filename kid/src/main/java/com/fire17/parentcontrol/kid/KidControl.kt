package com.fire17.parentcontrol.kid

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.kid.logic.ControlAccess
import com.fire17.parentcontrol.kid.logic.Enforcement
import com.fire17.parentcontrol.kid.logic.HomeEnforce
import com.fire17.parentcontrol.kid.logic.HomeSyncer

/**
 * The parent's switches on the kid phone (owner's request, 2026-12-02 15:08): change how the phone
 * is guarded, or let go of it, in one tap and without walking through Android's settings.
 *
 * How: an app may switch its OWN components on and off without any permission. A package whose
 * home / assistant / call-screening component is off no longer qualifies for that role, so Android
 * hands the role back (to the phone's own home screen, to no assistant, to no call screening).
 * Nothing here touches another app, and nothing here needs device-admin or device-owner rights.
 *
 * What an app can NOT do for itself, on any Android version: revoke "usage access" or "display
 * over other apps" (the parent does that in Settings; the screen opens them), and pick ANOTHER
 * assistant or home screen (Android lets only the person holding the phone choose).
 *
 * Every change is refused here unless [Kid.controlDecision] allows it: the gate is not in the UI.
 * NOT verified on a device: how each vendor's role manager reacts when the component goes off.
 */
object KidControl {
    private const val HOME_ALIAS = "com.fire17.parentcontrol.kid.HomeAlias"
    private val ASSISTANT = KidAssistService::class.java.name
    private val CALL_RULE = CallRuleService::class.java.name

    fun offersHome(ctx: Context): Boolean = enabled(ctx, HOME_ALIAS)
    fun offersAssistant(ctx: Context): Boolean = enabled(ctx, ASSISTANT)
    fun offersCallRule(ctx: Context): Boolean = enabled(ctx, CALL_RULE)

    fun enforcement(ctx: Context): Enforcement = Enforcement.of(offersHome(ctx))

    /**
     * LOCK_ONLY: stop being the home screen (the phone's own comes back). LAUNCHER: offer it again.
     * PIN-gated here; then [HomeSyncer.local] writes it into the stored rules first (so the parent app
     * sees it) and refuses the switch if that write fails.
     */
    fun setEnforcement(ctx: Context, e: Enforcement): Boolean {
        if (!allowed(ctx)) return false
        return Kid.get(ctx).home.local(HomeEnforce.of(e))
    }

    /** The switch itself, NO gate: only [HomeSyncer] calls it (the parent's rules, or the PIN-gated switch above). */
    internal fun applyHome(ctx: Context, e: Enforce): Boolean {
        val ok = set(ctx, HOME_ALIAS, e == Enforce.LAUNCHER)
        // The phone's own home screen becomes (or stops being) allowed. Only on success: a refresh bumps
        // the version, which runs the reconciler again, so a failing switch must not loop.
        if (ok) Kid.get(ctx).invalidatePackages()
        return ok
    }

    fun setAssistant(ctx: Context, on: Boolean): Boolean {
        if (!allowed(ctx)) return false
        val ok = set(ctx, ASSISTANT, on)
        if (!on) KidAssistService.dropped()
        Kid.get(ctx).changed()
        return ok
    }

    /**
     * Let go of the phone: nothing is blocked, and the home, assistant and call-screening roles are
     * handed back. The parent's stored mode and the link to the parent's phone are kept, so
     * [restoreAll] brings back exactly what was set.
     */
    fun releaseAll(ctx: Context): Boolean {
        val kid = Kid.get(ctx)
        if (!kid.setReleased(true)) return false
        set(ctx, HOME_ALIAS, false)
        set(ctx, ASSISTANT, false)
        set(ctx, CALL_RULE, false)
        KidAssistService.dropped()
        kid.invalidatePackages()
        return true
    }

    /** Guard on again and every role offered again. Android still asks a person to confirm home and assistant. */
    fun restoreAll(ctx: Context): Boolean {
        val kid = Kid.get(ctx)
        if (!allowed(ctx)) return false
        set(ctx, HOME_ALIAS, true)
        set(ctx, ASSISTANT, true)
        set(ctx, CALL_RULE, true)
        kid.setReleased(false)
        GuardService.start(ctx)
        kid.invalidatePackages()
        return true
    }

    /**
     * The block card was closed. When we are not the phone's home screen (lock-only, or released),
     * the child goes back to the phone's own home screen, not into this app.
     */
    fun afterBlockDismissed(ctx: Context) {
        if (offersHome(ctx)) return
        goSystemHome(ctx)
    }

    fun goSystemHome(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (t: Throwable) { /* no home screen answered: stay where we are */ }
    }

    private fun allowed(ctx: Context): Boolean = Kid.get(ctx).controlDecision() == ControlAccess.Decision.ALLOW

    private fun enabled(ctx: Context, cls: String): Boolean = try {
        ctx.packageManager.getComponentEnabledSetting(ComponentName(ctx.packageName, cls)) !=
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    } catch (t: Throwable) {
        true // unknown: assume the manifest default (on)
    }

    private fun set(ctx: Context, cls: String, on: Boolean): Boolean = try {
        ctx.packageManager.setComponentEnabledSetting(
            ComponentName(ctx.packageName, cls),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        true
    } catch (t: Throwable) {
        false
    }
}
