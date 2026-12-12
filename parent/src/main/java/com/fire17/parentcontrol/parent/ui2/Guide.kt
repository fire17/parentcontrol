package com.fire17.parentcontrol.parent.ui2

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RulesMigration
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.GuideFlag
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.GuideBook
import com.fire17.parentcontrol.parent.logic.GuideFlags
import com.fire17.parentcontrol.parent.logic.GuideNav
import com.fire17.parentcontrol.parent.logic.GuideState
import com.fire17.parentcontrol.parent.logic.GuideStep
import com.fire17.parentcontrol.parent.logic.GuideTarget
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.RulesPresets
import com.fire17.parentcontrol.parent.ui.Chevron
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.ModeGlyph
import com.fire17.parentcontrol.parent.ui.PTextAction
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.WarningGlyph
import com.fire17.parentcontrol.parent.ui.Words
import com.fire17.parentcontrol.parent.ui.rowDivider

/*
 * Band B (PARENT-V2-DESIGN §4.8): the setup card on Home (`A-home-guide`), its row on the child's settings page,
 * and the "normal day" sheet (`A-guide-day`). THE CARD NEVER SENDS ANYTHING: its taps only write this phone's
 * flag file ([GuideUi] → [GuideBook]) or open a place (a page, Home's "lock everything" row, the sheet). The
 * sheet's mode rows are the parent acting, through exactly Home's segment path ([tapMode]) behind the app lock.
 */

// ------------------------------------------------------------------------------------ state holder

/** This phone's per-child guide flags, observable by Compose. It reaches only the flag files, never the controller. */
@Stable
internal class GuideUi(private val book: GuideBook) {
    private var version by mutableIntStateOf(0)
    private val cache = HashMap<String, GuideFlags>()

    fun flags(childId: String): GuideFlags {
        version // read: a change below recomposes the readers
        return cache.getOrPut(childId) { book.flags(childId) }
    }

    private fun put(childId: String, f: GuideFlags) { cache[childId] = f; version++ }

    fun hide(childId: String) = put(childId, book.hide(childId))
    fun show(childId: String) = put(childId, book.show(childId))
    fun tried(childId: String) = put(childId, book.markTried(childId))
    fun day(childId: String) = put(childId, book.markDay(childId))
    fun pin(childId: String) = put(childId, book.markPin(childId))
    fun finish(childId: String) = put(childId, book.markFinished(childId))
    fun forget(childId: String) { book.forget(childId); cache.remove(childId); version++ }
}

@Composable
internal fun rememberGuide(): GuideUi {
    val ctx = LocalContext.current.applicationContext
    return remember { GuideUi(GuideBook(GuideFlag.store(ctx))) }
}

// ------------------------------------------------------------------------------------ the mode path

/** The base a mode tap edits: the pending change if any, else what the kid has now (Home's segments, unchanged). */
internal fun modeBase(child: Child): PolicyDraft {
    val v2Edit = child.v2.editBase()
    return if (child.v2.isV2 && v2Edit != null) PolicyDraft.of(RulesMigration.project(v2Edit.applyTo(child.v2.known!!.rules)))
    else child.editBase() ?: PolicyDraft(Mode.FULL, emptyList(), emptyList())
}

/** The mode the child's phone is in now: v2 = the preset its normal day matches (null = custom), v1 = its policy's mode. */
internal fun modeNow(child: Child): Mode? =
    if (child.v2.isV2) child.v2.known?.rules?.let { RulesPresets.matching(PassiveRules.of(it)) } else child.known?.policy?.mode

/**
 * ONE mode tap, used by Home's segments and by the "normal day" sheet: the existing change (`applyChange(id,
 * base.withMode(m))`) behind the app lock, with the two existing exceptions (Partial with no app opens apps and time,
 * Limited with no parent's number opens the numbers page). [onRouted] runs when a page was opened instead; [onDone]
 * runs with the result after the lock passed and the change ran.
 */
