package com.fire17.parentcontrol.parent.android

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.fire17.parentcontrol.parent.R

/**
 * Quick Settings tile. Neutral label (it can show over the lock screen), never a child's name or
 * mode, never a cycling toggle. A tap only OPENS the quick screen (chooser) after the phone is
 * unlocked; the quick screen then asks for the app lock and a confirm. Nothing is changed here.
 */
class QuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val t = qsTile ?: return
        t.label = getString(R.string.quick_tile_label)
        t.state = Tile.STATE_INACTIVE
        t.updateTile()
    }

    override fun onClick() {
        super.onClick()
        // Locked: the system asks for the PIN first and drops the Runnable if that fails or is cancelled.
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(QuickNotifications.quickPendingIntent(this, null, null))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(QuickNotifications.quickIntent(this, null, null))
        }
    }
}
