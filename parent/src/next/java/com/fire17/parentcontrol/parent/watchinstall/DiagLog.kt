package com.fire17.parentcontrol.parent.watchinstall

import android.content.Context
import android.util.AtomicFile
import com.fire17.parentcontrol.parent.logic.Diag
import java.io.File

/**
 * -Pnext only: the app's diagnostics ring (logic/Diag), kept in memory and in ONE app-private file (diag.log, at most
 * Diag.MAX_ENTRIES lines of at most Diag.MAX_CHARS) so it survives a restart. Read by the Genie link's `diag` verb
 * (read-only). Lines come only from Diag.line (typed fields); nothing here formats text. Never logged to logcat.
 */
object DiagLog {
    private const val FILE = "diag.log"
    private val ring = Diag.Ring()
    @Volatile private var loaded = false
    @Volatile private var appCtx: Context? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        load()
    }

    /** Adds one event; [newRun] = the start of an install / pairing run (timestamps count from there). */
    fun add(e: Diag.Event, newRun: Boolean = false) {
        load()
        ring.add(e, System.currentTimeMillis(), newRun)
        save()
    }

    fun lines(): List<String> { load(); return ring.all() }

    private fun file(): AtomicFile? = appCtx?.let { AtomicFile(File(it.filesDir, FILE)) }

    @Synchronized private fun load() {
        if (loaded) return
        val f = file() ?: return
        loaded = true
        try { if (f.baseFile.exists()) ring.restore(f.readFully().decodeToString().lines()) } catch (e: Exception) { }
    }

    @Synchronized private fun save() {
        val f = file() ?: return
        val out = try { f.startWrite() } catch (e: Exception) { return }
        try { out.write(ring.all().joinToString("\n").toByteArray()); f.finishWrite(out) } catch (e: Exception) { f.failWrite(out) }
    }
}
