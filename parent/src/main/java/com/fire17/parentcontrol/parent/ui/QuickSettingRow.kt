package com.fire17.parentcontrol.parent.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.QuickNotifications
import com.fire17.parentcontrol.parent.android.QuickPrefs

/**
 * The one setting of the quick switch: "quick mode buttons in notifications" (default OFF). Turning
 * it on asks for POST_NOTIFICATIONS on Android 13+ (declared, never asked for before). Showing this
 * row (home screen, i.e. "the app was opened") also starts keeping the notifications in step.
 */
@Composable
internal fun QuickSettingRow() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(QuickPrefs.isEnabled(ctx)) }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        QuickNotifications.ensureWatching(ctx)
        QuickNotifications.refresh(ctx)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) QuickNotifications.refresh(ctx)
    }
    fun set(v: Boolean) {
        if (!QuickPrefs.setEnabled(ctx, v)) return
        on = v
        denied = false
        if (v && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        QuickNotifications.refresh(ctx)
    }
    ToneCard(Tone.PLAIN) {
        Row(
            Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.quick_setting_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.quick_setting_desc), style = MaterialTheme.typography.bodySmall, color = LocalPColors.current.inkMuted)
                if (denied) Text(stringResource(R.string.quick_setting_denied), style = MaterialTheme.typography.bodySmall, color = Warn)
            }
            Switch(checked = on, onCheckedChange = { set(it) })
        }
    }
}
