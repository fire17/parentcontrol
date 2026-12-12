package com.fire17.parentcontrol.parent

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.android.QuickNotifications
import com.fire17.parentcontrol.parent.android.parentApp
import com.fire17.parentcontrol.parent.logic.LockPolicy
import com.fire17.parentcontrol.parent.logic.ModeWarnings
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.QuickGate
import com.fire17.parentcontrol.parent.ui.ActionGroup
import com.fire17.parentcontrol.parent.ui.ActionRow
import com.fire17.parentcontrol.parent.ui.Busy
import com.fire17.parentcontrol.parent.ui.ModeCard
import com.fire17.parentcontrol.parent.ui.PButton
import com.fire17.parentcontrol.parent.ui.PQuietButton
import com.fire17.parentcontrol.parent.ui.Page
import com.fire17.parentcontrol.parent.ui.ParentTheme
import com.fire17.parentcontrol.parent.ui.WarningLine
import com.fire17.parentcontrol.parent.ui.Words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The ONLY place a quick change (notification button, Quick Settings tile) is applied.
 *
 * Non-exported, NOT showWhenLocked, FLAG_SECURE. Flow: phone unlock (requestDismissKeyguard if the
 * keyguard is still up) -> a FRESH app-lock prompt (AppLock.prompt with a private LockPolicy: never
 * the 30 s grace of the main app, and passing it here does not unlock the main app) -> child / mode
 * choice if not given -> confirm screen with the same warnings as the child screen -> on Confirm,
 * [QuickGate.decide] right before ParentController.applyChange, with this activity visible.
 * Unknown child id or mode -> finish silently. Leaving the screen -> finish (nothing kept).
 */
class QuickChangeActivity : ComponentActivity() {
    private lateinit var lock: AppLock
    private lateinit var keyguard: KeyguardManager

    private sealed interface Step {
        object Unlocking : Step
        object NoScreenLock : Step
        object PickChild : Step
        data class PickMode(val childId: String) : Step
        data class Confirm(val childId: String, val mode: Mode) : Step
        data class NeedsList(val mode: Mode) : Step
        object Sending : Step
        data class Done(val outcome: QuickGate.Outcome, val result: NetResult) : Step
    }

    private var step by mutableStateOf<Step>(Step.Unlocking)
    private var started = false
    private var dismissingKeyguard = false

