package com.fire17.parentcontrol.kid.ui

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.kid.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Kid app components — direction A, "Aurora glass".
 * Deep night sky, smoked translucent glass with a thin luminous edge, an aurora tinted by the Mode.
 * No blur anywhere (glass is faked with translucent fills, so it is identical on every API level).
 * Every animation checks kidAnimationsEnabled(): system animator scale 0 = a still sky.
 */

/** The accent of the screen currently being drawn (set by [KidScreen]). */
val LocalKidAccent = compositionLocalOf { KidAccents.Neutral }

/** False when the user set "Animator duration scale" to off: then nothing in the kid app moves. */
@Composable
fun kidAnimationsEnabled(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        try {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        } catch (t: Throwable) {
            true
        }
    }
}

// ---- Screen + sky -------------------------------------------------------------------------------

@Composable
fun KidScreen(mode: Mode?, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val accent = KidAccents.forMode(mode)
    CompositionLocalProvider(LocalKidAccent provides accent, LocalContentColor provides KidColors.OnSurface) {
        Box(Modifier.fillMaxSize().background(KidColors.Night)) {
            val style = KidStyles.current
            if (style.sky == StyleSky.AURORA) AuroraSky(accent, Modifier.fillMaxSize())
            else StyleSkyCanvas(style, accent, Modifier.fillMaxSize())
            val base = Modifier.fillMaxSize().safeDrawingPadding()
            Column(
                modifier = (if (scroll) base.verticalScroll(rememberScrollState()) else base)
                    .padding(horizontal = KidSpacing.Gutter, vertical = KidSpacing.M),
                verticalArrangement = Arrangement.spacedBy(KidSpacing.M),
                content = content,
            )
        }
    }
}

private class StarField(val small: List<Offset>, val bright: List<Offset>)

