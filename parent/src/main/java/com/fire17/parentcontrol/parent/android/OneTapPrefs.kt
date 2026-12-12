package com.fire17.parentcontrol.parent.android

import android.content.Context
import android.util.AtomicFile
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.WearGate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * One-tap's three settings, each in its own small file in the app's private files dir, written atomically
 * like [QuickPrefs]: the switch ("on"/"off", DEFAULT OFF), the chosen buttons, the chosen child id. Not
 * secret, not in the vault (the vault's format is not touched for a preference). The child id never leaves
 * this phone. [version] ticks on every save so the widget and the watch bridge can follow.
 */
object OneTapPrefs {
    private const val FLAG = "onetap.flag"
    private const val BUTTONS = "onetap.buttons"
    private const val CHILD = "onetap.child"
    /** "Until the morning": the hour as minute of day (Morning.CHOICES); nothing stored = 06:00. */
    private const val MORNING = "onetap.morning"
    /** "1" while the one "off" write to the watch is still owed (set by on → off, WearGate). Survives a restart. */
    private const val OFF_OWED = "onetap.offowed"

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> get() = _version

    /** Only in parent v2 (-Pnext, resource bool v2_next): the old arrangement never reads the file at all. */
    fun isOn(ctx: Context): Boolean = isV2(ctx) && OneTap.switchFrom(read(ctx, FLAG))

    fun isV2(ctx: Context): Boolean = try { ctx.resources.getBoolean(com.fire17.parentcontrol.parent.R.bool.v2_next) } catch (e: Exception) { false }
    /**
     * Saves the switch. The "off" write to the watch becomes owed when it goes on → off, read from the FILE's
     * previous value (not process memory), so it also works in a fresh process. Turning it on clears it.
     */
    fun setOn(ctx: Context, on: Boolean): Boolean {
        val was = isOn(ctx)
        val owed = WearGate.offOwedAfterSwitch(was, on, offOwed(ctx))
        if (owed != offOwed(ctx) && !write(ctx, OFF_OWED, if (owed) "1" else null)) return false
        return write(ctx, FLAG, if (on) "on" else "off")
    }

    fun offOwed(ctx: Context): Boolean = isV2(ctx) && read(ctx, OFF_OWED)?.trim() == "1"
    fun clearOffOwed(ctx: Context) { write(ctx, OFF_OWED, null) }

    fun buttons(ctx: Context): List<OneTap.Action> = OneTap.decodeButtons(read(ctx, BUTTONS))
    fun setButtons(ctx: Context, list: List<OneTap.Action>): Boolean = write(ctx, BUTTONS, OneTap.encodeButtons(list))

    fun child(ctx: Context): String? = read(ctx, CHILD)?.trim()?.ifEmpty { null }

    fun morningMinute(ctx: Context): Int = com.fire17.parentcontrol.parent.logic.Morning.minuteFrom(read(ctx, MORNING))
    fun setMorningMinute(ctx: Context, minute: Int): Boolean = write(ctx, MORNING, minute.toString())
    fun setChild(ctx: Context, id: String?): Boolean = write(ctx, CHILD, id)

    private fun read(ctx: Context, name: String): String? = try {
        val f = File(ctx.filesDir, name)
        if (f.exists()) AtomicFile(f).readFully().decodeToString() else null
    } catch (e: Exception) {
        null
    }

    private fun write(ctx: Context, name: String, text: String?): Boolean {
        val file = AtomicFile(File(ctx.filesDir, name))
        if (text == null) { file.delete(); _version.value++; return true }
        val out = try { file.startWrite() } catch (e: Exception) { return false }
        return try {
            out.write(text.encodeToByteArray())
            file.finishWrite(out)
            _version.value++
            true
        } catch (e: Exception) {
            file.failWrite(out)
            false
        }
    }
}
