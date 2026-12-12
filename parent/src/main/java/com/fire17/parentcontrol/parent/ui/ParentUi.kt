package com.fire17.parentcontrol.parent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Limits
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.AddParentResult
import com.fire17.parentcontrol.parent.logic.AppsResult
import com.fire17.parentcontrol.parent.logic.AppsSelection
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.ContactsEdit
import com.fire17.parentcontrol.parent.logic.HealthMapper
import com.fire17.parentcontrol.parent.logic.HomeChoice
import com.fire17.parentcontrol.parent.logic.Impact
import com.fire17.parentcontrol.parent.logic.ModeWarnings
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.Notice
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PinInput
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.SetBy
import com.fire17.parentcontrol.parent.logic.SetByMapper
import kotlinx.coroutines.launch

/** Where the parent is. Child screens carry only the local child id (never the kid's endpoint id). */
internal sealed interface Screen {
    object Home : Screen
    object Pair : Screen
    data class ChildHome(val id: String) : Screen
    data class Apps(val id: String) : Screen
    /** Rules v2: per-app open/locked + daily time (replaces [Apps] for a child whose phone speaks v2). */
    data class AppsTime(val id: String) : Screen
    /** Rules v2: the weekly schedule (routines), WeeklyUi.kt. */
    data class Weekly(val id: String) : Screen
    data class Contacts(val id: String) : Screen
    data class Pin(val id: String) : Screen
    data class AddParent(val id: String) : Screen
    /** The three switches on the child's phone (KidOptsUi.kt). */
    data class KidPhone(val id: String) : Screen
}


/**
 * The whole parent UI. Hebrew RTL comes from the locale (supportsRtl + values/ is Hebrew); every
 * string is a resource. Every change goes through [AppLock.guard]; the app itself is gated by
 * [locked]. All decisions come from the logic package; this file only shows and forwards.
 */
@Composable
fun ParentUi(
    controller: ParentController,
    lock: AppLock,
    locked: Boolean,
    onUnlocked: () -> Unit,
    onChanged: () -> Unit,
    incomingPairText: String? = null,
    onPairTextTaken: () -> Unit = {},
) {
    ParentTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val unreadable by controller.unreadableAtStart.collectAsState()
            val vault by controller.vault.collectAsState()
            when {
                locked -> LockScreen(lock, onUnlocked)
                unreadable -> UnreadableScreen(controller)
                vault.parentName == null -> WelcomeScreen(controller)
                else -> Nav(controller, lock, onChanged, incomingPairText, onPairTextTaken)
            }
        }
    }
}

@Composable
internal fun LockScreen(lock: AppLock, onUnlocked: () -> Unit) {
    // Drawn INSTEAD of any child data: nothing about a child is composed until this succeeds.
    if (!lock.isAvailable()) {
        Page {
            BrandMark()
            Message(stringResource(R.string.lock_none_title), Say.PROBLEM)
            Text(stringResource(R.string.lock_unavailable), style = MaterialTheme.typography.bodyMedium, color = LocalPColors.current.inkMuted)
            PButton(onClick = { lock.continueWithoutLock(); onUnlocked() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.lock_continue_anyway))
            }
        }
        return
    }
    val title = stringResource(R.string.lock_title)
    val subtitle = stringResource(R.string.lock_subtitle_open)
    val failFmt = stringResource(R.string.lock_failed, "%s")
    var error by remember { mutableStateOf<String?>(null) }
    val ask = { lock.prompt(title, subtitle, onUnlocked) { msg -> error = failFmt.replace("%s", msg?.toString() ?: "") } }
    LaunchedEffect(Unit) { ask() }
    Page {
        BrandMark()
        PageTitle(stringResource(R.string.lock_locked))
        error?.let { Message(it, Say.PROBLEM) }
        PButton(onClick = ask, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.lock_button)) }
    }
}

@Composable
internal fun UnreadableScreen(controller: ParentController) {
    var confirming by remember { mutableStateOf(false) }
    var stillBad by remember { mutableStateOf(false) }
    var moveFailed by remember { mutableStateOf(false) }
    Page {
        ToneCard(Tone.WARN) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Message(stringResource(R.string.unreadable_title), Say.PROBLEM)
                Text(stringResource(R.string.unreadable_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (stillBad) Message(stringResource(R.string.unreadable_still), Say.PROBLEM)
        if (moveFailed) Message(stringResource(R.string.unreadable_move_failed), Say.PROBLEM)
        PButton(onClick = { stillBad = !controller.retryLoad() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.button_try_again))
        }
        PQuietButton(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.unreadable_start_over))
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        text = { Text(stringResource(R.string.unreadable_confirm)) },
        confirmButton = { TextButton(onClick = { confirming = false; moveFailed = !controller.startOver() }) { Text(stringResource(R.string.unreadable_start_over)) } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.button_cancel)) } },
    )
}

