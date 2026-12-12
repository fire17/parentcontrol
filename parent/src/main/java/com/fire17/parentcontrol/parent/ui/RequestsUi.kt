package com.fire17.parentcontrol.parent.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.ChildRequest
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.RequestCheck
import com.fire17.parentcontrol.parent.logic.AppsResult
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RequestOps

/*
 * The child's requests on the child screen, above "Right now" (RULES-V2 §4.7, §6.4 pull). One switch
 * (the parent allows asking; `look.childMayAsk`, OFF by default, a passive edit with set_rules) and, when
 * it is on, the waiting requests: each with Approve (15 / 30 / 60 min, starting at what the child asked
 * for) and "Not now". Every change goes through [run] = the app lock. Requests arrive by PULL only: when
 * the app opens, on refresh, and (optional, off by default) in the background check (RequestCheck.kt).
 */

/** The requests section for a v2 child. [run] wraps each action in the app lock (ChildScreen's `act`). */
@Composable
internal fun RequestsSection(controller: ParentController, child: Child, busy: Boolean, run: (suspend () -> NetResult) -> Unit) {
    val known = child.v2.known?.takeIf { child.v2.isV2 } ?: return
    val id = child.id
    val rules = known.rules
    val inbox by controller.inbox.all.collectAsState()
    val requests = remember(inbox, id) { controller.inbox.of(id) }
    val mayAsk = (child.v2.pending?.draft?.look ?: rules.look).childMayAsk
    val pc = LocalPColors.current

    // App names for the requests (the child's phone sends the package only). Fetched once per set of apps.
    var labels by remember(id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val pkgs = requests.mapNotNull { it.pkg }.toSet()
    LaunchedEffect(id, pkgs) {
        if (pkgs.isNotEmpty() && !labels.keys.containsAll(pkgs)) {
            (controller.apps(id) as? AppsResult.Ok)?.let { r -> labels = r.apps.associate { it.pkg to it.label } }
        }
    }

    SectionLabel(stringResource(R.string.rq_title))
    ToneCard(Tone.PLAIN) {
        Row(Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.rq_switch_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.rq_switch_desc), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
            }
            Switch(checked = mayAsk, enabled = !busy, onCheckedChange = { on ->
                run { controller.applyRules(id, withAsking(child, rules, on), child.v2.editFrom()) }
            })
        }
    }
    if (!mayAsk && requests.isEmpty()) return
    if (requests.isEmpty()) {
        Message(stringResource(R.string.rq_none), Say.NOTE)
    } else {
        val onceName = stringResource(R.string.rq_once_name, "%s")
        for (r in requests) {
            val label = r.pkg?.let { labels[it] }?.ifBlank { null } ?: r.pkg.orEmpty()
            RequestCard(rules, r, label, answering = RequestOps.isAnswering(child.v2, r.id), busy = busy,
                onAnswer = { yes, minutes -> run { controller.answer(id, r, yes, minutes, onceName.replace("%s", label)) } })
        }
    }
    Text(stringResource(R.string.rq_pull_note), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted,
        modifier = Modifier.padding(horizontal = 4.dp))
}

/** The passive rules with asking switched [on] (on top of a waiting edit, if any). */
private fun withAsking(child: Child, rules: Rules, on: Boolean): PassiveRules {
    val base = child.v2.editBase() ?: PassiveRules.of(rules)
    return base.copy(look = base.look.copy(childMayAsk = on))
}

/** One request: the app, how long, when it was sent; approve for 15 / 30 / 60 minutes, or "Not now". */
@Composable
internal fun RequestCard(rules: Rules, r: ChildRequest, label: String, answering: Boolean, busy: Boolean, onAnswer: (Boolean, Int) -> Unit) {
    val pc = LocalPColors.current
    var minutes by remember(r.id) { mutableStateOf(RequestOps.defaultMinutes(r)) }
    ToneCard(Tone.WAIT) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TilesGlyph(pc.ink, Modifier.padding(top = 4.dp).size(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val wants = r.wantMin?.let { stringResource(R.string.rq_wants, RulesWords.minutes(it)) }
                    val sent = stringResource(R.string.rq_sent_at, RulesWords.at(rules, r.at))
                    Text(listOfNotNull(wants, sent).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                }
            }
            if (answering) {
                Message(stringResource(R.string.rq_answering), Say.WAIT)
            } else {
                Text(stringResource(R.string.rq_approve_for), style = MaterialTheme.typography.labelMedium, color = pc.inkMuted)
                ChoiceGrid(RequestOps.CHOICES, 3, label = { m -> RulesWords.minutes(m) }, selected = { it == minutes }, enabled = !busy) { minutes = it }
                PButton(onClick = { onAnswer(true, minutes) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.rq_approve, RulesWords.minutes(minutes)))
                }
                PTextAction(stringResource(R.string.rq_deny), enabled = !busy, onClick = { onAnswer(false, minutes) }, modifier = Modifier.offset(x = (-10).dp))
            }
        }
    }
}

/** On the home screen, under a child's card: "asks permission" when requests wait. Nothing otherwise. */
@Composable
internal fun RequestsBadge(controller: ParentController, childId: String) {
    val inbox by controller.inbox.all.collectAsState()
    val n = remember(inbox, childId) { controller.inbox.of(childId).size }
    if (n == 0) return
    Message(if (n == 1) stringResource(R.string.rq_badge_one) else stringResource(R.string.rq_badge, n), Say.WAIT,
        modifier = Modifier.padding(horizontal = 8.dp))
}

/**
 * Home settings: "check for requests in the background" (OFF by default, RequestCheck.kt). Being shown
 * (= the app was opened and unlocked) is also the "pull when the app opens": the phones of children who
 * may ask are read once.
 */
@Composable
internal fun RequestCheckRow(controller: ParentController) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(RequestCheck.isEnabled(ctx)) }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { controller.checkRequests() } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> denied = !granted }
    fun set(v: Boolean) {
        if (!RequestCheck.setEnabled(ctx, v)) return
        on = v
        denied = false
        if (v && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    ToneCard(Tone.PLAIN) {
        Row(Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.rq_check_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.rq_check_desc), style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted)
                if (denied) Text(stringResource(R.string.quick_setting_denied), style = MaterialTheme.typography.bodySmall, color = Warn)
            }
            Switch(checked = on, onCheckedChange = { set(it) })
        }
    }
}
