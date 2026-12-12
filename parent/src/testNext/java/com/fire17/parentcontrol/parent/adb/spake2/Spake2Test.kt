// Copyright 2026 The spake2-boringssl Authors
// SPDX-License-Identifier: Apache-2.0
//
// VENDORED (parentcontrol, b-watchinstall 2026-12-13) from https://github.com/dinbtechit/spake2-boringssl
// at commit ab47412de612e583d38ad97e90979338b81041df (src/test/kotlin/io/github/dinbtechit/spake2/Spake2Test.kt). Changes: the package line, and kotlin.test → plain JUnit 4 asserts (same checks).

package com.fire17.parentcontrol.parent.adb.spake2

import java.math.BigInteger
import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull

class Spake2Test {
    private val pw = "123456".toByteArray()

    // ---- Curve sanity ----

    @Test
    fun `M and N decode to the coordinates documented in BoringSSL`() {
        fun xy(hex: String): Pair<BigInteger, BigInteger> {
            val p = Ed25519.decode(Ed25519.hex(hex)).also { assertNotNull(it) }!!
            val zi = p.z.modInverse(Ed25519.P)
            return p.x.multiply(zi).mod(Ed25519.P) to p.y.multiply(zi).mod(Ed25519.P)
        }
        assertEquals(
            BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232") to
                BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114"),
            xy("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"),
        )
        assertEquals(
            BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424") to
                BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000"),
            xy("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"),
        )
    }

    @Test
    fun `base point has order L and encodes canonically`() {
        assertArrayEquals(Ed25519.encode(Ed25519.IDENTITY), Ed25519.encode(Ed25519.multiply(Ed25519.BASE, Ed25519.L)))
        assertArrayEquals(
            Ed25519.hex("5866666666666666666666666666666666666666666666666666666666666666"),
            Ed25519.encode(Ed25519.BASE),
        )
    }

    // ---- Protocol (as BoringSSL's spake25519_test) ----

    private fun run(
        alicePw: ByteArray = pw, bobPw: ByteArray = pw,
        aliceHackOff: Boolean = false, bobHackOff: Boolean = false,
        corruptBit: Int = -1,
    ): Pair<ByteArray, ByteArray> {
        val alice = Spake2Context(Spake2Role.ALICE, "alice".toByteArray(), "bob".toByteArray())
        val bob = Spake2Context(Spake2Role.BOB, "bob".toByteArray(), "alice".toByteArray())
        alice.disablePasswordScalarHack = aliceHackOff
        bob.disablePasswordScalarHack = bobHackOff
        val aliceMsg = alice.generateMessage(alicePw)
        val bobMsg = bob.generateMessage(bobPw)
        if (corruptBit >= 0) aliceMsg[corruptBit / 8] = (aliceMsg[corruptBit / 8].toInt() xor (1 shl (corruptBit and 7))).toByte()
        return alice.processMessage(bobMsg) to bob.processMessage(aliceMsg)
    }

    @Test
    fun `same password gives the same 64-byte key`() {
        repeat(20) {
            val (a, b) = run()
            assertEquals(64, a.size)
            assertArrayEquals(a, b)
        }
    }

    @Test
    fun `password scalar hack is unilateral (any combination interoperates)`() {
        for (aOff in listOf(false, true)) for (bOff in listOf(false, true)) {
            val (a, b) = run(aliceHackOff = aOff, bobHackOff = bOff)
            assertArrayEquals("aliceHackOff=$aOff bobHackOff=$bOff", a, b)
        }
    }

    @Test
    fun `wrong password gives different keys`() {
        val (a, b) = run(bobPw = "654321".toByteArray())
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun `corrupted message gives different keys or is rejected`() {
        for (bit in 0 until 256) {
            try {
                val (a, b) = run(corruptBit = bit)
                assertFalse("bit $bit", a.contentEquals(b))
            } catch (e: IllegalArgumentException) {
                // Not a curve point: rejected, as BoringSSL does.
            }
        }
    }

    @Test
    fun `context is single use`() {
        val c = Spake2Context(Spake2Role.ALICE, ByteArray(0), ByteArray(0))
        assertThrows(IllegalStateException::class.java) { c.processMessage(ByteArray(32)) }
        c.generateMessage(pw)
        assertThrows(IllegalStateException::class.java) { c.generateMessage(pw) }
    }
}
