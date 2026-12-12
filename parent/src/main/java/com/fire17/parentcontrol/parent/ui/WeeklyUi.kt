package com.fire17.parentcontrol.parent.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.AppsResult
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.WeeklyCheck
import com.fire17.parentcontrol.parent.logic.WeeklyEdit
import com.fire17.parentcontrol.parent.logic.WeeklyProblem
import com.fire17.parentcontrol.parent.logic.WindowForm
import kotlinx.coroutines.launch

/*
 * The weekly schedule (RULES-V2 §4.4, build step 7, parent side). A "routine" (שגרה) is one weekly
 * window. Built only from Design.kt and the small parts of RulesUi.kt (Choice, ChoiceGrid, AccessSwitch
 * look, PadlockGlyph). Edits stay local, are marked "not saved", and go out with ONE save (set_rules,
 * compare-and-swap on baseRev, behind the app lock), exactly like "apps and time".
 * Nothing here shows or asks anything about the child's usage.
 */

// ------------------------------------------------------------------------------------ words

internal object WeeklyWords {
    fun day(d: Int): Int = when (d) {
        1 -> R.string.wk_day_1; 2 -> R.string.wk_day_2; 3 -> R.string.wk_day_3; 4 -> R.string.wk_day_4
        5 -> R.string.wk_day_5; 6 -> R.string.wk_day_6; else -> R.string.wk_day_7
    }

    fun dayLong(d: Int): Int = when (d) {
        1 -> R.string.wk_day_long_1; 2 -> R.string.wk_day_long_2; 3 -> R.string.wk_day_long_3; 4 -> R.string.wk_day_long_4
        5 -> R.string.wk_day_long_5; 6 -> R.string.wk_day_long_6; else -> R.string.wk_day_long_7
    }

    fun problem(p: WeeklyProblem): Int = when (p) {
        WeeklyProblem.NAME_EMPTY -> R.string.wk_err_NAME_EMPTY
        WeeklyProblem.NAME_TOO_LONG -> R.string.wk_err_NAME_TOO_LONG
        WeeklyProblem.NAME_INVALID -> R.string.wk_err_NAME_INVALID
        WeeklyProblem.NO_DAYS -> R.string.wk_err_NO_DAYS
        WeeklyProblem.NOTHING_CHANGES -> R.string.wk_err_NOTHING_CHANGES
        WeeklyProblem.TOO_MANY -> R.string.wk_err_TOO_MANY
        WeeklyProblem.TOO_MANY_APPS -> R.string.wk_err_TOO_MANY_APPS
        WeeklyProblem.INVALID -> R.string.wk_err_INVALID
    }

    /** "א׳–ה׳", "ו׳, ש׳", "כל יום". Runs of three days or more get a dash. */
    @Composable
    fun days(days: Set<Int>): String {
        if (days == WeeklyEdit.EVERY_DAY) return stringResource(R.string.wk_days_every)
        val short = HashMap<Int, String>()
        for (d in 1..7) short[d] = stringResource(day(d))
        val parts = ArrayList<String>()
        for ((a, b) in WeeklyEdit.dayRuns(days)) {
            val len = WeeklyEdit.DAY_ORDER.indexOf(b) - WeeklyEdit.DAY_ORDER.indexOf(a) + 1
            when {
                len == 1 -> parts += short[a]!!
                len == 2 -> { parts += short[a]!!; parts += short[b]!! }
                else -> parts += short[a]!! + "–" + short[b]!!
            }
        }
        return parts.joinToString(", ")
    }

    /** "16:00–18:00", always read left to right (an LTR isolate, so Hebrew RTL never flips it to "18:00–16:00"). */
    @Composable
    fun range(from: Int, to: Int): String = "\u2066" + stringResource(R.string.wk_range, RulesWords.clock(from), RulesWords.clock(to)) + "\u2069"

    /** "45 דק׳", "שעה וחצי", "2 שעות", "2 ש׳ ו־15 דק׳". */
    @Composable
    fun length(m: Int): String = when {
        m < 60 || m % 60 == 0 || m == 90 -> RulesWords.minutes(m)
        else -> stringResource(R.string.wk_len_hm, m / 60, m % 60)
    }

