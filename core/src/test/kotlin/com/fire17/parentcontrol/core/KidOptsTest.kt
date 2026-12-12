package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** `opts_state` / `set_opts` (KidOpts.kt): codec, strict decode, auth, the old-kid probe, idempotence. */
class KidOptsTest {

    /** Like the kid app: three values in memory, each write counted; [failWrites] = storage broken. */
    private class MemOpts(var now: KidOpts = KidOpts()) : OptsDevice {
        var writes = 0
        var failWrites = false
        override fun opts() = now
        override fun setOpts(patch: KidOptsPatch): KidOpts {
            if (failWrites) throw java.io.IOException("disk full")
            writes++
            now = patch.applyTo(now)
            return now
        }
    }

    private val policies = PolicyStore(MemStorage())
    private val parents = MemParents().apply { pin(PinnedParent(PARENT_A, "אבא", 0)); pin(PinnedParent(PARENT_B, "אמא", 0)) }
    private val dev = MemOpts()
    private val rules = RulesStore(MemRulesStorage(), policies)
    private val s = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice(), FakeClock(V2.T), rules = rules,
        rulesDevice = FakeRulesDevice(), optsDevice = dev)
    private val bad = Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false)
    private val authFail = Outcome(Reply.Error(ErrorCode.AUTH), close = true)

    private fun wire(o: JSONObject) = JSONObject(o.toString())
    private fun call(r: OptsRequest, who: String = PARENT_A) = s.handleFrame(who, wire(r.toJson()))
    private fun raw(text: String, who: String = PARENT_A) = s.handleFrame(who, JSONObject(text))
    private fun opts(o: Outcome): KidOpts = (o.reply as Reply.OptsResult).opts

    // ---- codec ------------------------------------------------------------------------------

    @Test fun defaultsAreTheKidPhoneDefaults() {
        assertEquals(KidOpts(blockSwitcher = false, blockReasons = true, timerWarnings = true), KidOpts())
    }

    @Test fun requestsRoundTripExactlyOnTheWire() {
        val st = OptsRequest.OptsState(V2.T)
        assertEquals("""{"cmd":"opts_state","now":${V2.T}}""".let(::JSONObject).toMap(), st.toJson().toMap())
        assertEquals(st, OptsRequest.fromJson(wire(st.toJson())))
        for (p in listOf(KidOptsPatch(blockSwitcher = true), KidOptsPatch(blockReasons = false, timerWarnings = false),
                KidOptsPatch(true, false, true))) {
            val r = OptsRequest.SetOpts(V2.T, p)
            assertEquals(r, OptsRequest.fromJson(wire(r.toJson())))
            assertEquals(setOf("cmd", "now", "opts"), r.toJson().keySet())
        }
        assertEquals(setOf("blockSwitcher"), OptsRequest.SetOpts(1, KidOptsPatch(blockSwitcher = false)).toJson().getJSONObject("opts").keySet())
    }

    @Test fun replyRoundTripsAndCarriesExactlyFourPaths() {
        for (o in listOf(KidOpts(), KidOpts(true, false, false), KidOpts(false, false, true))) {
            val j = Reply.OptsResult(o).toJson()
            assertEquals(setOf("ok", "opts", "opts.blockSwitcher", "opts.blockReasons", "opts.timerWarnings"), Privacy.fieldPaths(j))
            assertEquals(Reply.OptsResult(o), OptsReplies.fromJson(wire(j)))
        }
        assertEquals(Reply.Error(ErrorCode.BAD_REQUEST), OptsReplies.fromJson(JSONObject("""{"ok":false,"error":"bad_request"}""")))
    }

    // ---- strict decode ------------------------------------------------------------------------

    @Test fun strictRequestDecodeRejectsEverythingOff() {
        val badOnes = listOf(
            """{"cmd":"set_opts","now":1,"opts":{"blockSwitcher":true,"extra":true}}""", // unknown key
            """{"cmd":"set_opts","now":1,"opts":{"blockSwitcher":"true"}}""", // wrong type
            """{"cmd":"set_opts","now":1,"opts":{"blockReasons":1}}""", // wrong type
            """{"cmd":"set_opts","now":1,"opts":{"timerWarnings":null}}""", // null is not a boolean
            """{"cmd":"set_opts","now":1,"opts":{}}""", // empty subset
            """{"cmd":"set_opts","now":1,"opts":[]}""", // not an object
            """{"cmd":"set_opts","now":1}""", // missing opts
            """{"cmd":"set_opts","opts":{"blockSwitcher":true}}""", // missing now
            """{"cmd":"set_opts","now":-1,"opts":{"blockSwitcher":true}}""", // negative now
            """{"cmd":"set_opts","now":1,"opts":{"blockSwitcher":true},"rev":3}""", // extra top-level key
            """{"cmd":"opts_state","now":1,"opts":{"blockSwitcher":true}}""", // extra top-level key
            """{"cmd":"opts_state"}""", // missing now
            """{"cmd":"opts_state","now":"1"}""", // wrong type
        )
        for (b in badOnes) {
            assertThrows(b, WireFormatException::class.java) { OptsRequest.fromJson(JSONObject(b)) }
            assertEquals(b, bad, raw(b)) // pinned: bad_request, connection stays open, nothing stored
        }
        assertEquals(0, dev.writes)
        assertEquals(KidOpts(), dev.now)
        assertThrows(WireFormatException::class.java) { KidOptsPatch() }
    }

    @Test fun strictReplyDecodeRejectsAnythingElse() {
        val badOnes = listOf(
            """{"ok":true,"opts":{"blockSwitcher":true,"blockReasons":true}}""", // one missing
            """{"ok":true,"opts":{"blockSwitcher":true,"blockReasons":true,"timerWarnings":true,"x":1}}""",
            """{"ok":true,"opts":{"blockSwitcher":true,"blockReasons":true,"timerWarnings":true},"rules":{}}""",
            """{"ok":true,"opts":{"blockSwitcher":1,"blockReasons":true,"timerWarnings":true}}""",
            """{"ok":true}""",
            """{"ok":false,"error":"nope"}""",
        )
        for (b in badOnes) assertThrows(b, WireFormatException::class.java) { OptsReplies.fromJson(JSONObject(b)) }
    }

    // ---- auth --------------------------------------------------------------------------------

    @Test fun unpinnedCallerGetsTheSameAuthFailureAsToday() {
        assertEquals(authFail, call(OptsRequest.OptsState(V2.T), STRANGER))
        assertEquals(authFail, call(OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = true)), STRANGER))
        assertEquals(authFail, raw("""{"cmd":"set_opts","now":1,"opts":{}}""", STRANGER)) // invalid AND unpinned: still auth, nothing revealed
        assertEquals(authFail, s.handle("not a node id!", OptsRequest.OptsState(1)))
        // the same as a v1 cmd from a stranger
        assertEquals(s.handleFrame(STRANGER, Request.State.toJson()), call(OptsRequest.OptsState(V2.T), STRANGER))
        assertEquals(0, dev.writes)
        assertEquals(KidOpts(), dev.now)
    }

    // ---- the version probe: a kid that does not know these commands ---------------------------

    /**
     * Kid 0.7.0 (installed today) is THIS core without the opts branch: `handleFrame` asks
     * `RulesCmd.fromWire(cmd)` (v2) and otherwise `Request.fromJson` (v1), and answers a pinned caller
     * whose frame fails to decode with `bad_request`, connection open. Both decoders are frozen (v1
     * §6.1; v2 shipped in 0.7.0), so pinning that neither knows the opts names pins the old kid's answer.
     */
    @Test fun anInstalledKidAnswersBadRequestToThePinnedParentAndAuthToAStranger() {
        for (r in listOf(OptsRequest.OptsState(V2.T), OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = true)))) {
            val f = wire(r.toJson())
            assertNull(RulesCmd.fromWire(r.cmd.wire))
            assertNull(Cmd.fromWire(r.cmd.wire))
            assertThrows(WireFormatException::class.java) { Request.fromJson(f) }
        }
        // And this core, built like the installed kid (no opts device, with or without rules): the same answers.
        val v07 = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice(), FakeClock(V2.T), rules = rules, rulesDevice = FakeRulesDevice())
        val v02 = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice(), FakeClock(V2.T))
        for (old in listOf(v07, v02)) {
            for (r in listOf(OptsRequest.OptsState(V2.T), OptsRequest.SetOpts(V2.T, KidOptsPatch(timerWarnings = false)))) {
                assertEquals(bad, old.handleFrame(PARENT_A, wire(r.toJson())))
                assertEquals(authFail, old.handleFrame(STRANGER, wire(r.toJson())))
            }
            // the session keeps working afterwards (bad_request does not close)
            assertTrue(old.handleFrame(PARENT_A, Request.State.toJson()).reply is Reply.State)
        }
        // The parent reads that answer as Reply.Error(BAD_REQUEST), never as a broken stream.
        assertEquals(Reply.Error(ErrorCode.BAD_REQUEST), OptsReplies.fromJson(wire(bad.reply.toJson())))
    }

    // ---- behaviour -----------------------------------------------------------------------------

    @Test fun stateReadsWhatTheKidHasNow() {
        dev.now = KidOpts(blockSwitcher = true, blockReasons = false, timerWarnings = true)
        assertEquals(dev.now, opts(call(OptsRequest.OptsState(V2.T))))
        assertEquals(0, dev.writes)
    }

    @Test fun partialUpdateLeavesTheOthersAlone() {
        assertEquals(KidOpts(blockSwitcher = true, blockReasons = true, timerWarnings = true),
            opts(call(OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = true)))))
        assertEquals(KidOpts(blockSwitcher = true, blockReasons = false, timerWarnings = true),
            opts(call(OptsRequest.SetOpts(V2.T, KidOptsPatch(blockReasons = false)))))
        assertEquals(KidOpts(blockSwitcher = true, blockReasons = false, timerWarnings = false),
            opts(call(OptsRequest.SetOpts(V2.T, KidOptsPatch(timerWarnings = false)))))
        assertEquals(KidOpts(blockSwitcher = false, blockReasons = false, timerWarnings = false),
            opts(call(OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = false)))))
        assertEquals(dev.now, opts(call(OptsRequest.OptsState(V2.T))))
    }

    @Test fun idempotentAndLastWriterWinsWithNoRev() {
        val on = OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = true))
        val first = call(on)
        assertEquals(first, call(on)) // a retry after a lost reply: same answer
        assertEquals(first, call(on, PARENT_B))
        assertTrue(opts(first).blockSwitcher)
        // Mom turns it off after Dad turned it on: Mom's is in force (no rev, no conflict).
        assertFalse(opts(call(OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = false)), PARENT_B)).blockSwitcher)
        assertFalse(opts(call(OptsRequest.OptsState(V2.T))).blockSwitcher)
    }

    @Test fun optsNeverTouchTheRules() {
        val before = rules.current()
        call(OptsRequest.SetOpts(V2.T, KidOptsPatch(true, false, false)))
        assertEquals(before, rules.current())
        assertEquals(KidOpts(true, false, false), dev.now)
    }

    @Test fun aStorageFailureIsInternalAndChangesNothing() {
        dev.failWrites = true
        assertEquals(Outcome(Reply.Error(ErrorCode.INTERNAL), close = false), call(OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = true))))
        assertEquals(KidOpts(), dev.now)
        dev.failWrites = false
        assertTrue(opts(call(OptsRequest.SetOpts(V2.T, KidOptsPatch(blockSwitcher = true)))).blockSwitcher) // retry is safe
    }

    @Test fun repliesStayInsideThePrivacyContract() {
        val produced = mutableSetOf<String>()
        for (r in listOf(OptsRequest.OptsState(V2.T), OptsRequest.SetOpts(V2.T, KidOptsPatch(true, false, false)))) {
            produced += Privacy.fieldPaths(call(r).reply.toJson())
        }
        assertEquals(setOf("ok", "opts", "opts.blockSwitcher", "opts.blockReasons", "opts.timerWarnings"), produced)
        assertTrue(Privacy.REPLY_FIELD_PATHS.containsAll(produced))
        // exactly four opts paths, nothing nested deeper, nothing else new
        assertEquals(setOf("opts", "opts.blockSwitcher", "opts.blockReasons", "opts.timerWarnings"),
            Privacy.REPLY_FIELD_PATHS.filter { it == "opts" || it.startsWith("opts.") }.toSet())
        assertThrows(IllegalStateException::class.java) {
            Privacy.requireAllowed(Reply.OptsResult(KidOpts()).toJson().apply { getJSONObject("opts").put("blockedTimes", 3) })
        }
    }

    private fun JSONObject.toMap(): Map<String, Any?> = keySet().associateWith { get(it) }
}
