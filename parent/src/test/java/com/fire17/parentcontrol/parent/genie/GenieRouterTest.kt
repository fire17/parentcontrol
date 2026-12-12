package com.fire17.parentcontrol.parent.genie

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Genie link's parser + router decisions (genie/PROTOCOL.md), with a fake parent app. No Android. */
class GenieRouterTest {

    /** Two children: 1 online with lists, 2 offline with no lists (PARTIAL/LIMITED → NEEDS_APP). */
    private class FakeActions(var kids: MutableList<SlotState> = mutableListOf(
        SlotState(1, "FULL", lockOn = false, waiting = false),
        SlotState(2, "FULL", lockOn = false, waiting = false),
    )) : GenieActions {
        val applied = mutableListOf<Pair<GenieAction, Int>>()
        var throwOn: Int? = null

        override fun status(): List<SlotState> = kids.toList()

        override suspend fun apply(action: GenieAction, childSlot: Int): Applied {
            if (throwOn == childSlot) throw IllegalStateException("boom")
            val k = kids[childSlot - 1]
            if (childSlot == 2 && (action == GenieAction.PARTIAL || action == GenieAction.LIMITED)) return Applied(Outcome.NEEDS_APP)
            if (action == GenieAction.END_LOCK && !k.lockOn) return Applied(Outcome.SENT, "no_lock") // nothing to end: nothing sent
            applied += action to childSlot
            if (childSlot == 2) { kids[1] = k.copy(waiting = true); return Applied(Outcome.WAITING) }
            kids[0] = when (action) {
                GenieAction.LOCK_ALL -> k.copy(lockOn = true)
                GenieAction.END_LOCK -> k.copy(lockOn = false)
                else -> k.copy(mode = action.name)
            }
            return Applied(Outcome.SENT)
        }
    }

    private class MemLog : GenieLogBook {
        val rows = mutableListOf<JSONObject>()
        override fun append(row: JSONObject) { rows += row }
        override fun last(n: Int) = rows.takeLast(n)
        override fun total() = rows.size
    }

    private var bound = true
    private var on = true
    private val actions = FakeActions()
    private val log = MemLog()
    private val sets = mutableListOf<JSONObject>()
    private var diagLines = listOf("+0s start api=34 carried=0.2.0-next/2 watch_last=-", "+1s state Failed reason=WATCH_NOT_FOUND detail=-")
    private val router = GenieRouter(actions, { bound }, { on }, { JSONObject().put("app", "parentcontrol-genie") }, log, { 1_000L }, { sets += it }, { diagLines })

    private fun send(json: String) = runBlocking { router.handle(json.toByteArray()) }

    // ---- parser ----

    @Test fun parseKnownVerbs() {
        assertEquals(GenieCommand.Ping, GenieCommand.parse("""{"cmd":"ping"}""".toByteArray()))
        assertEquals(GenieCommand.Status, GenieCommand.parse("""{"cmd":"status"}""".toByteArray()))
        assertEquals(GenieCommand.Change(GenieAction.LOCK_ALL, null), GenieCommand.parse("""{"cmd":"set","action":"LOCK_ALL"}""".toByteArray()))
        assertEquals(GenieCommand.Change(GenieAction.END_LOCK, 2), GenieCommand.parse("""{"cmd":"set","action":"END_LOCK","slot":2}""".toByteArray()))
        assertEquals(GenieCommand.Change(GenieAction.FULL, null), GenieCommand.parse("""{"cmd":"set","action":"FULL","slot":null}""".toByteArray()))
        assertEquals(GenieCommand.ReadLog(20), GenieCommand.parse("""{"cmd":"log"}""".toByteArray()))
        assertEquals(GenieCommand.ReadLog(200), GenieCommand.parse("""{"cmd":"log","n":100000}""".toByteArray()))
        assertEquals(GenieCommand.ReadLog(1), GenieCommand.parse("""{"cmd":"log","n":-4}""".toByteArray()))
    }

