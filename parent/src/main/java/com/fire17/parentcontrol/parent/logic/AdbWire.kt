package com.fire17.parentcontrol.parent.logic

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The pure byte formats of the watch installer's ADB link (b-watchinstall), kept here so JVM tests cover them. The
 * link itself (sockets, TLS, Keystore) lives under src/next (watchinstall). Formats from AOSP adb, as read in
 * libadb-android (Apache-2.0 option): reference only, no code copied.
 */
object AdbWire {
    /** adb transport message: 24-byte little-endian header (cmd, arg0, arg1, length, byte-sum, ~cmd) + payload. */
    fun message(cmd: Int, arg0: Int, arg1: Int, data: ByteArray): ByteArray {
        var sum = 0
        for (x in data) sum += x.toInt() and 0xff
        return ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd).putInt(arg0).putInt(arg1).putInt(data.size).putInt(sum).putInt(cmd.inv()).put(data).array()
    }

    /** A pairing packet header: version 1, type, payload size, BIG-endian (adb pairing_connection.cpp). */
    fun pairHeader(type: Byte, size: Int): ByteArray = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN).put(1).put(type).putInt(size).array()

    /** HKDF-SHA256 (RFC 5869) with an empty salt (= 32 zero bytes, as BoringSSL with salt NULL). */
    fun hkdfSha256(ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            mac.update(t); mac.update(info); mac.update(i.toByte())
            t = mac.doFinal(); out.write(t); i++
        }
        prk.fill(0)
        return out.toByteArray().copyOf(length)
    }

    /** The 12-byte AES-GCM nonce for message number [counter]: the counter little-endian, then zeros (adb pairing_auth). */
    fun gcmNonce(counter: Long): ByteArray = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array()

    /**
     * The android_pubkey struct of a 2048-bit RSA public key ([modulus], [exponent]): modulus size in words, n0inv =
     * -1/n[0] mod 2^32, the modulus and R^2 mod n as little-endian 256-byte arrays, the exponent; all little-endian
     * (AOSP libcrypto_utils/android_pubkey.cpp). 524 bytes.
     */
    fun androidPubkey(modulus: BigInteger, exponent: BigInteger): ByteArray {
        val size = 256
        require(modulus.bitLength() in 2041..2048 && modulus.testBit(0)) { "a 2048-bit RSA modulus" }
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(modulus.mod(r32).modInverse(r32))
        val rr = BigInteger.ONE.shiftLeft(size * 8).modPow(BigInteger.valueOf(2), modulus)
        return ByteBuffer.allocate(3 * 4 + 2 * size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(size / 4)
            .putInt(n0inv.toInt())
            .put(littleEndian(modulus, size))
            .put(littleEndian(rr, size))
            .putInt(exponent.toInt())
            .array()
    }

    private fun littleEndian(v: BigInteger, size: Int): ByteArray {
        val be = v.toByteArray().let { if (it.size > size) it.copyOfRange(it.size - size, it.size) else it }
        val out = ByteArray(size)
        for (i in be.indices) out[i] = be[be.size - 1 - i]
        return out
    }

    /**
     * The watch's GUID from its decrypted 8192-byte peer info, or "" when unusable. adbd sends it with type 1
     * (ADB_DEVICE_GUID = 1, AOSP packages/modules/adb pairing_connection.h; libadb-android's 0 is wrong); 0 is also
     * accepted in case a build sends that. The GUID is adbd's persist.adb.wifi.guid, "adb-<serial>-<6 chars>", which
     * is also its _adb-tls-connect._tcp instance name (daemon/mdns.cpp).
     */
    fun guidFrom(peerInfo: ByteArray): String {
        if (peerInfo.size != 8192 || (peerInfo[0] != 1.toByte() && peerInfo[0] != 0.toByte())) return ""
        val g = peerInfo.copyOfRange(1, peerInfo.size).takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
        return g.takeIf { s -> s.length in 1..96 && s.all { it.isLetterOrDigit() || it in "-_." } } ?: ""
    }
}
