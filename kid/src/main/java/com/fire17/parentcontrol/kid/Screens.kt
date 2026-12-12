package com.fire17.parentcontrol.kid

import android.Manifest
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PairingPayload
import com.fire17.parentcontrol.core.PinHash
import com.fire17.parentcontrol.kid.logic.Addrs
import com.fire17.parentcontrol.kid.logic.CodeIssuePolicy
import com.fire17.parentcontrol.kid.logic.ControlAccess
import com.fire17.parentcontrol.kid.logic.Enforcement
import com.fire17.parentcontrol.kid.logic.LocalOverride
import com.fire17.parentcontrol.kid.logic.OwnerRelease
import com.fire17.parentcontrol.kid.logic.PrivacyView
import com.fire17.parentcontrol.kid.ui.BodyText
import com.fire17.parentcontrol.kid.ui.ChecklistRow
import com.fire17.parentcontrol.kid.ui.GlassCard
import com.fire17.parentcontrol.kid.ui.KidAccents
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidShapes
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.KidScreen
import com.fire17.parentcontrol.kid.ui.PrimaryButton
import com.fire17.parentcontrol.kid.ui.QuietButton
import com.fire17.parentcontrol.kid.ui.ScreenTitle
import com.fire17.parentcontrol.kid.ui.SectionTitle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- Setup: pairing QR + permission checklist -----------------------------------------------

@Composable
fun SetupScreen(onBack: () -> Unit, onPin: () -> Unit) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } } // live: id appears after bind; perms change in Settings

    // Setup is a grown-up screen outside any mode: the neutral (ice-blue) aurora.
    KidScreen(mode = null) {
        ScreenTitle(stringResource(R.string.setup_title))
        GlassCard(Modifier.fillMaxWidth()) {
            PairingSection(kid, version, tick, onPin)
        }
        SectionTitle(stringResource(R.string.checklist_title))
        GlassCard(Modifier.fillMaxWidth()) {
            Checklist(version + tick)
        }
        QuietButton(stringResource(R.string.back), onClick = onBack, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PairingSection(kid: Kid, version: Long, tick: Int, onPin: () -> Unit) {
    val ctx = LocalContext.current
    // Re-read every refresh: a code rotated by 5 wrong tries or minted by add_parent shows at once.
    val code = remember(version, tick) { kid.activeCode() }
    val nodeId = remember(version, tick) { kid.transport.ownNodeId() }
    val decision = remember(version, tick) { kid.codeIssueDecision() }
    val paired = remember(version, tick) { kid.isPaired() }
    val payload = remember(code, nodeId) {
        if (code == null || nodeId == null) null
        else runCatching { PairingPayload(nodeId, code, Addrs.forPairing(kid.transport.ownAddr())).format() }.getOrNull()
    }

    when {
        payload != null -> {
            BodyText(stringResource(R.string.pair_scan))
            val qr = remember(payload) { qrBitmap(payload, 720) }
            if (qr != null) {
                // The QR stays black on white (scanners need contrast), set in a luminous frame.
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .clip(KidShapes.Tile)
                            .border(2.dp, KidAccents.Neutral.primary, KidShapes.Tile)
                            .background(Color.White)
                            .padding(KidSpacing.M),
                    ) {
                        Image(qr.asImageBitmap(), contentDescription = stringResource(R.string.pair_qr_desc), modifier = Modifier.size(256.dp))
                    }
                }
            }
            Text(
                stringResource(R.string.pair_code, code ?: ""),
                style = KidType.Headline,
                color = KidAccents.Neutral.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            PrimaryButton(stringResource(R.string.pair_copy), onClick = { copy(ctx, payload) }, modifier = Modifier.fillMaxWidth())
            // 0.9.4: only before the first parent connects; a paired phone shows exactly what 0.9.3 did.
            if (com.fire17.parentcontrol.kid.logic.ConnectCard.copyHintVisible(paired)) {
                BodyText(stringResource(R.string.pair_copy_hint), muted = true)
            }
        }
        code != null && nodeId == null -> BodyText(stringResource(R.string.pair_waiting_network), muted = true)
        else -> when (decision) {
            CodeIssuePolicy.Decision.ALLOW -> PrimaryButton(
                stringResource(if (kid.isPaired()) R.string.pair_new_code else R.string.pair_start),
                onClick = { kid.issueCodeFromUi() },
                modifier = Modifier.fillMaxWidth(),
            )
            CodeIssuePolicy.Decision.NEED_PIN -> {
                BodyText(stringResource(R.string.pair_need_pin))
                PrimaryButton(stringResource(R.string.pin_title), onClick = onPin, modifier = Modifier.fillMaxWidth())
            }
            CodeIssuePolicy.Decision.NO_PIN_SET -> BodyText(stringResource(R.string.pair_only_parent_app), muted = true)
        }
    }
}

internal fun qrBitmap(text: String, px: Int): Bitmap? = try {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, px, px, mapOf(EncodeHintType.MARGIN to 2))
    val pixels = IntArray(px * px)
    for (y in 0 until px) for (x in 0 until px) pixels[y * px + x] = if (m.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    Bitmap.createBitmap(pixels, px, px, Bitmap.Config.ARGB_8888)
} catch (t: Throwable) {
    null
}

internal fun copy(ctx: Context, text: String) {
    try {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("pcontrol", text)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        }
        cm.setPrimaryClip(clip)
    } catch (t: Throwable) { /* clipboard unavailable */ }
}

