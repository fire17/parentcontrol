package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The three modes a parent chooses (DESIGN §Modes). The wire form is the exact upper-case name. */
public enum class Mode {
    /** Everything allowed; the launcher shows every launchable app. */
    FULL,

    /** Only [Policy.allowlist] packages plus the always-allowed set. */
    PARTIAL,

    /** Only calls to [Policy.contacts] (plus emergency numbers) plus the always-allowed set. */
    LIMITED;

    public companion object {
        /** Strict: the exact upper-case name, else null ("full", "Full", "" are all rejected). */
        public fun fromWire(s: String): Mode? = entries.firstOrNull { it.name == s }
    }
}

/** Thrown for any malformed, oversized or out-of-contract policy / protocol message. */
public class WireFormatException(message: String) : IllegalArgumentException(message)

/** Hard caps for every policy and protocol field. Anything bigger is rejected, never truncated. */
public object Limits {
    /** Max packages in [Policy.allowlist]. */
    public const val MAX_ALLOWLIST: Int = 500

    /** Max entries in [Policy.contacts]. */
    public const val MAX_CONTACTS: Int = 20

    /** Max length of an Android package name. */
    public const val MAX_PKG_LEN: Int = 255

    /** Max length of a human name (contact name, parent name, device name). */
    public const val MAX_NAME_LEN: Int = 64

    /** Max length of a phone number as typed (before normalization). */
    public const val MAX_NUMBER_LEN: Int = 32

    /** Max length of an iroh node id string. */
    public const val MAX_NODE_ID_LEN: Int = 128

    /** Max apps in an `apps` reply. */
    public const val MAX_APPS: Int = 1000

    /** Max length of an app label. */
    public const val MAX_LABEL_LEN: Int = 128

    /** Max length of the kid app version string. */
    public const val MAX_APP_VERSION_LEN: Int = 32

    /** Max raw PNG bytes in an `icon` reply (base64 on the wire is ~4/3 of this). */
    public const val MAX_ICON_PNG_BYTES: Int = 64 * 1024

    /** Max length of an encoded PIN hash string. */
    public const val MAX_PIN_HASH_LEN: Int = 256

    /** Max length of a presented pairing code (the real code is [PairingCode.LENGTH]). */
    public const val MAX_CODE_LEN: Int = 16

    /** Max length of an iroh relay URL ([KidAddr.relayUrl]). */
    public const val MAX_RELAY_URL_LEN: Int = 256

    /** Max direct socket addresses in a [KidAddr]. */
    public const val MAX_DIRECT_ADDRS: Int = 8

    /** Max length of one direct socket address (`[ipv6]:port` is ≤ 54). */
    public const val MAX_DIRECT_ADDR_LEN: Int = 64

    /** Max `{`/`[` nesting of any JSON we parse (the deepest legal message is 4: reply.policy.contacts[]{}). */
    public const val MAX_JSON_DEPTH: Int = 8

    /** Max length of a [PairingPayload] text (fits a QR code comfortably). */
    public const val MAX_PAIRING_TEXT_LEN: Int = 1024
}

/**
 * A number the child may call in [Mode.LIMITED] (the parents' numbers, set by the parent).
 * Valid by construction: throws [WireFormatException] otherwise.
 */
public data class Contact(val name: String, val number: String) {
    init {
        if (!Text.isCleanName(name, Limits.MAX_NAME_LEN)) throw WireFormatException("contact name invalid")
        if (number.length > Limits.MAX_NUMBER_LEN || PhoneNumbers.normalize(number) == null)
            throw WireFormatException("contact number invalid")
    }

    public fun toJson(): JSONObject = JSONObject().put("name", name).put("number", number)

    public companion object {
        public fun fromJson(o: JSONObject): Contact {
            val r = StrictObj(o, "contact")
            r.onlyKeys(setOf("name", "number"))
            return Contact(r.string("name", Limits.MAX_NAME_LEN), r.string("number", Limits.MAX_NUMBER_LEN))
        }
    }
}

