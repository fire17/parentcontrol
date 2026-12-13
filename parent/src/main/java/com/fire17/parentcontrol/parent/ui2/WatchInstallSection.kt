package com.fire17.parentcontrol.parent.ui2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchInstall
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import com.fire17.parentcontrol.parent.logic.WatchInstall.State
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.PButton
import com.fire17.parentcontrol.parent.ui.PField
import com.fire17.parentcontrol.parent.ui.PTextAction
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.SectionLabel
import com.fire17.parentcontrol.parent.ui.Tone
import com.fire17.parentcontrol.parent.ui.ToneCard
import com.fire17.parentcontrol.parent.wear.WatchInstallBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * "התקנה על השעון" / "Install on the watch", a section of the watch page (v2 only: without -Pnext there is no
 * installer and nothing of this is shown). Every button goes through the app lock first ([guarded]), like every other
 * change on that page. Nothing runs before "Set up" (WatchInstallGate): opening the page alone searches the network
 * only after set-up, and only while not paired.
 */

@Composable
internal fun WatchInstallSection(guarded: (() -> Unit) -> Unit) {
    if (!WatchInstallBridge.available) return
    val ctx = LocalContext.current
    val pc = LocalPColors.current
    val state by WatchInstallBridge.state.collectAsState()
    val seen by WatchInstallBridge.pairingSeen.collectAsState()
    val progress by WatchInstallBridge.progress.collectAsState()
    var carried by remember { mutableStateOf<WatchApp?>(null) }
    var carriedRead by remember { mutableStateOf(false) }
    var lastSeen by remember { mutableStateOf<Long?>(null) }
    var code by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf("") }
    var connectAddr by remember { mutableStateOf("") }
    val supported = WatchInstallBridge.supported()

    LaunchedEffect(Unit) {
        carried = withContext(Dispatchers.IO) { WatchInstallBridge.carried(ctx) }
        carriedRead = true
    }
    LaunchedEffect(state) { lastSeen = WatchInstallBridge.lastSeenCode(ctx) }
    DisposableEffect(Unit) {
        WatchInstallBridge.pageOpened(ctx)
        onDispose { WatchInstallBridge.pageClosed(ctx) }
    }

    SectionLabel(stringResource(R.string.wi_title))
    ToneCard(Tone.PLAIN) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.wi_intro), style = MaterialTheme.typography.bodyMedium, color = pc.inkMuted)
            val c = carried
            when {
                !carriedRead -> Unit
                c == null -> Message(stringResource(R.string.wi_nothing_carried), Say.NOTE)
                else -> {
                    Text(stringResource(R.string.wi_carried, c.versionName), style = MaterialTheme.typography.bodyMedium)
                    // Which trial build this phone runs (version code + commit), for telling trials apart.
                    Text(stringResource(R.string.wi_build_line, appVersionCode(ctx), stringResource(R.string.wi_build_id)),
                        style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                    if (state !is State.NotStarted && state !is State.NotPaired) {
                        val onWatch = (state as? State.Done)?.versionName?.let { stringResource(R.string.wi_on_watch, it) }
                            ?: lastSeen?.let { seenCode -> stringResource(R.string.wi_on_watch, if (seenCode == c.versionCode) c.versionName else "#$seenCode") }
                            ?: stringResource(R.string.wi_on_watch_unknown)
                        Text(onWatch, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (carriedRead && c != null) {
                if (!supported) Message(stringResource(R.string.wi_phone_too_old), Say.NOTE)
                else Body(state, progress, c, lastSeen, seen, code, manual, onCode = { code = it.filter { ch -> ch.isDigit() || ch == ' ' }.take(7) },
                    onManual = { manual = it.take(21) }, connectAddr = connectAddr, onConnectAddr = { connectAddr = it.take(21) }, guarded = guarded)
            }
        }
    }

}

@Composable
private fun Body(
    state: State, progress: WatchInstallBridge.Progress?, carried: WatchApp, lastSeen: Long?, seen: String?, code: String, manual: String,
    onCode: (String) -> Unit, onManual: (String) -> Unit, connectAddr: String, onConnectAddr: (String) -> Unit, guarded: (() -> Unit) -> Unit,
) {
    val ctx = LocalContext.current
    val pc = LocalPColors.current
    when (state) {
        State.NotStarted -> {
            PButton(onClick = { guarded { WatchInstallBridge.setUp(ctx) } }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.wi_setup_button)) }
            Text(stringResource(R.string.wi_setup_note), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
        }
        State.NotPaired -> PairForm(state, seen, code, manual, onCode, onManual, guarded)
        State.Pairing -> StepLine(progress ?: WatchInstallBridge.Progress(WatchInstall.Step.PAIRING))
        is State.Failed -> if (!state.paired) {
            FailureLines(state)
            PairForm(state, seen, code, manual, onCode, onManual, guarded)
        } else {
            FailureLines(state)
            // Not found by the network search: the watch's CONNECT address can be typed (main Wireless debugging screen).
            if (state.reason == Reason.WATCH_NOT_FOUND) ConnectAddressPart(connectAddr, onConnectAddr, guarded)
            InstallPart(state, carried, lastSeen, guarded)
            // The watch refused our key: offer pairing again right here (the retry button stays too).
            if (state.reason == Reason.KEY_REFUSED) PairForm(state, seen, code, manual, onCode, onManual, guarded)
        }
        State.Searching, State.Connecting, State.Installing ->
            StepLine(progress ?: WatchInstallBridge.Progress(WatchInstall.Step.SEARCHING_WATCH))
        is State.Paired -> {
            Message(stringResource(R.string.wi_paired), Say.OK)
            InstallPart(state, carried, lastSeen, guarded)
        }
        is State.Done -> {
            Message(stringResource(if (state.installedNow) R.string.wi_done_now else R.string.wi_done_current, state.versionName), Say.OK)
            InstallPart(state, carried, lastSeen, guarded)
        }
    }
}

@Composable
private fun PairForm(state: State, seen: String?, code: String, manual: String, onCode: (String) -> Unit, onManual: (String) -> Unit, guarded: (() -> Unit) -> Unit) {
    val ctx = LocalContext.current
    Text(stringResource(R.string.wi_steps_title), style = MaterialTheme.typography.titleSmall)
    for (s in listOf(R.string.wi_step1, R.string.wi_step2, R.string.wi_step3, R.string.wi_step3b, R.string.wi_step4))
        Text(stringResource(s), style = MaterialTheme.typography.bodyMedium)
    // AOSP: a paired key expires after 7 days without a connection (Settings.Global.DEFAULT_ADB_ALLOWED_CONNECTION_TIME).
    Message(stringResource(R.string.wi_step_timeout), Say.NOTE)
    if (seen != null) Message(stringResource(R.string.wi_found, seen), Say.OK)
    else Message(stringResource(R.string.wi_searching_pair), Say.WAIT)
    PField(code, onCode, stringResource(R.string.wi_code_label), helper = stringResource(R.string.wi_code_helper),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
    if (seen == null) PField(manual, onManual, stringResource(R.string.wi_manual_label), helper = stringResource(R.string.wi_manual_helper),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    PButton(
        onClick = { guarded { WatchInstallBridge.pair(ctx, code, manual.takeIf { seen == null }) } },
        enabled = WatchInstall.cleanCode(code) != null,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.wi_pair_button)) }
}

@Composable
private fun ConnectAddressPart(addr: String, onAddr: (String) -> Unit, guarded: (() -> Unit) -> Unit) {
    val ctx = LocalContext.current
    PField(addr, onAddr, stringResource(R.string.wi_connect_label), helper = stringResource(R.string.wi_connect_helper),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    PButton(
        onClick = { guarded { WatchInstallBridge.install(ctx, addr) } },
        enabled = WatchInstall.parseAddress(addr) != null,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.wi_connect_button)) }
}

