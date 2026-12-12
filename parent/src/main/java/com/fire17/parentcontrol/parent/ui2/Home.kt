package com.fire17.parentcontrol.parent.ui2

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.fire17.parentcontrol.parent.logic.GuideTarget
import com.fire17.parentcontrol.parent.logic.QuietDay
import com.fire17.parentcontrol.parent.ui.ActiveList
import com.fire17.parentcontrol.parent.ui.NowKind
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RulesMigration
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.AppsResult
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.ClockNote
import com.fire17.parentcontrol.parent.logic.HealthMapper
import com.fire17.parentcontrol.parent.logic.HomeChoice
import com.fire17.parentcontrol.parent.logic.Impact
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.Notice
import com.fire17.parentcontrol.parent.logic.NowView
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.RequestOps
import com.fire17.parentcontrol.parent.logic.RulesNotice
import com.fire17.parentcontrol.parent.logic.RulesPresets
import com.fire17.parentcontrol.parent.logic.RulesSupport
import com.fire17.parentcontrol.parent.logic.SetBy
import com.fire17.parentcontrol.parent.logic.SetByMapper
import com.fire17.parentcontrol.parent.logic.Vault
import com.fire17.parentcontrol.parent.ui.BrandMark
import com.fire17.parentcontrol.parent.ui.Chevron
import com.fire17.parentcontrol.parent.ui.ClockGlyph
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.ModeGlyph
import com.fire17.parentcontrol.parent.ui.NoticeCard
import com.fire17.parentcontrol.parent.ui.NoteGlyph
import com.fire17.parentcontrol.parent.ui.PButton
import com.fire17.parentcontrol.parent.ui.PTextAction
import com.fire17.parentcontrol.parent.ui.PadlockGlyph
import com.fire17.parentcontrol.parent.ui.RequestCard
import com.fire17.parentcontrol.parent.ui.RulesWords
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.SectionLabel
import com.fire17.parentcontrol.parent.ui.SheetShape
import com.fire17.parentcontrol.parent.ui.Tone
import com.fire17.parentcontrol.parent.ui.ToneCard
import com.fire17.parentcontrol.parent.ui.WarningGlyph
import com.fire17.parentcontrol.parent.ui.Words
import kotlinx.coroutines.launch

