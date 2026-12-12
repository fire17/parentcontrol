package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** The `pcontrol/1` commands (DESIGN §Protocol). All are parent → kid. */
public enum class Cmd(public val wire: String) {
    PAIR("pair"),
    STATE("state"),
    APPS("apps"),
    ICON("icon"),
    SET_POLICY("set_policy"),
    SET_PIN("set_pin"),
    ADD_PARENT("add_parent");

    public companion object {
        public fun fromWire(s: String): Cmd? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * A parent → kid request. Wire form: `{"cmd": "<wire>", ...body}`. Decoding is strict: unknown
 * cmd, missing/extra/oversized fields → [WireFormatException].
 */
public sealed class Request {
    public abstract val cmd: Cmd

    /** First contact: presents the single-use pairing [code] and the parent's display [name]. */
    public data class Pair(val code: String, val name: String) : Request() {
        override val cmd: Cmd get() = Cmd.PAIR
        init {
            if (code.isEmpty() || code.length > Limits.MAX_CODE_LEN) throw WireFormatException("pair: code length")
            if (!Text.isCleanName(name, Limits.MAX_NAME_LEN)) throw WireFormatException("pair: name invalid")
        }
    }

    public object State : Request() {
        override val cmd: Cmd get() = Cmd.STATE
        override fun toString(): String = "State"
    }

    public object Apps : Request() {
        override val cmd: Cmd get() = Cmd.APPS
        override fun toString(): String = "Apps"
    }

    public data class Icon(val pkg: String) : Request() {
        override val cmd: Cmd get() = Cmd.ICON
        init { if (!Packages.isValid(pkg)) throw WireFormatException("icon: pkg invalid") }
    }

    /** [policy].rev must be last seen + 1; its setBy/ts are ignored (the kid stamps them). */
    public data class SetPolicy(val policy: Policy) : Request() {
        override val cmd: Cmd get() = Cmd.SET_POLICY
    }

    /** [pinHash] is a [PinHash.hash] string, computed on the parent phone. */
    public data class SetPin(val pinHash: String) : Request() {
        override val cmd: Cmd get() = Cmd.SET_PIN
        init { if (!PinHash.isWellFormed(pinHash)) throw WireFormatException("set_pin: pinHash malformed") }
    }

    public object AddParent : Request() {
        override val cmd: Cmd get() = Cmd.ADD_PARENT
        override fun toString(): String = "AddParent"
    }

    public fun toJson(): JSONObject {
        val o = JSONObject().put("cmd", cmd.wire)
        when (this) {
            is Pair -> o.put("code", code).put("name", name)
            is Icon -> o.put("pkg", pkg)
            is SetPolicy -> o.put("policy", policy.toJson())
            is SetPin -> o.put("pinHash", pinHash)
            State, Apps, AddParent -> Unit
        }
        return o
    }

    public companion object {
        /** Strict decode of one request object. */
        public fun fromJson(o: JSONObject): Request {
            val r = StrictObj(o, "request")
            val cmd = Cmd.fromWire(r.string("cmd", 32)) ?: r.fail("unknown cmd")
            return when (cmd) {
                Cmd.PAIR -> {
                    r.onlyKeys(setOf("cmd", "code", "name"))
                    Pair(r.string("code", Limits.MAX_CODE_LEN), r.string("name", Limits.MAX_NAME_LEN))
                }
                Cmd.STATE -> { r.onlyKeys(setOf("cmd")); State }
                Cmd.APPS -> { r.onlyKeys(setOf("cmd")); Apps }
                Cmd.ICON -> { r.onlyKeys(setOf("cmd", "pkg")); Icon(r.string("pkg", Limits.MAX_PKG_LEN)) }
                Cmd.SET_POLICY -> { r.onlyKeys(setOf("cmd", "policy")); SetPolicy(Policy.fromJson(r.obj("policy"))) }
                Cmd.SET_PIN -> { r.onlyKeys(setOf("cmd", "pinHash")); SetPin(r.string("pinHash", Limits.MAX_PIN_HASH_LEN)) }
                Cmd.ADD_PARENT -> { r.onlyKeys(setOf("cmd")); AddParent }
            }
        }
    }
}

/** Error codes in `{"ok": false, "error": "<wire>"}`. */
public enum class ErrorCode(public val wire: String) {
    /** Unpinned caller, or wrong/used pairing code. The kid closes the connection after it. */
    AUTH("auth"),

    /** Well-formed JSON from a pinned parent that breaks the request contract. */
    BAD_REQUEST("bad_request"),

    /** `icon` for a package the kid does not have (or whose icon is unavailable). */
    NOT_FOUND("not_found"),

    /** The kid failed internally (e.g. storage write failed). */
    INTERNAL("internal");

    public companion object {
        public fun fromWire(s: String): ErrorCode? = entries.firstOrNull { it.wire == s }
    }
}

/** One launchable app in an `apps` reply. */
public data class AppInfo(val pkg: String, val label: String) {
    init {
        if (!Packages.isValid(pkg)) throw WireFormatException("app pkg invalid")
        if (label.length > Limits.MAX_LABEL_LEN || label.any { it.isISOControl() }) throw WireFormatException("app label invalid")
    }
}

/**
 * Guard permissions granted on the kid phone (the setup checklist, DESIGN §Kid app). Booleans only:
 * the parent sees whether each is granted, nothing else.
 */
public data class Health(
    val defaultHome: Boolean,
    val usageAccess: Boolean,
    val overlay: Boolean,
    val notifications: Boolean,
    val batteryExempt: Boolean,
    /** The kid holds the call-redirection role (ROLE_CALL_REDIRECTION): what enforces LIMITED's parents-only calls. */
    val callRedirection: Boolean,
) {
    public fun toJson(): JSONObject = JSONObject()
        .put("defaultHome", defaultHome)
        .put("usageAccess", usageAccess)
        .put("overlay", overlay)
        .put("notifications", notifications)
        .put("batteryExempt", batteryExempt)
        .put("callRedirection", callRedirection)

    public companion object {
        public val FIELDS: Set<String> =
            setOf("defaultHome", "usageAccess", "overlay", "notifications", "batteryExempt", "callRedirection")
        public val NONE: Health = Health(false, false, false, false, false, false)

        public fun fromJson(o: JSONObject): Health {
            val r = StrictObj(o, "health")
            r.onlyKeys(FIELDS)
            return Health(
                r.bool("defaultHome"), r.bool("usageAccess"), r.bool("overlay"),
                r.bool("notifications"), r.bool("batteryExempt"), r.bool("callRedirection"),
            )
        }
    }
}

/**
 * A kid → parent reply. Every reply has `ok`. The full set of field paths any reply can carry is
 * [Privacy.REPLY_FIELD_PATHS]; [toJson] enforces it at runtime and a unit test pins it.
 */
public sealed class Reply {
    /** `pair` succeeded: the kid's display name. */
    public data class Paired(val deviceName: String) : Reply() {
        init { if (!Text.isCleanName(deviceName, Limits.MAX_NAME_LEN)) throw WireFormatException("deviceName invalid") }
    }

    /**
     * `state`. [tier] is 0 (launcher), 1 (guard) or 2 (device owner). [addr] is OPTIONAL: the kid's
     * current relay URL / direct addresses so the parent can refresh how it dials; omitted on the
     * wire when null or empty.
     */
    public data class State(
        val policy: Policy,
        val tier: Int,
        val health: Health,
        val appVersion: String,
        val addr: KidAddr? = null,
    ) : Reply() {
        init {
            if (tier !in 0..2) throw WireFormatException("tier must be 0..2")
            if (appVersion.isEmpty() || appVersion.length > Limits.MAX_APP_VERSION_LEN || appVersion.any { it.isISOControl() })
                throw WireFormatException("appVersion invalid")
        }
    }

    /** `apps`: launchable apps only. */
    public data class Apps(val apps: List<AppInfo>) : Reply() {
        init { if (apps.size > Limits.MAX_APPS) throw WireFormatException("apps larger than ${Limits.MAX_APPS}") }
    }

    /** `icon`: a PNG of at most [Icons.MAX_PX] × [Icons.MAX_PX], ≤ [Limits.MAX_ICON_PNG_BYTES] bytes. */
    public class Icon(public val png: ByteArray) : Reply() {
        init { Icons.requireValidPng(png) }
        override fun equals(other: Any?): Boolean = other is Icon && other.png.contentEquals(png)
        override fun hashCode(): Int = png.contentHashCode()
        override fun toString(): String = "Icon(${png.size} bytes)"
    }

    /** `set_policy`: the policy in force after the request (applied or not — compare rev). */
    public data class PolicyResult(val policy: Policy) : Reply()

    /** `set_pin`: plain `{"ok": true}`. */
    public object Ok : Reply() {
        override fun toString(): String = "Ok"
    }

    /** `add_parent`: a new single-use pairing [code] for a second parent. */
    public data class NewCode(val code: String) : Reply() {
        init { if (!PairingCode.isWellFormed(code)) throw WireFormatException("code malformed") }
    }

    /** Any failure: `{"ok": false, "error": "<code>"}`. */
    public data class Error(val error: ErrorCode) : Reply()

    /**
     * v2 `rules_state` (RULES-V2 §6.2): `{ok, v: 2, rules, requests, timeOk}`. [requests] = only the
     * child's WAITING requests (≤ [RulesLimits.MAX_WAITING_REQUESTS]); [timeOk] = the kid's time can
     * be trusted right now (§7). [v] is the protocol version the kid speaks.
     */
    public data class RulesState(val rules: Rules, val requests: List<ChildRequest>, val timeOk: Boolean, val v: Int = RULES_V) : Reply() {
        init {
            if (requests.size > RulesLimits.MAX_WAITING_REQUESTS) throw WireFormatException("more than ${RulesLimits.MAX_WAITING_REQUESTS} requests")
            if (v < RULES_V) throw WireFormatException("v must be >= $RULES_V")
        }
    }

    /** v2 `set_rules`: [rules] in force afterwards either way; [applied] false = baseRev mismatch or write failed. */
    public data class RulesResult(val applied: Boolean, val rules: Rules) : Reply()

    /** v2 `act`: [st] what happened (§6.2), [rules] in force afterwards. */
    public data class ActResult(val st: ActStatus, val rules: Rules) : Reply()

    /** `opts_state` / `set_opts` (KidOpts.kt): the three kid-phone switches in force (after the change). */
    public data class OptsResult(val opts: KidOpts) : Reply()

    /**
     * `prefs_state` / `set_prefs` (KidPrefs.kt): the prefs in force (after the change). [applied] is
     * present only on `set_prefs`: false = a value was refused (nothing of it stored).
     */
    public data class PrefsResult(val prefs: KidPrefs, val applied: Boolean? = null) : Reply()

    public val ok: Boolean get() = this !is Error

    /** Encodes the reply and asserts every field path is in [Privacy.REPLY_FIELD_PATHS]. */
    public fun toJson(): JSONObject {
        val o = JSONObject().put("ok", ok)
        when (this) {
            is Paired -> o.put("deviceName", deviceName)
            is State -> {
                o.put("policy", policy.toJson()).put("tier", tier).put("health", health.toJson()).put("appVersion", appVersion)
                addr?.takeUnless { it.isEmpty }?.let { o.put("addr", it.toJson()) }
            }
            is Apps -> o.put("apps", JSONArray().also { a -> apps.forEach { a.put(JSONObject().put("pkg", it.pkg).put("label", it.label)) } })
            is Icon -> o.put("png", Base64.getEncoder().encodeToString(png))
            is PolicyResult -> o.put("policy", policy.toJson())
            Ok -> Unit
            is NewCode -> o.put("code", code)
            is Error -> o.put("error", error.wire)
            is RulesState -> o.put("v", v).put("rules", rules.toJson())
                .put("requests", JSONArray().also { a -> requests.forEach { a.put(it.toJson()) } }).put("timeOk", timeOk)
            is RulesResult -> o.put("applied", applied).put("rules", rules.toJson())
            is ActResult -> o.put("st", st.name).put("rules", rules.toJson())
            is OptsResult -> o.put("opts", opts.toJson())
            is PrefsResult -> { o.put("prefs", prefs.toJson()); applied?.let { o.put("applied", it) } }
        }
        Privacy.requireAllowed(o)
        return o
    }

    public companion object {
        /** The rules protocol version this core speaks (`v` in `rules_state`). */
        public const val RULES_V: Int = 2

        /**
         * Strict decode of the reply to a v2 request [cmd]. `{"ok": false, "error": ...}` decodes to
         * [Error] (a v1-only kid answers `bad_request` to the probe). Rules are decoded strictly;
         * the parent must treat `rules.once[].until` as authoritative.
         */
        public fun fromJson(cmd: RulesCmd, o: JSONObject): Reply {
            val r = StrictObj(o, "reply")
            if (!r.bool("ok")) {
                r.onlyKeys(setOf("ok", "error"))
                return Error(ErrorCode.fromWire(r.string("error", 32)) ?: r.fail("unknown error code"))
            }
            return when (cmd) {
                RulesCmd.RULES_STATE -> {
                    r.onlyKeys(setOf("ok", "v", "rules", "requests", "timeOk"))
                    val v = r.long("v")
                    if (v < RULES_V || v > 1000) r.fail("v out of range")
                    val a = r.array("requests", RulesLimits.MAX_WAITING_REQUESTS)
                    val reqs = (0 until a.length()).map { ChildRequest.fromJson((a.opt(it) as? JSONObject) ?: r.fail("requests entries must be objects")) }
                    RulesState(Rules.fromJson(r.obj("rules")), reqs, r.bool("timeOk"), v.toInt())
                }
                RulesCmd.SET_RULES -> { r.onlyKeys(setOf("ok", "applied", "rules")); RulesResult(r.bool("applied"), Rules.fromJson(r.obj("rules"))) }
                RulesCmd.ACT -> {
                    r.onlyKeys(setOf("ok", "st", "rules"))
                    ActResult(ActStatus.fromWire(r.string("st", 16)) ?: r.fail("unknown st"), Rules.fromJson(r.obj("rules")))
                }
            }
        }

        /**
         * Strict decode of the reply to a request of type [cmd] (the parent knows what it sent).
         * `{"ok": false, "error": ...}` decodes to [Error] for every cmd.
         */
        public fun fromJson(cmd: Cmd, o: JSONObject): Reply {
            val r = StrictObj(o, "reply")
            if (!r.bool("ok")) {
                r.onlyKeys(setOf("ok", "error"))
                return Error(ErrorCode.fromWire(r.string("error", 32)) ?: r.fail("unknown error code"))
            }
            return when (cmd) {
                Cmd.PAIR -> { r.onlyKeys(setOf("ok", "deviceName")); Paired(r.string("deviceName", Limits.MAX_NAME_LEN)) }
                Cmd.STATE -> {
                    r.onlyKeys(setOf("ok", "policy", "tier", "health", "appVersion"), optional = setOf("addr"))
                    val tier = r.long("tier")
                    if (tier !in 0L..2L) r.fail("tier must be 0..2")
                    val addr = if (r.has("addr")) KidAddr.fromJson(r.obj("addr")).takeUnless { it.isEmpty } else null
                    State(Policy.fromJson(r.obj("policy")), tier.toInt(), Health.fromJson(r.obj("health")), r.string("appVersion", Limits.MAX_APP_VERSION_LEN), addr)
                }
                Cmd.APPS -> {
                    r.onlyKeys(setOf("ok", "apps"))
                    val a = r.array("apps", Limits.MAX_APPS)
                    Apps((0 until a.length()).map {
                        val e = StrictObj((a.opt(it) as? JSONObject) ?: r.fail("apps entries must be objects"), "app")
                        e.onlyKeys(setOf("pkg", "label"))
                        AppInfo(e.string("pkg", Limits.MAX_PKG_LEN), e.string("label", Limits.MAX_LABEL_LEN, allowEmpty = true))
                    })
                }
                Cmd.ICON -> {
                    r.onlyKeys(setOf("ok", "png"))
                    val b64 = r.string("png", (Limits.MAX_ICON_PNG_BYTES + 2) / 3 * 4)
                    val bytes = try { Base64.getDecoder().decode(b64) } catch (e: IllegalArgumentException) { r.fail("png is not base64") }
                    Icon(bytes)
                }
                Cmd.SET_POLICY -> { r.onlyKeys(setOf("ok", "policy")); PolicyResult(Policy.fromJson(r.obj("policy"))) }
                Cmd.SET_PIN -> { r.onlyKeys(setOf("ok")); Ok }
                Cmd.ADD_PARENT -> { r.onlyKeys(setOf("ok", "code")); NewCode(r.string("code", Limits.MAX_CODE_LEN)) }
            }
        }
    }
}

/** PNG checks for `icon` replies (signature + IHDR dimensions; no image decoding). */
public object Icons {
    /** DESIGN: icons are ≤ 96 px. */
    public const val MAX_PX: Int = 96
    private val SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Throws [WireFormatException] unless [png] is a PNG ≤ [MAX_PX] square-bounded and ≤ the byte cap. */
    public fun requireValidPng(png: ByteArray) {
        if (png.size > Limits.MAX_ICON_PNG_BYTES) throw WireFormatException("png larger than ${Limits.MAX_ICON_PNG_BYTES} bytes")
        if (png.size < 24 || !png.copyOfRange(0, 8).contentEquals(SIG)) throw WireFormatException("not a PNG")
        if (String(png, 12, 4, Charsets.US_ASCII) != "IHDR") throw WireFormatException("PNG without IHDR")
        val w = java.nio.ByteBuffer.wrap(png, 16, 4).int
        val h = java.nio.ByteBuffer.wrap(png, 20, 4).int
        if (w !in 1..MAX_PX || h !in 1..MAX_PX) throw WireFormatException("PNG ${w}x$h exceeds ${MAX_PX}px")
    }
}

/**
 * The privacy contract (DESIGN §Privacy contract): the union of all kid → parent reply field paths.
 * Nothing else may ever leave the kid phone over `pcontrol/1`. Paths: `a.b` for nested objects,
 * `a[].b` for objects inside arrays. A unit test asserts the encoders produce exactly this set.
 */
public object Privacy {
    public val REPLY_FIELD_PATHS: Set<String> = setOf(
        "ok", "error",
        // pair
        "deviceName",
        // state / set_policy
        "policy", "policy.rev", "policy.mode", "policy.allowlist", "policy.contacts",
        "policy.contacts[].name", "policy.contacts[].number", "policy.setBy", "policy.ts",
        "tier", "health", "health.defaultHome", "health.usageAccess", "health.overlay",
        "health.notifications", "health.batteryExempt", "health.callRedirection", "appVersion",
        "addr", "addr.relay", "addr.direct",
        // apps
        "apps", "apps[].pkg", "apps[].label",
        // icon
        "png",
        // add_parent
        "code",
        // ---- rules v2 (RULES-V2 §6.5, exact) ----
        "v", "timeOk", "applied", "st",
        "rules", "rules.rev", "rules.baseRev", "rules.setBy", "rules.ts", "rules.tz", "rules.enforce",
        "rules.msg", "rules.contacts", "rules.contacts[].name", "rules.contacts[].number",
        "rules.base", "rules.base.others", "rules.base.calls", "rules.base.apps", "rules.base.apps[].pkg",
        "rules.base.apps[].access", "rules.base.apps[].show", "rules.base.apps[].tap", "rules.base.apps[].msg",
        "rules.base.apps[].minutes", "rules.base.apps[].resetAt",
        "rules.weekly", "rules.weekly[].id", "rules.weekly[].name", "rules.weekly[].days", "rules.weekly[].from",
        "rules.weekly[].to", "rules.weekly[].others", "rules.weekly[].calls", "rules.weekly[].apps",
        "rules.weekly[].apps[].pkg", "rules.weekly[].apps[].access",
        "rules.once", "rules.once[].id", "rules.once[].name", "rules.once[].from", "rules.once[].until",
        "rules.once[].createdAt", "rules.once[].setBy", "rules.once[].others", "rules.once[].calls",
        "rules.once[].apps", "rules.once[].apps[].pkg", "rules.once[].apps[].access",
        "rules.resets", "rules.resets[].pkg", "rules.resets[].at",
        "rules.look", "rules.look.style", "rules.look.childMayChoose", "rules.look.childMayAsk",
        "requests", "requests[].id", "requests[].kind", "requests[].pkg", "requests[].style",
        "requests[].wantMin", "requests[].note", "requests[].at",
        // ---- kid-phone switches (opts_state / set_opts): what the PARENTS chose, nothing the child did ----
        "opts", "opts.blockSwitcher", "opts.blockReasons", "opts.timerWarnings",
        // ---- kid-phone prefs (prefs_state / set_prefs, KidPrefs.kt): parent-chosen; `applied` reused ----
        "prefs", "prefs.switcher",
    )

    /** Every field path in [o] (see [REPLY_FIELD_PATHS] for the notation). */
    public fun fieldPaths(o: JSONObject): Set<String> = buildSet { collect(o, "", this) }

    /** Throws [IllegalStateException] if [reply] carries any path outside [REPLY_FIELD_PATHS]. */
    public fun requireAllowed(reply: JSONObject) {
        val extra = fieldPaths(reply) - REPLY_FIELD_PATHS
        check(extra.isEmpty()) { "privacy contract violated: reply carries $extra" }
    }

    private fun collect(v: Any?, prefix: String, out: MutableSet<String>) {
        when (v) {
            is JSONObject -> v.keys().forEach { k ->
                val p = if (prefix.isEmpty()) k else "$prefix.$k"
                out.add(p)
                collect(v.opt(k), p, out)
            }
            is JSONArray -> for (i in 0 until v.length()) collect(v.opt(i), "$prefix[]", out)
        }
    }
}
