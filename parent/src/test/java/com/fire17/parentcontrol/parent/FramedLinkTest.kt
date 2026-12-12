package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Frames
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.Request
import com.fire17.parentcontrol.parent.net.ByteStream
import com.fire17.parentcontrol.parent.net.FramedLink
import com.fire17.parentcontrol.parent.net.TransportException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import java.io.EOFException
import java.nio.ByteBuffer

/** A stream that answers every write with fixed bytes. */
private class Canned(private val reply: ByteArray, private val stall: Boolean = false) : ByteStream {
    private var pos = 0
    val written = mutableListOf<ByteArray>()
    override suspend fun writeAll(bytes: ByteArray) { written += bytes }
    override suspend fun readExact(n: Int): ByteArray {
        if (stall) delay(60_000)
        if (reply.size - pos < n) throw EOFException()
        return reply.copyOfRange(pos, pos + n).also { pos += n }
    }
    override fun close() {}
}

class FramedLinkTest {
    private fun kind(block: suspend () -> Unit): TransportException.Kind = runBlocking {
        try { block(); fail("expected TransportException"); error("") } catch (e: TransportException) { e.kind }
    }

    @Test fun request_is_one_core_frame_and_reply_is_decoded_strictly(): Unit = runBlocking {
        val io = Canned(Frames.encodeJson(JSONObject().put("ok", true).put("code", "AB3K9Z")))
        val r = FramedLink(io).call(Request.AddParent, 1000)
        assertEquals(Reply.NewCode("AB3K9Z"), r)
        val sent = io.written.single()
        assertEquals(sent.size - 4, ByteBuffer.wrap(sent, 0, 4).int)
        assertEquals("add_parent", Frames.decodeJson(sent.copyOfRange(4, sent.size)).getString("cmd"))
    }

    @Test fun oversized_length_is_refused_before_reading() {
        val header = ByteBuffer.allocate(4).putInt(Frames.MAX_FRAME_BYTES + 1).array()
        assertEquals(TransportException.Kind.BROKEN, kind { FramedLink(Canned(header)).call(Request.State, 1000) })
    }

    @Test fun reply_outside_the_contract_is_broken() {
        val extra = Frames.encodeJson(JSONObject().put("ok", true).put("code", "AB3K9Z").put("location", "x"))
        assertEquals(TransportException.Kind.BROKEN, kind { FramedLink(Canned(extra)).call(Request.AddParent, 1000) })
    }

    @Test fun truncated_stream_is_broken_and_stall_is_timeout() {
        assertEquals(TransportException.Kind.BROKEN, kind { FramedLink(Canned(byteArrayOf(0, 0))).call(Request.State, 1000) })
        assertEquals(TransportException.Kind.TIMEOUT, kind { FramedLink(Canned(ByteArray(0), stall = true)).call(Request.State, 50) })
    }

    @Test fun exception_messages_carry_no_ids() {
        val e = TransportException(TransportException.Kind.WRONG_PEER)
        assertFalse(e.toString().contains(KID_ID))
    }
}
