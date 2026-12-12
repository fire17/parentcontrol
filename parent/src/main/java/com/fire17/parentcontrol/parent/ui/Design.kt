package com.fire17.parentcontrol.parent.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fire17.parentcontrol.core.Mode
import kotlin.math.cos
import kotlin.math.sin

/*
 * The parent app's design system (0.2.0). One place for every visual decision.
 *
 * The world: a quiet instrument. Ink on warm bone in daylight, bone on deep ink at night (it
 * follows the phone's setting). Nothing is coloured except the three modes, so colour always
 * means "this is what the child's phone is doing": green-teal = מלא, amber = חלקי, violet = מוגבל,
 * the same three hues the child sees on their own phone. Each mode also has its own glyph (sun,
 * half disc, moon), so a state is never told by colour alone.
 *
 * A different look later = change the values here; the screens do not move.
 */

@Immutable
internal data class PColors(
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val ink: Color,
    val onInk: Color,
    val inkMuted: Color,
    val hairline: Color,
    val outline: Color,
    val full: Color,
    val fullBox: Color,
    val partial: Color,
    val partialBox: Color,
    val limited: Color,
    val limitedBox: Color,
    /** Glyph colour on a filled mode disc. */
    val onMode: Color,
    val warn: Color,
    val warnBox: Color,
    val wait: Color,
    val waitBox: Color,
) {
    fun accent(m: Mode?): Color = when (m) {
        Mode.FULL -> full
        Mode.PARTIAL -> partial
        Mode.LIMITED -> limited
        null -> inkMuted
    }

    fun box(m: Mode?): Color = when (m) {
        Mode.FULL -> fullBox
        Mode.PARTIAL -> partialBox
        Mode.LIMITED -> limitedBox
        null -> surfaceAlt
    }
}

private val LightColors = PColors(
    bg = Color(0xFFF4F2EC), surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFEBE8E0),
    ink = Color(0xFF14161B), onInk = Color(0xFFF7F6F2), inkMuted = Color(0xFF575B66),
    hairline = Color(0xFFE0DCD2), outline = Color(0xFF8A8477),
    full = Color(0xFF0B7A5E), fullBox = Color(0xFFDCF2E9),
    partial = Color(0xFF9A5C00), partialBox = Color(0xFFFBEBC9),
    limited = Color(0xFF5B3FD1), limitedBox = Color(0xFFE7E1FB),
    onMode = Color(0xFFFFFFFF),
    warn = Color(0xFFB3261E), warnBox = Color(0xFFFBE5E2),
    wait = Color(0xFF8A5A00), waitBox = Color(0xFFFFF1D6),
)

private val DarkColors = PColors(
    bg = Color(0xFF0C0E13), surface = Color(0xFF151821), surfaceAlt = Color(0xFF1D212E),
    ink = Color(0xFFF2F3F7), onInk = Color(0xFF0C0E13), inkMuted = Color(0xFFA5AABA),
    hairline = Color(0xFF272B3A), outline = Color(0xFF6B7188),
    full = Color(0xFF4FD6B0), fullBox = Color(0xFF10302A),
    partial = Color(0xFFF4C35B), partialBox = Color(0xFF33270C),
    limited = Color(0xFFB5A4FF), limitedBox = Color(0xFF221C40),
    onMode = Color(0xFF0C0E13),
    warn = Color(0xFFFFB4AB), warnBox = Color(0xFF3A1512),
    wait = Color(0xFFF4C35B), waitBox = Color(0xFF33270C),
)

internal val LocalPColors = staticCompositionLocalOf { LightColors }

/** Problem colour, readable on every surface of the current theme. */
internal val Warn: Color
    @Composable @ReadOnlyComposable get() = LocalPColors.current.warn

/** "Waiting" colour (a change the child's phone has not confirmed yet). */
internal val Wait: Color
    @Composable @ReadOnlyComposable get() = LocalPColors.current.wait

private val Sans = FontFamily.SansSerif

private val PType = Typography(
    headlineLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp),
    headlineSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 23.sp),
    titleSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    labelMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
)