@Composable
internal fun WelcomeScreen(controller: ParentController) {
    var name by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    Page {
        BrandMark()
        Spacer(Modifier.size(4.dp))
        PageTitle(stringResource(R.string.welcome_title), stringResource(R.string.welcome_body))
        PField(value = name, onValueChange = { name = it; bad = false }, label = stringResource(R.string.welcome_name_hint),
            error = if (bad) stringResource(R.string.welcome_name_invalid) else null)
        PButton(onClick = { bad = !controller.setParentName(name) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.button_continue))
        }
    }
}

@Composable
private fun Nav(
    controller: ParentController,
    lock: AppLock,
    onChanged: () -> Unit,
    incomingPairText: String?,
    onPairTextTaken: () -> Unit,
) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    // A scanned pairing link: go to the pairing screen with the text filled in. Nav is only composed
    // after the lock screen and the welcome screen, so the link cannot skip either.
    var prefill by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(incomingPairText) {
        if (incomingPairText != null) {
            prefill = incomingPairText
            screen = Screen.Pair
            onPairTextTaken()
        }
    }
    val back: () -> Unit = {
        screen = when (val s = screen) {
            is Screen.Apps -> Screen.ChildHome(s.id)
            is Screen.AppsTime -> Screen.ChildHome(s.id)
            is Screen.Weekly -> Screen.ChildHome(s.id)
            is Screen.Contacts -> Screen.ChildHome(s.id)
            is Screen.Pin -> Screen.ChildHome(s.id)
            is Screen.AddParent -> Screen.ChildHome(s.id)
            is Screen.KidPhone -> Screen.ChildHome(s.id)
            else -> Screen.Home
        }
    }
    BackHandler(enabled = screen != Screen.Home) { back() }
    when (val s = screen) {
        Screen.Home -> HomeScreen(controller, onOpen = { screen = Screen.ChildHome(it) }, onAdd = { screen = Screen.Pair })
        Screen.Pair -> PairScreen(controller, QrScanner.NotAvailable, prefill, onBack = { prefill = null; back() }) { prefill = null; screen = Screen.ChildHome(it) }
        is Screen.ChildHome -> ChildScreen(controller, lock, s.id, onBack = back, onChanged = onChanged, go = { screen = it })
        is Screen.Apps -> AppsScreen(controller, lock, s.id, onBack = back, onChanged = onChanged)
        is Screen.AppsTime -> AppsTimeScreen(controller, lock, s.id, onBack = back, onChanged = onChanged)
        is Screen.Weekly -> WeeklyScreen(controller, lock, s.id, onBack = back, onChanged = onChanged)
        is Screen.Contacts -> ContactsScreen(controller, lock, s.id, onBack = back, onChanged = onChanged)
        is Screen.Pin -> PinScreen(controller, lock, s.id, onBack = back)
        is Screen.AddParent -> AddParentScreen(controller, lock, s.id, onBack = back)
        is Screen.KidPhone -> KidOptsScreen(controller, lock, s.id, onBack = back, onChanged = onChanged)
    }
}

// ------------------------------------------------------------------------------------ home

@Composable
internal fun HomeScreen(controller: ParentController, onOpen: (String) -> Unit, onAdd: () -> Unit) {
    val vault by controller.vault.collectAsState()
    val storageProblem by controller.storageProblem.collectAsState()
    Page {
        Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        if (storageProblem) ToneCard(Tone.WARN) { Message(stringResource(R.string.storage_problem), Say.PROBLEM, Modifier.padding(12.dp), inkText = true) }
        if (vault.children.isEmpty()) EmptyState(stringResource(R.string.home_empty))
        for (c in vault.children) {
            val known = c.known
            ChildCard(
                name = Words.childName(c.name),
                mode = known?.policy?.mode,
                modeLabel = known?.let { stringResource(Words.mode(it.policy.mode)) },
                line = if (known != null) stringResource(Words.modeDesc(known.policy.mode)) else stringResource(R.string.child_no_state),
                pending = if (c.pending != null) stringResource(R.string.pending_line) else null,
                notice = c.notice?.let { stringResource(Words.notice(it)) },
                onClick = { onOpen(c.id) },
            )
            RequestsBadge(controller, c.id) // "asks permission" line (RequestsUi.kt); nothing when none wait
        }
        PButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_add_child)) }
        if (vault.children.isNotEmpty()) {
            SectionLabel(stringResource(R.string.home_settings))
            QuickSettingRow() // quick mode buttons switch (QuickSettingRow.kt)
            RequestCheckRow(controller) // background check for requests, off by default (RequestsUi.kt)
        }
    }
}

