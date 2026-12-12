package com.fire17.parentcontrol.parent.ui2.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.ui.ActionGroup
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.ModeGlyph
import com.fire17.parentcontrol.parent.ui.OkGlyph
import com.fire17.parentcontrol.parent.ui.PButton
import com.fire17.parentcontrol.parent.ui.PField
import com.fire17.parentcontrol.parent.ui.PQuietButton
import com.fire17.parentcontrol.parent.ui.PTextAction
import com.fire17.parentcontrol.parent.ui.PageTitle
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.rowDivider

/*
 * Steps 2 to 6 of the first run (PARENT-V2-DESIGN §4.2 to §4.6) as plain pages: every page draws only
 * what it is given and reports taps. The sequencing (timers, dialogs, the lock prompt, pairing) lives in
 * FirstRun.kt, so each page can be pictured in every state.
 */

// ------------------------------------------------------------------------------------ step 2: sign-in (a mock)

/**
 * Looks like a sign-in page and says plainly there is nothing behind it. It stores NOTHING and takes no
 * input at all: no email, no phone, no password field, no brand buttons, no network.
 */
@Composable
internal fun SignInStep(notYet: Boolean, onAccount: () -> Unit, onContinue: () -> Unit) {
    val c = LocalPColors.current
    StepPage(
        dot = 0, skip = stringResource(R.string.v2_first_skip), onSkip = onContinue,
        bottom = {
            PButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.v2_first_no_account)) }
        },
    ) {
        PageTitle(stringResource(R.string.v2_first_signin_title), stringResource(R.string.v2_first_signin_body))
        PQuietButton(onClick = onAccount, enabled = !notYet, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.v2_first_signin_account), modifier = Modifier.weight(1f))
            Box(Modifier.clip(RoundedCornerShape(50)).background(c.surfaceAlt).padding(horizontal = 10.dp, vertical = 3.dp)) {
                Text(stringResource(R.string.v2_first_soon), style = MaterialTheme.typography.labelMedium, color = c.inkMuted)
            }
        }
        if (notYet) Message(stringResource(R.string.v2_first_signin_not_yet), Say.NOTE)
    }
}

// ------------------------------------------------------------------------------------ step 3: the name

