package com.fire17.parentcontrol.parent.android

import android.content.Context
import android.util.AtomicFile
import com.fire17.parentcontrol.parent.logic.GuideFlags
import com.fire17.parentcontrol.parent.logic.GuideStore
import java.io.File

/**
 * Parent v2, band B (PARENT-V2-DESIGN §4.8): one small file per child, `guide-<child id>.flag`, in the app's private
 * files dir, written atomically the way [QuickPrefs] and [OnboardingFlag] write theirs. It holds which of G4, G6, G7
 * were done on this phone and whether the card is hidden. Not secret, not inside the vault (its format is not
 * touched). Removing the child deletes it. The words are read by the pure [GuideFlags].
 */
object GuideFlag {
    fun store(ctx: Context): GuideStore = object : GuideStore {
        private fun file(childId: String) = File(ctx.filesDir, GuideFlags.fileName(childId))

        override fun read(childId: String): String? = try {
            val f = file(childId)
            if (f.exists()) AtomicFile(f).readFully().decodeToString() else null
        } catch (e: Exception) {
            null
        }

        override fun write(childId: String, text: String): Boolean {
            val file = AtomicFile(file(childId))
            val out = try { file.startWrite() } catch (e: Exception) { return false }
            return try {
                out.write(text.encodeToByteArray())
                file.finishWrite(out)
                true
            } catch (e: Exception) {
                file.failWrite(out)
                false
            }
        }

        override fun delete(childId: String) {
            try { AtomicFile(file(childId)).delete() } catch (e: Exception) { }
        }
    }
}
