package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.Anchor
import com.fire17.parentcontrol.core.AnchorSource
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.ClockReading
import com.fire17.parentcontrol.core.ClockState
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.PolicyStorage
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesStore
import com.fire17.parentcontrol.core.TrustedTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KidDecisionTest {
    private val always = AlwaysAllowed.of(OWN, DIALER)
    private val prot = ProtectedPackages.build(emptySet(), OWN, DIALER)
    private val mono = MonoTime(1_000_000L, 3)
    private val T = 1_800_000_000_000L
    private val d = KidDecision()
    private val mom = Contact("אמא", "052-765-4321")

    private fun rules(base: Base, once: List<Once> = emptyList(), contacts: List<Contact> = listOf(mom)) =
        Rules(rev = 9, baseRev = 9, setBy = PARENT_A, ts = 1, contacts = contacts, base = base, once = once)

    private fun view(
        r: Rules?,
        released: Boolean = false,
        o: LocalOverride? = null,
        lastGood: Rules? = null,
        v1: () -> com.fire17.parentcontrol.core.Policy = { policy(Mode.LIMITED) },
    ) = d.view(DecisionInput(r, { lastGood }, v1, null, released, o, mono, always, prot, TrustedTime(T)))

    private val lockAll = Base(Access.LOCKED, Calls.PARENTS)

    // ---- calls: emergency and the parents in EVERY state, through the adapter ----------------------

    @Test fun emergencyAndParentsCallableInEveryState() {
        val lockEverything = Once("talk", "עד שנדבר", T - 1, null, null, T - 1, "", Change(others = Access.LOCKED, calls = Calls.PARENTS))
        val states = listOf(
            "limited" to view(rules(lockAll)),
            "once-lock" to view(rules(Base(Access.OPEN, Calls.ANYONE), listOf(lockEverything))),
            "override-limited" to view(rules(Base(Access.OPEN, Calls.ANYONE)), o = LocalOverride.start(Mode.LIMITED, 60, mono, 9)),
            "released" to view(rules(lockAll), released = true),
            "unreadable-all" to view(null, v1 = { throw java.io.IOException("x") }),
            "v1-fallback" to view(null, v1 = { policy(Mode.LIMITED, contacts = listOf(mom)) }),
            "last-good" to view(null, lastGood = rules(lockAll)),
        )
        for ((name, v) in states) {
            for (n in listOf("100", "101", "102", "112", "911")) assertTrue("$name $n", v.mayCall(n, false))
            assertTrue("$name platform emergency", v.mayCall("1201", true))
            assertTrue("$name mom", v.mayCall("+972527654321", false))
            assertTrue("$name no number", v.mayCall(null, false))
            for (p in listOf(DIALER, OWN, "com.android.phone", "com.android.server.telecom", "com.android.emergency", "com.android.systemui"))
                assertTrue("$name $p", v.app(p).allowed)
        }
        assertFalse(states[0].second.mayCall("0541112222", false))
        assertFalse(states[1].second.mayCall("0541112222", false))
    }

    // ---- failure rule ------------------------------------------------------------------------------

    @Test fun failureRuleLastGoodThenV1ThenOpen() {
        val lg = view(null, lastGood = rules(Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.whatsapp", Access.OPEN)))))
        assertTrue(lg.source is KidDecision.Source.V2)
        assertTrue(lg.app("com.whatsapp").allowed)
        assertFalse(lg.app("com.example.game").allowed)

        val v1 = view(null, v1 = { policy(Mode.PARTIAL, allow = listOf("com.example.game")) })
        assertTrue(v1.source is KidDecision.Source.V1)
        assertTrue(v1.app("com.example.game").allowed)
        assertFalse(v1.app("com.whatsapp").allowed)

        val open = view(null, v1 = { throw IllegalStateException() })
        assertEquals(KidDecision.Source.Open, open.source)
        assertTrue(open.openAll())
        assertTrue(open.app("com.example.game").allowed)
    }

    @Test fun rulesNamingAnAlwaysAllowedAppKeepTheRestInForce() {
        // e.g. the parent named an app that later became the default dialer: still allowed, the rest stays locked.
        val r = rules(Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.whatsapp", Access.OPEN))))
        val v = d.view(DecisionInput(r, { null }, { policy(Mode.FULL) }, null, false, null, mono, always + "com.whatsapp", prot, TrustedTime(T)))
        assertTrue(v.source is KidDecision.Source.V2)
        assertTrue(v.app("com.whatsapp").allowed)
        assertFalse(v.app("com.example.game").allowed)
    }

    @Test fun releasedEnforcesNothing() {
        val v = view(rules(lockAll), released = true)
        assertTrue(v.openAll())
        assertEquals(Why.NOTHING_ENFORCED, v.app("com.example.game").why)
    }

    // ---- reasons -------------------------------------------------------------------------------------

    @Test fun reasonsNameTheWindowAndItsEnd() {
        val dinner = Once("dinner", "ארוחת ערב", T - 60_000, T + 30 * 60_000L, null, T - 60_000, "", Change(others = Access.LOCKED))
        val v = view(rules(Base(Access.OPEN, Calls.ANYONE), listOf(dinner)))
        val a = v.app("com.example.game")
        assertFalse(a.allowed)
        assertEquals(Why.WINDOW, a.why)
        assertEquals("ארוחת ערב", a.name)
        assertEquals(T + 30 * 60_000L, a.until)
        val b = view(rules(lockAll)).app("com.example.game")
        assertEquals(Why.LOCKED, b.why)
        assertNull(b.until)
    }

    @Test fun onceOpeningAnAppByNameOpensIt() {
        val ok = Once("tt30", "אבא אישר", T - 60_000, T + 29 * 60_000L, null, T - 60_000, "", Change(apps = listOf(AppAccess("com.tiktok", Access.OPEN))))
        val v = view(rules(lockAll, listOf(ok)))
        assertTrue(v.app("com.tiktok").allowed)
        assertFalse(v.app("com.example.game").allowed)
    }

    // ---- RulesStorage: new keys, v1 files untouched, version bump on write -------------------------

    @Test fun rulesStorageUsesNewKeysAndKeepsV1FilesAndNotifies() {
        val dir = tempDir()
        val kv = FileKv(dir)
        val policies = PolicyStore(KvPolicyStorage(kv))
        policies.propose(policy(Mode.PARTIAL, rev = 4, allow = listOf("com.whatsapp")), PARENT_A, 5)
        val v1Before = File(dir, "policy_primary").readText()
        var bumps = 0
        val store = RulesStore(NotifyingRulesStorage(KvRulesStorage(kv)) { bumps++ }, policies)
        assertEquals(4, store.current().rev) // first run: migrated from the v1 file, nothing written
        assertFalse(File(dir, KvRulesStorage.PRIMARY).exists())
        assertEquals(v1Before, File(dir, "policy_primary").readText())
        val r = store.proposeV1(policy(Mode.LIMITED, rev = 5), PARENT_A, 6, always)
        assertEquals(com.fire17.parentcontrol.core.V1Result.Status.APPLIED, r.status)
        assertEquals(2, bumps) // PRIMARY + LAST_GOOD
        assertTrue(File(dir, KvRulesStorage.PRIMARY).exists())
        assertTrue(File(dir, KvRulesStorage.LAST_GOOD).exists())
        assertEquals(Mode.LIMITED, policies.current().mode) // mirrored into the v1 fallback
        assertEquals(5, KvRulesStorage.rulesOf(kv.read(KvRulesStorage.LAST_GOOD))!!.rev)
        assertNull(KvRulesStorage.rulesOf("{garbage"))
        assertEquals("rules_primary", KvRulesStorage.key(PolicyStorage.Slot.PRIMARY))
    }

    // ---- trusted clock -------------------------------------------------------------------------------

    private class FakeClock(var r: ClockReading, var net: Anchor? = null) : ClockPort {
        override fun reading() = r
        override fun network() = net
    }

    @Test fun trustClockAnchorsPersistsAndIgnoresAClockChange() {
        val kv = FileKv(tempDir())
        val c = FakeClock(ClockReading(10_000, 4, T, autoTimeOn = false))
        val k = TrustKeeper(kv, c)
        assertFalse(k.now().ok) // never anchored, auto time off: own clock, not trusted
        k.anchorParent(T)
        assertEquals(TrustedTime(T, true), k.now())
        c.r = ClockReading(70_000, 4, T - 3_600_000, false) // child moved the clock back an hour
        assertEquals(TrustedTime(T + 60_000, true), k.now())
        // A fresh process reads the same state from disk.
        assertEquals(TrustedTime(T + 60_000, true), TrustKeeper(kv, c).now())
        // Reboot, clock moved FORWARD, no anchor, auto time off: low confidence, never ahead of the checkpoint + uptime.
        k.checkpoint()
        c.r = ClockReading(5_000, 5, T + 10 * 3_600_000L, false)
        val after = TrustKeeper(kv, c).now()
        assertFalse(after.ok)
        assertEquals(T + 60_000 + 5_000, after.wallMs)
    }

    @Test fun trustClockStateRoundTripsAndRejectsJunk() {
        val s = ClockState(Anchor(T, 5, 2, AnchorSource.NETWORK), T + 1, T + 2, 9, 2)
        assertEquals(s, TrustKeeper.decode(TrustKeeper.encode(s)))
        assertEquals(ClockState(), TrustKeeper.decode(TrustKeeper.encode(ClockState())))
        for (j in listOf(null, "", "x", "1|2|3|PARENT|4|5|6", "1|2|3|BAD|4|5|6|7", "a|2|3|PARENT|4|5|6|7")) assertNull(j, TrustKeeper.decode(j))
    }

    @Test fun networkTimeWinsOverAWrongParentClock() {
        val kv = FileKv(tempDir())
        val c = FakeClock(ClockReading(10_000, 4, T, false), Anchor(T, 10_000, 4, AnchorSource.NETWORK))
        val k = TrustKeeper(kv, c)
        k.anchorParent(T + 3_600_000) // parent phone's clock an hour ahead
        assertEquals(T, k.now().wallMs)
    }
}
