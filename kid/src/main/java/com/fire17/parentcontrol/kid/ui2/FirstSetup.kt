package com.fire17.parentcontrol.kid.ui2

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.PairingPayload
import com.fire17.parentcontrol.kid.GlowBullet
import com.fire17.parentcontrol.kid.Kid
import com.fire17.parentcontrol.kid.KidControl
import com.fire17.parentcontrol.kid.KidNotificationGuard
import com.fire17.parentcontrol.kid.Platform
import com.fire17.parentcontrol.kid.R
import com.fire17.parentcontrol.kid.copy
import com.fire17.parentcontrol.kid.logic.Addrs
import com.fire17.parentcontrol.kid.logic.ConnectCard
import com.fire17.parentcontrol.kid.logic.FileKv
import com.fire17.parentcontrol.kid.logic.FirstSetup
import com.fire17.parentcontrol.kid.logic.PairWatch
import com.fire17.parentcontrol.kid.logic.PermPlan
import com.fire17.parentcontrol.kid.logic.SetupBlock
import android.os.Build
import com.fire17.parentcontrol.kid.qrBitmap
import com.fire17.parentcontrol.kid.ui.BodyText
import com.fire17.parentcontrol.kid.ui.KidAccents
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidScreen
import com.fire17.parentcontrol.kid.ui.KidShapes
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.PrimaryButton
import com.fire17.parentcontrol.kid.ui.QuietButton
import com.fire17.parentcontrol.kid.ui.drawShieldBell
import kotlinx.coroutines.delay
import java.io.File

/**
 * First setup (KID-V2-DESIGN §4): slice 1 (§4.1–4.3) hello → the connection code → connected; slice 2
 * (0.9.6, §4.4–4.5) the permission pages and "ready" are in [PermPages] / [ReadyPage] (PermSteps.kt).
 * WHEN it shows is decided only by [FirstSetup] (pure, tested); this file only draws the pages.
 */
object SetupRun {
    /** This app run's watch of `isPaired` (memory only: a new process starts a new watch). */
    val watch = PairWatch()

    private const val DIR = "firstsetup"
    private const val KEY = "done"

    /** "Finished or dismissed" for a phone with no connected parent. null = could not be read. */
    fun done(ctx: Context): Boolean? = try { FileKv(File(ctx.filesDir, DIR)).read(KEY) != null } catch (t: Throwable) { null }

    fun markDone(ctx: Context) {
        try { FileKv(File(ctx.filesDir, DIR)).write(KEY, "1") } catch (t: Throwable) { /* then hello shows again next start: harmless */ }
    }

    /**
     * The permission steps still missing, from the SAME reads the setup page's checklist makes (nothing new
     * is read). Used here only to decide whether the "permissions" sentence and the setup page follow.
     */
    fun permPlan(ctx: Context): List<PermPlan.Perm> = try {
        val roles = ctx.getSystemService(RoleManager::class.java)
        PermPlan.steps(granted(ctx), PermPlan.Applies(home = KidControl.offersHome(ctx), callFilter = roles?.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION) == true))
    } catch (t: Throwable) {
        emptyList()
    }

    /** The real granted state, from exactly the reads the setup page's checklist makes. Unreadable = nothing granted. */
    fun granted(ctx: Context): PermPlan.Granted = try {
        val h = Platform.health(ctx)
        PermPlan.Granted(
            notifications = h.notifications,
            home = h.defaultHome,
            usage = h.usageAccess,
            assistant = Platform.isAssistant(ctx),
            overlay = Platform.overlayPermission(ctx),
            battery = h.batteryExempt,
            callFilter = h.callRedirection,
            callPhone = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED,
            notifHide = KidNotificationGuard.accessGranted(ctx),
        )
    } catch (t: Throwable) {
        PermPlan.Granted()
    }

    /**
     * Would the guard cover the screen [p] opens, right now (§4.4's "settings are blocked" line)? The guard's
     * OWN allow rule ([com.fire17.parentcontrol.kid.logic.KidDecision.View.allowed]: mode, the parent's
     * allowlist, temporary mode) over Android's Settings app and the permission controller (role dialogs).
     * Without usage access the guard sees nothing, so nothing is covered. Any error: no line.
     */
    fun blocked(ctx: Context, p: PermPlan.Perm): Boolean = try {
        val view = Kid.get(ctx).decisionView()
        // The Settings app(s) this phone has: the same lookup the guard makes for D11 (detectedProtected).
        val settings = Platform.settingsApps(ctx).ifEmpty { setOf("com.android.settings") }
        SetupBlock.blocked(
            SetupBlock.host(p, Build.VERSION.SDK_INT),
            settingsOpen = SetupBlock.open(settings) { view.allowed(it) },
            controllerOpen = SetupBlock.open(SetupBlock.CONTROLLERS) { view.allowed(it) },
            guardSees = Platform.usageAccess(ctx),
        )
    } catch (t: Throwable) {
        false
    }
}

/**
 * One page of first setup. [onLater]: hello's "not now" / the code's "later" (→ home, which has emergency).
 * Slice 2: [permSaved] / [onPermSaved] carry the permission part's position (Root's rememberSaveable);
 * [onPermsDone] → "ready"; [onHome]: "ready"'s button (→ home).
 */
@Composable
internal fun FirstSetupPage(
    step: FirstSetup.Step,
    onStart: () -> Unit,
    onLater: () -> Unit,
    onContinue: () -> Unit,
    permSaved: String? = null,
    onPermSaved: (String) -> Unit = {},
    onPermsDone: () -> Unit = {},
    onHome: () -> Unit = {},
) {
    when (step) {
        FirstSetup.Step.HELLO -> HelloPage(onStart, onLater)
        FirstSetup.Step.CODE -> CodePage(onLater)
        FirstSetup.Step.CONNECTED -> ConnectedPage(onContinue)
        FirstSetup.Step.PERMS -> PermPages(permSaved, onPermSaved, onPermsDone)
        FirstSetup.Step.READY -> ReadyPage(permSaved, onHome)
    }
}

