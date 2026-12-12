package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.reflect.KClass

/**
 * PINS THE PRIVACY CONTRACT (DESIGN §Privacy contract). Every kid → parent reply type is built
 * with every optional/collection field populated, encoded, and the union of the field paths it
 * produces must EQUAL [Privacy.REPLY_FIELD_PATHS], which must equal the explicit list below.
 *
 * Adding a field to any reply (or to Policy / Health / AppInfo / Contact, which replies embed)
 * changes the produced set and fails this test. Adding a new Reply subclass without listing it
 * here fails [everyReplyTypeIsCovered].
 */
class PrivacyContractTest {
    /** The DESIGN table, verbatim, as field paths. Change only with a DESIGN.md change. */
    private val designAllowlist = setOf(
        "ok", "error",
        "deviceName",
        "policy", "policy.rev", "policy.mode", "policy.allowlist", "policy.contacts",
        "policy.contacts[].name", "policy.contacts[].number", "policy.setBy", "policy.ts",
        "tier", "health", "health.defaultHome", "health.usageAccess", "health.overlay",
        "health.notifications", "health.batteryExempt", "health.callRedirection", "appVersion",
        "addr", "addr.relay", "addr.direct", // optional: how to reach the kid (iroh relay URL, direct ip:port)
        "apps", "apps[].pkg", "apps[].label",
        "png",
        "code",
    )

    /** RULES-V2 §6.5 "Privacy contract additions (exact)", verbatim, as field paths. */
    private val rulesV2Additions = setOf(
        "v", "timeOk", "applied", "st",
        "rules", "rules.rev", "rules.baseRev", "rules.setBy", "rules.ts", "rules.tz", "rules.enforce",
        "rules.msg", "rules.contacts", "rules.contacts[].name", "rules.contacts[].number",
        "rules.base", "rules.base.others", "rules.base.calls", "rules.base.apps", "rules.base.apps[].pkg",
    ) + listOf("access", "show", "tap", "msg", "minutes", "resetAt").map { "rules.base.apps[].$it" } +
        setOf("rules.weekly") + listOf("id", "name", "days", "from", "to", "others", "calls", "apps", "apps[].pkg", "apps[].access").map { "rules.weekly[].$it" } +
        setOf("rules.once") + listOf("id", "name", "from", "until", "createdAt", "setBy", "others", "calls", "apps", "apps[].pkg", "apps[].access").map { "rules.once[].$it" } +
        setOf("rules.resets", "rules.resets[].pkg", "rules.resets[].at") +
        setOf("rules.look", "rules.look.style", "rules.look.childMayChoose", "rules.look.childMayAsk") +
        setOf("requests") + listOf("id", "kind", "pkg", "style", "wantMin", "note", "at").map { "requests[].$it" }

    /** The kid-phone switches (opts_state / set_opts): exactly these four, parent-chosen settings only. */
    private val optsAdditions = setOf("opts", "opts.blockSwitcher", "opts.blockReasons", "opts.timerWarnings")

    /** The kid-phone prefs (prefs_state / set_prefs, KidPrefs.kt): exactly these two new paths (`applied` is reused). */
    private val prefsAdditions = setOf("prefs", "prefs.switcher")

