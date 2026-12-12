package com.fire17.parentcontrol.core

import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Source of bytes for frame decoding. Maps 1:1 onto iroh's `RecvStream.readExact(n)`. */
public fun interface ByteReader {
    /** Reads exactly [n] bytes, or throws [EOFException] if the stream ends first. */
    public fun readFully(n: Int): ByteArray
}

/** Sink for frame encoding. Maps onto iroh's `SendStream.writeAll(bytes)`. */
public fun interface ByteWriter {
    public fun write(bytes: ByteArray)
}

/** A frame-level failure. The connection must be closed after any of these. */
public class ProtocolException(public val reason: Reason, message: String) : IOException(message) {
    public enum class Reason {
        /** The stream ended inside a frame (or before its 4-byte header completed). */
        TRUNCATED,

        /** The declared length is above the max frame size (or negative). */
        OVERSIZED,

        /** Length 0. */
        EMPTY,

        /** Not valid UTF-8, not a single JSON object, or not the contract (see [WireFormatException]). */
        MALFORMED,
    }
}

/**
 * `pcontrol/1` framing (DESIGN §Protocol): 4-byte big-endian unsigned length + UTF-8 JSON object.
 * The length is checked against the max BEFORE any payload is read or allocated.
 */
public object Frames {
    /** ALPN for the iroh endpoint. */
    public const val ALPN: String = "pcontrol/1"

    /** Max payload bytes of one frame (1 MiB): fits 1000 apps or one 64 KiB icon with room to spare. */
    public const val MAX_FRAME_BYTES: Int = 1 shl 20

    /** Header + payload for [payload]. Throws [ProtocolException] (OVERSIZED/EMPTY) if out of bounds. */
    public fun encode(payload: ByteArray, maxBytes: Int = MAX_FRAME_BYTES): ByteArray {
        if (payload.isEmpty()) throw ProtocolException(ProtocolException.Reason.EMPTY, "empty frame")
        if (payload.size > maxBytes) throw ProtocolException(ProtocolException.Reason.OVERSIZED, "frame ${payload.size} > $maxBytes")
        return ByteBuffer.allocate(4 + payload.size).putInt(payload.size).put(payload).array()
    }

    /** Encodes one JSON object as a frame. */
    public fun encodeJson(o: JSONObject, maxBytes: Int = MAX_FRAME_BYTES): ByteArray =
        encode(o.toString().toByteArray(StandardCharsets.UTF_8), maxBytes)

    /** Writes one JSON object as a frame. */
    public fun writeJson(w: ByteWriter, o: JSONObject, maxBytes: Int = MAX_FRAME_BYTES) {
        w.write(encodeJson(o, maxBytes))
    }

    /** Reads one frame's payload. Throws [ProtocolException] (TRUNCATED/OVERSIZED/EMPTY). */
    public fun readPayload(r: ByteReader, maxBytes: Int = MAX_FRAME_BYTES): ByteArray {
        val header = readOrTruncated(r, 4)
        val len = ByteBuffer.wrap(header).int.toLong() and 0xFFFFFFFFL
        if (len == 0L) throw ProtocolException(ProtocolException.Reason.EMPTY, "empty frame")
        if (len > maxBytes) throw ProtocolException(ProtocolException.Reason.OVERSIZED, "frame $len > $maxBytes")
        return readOrTruncated(r, len.toInt())
    }

    /** Reads one frame and decodes it as exactly one JSON object. Throws [ProtocolException]. */
    public fun readJson(r: ByteReader, maxBytes: Int = MAX_FRAME_BYTES): JSONObject = decodeJson(readPayload(r, maxBytes))

    /** Strict UTF-8 → one JSON object. Throws [ProtocolException] MALFORMED. */
    public fun decodeJson(payload: ByteArray): JSONObject {
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(payload)).toString()
        } catch (e: CharacterCodingException) {
            throw ProtocolException(ProtocolException.Reason.MALFORMED, "frame is not UTF-8")
        }
        return try {
            StrictObj.parseObject(text, "frame")
        } catch (e: WireFormatException) {
            throw ProtocolException(ProtocolException.Reason.MALFORMED, e.message ?: "malformed frame")
        }
    }

    /** Adapter: a blocking [InputStream] as a [ByteReader]. */
    public fun reader(input: InputStream): ByteReader = ByteReader { n ->
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val k = input.read(buf, off, n - off)
            if (k < 0) throw EOFException("stream ended after $off of $n bytes")
            off += k
        }
        buf
    }

    /** Adapter: an [OutputStream] as a [ByteWriter] (writes then flushes each frame). */
    public fun writer(output: OutputStream): ByteWriter = ByteWriter { b -> output.write(b); output.flush() }

    private fun readOrTruncated(r: ByteReader, n: Int): ByteArray {
        val b = try {
            r.readFully(n)
        } catch (e: EOFException) {
            throw ProtocolException(ProtocolException.Reason.TRUNCATED, "stream ended inside a frame")
        }
        if (b.size != n) throw ProtocolException(ProtocolException.Reason.TRUNCATED, "short read ${b.size} of $n")
        return b
    }
}
