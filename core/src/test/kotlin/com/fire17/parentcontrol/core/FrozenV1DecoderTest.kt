package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * RULES-V2 §6.1/§6.5: every v1 reply a v2 kid sends must still decode with the STRICT decoder of
 * the parent apps installed today (0.1.x / 0.2.0). [Frozen] is a COPY of `Reply.fromJson` /
 * `Policy.fromJson` / `Health.fromJson` / `KidAddr.fromJson` / `Contact.fromJson` as of 2026-12-02,
 * written against org.json only, so this test keeps guarding old parents even if production
 * decoders change later. DO NOT "update" it to match new production code.
 */
class FrozenV1DecoderTest {

    private object Frozen {
        private const val MAX_ALLOWLIST = 500
        private const val MAX_CONTACTS = 20
        private const val MAX_APPS = 1000
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*$")
        private val NODE = Regex("^[A-Za-z0-9]{16,128}$")
        private val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        private val ERRORS = setOf("auth", "bad_request", "not_found", "internal")
        private val HEALTH = setOf("defaultHome", "usageAccess", "overlay", "notifications", "batteryExempt", "callRedirection")

        fun no(m: String): Nothing = throw IllegalArgumentException(m)
        fun keys(o: JSONObject, req: Set<String>, opt: Set<String> = emptySet()) {
            val k = o.keySet()
            if (!k.containsAll(req)) no("missing ${req - k}")
            if ((k - req - opt).isNotEmpty()) no("unknown ${k - req - opt}")
        }
        fun raw(o: JSONObject, k: String): Any? = o.opt(k).takeUnless { it == null || it == JSONObject.NULL }
        fun str(o: JSONObject, k: String, max: Int, empty: Boolean = false): String {
            val v = raw(o, k) as? String ?: no("$k not a string")
            if (!empty && v.isEmpty()) no("$k empty"); if (v.length > max) no("$k too long"); return v
        }
        fun long(o: JSONObject, k: String): Long = when (val v = raw(o, k)) { is Int -> v.toLong(); is Long -> v; else -> no("$k not an integer") }
        fun bool(o: JSONObject, k: String): Boolean = raw(o, k) as? Boolean ?: no("$k not a boolean")
        fun obj(o: JSONObject, k: String): JSONObject = raw(o, k) as? JSONObject ?: no("$k not an object")
        fun arr(o: JSONObject, k: String, max: Int): JSONArray = (raw(o, k) as? JSONArray ?: no("$k not an array")).also { if (it.length() > max) no("$k too big") }
        fun cleanName(s: String, max: Int) { if (s.isBlank() || s.length > max || s.any { it.isISOControl() }) no("bad name") }

        fun policy(o: JSONObject) {
            keys(o, setOf("rev", "mode", "allowlist", "contacts", "setBy", "ts"))
            if (str(o, "mode", 16) !in setOf("FULL", "PARTIAL", "LIMITED")) no("mode")
            val a = arr(o, "allowlist", MAX_ALLOWLIST)
            val pkgs = (0 until a.length()).map { a.opt(it) as? String ?: no("allowlist entry") }
            pkgs.forEach { if (it.length !in 1..255 || !PKG.matches(it)) no("pkg") }
            if (pkgs.toSet().size != pkgs.size) no("dup")
            val c = arr(o, "contacts", MAX_CONTACTS)
            for (i in 0 until c.length()) {
                val e = c.opt(i) as? JSONObject ?: no("contact entry")
                keys(e, setOf("name", "number")); cleanName(str(e, "name", 64), 64); str(e, "number", 32)
            }
            if (long(o, "rev") < 0 || long(o, "ts") < 0) no("negative")
            val setBy = str(o, "setBy", 128, empty = true)
            if (setBy.isNotEmpty() && !NODE.matches(setBy)) no("setBy")
        }

        fun decode(cmd: String, o: JSONObject) {
            if (!bool(o, "ok")) { keys(o, setOf("ok", "error")); if (str(o, "error", 32) !in ERRORS) no("error code"); return }
            when (cmd) {
                "pair" -> { keys(o, setOf("ok", "deviceName")); cleanName(str(o, "deviceName", 64), 64) }
                "state" -> {
                    keys(o, setOf("ok", "policy", "tier", "health", "appVersion"), setOf("addr"))
                    if (long(o, "tier") !in 0L..2L) no("tier")
                    policy(obj(o, "policy"))
                    val h = obj(o, "health"); keys(h, HEALTH); HEALTH.forEach { bool(h, it) }
                    str(o, "appVersion", 32)
                    if (raw(o, "addr") != null) {
                        val a = obj(o, "addr"); keys(a, emptySet(), setOf("relay", "direct"))
                        if (raw(a, "relay") != null) str(a, "relay", 256)
                        if (raw(a, "direct") != null) arr(a, "direct", 8).let { d -> (0 until d.length()).forEach { d.opt(it) as? String ?: no("direct") } }
                    }
                }
                "apps" -> {
                    keys(o, setOf("ok", "apps"))
                    val a = arr(o, "apps", MAX_APPS)
                    for (i in 0 until a.length()) { val e = a.opt(i) as? JSONObject ?: no("app"); keys(e, setOf("pkg", "label")); str(e, "pkg", 255); str(e, "label", 128, empty = true) }
                }
                "icon" -> { keys(o, setOf("ok", "png")); java.util.Base64.getDecoder().decode(str(o, "png", (64 * 1024 + 2) / 3 * 4)) }
                "set_policy" -> { keys(o, setOf("ok", "policy")); policy(obj(o, "policy")) }
                "set_pin" -> keys(o, setOf("ok"))
                "add_parent" -> { keys(o, setOf("ok", "code")); val c = str(o, "code", 16); if (c.length != 6 || c.any { it !in CODE_ALPHABET }) no("code") }
                else -> no("cmd")
            }
        }
    }

