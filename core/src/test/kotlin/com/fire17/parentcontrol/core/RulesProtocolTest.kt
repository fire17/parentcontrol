package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesProtocolTest {
    private val rules = Fam.rules(
        once = listOf(Fam.once("dinner", "ארוחת ערב", Change(others = Access.LOCKED, calls = Calls.PARENTS, apps = listOf(AppAccess(Fam.WA, Access.OPEN))), from = V2.T, until = V2.T + 60_000, createdAt = V2.T)),
        resets = listOf(TimerReset(Fam.YT, V2.T)),
    ).copy(msg = "שלום", look = Look("galaxy-like", childMayChoose = true, childMayAsk = true))

    private val requests = listOf(
        RulesRequest.RulesState(V2.T),
        RulesRequest.SetRules(V2.T, 7, PassiveRules.of(rules)),
        RulesRequest.Act(V2.T, ActOp.AddOnce("op1", V2.once("tiktok", forMin = 30))),
        RulesRequest.Act(V2.T, ActOp.EndOnce("op2", "tiktok")),
        RulesRequest.Act(V2.T, ActOp.ResetTimer("op3", Fam.YT)),
        RulesRequest.Act(V2.T, ActOp.Answer("op4", V2.REQ1, true, V2.once("ok", forMin = 15))),
        RulesRequest.Act(V2.T, ActOp.Answer("op5", V2.REQ1, false)),
    )

    @Test fun wireNamesAreExactlyTheSpec() {
        assertEquals(listOf("rules_state", "set_rules", "act"), RulesCmd.entries.map { it.wire })
        assertEquals(listOf("APPLIED", "DUP", "EXPIRED", "GONE"), ActStatus.entries.map { it.name })
        // v1 cmd list is frozen (ProtocolTest pins it too)
        assertTrue(RulesCmd.entries.none { Cmd.fromWire(it.wire) != null })
    }

    @Test fun requestsRoundTrip() {
        for (r in requests) assertEquals(r, RulesRequest.fromJson(JSONObject(r.toJson().toString())))
        assertEquals(setOf("cmd", "now", "baseRev", "rules"), requests[1].toJson().keySet())
        assertEquals(PassiveRules.REQUIRED + PassiveRules.OPTIONAL, (requests[1] as RulesRequest.SetRules).rules.toJson().keySet())
    }

    @Test fun requestsAreStrict() {
        val bad = listOf(
            """{"cmd":"rules_state"}""", """{"cmd":"rules_state","now":1,"x":1}""", """{"cmd":"rules_state","now":-1}""",
            """{"cmd":"set_rules","now":1,"baseRev":1}""",
            // set_rules may not carry the active part or the kid's stamps
            """{"cmd":"set_rules","now":1,"baseRev":1,"rules":${JSONObject(PassiveRules.of(rules).toJson().toString()).put("once", org.json.JSONArray())}}""",
            """{"cmd":"set_rules","now":1,"baseRev":1,"rules":${JSONObject(PassiveRules.of(rules).toJson().toString()).put("rev", 9)}}""",
            """{"cmd":"act","now":1,"op":{"op":"nuke","opId":"a"}}""",
            """{"cmd":"act","now":1,"op":{"op":"reset_timer","opId":"A B","pkg":"com.x"}}""",
            """{"cmd":"act","now":1,"op":{"op":"end_once","opId":"a"}}""",
            """{"cmd":"act","now":1,"op":{"op":"answer","opId":"a","request":"zz","yes":true}}""",
            """{"cmd":"act","now":1,"op":{"op":"answer","opId":"a","request":"${V2.REQ1}","yes":false,"once":${V2.once("x", forMin = 5).toJson()}}}""",
        )
        for (t in bad) assertThrows(t, WireFormatException::class.java) { RulesRequest.fromJson(JSONObject(t)) }
    }

    private val replies = listOf(
        RulesCmd.RULES_STATE to Reply.RulesState(rules, listOf(V2.appReq(), ChildRequest(V2.REQ2, RequestKind.NEW_LOOK, note = "סגנון חלל", at = 60_000)), timeOk = true),
        RulesCmd.SET_RULES to Reply.RulesResult(true, rules),
        RulesCmd.SET_RULES to Reply.RulesResult(false, rules),
        RulesCmd.ACT to Reply.ActResult(ActStatus.EXPIRED, rules),
    )

    @Test fun repliesRoundTripAndAreStrict() {
        for ((cmd, r) in replies) assertEquals(r, Reply.fromJson(cmd, JSONObject(r.toJson().toString())))
        for (cmd in RulesCmd.entries) assertEquals(Reply.Error(ErrorCode.BAD_REQUEST), Reply.fromJson(cmd, Reply.Error(ErrorCode.BAD_REQUEST).toJson()))
        assertEquals(setOf("ok", "v", "rules", "requests", "timeOk"), replies[0].second.toJson().keySet())
        assertEquals(2, replies[0].second.toJson().getInt("v"))
        assertThrows(WireFormatException::class.java) { Reply.fromJson(RulesCmd.ACT, replies[3].second.toJson().put("usedMs", 5)) }
        assertThrows(WireFormatException::class.java) { Reply.fromJson(RulesCmd.ACT, replies[3].second.toJson().put("st", "MAYBE")) }
        assertThrows(WireFormatException::class.java) { Reply.fromJson(RulesCmd.RULES_STATE, replies[0].second.toJson().put("v", 1)) }
        assertThrows(WireFormatException::class.java) { Reply.RulesState(rules, List(4) { V2.appReq(id = "000000000000000$it") }, true) }
    }

    @Test fun deepestReplyIsWithinTheDepthCap() {
        val text = replies[0].second.toJson().toString()
        assertTrue(StrictObj.maxDepth(text) <= Limits.MAX_JSON_DEPTH)
        assertEquals(replies[0].second, Reply.fromJson(RulesCmd.RULES_STATE, StrictObj.parseObject(text, "reply")))
    }
}
