package com.fire17.parentcontrol.parent.ui2

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Weekly
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.BarKind
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.ClockNote
import com.fire17.parentcontrol.parent.logic.DayPart
import com.fire17.parentcontrol.parent.logic.DaySummary
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RoutineRef
import com.fire17.parentcontrol.parent.logic.RulesRootState
import com.fire17.parentcontrol.parent.logic.RulesSupport
import com.fire17.parentcontrol.parent.logic.RulesWaiting
import com.fire17.parentcontrol.parent.logic.WaitPlace
import com.fire17.parentcontrol.parent.logic.WeekStrip
import com.fire17.parentcontrol.parent.logic.WeekStripView
import com.fire17.parentcontrol.parent.logic.WeeklyEdit
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.ui.ActionGroup
import com.fire17.parentcontrol.parent.ui.ActionRow
import com.fire17.parentcontrol.parent.ui.Chevron
import com.fire17.parentcontrol.parent.ui.ClockGlyph
import com.fire17.parentcontrol.parent.ui.HourglassGlyph
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.ModeGlyph
import com.fire17.parentcontrol.parent.ui.PTextAction
import com.fire17.parentcontrol.parent.ui.PadlockGlyph
import com.fire17.parentcontrol.parent.ui.PageTitle
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.SectionLabel
import com.fire17.parentcontrol.parent.ui.Tone
import com.fire17.parentcontrol.parent.ui.ToneCard
import com.fire17.parentcontrol.parent.ui.WEEKLY_NEW
import com.fire17.parentcontrol.parent.ui.WeeklyWords
import com.fire17.parentcontrol.parent.ui.Words
import com.fire17.parentcontrol.parent.ui.rowDivider
import com.fire17.parentcontrol.core.RulesLimits

/*
 * The Rules tab's root (PARENT-V2-DESIGN §5.2, slice 4, first half): the normal day in two lines with its door
 * (apps and time), and the week: the strip, its legend, the routines, "add a routine". Every decision is in
 * logic/RulesRoot.kt (tested); this file only draws it. Every tap opens an EXISTING page (apps and time, the
 * routine editor, the v1 apps list, the update page) or calls what Home already calls (cancel a waiting change,
 * the conflict card's actions): nothing new is ever sent to the child's phone from here.
 */

@Composable
internal fun RulesTab(controller: ParentController, lock: AppLock, onChanged: () -> Unit, child: Child?, onSelect: (String) -> Unit, go: Go) {
    val vault by controller.vault.collectAsState()
    val actor = rememberActor(lock, onChanged)
    TabPage {
        if (child != null && vault.children.size >= 2) ChildChips(chips(vault), child.id, onSelect, onAdd = { go(Route(Kind.CONNECT)) })
        PageTitle(stringResource(R.string.v2_rules_title))
        when (RulesRootState.of(child)) {
            RulesRootState.EMPTY -> Message(stringResource(R.string.v2_rules_empty), Say.NOTE)
            RulesRootState.NO_STATE -> Message(stringResource(R.string.child_no_state), Say.NOTE)
            RulesRootState.OLDER -> OlderRules(child!!, go)
            RulesRootState.V2 -> V2Rules(controller, child!!, actor, go)
        }
    }
}

@Composable
private fun V2Rules(controller: ParentController, child: Child, actor: Actor, go: Go) {
    val id = child.id
    val known = child.v2.known ?: return
    val rules = known.rules
    val pending = child.v2.pending
    val waitAt = pending?.let { RulesWaiting.place(rules, it.draft) }

    // A problem that lasts (another parent saved first, …): the same card as Home's, on top (§6 rule 4).
    RulesNoticeCard(controller, child, actor)
    actor.lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
    actor.result?.takeIf { it !in QUIET_RESULTS }?.let { Message(stringResource(Words.result(it)), Say.PROBLEM) }

    // R2–R4: the normal day.
    SectionLabel(stringResource(R.string.rn_normal_day))
    SummaryCard(DaySummary.of(PassiveRules.of(rules))) { go(Route(Kind.APPS_TIME, id)) }
    if (waitAt == WaitPlace.DAY) WaitLine(R.string.rn_pending_rules, pending.blocked) { controller.cancelRulesPending(id) }

    // R5–R8: the week.
    SectionLabel(stringResource(R.string.wk_title))
    val ws = WeeklyEdit.sorted(rules.weekly)
    ActionGroup {
        if (ws.isEmpty()) {
            Message(stringResource(R.string.wk_none), Say.NOTE, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp))
        } else {
            Column(Modifier.fillMaxWidth().rowDivider(true, LocalPColors.current.hairline).padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WeekStripCanvas(WeekStrip.of(rules, controller.now()))
                StripLegend(Modifier.padding(horizontal = 4.dp))
            }
            ws.forEach { w -> RoutineLine(w, divider = true) { go(Route(Kind.ROUTINE, RoutineRef.encode(id, w.id))) } }
        }
        if (WeeklyEdit.canAdd(PassiveRules.of(rules))) ActionRow(stringResource(R.string.wk_add), divider = false) {
            go(Route(Kind.ROUTINE, RoutineRef.encode(id, WEEKLY_NEW)))
        } else Message(stringResource(R.string.wk_max, RulesLimits.MAX_WEEKLY), Say.NOTE, Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
    }
    if (waitAt == WaitPlace.WEEK) WaitLine(R.string.wk_pending, pending.blocked) { controller.cancelRulesPending(id) }
    if (ClockNote.show(known.timeOk, rules)) Message(stringResource(R.string.rn_time_not_trusted), Say.NOTE)
}

