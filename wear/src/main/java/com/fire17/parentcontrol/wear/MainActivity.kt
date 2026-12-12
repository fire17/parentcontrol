package com.fire17.parentcontrol.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import kotlinx.coroutines.launch

/**
 * The watch's one screen: the mode in force on top, then the chosen buttons (large, one tap each), then
 * the outcome of the last tap. No child name anywhere. A tap sends at once (no confirm: the parent chose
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
    val list = rememberScalingLazyListState()
    ScalingLazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 24.dp)) {
        item {
            Text(
                stringResource(R.string.w_now, stringResource(PhoneLink.nowWords(now))),
                style = MaterialTheme.typography.title3, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
        val s = state
        when {
            !loaded -> item { Text(stringResource(R.string.w_loading), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
            // No state item at all (the phone never had one-tap on, or never reached this watch) = off.
            s == null || !s.on -> item {
                Text(stringResource(R.string.w_out_off), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
            else -> {
                val buttons = s.buttons
                for (a in buttons) item {
                    Chip(
                        label = { Text(stringResource(PhoneLink.label(a)), style = MaterialTheme.typography.title3) },
                        onClick = click@{
                            if (sending) return@click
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
                        },
                        enabled = !sending,
                        colors = if (a == "LOCK_ALL" || a == "LOCK_MORNING") ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                    )
                }
            }
        }
        item {
            val o = last
            val words = when {
                sending -> stringResource(R.string.w_sending)
                o != null -> stringResource(PhoneLink.outcomeWords(o))
                else -> null
            }
            if (words != null) Text(words, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                color = if (o == PhoneLink.Outcome.SENT || sending) MaterialTheme.colors.onBackground else MaterialTheme.colors.error)
        }
    }
}
