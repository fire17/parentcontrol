package com.fire17.parentcontrol.parent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.HomeChoice
import com.fire17.parentcontrol.parent.logic.HomeChoiceView
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.ParentController

/*
 * "מסך הבית בטלפון של הילד" on the child's page: two choices, each with one plain sentence, and the
 * one-line note that going back to our home screen needs a tap on the child's phone. Saved as a normal
 * passive edit ([ParentController.applyRules]) through [run], which is the child page's own action
 * wrapper (app lock, busy, result line). A waiting edit is marked like a waiting mode. Built only from
 * Design.kt / RulesUi.kt parts.
 */

@Composable
internal fun HomeChoiceSection(controller: ParentController, child: Child, busy: Boolean, run: (suspend () -> NetResult) -> Unit) {
    when (val v = HomeChoice.view(child)) {
        HomeChoiceView.Hidden -> Unit
        HomeChoiceView.NeedsKidUpdate -> {
            SectionLabel(stringResource(R.string.home_choice_title))
            Message(stringResource(R.string.home_choice_update_kid), Say.NOTE)
        }
        is HomeChoiceView.Pick -> {
            SectionLabel(stringResource(R.string.home_choice_title))
            ToneCard(Tone.PLAIN) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val pc = LocalPColors.current
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (e in listOf(Enforce.LAUNCHER, Enforce.LOCK_ONLY)) {
                            Choice(stringResource(label(e)), selected = v.shown == e, modifier = Modifier.weight(1f), enabled = !busy) {
                                if (v.shown != e) {
                                    val d = HomeChoice.draft(child, e)
                                    if (d != null) run { controller.applyRules(child.id, d, child.v2.editFrom()) }
                                }
                            }
                        }
                    }
                    Text(stringResource(desc(v.shown)), style = MaterialTheme.typography.bodyMedium)
                    if (v.waiting != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClockGlyph(Wait, Modifier.size(16.dp))
                        Text(stringResource(R.string.home_choice_waiting), style = MaterialTheme.typography.bodySmall, color = Wait)
                    }
                    Text(stringResource(R.string.home_choice_back_note), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                }
            }
        }
    }
}

private fun label(e: Enforce): Int = if (e == Enforce.LAUNCHER) R.string.home_choice_ours else R.string.home_choice_phone

private fun desc(e: Enforce): Int = if (e == Enforce.LAUNCHER) R.string.home_choice_ours_desc else R.string.home_choice_phone_desc
