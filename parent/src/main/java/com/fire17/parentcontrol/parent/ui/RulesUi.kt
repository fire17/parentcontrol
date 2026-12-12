package com.fire17.parentcontrol.parent.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.AppsResult
import com.fire17.parentcontrol.parent.logic.CardOptions
import com.fire17.parentcontrol.parent.logic.CardOptionsView
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.LaterEdit
import com.fire17.parentcontrol.parent.logic.LaterForm
import com.fire17.parentcontrol.parent.logic.LaterKind
import com.fire17.parentcontrol.parent.logic.LaterRow
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.NowAction
import com.fire17.parentcontrol.parent.logic.NowChoices
import com.fire17.parentcontrol.parent.logic.NowOps
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesEdit
import com.fire17.parentcontrol.parent.logic.RulesNotice
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.format.DateTimeFormatter

/*
 * Rules v2 screens (RULES-V2 §2, §4.9, §9): "Apps and time" (the normal day per app) and "Right now"
 * (one-time changes). Built only from the design system in Design.kt; nothing is coloured except the
 * modes, warn and wait. Honesty rule (§9): the parent NEVER sees minutes used or time left; every timer
 * reads "counted on the child's phone".
 *
 * Seams left for later lanes: the weekly schedule editor (a section under "Right now" on the child
 * screen), the child's requests inbox (above "Right now"), styles/looks (a row in the settings group).
 */

// ------------------------------------------------------------------------------------ words

internal object RulesWords {
    fun notice(n: RulesNotice): Int = when (n) {
        RulesNotice.CONFLICT -> R.string.rn_notice_CONFLICT
        RulesNotice.KID_COULD_NOT_SAVE -> R.string.rn_notice_KID_COULD_NOT_SAVE
        RulesNotice.REJECTED -> R.string.rn_notice_REJECTED
        RulesNotice.EXPIRED -> R.string.rn_notice_EXPIRED
        RulesNotice.GONE -> R.string.rn_notice_GONE
    }

    /** "15 דק׳", "שעה", "שעה וחצי", "2 שעות". */
    @Composable
    fun minutes(m: Int): String = when {
        m == 60 -> stringResource(R.string.rn_hour_one)
        m == 90 -> stringResource(R.string.rn_hour_half)
        m % 60 == 0 -> stringResource(R.string.rn_hours, m / 60)
        else -> stringResource(R.string.rn_minutes, m)
    }

    /** Minute of day as HH:mm (Latin digits, read left to right in Hebrew too). */
    fun clock(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)

    /** An instant as HH:mm in the rules' zone (the parent's zone, §7). */
    fun at(rules: Rules, t: Long): String = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(t).atZone(rules.zone))

    /** The limit line of an app with a timer, always with where it is counted. */
    @Composable
    fun limitLine(minutes: Int, resetAt: Int?): String =
        if (resetAt != null) stringResource(R.string.rn_limit_line, minutes(minutes), clock(resetAt))
        else stringResource(R.string.rn_limit_line_manual, minutes(minutes))
}

// ------------------------------------------------------------------------------------ drawn glyphs

/** A padlock: closed = locked, shackle lifted to one side = open. The SHAPE tells the state. */
@Composable
internal fun PadlockGlyph(open: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        drawRoundRect(color, topLeft = Offset(0.18f * s, 0.44f * s), size = Size(0.64f * s, 0.46f * s),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.10f * s), style = Stroke(width = w))
        val left = 0.30f * s
        val right = 0.70f * s
        val top = if (open) 0.04f * s else 0.10f * s
        drawArc(color, 180f, 180f, false, topLeft = Offset(left, top), size = Size(right - left, 0.40f * s), style = Stroke(width = w, cap = StrokeCap.Round))
        val mid = top + 0.20f * s
        drawLine(color, Offset(right, mid), Offset(right, if (open) 0.30f * s else 0.44f * s), strokeWidth = w, cap = StrokeCap.Round)
        if (!open) drawLine(color, Offset(left, mid), Offset(left, 0.44f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawCircle(color, radius = 0.06f * s, center = Offset(0.5f * s, 0.66f * s))
    }
}

