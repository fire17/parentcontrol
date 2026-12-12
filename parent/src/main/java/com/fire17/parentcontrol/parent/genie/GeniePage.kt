package com.fire17.parentcontrol.parent.genie

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.ui.ActionGroup
import com.fire17.parentcontrol.parent.ui.BackRow
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.PButton
import com.fire17.parentcontrol.parent.ui.PQuietButton
import com.fire17.parentcontrol.parent.ui.Page
import com.fire17.parentcontrol.parent.ui.PageTitle
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.SectionLabel
import com.fire17.parentcontrol.parent.ui2.InfoRow
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** Everything the page draws. Built from the phone's prefs by [GeniePage]; built by hand in ShotsTest. */
internal data class GenieViewState(
    val on: Boolean,
    val bound: Boolean,
    /** The paired Genie's id ("agent:…"), when bound. */
    val genie: String?,
    val pairedAt: Long,
    val online: Boolean,
    /** The 6-char code on screen (never the node id). */
    val code: String,
    /** Newest first. */
    val rows: List<JSONObject>,
    val lockError: String? = null,
)

/**
 * "חיבור ל-Genie שלי": the v2 Settings page of the Genie link (-Pnext only; the v2 shell is -Pnext only).
 *
 * - The switch, DEFAULT OFF. Turning it ON passes the app lock first (AppLock.guard); turning it OFF never
 *   asks (taking power away is never gated).
 * - Not paired: the 6-char code on screen and a Share button that sends the whole PARENT-CONTROL line
 *   (node id + code). The node id itself is never drawn on screen (MainActivity is FLAG_SECURE anyway).
 * - Paired: "מחובר ל-<genie id>" + since when, and "שכח את ה-Genie" (one tap + a confirm, no app-lock prompt:
 *   cutting the Genie off must always be easy).
 * - The append-only log, newest first (the last 50 rows).
 * Wired from ui2/Shell.kt (Kind.GENIE) and the Settings tab's "this phone" group.
 */
@Composable
internal fun GeniePage(lock: AppLock, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val refresh = { tick++ }
    // Once per page ENTRY: rememberSaveable survives a configuration change (rotation, theme, language), so an
    // Activity re-created while the page sits open is not a new entry and mints nothing.
    var entered by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) {
        GenieLink.onChange = { refresh() }
        if (!entered) { entered = true; GenieBinding.freshCodeIfStale(ctx, GenieWindow.Trigger.PAGE_ENTRY) }
        // Opening the page undoes a notification Stop: the parent came here on purpose.
        if (GenieBinding.switchOn(ctx)) { GenieBinding.setPaused(ctx, false); GenieLinkService.sync(ctx) }
        onDispose { GenieLink.onChange = null }
    }
    var lockError by remember { mutableStateOf<String?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.genie_lock_subtitle)
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { GenieLinkService.sync(ctx); refresh() }

    val state = remember(tick, lockError) {
        val on = GenieBinding.switchOn(ctx)
        val bound = GenieBinding.isBound(ctx)
        GenieViewState(
            on = on, bound = bound, genie = GenieBinding.genie(ctx), pairedAt = GenieBinding.pairedAt(ctx),
            online = GenieLink.online, code = if (on && !bound) GenieBinding.liveCode(ctx) ?: "" else "",
            rows = GenieLog.last(ctx, 50).asReversed(), lockError = lockError,
        )
    }
    GenieView(
        state = state,
        onBack = onBack,
        onSwitch = { want ->
            if (want) {
                lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() ?: "" }) {
                    lockError = null
                    GenieBinding.setSwitch(ctx, true)
                    GenieBinding.freshCodeIfStale(ctx, GenieWindow.Trigger.SWITCH_ON)
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else GenieLinkService.sync(ctx)
                    refresh()
                }
            } else {
                GenieBinding.setSwitch(ctx, false)
                GenieLinkService.stop(ctx)
                refresh()
            }
        },
        onShare = { share(ctx); refresh() },
        onForget = {
            GenieBinding.forget(ctx)
            GenieLinkService.sync(ctx) // no binding and no live code: the service stops
            refresh()
        },
    )
}