internal fun tapMode(controller: ParentController, child: Child, actor: Actor, go: Go, m: Mode,
                     onRouted: () -> Unit = {}, onDone: (NetResult) -> Unit = {}) {
    val id = child.id
    val v2 = child.v2.isV2
    val base = modeBase(child)
    when {
        // An empty list would leave the child with nothing: choose it first.
        m == Mode.PARTIAL && base.allowlist.isEmpty() -> { onRouted(); go(Route(if (v2) Kind.APPS_TIME else Kind.APPS, id)) }
        m == Mode.LIMITED && base.contacts.isEmpty() -> { onRouted(); go(Route(Kind.CONTACTS_FOR_LIMITED, id)) }
        else -> actor.run { controller.applyChange(id, base.withMode(m)).also(onDone) }
    }
}

// ------------------------------------------------------------------------------------ the card (A-home-guide)

/**
 * The setup card, between "needs you" and the state card, until its five steps are done or it is hidden.
 * [hasLockRow] = Home shows the "right now" rows (G4 opens "lock everything"); else G4 points at the modes.
 * [onOpen] only opens places. When all five are done, "setup complete" shows for this visit, then never again.
 */
@Composable
internal fun SetupCard(child: Child, guide: GuideUi, hasLockRow: Boolean, onOpen: (GuideTarget) -> Unit) {
    val id = child.id
    val st = GuideState.of(child, guide.flags(id))
    // Shown once: the first time Home sees the five done, the file records it; this visit keeps the line.
    var doneShownHere by remember(id) { mutableIntStateOf(0) }
    if (st.complete && !st.finished) androidx.compose.runtime.LaunchedEffect(id) {
        if (!st.hidden) doneShownHere = 1
        guide.finish(id)
    }
    if (st.complete) {
        if (!st.hidden && (!st.finished || doneShownHere == 1)) Message(stringResource(R.string.guide_done), Say.OK)
        return
    }
    if (!st.showCard) return

    val pc = LocalPColors.current
    Column(
        Modifier.fillMaxWidth().clip(com.fire17.parentcontrol.parent.ui.SheetShape).background(pc.surface)
            .border(1.5.dp, pc.ink, com.fire17.parentcontrol.parent.ui.SheetShape)
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.guide_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(top = 8.dp))
            PTextAction(stringResource(R.string.guide_hide), onClick = { guide.hide(id) })
        }
        Text(stringResource(R.string.guide_progress, st.count), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted,
            modifier = Modifier.padding(bottom = 6.dp))
        for (step in GuideStep.entries) {
            val target = GuideNav.target(step, st, hasLockRow)
            GuideRow(step, st, hasLockRow, enabled = target != GuideTarget.NONE) { onOpen(target) }
        }
    }
}

@Composable
private fun GuideRow(step: GuideStep, st: GuideState, hasLockRow: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val pc = LocalPColors.current
    val done = st.isDone(step)
    val next = st.next == step
    val missing = step == GuideStep.READY && !done && st.healthMissing
    val (label, line) = when (step) {
        GuideStep.READY -> if (missing) R.string.guide_health_missing to R.string.guide_health_missing_desc else R.string.guide_ready to null
        GuideStep.TRY -> if (hasLockRow) R.string.guide_try to R.string.guide_try_desc else R.string.guide_try_old to null
        GuideStep.NUMBERS -> R.string.guide_numbers to R.string.guide_numbers_desc
        GuideStep.DAY -> R.string.guide_day to R.string.guide_day_desc
        GuideStep.PIN -> R.string.guide_pin to R.string.guide_pin_desc
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = if (next && line != null) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Done: a filled ink disc with a tick. Next: an ink ring. Later: a hairline ring. Missing permission: the warn ring.
        Box(
            Modifier.padding(top = if (next && line != null) 1.dp else 0.dp).size(24.dp).clip(CircleShape)
                .background(if (done) pc.ink else pc.surface)
                .border(if (done) 0.dp else if (next) 1.5.dp else 1.dp, when { done -> pc.ink; missing -> pc.warn; next -> pc.ink; else -> pc.hairline }, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (done) TickGlyph(pc.onInk, Modifier.size(13.dp))
            else if (missing) WarningGlyph(pc.warn, Modifier.size(13.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(label),
                style = if (next) MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.titleSmall,
                color = if (done) pc.inkMuted else pc.ink)
            if (next && line != null) Text(stringResource(line), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
        }
        if (!done) Chevron(back = false, color = pc.outline, modifier = Modifier.size(14.dp))
    }
}

/** The card while hidden: one row at the top of the child's settings page. Tapping it puts the card back on Home. */
@Composable
internal fun GuideHiddenRow(child: Child, guide: GuideUi, onShown: () -> Unit) {
    val st = GuideState.of(child, guide.flags(child.id))
    if (!st.showRow) return
    com.fire17.parentcontrol.parent.ui.ActionGroup {
        ValueRow(stringResource(R.string.guide_row, st.count), divider = false) { guide.show(child.id); onShown() }
    }
}

// ------------------------------------------------------------------------------------ the sheet (PSheet)

/**
 * A bottom sheet (§7 `PSheet`): an `ink` 40% scrim, a surface sliding up from the bottom edge (in 280 ms, out 200 ms),
 * 28 dp top corners, a 32 × 4 dp grab pill, and back closes it. Built from AnimatedVisibility, not Material's sheet.
 */
@Composable
internal fun PSheet(visible: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val pc = LocalPColors.current
    if (visible) BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(280)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().background(pc.ink.copy(alpha = 0.4f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
        }
        val top = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        AnimatedVisibility(visible, modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(280)) { it }, exit = slideOutVertically(tween(200)) { it }) {
            Column(
                Modifier.fillMaxWidth().clip(top).background(pc.surface).border(1.dp, pc.hairline, top)
                    .pointerInput(Unit) { detectTapGestures { } } // taps on the sheet never reach the scrim
                    .navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).width(32.dp).height(4.dp).clip(RoundedCornerShape(50)).background(pc.outline))
                content()
            }
        }
    }
}

