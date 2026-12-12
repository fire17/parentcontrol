package com.fire17.parentcontrol.parent.ui2

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.HealthMapper
import com.fire17.parentcontrol.parent.logic.HomeChoice
import com.fire17.parentcontrol.parent.logic.HomeChoiceView
import com.fire17.parentcontrol.parent.logic.Impact
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.StylePick
import com.fire17.parentcontrol.parent.logic.StylePickView
import com.fire17.parentcontrol.parent.ui.ActionGroup
import com.fire17.parentcontrol.parent.ui.BackRow
import com.fire17.parentcontrol.parent.ui.Busy
import com.fire17.parentcontrol.parent.ui.HealthCard
import com.fire17.parentcontrol.parent.ui.HomeChoiceSection
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.ModeGlyph
import com.fire17.parentcontrol.parent.ui.Page
import com.fire17.parentcontrol.parent.ui.PageTitle
import com.fire17.parentcontrol.parent.ui.QuickSettingRow
import com.fire17.parentcontrol.parent.ui.RenameDialog
import com.fire17.parentcontrol.parent.ui.RequestCheckRow
import com.fire17.parentcontrol.parent.ui.RequestsSection
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.SectionLabel
import com.fire17.parentcontrol.parent.ui.StylePickerSection
import com.fire17.parentcontrol.parent.ui.Words
import com.fire17.parentcontrol.parent.ui.styleName

/*
 * Settings (§5.3, §5.4), slice 1: plain doors into the EXISTING screens and sections, each opened as its own
 * page. Slice 5 replaces this root with the designed one (values on every row). The Rules root (§5.2) is
 * RulesRoot.kt since slice 4. Every capability of the design's §3.3 table that exists today is reachable.
 */

// The Rules root moved to RulesRoot.kt (slice 4).

// ------------------------------------------------------------------------------------ Settings

@Composable
internal fun SettingsTab(controller: ParentController, go: Go) {
    val vault by controller.vault.collectAsState()
    val pc = LocalPColors.current
    TabPage {
        PageTitle(stringResource(R.string.home_settings))
        SectionLabel(stringResource(R.string.v2_children))
        ActionGroup {
            for (c in vault.children) {
                val m = modeOf(c)
                ValueRow(Words.childName(c.name), value = m?.let { stringResource(Words.mode(it)) } ?: if (c.v2.isV2 && c.v2.known != null) stringResource(R.string.v2_custom_day) else null,
                    leading = {
                        Box(Modifier.size(32.dp).clip(CircleShape).background(pc.box(m)), contentAlignment = Alignment.Center) {
                            if (m != null) ModeGlyph(m, pc.accent(m), Modifier.size(18.dp))
                        }
                    }) { go(Route(Kind.CHILD, c.id)) }
            }
            ValueRow(stringResource(R.string.v2_connect_child), divider = false, leading = { PlusGlyph(pc.ink, Modifier.size(18.dp)) }) { go(Route(Kind.CONNECT)) }
        }
        SectionLabel(stringResource(R.string.v2_this_phone))
        ActionGroup {
            ValueRow(stringResource(R.string.v2_notifications)) { go(Route(Kind.NOTIFICATIONS)) }
            ValueRow(stringResource(R.string.genie_title)) { go(Route(Kind.GENIE)) }
            ValueRow(stringResource(R.string.v2_shortcuts)) { go(Route(Kind.SHORTCUTS)) }
            ValueRow(stringResource(R.string.ot_title), divider = false) { go(Route(Kind.WATCH)) }
        }
    }
}