private class Item(val label: Int, val granted: Boolean, val optional: Boolean = false, val action: () -> Unit)

@Composable
private fun Checklist(refresh: Long) {
    val ctx = LocalContext.current
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { Kid.get(ctx).changed() }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Kid.get(ctx).changed() }
    val assistant = remember(refresh) { Platform.isAssistant(ctx) }
    val items = remember(refresh) {
        val h = Platform.health(ctx)
        listOf(
            Item(R.string.chk_home, h.defaultHome) { requestRole(ctx, RoleManager.ROLE_HOME)?.let { roleLauncher.launch(it) } ?: open(ctx, Intent(Settings.ACTION_HOME_SETTINGS)) },
            Item(R.string.chk_assistant, assistant) { openAssistantPicker(ctx) },
            Item(R.string.chk_usage, h.usageAccess) { open(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
            Item(R.string.chk_overlay, Platform.overlayPermission(ctx), optional = assistant) { open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))) },
            Item(R.string.chk_notifications, h.notifications) {
                if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                else open(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            },
            Item(R.string.chk_battery, h.batteryExempt, optional = assistant) {
                open(ctx, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
            },
            Item(R.string.chk_call_redirection, h.callRedirection) { requestRole(ctx, RoleManager.ROLE_CALL_REDIRECTION)?.let { roleLauncher.launch(it) } },
            Item(
                R.string.chk_call_phone,
                ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED,
                optional = true,
            ) { permLauncher.launch(Manifest.permission.CALL_PHONE) },
            Item(R.string.chk_notif_hide, KidNotificationGuard.accessGranted(ctx), optional = true) {
                val opened = Build.VERSION.SDK_INT >= 30 && try {
                    ctx.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, KidNotificationGuard.component(ctx).flattenToString())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                } catch (t: Throwable) { false }
                if (!opened) open(ctx, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
        )
    }
    val fix = stringResource(R.string.chk_fix)
    Column(verticalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
        items.forEach { item ->
            ChecklistRow(
                label = stringResource(item.label),
                done = item.granted,
                optional = item.optional,
                fixLabel = fix,
                onFix = item.action,
            )
        }
        if (!assistant) BodyText(stringResource(R.string.chk_assistant_hint), muted = true)
        BodyText(stringResource(R.string.chk_assistant_privacy), muted = true)
        BodyText(stringResource(R.string.chk_notif_hide_privacy), muted = true)
    }
}

internal fun requestRole(ctx: Context, role: String): Intent? = try {
    val rm = ctx.getSystemService(RoleManager::class.java)
    if (rm.isRoleAvailable(role) && !rm.isRoleHeld(role)) rm.createRequestRoleIntent(role) else null
} catch (t: Throwable) {
    null
}

/** Android does not let an app request the assistant role: the person picks it in Settings. */
internal fun openAssistantPicker(ctx: Context) {
    for (action in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)) {
        try {
            ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (t: Throwable) { /* this phone has no such screen: try the next one */ }
    }
}

internal fun open(ctx: Context, i: Intent) {
    try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (t: Throwable) {
        try { ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (t2: Throwable) { /* nothing to open */ }
    }
}

// ---- "מה ההורה רואה" — generated from core's Privacy.REPLY_FIELD_PATHS ----------------------

@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val groups = remember { PrivacyView.groups() }
    KidScreen(mode = null) {
        ScreenTitle(stringResource(R.string.privacy_title))
        BodyText(stringResource(R.string.privacy_intro), muted = true)
        groups.forEach { g ->
            GlassCard(Modifier.fillMaxWidth()) {
                SectionTitle(label(ctx, g.top))
                g.paths.filter { it != g.top }.forEach { p -> GlowBullet(label(ctx, p)) }
            }
        }
        // What the parent never sees: its own card, edged in the calm success green.
        GlassCard(
            Modifier
                .fillMaxWidth()
                .border(1.5.dp, KidColors.Success.copy(alpha = 0.7f), KidShapes.Card),
        ) {
            Text(stringResource(R.string.privacy_never), style = KidType.TitleSmall, color = KidColors.Success)
        }
        QuietButton(stringResource(R.string.back), onClick = onBack, modifier = Modifier.fillMaxWidth())
    }
}

/** One bullet line: a small luminous dot (start side, so it mirrors in Hebrew) + the item text. */
@Composable
internal fun GlowBullet(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(KidSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(KidAccents.Neutral.primary),
        )
        Text(text, style = KidType.Body, color = KidColors.OnSurface, modifier = Modifier.weight(1f))
    }
}

