package com.fire17.parentcontrol.parent.genie

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * The append-only on-device log of the Genie link (skill invariant 5): `filesDir/pc-genie-log.jsonl`.
 * One JSON object per line. Nothing ever rewrites or trims it; "שכח את ה-Genie" does not clear it.
 * Rows hold time, verb, action, slot and outcome, or a link event; never a name, token, code or node id.
 */
object GenieLog {
    private const val FILE = "pc-genie-log.jsonl"
    private val lock = Any()

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)

    fun book(ctx: Context): GenieLogBook = object : GenieLogBook {
        override fun append(row: JSONObject) = GenieLog.append(ctx, row)
        override fun last(n: Int): List<JSONObject> = GenieLog.last(ctx, n)
        override fun total(): Int = GenieLog.total(ctx)
    }

    fun append(ctx: Context, row: JSONObject) {
        synchronized(lock) {
            try { file(ctx).appendText(row.toString() + "\n") } catch (_: Throwable) { }
        }
    }

    /** A link event (paired, refused_bound, wrong_code, pairing_closed, code_new, forgot, switch_on, switch_off). */
    fun link(ctx: Context, event: String) =
        append(ctx, JSONObject().put("t", System.currentTimeMillis()).put("by", "link").put("event", event))

    fun last(ctx: Context, n: Int): List<JSONObject> = synchronized(lock) {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        f.readLines().takeLast(n).mapNotNull { try { JSONObject(it) } catch (_: Throwable) { null } }
    }

    fun total(ctx: Context): Int = synchronized(lock) {
        val f = file(ctx)
        if (!f.exists()) 0 else f.useLines { it.count() }
    }
}
