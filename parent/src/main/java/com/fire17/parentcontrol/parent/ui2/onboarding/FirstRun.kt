package com.fire17.parentcontrol.parent.ui2.onboarding

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.android.OnboardingFlag
import com.fire17.parentcontrol.parent.logic.HealthMapper
import com.fire17.parentcontrol.parent.logic.HomeChoice
import com.fire17.parentcontrol.parent.logic.Impact
import com.fire17.parentcontrol.parent.logic.OnboardingStage
import com.fire17.parentcontrol.parent.logic.OnboardingStage.Start
import com.fire17.parentcontrol.parent.logic.OnboardingStage.Step
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.ui.Words
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Whether the first run should show now (PARENT-V2-DESIGN §4.7). Reads `onboarding.flag`; for an
 * installation from before the first run (a name, no file) it writes `done` and says no. Call it once
 * when the root is composed, and NOT while the saved data is unreadable (that screen comes first).
 *
 * It is never true once a child is connected, so the lock screen keeps coming first on every open
 * from that moment, as today. While it is true the vault has no child, and the first run may be shown
 * before any lock prompt: step 4 is the first authentication.
 */
fun firstRunNeeded(ctx: Context, controller: ParentController): Boolean = when (val s = startOf(ctx, controller)) {
    is Start.Over -> { if (s.markDone) OnboardingFlag.write(ctx, OnboardingStage.DONE); false }
    else -> true
}

private fun startOf(ctx: Context, controller: ParentController): Start {
    val v = controller.vault.value
    return OnboardingStage.start(OnboardingFlag.read(ctx), v.parentName != null, v.children.isNotEmpty())
}

/** Inside step 5: the question, the install page, or the three connect steps. Not stored: a resumed step 5 starts at the question. */
private enum class ConnectView { ASK, INSTALL, STEPS }

/** A page of the first run: the stored steps, plus "connected" (never stored, never resumed). */
private sealed interface Page {
    data class At(val step: Step) : Page
    object Connected : Page
}

/**
 * The first run (§4): welcome → sign-in (mock) → name → two confirmations → connect → connected.
 * Show it when [firstRunNeeded] said so, inside the app's theme (ParentTheme / ParentThemeV2).
 *
 * [pendingLink] = a scanned `pcontrol:` text held by the activity (memory only). It is taken only on the
 * connect step ([onLinkTaken]), where it fills the field; "Connect" is always the parent's tap.
 * [onDone] is called once, when the first run is over: with the id of the child just connected (the
 * shell shows the "try it now" card for it, [TryItCard]) or null ("later", or the name-only case).
 * If the app leaves the screen while "connected" is showing, the first run ends there (onDone with the
 * id), so the lock screen comes first when the parent returns.
 */
