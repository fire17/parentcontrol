package com.fire17.parentcontrol.parent.ui2

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.android.OneTapPrefs
import com.fire17.parentcontrol.parent.android.OneTapWidget
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.WearGate
import com.fire17.parentcontrol.parent.ui.ActionGroup
import com.fire17.parentcontrol.parent.ui.BackRow
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.Page
import com.fire17.parentcontrol.parent.ui.PageTitle
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.SectionLabel
import com.fire17.parentcontrol.parent.ui.SelectMark
import com.fire17.parentcontrol.parent.ui.Tone
import com.fire17.parentcontrol.parent.ui.ToneCard
import com.fire17.parentcontrol.parent.ui.Words
import com.fire17.parentcontrol.parent.ui.rowDivider
import com.fire17.parentcontrol.parent.wear.WearBridge

/*
 * "שעון ולחיצה אחת" (parent v2 only, Settings → This phone). The one-tap switch (DEFAULT OFF) with its
 * warning, the buttons shown on the watch and the widget, the child they act on, and whether a watch is
 * connected. Every change here goes through the app lock first (AppLock.guard, like any other change).
 */

@Composable
internal fun WatchPage(controller: ParentController, lock: AppLock, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val pc = LocalPColors.current
    val vault by controller.vault.collectAsState()
    val title = stringResource(R.string.lock_title)
    val sub = stringResource(R.string.lock_subtitle_change)
    var on by remember { mutableStateOf(OneTapPrefs.isOn(ctx)) }
    var buttons by remember { mutableStateOf(OneTapPrefs.buttons(ctx)) }
    var stored by remember { mutableStateOf(OneTapPrefs.child(ctx)) }
    var lockError by remember { mutableStateOf<String?>(null) }
    var saveFailed by remember { mutableStateOf(false) }
    var watch by remember { mutableStateOf<Boolean?>(null) }
    // WearGate decides (PAGE_OPENED): ASK_CONNECTED only while one-tap is on, and again right after it is turned
    // on; with it off this page calls nothing in Play services.
    ScreenshotsAllowedWhileShown()
    LaunchedEffect(on) {
        watch = null
        if (WearGate.act(WearGate.Event.PAGE_OPENED, OneTapPrefs.isOn(ctx), OneTapPrefs.offOwed(ctx)) == WearGate.Do.ASK_CONNECTED)
            WearBridge.connected(ctx) { watch = it }
    }

    /** Every setting here changes what one tap does: behind the app lock, then saved, then widget + watch told. */
    fun guarded(change: () -> Boolean) {
        lock.guard(title, sub, onFail = { lockError = it?.toString() }) {
            lockError = null
            saveFailed = !change()
            OneTapWidget.refreshAll(ctx)
            WearBridge.on(ctx, WearGate.Event.SETTINGS_CHANGED)
        }
    }

    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.ot_title), stringResource(R.string.ot_intro))

        // The switch and its warning.
        ToneCard(if (on) Tone.WARN else Tone.PLAIN) {
            Row(
                Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.ot_switch), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.ot_warning), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                }
                Switch(checked = on, onCheckedChange = { v -> guarded { OneTapPrefs.setOn(ctx, v).also { if (it) on = v } } })
            }
        }

        // Which buttons (1 to 5; the last one cannot be removed).
        SectionLabel(stringResource(R.string.ot_buttons))
        ActionGroup {
            OneTap.Action.entries.forEachIndexed { i, a ->
                val picked = a in buttons
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Checkbox) {
                        val next = OneTap.toggle(buttons, a)
                        if (next != buttons) guarded { OneTapPrefs.setButtons(ctx, next).also { if (it) buttons = next } }
                    }.rowDivider(i < OneTap.Action.entries.lastIndex, pc.hairline).heightIn(min = 56.dp)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(OneTapWidget.label(a)), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    SelectMark(picked)
                }
            }
        }
        Message(stringResource(R.string.ot_buttons_note), Say.NOTE)

        // "Until the morning": the hour the lock ends (shown when that button is chosen). Behind the app lock too.
        if (OneTap.Action.LOCK_MORNING in buttons) {
            var morning by remember { mutableStateOf(OneTapPrefs.morningMinute(ctx)) }
            SectionLabel(stringResource(R.string.ot_morning_hour))
            ActionGroup {
                com.fire17.parentcontrol.parent.logic.Morning.CHOICES.forEachIndexed { i, m ->
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.RadioButton) {
                            if (m != morning) guarded { OneTapPrefs.setMorningMinute(ctx, m).also { if (it) morning = m } }
                        }.rowDivider(i < com.fire17.parentcontrol.parent.logic.Morning.CHOICES.lastIndex, pc.hairline).heightIn(min = 48.dp)
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(com.fire17.parentcontrol.parent.logic.Morning.label(m), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        SelectMark(m == morning)
                    }
                }
            }
            Message(stringResource(R.string.ot_morning_note, com.fire17.parentcontrol.parent.logic.Morning.label(morning)), Say.NOTE)
        }

        // Which child (only when there are several).
        if (vault.children.size >= 2) {
            val current = OneTap.childFor(stored, vault.children.map { it.id })
            SectionLabel(stringResource(R.string.ot_child))
            ActionGroup {
                vault.children.forEachIndexed { i, c ->
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.RadioButton) {
                            if (c.id != current) guarded { OneTapPrefs.setChild(ctx, c.id).also { if (it) stored = c.id } }
                        }.rowDivider(i < vault.children.lastIndex, pc.hairline).heightIn(min = 56.dp)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(Words.childName(c.name), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        SelectMark(c.id == current)
                    }
                }
            }
            if (current == null) Message(stringResource(R.string.ot_child_none), Say.PROBLEM)
        }

        // Is a watch connected? Asked only while on; off = a plain line, nothing asked.
        SectionLabel(stringResource(R.string.ot_watch))
        if (on) Message(
            stringResource(when (watch) { true -> R.string.ot_watch_yes; false -> R.string.ot_watch_no; null -> R.string.ot_watch_unknown }),
            if (watch == true) Say.OK else Say.NOTE,
        ) else Message(stringResource(R.string.ot_watch_when_on), Say.NOTE)

        // Install / update the watch app carried inside this app (v2 only; shows nothing without -Pnext). Every button
        // goes through the app lock first, like the rest of this page.
        WatchInstallSection(guarded = { action -> lock.guard(title, sub, onFail = { lockError = it?.toString() }) { lockError = null; action() } })

        lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
        if (saveFailed) Message(stringResource(R.string.ot_save_failed), Say.PROBLEM)
    }
}

/**
 * SCREENSHOT EXCEPTION (owner's request, lead's ok 2026-12-13): the whole app is FLAG_SECURE (MainActivity), EXCEPT
 * this watch page while it is on screen, so the owner can screenshot an install failure. Nothing secret is drawn here:
 * no child name, no kid pairing text, no Genie line (the watch's own pairing code typed here is single-use and only
 * works on his Wi-Fi during the watch's pairing screen). The flag is set again when the page leaves. This is the ONLY
 * place FLAG_SECURE is cleared; WatchInstallTest.onlyTheWatchPageAllowsScreenshots pins that list.
 */
@Composable
private fun ScreenshotsAllowedWhileShown() {
    val activity = LocalContext.current as? android.app.Activity ?: return
    androidx.compose.runtime.DisposableEffect(activity) {
        activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