    /** What the routine changes, in a few words: "כל השאר נעול · שיחות רק להורים · אפליקציה אחת פתוחה". */
    @Composable
    fun summary(c: Change): String {
        val parts = ArrayList<String>()
        if (c.others == Access.LOCKED) parts += stringResource(R.string.wk_sum_others_locked)
        if (c.others == Access.OPEN) parts += stringResource(R.string.wk_sum_others_open)
        if (c.calls == Calls.PARENTS) parts += stringResource(R.string.wk_sum_calls_parents)
        if (c.calls == Calls.ANYONE) parts += stringResource(R.string.wk_sum_calls_anyone)
        val open = c.apps.count { it.access == Access.OPEN }
        val locked = c.apps.size - open
        if (open == 1) parts += stringResource(R.string.wk_sum_open_one)
        if (open > 1) parts += stringResource(R.string.wk_sum_open, open)
        if (locked == 1) parts += stringResource(R.string.wk_sum_locked_one)
        if (locked > 1) parts += stringResource(R.string.wk_sum_locked, locked)
        return parts.joinToString(" · ")
    }
}

// ------------------------------------------------------------------------------------ small parts

/** "Not saved": the same clock glyph and words as on "apps and time". */
@Composable
private fun WeeklyUnsavedMark() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ClockGlyph(Wait, Modifier.size(14.dp))
        Text(stringResource(R.string.rn_unsaved_mark), style = MaterialTheme.typography.labelSmall, color = Wait, maxLines = 1)
    }
}

/** One routine as a row: name, days and hours, what it changes. */
@Composable
private fun RoutineRow(w: Weekly, changed: Boolean, divider: Boolean, onClick: () -> Unit) {
    val pc = LocalPColors.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).rowDivider(divider, pc.hairline, inset = 20)
            .heightIn(min = 68.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(w.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ClockGlyph(pc.inkMuted, Modifier.size(14.dp))
                Text(WeeklyWords.days(w.days) + " · " + WeeklyWords.range(w.from, w.to), style = MaterialTheme.typography.bodySmall,
                    color = pc.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(WeeklyWords.summary(w.change), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (changed) WeeklyUnsavedMark()
        }
        Chevron(back = false, color = pc.outline, modifier = Modifier.size(16.dp))
    }
}

/** A day of the week: ink fill when chosen, a quiet sheet when not (told by fill and weight, like [Choice]). */
@Composable
private fun DayToggle(day: Int, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalPColors.current
    val shape = RoundedCornerShape(14.dp)
    val longName = stringResource(WeeklyWords.dayLong(day))
    Box(
        modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (selected) c.ink else c.surface)
            .border(1.dp, if (selected) c.ink else c.outline, shape)
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .semantics { contentDescription = longName },
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(WeeklyWords.day(day)), style = MaterialTheme.typography.labelLarge, color = if (selected) c.onInk else c.ink, maxLines = 1)
    }
}

@Composable
private fun StepButton(symbol: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalPColors.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.size(48.dp).clip(shape).background(c.surface).border(1.dp, c.outline, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = MaterialTheme.typography.titleLarge, color = c.ink.copy(alpha = if (enabled) 1f else 0.45f))
    }
}

/** A time of day, 24h, read left to right in both languages: [−] HH [+] : [−] MM [+]. */
@Composable
internal fun TimeStepper(label: String, minute: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    val c = LocalPColors.current
    val hDown = stringResource(R.string.wk_hour_down)
    val hUp = stringResource(R.string.wk_hour_up)
    val mDown = stringResource(R.string.wk_min_down)
    val mUp = stringResource(R.string.wk_min_up)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = c.ink, modifier = Modifier.padding(horizontal = 4.dp))
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StepButton("−", hDown, enabled) { onChange(WeeklyEdit.step(minute, hours = -1)) }
                Text("%02d".format(minute / 60), style = MaterialTheme.typography.headlineSmall, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                StepButton("+", hUp, enabled) { onChange(WeeklyEdit.step(minute, hours = 1)) }
                Text(":", style = MaterialTheme.typography.headlineSmall, color = c.ink)
                StepButton("−", mDown, enabled) { onChange(WeeklyEdit.step(minute, minutes = -WeeklyEdit.MINUTE_STEP)) }
                Text("%02d".format(minute % 60), style = MaterialTheme.typography.headlineSmall, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                StepButton("+", mUp, enabled) { onChange(WeeklyEdit.step(minute, minutes = WeeklyEdit.MINUTE_STEP)) }
            }
        }
    }
}

