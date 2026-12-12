package com.fire17.parentcontrol.kid

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import com.fire17.parentcontrol.kid.ui.KidMotion
import com.fire17.parentcontrol.kid.ui.kidAnimationsEnabled
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.fire17.parentcontrol.kid.logic.ConnectCard
import com.fire17.parentcontrol.kid.logic.FirstSetup
import com.fire17.parentcontrol.kid.ui2.FirstSetupPage
import com.fire17.parentcontrol.kid.ui2.SetupRun
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.kid.logic.HomeGrid
import com.fire17.parentcontrol.kid.logic.RulesDisplay
import com.fire17.parentcontrol.kid.logic.BlockReason.Kind as BlockKind
import com.fire17.parentcontrol.kid.logic.PolicyHealth
import com.fire17.parentcontrol.kid.ui.BigCallButton
import com.fire17.parentcontrol.kid.ui.GlassCard
import com.fire17.parentcontrol.kid.ui.KidAccents
import com.fire17.parentcontrol.kid.ui.KidBrushes
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidEmergencyButton
import com.fire17.parentcontrol.kid.ui.KidMaterial
import com.fire17.parentcontrol.kid.ui.KidScreen
import com.fire17.parentcontrol.kid.ui.KidShapes
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.LocalKidAccent
import com.fire17.parentcontrol.kid.ui.ModeChip
import com.fire17.parentcontrol.kid.ui.QuietButton
import com.fire17.parentcontrol.kid.ui.drawAuroraClock
import com.fire17.parentcontrol.kid.ui.drawShieldBell

/**
 * The kid phone's home screen (MAIN + HOME + DEFAULT). Hebrew RTL first (resources default to he).
 * Screens: Home (a launcher, Launcher.kt), block card (on top of Home when the guard sent us here),
 * emergency sheet, PIN, Setup, "מה ההורה רואה". Emergency is in Home's long-press menu ALWAYS, as a
 * small widget on Home by default (also when the stored layout is corrupt), and on the block card.
 */
class HomeActivity : ComponentActivity() {
    private var blocked = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        // The sky is always night: light system-bar icons regardless of the system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        blocked.value = intent?.getBooleanExtra(EXTRA_BLOCKED, false) == true
        setContent {
            KidTheme {
                com.fire17.parentcontrol.kid.ui.KidSystemBars(this) // light looks need dark bar icons (Styles.kt)
                Root(blocked.value) {
                    blocked.value = false
                    intent?.removeExtra(EXTRA_BLOCKED) // dismissed: a recreation (rotation) must not bring the card back
                    KidControl.afterBlockDismissed(this) // lock-only: back to the phone's own home screen
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_BLOCKED, false)) blocked.value = true
    }

    override fun onStop() {
        super.onStop()
        // Not the home screen (lock-only / released): a block card must not wait here for the next visit.
        if (!KidControl.offersHome(this)) blocked.value = false
    }

    override fun onResume() {
        super.onResume()
        BlockCover.hideSoon() // our own screen is up now: the instant cover has done its job
        GuardService.start(this) // (re)start on every visit: cheap, idempotent
        Kid.get(this).invalidatePackages() // permissions / default dialer may have changed in Settings
    }

    companion object {
        const val EXTRA_BLOCKED = "blocked"
    }
}

private enum class Screen { HOME, SETUP, PRIVACY, PIN }