// ------------------------------------------------------------------------------------ pairing

@Composable
internal fun PairScreen(controller: ParentController, scanner: QrScanner, prefill: String?, onBack: () -> Unit, onPaired: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(prefill ?: "") }
    // A second scan while this screen is already open replaces the text.
    LaunchedEffect(prefill) { if (prefill != null) text = prefill }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.pair_title), stringResource(R.string.pair_body))
        PField(value = text, onValueChange = { text = it; message = null }, label = stringResource(R.string.pair_hint),
            singleLine = false, minLines = 3,
            helper = if (!scanner.isAvailable) stringResource(R.string.pair_scan_unavailable) else null,
            error = message?.let { stringResource(it) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PQuietButton(onClick = {
                val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.let { text = it.toString() }
            }) { Text(stringResource(R.string.pair_paste)) }
            // In-app scanning is NOT DONE (see QrScanner): the button only shows when a scanner exists.
            // Meanwhile the phone's own camera does it: the QR opens this app through the pcontrol: link.
            if (scanner.isAvailable) PQuietButton(onClick = { scanner.scan { it?.let { t -> text = t } } }) {
                Text(stringResource(R.string.pair_scan))
            }
        }
        if (prefill != null) Message(stringResource(R.string.pair_scanned), Say.OK)
        if (busy) Busy(R.string.pair_working)
        PButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true
            scope.launch {
                when (val r = controller.pair(text)) {
                    is PairResult.Paired -> { text = ""; onPaired(r.childId) }
                    is PairResult.Failed -> message = Words.pairFailure(r.why)
                }
                busy = false
            }
        }) { Text(stringResource(R.string.pair_button)) }
    }
}

// ------------------------------------------------------------------------------------ child