@Composable
private fun WeeklyAppIcon(png: ByteArray?, @Suppress("UNUSED_PARAMETER") tick: Int) {
    val bmp = remember(png) { png?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(32.dp))
    else Spacer(Modifier.size(32.dp))
}

// ------------------------------------------------------------------------------------ child screen section

/**
 * The weekly schedule on the child's screen, below "Right now": the routines IN FORCE on the child's
 * phone (a waiting edit is shown by the existing "waiting" card above), and one row into the editor.
 */
@Composable
internal fun WeeklySection(rules: Rules, onOpen: () -> Unit) {
    val pc = LocalPColors.current
    SectionLabel(stringResource(R.string.wk_title))
    val ws = WeeklyEdit.sorted(rules.weekly)
    val shown = ws.take(SECTION_MAX)
    ActionGroup {
        if (ws.isEmpty()) Message(stringResource(R.string.wk_none), Say.NOTE, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp))
        shown.forEach { w -> RoutineRow(w, changed = false, divider = true, onClick = onOpen) }
        if (ws.size > shown.size) Text(stringResource(R.string.wk_more, ws.size - shown.size), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
        ActionRow(stringResource(if (ws.isEmpty()) R.string.wk_add else R.string.wk_open_editor), divider = false, onClick = onOpen)
    }
}

private const val SECTION_MAX = 4

/** Screenshots/tests: open the editor on a NEW routine. */
internal const val WEEKLY_NEW: String = "+new"

// ------------------------------------------------------------------------------------ the weekly screen

/**
 * "Weekly schedule" for one v2 child: the list of routines, "add a routine", and the editor of one
 * routine. ONE save sends every change (set_rules on the kid's baseRev, behind the app lock).
 */