/*
 * Home (PARENT-V2-DESIGN §5.1), slice 1: the needs-you stack (every child), the state card (what is in
 * force, who set it, refresh, the three modes), the waiting strip, then "just for now" and the active list
 * as three tiles with their sheets (slice 3, NowSheets.kt). It restates the parents own
 * rules only: no usage, no "last seen", nothing about what the child is doing.
 */

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun HomeTab(
    controller: ParentController,
    lock: AppLock,
    onChanged: () -> Unit,
    child: Child?,
    refreshed: SnapshotStateMap<String, NetResult>,
    onSelect: (String) -> Unit,
    go: Go,
    actor: Actor,
    guide: GuideUi,
    onDaySheet: (String) -> Unit,
    onNowSheet: (NowSheet) -> Unit,
) {
    val vault by controller.vault.collectAsState()
    val storageProblem by controller.storageProblem.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val modesView = remember { BringIntoViewRequester() }
    // A change that failed (or a lock that failed) after a sheet closed: its line is under the state card; show it.
    val failed = actor.lockError != null || actor.result?.let { it !in QUIET_RESULTS } == true
    LaunchedEffect(failed, actor.result, actor.lockError) { if (failed) modesView.bringIntoView() }

    TabPage {
        if (child == null) {
            if (storageProblem) StorageCard()
            EmptyHome(onConnect = { go(Route(Kind.CONNECT)) })
            return@TabPage
        }
        val id = child.id
        // Home refreshes the selected child when it appears and when the child changes (§6).
        LaunchedEffect(id) {
            refreshing = true
            refreshed[id] = controller.refresh(id)
            refreshing = false
        }
        val refresh = { scope.launch { refreshing = true; refreshed[id] = controller.refresh(id); refreshing = false; onChanged() }; Unit }

        if (vault.children.size >= 2) ChildChips(chips(vault), id, onSelect, onAdd = { go(Route(Kind.CONNECT)) })
        Text(Words.childName(child.name), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp))
        if (refreshed[id] == NetResult.OFFLINE) Message(stringResource(R.string.v2_offline), Say.NOTE)

        // H3: what needs the parent, for every child (the selected one first).
        if (storageProblem) StorageCard()
        for (c in listOf(child) + vault.children.filter { it.id != id }) NeedsYou(controller, c, other = c.id != id, actor, go)

        // H3b: BAND B, the five-step setup card (§4.8, A-home-guide), between the needs-you stack and the state card.
        // Its taps only open places (a page, the "lock everything" row below, the normal-day sheet); it sends nothing.
        val known = child.v2.known
        val hasLockRow = child.v2.isV2 && known != null
        SetupCard(child, guide, hasLockRow) { target ->
            when (target) {
                GuideTarget.NONE -> Unit
                GuideTarget.HEALTH -> go(Route(Kind.HEALTH, id))
                GuideTarget.LOCK_ROW -> onNowSheet(NowSheet(NowKind.LOCK, id))
                GuideTarget.MODES -> scope.launch { modesView.bringIntoView() }
                GuideTarget.NUMBERS -> go(Route(Kind.CONTACTS, id))
                GuideTarget.DAY_SHEET -> onDaySheet(id)
                GuideTarget.PIN -> go(Route(Kind.PIN, id))
            }
        }

        // H4 + H5
        Column(Modifier.bringIntoViewRequester(modesView), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StateCard(controller, child, vault, refreshing, refreshed[id], actor, refresh, go,
                // G4 on an older kid app: a mode change the phone confirmed. (The tap itself is the parent's, unchanged.)
                onModeResult = { r -> if (r == NetResult.OK && !child.v2.isV2) guide.tried(id) })
        }
        WaitingStrip(controller, child)

        // H6 + H7 (slice 3): three tiles, each opening its sheet (NowSheets.kt), then the active and scheduled list,
        // which a quiet day does not show (§5.1). The same calls as the old rows: NowBody / ActiveList, moved.
        when {
            hasLockRow && known != null -> {
                SectionLabel(stringResource(R.string.v2_just_for_now))
                NowTiles(enabled = !actor.busy) { k -> onNowSheet(NowSheet(k, id)) }
                if (!QuietDay.of(known.rules, child.v2, controller.now()))
                    ActiveList(controller, child, known.rules, actor.busy, run = guidedRun(actor, guide, id))
                if (ClockNote.show(known.timeOk, known.rules)) Message(stringResource(R.string.rn_time_not_trusted), Say.NOTE)
            }
            child.v2.support == RulesSupport.V1_ONLY -> Message(stringResource(R.string.rn_update_kid), Say.NOTE)
        }
    }
}

/** A chip per child: its mode now (the normal day's preset for a v2 phone), its name, a clock while a change waits. */
@Composable
internal fun chips(vault: Vault): List<ChipItem> = vault.children.map { c ->
    ChipItem(c.id, Words.childName(c.name), modeOf(c), waiting = c.pending != null || c.v2.pending != null || c.v2.acts.isNotEmpty())
}

/** The mode a child's phone is in: v2 = the preset its normal day matches (null = custom), v1 = its policy's mode. */
internal fun modeOf(c: Child): Mode? =
    if (c.v2.isV2) c.v2.known?.rules?.let { RulesPresets.matching(PassiveRules.of(it)) } else c.known?.policy?.mode

@Composable
private fun EmptyHome(onConnect: () -> Unit) {
    val c = LocalPColors.current
    Column(Modifier.fillMaxWidth().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        BrandMark()
        Text(stringResource(R.string.home_empty), style = MaterialTheme.typography.bodyLarge, color = c.inkMuted)
        PButton(onClick = onConnect, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.v2_connect_child)) }
    }
}

