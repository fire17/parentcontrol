package com.fire17.parentcontrol.wear

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * The watch's end of the link. [tap] sends ONE request to the phone and returns its answer, or
 * [Outcome.UNREACHABLE] when no phone answers in time. Nothing is ever queued for later on the watch:
 * a tap that does not reach the phone now is reported as not sent, and that is the end of it.
 */
object PhoneLink {
    /** What the watch shows after a tap: the phone's five answers, plus "phone not reachable". */
    enum class Outcome { SENT, WAITING, FAILED, NEEDS_APP, OFF, UNREACHABLE, KID_OLD }

    data class Result(val outcome: Outcome, val now: String?)

    private const val TIMEOUT_MS = 20_000L

    suspend fun tap(ctx: Context, action: String): Result {
        if (action !in Wire.ACTIONS) return Result(Outcome.FAILED, null)
        val app = ctx.applicationContext
        val nodes = await(Wearable.getNodeClient(app).connectedNodes).orEmpty()
        // The paired phone: the nearby node first. The request carries the action name and nothing else.
        val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull() ?: return Result(Outcome.UNREACHABLE, null)
        val bytes = withTimeoutOrNull(TIMEOUT_MS) {
            await(Wearable.getMessageClient(app).sendRequest(node.id, Wire.PATH_TAP, action.encodeToByteArray()))
        } ?: return Result(Outcome.UNREACHABLE, null)
        val r = Wire.parseReply(bytes) ?: return Result(Outcome.FAILED, null)
        return Result(if (r.kidOld) Outcome.KID_OLD else Outcome.valueOf(r.outcome), r.now)
    }

    /** The last state the phone put in the Data Layer (buttons, mode, switch), or null if none yet. */
    suspend fun state(ctx: Context): Wire.State? {
        val uri = Uri.Builder().scheme("wear").authority("*").path(Wire.PATH_STATE).build()
        val buf = await(Wearable.getDataClient(ctx.applicationContext).getDataItems(uri)) ?: return null
        return try {
            val item = buf.firstOrNull() ?: return null
            Wire.parseState(DataMapItem.fromDataItem(item).dataMap.getString(Wire.KEY_STATE))
        } finally {
            buf.release()
        }
    }

    /** A Play services Task as a suspend call: its result, or null on failure. */
    private suspend fun <T> await(t: Task<T>): T? = suspendCancellableCoroutine { c ->
        t.addOnSuccessListener { if (c.isActive) c.resume(it) }
        t.addOnFailureListener { if (c.isActive) c.resume(null) }
        t.addOnCanceledListener { if (c.isActive) c.resume(null) }
    }

    fun label(action: String): Int = when (action) {
        "FULL" -> R.string.w_full
        "PARTIAL" -> R.string.w_partial
        "LIMITED" -> R.string.w_limited
        "LOCK_ALL" -> R.string.w_lock_all
        "LOCK_MORNING" -> R.string.w_lock_morning
        else -> R.string.w_end_lock
    }

    fun nowWords(now: String?): Int = when (now) {
        "FULL" -> R.string.w_full
        "PARTIAL" -> R.string.w_partial
        "LIMITED" -> R.string.w_limited
        "LOCKED" -> R.string.w_now_locked
        "CUSTOM" -> R.string.w_now_custom
        else -> R.string.w_now_unknown
    }

    fun outcomeWords(o: Outcome): Int = when (o) {
        Outcome.SENT -> R.string.w_out_sent
        Outcome.WAITING -> R.string.w_out_waiting
        Outcome.FAILED -> R.string.w_out_failed
        Outcome.NEEDS_APP -> R.string.w_out_needs_app
        Outcome.OFF -> R.string.w_out_off
        Outcome.UNREACHABLE -> R.string.w_out_unreachable
        Outcome.KID_OLD -> R.string.w_out_kid_old
    }
}
