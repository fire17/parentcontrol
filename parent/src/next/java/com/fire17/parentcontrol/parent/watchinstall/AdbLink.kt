package com.fire17.parentcontrol.parent.watchinstall

import android.net.ssl.SSLSockets
import android.os.Build
import androidx.annotation.RequiresApi
import com.fire17.parentcontrol.parent.logic.AdbWire
import com.fire17.parentcontrol.parent.logic.WatchCommands
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import io.github.dinbtechit.spake2.Spake2Context
import io.github.dinbtechit.spake2.Spake2Role
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/*
 * -Pnext only. The phone's tiny ADB client for ONE job: put the carried watch app on the paired watch (wireless
 * debugging). Written for this app instead of a library (no maintained one is on Maven Central); the wire formats follow
 * AOSP adb (pairing: adb/pairing_auth + pairing_connection; transport: adb/protocol.txt, STLS) as read in libadb-android
 * (Apache-2.0 option), used as a reference only. SPAKE2 is io.github.dinbtechit:spake2-boringssl (Apache-2.0).
 *
 * What it can do, and nothing else:
 *  - [pair]: TLS 1.3 to the pairing port, SPAKE2 with the 6-digit code, swap public keys. Returns the watch's GUID.
 *  - [Session.run]: open ONE stream for a [WatchCommands.Cmd] (the version question or the install) and read its reply.
 * Streams are opened ONLY via WatchCommands.service(cmd): there is no String-taking open. No shell, no sync, no push.
 * Nothing here logs; errors leave as a [Reason] (never the exception text: it may hold an address).
 *
 * The key: an RSA-2048 key in the Android Keystore (AdbKey), non-exportable. TLS client auth signs with it in place.
 */

/** A failure with a plain [reason]; the message is never shown or logged. */
class AdbFailure(val reason: Reason) : Exception(reason.name)

@RequiresApi(Build.VERSION_CODES.S)
internal object AdbLink {
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val INSTALL_TIMEOUT_MS = 180_000

