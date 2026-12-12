package com.fire17.parentcontrol.parent.ui2.onboarding

import android.content.ActivityNotFoundException
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.KidAppShare
import com.fire17.parentcontrol.parent.logic.KidApp
import com.fire17.parentcontrol.parent.ui.ActionGroup
import com.fire17.parentcontrol.parent.ui.BackRow
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.PButton
import com.fire17.parentcontrol.parent.ui.PQuietButton
import com.fire17.parentcontrol.parent.ui.PTextAction
import com.fire17.parentcontrol.parent.ui.PageTitle
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.rowDivider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// ------------------------------------------------------------------------------------ step 5 opens with one question

/**
 * `A-connect-ask` (§4.5): is the kid app already on the child's phone? "Yes" → the three steps; "Not yet" →
 * the install page; the text link → the three steps with the paste field open; "Later" in the first run only.
 */
@Composable
internal fun ConnectAskStep(later: Boolean, onYes: () -> Unit, onNotYet: () -> Unit, onPastedText: () -> Unit, onLater: () -> Unit,
                            /** Outside the first run (the shell): a back row instead of the first-run dots. */
                            onBack: (() -> Unit)? = null) {
    val c = LocalPColors.current
    StepPage(
        dot = if (onBack == null) 3 else null, skip = if (later) stringResource(R.string.v2_first_later) else null, onSkip = onLater,
        top = onBack?.let { { BackRow(it) } },
        bottom = {
            PButton(onClick = onYes, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.v2_ask_yes)) }
            PQuietButton(onClick = onNotYet, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.v2_ask_not_yet)) }
            PTextAction(stringResource(R.string.v2_ask_other_parent), onClick = onPastedText, color = c.inkMuted)
        },
    ) {
        PageTitle(stringResource(R.string.v2_first_connect_title), stringResource(R.string.v2_ask_question))
    }
}

// ------------------------------------------------------------------------------------ the install page (§4.6, share only)

/** What the install page shows. [app] null + [loaded] = this build carries no kid app (the fallback line). */
internal data class InstallState(
    val app: KidApp? = null,
    val loaded: Boolean = false,
    val busy: Boolean = false,
    val shared: Boolean = false,
    val failed: Boolean = false,
)

/**
 * `A-install` as a plain page. [forUpdate] = opened for "the kid app is out of date" (`S-old-kid`): the
 * other title and the other last button. The scan way (I6) is not built (Q5): no line, no link to it.
 */
@Composable
internal fun InstallStep(s: InstallState, forUpdate: Boolean, onBack: () -> Unit, onShare: () -> Unit, onInstalled: () -> Unit) {
    val c = LocalPColors.current
    StepPage(
        dot = null, skip = null, onSkip = {},
        top = { BackRow(onBack) },
        bottom = {
            PButton(onClick = onInstalled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (forUpdate) R.string.v2_install_updated else R.string.v2_install_done))
            }
        },
    ) {
        val app = s.app
        PageTitle(
            stringResource(if (forUpdate) R.string.v2_install_title_update else R.string.v2_install_title),
            if (s.loaded && app == null) stringResource(R.string.v2_install_body_none) else stringResource(R.string.v2_install_body),
        )
        if (app != null) {
            val size = app.sizeBytes?.let { stringResource(R.string.v2_install_size_mb, String.format(Locale.US, "%.1f", it / 1_000_000.0)) }
            Text(
                if (size != null) stringResource(R.string.v2_install_version, app.version, size) else stringResource(R.string.v2_install_version_only, app.version),
                style = MaterialTheme.typography.bodySmall, color = c.inkMuted, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        ActionGroup {
            if (app != null) {
                InstallBlock(1, stringResource(R.string.v2_install_send), divider = true) {
                    Text(stringResource(R.string.v2_install_send_body), style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
                    if (s.busy) Working(R.string.v2_install_preparing)
                    PButton(onClick = onShare, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.v2_install_share)) }
                    if (s.failed) Message(stringResource(R.string.v2_install_share_failed), Say.PROBLEM)
                    else if (s.shared) Message(stringResource(R.string.v2_install_sent), Say.NOTE)
                }
            }
            InstallBlock(if (app != null) 2 else 1, stringResource(R.string.v2_install_on_child), divider = false) {
                for (line in listOf(R.string.v2_install_line_1, R.string.v2_install_line_2, R.string.v2_install_line_3, R.string.v2_install_line_4)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 9.dp).size(5.dp).clip(CircleShape).background(c.inkMuted))
                        Text(stringResource(line), style = MaterialTheme.typography.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallBlock(number: Int, title: String, divider: Boolean, content: @Composable () -> Unit) {
    val c = LocalPColors.current
    Row(
        Modifier.fillMaxWidth().rowDivider(divider, c.hairline, inset = 16).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(c.surfaceAlt), contentAlignment = Alignment.Center) {
            Text(number.toString(), style = MaterialTheme.typography.labelMedium, color = c.inkMuted)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.ink)
            content()
        }
    }
}

/**
 * The install page with its behaviour, for the first run AND for the shell (from Settings, "+", or a child
 * whose kid app is out of date: [forUpdate] = true). Reads [KidAppShare.source]; "Share the file" copies the
 * carried APK to `cacheDir/share/` and opens Android's share sheet; the copy is deleted when the page is left
 * (and at every app start, by MainActivity in the -Pnext build). [onInstalled] is always enabled: the app
 * cannot know whether the install happened.
 */
@Composable
fun KidInstallPage(forUpdate: Boolean, onBack: () -> Unit, onInstalled: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var s by remember { mutableStateOf(InstallState()) }
    val chooserTitle = stringResource(R.string.v2_install_share)
    LaunchedEffect(Unit) {
        val app = withContext(Dispatchers.IO) { KidAppShare.source(ctx).carried() }
        s = s.copy(app = app, loaded = true)
    }
    DisposableEffect(Unit) { onDispose { KidAppShare.cleanup(ctx) } }
    androidx.activity.compose.BackHandler(onBack = onBack)
    InstallStep(
        s, forUpdate, onBack = onBack, onInstalled = onInstalled,
        onShare = {
            val app = s.app ?: return@InstallStep
            s = s.copy(busy = true, failed = false)
            scope.launch {
                val intent = withContext(Dispatchers.IO) { KidAppShare.prepare(ctx, app, chooserTitle) }
                val ok = intent != null && try { ctx.startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
                s = s.copy(busy = false, shared = ok, failed = !ok)
            }
        },
    )
}
