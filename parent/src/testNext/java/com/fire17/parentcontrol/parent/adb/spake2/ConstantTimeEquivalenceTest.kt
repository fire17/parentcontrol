// Copyright 2026 The spake2-boringssl Authors
// SPDX-License-Identifier: Apache-2.0
//
// VENDORED (parentcontrol, b-watchinstall 2026-12-13) from https://github.com/dinbtechit/spake2-boringssl
// at commit ab47412de612e583d38ad97e90979338b81041df (src/test/kotlin/io/github/dinbtechit/spake2/ConstantTimeEquivalenceTest.kt). Changes: the package line, and kotlin.test → plain JUnit 4 asserts (same checks).

package com.fire17.parentcontrol.parent.adb.spake2

import java.math.BigInteger
import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

/** The constant-time Curve25519 code must give exactly the reference (BigInteger) results. */
class ConstantTimeEquivalenceTest {
    private val rnd = Random(20261202)

    private fun bytes(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun `reduce matches reference`() {
        repeat(5000) {
            val x = bytes(64)
            assertArrayEquals(hex(x), Ed25519.reduce(x), Curve25519.reduce(x))
        }
        // Edge cases: zero, all ones, L itself in the low half.
        for (x in listOf(ByteArray(64), ByteArray(64) { -1 }, Curve25519.L + ByteArray(32))) {
            assertArrayEquals(hex(x), Ed25519.reduce(x), Curve25519.reduce(x))
        }
    }

    @Test
    fun `scalar multiplication matches reference`() {
        repeat(300) {
            val s = bytes(32)
            val k = Ed25519.fromLittleEndian(s)
            assertArrayEquals(
                hex(s),
                Ed25519.encode(Ed25519.multiply(Ed25519.BASE, k)),
                Curve25519.encode(Curve25519.multiply(Curve25519.BASE, s)),
            )
        }
        // Zero, one, L, and scalars with the password-hack additions (up to 8L, above 2^255).
        val eightL = Ed25519.L.shiftLeft(3).add(Ed25519.L)
        for (k in listOf(BigInteger.ZERO, BigInteger.ONE, Ed25519.L, eightL, BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE))) {
            val s = Ed25519.toLittleEndian(k, 32)
            assertArrayEquals(
                k.toString(16),
                Ed25519.encode(Ed25519.multiply(Ed25519.BASE, k)),
                Curve25519.encode(Curve25519.multiply(Curve25519.BASE, s)),
            )
        }
    }

    @Test
    fun `decode, add and negate match reference`() {
        var valid = 0
        repeat(2000) {
            val e = bytes(32)
            val ref = Ed25519.decode(e)
            val ct = Curve25519.decode(e)
            if (ref == null) {
                assertNull(hex(e), ct)
            } else {
                valid++
                assertArrayEquals(hex(e), Ed25519.encode(ref), Curve25519.encode(ct!!))
                val e2 = Curve25519.encode(Curve25519.multiply(Curve25519.BASE, bytes(32)))
                val sumRef = Ed25519.add(ref, Ed25519.decode(e2)!!)
                val sumCt = Curve25519.add(ct, Curve25519.decode(e2)!!)
                assertArrayEquals(Ed25519.encode(sumRef), Curve25519.encode(sumCt))
                assertArrayEquals(Ed25519.encode(Ed25519.negate(ref)), Curve25519.encode(Curve25519.negate(ct)))
                // Doubling through the unified formula.
                assertArrayEquals(Ed25519.encode(Ed25519.add(ref, ref)), Curve25519.encode(Curve25519.add(ct, ct)))
            }
        }
        assert(valid > 500) { "too few valid points: $valid" }
    }

    @Test
    fun `password scalar hack matches reference`() {
        repeat(2000) {
            val h = bytes(64)
            var ref = Ed25519.fromLittleEndian(Ed25519.reduce(h))
            var order = Ed25519.L
            for (bit in 0..2) {
                if (ref.testBit(bit)) ref = ref.add(order)
                order = order.shiftLeft(1)
            }
            val ct = Curve25519.reduce(h)
            var o = Curve25519.L.copyOf()
            for (bit in 0..2) {
                Curve25519.addIf(ct, o, -((ct[0].toInt() ushr bit) and 1))
                o = Ed25519.toLittleEndian(Ed25519.fromLittleEndian(o).shiftLeft(1), 32)
            }
            assertEquals(hex(h), ref, Ed25519.fromLittleEndian(ct))
            assertEquals(0, ref.mod(BigInteger.valueOf(8)).toInt())
        }
    }
}
