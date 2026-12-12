package com.fire17.parentcontrol.parent.ui2.onboarding

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.ui.HourglassGlyph
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.ModeGlyph
import com.fire17.parentcontrol.parent.ui.PButton
import com.fire17.parentcontrol.parent.ui.ShieldGlyph
import com.fire17.parentcontrol.parent.ui.Words
import kotlin.math.roundToInt

/*
 * Step 1, the welcome (PARENT-V2-DESIGN §4.1). ONE timeline: [progress] 0..1 is 3,400 ms, linear; every
 * element maps its own window through an easing, so a picture can be taken at any fixed point and the
 * last frame (1.0) is static. Drawn from the existing parts only: BrandMark's shield path, ModeGlyph.
 */

/** The length of the welcome, in ms (§4.1, §7 Motion). */
internal const val WELCOME_MS = 3400

private val E: Easing = FastOutSlowInEasing
private val B: Easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/** Where time [t] (ms) is inside the window [from, to], 0..1, through [easing] (B may overshoot 1). */
private fun win(t: Float, from: Int, to: Int, easing: Easing = LinearEasing): Float =
    easing.transform(((t - from) / (to - from).toFloat()).coerceIn(0f, 1f))

private fun lerpF(a: Float, b: Float, f: Float) = a + (b - a) * f

// The stage: C (the shield's centre) sits STAGE_C below the stage's top; the discs 118 dp below C.
private val STAGE_C = 64.dp
private val DISC_DROP = 118.dp
private val SLOT_DX = 92.dp
private val STAGE_H = 248.dp
private val BOTTOM_H = 118.dp
/** The text under the stage (title, line, three promises), measured from the pictures at 360 dp wide. */
private val TEXT_H = 284.dp

private val MODES = listOf(Mode.FULL, Mode.PARTIAL, Mode.LIMITED)

/**
 * The welcome at [progress] (0..1). A tap anywhere calls [onSkipToEnd] while it is still playing; the
 * button calls [onStart] (before the end, it first jumps to the end, so a tap never lands on a fading button).
 */
@Composable
internal fun WelcomeStep(progress: Float, onSkipToEnd: () -> Unit, onStart: () -> Unit) {
    val c = LocalPColors.current
    val t = progress.coerceIn(0f, 1f) * WELCOME_MS
    val playing = progress < 1f
    BoxWithConstraints(
        Modifier.fillMaxSize().background(c.bg)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = playing, onClick = onSkipToEnd)
            .safeDrawingPadding(),
    ) {
        val h = maxHeight
        // C at 36% of the height when everything fits; on a short screen the stage moves up and the promises scroll.
        val room = h - BOTTOM_H - STAGE_H - TEXT_H
        val topGap = minOf(h * 0.36f - STAGE_C, room).coerceAtLeast(8.dp)
        Column(Modifier.fillMaxSize()) {
            // On a short screen the promises scroll under the pinned button: a soft 24 dp fade at the bottom edge, not a hard cut.
            val bg = c.bg
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val f = 24.dp.toPx()
                        drawRect(
                            Brush.verticalGradient(listOf(Color.Transparent, bg), startY = size.height - f, endY = size.height),
                            topLeft = Offset(0f, size.height - f), size = Size(size.width, f),
                        )
                    }
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(topGap))
                Stage(t)
                WelcomeText(t)
            }
            // Pinned: the button rises 24 dp and fades in during the last 300 ms.
            val b = win(t, 3100, 3400, E)
            Column(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)
                    .graphicsLayer { alpha = b; translationY = (1f - b) * 24.dp.toPx() },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PButton(onClick = { if (playing) onSkipToEnd() else onStart() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.v2_first_start))
                }
                Text(stringResource(R.string.v2_first_nearby), style = MaterialTheme.typography.bodySmall, color = c.inkMuted, textAlign = TextAlign.Center)
            }
        }
    }
}

