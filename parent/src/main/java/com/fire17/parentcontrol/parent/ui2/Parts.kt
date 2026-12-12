package com.fire17.parentcontrol.parent.ui2

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.ui.Chevron
import com.fire17.parentcontrol.parent.ui.ClockGlyph
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.ModeGlyph
import com.fire17.parentcontrol.parent.ui.ParentTheme
import com.fire17.parentcontrol.parent.ui.Words
import com.fire17.parentcontrol.parent.ui.rowDivider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * Parent v2 (PARENT-V2-DESIGN §5, §7): the parts the shell adds. Built from Design.kt's tokens; nothing
 * here changes the old screens. Glyphs are drawn like the existing ones: one stroke weight (~0.10 of the
 * size), round caps, no icon font.
 */

// ------------------------------------------------------------------------------------ theme

/**
 * The v2 theme = the existing one with ONE token change (§7): "waiting" stops sharing amber with "partial".
 * The old screens keep their amber; inside v2 every reader of `wait` / `waitBox` gets the blue.
 */
@Composable
internal fun ParentThemeV2(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    ParentTheme {
        val c = LocalPColors.current
        val v2 = if (dark) c.copy(wait = Color(0xFF8FBEFF), waitBox = Color(0xFF13263D))
        else c.copy(wait = Color(0xFF1D5FA6), waitBox = Color(0xFFE4EEFA))
        CompositionLocalProvider(LocalPColors provides v2, content = content)
    }
}

internal val TileShape = RoundedCornerShape(20.dp)

// ------------------------------------------------------------------------------------ actions behind the lock

/** One place that runs a change behind [AppLock.guard] and keeps "busy", the result and a lock failure. */
@Stable
internal class Actor(private val lock: AppLock, private val scope: CoroutineScope, private val onChanged: () -> Unit,
                     private val title: String, private val subtitle: String) {
    var busy by mutableStateOf(false)
    var result by mutableStateOf<NetResult?>(null)
    var lockError by mutableStateOf<String?>(null)

    fun run(action: suspend () -> NetResult) {
        lock.guard(title, subtitle, onFail = { lockError = it?.toString() }) {
            lockError = null
            busy = true
            scope.launch {
                result = action()
                busy = false
                onChanged()
            }
        }
    }
}

@Composable
internal fun rememberActor(lock: AppLock, onChanged: () -> Unit): Actor {
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.lock_title)
    val sub = stringResource(R.string.lock_subtitle_change)
    return remember(lock) { Actor(lock, scope, onChanged, title, sub) }
}

// ------------------------------------------------------------------------------------ glyphs

