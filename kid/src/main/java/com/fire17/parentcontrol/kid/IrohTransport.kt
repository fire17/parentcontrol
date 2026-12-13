package com.fire17.parentcontrol.kid

import android.content.Context
import android.util.Base64
import com.fire17.parentcontrol.core.Frames
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.kid.logic.Addrs
import com.fire17.parentcontrol.kid.logic.FrameWire
import com.fire17.parentcontrol.kid.logic.Transport
import computer.iroh.Endpoint
import computer.iroh.EndpointOptions
import computer.iroh.LogLevel
import computer.iroh.SecretKey
import computer.iroh.presetN0
import computer.iroh.setLogLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * iroh implementation of [Transport] (DESIGN D3/D4): the kid phone listens on ALPN `pcontrol/1`
 * with a stable secret key. Call shapes copied from probe/Main.kt (ran) and a sibling app Link.kt.
 *
 * The preset / relay choice is THIS one line: `presetN0()` (DESIGN iroh facts, option 1).
 *
 * Privacy: the node id and addresses are never logged (nothing in this class logs at all).
 */
class IrohTransport(private val ctx: Context) : Transport {
    @Volatile private var endpoint: Endpoint? = null
    @Volatile private var nodeId: String? = null

    override fun ownNodeId(): String? = nodeId

    override fun ownAddr(): KidAddr? = try {
        endpoint?.addr()?.let { a -> Addrs.safe(a.relayUrl(), a.directAddresses()) }
    } catch (e: Throwable) {
        null
    }

    override suspend fun listen(
        admit: (remoteId: String) -> (() -> Unit)?,
        onSession: suspend (remoteId: String, wire: FrameWire) -> Unit,
    ) {
        while (true) {
            try {
                val key = loadOrCreateKey()
                // The library's own WARN lines carry peer IP addresses (seen in the probe output);
                // on Android they would land in logcat. Our rule is that nothing is logged: OFF, ONCE per process
                // (IrohLogOnce explains why a second call broke every re-bind).
                IrohLogOnce.off { setLogLevel(LogLevel.OFF) }
                val ep = Endpoint.bind(EndpointOptions(preset = presetN0(), secretKey = key, alpns = listOf(ALPN)))
                endpoint = ep
                nodeId = ep.id().toString()
                try {
                    acceptLoop(ep, admit, onSession)
                } finally {
                    endpoint = null
                    try { withTimeoutOrNull(5_000) { ep.shutdown() } } catch (t: Throwable) { /* best effort */ }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // bind / accept failed (no network, native error): retry. Nothing logged (ids are secrets).
            }
            delay(3_000)
        }
    }

    private suspend fun acceptLoop(
        ep: Endpoint,
        admit: (String) -> (() -> Unit)?,
        onSession: suspend (String, FrameWire) -> Unit,
    ) = coroutineScope {
        while (isActive) {
            val inc = try { ep.acceptNext() } catch (e: CancellationException) { throw e } catch (t: Throwable) { return@coroutineScope } ?: return@coroutineScope
            launch {
                var release: (() -> Unit)? = null
                try {
                    val accepting = withTimeoutOrNull(HANDSHAKE_MS) { inc.accept() } ?: return@launch
                    if (!accepting.alpn().contentEquals(ALPN)) return@launch
                    val conn = withTimeoutOrNull(HANDSHAKE_MS) { accepting.connect() } ?: return@launch
                    try {
                        val remote = conn.remoteId().toString() // authenticated by the transport (DESIGN D5)
                        release = admit(remote) ?: return@launch // over the cap: nothing read
                        val bi = withTimeoutOrNull(HANDSHAKE_MS) { conn.acceptBi() } ?: return@launch
                        val recv = bi.recv()
                        val send = bi.send()
                        onSession(remote, object : FrameWire {
                            override suspend fun readExact(n: Int): ByteArray = recv.readExact(n.toUInt())
                            override suspend fun write(bytes: ByteArray) = send.writeAll(bytes)
                        })
                        try { withTimeoutOrNull(2_000) { send.finish() } } catch (t: Throwable) { /* peer gone */ }
                    } finally {
                        try { conn.close(0, "bye".toByteArray()) } catch (t: Throwable) { /* already closed */ }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // session ended (peer gone / reset / malformed). Nothing logged.
                } finally {
                    release?.invoke()
                }
            }
        }
    }

    /** Stable identity across restarts, in app-private storage (a sibling app Identity.kt pattern). */
    private fun loadOrCreateKey(): ByteArray {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(K_SECRET, null)?.let { stored ->
            try {
                val bytes = Base64.decode(stored, Base64.NO_WRAP)
                SecretKey.fromBytes(bytes) // validates
                return bytes
            } catch (t: Throwable) { /* regenerate below */ }
        }
        val generated = SecretKey.generate().toBytes()
        prefs.edit().putString(K_SECRET, Base64.encodeToString(generated, Base64.NO_WRAP)).commit()
        return generated
    }

    companion object {
        val ALPN: ByteArray = Frames.ALPN.toByteArray(Charsets.UTF_8)
        private const val PREFS = "kid.identity"
        private const val K_SECRET = "secretKey"
        private const val HANDSHAKE_MS = 15_000L
    }
}

/**
 * iroh's logging switched OFF exactly once per process (the parent app's "no internet" fix, same bug here).
 *
 * iroh-ffi's `setLogLevel` installs a GLOBAL tracing subscriber with tracing-subscriber's `init()`, which panics when one
 * is already set (iroh-ffi v1.1.0 src/lib.rs `set_log_level`); through uniffi that is an exception in Kotlin. The listen
 * loop above called it before EVERY bind, inside the try that retries: after the first endpoint ended (a network change),
 * every later bind attempt failed at this call, so the kid phone stopped answering the parent until the app restarted.
 * Now: once, guarded, and its failure never stops a bind. Nothing else changes: not what the child sees, not what is sent.
 */
internal object IrohLogOnce {
    @Volatile private var done = false

    @Synchronized
    fun off(set: () -> Unit) {
        if (done) return
        try { set() } catch (e: Throwable) { /* already set by an earlier init in this process */ }
        done = true
    }

    internal fun resetForTest() { done = false }
}