/** An older kid app: R3 is one door into the v1 apps list, and the week is replaced by the update line. */
@Composable
private fun OlderRules(child: Child, go: Go) {
    ActionGroup { ValueRow(stringResource(R.string.action_apps), divider = false) { go(Route(Kind.APPS, child.id)) } }
    if (child.v2.support == RulesSupport.V1_ONLY) {
        SectionLabel(stringResource(R.string.wk_title))
        ChevronLine(stringResource(R.string.v2_kid_app_old)) { go(Route(Kind.INSTALL_UPDATE, child.id)) }
    }
}

// ------------------------------------------------------------------------------------ R3 + R4

@Composable
private fun SummaryCard(s: DaySummary, onOpen: () -> Unit) {
    val pc = LocalPColors.current
    val name = s.mode?.let { stringResource(Words.mode(it)) } ?: stringResource(R.string.v2_custom_day)
    val others = stringResource(if (s.othersLocked) R.string.wk_sum_others_locked else R.string.wk_sum_others_open)
    val parts = s.parts.map { (p, n) -> partText(p, n) }
    ActionGroup {
        Row(Modifier.fillMaxWidth().rowDivider(true, pc.hairline).padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(pc.box(s.mode)), contentAlignment = Alignment.Center) {
                val m = s.mode
                if (m != null) ModeGlyph(m, pc.accent(m), Modifier.size(20.dp)) else PadlockGlyph(true, pc.ink, Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("$name · $others", style = MaterialTheme.typography.titleSmall, color = pc.ink)
                if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
            }
        }
        ValueRow(stringResource(R.string.rn_action_apps_time), divider = false,
            leading = { HourglassGlyph(pc.ink, Modifier.size(20.dp)) }, onClick = onOpen)
    }
}

@Composable
private fun partText(p: DayPart, n: Int): String = when (p) {
    DayPart.OPEN -> if (n == 1) stringResource(R.string.wk_sum_open_one) else stringResource(R.string.wk_sum_open, n)
    DayPart.LOCKED -> if (n == 1) stringResource(R.string.wk_sum_locked_one) else stringResource(R.string.wk_sum_locked, n)
    DayPart.TIMED -> plural(R.plurals.v2_rules_timed, n)
    DayPart.TIMED_APPS -> plural(R.plurals.v2_rules_timed_apps, n)
}

/** The waiting change, where it was made, with "cancel the change" (the same call as Home's waiting strip). */
@Composable
private fun WaitLine(text: Int, blocked: Boolean, onCancel: () -> Unit) {
    val pc = LocalPColors.current
    ToneCard(Tone.WAIT) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ClockGlyph(pc.wait, Modifier.padding(top = 6.dp).size(20.dp))
            Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(text), style = MaterialTheme.typography.titleSmall, color = pc.wait)
                if (blocked) Message(stringResource(R.string.pending_blocked), Say.PROBLEM)
                PTextAction(stringResource(R.string.pending_cancel), onClick = onCancel, modifier = Modifier.offset(x = (-10).dp))
            }
        }
    }
}

// ------------------------------------------------------------------------------------ R6: the week strip

private val STRIP_ROW = 16.dp
private val STRIP_GAP = 4.dp
private val STRIP_DAY_COL = 24.dp
private val STRIP_AXIS = 18.dp

/**
 * The week in one picture (§5.2 R6), drawn from [WeekStripView] alone: seven rows (Sunday first), 24 hours each.
 * A solid ink bar locks, an outlined one only opens; a 1 dp ink line marks this phone's present day and hour.
 * Hours run from the reading side: left to right in English, right to left in Hebrew (the day letters stay at the
 * start, the clock digits stay digits). A bar that runs on past midnight has square corners there. Tapping does nothing.
 */