@Composable
private fun AuroraSky(accent: ModeAccent, modifier: Modifier) {
    val animate = kidAnimationsEnabled()
    val shift = tween<Color>(KidMotion.ModeShiftMs)
    val c1 by animateColorAsState(accent.aurora1, shift, label = "aurora1")
    val c2 by animateColorAsState(accent.aurora2, shift, label = "aurora2")
    val c3 by animateColorAsState(accent.aurora3, shift, label = "aurora3")
    val glow by animateFloatAsState(accent.glow, tween(KidMotion.ModeShiftMs), label = "glow")
    val phase = remember { mutableFloatStateOf(0.18f) }
    val path = remember { Path() }
    val stars = remember {
        val r = java.util.Random(17)
        StarField(
            small = List(70) { Offset(r.nextFloat(), r.nextFloat() * 0.75f) },
            bright = List(14) { Offset(r.nextFloat(), r.nextFloat() * 0.6f) },
        )
    }
    if (animate) {
        LaunchedEffect(Unit) {
            val cycle = KidMotion.AuroraCycleMs
            val start = SystemClock.uptimeMillis() - (phase.floatValue * cycle).toLong()
            while (isActive) {
                delay(KidMotion.AuroraFrameMs)
                phase.floatValue = ((SystemClock.uptimeMillis() - start) % cycle) / cycle.toFloat()
            }
        }
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val p = phase.floatValue // read in draw: the sky redraws, nothing recomposes
        drawRect(Brush.verticalGradient(listOf(KidColors.NightTop, KidColors.Night, KidColors.NightBottom)))

        // Stars: two brightness tiers, one draw call each.
        drawPoints(
            stars.small.map { Offset(it.x * w, it.y * h) }, PointMode.Points,
            KidColors.Star.copy(alpha = 0.45f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round,
        )
        drawPoints(
            stars.bright.map { Offset(it.x * w, it.y * h) }, PointMode.Points,
            KidColors.Star.copy(alpha = 0.85f), strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round,
        )

        // Broad sky glows.
        val g1 = Offset(w * (0.70f + 0.08f * sin(2 * PI * p).toFloat()), h * 0.06f)
        drawCircle(Brush.radialGradient(listOf(c1.copy(alpha = glow * 0.55f), Color.Transparent), g1, w * 0.95f), w * 0.95f, g1)
        val g2 = Offset(w * 0.15f, h * 1.02f)
        drawCircle(Brush.radialGradient(listOf(c2.copy(alpha = glow * 0.28f), Color.Transparent), g2, w * 0.9f), w * 0.9f, g2)

        // Aurora ribbons: a soft curtain made of nested strokes along a slowly drifting wave.
        val colors = listOf(c1, c2, c3)
        val widths = floatArrayOf(120.dp.toPx(), 70.dp.toPx(), 34.dp.toPx(), 10.dp.toPx())
        val alphas = floatArrayOf(0.10f, 0.15f, 0.22f, 0.30f)
        for (i in 0 until 3) {
            val baseY = h * (0.07f + 0.075f * i)
            val amp = h * (0.03f + 0.01f * i)
            path.reset()
            val steps = 28
            for (s in 0..steps) {
                val fx = -0.15f + 1.3f * s / steps
                val wave = sin(2 * PI * (fx * (1.1f + 0.2f * i) + p + i * 0.31f)).toFloat()
                val y = baseY + (1f - fx) * h * 0.10f + amp * wave
                if (s == 0) path.moveTo(fx * w, y) else path.lineTo(fx * w, y)
            }
            val col = colors[i]
            val next = colors[(i + 1) % 3]
            for (k in widths.indices) {
                val a = glow * alphas[k] * (1f - 0.2f * i)
                drawPath(
                    path,
                    Brush.horizontalGradient(listOf(Color.Transparent, col.copy(alpha = a), next.copy(alpha = a), Color.Transparent)),
                    style = Stroke(width = widths[k], cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
        // Gentle fade so content at the bottom always sits on deep night.
        drawRect(Brush.verticalGradient(0.55f to Color.Transparent, 1f to KidColors.NightBottom.copy(alpha = 0.7f)))
    }
}

// ---- Press feedback -----------------------------------------------------------------------------

private class Press(val source: MutableInteractionSource, val pressed: Boolean, val scale: Float)

@Composable
private fun rememberPress(): Press {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val animate = kidAnimationsEnabled()
    val scale by animateFloatAsState(
        if (pressed && animate) KidMotion.PressScale else 1f,
        tween(if (animate) KidMotion.PressMs else 0),
        label = "press",
    )
    return Press(source, pressed, scale)
}

private fun Modifier.pressGlow(pressed: Boolean, color: Color = KidColors.Press): Modifier =
    drawWithContent {
        drawContent()
        if (pressed) drawRect(color.copy(alpha = 0.10f))
    }

// ---- Glass --------------------------------------------------------------------------------------

private fun Modifier.glass(shape: Shape, accent: ModeAccent, strong: Boolean = false, edge: Brush = KidBrushes.GlassEdge): Modifier {
    val breath = KidStyles.current.breath
    return this
        .styleLift(shape)
        .clip(shape)
        .background(if (strong) Brush.verticalGradient(listOf(KidColors.GlassStrong, KidColors.GlassBottom)) else KidBrushes.GlassFill)
        .drawBehind {
            // Accent breath in the upper corner + a top sheen: reads as lit glass, no blur needed.
            val c = Offset(size.width * 0.85f, 0f)
            val r = size.maxDimension * 0.9f
            drawCircle(Brush.radialGradient(listOf(accent.primary.copy(alpha = breath), Color.Transparent), c, r), r, c)
            drawRect(
                Brush.verticalGradient(listOf(KidColors.GlassHighlight, Color.Transparent), endY = size.height * 0.45f),
            )
        }
        .border(1.dp, edge, shape)
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val accent = LocalKidAccent.current
    Column(
        modifier = modifier.fillMaxWidth().glass(KidShapes.Card, accent).padding(KidSpacing.L),
        verticalArrangement = Arrangement.spacedBy(KidSpacing.M),
        content = content,
    )
}

// ---- Text ---------------------------------------------------------------------------------------

@Composable
fun ScreenTitle(text: String) {
    Text(
        text, style = KidType.Headline, color = KidColors.OnSurface,
        modifier = Modifier.fillMaxWidth().padding(top = KidSpacing.S).semantics { heading() },
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text, style = KidType.TitleSmall, color = KidColors.OnSurface,
        modifier = Modifier.fillMaxWidth().semantics { heading() },
    )
}

@Composable
fun BodyText(text: String, muted: Boolean = false) {
    Text(
        text, style = KidType.Body, color = if (muted) KidColors.OnSurfaceMuted else KidColors.OnSurface,
        modifier = Modifier.fillMaxWidth(),
    )
}

// ---- Mode chip ----------------------------------------------------------------------------------

@Composable
fun ModeChip(mode: Mode?, title: String, line: String, warning: Boolean = false, modifier: Modifier = Modifier) {
    val accent = KidAccents.forMode(mode)
    val tint = if (warning) KidColors.Warning else accent.primary
    val shape = KidShapes.forMode(mode)
    val edge = Brush.verticalGradient(listOf(tint.copy(alpha = 0.85f), tint.copy(alpha = 0.25f)))
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .glass(shape, accent, strong = true, edge = edge)
            .padding(horizontal = KidSpacing.L, vertical = KidSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KidSpacing.M),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
                Text(
                    title, style = KidType.Title, color = KidColors.OnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ModeMeter(accent.level, tint)
            }
            if (line.isNotBlank()) {
                Text(line, style = KidType.BodySmall, color = if (warning) KidColors.Warning else KidColors.OnSurfaceMuted)
            }
        }
        Canvas(Modifier.size(40.dp)) {
            if (warning) drawWarningGlyph(tint) else drawModeGlyph(mode, tint)
        }
    }
}

@Composable
private fun ModeMeter(level: Int, tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 1..3) {
            Box(
                Modifier
                    .width(5.dp)
                    .height((6 + i * 4).dp)
                    .clip(KidShapes.Pill)
                    .background(if (i <= level) tint else KidColors.OnSurfaceFaint.copy(alpha = 0.35f)),
            )
        }
    }
}

// ---- Call a parent ------------------------------------------------------------------------------

private val HeartPink: Color get() = KidColors.Heart
private val StarBlue: Color get() = KidColors.StarAvatar

@Composable
fun BigCallButton(name: String, index: Int, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = LocalKidAccent.current
    val press = rememberPress()
    val avatarColor = when (index) {
        0 -> HeartPink
        1 -> StarBlue
        else -> accent.primary
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = KidSpacing.BigTouch)
            .graphicsLayer { scaleX = press.scale; scaleY = press.scale }
            .glass(KidShapes.Button, accent, edge = Brush.verticalGradient(listOf(accent.primary.copy(alpha = 0.55f), KidColors.GlassEdgeBottom)))
            .pressGlow(press.pressed)
            .clickable(interactionSource = press.source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = KidSpacing.M, vertical = KidSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KidSpacing.L),
    ) {
        Canvas(Modifier.size(56.dp)) {
            val c = center
            val r = size.minDimension / 2
            drawCircle(Brush.radialGradient(listOf(avatarColor.copy(alpha = 0.35f), avatarColor.copy(alpha = 0.06f)), c, r), r, c)
            drawCircle(avatarColor.copy(alpha = 0.9f), r - 1.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            val inner = size.minDimension * 0.56f
            val o = Offset(c.x - inner / 2, c.y - inner / 2)
            when (index) {
                0 -> drawHeart(o, inner, avatarColor)
                1 -> drawStar(o, inner, avatarColor)
                else -> drawCircle(avatarColor, inner * 0.36f, c)
            }
        }
        Text(
            name, style = KidType.CallName, color = KidColors.OnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(KidColors.Call.copy(alpha = 0.16f))
                .border(1.dp, KidColors.Call.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_call), contentDescription = null,
                colorFilter = ColorFilter.tint(KidColors.Call), modifier = Modifier.size(28.dp),
            )
        }
    }
}

