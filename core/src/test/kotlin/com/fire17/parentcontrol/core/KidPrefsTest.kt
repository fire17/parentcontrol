package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** `prefs_state` / `set_prefs` (KidPrefs.kt): codec, tolerant decode, refusal, auth, the old-kid probe, opts untouched. */
class KidPrefsTest {

    private class MemPrefs(var now: KidPrefs = KidPrefs()) : PrefsDevice {
        var writes = 0
        var failWrites = false
        override fun prefs() = now
        override fun setPrefs(patch: KidPrefsPatch): KidPrefs {
            if (failWrites) throw java.io.IOException("disk full")
            writes++
            now = patch.applyTo(now)
            return now
        }
    }

    private val policies = PolicyStore(MemStorage())
    private val parents = MemParents().apply { pin(PinnedParent(PARENT_A, "אבא", 0)) }
    private val dev = MemPrefs()
    private val s = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice(), FakeClock(V2.T),
        rules = RulesStore(MemRulesStorage(), policies), rulesDevice = FakeRulesDevice(), prefsDevice = dev)
    private val bad = Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false)
    private val authFail = Outcome(Reply.Error(ErrorCode.AUTH), close = true)

    private fun raw(text: String, who: String = PARENT_A) = s.handleFrame(who, JSONObject(text))
    private fun call(r: PrefsRequest, who: String = PARENT_A) = s.handleFrame(who, JSONObject(r.toJson().toString()))

    // ---- codec ------------------------------------------------------------------------------

    @Test fun defaultIsRegular() {
        assertEquals(SwitcherMode.REGULAR, KidPrefs().switcher)
        assertEquals(SwitcherMode.REGULAR, SwitcherMode.DEFAULT)
        assertEquals(listOf("regular", "ours", "blocked"), SwitcherMode.entries.map { it.wire })
    }

    @Test fun requestsRoundTripOnTheWire() {
        val st = PrefsRequest.PrefsState(V2.T)
        assertEquals(mapOf("cmd" to "prefs_state", "now" to V2.T), st.toJson().toMap())
        assertEquals(st, PrefsRequest.fromJson(JSONObject(st.toJson().toString())))
        for (m in SwitcherMode.entries) {
            val r = PrefsRequest.SetPrefs(V2.T, KidPrefsPatch(m))
            assertEquals("""{"cmd":"set_prefs","now":${V2.T},"prefs":{"switcher":"${m.wire}"}}""".let(::JSONObject).toMap(), r.toJson().toMap())
            assertEquals(r, PrefsRequest.fromJson(JSONObject(r.toJson().toString())))
        }
    }

    @Test fun repliesRoundTripAndCarryOnlyTheContractPaths() {
        for (m in SwitcherMode.entries) {
            val st = Reply.PrefsResult(KidPrefs(m))
            assertEquals(setOf("ok", "prefs", "prefs.switcher"), Privacy.fieldPaths(st.toJson()))
            assertEquals(st, PrefsReplies.fromJson(PrefsCmd.PREFS_STATE, JSONObject(st.toJson().toString())))
            for (a in listOf(true, false)) {
                val set = Reply.PrefsResult(KidPrefs(m), a)
                assertEquals(setOf("ok", "prefs", "prefs.switcher", "applied"), Privacy.fieldPaths(set.toJson()))
                assertEquals(set, PrefsReplies.fromJson(PrefsCmd.SET_PREFS, JSONObject(set.toJson().toString())))
            }
        }
        assertEquals(Reply.Error(ErrorCode.BAD_REQUEST), PrefsReplies.fromJson(PrefsCmd.PREFS_STATE, JSONObject("""{"ok":false,"error":"bad_request"}""")))
    }

    // ---- tolerance: the next setting needs no new command ------------------------------------

    @Test fun unknownKeysAreIgnoredEverywhere() {
        // request: an extra top-level key and an unknown setting next to a known one
        val o = call(PrefsRequest.PrefsState(V2.T))
        assertEquals(Reply.PrefsResult(KidPrefs()), o.reply)
        val r = raw("""{"cmd":"set_prefs","now":${V2.T},"later":1,"prefs":{"switcher":"ours","nightLight":true}}""")
        assertEquals(Reply.PrefsResult(KidPrefs(SwitcherMode.OURS), applied = true), r.reply)
        assertEquals(KidPrefs(SwitcherMode.OURS), dev.now)
        // a newer kid's reply with a field this parent does not know still decodes
        val newer = JSONObject("""{"ok":true,"prefs":{"switcher":"blocked","nightLight":true},"applied":true,"extra":5}""")
        assertEquals(Reply.PrefsResult(KidPrefs(SwitcherMode.BLOCKED), true), PrefsReplies.fromJson(PrefsCmd.SET_PREFS, newer))
        // only-unknown settings: nothing stored, applied (nothing was refused), current value echoed
        val before = dev.writes
        assertEquals(Reply.PrefsResult(KidPrefs(SwitcherMode.OURS), applied = true), raw("""{"cmd":"set_prefs","now":1,"prefs":{"nightLight":true}}""").reply)
        assertEquals(before, dev.writes)
    }

    @Test fun anUnknownValueIsRefusedAndTheKidsCurrentValueEchoed() {
        dev.now = KidPrefs(SwitcherMode.BLOCKED)
        val r = raw("""{"cmd":"set_prefs","now":${V2.T},"prefs":{"switcher":"floating"}}""")
        assertEquals(Reply.PrefsResult(KidPrefs(SwitcherMode.BLOCKED), applied = false), r.reply)
        assertFalse(r.close)
        assertEquals(0, dev.writes)
        assertEquals(setOf(KidPrefs.KEY_SWITCHER), KidPrefsPatch.fromJson(JSONObject("""{"switcher":"floating"}""")).refused)
    }

    @Test fun aWrongTypeOrMissingFieldIsABrokenRequest() {
        for (t in listOf(
            """{"cmd":"set_prefs","now":1,"prefs":{"switcher":true}}""",
            """{"cmd":"set_prefs","now":1,"prefs":{"switcher":null}}""",
            """{"cmd":"set_prefs","now":1}""",
            """{"cmd":"set_prefs","now":1,"prefs":"ours"}""",
            """{"cmd":"prefs_state"}""",
            """{"cmd":"prefs_state","now":-1}""",
        )) assertEquals(t, bad, raw(t))
        assertEquals(0, dev.writes)
        // a newer kid's value this side does not know: decoded as unknown (null), never mapped to a known one
        assertEquals(Reply.PrefsResult(KidPrefs(null)), PrefsReplies.fromJson(PrefsCmd.PREFS_STATE, JSONObject("""{"ok":true,"prefs":{"switcher":"future"}}""")))
        // a wrong type is still a broken reply
        assertThrows(WireFormatException::class.java) { PrefsReplies.fromJson(PrefsCmd.PREFS_STATE, JSONObject("""{"ok":true,"prefs":{"switcher":3}}""")) }
        // and a kid never encodes an unknown value
        assertThrows(IllegalStateException::class.java) { KidPrefs(null).toJson() }
    }

    // ---- auth, probe, failures -------------------------------------------------------------

    @Test fun onlyPinnedParentsAndNoPin() {
        assertEquals(authFail, call(PrefsRequest.PrefsState(V2.T), PARENT_B))
        assertEquals(authFail, call(PrefsRequest.SetPrefs(V2.T, KidPrefsPatch(SwitcherMode.OURS)), PARENT_B))
        assertEquals(authFail, raw("""{"cmd":"set_prefs","garbage":1}""", PARENT_B)) // strangers learn nothing
        assertEquals(0, dev.writes)
        assertEquals(KidPrefs(SwitcherMode.OURS), (call(PrefsRequest.SetPrefs(V2.T, KidPrefsPatch(SwitcherMode.OURS))).reply as Reply.PrefsResult).prefs)
    }

    @Test fun aKidWithoutPrefsAnswersBadRequestTheProbe() {
        val old = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice(), FakeClock(V2.T), rules = RulesStore(MemRulesStorage(), policies))
        assertEquals(bad, old.handleFrame(PARENT_A, PrefsRequest.PrefsState(V2.T).toJson()))
        assertEquals(bad, old.handleFrame(PARENT_A, PrefsRequest.SetPrefs(V2.T, KidPrefsPatch(SwitcherMode.OURS)).toJson()))
    }

    @Test fun storageFailureIsInternalAndIdempotentRetryWorks() {
        dev.failWrites = true
        assertEquals(Reply.Error(ErrorCode.INTERNAL), call(PrefsRequest.SetPrefs(V2.T, KidPrefsPatch(SwitcherMode.OURS))).reply)
        dev.failWrites = false
        repeat(2) { assertEquals(Reply.PrefsResult(KidPrefs(SwitcherMode.OURS), true), call(PrefsRequest.SetPrefs(V2.T, KidPrefsPatch(SwitcherMode.OURS))).reply) }
    }

    @Test fun optsCommandsAreByteForByteUnchanged() {
        // the strict opts decoder still refuses any new key, so nothing about prefs can leak into it
        assertThrows(WireFormatException::class.java) { KidOpts.fromJson(JSONObject("""{"blockSwitcher":true,"blockReasons":true,"timerWarnings":true,"switcher":"ours"}""")) }
        assertEquals(setOf("blockSwitcher", "blockReasons", "timerWarnings"), KidOpts.FIELDS)
        assertEquals(setOf("ok", "opts", "opts.blockSwitcher", "opts.blockReasons", "opts.timerWarnings"), Privacy.fieldPaths(Reply.OptsResult(KidOpts()).toJson()))
        assertNull(PrefsCmd.fromWire("opts_state"))
        assertTrue(OptsCmd.fromWire("prefs_state") == null && Cmd.fromWire("set_prefs") == null && RulesCmd.fromWire("set_prefs") == null)
    }
}