/** An hourglass: "a daily time" (not the clock face, which means "waiting for the phone"). */
@Composable
internal fun HourglassGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        drawLine(color, Offset(0.22f * s, 0.12f * s), Offset(0.78f * s, 0.12f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(0.22f * s, 0.88f * s), Offset(0.78f * s, 0.88f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(0.30f * s, 0.14f * s), Offset(0.70f * s, 0.86f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(0.70f * s, 0.14f * s), Offset(0.30f * s, 0.86f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

/** A phone receiver: "calls only". */
@Composable
internal fun HandsetGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.14f * s
        drawArc(color, 200f, 140f, false, topLeft = Offset(0.12f * s, 0.20f * s), size = Size(0.76f * s, 0.76f * s), style = Stroke(width = w, cap = StrokeCap.Round))
        drawRoundRect(color, topLeft = Offset(0.08f * s, 0.42f * s), size = Size(0.24f * s, 0.16f * s), cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.06f * s))
        drawRoundRect(color, topLeft = Offset(0.68f * s, 0.42f * s), size = Size(0.24f * s, 0.16f * s), cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.06f * s))
    }
}

/** Four small tiles: "one app". */
@Composable
internal fun TilesGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.09f * s
        val r = androidx.compose.ui.geometry.CornerRadius(0.08f * s)
        for ((x, y) in listOf(0.12f to 0.12f, 0.56f to 0.12f, 0.12f to 0.56f)) {
            drawRoundRect(color, topLeft = Offset(x * s, y * s), size = Size(0.32f * s, 0.32f * s), cornerRadius = r, style = Stroke(width = w))
        }
        drawRoundRect(color, topLeft = Offset(0.56f * s, 0.56f * s), size = Size(0.32f * s, 0.32f * s), cornerRadius = r)
    }
}

// ------------------------------------------------------------------------------------ small parts

/**
 * One choice among a few ("30 דק׳", "00:00"). Selected = ink fill with a tick, so it is told by
 * shape and weight, never by hue. A full 48dp target; long labels wrap to two lines on purpose.
 */
@Composable
internal fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalPColors.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (selected) c.ink else c.surface)
            .border(1.dp, if (selected) c.ink else c.outline, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (selected) {
            Canvas(Modifier.size(14.dp)) {
                val s = size.minDimension
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(0.12f * s, 0.54f * s); lineTo(0.40f * s, 0.80f * s); lineTo(0.90f * s, 0.22f * s) }
                drawPath(p, c.onInk, style = Stroke(width = 0.16f * s, cap = StrokeCap.Round))
            }
            Spacer(Modifier.size(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) c.onInk else c.ink, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Choices laid out [perRow] to a row, equal widths. */
@Composable
internal fun <T> ChoiceGrid(items: List<T>, perRow: Int, label: @Composable (T) -> String, selected: (T) -> Boolean, enabled: Boolean = true, onPick: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in items.chunked(perRow)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (it in row) Choice(label(it), selected(it), Modifier.weight(1f), enabled) { onPick(it) }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Open / Locked, side by side; each half has its own padlock shape and word. */
@Composable
internal fun AccessSwitch(value: Access, enabled: Boolean = true, onChange: (Access) -> Unit) {
    val c = LocalPColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (a in listOf(Access.OPEN, Access.LOCKED)) {
            val sel = a == value
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.weight(1f).heightIn(min = 52.dp).clip(shape)
                    .background(if (sel) c.ink else c.surface)
                    .border(1.dp, if (sel) c.ink else c.outline, shape)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onChange(a) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                PadlockGlyph(open = a == Access.OPEN, color = if (sel) c.onInk else c.ink, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(if (a == Access.OPEN) R.string.rn_open else R.string.rn_locked), style = MaterialTheme.typography.labelLarge,
                    color = if (sel) c.onInk else c.ink, maxLines = 1)
            }
        }
    }
}

@Composable
private fun RuleAppIcon(png: ByteArray?, @Suppress("UNUSED_PARAMETER") tick: Int) {
    val bmp = remember(png) { png?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(32.dp))
    else Spacer(Modifier.size(32.dp))
}

/** "Not saved": a clock glyph and the words, in the waiting colour. */
@Composable
internal fun UnsavedMark() { // internal: also CardOptionsUi.kt
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ClockGlyph(Wait, Modifier.size(14.dp))
        Text(stringResource(R.string.rn_unsaved_mark), style = MaterialTheme.typography.labelSmall, color = Wait, maxLines = 1)
    }
}