@Composable
internal fun ChildScreen(
    controller: ParentController,
    lock: AppLock,
    id: String,
    onBack: () -> Unit,
    onChanged: () -> Unit,
    go: (Screen) -> Unit,
) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    if (child == null) { LaunchedEffect(id) { onBack() }; return }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<NetResult?>(null) }
    var lockError by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)

    fun act(action: suspend () -> NetResult) {
        lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) {
            lockError = null
            busy = true
            scope.launch {
                result = action()
                busy = false
                onChanged()
            }
        }
    }

    LaunchedEffect(id) {
        busy = true
        result = controller.refresh(id).takeUnless { it == NetResult.OK }
        busy = false
    }

    Page {
        BackRow(onBack)
        Text(Words.childName(child.name), style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)

        // One calm status area: can we reach the phone, who set the mode and when, and "refresh".
        val known = child.known
        val pc = LocalPColors.current
        ToneCard(Tone.PLAIN) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (busy) Busy(R.string.working)
                    else result?.let { Message(stringResource(Words.result(it)), if (it == NetResult.OK) Say.OK else Say.PROBLEM) }
                    if (known == null) Message(stringResource(R.string.child_no_state), Say.NOTE)
                    else {
                        val who = when (SetByMapper.of(known.policy, vault.myNodeId)) {
                            SetBy.ME -> stringResource(R.string.set_by_ME, Words.time(known.policy.ts))
                            SetBy.OTHER_PARENT -> stringResource(R.string.set_by_OTHER_PARENT, Words.time(known.policy.ts))
                            SetBy.NOBODY -> stringResource(R.string.set_by_NOBODY)
                        }
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ModeGlyph(known.policy.mode, pc.accent(known.policy.mode), Modifier.padding(top = 2.dp).size(18.dp))
                            Text(who, style = MaterialTheme.typography.bodyMedium, color = pc.inkMuted)
                        }
                    }
                    lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
                }
                PTextAction(stringResource(R.string.button_refresh), enabled = !busy,
                    onClick = { scope.launch { busy = true; result = controller.refresh(id); busy = false; onChanged() } })
            }
        }

        // The probe said this phone still runs the old app: today's screens, and one calm line.
        if (child.v2.support == com.fire17.parentcontrol.parent.logic.RulesSupport.V1_ONLY) Message(stringResource(R.string.rn_update_kid), Say.NOTE)

        child.notice?.let { n -> NoticeCard(child, n, busy, onRedo = { act { controller.redoDiscarded(id) } },
            onReapply = { act { controller.reapplyLost(id) } }, onDismiss = { controller.dismissNotice(id) }) }

        child.pending?.let { p ->
            ToneCard(Tone.WAIT) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ClockGlyph(Wait, Modifier.padding(top = 6.dp).size(20.dp))
                    Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.pending_line), style = MaterialTheme.typography.titleSmall, color = Wait)
                        Text(stringResource(R.string.pending_what, Words.summary(p.draft)), style = MaterialTheme.typography.bodyMedium)
                        if (p.blocked) Message(stringResource(R.string.pending_blocked), Say.PROBLEM)
                        // Pulled back by its own inner padding so the words line up with the text above.
                        PTextAction(stringResource(R.string.pending_cancel), onClick = { controller.cancelPending(id) },
                            modifier = Modifier.offset(x = (-10).dp))
                    }
                }
            }
        }

        // Rules v2: notices, a waiting edit, and "Right now" (one-time changes). Seams for later lanes:
        // the child's requests inbox goes above this block, the weekly schedule below "Right now".
        val v2 = child.v2.isV2
        if (v2) RequestsSection(controller, child, busy) { a -> act(a) } // the child's requests (RequestsUi.kt)
        if (v2) RulesBlock(controller, child, busy) { a -> act(a) }
        if (v2) child.v2.known?.let { WeeklySection(it.rules) { go(Screen.Weekly(id)) } }

        // Three big mode buttons. Base = the pending change if any, else what the kid has now.
        // For a v2 child they are one-tap presets of the normal day (RULES-V2 §4.9); timers are kept.
        val v2Edit = child.v2.editBase()
        val v2Now = child.v2.known?.rules?.let { com.fire17.parentcontrol.parent.logic.RulesPresets.matching(com.fire17.parentcontrol.core.PassiveRules.of(it)) }
        val v2Waiting = child.v2.pending?.let { com.fire17.parentcontrol.parent.logic.RulesPresets.matching(it.draft) }
        if (v2) {
            SectionLabel(stringResource(R.string.rn_normal_day))
            Text(stringResource(if (v2Now == null) R.string.rn_custom_day else R.string.rn_normal_day_body),
                style = MaterialTheme.typography.bodySmall, color = pc.inkMuted, modifier = Modifier.padding(horizontal = 4.dp))
        }
        val base = if (v2 && v2Edit != null) {
            val r = child.v2.known!!.rules
            PolicyDraft.of(com.fire17.parentcontrol.core.RulesMigration.project(v2Edit.applyTo(r)))
        } else child.editBase() ?: PolicyDraft(Mode.FULL, emptyList(), emptyList())
        for (m in Mode.entries) {
            val isNow = if (v2) v2Now == m else known?.policy?.mode == m
            val isWaiting = if (v2) v2Waiting == m && !isNow else child.pending?.draft?.mode == m && !isNow
            val warnings = known?.let { ModeWarnings.of(it.health, m, it.tier, HomeChoice.lockOnly(child)) } ?: emptyList()
            ModeButton(m, isNow, isWaiting, warnings.map { stringResource(Words.warning(it)) }, enabled = !busy) {
                when {
                    // An empty list would leave the child with nothing: ask for it first.
                    m == Mode.PARTIAL && base.allowlist.isEmpty() -> go(if (v2) Screen.AppsTime(id) else Screen.Apps(id))
                    m == Mode.LIMITED && base.contacts.isEmpty() -> go(Screen.Contacts(id))
                    else -> act { controller.applyChange(id, base.withMode(m)) }
                }
            }
        }

        known?.let {
            SectionLabel(stringResource(R.string.health_section))
            HealthCard(it.health, it.policy.mode, it.tier, it.appVersion, HomeChoice.lockOnly(child))
        }
        HomeChoiceSection(controller, child, busy) { a -> act(a) } // the home screen choice (HomeChoiceUi.kt)
        StylePickerSection(controller, child, busy) { a -> act(a) } // the look on the child's phone (StylePickerUi.kt)

        SectionLabel(stringResource(R.string.home_settings))
        ActionGroup {
            if (v2) ActionRow(stringResource(R.string.rn_action_apps_time)) { go(Screen.AppsTime(id)) }
            else ActionRow(stringResource(R.string.action_apps)) { go(Screen.Apps(id)) }
            ActionRow(stringResource(R.string.opts_action)) { go(Screen.KidPhone(id)) }
            ActionRow(stringResource(R.string.action_contacts)) { go(Screen.Contacts(id)) }
            ActionRow(stringResource(R.string.action_pin)) { go(Screen.Pin(id)) }
            ActionRow(stringResource(R.string.action_add_parent)) { go(Screen.AddParent(id)) }
            ActionRow(stringResource(R.string.action_rename)) { renaming = true }
            ActionRow(stringResource(R.string.action_remove), danger = true, divider = false) { removing = true }
        }
    }

    if (renaming) RenameDialog(Words.childName(child.name), onDismiss = { renaming = false }) { controller.renameChild(id, it) }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        text = { Text(stringResource(R.string.remove_confirm)) },
        confirmButton = {
            TextButton(onClick = {
                lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) { removing = false; controller.removeChild(id); onBack() }
            }) { Text(stringResource(R.string.action_remove)) }
        },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.button_cancel)) } },
    )
}

