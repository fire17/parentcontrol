package com.fire17.parentcontrol.wear

/**
 * The watch's copy of the phone's WatchWire (parent logic/OneTap.kt): the same paths and the same formats,
 * kept in step by hand (this module cannot depend on :parent). Only action names, outcome names and a mode
 * word ever travel: no child name, id, number, app, usage or request.
 *
 * watch -> phone  MessageClient request on [PATH_TAP], payload = ONE action name, ASCII.
 * phone -> watch  the reply "<OUTCOME>|<NOW>", or "FAILED|<NOW>|KID_OLD" (the child's phone needs a newer kid app).
 * phone -> watch  DataClient item [PATH_STATE], key [KEY_STATE] = "<on>|<buttons>|<NOW>"; off = "0||-".
 */
object Wire {
    const val PATH_TAP = "/pc/onetap"
    const val PATH_STATE = "/pc/onetap/state"
    const val KEY_STATE = "s"

    val ACTIONS = listOf("FULL", "PARTIAL", "LIMITED", "LOCK_ALL", "END_LOCK")
    val DEFAULT_BUTTONS = listOf("FULL", "LIMITED", "LOCK_ALL", "END_LOCK")
    private val OUTCOMES = setOf("SENT", "WAITING", "FAILED", "NEEDS_APP", "OFF")
    private val NOWS = setOf("FULL", "PARTIAL", "LIMITED", "LOCKED", "CUSTOM", "-")

    data class State(val on: Boolean, val buttons: List<String>, val now: String)

    /** Anything not exactly in the format: null (the watch then shows "not known yet"). */
    fun parseState(s: String?): State? {
        val p = s?.split('|') ?: return null
        if (p.size != 3) return null
        val now = p[2].takeIf { it in NOWS } ?: return null
        return when (p[0]) {
            "0" -> State(false, emptyList(), "-")
            "1" -> {
                val b = p[1].split(',').filter { it in ACTIONS }.distinct().take(5)
                State(true, b.ifEmpty { DEFAULT_BUTTONS }, now)
            }
            else -> null
        }
    }

    /** [kidOld] = "FAILED|<NOW>|KID_OLD": the child's phone needs a newer kid app for this action. */
    data class Reply(val outcome: String, val now: String, val kidOld: Boolean = false)

    fun parseReply(bytes: ByteArray?): Reply? {
        val p = bytes?.decodeToString()?.split('|') ?: return null
        if (p.size !in 2..3 || p[0] !in OUTCOMES || p[1] !in NOWS) return null
        if (p.size == 3 && p[2] != "KID_OLD") return null
        return Reply(p[0], p[1], p.size == 3)
    }
}