    @Test fun parseRefusesEverythingElse() {
        fun bad(s: String) = (GenieCommand.parse(s.toByteArray()) as GenieCommand.Bad).error
        assertEquals("bad json", bad("not json"))
        assertEquals("unknown_cmd", bad("""{"cmd":"apps"}"""))
        assertEquals("unknown_cmd", bad("""{"cmd":"unbind"}"""))
        assertEquals("unknown_cmd", bad("""{"cmd":"pair"}"""))
        assertEquals("unknown_cmd", bad("""{}"""))
        assertEquals("bad_action", bad("""{"cmd":"set"}"""))
        assertEquals("bad_action", bad("""{"cmd":"set","action":"lock_all"}"""))
        assertEquals("bad_action", bad("""{"cmd":"set","action":"WIPE"}"""))
        assertEquals("bad_action", bad("""{"cmd":"set","action":1}"""))
        assertEquals("bad_slot", bad("""{"cmd":"set","action":"FULL","slot":"1"}"""))
        assertEquals("bad_slot", bad("""{"cmd":"set","action":"FULL","slot":1.5}"""))
        assertEquals("bad_slot", bad("""{"cmd":"set","action":"FULL","slot":true}"""))
    }

    // ---- router: the gates, in order ----

    @Test fun notBoundAnswersUnpairedAndEndsTheSession() {
        bound = false
        val r = send("""{"cmd":"set","action":"LOCK_ALL"}""")
        assertEquals("unpaired", r.json.getString("error"))
        assertTrue(r.endSession)
        assertTrue(actions.applied.isEmpty())
    }

    @Test fun switchOffAnswersOffAndAppliesNothing() {
        on = false
        val r = send("""{"cmd":"set","action":"LOCK_ALL","slot":1}""")
        assertEquals("off", r.json.getString("error"))
        assertEquals("OFF", r.json.getString("outcome"))
        assertFalse(r.endSession)
        assertTrue(actions.applied.isEmpty())
        assertEquals("OFF", log.rows.last().getString("outcome"))
        assertEquals("OFF", send("""{"cmd":"status"}""").json.getString("outcome"))
    }

    @Test fun unknownVerbAndActionAreRefusedAndLoggedWithoutTheRemoteString() {
        assertEquals("unknown_cmd", send("""{"cmd":"wipe_everything"}""").json.getString("error"))
        assertEquals("bad_action", send("""{"cmd":"set","action":"RESET"}""").json.getString("error"))
        assertTrue(actions.applied.isEmpty())
        assertEquals(listOf("invalid", "invalid"), log.rows.map { it.getString("cmd") })
        assertFalse(log.rows.any { it.toString().contains("wipe") || it.toString().contains("RESET") })
    }

    @Test fun badSlotAndNoChildren() {
        assertEquals("bad_slot", send("""{"cmd":"set","action":"FULL","slot":3}""").json.getString("error"))
        assertEquals("bad_slot", send("""{"cmd":"set","action":"FULL","slot":0}""").json.getString("error"))
        actions.kids.clear()
        assertEquals("no_children", send("""{"cmd":"set","action":"FULL"}""").json.getString("error"))
        assertTrue(actions.applied.isEmpty())
    }

    // ---- router: set ----

    @Test fun lockOneChildIsSentAndShowsInStatusAndLog() {
        val r = send("""{"cmd":"set","action":"LOCK_ALL","slot":1}""").json
        assertEquals("SENT", r.getString("outcome"))
        val s = r.getJSONArray("slots").getJSONObject(0)
        assertEquals(1, s.getInt("slot")); assertTrue(s.getBoolean("lock_on")); assertEquals("SENT", s.getString("outcome"))
        assertEquals(listOf(GenieAction.LOCK_ALL to 1), actions.applied)
        val row = log.rows.last()
        assertEquals("set", row.getString("cmd")); assertEquals("LOCK_ALL", row.getString("action"))
        assertEquals(1, row.getInt("slot")); assertEquals("SENT", row.getString("outcome")); assertEquals(1_000L, row.getLong("t"))
        assertEquals(row, sets.single())
        val st = send("""{"cmd":"status"}""").json.getJSONArray("slots").getJSONObject(0)
        assertTrue(st.getBoolean("lock_on"))
    }