    /** elapsedRealtime of the app-lock prompt that passed IN THIS activity; null = none yet. */
    private var promptOkAt: Long? = null
    private var wantChild: String? = null
    private var wantMode: Mode? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        keyguard = getSystemService(KeyguardManager::class.java)
        lock = AppLock(this, LockPolicy())
        if (!readIntent(intent)) { finish(); return }
        QuickNotifications.ensureWatching(this)
        setContent { ParentTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Content() } } }
    }

    /**
     * Child id + mode (notification), mode only (home-screen widget: no child in it), or nothing
     * (tile chooser). A mode string that is not a mode or an unknown child: false (finish silently).
     */
    private fun readIntent(i: Intent?): Boolean {
        val id = i?.getStringExtra(EXTRA_CHILD)
        val rawMode = i?.getStringExtra(EXTRA_MODE)
        val mode = QuickGate.parseMode(rawMode)
        if (rawMode != null && mode == null) return false
        if (id != null && parentApp.controller.vault.value.child(id) == null) return false
        wantChild = id
        wantMode = mode
        return true
    }

    /**
     * singleTask: another notification button while this screen is up. Starts over (a new fresh
     * prompt is needed); ignored while a prompt, the keyguard or a send is in progress.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (lock.isPrompting || dismissingKeyguard || step == Step.Sending) return
        if (!readIntent(intent)) { finish(); return }
        setIntent(intent)
        promptOkAt = null
        step = Step.Unlocking
        started = false // onResume (which follows) runs the unlock + prompt again
    }

    override fun onResume() {
        super.onResume()
        if (started) return
        started = true
        if (keyguard.isKeyguardLocked) {
            dismissingKeyguard = true
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { dismissingKeyguard = false; askAppLock(::afterAuth) }
                override fun onDismissCancelled() { dismissingKeyguard = false; finish() }
                override fun onDismissError() { dismissingKeyguard = false; finish() }
            })
        } else {
            askAppLock(::afterAuth)
        }
    }

    /** Always a fresh system prompt (never [AppLock.guard]). No screen lock at all: the warning first. */
    private fun askAppLock(then: () -> Unit) {
        if (!lock.isAvailable()) { step = Step.NoScreenLock; return }
        lock.prompt(getString(R.string.lock_title), getString(R.string.lock_subtitle_change),
            onOk = { promptOkAt = SystemClock.elapsedRealtime(); then() },
            onFail = { finish() })
    }

    private fun afterAuth() {
        val vault = parentApp.controller.vault.value
        val id = wantChild
        val m = wantMode
        when {
            id != null && vault.child(id) == null -> finish()
            id != null && m != null -> choose(id, m)
            id != null -> step = Step.PickMode(id)
            vault.children.isEmpty() -> openApp()
            vault.children.size == 1 && m != null -> choose(vault.children[0].id, m)
            vault.children.size == 1 -> step = Step.PickMode(vault.children[0].id)
            else -> step = Step.PickChild // widget with a mode: the child is chosen here, then confirm
        }
    }

    private fun choose(id: String, m: Mode) {
        val child = parentApp.controller.vault.value.child(id) ?: run { finish(); return }
        step = if (QuickGate.draftFor(child, m) == null) Step.NeedsList(m) else Step.Confirm(id, m)
    }

    /** Confirm tapped. The prompt is re-asked if it is no longer fresh; then the gate, then the change. */
    private fun confirm(id: String, m: Mode) {
        if (!QuickGate.isFresh(promptOkAt, SystemClock.elapsedRealtime())) {
            promptOkAt = null
            askAppLock { confirm(id, m) }
            return
        }
        val controller = parentApp.controller
        val child = controller.vault.value.child(id)
        val draft = child?.let { QuickGate.draftFor(it, m) }
        val verdict = QuickGate.decide(
            keyguardLocked = keyguard.isKeyguardLocked,
            freshPromptPassed = QuickGate.isFresh(promptOkAt, SystemClock.elapsedRealtime()),
            childKnown = child != null,
            modeValid = draft != null,
        )
        if (verdict != QuickGate.Verdict.APPLY || draft == null) { finish(); return }
        step = Step.Sending
        val app = parentApp
        app.scope.launch {
            val r = try { controller.applyChange(id, draft) } catch (e: Exception) { NetResult.BROKEN }
            val ch = controller.vault.value.child(id)
            val p = ch?.pending
            // A rules-v2 child keeps its waiting mode change in v2.pending (a preset of the normal day).
            val outcome = QuickGate.outcome(r, stillPending = (p != null && !p.blocked) || ch?.v2?.pending?.blocked == false)
            app.kickRetry()
            withContext(Dispatchers.Main) { step = Step.Done(outcome, r) }
        }
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    override fun onStop() {
        super.onStop()
        // The system prompt / keyguard stop this activity; anything else is "left": drop everything.
        // A change already being sent keeps going in the app's scope (it was authorised).
        if (!isChangingConfigurations && !lock.isPrompting && !dismissingKeyguard) {
            promptOkAt = null
            finish()
        }
    }

    @Composable
    private fun Content() {
        val vault by parentApp.controller.vault.collectAsState()
        when (val s = step) {
            Step.Unlocking -> Page { Busy(R.string.quick_unlocking) }
            Step.NoScreenLock -> Page {
                Text(stringResource(R.string.lock_none_title), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.lock_unavailable))
                PButton(onClick = { lock.continueWithoutLock(); promptOkAt = SystemClock.elapsedRealtime(); afterAuth() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.lock_continue_anyway))
                }
                PQuietButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.button_cancel)) }
            }
            Step.PickChild -> Page {
                Text(stringResource(R.string.quick_pick_child), style = MaterialTheme.typography.headlineSmall)
                ActionGroup {
                    vault.children.forEachIndexed { i, c ->
                        ActionRow(Words.childName(c.name), divider = i < vault.children.size - 1) {
                            val m = wantMode
                            if (m != null) choose(c.id, m) else step = Step.PickMode(c.id)
                        }
                    }
                }
                PQuietButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.button_cancel)) }
            }
            is Step.PickMode -> {
                val child = vault.child(s.childId)
                if (child == null) { LaunchedEffect(Unit) { finish() }; return }
                Page {
                    Text(Words.childName(child.name), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.quick_pick_mode))
                    val known = child.known
                    for (m in Mode.entries) {
                        val isNow = known?.policy?.mode == m
                        val isWaiting = child.pending?.draft?.mode == m && !isNow
                        val state = when {
                            isNow -> stringResource(R.string.mode_now)
                            isWaiting -> stringResource(R.string.mode_waiting)
                            else -> null
                        }
                        ModeCard(m, stringResource(Words.mode(m)), stringResource(Words.modeDesc(m)), state, isNow, isWaiting,
                            emptyList(), enabled = true) { choose(child.id, m) }
                    }
                    PQuietButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.button_cancel)) }
                }
            }
            is Step.Confirm -> {
                val child = vault.child(s.childId)
                if (child == null) { LaunchedEffect(Unit) { finish() }; return }
                if (QuickGate.draftFor(child, s.mode) == null) { LaunchedEffect(Unit) { step = Step.NeedsList(s.mode) }; return }
                Page {
                    Text(stringResource(R.string.quick_confirm_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.quick_confirm_line, Words.childName(child.name), stringResource(Words.mode(s.mode))),
                        style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(Words.modeDesc(s.mode)))
                    val known = child.known
                    if (known == null) Text(stringResource(R.string.child_no_state), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Text(stringResource(R.string.quick_now_line, stringResource(Words.mode(known.policy.mode))), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // The same warnings the child screen shows on this mode's card.
                    known?.let { k -> for (w in ModeWarnings.of(k.health, s.mode, k.tier, com.fire17.parentcontrol.parent.logic.HomeChoice.lockOnly(child))) WarningLine(stringResource(Words.warning(w))) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PButton(onClick = { confirm(child.id, s.mode) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.quick_confirm)) }
                        PQuietButton(onClick = { finish() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.button_cancel)) }
                    }
                }
            }
            is Step.NeedsList -> Page {
                Text(stringResource(if (s.mode == Mode.PARTIAL) R.string.quick_needs_apps else R.string.quick_needs_contacts))
                PButton(onClick = { openApp() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.quick_open_app)) }
                PQuietButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.button_cancel)) }
            }
            Step.Sending -> Page { Busy(R.string.working) }
            is Step.Done -> {
                if (s.outcome != QuickGate.Outcome.FAILED) LaunchedEffect(s) { delay(AUTO_CLOSE_MS); finish() }
                Page {
                    val (title, color) = when (s.outcome) {
                        QuickGate.Outcome.SENT -> R.string.quick_done_sent to MaterialTheme.colorScheme.onSurface
                        QuickGate.Outcome.WAITING -> R.string.quick_done_waiting to MaterialTheme.colorScheme.onSurfaceVariant
                        QuickGate.Outcome.FAILED -> R.string.quick_done_failed to MaterialTheme.colorScheme.error
                    }
                    Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, color = color)
                    Text(stringResource(Words.result(s.result)))
                    PButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.quick_close)) }
                }
            }
        }
    }

    companion object {
        const val EXTRA_CHILD = "com.fire17.parentcontrol.parent.extra.CHILD"
        const val EXTRA_MODE = "com.fire17.parentcontrol.parent.extra.MODE"
        private const val AUTO_CLOSE_MS = 3_500L
    }
}
