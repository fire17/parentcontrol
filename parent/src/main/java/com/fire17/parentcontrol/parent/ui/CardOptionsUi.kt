package com.fire17.parentcontrol.parent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Show
import com.fire17.parentcontrol.core.Tap
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.CardOptions
import com.fire17.parentcontrol.parent.logic.CardOptionsView
import com.fire17.parentcontrol.parent.logic.MsgCheck

/*
 * "What the child sees" per app (logic/CardOptions.kt), inside an app's card in "apps and time", and the
 * general message on top of that screen. Passive edits on the screen's draft: they go out with its ONE
 * save (set_rules, behind the app lock), like Open / Locked and the daily time.
 */

/** The three choices of one app's card, for a locked app or one with a daily time. */
@Composable
internal fun CardOptionsSection(view: CardOptionsView, draft: PassiveRules, pkg: String, enabled: Boolean, onDraft: (PassiveRules) -> Unit) {
    if (!CardOptions.applies(draft, pkg)) return
    when (view) {
        CardOptionsView.Hidden -> return
        CardOptionsView.NeedsKidUpdate -> { Message(stringResource(R.string.cd_needs_update), Say.NOTE); return }
        is CardOptionsView.Edit -> Unit
    }
    val lockOnly = (view as CardOptionsView.Edit).lockOnly
    val show = CardOptions.showOf(draft, pkg)
    val tap = CardOptions.tapOf(draft, pkg)

    SectionLabel(stringResource(R.string.cd_show_title))
    ChoiceGrid(listOf(Show.WHEN_OPEN, Show.ALWAYS, Show.NEVER), 1,
        label = { s -> stringResource(when (s) { Show.WHEN_OPEN -> R.string.cd_show_when_open; Show.ALWAYS -> R.string.cd_show_always; Show.NEVER -> R.string.cd_show_never }) },
        selected = { it == show }, enabled = enabled) { onDraft(CardOptions.setShow(draft, pkg, it)) }
    if (show == Show.NEVER) Message(stringResource(R.string.cd_show_never_note), Say.NOTE)

    if (CardOptions.showsTap(draft, pkg, lockOnly)) {
        SectionLabel(stringResource(R.string.cd_tap_title))
        ChoiceGrid(listOf(Tap.ASK, Tap.MESSAGE, Tap.NOTHING), 1,
            label = { t -> stringResource(when (t) { Tap.ASK -> R.string.cd_tap_ask; Tap.MESSAGE -> R.string.cd_tap_message; Tap.NOTHING -> R.string.cd_tap_nothing }) },
            selected = { it == tap }, enabled = enabled) { onDraft(CardOptions.setTap(draft, pkg, it)) }
        if (tap == Tap.ASK && !draft.look.childMayAsk) Message(stringResource(R.string.cd_tap_ask_off), Say.NOTE)
    }
    if (lockOnly) Message(stringResource(R.string.cd_lock_only_note), Say.NOTE)

    MsgField(
        title = stringResource(R.string.cd_msg_title), desc = stringResource(R.string.cd_msg_desc),
        stored = CardOptions.msgOf(draft, pkg), key = pkg, enabled = enabled,
    ) { onDraft(CardOptions.setMsg(draft, pkg, it)) }
}

/** The general message (every app without its own), on top of "apps and time". */
@Composable
internal fun GeneralMsgCard(view: CardOptionsView, baseline: PassiveRules, draft: PassiveRules, enabled: Boolean, onDraft: (PassiveRules) -> Unit) {
    if (view !is CardOptionsView.Edit) return
    ToneCard(Tone.PLAIN) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MsgField(
                title = stringResource(R.string.cd_general_title), desc = stringResource(R.string.cd_general_desc),
                stored = draft.msg, key = "general", enabled = enabled, unsaved = baseline.msg != draft.msg,
            ) { onDraft(CardOptions.setGeneralMsg(draft, it)) }
        }
    }
}

/**
 * A short plain text: the remaining characters under it, trimmed when saved, control characters refused
 * with one calm line (the field keeps what it had). [stored] is the draft's value; when the draft changes
 * from outside (e.g. "discard"), the field follows it.
 */
@Composable
private fun MsgField(title: String, desc: String, stored: String?, key: String, enabled: Boolean, unsaved: Boolean = false, onValue: (String?) -> Unit) {
    val pc = LocalPColors.current
    var text by remember(key) { mutableStateOf(stored ?: "") }
    var bad by remember(key) { mutableStateOf(false) }
    LaunchedEffect(stored) {
        if ((CardOptions.checkMsg(text) as? MsgCheck.Ok)?.value != stored) { text = stored ?: ""; bad = false }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
        }
        if (unsaved) UnsavedMark()
    }
    PField(
        value = text,
        onValueChange = { raw ->
            if (!enabled) return@PField
            val capped = CardOptions.cap(raw)
            when (val c = CardOptions.checkMsg(capped)) {
                MsgCheck.Bad -> bad = true
                is MsgCheck.Ok -> { bad = false; text = capped; if (c.value != stored) onValue(c.value) }
            }
        },
        label = null,
        placeholder = stringResource(R.string.cd_msg_placeholder),
        helper = stringResource(R.string.cd_msg_left, CardOptions.left(text)),
        error = if (bad) stringResource(R.string.cd_msg_bad) else null,
    )
}