@Composable
private fun InstallPart(state: State, carried: WatchApp, lastSeen: Long?, guarded: (() -> Unit) -> Unit) {
    val ctx = LocalContext.current
    when (WatchInstall.button(state, carried, lastSeen)) {
        WatchInstall.Button.INSTALL -> PButton(onClick = { guarded { WatchInstallBridge.install(ctx) } }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.wi_install_button))
        }
        WatchInstall.Button.UPDATE -> PButton(onClick = { guarded { WatchInstallBridge.install(ctx) } }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.wi_update_button))
        }
        WatchInstall.Button.NONE -> Unit
    }
    Message(stringResource(R.string.wi_needs_debugging), Say.NOTE)
    AutoUpdatePart(guarded)
    PTextAction(stringResource(R.string.wi_forget), onClick = { guarded { WatchInstallBridge.forget(ctx) } }, color = LocalPColors.current.warn)
}

@Composable
private fun reasonText(r: Reason): String = stringResource(
    when (r) {
        Reason.PHONE_TOO_OLD -> R.string.wi_phone_too_old
        Reason.NOTHING_CARRIED -> R.string.wi_nothing_carried
        Reason.BAD_CODE -> R.string.wi_err_bad_code
        Reason.PAIRING_NOT_FOUND -> R.string.wi_err_pairing_not_found
        Reason.WRONG_CODE -> R.string.wi_err_wrong_code
        Reason.PAIRING_PROTOCOL -> R.string.wi_err_pairing_protocol
        Reason.WATCH_NOT_FOUND -> R.string.wi_err_watch_not_found
        Reason.TLS_FAILED -> R.string.wi_err_tls
        Reason.CLIENT_KEY_FAILED -> R.string.wi_err_client_key
        Reason.KEY_REFUSED -> R.string.wi_err_not_paired
        Reason.NOT_A_WATCH -> R.string.wi_err_not_a_watch
        Reason.COMMAND_REFUSED -> R.string.wi_err_command_refused
        Reason.NEWER_ON_WATCH -> R.string.wi_err_newer
        Reason.INSTALL_REFUSED -> R.string.wi_err_install_refused
        Reason.CONNECTION_LOST -> R.string.wi_err_connection
        Reason.OTHER -> R.string.wi_err_other
    }
)