/** Required (pairing refuses without it). Two chips fill the field; "Continue" saves it through setParentName. */
@Composable
internal fun NameStep(
    name: String,
    invalid: Boolean,
    showDots: Boolean,
    onName: (String) -> Unit,
    onContinue: () -> Unit,
    focus: FocusRequester? = null,
) {
    val c = LocalPColors.current
    StepPage(
        dot = if (showDots) 1 else null, skip = null, onSkip = {},
        bottom = { PButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.button_continue)) } },
    ) {
        PageTitle(stringResource(R.string.v2_first_name_title), stringResource(R.string.v2_first_name_body))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (chip in listOf(stringResource(R.string.v2_first_chip_mum), stringResource(R.string.v2_first_chip_dad))) {
                val on = name.trim() == chip
                Box(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50))
                        .background(if (on) c.ink else c.surface)
                        .border(1.dp, if (on) c.ink else c.outline, RoundedCornerShape(50))
                        .clickable(role = Role.Button) { onName(chip) }
                        .padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(chip, style = MaterialTheme.typography.titleSmall, color = if (on) c.onInk else c.ink)
                }
            }
        }
        PField(
            value = name, onValueChange = onName, label = stringResource(R.string.welcome_name_hint),
            modifier = if (focus != null) Modifier.focusRequester(focus) else Modifier,
            error = if (invalid) stringResource(R.string.welcome_name_invalid) else null,
        )
        Text(stringResource(R.string.v2_first_name_where), style = MaterialTheme.typography.bodySmall, color = c.inkMuted, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

// ------------------------------------------------------------------------------------ step 4: two confirmations

/** Notifications: [ON] = Android 12 or older, where there is no dialog. */
internal enum class NotifAnswer { PENDING, ALLOWED, ON, REFUSED }

/** The app lock: [NO_LOCK] = the phone has no screen lock, nothing to confirm with. */
internal enum class LockAnswer { PENDING, ON, CANCELLED, NO_LOCK }

/** What the confirmations page shows. [current] = the row being asked now (0, 1), or null when nothing is being asked. */
internal data class PermsState(
    val notif: NotifAnswer = NotifAnswer.PENDING,
    val lock: LockAnswer = LockAnswer.PENDING,
    val current: Int? = 0,
    /** The system dialog / the lock prompt was opened (saved: after a recreation an unanswered row is resolved, never left pending). */
    val notifAsked: Boolean = false,
    val lockAsked: Boolean = false,
) {
    val notifDone get() = notif != NotifAnswer.PENDING
    val lockDone get() = lock != LockAnswer.PENDING
    /** Both answered yes: the page moves on by itself. */
    val allGood get() = (notif == NotifAnswer.ALLOWED || notif == NotifAnswer.ON) && lock == LockAnswer.ON
}

@Composable
internal fun PermsStep(s: PermsState, continueEnabled: Boolean, onRetryLock: () -> Unit, onContinue: () -> Unit, onSkip: () -> Unit) {
    StepPage(
        dot = 2, skip = stringResource(R.string.v2_first_skip), onSkip = onSkip,
        bottom = {
            PButton(onClick = onContinue, enabled = continueEnabled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (s.lock == LockAnswer.NO_LOCK) R.string.lock_continue_anyway else R.string.button_continue))
            }
        },
    ) {
        PageTitle(stringResource(R.string.v2_first_perms_title), stringResource(R.string.v2_first_perms_body))
        ActionGroup {
            PermRow(
                number = 1, current = s.current == 0, divider = true,
                title = stringResource(R.string.v2_first_perm_notif), why = stringResource(R.string.v2_first_perm_notif_why),
            ) {
                when (s.notif) {
                    NotifAnswer.PENDING -> Unit
                    NotifAnswer.ALLOWED -> Message(stringResource(R.string.v2_first_notif_allowed), Say.OK)
                    NotifAnswer.ON -> Message(stringResource(R.string.v2_first_notif_on), Say.OK)
                    NotifAnswer.REFUSED -> Message(stringResource(R.string.v2_first_notif_refused), Say.NOTE)
                }
            }
            PermRow(
                number = 2, current = s.current == 1, divider = false,
                title = stringResource(R.string.v2_first_perm_lock), why = stringResource(R.string.v2_first_perm_lock_why),
            ) {
                when (s.lock) {
                    LockAnswer.PENDING -> Unit
                    LockAnswer.ON -> Message(stringResource(R.string.v2_first_lock_on), Say.OK)
                    LockAnswer.CANCELLED -> {
                        Message(stringResource(R.string.v2_first_lock_cancelled), Say.NOTE)
                        PTextAction(stringResource(R.string.v2_try_again), onClick = onRetryLock, modifier = Modifier.offset(x = (-10).dp))
                    }
                    LockAnswer.NO_LOCK -> {
                        Message(stringResource(R.string.lock_none_title), Say.PROBLEM)
                        Text(stringResource(R.string.lock_unavailable), style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted)
                    }
                }
            }
        }
    }
}

/** One confirmation: its number in a disc, title, why, and the answer under it. The row being asked has a 1.5 dp ink edge. */
@Composable
private fun PermRow(number: Int, current: Boolean, divider: Boolean, title: String, why: String, answer: @Composable () -> Unit) {
    val c = LocalPColors.current
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.fillMaxWidth().rowDivider(divider && !current, c.hairline, inset = 16).padding(4.dp)
            .then(if (current) Modifier.border(1.5.dp, c.ink, shape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (current) c.ink else c.surfaceAlt), contentAlignment = Alignment.Center) {
            Text(number.toString(), style = MaterialTheme.typography.labelMedium, color = if (current) c.onInk else c.inkMuted)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.ink)
            Text(why, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            answer()
        }
    }
}

// ------------------------------------------------------------------------------------ step 5: connect

/** What the connect page shows. [scanned] = a `pcontrol:` link arrived (camera scan) and filled [text]. */
internal data class ConnectState(
    val text: String = "",
    val scanned: Boolean = false,
    val fieldOpen: Boolean = false,
    val busy: Boolean = false,
    val failure: Int? = null,
    val cameraMissing: Boolean = false,
)