@Composable
fun FirstRun(
    controller: ParentController,
    lock: AppLock,
    pendingLink: String?,
    onLinkTaken: () -> Unit,
    onDone: (connectedChildId: String?) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember { startOf(ctx, controller) }
    val nameOnly = first is Start.NameOnly
    var page by rememberSaveable(stateSaver = PageSaver) {
        mutableStateOf<Page>(Page.At(if (first is Start.Run) first.step else Step.NAME))
    }
    var finished by remember { mutableStateOf(false) }
    fun finish(childId: String?) { if (!finished) { finished = true; onDone(childId) } }
    fun go(step: Step) {
        OnboardingStage.wordFor(step)?.let { OnboardingFlag.write(ctx, it) }
        page = Page.At(step)
    }

    // ---- step 1: one timeline, 3,400 ms; a tap jumps to the end; with animations off, the end at once
    val animationsOff = remember {
        runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) == 0f
    }
    var welcomeSeen by rememberSaveable { mutableStateOf(false) }
    val welcome = remember { Animatable(if (welcomeSeen || animationsOff) 1f else 0f) }
    // ---- step 2
    var notYet by remember { mutableStateOf(false) }
    // ---- step 3
    var name by rememberSaveable { mutableStateOf(controller.vault.value.parentName ?: "") }
    var nameInvalid by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    // ---- step 4
    var perms by rememberSaveable(stateSaver = PermsSaver) { mutableStateOf(PermsState()) }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Q3 (not decided by the owner): allowing notifications does NOT switch on the background check for requests.
        perms = perms.copy(notif = if (granted) NotifAnswer.ALLOWED else NotifAnswer.REFUSED)
    }
    val lockTitle = stringResource(R.string.lock_title)
    val lockSub = stringResource(R.string.v2_first_lock_prompt_sub)
    fun askLock() {
        if (!lock.isAvailable()) { perms = perms.copy(lock = LockAnswer.NO_LOCK); return }
        perms = perms.copy(lock = LockAnswer.PENDING, current = 1, lockAsked = true)
        lock.prompt(lockTitle, lockSub,
            onOk = { perms = perms.copy(lock = LockAnswer.ON) },
            onFail = { perms = perms.copy(lock = LockAnswer.CANCELLED) })
    }
    // ---- step 5: the pairing text is a secret (it holds the kid's id): memory only, never saved state
    var conn by remember { mutableStateOf(ConnectState()) }
    // Step 5 opens with one question (§4.5); "not yet" opens the install page (§4.6).
    var view by rememberSaveable { mutableStateOf(ConnectView.ASK) }
    // ---- step 6
    var connected by remember { mutableStateOf<ConnectedInfo?>(null) }
    var childName by remember { mutableStateOf("") }
    var childNameInvalid by remember { mutableStateOf(false) }
    val ring = remember { Animatable(0f) }

    // A child exists from step 6 on: leaving the screen ends the first run, so the lock screen comes first on return.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP && page == Page.Connected && !lock.isPrompting) finish(connected?.childId)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    // System back: one step back; on the welcome (and in the name-only case) it leaves the app.
    BackHandler(enabled = !nameOnly && page != Page.At(Step.WELCOME)) {
        val p = page
        when {
            p == Page.Connected -> finish(connected?.childId)
            // Inside step 5: the install page and the three steps go back to the question (not while connecting).
            p == Page.At(Step.PAIR) && view != ConnectView.ASK -> if (!conn.busy) { view = ConnectView.ASK; conn = conn.copy(failure = null) }
            p is Page.At -> OnboardingStage.previous(p.step)?.let { prev ->
                if (prev == Step.WELCOME) { welcomeSeen = true; page = Page.At(prev) } else go(prev)
            }
        }
    }

    // A page push slides 24 dp in from the end edge (the left in Hebrew).
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val slide = with(LocalDensity.current) { 24.dp.roundToPx() }.let { if (rtl) -it else it }
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            val d = if (animationsOff) 0 else 240
            (fadeIn(tween(d)) + slideInHorizontally(tween(d)) { slide }) togetherWith fadeOut(tween(if (animationsOff) 0 else 120))
        },
        label = "firstRun",
    ) { p ->
        when (if (p is Page.At) p.step else null) {
            Step.WELCOME -> {
                LaunchedEffect(Unit) {
                    if (welcome.value < 1f) welcome.animateTo(1f, tween(((1f - welcome.value) * WELCOME_MS).toInt(), easing = LinearEasing))
                    welcomeSeen = true
                }
                WelcomeStep(
                    progress = welcome.value,
                    onSkipToEnd = { scope.launch { welcome.snapTo(1f); welcomeSeen = true } },
                    onStart = { welcomeSeen = true; go(Step.SIGNIN) },
                )
            }
            Step.SIGNIN -> {
                if (notYet) LaunchedEffect(Unit) { delay(1200); notYet = false; go(Step.NAME) }
                SignInStep(notYet = notYet, onAccount = { notYet = true }, onContinue = { notYet = false; go(Step.NAME) })
            }
            Step.NAME -> {
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                NameStep(
                    name = name, invalid = nameInvalid, showDots = !nameOnly, focus = focus,
                    onName = { name = it; nameInvalid = false },
                    onContinue = {
                        if (!controller.setParentName(name)) nameInvalid = true
                        else if (nameOnly) finish(null)
                        else go(Step.PERMS)
                    },
                )
            }
            Step.PERMS -> {
                LaunchedEffect(Unit) {
                    // Only while this page is the one shown: "Skip" stops the sequence at every moment, also during the
                    // waits before a dialog opens (the page fades out for a moment and this effect would otherwise go on).
                    fun here() = page == Page.At(Step.PERMS)
                    // The activity was recreated while a dialog was open (rotation): an answer that never came is
                    // resolved here, so no row stays pending and "Continue" is enabled. Notifications: read the real
                    // state (a late result from the system still overwrites it). The lock: "not confirmed now", with "try again".
                    if (perms.notif == NotifAnswer.PENDING && perms.notifAsked) perms = perms.copy(notif =
                        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) NotifAnswer.ALLOWED else NotifAnswer.REFUSED)
                    if (perms.lock == LockAnswer.PENDING && perms.lockAsked && !lock.isPrompting) perms = perms.copy(lock = LockAnswer.CANCELLED, current = null)
                    // Back from the connect step to a page already answered must not bounce forward again.
                    val askedNow = !perms.notifDone || !perms.lockDone
                    var instant = false
                    var quiet = 0
                    if (perms.notif == NotifAnswer.PENDING) {
                        perms = perms.copy(current = 0)
                        when {
                            // Android 12 or older: there is no dialog; notifications are on.
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> { perms = perms.copy(notif = NotifAnswer.ON); instant = true }
                            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ->
                                { perms = perms.copy(notif = NotifAnswer.ALLOWED); instant = true }
                            else -> {
                                delay(1200) // time to read one line
                                if (!here()) return@LaunchedEffect
                                perms = perms.copy(notifAsked = true)
                                askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                                snapshotFlow { perms.notif }.first { it != NotifAnswer.PENDING }
                            }
                        }
                    }
                    if (perms.lock == LockAnswer.PENDING) {
                        if (!instant) delay(400)
                        perms = perms.copy(current = 1)
                        delay(900)
                        if (!here()) return@LaunchedEffect
                        askLock()
                        // A prompt whose callback never comes (it was dismissed without one): once the app is back in
                        // front and no prompt is up, the row says "not confirmed now" after 1.5 s, and "Continue" works.
                        while (perms.lock == LockAnswer.PENDING) {
                            delay(500)
                            if (lock.isPrompting || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) { quiet = 0; continue }
                            if (++quiet >= 3) perms = perms.copy(lock = LockAnswer.CANCELLED)
                        }
                    }
                    perms = perms.copy(current = null)
                    if (askedNow && perms.allGood) { delay(700); if (here()) go(Step.PAIR) }
                }
                PermsStep(
                    s = perms,
                    continueEnabled = perms.notifDone && perms.lockDone,
                    onRetryLock = { askLock() },
                    onContinue = {
                        // No screen lock: the parent read the warning and continues, as on today's lock screen.
                        if (perms.lock == LockAnswer.NO_LOCK) lock.continueWithoutLock()
                        go(Step.PAIR)
                    },
                    onSkip = { go(Step.PAIR) },
                )
            }
            Step.PAIR -> {
                LaunchedEffect(pendingLink) {
                    if (pendingLink != null) {
                        // A scanned code proves the kid app is there: the question is skipped.
                        conn = conn.copy(text = pendingLink, scanned = true, failure = null)
                        view = ConnectView.STEPS
                        onLinkTaken()
                    }
                }
                val later = { OnboardingFlag.write(ctx, OnboardingStage.DONE); finish(null) }
                when (view) {
                ConnectView.ASK -> ConnectAskStep(
                    later = true,
                    onYes = { view = ConnectView.STEPS },
                    onNotYet = { view = ConnectView.INSTALL },
                    onPastedText = { conn = conn.copy(fieldOpen = true); view = ConnectView.STEPS },
                    onLater = later,
                )
                ConnectView.INSTALL -> KidInstallPage(forUpdate = false, onBack = { view = ConnectView.ASK }, onInstalled = { view = ConnectView.STEPS })
                ConnectView.STEPS -> ConnectStep(
                    s = conn, later = true,
                    onText = { conn = conn.copy(text = it, failure = null) },
                    onPaste = {
                        val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                        clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.let { conn = conn.copy(text = it.toString(), failure = null) }
                    },
                    onOpenField = { conn = conn.copy(fieldOpen = true) },
                    onCamera = {
                        // The phone's own camera reads the code and opens this app through the pcontrol: link.
                        // No permission, no library. If nothing answers: hide the button, show the fallback line.
                        try { ctx.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
                        catch (e: ActivityNotFoundException) { conn = conn.copy(cameraMissing = true) }
                        catch (e: SecurityException) { conn = conn.copy(cameraMissing = true) }
                    },
                    onConnect = {
                        conn = conn.copy(busy = true, failure = null)
                        scope.launch {
                            when (val r = controller.pair(conn.text)) {
                                is PairResult.Paired -> {
                                    OnboardingFlag.write(ctx, OnboardingStage.DONE)
                                    val info = connectedInfo(controller, r)
                                    conn = ConnectState()
                                    connected = info
                                    childName = info.deviceName
                                    page = Page.Connected
                                }
                                // The text stays (in the field) so "Connect" can be tapped again, or the code scanned again.
                                is PairResult.Failed -> conn = conn.copy(busy = false, scanned = false, fieldOpen = true, failure = Words.pairFailure(r.why))
                            }
                        }
                    },
                    onLater = later,
                )
                }
            }
            null -> {
                val info = connected
                if (info == null) { LaunchedEffect(Unit) { finish(null) }; return@AnimatedContent }
                LaunchedEffect(Unit) { if (animationsOff) ring.snapTo(1f) else ring.animateTo(1f, tween(700, easing = LinearEasing)) }
                ConnectedStep(
                    info = info, name = childName, nameInvalid = childNameInvalid, ring = ring.value,
                    onName = { childName = it; childNameInvalid = false },
                    onHome = {
                        val n = childName.trim()
                        if (n.isNotEmpty() && n != info.deviceName.trim() && !controller.renameChild(info.childId, n)) childNameInvalid = true
                        else finish(info.childId)
                    },
                )
            }
        }
    }
}