/** One child's settings (§5.4 order), each row opening the existing screen or section as its own page. */
@Composable
internal fun ChildSettingsPage(controller: ParentController, lock: AppLock, id: String, onChanged: () -> Unit, onBack: () -> Unit, go: Go,
                               guide: GuideUi, onGuideShown: () -> Unit) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    if (child == null) { LaunchedEffect(id) { onBack() }; return }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var lockError by remember { mutableStateOf<String?>(null) }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.lock_subtitle_change)
    val pc = LocalPColors.current
    val v2 = child.v2.isV2
    val known = child.known
    Page {
        BackRow(onBack)
        Text(Words.childName(child.name), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
        // Band B hidden (§4.8 S-guide-skip): one row on top that puts the card back on Home. Gone once complete.
        GuideHiddenRow(child, guide, onShown = onGuideShown)

        SectionLabel(stringResource(R.string.v2_what_child_sees))
        ActionGroup {
            ValueRow(stringResource(R.string.v2_home_screen), value = homeValue(child)) { go(Route(Kind.HOME_CHOICE, id)) }
            ValueRow(stringResource(R.string.v2_look), value = lookValue(child)) { go(Route(Kind.LOOK, id)) }
            // Slice 1: the three rows of §5.4 open the existing page that holds all three (split in slice 5).
            ValueRow(stringResource(R.string.v2_app_switcher)) { go(Route(Kind.KID_OPTS, id)) }
            ValueRow(stringResource(R.string.v2_block_screen)) { go(Route(Kind.KID_OPTS, id)) }
            ValueRow(stringResource(R.string.rq_title),
                value = if (v2) stringResource(if ((child.v2.pending?.draft?.look ?: child.v2.known!!.rules.look).childMayAsk) R.string.v2_on else R.string.v2_off) else null) {
                go(Route(Kind.REQUESTS, id))
            }
            ValueRow(stringResource(R.string.v2_heads_up), divider = false) { go(Route(Kind.KID_OPTS, id)) }
        }
        SectionLabel(stringResource(R.string.v2_people))
        ActionGroup {
            val n = (child.v2.editBase()?.contacts ?: child.editBase()?.contacts)?.size ?: 0
            ValueRow(stringResource(R.string.v2_parents_numbers), value = plural(R.plurals.v2_numbers, n)) { go(Route(Kind.CONTACTS, id)) }
            ValueRow(stringResource(R.string.v2_another_parent), divider = false) { go(Route(Kind.ADD_PARENT, id)) }
        }
        SectionLabel(stringResource(R.string.child_default_name))
        ActionGroup {
            ValueRow(stringResource(R.string.v2_health), value = healthValue(child)) { go(Route(Kind.HEALTH, id)) }
            ValueRow(stringResource(R.string.v2_override_code), divider = known == null) { go(Route(Kind.PIN, id)) }
            if (known != null) InfoRow(stringResource(R.string.app_version, known.appVersion))
        }
        ActionGroup {
            ValueRow(stringResource(R.string.v2_rename)) { renaming = true }
            ValueRow(stringResource(R.string.v2_remove), danger = true, divider = false) { removing = true }
        }
    }
    if (renaming) RenameDialog(Words.childName(child.name), onDismiss = { renaming = false }) { controller.renameChild(id, it) }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        text = { Text(stringResource(R.string.remove_confirm)) },
        confirmButton = {
            TextButton(onClick = {
                lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) { removing = false; controller.removeChild(id); guide.forget(id); onChanged(); onBack() }
            }) { Text(stringResource(R.string.action_remove)) }
        },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.button_cancel)) } },
    )
}

@Composable
private fun homeValue(c: Child): String? = when (val v = HomeChoice.view(c)) {
    is HomeChoiceView.Pick -> stringResource(if (v.shown == com.fire17.parentcontrol.core.Enforce.LAUNCHER) R.string.home_choice_ours else R.string.home_choice_phone)
    else -> null
}

@Composable
private fun lookValue(c: Child): String? = when (val v = StylePick.view(c)) {
    is StylePickView.Pick -> stringResource(styleName(v.shown)) + if (v.choose?.on == true) stringResource(R.string.v2_child_chooses) else ""
    else -> null
}

