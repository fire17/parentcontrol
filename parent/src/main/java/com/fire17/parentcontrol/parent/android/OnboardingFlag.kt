package com.fire17.parentcontrol.parent.android

import android.content.Context
import android.util.AtomicFile
import java.io.File

/**
 * Parent v2: where the first run stands (PARENT-V2-DESIGN §4.7). One word (`signin`, `name`, `perms`,
 * `pair` or `done`) in `onboarding.flag` in the app's private files dir, written atomically the way
 * [QuickPrefs] writes its flag. Not secret, not inside the vault: the vault's format is not touched.
 * The meaning of the word is decided by the pure [com.fire17.parentcontrol.parent.logic.OnboardingStage].
 */
object OnboardingFlag {
    private const val FILE_NAME = "onboarding.flag"

    /** The stored word, or null when there is no file (or it cannot be read). */
    fun read(ctx: Context): String? = try {
        val f = File(ctx.filesDir, FILE_NAME)
        if (f.exists()) AtomicFile(f).readFully().decodeToString() else null
    } catch (e: Exception) {
        null
    }

    /** False if it could not be saved (the first run then resumes one step earlier; nothing else depends on it). */
    fun write(ctx: Context, word: String): Boolean {
        val file = AtomicFile(File(ctx.filesDir, FILE_NAME))
        val out = try { file.startWrite() } catch (e: Exception) { return false }
        return try {
            out.write(word.encodeToByteArray())
            file.finishWrite(out)
            true
        } catch (e: Exception) {
            file.failWrite(out)
            false
        }
    }
}
