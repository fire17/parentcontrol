package com.fire17.parentcontrol.parent.net

import com.fire17.parentcontrol.core.Frames
import computer.iroh.BiStream
import computer.iroh.Connection
import computer.iroh.Endpoint
import computer.iroh.EndpointAddr
import computer.iroh.EndpointId
import computer.iroh.EndpointOptions
import computer.iroh.RecvStream
import computer.iroh.SendStream
import computer.iroh.presetN0
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [Transport] over iroh (DESIGN D3/D4). Call shapes copied from the probe that ran
 * (`probe/src/main/kotlin/Main.kt`): bind with `presetN0()` (dial by id alone needs it on BOTH
 * sides), dial `EndpointAddr(id, relay?, direct)`, check `Connection.remoteId()`.
 *
 * - The endpoint is bound once, lazily, with this phone's stable secret key ([secretKey]): every
 *   kid pinned the id derived from it. The parent only dials, so it registers no ALPN to accept.
 * - One connection per action ([open]); the kid closes idle sessions after 120 s, so nothing here
 *   keeps a connection open between actions.
 * - The kid's id and addresses are secrets: no log line, exception message or cause carries them.
 *
 * To move to our own relay (DESIGN iroh option 2/3) only [bindEndpoint] changes.
 */
class IrohTransport(
    private val secretKey: () -> ByteArray,
    private val connectTimeoutMs: Long = 20_000,
    private val onlineTimeoutMs: Long = 10_000,
    /** Does the phone have a validated internet connection now? (ConnectivityManager; null = unknown). */
    private val hasNetwork: () -> Boolean? = { null },
    /** Told about every endpoint start: (ok, exception class or null, hasNetwork). For the diag ring; never a message. */
    private val onStart: (Boolean, String?, Boolean?) -> Unit = { _, _, _ -> },
) : Transport {
    private val bindLock = Mutex()
    @Volatile private var endpoint: Endpoint? = null

    override suspend fun localId(): String = ensureEndpoint().id().toString()

    override suspend fun open(target: DialTarget): KidLink {
        val ep = ensureEndpoint()
        val expected = try {
            EndpointId.fromString(target.nodeId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Not an id iroh can dial (should have been rejected at pairing).
            throw TransportException(TransportException.Kind.UNREACHABLE)
        }
        val addr = EndpointAddr(expected, target.addr.relayUrl, target.addr.directAddresses)
        var dialed: Connection? = null
        try {
            dialed = withTimeoutOrNull(connectTimeoutMs) { ep.connect(addr, Frames.ALPN.toByteArray()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            dialed = null // IrohException etc.: its message may name the peer, so it is dropped here
        }
        val conn: Connection = dialed ?: throw TransportException(TransportException.Kind.UNREACHABLE)

        // D5 on the parent side: the phone that answered must BE the paired kid phone.
        val remote = try { conn.remoteId() } catch (e: Throwable) { null }
        val same = remote != null && (remote == expected || remote.toString().equals(target.nodeId, ignoreCase = true))
        if (!same) {
            closeQuietly(conn)
            throw TransportException(TransportException.Kind.WRONG_PEER)
        }
        var opened: BiStream? = null
        try {
            opened = withTimeoutOrNull(connectTimeoutMs) { conn.openBi() }
        } catch (e: CancellationException) {
            closeQuietly(conn)
            throw e
        } catch (e: Throwable) {
            opened = null
        }
        val bi: BiStream = opened ?: run {
            closeQuietly(conn)
            throw TransportException(TransportException.Kind.BROKEN)
        }
        return FramedLink(IrohStream(conn, bi.send(), bi.recv()))
    }

    /** Stops the endpoint (app shutdown / tests). */
    suspend fun shutdown() {
        bindLock.withLock {
            val ep = endpoint ?: return
            endpoint = null
            try { withTimeoutOrNull(5_000) { ep.shutdown() } } catch (e: Throwable) { }
        }
    }

    private suspend fun ensureEndpoint(): Endpoint {
        endpoint?.takeUnless { it.isClosed() }?.let { return it }
        return bindLock.withLock {
            endpoint?.takeUnless { it.isClosed() }?.let { return@withLock it }
            val ep = try {
                bindEndpoint()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // "No internet" ONLY when the phone really has none; a bind that fails with a network is START_FAILED.
                val net = try { hasNetwork() } catch (x: Throwable) { null }
                try { onStart(false, e.javaClass.simpleName, net) } catch (x: Throwable) { }
                throw TransportException(if (net == false) TransportException.Kind.OFFLINE else TransportException.Kind.START_FAILED)
            }
            try { onStart(true, null, null) } catch (x: Throwable) { }
            // Wait (bounded) for a home relay so the first dial can go through it. If it times out
            // we still try: a direct path or discovery may work.
            try { withTimeoutOrNull(onlineTimeoutMs) { ep.online() } } catch (e: CancellationException) { throw e } catch (e: Throwable) { }
            endpoint = ep
            ep
        }
    }

    private suspend fun bindEndpoint(): Endpoint {
        // WARN lines carry peer IP addresses; logcat is readable by bug reports. ONCE per process (IrohLog explains why).
        IrohLog.offOnce()
        return Endpoint.bind(EndpointOptions(preset = presetN0(), secretKey = secretKey()))
    }

    private fun closeQuietly(c: Connection) {
        try { c.close(0, ByteArray(0)) } catch (e: Throwable) { }
    }

    private class IrohStream(
        private val conn: Connection,
        private val send: SendStream,
        private val recv: RecvStream,
    ) : ByteStream {
        override suspend fun readExact(n: Int): ByteArray = recv.readExact(n.toUInt())
        override suspend fun writeAll(bytes: ByteArray) = send.writeAll(bytes)
        override fun close() {
            try { conn.close(0, ByteArray(0)) } catch (e: Throwable) { }
        }
    }
}