// ------------------------------------------------------------------------------------ apps and time

/**
 * "Apps and time" for one v2 child: one row per installed app; a tap opens its card (Open/Locked, a
 * daily time, when it starts over, "reset now"). "Every other app" on top. Edits stay local, are
 * marked "not saved", and go out with ONE save (set_rules, behind the app lock).
 */
@Composable
internal fun AppsTimeScreen(
    controller: ParentController, lock: AppLock, id: String, onBack: () -> Unit, onChanged: () -> Unit,
    initialOpen: String? = null,
    /** Screenshots only: an edit already made but not saved. */
    initialEdit: ((PassiveRules) -> PassiveRules)? = null,
) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    val saved0 = child?.v2?.editBase()
    val from0 = child?.v2?.editFrom()
    if (child == null || saved0 == null || from0 == null) { LaunchedEffect(id) { onBack() }; return }
    val scope = rememberCoroutineScope()
    // What this screen's draft is built from, taken ONCE when it opens and sent with Save (ParentController.applyRules):
    // rules another parent saved while this screen was open are then never overwritten by this older copy.
    val openedFrom = remember { from0 }
    var baseline by remember { mutableStateOf(saved0) }
    var draft by remember { mutableStateOf(initialEdit?.invoke(saved0) ?: saved0) }
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var error by remember { mutableStateOf<NetResult?>(null) }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(initialOpen) }
    var iconTick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<Pair<String, Say>?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)
    val pc = LocalPColors.current

    suspend fun load() {
        when (val r = controller.apps(id)) {
            is AppsResult.Ok -> { apps = r.apps; controller.loadIcons(id, r.apps.map { it.pkg }) { iconTick++ } }
            is AppsResult.Failed -> error = r.result
        }
    }
    LaunchedEffect(id) { load() }

    val changes = RulesEdit.changeCount(baseline, draft) + CardOptions.extraCount(baseline, draft) // + show / tap / messages (CardOptionsUi.kt)
    val cardView = CardOptions.view(child)
    val savedRules = child.v2.known?.rules
    val okText = stringResource(R.string.rn_saved)
    val failFmt = stringResource(R.string.lock_failed, "%s")
    val resultText = remember { mutableStateOf<Int?>(null) }

    fun guarded(action: suspend () -> NetResult, after: (NetResult) -> Unit = {}) {
        lock.guard(lockTitle, lockSub, onFail = { info = failFmt.replace("%s", it?.toString() ?: "") to Say.PROBLEM }) {
            busy = true; info = null
            scope.launch { val r = action(); busy = false; resultText.value = if (r == NetResult.OK) null else Words.result(r); after(r); onChanged() }
        }
    }

    Column(Modifier.fillMaxSize().pagePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val list = apps
        val rows = if (list != null) RulesEdit.rows(list, baseline, draft, query) else emptyList()
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { BackRow(onBack) }
            item { PageTitle(stringResource(R.string.rn_apps_title), stringResource(R.string.rn_apps_body)) }
            item {
                // Every other app: the default for every app without its own card, incl. apps installed later.
                ToneCard(Tone.PLAIN) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.rn_others), style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.rn_others_desc), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                            }
                            if (baseline.base.others != draft.base.others) UnsavedMark()
                        }
                        AccessSwitch(draft.base.others, enabled = !busy) { draft = RulesEdit.setOthers(draft, it) }
                    }
                }
            }
            item { GeneralMsgCard(cardView, baseline, draft, enabled = !busy) { draft = it } } // the general message (CardOptionsUi.kt)
            when {
                error != null -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Message(stringResource(Words.result(error!!)), Say.PROBLEM)
                        PQuietButton(modifier = Modifier.fillMaxWidth(), onClick = { error = null; scope.launch { load() } }) { Text(stringResource(R.string.button_try_again)) }
                    }
                }
                list == null -> item { Busy(R.string.apps_loading) }
                else -> {
                    item {
                        PField(value = query, onValueChange = { query = it }, label = null, placeholder = stringResource(R.string.apps_search),
                            leading = { SearchGlyph(pc.inkMuted, Modifier.size(18.dp)) })
                    }
                    itemsIndexed(rows, key = { _, r -> r.pkg }) { _, r ->
                        val isOpen = open == r.pkg
                        val shape = SheetShape
                        Column(Modifier.fillMaxWidth().clip(shape).background(pc.surface).border(if (isOpen) 1.5.dp else 1.dp, if (isOpen) pc.ink else pc.hairline, shape)) {
                            Row(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) { open = if (isOpen) null else r.pkg }
                                    .heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                AppTile { RuleAppIcon(controller.icons.get(id, r.pkg), iconTick) }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(r.label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val line = when {
                                        r.minutes != null -> RulesWords.limitLine(r.minutes!!, r.resetAt)
                                        r.followsOthers -> stringResource(R.string.rn_follows_others)
                                        else -> null
                                    }
                                    if (line != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (r.minutes != null) HourglassGlyph(pc.inkMuted, Modifier.size(16.dp))
                                        Text(line, style = MaterialTheme.typography.bodySmall, color = pc.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (r.changed || CardOptions.changed(baseline, draft, r.pkg)) UnsavedMark()
                                }
                                // The state in force in the draft: word + padlock shape (never colour alone).
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PadlockGlyph(open = r.access == Access.OPEN, color = pc.ink, modifier = Modifier.size(16.dp))
                                    Text(stringResource(if (r.access == Access.OPEN) R.string.rn_open else R.string.rn_locked),
                                        style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                }
                            }
                            if (isOpen) AppCardEditor(
                                draft = draft, pkg = r.pkg, enabled = !busy, cardView = cardView,
                                savedTimer = savedRules?.base?.card(r.pkg)?.minutes != null,
                                onDraft = { draft = it },
                                onResetNow = { guarded({ controller.act(id, NowAction.ResetTimer(r.pkg)) }) { res -> if (res == NetResult.OK) info = okText to Say.OK } },
                                onDone = { open = null },
                            )
                        }
                    }
                }
            }
        }
        // The one primary action, and what is not saved yet.
        info?.let { Message(it.first, it.second) }
        resultText.value?.let { Message(stringResource(it), Say.PROBLEM) }
        if (busy) Busy(R.string.working)
        if (changes > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ClockGlyph(Wait, Modifier.size(16.dp))
                Text(if (changes == 1) stringResource(R.string.rn_unsaved_one) else stringResource(R.string.rn_unsaved, changes),
                    style = MaterialTheme.typography.titleSmall, color = Wait, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PTextAction(stringResource(R.string.rn_discard), color = pc.inkMuted, enabled = !busy, onClick = { draft = baseline })
        }
        PButton(enabled = !busy && changes > 0, modifier = Modifier.fillMaxWidth(), onClick = {
            val sent = draft
            // CONFLICT: this screen's copy is older than what is in force. Leave it, so the child's page shows what
            // is in force and offers "my change on top" (nothing is lost: the edit is kept there).
            guarded({ controller.applyRules(id, sent, openedFrom) }) { r ->
                if (r == NetResult.OK) { baseline = sent; onBack() } else if (r == NetResult.CONFLICT) onBack()
            }
        }) { Text(stringResource(R.string.rn_save)) }
    }
}

