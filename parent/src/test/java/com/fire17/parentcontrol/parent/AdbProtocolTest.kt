package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.AdbFailure
import com.fire17.parentcontrol.parent.logic.AdbPairing
import com.fire17.parentcontrol.parent.logic.AdbTransport
import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchCommands
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import com.fire17.parentcontrol.parent.logic.WatchInstallFlow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.AEADBadTagException

/**
 * Byte-exact tests of the hand-written watch-installer protocol (lead's list). These check our code against the AOSP
 * format AS WE READ IT and against ourselves; no test here has talked to a real adbd.
 */
class AdbProtocolTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // ---- pairing constants and framing

    @Test fun pairingStringsAreExactlyAdbs() {
        assertArrayEquals("adb pair client".toByteArray() + 0, AdbPairing.CLIENT_NAME)
        assertArrayEquals("adb pair server".toByteArray() + 0, AdbPairing.SERVER_NAME)
        assertArrayEquals("adb pairing_auth aes-128-gcm key".toByteArray(), AdbPairing.HKDF_INFO) // no NUL
        assertEquals("adb-label\u0000", AdbPairing.EXPORT_LABEL)
        assertEquals(10, AdbPairing.EXPORT_LABEL.length)
        assertEquals(64, AdbPairing.EXPORT_SIZE)
        assertEquals(8192, AdbPairing.PEER_INFO_SIZE)
    }

    @Test fun thePasswordIsTheCodeThenTheExportedSecret() {
        val p = AdbPairing.password("042137", ByteArray(64) { 9 })
        assertEquals(70, p.size)
        assertArrayEquals("042137".toByteArray(), p.copyOf(6))
        assertTrue(p.copyOfRange(6, 70).all { it == 9.toByte() })
    }

    @Test fun aPairingPacketIsByteExact() {
        assertArrayEquals(hex("010000000003") + byteArrayOf(7, 8, 9), AdbPairing.packet(0, byteArrayOf(7, 8, 9)))
        val big = AdbPairing.packet(1, ByteArray(8208))
        assertArrayEquals(hex("010100002010"), big.copyOf(6))
        assertEquals(6 + 8208, big.size)
    }

    @Test fun peerInfoIsTypeThenDataPaddedTo8192() {
        val pi = AdbPairing.peerInfo(0, "abc".toByteArray())
        assertEquals(8192, pi.size)
        assertArrayEquals(byteArrayOf(0, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 0), pi.copyOf(5))
        assertEquals(8192, AdbPairing.peerInfo(0, ByteArray(9000) { 1 }).size) // too long: cut, never larger
    }

    @Test fun malformedPacketHeadersAreProtocolErrors() {
        fun read(bytes: ByteArray, type: Byte = 0) = runCatching { AdbPairing.readPacket(ByteArrayInputStream(bytes), type) }
        assertEquals(null, read(ByteArray(0)).getOrThrow()) // clean hang-up
        for ((bytes, why) in listOf(hex("020000000001") + 0 to "version", hex("010100000001") + 0 to "type",
                hex("010000000000") to "zero size", hex("010000004001") to "too big", hex("0100000000ff") + 1 to "short")) {
            val e = read(bytes).exceptionOrNull()
            assertTrue(why, e is AdbFailure && e.reason == Reason.PAIRING_PROTOCOL)
        }
    }

    // ---- AES-GCM with the counter nonce

    @Test fun aesGcmRoundTripsWithTheCounterNonceAndRejectsAnythingElse() {
        val key = AdbPairing.aesKey(ByteArray(64) { it.toByte() })
        assertEquals(16, key.size)
        val plain = AdbPairing.peerInfo(0, "x".toByteArray())
        val sealed = AdbPairing.seal(key, 0, plain)
        assertEquals(8192 + 16, sealed.size)
        assertArrayEquals(plain, AdbPairing.open(key, 0, sealed))
        // another counter (nonce) or another key does not open it
        try { AdbPairing.open(key, 1, sealed); fail("counter 1 opened a counter-0 message") } catch (e: AEADBadTagException) { }
        try { AdbPairing.open(AdbPairing.aesKey(ByteArray(64)), 0, sealed); fail("another key opened it") } catch (e: AEADBadTagException) { }
        // the nonce of message n is n little-endian in the first 8 of 12 bytes
        assertArrayEquals(hex("050000000000000000000000"), com.fire17.parentcontrol.parent.logic.AdbWire.gcmNonce(5))
    }

    @Test fun thePairingKeyMatchesOpenSsl() {
        // HKDF-SHA256(ikm, no salt, "adb pairing_auth aes-128-gcm key") -> 16 bytes, computed independently with
        // `openssl kdf ... HKDF` (OpenSSL 4.1.0).
        assertArrayEquals(hex("2df5d17d545e9c85354419b49e1a2b3f"), AdbPairing.aesKey(ByteArray(64)))
        assertArrayEquals(hex("5e234c26fa41fb42e5d493b262c0def1"), AdbPairing.aesKey(ByteArray(64) { it.toByte() }))
    }

    @Test fun aesGcmIsStandardGcm() {
        // NIST GCM spec (McGrew & Viega), test case 2: key 0^128, IV 0^96, plaintext 0^128. Our nonce for counter 0 IS 0^96.
        val sealed = AdbPairing.seal(ByteArray(16), 0, ByteArray(16))
        assertArrayEquals(hex("0388dace60b6a392f328c2b971b2fe78" + "ab6e47d42cec13bdf53a67b21257bddf"), sealed)
    }

    // ---- transport: hello, TLS request, CNXN, and one stream per command, over pipes against an in-test device

    private class Pipe { val inp = PipedInputStream(1 shl 20); val out = PipedOutputStream(inp) }

    /** An in-test adbd after TLS: answers CNXN, then serves streams with [answer](service, input bytes). */
    private fun device(inp: InputStream, out: OutputStream, answer: (String, ByteArray) -> String?, opened: MutableList<String>) {
        AdbTransport.send(out, AdbTransport.A_CNXN, AdbTransport.A_VERSION, 1024 * 1024, "device::ro.product.name=test;".toByteArray())
        var remoteId = 100
        while (true) {
            val p = try { AdbTransport.read(inp) } catch (e: Exception) { return }
            if (p.cmd != AdbTransport.A_OPEN) continue
            val service = p.data.toString(Charsets.UTF_8).trimEnd('\u0000')
            opened += service
            val local = p.arg0
            val mine = remoteId++
            val reply = answer(service, ByteArray(0))
            if (reply == null) { AdbTransport.send(out, AdbTransport.A_CLSE, 0, local); continue }
            AdbTransport.send(out, AdbTransport.A_OKAY, mine, local)
            val received = ByteArrayOutputStream()
            val size = Regex("-S (\\d+)").find(service)?.groupValues?.get(1)?.toInt() ?: 0
            while (received.size() < size) {
                val w = AdbTransport.read(inp)
                assertEquals(AdbTransport.A_WRTE, w.cmd); assertEquals(local, w.arg0); assertEquals(mine, w.arg1)
                received.write(w.data)
                AdbTransport.send(out, AdbTransport.A_OKAY, mine, local)
            }
            val text = answer(service, received.toByteArray()) ?: ""
            AdbTransport.send(out, AdbTransport.A_WRTE, mine, local, text.toByteArray())
            val ok = AdbTransport.read(inp); assertEquals(AdbTransport.A_OKAY, ok.cmd)
            AdbTransport.send(out, AdbTransport.A_CLSE, mine, local)
            val cl = AdbTransport.read(inp); assertEquals(AdbTransport.A_CLSE, cl.cmd)
        }
    }

    private val carried = WatchApp("0.3.0-next", 3, null)
    private val apk = ByteArray(700_000) { (it % 251).toByte() }

    private fun flow(kind: String, installedLine: String, installReply: String, pkg: String? = WatchCommands.PACKAGE,
                     features: List<String> = listOf("android.hardware.type.watch")): Triple<WatchInstallFlow.Result, List<String>, ByteArray?> {
        val toDev = Pipe(); val toCli = Pipe()
        val opened = mutableListOf<String>()
        var gotApk: ByteArray? = null
        val pool = Executors.newSingleThreadExecutor()
        val dev = pool.submit {
            device(toDev.inp, toCli.out, { service, input ->
                when {
                    service == "exec:getprop ro.build.characteristics" -> kind
                    service.startsWith("exec:cmd package list packages") -> installedLine
                    service.startsWith("exec:cmd package install -S ") -> { if (input.isNotEmpty()) gotApk = input; installReply }
                    else -> null
                }
            }, opened)
        }
        val session = AdbTransport.afterTls(toCli.inp, toDev.out)
        val r = WatchInstallFlow.run(session, carried, pkg, features, apk.size.toLong(), { ByteArrayInputStream(apk) })
        toDev.out.close()
        dev.get(10, TimeUnit.SECONDS); pool.shutdownNow()
        return Triple(r, opened, gotApk)
    }

    @Test fun onAWatchTheCarriedFileIsStreamedWhole() {
        val (r, opened, got) = flow("nosdcard,watch", "package:${WatchCommands.PACKAGE} versionCode:2\n", "Success\n")
        assertEquals(WatchInstallFlow.Result.Installed("0.3.0-next"), r)
        assertEquals(listOf("exec:getprop ro.build.characteristics", WatchCommands.service(WatchCommands.Cmd.AskVersion), "exec:cmd package install -S 700000"), opened)
        assertArrayEquals(apk, got)
    }

    @Test fun aPhoneOrTabletGetsNothingInstalled() {
        for (kind in listOf("nosdcard", "tablet", "default", "", "smartwatch-ish")) {
            val (r, opened, got) = flow(kind, "", "Success")
            assertEquals(kind, WatchInstallFlow.Result.Failed(Reason.NOT_A_WATCH), r)
            assertEquals("only the kind was asked on '$kind'", listOf("exec:getprop ro.build.characteristics"), opened)
            assertEquals(null, got)
        }
    }

    @Test fun aFileThatIsNotOurWatchAppIsNeverSent() {
        val (r1, o1, _) = flow("watch", "", "Success", pkg = "com.example.other")
        assertEquals(Reason.NOTHING_CARRIED, (r1 as WatchInstallFlow.Result.Failed).reason)
        assertEquals(1, o1.size)
        val (r2, _, _) = flow("watch", "", "Success", features = emptyList())
        assertEquals(Reason.NOTHING_CARRIED, (r2 as WatchInstallFlow.Result.Failed).reason)
    }

    @Test fun sameVersionIsDoneAndNewerIsLeftAlone() {
        val (r1, o1, _) = flow("watch", "package:${WatchCommands.PACKAGE} versionCode:3", "Success")
        assertEquals(WatchInstallFlow.Result.AlreadyCurrent("0.3.0-next"), r1)
        assertEquals(2, o1.size)
        val (r2, o2, _) = flow("watch", "package:${WatchCommands.PACKAGE} versionCode:9", "Success")
        assertEquals(WatchInstallFlow.Result.Failed(Reason.NEWER_ON_WATCH), r2)
        assertEquals(2, o2.size)
    }

    @Test fun theWatchsOwnRefusalIsKeptForThePage() {
        val (r, _, _) = flow("watch", "", "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package com.fire17.parentcontrol.parent.next signatures do not match]")
        assertEquals(WatchInstallFlow.Result.Failed(Reason.INSTALL_REFUSED, "INSTALL_FAILED_UPDATE_INCOMPATIBLE"), r)
    }

    @Test fun aRefusedStreamNamesTheCommand() {
        val toDev = Pipe(); val toCli = Pipe()
        val pool = Executors.newSingleThreadExecutor()
        pool.submit { device(toDev.inp, toCli.out, { _, _ -> null }, mutableListOf()) }
        val session = AdbTransport.afterTls(toCli.inp, toDev.out)
        val e = runCatching { session.run(WatchCommands.Cmd.AskKind, null) }.exceptionOrNull()
        assertEquals(Reason.COMMAND_REFUSED, (e as AdbFailure).reason)
        assertEquals("kind", e.detail)
        toDev.out.close(); pool.shutdownNow()
    }

    @Test fun helloAsksForTlsAndAnAuthAfterTlsMeansOurKeyIsRefused() {
        // before TLS: we send CNXN, the device answers STLS, we answer STLS
        val toDev = Pipe(); val toCli = Pipe()
        AdbTransport.send(toCli.out, AdbTransport.A_STLS, AdbTransport.STLS_VERSION, 0)
        AdbTransport.hello(toCli.inp, toDev.out)
        val cnxn = AdbTransport.read(toDev.inp)
        assertEquals(AdbTransport.A_CNXN, cnxn.cmd); assertEquals(0x01000001, cnxn.arg0)
        assertArrayEquals("host::\u0000".toByteArray(), cnxn.data)
        val stls = AdbTransport.read(toDev.inp)
        assertEquals(AdbTransport.A_STLS, stls.cmd); assertEquals(0x01000000, stls.arg0)
        // a device that answers CNXN instead of STLS is not wireless debugging over TLS
        val p2 = Pipe(); val sink = Pipe()
        AdbTransport.send(p2.out, AdbTransport.A_CNXN, 0, 0)
        assertEquals(Reason.TLS_FAILED, (runCatching { AdbTransport.hello(p2.inp, sink.out) }.exceptionOrNull() as AdbFailure).reason)
        // after TLS: AUTH, or a hang-up, means the watch does not accept our key
        val p3 = Pipe(); AdbTransport.send(p3.out, AdbTransport.A_AUTH, 1, 0, ByteArray(20))
        assertEquals(Reason.KEY_REFUSED, (runCatching { AdbTransport.afterTls(p3.inp, sink.out) }.exceptionOrNull() as AdbFailure).reason)
        val p4 = Pipe(); p4.out.close()
        assertEquals(Reason.KEY_REFUSED, (runCatching { AdbTransport.afterTls(p4.inp, sink.out) }.exceptionOrNull() as AdbFailure).reason)
    }

    @Test fun aTransportMessageIsByteExact() {
        val m = com.fire17.parentcontrol.parent.logic.AdbWire.message(AdbTransport.A_OPEN, 1, 0, "ab\u0000".toByteArray())
        assertArrayEquals(hex("4f50454e" + "01000000" + "00000000" + "03000000" + "c3000000" + "b0afbab1") + "ab\u0000".toByteArray(), m)
        assertEquals(AdbTransport.A_OPEN, ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN).int)
    }
}
