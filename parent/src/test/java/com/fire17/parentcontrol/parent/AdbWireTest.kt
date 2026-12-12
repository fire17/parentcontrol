package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.AdbWire
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

class AdbWireTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun hkdfMatchesRfc5869WithoutSalt() {
        // RFC 5869 Test Case 3 (SHA-256, zero-length salt and info).
        val okm = AdbWire.hkdfSha256(hex("0b".repeat(22)), ByteArray(0), 42)
        assertArrayEquals(hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"), okm)
    }

    @Test fun aTransportMessageHasTheAdbHeader() {
        val m = AdbWire.message(0x4e584e43, 0x01000001, 256 * 1024, "host::\u0000".toByteArray())
        val b = ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x4e584e43, b.int); assertEquals(0x01000001, b.int); assertEquals(256 * 1024, b.int)
        assertEquals(7, b.int)
        assertEquals("host::\u0000".toByteArray().sumOf { it.toInt() and 0xff }, b.int)
        assertEquals(0x4e584e43.inv(), b.int)
        assertEquals(31, m.size)
    }

    @Test fun pairingHeaderIsBigEndian() {
        assertArrayEquals(byteArrayOf(1, 0, 0, 0, 0, 32), AdbWire.pairHeader(0, 32))
        assertArrayEquals(byteArrayOf(1, 1, 0, 0, 0x20, 0x10), AdbWire.pairHeader(1, 8208))
    }

    @Test fun gcmNonceIsTheLittleEndianCounter() {
        assertArrayEquals(ByteArray(12), AdbWire.gcmNonce(0))
        assertArrayEquals(byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), AdbWire.gcmNonce(1))
    }

    @Test fun androidPubkeyStructIsSelfConsistent() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public as RSAPublicKey
        val s = AdbWire.androidPubkey(key.modulus, key.publicExponent)
        assertEquals(524, s.size)
        val b = ByteBuffer.wrap(s).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, b.int)
        val n0inv = b.int.toLong() and 0xffffffffL
        val mod = ByteArray(256).also { b.get(it) }
        val rr = ByteArray(256).also { b.get(it) }
        assertEquals(65537, b.int)
        val n = BigInteger(1, mod.reversedArray())
        assertEquals(key.modulus, n)
        // n0inv * n[0] == -1 mod 2^32
        val r32 = BigInteger.ONE.shiftLeft(32)
        assertEquals(r32.subtract(BigInteger.ONE), BigInteger.valueOf(n0inv).multiply(n.mod(r32)).mod(r32))
        assertEquals(BigInteger.ONE.shiftLeft(2048).modPow(BigInteger.TWO, n), BigInteger(1, rr.reversedArray()))
    }

    @Test fun theGuidIsTakenOnlyFromAWellFormedPeerInfo() {
        val info = ByteArray(8192).also { "adb-TESTSERIAL-AbCdEf".toByteArray().copyInto(it, 1) }
        assertEquals("adb-TESTSERIAL-AbCdEf", AdbWire.guidFrom(info))
        assertEquals("", AdbWire.guidFrom(info.copyOf(100)))
        assertEquals("", AdbWire.guidFrom(info.copyOf().also { it[0] = 2 }))
        assertEquals("", AdbWire.guidFrom(ByteArray(8192).also { "a b;c".toByteArray().copyInto(it, 1) }))
    }
}
