package com.fire17.parentcontrol.parent.watchinstall

import android.net.ssl.SSLSockets
import android.os.Build
import androidx.annotation.RequiresApi
import com.fire17.parentcontrol.parent.adb.spake2.Spake2Context
import com.fire17.parentcontrol.parent.adb.spake2.Spake2Role
import com.fire17.parentcontrol.parent.logic.AdbFailure
import com.fire17.parentcontrol.parent.logic.AdbPairing
import com.fire17.parentcontrol.parent.logic.AdbTransport
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/*
 * -Pnext only. The SOCKET and TLS part of the phone's tiny ADB client (b-watchinstall). Everything above the socket is
 * pure and tested in logic/: AdbPairing (the pairing exchange), AdbTransport (the transport + the only stream opener),
 * WatchInstallFlow (what runs on the watch, in which order). SPAKE2 is the vendored BoringSSL-compatible copy in adb/spake2.
 *
 * TLS 1.3 is the platform's (Conscrypt); the pairing secret comes from SSLSockets.exportKeyingMaterial (API 31). Our
 * client certificate is the Keystore key's own self-signed one (AdbKey): non-exportable. The watch's certificate is
 * self-signed too; adb trusts by pairing (the public key swapped inside the code-protected exchange), not by a CA.
 *
 * Every failure leaves as an AdbFailure naming the STEP (WatchInstall.Reason). The client-certificate step is told apart:
 * when Conscrypt took our Keystore key and the handshake then failed with an error raised on THIS phone, that is
 * CLIENT_KEY_FAILED (the Keystore key could not sign); a failure from the watch after our certificate is KEY_REFUSED.
 * Nothing here logs; exception texts are never shown (they may hold an address), only a fixed word or a class name.
 */

@RequiresApi(Build.VERSION_CODES.S)
internal object AdbLink {
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val INSTALL_TIMEOUT_MS = 180_000

    /** The name this phone shows under the watch's "Paired devices". */
    const val DEVICE_NAME = "parentcontrol"