private val PShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ParentTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) DarkColors else LightColors
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.ink, onPrimary = c.onInk, primaryContainer = c.surfaceAlt, onPrimaryContainer = c.ink,
            secondary = c.ink, onSecondary = c.onInk, secondaryContainer = c.surfaceAlt, onSecondaryContainer = c.ink,
            tertiary = c.limited, onTertiary = c.onMode,
            background = c.bg, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
            surfaceVariant = c.surfaceAlt, onSurfaceVariant = c.inkMuted,
            surfaceContainerLowest = c.bg, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
            surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surfaceAlt,
            outline = c.outline, outlineVariant = c.hairline,
            error = c.warn, onError = c.onInk, errorContainer = c.warnBox, onErrorContainer = c.warn,
        )
    } else {
        lightColorScheme(
            primary = c.ink, onPrimary = c.onInk, primaryContainer = c.surfaceAlt, onPrimaryContainer = c.ink,
            secondary = c.ink, onSecondary = c.onInk, secondaryContainer = c.surfaceAlt, onSecondaryContainer = c.ink,
            tertiary = c.limited, onTertiary = c.onMode,
            background = c.bg, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
            surfaceVariant = c.surfaceAlt, onSurfaceVariant = c.inkMuted,
            surfaceContainerLowest = c.surface, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
            surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surfaceAlt,
            outline = c.outline, outlineVariant = c.hairline,
            error = c.warn, onError = c.onInk, errorContainer = c.warnBox, onErrorContainer = c.warn,
        )
    }
    CompositionLocalProvider(LocalPColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = PType, shapes = PShapes, content = content)
    }
}

// ------------------------------------------------------------------------------------ layout

/** Every sheet (cards, groups, lists) shares one corner, so the screen reads as one family. */
internal val SheetShape = RoundedCornerShape(24.dp)

/** Screen padding for a screen that manages its own scrolling (the apps list). */
internal fun Modifier.pagePadding(): Modifier = safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp)

/** A scrolling page: safe-area insets, wide gutters, an even vertical rhythm. */
@Composable
internal fun Page(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) { content() }
}

@Composable
internal fun BackRow(onBack: () -> Unit) {
    val c = LocalPColors.current
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onBack).heightIn(min = 48.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Chevron(back = true, color = c.inkMuted, modifier = Modifier.size(18.dp))
        Text(stringResource(com.fire17.parentcontrol.parent.R.string.button_back), style = MaterialTheme.typography.labelLarge, color = c.inkMuted)
    }
}

@Composable
internal fun Busy(text: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalPColors.current.inkMuted)
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = LocalPColors.current.inkMuted)
    }
}

// ------------------------------------------------------------------------------------ buttons

@Composable
internal fun PButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 54.dp),
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
        content = content,
    )
}

@Composable
internal fun PQuietButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 50.dp),
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, LocalPColors.current.outline),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        content = content,
    )
}

// ------------------------------------------------------------------------------------ cards

internal enum class Tone { PLAIN, WAIT, WARN }

/** A quiet container. PLAIN is a white sheet with a hairline; WAIT and WARN are tinted. */
@Composable
internal fun ToneCard(tone: Tone, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalPColors.current
    val shape = SheetShape
    val fill = when (tone) {
        Tone.PLAIN -> c.surface
        Tone.WAIT -> c.waitBox
        Tone.WARN -> c.warnBox
    }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(fill)
            .then(if (tone == Tone.PLAIN) Modifier.border(1.dp, c.hairline, shape) else Modifier)
            .padding(6.dp),
        content = content,
    )
}

/**
 * One of the three choices on a child's screen. The mode in force is filled with its own colour
 * and marked with a solid disc; the others are quiet sheets. Warnings sit on the card they concern.
 */