@Composable
private fun StorageCard() {
    ToneCard(Tone.WARN) { Message(stringResource(R.string.storage_problem), Say.PROBLEM, Modifier.padding(12.dp), inkText = true) }
}

// ------------------------------------------------------------------------------------ H3: needs you

/** One child's notices and requests. [other] = not the selected child: each card names its child. */
@Composable
private fun NeedsYou(controller: ParentController, c: Child, other: Boolean, actor: Actor, go: Go) {
    val prefix = if (other) stringResource(R.string.v2_for_child, Words.childName(c.name)) else null
    @Composable fun Prefix() { if (prefix != null) Text(prefix, style = MaterialTheme.typography.labelMedium, color = LocalPColors.current.inkMuted,
        modifier = Modifier.padding(horizontal = 4.dp)) }

    c.notice?.let { n ->
        Prefix()
        NoticeCard(c, n, actor.busy, onRedo = { actor.run { controller.redoDiscarded(c.id) } },
            onReapply = { actor.run { controller.reapplyLost(c.id) } }, onDismiss = { controller.dismissNotice(c.id) })
        // "Not connected any more": one way to fix it, right on the notice.
        if (n == Notice.NOT_PAIRED_ANYMORE) PButton(onClick = { go(Route(Kind.CONNECT)) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.v2_connect_again))
        }
    }
    if (c.v2.notice != null) {
        Prefix()
        RulesNoticeCard(controller, c, actor)
    }
    Requests(controller, c, actor, prefix)
}

/**
 * A child's rules notice (conflict, rejected, expired, …) as one card: on Home (every child) and on top of Rules
 * (the selected child), §6 rule 4. Dismissed or solved in one place, gone in both (it is the vault's `v2.notice`).
 */
@Composable
internal fun RulesNoticeCard(controller: ParentController, c: Child, actor: Actor) {
    val n = c.v2.notice ?: return
    ToneCard(Tone.WARN) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Message(stringResource(RulesWords.notice(n)), Say.PROBLEM)
            if ((n == RulesNotice.CONFLICT || n == RulesNotice.REJECTED) && c.v2.canRedo)
                PButton(onClick = { actor.run { controller.redoRules(c.id) } }, enabled = !actor.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.rn_reapply))
                }
            if (n == RulesNotice.EXPIRED && c.v2.expired != null)
                PButton(onClick = { actor.run { controller.sendExpiredAgain(c.id) } }, enabled = !actor.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.rn_send_again))
                }
            PTextAction(stringResource(R.string.notice_dismiss), onClick = { controller.dismissRulesNotice(c.id) }, modifier = Modifier.offset(x = (-10).dp))
        }
    }
}

