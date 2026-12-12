package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.ErrorCode
import com.fire17.parentcontrol.core.Frames
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.NodeIds
import com.fire17.parentcontrol.core.ProtocolException
import com.fire17.parentcontrol.core.Reply
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer

/** One bi stream of one session. Implementations map end-of-stream / reset to any exception. */
interface FrameWire {
    suspend fun readExact(n: Int): ByteArray
    suspend fun write(bytes: ByteArray)
}

/**
 * The kid's listener, behind one small interface (DESIGN: the preset/relay choice is one line in
 * the implementation). [listen] binds, then calls [onSession] once per incoming connection with
 * the transport-AUTHENTICATED remote node id (iroh: `Connection.remoteId()`), and runs until
 * cancelled. The node id is a secret (DESIGN iroh facts): never log it.
 */
interface Transport {
    /**
     * [admit] runs right after the transport authenticates the remote id and BEFORE any stream is
     * accepted or any byte read: it returns a release callback, or null to drop the connection
     * (see [SessionGate]). [onSession] then runs the session; release is called when it ends.
     */
    suspend fun listen(
        admit: (remoteId: String) -> (() -> Unit)?,
        onSession: suspend (remoteId: String, wire: FrameWire) -> Unit,
    )

    /** Own node id once bound (pairing QR / copyable text ONLY), else null. */
    fun ownNodeId(): String?

    /** Own relay URL + direct addresses for the `state` reply (pinned parents only), else null. */
    fun ownAddr(): KidAddr?
}

/**
 * Runs one `pcontrol/1` session through core's [KidSession] (DESIGN §Protocol + iroh facts:
 * strangers WILL connect; no work before auth; cap frame sizes).
 *
 * - Remote id not a node id → refused, nothing read.
 * - Remote not pinned and no pairing code active → `auth` error written, nothing read, closed.
 * - Remote not pinned, code active → exactly ONE frame of at most [preAuthMaxBytes], read within
 *   [preAuthTimeoutMs]; KidSession decides (pair or auth error + close).
 * - Pinned → frames up to [maxBytes]; idle longer than [idleTimeoutMs] or more than [maxFrames]
 *   frames → closed.
 * - Any framing error → closed without a reply (the frame was never trusted).
 */
class SessionLoop(
    private val session: KidSession,
    private val isPinned: (String) -> Boolean,
    private val pairingOpen: () -> Boolean,
    private val preAuthMaxBytes: Int = 1024,
    private val maxBytes: Int = 256 * 1024,
    private val preAuthTimeoutMs: Long = 10_000L,
    private val idleTimeoutMs: Long = 120_000L,
    private val maxFrames: Int = 2_000,
) {
    enum class End { REFUSED, AUTH_CLOSED, SESSION_CLOSED, TIMEOUT, OVERSIZED, MALFORMED, PEER_GONE, FRAME_LIMIT }

    suspend fun run(remoteId: String, wire: FrameWire): End {
        if (!NodeIds.isValid(remoteId)) return End.REFUSED
        if (!safe { isPinned(remoteId) } && !safe { pairingOpen() }) {
            // Bounded: a stranger that never opens its stream cannot hold the session.
            withTimeoutOrNull(preAuthTimeoutMs) { runCatching { wire.write(Frames.encodeJson(Reply.Error(ErrorCode.AUTH).toJson())) } }
            return End.AUTH_CLOSED
        }
        var frames = 0
        while (true) {
            if (frames >= maxFrames) return End.FRAME_LIMIT
            val pinned = safe { isPinned(remoteId) }
            if (!pinned && frames > 0) return End.AUTH_CLOSED // one pre-auth frame, never more
            val cap = if (pinned) maxBytes else preAuthMaxBytes
            val timeout = if (pinned) idleTimeoutMs else preAuthTimeoutMs
            val read = withTimeoutOrNull(timeout) { readFrame(wire, cap) } ?: return End.TIMEOUT
            val json = when (read) {
                is Read.Payload -> try {
                    Frames.decodeJson(read.bytes)
                } catch (e: ProtocolException) {
                    return End.MALFORMED
                }
                is Read.Done -> return read.end
            }
            frames++
            val outcome = session.handleFrame(remoteId, json)
            val bytes = try {
                Frames.encodeJson(outcome.reply.toJson())
            } catch (e: Exception) { // e.g. a privacy-contract assertion: never send what failed it
                Frames.encodeJson(Reply.Error(ErrorCode.INTERNAL).toJson())
            }
            try {
                wire.write(bytes)
            } catch (e: Exception) {
                return End.PEER_GONE
            }
            if (outcome.close) return End.SESSION_CLOSED
        }
    }

    private sealed interface Read {
        class Payload(val bytes: ByteArray) : Read
        class Done(val end: End) : Read
    }

    private suspend fun readFrame(wire: FrameWire, cap: Int): Read {
        val header = try { wire.readExact(4) } catch (e: Exception) { return Read.Done(End.PEER_GONE) }
        if (header.size != 4) return Read.Done(End.PEER_GONE)
        val len = ByteBuffer.wrap(header).int.toLong() and 0xFFFFFFFFL
        if (len == 0L) return Read.Done(End.MALFORMED)
        if (len > cap || len > Frames.MAX_FRAME_BYTES) return Read.Done(End.OVERSIZED) // checked BEFORE reading/allocating
        val payload = try { wire.readExact(len.toInt()) } catch (e: Exception) { return Read.Done(End.PEER_GONE) }
        if (payload.size.toLong() != len) return Read.Done(End.PEER_GONE)
        return Read.Payload(payload)
    }

    private inline fun safe(f: () -> Boolean): Boolean = try { f() } catch (e: Exception) { false }
}

/**
 * Concurrent-session cap (lead review, point 5): at most [maxTotal] sessions, of which at most
 * [maxUnpinned] are not pinned parents. Checked right after the transport authenticates the
 * remote id and BEFORE any byte is read; over the cap the connection is dropped unread.
 * A pinned parent is never crowded out by strangers: strangers can hold at most [maxUnpinned].
 */
class SessionGate(private val maxTotal: Int = 8, private val maxUnpinned: Int = 2) {
    private var total = 0
    private var unpinned = 0

    /** A ticket to [release] when the session ends, or null = refuse. */
    @Synchronized
    fun tryEnter(pinned: Boolean): Ticket? {
        if (total >= maxTotal) return null
        if (!pinned && unpinned >= maxUnpinned) return null
        total++
        if (!pinned) unpinned++
        return Ticket(pinned)
    }

    @Synchronized
    fun release(t: Ticket) {
        if (t.released) return
        t.released = true
        total--
        if (!t.pinned) unpinned--
    }

    @Synchronized
    fun counts(): Pair<Int, Int> = total to unpinned

    class Ticket internal constructor(internal val pinned: Boolean) {
        internal var released = false
    }
}
