package com.fire17.parentcontrol.core

import org.json.JSONObject

/*
 * Settings of the child's phone that a parent chooses from the parent app, on a command pair that is
 * decoded FORWARD-TOLERANTLY, so the next setting needs no new command (owner, 2026-12-02: "our own
 * task app switcher… regular mode or our task switcher… or simply blocked"; "advance it", 12-03):
 *
 *   `prefs_state` `{cmd, now}`          → `{ok, prefs: {switcher}}`
 *   `set_prefs`   `{cmd, now, prefs}`   → `{ok, prefs: {switcher}, applied}`
 *
 * Why not a fourth key in `opts_*`: kid 0.8.1 and parent 0.7.0 decode opts STRICTLY, so a new key there
 * breaks them. `opts_*` stays byte-for-byte as it is; its `blockSwitcher` is a VIEW of the same stored
 * value (blocked ⇔ true), so an old parent keeps working exactly as before.
 *
 * Tolerance, exactly: unknown keys (top level and inside `prefs`) are ignored on both sides. A known
 * setting with a value this side does not know is REFUSED: nothing is stored, `applied: false`, and
 * the reply echoes what the kid actually holds. A known setting of the wrong JSON type is a broken
 * request (`bad_request`). A kid that does not know these commands answers `bad_request`: the probe.
 * Same auth as every other command (pinned parents only). Idempotent, last writer wins, no rev.
 * Everything here is what the PARENTS chose; nothing says anything about what the child did.
 */

/** The prefs commands. Parent → kid, with the parent's wall clock `now`. */
public enum class PrefsCmd(public val wire: String) {
    PREFS_STATE("prefs_state"),
    SET_PREFS("set_prefs");

