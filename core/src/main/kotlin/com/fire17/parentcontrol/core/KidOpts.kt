package com.fire17.parentcontrol.core

import org.json.JSONObject

/*
 * Three switches on the child's phone that a parent can also read and change from the parent app
 * (owner, 2026-12-02: "it needs to be a separate toggle because it is extra restrictive. So it needs
 * to be separate in the parents app."). Two commands next to the v2 ones, kept apart from them:
 *
 *   `opts_state` `{cmd, now}`        → `{ok, opts: {blockSwitcher, blockReasons, timerWarnings}}`
 *   `set_opts`   `{cmd, now, opts}`  → the same reply, all three as in force afterwards.
 *
 * NOT a field of [Rules]: kid 0.7.0 and parent 0.5.0 decode rules strictly, so a new rules key would
 * break them. Same auth as every other command (pinned parents only). Idempotent, last writer wins,
 * no rev. A kid that does not know these commands answers `bad_request`: that is the version probe.
 * The values are what the PARENTS chose; nothing here says anything about what the child did.
 */

/** The opts commands. Parent → kid, with the parent's wall clock `now` (a time anchor, like v2). */
public enum class OptsCmd(public val wire: String) {
    OPTS_STATE("opts_state"),
    SET_OPTS("set_opts");

    public companion object {
        public fun fromWire(s: String): OptsCmd? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * The three switches as in force on the kid phone. Defaults = the kid's own defaults: the app
 * switcher is NOT blocked; the block screen says why; timer heads-ups are on.
 */
public data class KidOpts(
    /** Block the phone's own app-switcher screen too (extra restrictive). Default off. */
    val blockSwitcher: Boolean = false,
    /** The block screen says why and until when. Default on. */
    val blockReasons: Boolean = true,
    /** A quiet heads-up 5 and 1 minute before an app's timer ends. Default on. */
    val timerWarnings: Boolean = true,
) {
    public fun toJson(): JSONObject = JSONObject()
        .put("blockSwitcher", blockSwitcher).put("blockReasons", blockReasons).put("timerWarnings", timerWarnings)

    public companion object {
        public val FIELDS: Set<String> = setOf("blockSwitcher", "blockReasons", "timerWarnings")

        /** Strict: exactly the three booleans. */
        public fun fromJson(o: JSONObject): KidOpts {
            val r = StrictObj(o, "opts")
            r.onlyKeys(FIELDS)
            return KidOpts(r.bool("blockSwitcher"), r.bool("blockReasons"), r.bool("timerWarnings"))
        }
    }
}

/** A `set_opts` change: any NON-EMPTY subset of the three (null = leave that one as it is). */
public data class KidOptsPatch(
    val blockSwitcher: Boolean? = null,
    val blockReasons: Boolean? = null,
    val timerWarnings: Boolean? = null,
) {
    init {
        if (blockSwitcher == null && blockReasons == null && timerWarnings == null) throw WireFormatException("set_opts: opts is empty")
    }

    /** [o] with this change applied; the switches not named stay as they are. */
    public fun applyTo(o: KidOpts): KidOpts =
        KidOpts(blockSwitcher ?: o.blockSwitcher, blockReasons ?: o.blockReasons, timerWarnings ?: o.timerWarnings)

    public fun toJson(): JSONObject {
        val o = JSONObject()
        blockSwitcher?.let { o.put("blockSwitcher", it) }
        blockReasons?.let { o.put("blockReasons", it) }
        timerWarnings?.let { o.put("timerWarnings", it) }
        return o
    }

    public companion object {
        /** Strict: only the three names, each a boolean (null is a wrong type), at least one. */
        public fun fromJson(o: JSONObject): KidOptsPatch {
            val r = StrictObj(o, "set_opts.opts")
            r.onlyKeys(emptySet(), KidOpts.FIELDS)
            val keys = r.keys()
            if (keys.isEmpty()) r.fail("empty")
            fun b(k: String): Boolean? = if (k in keys) r.bool(k) else null
            return KidOptsPatch(b("blockSwitcher"), b("blockReasons"), b("timerWarnings"))
        }
    }
}

/** An opts request. Strict decode, like [Request] and [RulesRequest]. */
public sealed class OptsRequest {
    public abstract val cmd: OptsCmd
    public abstract val now: Long

    /** `{cmd, now}`: read the three switches. Also the version probe. */
    public data class OptsState(override val now: Long) : OptsRequest() {
        override val cmd: OptsCmd get() = OptsCmd.OPTS_STATE
        init { checkNow(now) }
    }

    /** `{cmd, now, opts}`: set the switches named in [opts]; the others stay. */
    public data class SetOpts(override val now: Long, val opts: KidOptsPatch) : OptsRequest() {
        override val cmd: OptsCmd get() = OptsCmd.SET_OPTS
        init { checkNow(now) }
    }

    public fun toJson(): JSONObject {
        val o = JSONObject().put("cmd", cmd.wire).put("now", now)
        if (this is SetOpts) o.put("opts", opts.toJson())
        return o
    }

    public companion object {
        private fun checkNow(now: Long) {
            if (now < 0) throw WireFormatException("now must be >= 0")
        }

        public fun fromJson(o: JSONObject): OptsRequest {
            val r = StrictObj(o, "request")
            val cmd = OptsCmd.fromWire(r.string("cmd", 32)) ?: r.fail("unknown cmd")
            return when (cmd) {
                OptsCmd.OPTS_STATE -> { r.onlyKeys(setOf("cmd", "now")); OptsState(r.long("now")) }
                OptsCmd.SET_OPTS -> { r.onlyKeys(setOf("cmd", "now", "opts")); SetOpts(r.long("now"), KidOptsPatch.fromJson(r.obj("opts"))) }
            }
        }
    }
}

/**
 * Strict decode of the reply to an opts command ([Reply.OptsResult]). `{"ok": false, "error": ...}` →
 * [Reply.Error]: an older kid answers `bad_request` (the version probe).
 */
public object OptsReplies {
    public fun fromJson(o: JSONObject): Reply {
        val r = StrictObj(o, "reply")
        if (!r.bool("ok")) {
            r.onlyKeys(setOf("ok", "error"))
            return Reply.Error(ErrorCode.fromWire(r.string("error", 32)) ?: r.fail("unknown error code"))
        }
        r.onlyKeys(setOf("ok", "opts"))
        return Reply.OptsResult(KidOpts.fromJson(r.obj("opts")))
    }
}

/**
 * The kid's side of the opts commands. The kid reads and writes the SAME stored values its own
 * (PIN-gated) switches use, so the kid's stored value stays the one source of truth. The pinned
 * parent is the authority here, as for `set_policy`: no PIN. A kid that passes no [OptsDevice] to
 * [KidSession] answers `bad_request`, exactly like a kid that predates these commands.
 */
public interface OptsDevice {
    /** The three switches in force now. */
    public fun opts(): KidOpts

    /** Stores [patch] durably (it takes effect at once) and returns all three in force afterwards. Throws if not stored. */
    public fun setOpts(patch: KidOptsPatch): KidOpts
}