@Composable
private fun ModeButton(m: Mode, isNow: Boolean, isWaiting: Boolean, warnings: List<String>, enabled: Boolean, onClick: () -> Unit) {
    // The mode in force is a filled card with a solid glyph; warnings sit ON the card they concern.
    val state = when {
        isNow -> stringResource(R.string.mode_now)
        isWaiting -> stringResource(R.string.mode_waiting)
        else -> null
    }
    ModeCard(m, stringResource(Words.mode(m)), stringResource(Words.modeDesc(m)), state, isNow, isWaiting, warnings, enabled, onClick)
}

@Composable
internal fun NoticeCard(child: Child, n: Notice, busy: Boolean, onRedo: () -> Unit, onReapply: () -> Unit, onDismiss: () -> Unit) {
    ToneCard(Tone.WARN) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Message(stringResource(Words.notice(n)), Say.PROBLEM)
            when (n) {
                Notice.CONFLICT, Notice.REJECTED -> child.discarded?.let { d ->
                    Text(stringResource(R.string.pending_what, Words.summary(d)), style = MaterialTheme.typography.bodyMedium)
                    PButton(onClick = onRedo, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.notice_redo)) }
                }
                Notice.POLICY_RESET -> child.lostPolicy?.let { lost ->
                    Text(stringResource(R.string.reset_before, Words.summary(lost)), style = MaterialTheme.typography.bodyMedium)
                    PButton(onClick = onReapply, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.reset_reapply)) }
                }
                // Another parent already set new rules: show BOTH and make re-apply an explicit choice.
                Notice.POLICY_RESET_SET_BY_OTHER -> child.lostPolicy?.let { lost ->
                    child.known?.let { Text(stringResource(R.string.reset_now, Words.summary(PolicyDraft.of(it.policy))), style = MaterialTheme.typography.bodyMedium) }
                    Text(stringResource(R.string.reset_before, Words.summary(lost)), style = MaterialTheme.typography.bodyMedium)
                    Message(stringResource(R.string.reset_overwrite_warning), Say.PROBLEM)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PQuietButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.reset_keep)) }
                        PButton(onClick = onReapply, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.reset_reapply)) }
                    }
                }
                Notice.KID_COULD_NOT_SAVE, Notice.NOT_PAIRED_ANYMORE -> Unit
            }
            if (n != Notice.POLICY_RESET_SET_BY_OTHER) PTextAction(stringResource(R.string.notice_dismiss), onClick = onDismiss, modifier = Modifier.offset(x = (-10).dp))
        }
    }
}