/** The label for a contract path; falls back to the raw path, so a new path still shows. */
private fun label(ctx: Context, path: String): String {
    @Suppress("DiscouragedApi")
    val id = ctx.resources.getIdentifier(PrivacyView.resName(path), "string", ctx.packageName)
    return if (id != 0) ctx.getString(id) else path
}

// ---- Parent PIN: local override + unlock new pairing code -------------------------------------

@Composable
fun PinScreen(onDone: () -> Unit, onSetup: () -> Unit = {}) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val granted = remember(version) { kid.pinGranted() }

    KidScreen(mode = null) {
        ScreenTitle(stringResource(R.string.pin_title))
        if (!kid.hasPin()) {
            GlassCard(Modifier.fillMaxWidth()) { BodyText(stringResource(R.string.pin_not_set)) }
        } else if (!granted) {
            GlassCard(Modifier.fillMaxWidth()) {
              BodyText(stringResource(R.string.pin_explain), muted = true)
              OutlinedTextField(
                  value = pin,
                  onValueChange = { v -> if (v.length <= 8 && v.all { it.isDigit() }) pin = v },
                  label = { Text(stringResource(R.string.pin_hint)) },
                  singleLine = true,
                  visualTransformation = PasswordVisualTransformation(),
                  keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                  textStyle = KidType.Headline.copy(color = KidColors.OnSurface, textAlign = TextAlign.Center),
                  shape = KidShapes.Row,
                  modifier = Modifier.fillMaxWidth(),
              )
              PrimaryButton(stringResource(R.string.pin_check), modifier = Modifier.fillMaxWidth(), enabled = !busy && PinHash.isValidPin(pin), onClick = {
                  busy = true
                  scope.launch {
                      val r = withContext(Dispatchers.Default) { kid.checkPin(pin) } // PBKDF2: off the main thread
                      pin = ""
                      busy = false
                      msg = when (r) {
                          Kid.PinResult.Ok -> null
                          Kid.PinResult.Wrong -> ctx.getString(R.string.pin_wrong)
                          Kid.PinResult.NoPin -> ctx.getString(R.string.pin_not_set)
                          is Kid.PinResult.Locked -> ctx.getString(R.string.pin_locked, ((r.waitMs + 59_999) / 60_000).toInt())
                      }
                  }
              })
            }
        } else {
            BodyText(stringResource(R.string.pin_ok))
            LocalOverride.DURATIONS_MIN.forEach { min ->
                // One card per duration, one full-width button per mode: labels never wrap into tall pills.
                GlassCard(Modifier.fillMaxWidth()) {
                    Mode.entries.forEach { m ->
                        QuietButton(
                            stringResource(R.string.override_for, Texts.modeName(ctx, m), min),
                            onClick = { if (kid.startOverride(m, min)) onDone() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            if (kid.overrideActive()) {
                PrimaryButton(stringResource(R.string.override_end), onClick = { if (kid.endOverride()) onDone() }, modifier = Modifier.fillMaxWidth())
            }
            if (kid.codeIssueDecision() == CodeIssuePolicy.Decision.ALLOW && kid.isPaired()) {
                QuietButton(stringResource(R.string.pair_new_code), onClick = { kid.issueCodeFromUi() }, modifier = Modifier.fillMaxWidth())
            }
        }
        msg?.let {
            Text(it, style = KidType.Label, color = KidColors.Warning, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        // Parent switches: free while the phone is not paired yet, behind the PIN after (ControlAccess).
        if (remember(version) { kid.controlDecision() } == ControlAccess.Decision.ALLOW) ControlSection(kid, version, onSetup)
        QuietButton(stringResource(R.string.back), onClick = onDone, modifier = Modifier.fillMaxWidth())
    }
}

// ---- Parent switches: how this phone is guarded, and letting go of it (KidControl) -------------

@Composable
private fun ControlSection(kid: Kid, version: Long, onSetup: () -> Unit) {
    val ctx = LocalContext.current
    val released = remember(version) { kid.released() }
    val enforcement = remember(version) { KidControl.enforcement(ctx) }
    val assistantOffered = remember(version) { KidControl.offersAssistant(ctx) }

    SectionTitle(stringResource(R.string.ctl_title))
    GlassCard(Modifier.fillMaxWidth()) {
        BodyText(
            stringResource(
                when {
                    released -> R.string.ctl_now_released
                    enforcement == Enforcement.LAUNCHER -> R.string.ctl_now_launcher
                    else -> R.string.ctl_now_lock
                },
            ),
        )
        if (released) {
            // Android asks a person to confirm the home screen and the assistant again: Setup shows what is missing.
            PrimaryButton(stringResource(R.string.ctl_restore), onClick = { if (KidControl.restoreAll(ctx)) onSetup() }, modifier = Modifier.fillMaxWidth())
        } else {
            if (enforcement == Enforcement.LAUNCHER) {
                QuietButton(stringResource(R.string.ctl_to_lock), onClick = { KidControl.setEnforcement(ctx, Enforcement.LOCK_ONLY) }, modifier = Modifier.fillMaxWidth())
                BodyText(stringResource(R.string.ctl_lock_note), muted = true)
            } else {
                QuietButton(stringResource(R.string.ctl_to_launcher), onClick = { if (KidControl.setEnforcement(ctx, Enforcement.LAUNCHER)) onSetup() }, modifier = Modifier.fillMaxWidth())
            }
            QuietButton(
                stringResource(if (assistantOffered) R.string.ctl_assistant_off else R.string.ctl_assistant_on),
                onClick = { KidControl.setAssistant(ctx, !assistantOffered) },
                modifier = Modifier.fillMaxWidth(),
            )
            PrimaryButton(stringResource(R.string.ctl_release), onClick = { KidControl.releaseAll(ctx) }, modifier = Modifier.fillMaxWidth())
            BodyText(stringResource(R.string.ctl_release_note), muted = true)
        }
    }

    // The phone's app switcher: regular / ours / blocked (SwitcherModeCard, OurSwitcherUi.kt).
    SwitcherModeCard(kid, version)

    // Block screen words and timer heads-up: both on (the owner's yes); each can be turned off here.
    val blockReasons = remember(version) { kid.blockReasons() }
    val timerWarnings = remember(version) { kid.timerWarnings() }
    SectionTitle(stringResource(R.string.rules_show_title))
    GlassCard(Modifier.fillMaxWidth()) {
        BodyText(stringResource(if (blockReasons) R.string.rules_show_reason_on else R.string.rules_show_reason_off))
        QuietButton(
            stringResource(if (blockReasons) R.string.rules_show_reason_turn_off else R.string.rules_show_reason_turn_on),
            onClick = { kid.setBlockReasons(!blockReasons) },
            modifier = Modifier.fillMaxWidth(),
        )
        BodyText(stringResource(if (timerWarnings) R.string.rules_show_warn_on else R.string.rules_show_warn_off))
        QuietButton(
            stringResource(if (timerWarnings) R.string.rules_show_warn_turn_off else R.string.rules_show_warn_turn_on),
            onClick = { kid.setTimerWarnings(!timerWarnings) },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    // Government emergency alerts: the parent's own switch, hidden unless the parent turns it on.
    val showAlerts = remember(version) { kid.showAlerts() }
    SectionTitle(stringResource(R.string.alr_title))
    GlassCard(Modifier.fillMaxWidth()) {
        BodyText(stringResource(if (showAlerts) R.string.alr_shown else R.string.alr_hidden))
        QuietButton(
            stringResource(if (showAlerts) R.string.alr_hide else R.string.alr_show),
            onClick = { kid.setShowAlerts(!showAlerts) },
            modifier = Modifier.fillMaxWidth(),
        )
        BodyText(stringResource(R.string.alr_note), muted = true)
        // Kinds are chosen only in the phone's own screen; general Settings if it cannot be opened directly.
        QuietButton(
            stringResource(R.string.alr_open_settings),
            onClick = { open(ctx, kid.alertSettingsIntent() ?: Intent(Settings.ACTION_SETTINGS)) },
            modifier = Modifier.fillMaxWidth(),
        )
        BodyText(stringResource(R.string.alr_open_note), muted = true)
    }

    // Device owner: shown always, so the parent can see whether it is on. Giving it back needs one tap.
    val owner = remember(version) { KidOwner.isOwner(ctx) }
    var ownerMsg by remember { mutableStateOf<Int?>(null) }
    // Only in the build that carries the device-owner declaration; the ordinary build shows nothing.
    if (remember { KidOwner.supported(ctx) }) {
    SectionTitle(stringResource(R.string.own_title))
    GlassCard(Modifier.fillMaxWidth()) {
        BodyText(stringResource(if (owner) R.string.own_on else R.string.own_off), muted = !owner)
        if (owner) {
            QuietButton(
                stringResource(R.string.own_release),
                onClick = {
                    ownerMsg = when (KidOwner.release(ctx)) {
                        OwnerRelease.Result.Done -> R.string.own_done
                        is OwnerRelease.Result.StillPaused -> R.string.own_still_paused
                        OwnerRelease.Result.StillOwner -> R.string.own_still_owner
                        OwnerRelease.Result.NotOwner, null -> null
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            BodyText(stringResource(R.string.own_release_note), muted = true)
        }
        ownerMsg?.let { BodyText(stringResource(it)) }
    }
    }

    // What Android lets only a person change, by hand: each button opens the right settings screen.
    SectionTitle(stringResource(R.string.ctl_manual_title))
    GlassCard(Modifier.fillMaxWidth()) {
        BodyText(stringResource(R.string.ctl_manual_note), muted = true)
        QuietButton(stringResource(R.string.chk_usage), onClick = { open(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, modifier = Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.chk_overlay), onClick = { open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))) }, modifier = Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.ctl_open_home), onClick = { open(ctx, Intent(Settings.ACTION_HOME_SETTINGS)) }, modifier = Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.ctl_open_assistant), onClick = { openAssistantPicker(ctx) }, modifier = Modifier.fillMaxWidth())
    }
}
