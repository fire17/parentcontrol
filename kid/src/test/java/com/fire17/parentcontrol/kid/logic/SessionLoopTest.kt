package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Cmd
import com.fire17.parentcontrol.core.ErrorCode
import com.fire17.parentcontrol.core.Frames
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.Request
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.nio.ByteBuffer

class SessionLoopTest {
    /** Scripted peer: [input] is everything the peer sends; [out] collects what the kid writes. */
    private class FakeWire(input: ByteArray, val stallAfterInput: Boolean = false) : FrameWire {
        private val ins = ByteArrayInputStream(input)
        val out = ByteArrayOutputStream()
        var bytesRead = 0
        override suspend fun readExact(n: Int): ByteArray {
            if (ins.available() < n) {
                if (stallAfterInput) delay(Long.MAX_VALUE)
                throw EOFException()
            }
            bytesRead += n
            val b = ByteArray(n)
            var off = 0
            while (off < n) off += ins.read(b, off, n - off)
            return b
        }
        override suspend fun write(bytes: ByteArray) { out.write(bytes) }

        fun replies(): List<JSONObject> {
            val r = Frames.reader(ByteArrayInputStream(out.toByteArray()))
            val list = mutableListOf<JSONObject>()
            while (true) list += try { Frames.readJson(r) } catch (e: Exception) { break }
            return list
        }
    }

    private class Kid {
        val kv = FileKv(tempDir())
        val parents = KvParentStore(kv)
        val codes = KvPairingCodeStore(kv)
        val policies = PolicyStore(KvPolicyStorage(kv))
        val session = KidSession(policies, parents, codes, TestCatalogue(), TestDevice(), TestClock())
        fun loop(preAuthMax: Int = 1024, idleMs: Long = 120_000, preAuthMs: Long = 10_000) =
            SessionLoop(session, { parents.isPinned(it) }, { codes.load() != null }, preAuthMaxBytes = preAuthMax,
                idleTimeoutMs = idleMs, preAuthTimeoutMs = preAuthMs)
    }

    private fun frames(vararg reqs: JSONObject): ByteArray =
        reqs.fold(ByteArray(0)) { acc, o -> acc + Frames.encodeJson(o) }

    @Test fun strangerWithNoActiveCodeGetsAuthAndNothingIsRead() = runBlocking {
        val kid = Kid()
        val w = FakeWire(frames(Request.State.toJson()))
        assertEquals(SessionLoop.End.AUTH_CLOSED, kid.loop().run(STRANGER, w))
        assertEquals(0, w.bytesRead)
        assertEquals("auth", w.replies().single().getString("error"))
    }

    @Test fun invalidRemoteIdIsRefusedSilently() = runBlocking {
        val kid = Kid()
        kid.session.issueCode()
        val w = FakeWire(frames(Request.State.toJson()))
        assertEquals(SessionLoop.End.REFUSED, kid.loop().run("short", w))
        assertEquals(0, w.bytesRead)
        assertEquals(0, w.out.size())
    }

    @Test fun strangerOversizedFirstFrameIsDroppedBeforeReadingPayload() = runBlocking {
        val kid = Kid()
        kid.session.issueCode()
        val big = ByteBuffer.allocate(4).putInt(1_000_000).array() + ByteArray(16)
        val w = FakeWire(big)
        assertEquals(SessionLoop.End.OVERSIZED, kid.loop(preAuthMax = 1024).run(STRANGER, w))
        assertEquals(4, w.bytesRead)
        assertEquals(0, w.out.size())
    }

    @Test fun strangerWithWrongCodeGetsOneTryThenClose() = runBlocking {
        val kid = Kid()
        kid.session.issueCode()
        val w = FakeWire(frames(Request.Pair("ZZZZZZ", "x").toJson(), Request.State.toJson()))
        assertEquals(SessionLoop.End.SESSION_CLOSED, kid.loop().run(STRANGER, w))
        assertEquals(listOf("auth"), w.replies().map { it.getString("error") })
    }

    @Test fun strangerNonPairFirstFrameIsAuthClosed() = runBlocking {
        val kid = Kid()
        kid.session.issueCode()
        val w = FakeWire(frames(Request.State.toJson()))
        assertEquals(SessionLoop.End.SESSION_CLOSED, kid.loop().run(STRANGER, w))
        assertEquals("auth", w.replies().single().getString("error"))
    }

    @Test fun pairThenStateThenSetPolicyInOneSession() = runBlocking {
        val kid = Kid()
        val code = kid.session.issueCode()
        val next = policy(Mode.LIMITED, rev = 1, setBy = "")
        val w = FakeWire(frames(Request.Pair(code, "אבא").toJson(), Request.State.toJson(), Request.SetPolicy(next).toJson()))
        assertEquals(SessionLoop.End.PEER_GONE, kid.loop().run(PARENT_A, w))
        val r = w.replies()
        assertEquals(3, r.size)
        assertTrue(Reply.fromJson(Cmd.PAIR, r[0]) is Reply.Paired)
        assertTrue(Reply.fromJson(Cmd.STATE, r[1]) is Reply.State)
        val applied = Reply.fromJson(Cmd.SET_POLICY, r[2]) as Reply.PolicyResult
        assertEquals(Mode.LIMITED, applied.policy.mode)
        assertEquals(PARENT_A, applied.policy.setBy)
        assertTrue(kid.parents.isPinned(PARENT_A))
    }

    @Test fun pinnedParentWorksWithNoCodeActive() = runBlocking {
        val kid = Kid()
        val code = kid.session.issueCode()
        kid.loop().run(PARENT_A, FakeWire(frames(Request.Pair(code, "אבא").toJson())))
        val w = FakeWire(frames(Request.State.toJson(), Request.Apps.toJson()))
        assertEquals(SessionLoop.End.PEER_GONE, kid.loop().run(PARENT_A, w))
        assertEquals(listOf(true, true), w.replies().map { it.getBoolean("ok") })
    }

    @Test fun pinnedGarbageJsonClosesWithoutReply() = runBlocking {
        val kid = Kid()
        val code = kid.session.issueCode()
        kid.loop().run(PARENT_A, FakeWire(frames(Request.Pair(code, "אבא").toJson())))
        val bad = "{nope".toByteArray()
        val w = FakeWire(ByteBuffer.allocate(4).putInt(bad.size).array() + bad)
        assertEquals(SessionLoop.End.MALFORMED, kid.loop().run(PARENT_A, w))
        assertEquals(0, w.out.size())
    }

    @Test fun pinnedBadRequestStaysOpen() = runBlocking {
        val kid = Kid()
        val code = kid.session.issueCode()
        kid.loop().run(PARENT_A, FakeWire(frames(Request.Pair(code, "אבא").toJson())))
        val w = FakeWire(frames(JSONObject().put("cmd", "nope"), Request.State.toJson()))
        kid.loop().run(PARENT_A, w)
        val r = w.replies()
        assertEquals(ErrorCode.BAD_REQUEST.wire, r[0].getString("error"))
        assertEquals(true, r[1].getBoolean("ok"))
    }

    @Test fun zeroLengthFrameIsMalformed() = runBlocking {
        val kid = Kid()
        kid.session.issueCode()
        assertEquals(SessionLoop.End.MALFORMED, kid.loop().run(STRANGER, FakeWire(ByteArray(4))))
    }

    @Test fun strangerThatStallsTimesOut() = runBlocking {
        val kid = Kid()
        kid.session.issueCode()
        val w = FakeWire(ByteArray(0), stallAfterInput = true)
        assertEquals(SessionLoop.End.TIMEOUT, kid.loop(preAuthMs = 50).run(STRANGER, w))
    }
}