@Composable
internal fun HealthCard(h: com.fire17.parentcontrol.core.Health, mode: Mode, tier: Int, appVersion: String, lockOnly: Boolean = false) {
    // Short lines, each with its glyph (tick / "i" / triangle) and its weight in words; the long
    // explanations, the protection level and the version sit behind "details".
    val lines = HealthMapper.lines(h, mode, tier, lockOnly)
    val c = LocalPColors.current
    var open by remember { mutableStateOf(false) }
    ActionGroup {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShieldGlyph(c.ink, Modifier.size(18.dp))
                Text(stringResource(R.string.tier_short, tier.coerceIn(0, 2)), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            }
            if (lines.isEmpty()) Message(stringResource(R.string.health_ok), Say.OK)
            for (l in lines) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Message(stringResource(Words.healthShort(l.issue)), if (l.impact == Impact.INFO) Say.NOTE else Say.PROBLEM, Modifier.weight(1f))
                    Text(stringResource(Words.impact(l.impact)), style = MaterialTheme.typography.labelSmall,
                        color = if (l.impact == Impact.INFO) c.inkMuted else c.warn, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(value = open, role = Role.Button, onValueChange = { open = it })
                .drawBehind { drawLine(c.hairline, androidx.compose.ui.geometry.Offset(16.dp.toPx(), 0f), androidx.compose.ui.geometry.Offset(size.width - 16.dp.toPx(), 0f), 1.dp.toPx()) }
                .heightIn(min = 52.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(if (open) R.string.details_hide else R.string.details_show), style = MaterialTheme.typography.labelLarge,
                color = c.inkMuted, modifier = Modifier.weight(1f))
            FoldChevron(open, c.inkMuted, Modifier.size(14.dp))
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(Words.tier(tier)), style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                for (l in lines) {
                    Text(stringResource(Words.impact(l.impact)) + ": " + stringResource(Words.health(l.issue)),
                        style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                }
                if (lines.isNotEmpty()) Text(stringResource(R.string.health_fix_hint), style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Text(stringResource(R.string.app_version, appVersion), style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }
    }
}

@Composable
internal fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Boolean) {
    var name by remember { mutableStateOf(current) }
    var bad by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_rename)) },
        text = {
            PField(value = name, onValueChange = { name = it; bad = false }, label = stringResource(R.string.rename_hint),
                error = if (bad) stringResource(R.string.welcome_name_invalid) else null)
        },
        confirmButton = { TextButton(onClick = { if (onSave(name)) onDismiss() else bad = true }) { Text(stringResource(R.string.button_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
    )
}

// ------------------------------------------------------------------------------------ PARTIAL editor

@Composable
internal fun AppsScreen(controller: ParentController, lock: AppLock, id: String, onBack: () -> Unit, onChanged: () -> Unit) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    if (child == null) { LaunchedEffect(id) { onBack() }; return }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var error by remember { mutableStateOf<NetResult?>(null) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(child.editBase()?.allowlist?.toSet() ?: emptySet()) }
    var iconTick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var lockError by remember { mutableStateOf<String?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)

    LaunchedEffect(id) {
        when (val r = controller.apps(id)) {
            is AppsResult.Ok -> {
                apps = r.apps
                // One at a time, in batches per connection (never in parallel); memory only.
                controller.loadIcons(id, r.apps.map { it.pkg }) { iconTick++ }
            }
            is AppsResult.Failed -> error = r.result
        }
    }

    val pc = LocalPColors.current
    Column(Modifier.fillMaxSize().pagePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackRow(onBack)
        PageTitle(stringResource(R.string.apps_title), stringResource(R.string.apps_body))
        val list = apps
        when {
            error != null -> {
                Message(stringResource(Words.result(error!!)), Say.PROBLEM)
                PQuietButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    error = null
                    scope.launch {
                        when (val r = controller.apps(id)) {
                            is AppsResult.Ok -> apps = r.apps
                            is AppsResult.Failed -> error = r.result
                        }
                    }
                }) { Text(stringResource(R.string.button_try_again)) }
            }
            list == null -> Busy(R.string.apps_loading)
            else -> {
                val rows = AppsSelection.rows(list, selected, query)
                PField(value = query, onValueChange = { query = it }, label = null, placeholder = stringResource(R.string.apps_search),
                    leading = { SearchGlyph(pc.inkMuted, Modifier.size(18.dp)) })
                // The count is the line's subject; "select all / clear" are text-weight actions beside it.
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.apps_count, selected.size), style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    PTextAction(stringResource(R.string.apps_all), onClick = { selected = AppsSelection.selectAll(selected, rows) })
                    PTextAction(stringResource(R.string.apps_none), onClick = { selected = AppsSelection.selectNone(selected, rows) }, color = pc.inkMuted)
                }
                if (AppsSelection.overCap(selected)) Message(stringResource(R.string.apps_over_cap, Limits.MAX_ALLOWLIST), Say.PROBLEM)
                LazyColumn(Modifier.weight(1f).clip(SheetShape).background(pc.surface).border(1.dp, pc.hairline, SheetShape)) {
                    itemsIndexed(rows, key = { _, r -> r.pkg }) { i, r ->
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(value = r.selected, role = Role.Checkbox, onValueChange = { selected = AppsSelection.toggle(selected, r.pkg) })
                                .rowDivider(i < rows.lastIndex, pc.hairline, inset = 16)
                                .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            AppTile { AppIcon(controller.icons.get(id, r.pkg), iconTick) }
                            Text(r.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            SelectMark(r.selected)
                        }
                    }
                }
                lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
                if (busy) Busy(R.string.working)
                PButton(enabled = !busy && !AppsSelection.overCap(selected), modifier = Modifier.fillMaxWidth(), onClick = {
                    lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) {
                        val base = child.editBase() ?: PolicyDraft(Mode.PARTIAL, emptyList(), emptyList())
                        busy = true
                        scope.launch {
                            controller.applyChange(id, base.withMode(Mode.PARTIAL).withAllowlist(AppsSelection.toAllowlist(selected)))
                            busy = false
                            onChanged()
                            onBack() // the child screen shows the kid's resulting state or "waiting"
                        }
                    }
                }) { Text(stringResource(R.string.apps_save_partial)) }
            }
        }
    }
}

