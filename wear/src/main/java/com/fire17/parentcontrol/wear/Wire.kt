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

    val ACTIONS = listOf("FULL", "PARTIAL", "LIMITED", "LOCK_ALL", "END_LOCK", "LOCK_MORNING")
    val DEFAULT_BUTTONS = listOf("FULL", "LIMITED", "LOCK_ALL", "END_LOCK")
    /** As the phone's OneTap.MAX_BUTTONS. */
    const val MAX_BUTTONS = 5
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
                val b = p[1].split(',').filter { it in ACTIONS }.distinct().take(MAX_BUTTONS)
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

/**
 * Which buttons each tile shows. Pure (tested). Every tile shows ONLY buttons the parent chose on the phone
 * ([Wire.State.buttons]): a tile never offers an action the parent left out.
 */
object TilePick {
    val MODES = listOf("FULL", "PARTIAL", "LIMITED")

    /** The one-tap tile: the first three chosen buttons (a tile has little room; the app shows them all). */
    fun oneTap(state: Wire.State?): List<String> = if (state == null || !state.on) emptyList() else state.buttons.take(3)

    /** The mode tile: the chosen modes, in the fixed order full, partial, limited. */
    fun modes(state: Wire.State?): List<String> = if (state == null || !state.on) emptyList() else MODES.filter { it in state.buttons }

    /** The mode in force, when it is one of the three: the button to mark. A lock or a custom day marks none. */
    fun marked(now: String?): String? = now?.takeIf { it in MODES }

    /**
     * The lock tile: ONE button. While everything is locked it ends the lock, otherwise it locks; each only
     * if the parent chose that button. Null = nothing to show (off, or neither button was chosen).
     */
    fun lock(state: Wire.State?, now: String?): String? {
        if (state == null || !state.on) return null
        val want = if (now == "LOCKED") "END_LOCK" else "LOCK_ALL"
        return want.takeIf { it in state.buttons }
    }

    /**
     * The "until the morning" tile: ONE button. Shown only if the parent chose "lock until the morning" on the phone.
     * While everything is locked it ends the lock (like the lock tile; only if "end the lock" was chosen too).
     */
    fun morning(state: Wire.State?, now: String?): String? {
        if (state == null || !state.on || "LOCK_MORNING" !in state.buttons) return null
        return if (now == "LOCKED") "END_LOCK".takeIf { it in state.buttons } else "LOCK_MORNING"
    }
}
