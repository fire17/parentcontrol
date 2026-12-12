package com.fire17.parentcontrol.parent.ui2.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.PTextAction

/** The four steps that carry dots (sign-in, name, confirmations, connect). */
internal const val DOT_STEPS = 4

/**
 * The first-run dots (§4, `StepDots` of §7): the current step an ink pill 16 × 6 dp, the steps behind
 * it 6 dp ink dots, the steps ahead 6 dp hairline dots. [current] is 0-based.
 */
@Composable
internal fun StepDots(current: Int, modifier: Modifier = Modifier) {
    val c = LocalPColors.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until DOT_STEPS) {
            val shape = RoundedCornerShape(50)
            when {
                i == current -> Box(Modifier.size(16.dp, 6.dp).clip(shape).background(c.ink))
                i < current -> Box(Modifier.size(6.dp).clip(CircleShape).background(c.ink))
                else -> Box(Modifier.size(6.dp).clip(CircleShape).border(1.dp, c.outline, CircleShape))
            }
        }
    }
}

/**
 * One first-run page: a top line with the dots in the centre and the skip action at the end edge
 * (left in Hebrew), the page's content scrolling, and [bottom] pinned above the bottom inset.
 */
@Composable
internal fun StepPage(
    dot: Int?,
    skip: String?,
    onSkip: () -> Unit,
    top: (@Composable () -> Unit)? = null,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalPColors.current
    Column(Modifier.fillMaxSize().background(c.bg).safeDrawingPadding()) {
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 10.dp)) {
            if (top != null) Box(Modifier.align(Alignment.CenterStart)) { top() }
            if (dot != null) StepDots(dot, Modifier.align(Alignment.Center))
            if (skip != null) PTextAction(skip, onClick = onSkip, color = c.inkMuted, modifier = Modifier.align(Alignment.CenterEnd))
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = bottom,
        )
    }
}

/**
 * "Working…" with a spinner, like Design.kt's Busy. In a picture (LocalInspectionMode) the spinner is a still
 * arc: an endless animation never lets the picture test's clock go idle.
 */
@Composable
internal fun Working(text: Int) {
    val c = LocalPColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (androidx.compose.ui.platform.LocalInspectionMode.current) {
            androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                drawArc(c.inkMuted, -90f, 270f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
            }
        } else androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.inkMuted)
        androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(text), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = c.inkMuted)
    }
}