@Composable
private fun AppIcon(png: ByteArray?, @Suppress("UNUSED_PARAMETER") tick: Int) {
    val bmp = remember(png) { png?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(32.dp))
    else Spacer(Modifier.size(32.dp))
}

// ------------------------------------------------------------------------------------ LIMITED editor

@Composable
internal fun ContactsScreen(controller: ParentController, lock: AppLock, id: String, onBack: () -> Unit, onChanged: () -> Unit,
                            /** Parent v2: save the numbers only, keeping the mode (NumbersSave). Default = today: save and switch to Limited. */
                            numbersOnly: Boolean = false) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    if (child == null) { LaunchedEffect(id) { onBack() }; return }
    val scope = rememberCoroutineScope()
    val contacts = remember { mutableStateListOf(*(child.editBase()?.contacts ?: emptyList()).toTypedArray()) }
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<ContactsEdit.Reason?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lockError by remember { mutableStateOf<String?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)
    val pc = LocalPColors.current
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.contacts_title), stringResource(R.string.contacts_body))
        if (contacts.isEmpty()) ToneCard(Tone.WAIT) { Message(stringResource(R.string.contacts_empty), Say.WAIT, Modifier.padding(12.dp), inkText = true) }
        else ActionGroup {
            contacts.forEachIndexed { i, c ->
                Row(
                    Modifier.fillMaxWidth().rowDivider(i < contacts.lastIndex, pc.hairline, inset = 16)
                        .heightIn(min = 64.dp).padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    InitialDisc(com.fire17.parentcontrol.parent.logic.ContactBadge.of(contacts.map { it.name }, i))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(c.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // A phone number reads left to right even inside Hebrew.
                        Text(c.number, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr), color = pc.inkMuted)
                    }
                    PTextAction(stringResource(R.string.contacts_remove), color = pc.inkMuted, onClick = {
                        val next = ContactsEdit.remove(contacts.toList(), i)
                        contacts.clear(); contacts.addAll(next)
                    })
                }
            }
        }
        SectionLabel(stringResource(R.string.contacts_add_section))
        val errText = error?.let {
            if (it == ContactsEdit.Reason.TOO_MANY) stringResource(Words.contactError(it), Limits.MAX_CONTACTS) else stringResource(Words.contactError(it))
        }
        val numberError = error == ContactsEdit.Reason.NUMBER_INVALID || error == ContactsEdit.Reason.SHORT_NUMBER || error == ContactsEdit.Reason.DUPLICATE
        PField(value = name, onValueChange = { name = it; error = null }, label = stringResource(R.string.contacts_name),
            error = if (error == ContactsEdit.Reason.NAME_INVALID) errText else null)
        PField(value = number, onValueChange = { number = it; error = null }, label = stringResource(R.string.contacts_number),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            error = if (numberError) errText else null)
        if (error == ContactsEdit.Reason.TOO_MANY) Message(errText!!, Say.PROBLEM)
        PQuietButton(modifier = Modifier.fillMaxWidth(), onClick = {
            when (val r = ContactsEdit.add(contacts.toList(), name, number)) {
                is ContactsEdit.Result.Ok -> { contacts.clear(); contacts.addAll(r.contacts); name = ""; number = "" }
                is ContactsEdit.Result.Error -> error = r.reason
            }
        }) { Text(stringResource(R.string.contacts_add)) }
        Spacer(Modifier.size(4.dp))
        lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
        if (busy) Busy(R.string.working)
        PButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) {
                val base = child.editBase() ?: PolicyDraft(Mode.LIMITED, emptyList(), emptyList())
                busy = true
                scope.launch {
                    if (numbersOnly) com.fire17.parentcontrol.parent.logic.NumbersSave.save(controller, id, contacts.toList())
                    else controller.applyChange(id, base.withMode(Mode.LIMITED).withContacts(contacts.toList()))
                    busy = false
                    onChanged()
                    onBack()
                }
            }
        }) { Text(stringResource(if (numbersOnly) R.string.button_save else R.string.contacts_save_limited)) }
    }
}

