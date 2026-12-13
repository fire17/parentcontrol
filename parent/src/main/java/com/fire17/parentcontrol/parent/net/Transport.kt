package com.fire17.parentcontrol.parent.net

import com.fire17.parentcontrol.core.Frames
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.OptsReplies
import com.fire17.parentcontrol.core.OptsRequest
import com.fire17.parentcontrol.core.PrefsReplies
import com.fire17.parentcontrol.core.PrefsRequest
import com.fire17.parentcontrol.core.ProtocolException
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.Request
import com.fire17.parentcontrol.core.RulesRequest
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Whom to dial. SECRET: [nodeId] is the kid's endpoint id; [toString] never prints it or [addr].
 */
class DialTarget(val nodeId: String, val addr: KidAddr = KidAddr.NONE) {
    override fun toString(): String = "DialTarget(<hidden>)"
}

/**
 * The one small interface between the app and the network (brief: dial by endpoint id, optional
 * relay hint). The iroh implementation is [IrohTransport]; tests use an in-process fake.
 */
interface Transport {
    /** This phone's own endpoint id (what the kid pins). Brings the endpoint up if needed. */
    suspend fun localId(): String

    /**
     * Dials [target] on ALPN `pcontrol/1` and checks the connected peer IS [DialTarget.nodeId].
     * Throws [TransportException] on any failure (never another exception type, never a message
     * that contains the id).
     */
    suspend fun open(target: DialTarget): KidLink
}

/** One open conversation with a kid phone: request → reply, in order, on one stream. */
interface KidLink {
    /** Sends [request] and returns the kid's reply. Throws [TransportException]. */
    suspend fun call(request: Request, timeoutMs: Long): Reply

    /**
     * Rules v2 (RULES-V2 §6.2): sends [request] and decodes the reply with the v2 decoder. A kid that
     * speaks v1 only answers `{"ok":false,"error":"bad_request"}` ([Reply.Error]). Throws [TransportException].
     */
    suspend fun call(request: RulesRequest, timeoutMs: Long): Reply

    /**
     * The kid-phone switches (`opts_state` / `set_opts`). An older kid answers `bad_request` ([Reply.Error]).
     * Default: a link that cannot speak it reports a broken stream. Throws [TransportException].
     */
    suspend fun call(request: OptsRequest, timeoutMs: Long): Reply = throw TransportException(TransportException.Kind.BROKEN)

    /** The kid-phone prefs (`prefs_state` / `set_prefs`, core KidPrefs.kt). An older kid answers `bad_request`. */
    suspend fun call(request: PrefsRequest, timeoutMs: Long): Reply = throw TransportException(TransportException.Kind.BROKEN)

    fun close()
}

/** Why the kid phone could not be reached / talked to. Messages never contain ids or addresses. */
class TransportException(val kind: Kind, cause: Throwable? = null) : IOException(kind.name, cause) {
    enum class Kind {
        /** This phone has no network (ConnectivityManager says so) and its endpoint could not start. */
        OFFLINE,

        /** The phone HAS a network but this app could not start its connection (iroh bind failed). Not "no internet". */
        START_FAILED,

        /** Dialing the kid phone failed or timed out (phone off, no network, app stopped). */
        UNREACHABLE,

        /** The phone that answered is not the paired kid phone. Never talk to it. */
        WRONG_PEER,

        /** No reply in time. */
        TIMEOUT,

        /** The stream broke or the kid sent something outside the protocol. */
        BROKEN,
    }
}

/** Raw byte stream under a [FramedLink] (one iroh bi stream, or an in-memory pipe in tests). */
interface ByteStream {
    /** Exactly [n] bytes; throws (any exception) if the stream ends or breaks. */
    suspend fun readExact(n: Int): ByteArray

    suspend fun writeAll(bytes: ByteArray)

    fun close()
}

/**
 * `pcontrol/1` framing over a [ByteStream], using core's codec: 4-byte big-endian length + UTF-8
 * JSON. The length is checked against [Frames.MAX_FRAME_BYTES] before the payload is read.
 * Replies are decoded strictly with [Reply.fromJson] for the cmd that was sent.
 */
class FramedLink(private val io: ByteStream) : KidLink {

    override suspend fun call(request: Request, timeoutMs: Long): Reply =
        exchange(request.toJson(), timeoutMs) { Reply.fromJson(request.cmd, it) }

    override suspend fun call(request: RulesRequest, timeoutMs: Long): Reply =
        exchange(request.toJson(), timeoutMs) { Reply.fromJson(request.cmd, it) }

    override suspend fun call(request: OptsRequest, timeoutMs: Long): Reply =
        exchange(request.toJson(), timeoutMs) { OptsReplies.fromJson(it) }

    override suspend fun call(request: PrefsRequest, timeoutMs: Long): Reply =
        exchange(request.toJson(), timeoutMs) { PrefsReplies.fromJson(request.cmd, it) }

    private suspend fun exchange(out: JSONObject, timeoutMs: Long, decode: (JSONObject) -> Reply): Reply {
        val res = withTimeoutOrNull(timeoutMs) {
            try {
                io.writeAll(Frames.encodeJson(out))
                val header = io.readExact(4)
                if (header.size != 4) throw TransportException(TransportException.Kind.BROKEN)
                val len = ByteBuffer.wrap(header).int.toLong() and 0xFFFFFFFFL
                if (len == 0L || len > Frames.MAX_FRAME_BYTES) throw TransportException(TransportException.Kind.BROKEN)
                val payload = io.readExact(len.toInt())
                if (payload.size != len.toInt()) throw TransportException(TransportException.Kind.BROKEN)
                decodePayload(payload, decode)
            } catch (e: TransportException) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // iroh stream errors, EOF, ProtocolException, WireFormatException: all "broken".
                throw TransportException(TransportException.Kind.BROKEN, null)
            }
        }
        return res ?: throw TransportException(TransportException.Kind.TIMEOUT)
    }

    private fun decodePayload(payload: ByteArray, decode: (JSONObject) -> Reply): Reply {
        val json = try { Frames.decodeJson(payload) } catch (e: ProtocolException) { throw TransportException(TransportException.Kind.BROKEN) }
        return try {
            decode(json)
        } catch (e: RuntimeException) {
            throw TransportException(TransportException.Kind.BROKEN)
        }
    }

    override fun close() {
        try { io.close() } catch (_: Throwable) {}
    }
}