@Composable
private fun CenteredTitle(text: String) {
    Text(
        text, style = KidType.Headline, color = KidColors.OnSurface, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { heading() },
    )
}

// ---- 4.1 Hello -------------------------------------------------------------------------------------

@Composable
private fun HelloPage(onStart: () -> Unit, onLater: () -> Unit) {
    KidScreen(mode = null) {
        Box(Modifier.fillMaxWidth().padding(top = KidSpacing.XL), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(72.dp).clearAndSetSemantics { }) { drawShieldBell(Offset.Zero, size.minDimension, KidAccents.Neutral.primary) }
        }
        CenteredTitle(stringResource(R.string.first_hello_title))
        BodyText(stringResource(R.string.first_hello_body))
        GlowBullet(stringResource(R.string.first_hello_b1))
        GlowBullet(stringResource(R.string.first_hello_b2))
        GlowBullet(stringResource(R.string.first_hello_b3))
        PrimaryButton(stringResource(R.string.first_hello_start), onClick = onStart, modifier = Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.first_hello_later), onClick = onLater, modifier = Modifier.fillMaxWidth())
    }
}

// ---- 4.2 The connection code -------------------------------------------------------------------------

@Composable
private fun CodePage(onLater: () -> Unit) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } } // the node id appears after bind; same refresh as setup

    // Opened after a recreation with no code at all: show one (never a fresh mint over an active code).
    LaunchedEffect(Unit) { if (!kid.isPaired()) ConnectCard.codeToShow(kid.activeCode()) { kid.issueCodeFromUi() } }

    // Kept awake while this page is open (a window flag: no permission); cleared on leaving.
    DisposableEffect(Unit) {
        val w = ctx.activity()?.window
        w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val code = remember(version, tick) { kid.activeCode() }
    val nodeId = remember(version, tick) { kid.transport.ownNodeId() }
    val payload = remember(code, nodeId) {
        if (code == null || nodeId == null) null
        else runCatching { PairingPayload(nodeId, code, Addrs.forPairing(kid.transport.ownAddr())).format() }.getOrNull()
    }
    // "The code was replaced" (5 wrong tries on the parent's side): compared in memory only, never stored or logged.
    var lastCode by remember { mutableStateOf<String?>(null) }
    var replaced by remember { mutableStateOf(false) }
    LaunchedEffect(code) {
        if (code != null) {
            if (lastCode != null && lastCode != code) replaced = true
            lastCode = code
        }
    }
    var copied by remember { mutableStateOf(false) }
    var slowNet by remember { mutableStateOf(false) }
    LaunchedEffect(payload == null) {
        slowNet = false
        if (payload == null) { delay(20_000); slowNet = true }
    }

    KidScreen(mode = null) {
        Row(Modifier.fillMaxWidth()) { QuietButton(stringResource(R.string.first_code_later), onClick = onLater) }
        CenteredTitle(stringResource(R.string.first_code_title))
        BodyText(stringResource(R.string.first_code_body))
        if (payload != null) {
            val qr = remember(payload) { qrBitmap(payload, 720) }
            if (qr != null) {
                // Black on white in every look (scanners need contrast), as on the setup page.
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.clip(KidShapes.Tile).border(2.dp, KidAccents.Neutral.primary, KidShapes.Tile)
                            .background(Color.White).padding(KidSpacing.M),
                    ) {
                        Image(qr.asImageBitmap(), contentDescription = stringResource(R.string.pair_qr_desc), modifier = Modifier.size(256.dp))
                    }
                }
            }
            Text(
                stringResource(R.string.pair_code, code ?: ""), style = KidType.Headline, color = KidAccents.Neutral.primary,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            if (replaced) BodyText(stringResource(R.string.first_code_replaced))
            QuietButton(
                stringResource(R.string.first_code_copy),
                onClick = { copy(ctx, payload); copied = true },
                modifier = Modifier.fillMaxWidth(),
            )
            if (copied) BodyText(stringResource(R.string.first_code_copied), muted = true)
            BodyText(stringResource(R.string.first_code_waiting), muted = true)
        } else {
            BodyText(stringResource(if (slowNet) R.string.first_code_no_net else R.string.pair_waiting_network), muted = !slowNet)
        }
    }
}

// ---- 4.3 Connected ---------------------------------------------------------------------------------------

@Composable
private fun ConnectedPage(onContinue: () -> Unit) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    // The name the parent typed in their own app, already stored here; the newest connection.
    val name = remember(version) { try { kid.parents.all().maxByOrNull { it.pairedAt }?.name?.takeIf { it.isNotBlank() } } catch (t: Throwable) { null } }
    val morePerms = remember(version) { SetupRun.permPlan(ctx).isNotEmpty() }
    KidScreen(mode = null) {
        Box(Modifier.fillMaxWidth().padding(top = KidSpacing.XL), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(72.dp).clearAndSetSemantics { }) { drawShieldBell(Offset.Zero, size.minDimension, KidColors.Success) }
        }
        CenteredTitle(stringResource(R.string.first_connected_title))
        BodyText(if (name != null) stringResource(R.string.first_connected_body, name) else stringResource(R.string.first_connected_body_unknown))
        if (morePerms) BodyText(stringResource(R.string.first_connected_next))
        PrimaryButton(stringResource(R.string.first_connected_continue), onClick = onContinue, modifier = Modifier.fillMaxWidth())
    }
}

private fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}