/** The small card under an app's row: Open/Locked; if open, a daily time and when it starts over; reset now. */
@Composable
private fun AppCardEditor(
    draft: PassiveRules,
    pkg: String,
    enabled: Boolean,
    savedTimer: Boolean,
    cardView: CardOptionsView,
    onDraft: (PassiveRules) -> Unit,
    onResetNow: () -> Unit,
    onDone: () -> Unit,
) {
    val pc = LocalPColors.current
    val access = RulesEdit.accessOf(draft, pkg)
    val card = draft.base.card(pkg)
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccessSwitch(access, enabled) { onDraft(RulesEdit.setAccess(draft, pkg, it)) }
        if (access == Access.OPEN) {
            SectionLabel(stringResource(R.string.rn_daily_limit))
            val mins = card?.minutes
            val choices: List<Int?> = listOf<Int?>(null) + (RulesEdit.MINUTE_CHOICES + listOfNotNull(mins)).distinct().sorted()
            ChoiceGrid(choices, 3, label = { m -> if (m == null) stringResource(R.string.rn_no_limit) else RulesWords.minutes(m) },
                selected = { it == mins }, enabled = enabled) { onDraft(RulesEdit.setMinutes(draft, pkg, it)) }
            if (mins != null) {
                SectionLabel(stringResource(R.string.rn_reset_title))
                ChoiceGrid(RulesEdit.RESET_CHOICES, 3, label = { at -> if (at == null) stringResource(R.string.rn_reset_manual) else RulesWords.clock(at) },
                    selected = { it == card.resetAt }, enabled = enabled) { onDraft(RulesEdit.setResetAt(draft, pkg, it)) }
                Message(stringResource(R.string.rn_counted_on_child), Say.NOTE)
                PQuietButton(onClick = onResetNow, enabled = enabled && savedTimer, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.rn_reset_now))
                }
                Text(stringResource(if (savedTimer) R.string.rn_reset_now_desc else R.string.rn_reset_needs_save),
                    style = MaterialTheme.typography.bodySmall, color = pc.inkMuted, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        CardOptionsSection(cardView, draft, pkg, enabled, onDraft) // show / tap / message, for a locked or timed app
        PTextAction(stringResource(R.string.rn_done), onClick = onDone, modifier = Modifier.offset(x = (-10).dp))
    }
}

