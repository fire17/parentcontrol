package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer

class FramesTest {
    private fun reader(bytes: ByteArray) = Frames.reader(ByteArrayInputStream(bytes))
    private fun header(n: Int) = ByteBuffer.allocate(4).putInt(n).array()

    private fun reason(block: () -> Unit): ProtocolException.Reason =
        assertThrows(ProtocolException::class.java) { block() }.reason

    @Test fun headerIsFourByteBigEndianLength() {
        val f = Frames.encode("hi".toByteArray())
        assertArrayEquals(byteArrayOf(0, 0, 0, 2, 'h'.code.toByte(), 'i'.code.toByte()), f)
    }

    @Test fun roundTripSeveralFramesOnOneStreamWithHebrew() {
        val out = ByteArrayOutputStream()
        val w = Frames.writer(out)
        val a = Request.Pair("ABC234", "אמא").toJson()
        val b = Request.State.toJson()
        Frames.writeJson(w, a); Frames.writeJson(w, b)
        val r = reader(out.toByteArray())
        assertTrue(a.similar(Frames.readJson(r)))
        assertTrue(b.similar(Frames.readJson(r)))
        assertEquals(ProtocolException.Reason.TRUNCATED, reason { Frames.readJson(r) }) // clean EOF = truncated header
    }

    @Test fun truncatedHeader() {
        assertEquals(ProtocolException.Reason.TRUNCATED, reason { Frames.readPayload(reader(byteArrayOf(0, 0))) })
        assertEquals(ProtocolException.Reason.TRUNCATED, reason { Frames.readPayload(reader(ByteArray(0))) })
    }

    @Test fun truncatedPayload() {
        val full = Frames.encodeJson(JSONObject().put("cmd", "state"))
        assertEquals(ProtocolException.Reason.TRUNCATED, reason { Frames.readPayload(reader(full.copyOf(full.size - 1))) })
    }

    @Test fun shortReadFromReaderIsTruncated() {
        val r = ByteReader { n -> ByteArray(n - 1) } // misbehaving transport
        assertEquals(ProtocolException.Reason.TRUNCATED, reason { Frames.readPayload(r) })
    }

    @Test fun oversizedRejectedBeforeReadingPayload() {
        var reads = 0
        val src = header(Frames.MAX_FRAME_BYTES + 1)
        val r = ByteReader { n -> reads++; if (reads == 1) src.copyOf(n) else error("payload must not be read") }
        assertEquals(ProtocolException.Reason.OVERSIZED, reason { Frames.readPayload(r) })
        assertEquals(1, reads)
    }

    @Test fun lengthWithHighBitIsOversizedNotNegative() {
        assertEquals(ProtocolException.Reason.OVERSIZED, reason { Frames.readPayload(reader(byteArrayOf(-1, -1, -1, -1))) })
    }

    @Test fun exactlyMaxIsAccepted() {
        val payload = ByteArray(100) { 'a'.code.toByte() }
        assertEquals(100, Frames.readPayload(reader(Frames.encode(payload, maxBytes = 100)), maxBytes = 100).size)
        assertEquals(ProtocolException.Reason.OVERSIZED, reason { Frames.readPayload(reader(Frames.encode(payload)), maxBytes = 99) })
    }

    @Test fun encodeRejectsOversizedAndEmpty() {
        assertEquals(ProtocolException.Reason.OVERSIZED, reason { Frames.encode(ByteArray(Frames.MAX_FRAME_BYTES + 1)) })
        assertEquals(ProtocolException.Reason.EMPTY, reason { Frames.encode(ByteArray(0)) })
    }

    @Test fun zeroLengthFrame() {
        assertEquals(ProtocolException.Reason.EMPTY, reason { Frames.readPayload(reader(header(0))) })
    }

    @Test fun garbagePayloads() {
        val garbage = listOf(
            "not json", "[1,2]", "\"str\"", "42", "{\"cmd\":", "{} {}", "{\"a\":1} x",
        ).map { it.toByteArray() } + listOf(byteArrayOf(0xC3.toByte(), 0x28), byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        for (g in garbage) {
            assertEquals(String(g), ProtocolException.Reason.MALFORMED, reason { Frames.readJson(reader(Frames.encode(g))) })
        }
    }

    @Test fun deepNestingIsRejectedWithoutRecursing() {
        val bomb = "{\"a\":" + "[".repeat(200_000) + "]".repeat(200_000) + "}"
        assertEquals(ProtocolException.Reason.MALFORMED, reason { Frames.readJson(reader(Frames.encode(bomb.toByteArray()))) })
        // brackets inside strings do not count; legal depth passes
        val ok = JSONObject().put("cmd", "pair").put("code", "ABC234").put("name", "[[[[[[[[[[{{{{{{{{{{")
        assertEquals("pair", Frames.readJson(reader(Frames.encodeJson(ok))).getString("cmd"))
        val deepestLegal = Reply.State(policy(Mode.LIMITED, contacts = listOf(Contact("a", "+972501234567"))), 0, Health.NONE, "1").toJson()
        assertTrue(StrictObj.maxDepth(deepestLegal.toString()) <= Limits.MAX_JSON_DEPTH)
        assertEquals(9, StrictObj.maxDepth("{\"s\":\"\\\"[\"," + "[".repeat(8) + "]".repeat(8) + "}"))
    }

    @Test fun randomGarbageNeverEscapesAsAnythingButProtocolException() {
        val rnd = java.util.Random(17)
        repeat(2000) {
            val bytes = ByteArray(rnd.nextInt(64)).also { rnd.nextBytes(it) }
            try {
                Frames.readJson(reader(bytes), maxBytes = 1 shl 16)
            } catch (e: ProtocolException) {
                // expected
            }
        }
    }

    @Test fun readerAdapterHandlesChunkedStreams() {
        val frame = Frames.encodeJson(JSONObject().put("cmd", "apps"))
        val dribble = object : InputStream() {
            var i = 0
            override fun read(): Int = if (i < frame.size) frame[i++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (i >= frame.size) return -1
                b[off] = frame[i++]; return 1
            }
        }
        assertEquals("apps", Frames.readJson(Frames.reader(dribble)).getString("cmd"))
    }

    @Test fun alpnConstant() {
        assertEquals("pcontrol/1", Frames.ALPN)
        assertTrue(Frames.MAX_FRAME_BYTES >= Limits.MAX_ICON_PNG_BYTES * 2)
    }
}
