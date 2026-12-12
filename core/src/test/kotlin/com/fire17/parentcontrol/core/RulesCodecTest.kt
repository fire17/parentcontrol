package com.fire17.parentcontrol.core

import com.fire17.parentcontrol.core.Fam.FRI
import com.fire17.parentcontrol.core.Fam.at
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesCodecTest {

    private fun full(): Rules = Fam.rules(
        once = listOf(
            Fam.once("dinner", "ארוחת ערב", Change(others = Access.LOCKED, calls = Calls.PARENTS), until = at(FRI, "17:45"), createdAt = at(FRI, "17:10")).arrive(at(FRI, "17:11"))!!,
            Fam.once("r1", "אבא אישר", Change(apps = listOf(AppAccess(Fam.TIKTOK, Access.OPEN))), forMin = 30, createdAt = at(FRI, "17:00")).arrive(at(FRI, "17:12"))!!,
        ),
        resets = listOf(TimerReset(Fam.YT, at(FRI, "12:00"))),
    ).copy(
        enforce = Enforce.LOCK_ONLY,
        look = Look("calm-blue", childMayChoose = true, childMayAsk = false),
        msg = "שאל את אבא",
        base = Fam.base.copy(apps = Fam.base.apps + AppCard(Fam.GAMEX, Access.LOCKED, Show.ALWAYS, Tap.NOTHING, "לא עכשיו")),
    )

    private fun throwsWire(f: () -> Unit) {
        assertThrows(WireFormatException::class.java) { f() }
    }

    private fun mutate(r: Rules, f: (JSONObject) -> Unit): String = r.toJson().also(f).toString()

    // ---- round trips ----

    @Test fun rulesRoundTrip() {
        val r = full()
        assertEquals(r, Rules.parse(r.toJson().toString()))
        val minimal = RulesMigration.migrate(Policy.UNPAIRED)
        assertEquals(minimal, Rules.parse(minimal.toJson().toString()))
    }

    @Test fun requestRoundTrip() {
        val rs = listOf(
            ChildRequest("0123456789abcdef", RequestKind.APP, pkg = Fam.TIKTOK, wantMin = 30, at = at(FRI, "16:42")),
            ChildRequest("0123456789abcdee", RequestKind.LOOK, style = "galaxy-like", at = 0),
            ChildRequest("0123456789abcded", RequestKind.NEW_LOOK, note = "משהו עם חתולים", at = 60_000),
        )
        rs.forEach { assertEquals(it, ChildRequest.fromJson(JSONObject(it.toJson().toString()))) }
    }

    @Test fun onceArrivalFormRoundTripsBeforeArrival() {
        val o = Fam.once("r1", "x", Change(apps = listOf(AppAccess(Fam.YT, Access.OPEN))), forMin = 30, createdAt = 5)
        val j = o.toJson()
        assertEquals(Once.ARRIVAL, j.get("from"))
        assertEquals(o, Once.fromJson(JSONObject(j.toString())))
        assertFalse(o.isArrived)
        throwsWire { Fam.rules(once = listOf(o)) } // Rules only stores arrived ones
    }

    @Test fun perAppDataIsArraysOfObjectsWithPkg() {
        val j = full().toJson()
        val apps = j.getJSONObject("base").get("apps")
        assertTrue(apps is JSONArray)
        assertEquals(Fam.WA, (apps as JSONArray).getJSONObject(0).getString("pkg"))
        assertTrue(j.getJSONArray("weekly").getJSONObject(2).get("apps") is JSONArray)
        assertTrue(j.getJSONArray("resets").getJSONObject(0).has("pkg"))
        // A map keyed by package is rejected.
        throwsWire {
            Rules.parse(mutate(full()) { it.getJSONObject("base").put("apps", JSONObject().put(Fam.WA, JSONObject().put("access", "OPEN"))) })
        }
    }

    /** Exactly the §6.5 `rules.*` paths, nothing more (privacy: no usage field can sneak in). */
    @Test fun wirePathsAreExactlyTheSpecSet() {
        val paths = sortedSetOf<String>()
        fun walk(v: Any?, path: String) {
            paths += path
            when (v) {
                is JSONObject -> v.keys().forEach { walk(v.get(it), "$path.$it") }
                is JSONArray -> for (i in 0 until v.length()) {
                    val e = v.get(i)
                    if (e is JSONObject) e.keys().forEach { walk(e.get(it), "$path[].$it") }
                }
            }
        }
        walk(full().toJson(), "rules")
        val card = listOf("pkg", "access", "show", "tap", "msg", "minutes", "resetAt").map { "rules.base.apps[].$it" }
        val change = { p: String -> listOf("$p.others", "$p.calls", "$p.apps", "$p.apps[].pkg", "$p.apps[].access") }
        val expected = sortedSetOf(
            "rules", "rules.rev", "rules.baseRev", "rules.setBy", "rules.ts", "rules.tz", "rules.enforce", "rules.msg",
            "rules.contacts", "rules.contacts[].name", "rules.contacts[].number",
            "rules.base", "rules.base.others", "rules.base.calls", "rules.base.apps",
            "rules.weekly", "rules.once", "rules.resets", "rules.resets[].pkg", "rules.resets[].at",
            "rules.look", "rules.look.style", "rules.look.childMayChoose", "rules.look.childMayAsk",
        ).also { s ->
            s += card
            s += listOf("id", "name", "days", "from", "to").map { "rules.weekly[].$it" }
            s += change("rules.weekly[]")
            s += listOf("id", "name", "from", "until", "createdAt", "setBy").map { "rules.once[].$it" }
            s += change("rules.once[]")
        }
        assertEquals(expected, paths)
    }

    // ---- strictness ----

    @Test fun unknownFieldsRejectedAtEveryLevel() {
        val r = full()
        throwsWire { Rules.parse(mutate(r) { it.put("usage", 1) }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONObject("base").put("x", 1) }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONObject("base").getJSONArray("apps").getJSONObject(0).put("usedMin", 3) }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONArray("weekly").getJSONObject(0).put("x", 1) }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONArray("once").getJSONObject(0).put("seq", 1) }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONArray("once").getJSONObject(0).getJSONArray("apps").put(JSONObject().put("pkg", "a.b").put("access", "OPEN").put("show", "NEVER")) }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONObject("look").put("x", true) }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONArray("resets").getJSONObject(0).put("usedMs", 1) }) }
        throwsWire { ChildRequest.fromJson(JSONObject().put("id", "0123456789abcdef").put("kind", "APP").put("pkg", "a.b").put("at", 0).put("reason", "timer")) }
    }

    @Test fun missingFieldsAndWrongTypesRejected() {
        val r = full()
        Rules.REQUIRED.forEach { k -> throwsWire { Rules.parse(mutate(r) { it.remove(k) }) } }
        throwsWire { Rules.parse(mutate(r) { it.put("rev", "7") }) }
        throwsWire { Rules.parse(mutate(r) { it.put("rev", 7.5) }) }
        throwsWire { Rules.parse(mutate(r) { it.put("enforce", "lock_only") }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONObject("base").put("others", "Open") }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONArray("once").getJSONObject(0).put("from", "arrival") }) }
        throwsWire { Rules.parse(mutate(r) { it.getJSONArray("weekly").getJSONObject(0).put("days", JSONArray().put(1).put(1)) }) }
        throwsWire { Rules.parse("[]") }
        throwsWire { Rules.parse(r.toJson().toString() + "{}") }
    }

    @Test fun duplicatePackagesRejected() {
        throwsWire { Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(Fam.WA, Access.OPEN), AppCard(Fam.WA, Access.LOCKED))) }
        throwsWire { Change(apps = listOf(AppAccess(Fam.WA, Access.OPEN), AppAccess(Fam.WA, Access.LOCKED))) }
        throwsWire { Fam.rules(resets = listOf(TimerReset(Fam.YT, 1), TimerReset(Fam.YT, 2))) }
        throwsWire {
            Rules.parse(mutate(full()) { it.getJSONObject("base").getJSONArray("apps").put(AppCard(Fam.WA, Access.LOCKED).toJson()) })
        }
    }

    @Test fun badIdsRejected() {
        val c = Change(others = Access.LOCKED)
        listOf("", "School", "a-b", "a_b", "x".repeat(17), "שינה").forEach { id ->
            throwsWire { Weekly(id, "n", setOf(1), 0, 60, c) }
            throwsWire { Fam.once(id, "n", c, createdAt = 0) }
        }
        Weekly("a1".repeat(8), "n", setOf(1), 0, 60, c) // 16 chars ok
        throwsWire { Fam.rules(weekly = listOf(Fam.sleep, Fam.sleep.copy(name = "other"))) } // duplicate weekly id
        listOf("0123456789ABCDEF", "0123456789abcde", "0123456789abcdefa", "0123456789abcdeg").forEach { id ->
            throwsWire { ChildRequest(id, RequestKind.APP, pkg = Fam.WA, at = 0) }
        }
        listOf("", "Calm", "a b", "x".repeat(33)).forEach { s -> throwsWire { Look(s) } }
        listOf("Asia/Nowhere", "+02:00", "").forEach { tz -> throwsWire { Fam.rules().copy(tz = tz) } }
    }

    @Test fun outOfRangeNumbersRejected() {
        val c = Change(others = Access.LOCKED)
        throwsWire { Weekly("w", "n", setOf(1), 1440, 60, c) }
        throwsWire { Weekly("w", "n", setOf(1), -1, 60, c) }
        throwsWire { Weekly("w", "n", setOf(1), 0, 1440, c) }
        throwsWire { Weekly("w", "n", setOf(0), 0, 60, c) }
        throwsWire { Weekly("w", "n", setOf(8), 0, 60, c) }
        throwsWire { Weekly("w", "n", emptySet(), 0, 60, c) }
        throwsWire { AppCard(Fam.YT, Access.OPEN, minutes = 0) }
        throwsWire { AppCard(Fam.YT, Access.OPEN, minutes = 721) }
        throwsWire { AppCard(Fam.YT, Access.OPEN, minutes = 30, resetAt = 1440) }
        throwsWire { AppCard(Fam.YT, Access.OPEN, minutes = 30, resetAt = -1) }
        throwsWire { AppCard(Fam.YT, Access.OPEN, resetAt = 0) } // resetAt without a timer
        AppCard(Fam.YT, Access.OPEN, minutes = 720, resetAt = 1439)
        throwsWire { Fam.once("o", "n", c, forMin = 0, createdAt = 0) }
        throwsWire { Fam.once("o", "n", c, forMin = 721, createdAt = 0) }
        throwsWire { Fam.once("o", "n", c, from = 100, until = 100, createdAt = 0) }
        throwsWire { Fam.once("o", "n", c, until = 100, forMin = 5, createdAt = 0) }
        throwsWire { ChildRequest("0123456789abcdef", RequestKind.APP, pkg = Fam.WA, wantMin = 45, at = 0) }
        throwsWire { ChildRequest("0123456789abcdef", RequestKind.APP, pkg = Fam.WA, at = 59_999) }
        throwsWire { Fam.rules().copy(baseRev = 8) } // baseRev > rev
        val j = AppCard(Fam.YT, Access.OPEN, minutes = 30).toJson().put("minutes", 721)
        throwsWire { AppCard.fromJson(j) }
    }

    @Test fun alwaysAllowedPackagesRejectedInCardsAndChanges() {
        AlwaysAllowed.SYSTEM_PACKAGES.forEach { p ->
            throwsWire { AppCard(p, Access.LOCKED) }
            throwsWire { AppAccess(p, Access.LOCKED) }
        }
        val withDialer = Fam.rules(once = listOf(Fam.once("o", "n", Change(apps = listOf(AppAccess(Fam.DIALER, Access.LOCKED))), from = 0, createdAt = 0)))
        throwsWire { withDialer.requireNoAlwaysAllowed(Fam.device.alwaysAllowed) }
        val withOwn = Fam.rules().copy(base = Fam.base.copy(apps = listOf(AppCard(Fam.OWN, Access.LOCKED))))
        throwsWire { withOwn.requireNoAlwaysAllowed(Fam.device.alwaysAllowed) }
        Fam.rules().requireNoAlwaysAllowed(Fam.device.alwaysAllowed)
    }

    @Test fun everyCapEnforced() {
        val pk = { i: Int -> "com.app.a$i" }
        Base(Access.LOCKED, Calls.ANYONE, (1..500).map { AppCard(pk(it), Access.OPEN) })
        throwsWire { Base(Access.LOCKED, Calls.ANYONE, (1..501).map { AppCard(pk(it), Access.OPEN) }) }
        Change(apps = (1..500).map { AppAccess(pk(it), Access.OPEN) })
        throwsWire { Change(apps = (1..501).map { AppAccess(pk(it), Access.OPEN) }) }
        val w = { i: Int -> Weekly("w$i", "n", setOf(1), 0, 60, Change()) }
        Fam.rules(weekly = (1..64).map(w))
        throwsWire { Fam.rules(weekly = (1..65).map(w)) }
        val o = { i: Int -> Fam.once("o$i", "n", Change(), from = 0, createdAt = 0) }
        Fam.rules(once = (1..64).map(o))
        throwsWire { Fam.rules(once = (1..65).map(o)) }
        throwsWire { Fam.rules().copy(contacts = (1..21).map { Contact("c$it", "+97250000${1000 + it}") }) }
        throwsWire { Fam.rules().copy(msg = "x".repeat(121)) }
        Fam.rules().copy(msg = "x".repeat(120))
        throwsWire { AppCard(Fam.WA, Access.LOCKED, msg = "x".repeat(121)) }
        throwsWire { Weekly("w", "x".repeat(33), setOf(1), 0, 60, Change()) }
        throwsWire { Fam.once("o", "x".repeat(33), Change(), createdAt = 0) }
        throwsWire { ChildRequest("0123456789abcdef", RequestKind.NEW_LOOK, note = "x".repeat(81), at = 0) }
        ChildRequest("0123456789abcdef", RequestKind.NEW_LOOK, note = "x".repeat(80), at = 0)
        throwsWire { ChildRequest("0123456789abcdef", RequestKind.NEW_LOOK, at = 0) } // note required
        throwsWire { ChildRequest("0123456789abcdef", RequestKind.LOOK, pkg = Fam.WA, at = 0) }
        // JSON caps are checked before decoding elements
        val big = JSONArray().also { a -> (1..501).forEach { a.put(AppCard(pk(it), Access.OPEN).toJson()) } }
        throwsWire { Rules.parse(mutate(Fam.rules()) { it.getJSONObject("base").put("apps", big) }) }
        throwsWire { Rules.parse("{" + "\"a\":[".repeat(9) + "]".repeat(9) + "}") }
    }

    @Test fun onceArrivalClampsAndExpires() {
        val c = Change(others = Access.LOCKED)
        val now = at(FRI, "17:11")
        val future = Fam.once("o", "n", c, until = at(FRI, "17:45"), createdAt = now + Fam.min(600)).arrive(now)!!
        assertEquals(now, future.createdAt) // a parent phone with a wrong future clock cannot win forever
        assertEquals(now, future.from)
        val late = Fam.once("o", "n", c, from = at(FRI, "17:00"), until = at(FRI, "17:10"), createdAt = 0)
        assertNull(late.arrive(now)) // EXPIRED
        val pending = Fam.once("o", "n", c, from = at(FRI, "18:00"), forMin = 30, createdAt = 0).arrive(now)!!
        assertEquals(at(FRI, "18:30"), pending.until)
        assertFalse(pending.isActiveAt(now))
        val r = Fam.rules(once = listOf(pending, Fam.once("p", "n", c, from = 0, until = now - 1, createdAt = 0)))
        assertEquals(listOf("o"), r.pruned(now).once.map { it.id })
    }
}