@Composable
fun KidTheme(content: @Composable () -> Unit) {
    com.fire17.parentcontrol.kid.ui.FollowKidStyle() // the parent's chosen look, live (Styles.kt); "default" until one is chosen
    MaterialTheme(
        colorScheme = KidMaterial.colorScheme,
        typography = KidMaterial.typography,
        shapes = KidMaterial.shapes,
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}

@Composable
private fun Root(blocked: Boolean, dismissBlocked: () -> Unit) {
    var screen by remember { mutableStateOf(Screen.HOME) }
    var emergency by remember { mutableStateOf(false) }
    BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME } // HOME itself ignores back
    val rootCtx = androidx.compose.ui.platform.LocalContext.current
    val rootVersion by Kid.get(rootCtx).version.collectAsState()
    val isHome = remember(rootVersion) { KidControl.offersHome(rootCtx) }
    // As the home screen there is nowhere to go back to; in lock-only, back leaves the app normally.
    BackHandler(enabled = screen == Screen.HOME && isHome) { }

    // ---- 0.9.5 first setup (KID-V2-DESIGN §4.1–4.3). WHEN it shows is FirstSetup's pure rule (FirstSetupTest):
    // a phone connected when the app starts never sees it; after connecting, only the run that watched it.
    val rootKid = remember { Kid.get(rootCtx) }
    val paired = remember(rootVersion) { rootKid.isPaired() }
    // Saved across a recreation (e.g. Android's role dialog); its first value only on a never-set-up phone.
    var setupSaved by rememberSaveable { mutableStateOf(FirstSetup.autoStart(paired, SetupRun.done(rootCtx))?.name) }
    val active = FirstSetup.restore(setupSaved)
    // The watch belongs to the setup SESSION: fed only while a setup page is open, reset when none is.
    val pairedHere = remember(rootVersion, active) { SetupRun.watch.step(paired, active) }
    val setup = FirstSetup.screen(paired, pairedHere, active)
    // 0.9.6: where the parent is in the permission part (PermFlow.save), kept across Android's role dialog.
    var permSaved by rememberSaveable { mutableStateOf<String?>(null) }
    fun leaveSetup() { SetupRun.markDone(rootCtx); SetupRun.watch.reset(); setupSaved = null; permSaved = null }
    // A stale saved page (e.g. CODE restored on a phone already connected) is dropped, never left sitting.
    LaunchedEffect(active, setup) {
        if (FirstSetup.dropSaved(active, setup)) { SetupRun.watch.reset(); setupSaved = null; permSaved = null }
    }
    fun toCode() {
        // An active code is shown as it is; only with none is one issued (ConnectCard, same policy as setup's button).
        ConnectCard.codeToShow(rootKid.activeCode()) { rootKid.issueCodeFromUi() }
        setupSaved = FirstSetup.Step.CODE.name
    }

    if (setup != null) {
        BackHandler { leaveSetup() } // back = "not now" / "later" / done: the home screen, which has emergency
        FirstSetupPage(
            step = setup,
            onStart = { toCode() },
            onLater = { leaveSetup() },
            onContinue = {
                // 0.9.6: on to the permission pages, in the SAME setup session (the watch is kept: THE RULE).
                // Nothing missing at all → the part goes straight on to "ready" by itself (PermFlow).
                SetupRun.markDone(rootCtx)
                permSaved = null
                setupSaved = FirstSetup.Step.PERMS.name
            },
            permSaved = permSaved,
            onPermSaved = { permSaved = it },
            onPermsDone = { setupSaved = FirstSetup.Step.READY.name },
            onHome = { leaveSetup() },
        )
    } else when (screen) {
        Screen.HOME -> HomeScreen(
            onEmergency = { emergency = true },
            onSetup = { screen = Screen.SETUP },
            onPrivacy = { screen = Screen.PRIVACY },
            onPin = { screen = Screen.PIN },
            onConnect = { toCode() },
        )
        Screen.SETUP -> SetupScreen(onBack = { screen = Screen.HOME }, onPin = { screen = Screen.PIN })
        Screen.PRIVACY -> PrivacyScreen(onBack = { screen = Screen.HOME })
        Screen.PIN -> PinScreen(onDone = { screen = Screen.HOME }, onSetup = { screen = Screen.SETUP })
    }
    if (blocked) {
        BackHandler { dismissBlocked() } // back must not lead back into the blocked app
        BlockedCard(onEmergency = { emergency = true }, onClose = dismissBlocked)
    }
    if (emergency) EmergencySheet(onClose = { emergency = false })
}

// ---- Home: a launcher (Launcher.kt). Emergency + grown-up screens live in its long-press menu,
// and the small emergency widget is on Home by default. ------------------------------------------

@Composable
private fun HomeScreen(onEmergency: () -> Unit, onSetup: () -> Unit, onPrivacy: () -> Unit, onPin: () -> Unit, onConnect: () -> Unit) {
    LauncherHome(onEmergency = onEmergency, onSetup = onSetup, onPrivacy = onPrivacy, onPin = onPin, onConnect = onConnect)
}

/** One big button per parent: drawn avatar (heart / star / circle) + name; calling needs no reading. */
@Composable
private fun ParentButtons(contacts: List<Contact>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (contacts.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
        contacts.forEachIndexed { i, c ->
            BigCallButton(
                name = c.name,
                index = i,
                description = stringResource(R.string.call_parent, c.name),
                onClick = { Dialer.callParent(ctx, c.number) },
            )
        }
    }
}

@Composable
fun EmergencyButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    KidEmergencyButton(label = stringResource(R.string.emergency), onClick = onClick, modifier = modifier)
}

// ---- Emergency sheet (lead review stage c, point 2) --------------------------------------------

@Composable
private fun EmergencySheet(onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.border(1.dp, KidBrushes.GlassEdge, KidShapes.Card),
        shape = KidShapes.Card,
        containerColor = KidColors.Menu,
        titleContentColor = KidColors.OnSurface,
        textContentColor = KidColors.OnSurface,
        confirmButton = { QuietButton(stringResource(R.string.close), onClose) },
        icon = {
            Canvas(Modifier.size(44.dp).clearAndSetSemantics { }) {
                drawShieldBell(Offset.Zero, size.minDimension, KidColors.EmergencyGlow)
            }
        },
        title = { Text(stringResource(R.string.emergency), style = KidType.Headline, textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(KidSpacing.M)) {
                com.fire17.parentcontrol.kid.logic.EmergencyButtons.ALL.forEach { b ->
                    val label = stringResource(
                        when (b.kind) {
                            com.fire17.parentcontrol.kid.logic.EmergencyButtons.Kind.POLICE -> R.string.em_police
                            com.fire17.parentcontrol.kid.logic.EmergencyButtons.Kind.AMBULANCE -> R.string.em_ambulance
                            com.fire17.parentcontrol.kid.logic.EmergencyButtons.Kind.FIRE -> R.string.em_fire
                        },
                    )
                    KidEmergencyButton(
                        label = "$label ${b.number}",
                        onClick = { Dialer.emergency(ctx, b.number); onClose() },
                    )
                }
            }
        },
    )
}