@Composable
internal fun ModeCard(
    mode: Mode,
    title: String,
    description: String,
    stateLabel: String?,
    isNow: Boolean,
    isWaiting: Boolean,
    warnings: List<String>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalPColors.current
    val accent = c.accent(mode)
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.975f else 1f, spring(stiffness = 700f), label = "press")
    val fill by animateColorAsState(if (isNow) c.box(mode) else c.surface, tween(420), label = "fill")
    val edge by animateColorAsState(if (isNow) accent else if (isWaiting) c.wait else c.hairline, tween(420), label = "edge")
    val disc by animateColorAsState(if (isNow) accent else c.box(mode), tween(420), label = "disc")
    val shape = SheetShape
    Column(
        Modifier.fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.55f }
            .clip(shape).background(fill).border(if (isNow) 1.5.dp else 1.dp, edge, shape)
            .clickable(interactionSource = src, indication = LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(54.dp).clip(CircleShape).background(disc), contentAlignment = Alignment.Center) {
                ModeGlyph(mode, if (isNow) c.onMode else accent, Modifier.size(28.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (stateLabel != null) StatePill(stateLabel, filled = isNow, color = if (isNow) accent else c.wait)
                }
                Text(description, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            }
        }
        // A warning is loud only on the mode that is in force or on its way; on the others it is a
        // quiet note, so the screen has one place that asks for attention, not three.
        for (w in warnings) WarningLine(w, quiet = !isNow && !isWaiting)
    }
}

@Composable
private fun StatePill(text: String, filled: Boolean, color: Color) {
    val c = LocalPColors.current
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape)
            .then(if (filled) Modifier.background(color) else Modifier.border(1.dp, color, shape))
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (filled) c.onMode else color, maxLines = 1)
    }
}

@Composable
internal fun WarningLine(text: String, quiet: Boolean = false) {
    val c = LocalPColors.current
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WarningGlyph(if (quiet) c.outline else c.warn, Modifier.padding(top = 1.dp).size(17.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (quiet) c.inkMuted else c.ink)
    }
}

/** A child on the home screen: who, what their phone is doing now, and anything that needs you. */
@Composable
internal fun ChildCard(
    name: String,
    mode: Mode?,
    modeLabel: String?,
    line: String,
    pending: String?,
    notice: String?,
    onClick: () -> Unit,
) {
    val c = LocalPColors.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, spring(stiffness = 700f), label = "press")
    val shape = SheetShape
    Column(
        Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(c.surface).border(1.dp, c.hairline, shape)
            .clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(54.dp).clip(CircleShape).background(c.box(mode)), contentAlignment = Alignment.Center) {
                if (mode != null) ModeGlyph(mode, c.accent(mode), Modifier.size(28.dp))
                else DotGlyph(c.inkMuted, Modifier.size(10.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (modeLabel != null) Text(modeLabel, style = MaterialTheme.typography.titleSmall, color = c.accent(mode))
                Text(line, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            }
            Chevron(back = false, color = c.outline, modifier = Modifier.size(18.dp))
        }
        if (pending != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ClockGlyph(c.wait, Modifier.size(16.dp))
                Text(pending, style = MaterialTheme.typography.bodySmall, color = c.wait)
            }
        }
        if (notice != null) WarningLine(notice)
    }
}

/** A grouped list of actions (one sheet, hairlines between rows). */
@Composable
internal fun ActionGroup(content: @Composable ColumnScope.() -> Unit) {
    val c = LocalPColors.current
    Column(Modifier.fillMaxWidth().clip(SheetShape).background(c.surface).border(1.dp, c.hairline, SheetShape), content = content)
}

@Composable
internal fun ActionRow(label: String, danger: Boolean = false, divider: Boolean = true, onClick: () -> Unit) {
    val c = LocalPColors.current
    val line = c.hairline
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 58.dp)
            .drawBehind {
                if (divider) {
                    val y = size.height - 0.5.dp.toPx()
                    drawLine(line, Offset(20.dp.toPx(), y), Offset(size.width - 20.dp.toPx(), y), strokeWidth = 1.dp.toPx())
                }
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (danger) c.warn else c.ink, modifier = Modifier.weight(1f))
        Chevron(back = false, color = if (danger) c.warn else c.outline, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun EmptyState(text: String) {
    val c = LocalPColors.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BrandMark()
        Text(text, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted)
    }
}

