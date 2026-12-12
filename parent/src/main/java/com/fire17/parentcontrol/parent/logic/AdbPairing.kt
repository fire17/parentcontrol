package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A failure of the watch installer's link with a plain [reason] (+ the watch's own one-line [detail] when it gave one). */
class AdbFailure(val reason: Reason, val detail: String? = null) : Exception(reason.name)

/**
 * The CLIENT side of adb wireless pairing (b-watchinstall), over streams that are already inside the TLS 1.3 connection
 * to the watch's "Pair new device" port. Pure, so the loop-back test drives it against an in-test device peer. Wire
 * format from AOSP adb pairing_auth / pairing_connection as read in libadb-android (reference only, no code copied):
 *
 *   password = the 6-digit code (ASCII) + 64 bytes exported from the TLS session (label "adb-label\0", no context)
 *   packet   = version 1, type (0 = SPAKE2 message, 1 = peer info), payload size (big-endian u32), payload
 *   1. both send their SPAKE2 message (names "adb pair client\0" / "adb pair server\0"), both derive the 64-byte key
 *   2. AES-128-GCM key = HKDF-SHA256(key, salt none, info "adb pairing_auth aes-128-gcm key"), nonce = message counter
 *   3. both send an encrypted 8192-byte peer info: ours = type 0 + our adb public key line; theirs = type 0 + device GUID
 * A wrong code gives different keys: the watch cannot decrypt our peer info and hangs up, or we cannot decrypt its.
 */
object AdbPairing {
    const val VERSION: Byte = 1
    const val SPAKE2_MSG: Byte = 0
    const val PEER_INFO: Byte = 1
    const val PEER_INFO_SIZE = 8192
    const val MAX_PAYLOAD = 2 * PEER_INFO_SIZE
    const val EXPORT_LABEL = "adb-label\u0000"
    const val EXPORT_SIZE = 64
    val CLIENT_NAME: ByteArray get() = "adb pair client\u0000".toByteArray(Charsets.US_ASCII)
    val SERVER_NAME: ByteArray get() = "adb pair server\u0000".toByteArray(Charsets.US_ASCII)
    val HKDF_INFO: ByteArray get() = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII)

    /** One SPAKE2 exchange (the vendored BoringSSL-compatible SPAKE2 in the app; a test double never). */
    interface Spake {
        fun generate(password: ByteArray): ByteArray
        /** The 64-byte key; throws IllegalArgumentException when [theirs] is not a curve point. */
        fun process(theirs: ByteArray): ByteArray
    }

    fun password(code: String, exported: ByteArray): ByteArray = code.toByteArray(Charsets.US_ASCII) + exported

    /** A pairing packet: 6-byte big-endian header + payload. */
    fun packet(type: Byte, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(6 + payload.size).order(ByteOrder.BIG_ENDIAN).put(VERSION).put(type).putInt(payload.size).put(payload).array()

    /** An 8192-byte peer info: [type] then [data], zero padded (data longer than 8191 bytes is cut). */
    fun peerInfo(type: Byte, data: ByteArray): ByteArray = ByteArray(PEER_INFO_SIZE).also {
        it[0] = type
        System.arraycopy(data, 0, it, 1, minOf(data.size, PEER_INFO_SIZE - 1))
    }

    fun aesKey(spakeKey: ByteArray): ByteArray = AdbWire.hkdfSha256(spakeKey, HKDF_INFO, 16)

    fun seal(key: ByteArray, counter: Long, plain: ByteArray): ByteArray = gcm(Cipher.ENCRYPT_MODE, key, counter, plain)

    /** Throws AEADBadTagException when [sealed] was made with another key (another code). */
    fun open(key: ByteArray, counter: Long, sealed: ByteArray): ByteArray = gcm(Cipher.DECRYPT_MODE, key, counter, sealed)

    private fun gcm(mode: Int, key: ByteArray, counter: Long, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, AdbWire.gcmNonce(counter)))
        return c.doFinal(data)
    }

    /**
     * Reads one packet of [expected] type. Returns null at a clean end of stream before the header (the peer hung up);
     * throws [AdbFailure] PAIRING_PROTOCOL on a malformed header.
     */
    fun readPacket(inp: InputStream, expected: Byte): ByteArray? {
        val h = try { readFullyOrNull(inp, 6) } catch (e: EOFException) { throw AdbFailure(Reason.PAIRING_PROTOCOL, "short header") } ?: return null
        val b = ByteBuffer.wrap(h).order(ByteOrder.BIG_ENDIAN)
        val version = b.get(); val type = b.get(); val size = b.int
        if (version != VERSION) throw AdbFailure(Reason.PAIRING_PROTOCOL, "version $version")
        if (type != expected) throw AdbFailure(Reason.PAIRING_PROTOCOL, "type $type")
        if (size <= 0 || size > MAX_PAYLOAD) throw AdbFailure(Reason.PAIRING_PROTOCOL, "size $size")
        return try { readFullyOrNull(inp, size) } catch (e: EOFException) { null } ?: throw AdbFailure(Reason.PAIRING_PROTOCOL, "short packet")
    }

    private fun readFullyOrNull(inp: InputStream, n: Int): ByteArray? {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = inp.read(buf, got, n - got)
            if (r < 0) { if (got == 0) return null; throw EOFException() }
            got += r
        }
        return buf
    }

    /**
     * The client's whole exchange. [ourPublicKey] = our adb public key line (base64 key + " name\0"). Returns the
     * watch's GUID (its `_adb-tls-connect._tcp` service name). Throws [AdbFailure] WRONG_CODE / PAIRING_PROTOCOL;
     * other IOExceptions (time-outs, resets) pass through for the caller to name.
     */
    fun client(inp: InputStream, out: OutputStream, spake: Spake, password: ByteArray, ourPublicKey: ByteArray): String {
        val ourMsg = spake.generate(password)
        out.write(packet(SPAKE2_MSG, ourMsg)); out.flush()
        val theirMsg = readPacket(inp, SPAKE2_MSG) ?: throw AdbFailure(Reason.PAIRING_PROTOCOL, "closed before its SPAKE2 message")
        val shared = try { spake.process(theirMsg) } catch (e: IllegalArgumentException) {
            throw AdbFailure(Reason.PAIRING_PROTOCOL, "SPAKE2 message is not a curve point")
        }
        val key = aesKey(shared)
        shared.fill(0)
        try {
            out.write(packet(PEER_INFO, seal(key, 0, peerInfo(0, ourPublicKey)))); out.flush()
            // The watch hangs up here when it cannot decrypt our peer info: the code was wrong.
            val sealed = try { readPacket(inp, PEER_INFO) } catch (e: java.io.IOException) { null } ?: throw AdbFailure(Reason.WRONG_CODE)
            val theirs = try { open(key, 0, sealed) } catch (e: AEADBadTagException) { throw AdbFailure(Reason.WRONG_CODE) }
            if (theirs.size != PEER_INFO_SIZE) throw AdbFailure(Reason.PAIRING_PROTOCOL, "peer info ${theirs.size} bytes")
            // The watch has accepted our key at this point. A missing / odd id is not fatal: the installer then finds the
            // watch by the address it paired at (or the address the parent types).
            return AdbWire.guidFrom(theirs)
        } finally {
            key.fill(0)
        }
    }
}