    @Test fun allChildrenOutcomeIsTheWorst() {
        val r = send("""{"cmd":"set","action":"LOCK_ALL"}""").json
        assertEquals("WAITING", r.getString("outcome"))
        assertEquals(listOf("SENT", "WAITING"), (0 until 2).map { r.getJSONArray("slots").getJSONObject(it).getString("outcome") })
        assertTrue(log.rows.last().isNull("slot"))
        val p = send("""{"cmd":"set","action":"PARTIAL"}""").json
        assertEquals("NEEDS_APP", p.getString("outcome"))
        actions.throwOn = 1
        assertEquals("FAILED", send("""{"cmd":"set","action":"FULL"}""").json.getString("outcome"))
    }

    @Test fun partialAndLimitedWithoutListsAreNeverApplied() {
        for (a in listOf("PARTIAL", "LIMITED")) {
            val r = send("""{"cmd":"set","action":"$a","slot":2}""").json
            assertEquals("NEEDS_APP", r.getString("outcome"))
        }
        assertTrue(actions.applied.none { it.second == 2 })
    }

    @Test fun endLockWithNoLockSendsNothing() {
        val r = send("""{"cmd":"set","action":"END_LOCK","slot":1}""").json
        assertEquals("SENT", r.getString("outcome"))
        assertEquals("no_lock", r.getJSONArray("slots").getJSONObject(0).getString("note"))
        assertTrue(actions.applied.isEmpty())
    }

    @Test fun eachModeIsSent() {
        for (m in listOf("FULL", "PARTIAL", "LIMITED")) {
            val r = send("""{"cmd":"set","action":"$m","slot":1}""").json
            assertEquals("SENT", r.getString("outcome"))
            assertEquals(m, r.getJSONArray("slots").getJSONObject(0).getString("mode"))
        }
    }

    // ---- router: ping / status / log ----

    @Test fun pingStatusAndLog() {
        val p = send("""{"cmd":"ping"}""").json
        assertTrue(p.getBoolean("ok")); assertEquals(2, p.getInt("children")); assertEquals("parentcontrol-genie", p.getString("app"))
        val s = send("""{"cmd":"status"}""").json
        assertEquals(2, s.getJSONArray("slots").length())
        assertTrue(s.getJSONArray("slots").getJSONObject(0).has("mode"))
        assertFalse(s.toString().contains("name"))
        val before = log.rows.size
        val l = send("""{"cmd":"log","n":1}""").json
        assertEquals(1, l.getJSONArray("rows").length())
        assertEquals(before, l.getInt("total"))
        assertEquals(before, log.rows.size) // reading the log does not grow it
        send("""{"cmd":"ping"}""")
        assertEquals(before, log.rows.size) // nor does ping
    }

    @Test fun diagIsReadOnlyLoggedAndCarriesOnlyDiagLines() {
        val before = actions.applied.size
        val r = send("""{"cmd":"diag"}""").json
        assertTrue(r.getBoolean("ok"))
        assertEquals(2, r.getInt("count"))
        assertEquals("+1s state Failed reason=WATCH_NOT_FOUND detail=-", r.getJSONArray("lines").getString(1))
        assertEquals("nothing applied", before, actions.applied.size)
        // the Genie page's log shows that diag was read
        assertEquals("diag", log.rows.last().getString("cmd"))
        // only the reply's known keys
        assertEquals(setOf("ok", "lines", "count"), r.keys().asSequence().toSet())
        // lines that are not Diag-shaped are dropped (defence in depth)
        diagLines = listOf("+0s fine", "name=נועה", "no plus", "+1s " + "x".repeat(400), "+2s multi\nline")
        val r2 = send("""{"cmd":"diag"}""").json
        assertEquals(1, r2.getInt("count"))
        assertEquals("+0s fine", r2.getJSONArray("lines").getString(0))
        // switch off: diag answers OFF like every other verb
        on = false
        assertEquals("off", send("""{"cmd":"diag"}""").json.getString("error"))
    }