@Composable
internal fun WeeklyScreen(
    controller: ParentController, lock: AppLock, id: String, onBack: () -> Unit, onChanged: () -> Unit,
    /** Screenshots only: an edit already made but not saved. */
    initialEdit: ((PassiveRules) -> PassiveRules)? = null,
    /** The routine id to open in the editor, or [WEEKLY_NEW] (v2 Rules root rows and "add a routine"; screenshots). An id no longer in the draft opens the list. */
    initialOpen: String? = null,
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
    var form by remember {
        mutableStateOf(initialOpen?.let { o -> if (o == WEEKLY_NEW) WeeklyEdit.blank() else draft.weekly.firstOrNull { it.id == o }?.let(WeeklyEdit::of) })
    }
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var appsError by remember { mutableStateOf<NetResult?>(null) }
    var iconTick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<Pair<String, Say>?>(null) }
    val resultText = remember { mutableStateOf<Int?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)
    val failFmt = stringResource(R.string.lock_failed, "%s")
    val afterOk = stringResource(R.string.wk_after_ok)
    val pc = LocalPColors.current

    suspend fun loadApps() {
        appsError = null
        when (val r = controller.apps(id)) {
            is AppsResult.Ok -> { apps = r.apps; controller.loadIcons(id, r.apps.map { it.pkg }) { iconTick++ } }
            is AppsResult.Failed -> appsError = r.result
        }
    }
    // The app list is needed only inside the editor ("apps one by one"); fetched once, when first needed.
    val editing = form != null
    LaunchedEffect(editing) { if (editing && apps == null) loadApps() }
    BackHandler(enabled = editing) { form = null }

    // Every change to the child's rules goes through the app lock, as on "apps and time".
    fun guarded(action: suspend () -> NetResult, after: (NetResult) -> Unit = {}) {
        lock.guard(lockTitle, lockSub, onFail = { info = failFmt.replace("%s", it?.toString() ?: "") to Say.PROBLEM }) {
            busy = true; info = null
            scope.launch { val r = action(); busy = false; resultText.value = if (r == NetResult.OK) null else Words.result(r); after(r); onChanged() }
        }
    }

    val f = form
    if (f != null) {
        RoutineEditor(
            controller = controller, childId = id, draft = draft, form = f, apps = apps, appsError = appsError, iconTick = iconTick,
            onRetryApps = { scope.launch { loadApps() } },
            onForm = { form = it },
            onCancel = { form = null },
            onOk = { w -> draft = WeeklyEdit.upsert(draft, w); form = null; info = afterOk to Say.NOTE },
            onDelete = { wid -> draft = WeeklyEdit.remove(draft, wid); form = null; info = afterOk to Say.NOTE },
        )
        return
    }

    val changed = WeeklyEdit.changedIds(baseline, draft)
    val changes = changed.size
    Column(Modifier.fillMaxSize().pagePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val ws = WeeklyEdit.sorted(draft.weekly)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { BackRow(onBack) }
            item { PageTitle(stringResource(R.string.wk_title), stringResource(R.string.wk_body)) }
            if (child.v2.pending != null) item { Message(stringResource(R.string.wk_pending), Say.WAIT) }
            if (ws.isEmpty()) item { Message(stringResource(R.string.wk_none), Say.NOTE) }
            else item {
                ActionGroup {
                    ws.forEachIndexed { i, w ->
                        RoutineRow(w, changed = w.id in changed, divider = i < ws.lastIndex) { if (!busy) { info = null; form = WeeklyEdit.of(w) } }
                    }
                }
            }
            item {
                val canAdd = WeeklyEdit.canAdd(draft)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!canAdd) Message(stringResource(R.string.wk_max, RulesLimits.MAX_WEEKLY), Say.NOTE)
                    PQuietButton(enabled = canAdd && !busy, modifier = Modifier.fillMaxWidth(), onClick = { info = null; form = WeeklyEdit.blank() }) {
                        Text(stringResource(R.string.wk_add))
                    }
                }
            }
        }
        // The one primary action, and what is not saved yet (same bar as "apps and time").
        info?.let { Message(it.first, it.second) }
        resultText.value?.let { Message(stringResource(it), Say.PROBLEM) }
        if (busy) Busy(R.string.working)
        if (changes > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ClockGlyph(Wait, Modifier.size(16.dp))
                Text(if (changes == 1) stringResource(R.string.rn_unsaved_one) else stringResource(R.string.rn_unsaved, changes),
                    style = MaterialTheme.typography.titleSmall, color = Wait, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PTextAction(stringResource(R.string.rn_discard), color = pc.inkMuted, enabled = !busy, onClick = { draft = baseline; info = null })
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

// ------------------------------------------------------------------------------------ one routine

@Composable
private fun RoutineEditor(
    controller: ParentController,
    childId: String,
    draft: PassiveRules,
    form: WindowForm,
    apps: List<AppInfo>?,
    appsError: NetResult?,
    iconTick: Int,
    onRetryApps: () -> Unit,
    onForm: (WindowForm) -> Unit,
    onCancel: () -> Unit,
    onOk: (Weekly) -> Unit,
    onDelete: (String) -> Unit,
) {
    val pc = LocalPColors.current
    var tried by remember { mutableStateOf(false) }
    var openPkg by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    val f = form
    val isNew = f.id == null || draft.weekly.none { it.id == f.id }
    val problems = if (tried) WeeklyEdit.problems(draft, f) else emptyList()
    var checkProblem by remember { mutableStateOf<WeeklyProblem?>(null) }
    val nameProblem = problems.firstOrNull { it == WeeklyProblem.NAME_EMPTY || it == WeeklyProblem.NAME_TOO_LONG || it == WeeklyProblem.NAME_INVALID }
    val overlaps = WeeklyEdit.overlapping(draft, f)

    Column(Modifier.fillMaxSize().pagePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { BackRow(onCancel) }
            item { PageTitle(stringResource(if (isNew) R.string.wk_new_title else R.string.wk_edit_title)) }
            item {
                PField(value = f.name, onValueChange = { onForm(f.copy(name = it.take(RulesLimits.MAX_WINDOW_NAME_LEN + 8))); checkProblem = null },
                    label = stringResource(R.string.wk_name), placeholder = stringResource(R.string.wk_name_hint),
                    helper = stringResource(R.string.wk_name_helper), error = nameProblem?.let { stringResource(WeeklyWords.problem(it)) })
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.wk_days), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (d in WeeklyEdit.DAY_ORDER) DayToggle(d, d in f.days, enabled = true, modifier = Modifier.weight(1f)) { onForm(WeeklyEdit.toggleDay(f, d)) }
                    }
                    ChoiceGrid(listOf(WeeklyEdit.SCHOOL_DAYS, WeeklyEdit.EVERY_DAY, WeeklyEdit.WEEKEND), 3,
                        label = { s -> stringResource(when (s) { WeeklyEdit.SCHOOL_DAYS -> R.string.wk_days_school; WeeklyEdit.EVERY_DAY -> R.string.wk_days_every; else -> R.string.wk_days_weekend }) },
                        selected = { it == f.days }) { onForm(f.copy(days = it)) }
                    if (WeeklyProblem.NO_DAYS in problems) Message(stringResource(R.string.wk_err_NO_DAYS), Say.PROBLEM)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TimeStepper(stringResource(R.string.wk_from), f.from, enabled = true) { onForm(f.copy(from = it)) }
                    TimeStepper(stringResource(R.string.wk_to), f.to, enabled = true) { onForm(f.copy(to = it)) }
                    val len = WeeklyEdit.durationMin(f.from, f.to)
                    val note = when {
                        WeeklyEdit.isAllDay(f.from, f.to) -> stringResource(R.string.wk_all_day)
                        WeeklyEdit.crossesMidnight(f.from, f.to) -> stringResource(R.string.wk_next_day, RulesWords.clock(f.to)) + " " + stringResource(R.string.wk_length, WeeklyWords.length(len))
                        else -> stringResource(R.string.wk_length, WeeklyWords.length(len))
                    }
                    Message(note, Say.NOTE)
                }
            }
            if (overlaps.isNotEmpty()) item { Message(stringResource(R.string.wk_overlap, overlaps.joinToString(", ") { it.name }), Say.NOTE) }
            item { SectionLabel(stringResource(R.string.wk_what)) }
            item {
                ToneCard(Tone.PLAIN) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.rn_others), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.wk_others_desc), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                        ChoiceGrid(listOf(Access.LOCKED, Access.OPEN, null), 3,
                            label = { a -> stringResource(when (a) { Access.LOCKED -> R.string.rn_locked; Access.OPEN -> R.string.rn_open; null -> R.string.wk_same_as_day }) },
                            selected = { it == f.others }) { onForm(WeeklyEdit.setOthers(f, it)) }
                    }
                }
            }
            item {
                ToneCard(Tone.PLAIN) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.wk_calls), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.wk_calls_desc), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                        ChoiceGrid(listOf(Calls.PARENTS, Calls.ANYONE, null), 3,
                            label = { c -> stringResource(when (c) { Calls.PARENTS -> R.string.wk_calls_parents; Calls.ANYONE -> R.string.wk_calls_anyone; null -> R.string.wk_same_as_day }) },
                            selected = { it == f.calls }) { onForm(WeeklyEdit.setCalls(f, it)) }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.wk_apps), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 4.dp))
                    Text(stringResource(R.string.wk_apps_desc), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
            // Apps: the ones named in this routine first, then every other installed app.
            val labels = apps?.associate { it.pkg to it.label.ifBlank { it.pkg } } ?: emptyMap()
            val named = f.apps.map { AppInfo(it.pkg, labels[it.pkg] ?: it.pkg) }.sortedBy { it.label.lowercase() }
            val rest = apps?.let { WeeklyEdit.nameable(it).filter { a -> f.named(a.pkg) == null } } ?: emptyList()
            val q = query.trim()
            fun match(a: AppInfo) = q.isEmpty() || a.label.contains(q, ignoreCase = true) || a.pkg.contains(q, ignoreCase = true)
            if (apps != null && apps.size > 8) item {
                PField(value = query, onValueChange = { query = it }, label = null, placeholder = stringResource(R.string.apps_search),
                    leading = { SearchGlyph(pc.inkMuted, Modifier.size(18.dp)) })
            }
            if (named.isEmpty() && apps != null) item { Message(stringResource(R.string.wk_apps_none_named), Say.NOTE) }
            items(named.filter(::match) + rest.filter(::match), key = { it.pkg }) { a ->
                val access = f.named(a.pkg)
                val isOpen = openPkg == a.pkg
                val shape = SheetShape
                Column(Modifier.fillMaxWidth().clip(shape).background(pc.surface).border(if (isOpen) 1.5.dp else 1.dp, if (isOpen) pc.ink else pc.hairline, shape)) {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { openPkg = if (isOpen) null else a.pkg }
                            .heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        AppTile { WeeklyAppIcon(controller.icons.get(childId, a.pkg), iconTick) }
                        Text(a.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (access != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PadlockGlyph(open = access == Access.OPEN, color = pc.ink, modifier = Modifier.size(16.dp))
                            Text(stringResource(if (access == Access.OPEN) R.string.rn_open else R.string.rn_locked), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        } else Text(stringResource(R.string.wk_app_follow), style = MaterialTheme.typography.labelLarge, color = pc.inkMuted, maxLines = 1)
                    }
                    if (isOpen) Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceGrid(listOf(Access.OPEN, Access.LOCKED, null), 3,
                            label = { x -> stringResource(when (x) { Access.OPEN -> R.string.rn_open; Access.LOCKED -> R.string.rn_locked; null -> R.string.wk_app_follow }) },
                            selected = { it == access }) { onForm(WeeklyEdit.setApp(f, a.pkg, it)) }
                        PTextAction(stringResource(R.string.rn_done), onClick = { openPkg = null }, modifier = Modifier.offset(x = (-10).dp))
                    }
                }
            }
            when {
                appsError != null -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Message(stringResource(Words.result(appsError)), Say.PROBLEM)
                        PQuietButton(modifier = Modifier.fillMaxWidth(), onClick = onRetryApps) { Text(stringResource(R.string.button_try_again)) }
                    }
                }
                apps == null -> item { Busy(R.string.apps_loading) }
            }
            if (!isNew) item {
                PQuietButton(modifier = Modifier.fillMaxWidth(), onClick = { deleting = true }) { Text(stringResource(R.string.wk_delete), color = pc.warn) }
            }
        }
        // What blocks "OK", then OK itself.
        for (p in problems) if (p != WeeklyProblem.NO_DAYS && p != nameProblem) Message(stringResource(WeeklyWords.problem(p)), Say.PROBLEM)
        checkProblem?.takeIf { it !in problems }?.let { Message(stringResource(WeeklyWords.problem(it)), Say.PROBLEM) }
        PButton(modifier = Modifier.fillMaxWidth(), onClick = {
            tried = true
            when (val r = WeeklyEdit.check(draft, f)) {
                is WeeklyCheck.Ok -> onOk(r.weekly)
                is WeeklyCheck.Bad -> checkProblem = r.problems.first()
            }
        }) { Text(stringResource(R.string.wk_ok)) }
    }

    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        text = { Text(stringResource(R.string.wk_delete_confirm, f.name.trim())) },
        confirmButton = { TextButton(onClick = { deleting = false; f.id?.let(onDelete) }) { Text(stringResource(R.string.wk_delete)) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.button_cancel)) } },
    )
}