/** What pairing returned, read from the vault: the phone's own name, its mode, its setup health. Nothing else about the child. */
internal fun connectedInfo(controller: ParentController, r: PairResult.Paired): ConnectedInfo {
    val child = controller.vault.value.child(r.childId)
    val known = child?.known
    val lines = if (child != null && known != null) HealthMapper.lines(known.health, known.policy.mode, known.tier, HomeChoice.lockOnly(child)) else emptyList()
    return ConnectedInfo(
        childId = r.childId,
        deviceName = child?.name.orEmpty(),
        mode = known?.policy?.mode,
        already = r.alreadyPaired,
        missing = known?.let { lines.isNotEmpty() },
        missingMatters = lines.any { it.impact != Impact.INFO },
    )
}

private val PageSaver = listSaver<Page, String>(
    save = { listOf(when (it) { Page.Connected -> "connected"; is Page.At -> it.step.name }) },
    // "connected" is not restored after the process is recreated (its info is in memory): Home instead, via the
    // empty-info path above. Within one process the composable keeps it.
    restore = { l -> l.firstOrNull()?.let { w -> if (w == "connected") Page.Connected else Step.entries.firstOrNull { it.name == w }?.let { Page.At(it) } } },
)

private val PermsSaver = listSaver<PermsState, String>(
    save = { listOf(it.notif.name, it.lock.name, (it.current ?: -1).toString(), it.notifAsked.toString(), it.lockAsked.toString()) },
    restore = { l ->
        PermsState(
            NotifAnswer.valueOf(l[0]), LockAnswer.valueOf(l[1]),
            l[2].toInt().takeIf { it >= 0 },
            l[3].toBoolean(), l[4].toBoolean(),
        )
    },
)
