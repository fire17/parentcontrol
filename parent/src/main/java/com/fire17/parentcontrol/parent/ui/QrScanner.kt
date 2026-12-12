package com.fire17.parentcontrol.parent.ui

/**
 * QR scanning of the kid's pairing code, behind one interface.
 *
 * NOT DONE: no camera/QR library is wired yet (the disk hold forbids downloads; CameraX + a decoder
 * would be the plan). [NotAvailable] is the only implementation: the pair screen shows the scan
 * button disabled with a plain explanation, and paste/type pairing (fully implemented) is the way in.
 * A real implementation returns the scanned text to the same [PairingInput][com.fire17.parentcontrol.parent.logic.PairingInput] path.
 */
interface QrScanner {
    val isAvailable: Boolean

    /** Starts a scan; [onText] gets the raw text of the code, or null if cancelled. */
    fun scan(onText: (String?) -> Unit)

    object NotAvailable : QrScanner {
        override val isAvailable: Boolean = false
        override fun scan(onText: (String?) -> Unit) = onText(null)
    }
}
