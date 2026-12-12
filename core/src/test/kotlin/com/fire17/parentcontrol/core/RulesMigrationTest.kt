package com.fire17.parentcontrol.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesMigrationTest {
    private val engine = RulesEngine()
    private val v1 = PolicyEngine()
    private val own = "com.fire17.parentcontrol.kid"
    private val dialer = "com.google.android.dialer"
    private val oemInCall = "com.oem.incall"
    private val always = AlwaysAllowed.of(own, dialer, setOf(oemInCall, "com.android.settings")) // an OEM extra that is also protected

    /** Copied from kid/src/main/java/com/fire17/parentcontrol/kid/logic/GuardLogic.kt: ProtectedPackages.KNOWN. */
    private val protectedKnown = setOf(
        "com.android.settings", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.vending",
        "com.sec.android.app.samsungapps", "com.huawei.appmarket", "com.xiaomi.market", "com.heytap.market",
        "com.oppo.market", "com.bbk.appstore", "com.amazon.venezia", "com.miui.securitycenter",
    )

    /** Copied from GuardLogic.kt: ProtectedPackages.build. */
    private val protected = (protectedKnown + setOf("com.oem.store")) - AlwaysAllowed.SYSTEM_PACKAGES - setOf(own, dialer)

    /**
     * TODAY's rule, copied verbatim from kid/src/main/java/com/fire17/parentcontrol/kid/logic/GuardLogic.kt
     * (`GuardDecider.isAllowed`). Core cannot depend on the kid module, so it is restated here.
     */
    private fun guardIsAllowed(policy: Policy, alwaysAllowed: Set<String>, protectedPackages: Set<String>, pkg: String): Boolean {
        if (policy.mode == Mode.FULL) return true
        if (pkg in protectedPackages) return policy.mode == Mode.PARTIAL && pkg in policy.allowlist
        return v1.isAllowed(policy, alwaysAllowed - protectedPackages, pkg)
    }

    private val pool = listOf(
        "com.whatsapp", "com.google.android.youtube", "com.zhiliaoapp.musically", "com.example.gamex", "com.example.b",
        "com.android.settings", "com.android.vending", "com.android.packageinstaller", "com.oem.store", "com.miui.securitycenter",
    )
    private val probes = pool + listOf(own, dialer, oemInCall, "com.android.systemui", "com.android.server.telecom", "com.android.phone",
        "com.android.emergency", "com.never.listed")

    /** Every subset of [pool] as an allowlist (2^10) × 3 modes × 2 contact sets, × 18 probe packages. */
    @Test fun goldenDecideOfMigrateEqualsTodaysGuard() {
        var checked = 0
        val contactSets = listOf(emptyList(), listOf(Contact("אמא", "0527654321")))
        val times = listOf(0L, Fam.at(Fam.TUE, "12:30"), Fam.at("2027-03-26", "02:30"))
        for (mask in 0 until (1 shl pool.size)) {
            val allow = pool.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.let { if (mask % 3 == 0) it.reversed() else it }
            for (mode in Mode.entries) for (cs in contactSets) {
                val p = Policy(mask.toLong(), mode, allow, cs, "", 0)
                val r = RulesMigration.migrate(p)
                for (pkg in probes) {
                    val want = guardIsAllowed(p, always, protected, pkg)
                    val t = times[(mask + pkg.length) % times.size]
                    val got = engine.decide(r, pkg, TrustedTime(t, ok = mask % 2 == 0), null, null, Device(always, protected)).allowed
                    assertEquals("mode=$mode allow=$allow pkg=$pkg", want, got)
                    checked++
                }
            }
        }
        assertEquals(1024 * 3 * 2 * probes.size, checked)
    }

    /** The call rule through the migration equals v1 PolicyEngine.mayCall. */
    @Test fun goldenMayCall() {
        val cs = listOf(Contact("אמא", "052-765-4321"), Contact("אבא", "+972501234567"))
        val numbers = listOf("101", "112", "0527654321", "+972 52 765 4321", "+972501234567", "0541112222", "*123#", "", "00972501234567")
        for (mode in Mode.entries) for (c in listOf(emptyList(), cs)) {
            val p = Policy(1, mode, emptyList(), c, "", 0)
            val r = RulesMigration.migrate(p)
            for (n in numbers) assertEquals("$mode $n", v1.mayCall(p, n), engine.mayCall(r, n, TrustedTime(0), null))
        }
    }

    @Test fun migrateKeepsRevAndProjectionRoundTrips() {
        for (mode in Mode.entries) {
            val p = Policy(42, mode, listOf("com.b.x", "com.a.y"), listOf(Contact("אמא", "0527654321")), "abcdefghijklmnop0123", 99)
            val r = RulesMigration.migrate(p)
            assertEquals(42, r.rev); assertEquals(42, r.baseRev); assertEquals(p.setBy, r.setBy); assertEquals(99, r.ts)
            assertEquals(p.contacts, r.contacts)
            assertTrue(r.weekly.isEmpty() && r.once.isEmpty() && r.resets.isEmpty())
            val back = RulesMigration.project(r)
            val expectedAllow = if (mode == Mode.LIMITED) emptyList() else p.allowlist.sorted()
            assertEquals(p.copy(allowlist = expectedAllow), back)
        }
    }

    @Test fun projectionReadsOnlyTheNormalDay() {
        val r = Fam.rules()
        assertEquals(Policy(7, Mode.PARTIAL, listOf(Fam.CALC, Fam.WA, Fam.YT).sorted(), listOf(Fam.mom, Fam.dad), Fam.PARENT_ID, 1), RulesMigration.project(r))
        // Windows / one-time changes / timers never show up.
        val busy = r.copy(once = listOf(Fam.once("o", "n", Change(others = Access.OPEN), from = 0, createdAt = 0)))
        assertEquals(RulesMigration.project(r), RulesMigration.project(busy))
        val limited = r.copy(base = Base(Access.LOCKED, Calls.PARENTS, listOf(AppCard(Fam.TIKTOK, Access.LOCKED))))
        assertEquals(Mode.LIMITED, RulesMigration.project(limited).mode)
        val lockedNoParents = r.copy(base = Base(Access.LOCKED, Calls.ANYONE))
        assertEquals(Mode.PARTIAL, RulesMigration.project(lockedNoParents).mode)
        assertEquals(Mode.FULL, RulesMigration.project(r.copy(base = Base(Access.OPEN, Calls.PARENTS))).mode)
    }

    @Test fun applyV1ReplacesBaseAndContactsOnly() {
        val r = Fam.rules().copy(look = Look("galaxy-like"))
        val p = Policy(8, Mode.LIMITED, emptyList(), listOf(Fam.dad), Fam.PARENT_ID, 5)
        val a = RulesMigration.applyV1(r, p)
        assertEquals(8, a.rev); assertEquals(8, a.baseRev)
        assertEquals(Base(Access.LOCKED, Calls.PARENTS), a.base)
        assertEquals(listOf(Fam.dad), a.contacts)
        assertEquals(r.weekly, a.weekly); assertEquals(r.look, a.look)
    }

    @Test fun v1AllowlistWithSystemPackageMigrates() {
        val p = Policy(1, Mode.PARTIAL, listOf("com.android.systemui", "com.whatsapp"), emptyList(), "", 0)
        val r = RulesMigration.migrate(p)
        assertEquals(listOf("com.whatsapp"), r.base.apps.map { it.pkg })
        assertTrue(engine.decide(r, "com.android.systemui", TrustedTime(0), null, null, Device(always, protected)).allowed)
    }
}
