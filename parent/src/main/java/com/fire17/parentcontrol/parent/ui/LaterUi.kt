package com.fire17.parentcontrol.parent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.LaterEdit
import com.fire17.parentcontrol.parent.logic.LaterEnd
import com.fire17.parentcontrol.parent.logic.LaterForm
import com.fire17.parentcontrol.parent.logic.LaterPlan
import com.fire17.parentcontrol.parent.logic.LaterProblem
import com.fire17.parentcontrol.parent.logic.LaterRow
import com.fire17.parentcontrol.parent.logic.StartDay
import java.time.Instant
import java.time.format.DateTimeFormatter

/*
 * "Start later" (LaterEdit.kt) and the list of what is active and scheduled. Built only from Design.kt,
 * the small parts of RulesUi.kt (Choice, ChoiceGrid) and WeeklyUi.kt's 24h TimeStepper. Every time is
 * read in the rules' zone and says which day. Nothing here shows anything about the child's usage.
 */

internal object LaterWords {
    fun problem(p: LaterProblem): Int = when (p) {
        LaterProblem.START_PAST -> R.string.rl_err_START_PAST
        LaterProblem.END_NOT_AFTER_START -> R.string.rl_err_END_NOT_AFTER_START
        LaterProblem.TOO_LONG -> R.string.rl_err_TOO_LONG
        LaterProblem.TOO_MANY -> R.string.rl_err_TOO_MANY
        LaterProblem.NO_APP -> R.string.rl_err_NO_APP
    }

    /** "היום ב־18:00", "מחר ב־07:00", "ב־4.12 ב־07:00": the day in words, the time 24h, in the rules' zone. */
    @Composable
    fun dayAt(rules: Rules, t: Long, now: Long): String {
        val day = when (LaterEdit.dayOffset(rules, t, now)) {
            0L -> stringResource(R.string.rl_day_today)
            1L -> stringResource(R.string.rl_day_tomorrow)
            else -> stringResource(R.string.rl_day_date, DateTimeFormatter.ofPattern("d.M").format(Instant.ofEpochMilli(t).atZone(rules.zone)))
        }
        return stringResource(R.string.rl_day_at, day, "⁦" + RulesWords.at(rules, t) + "⁩")
    }

    /** "עד 19:00" when it ends on the day it starts ([sameDayAs]), else "עד מחר ב־07:00"; "עד שתסיימו" with no end. */
    @Composable
    fun until(rules: Rules, end: Long?, sameDayAs: Long, now: Long): String = when {
        end == null -> stringResource(R.string.rn_active_no_end)
        LaterEdit.dayOffset(rules, end, sameDayAs) == 0L -> stringResource(R.string.rn_active_until, RulesWords.at(rules, end))
        else -> stringResource(R.string.rn_active_until, dayAt(rules, end, now))
    }

    /** The second line of a row: active = "עד …" (as before); scheduled = "מתחיל היום ב־18:00 · עד 19:00". */
    @Composable
    fun row(rules: Rules, r: LaterRow, now: Long): String =
        if (!r.scheduled) until(rules, r.end, now, now)
        else stringResource(R.string.rl_row_starts, dayAt(rules, r.start, now)) + " · " + until(rules, r.end, r.start, now)
}

/**
 * The "start later" form inside one "right now" action: which day, the start time, how it ends, then ONE
 * "schedule" button (behind the app lock, through [onSend]). A refused form shows one plain sentence and
 * the button stays off: nothing is sent.
 */
@Composable
internal fun LaterPanel(
    form: LaterForm,
    rules: Rules,
    now: Long,
    inFlight: Int,
    clockNote: Boolean,
    busy: Boolean,
    appLabel: String?,
    onChange: (LaterForm) -> Unit,
    onSend: () -> Unit,
    onBack: () -> Unit,
) {
    val pc = LocalPColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (appLabel != null) Text(appLabel, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)

        SectionLabel(stringResource(R.string.rl_starts))
        ChoiceGrid(StartDay.entries, 3,
            label = { d -> stringResource(when (d) { StartDay.NOW -> R.string.rl_now; StartDay.TODAY -> R.string.rl_today; StartDay.TOMORROW -> R.string.rl_tomorrow }) },
            selected = { it == form.day }, enabled = !busy) { onChange(form.copy(day = it)) }
        if (form.day != StartDay.NOW) TimeStepper(stringResource(R.string.rl_start_time), form.startMin, !busy) { onChange(form.copy(startMin = it)) }

        SectionLabel(stringResource(R.string.rl_ends))
        val pickUntil = LaterEnd.Until(-1)
        val ends: List<LaterEnd> = LaterEdit.lengths(form.kind).map { LaterEnd.For(it) } + pickUntil + LaterEnd.NoEnd
        ChoiceGrid(ends, 3,
            label = { e ->
                when (e) {
                    is LaterEnd.For -> RulesWords.minutes(e.minutes)
                    is LaterEnd.Until -> stringResource(R.string.rl_until_pick)
                    LaterEnd.NoEnd -> stringResource(R.string.rn_until_i_end)
                }
            },
            selected = { e -> if (e is LaterEnd.Until) form.end is LaterEnd.Until else e == form.end }, enabled = !busy) { e ->
            onChange(form.copy(end = if (e is LaterEnd.Until) LaterEnd.Until((form.end as? LaterEnd.Until)?.minuteOfDay ?: LaterEdit.defaultUntil(form, rules, now)) else e))
        }
        (form.end as? LaterEnd.Until)?.let { u ->
            TimeStepper(stringResource(R.string.rl_end_time), u.minuteOfDay, !busy) { onChange(form.copy(end = LaterEnd.Until(it))) }
        }

        // What will happen, in one line with the days spelled out; or why it cannot.
        when (val p = LaterEdit.resolve(form, rules, now, inFlight)) {
            is LaterPlan.Ok -> {
                val start = p.from ?: now
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ClockGlyph(pc.ink, Modifier.size(16.dp))
                    Text(stringResource(R.string.rl_row_starts, LaterWords.dayAt(rules, start, now)) + " · " + LaterWords.until(rules, p.until, start, now),
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (clockNote) Message(stringResource(R.string.rn_time_not_trusted), Say.NOTE)
                PButton(onClick = onSend, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rl_schedule)) }
            }
            is LaterPlan.Refused -> {
                Message(stringResource(LaterWords.problem(p.problem)), Say.PROBLEM)
                PButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rl_schedule)) }
            }
        }
        PTextAction(stringResource(R.string.rl_back), onClick = onBack, enabled = !busy, modifier = Modifier.offset(x = (-10).dp))
    }
}
