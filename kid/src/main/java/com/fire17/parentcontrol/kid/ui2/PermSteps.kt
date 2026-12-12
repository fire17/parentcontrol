package com.fire17.parentcontrol.kid.ui2

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.fire17.parentcontrol.kid.Kid
import com.fire17.parentcontrol.kid.KidNotificationGuard
import com.fire17.parentcontrol.kid.R
import com.fire17.parentcontrol.kid.logic.PermFlow
import com.fire17.parentcontrol.kid.logic.PermPlan.Perm
import com.fire17.parentcontrol.kid.logic.SetupBlock
import com.fire17.parentcontrol.kid.open
import com.fire17.parentcontrol.kid.openAssistantPicker
import com.fire17.parentcontrol.kid.requestRole
import com.fire17.parentcontrol.kid.ui.BodyText
import com.fire17.parentcontrol.kid.ui.ChecklistRow
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidScreen
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.PrimaryButton
import com.fire17.parentcontrol.kid.ui.QuietButton
import kotlinx.coroutines.delay

/**
 * First setup, slice 2 (KID-V2-DESIGN §4.4–4.5): one permission per page from the frozen [PermFlow], the
 * optional two on one page, then "the phone is ready". WHEN these show is [com.fire17.parentcontrol.kid.logic.FirstSetup]
 * (only inside the setup session that watched the parent connect); the position lives in Root's
 * rememberSaveable as [PermFlow.save]. Every action is one the setup page's checklist already has.
 */
@Composable
internal fun PermPages(saved: String?, onSaved: (String) -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } } // the setup page's 2-second check

    val g = remember(version, tick) { SetupRun.granted(ctx) }
    // Frozen when the part opens; an unreadable save starts again from the real state.
    val flow = remember(saved) { PermFlow.restore(saved) ?: PermFlow.start(SetupRun.permPlan(ctx), SetupRun.granted(ctx)) }
    LaunchedEffect(flow) { val s = flow.save(); if (s != saved) onSaved(s) }

    // Found granted on returning: "ניתן" for 600 ms, then on by itself. Anything else no longer missing: on at once.
    var grantedShown by remember { mutableStateOf(false) }
    LaunchedEffect(flow, g) {
        if (flow.currentGranted(g)) {
            grantedShown = true
            delay(600)
            grantedShown = false
            onSaved(flow.next(g).save())
        } else {
            grantedShown = false
            val n = flow.next(g)
            if (n != flow) onSaved(n.save())
        }
    }
    val page = flow.page()
    LaunchedEffect(page) { if (page == PermFlow.Page.Done) onDone() }

    when (page) {
        is PermFlow.Page.Ask -> AskPage(
            page, grantedShown,
            blocked = remember(version, tick, page.perm) { SetupRun.blocked(ctx, page.perm) },
            onSkip = { onSaved(flow.skip(SetupRun.granted(ctx)).save()) },
            onWithoutAssistant = { onSaved(flow.withoutTheAssistant(SetupRun.granted(ctx)).save()) },
        )
        PermFlow.Page.Optional -> OptionalPage(
            callPhone = g.callPhone, notifHide = g.notifHide,
            blocked = remember(version, tick) { SetupRun.blocked(ctx, Perm.NOTIF_HIDE) },
            onContinue = { onSaved(flow.optionalContinue().save()) },
        )
        PermFlow.Page.Done -> KidScreen(mode = null) { } // one frame: Root moves on to "ready"
    }
}

@Composable
private fun Title(text: String) {
    Text(
        text, style = KidType.Headline, color = KidColors.OnSurface, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { heading() },
    )
}

@Composable
private fun permTitle(p: Perm): String = stringResource(
    when (p) {
        Perm.NOTIFICATIONS -> R.string.perm_notif_title
        Perm.HOME -> R.string.perm_home_title
        Perm.USAGE -> R.string.perm_usage_title
        Perm.ASSISTANT -> R.string.perm_assist_title
        Perm.OVERLAY -> R.string.chk_overlay
        Perm.BATTERY -> R.string.chk_battery
        Perm.CALL_FILTER -> R.string.perm_calls_title
        Perm.CALL_PHONE -> R.string.chk_call_phone
        Perm.NOTIF_HIDE -> R.string.chk_notif_hide
    },
)

