package com.fire17.parentcontrol.parent.genie

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/*
 * The Genie link's command side, in pure logic (no Android): the frame parser, the router's decisions
 * and the "should the link run" rule. Wire spec: genie/PROTOCOL.md at the lab root. JVM-tested in
 * GenieRouterTest with a fake [GenieActions].
 */

/** The five things the link can ask for. Nothing else exists on it. */
enum class GenieAction {
    FULL, PARTIAL, LIMITED, LOCK_ALL, END_LOCK;

    companion object {
        /** Exact upper-case names only; anything else is null (never a default). */
        fun parse(s: String?): GenieAction? = entries.firstOrNull { it.name == s }
    }
}

/**
 * What happened for one child. Declared from best to worst: the reply's top-level outcome is the worst
 * slot's (PROTOCOL.md: OFF > FAILED > NEEDS_APP > WAITING > SENT).
 */
enum class Outcome { SENT, WAITING, NEEDS_APP, FAILED, OFF }

/** One child, by slot number only (1, 2, … in the parent app's order). Never a name. */
data class SlotState(val slot: Int, val mode: String?, val lockOn: Boolean, val waiting: Boolean)

/** One child's answer to a `set`: the outcome, and an optional [note] ("no_lock", "kid_app_old"; never a name). */
data class Applied(val outcome: Outcome, val note: String? = null)

/**
 * The parent app, as the link sees it. The ONE implementation (ParentGenieActions, the merge-point file)
 * hands [apply] to the same function as the parent's own one-tap change. [apply] must answer NEEDS_APP,
 * never apply, for PARTIAL with no apps chosen or LIMITED with no parents' numbers; and END_LOCK with no
 * lock to end (none active, none waiting) answers SENT + "no_lock" and sends nothing.
 */
interface GenieActions {
    /** Every child, in slot order. */
    fun status(): List<SlotState>

    /** One child. Throwing counts as FAILED. */
    suspend fun apply(action: GenieAction, childSlot: Int): Applied
}

/** Where every command lands (append-only, on the phone). */
interface GenieLogBook {
    fun append(row: JSONObject)
    fun last(n: Int): List<JSONObject>
    fun total(): Int
}

/** A command frame, parsed. */
sealed interface GenieCommand {
    object Ping : GenieCommand
    object Status : GenieCommand
    data class Change(val action: GenieAction, val slot: Int?) : GenieCommand
    data class ReadLog(val n: Int) : GenieCommand
    /** The app's own diagnostics ring (logic/Diag): read-only, starts nothing. */
    object Diag : GenieCommand
    data class Bad(val error: String) : GenieCommand

    companion object {
        const val LOG_DEFAULT = 20
        const val LOG_MAX = 200

        fun parse(frame: ByteArray): GenieCommand {
            val o = try { JSONObject(String(frame, Charsets.UTF_8)) } catch (e: JSONException) { return Bad("bad json") }
            return when (o.opt("cmd")) {
                "ping" -> Ping
                "status" -> Status
                "diag" -> Diag
                "log" -> ReadLog(wholeNumber(o.opt("n"))?.coerceIn(1, LOG_MAX) ?: LOG_DEFAULT)
                "set" -> {
                    val action = GenieAction.parse(o.opt("action") as? String) ?: return Bad("bad_action")
                    val raw = o.opt("slot")
                    if (raw == null || raw == JSONObject.NULL) Change(action, null)
                    else Change(action, wholeNumber(raw) ?: return Bad("bad_slot"))
                }
                else -> Bad("unknown_cmd")
            }
        }

        /** A JSON whole number only: never a string ("1"), a fraction or a boolean. */
        fun wholeNumber(v: Any?): Int? = when (v) {
            is Int -> v
            is Long -> if (v >= Int.MIN_VALUE && v <= Int.MAX_VALUE) v.toInt() else null
            else -> null
        }
    }
}

/**
 * Decides the reply to one command frame after auth. Order (PROTOCOL.md): bound? → switch on? → the verb.
 * Every command except `ping` and `log` is appended to [log] (time, verb, action, slot, outcome or error; `diag` too,
 * so the Genie page shows that the diagnostics were read);
 * rows never carry a name, a token, a code or a node id.
 */
