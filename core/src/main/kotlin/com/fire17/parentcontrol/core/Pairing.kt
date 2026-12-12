package com.fire17.parentcontrol.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Single-use pairing codes (DESIGN D5): 6 chars from a sibling app's unambiguous alphabet. */
public object PairingCode {
    /** No 0/O, 1/I/L — easy to read aloud and type (same alphabet as a sibling app Identity.kt). */
    public const val ALPHABET: String = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    public const val LENGTH: Int = 6

    private val rng = SecureRandom()

    /** A fresh random code. */
    public fun generate(random: SecureRandom = rng): String =
        buildString(LENGTH) { repeat(LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    /** Upper-cases and drops spaces/dashes a human may type ("ab3-k9z" → "AB3K9Z"). */
    public fun normalize(typed: String): String = typed.filterNot { it == ' ' || it == '-' }.uppercase()

    /** Exactly [LENGTH] chars, all in [ALPHABET] (no normalization). */
    public fun isWellFormed(code: String): Boolean = code.length == LENGTH && code.all { it in ALPHABET }

    /** Constant-time comparison after [normalize]. */
    public fun matches(expected: String, presented: String): Boolean =
        MessageDigest.isEqual(expected.toByteArray(), normalize(presented).toByteArray())
}

/**
 * What the kid shows as a QR code and as copyable text, so the parent knows whom to dial and what
 * code to present. Versioned; ASCII only, no spaces.
 *
 * Text form, version 1:
 * ```
 * pcontrol:1:<nodeId>:<code>[?relay=<pct-encoded url>][&direct=<pct-encoded addr>,<pct-encoded addr>...]
 * ```
 * - `relay` and `direct` are OPTIONAL (see [KidAddr]); each may appear at most once, in any order.
 * - Values are `application/x-www-form-urlencoded` UTF-8; `direct` items are encoded one by one
 *   and joined with a literal `,`.
 * - Any other version, any unknown or duplicate query key, or an empty value → rejected. A new
 *   field means a new [VERSION]; an old parent then says "update the app" instead of misreading.
 */
public data class PairingPayload(val nodeId: String, val code: String, val addr: KidAddr = KidAddr.NONE) {
    init {
        if (!NodeIds.isValid(nodeId)) throw WireFormatException("pairing payload: node id invalid")
        if (!PairingCode.isWellFormed(code)) throw WireFormatException("pairing payload: code invalid")
    }

    /** The text form, e.g. for a QR code or the clipboard. */
    public fun format(): String = buildString {
        append(SCHEME).append(':').append(VERSION).append(':').append(nodeId).append(':').append(code)
        val q = mutableListOf<String>()
        addr.relayUrl?.let { q += "relay=" + enc(it) }
        if (addr.directAddresses.isNotEmpty()) q += "direct=" + addr.directAddresses.joinToString(",") { enc(it) }
        if (q.isNotEmpty()) append('?').append(q.joinToString("&"))
    }

    override fun toString(): String = format()

    public companion object {
        public const val SCHEME: String = "pcontrol"

        /** The payload version this build writes and the only one it reads. */
        public const val VERSION: Int = 1

        /**
         * Parses the text form. Tolerates surrounding whitespace (paste) and a lower-case code.
         * Throws [WireFormatException] for anything else, including an unsupported version.
         */
        public fun parse(text: String): PairingPayload {
            val t = text.trim()
            if (t.isEmpty() || t.length > Limits.MAX_PAIRING_TEXT_LEN) throw WireFormatException("pairing payload: length")
            val main = t.substringBefore('?')
            val query = if ('?' in t) t.substringAfter('?') else null
            val parts = main.split(':')
            if (parts.size < 2 || parts[0] != SCHEME) throw WireFormatException("pairing payload: not a $SCHEME payload")
            val version = parts[1].takeIf { v -> v.isNotEmpty() && v.all { it in '0'..'9' } && v.length <= 4 }?.toInt()
                ?: throw WireFormatException("pairing payload: bad version")
            if (version != VERSION) throw WireFormatException("pairing payload: unsupported version $version")
            if (parts.size != 4) throw WireFormatException("pairing payload: expected $SCHEME:$VERSION:<nodeId>:<code>")
            return PairingPayload(parts[2], parts[3].uppercase(), parseQuery(query))
        }

        /** [parse] that returns null instead of throwing. */
        public fun parseOrNull(text: String): PairingPayload? = try { parse(text) } catch (e: WireFormatException) { null }

        private fun parseQuery(q: String?): KidAddr {
            if (q == null) return KidAddr.NONE
            if (q.isEmpty()) throw WireFormatException("pairing payload: empty query")
            val seen = HashMap<String, String>()
            for (kv in q.split('&')) {
                val k = kv.substringBefore('=', missingDelimiterValue = "")
                val v = kv.substringAfter('=', missingDelimiterValue = "")
                if (k !in setOf("relay", "direct")) throw WireFormatException("pairing payload: unknown key")
                if (v.isEmpty()) throw WireFormatException("pairing payload: empty $k")
                if (seen.put(k, v) != null) throw WireFormatException("pairing payload: duplicate $k")
            }
            return KidAddr(
                relayUrl = seen["relay"]?.let { dec(it) },
                directAddresses = seen["direct"]?.split(',')?.map { dec(it) } ?: emptyList(),
            )
        }

        private fun enc(s: String): String = java.net.URLEncoder.encode(s, Charsets.UTF_8.name())

        private fun dec(s: String): String = try {
            java.net.URLDecoder.decode(s, Charsets.UTF_8.name())
        } catch (e: IllegalArgumentException) {
            throw WireFormatException("pairing payload: bad percent-encoding")
        }
    }
}

/**
 * Salted, slow PIN hashing (PBKDF2-HMAC-SHA256 from the JDK / Android platform). The parent phone
 * hashes, sends `pinHash` in `set_pin`; the kid stores it and verifies the local override PIN.
 *
 * Encoded form: `pbkdf2-sha256$<iterations>$<salt b64>$<hash b64>` (standard Base64, no wrapping).
 */
public object PinHash {
    public const val ALGORITHM: String = "pbkdf2-sha256"
    public const val DEFAULT_ITERATIONS: Int = 120_000

    /** Bounds a received hash must respect (a huge count would hang the kid's verify). */
    public const val MIN_ITERATIONS: Int = 10_000
    public const val MAX_ITERATIONS: Int = 1_000_000
    public const val SALT_BYTES: Int = 16
    public const val HASH_BYTES: Int = 32

    /** A PIN is 4..8 ASCII digits. */
    public fun isValidPin(pin: String): Boolean = pin.length in 4..8 && pin.all { it in '0'..'9' }

    /** Hashes [pin] with a fresh random salt. Throws [IllegalArgumentException] for an invalid PIN. */
    public fun hash(pin: String, iterations: Int = DEFAULT_ITERATIONS, random: SecureRandom = SecureRandom()): String {
        require(isValidPin(pin)) { "PIN must be 4..8 digits" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "iterations out of range" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val b64 = Base64.getEncoder()
        return "$ALGORITHM$${iterations}$${b64.encodeToString(salt)}$${b64.encodeToString(derive(pin, salt, iterations))}"
    }

    /** Constant-time verify. False (never throws) for a malformed [encoded] or invalid [pin]. */
    public fun verify(pin: String, encoded: String): Boolean {
        val p = parse(encoded) ?: return false
        if (!isValidPin(pin)) return false
        return MessageDigest.isEqual(derive(pin, p.salt, p.iterations), p.hash)
    }

    /** Syntax + bounds check of an encoded hash (no PIN needed). */
    public fun isWellFormed(encoded: String): Boolean = parse(encoded) != null

    private class Parsed(val iterations: Int, val salt: ByteArray, val hash: ByteArray)

    private fun parse(encoded: String): Parsed? {
        if (encoded.length > Limits.MAX_PIN_HASH_LEN) return null
        val parts = encoded.split('$')
        if (parts.size != 4 || parts[0] != ALGORITHM) return null
        val it = parts[1].toIntOrNull() ?: return null
        if (it !in MIN_ITERATIONS..MAX_ITERATIONS || parts[1] != it.toString()) return null
        val dec = Base64.getDecoder()
        val salt = try { dec.decode(parts[2]) } catch (e: IllegalArgumentException) { return null }
        val hash = try { dec.decode(parts[3]) } catch (e: IllegalArgumentException) { return null }
        if (salt.size != SALT_BYTES || hash.size != HASH_BYTES) return null
        return Parsed(it, salt, hash)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, HASH_BYTES * 8)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