/**
 * `A-guide-day`: what is open on a normal day. A mode row = the parent acting, through [tapMode] (Home's segment path),
 * then the sheet closes and G6 is ticked. "Leave it as it is" ticks G6 and sends nothing. "App by app" opens apps.
 */
@Composable
internal fun DaySheet(controller: ParentController, child: Child?, guide: GuideUi, actor: Actor, go: Go, onClose: () -> Unit) {
    // The last child shown stays in the sheet while it slides out.
    var last by remember { androidx.compose.runtime.mutableStateOf(child) }
    if (child != null) last = child
    PSheet(visible = child != null, onDismiss = onClose) {
        val c = last ?: return@PSheet
        val pc = LocalPColors.current
        val id = c.id
        val v2 = c.v2.isV2
        Text(stringResource(R.string.day_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
        if (c.known == null) Message(stringResource(R.string.child_no_state), Say.NOTE)
        else {
            val now = modeNow(c)
            val base = modeBase(c)
            Column(Modifier.fillMaxWidth().clip(com.fire17.parentcontrol.parent.ui.SheetShape).border(1.dp, pc.hairline, com.fire17.parentcontrol.parent.ui.SheetShape)) {
                Mode.entries.forEachIndexed { i, m ->
                    val isNow = m == now
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !actor.busy, role = Role.Button) {
                            onClose()
                            tapMode(controller, c, actor, go, m, onRouted = { guide.day(id) }, onDone = { guide.day(id) })
                        }.rowDivider(i < Mode.entries.lastIndex, pc.hairline).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(pc.box(m)), contentAlignment = Alignment.Center) {
                            ModeGlyph(m, pc.accent(m), Modifier.size(22.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(Words.mode(m)), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(Words.modeDesc(m)), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                            if (m == Mode.PARTIAL && base.allowlist.isEmpty())
                                Text(stringResource(R.string.day_partial_next), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                        }
                        if (isNow) Text(stringResource(R.string.mode_now), style = MaterialTheme.typography.labelMedium, color = pc.accent(m))
                    }
                }
            }
        }
        // Stacked: the two text actions do not fit side by side at 360 dp (seen in guide-2's picture: the second was cut).
        Column(Modifier.fillMaxWidth().offset(x = (-10).dp)) {
            PTextAction(stringResource(R.string.day_leave), onClick = { guide.day(id); onClose() }, style = MaterialTheme.typography.titleSmall)
            if (c.known != null) PTextAction(stringResource(R.string.day_app_by_app), style = MaterialTheme.typography.titleSmall, onClick = {
                guide.day(id); onClose(); go(Route(if (v2) Kind.APPS_TIME else Kind.APPS, id))
            })
        }
    }
}
