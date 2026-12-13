package com.fire17.parentcontrol.parent

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.android.parentApp
import com.fire17.parentcontrol.parent.ui.ParentUi
import com.fire17.parentcontrol.parent.ui2.ParentUiV2

/**
 * The only activity. Thin: it owns the app lock's lifecycle (locked on open and whenever the app
 * leaves the screen) and hosts the Compose UI. All decisions live in the tested logic package.
 *
 * FLAG_SECURE: the screens show a child's rules and, on "add parent", a pairing text with the kid's
 * secret id, so screenshots and the recent-apps preview are blocked.
 */
class MainActivity : ComponentActivity() {
    private lateinit var lock: AppLock
    private var locked by mutableStateOf(true)

    /**
     * A pairing text that arrived as a `pcontrol:` link (camera QR scan). SECRET (it holds the kid's
     * id): memory only, never logged. It only fills the pairing field; nothing is sent until the
     * parent has passed the lock and tapped Connect.
     */
    private var incomingPairText by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge() // status and navigation bars follow light / dark; screens add their own safe-area padding
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        lock = AppLock(this, parentApp.lockPolicy)
        takeLink(intent)
        // -Pnext builds set R.bool.v2_next (src/next/res): the re-arranged v2 root, with its first run. Otherwise as before.
        val v2 = resources.getBoolean(R.bool.v2_next)
        setContent {
            if (v2) ParentUiV2(
                controller = parentApp.controller,
                lock = lock,
                locked = locked,
                onUnlocked = { locked = false },
                onChanged = { parentApp.kickRetry() },
                incomingPairText = incomingPairText,
                onPairTextTaken = { incomingPairText = null },
            ) else ParentUi(
                controller = parentApp.controller,
                lock = lock,
                locked = locked,
                onUnlocked = { locked = false },
                onChanged = { parentApp.kickRetry() },
                incomingPairText = incomingPairText,
                onPairTextTaken = { incomingPairText = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeLink(intent)
    }

    private fun takeLink(i: Intent?) {
        if (i?.action != Intent.ACTION_VIEW) return
        val text = i.dataString ?: return
        if (text.startsWith("pcontrol:") && text.length <= 2048) incomingPairText = text
        i.data = null // do not re-read the same link after a rotation
    }

    override fun onResume() {
        super.onResume()
        locked = lock.policy.isLocked
        parentApp.controller.retrySave()
        // Automatic watch update (v2 only; nothing without -Pnext): WatchInstallGate + WatchAutoUpdate decide, quietly.
        com.fire17.parentcontrol.parent.wear.WatchInstallBridge.appForeground(this)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !lock.isPrompting) {
            lock.policy.onBackground()
            locked = true
        }
    }
}