    public companion object {
        public fun fromWire(s: String): PrefsCmd? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * What the child's phone shows when the child opens the phone's app-switcher screen while anything is
 * restricted (when everything is open, every choice behaves as [REGULAR]).
 */
public enum class SwitcherMode(public val wire: String) {
    /** The phone's own switcher screen (the default, as before). */
    REGULAR("regular"),

    /** Our own switcher: only apps allowed now, most recently used first. */
    OURS("ours"),

    /** The switcher screen is covered, like a locked app (the old `blockSwitcher` = true). */
    BLOCKED("blocked");

    public companion object {
        public val DEFAULT: SwitcherMode = REGULAR
        public fun fromWire(s: String): SwitcherMode? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * The prefs in force on the kid phone. Defaults = the kid's own defaults. [switcher] null = a newer kid
 * reported a value this side does not know (lead review): decoded, never a broken reply; the parent
 * shows it as not known and offers no choice. A kid always encodes a value it knows.
 */
public data class KidPrefs(val switcher: SwitcherMode? = SwitcherMode.DEFAULT) {
    public fun toJson(): JSONObject = JSONObject().put(KEY_SWITCHER, (switcher ?: throw IllegalStateException("unknown switcher is never sent")).wire)

    public companion object {
        public const val KEY_SWITCHER: String = "switcher"

        /** Tolerant: unknown keys are ignored; an unknown `switcher` value (a string) decodes as null. A wrong type fails. */
        public fun fromJson(o: JSONObject): KidPrefs {
            val r = StrictObj(o, "prefs")
            return KidPrefs(SwitcherMode.fromWire(r.string(KEY_SWITCHER, 32)))
        }
    }
}

/**
 * A `set_prefs` change. [switcher] null = leave it. [refused] = names of known settings whose value
 * this kid does not know (nothing of those is stored). Unknown setting NAMES are ignored, not refused.
 */
public data class KidPrefsPatch(
    val switcher: SwitcherMode? = null,
    val refused: Set<String> = emptySet(),
) {
    /** Something to store. */
    public val writes: Boolean get() = switcher != null

    public fun applyTo(p: KidPrefs): KidPrefs = KidPrefs(switcher ?: p.switcher)

    /** Only settings with a known value go on the wire (a parent never sends what it refused itself). */
    public fun toJson(): JSONObject = JSONObject().also { o -> switcher?.let { o.put(KidPrefs.KEY_SWITCHER, it.wire) } }

    public companion object {
        /** Tolerant decode of `set_prefs.prefs`. A known key of the wrong type throws (→ `bad_request`). */
        public fun fromJson(o: JSONObject): KidPrefsPatch {
            val r = StrictObj(o, "set_prefs.prefs")
            val keys = r.keys()
            var switcher: SwitcherMode? = null
            val refused = mutableSetOf<String>()
            if (KidPrefs.KEY_SWITCHER in keys) {
                val s = r.string(KidPrefs.KEY_SWITCHER, 32)
                switcher = SwitcherMode.fromWire(s)
                if (switcher == null) refused += KidPrefs.KEY_SWITCHER
            }
            return KidPrefsPatch(switcher, refused)
        }
    }
}

/** A prefs request. Tolerant decode: unknown top-level keys are ignored; `cmd` and `now` are required. */
public sealed class PrefsRequest {
    public abstract val cmd: PrefsCmd
    public abstract val now: Long

    /** `{cmd, now}`: read the prefs. Also the version probe. */
    public data class PrefsState(override val now: Long) : PrefsRequest() {
        override val cmd: PrefsCmd get() = PrefsCmd.PREFS_STATE
        init { checkNow(now) }
    }

    /** `{cmd, now, prefs}`: set the prefs named in [prefs]; the others stay. */
    public data class SetPrefs(override val now: Long, val prefs: KidPrefsPatch) : PrefsRequest() {
        override val cmd: PrefsCmd get() = PrefsCmd.SET_PREFS
        init { checkNow(now) }
    }

    public fun toJson(): JSONObject {
        val o = JSONObject().put("cmd", cmd.wire).put("now", now)
        if (this is SetPrefs) o.put("prefs", prefs.toJson())
        return o
    }

    public companion object {
        private fun checkNow(now: Long) {
            if (now < 0) throw WireFormatException("now must be >= 0")
        }

        public fun fromJson(o: JSONObject): PrefsRequest {
            val r = StrictObj(o, "request")
            val cmd = PrefsCmd.fromWire(r.string("cmd", 32)) ?: r.fail("unknown cmd")
            return when (cmd) {
                PrefsCmd.PREFS_STATE -> PrefsState(r.long("now"))
                PrefsCmd.SET_PREFS -> SetPrefs(r.long("now"), KidPrefsPatch.fromJson(r.obj("prefs")))
            }
        }
    }
}

/**
 * Decode of the reply to a prefs command ([Reply.PrefsResult]); unknown keys are ignored.
 * `{"ok": false, "error": ...}` → [Reply.Error]: an older kid answers `bad_request` (the probe).
 */
public object PrefsReplies {
    public fun fromJson(cmd: PrefsCmd, o: JSONObject): Reply {
        val r = StrictObj(o, "reply")
        if (!r.bool("ok")) return Reply.Error(ErrorCode.fromWire(r.string("error", 32)) ?: r.fail("unknown error code"))
        val prefs = KidPrefs.fromJson(r.obj("prefs"))
        return when (cmd) {
            PrefsCmd.PREFS_STATE -> Reply.PrefsResult(prefs)
            PrefsCmd.SET_PREFS -> Reply.PrefsResult(prefs, r.bool("applied"))
        }
    }
}

/**
 * The kid's side of the prefs commands. It reads and writes the SAME stored value the kid's own
 * (PIN-gated) choice uses. No PIN here: the pinned parent is the authority, as for `set_opts`. A kid
 * that passes no [PrefsDevice] to [KidSession] answers `bad_request`, exactly like an older kid.
 */
public interface PrefsDevice {
    /** The prefs in force now. */
    public fun prefs(): KidPrefs

    /** Stores [patch] durably (it takes effect at once) and returns the prefs in force afterwards. Throws if not stored. */
    public fun setPrefs(patch: KidPrefsPatch): KidPrefs
}