/**
 * The policy object (DESIGN §Policy object). The kid owns it; the parent sends changes.
 *
 * Valid by construction — every instance satisfies all caps — so code holding a [Policy] never
 * re-validates. Construction (including `copy`) throws [WireFormatException] on:
 * negative [rev] or [ts], more than [Limits.MAX_ALLOWLIST] packages, an invalid or duplicate
 * package, more than [Limits.MAX_CONTACTS] contacts, or a [setBy] that is not a node id (empty is
 * allowed only for the unpaired default).
 *
 * @property rev monotonic revision; the kid applies a proposal only if its rev is greater.
 * @property allowlist packages allowed in [Mode.PARTIAL] (kept, but unused, in other modes).
 * @property contacts numbers callable in [Mode.LIMITED].
 * @property setBy node id of the parent whose change produced this policy (the kid stamps it).
 * @property ts epoch millis when the kid applied it (the kid stamps it).
 */
public data class Policy(
    val rev: Long,
    val mode: Mode,
    val allowlist: List<String>,
    val contacts: List<Contact>,
    val setBy: String,
    val ts: Long,
) {
    init {
        if (rev < 0) throw WireFormatException("rev must be >= 0")
        if (ts < 0) throw WireFormatException("ts must be >= 0")
        if (allowlist.size > Limits.MAX_ALLOWLIST) throw WireFormatException("allowlist larger than ${Limits.MAX_ALLOWLIST}")
        allowlist.forEach { if (!Packages.isValid(it)) throw WireFormatException("allowlist package invalid") }
        if (allowlist.toSet().size != allowlist.size) throw WireFormatException("allowlist has duplicates")
        if (contacts.size > Limits.MAX_CONTACTS) throw WireFormatException("contacts larger than ${Limits.MAX_CONTACTS}")
        if (setBy.isNotEmpty() && !NodeIds.isValid(setBy)) throw WireFormatException("setBy is not a node id")
    }

    /** Exactly the six DESIGN fields: rev, mode, allowlist, contacts, setBy, ts. */
    public fun toJson(): JSONObject = JSONObject()
        .put("rev", rev)
        .put("mode", mode.name)
        .put("allowlist", JSONArray().also { a -> allowlist.forEach { a.put(it) } })
        .put("contacts", JSONArray().also { a -> contacts.forEach { a.put(it.toJson()) } })
        .put("setBy", setBy)
        .put("ts", ts)

    public companion object {
        /** No policy stored yet: FULL, rev 0 (DESIGN failure rule "none → FULL"). */
        public val UNPAIRED: Policy = Policy(0, Mode.FULL, emptyList(), emptyList(), "", 0)

        /** The exact field set of the wire form. Unknown or missing fields are rejected. */
        public val FIELDS: Set<String> = setOf("rev", "mode", "allowlist", "contacts", "setBy", "ts")

        /** Strict decode. Throws [WireFormatException] on anything outside the contract. */
        public fun fromJson(o: JSONObject): Policy {
            val r = StrictObj(o, "policy")
            r.onlyKeys(FIELDS)
            val modeStr = r.string("mode", 16)
            val mode = Mode.fromWire(modeStr) ?: r.fail("unknown mode")
            val allow = r.array("allowlist", Limits.MAX_ALLOWLIST)
            val pkgs = (0 until allow.length()).map {
                (allow.opt(it) as? String) ?: r.fail("allowlist entries must be strings")
            }
            val cs = r.array("contacts", Limits.MAX_CONTACTS)
            val contacts = (0 until cs.length()).map {
                Contact.fromJson((cs.opt(it) as? JSONObject) ?: r.fail("contacts entries must be objects"))
            }
            return Policy(
                rev = r.long("rev"),
                mode = mode,
                allowlist = pkgs,
                contacts = contacts,
                setBy = r.string("setBy", Limits.MAX_NODE_ID_LEN, allowEmpty = true),
                ts = r.long("ts"),
            )
        }

        /** Strict decode from text (must be exactly one JSON object). */
        public fun parse(text: String): Policy = fromJson(StrictObj.parseObject(text, "policy"))
    }
}

