package com.fire17.parentcontrol.kid

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.kid.logic.AskCard
import com.fire17.parentcontrol.kid.logic.AskOutbox
import com.fire17.parentcontrol.kid.logic.AskResult
import com.fire17.parentcontrol.kid.ui.GlassCard
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.PrimaryButton
import com.fire17.parentcontrol.kid.ui.QuietButton
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * "Ask permission" (בקש רשות) on the block card (RULES-V2 §4.7, §6.4). Draws NOTHING unless the parent allowed
 * asking (AskGate), so with `childMayAsk` off the card is exactly as before. Never names the app.
 * The call-a-parent buttons right under it on the card are the "you can call" of the waiting lines.
 */
@Composable
internal fun AskSection(pkg: String?, version: Long) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(pkg) { while (true) { delay(20_000); tick++ } } // "waiting" turns into "no answer yet" by itself
    val card = remember(pkg, version, tick) { kid.askCard(pkg) }
    var choosing by remember(pkg) { mutableStateOf(false) }
    var failed by remember(pkg) { mutableStateOf(false) }
    val zone = remember(version) { kid.decisionView().zone() ?: ZoneId.of(RulesLimits.DEFAULT_TZ) }
    AskView(
        card = card, choosing = choosing, failed = failed,
        clock = { t -> DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(t).atZone(zone)) },
        onAsk = { choosing = true; failed = false },
        onPick = { m ->
            val r = if (pkg == null) AskResult.FAILED else kid.ask.submit(pkg, m)
            failed = r == AskResult.FAILED
            choosing = false
            kid.changed()
        },
    )
}

/** Stateless: what the card shows about asking. [AskCard.Hidden] draws nothing at all. */
@Composable
internal fun AskView(card: AskCard, choosing: Boolean, failed: Boolean, clock: (Long) -> String, onAsk: () -> Unit, onPick: (Int) -> Unit) {
    if (card == AskCard.Hidden) return
    GlassCard {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KidSpacing.S), horizontalAlignment = Alignment.CenterHorizontally) {
            when (card) {
                AskCard.Hidden -> Unit
                AskCard.CanAsk -> if (!choosing) {
                    PrimaryButton(stringResource(R.string.ask_button), onAsk)
                } else {
                    Line(stringResource(R.string.ask_choose), strong = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
                        for (m in listOf(15, 30, 60)) QuietButton(stringResource(R.string.ask_minutes, m), { onPick(m) }, Modifier.weight(1f))
                    }
                    Line(stringResource(R.string.ask_preview))
                }
                is AskCard.Waiting -> Line(stringResource(if (card.noAnswerYet) R.string.ask_no_answer else R.string.ask_sent), strong = true)
                is AskCard.Later -> Line(stringResource(R.string.ask_later, clock(card.atWallMs)))
                AskCard.Full -> Line(stringResource(R.string.ask_full, AskOutbox.MAX_WAITING))
            }
            if (failed) Line(stringResource(R.string.ask_failed))
        }
    }
}

@Composable
private fun Line(text: String, strong: Boolean = false) {
    Text(
        text, style = if (strong) KidType.TitleSmall else KidType.Body,
        color = if (strong) KidColors.OnSurface else KidColors.OnSurfaceMuted,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
    )
}