class GenieRouter(
    private val actions: GenieActions,
    private val isBound: () -> Boolean,
    private val switchOn: () -> Boolean,
    /** The ping fields (app, version, genie); the router adds ok + children. */
    private val ping: () -> JSONObject,
    private val log: GenieLogBook,
    private val clock: () -> Long,
    /** Called with each `set` row after it is logged (the notification's "last command"). */
    private val onSet: (JSONObject) -> Unit = {},
    /** The diagnostics ring (logic/Diag lines, built only from typed fields). Read-only. */
    private val diag: () -> List<String> = { emptyList() },
) {
    /** The reply, and whether the session ends after it ("unpaired" only). */
    data class Reply(val json: JSONObject, val endSession: Boolean = false)

    suspend fun handle(frame: ByteArray): Reply {
        // A forget in the app ends every session on the next command (SG's rule).
        if (!isBound()) return Reply(JSONObject().put("error", "unpaired"), endSession = true)
        val c = GenieCommand.parse(frame)
        if (!switchOn()) {
            record(c, outcome = Outcome.OFF.name)
            return Reply(JSONObject().put("error", "off").put("outcome", Outcome.OFF.name))
        }
        return when (c) {
            is GenieCommand.Bad -> { record(c, error = c.error); Reply(JSONObject().put("error", c.error)) }
            GenieCommand.Ping -> Reply(ping().put("ok", true).put("children", actions.status().size))
            GenieCommand.Status -> {
                val s = actions.status()
                record(c)
                Reply(JSONObject().put("ok", true).put("children", s.size).put("slots", JSONArray(s.map { slotJson(it) })))
            }
            is GenieCommand.ReadLog -> Reply(JSONObject().put("ok", true).put("rows", JSONArray(log.last(c.n))).put("total", log.total()))
            GenieCommand.Diag -> {
                // Only lines that look like logic/Diag lines pass (defence in depth: Diag.line is the only builder).
                val lines = diag().takeLast(com.fire17.parentcontrol.parent.logic.Diag.MAX_ENTRIES)
                    .filter { it.startsWith("+") && it.length <= com.fire17.parentcontrol.parent.logic.Diag.MAX_CHARS && it.all { ch -> ch.code in 32..126 } }
                record(c)
                Reply(JSONObject().put("ok", true).put("lines", JSONArray(lines)).put("count", lines.size))
            }
            is GenieCommand.Change -> Reply(change(c))
        }
    }

    private suspend fun change(c: GenieCommand.Change): JSONObject {
        val before = actions.status()
        val slot = c.slot
        val refused = when {
            before.isEmpty() -> "no_children"
            slot != null && slot !in 1..before.size -> "bad_slot"
            else -> null
        }
        if (refused != null) { record(c, error = refused); return JSONObject().put("error", refused) }
        val targets = if (slot != null) listOf(before[slot - 1]) else before
        // END_LOCK always reaches [GenieActions.apply]: a lock still waiting to be delivered (lock_on false) must be
        // cancelled there, else it would arrive after the Genie ended it. "Nothing to end" is the adapter's answer.
        val results = targets.map { s ->
            val a = try { actions.apply(c.action, s.slot) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Applied(Outcome.FAILED) }
            Triple(s.slot, a.outcome, a.note)
        }
        val worst = results.maxOf { it.second }
        val after = actions.status().associateBy { it.slot }
        val row = record(c, outcome = worst.name)
        onSet(row)
        val slots = JSONArray(results.map { (n, o, note) ->
            val st = after[n] ?: before.first { it.slot == n }
            slotJson(st).put("outcome", o.name).also { if (note != null) it.put("note", note) }
        })
        return JSONObject().put("ok", true).put("action", c.action.name).put("outcome", worst.name).put("slots", slots)
    }

    private fun slotJson(s: SlotState): JSONObject = JSONObject().put("slot", s.slot)
        .put("mode", s.mode ?: JSONObject.NULL).put("lock_on", s.lockOn).put("waiting", s.waiting)

    /**
     * Appends one row for `set`, `status` and refused frames. `ping` and `log` are never recorded: they reveal
     * nothing and would only grow the log. Unknown verbs are recorded as "invalid": a string from the link is
     * never written to the log.
     */
    private fun record(c: GenieCommand, outcome: String? = null, error: String? = null): JSONObject {
        val row = JSONObject().put("t", clock()).put("by", "genie")
        when (c) {
            GenieCommand.Ping, is GenieCommand.ReadLog -> return row
            GenieCommand.Status -> row.put("cmd", "status")
            GenieCommand.Diag -> row.put("cmd", "diag")
            is GenieCommand.Change -> row.put("cmd", "set").put("action", c.action.name).put("slot", c.slot ?: JSONObject.NULL)
            is GenieCommand.Bad -> row.put("cmd", "invalid")
        }
        if (outcome != null) row.put("outcome", outcome)
        if (error != null) row.put("error", error)
        log.append(row)
        return row
    }
}