    @Test fun customDayModeIsNull() {
        actions.kids[0] = actions.kids[0].copy(mode = null)
        val s = send("""{"cmd":"status"}""").json.getJSONArray("slots").getJSONObject(0)
        assertTrue(s.isNull("mode"))
    }

    // ---- when the link may run ----

    @Test fun shouldRun() {
        assertFalse(GenieRules.shouldRun(switchOn = false, paused = false, bound = true, pairingOpen = true))
        assertFalse(GenieRules.shouldRun(switchOn = true, paused = true, bound = true, pairingOpen = false))
        assertFalse(GenieRules.shouldRun(switchOn = true, paused = false, bound = false, pairingOpen = false))
        assertTrue(GenieRules.shouldRun(switchOn = true, paused = false, bound = true, pairingOpen = false))
        assertTrue(GenieRules.shouldRun(switchOn = true, paused = false, bound = false, pairingOpen = true))
    }

    // ---- the pairing window (GenieWindow) ----

    private val t0 = 10_000_000L
    private val open = GenieWindow.Pairing("K7MPQ2", t0, 0)

    @Test fun staleOrMissingCodeIsRefusedAndNothingIsMinted() {
        val later = t0 + GenieWindow.TTL_MS + 1
        val stale = GenieWindow.decide(bound = false, tokenMatches = false, p = open, codeMatches = true, now = later)
        assertEquals(GenieWindow.Verdict.REFUSE_CLOSED, stale.verdict)
        assertEquals(open, stale.next) // unchanged: no new code, no new codeAt
        val none = GenieWindow.decide(false, false, GenieWindow.Pairing.CLOSED, codeMatches = false, now = t0)
        assertEquals(GenieWindow.Verdict.REFUSE_CLOSED, none.verdict)
        assertEquals(GenieWindow.Pairing.CLOSED, none.next)
        assertFalse(GenieWindow.isOpen(open, later))
        assertFalse(GenieWindow.isOpen(open, t0 - 1)) // a clock set back does not open it either
    }

    @Test fun rightCodeInTheWindowPairsAndTheCodeDies() {
        val s = GenieWindow.decide(false, false, open, codeMatches = true, now = t0 + GenieWindow.TTL_MS)
        assertEquals(GenieWindow.Verdict.PAIR, s.verdict)
        assertNull(s.next.code)
    }

    @Test fun wrongTriesNeverExtendTheWindowAndTheFifthCloses() {
        var p = open
        for (i in 1..4) {
            val s = GenieWindow.decide(false, false, p, codeMatches = false, now = t0 + i * 60_000L)
            assertEquals(GenieWindow.Verdict.REFUSE_WRONG, s.verdict)
            assertEquals(t0, s.next.codeAt) // the clock never moves
            assertEquals("K7MPQ2", s.next.code)
            p = s.next
        }
        val fifth = GenieWindow.decide(false, false, p, codeMatches = false, now = t0 + 5 * 60_000L)
        assertEquals(GenieWindow.Verdict.REFUSE_AND_CLOSE, fifth.verdict)
        assertEquals(GenieWindow.Pairing.CLOSED, fifth.next)
        // closed: even the old right code is refused now, and nothing reopens it
        val after = GenieWindow.decide(false, false, fifth.next, codeMatches = false, now = t0 + 6 * 60_000L)
        assertEquals(GenieWindow.Verdict.REFUSE_CLOSED, after.verdict)
        assertFalse(GenieWindow.isOpen(after.next, t0 + 6 * 60_000L))
    }

