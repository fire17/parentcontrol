package com.fire17.parentcontrol.parent.adb

import com.fire17.parentcontrol.parent.adb.spake2.Spake2Context
import com.fire17.parentcontrol.parent.adb.spake2.Spake2Role
import com.fire17.parentcontrol.parent.logic.AdbFailure
import com.fire17.parentcontrol.parent.logic.AdbPairing
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The client pairing exchange (AdbPairing.client, with the vendored SPAKE2) against an in-test DEVICE written here from
 * the AOSP description, over pipes. It catches framing and ordering mistakes. It CANNOT prove adbd agrees: both sides
 * are ours (the SPAKE2 half is separately checked against BoringSSL in BoringSslInteropTest).
 */
class PairingLoopbackTest {
    private val exported = ByteArray(64) { (it * 7).toByte() } // stands in for the TLS keying material both sides share
    private val guid = "adb-TESTSERIAL-AbCdEf"
    private val ourKeyLine = "QUFBQQ== parentcontrol\u0000".toByteArray()

    private class Pipe { val inp = PipedInputStream(1 shl 16); val out = PipedOutputStream(inp) }

    private fun spake(role: Spake2Role) = object : AdbPairing.Spake {
        val c = if (role == Spake2Role.ALICE) Spake2Context(role, AdbPairing.CLIENT_NAME, AdbPairing.SERVER_NAME)
                else Spake2Context(role, AdbPairing.SERVER_NAME, AdbPairing.CLIENT_NAME)
        override fun generate(password: ByteArray) = c.generateMessage(password)
        override fun process(theirs: ByteArray) = c.processMessage(theirs)
    }

    /** The device's side, as adbd's pairing server does it. Returns the client's public key line it received, or null. */
    private fun device(inp: InputStream, out: OutputStream, code: String): ByteArray? {
        val d = DataInputStream(inp)
        val bob = spake(Spake2Role.BOB)
        val myMsg = bob.generate(AdbPairing.password(code, exported))
        // read the client's SPAKE2 message: header must be version 1, type 0, size 32
        val h = ByteArray(6).also { d.readFully(it) }
        assertEquals(1, h[0].toInt()); assertEquals(0, h[1].toInt()); assertEquals(32, ByteBuffer.wrap(h, 2, 4).int)
        val theirMsg = ByteArray(32).also { d.readFully(it) }
        out.write(AdbPairing.packet(AdbPairing.SPAKE2_MSG, myMsg)); out.flush()
        val key = AdbPairing.aesKey(bob.process(theirMsg))
        val h2 = ByteArray(6).also { d.readFully(it) }
        assertEquals(1, h2[1].toInt())
        val size = ByteBuffer.wrap(h2, 2, 4).int
        assertEquals("peer info 8192 + 16-byte GCM tag", 8192 + 16, size)
        val sealed = ByteArray(size).also { d.readFully(it) }
        val theirs = try { AdbPairing.open(key, 0, sealed) } catch (e: Exception) { out.close(); return null } // wrong code: hang up
        out.write(AdbPairing.packet(AdbPairing.PEER_INFO, AdbPairing.seal(key, 0, AdbPairing.peerInfo(0, guid.toByteArray())))); out.flush()
        return theirs
    }

    private fun pairOnce(clientCode: String, deviceCode: String): Pair<Result<String>, ByteArray?> {
        val toDevice = Pipe(); val toClient = Pipe()
        val pool = Executors.newSingleThreadExecutor()
        val dev = pool.submit<ByteArray?> { try { device(toDevice.inp, toClient.out, deviceCode) } catch (e: Exception) { toClient.out.close(); null } }
        val r = runCatching { AdbPairing.client(toClient.inp, toDevice.out, spake(Spake2Role.ALICE), AdbPairing.password(clientCode, exported), ourKeyLine) }
        toDevice.out.close()
        val got = dev.get(10, TimeUnit.SECONDS)
        pool.shutdownNow()
        return r to got
    }

    @Test fun theRightCodePairsAndBothSidesGetTheOthersData() {
        val (r, got) = pairOnce("123456", "123456")
        assertEquals(guid, r.getOrThrow())
        // the device decrypted our public key line, padded to 8192 bytes after the type byte
        assertEquals(8192, got!!.size)
        assertEquals(0, got[0].toInt())
        assertArrayEquals(ourKeyLine, got.copyOfRange(1, 1 + ourKeyLine.size))
        assertEquals(0, got[1 + ourKeyLine.size].toInt())
    }

    @Test fun aWrongCodeIsWrongCode() {
        val (r, got) = pairOnce("123456", "654321")
        assertEquals(null, got)
        val e = r.exceptionOrNull()
        if (e !is AdbFailure) fail("expected AdbFailure, got $r")
        assertEquals(Reason.WRONG_CODE, (e as AdbFailure).reason)
    }

    @Test fun aMalformedReplyIsAProtocolError() {
        val toClient = Pipe(); val sink = Pipe()
        // the "device" answers with a peer-info packet where the SPAKE2 message belongs
        toClient.out.write(AdbPairing.packet(AdbPairing.PEER_INFO, ByteArray(32))); toClient.out.close()
        val e = runCatching { AdbPairing.client(toClient.inp, sink.out, spake(Spake2Role.ALICE), AdbPairing.password("123456", exported), ourKeyLine) }.exceptionOrNull()
        assertEquals(Reason.PAIRING_PROTOCOL, (e as AdbFailure).reason)
    }

    @Test fun aHangUpBeforeTheSpakeReplyIsAProtocolError() {
        val toClient = Pipe(); val sink = Pipe()
        toClient.out.close()
        val e = runCatching { AdbPairing.client(toClient.inp, sink.out, spake(Spake2Role.ALICE), AdbPairing.password("123456", exported), ourKeyLine) }.exceptionOrNull()
        assertEquals(Reason.PAIRING_PROTOCOL, (e as AdbFailure).reason)
    }
}