/** The app's mark: a shield, ink on bone or bone on ink. */
@Composable
internal fun BrandMark() {
    val c = LocalPColors.current
    Box(Modifier.size(68.dp).clip(RoundedCornerShape(22.dp)).background(c.ink), contentAlignment = Alignment.Center) {
        val fg = c.onInk
        Canvas(Modifier.size(34.dp)) {
            val s = size.minDimension
            val p = Path().apply {
                moveTo(0.50f * s, 0.08f * s)
                lineTo(0.86f * s, 0.22f * s)
                lineTo(0.86f * s, 0.50f * s)
                cubicTo(0.86f * s, 0.72f * s, 0.70f * s, 0.86f * s, 0.50f * s, 0.94f * s)
                cubicTo(0.30f * s, 0.86f * s, 0.14f * s, 0.72f * s, 0.14f * s, 0.50f * s)
                lineTo(0.14f * s, 0.22f * s)
                close()
            }
            drawPath(p, fg, style = Stroke(width = 0.085f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(fg, radius = 0.075f * s, center = Offset(0.50f * s, 0.50f * s))
        }
    }
}

// ------------------------------------------------------------------------------------ drawn glyphs

/** Sun = מלא, half disc = חלקי, moon = מוגבל. One stroke weight, drawn, no icon font. */
@Composable
internal fun ModeGlyph(mode: Mode, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val center = Offset(size.width / 2f, size.height / 2f)
        val w = 0.085f * s
        when (mode) {
            Mode.FULL -> {
                drawCircle(color, radius = 0.20f * s, center = center)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val dx = cos(a).toFloat()
                    val dy = sin(a).toFloat()
                    drawLine(
                        color,
                        Offset(center.x + dx * 0.33f * s, center.y + dy * 0.33f * s),
                        Offset(center.x + dx * 0.46f * s, center.y + dy * 0.46f * s),
                        strokeWidth = w, cap = StrokeCap.Round,
                    )
                }
            }
            Mode.PARTIAL -> {
                val r = 0.38f * s
                drawCircle(color, radius = r, center = center, style = Stroke(width = w))
                drawArc(
                    color, startAngle = 90f, sweepAngle = 180f, useCenter = true,
                    topLeft = Offset(center.x - r, center.y - r), size = Size(r * 2f, r * 2f),
                )
            }
            Mode.LIMITED -> {
                val r = 0.40f * s
                val full = Path().apply { addOval(Rect(center.x - r, center.y - r, center.x + r, center.y + r)) }
                val cx = center.x + 0.17f * s
                val cy = center.y - 0.12f * s
                val r2 = 0.33f * s
                val bite = Path().apply { addOval(Rect(cx - r2, cy - r2, cx + r2, cy + r2)) }
                drawPath(Path.combine(PathOperation.Difference, full, bite), color)
            }
        }
    }
}

