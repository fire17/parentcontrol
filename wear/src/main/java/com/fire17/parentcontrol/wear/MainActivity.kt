package com.fire17.parentcontrol.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import kotlinx.coroutines.launch

/**
 * The watch's one screen: one short line on top (the mode in force, or the last tap's outcome), then ALL the chosen
 * buttons at once, no scrolling (ScreenPlan places 1–5 buttons in rows inside the round screen; only a very large font
 * size falls back to a scrolling list, never clipping). No child name anywhere. A tap sends at once (no confirm: the parent chose
 * one-tap on the phone, behind the app lock, after reading the warning); while one tap is sending the
 * buttons wait. Nothing is queued: the phone answers now or the watch says it was not reached.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Screen() } }
    }
}

@Composable
private fun Screen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<Wire.State?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf<PhoneLink.Outcome?>(null) }
    var now by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        state = PhoneLink.state(ctx)
        now = state?.now
        loaded = true
    }
    val tap: (String) -> Unit = tap@{ a ->
        if (sending) return@tap
        sending = true
        last = null
        scope.launch {
            val r = PhoneLink.tap(ctx, a)
            last = r.outcome
            if (r.now != null) now = r.now
            if (r.outcome == PhoneLink.Outcome.OFF) state = Wire.State(false, emptyList(), "-")
            sending = false
            TileUpdate.request(ctx)
        }
    }
    ScreenContent(loaded, state, now, sending, last, tap, onDismiss = { last = null })
}

/**
 * What the screen draws for a given state: no phone calls in here, so a test can render it (WatchShotsTest).
 * [onTap] is called with the action name; the caller does the sending.
 */
@Composable
internal fun ScreenContent(
    loaded: Boolean, state: Wire.State?, now: String?, sending: Boolean, last: PhoneLink.Outcome?, onTap: (String) -> Unit,
    /** Called to clear the last outcome: a tap on a full message, or by itself (ScreenPlan.clearAfterMs). */
    onDismiss: () -> Unit = {},
) {
    val tap = onTap
    val o = last
    val s = state
    val buttons = if (loaded && s != null && s.on) s.buttons else emptyList()
    val marked = TilePick.marked(now)
    // A failure (anything but SENT) is shown WHOLE, over the screen, never cut: the parent must read why it was not sent.
    val fullMessage = o != null && !sending && ScreenPlan.outcomeAsMessage(o.name)
    // Every outcome goes away by itself: "נשלח" after ScreenPlan.SENT_MS (the line then shows the new mode in force),
    // a full message after ScreenPlan.MESSAGE_MS (or earlier on a tap).
    if (o != null && !sending) LaunchedEffect(o) { kotlinx.coroutines.delay(ScreenPlan.clearAfterMs(o.name)); onDismiss() }
    if (fullMessage) {
        Box(Modifier.fillMaxSize().clickable(onClick = onDismiss).padding(28.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(PhoneLink.outcomeWords(o!!)), color = MaterialTheme.colors.error, fontSize = (ScreenPlan.LINE_SP + 1).sp,
                textAlign = TextAlign.Center)
        }
        return
    }
    val modeWord = stringResource(PhoneLink.nowWords(now))
    val fullLine = stringResource(R.string.w_now, modeWord)

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val round = LocalConfiguration.current.isScreenRound
        val fontScale = LocalDensity.current.fontScale
        val plan = ScreenPlan.plan(buttons.size, maxWidth.value, maxHeight.value, round, fontScale)
        // The top line: "sending…", "sent", or the mode in force ("עכשיו: <mode>", or the mode word alone if that is too long).
        val line = when {
            sending -> stringResource(R.string.w_sending)
            o == PhoneLink.Outcome.SENT -> stringResource(R.string.w_out_sent)
            else -> ScreenPlan.topLine(fullLine, modeWord, plan.lineWidth, fontScale)
        }
        when {
            !loaded -> Message(stringResource(R.string.w_loading))
            // No state item at all (the phone never had one-tap on, or never reached this watch) = off.
            s == null || !s.on -> Message(stringResource(R.string.w_out_off))
            plan.fits -> Column(Modifier.padding(top = plan.top.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // Never ellipsized: ScreenPlan.topLine picks a text that fits; if the estimate is off it wraps instead of cutting.
                Text(line, color = MaterialTheme.colors.onBackground, fontSize = ScreenPlan.LINE_SP.sp, maxLines = 2,
                    textAlign = TextAlign.Center, modifier = Modifier.width(plan.lineWidth.dp).heightIn(min = plan.lineHeight.dp))
                var i = 0
                plan.rows.forEachIndexed { r, count ->
                    Spacer(Modifier.height(ScreenPlan.GAP.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(ScreenPlan.GAP.dp)) {
                        repeat(count) {
                            val a = buttons[i++]
                            ActionButton(a, marked = a == marked, enabled = !sending, onClick = { tap(a) },
                                modifier = Modifier.width(plan.buttonWidths[r].dp).height(plan.rowHeight.dp))
                        }
                    }
                }
            }
            // Does not fit (a very large font size on a small watch): scroll rather than clip anything.
            else -> ScalingLazyColumn(Modifier.fillMaxSize(), state = rememberScalingLazyListState(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 24.dp)) {
                item { Text(if (sending || o == PhoneLink.Outcome.SENT) line else fullLine, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
                for (a in buttons) item {
                    ActionButton(a, marked = a == marked, enabled = !sending, onClick = { tap(a) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
                }
            }
        }
    }
}

/** A centred message on an otherwise empty screen (loading, one-tap off). */
@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, fontSize = ScreenPlan.LINE_SP.sp)
    }
}

/**
 * One action button: a rounded pill, label up to two lines (never cut to one), at least 48dp each way (ScreenPlan).
 * Lock actions use the primary colour; the mode in force is marked with a ring, as the mode tile marks it.
 */
@Composable
private fun ActionButton(action: String, marked: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val c = MaterialTheme.colors
    val strong = action == "LOCK_ALL" || action == "LOCK_MORNING"
    val bg = if (strong) c.primary else c.surface
    val fg = if (strong) c.onPrimary else c.onSurface
    val shape = RoundedCornerShape(50)
    val label = stringResource(PhoneLink.label(action))
    Box(
        modifier
            .clip(shape)
            .background(bg.copy(alpha = if (enabled) 1f else 0.5f))
            .then(if (marked) Modifier.border(2.dp, c.primary, shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = ScreenPlan.LABEL_SP.sp, lineHeight = (ScreenPlan.LABEL_SP * 1.2f).sp, maxLines = 2,
            textAlign = TextAlign.Center, fontWeight = if (marked) FontWeight.Bold else FontWeight.Normal)
    }
}