    // ---- pairing (adb pairing_connection.cpp)
    private const val PAIR_HEADER_VERSION: Byte = 1
    private const val PAIR_SPAKE2_MSG: Byte = 0
    private const val PAIR_PEER_INFO: Byte = 1
    private const val PEER_INFO_SIZE = 1 shl 13
    private const val PEER_RSA_PUB_KEY: Byte = 0
    private const val EXPORT_LABEL = "adb-label\u0000"
    private const val EXPORT_SIZE = 64
    private val CLIENT_NAME = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
    private val SERVER_NAME = "adb pair server\u0000".toByteArray(Charsets.UTF_8)
    private val HKDF_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)

    /** The name this phone shows under the watch's "Paired devices". */
    const val DEVICE_NAME = "parentcontrol"

    /**
     * Pairs with the watch's "Pair new device" screen at [host]:[port] using [code]. Returns the watch's GUID (its
     * `_adb-tls-connect._tcp` service name), or "" when the watch sent none. Throws [AdbFailure].
     */
    fun pair(host: String, port: Int, code: String, key: AdbKey.Loaded): String {
        val ssl = tls(host, port, key)
        try {
            val exported = SSLSockets.exportKeyingMaterial(ssl, EXPORT_LABEL, null, EXPORT_SIZE)
                ?: throw AdbFailure(Reason.CONNECTION_LOST)
            val password = code.toByteArray(Charsets.UTF_8) + exported
            val spake = Spake2Context(Spake2Role.ALICE, CLIENT_NAME, SERVER_NAME)
            val ourMsg = spake.generateMessage(password)
            password.fill(0)
            val out = DataOutputStream(ssl.outputStream)
            val inp = DataInputStream(ssl.inputStream)
            writePairPacket(out, PAIR_SPAKE2_MSG, ourMsg)
            val theirMsg = readPairPacket(inp, PAIR_SPAKE2_MSG)
            val shared = try { spake.processMessage(theirMsg) } catch (e: IllegalArgumentException) { throw AdbFailure(Reason.WRONG_CODE) }
            val aesKey = AdbWire.hkdfSha256(shared, HKDF_INFO, 16)
            shared.fill(0)
            // Our peer info: type 0 + "<base64 adb public key> <name>\0", padded to 8192 bytes, AES-128-GCM, nonce = counter 0.
            val info = ByteArray(PEER_INFO_SIZE)
            info[0] = PEER_RSA_PUB_KEY
            val pub = AdbKey.adbPublicKey(key.publicKey, DEVICE_NAME)
            System.arraycopy(pub, 0, info, 1, minOf(pub.size, PEER_INFO_SIZE - 1))
            writePairPacket(out, PAIR_PEER_INFO, gcm(Cipher.ENCRYPT_MODE, aesKey, 0, info))
            val theirs = try {
                gcm(Cipher.DECRYPT_MODE, aesKey, 0, readPairPacket(inp, PAIR_PEER_INFO))
            } catch (e: javax.crypto.AEADBadTagException) {
                // A different code gives a different key: the watch's peer info does not decrypt.
                throw AdbFailure(Reason.WRONG_CODE)
            }
            aesKey.fill(0)
            return AdbWire.guidFrom(theirs)
        } catch (e: AdbFailure) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AdbFailure(Reason.CONNECTION_LOST)
        } catch (e: IOException) {
            // The watch closes the connection on a wrong code (its side fails the SPAKE2 / GCM check first).
            throw AdbFailure(Reason.WRONG_CODE)
        } finally {
            try { ssl.close() } catch (e: Exception) { }
        }
    }

    // ---- transport (adb protocol.txt)
    private const val A_CNXN = 0x4e584e43
    private const val A_STLS = 0x534c5453
    private const val A_AUTH = 0x48545541
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257
    private const val A_VERSION = 0x01000001
    private const val STLS_VERSION = 0x01000000
    private const val OUR_MAX_DATA = 256 * 1024
    private val HOST_BANNER = "host::\u0000".toByteArray(Charsets.UTF_8)

    private class Packet(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    /** One connection to the paired watch, after CNXN. Use [run] for each command; [close] when done. */
    class Session internal constructor(private val socket: Socket, private val inp: InputStream, private val out: OutputStream, private val maxData: Int) : AutoCloseable {
        private var nextLocalId = 1

        /**
         * Runs ONE [cmd] on the watch and returns its whole output as text. For [WatchCommands.Cmd.Install], [apk]
         * supplies exactly [WatchCommands.Cmd.Install.sizeBytes] bytes, streamed into the command's input.
         */
        fun run(cmd: WatchCommands.Cmd, apk: InputStream? = null): String {
            val service = WatchCommands.service(cmd)
            val local = nextLocalId++
            send(out, A_OPEN, local, 0, (service + "\u0000").toByteArray(Charsets.UTF_8))
            var remote = 0
            val reply = ByteArrayOutputStream()
            // Wait for OKAY (or CLSE = refused).
            while (remote == 0) {
                val p = read(inp)
                when {
                    p.cmd == A_OKAY && p.arg1 == local -> remote = p.arg0
                    p.cmd == A_CLSE && p.arg1 == local -> throw AdbFailure(Reason.REFUSED_ON_WATCH)
                }
            }
            if (cmd is WatchCommands.Cmd.Install) {
                val src = apk ?: throw AdbFailure(Reason.OTHER)
                socket.soTimeout = INSTALL_TIMEOUT_MS
                var left = cmd.sizeBytes
                val buf = ByteArray(minOf(maxData, OUR_MAX_DATA))
                while (left > 0) {
                    val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw AdbFailure(Reason.OTHER)
                    send(out, A_WRTE, local, remote, buf.copyOf(n))
                    left -= n
                    // One write in flight: wait for its OKAY, keeping any output that arrives meanwhile.
                    while (true) {
                        val p = read(inp)
                        if (p.arg1 != local) continue
                        if (p.cmd == A_OKAY) break
                        if (p.cmd == A_WRTE) { reply.write(p.data); send(out, A_OKAY, local, remote, ByteArray(0)) }
                        if (p.cmd == A_CLSE) return reply.toString(Charsets.UTF_8.name())
                    }
                }
            }
            // Read the reply until the watch closes the stream.
            while (true) {
                val p = read(inp)
                if (p.arg1 != local) continue
                when (p.cmd) {
                    A_WRTE -> { if (reply.size() < 64 * 1024) reply.write(p.data); send(out, A_OKAY, local, remote, ByteArray(0)) }
                    A_CLSE -> { send(out, A_CLSE, local, remote, ByteArray(0)); return reply.toString(Charsets.UTF_8.name()) }
                }
            }
        }

        override fun close() { try { socket.close() } catch (e: Exception) { } }
    }

    /** Connects to the paired watch's wireless-debugging port. Throws [AdbFailure]. */
    fun connect(host: String, port: Int, key: AdbKey.Loaded): Session {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            plain.soTimeout = READ_TIMEOUT_MS
            plain.tcpNoDelay = true
            send(plain.outputStream, A_CNXN, A_VERSION, OUR_MAX_DATA, HOST_BANNER)
            // Wireless debugging always asks for TLS first.
            val first = read(plain.inputStream)
            if (first.cmd != A_STLS) throw AdbFailure(Reason.CONNECTION_LOST)
            send(plain.outputStream, A_STLS, STLS_VERSION, 0, ByteArray(0))
            val ssl = context(key).socketFactory.createSocket(plain, host, port, true) as SSLSocket
            ssl.enabledProtocols = arrayOf("TLSv1.3")
            try { ssl.startHandshake() } catch (e: IOException) {
                // adbd refuses the handshake when it does not know our key (unpaired, or removed on the watch).
                throw AdbFailure(Reason.NOT_PAIRED_ANY_MORE)
            }
            ssl.soTimeout = READ_TIMEOUT_MS
            val inp = ssl.inputStream
            val out = ssl.outputStream
            while (true) {
                val p = read(inp)
                when (p.cmd) {
                    A_CNXN -> return Session(ssl, inp, out, p.arg1.coerceIn(4096, OUR_MAX_DATA))
                    A_AUTH -> throw AdbFailure(Reason.NOT_PAIRED_ANY_MORE)
                }
            }
        } catch (e: AdbFailure) {
            try { plain.close() } catch (x: Exception) { }
            throw e
        } catch (e: java.net.ConnectException) {
            try { plain.close() } catch (x: Exception) { }
            throw AdbFailure(Reason.WATCH_NOT_FOUND)
        } catch (e: SocketTimeoutException) {
            try { plain.close() } catch (x: Exception) { }
            throw AdbFailure(Reason.WATCH_NOT_FOUND)
        } catch (e: IOException) {
            try { plain.close() } catch (x: Exception) { }
            throw AdbFailure(Reason.CONNECTION_LOST)
        }
    }

    private fun send(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, data: ByteArray) {
        out.write(AdbWire.message(cmd, arg0, arg1, data))
        out.flush()
    }

    private fun read(inp: InputStream): Packet {
        val h = readFully(inp, 24)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int; b.int; val magic = b.int
        if (magic != cmd.inv() || len < 0 || len > 1024 * 1024) throw AdbFailure(Reason.CONNECTION_LOST)
        return Packet(cmd, a0, a1, if (len == 0) ByteArray(0) else readFully(inp, len))
    }

    private fun readFully(inp: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = inp.read(buf, got, n - got)
            if (r < 0) throw AdbFailure(Reason.CONNECTION_LOST)
            got += r
        }
        return buf
    }

    // ---- TLS with our Keystore key; the watch's certificate is self-signed (adb pins by pairing, not by CA).

    private fun context(key: AdbKey.Loaded): SSLContext {
        val km = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(AdbKey.ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = AdbKey.ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = null
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = null
            override fun getCertificateChain(alias: String?) = arrayOf(key.certificate)
            override fun getPrivateKey(alias: String?): PrivateKey = key.privateKey
        }
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        return SSLContext.getInstance("TLSv1.3").apply { init(arrayOf(km), arrayOf(tm), null) }
    }

    private fun tls(host: String, port: Int, key: AdbKey.Loaded): SSLSocket {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            plain.soTimeout = READ_TIMEOUT_MS
            plain.tcpNoDelay = true
            val ssl = context(key).socketFactory.createSocket(plain, host, port, true) as SSLSocket
            ssl.enabledProtocols = arrayOf("TLSv1.3")
            ssl.startHandshake()
            return ssl
        } catch (e: java.net.ConnectException) {
            try { plain.close() } catch (x: Exception) { }
            throw AdbFailure(Reason.PAIRING_NOT_FOUND)
        } catch (e: SocketTimeoutException) {
            try { plain.close() } catch (x: Exception) { }
            throw AdbFailure(Reason.PAIRING_NOT_FOUND)
        } catch (e: IOException) {
            try { plain.close() } catch (x: Exception) { }
            throw AdbFailure(Reason.CONNECTION_LOST)
        }
    }

    // ---- pairing helpers

    private fun writePairPacket(out: DataOutputStream, type: Byte, payload: ByteArray) {
        out.write(AdbWire.pairHeader(type, payload.size)); out.write(payload); out.flush()
    }

    private fun readPairPacket(inp: DataInputStream, expected: Byte): ByteArray {
        val h = ByteArray(6).also { inp.readFully(it) }
        val b = ByteBuffer.wrap(h).order(ByteOrder.BIG_ENDIAN)
        val version = b.get(); val type = b.get(); val size = b.int
        if (version != PAIR_HEADER_VERSION || type != expected || size <= 0 || size > 2 * PEER_INFO_SIZE) throw AdbFailure(Reason.WRONG_CODE)
        return ByteArray(size).also { inp.readFully(it) }
    }

    /** AES-128-GCM with a 12-byte nonce = the 64-bit little-endian message counter (adb pairing_auth). */
    private fun gcm(mode: Int, key: ByteArray, counter: Long, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, AdbWire.gcmNonce(counter)))
        return c.doFinal(data)
    }
}
