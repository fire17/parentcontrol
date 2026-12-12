package com.fire17.parentcontrol.parent.ui2.onboarding

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.ui.Words
import kotlinx.coroutines.launch

/**
 * The connect page OUTSIDE the first run (`A-connect`, §4.5): opened from "+" on the chips, Home's empty state and
 * Settings › "חיבור טלפון של ילד", and by a scanned `pcontrol:` link. The same parts as the first run's step 5 (the
 * question, the install page, the three steps), without "later", with a back row in place of the first-run dots.
 *
 * A child may already be connected: a successful pairing calls [onPaired] with the new child's id (the shell selects
 * it on Home). [prefill] = a scanned link's text (memory only; it holds the kid's id): it skips the question and fills
 * the field; "Connect" is always the parent's tap. The install page deletes its share copy when it is left.
 */
@Composable
internal fun ConnectPage(
    controller: ParentController,
    prefill: String?,
    onPrefillTaken: () -> Unit,
    onBack: () -> Unit,
    onPaired: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var view by rememberSaveable { mutableStateOf(if (prefill != null) VIEW_STEPS else VIEW_ASK) }
    // The pairing text is a secret: memory only, never saved state.
    var conn by remember { mutableStateOf(ConnectState()) }

    LaunchedEffect(prefill) {
        if (prefill != null) {
            conn = conn.copy(text = prefill, scanned = true, failure = null)
            view = VIEW_STEPS
            onPrefillTaken()
        }
    }

    when (view) {
        VIEW_INSTALL -> KidInstallPage(forUpdate = false, onBack = { view = VIEW_ASK }, onInstalled = { view = VIEW_STEPS })
        VIEW_STEPS -> {
            BackHandler { if (!conn.busy) { view = VIEW_ASK; conn = ConnectState() } }
            ConnectStep(
                s = conn, later = false,
                onText = { conn = conn.copy(text = it, failure = null) },
                onPaste = {
                    val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.let { conn = conn.copy(text = it.toString(), failure = null) }
                },
                onOpenField = { conn = conn.copy(fieldOpen = true) },
                onCamera = {
                    // The phone's own camera reads the code and opens this app through the pcontrol: link.
                    try { ctx.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
                    catch (e: ActivityNotFoundException) { conn = conn.copy(cameraMissing = true) }
                    catch (e: SecurityException) { conn = conn.copy(cameraMissing = true) }
                },
                onConnect = {
                    conn = conn.copy(busy = true, failure = null)
                    scope.launch {
                        when (val r = controller.pair(conn.text)) {
                            is PairResult.Paired -> { conn = ConnectState(); onPaired(r.childId) }
                            is PairResult.Failed -> conn = conn.copy(busy = false, scanned = false, fieldOpen = true, failure = Words.pairFailure(r.why))
                        }
                    }
                },
                onLater = {},
                onBack = { if (!conn.busy) { view = VIEW_ASK; conn = ConnectState() } },
            )
        }
        else -> {
            // The shell's single BackHandler pops this page; the question has nothing of its own to close.
            ConnectAskStep(
                later = false,
                onYes = { view = VIEW_STEPS },
                onNotYet = { view = VIEW_INSTALL },
                onPastedText = { conn = conn.copy(fieldOpen = true); view = VIEW_STEPS },
                onLater = onBack,
                onBack = onBack,
            )
        }
    }
}

private const val VIEW_ASK = 0
private const val VIEW_INSTALL = 1
private const val VIEW_STEPS = 2