/** The child's waiting requests (pulled, never pushed), each with its one-tap answer. */
@Composable
private fun Requests(controller: ParentController, c: Child, actor: Actor, prefix: String?) {
    val known = c.v2.known?.takeIf { c.v2.isV2 } ?: return
    val inbox by controller.inbox.all.collectAsState()
    val requests = remember(inbox, c.id) { controller.inbox.of(c.id) }
    if (requests.isEmpty()) return
    // The child's phone sends the package only: the names come from its app list, fetched once.
    var labels by remember(c.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val pkgs = requests.mapNotNull { it.pkg }.toSet()
    LaunchedEffect(c.id, pkgs) {
        if (!labels.keys.containsAll(pkgs)) (controller.apps(c.id) as? AppsResult.Ok)?.let { r -> labels = r.apps.associate { it.pkg to it.label } }
    }
    val onceName = stringResource(R.string.rq_once_name, "%s")
    for (r in requests) {
        if (prefix != null) Text(prefix, style = MaterialTheme.typography.labelMedium, color = LocalPColors.current.inkMuted,
            modifier = Modifier.padding(horizontal = 4.dp))
        val label = r.pkg?.let { labels[it] }?.ifBlank { null } ?: r.pkg.orEmpty()
        RequestCard(known.rules, r, label, answering = RequestOps.isAnswering(c.v2, r.id), busy = actor.busy,
            onAnswer = { yes, minutes -> actor.run { controller.answer(c.id, r, yes, minutes, onceName.replace("%s", label)) } })
    }
}

// ------------------------------------------------------------------------------------ H4: the state card

@Composable
private fun StateCard(
    controller: ParentController,
    child: Child,
    vault: Vault,
    refreshing: Boolean,
    lastRefresh: NetResult?,
    actor: Actor,
    refresh: () -> Unit,
    go: Go,
    onModeResult: (NetResult) -> Unit,
) {
    val pc = LocalPColors.current
    val id = child.id
    val known = child.known
    val v2 = child.v2.isV2
    val rules = child.v2.known?.rules?.takeIf { v2 }
    val view = rules?.let { NowView.of(it, controller.now()) }

    // The headline, the line under it, and the card's colour: a mode's colour only while the normal day is in force.
    val tintMode: Mode? = when {
        view != null -> (view.head as? NowView.Head.NormalDay)?.mode
        else -> known?.policy?.mode
    }
    val fill by animateColorAsState(if (tintMode != null) pc.box(tintMode) else pc.surfaceAlt, tween(420), label = "card")
    val edge = if (tintMode != null) pc.accent(tintMode) else pc.hairline

    Column(Modifier.fillMaxWidth().clip(SheetShape).background(fill).border(1.dp, edge.copy(alpha = 0.45f), SheetShape)) {
        Column(Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Label and the refresh glyph in the corner.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.rn_now_title), style = MaterialTheme.typography.labelMedium, color = pc.inkMuted, modifier = Modifier.weight(1f))
                val refreshLabel = stringResource(R.string.button_refresh)
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(enabled = !refreshing, role = Role.Button, onClick = refresh)
                        .semantics { contentDescription = refreshLabel },
                    contentAlignment = Alignment.Center,
                ) { RefreshGlyph(if (refreshing) pc.outline else pc.ink, Modifier.size(20.dp)) }
            }
            Column(Modifier.padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Headline(child, view, refreshing, lastRefresh)
                if (known != null) {
                    val who = when (SetByMapper.of(known.policy, vault.myNodeId)) {
                        SetBy.ME -> stringResource(R.string.set_by_ME, Words.time(known.policy.ts))
                        SetBy.OTHER_PARENT -> stringResource(R.string.set_by_OTHER_PARENT, Words.time(known.policy.ts))
                        SetBy.NOBODY -> stringResource(R.string.set_by_NOBODY)
                    }
                    Text(who, style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                }
                // The child's phone did not answer: muted, not red. Nothing is broken; no "last seen", ever.
                if (lastRefresh == NetResult.UNREACHABLE && known != null && !refreshing) Message(stringResource(R.string.v2_no_answer), Say.NOTE)
                else if (lastRefresh != null && lastRefresh !in QUIET_RESULTS && !refreshing) Message(stringResource(Words.result(lastRefresh)), Say.PROBLEM)
                MissingLine(child) { go(Route(Kind.HEALTH, id)) }
                // The kid app is out of date (§5.1 H4): its chevron opens the install page in its "update" form (§4.6).
                if (child.v2.support == RulesSupport.V1_ONLY) ChevronLine(stringResource(R.string.v2_kid_app_old)) { go(Route(Kind.INSTALL_UPDATE, id)) }
            }
            if (known != null) {
                Box(Modifier.padding(end = 10.dp).fillMaxWidth().height(1.dp).background(pc.hairline))
                Segments(controller, child, actor, go, inForce = view == null || view.head is NowView.Head.NormalDay, modifier = Modifier.padding(end = 10.dp),
                    onResult = onModeResult)
            }
        }
        // Loading: a 2 dp line along the card's bottom edge. Nothing is blocked meanwhile.
        if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = pc.ink, trackColor = pc.hairline)
    }
    actor.lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
    actor.result?.takeIf { it !in QUIET_RESULTS }?.let { Message(stringResource(Words.result(it)), Say.PROBLEM) }
}