/** The mark, the three discs and their words, the ring. Positions are absolute (left/right), mirrored by hand for RTL. */
@Composable
private fun Stage(t: Float) {
    val c = LocalPColors.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().height(STAGE_H), contentAlignment = AbsoluteAlignment.TopLeft) {
        val w = maxWidth
        val cx = w / 2
        // "Full at +92 dp toward the start edge": the start edge is the right in Hebrew.
        fun slotX(m: Mode): Dp = when (m) {
            Mode.FULL -> if (rtl) cx + SLOT_DX else cx - SLOT_DX
            Mode.PARTIAL -> cx
            Mode.LIMITED -> if (rtl) cx - SLOT_DX else cx + SLOT_DX
        }
        // 0-500 breathe; 500-1100 the tile dissolves, the shield grows and turns to ink; the ring 1900-2300.
        val breathe = win(t, 0, 500, E)
        val dissolve = win(t, 500, 1100, E)
        val ring = win(t, 1900, 2300)
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(cx.toPx(), STAGE_C.toPx())
            // the tile: 68 dp, 22 dp corners, scale 1 -> 0.92, then alpha 1 -> 0
            val tileScale = lerpF(1f, 0.92f, breathe)
            val tile = 68.dp.toPx() * tileScale
            if (dissolve < 1f) drawRoundRect(
                c.ink.copy(alpha = 1f - dissolve),
                topLeft = Offset(center.x - tile / 2, center.y - tile / 2), size = Size(tile, tile),
                cornerRadius = CornerRadius(22.dp.toPx() * tileScale),
            )
            // the shield: BrandMark's path, 34 -> 72 dp, onInk -> ink, 3 dp round strokes; its dot 0.075 -> 0.11 of the mark
            val s = lerpF(34.dp.toPx(), 72.dp.toPx(), dissolve) * (if (dissolve == 0f) tileScale else 1f)
            val line = lerp(c.onInk, c.ink, dissolve)
            withTransform({ translate(center.x - s / 2, center.y - s / 2) }) {
                drawPath(shieldPath(s), line, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(line, radius = lerpF(0.075f, 0.11f, breathe) * s, center = Offset(0.5f * s, 0.5f * s))
            }
            // one ring, 2 dp, radius 50 dp, sweeping 0 -> 360 while its alpha goes 0 -> 0.9 -> 0
            if (ring > 0f && ring < 1f) {
                val r = 50.dp.toPx()
                val a = 0.9f * (1f - kotlin.math.abs(ring * 2f - 1f))
                drawArc(
                    Brush.sweepGradient(listOf(c.full, c.partial, c.limited, c.full), center),
                    startAngle = -90f, sweepAngle = 360f * ring, useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r), size = Size(r * 2, r * 2),
                    alpha = a, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        // Three discs leave C and fly to their slots: 580 ms each, staggered 0 / 110 / 220 ms from 1,100.
        MODES.forEachIndexed { i, m ->
            val from = 1100 + 110 * i
            val f = win(t, from, from + 580, B) // may overshoot 1: the disc passes its slot a little and settles
            if (t <= from) return@forEachIndexed
            val linear = win(t, from, from + 580)
            val dx = (slotX(m) - cx) * f
            val dy = DISC_DROP * f
            val size = lerpF(6f, 56f, f).dp
            val fill = lerp(c.ink, c.box(m), win(t, from, from + 580, E))
            val glyph = ((linear - 0.6f) / 0.4f).coerceIn(0f, 1f)
            Box(
                Modifier.absoluteOffset(cx + dx - size / 2, STAGE_C + dy - size / 2).size(size).clip(CircleShape).background(fill),
                contentAlignment = Alignment.Center,
            ) {
                if (glyph > 0f) ModeGlyph(m, c.accent(m), Modifier.size(28.dp).graphicsLayer { alpha = glyph })
            }
        }
        // The words, 1,900-2,300: alpha 0 -> 1, rising 6 dp.
        val words = win(t, 1900, 2300, E)
        if (words > 0f) for (m in MODES) {
            val rise = with(density) { ((1f - words) * 6.dp.toPx()).roundToInt() }
            Box(
                Modifier.absoluteOffset { IntOffset((slotX(m) - 46.dp).roundToPx(), (STAGE_C + DISC_DROP + 28.dp + 8.dp).roundToPx() + rise) }
                    .width(92.dp).graphicsLayer { alpha = words },
                contentAlignment = Alignment.TopCenter,
            ) {
                Text(stringResource(Words.mode(m)), style = MaterialTheme.typography.labelMedium, color = c.accent(m), maxLines = 1)
            }
        }
    }
}

@Composable
private fun WelcomeText(t: Float) {
    val c = LocalPColors.current
    val title = win(t, 2300, 2620, E)
    val body = win(t, 2390, 2710, E)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.v2_first_title), style = MaterialTheme.typography.headlineLarge, color = c.ink, textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { alpha = title; translationY = (1f - title) * 12.dp.toPx() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.v2_first_line), style = MaterialTheme.typography.bodyLarge, color = c.inkMuted, textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { alpha = body; translationY = (1f - body) * 12.dp.toPx() },
        )
        Spacer(Modifier.height(24.dp))
        val rows = listOf(R.string.v2_first_promise_modes, R.string.v2_first_promise_time, R.string.v2_first_promise_privacy)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEachIndexed { i, text ->
                val a = win(t, 2900 + 100 * i, 3200 + 100 * i, E)
                Row(
                    Modifier.fillMaxWidth().graphicsLayer { alpha = a; translationY = (1f - a) * 6.dp.toPx() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(c.surfaceAlt), contentAlignment = Alignment.Center) {
                        val g = Modifier.size(18.dp)
                        when (i) {
                            0 -> ModeGlyph(Mode.FULL, c.ink, g)
                            1 -> HourglassGlyph(c.ink, g)
                            else -> ShieldGlyph(c.ink, g)
                        }
                    }
                    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** BrandMark's shield (Design.kt), as a path in a square of side [s]. */
internal fun shieldPath(s: Float): Path = Path().apply {
    moveTo(0.50f * s, 0.08f * s)
    lineTo(0.86f * s, 0.22f * s)
    lineTo(0.86f * s, 0.50f * s)
    cubicTo(0.86f * s, 0.72f * s, 0.70f * s, 0.86f * s, 0.50f * s, 0.94f * s)
    cubicTo(0.30f * s, 0.86f * s, 0.14f * s, 0.72f * s, 0.14f * s, 0.50f * s)
    lineTo(0.14f * s, 0.22f * s)
    close()
}