    @Test fun onlyTheParentMintsAndOnlyWhenNoCodeIsLive() {
        assertTrue(GenieWindow.needsNewCode(bound = false, p = GenieWindow.Pairing.CLOSED, now = t0))
        assertFalse(GenieWindow.needsNewCode(bound = false, p = open, now = t0 + 1)) // live: the same code stays
        assertTrue(GenieWindow.needsNewCode(bound = false, p = open, now = t0 + GenieWindow.TTL_MS + 1))
        assertFalse(GenieWindow.needsNewCode(bound = true, p = GenieWindow.Pairing.CLOSED, now = t0))
    }

    @Test fun aRedrawNeverReopensAWindowThatFiveWrongCodesClosed() {
        // The page is open with a live code; five wrong codes arrive; the page redraws (link change, log refresh, rotation).
        var p = open
        repeat(5) { i -> p = GenieWindow.decide(false, false, p, codeMatches = false, now = t0 + i * 1000L).next }
        assertEquals(GenieWindow.Pairing.CLOSED, p)
        val now = t0 + 10_000L
        assertFalse(GenieWindow.shouldMint(GenieWindow.Trigger.PAGE_REFRESH, switchOn = true, bound = false, p = p, now = now))
        // Only the parent's own action reopens it: Share, or entering the page again (or the switch turned on).
        assertTrue(GenieWindow.shouldMint(GenieWindow.Trigger.SHARE, switchOn = true, bound = false, p = p, now = now))
        assertTrue(GenieWindow.shouldMint(GenieWindow.Trigger.PAGE_ENTRY, switchOn = true, bound = false, p = p, now = now))
        assertTrue(GenieWindow.shouldMint(GenieWindow.Trigger.SWITCH_ON, switchOn = true, bound = false, p = p, now = now))
    }

    @Test fun mintTriggers() {
        val closed = GenieWindow.Pairing.CLOSED
        for (t in GenieWindow.Trigger.entries) {
            assertFalse("bound: $t never mints", GenieWindow.shouldMint(t, switchOn = true, bound = true, p = closed, now = t0))
            assertFalse("live code: $t keeps it", GenieWindow.shouldMint(t, switchOn = true, bound = false, p = open, now = t0 + 1))
        }
        assertFalse(GenieWindow.shouldMint(GenieWindow.Trigger.PAGE_ENTRY, switchOn = false, bound = false, p = closed, now = t0))
        assertFalse(GenieWindow.shouldMint(GenieWindow.Trigger.PAGE_REFRESH, switchOn = true, bound = false, p = closed, now = t0))
    }

    @Test fun boundPhoneIgnoresTheWindow() {
        for (p in listOf(open, GenieWindow.Pairing.CLOSED, open.copy(fails = 4))) {
            assertEquals(GenieWindow.Verdict.TOKEN_OK, GenieWindow.decide(true, tokenMatches = true, p = p, codeMatches = false, now = t0 + 99 * GenieWindow.TTL_MS).verdict)
            val bad = GenieWindow.decide(true, tokenMatches = false, p = p, codeMatches = true, now = t0)
            assertEquals(GenieWindow.Verdict.REFUSE_BOUND, bad.verdict)
            assertEquals(p, bad.next) // a refused token changes nothing
        }
    }

    @Test fun pairingToStringHidesTheCode() {
        assertFalse(open.toString().contains("K7MPQ2"))
    }

    @Test fun actionParseIsExact() {
        assertEquals(GenieAction.LOCK_ALL, GenieAction.parse("LOCK_ALL"))
        assertNull(GenieAction.parse("lock_all"))
        assertNull(GenieAction.parse(null))
        assertNull(GenieAction.parse(""))
    }
}
