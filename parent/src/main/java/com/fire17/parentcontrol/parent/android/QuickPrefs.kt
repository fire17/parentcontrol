package com.fire17.parentcontrol.parent.android

import android.content.Context
import android.util.AtomicFile
import java.io.File

/**
 * The "quick mode buttons" switch (default OFF). Stored next to the vault in the app's private
 * files dir, written atomically like [KeystoreVaultStore]. One word, not secret, so not encrypted
 * (it is not inside the vault: the vault's format is not touched for a UI preference).
 */
object QuickPrefs {
    private const val FILE_NAME = "quick_modes.flag"

    fun isEnabled(ctx: Context): Boolean = try {
        val f = File(ctx.filesDir, FILE_NAME)
        f.exists() && AtomicFile(f).readFully().decodeToString().trim() == "on"
    } catch (e: Exception) {
        false
    }

    /** False if it could not be saved. */
    fun setEnabled(ctx: Context, on: Boolean): Boolean {
        val file = AtomicFile(File(ctx.filesDir, FILE_NAME))
        val out = try { file.startWrite() } catch (e: Exception) { return false }
        return try {
            out.write((if (on) "on" else "off").encodeToByteArray())
            file.finishWrite(out)
            true
        } catch (e: Exception) {
            file.failWrite(out)
            false
        }
    }
}
