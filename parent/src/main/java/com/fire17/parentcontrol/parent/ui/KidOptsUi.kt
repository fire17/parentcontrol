package com.fire17.parentcontrol.parent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.KidOptsPatch
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.KidOptsLogic
import com.fire17.parentcontrol.parent.logic.KidPrefsLogic
import com.fire17.parentcontrol.parent.logic.SwitcherView
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.OptsView
import com.fire17.parentcontrol.parent.logic.ParentController
import kotlinx.coroutines.launch

/*
 * "On the child's phone": the three switches of the child's phone (core KidOpts.kt), changed from
 * here. Three clearly separate rows, each one sentence. A tap sends `set_opts` at once behind the app
 * lock; on any failure the switch stays where the child's phone last said it was. An older kid app:
 * one calm line, no switches. Built only from Design.kt's parts and the Switch the settings row uses.
 */

@Composable
internal fun KidOptsScreen(controller: ParentController, lock: AppLock, id: String, onBack: () -> Unit, onChanged: () -> Unit) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    if (child == null) { LaunchedEffect(id) { onBack() }; return }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<NetResult?>(null) }
    var lockError by remember { mutableStateOf<String?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)

    // Ask the child's phone what is set now (the same refresh the child's page does on open).
    LaunchedEffect(id) {
        busy = true
        controller.refresh(id)
        busy = false
    }

    fun guarded(send: suspend () -> NetResult) {
        lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) {
            lockError = null
            busy = true
            scope.launch {
                result = send()
                busy = false
                onChanged()
            }
        }
    }

    fun set(patch: KidOptsPatch) = guarded { controller.setOpts(id, patch) }

    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.opts_title), stringResource(R.string.opts_body))
        lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
        if (busy) Busy(R.string.working)
        when (val v = KidOptsLogic.view(child)) {
            OptsView.NeedsKidUpdate -> Message(stringResource(R.string.opts_update_kid), Say.NOTE)
            OptsView.NotYetKnown -> if (!busy) {
                Message(stringResource(R.string.opts_not_known), Say.NOTE)
                PQuietButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    scope.launch { busy = true; controller.refresh(id); busy = false }
                }) { Text(stringResource(R.string.button_try_again)) }
            }
            is OptsView.Toggles -> {
                result?.let { r ->
                    if (r == NetResult.OK) Message(stringResource(R.string.opts_saved), Say.OK)
                    else {
                        Message(stringResource(Words.result(r)), Say.PROBLEM)
                        Message(stringResource(R.string.opts_failed), Say.NOTE)
                    }
                }
                // The app switcher: regular / ours / blocked (SwitcherChoice below; KidPrefs).
                when (val sw = KidPrefsLogic.view(child)) {
                    is SwitcherView.Choice -> SwitcherChoice(sw, !busy) { m -> guarded { controller.setSwitcher(id, m) } }
                    SwitcherView.UpdateThisApp -> ToneCard(Tone.PLAIN) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.opts_sw_title), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.opts_sw_update_parent), style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted)
                        }
                    }
                    SwitcherView.Hidden -> Unit
                }
                OptToggle(R.string.opts_reasons_title, R.string.opts_reasons_desc, v.opts.blockReasons, !busy) {
                    set(KidOptsPatch(blockReasons = it))
                }
                OptToggle(R.string.opts_warnings_title, R.string.opts_warnings_desc, v.opts.timerWarnings, !busy) {
                    set(KidOptsPatch(timerWarnings = it))
                }
            }
        }
    }
}

/** One switch on its own sheet: title, one plain sentence, the switch (shows the kid's last reported value). */
@Composable
private fun OptToggle(title: Int, desc: Int, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    ToneCard(Tone.PLAIN) {
        Row(
            Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted)
            }
            Switch(checked = on, enabled = enabled, onCheckedChange = onChange)
        }
    }
}

/**
 * The app-switcher choice: three rows, one plain sentence each, the kid's current value selected. A
 * kid app too old for "ours" shows that row greyed with one calm "update the app" line.
 */
@Composable
private fun SwitcherChoice(v: SwitcherView.Choice, enabled: Boolean, onPick: (com.fire17.parentcontrol.core.SwitcherMode) -> Unit) {
    ToneCard(Tone.PLAIN) {
        Column(Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.opts_sw_title), style = MaterialTheme.typography.titleSmall)
            for (m in com.fire17.parentcontrol.core.SwitcherMode.entries) {
                val needsUpdate = m == com.fire17.parentcontrol.core.SwitcherMode.OURS && v.oursNeedsUpdate
                val selected = m == v.current
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = selected, enabled = enabled && !needsUpdate, role = Role.RadioButton) { if (!selected) onPick(m) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(selected = selected, onClick = null, enabled = enabled && !needsUpdate)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(SwitcherNames.name(m)), style = MaterialTheme.typography.bodyLarge,
                            color = if (needsUpdate) LocalPColors.current.inkMuted else MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(if (needsUpdate) R.string.opts_sw_ours_update else SwitcherNames.desc(m)),
                            style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted)
                    }
                }
            }
        }
    }
}

internal object SwitcherNames {
    fun name(m: com.fire17.parentcontrol.core.SwitcherMode): Int = when (m) {
        com.fire17.parentcontrol.core.SwitcherMode.REGULAR -> R.string.opts_sw_regular
        com.fire17.parentcontrol.core.SwitcherMode.OURS -> R.string.opts_sw_ours
        com.fire17.parentcontrol.core.SwitcherMode.BLOCKED -> R.string.opts_sw_blocked
    }

    fun desc(m: com.fire17.parentcontrol.core.SwitcherMode): Int = when (m) {
        com.fire17.parentcontrol.core.SwitcherMode.REGULAR -> R.string.opts_sw_regular_desc
        com.fire17.parentcontrol.core.SwitcherMode.OURS -> R.string.opts_sw_ours_desc
        com.fire17.parentcontrol.core.SwitcherMode.BLOCKED -> R.string.opts_sw_blocked_desc
    }
}
