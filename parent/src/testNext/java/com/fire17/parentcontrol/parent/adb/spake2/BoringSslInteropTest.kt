// Copyright 2026 The spake2-boringssl Authors
// SPDX-License-Identifier: Apache-2.0
//
// VENDORED (parentcontrol, b-watchinstall 2026-12-13) from https://github.com/dinbtechit/spake2-boringssl
// at commit ab47412de612e583d38ad97e90979338b81041df (src/test/kotlin/io/github/dinbtechit/spake2/BoringSslInteropTest.kt). Changes: the package line, kotlin.test → plain JUnit 4 asserts, and PC_REQUIRE_BSSL=1 makes a missing helper FAIL instead of skip (our CI sets it).

package com.fire17.parentcontrol.parent.adb.spake2

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals

/**
 * Interoperability with BoringSSL itself (the implementation Android's ADB
 * pairing uses), through the helper in interop/bssl_spake2.c.
 *
 * Runs when BSSL_SPAKE2 is set to the command that starts the helper, e.g.
 *   BSSL_SPAKE2=/path/to/bssl_spake2                       (Linux, macOS)
 *   BSSL_SPAKE2="wsl.exe -d Ubuntu -- ~/spake2-ref/bssl_spake2"   (Windows + WSL)
 * and is skipped otherwise. See interop/README.md.
 */
class BoringSslInteropTest {
    private val command: List<String>? = System.getenv("BSSL_SPAKE2")?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }

    init {
        if (System.getenv("PC_REQUIRE_BSSL") == "1" && command == null) error("PC_REQUIRE_BSSL=1 but BSSL_SPAKE2 is not set")
    }

    private class Peer(cmd: List<String>, role: String, myName: String, theirName: String, password: String) {
        private val process = ProcessBuilder(cmd + listOf(role, myName, theirName, password)).start()
        private val out = BufferedReader(InputStreamReader(process.inputStream))
        val message: ByteArray = hex(out.readLine())

        /** Sends our message; returns BoringSSL's key, or null if it rejected the message. */
        fun finish(theirMessage: ByteArray): ByteArray? {
            process.outputStream.write((theirMessage.joinToString("") { "%02x".format(it) } + "\n").toByteArray())
            process.outputStream.flush()
            val line = out.readLine()
            process.waitFor(10, TimeUnit.SECONDS)
            return if (line == null || line == "error") null else hex(line)
        }

        private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun digits() = (1..6).map { Random.nextInt(10) }.joinToString("")

    @Test
    fun `ours as Bob with BoringSSL as Alice`() {
        val cmd = command ?: return println("skipped: BSSL_SPAKE2 not set")
        repeat(10) {
            val password = digits()
            val bssl = Peer(cmd, "alice", "adb pair client", "adb pair server", password)
            val ours = Spake2Context(Spake2Role.BOB, "adb pair server".toByteArray(), "adb pair client".toByteArray())
            val oursMsg = ours.generateMessage(password.toByteArray())
            val oursKey = ours.processMessage(bssl.message)
            assertArrayEquals("password $password", bssl.finish(oursMsg), oursKey)
        }
    }

    @Test
    fun `ours as Alice with BoringSSL as Bob`() {
        val cmd = command ?: return println("skipped: BSSL_SPAKE2 not set")
        repeat(10) {
            val password = digits()
            val bssl = Peer(cmd, "bob", "server", "client", password)
            val ours = Spake2Context(Spake2Role.ALICE, "client".toByteArray(), "server".toByteArray())
            val oursMsg = ours.generateMessage(password.toByteArray())
            val oursKey = ours.processMessage(bssl.message)
            assertArrayEquals("password $password", bssl.finish(oursMsg), oursKey)
        }
    }

    @Test
    fun `different passwords give different keys with BoringSSL`() {
        val cmd = command ?: return println("skipped: BSSL_SPAKE2 not set")
        val bssl = Peer(cmd, "alice", "a", "b", "111111")
        val ours = Spake2Context(Spake2Role.BOB, "b".toByteArray(), "a".toByteArray())
        val oursMsg = ours.generateMessage("222222".toByteArray())
        val oursKey = ours.processMessage(bssl.message)
        val theirKey = bssl.finish(oursMsg)
        assertFalse(theirKey != null && theirKey.contentEquals(oursKey))
    }

    @Test
    fun `BoringSSL messages always decode`() {
        val cmd = command ?: return println("skipped: BSSL_SPAKE2 not set")
        repeat(10) {
            val bssl = Peer(cmd, "alice", "a", "b", digits())
            assertNotEquals(null, Ed25519.decode(bssl.message))
            bssl.finish(ByteArray(32))
        }
    }
}