/** Results that need no line under the control: OK, and "not reachable now" (the change becomes a waiting change, H5). */
internal val QUIET_RESULTS = setOf(NetResult.OK, NetResult.UNREACHABLE, NetResult.OFFLINE)

@Composable
private fun Headline(child: Child, view: NowView?, refreshing: Boolean, lastRefresh: NetResult?) {
    val pc = LocalPColors.current
    val known = child.known
    if (known == null) {
        // Never read yet: reading, or the existing "no state yet" once a read failed.
        val reading = refreshing || lastRefresh == null
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (reading) ClockGlyph(pc.inkMuted, Modifier.padding(top = 3.dp).size(20.dp)) else NoteGlyph(pc.inkMuted, Modifier.padding(top = 3.dp).size(20.dp))
            Text(stringResource(if (reading) R.string.v2_reading else R.string.child_no_state), style = MaterialTheme.typography.titleMedium,
                color = if (reading) pc.ink else pc.inkMuted)
        }
        return
    }
    val rules = child.v2.known?.rules
    val title: String
    val line: String
    val glyph: @Composable () -> Unit
    if (view == null || rules == null) {
        val m = known.policy.mode
        title = stringResource(Words.mode(m))
        line = stringResource(Words.modeDesc(m))
        glyph = { ModeGlyph(m, pc.accent(m), Modifier.size(26.dp)) }
    } else {
        val after = view.after?.let { headName(it) }
        when (val h = view.head) {
            is NowView.Head.NormalDay -> {
                title = h.mode?.let { stringResource(Words.mode(it)) } ?: stringResource(R.string.v2_custom_day)
                line = h.mode?.let { stringResource(Words.modeDesc(it)) } ?: stringResource(R.string.v2_custom_day_desc)
                val m = h.mode
                glyph = { if (m != null) ModeGlyph(m, pc.accent(m), Modifier.size(26.dp)) else PadlockGlyph(true, pc.ink, Modifier.size(24.dp)) }
            }
            is NowView.Head.OneTime -> {
                title = h.name
                line = untilText(rules, h.until) + (after?.let { " · " + stringResource(R.string.v2_afterwards, it) } ?: "")
                glyph = { PadlockGlyph(false, pc.ink, Modifier.size(24.dp)) }
            }
            is NowView.Head.Routine -> {
                title = h.name
                line = untilText(rules, h.until) + (after?.let { " · " + stringResource(R.string.v2_afterwards, it) } ?: "")
                glyph = { CalendarGlyph(pc.ink, Modifier.size(24.dp)) }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(pc.surface.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) { glyph() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodyMedium, color = pc.inkMuted)
        }
    }
}

@Composable
private fun headName(h: NowView.Head): String = when (h) {
    is NowView.Head.NormalDay -> h.mode?.let { stringResource(Words.mode(it)) } ?: stringResource(R.string.v2_custom_day)
    is NowView.Head.OneTime -> h.name
    is NowView.Head.Routine -> h.name
}

@Composable
private fun untilText(rules: com.fire17.parentcontrol.core.Rules, end: Long?): String =
    if (end == null) stringResource(R.string.rn_active_no_end) else stringResource(R.string.rn_active_until, RulesWords.at(rules, end))

/** A permission missing on the child's phone for the mode in force: the short line and a chevron to the health page. */
@Composable
private fun MissingLine(child: Child, onOpen: () -> Unit) {
    val known = child.known ?: return
    val lines = HealthMapper.lines(known.health, known.policy.mode, known.tier, HomeChoice.lockOnly(child)).filter { it.impact != Impact.INFO }
    val first = lines.firstOrNull() ?: return
    val pc = LocalPColors.current
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WarningGlyph(pc.warn, Modifier.size(18.dp))
        Text(stringResource(Words.healthShort(first.issue)) + if (lines.size > 1) " (+${lines.size - 1})" else "",
            style = MaterialTheme.typography.bodyMedium, color = pc.ink, modifier = Modifier.weight(1f))
        Chevron(back = false, color = pc.outline, modifier = Modifier.size(14.dp))
    }
}