/** The page itself, from [state] alone (no prefs, no link): what ShotsTest draws. */
@Composable
internal fun GenieView(state: GenieViewState, onBack: () -> Unit, onSwitch: (Boolean) -> Unit, onShare: () -> Unit, onForget: () -> Unit) {
    val ctx = LocalContext.current
    val pc = LocalPColors.current
    var confirmForget by remember { mutableStateOf(false) }
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.genie_title), stringResource(R.string.genie_intro))
        state.lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }

        ActionGroup {
            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.genie_switch), style = MaterialTheme.typography.bodyLarge, color = pc.ink)
                    Text(stringResource(if (state.on) R.string.genie_switch_on_note else R.string.genie_switch_off_note),
                        style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                }
                Switch(checked = state.on, onCheckedChange = onSwitch)
            }
        }

        if (state.on) {
            Message(stringResource(R.string.genie_warning), Say.NOTE)
            if (state.bound) {
                SectionLabel(stringResource(R.string.genie_paired_label))
                val since = state.pairedAt.takeIf { it > 0 }
                    ?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) } ?: ""
                Message(stringResource(R.string.genie_paired_with, state.genie ?: "Genie", since), Say.OK)
                Message(stringResource(if (state.online) R.string.genie_listening else R.string.genie_not_listening),
                    if (state.online) Say.OK else Say.WAIT)
                PQuietButton(onClick = { confirmForget = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.genie_forget), color = pc.warn)
                }
            } else {
                SectionLabel(stringResource(R.string.genie_pair_label))
                Text(stringResource(R.string.genie_pair_steps), style = MaterialTheme.typography.bodyMedium, color = pc.ink)
                if (state.code.isNotEmpty()) {
                    Text(state.code, style = MaterialTheme.typography.headlineMedium, color = pc.ink)
                    Text(stringResource(R.string.genie_code_note), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                } else {
                    // The window closed (30 minutes passed, or 5 wrong codes) while the page was open: Share mints a new one.
                    Message(stringResource(R.string.genie_code_none), Say.WAIT)
                }
                PButton(onClick = onShare, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.genie_share)) }
            }
        }

        SectionLabel(stringResource(R.string.genie_log_label))
        if (state.rows.isEmpty()) Text(stringResource(R.string.genie_log_empty), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
        else ActionGroup { for (r in state.rows) InfoRow(rowText(ctx, r)) }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text(stringResource(R.string.genie_forget_title)) },
            text = { Text(stringResource(R.string.genie_forget_body)) },
            confirmButton = {
                TextButton(onClick = { confirmForget = false; onForget() }) { Text(stringResource(R.string.genie_forget_yes), color = pc.warn) }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text(stringResource(R.string.button_cancel)) } },
        )
    }
}

/** Shares the PARENT-CONTROL line (it carries the link's node id and the code: both secrets, so only via Share). */
private fun share(ctx: Context) {
    GenieBinding.freshCodeIfStale(ctx, GenieWindow.Trigger.SHARE) // the parent's tap: mints only if no code is live
    GenieLinkService.sync(ctx) // a live code: the link listens for the pairing
    val line = GenieBinding.pairingLine(ctx) ?: return
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, line)
    ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.genie_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

internal fun rowText(ctx: Context, r: JSONObject): String {
    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(r.optLong("t")))
    if (r.optString("by") == "link") {
        val e = when (r.optString("event")) {
            "paired" -> R.string.genie_e_paired
            "refused_bound" -> R.string.genie_e_refused
            "wrong_code" -> R.string.genie_e_wrong_code
            "pairing_closed" -> R.string.genie_e_closed
            "code_new" -> R.string.genie_e_code_new
            "forgot" -> R.string.genie_e_forgot
            "switch_on" -> R.string.genie_e_on
            "switch_off" -> R.string.genie_e_off
            else -> R.string.genie_a_other
        }
        return "$time · ${ctx.getString(e)}"
    }
    val what = when (r.optString("cmd")) {
        "set" -> GenieWords.action(ctx, r.optString("action")) + " " + ctx.getString(R.string.genie_arrow) + " " +
            if (r.isNull("slot")) ctx.getString(R.string.genie_all_children) else ctx.getString(R.string.genie_child_n, r.optInt("slot"))
        "status" -> ctx.getString(R.string.genie_c_status)
        "diag" -> ctx.getString(R.string.genie_c_diag)
        "ping" -> ctx.getString(R.string.genie_c_ping)
        else -> ctx.getString(R.string.genie_a_other)
    }
    val result = when {
        r.has("outcome") -> GenieWords.outcome(ctx, r.optString("outcome"))
        r.has("error") -> ctx.getString(R.string.genie_o_refused)
        else -> null
    }
    return "$time · $what" + (result?.let { ": $it" } ?: "")
}