/** The failure's sentence, then (when there is one) the step's detail on its own line: e.g. the watch's INSTALL_FAILED code. */
@Composable
private fun FailureLines(f: State.Failed) {
    Message(reasonText(f.reason), Say.PROBLEM)
    f.detail?.let {
        Text(stringResource(R.string.wi_err_detail, f.reason.name, it), style = MaterialTheme.typography.bodySmall,
            color = LocalPColors.current.inkMuted, modifier = Modifier.padding(start = 28.dp))
    }
}

/** The step a busy run is on, in words (and the percent while sending), so a screenshot shows where it was. */
@Composable
private fun StepLine(p: WatchInstallBridge.Progress) {
    val text = when (p.step) {
        WatchInstall.Step.SEARCHING_PAIRING -> stringResource(R.string.wi_searching_pair)
        WatchInstall.Step.PAIRING -> stringResource(R.string.wi_pairing)
        WatchInstall.Step.SEARCHING_WATCH -> stringResource(R.string.wi_searching)
        WatchInstall.Step.CONNECTING -> stringResource(R.string.wi_connecting)
        WatchInstall.Step.CHECKING_DEVICE -> stringResource(R.string.wi_checking)
        WatchInstall.Step.SENDING -> stringResource(R.string.wi_sending, p.percent)
        WatchInstall.Step.WAITING_FOR_WATCH -> stringResource(R.string.wi_installing)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        androidx.compose.material3.CircularProgressIndicator(Modifier.padding(2.dp).size(18.dp), strokeWidth = 2.dp, color = LocalPColors.current.inkMuted)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalPColors.current.inkMuted)
    }
}

private fun appVersionCode(ctx: android.content.Context): Long = try {
    @Suppress("DEPRECATION")
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
} catch (e: Exception) { -1 }

/**
 * Automatic update: the switch (ON by default once paired, behind the app lock), the honest limit, and one line about
 * the last automatic attempt. Turning it off returns exactly the manual behaviour.
 */
@Composable
private fun AutoUpdatePart(guarded: (() -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val pc = LocalPColors.current
    var on by remember { mutableStateOf(WatchInstallBridge.autoUpdate(ctx)) }
    val last = remember(WatchInstallBridge.state.collectAsState().value) { WatchInstallBridge.autoLast(ctx) }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.wi_auto), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.wi_auto_note), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = { v -> guarded { if (WatchInstallBridge.setAutoUpdate(ctx, v)) on = v } })
    }
    val line = when (last) {
        is com.fire17.parentcontrol.parent.logic.WatchAutoUpdate.Last.NotFound -> stringResource(R.string.wi_auto_last_not_found, hhmm(last.at))
        is com.fire17.parentcontrol.parent.logic.WatchAutoUpdate.Last.Updated -> stringResource(R.string.wi_auto_last_updated, last.versionName)
        is com.fire17.parentcontrol.parent.logic.WatchAutoUpdate.Last.AlreadyCurrent -> stringResource(R.string.wi_auto_last_current, last.versionName)
        is com.fire17.parentcontrol.parent.logic.WatchAutoUpdate.Last.Failed -> stringResource(R.string.wi_auto_last_failed, hhmm(last.at), last.reason)
        null -> null
    }
    if (on && line != null) Text(line, style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
}

private fun hhmm(ms: Long): String = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(ms))