// ------------------------------------------------------------------------------------ right now + rules state on the child screen

/** A notice, a waiting edit, and "Right now", for a v2 child. [run] wraps each action in the app lock. */
@Composable
internal fun RulesBlock(controller: ParentController, child: Child, busy: Boolean,
                        /** Screenshots only: the "start later" form already open. */
                        initialLater: LaterForm? = null,
                        /** Screenshots only: "open one app" already open (its list loads as on a tap). */
                        initialOpenApp: Boolean = false,
                        run: (suspend () -> NetResult) -> Unit) {
    val id = child.id
    val v = child.v2
    val known = v.known ?: return
    val pc = LocalPColors.current

    v.notice?.let { n ->
        ToneCard(Tone.WARN) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Message(stringResource(RulesWords.notice(n)), Say.PROBLEM)
                if ((n == RulesNotice.CONFLICT || n == RulesNotice.REJECTED) && v.canRedo)
                    PButton(onClick = { run { controller.redoRules(id) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rn_reapply)) }
                if (n == RulesNotice.EXPIRED && v.expired != null)
                    PButton(onClick = { run { controller.sendExpiredAgain(id) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rn_send_again)) }
                PTextAction(stringResource(R.string.notice_dismiss), onClick = { controller.dismissRulesNotice(id) }, modifier = Modifier.offset(x = (-10).dp))
            }
        }
    }
    v.pending?.let { p ->
        ToneCard(Tone.WAIT) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ClockGlyph(Wait, Modifier.padding(top = 6.dp).size(20.dp))
                Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.rn_pending_rules), style = MaterialTheme.typography.titleSmall, color = Wait)
                    if (p.blocked) Message(stringResource(R.string.pending_blocked), Say.PROBLEM)
                    PTextAction(stringResource(R.string.pending_cancel), onClick = { controller.cancelRulesPending(id) }, modifier = Modifier.offset(x = (-10).dp))
                }
            }
        }
    }

    SectionLabel(stringResource(R.string.rn_now_title))
    RightNow(controller, child, known.rules, busy, run, initialLater, initialOpenApp)
    if (com.fire17.parentcontrol.parent.logic.ClockNote.show(known.timeOk, known.rules)) Message(stringResource(R.string.rn_time_not_trusted), Say.NOTE)
}