// ---- Block card (lead review stage c, point 4: the blocked app is NEVER named) ----------------

@Composable
private fun BlockedCard(onEmergency: () -> Unit, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    // A new block while this card is already up (Kid.setBlock): read the reason, the note and the ask target again.
    val blockSeq by kid.blockSeq.collectAsState()
    val block = remember(blockSeq) { kid.lastBlock }
    val blockedPkg = remember(blockSeq) { kid.blockedPkg }
    val mode = remember(version) { kid.displayMode() }
    val contacts = remember(version) { kid.contacts() }
    // why + until, never the app's name; only when the owner's switch is on, else today's title (RulesDisplay).
    val reason = RulesDisplay.title(block?.text(), remember(version) { kid.blockReasons() })
    val accent = KidAccents.forMode(mode)
    // Surface: an opaque, touch-consuming layer over Home.
    Surface(Modifier.fillMaxSize(), color = KidColors.Night) {
        KidScreen(mode = mode, scroll = false) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(KidSpacing.M, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                GlassCard {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(84.dp)) { drawCalmShield(accent.primary) }
                    }
                    Text(
                        blockTitle(ctx, reason), style = KidType.Headline, color = KidColors.OnSurface,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                    )
                    ParentNote(block?.msg) // the parent's own words for this app, as written (CardUi.kt); nothing when none
                    Text(
                        stringResource(R.string.chip_mode, Texts.modeName(ctx, mode)) + "\n" + Texts.statusLine(ctx, kid),
                        style = KidType.Body, color = KidColors.OnSurfaceMuted,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                    )
                }
                AskSection(blockedPkg, version) // "ask permission" (AskUi.kt): nothing at all unless the parent allowed asking
                ParentButtons(contacts)
                QuietButton(stringResource(R.string.blocked_ok), onClose, Modifier.fillMaxWidth())
            }
            EmergencyButton(onEmergency)
        }
    }
}

/**
 * The block card's title: null = today's `blocked_title` (the owner's switch is off); else the
 * sentence from strings_rules.xml: the window's name and its end, time's up and the reset, or "not now".
 */
private fun blockTitle(ctx: android.content.Context, r: com.fire17.parentcontrol.kid.logic.BlockReason.Text?): String {
    if (r == null) return ctx.getString(R.string.blocked_title)
    return when (r.kind) {
        BlockKind.WINDOW_UNTIL -> ctx.getString(R.string.rules_block_window_until, r.name, r.time)
        BlockKind.WINDOW -> ctx.getString(R.string.rules_block_window, r.name)
        BlockKind.TIME_UP_TODAY -> ctx.getString(R.string.rules_block_time_up_today, r.time)
        BlockKind.TIME_UP_TOMORROW -> ctx.getString(R.string.rules_block_time_up_tomorrow, r.time)
        BlockKind.TIME_UP_PARENT -> ctx.getString(R.string.rules_block_time_up_parent)
        BlockKind.PLAIN -> ctx.getString(R.string.rules_block_not_now)
    }
}

/** A soft shield with a calm pause mark: "not now", never a punishment. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCalmShield(tint: Color) {
    val s = size.minDimension
    val c = center
    val g = com.fire17.parentcontrol.kid.ui.KidStyles.current.glyphGlow
    if (g > 0f) drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.28f * g), Color.Transparent), c, s * 0.6f), s * 0.6f, c)
    val p = androidx.compose.ui.graphics.Path().apply {
        moveTo(s * 0.5f, s * 0.08f)
        lineTo(s * 0.86f, s * 0.21f)
        lineTo(s * 0.86f, s * 0.47f)
        cubicTo(s * 0.86f, s * 0.72f, s * 0.69f, s * 0.87f, s * 0.5f, s * 0.95f)
        cubicTo(s * 0.31f, s * 0.87f, s * 0.14f, s * 0.72f, s * 0.14f, s * 0.47f)
        lineTo(s * 0.14f, s * 0.21f)
        close()
    }
    drawPath(p, tint.copy(alpha = 0.16f))
    drawPath(
        p, tint,
        style = androidx.compose.ui.graphics.drawscope.Stroke(
            s * 0.05f, join = androidx.compose.ui.graphics.StrokeJoin.Round,
        ),
    )
    val w = s * 0.07f
    drawLine(tint, Offset(s * 0.42f, s * 0.38f), Offset(s * 0.42f, s * 0.64f), w, androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(tint, Offset(s * 0.58f, s * 0.38f), Offset(s * 0.58f, s * 0.64f), w, androidx.compose.ui.graphics.StrokeCap.Round)
}