@Composable
internal fun ConnectStep(
    s: ConnectState,
    later: Boolean,
    onText: (String) -> Unit,
    onPaste: () -> Unit,
    onOpenField: () -> Unit,
    onCamera: () -> Unit,
    onConnect: () -> Unit,
    onLater: () -> Unit,
    /** Outside the first run (the shell): a back row instead of the first-run dots. */
    onBack: (() -> Unit)? = null,
) {
    val c = LocalPColors.current
    val canConnect = s.scanned || s.text.isNotBlank()
    StepPage(
        dot = if (onBack == null) 3 else null, skip = if (later) stringResource(R.string.v2_first_later) else null, onSkip = onLater,
        top = onBack?.let { { com.fire17.parentcontrol.parent.ui.BackRow(it) } },
        bottom = {
            if (s.busy) Working(R.string.pair_working)
            s.failure?.let { Message(stringResource(it), Say.PROBLEM, Modifier.fillMaxWidth()) }
            if (canConnect) PButton(onClick = onConnect, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pair_button)) }
            else if (!s.cameraMissing) PButton(onClick = onCamera, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.v2_first_camera)) }
            else Text(stringResource(R.string.v2_first_camera_missing), style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            if (!s.scanned && !s.fieldOpen) PTextAction(stringResource(R.string.v2_first_paste_instead), onClick = onOpenField, color = c.inkMuted)
        },
    ) {
        PageTitle(stringResource(R.string.v2_first_connect_title))
        if (s.scanned) {
            ActionGroup {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Message(stringResource(R.string.pair_scanned), Say.OK)
                }
            }
        } else {
            ActionGroup {
                val lines = listOf(R.string.v2_first_connect_1, R.string.v2_first_connect_2, R.string.v2_first_connect_3)
                lines.forEachIndexed { i, line ->
                    Row(
                        Modifier.fillMaxWidth().rowDivider(i < lines.lastIndex, c.hairline, inset = 16).padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(c.surfaceAlt), contentAlignment = Alignment.Center) {
                            Text((i + 1).toString(), style = MaterialTheme.typography.labelMedium, color = c.inkMuted)
                        }
                        Text(stringResource(line), style = MaterialTheme.typography.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                    }
                }
            }
            // A kid app older than 0.9.4 has no "show the connection code" button: the long-press way (muted).
            Text(stringResource(R.string.v2_first_connect_older), style = MaterialTheme.typography.bodySmall, color = c.inkMuted,
                modifier = Modifier.padding(horizontal = 4.dp))
            if (s.fieldOpen) {
                PField(
                    value = s.text, onValueChange = onText, label = stringResource(R.string.v2_first_text_label),
                    helper = stringResource(R.string.v2_first_text_helper), singleLine = false, minLines = 3,
                )
                PQuietButton(onClick = onPaste) { Text(stringResource(R.string.pair_paste)) }
            }
        }
    }
}

// ------------------------------------------------------------------------------------ step 6: connected

/** What pairing returned, and nothing else about the child: its name as the phone gave it, its mode, its setup health. */
internal data class ConnectedInfo(
    val childId: String,
    val deviceName: String,
    val mode: Mode?,
    val already: Boolean,
    /** null = no state came back; else true when a permission is missing on the child's phone. */
    val missing: Boolean?,
    /** true when what is missing matters in the current mode (a problem), false when it is only a note. */
    val missingMatters: Boolean,
)

@Composable
internal fun ConnectedStep(
    info: ConnectedInfo,
    name: String,
    nameInvalid: Boolean,
    ring: Float,
    onName: (String) -> Unit,
    onHome: () -> Unit,
) {
    val c = LocalPColors.current
    StepPage(
        dot = null, skip = null, onSkip = {},
        bottom = { PButton(onClick = onHome, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.v2_first_go_home)) } },
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
            ConnectedMark(info.mode, ring)
        }
        val modeName = info.mode?.let { stringResource(com.fire17.parentcontrol.parent.ui.Words.mode(it)) }
        val shown = info.deviceName.ifBlank { stringResource(R.string.child_default_name) }
        PageTitle(
            stringResource(R.string.v2_first_connected),
            when {
                info.already -> stringResource(R.string.pair_ok_already)
                modeName == null -> stringResource(R.string.v2_first_connected_no_state)
                else -> stringResource(R.string.v2_first_connected_body, shown, modeName)
            },
        )
        PField(
            value = name, onValueChange = onName, label = stringResource(R.string.v2_first_phone_name),
            helper = stringResource(R.string.v2_first_phone_name_helper),
            error = if (nameInvalid) stringResource(R.string.welcome_name_invalid) else null,
        )
        when (info.missing) {
            null -> Unit
            false -> Message(stringResource(R.string.health_ok), Say.OK)
            true -> Message(stringResource(R.string.v2_first_health_missing), if (info.missingMatters) Say.PROBLEM else Say.NOTE)
        }
    }
}