internal enum class NowKind(val later: LaterKind) { LOCK(LaterKind.LOCK), CALLS(LaterKind.CALLS), OPEN(LaterKind.OPEN) }

/**
 * The state behind one "right now" action's choices: the app list for "open one app" (icons one batch at a time,
 * memory only), the picked app, the search, and the "start later" form (null = the choices start now, as before).
 * Held by the old [RightNow] (one for its three rows) and by each v2 sheet.
 */
@Stable
internal class NowBodyState(initialLater: LaterForm? = null) {
    var apps by mutableStateOf<List<AppInfo>?>(null)
    var appsError by mutableStateOf<NetResult?>(null)
    var pick by mutableStateOf<AppInfo?>(null)
    var appQuery by mutableStateOf("")
    var iconTick by mutableStateOf(0)
    var later by mutableStateOf(initialLater)

    suspend fun loadApps(controller: ParentController, id: String) {
        when (val r = controller.apps(id)) {
            is AppsResult.Ok -> { apps = r.apps; controller.loadIcons(id, r.apps.map { it.pkg }) { iconTick++ } }
            is AppsResult.Failed -> appsError = r.result
        }
    }
}

@Composable
internal fun RightNow(controller: ParentController, child: Child, rules: Rules, busy: Boolean, run: (suspend () -> NetResult) -> Unit,
                     initialLater: LaterForm? = null, initialOpenApp: Boolean = false) {
    val id = child.id
    val pc = LocalPColors.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf<NowKind?>(initialLater?.let { f -> NowKind.entries.first { it.later == f.kind } } ?: if (initialOpenApp) NowKind.OPEN else null) }
    val st = remember { NowBodyState(initialLater) }
    if (initialOpenApp) LaunchedEffect(id) { if (st.apps == null) st.loadApps(controller, id) }

    ActionGroup {
        val kinds = NowKind.entries
        kinds.forEachIndexed { i, k ->
            val isOpen = expanded == k
            Column(Modifier.fillMaxWidth().rowDivider(i < kinds.lastIndex, pc.hairline, inset = 16)) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, enabled = !busy) {
                        expanded = if (isOpen) null else k
                        st.later = null
                        if (k == NowKind.OPEN && st.apps == null) scope.launch { st.loadApps(controller, id) }
                    }.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(pc.surfaceAlt), contentAlignment = Alignment.Center) {
                        NowGlyph(k, pc.ink)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(nowTitle(k)), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(nowDesc(k)), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                    }
                    FoldChevron(isOpen, pc.inkMuted, Modifier.size(14.dp))
                }
                if (isOpen) NowBody(controller, child, rules, k, busy, run, st, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    onSent = { expanded = null })
            }
        }
    }

    ActiveList(controller, child, rules, busy, run)
}

@Composable
internal fun NowGlyph(k: NowKind, color: Color) = when (k) {
    NowKind.LOCK -> PadlockGlyph(false, color, Modifier.size(22.dp))
    NowKind.CALLS -> HandsetGlyph(color, Modifier.size(22.dp))
    NowKind.OPEN -> TilesGlyph(color, Modifier.size(20.dp))
}