/** A muted "i" line that opens a page: the glyph, the words, a chevron; a full 48 dp target. */
@Composable
internal fun ChevronLine(text: String, onOpen: () -> Unit) {
    val pc = LocalPColors.current
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        NoteGlyph(pc.inkMuted, Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = pc.inkMuted, modifier = Modifier.weight(1f))
        Chevron(back = false, color = pc.outline, modifier = Modifier.size(14.dp))
    }
}

/**
 * The three modes: the existing mode change behind the app lock, with the two existing exceptions. The tap is
 * [tapMode] (Guide.kt), the ONE path the "normal day" sheet also uses. [onResult] sees the change's result.
 */
@Composable
private fun Segments(controller: ParentController, child: Child, actor: Actor, go: Go, inForce: Boolean, modifier: Modifier,
                     onResult: (NetResult) -> Unit) {
    val pc = LocalPColors.current
    val v2 = child.v2.isV2
    if (child.known == null) return
    // Base = the pending change if any, else what the kid has now (as the old child page): modeBase, inside tapMode.
    val now = modeNow(child)
    val waiting = if (v2) child.v2.pending?.let { RulesPresets.matching(it.draft) } else child.pending?.draft?.mode
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(if (v2) R.string.rn_normal_day else R.string.v2_mode_label), style = MaterialTheme.typography.labelMedium, color = pc.inkMuted)
        ModeSegments(now, waiting, enabled = !actor.busy, inForce = inForce) { m -> tapMode(controller, child, actor, go, m, onDone = onResult) }
    }
}

// ------------------------------------------------------------------------------------ H5: the waiting strip

/** The change that has not reached the phone yet, with "cancel". One of the three places a waiting change shows (§6 rule 3). */
@Composable
private fun WaitingStrip(controller: ParentController, child: Child) {
    val pc = LocalPColors.current
    val p1 = child.pending
    val p2 = child.v2.pending
    if (p1 == null && p2 == null) return
    ToneCard(Tone.WAIT) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ClockGlyph(pc.wait, Modifier.padding(top = 6.dp).size(20.dp))
            Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (p1 != null) {
                    Text(stringResource(R.string.pending_line), style = MaterialTheme.typography.titleSmall, color = pc.wait)
                    Text(stringResource(R.string.pending_what, Words.summary(p1.draft)), style = MaterialTheme.typography.bodyMedium)
                    if (p1.blocked) Message(stringResource(R.string.pending_blocked), Say.PROBLEM)
                    PTextAction(stringResource(R.string.pending_cancel), onClick = { controller.cancelPending(child.id) }, modifier = Modifier.offset(x = (-10).dp))
                }
                if (p2 != null) {
                    // Which part waits: the week, or the normal day (apps, modes, looks, asking).
                    val weekOnly = child.v2.known?.rules?.let { PassiveRules.of(it).copy(weekly = p2.draft.weekly) == p2.draft } == true
                    Text(stringResource(if (weekOnly) R.string.wk_pending else R.string.rn_pending_rules), style = MaterialTheme.typography.titleSmall, color = pc.wait)
                    if (p2.blocked) Message(stringResource(R.string.pending_blocked), Say.PROBLEM)
                    PTextAction(stringResource(R.string.pending_cancel), onClick = { controller.cancelRulesPending(child.id) }, modifier = Modifier.offset(x = (-10).dp))
                }
            }
        }
    }
}

/** Home's actor for a "right now" change: G4 of the setup card is ticked when the child's phone confirms it (OK). */
internal fun guidedRun(actor: Actor, guide: GuideUi, id: String): (suspend () -> NetResult) -> Unit =
    { a -> actor.run { a().also { if (it == NetResult.OK) guide.tried(id) } } }