// ---- Emergency ----------------------------------------------------------------------------------

@Composable
fun KidEmergencyButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val press = rememberPress()
    val halo = KidStyles.current.emergencyHalo
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = KidSpacing.EmergencyHeight)
            .graphicsLayer { scaleX = press.scale; scaleY = press.scale }
            .drawBehind {
                // Red halo outside the button: the one warm-red thing on screen.
                val c = Offset(size.width / 2, size.height / 2)
                val r = size.width * 0.6f
                drawCircle(
                    Brush.radialGradient(listOf(KidColors.EmergencyGlow.copy(alpha = halo), Color.Transparent), c, r),
                    r, c,
                )
            }
            .clip(KidShapes.Emergency)
            .background(KidBrushes.Emergency)
            .border(1.dp, KidBrushes.EmergencyEdge, KidShapes.Emergency)
            .pressGlow(press.pressed)
            .clickable(interactionSource = press.source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = KidSpacing.L, vertical = KidSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KidSpacing.M, Alignment.CenterHorizontally),
    ) {
        Canvas(Modifier.size(36.dp)) { drawShieldBell(Offset.Zero, size.minDimension, KidColors.OnEmergency) }
        Text(label, style = KidType.Emergency, color = KidColors.OnEmergency, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- Buttons ------------------------------------------------------------------------------------

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val accent = LocalKidAccent.current
    val press = rememberPress()
    val fill = Brush.verticalGradient(listOf(accent.primary, lerp(accent.primary, accent.deep, 0.30f)))
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .graphicsLayer { scaleX = press.scale; scaleY = press.scale }
            .clip(KidShapes.Button)
            .background(fill)
            .border(1.dp, KidBrushes.ButtonEdge, KidShapes.Button)
            .pressGlow(press.pressed, Color.Black)
            .clickable(interactionSource = press.source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = KidSpacing.XL, vertical = KidSpacing.M),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = KidType.Label, color = accent.onPrimary, textAlign = TextAlign.Center)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val accent = LocalKidAccent.current
    val press = rememberPress()
    Box(
        modifier = modifier
            .heightIn(min = KidSpacing.MinTouch)
            .alpha(if (enabled) 1f else 0.4f)
            .graphicsLayer { scaleX = press.scale; scaleY = press.scale }
            .glass(KidShapes.Pill, accent)
            .pressGlow(press.pressed)
            .clickable(interactionSource = press.source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = KidSpacing.L, vertical = KidSpacing.S),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = KidType.Label, color = KidColors.OnSurface, textAlign = TextAlign.Center)
    }
}