    private val fullRules = Fam.rules(
        once = listOf(Fam.once("dinner", "ארוחת ערב", Change(others = Access.LOCKED, calls = Calls.PARENTS, apps = listOf(AppAccess(Fam.WA, Access.OPEN))), from = 1, until = 2, createdAt = 1)),
        resets = listOf(TimerReset(Fam.YT, 1)),
    ).copy(msg = "שלום", base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(Fam.YT, Access.OPEN, msg = "די", minutes = 45, resetAt = 360))),
        weekly = listOf(Weekly("w", "שינה", setOf(1), 0, 60, Change(Access.LOCKED, Calls.PARENTS, listOf(AppAccess(Fam.CALC, Access.OPEN))))))
    private val fullRequests = listOf(
        ChildRequest("0123456789abcdef", RequestKind.APP, pkg = Fam.TIKTOK, wantMin = 30, note = "בבקשה", at = 60_000),
        ChildRequest("0123456789abcdee", RequestKind.LOOK, style = "plain", at = 60_000),
    )

    private val fullPolicy = Policy(5, Mode.LIMITED, listOf("com.whatsapp"), listOf(Contact("אבא", "+972501234567")), PARENT_A, 1)

    /** One fully-populated instance of every Reply subtype. */
    private val samples: Map<KClass<out Reply>, Reply> = mapOf(
        Reply.Paired::class to Reply.Paired("kid"),
        Reply.State::class to Reply.State(
            fullPolicy, 2, Health(true, true, true, true, true, true), "0.1.0",
            KidAddr("https://relay.example/", listOf("192.168.1.2:4000")),
        ),
        Reply.Apps::class to Reply.Apps(listOf(AppInfo("com.whatsapp", "WhatsApp"))),
        Reply.Icon::class to Reply.Icon(pngHeader(48, 48)),
        Reply.PolicyResult::class to Reply.PolicyResult(fullPolicy),
        Reply.Ok::class to Reply.Ok,
        Reply.NewCode::class to Reply.NewCode("ABC234"),
        Reply.Error::class to Reply.Error(ErrorCode.AUTH),
        Reply.RulesState::class to Reply.RulesState(fullRules, fullRequests, timeOk = true),
        Reply.RulesResult::class to Reply.RulesResult(true, fullRules),
        Reply.ActResult::class to Reply.ActResult(ActStatus.APPLIED, fullRules),
        Reply.OptsResult::class to Reply.OptsResult(KidOpts(blockSwitcher = true, blockReasons = false, timerWarnings = true)),
        Reply.PrefsResult::class to Reply.PrefsResult(KidPrefs(SwitcherMode.OURS), applied = true),
    )

    @Test fun allowlistConstantMatchesDesign() {
        assertEquals(designAllowlist + rulesV2Additions + optsAdditions + prefsAdditions, Privacy.REPLY_FIELD_PATHS)
        assertEquals(emptySet<String>(), (designAllowlist + rulesV2Additions + optsAdditions) intersect prefsAdditions)
        assertEquals(emptySet<String>(), designAllowlist intersect rulesV2Additions) // v2 adds, never redefines a v1 path
        assertEquals(emptySet<String>(), (designAllowlist + rulesV2Additions) intersect optsAdditions)
    }

    @Test fun nothingAboutUsageIsInTheContract() {
        // RULES-V2 §9 "Never": minutes used/left, timer ran out, attempts, foreground app, screen time.
        val forbidden = listOf("used", "left", "remaining", "elapsed", "usage", "attempt", "tries", "foreground", "screen", "timeup", "expired", "ranout", "location")
        for (p in rulesV2Additions + optsAdditions + prefsAdditions) for (w in forbidden)
            assertEquals("path $p mentions $w", false, p.lowercase().replace("_", "").contains(w))
        // the only child-originated data is ChildRequest, and it has no reason field
        assertEquals(setOf("id", "kind", "pkg", "style", "wantMin", "note", "at"), rulesV2Additions.filter { it.startsWith("requests[].") }.map { it.removePrefix("requests[].") }.toSet())
    }

    @Test fun rulesRepliesRejectAnyExtraFieldAtRuntime() {
        val leak = Reply.RulesState(fullRules, fullRequests, true).toJson()
        assertThrows(IllegalStateException::class.java) { Privacy.requireAllowed(JSONObject(leak.toString()).put("usedMs", 5)) }
        val nested = JSONObject(leak.toString()).apply { getJSONObject("rules").getJSONObject("base").getJSONArray("apps").getJSONObject(0).put("minutesLeft", 3) }
        assertThrows(IllegalStateException::class.java) { Privacy.requireAllowed(nested) }
        val req = JSONObject(leak.toString()).apply { getJSONArray("requests").getJSONObject(0).put("reason", "TIME_UP") }
        assertThrows(IllegalStateException::class.java) { Privacy.requireAllowed(req) }
        val seq = JSONObject(leak.toString()).apply { getJSONObject("rules").getJSONArray("once").getJSONObject(0).put("seq", 1) }
        assertThrows(IllegalStateException::class.java) { Privacy.requireAllowed(seq) }
    }

    @Test fun everyReplyTypeIsCovered() {
        assertEquals(Reply::class.sealedSubclasses.toSet(), samples.keys)
    }

    @Test fun unionOfAllReplyFieldsEqualsAllowlist() {
        val produced = samples.values.flatMap { Privacy.fieldPaths(it.toJson()) }.toSet()
        assertEquals(Privacy.REPLY_FIELD_PATHS, produced)
    }

    @Test fun kidSessionRepliesStayInsideAllowlist() {
        // drive the real handler through every cmd and check what actually goes on the wire
        val parents = MemParents().apply { pin(PinnedParent(PARENT_A, "אבא", 0)) }
        val dev = FakeDevice().apply { addr = KidAddr("https://relay.example/", listOf("10.0.0.5:4242")) }
        val s = KidSession(PolicyStore(MemStorage()), parents, MemCodes("ABC234"), FakeCatalogue(), dev, FakeClock())
        val reqs = listOf(
            Request.State, Request.Apps, Request.Icon("com.whatsapp"), Request.Icon("com.none"),
            Request.SetPolicy(fullPolicy), Request.SetPin(PinHash.hash("1234", PinHash.MIN_ITERATIONS)), Request.AddParent,
        )
        val produced = reqs.flatMap { Privacy.fieldPaths(s.handle(PARENT_A, it).reply.toJson()) }.toMutableSet()
        produced += Privacy.fieldPaths(s.handle(PARENT_B, Request.Pair(s.activeCode()!!, "אמא")).reply.toJson())
        assertEquals(emptySet<String>(), produced - Privacy.REPLY_FIELD_PATHS)
    }

    @Test fun kidSessionV2RepliesStayInsideAllowlist() {
        val parents = MemParents().apply { pin(PinnedParent(PARENT_A, "אבא", 0)) }
        val rdev = FakeRulesDevice().apply { waiting += fullRequests; trusted = TrustedTime(V2.T, ok = true) }
        val store = RulesStore(MemRulesStorage(), PolicyStore(MemStorage()))
        val s = KidSession(PolicyStore(MemStorage()), parents, MemCodes(), FakeCatalogue(), FakeDevice(), FakeClock(V2.T), rules = store, rulesDevice = rdev)
        val produced = mutableSetOf<String>()
        fun run(r: RulesRequest) { produced += Privacy.fieldPaths(s.handleFrame(PARENT_A, JSONObject(r.toJson().toString())).reply.toJson()) }
        run(RulesRequest.RulesState(V2.T)) // both requests still waiting (APP with a note, LOOK with a style)
        run(RulesRequest.SetRules(V2.T, store.current().baseRev, PassiveRules.of(fullRules)))
        run(RulesRequest.Act(V2.T, ActOp.AddOnce("op1", fullRules.once.single().copy(from = null, until = null, forMin = 30))))
        run(RulesRequest.Act(V2.T, ActOp.ResetTimer("op2", Fam.YT)))
        run(RulesRequest.Act(V2.T, ActOp.Answer("op3", fullRequests[0].id, true, V2.once("ok", forMin = 15))))
        run(RulesRequest.Act(V2.T, ActOp.EndOnce("op4", "nope")))
        run(RulesRequest.RulesState(V2.T))
        assertEquals(emptySet<String>(), produced - Privacy.REPLY_FIELD_PATHS)
        assertTrue(produced.containsAll(setOf("v", "timeOk", "applied", "st", "requests[].note", "rules.once[].until", "rules.resets[].at")))
    }

    @Test fun healthFieldsAreAllInTheAllowlist() {
        assertEquals(Health.FIELDS.map { "health.$it" }.toSet(), Privacy.REPLY_FIELD_PATHS.filter { it.startsWith("health.") }.toSet())
        assertEquals(KidAddr.FIELDS.map { "addr.$it" }.toSet(), Privacy.REPLY_FIELD_PATHS.filter { it.startsWith("addr.") }.toSet())
    }

    @Test fun requireAllowedRejectsAnExtraField() {
        val leaky = Reply.Paired("kid").toJson().put("location", "32.1,34.8")
        assertThrows(IllegalStateException::class.java) { Privacy.requireAllowed(leaky) }
        val nested = JSONObject().put("ok", true).put("health", JSONObject().put("foregroundApp", "x"))
        assertThrows(IllegalStateException::class.java) { Privacy.requireAllowed(nested) }
    }
}