// ------------------------------------------------------------------------------------ PIN

@Composable
internal fun PinScreen(controller: ParentController, lock: AppLock, id: String, onBack: () -> Unit, onSaved: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var check by remember { mutableStateOf<PinInput.Check?>(null) }
    var result by remember { mutableStateOf<NetResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lockError by remember { mutableStateOf<String?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.pin_title), stringResource(R.string.pin_body))
        val digits = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
        val pinErr = check?.let { c -> Words.pinError(c)?.let { stringResource(it) } }
        PField(value = pin, onValueChange = { pin = it.filter(Char::isDigit).take(8); check = null },
            label = stringResource(R.string.pin_new), visualTransformation = PasswordVisualTransformation(), keyboardOptions = digits,
            error = if (check == PinInput.Check.INVALID) pinErr else null)
        PField(value = confirm, onValueChange = { confirm = it.filter(Char::isDigit).take(8); check = null },
            label = stringResource(R.string.pin_confirm), visualTransformation = PasswordVisualTransformation(), keyboardOptions = digits,
            error = if (check == PinInput.Check.MISMATCH) pinErr else null)
        lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
        if (busy) Busy(R.string.working)
        result?.let { Message(if (it == NetResult.OK) stringResource(R.string.pin_ok) else stringResource(Words.result(it)), if (it == NetResult.OK) Say.OK else Say.PROBLEM) }
        Spacer(Modifier.size(4.dp))
        PButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            val c = PinInput.check(pin, confirm)
            check = c
            if (c == PinInput.Check.OK) lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) {
                busy = true
                scope.launch {
                    result = controller.setPin(id, pin)
                    if (result == NetResult.OK) { pin = ""; confirm = ""; onSaved() }
                    busy = false
                }
            }
        }) { Text(stringResource(R.string.button_save)) }
    }
}

// ------------------------------------------------------------------------------------ second parent

@Composable
internal fun AddParentScreen(controller: ParentController, lock: AppLock, id: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf<AddParentResult.Code?>(null) }
    var result by remember { mutableStateOf<NetResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var lockError by remember { mutableStateOf<String?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.addp_title), stringResource(R.string.addp_body))
        ToneCard(Tone.WARN) { Message(stringResource(R.string.addp_secret), Say.PROBLEM, Modifier.padding(12.dp), inkText = true) }
        lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
        if (busy) Busy(R.string.working)
        result?.let { Message(stringResource(Words.result(it)), Say.PROBLEM) }
        val c = code
        if (c == null) {
            PButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) {
                    busy = true
                    scope.launch {
                        when (val r = controller.addParent(id)) {
                            is AddParentResult.Code -> { code = r; result = null }
                            is AddParentResult.Failed -> result = r.result
                        }
                        busy = false
                    }
                }
            }) { Text(stringResource(R.string.addp_get)) }
        } else {
            ToneCard(Tone.PLAIN) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.addp_code, c.code), style = MaterialTheme.typography.headlineSmall)
                    // The text carries the kid's id (the other phone must dial it): shown only here, on request.
                    Text(c.pairingText, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                        color = LocalPColors.current.inkMuted)
                }
            }
            PButton(modifier = Modifier.fillMaxWidth(), onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("pcontrol", c.pairingText))
                copied = true
            }) { Text(stringResource(R.string.addp_copy)) }
            if (copied) Message(stringResource(R.string.addp_copied), Say.OK)
            // NOT DONE: drawing the text as a QR code (zxing core is cached but not wired; see README).
            Text(stringResource(R.string.addp_qr_unavailable), style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted)
        }
    }
}

// ------------------------------------------------------------------------------------ bits