@Composable
internal fun Chevron(back: Boolean, color: Color, modifier: Modifier = Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // "Back" points to where the screen came from: left in left-to-right, right in Hebrew.
    val pointsLeft = back != rtl
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.12f * s
        val tipX = if (pointsLeft) 0.34f * s else 0.66f * s
        val tailX = if (pointsLeft) 0.64f * s else 0.36f * s
        drawLine(color, Offset(tailX, 0.18f * s), Offset(tipX, 0.50f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(tipX, 0.50f * s), Offset(tailX, 0.82f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

@Composable
internal fun WarningGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        val tri = Path().apply {
            moveTo(0.50f * s, 0.12f * s)
            lineTo(0.92f * s, 0.86f * s)
            lineTo(0.08f * s, 0.86f * s)
            close()
        }
        drawPath(tri, color, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(0.50f * s, 0.40f * s), Offset(0.50f * s, 0.60f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawCircle(color, radius = 0.055f * s, center = Offset(0.50f * s, 0.74f * s))
    }
}

@Composable
internal fun DotGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) { drawCircle(color) }
}

/** The app's shield as a small line glyph (protection level). */
@Composable
internal fun ShieldGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val p = Path().apply {
            moveTo(0.50f * s, 0.08f * s)
            lineTo(0.86f * s, 0.22f * s)
            lineTo(0.86f * s, 0.50f * s)
            cubicTo(0.86f * s, 0.72f * s, 0.70f * s, 0.86f * s, 0.50f * s, 0.94f * s)
            cubicTo(0.30f * s, 0.86f * s, 0.14f * s, 0.72f * s, 0.14f * s, 0.50f * s)
            lineTo(0.14f * s, 0.22f * s)
            close()
        }
        drawPath(p, color, style = Stroke(width = 0.10f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** A tick in a ring: "this is fine". Drawn like the others. */
@Composable
internal fun OkGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        drawCircle(color, radius = 0.42f * s, center = Offset(0.5f * s, 0.5f * s), style = Stroke(width = w))
        val p = Path().apply {
            moveTo(0.30f * s, 0.52f * s); lineTo(0.44f * s, 0.65f * s); lineTo(0.70f * s, 0.37f * s)
        }
        drawPath(p, color, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** An "i" in a ring: something to know, nothing broken. */
@Composable
internal fun NoteGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        drawCircle(color, radius = 0.42f * s, center = Offset(0.5f * s, 0.5f * s), style = Stroke(width = w))
        drawCircle(color, radius = 0.06f * s, center = Offset(0.5f * s, 0.30f * s))
        drawLine(color, Offset(0.5f * s, 0.46f * s), Offset(0.5f * s, 0.70f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

/** A clock face: waiting for the child's phone. */
@Composable
internal fun ClockGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        val c = Offset(0.5f * s, 0.5f * s)
        drawCircle(color, radius = 0.42f * s, center = c, style = Stroke(width = w))
        drawLine(color, c, Offset(0.5f * s, 0.26f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, c, Offset(0.67f * s, 0.60f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

/** A magnifier for the search field. */
@Composable
internal fun SearchGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.10f * s
        drawCircle(color, radius = 0.28f * s, center = Offset(0.43f * s, 0.43f * s), style = Stroke(width = w))
        drawLine(color, Offset(0.64f * s, 0.64f * s), Offset(0.86f * s, 0.86f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

/** A chevron that points down (closed) or up (open), for a "details" toggle. */
@Composable
internal fun FoldChevron(open: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = 0.12f * s
        val tipY = if (open) 0.34f * s else 0.66f * s
        val tailY = if (open) 0.64f * s else 0.36f * s
        drawLine(color, Offset(0.18f * s, tailY), Offset(0.5f * s, tipY), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(0.5f * s, tipY), Offset(0.82f * s, tailY), strokeWidth = w, cap = StrokeCap.Round)
    }
}

// ------------------------------------------------------------------------------------ messages

internal enum class Say { OK, NOTE, WAIT, PROBLEM }

/**
 * One line that tells the parent something, always with its glyph: a tick (fine), an "i" (to know),
 * a clock (waiting) or a triangle (problem). The shape carries the meaning; colour only repeats it.
 */
@Composable
internal fun Message(text: String, kind: Say, modifier: Modifier = Modifier, inkText: Boolean = false) {
    val c = LocalPColors.current
    val tint = when (kind) {
        Say.OK -> c.ink
        Say.NOTE -> c.inkMuted
        Say.WAIT -> c.wait
        Say.PROBLEM -> c.warn
    }
    Row(modifier, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val g = Modifier.padding(top = 2.dp).size(18.dp)
        when (kind) {
            Say.OK -> OkGlyph(tint, g)
            Say.NOTE -> NoteGlyph(tint, g)
            Say.WAIT -> ClockGlyph(tint, g)
            Say.PROBLEM -> WarningGlyph(tint, g)
        }
        // inkText: a long message on an already tinted card reads better in ink; the glyph keeps the colour.
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (kind == Say.NOTE) c.inkMuted else if (kind == Say.OK || inkText) c.ink else tint,
            modifier = Modifier.weight(1f))
    }
}

/** The screen's title, with its explanation in the muted colour underneath. */
@Composable
internal fun PageTitle(title: String, body: String? = null) {
    val c = LocalPColors.current
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
    }
}

/** A small heading above a group ("Phone health", "Add a number"). */
@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = LocalPColors.current.inkMuted,
        modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp))
}

/** A text-weight action ("Select all", "Cancel the change"): no box, a full 48dp target. */
@Composable
internal fun PTextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color? = null,
                         style: androidx.compose.ui.text.TextStyle? = null) {
    val c = LocalPColors.current
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = style ?: MaterialTheme.typography.labelLarge, color = (color ?: c.ink).copy(alpha = if (enabled) 1f else 0.45f), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------------------------ fields

/**
 * The one text field of the app: label above (never inside), a white sheet with a clear edge that
 * darkens to ink while typing, helper text in the muted colour, an error with its triangle below.
 */
@Composable
internal fun PField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    helper: String? = null,
    error: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leading: (@Composable () -> Unit)? = null,
) {
    val c = LocalPColors.current
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val shape = RoundedCornerShape(16.dp)
    val edge = when {
        error != null -> c.warn
        focused -> c.ink
        else -> c.outline
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (label != null) Text(label, style = MaterialTheme.typography.titleSmall, color = c.ink, modifier = Modifier.padding(horizontal = 4.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            keyboardOptions = keyboardOptions,
            visualTransformation = visualTransformation,
            interactionSource = src,
            cursorBrush = SolidColor(c.ink),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape).background(c.surface)
                        .border(if (focused || error != null) 1.5.dp else 1.dp, edge, shape)
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    leading?.invoke()
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                    }
                }
            },
        )
        if (error != null) Message(error, Say.PROBLEM, Modifier.padding(horizontal = 4.dp))
        else if (helper != null) Text(helper, style = MaterialTheme.typography.bodySmall, color = c.inkMuted, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

// ------------------------------------------------------------------------------------ selection

/**
 * On/off told by SHAPE: off is an empty ring, on is a filled ink disc with a tick. Colour repeats it.
 */
@Composable
internal fun SelectMark(selected: Boolean, modifier: Modifier = Modifier) {
    val c = LocalPColors.current
    val fill by animateColorAsState(if (selected) c.ink else Color.Transparent, tween(160), label = "mark")
    val ring = if (selected) c.ink else c.outline
    val tick = c.onInk
    Canvas(modifier.size(24.dp)) {
        val s = size.minDimension
        val center = Offset(s / 2f, s / 2f)
        drawCircle(fill, radius = 0.46f * s, center = center)
        drawCircle(ring, radius = 0.46f * s - 0.75.dp.toPx(), center = center, style = Stroke(width = 1.5.dp.toPx()))
        if (selected) {
            val p = Path().apply { moveTo(0.29f * s, 0.52f * s); lineTo(0.44f * s, 0.66f * s); lineTo(0.72f * s, 0.36f * s) }
            drawPath(p, tick, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** An app's icon on a soft rounded tile, so every icon sits on the same footprint. */
@Composable
internal fun AppTile(content: @Composable () -> Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(LocalPColors.current.surfaceAlt), contentAlignment = Alignment.Center) {
        content()
    }
}

/** A person's badge on a quiet disc (contacts list): [text] as given, see logic ContactBadge. */
@Composable
internal fun InitialDisc(text: String) {
    val c = LocalPColors.current
    Box(Modifier.size(40.dp).clip(CircleShape).background(c.surfaceAlt), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = c.ink, maxLines = 1)
    }
}

/** A hairline between rows of one sheet, inset from both edges. */
internal fun Modifier.rowDivider(show: Boolean, color: Color, inset: Int = 20): Modifier = drawBehind {
    if (show) {
        val y = size.height - 0.5.dp.toPx()
        drawLine(color, Offset(inset.dp.toPx(), y), Offset(size.width - inset.dp.toPx(), y), strokeWidth = 1.dp.toPx())
    }
}

@Suppress("unused")
@Composable
internal fun Gap(height: Int) {
    Spacer(Modifier.width(1.dp).heightIn(min = height.dp))
}