@Composable
private fun healthValue(c: Child): String? {
    val k = c.known ?: return null
    val n = HealthMapper.lines(k.health, k.policy.mode, k.tier, HomeChoice.lockOnly(c)).count { it.impact != Impact.INFO }
    return when (n) {
        0 -> stringResource(R.string.v2_health_ok)
        1 -> stringResource(R.string.v2_health_one)
        else -> stringResource(R.string.v2_health_many, n)
    }
}

// ------------------------------------------------------------------------------------ small pages around existing sections

/** A page that runs its section's changes behind the app lock, shows the result, and refreshes the child on open. */
@Composable
private fun SectionPage(controller: ParentController, lock: AppLock, id: String, onChanged: () -> Unit, onBack: () -> Unit,
                        body: @Composable (Child, Actor) -> Unit) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    if (child == null) { LaunchedEffect(id) { onBack() }; return }
    val actor = rememberActor(lock, onChanged)
    var reading by remember { mutableStateOf(true) }
    LaunchedEffect(id) { controller.refresh(id); reading = false }
    Page {
        BackRow(onBack)
        if (reading) Busy(R.string.working)
        body(child, actor)
        actor.lockError?.let { Message(stringResource(R.string.lock_failed, it), Say.PROBLEM) }
        actor.result?.takeIf { it != com.fire17.parentcontrol.parent.logic.NetResult.OK }?.let { Message(stringResource(Words.result(it)), Say.PROBLEM) }
    }
}

@Composable
internal fun RequestsPage(controller: ParentController, lock: AppLock, id: String, onChanged: () -> Unit, onBack: () -> Unit) =
    SectionPage(controller, lock, id, onChanged, onBack) { child, actor ->
        if (child.v2.isV2) RequestsSection(controller, child, actor.busy) { a -> actor.run(a) }
        else { SectionLabel(stringResource(R.string.rq_title)); Message(stringResource(R.string.rn_update_kid), Say.NOTE) }
    }

@Composable
internal fun HomeChoicePage(controller: ParentController, lock: AppLock, id: String, onChanged: () -> Unit, onBack: () -> Unit) =
    SectionPage(controller, lock, id, onChanged, onBack) { child, actor ->
        if (HomeChoice.view(child) == HomeChoiceView.Hidden) {
            SectionLabel(stringResource(R.string.home_choice_title)); Message(stringResource(R.string.home_choice_update_kid), Say.NOTE)
        } else HomeChoiceSection(controller, child, actor.busy) { a -> actor.run(a) }
    }

@Composable
internal fun LookPage(controller: ParentController, lock: AppLock, id: String, onChanged: () -> Unit, onBack: () -> Unit) =
    SectionPage(controller, lock, id, onChanged, onBack) { child, actor ->
        if (StylePick.view(child) == StylePickView.Hidden) {
            SectionLabel(stringResource(R.string.style_title)); Message(stringResource(R.string.style_update_kid), Say.NOTE)
        } else StylePickerSection(controller, child, actor.busy, initialOpen = true) { a -> actor.run(a) }
    }

@Composable
internal fun HealthPage(controller: ParentController, id: String, onBack: () -> Unit) {
    val vault by controller.vault.collectAsState()
    val child = vault.child(id)
    if (child == null) { LaunchedEffect(id) { onBack() }; return }
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.v2_health))
        val k = child.known
        if (k == null) Message(stringResource(R.string.child_no_state), Say.NOTE)
        else HealthCard(k.health, k.policy.mode, k.tier, k.appVersion, HomeChoice.lockOnly(child))
    }
}

@Composable
internal fun NotificationsPage(controller: ParentController, onBack: () -> Unit) {
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.v2_notifications))
        RequestCheckRow(controller)
    }
}

@Composable
internal fun ShortcutsPage(onBack: () -> Unit) {
    Page {
        BackRow(onBack)
        PageTitle(stringResource(R.string.v2_shortcuts))
        QuickSettingRow()
    }
}