// ---- Checklist ----------------------------------------------------------------------------------

@Composable
fun ChecklistRow(label: String, done: Boolean, optional: Boolean, fixLabel: String, onFix: () -> Unit) {
    val accent = LocalKidAccent.current
    val badge = when {
        done -> KidColors.Success
        optional -> KidColors.OnSurfaceFaint
        else -> KidColors.Attention
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .glass(KidShapes.Row, accent)
            .padding(horizontal = KidSpacing.M, vertical = KidSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KidSpacing.M),
    ) {
        Canvas(Modifier.size(30.dp)) {
            val r = size.minDimension / 2
            if (done) {
                drawCircle(badge, r)
                drawCheck(Offset.Zero, size.minDimension, KidColors.OnSuccess)
            } else {
                drawCircle(badge, r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
                if (optional) {
                    drawLine(badge, Offset(r * 0.6f, r), Offset(r * 1.4f, r), 2.5.dp.toPx(), StrokeCap.Round)
                } else {
                    drawLine(badge, Offset(r, r * 0.5f), Offset(r, r * 1.15f), 2.5.dp.toPx(), StrokeCap.Round)
                    drawCircle(badge, 1.6.dp.toPx(), Offset(r, r * 1.5f))
                }
            }
        }
        Text(
            label, style = KidType.Body,
            color = if (done) KidColors.OnSurface else if (optional) KidColors.OnSurfaceMuted else KidColors.OnSurface,
            modifier = Modifier.weight(1f),
        )
        if (!done) {
            if (optional) QuietButton(fixLabel, onFix) else CompactAccentButton(fixLabel, onFix)
        }
    }
}

@Composable
private fun CompactAccentButton(text: String, onClick: () -> Unit) {
    val accent = LocalKidAccent.current
    val press = rememberPress()
    Box(
        modifier = Modifier
            .heightIn(min = KidSpacing.MinTouch)
            .graphicsLayer { scaleX = press.scale; scaleY = press.scale }
            .clip(KidShapes.Pill)
            .background(accent.primary)
            .pressGlow(press.pressed, Color.Black)
            .clickable(interactionSource = press.source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = KidSpacing.L, vertical = KidSpacing.S),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = KidType.Label, color = accent.onPrimary)
    }
}