    /** Pairs with the watch's "Pair new device" screen. Returns the watch's GUID. Throws [AdbFailure]. */
    fun pair(host: String, port: Int, code: String, key: AdbKey.Loaded): String {
        val plain = open(host, port, Reason.PAIRING_NOT_FOUND)
        val ssl = handshake(plain, host, port, KeyProbe(key), pairing = true)
        try {
            val exported = try { SSLSockets.exportKeyingMaterial(ssl, AdbPairing.EXPORT_LABEL, null, AdbPairing.EXPORT_SIZE) } catch (e: Exception) { null }
                ?: throw AdbFailure(Reason.TLS_FAILED, "no keying material")
            val password = AdbPairing.password(code, exported)
            val spake = Spake2Context(Spake2Role.ALICE, AdbPairing.CLIENT_NAME, AdbPairing.SERVER_NAME)
            val adapter = object : AdbPairing.Spake {
                override fun generate(password: ByteArray) = spake.generateMessage(password)
                override fun process(theirs: ByteArray) = spake.processMessage(theirs)
            }
            try {
                return AdbPairing.client(ssl.inputStream, ssl.outputStream, adapter, password, AdbKey.adbPublicKey(key.publicKey, DEVICE_NAME))
            } finally {
                password.fill(0)
            }
        } catch (e: AdbFailure) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AdbFailure(Reason.CONNECTION_LOST, "timeout while pairing")
        } catch (e: IOException) {
            throw AdbFailure(Reason.CONNECTION_LOST, "while pairing")
        } finally {
            close(ssl)
        }
    }

    /** A connection to the paired watch: [session] runs the commands; close it when done. */
    class Connection(private val socket: Socket, val session: AdbTransport.Session) : AutoCloseable {
        /** Installing can take a while on a watch: a longer read time-out for that step. */
        fun longWait() { try { socket.soTimeout = INSTALL_TIMEOUT_MS } catch (e: Exception) { } }
        override fun close() { try { socket.close() } catch (e: Exception) { } }
    }

    /** Connects to the paired watch's wireless-debugging port. Throws [AdbFailure]. */
    fun connect(host: String, port: Int, key: AdbKey.Loaded): Connection {
        val plain = open(host, port, Reason.WATCH_NOT_FOUND)
        try {
            AdbTransport.hello(plain.inputStream, plain.outputStream)
        } catch (e: AdbFailure) {
            close(plain); throw e
        } catch (e: IOException) {
            close(plain); throw AdbFailure(Reason.CONNECTION_LOST, "before TLS")
        }
        val ssl = handshake(plain, host, port, KeyProbe(key), pairing = false)
        return try {
            Connection(ssl, AdbTransport.afterTls(ssl.inputStream, ssl.outputStream))
        } catch (e: AdbFailure) {
            close(ssl); throw e
        } catch (e: IOException) {
            close(ssl); throw AdbFailure(Reason.KEY_REFUSED, "closed after TLS")
        }
    }

    private fun open(host: String, port: Int, notFound: Reason): Socket {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            s.soTimeout = READ_TIMEOUT_MS
            s.tcpNoDelay = true
            return s
        } catch (e: IOException) {
            close(s)
            throw when (e) {
                is ConnectException, is SocketTimeoutException, is NoRouteToHostException -> AdbFailure(notFound)
                else -> AdbFailure(notFound, "network")
            }
        }
    }

    /** TLS 1.3 over [plain]; names the step that failed. */
    private fun handshake(plain: Socket, host: String, port: Int, probe: KeyProbe, pairing: Boolean): SSLSocket {
        val ssl = try {
            (context(probe).socketFactory.createSocket(plain, host, port, true) as SSLSocket).also { it.enabledProtocols = arrayOf("TLSv1.3") }
        } catch (e: Exception) {
            close(plain); throw AdbFailure(Reason.TLS_FAILED, "no TLS 1.3 here")
        }
        try {
            ssl.startHandshake()
            ssl.soTimeout = READ_TIMEOUT_MS
            return ssl
        } catch (e: Exception) {
            close(ssl)
            throw when {
                probe.keyHandedOut && causedLocally(e) -> AdbFailure(Reason.CLIENT_KEY_FAILED, e.javaClass.simpleName)
                probe.keyHandedOut && !pairing -> AdbFailure(Reason.KEY_REFUSED, "TLS alert")
                e is SocketTimeoutException -> AdbFailure(Reason.CONNECTION_LOST, "timeout in TLS")
                else -> AdbFailure(Reason.TLS_FAILED, if (probe.keyHandedOut) "after our certificate" else "before our certificate")
            }
        }
    }

    /** A failure raised on this phone (a signing / key error) rather than an alert or a hang-up from the watch. */
    private fun causedLocally(e: Throwable): Boolean {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth++ < 10) {
            if (t is java.security.GeneralSecurityException && t !is javax.net.ssl.SSLException) return true
            if (t is java.security.ProviderException || t is IllegalStateException) return true
            val n = t.javaClass.name
            if (n.contains("keystore", ignoreCase = true)) return true
            t = t.cause
        }
        return false
    }

    /** Hands Conscrypt our Keystore key and remembers that it did (so a later failure can be placed). */
    private class KeyProbe(val key: AdbKey.Loaded) {
        @Volatile var keyHandedOut = false
    }

    private fun context(probe: KeyProbe): SSLContext {
        val km = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(AdbKey.ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String = AdbKey.ALIAS
            override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: javax.net.ssl.SSLEngine?): String = AdbKey.ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
            override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(probe.key.certificate)
            override fun getPrivateKey(alias: String?): PrivateKey { probe.keyHandedOut = true; return probe.key.privateKey }
        }
        // NO CERTIFICATE PINNING, on purpose (do not "fix"): adbd makes a fresh random TLS key each time it starts
        // (AOSP packages/modules/adb daemon/auth.cpp, adbd_auth_tls_handshake: "Generate a random RSA key to feed into the
        // X509 certificate", kept only in memory), i.e. after every wireless-debugging toggle and reboot, so a pin would
        // refuse the real watch. Pairing is authenticated by the 6-digit code (SPAKE2 over the exported TLS secret). What
        // ties a later connect to the paired watch: we connect only to the mDNS service named with the GUID learnt at
        // pairing, and adbd completes TLS only for a client key it stored at pairing. An impostor gets at most the public
        // APK and the getprop question; nothing it answers is ever run (only parsed, WatchInstallFlow).
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        return SSLContext.getInstance("TLSv1.3").apply { init(arrayOf(km), arrayOf(tm), null) }
    }

    private fun close(s: Socket) { try { s.close() } catch (e: Exception) { } }
}