internal fun nowTitle(k: NowKind): Int = when (k) { NowKind.LOCK -> R.string.rn_now_lock; NowKind.CALLS -> R.string.rn_now_calls; NowKind.OPEN -> R.string.rn_now_open }
internal fun nowDesc(k: NowKind): Int = when (k) { NowKind.LOCK -> R.string.rn_now_lock_desc; NowKind.CALLS -> R.string.rn_now_calls_desc; NowKind.OPEN -> R.string.rn_now_open_desc }

/**
 * One action's choices (moved whole out of [RightNow]; the v2 sheets show the same): each choice is ONE act through
 * [NowChoices], behind [run]; "start later" swaps in the [LaterPanel]. [onSent] runs as a choice is sent.
 */
@Composable
internal fun NowBody(controller: ParentController, child: Child, rules: Rules, k: NowKind, busy: Boolean, run: (suspend () -> NetResult) -> Unit,
                     st: NowBodyState, modifier: Modifier, onSent: () -> Unit) {
    val id = child.id
    val pc = LocalPColors.current
    val now = controller.now()
    val nameLock = stringResource(R.string.rn_name_lock)
    val nameCalls = stringResource(R.string.rn_name_calls)
    val nameOpenFmt = stringResource(R.string.rn_name_open, "%s")
    val nameLater = stringResource(R.string.rl_name_later)
    val names = NowChoices.Names(nameLock, nameCalls, nameOpenFmt, nameLater)
    val pick = st.pick
    val lf = st.later?.takeIf { it.kind == k.later }
    if (lf != null) Column(modifier) {
        LaterPanel(lf, rules, now, LaterEdit.count(rules, child.v2, now), LaterEdit.formClockNote(child.v2.known?.timeOk ?: true, rules), busy,
            appLabel = lf.pkg?.let { p -> pick?.takeIf { it.pkg == p }?.let { it.label.ifBlank { it.pkg } } ?: p },
            onChange = { st.later = it },
            onSend = {
                val f = lf
                val name = NowChoices.laterName(f, names, pick)
                onSent(); st.later = null
                run { controller.actLater(id, f, name) }
            },
            onBack = { st.later = null })
    } else Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (k) {
            // Each choice is ONE act: tap = send (behind the app lock).
            NowKind.LOCK -> ChoiceGrid(NowChoices.LOCK_MINUTES, 3,
                label = { m -> if (m == null) stringResource(R.string.rn_until_i_end) else stringResource(R.string.rn_for_min, m) },
                selected = { false }, enabled = !busy) { m -> onSent(); run { controller.act(id, NowChoices.lock(names, m)) } }
            NowKind.CALLS -> {
                ChoiceGrid(NowChoices.callsUntil(rules, now), 2,
                    label = { t -> if (t == null) stringResource(R.string.rn_until_i_end) else stringResource(R.string.rn_until_time, RulesWords.at(rules, t)) },
                    selected = { false }, enabled = !busy) { t -> onSent(); run { controller.act(id, NowChoices.calls(names, t)) } }
            }
            NowKind.OPEN -> {
                val list = st.apps
                when {
                    st.appsError != null -> Message(stringResource(Words.result(st.appsError!!)), Say.PROBLEM)
                    list == null -> Busy(R.string.apps_loading)
                    else -> {
                        SectionLabel(stringResource(R.string.rn_pick_app))
                        PField(value = st.appQuery, onValueChange = { st.appQuery = it }, label = null, placeholder = stringResource(R.string.apps_search),
                            leading = { SearchGlyph(pc.inkMuted, Modifier.size(18.dp)) })
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, pc.hairline, RoundedCornerShape(16.dp))) {
                            // The same filter and order as the other app lists (label or package, by label).
                            val sorted = com.fire17.parentcontrol.parent.logic.AppsSelection.rows(list, emptySet(), st.appQuery)
                            sorted.forEachIndexed { j, a ->
                                Row(
                                    Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { st.pick = list.first { it.pkg == a.pkg } }
                                        .rowDivider(j < sorted.lastIndex, pc.hairline, inset = 12)
                                        .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    AppTile { RuleAppIcon(controller.icons.get(id, a.pkg), st.iconTick) }
                                    Text(a.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    SelectMark(pick?.pkg == a.pkg)
                                }
                            }
                        }
                        val p = pick
                        ChoiceGrid(NowChoices.OPEN_MINUTES, 3, label = { m -> stringResource(R.string.rn_for_min, m) }, selected = { false }, enabled = !busy && p != null) { m ->
                            if (p != null) {
                                onSent()
                                run { controller.act(id, NowChoices.open(names, p, m)) }
                            }
                        }
                    }
                }
            }
        }
        // Below the "now" choices, which stay exactly as they were: the same action, later.
        val canLater = k != NowKind.OPEN || pick != null
        PTextAction(stringResource(R.string.rl_start_later), enabled = !busy && canLater, modifier = Modifier.offset(x = (-10).dp),
            onClick = { st.later = LaterEdit.begin(k.later, rules, now, if (k == NowKind.OPEN) pick?.pkg else null) })
    }
}