private fun forLine(p: Perm): Int? = when (p) {
    Perm.NOTIFICATIONS -> R.string.perm_notif_for
    Perm.HOME -> R.string.perm_home_for
    Perm.USAGE -> R.string.perm_usage_for
    Perm.ASSISTANT -> R.string.perm_assist_for
    Perm.OVERLAY -> R.string.perm_overlay_for
    Perm.BATTERY -> R.string.perm_battery_for
    Perm.CALL_FILTER -> R.string.perm_calls_for
    Perm.CALL_PHONE, Perm.NOTIF_HIDE -> null
}

private fun honestLine(p: Perm): Int? = when (p) {
    Perm.HOME -> R.string.perm_home_honest
    Perm.USAGE -> R.string.perm_usage_honest
    Perm.ASSISTANT -> R.string.perm_assist_honest
    else -> null
}

private fun whereLine(p: Perm): Int? = when (p) {
    Perm.USAGE -> R.string.perm_usage_where
    Perm.ASSISTANT -> R.string.perm_assist_where
    else -> null
}

/** "The switch is grey" (Android 13+ restricted settings): usage access, the assistant, the optional page. */
private fun greyApplies(p: Perm): Boolean = Build.VERSION.SDK_INT >= 33 && (p == Perm.USAGE || p == Perm.ASSISTANT || p == Perm.NOTIF_HIDE)

// ---- 4.4 One permission -------------------------------------------------------------------------------

