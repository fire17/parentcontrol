package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The v2 commands through the real [KidSession] (auth, probe, CAS, act, v1 coexistence §6.3). */
class KidSessionRulesTest {
    private val policies = PolicyStore(MemStorage())
    private val rulesStorage = MemRulesStorage()
    private val rules = RulesStore(rulesStorage, policies)
    private val parents = MemParents().apply { pin(PinnedParent(PARENT_A, "אבא", 0)); pin(PinnedParent(PARENT_B, "אמא", 0)) }
    private val clock = FakeClock(V2.T)
    private val dev = FakeRulesDevice()
    private val s = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice(), clock, rules = rules, rulesDevice = dev)
    private val authFail = Outcome(Reply.Error(ErrorCode.AUTH), close = true)
    private val bad = Outcome(Reply.Error(ErrorCode.BAD_REQUEST), close = false)

    private fun frame(r: RulesRequest) = JSONObject(r.toJson().toString())
    private fun call(r: RulesRequest, who: String = PARENT_A) = s.handleFrame(who, frame(r))
    private fun state() = call(RulesRequest.RulesState(V2.T)).reply as Reply.RulesState

    @Test fun v1OnlyKidAnswersBadRequestToEveryV2CmdAndStaysOpen() {
        val v1 = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice(), clock)
        for (r in listOf(RulesRequest.RulesState(1), RulesRequest.SetRules(1, 0, V2.passive()), RulesRequest.Act(1, ActOp.EndOnce("a", "b"))))
            assertEquals(bad, v1.handleFrame(PARENT_A, frame(r)))
        assertEquals(authFail, v1.handleFrame(STRANGER, frame(RulesRequest.RulesState(1))))
    }

    @Test fun strangersGetAuthAndChangeNothing() {
        assertEquals(authFail, call(RulesRequest.RulesState(1), STRANGER))
        assertEquals(authFail, call(RulesRequest.SetRules(1, 0, V2.passive()), STRANGER))
        assertEquals(authFail, s.handleFrame(STRANGER, JSONObject("""{"cmd":"set_rules"}"""))) // malformed from a stranger
        assertEquals(0, rulesStorage.writes)
        assertEquals(bad, s.handleFrame(PARENT_A, JSONObject("""{"cmd":"set_rules"}""")))
    }

    @Test fun rulesStateIsTheProbeAndCarriesWaitingRequestsAndTimeOk() {
        dev.waiting += V2.appReq()
        val st = state()
        assertEquals(2, st.v); assertFalse(st.timeOk) // no trusted clock wired → not ok
        assertEquals(listOf(V2.appReq()), st.requests)
        assertEquals(listOf(V2.T), dev.anchors) // the parent's now is handed to the kid as an anchor
        dev.trusted = TrustedTime(V2.T + 5, ok = true)
        assertTrue(state().timeOk)
    }

    @Test fun setRulesCasThroughTheSession() {
        val base0 = state().rules.baseRev
        val a = call(RulesRequest.SetRules(V2.T, base0, V2.passive())).reply as Reply.RulesResult
        assertTrue(a.applied); assertEquals(PARENT_A, a.rules.setBy); assertEquals(V2.T, a.rules.ts)
        val b = call(RulesRequest.SetRules(V2.T, base0, V2.passive(weekly = emptyList())), PARENT_B).reply as Reply.RulesResult
        assertFalse(b.applied); assertEquals(a.rules, b.rules) // mom sees dad's version
        // a rule naming this phone's own app is a bad_request and stores nothing
        val own = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(Fam.OWN, Access.LOCKED)))
        assertEquals(bad, call(RulesRequest.SetRules(V2.T, a.rules.baseRev, V2.passive(base = own))))
        assertEquals(a.rules, state().rules)
    }

    @Test fun actThroughTheSessionUsesTrustedTime() {
        dev.trusted = TrustedTime(V2.T + 1000, ok = true)
        val r = call(RulesRequest.Act(V2.T, ActOp.AddOnce("op1", V2.once("t", forMin = 30)))).reply as Reply.ActResult
        assertEquals(ActStatus.APPLIED, r.st); assertEquals(V2.T + 1000, r.rules.once.single().from)
        assertEquals(ActStatus.DUP, (call(RulesRequest.Act(V2.T, ActOp.AddOnce("op1", V2.once("t", forMin = 30)))).reply as Reply.ActResult).st)
        assertEquals(bad, call(RulesRequest.Act(V2.T, ActOp.ResetTimer("op2", Fam.WA)))) // no timer on WhatsApp
        // pruned on read once it ended
        dev.trusted = TrustedTime(V2.T + 31 * 60_000L, ok = true)
        assertEquals(emptyList<Once>(), state().rules.once)
    }

    @Test fun answerTellsTheKidAndHidesTheRequest() {
        dev.waiting += V2.appReq()
        val yes = ActOp.Answer("op1", V2.REQ1, true, V2.once("dadok", forMin = 30, change = Change(apps = listOf(AppAccess(Fam.TIKTOK, Access.OPEN)))))
        assertEquals(ActStatus.APPLIED, (call(RulesRequest.Act(V2.T, yes)).reply as Reply.ActResult).st)
        assertEquals(listOf(V2.REQ1 to true), dev.answered)
        dev.waiting += V2.appReq() // even if the kid failed to drop it, it is not reported again
        assertEquals(emptyList<ChildRequest>(), state().requests)
        assertEquals(ActStatus.GONE, (call(RulesRequest.Act(V2.T, ActOp.Answer("op2", V2.REQ1, false)), PARENT_B).reply as Reply.ActResult).st)
    }

    @Test fun actWriteFailureIsInternalAndRetrySafe() {
        rulesStorage.throwOnWrite += PolicyStorage.Slot.PRIMARY
        val op = RulesRequest.Act(V2.T, ActOp.AddOnce("op1", V2.once("t", forMin = 30)))
        assertEquals(Outcome(Reply.Error(ErrorCode.INTERNAL), false), call(op))
        rulesStorage.throwOnWrite.clear()
        assertEquals(ActStatus.APPLIED, (call(op).reply as Reply.ActResult).st)
    }

    @Test fun v1StateAndSetPolicyAfterV2() {
        val p = policy(Mode.PARTIAL, rev = 1, allow = listOf(Fam.WA))
        assertEquals(p.copy(setBy = PARENT_A, ts = V2.T), (s.handle(PARENT_A, Request.SetPolicy(p)).reply as Reply.PolicyResult).policy)
        assertEquals(p.copy(setBy = PARENT_A, ts = V2.T), (s.handle(PARENT_A, Request.State).reply as Reply.State).policy)
        val after = call(RulesRequest.SetRules(V2.T, 1, V2.passive())).reply as Reply.RulesResult
        assertTrue(after.applied)
        val st = (s.handle(PARENT_B, Request.State).reply as Reply.State).policy
        assertEquals(RulesMigration.project(after.rules), st); assertEquals(after.rules.rev, st.rev)
        assertEquals(bad, s.handle(PARENT_B, Request.SetPolicy(policy(Mode.FULL, rev = 9)))) // → DROP_REJECTED on the old parent
        assertEquals(after.rules, state().rules)
    }
}