/**
 * K1: a 72 dp disc in the mode's box colour with its glyph; a 2 dp ring in the mode's accent draws around
 * it in the first 500 ms ([ring] 0..0.714), then a tick draws in the next 200 ms (to 1.0). Once.
 */
@Composable
internal fun ConnectedMark(mode: Mode?, ring: Float) {
    val c = LocalPColors.current
    val accent = c.accent(mode)
    val box = c.box(mode)
    val tickColor = c.onMode
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(box), contentAlignment = Alignment.Center) {
            if (mode != null) ModeGlyph(mode, accent, Modifier.size(34.dp)) else OkGlyph(accent, Modifier.size(30.dp))
        }
        Canvas(Modifier.size(96.dp)) {
            val r = 44.dp.toPx()
            val center = Offset(size.width / 2, size.height / 2)
            val sweep = (ring / (500f / 700f)).coerceIn(0f, 1f)
            if (sweep > 0f) drawArc(
                accent, startAngle = -90f, sweepAngle = 360f * sweep, useCenter = false,
                topLeft = Offset(center.x - r, center.y - r), size = Size(2 * r, 2 * r),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
            // the tick: a small accent disc on the ring at the end-bottom, its stroke drawn along the path
            val tick = ((ring - 500f / 700f) / (200f / 700f)).coerceIn(0f, 1f)
            if (tick > 0f) {
                val k = 12.dp.toPx()
                val at = Offset(center.x + r * 0.70710677f, center.y + r * 0.70710677f)
                drawCircle(accent, radius = k, center = at)
                val a = Offset(at.x - 0.45f * k, at.y + 0.02f * k)
                val b = Offset(at.x - 0.12f * k, at.y + 0.34f * k)
                val e = Offset(at.x + 0.48f * k, at.y - 0.32f * k)
                val p = Path().apply {
                    moveTo(a.x, a.y)
                    val first = (tick / 0.4f).coerceAtMost(1f)
                    lineTo(a.x + (b.x - a.x) * first, a.y + (b.y - a.y) * first)
                    if (tick > 0.4f) {
                        val second = (tick - 0.4f) / 0.6f
                        lineTo(b.x + (e.x - b.x) * second, b.y + (e.y - b.y) * second)
                    }
                }
                drawPath(p, tickColor, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

// ------------------------------------------------------------------------------------ the "try it now" card (Home)

/**
 * The first "it works" (§4.6), for HOME, not for the first run. Place it at the top of Home (above the
 * needs-you stack, below the child chips) when the first run ended with a connected child
 * (FirstRun's onDone got a child id). It goes away for good when the first change to that child succeeds
 * (NetResult.OK from a Home action) or "Got it" is tapped; the shell keeps that in its own small flag.
 * [rulesV2] = the child's phone speaks rules v2 (child.v2.isV2): the trial is the temporary lock, which
 * leaves no trace on the normal day; an older kid app gets "choose a mode". Nothing is sent from here.
 */
@Composable
fun TryItCard(rulesV2: Boolean, onDismiss: () -> Unit) {
    val c = LocalPColors.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surface).border(1.5.dp, c.ink, RoundedCornerShape(24.dp))
            .padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(if (rulesV2) R.string.v2_tryit_v2 else R.string.v2_tryit_v1),
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content), color = c.ink,
            modifier = Modifier.padding(end = 10.dp),
        )
        PTextAction(stringResource(R.string.v2_tryit_dismiss), onClick = onDismiss, modifier = Modifier.offset(x = (-10).dp))
    }
}
