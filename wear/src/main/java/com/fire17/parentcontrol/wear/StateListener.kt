package com.fire17.parentcontrol.wear

import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService

/**
 * The phone changed the buttons, the mode or the switch (DataClient item /pc/onetap/state): redraw the tile.
 * The data itself is read when the tile or the app draws; nothing is stored here.
 */
class StateListener : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        // The service releases the buffer itself after this returns.
        TileUpdate.request(this)
    }
}