@Composable
internal fun AskPage(
    page: PermFlow.Page.Ask,
    grantedShown: Boolean,
    blocked: Boolean,
    onSkip: () -> Unit,
    onWithoutAssistant: () -> Unit,
) {
    val ctx = LocalContext.current
    val act = rememberPermAction()
    val p = page.perm
    KidScreen(mode = null) {
        Row(Modifier.fillMaxWidth()) { QuietButton(stringResource(R.string.perm_skip, page.n, page.total), onClick = onSkip) }
        Title(permTitle(p))
        forLine(p)?.let { BodyText(stringResource(it)) }
        honestLine(p)?.let { BodyText(stringResource(it), muted = true) }
        if (blocked) BodyText(stringResource(R.string.perm_blocked))
        if (grantedShown) {
            Text(
                stringResource(R.string.perm_granted), style = KidType.Title, color = KidColors.Success, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else {
            PrimaryButton(stringResource(R.string.perm_open), onClick = { act(p) }, modifier = Modifier.fillMaxWidth())
        }
        // The app's name as THIS phone shows it in Android's list (its own language): never hard-coded.
        whereLine(p)?.let { BodyText(stringResource(it, stringResource(R.string.app_name)), muted = true) }
        if (p == Perm.ASSISTANT) {
            QuietButton(stringResource(R.string.perm_no_assist), onClick = onWithoutAssistant, modifier = Modifier.fillMaxWidth())
            BodyText(stringResource(R.string.perm_no_assist_explained), muted = true)
        }
        if (greyApplies(p)) GreySwitch(ctx, p)
    }
}

/** P7: a quiet question that opens the three-line answer and a button to the app's details. Kept across the role dialog. */
@Composable
private fun GreySwitch(ctx: Context, p: Perm) {
    var opened by rememberSaveable(p) { mutableStateOf(false) }
    if (!opened) {
        QuietButton(stringResource(R.string.perm_grey), onClick = { opened = true }, modifier = Modifier.fillMaxWidth())
    } else {
        BodyText(stringResource(R.string.perm_grey_open), muted = true)
        QuietButton(
            stringResource(R.string.perm_grey_button),
            onClick = { open(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---- The two optional ones ----------------------------------------------------------------------------

@Composable
internal fun OptionalPage(callPhone: Boolean, notifHide: Boolean, blocked: Boolean, onContinue: () -> Unit) {
    val ctx = LocalContext.current
    val act = rememberPermAction()
    val fix = stringResource(R.string.perm_open)
    KidScreen(mode = null) {
        Title(stringResource(R.string.perm_extra_title))
        Column(verticalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
            ChecklistRow(stringResource(R.string.perm_extra_call), done = callPhone, optional = true, fixLabel = fix, onFix = { act(Perm.CALL_PHONE) })
            ChecklistRow(stringResource(R.string.perm_extra_hide), done = notifHide, optional = true, fixLabel = fix, onFix = { act(Perm.NOTIF_HIDE) })
        }
        if (blocked && !notifHide) BodyText(stringResource(R.string.perm_blocked))
        if (!notifHide && greyApplies(Perm.NOTIF_HIDE)) GreySwitch(ctx, Perm.NOTIF_HIDE)
        PrimaryButton(stringResource(R.string.perm_extra_continue), onClick = onContinue, modifier = Modifier.fillMaxWidth())
    }
}

// ---- 4.5 The phone is ready ---------------------------------------------------------------------------

@Composable
internal fun ReadyPage(saved: String?, onHome: () -> Unit) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    val skipped = remember(saved, version) {
        val f = PermFlow.restore(saved)
        if (f == null) emptyList() else PermFlow.stillSkipped(f.skipped, SetupRun.granted(ctx))
    }
    val names = skipped.map { permTitle(it) }
    val sep = stringResource(R.string.first_ready_sep)
    KidScreen(mode = null) {
        Title(stringResource(R.string.first_ready_title))
        BodyText(stringResource(R.string.first_ready_body))
        BodyText(stringResource(R.string.first_ready_child))
        if (names.isNotEmpty()) BodyText(stringResource(R.string.first_ready_skipped, names.joinToString(sep)))
        BodyText(stringResource(R.string.first_ready_door), muted = true)
        PrimaryButton(stringResource(R.string.first_ready_home), onClick = onHome, modifier = Modifier.fillMaxWidth())
    }
}

// ---- What each button opens: the setup checklist's own actions -----------------------------------------

/**
 * The "פתיחה" action for each permission, as the setup page's checklist does it. One difference (lead, point
 * 7): when Android's notification dialog comes back denied (after two refusals it no longer shows at all),
 * the app's notification settings open instead. Nothing is read.
 */
@Composable
private fun rememberPermAction(): (Perm) -> Unit {
    val ctx = LocalContext.current
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { Kid.get(ctx).changed() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) openNotificationSettings(ctx)
        Kid.get(ctx).changed()
    }
    val callLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Kid.get(ctx).changed() }
    return { p ->
        when (p) {
            Perm.NOTIFICATIONS ->
                if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings(ctx)
            Perm.HOME -> requestRole(ctx, RoleManager.ROLE_HOME)?.let { roleLauncher.launch(it) } ?: open(ctx, Intent(Settings.ACTION_HOME_SETTINGS))
            Perm.USAGE -> open(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Perm.ASSISTANT -> openAssistantPicker(ctx)
            Perm.OVERLAY -> open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
            Perm.BATTERY -> open(ctx, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
            Perm.CALL_FILTER -> requestRole(ctx, RoleManager.ROLE_CALL_REDIRECTION)?.let { roleLauncher.launch(it) }
            Perm.CALL_PHONE -> callLauncher.launch(Manifest.permission.CALL_PHONE)
            Perm.NOTIF_HIDE -> {
                val opened = Build.VERSION.SDK_INT >= 30 && try {
                    ctx.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, KidNotificationGuard.component(ctx).flattenToString())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                } catch (t: Throwable) { false }
                if (!opened) open(ctx, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
    }
}

private fun openNotificationSettings(ctx: Context) =
    open(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