@Composable
internal fun WeekStripCanvas(view: WeekStripView, modifier: Modifier = Modifier) {
    val pc = LocalPColors.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val tm = rememberTextMeasurer()
    val letters = WeekStrip.ROWS.map { stringResource(WeeklyWords.day(it)) }
    val dayStyle = MaterialTheme.typography.labelSmall.copy(color = pc.inkMuted)
    val desc = stringResource(R.string.v2_rules_strip_desc)
    Canvas(modifier.fillMaxWidth().height(STRIP_ROW * 7 + STRIP_GAP * 6 + STRIP_AXIS).semantics { contentDescription = desc }) {
        val rowH = STRIP_ROW.toPx()
        val gap = STRIP_GAP.toPx()
        val col = STRIP_DAY_COL.toPx()
        val r4 = 4.dp.toPx()
        val left = if (rtl) 0f else col
        val w = size.width - col
        val rowsBottom = 7 * rowH + 6 * gap
        fun x(f: Float) = if (rtl) left + w * (1f - f) else left + w * f
        fun top(row: Int) = row * (rowH + gap)

        // Day letters and the empty tracks.
        for (r in 0 until 7) {
            val t = tm.measure(letters[r], dayStyle)
            val cx = if (rtl) size.width - col / 2 else col / 2
            drawText(t, topLeft = Offset(cx - t.size.width / 2f, top(r) + (rowH - t.size.height) / 2f))
            drawRoundRect(pc.surfaceAlt, topLeft = Offset(left, top(r)), size = Size(w, rowH), cornerRadius = CornerRadius(r4))
        }
        // Quarter-day guides (06, 12, 18).
        for (q in 1..3) {
            val gx = x(q / 4f)
            drawLine(pc.hairline, Offset(gx, 0f), Offset(gx, rowsBottom), strokeWidth = 1.dp.toPx())
        }
        // The routines. Outlined first, so a solid bar at the same place is on top (the order comes from WeekStrip.bars).
        val stroke = 1.5.dp.toPx()
        for (b in view.bars) {
            val a = x(b.start); val c = x(b.end)
            val l = minOf(a, c)
            val r = maxOf(maxOf(a, c), l + 2.dp.toPx())
            // Square where the routine runs on past midnight (its 0 or 24 end), round everywhere else.
            val leftEdge = if (rtl) b.continues else b.continued
            val rightEdge = if (rtl) b.continued else b.continues
            val y = top(b.row)
            fun shape(inset: Float): Path {
                val rl = if (leftEdge) CornerRadius.Zero else CornerRadius(r4)
                val rr = if (rightEdge) CornerRadius.Zero else CornerRadius(r4)
                return Path().apply {
                    addRoundRect(RoundRect(l + inset, y + inset, r - inset, y + rowH - inset,
                        topLeftCornerRadius = rl, topRightCornerRadius = rr, bottomRightCornerRadius = rr, bottomLeftCornerRadius = rl))
                }
            }
            if (b.kind == BarKind.SOLID) drawPath(shape(0f), pc.ink)
            else {
                drawPath(shape(0f), pc.surface)
                drawPath(shape(stroke / 2f), pc.ink, style = Stroke(width = stroke))
            }
        }
        // Now: a 1 dp ink line through the present row, a little past its edges, with a dot on top.
        view.now?.let { n ->
            val nx = x(n.at)
            val y = top(n.row)
            drawLine(pc.ink, Offset(nx, y - 3.dp.toPx()), Offset(nx, y + rowH + 3.dp.toPx()), strokeWidth = 1.dp.toPx())
            drawCircle(pc.ink, radius = 2.5.dp.toPx(), center = Offset(nx, y - 3.dp.toPx()))
        }
        // The hours under the strip: 0 6 12 18 24, kept inside the hours area.
        for (q in 0..4) {
            val t = tm.measure("${q * 6}", dayStyle)
            val cx = x(q / 4f)
            val tx = (cx - t.size.width / 2f).coerceIn(left, left + w - t.size.width)
            drawText(t, topLeft = Offset(tx, rowsBottom + 3.dp.toPx()))
        }
    }
}

/** "Solid bar: locks · Outlined bar: opens", each with its own small bar. */
@Composable
private fun StripLegend(modifier: Modifier = Modifier) {
    val pc = LocalPColors.current
    val small = RoundedCornerShape(3.dp)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(18.dp).height(9.dp).clip(small).background(pc.ink))
        Text(stringResource(R.string.v2_rules_legend_solid), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
        Box(Modifier.padding(start = 8.dp).width(18.dp).height(9.dp).clip(small).background(pc.surface).border(1.5.dp, pc.ink, small))
        Text(stringResource(R.string.v2_rules_legend_outlined), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
    }
}

// ------------------------------------------------------------------------------------ R7: a routine

/**
 * One routine, as the existing row of the weekly screen (name; days · hours; what it changes), with the small bar
 * of its kind before the name so a row and its bars in the strip are read as one thing. Opens the existing editor.
 */
@Composable
private fun RoutineLine(w: Weekly, divider: Boolean, onClick: () -> Unit) {
    val pc = LocalPColors.current
    val small = RoundedCornerShape(3.dp)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).rowDivider(divider, pc.hairline, inset = 20)
            .heightIn(min = 68.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val solid = WeekStrip.kind(w.change) == BarKind.SOLID
                Box(Modifier.width(14.dp).height(8.dp).clip(small).background(if (solid) pc.ink else pc.surface)
                    .let { if (solid) it else it.border(1.5.dp, pc.ink, small) })
                Text(w.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ClockGlyph(pc.inkMuted, Modifier.size(14.dp))
                Text(WeeklyWords.days(w.days) + " · " + WeeklyWords.range(w.from, w.to), style = MaterialTheme.typography.bodySmall,
                    color = pc.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(WeeklyWords.summary(w.change), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Chevron(back = false, color = pc.outline, modifier = Modifier.size(16.dp))
    }
}
