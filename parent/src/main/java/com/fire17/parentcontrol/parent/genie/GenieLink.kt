package com.fire17.parentcontrol.parent.genie

import android.content.Context
import android.os.Build
import computer.iroh.Endpoint
import computer.iroh.EndpointOptions
import computer.iroh.presetN0
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * The parent phone's end of the link to its ONE Genie: Storage Genie's Link.kt (proven on a real phone)
 * on this app's own ALPN, with SG's frame codec and auth unchanged and the command body replaced by
 * [GenieRouter]. Wire spec: genie/PROTOCOL.md.
 *
 * ENDPOINT: its OWN iroh endpoint, bound with the Genie key ([GenieBinding.secretKey]) and ONLY this ALPN.
 * The parent's kid transport (net/IrohTransport) is a dial-only endpoint with the vault key and no ALPN;
 * it is not touched. Reasons: (1) the share line's node id must not be the id every kid phone pinned;
 * (2) the kid endpoint's lifetime is the app process, this one's is the switch; (3) IrohTransport stays
 * byte-for-byte as it is. Cost: a second UDP socket + relay connection while the switch is on.
 *
 * Frames: 4-byte big-endian length + payload. Replies: type byte 0 (json) + body. Max 1,000,000 bytes.
 * Logging: nothing (no Log calls at all); iroh's own log level is set OFF by IrohTransport.
 */
object GenieLink {
    val ALPN: ByteArray = "parentcontrol-genie/1".toByteArray(Charsets.UTF_8)
    const val APP = "parentcontrol-genie"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** One command at a time across sessions: two `set`s never interleave. */
    private val cmdLock = Mutex()
    @Volatile private var running = false
    @Volatile var online = false
        private set
    /** UI refresh hook (set by the page while visible). */
    @Volatile var onChange: (() -> Unit)? = null
    @Volatile private var endpoint: Endpoint? = null

    fun start(ctx: Context) {
        if (running) return
        running = true
        val app = ctx.applicationContext
        scope.launch {
            while (running) {
                try {
                    com.fire17.parentcontrol.parent.net.IrohLog.offOnce()
                    val ep = Endpoint.bind(
                        EndpointOptions(preset = presetN0(), secretKey = GenieBinding.secretKey(app).toBytes(), alpns = listOf(ALPN)),
                    )
                    endpoint = ep
                    online = true; onChange?.invoke()
                    acceptLoop(app, ep)
                    endpoint = null
                    try { ep.close() } catch (_: Throwable) {}
                } catch (_: Throwable) {
                    // bind/accept failed: retried below. No log line (it could carry an address).
                }
                online = false; onChange?.invoke()
                if (running) delay(3000)
            }
        }
    }

    /** Stop pressed, switch off, or forget: close the endpoint so the Genie can no longer reach the phone. */
    fun stop() {
        running = false
        val ep = endpoint; endpoint = null
        scope.launch { try { ep?.close() } catch (_: Throwable) {} }
        online = false
        onChange?.invoke()
    }

    private fun router(ctx: Context) = GenieRouter(
        actions = ParentGenieActions(ctx),
        isBound = { GenieBinding.isBound(ctx) },
        switchOn = { GenieBinding.switchOn(ctx) },
        ping = {
            JSONObject().put("app", APP).put("version", versionName(ctx)).put("genie", GenieBinding.genie(ctx) ?: JSONObject.NULL)
        },
        log = GenieLog.book(ctx),
        clock = System::currentTimeMillis,
        onSet = { row -> GenieLinkService.lastCommand(ctx, row) },
        diag = { com.fire17.parentcontrol.parent.wear.WatchInstallBridge.diagLines() },
    )

    private suspend fun acceptLoop(ctx: Context, ep: Endpoint) {
        val router = router(ctx)
        while (running) {
            val inc = try { ep.acceptNext() } catch (_: Throwable) { delay(200); continue }
            if (inc == null) { delay(200); continue }
            scope.launch {
                try {
                    val accepting = inc.accept()
                    if (!accepting.alpn().contentEquals(ALPN)) return@launch
                    val conn = accepting.connect()
                    val bi = conn.acceptBi()
                    val recv = bi.recv()
                    val send = bi.send()

                    suspend fun readFrame(): ByteArray {
                        val h = recv.readExact(4u)
                        val n = ((h[0].toInt() and 0xff) shl 24) or ((h[1].toInt() and 0xff) shl 16) or
                            ((h[2].toInt() and 0xff) shl 8) or (h[3].toInt() and 0xff)
                        if (n > 1_000_000 || n < 0) throw IllegalStateException("frame too big")
                        return if (n == 0) ByteArray(0) else recv.readExact(n.toUInt())
                    }
                    suspend fun writeJson(o: JSONObject) {
                        val payload = byteArrayOf(0) + o.toString().toByteArray()
                        val n = payload.size
                        send.writeAll(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + payload)
                    }

                    val hello = try { JSONObject(String(readFrame())) } catch (_: Throwable) { JSONObject() }
                    when (val a = GenieBinding.authenticate(ctx, hello.optString("auth"), hello.optString("genie"))) {
                        is GenieBinding.Auth.Refused -> {
                            writeJson(JSONObject().put("error", a.error))
                            delay(300)
                            // The fifth wrong code closed the pairing window: stop listening unless a Genie is bound.
                            if (a.closed) { GenieLinkService.sync(ctx); onChange?.invoke() }
                            return@launch
                        }
                        is GenieBinding.Auth.Ok -> {
                            val r = JSONObject().put("ok", true).put("app", APP)
                                .put("version", versionName(ctx)).put("genie", a.genie)
                            if (a.newToken != null) r.put("paired", true).put("token", a.newToken)
                            writeJson(r)
                            if (a.newToken != null) GenieLinkService.refresh(ctx) // "paired with …" in the notification
                            onChange?.invoke()
                        }
                    }
                    while (running) {
                        val frame = readFrame()
                        val reply = cmdLock.withLock { router.handle(frame) }
                        writeJson(reply.json)
                        onChange?.invoke()
                        if (reply.endSession) break
                    }
                } catch (_: Throwable) {
                    // session ended (link closed, frame too big, …). No log line.
                }
            }
        }
    }

    private fun versionName(ctx: Context): String = try {
        val pm = ctx.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            else @Suppress("DEPRECATION") pm.getPackageInfo(ctx.packageName, 0)
        info.versionName ?: "?"
    } catch (_: Throwable) { "?" }
}