// ---- Drawn icons (Canvas; no icon library) --------------------------------------------------------

internal fun DrawScope.drawModeGlyph(mode: Mode?, tint: Color) {
    val s = size.minDimension
    val c = center
    val stroke = Stroke(s * 0.07f, cap = StrokeCap.Round)
    when (mode) {
        Mode.FULL -> { // open sun
            drawCircle(tint, s * 0.20f, c, style = stroke)
            for (i in 0 until 8) {
                val a = i * PI / 4
                val ca = cos(a).toFloat()
                val sa = sin(a).toFloat()
                drawLine(tint, Offset(c.x + ca * s * 0.32f, c.y + sa * s * 0.32f), Offset(c.x + ca * s * 0.45f, c.y + sa * s * 0.45f), s * 0.07f, StrokeCap.Round)
            }
        }
        Mode.PARTIAL -> { // half-filled circle
            drawCircle(tint, s * 0.36f, c, style = stroke)
            drawArc(tint, 90f, 180f, useCenter = true, topLeft = Offset(c.x - s * 0.36f, c.y - s * 0.36f), size = androidx.compose.ui.geometry.Size(s * 0.72f, s * 0.72f))
        }
        Mode.LIMITED -> { // crescent moon
            val outer = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, s * 0.38f)) }
            val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(c.x + s * 0.18f, c.y - s * 0.12f), s * 0.32f)) }
            val moon = Path().apply { op(outer, bite, PathOperation.Difference) }
            drawPath(moon, tint)
        }
        null -> { // ring + dot: "not set yet"
            drawCircle(tint, s * 0.34f, c, style = stroke)
            drawCircle(tint, s * 0.08f, c)
        }
    }
}

private fun DrawScope.drawWarningGlyph(tint: Color) {
    val s = size.minDimension
    val p = Path().apply {
        moveTo(s * 0.5f, s * 0.10f)
        lineTo(s * 0.92f, s * 0.86f)
        lineTo(s * 0.08f, s * 0.86f)
        close()
    }
    drawPath(p, tint, style = Stroke(s * 0.07f, join = StrokeJoin.Round))
    drawLine(tint, Offset(s * 0.5f, s * 0.38f), Offset(s * 0.5f, s * 0.60f), s * 0.08f, StrokeCap.Round)
    drawCircle(tint, s * 0.05f, Offset(s * 0.5f, s * 0.73f))
}

private fun DrawScope.drawHeart(o: Offset, s: Float, color: Color) {
    val p = Path().apply {
        moveTo(o.x + s * 0.5f, o.y + s * 0.90f)
        cubicTo(o.x + s * 0.12f, o.y + s * 0.62f, o.x + s * 0.0f, o.y + s * 0.38f, o.x + s * 0.16f, o.y + s * 0.20f)
        cubicTo(o.x + s * 0.32f, o.y + s * 0.04f, o.x + s * 0.47f, o.y + s * 0.14f, o.x + s * 0.5f, o.y + s * 0.30f)
        cubicTo(o.x + s * 0.53f, o.y + s * 0.14f, o.x + s * 0.68f, o.y + s * 0.04f, o.x + s * 0.84f, o.y + s * 0.20f)
        cubicTo(o.x + s * 1.0f, o.y + s * 0.38f, o.x + s * 0.88f, o.y + s * 0.62f, o.x + s * 0.5f, o.y + s * 0.90f)
        close()
    }
    drawPath(p, color)
}

private fun DrawScope.drawStar(o: Offset, s: Float, color: Color) {
    val cx = o.x + s / 2
    val cy = o.y + s * 0.54f
    val outer = s * 0.52f
    val inner = outer * 0.46f
    val p = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outer else inner
        val a = -PI / 2 + i * PI / 5
        val x = cx + (r * cos(a)).toFloat()
        val y = cy + (r * sin(a)).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    drawPath(p, color)
    drawPath(p, color, style = Stroke(s * 0.06f, join = StrokeJoin.Round))
}