/** When the link (endpoint + foreground service) may run. */
object GenieRules {
    /**
     * Only while the Genie switch is on, the parent has not pressed Stop on the notification, and a Genie
     * is bound or a pairing code is live (shown less than 30 minutes ago).
     */
    fun shouldRun(switchOn: Boolean, paused: Boolean, bound: Boolean, pairingOpen: Boolean): Boolean =
        switchOn && !paused && (bound || pairingOpen)
}

/**
 * The pairing window, in pure rules (the lead's review, 2026-12-03; stricter than Storage Genie on purpose).
 * - Only the PARENT's action mints a code (the Genie page opening, "קוד חדש", Share, the switch turned on):
 *   [needsNewCode]. A connection attempt NEVER mints one.
 * - A code is live for [TTL_MS] from when it was minted. Unbound + no live code → refused, nothing changes.
 * - A wrong code never extends the window. The [MAX_FAILS]-th wrong code CLOSES it: the code is dropped and
 *   no new one exists until the parent opens the page again.
 * - A bound phone is decided by its token alone; the window plays no part.
 */
object GenieWindow {
    const val TTL_MS: Long = 30L * 60 * 1000
    const val MAX_FAILS = 5

    data class Pairing(val code: String?, val codeAt: Long, val fails: Int) {
        override fun toString() = "Pairing(code=${if (code == null) "none" else "<hidden>"}, codeAt=$codeAt, fails=$fails)"
        companion object { val CLOSED = Pairing(null, 0L, 0) }
    }

    enum class Verdict {
        /** Bound, right token. */ TOKEN_OK,
        /** Bound, anything else. */ REFUSE_BOUND,
        /** Unbound, live window, right code: bind; the code dies. */ PAIR,
        /** Unbound, no live code: refused, nothing changes, nothing is logged. */ REFUSE_CLOSED,
        /** Unbound, live window, wrong code (not the last allowed). */ REFUSE_WRONG,
        /** Unbound, live window, the fifth wrong code: refused and the window closes. */ REFUSE_AND_CLOSE,
    }

    data class Step(val verdict: Verdict, val next: Pairing)

    fun isOpen(p: Pairing, now: Long): Boolean = p.code != null && now >= p.codeAt && now - p.codeAt <= TTL_MS

    /** May the parent's action mint a code now? Only while unbound and no code is live. */
    fun needsNewCode(bound: Boolean, p: Pairing, now: Long): Boolean = !bound && !isOpen(p, now)

    /** What asked for a code. Only the parent's own actions; a redraw is listed so that it is refused by name. */
    enum class Trigger {
        /** The parent entered the Genie page (once per entry; a configuration change is not an entry). */
        PAGE_ENTRY,
        /** The page redrew (link change, log refresh, rotation): NEVER mints. */
        PAGE_REFRESH,
        /** The parent turned the switch on (behind the app lock). */
        SWITCH_ON,
        /** The parent tapped "שתף עם ה-Genie". */
        SHARE,
    }

    /**
     * Mint now? A redraw never does, so a window that five wrong codes closed while the page sits open stays closed
     * until the parent taps Share or enters the page again. Page entry mints only with the switch on.
     */
    fun shouldMint(trigger: Trigger, switchOn: Boolean, bound: Boolean, p: Pairing, now: Long): Boolean = when (trigger) {
        Trigger.PAGE_REFRESH -> false
        Trigger.PAGE_ENTRY -> switchOn && needsNewCode(bound, p, now)
        Trigger.SWITCH_ON, Trigger.SHARE -> needsNewCode(bound, p, now)
    }

    /**
     * One connection's first frame. [tokenMatches] / [codeMatches] are the caller's constant-time compares
     * ([codeMatches] must be false when there is no code).
     */
    fun decide(bound: Boolean, tokenMatches: Boolean, p: Pairing, codeMatches: Boolean, now: Long): Step = when {
        bound -> Step(if (tokenMatches) Verdict.TOKEN_OK else Verdict.REFUSE_BOUND, p)
        !isOpen(p, now) -> Step(Verdict.REFUSE_CLOSED, p)
        codeMatches -> Step(Verdict.PAIR, Pairing.CLOSED)
        p.fails + 1 >= MAX_FAILS -> Step(Verdict.REFUSE_AND_CLOSE, Pairing.CLOSED)
        else -> Step(Verdict.REFUSE_WRONG, p.copy(fails = p.fails + 1))
    }
}