/** Android package-name syntax check (dot-separated identifiers, ≤ [Limits.MAX_PKG_LEN]). */
public object Packages {
    private val RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*$")
    public fun isValid(pkg: String): Boolean = pkg.length in 1..Limits.MAX_PKG_LEN && RE.matches(pkg)
}

/** iroh node id syntax check: 16..[Limits.MAX_NODE_ID_LEN] ASCII letters/digits. */
public object NodeIds {
    private val RE = Regex("^[A-Za-z0-9]{16,${Limits.MAX_NODE_ID_LEN}}$")
    public fun isValid(id: String): Boolean = RE.matches(id)
}

internal object Text {
    /** Non-blank, ≤ max chars, no control characters (Hebrew and bidi text are fine). */
    fun isCleanName(s: String, max: Int): Boolean =
        s.isNotBlank() && s.length <= max && s.none { it.isISOControl() }
}

/** Strict reader over an org.json object; every failure is a [WireFormatException]. */
internal class StrictObj(private val o: JSONObject, private val what: String) {
    fun fail(m: String): Nothing = throw WireFormatException("$what: $m")

    fun keys(): Set<String> = o.keys().asSequence().toSet()

    fun onlyKeys(required: Set<String>, optional: Set<String> = emptySet()) {
        val keys = keys()
        val missing = required - keys
        if (missing.isNotEmpty()) fail("missing field(s) $missing")
        val extra = keys - required - optional
        if (extra.isNotEmpty()) fail("unknown field(s) $extra")
    }

    fun has(k: String): Boolean = raw(k) != null

    private fun raw(k: String): Any? = o.opt(k).takeUnless { it == null || it == JSONObject.NULL }

    fun string(k: String, maxLen: Int, allowEmpty: Boolean = false): String {
        val v = raw(k) as? String ?: fail("$k must be a string")
        if (!allowEmpty && v.isEmpty()) fail("$k is empty")
        if (v.length > maxLen) fail("$k longer than $maxLen")
        return v
    }

    fun long(k: String): Long = when (val v = raw(k)) {
        is Int -> v.toLong()
        is Long -> v
        else -> fail("$k must be an integer")
    }

    fun bool(k: String): Boolean = raw(k) as? Boolean ?: fail("$k must be a boolean")

    fun obj(k: String): JSONObject = raw(k) as? JSONObject ?: fail("$k must be an object")

    fun array(k: String, maxSize: Int): JSONArray {
        val a = raw(k) as? JSONArray ?: fail("$k must be an array")
        if (a.length() > maxSize) fail("$k larger than $maxSize")
        return a
    }

    companion object {
        /**
         * Exactly one JSON object, nothing after it. Nesting deeper than [Limits.MAX_JSON_DEPTH] is
         * rejected BEFORE org.json sees the text: org.json parses recursively, so a frame of
         * `[[[[…` would otherwise overflow the listener thread's stack.
         */
        fun parseObject(text: String, what: String): JSONObject {
            if (maxDepth(text) > Limits.MAX_JSON_DEPTH) throw WireFormatException("$what: nested deeper than ${Limits.MAX_JSON_DEPTH}")
            return try {
                val t = org.json.JSONTokener(text)
                val v = t.nextValue()
                if (v !is JSONObject) throw WireFormatException("$what: not a JSON object")
                if (t.nextClean() != 0.toChar()) throw WireFormatException("$what: trailing data")
                v
            } catch (e: JSONException) {
                throw WireFormatException("$what: malformed JSON")
            } catch (e: WireFormatException) {
                throw e
            } catch (e: RuntimeException) {
                throw WireFormatException("$what: malformed JSON") // untrusted input: never escape as anything else
            }
        }

        /** Max `{`/`[` nesting outside string literals. */
        internal fun maxDepth(text: String): Int {
            var depth = 0; var max = 0; var inStr = false; var esc = false
            for (c in text) {
                if (inStr) {
                    when {
                        esc -> esc = false
                        c == '\\' -> esc = true
                        c == '"' -> inStr = false
                    }
                    continue
                }
                when (c) {
                    '"' -> inStr = true
                    '{', '[' -> { depth++; if (depth > max) max = depth }
                    '}', ']' -> if (depth > 0) depth--
                }
            }
            return max
        }
    }
}