    private fun frozenOk(cmd: String, reply: Reply) {
        val text = reply.toJson().toString()
        try { Frozen.decode(cmd, JSONObject(text)) } catch (e: IllegalArgumentException) { fail("$cmd reply rejected by the 0.1.x decoder: ${e.message}\n$text") }
    }

    private val policies = PolicyStore(MemStorage())
    private val store = RulesStore(MemRulesStorage(), policies)
    private val parents = MemParents().apply { pin(PinnedParent(PARENT_A, "אבא", 0)); pin(PinnedParent(PARENT_B, "אמא", 0)) }
    private val dev = FakeRulesDevice()
    private val session = KidSession(policies, parents, MemCodes(), FakeCatalogue(), FakeDevice().apply { addr = KidAddr("https://relay.example/", listOf("10.0.0.5:4242")) },
        FakeClock(V2.T), rules = store, rulesDevice = dev)

    private fun v1Everything(who: String = PARENT_A) {
        for ((cmd, req) in listOf("state" to Request.State, "apps" to Request.Apps, "icon" to Request.Icon("com.whatsapp"),
                "icon" to Request.Icon("com.none"), "set_pin" to Request.SetPin(PinHash.hash("1234", PinHash.MIN_ITERATIONS)),
                "add_parent" to Request.AddParent, "set_policy" to Request.SetPolicy(policy(Mode.FULL, rev = store.current().rev + 1))))
            frozenOk(cmd, session.handle(who, req).reply)
    }

    /** Every shape of v2 rules the parent can write: timers, windows, one-time changes, looks, lock-only. */
    private val variants: List<PassiveRules> = listOf(
        V2.passive(),
        V2.passive(base = Base(Access.OPEN, Calls.ANYONE)),
        V2.passive(base = Base(Access.LOCKED, Calls.PARENTS)),
        V2.passive(base = Base(Access.LOCKED, Calls.PARENTS, listOf(AppCard(Fam.YT, Access.OPEN, Show.NEVER, Tap.NOTHING, "די", 45, 0)))),
        V2.passive(base = Base(Access.LOCKED, Calls.ANYONE, List(RulesLimits.MAX_APP_CARDS) { AppCard("com.app$it", if (it % 2 == 0) Access.OPEN else Access.LOCKED, minutes = if (it % 3 == 0) 30 else null) }), msg = "שלום"),
        PassiveRules(tz = "Europe/London", enforce = Enforce.LOCK_ONLY, contacts = List(Limits.MAX_CONTACTS) { Contact("c$it", "+97250123456$it".take(13)) },
            base = Base(Access.OPEN, Calls.PARENTS), weekly = listOf(Fam.sleep, Fam.freeFri, Fam.school, Fam.homework), look = Look("plain", true, true), msg = "x"),
    )

    @Test fun beforeAnyV2EveryV1ReplyDecodesWithTheFrozenDecoder() {
        v1Everything()
        frozenOk("state", session.handle(PARENT_A, Request.State).reply)
    }

    @Test fun afterV2RulesEveryV1ReplyStillDecodesWithTheFrozenDecoder() {
        for (p in variants) {
            val r = session.handle(PARENT_A, RulesRequest.SetRules(V2.T, store.current().baseRev, p)).reply as Reply.RulesResult
            assertTrue(r.applied)
            session.handle(PARENT_B, RulesRequest.Act(V2.T, ActOp.AddOnce("o${r.rules.rev}", V2.once("o${r.rules.rev}", forMin = 30))))
            session.handle(PARENT_B, RulesRequest.Act(V2.T, ActOp.AddOnce("x${r.rules.rev}", V2.once("x${r.rules.rev}", change = Change(others = Access.OPEN, calls = Calls.ANYONE)))))
            dev.waiting.clear(); dev.waiting += V2.appReq()
            for (who in listOf(PARENT_A, PARENT_B)) {
                val st = session.handle(who, Request.State).reply as Reply.State
                frozenOk("state", st)
                assertEquals(store.current().rev, st.policy.rev) // rev never goes down for an old parent
                assertEquals(RulesMigration.project(store.current()), st.policy) // the normal day only
                v1Everything(who) // set_policy is now bad_request: still a v1-decodable error
            }
        }
    }

    @Test fun v1StateRepliesCarryNoV2Field() {
        session.handle(PARENT_A, RulesRequest.SetRules(V2.T, store.current().baseRev, variants[3]))
        val o = session.handle(PARENT_A, Request.State).reply.toJson()
        assertEquals(setOf("ok", "policy", "tier", "health", "appVersion", "addr"), o.keySet())
        assertEquals(Policy.FIELDS, o.getJSONObject("policy").keySet())
    }
}