private fun DrawScope.drawCheck(o: Offset, s: Float, color: Color) {
    val p = Path().apply {
        moveTo(o.x + s * 0.28f, o.y + s * 0.52f)
        lineTo(o.x + s * 0.44f, o.y + s * 0.67f)
        lineTo(o.x + s * 0.73f, o.y + s * 0.36f)
    }
    drawPath(p, color, style = Stroke(s * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Shield with a bell: the emergency glyph (also used on the block card and the emergency sheet). */
internal fun DrawScope.drawShieldBell(o: Offset, s: Float, color: Color) {
    val shield = Path().apply {
        moveTo(o.x + s * 0.5f, o.y + s * 0.05f)
        lineTo(o.x + s * 0.88f, o.y + s * 0.19f)
        lineTo(o.x + s * 0.88f, o.y + s * 0.47f)
        cubicTo(o.x + s * 0.88f, o.y + s * 0.72f, o.x + s * 0.70f, o.y + s * 0.88f, o.x + s * 0.5f, o.y + s * 0.96f)
        cubicTo(o.x + s * 0.30f, o.y + s * 0.88f, o.x + s * 0.12f, o.y + s * 0.72f, o.x + s * 0.12f, o.y + s * 0.47f)
        lineTo(o.x + s * 0.12f, o.y + s * 0.19f)
        close()
    }
    drawPath(shield, color, style = Stroke(s * 0.075f, join = StrokeJoin.Round))
    val bell = Path().apply {
        moveTo(o.x + s * 0.5f, o.y + s * 0.27f)
        cubicTo(o.x + s * 0.64f, o.y + s * 0.27f, o.x + s * 0.66f, o.y + s * 0.40f, o.x + s * 0.66f, o.y + s * 0.50f)
        lineTo(o.x + s * 0.66f, o.y + s * 0.59f)
        lineTo(o.x + s * 0.72f, o.y + s * 0.67f)
        lineTo(o.x + s * 0.28f, o.y + s * 0.67f)
        lineTo(o.x + s * 0.34f, o.y + s * 0.59f)
        lineTo(o.x + s * 0.34f, o.y + s * 0.50f)
        cubicTo(o.x + s * 0.34f, o.y + s * 0.40f, o.x + s * 0.36f, o.y + s * 0.27f, o.x + s * 0.5f, o.y + s * 0.27f)
        close()
    }
    drawPath(bell, color)
    drawCircle(color, s * 0.055f, Offset(o.x + s * 0.5f, o.y + s * 0.74f))
}

/** Glowing analog clock face (presentation only: reads the wall clock, stores nothing). */
internal fun DrawScope.drawAuroraClock(hours: Int, minutes: Int, tint: Color, ring: Boolean) {
    val s = size.minDimension
    val c = center
    val r = s / 2
    val g = KidStyles.current.glyphGlow
    if (ring) {
        if (g > 0f) drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.16f * g), Color.Transparent), c, r), r, c)
        drawCircle(tint.copy(alpha = 0.55f), r - s * 0.01f, c, style = Stroke(s * 0.012f))
    }
    for (i in 0 until 12) {
        val a = i * PI / 6
        val ca = sin(a).toFloat()
        val sa = -cos(a).toFloat()
        drawLine(
            tint.copy(alpha = 0.85f), Offset(c.x + ca * r * 0.70f, c.y + sa * r * 0.70f), Offset(c.x + ca * r * 0.82f, c.y + sa * r * 0.82f),
            s * 0.016f, StrokeCap.Round,
        )
    }
    fun hand(angle: Double, len: Float, width: Float) {
        val end = Offset(c.x + (sin(angle) * r * len).toFloat(), c.y - (cos(angle) * r * len).toFloat())
        if (g > 0f) drawLine(tint.copy(alpha = 0.18f * g), c, end, width * 3.2f, StrokeCap.Round)
        drawLine(tint, c, end, width, StrokeCap.Round)
    }
    hand(((hours % 12) + minutes / 60.0) * PI / 6, 0.42f, s * 0.03f)
    hand(minutes * PI / 30, 0.62f, s * 0.022f)
    drawCircle(tint, s * 0.035f, c)
}

/** A plain spacer that keeps the 12 dp rhythm readable in call sites. */
@Composable
internal fun Gap(height: Dp) = Spacer(Modifier.height(height))