/**
 * What is active now and what is scheduled (the kid's own reply; its `from`/`until` are authoritative),
 * sorted by start, and what is still on its way. A scheduled one is cancelled with the same `end_once`.
 */
@Composable
internal fun ActiveList(controller: ParentController, child: Child, rules: Rules, busy: Boolean, run: (suspend () -> NetResult) -> Unit) {
    val id = child.id
    val pc = LocalPColors.current
    val now = controller.now()
    val live = LaterEdit.rows(rules, now)
    SectionLabel(stringResource(if (live.any { it.scheduled }) R.string.rl_list_title else R.string.rn_active_title))
    val waiting = child.v2.acts
    if (live.isEmpty() && waiting.isEmpty()) Message(stringResource(R.string.rn_active_none), Say.NOTE)
    else ActionGroup {
        live.forEachIndexed { i, r -> ActiveRow(rules, r, now, divider = i < live.lastIndex || waiting.isNotEmpty(), enabled = !busy) { run { controller.act(id, NowChoices.end(r.once)) } } }
        waiting.forEachIndexed { i, a ->
            val what = when (val op = a.op) {
                is ActOp.AddOnce -> op.once.name + (op.once.from?.let { " · " + stringResource(R.string.rl_row_starts, LaterWords.dayAt(rules, it, now)) } ?: "")
                is ActOp.EndOnce -> stringResource(R.string.rn_end) + " · " + (rules.once.firstOrNull { it.id == op.onceId }?.name ?: "")
                is ActOp.ResetTimer -> stringResource(R.string.rn_reset_now)
                is ActOp.Answer -> op.once?.name ?: stringResource(R.string.rq_deny) // an answer to the child's request (RequestsUi.kt)
            }
            Row(
                Modifier.fillMaxWidth().rowDivider(i < waiting.lastIndex, pc.hairline, inset = 16)
                    .heightIn(min = 60.dp).padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ClockGlyph(Wait, Modifier.size(18.dp))
                Text(stringResource(R.string.rn_waiting_act, what), style = MaterialTheme.typography.bodyMedium, color = Wait,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                PTextAction(stringResource(R.string.rn_cancel_act), color = pc.inkMuted, onClick = { controller.cancelAct(child.id, a.opId) })
            }
        }
    }
}

/** An active change ("עד 19:00", "לסיים") or a scheduled one (clock + "מתחיל היום ב־18:00 · עד 19:00", "לבטל"). */
@Composable
private fun ActiveRow(rules: Rules, r: LaterRow, now: Long, divider: Boolean, enabled: Boolean, onEnd: () -> Unit) {
    val pc = LocalPColors.current
    Row(
        Modifier.fillMaxWidth().rowDivider(divider, pc.hairline, inset = 16).heightIn(min = 64.dp)
            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.once.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (r.scheduled) ClockGlyph(pc.inkMuted, Modifier.size(14.dp))
                Text(LaterWords.row(rules, r, now), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        PTextAction(stringResource(if (r.scheduled) R.string.rn_cancel_act else R.string.rn_end), enabled = enabled, onClick = onEnd)
    }
}