/** A house: a square with a roof line (the Home tab). */
@Composable
internal fun HouseGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        val p = Path().apply {
            moveTo(0.10f * s, 0.46f * s); lineTo(0.50f * s, 0.12f * s); lineTo(0.90f * s, 0.46f * s)
        }
        drawPath(p, color, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val body = Path().apply {
            moveTo(0.22f * s, 0.40f * s); lineTo(0.22f * s, 0.88f * s); lineTo(0.78f * s, 0.88f * s); lineTo(0.78f * s, 0.40f * s)
        }
        drawPath(body, color, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(0.50f * s, 0.88f * s), Offset(0.50f * s, 0.66f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

/** A calendar: a rounded rectangle, two ticks on top, one line across (the Rules tab, a routine). */
@Composable
internal fun CalendarGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        drawRoundRect(color, topLeft = Offset(0.12f * s, 0.20f * s), size = Size(0.76f * s, 0.68f * s),
            cornerRadius = CornerRadius(0.12f * s), style = Stroke(width = w))
        drawLine(color, Offset(0.34f * s, 0.10f * s), Offset(0.34f * s, 0.28f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(0.66f * s, 0.10f * s), Offset(0.66f * s, 0.28f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(0.14f * s, 0.42f * s), Offset(0.86f * s, 0.42f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

/** Three horizontal lines, each with a dot at a different place (the Settings tab). */
@Composable
internal fun SlidersGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        for ((y, x) in listOf(0.22f to 0.32f, 0.50f to 0.68f, 0.78f to 0.44f)) {
            drawLine(color, Offset(0.10f * s, y * s), Offset(0.90f * s, y * s), strokeWidth = w, cap = StrokeCap.Round)
            drawCircle(color, radius = 0.11f * s, center = Offset(x * s, y * s))
        }
    }
}

/** Refresh: an open circle with an arrow head. */
@Composable
internal fun RefreshGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        drawArc(color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(0.16f * s, 0.16f * s), size = Size(0.68f * s, 0.68f * s), style = Stroke(width = w, cap = StrokeCap.Round))
        val p = Path().apply { moveTo(0.60f * s, 0.10f * s); lineTo(0.70f * s, 0.24f * s); lineTo(0.54f * s, 0.30f * s) }
        drawPath(p, color, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** A plus: "connect another child's phone". */
@Composable
internal fun PlusGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.12f * s
        drawLine(color, Offset(0.5f * s, 0.18f * s), Offset(0.5f * s, 0.82f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(0.18f * s, 0.5f * s), Offset(0.82f * s, 0.5f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

/** A small tick (a selected segment). */
@Composable
internal fun TickGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val p = Path().apply { moveTo(0.14f * s, 0.54f * s); lineTo(0.40f * s, 0.78f * s); lineTo(0.88f * s, 0.24f * s) }
        drawPath(p, color, style = Stroke(width = 0.14f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

// ------------------------------------------------------------------------------------ tab bar (data)

/** The glyphs a tab can carry. A new tab picks one here (or adds one); the bar does not change. */
internal enum class TabGlyph { HOUSE, CALENDAR, SLIDERS }

/** A tab's root page; the shell maps it to a composable. */
internal enum class TabRoot { HOME, RULES, SETTINGS }

/**
 * One tab of the bottom bar. [id] is the place's stable id in notes/parent-v2-trees.json (`A-home` …);
 * [label] a string resource (Hebrew default + English). The bar is DATA (§7, §11.4): adding, removing or
 * reordering tabs is a change to [V2_TABS] only. Editing the dock is not built (the owner asked for it later).
 */
internal data class TabSpec(val id: String, val label: Int, val glyph: TabGlyph, val root: TabRoot)

/** The `tabs` list of parent-v2-trees.json, in its `order`. The first tab is home: back from any other tab goes to it. */
internal val V2_TABS: List<TabSpec> = listOf(
    TabSpec("A-home", R.string.v2_tab_home, TabGlyph.HOUSE, TabRoot.HOME),
    TabSpec("A-rules", R.string.v2_tab_rules, TabGlyph.CALENDAR, TabRoot.RULES),
    TabSpec("A-settings", R.string.v2_tab_settings, TabGlyph.SLIDERS, TabRoot.SETTINGS),
)

/** What the home tab's dot says while another tab is open: nothing, a request (ink), a problem (warn). */
internal enum class HomeDot { NONE, REQUEST, PROBLEM }

/**
 * The bottom bar (§5): 64 dp plus the navigation inset, one equal cell per tab in [tabs]. Selected = ink and a
 * 28 × 3 dp pill; others muted. [dots] = a dot per tab id (today only the home tab gets one).
 */
@Composable
internal fun PTabBar(tabs: List<TabSpec>, selected: String, dots: Map<String, HomeDot>, onTab: (TabSpec) -> Unit) {
    val c = LocalPColors.current
    Row(
        Modifier.fillMaxWidth().background(c.surface)
            .drawBehind { drawLine(c.hairline, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx()) }
            .navigationBarsPadding().height(64.dp),
    ) {
        for (t in tabs) {
            val sel = t.id == selected
            val tint = if (sel) c.ink else c.inkMuted
            val dot = dots[t.id] ?: HomeDot.NONE
            Column(
                Modifier.weight(1f).heightIn(min = 64.dp).clickable(role = Role.Tab) { onTab(t) }.padding(top = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box {
                    when (t.glyph) {
                        TabGlyph.HOUSE -> HouseGlyph(tint, Modifier.size(22.dp))
                        TabGlyph.CALENDAR -> CalendarGlyph(tint, Modifier.size(22.dp))
                        TabGlyph.SLIDERS -> SlidersGlyph(tint, Modifier.size(22.dp))
                    }
                    if (!sel && dot != HomeDot.NONE) {
                        Box(Modifier.align(Alignment.TopEnd).padding(start = 18.dp).size(8.dp).clip(CircleShape)
                            .background(if (dot == HomeDot.PROBLEM) c.warn else c.ink))
                    }
                }
                Text(stringResource(t.label), style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
                Box(Modifier.width(28.dp).height(3.dp).clip(RoundedCornerShape(50)).background(if (sel) c.ink else Color.Transparent))
            }
        }
    }
}

// ------------------------------------------------------------------------------------ child chips

/** One child in the chip row: its mode, its name, and whether a change of its waits. */
internal data class ChipItem(val id: String, val name: String, val mode: Mode?, val waiting: Boolean)

/** The child chips (only with two or more children): a scrolling row of pills, then "+". */
@Composable
internal fun ChildChips(items: List<ChipItem>, selected: String?, onSelect: (String) -> Unit, onAdd: () -> Unit) {
    val c = LocalPColors.current
    val pill = RoundedCornerShape(50)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        for (item in items) {
            val sel = item.id == selected
            Row(
                Modifier.heightIn(min = 40.dp).clip(pill).background(if (sel) c.ink else c.surface)
                    .border(1.dp, if (sel) c.ink else c.hairline, pill)
                    .clickable(role = Role.Tab) { onSelect(item.id) }.padding(start = 6.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(c.box(item.mode)), contentAlignment = Alignment.Center) {
                    if (item.mode != null) ModeGlyph(item.mode, c.accent(item.mode), Modifier.size(16.dp))
                }
                Text(item.name, style = MaterialTheme.typography.titleSmall, color = if (sel) c.onInk else c.ink, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 8.dp))
                if (item.waiting) ClockGlyph(c.wait, Modifier.size(15.dp))
            }
        }
        Box(
            Modifier.size(40.dp).clip(pill).border(1.dp, c.hairline, pill).background(c.surface).clickable(role = Role.Button, onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) { PlusGlyph(c.ink, Modifier.size(16.dp)) }
    }
}

// ------------------------------------------------------------------------------------ mode segments

/**
 * The three modes as segments in the state card (§5.1): selected = the mode's box, accent edge, tick; waiting = clock.
 * [inForce] = the normal day is what the headline says now. While a one-time lock or a routine is the headline the
 * selected segment keeps its colour and tick (the day the phone returns to) but is NOT labelled "now".
 */
@Composable
internal fun ModeSegments(now: Mode?, waiting: Mode?, enabled: Boolean, inForce: Boolean = true, onTap: (Mode) -> Unit) {
    val c = LocalPColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (m in Mode.entries) {
            val isNow = m == now
            val isWaiting = m == waiting && !isNow
            val fill by animateColorAsState(if (isNow) c.box(m) else c.surface, tween(420), label = "seg")
            val edge = when { isNow -> c.accent(m); isWaiting -> c.wait; else -> c.hairline }
            Column(
                Modifier.weight(1f).heightIn(min = 64.dp).clip(TileShape).background(fill)
                    .border(if (isNow || isWaiting) 1.5.dp else 1.dp, edge, TileShape)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onTap(m) }
                    .padding(horizontal = 6.dp, vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    ModeGlyph(m, c.accent(m), Modifier.size(20.dp))
                    if (isNow) TickGlyph(c.accent(m), Modifier.size(13.dp))
                    if (isWaiting) ClockGlyph(c.wait, Modifier.size(14.dp))
                }
                Text(stringResource(Words.mode(m)), style = MaterialTheme.typography.titleSmall, color = c.ink, maxLines = 1)
                if ((isNow && inForce) || isWaiting) Text(stringResource(if (isNow) R.string.mode_now else R.string.mode_waiting),
                    style = MaterialTheme.typography.labelSmall, color = if (isNow) c.accent(m) else c.wait, maxLines = 1)
            }
        }
    }
}

// ------------------------------------------------------------------------------------ rows

/** [com.fire17.parentcontrol.parent.ui.ActionRow] with an optional leading part and a muted value at its end. */
@Composable
internal fun ValueRow(
    label: String,
    value: String? = null,
    danger: Boolean = false,
    divider: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = LocalPColors.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).rowDivider(divider, c.hairline)
            .heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (danger) c.warn else c.ink, modifier = Modifier.weight(1f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (value != null) Text(value, style = MaterialTheme.typography.bodySmall, color = c.inkMuted, maxLines = 1)
        Chevron(back = false, color = if (danger) c.warn else c.outline, modifier = Modifier.size(16.dp))
    }
}

/** A plain line inside a group (a version), no tap. */
@Composable
internal fun InfoRow(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp))
}

/** A count in words with the language's plural forms (Hebrew: one / two / many). */
@Composable
internal fun plural(id: Int, n: Int): String = androidx.compose.ui.platform.LocalContext.current.resources.getQuantityString(id, n, n)
