package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.PolicyEngine
import com.fire17.parentcontrol.core.PolicyStorage
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.RulesStorage
import com.fire17.parentcontrol.core.RulesStore
import com.fire17.parentcontrol.core.TrustedTime
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** In-memory twin of the kid's KvPolicyStorage / KvRulesStorage for pure tests. */
class MemSlots : PolicyStorage, RulesStorage {
    val slots = mutableMapOf<PolicyStorage.Slot, String>()
    var failRead = false
    override fun read(slot: PolicyStorage.Slot): String? = if (failRead) throw java.io.IOException("read") else slots[slot]
    override fun write(slot: PolicyStorage.Slot, text: String) { slots[slot] = text }
}

/**
 * THE GOLDEN TEST (slice 1): for a broad generated set of v1 policies, devices and states, the new
 * adapter ([KidDecision] over core's RulesEngine, fed exactly as Kid.kt feeds it) gives the SAME
 * answer as today's code path, for apps, calls, the grid, the notification rule and the
 * device-owner plan. Today's rule is FROZEN below (a verbatim copy of GuardDecider.isAllowed,
 * EffectivePolicy.of, Released.enforced and CallRule.decide as of kid 0.6.3), so a later edit of
 * those classes cannot silently move the reference.
 */
class KidDecisionGoldenTest {

    // ---- today's rule, frozen ---------------------------------------------------------------------
    private object Today {
        private val engine = PolicyEngine()

        fun isAllowed(policy: Policy, alwaysAllowed: Set<String>, protectedPackages: Set<String>, pkg: String): Boolean {
            if (policy.mode == Mode.FULL) return true
            if (pkg in protectedPackages) return policy.mode == Mode.PARTIAL && pkg in policy.allowlist
            return engine.isAllowed(policy, alwaysAllowed - protectedPackages, pkg)
        }

        fun effective(stored: Policy, override: LocalOverride?, now: MonoTime, released: Boolean): Policy {
            val e = if (override != null && override.isActive(now, stored.rev) && override.mode != stored.mode) stored.copy(mode = override.mode) else stored
            return if (released && e.mode != Mode.FULL) e.copy(mode = Mode.FULL) else e
        }

        fun mayCall(policy: Policy, number: String?, platformSaysEmergency: Boolean): Boolean = try {
            when {
                platformSaysEmergency -> true
                number.isNullOrBlank() -> true
                policy.mode != Mode.LIMITED -> true
                engine.mayCall(policy, number) -> true
                else -> false
            }
        } catch (e: Exception) {
            true
        }

        /** Today's guard tick (GuardService 0.6.4): GuardDecider.decide + AlertSettingsPass + AppSwitcher. */
        fun guardBlocks(eff: Policy, always: Set<String>, prot: Set<String>, fg: String, cls: String?, under: String?, call: Boolean,
                        pin: Boolean, alerts: Set<String>, blockSwitcher: Boolean, homes: Set<String>): Boolean {
            if (eff.mode == Mode.FULL) return false
            fun ok(p: String) = isAllowed(eff, always, prot, p)
            val decide = when {
                call -> false
                fg.isBlank() || fg == OWN -> false
                ok(fg) -> false
                PassThrough.isDialog(fg, cls) && under != null && under.isNotBlank() && (under == OWN || ok(under)) -> false
                else -> true
            }
            return decide &&
                !(pin && fg in alerts && cls == AlertSettingsScreen.ACTIVITY) &&
                !(!blockSwitcher && cls != null && fg in homes && cls.substringAfterLast('.').contains("Recents", ignoreCase = true))
        }

        fun notifHide(policy: Policy, always: Set<String>, prot: Set<String>, pkg: String, clearable: Boolean): Boolean {
            if (policy.mode == Mode.FULL || !clearable) return false
            if (pkg == OWN || pkg in always) return false
            return !isAllowed(policy, always, prot, pkg)
        }
    }

    // ---- the generated world ------------------------------------------------------------------------
    private val alertApp = "com.android.cellbroadcastreceiver"
    private val otherHome = "com.oem.launcher"
    private val oemSettingsExtra = "com.android.settings" // an OEM "extra" that is also protected (protected wins)
    private val prot = ProtectedPackages.build(setOf("com.oem.store"), OWN, DIALER)

    /** Allowlist candidates: ordinary, protected, always-allowed, alert app, other home, a system package. */
    private val pool = listOf(
        "com.whatsapp", "com.example.game", "com.android.settings", "com.android.vending", "com.oem.store",
        DIALER, alertApp, otherHome,
    )
    private val probes = pool + listOf(
        OWN, "com.android.systemui", "com.android.server.telecom", "com.android.phone", "com.android.emergency",
        "com.never.listed", "com.android.packageinstaller",
    )
    private val numbers = listOf("101", "112", "0527654321", "+972 52 765 4321", DAD, "0541112222", "*21*0541112222#", "", "00972501234567")
    private val contactSets = listOf(emptyList(), listOf(Contact("אמא", "052-765-4321"), Contact("אבא", DAD)))
    private val mono = MonoTime(5_000_000L, 7)

    /** Home-screen apps on the phone (they draw the app switcher): ours is never listed (Platform.homeScreens). */
    private val homes = setOf(otherHome, "com.sec.android.app.launcher")
    private val recents = "com.android.quickstep.RecentsActivity"

    private data class G(val fg: String, val cls: String?, val under: String? = null, val call: Boolean = false)

    /** Foreground screens the guard sees: apps, dialogs over allowed / blocked apps, the switcher, alert settings, a call. */
    private val guardCases = listOf(
        G("com.example.game", null), G("com.whatsapp", "com.whatsapp.Main"), G("com.android.settings", null),
        G(OWN, null), G(DIALER, null), G("com.example.game", null, call = true),
        G(otherHome, recents), G("com.sec.android.app.launcher", recents), G(otherHome, "com.oem.launcher.Home"),
        G("com.example.game", "com.example.RecentsActivity"), G("com.android.settings", recents),
        G(alertApp, AlertSettingsScreen.ACTIVITY), G(alertApp, "com.android.cellbroadcastreceiver.Alert"),
        G("com.google.android.permissioncontroller", "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity", "com.whatsapp"),
        G("com.google.android.permissioncontroller", "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity", "com.example.game"),
        G("android", "com.android.internal.app.ChooserActivity", OWN),
    )

    /** The always-allowed set as Kid.alwaysAllowed() builds it: alert choice + other homes (lock-only) + an OEM extra. */
    private fun always(showAlerts: Boolean, lockOnly: Boolean) = AlwaysAllowed.of(
        OWN, DIALER,
        setOf(oemSettingsExtra) + AlertChoice.alwaysAllowedExtra(showAlerts, setOf(alertApp)) + (if (lockOnly) setOf(otherHome) else emptySet()),
    )

    private fun overrides(rev: Long): List<LocalOverride?> = listOf(
        null,
        LocalOverride.start(Mode.FULL, 60, MonoTime(mono.elapsedMs - 1_000, 7), rev),
        LocalOverride.start(Mode.PARTIAL, 60, MonoTime(mono.elapsedMs - 1_000, 7), rev),
        LocalOverride.start(Mode.LIMITED, 60, MonoTime(mono.elapsedMs - 1_000, 7), rev),
        LocalOverride.start(Mode.LIMITED, 15, MonoTime(mono.elapsedMs - 16 * 60_000L, 7), rev), // expired
        LocalOverride.start(Mode.FULL, 60, MonoTime(mono.elapsedMs - 1_000, 7), rev - 1), // a newer parent policy ended it
        LocalOverride.start(Mode.FULL, 60, MonoTime(mono.elapsedMs - 1_000, 6), rev), // other boot
    )

    /**
     * The two real store states Kid.kt reads: (A) first run of this version, nothing written to the
     * rules keys (RulesStore migrates the v1 file); (B) an old parent's set_policy arrived through
     * the rules store (written to the new keys, mirrored into the v1 file) with the device set of
     * that moment (alerts hidden, launcher).
     */
    private fun stores(p: Policy): List<Pair<String, RulesStore>> {
        val v1a = PolicyStore(MemSlots()).also { it.propose(p, p.setBy, p.ts) }
        val a = RulesStore(MemSlots(), v1a)
        val v1b = PolicyStore(MemSlots())
        val b = RulesStore(MemSlots(), v1b)
        b.proposeV1(p, p.setBy, p.ts, always(false, false) - prot)
        return listOf("firstRun" to a, "viaRulesStore" to b)
    }

    private fun input(store: RulesStore, stored: Policy, released: Boolean, o: LocalOverride?, always: Set<String>, t: Long) = DecisionInput(
        rules = store.current(),
        v1 = { stored },
        v1Exact = if (store.v2Set()) null else store.v1View(),
        released = released,
        override = o,
        mono = mono,
        alwaysAllowed = always,
        protectedPackages = prot,
        time = TrustedTime(t, ok = t % 2 == 0L),
    )

    @Test fun goldenAppsCallsGridNotificationsAndOwnerPlanEqualTodaysRule() {
        val adapter = KidDecision()
        var apps = 0
        var calls = 0
        var views = 0
        var guards = 0
        val times = listOf(1_796_200_000_000L, 1_811_000_000_001L)
        for (mask in 0 until (1 shl pool.size)) {
            val allow = pool.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.let { if (mask % 3 == 0) it.reversed() else it }
            for (mode in Mode.entries) for (cs in contactSets) {
                val p = Policy(3L + mask % 5, mode, allow, cs, PARENT_A, 1_796_200_000_000L)
                for ((path, store) in stores(p)) {
                    val stored = store.v1View()
                    for (released in listOf(false, true)) for (o in overrides(stored.rev)) for (show in listOf(false, true)) for (lockOnly in listOf(false, true)) {
                        // Keep the size sane: every combination of (released, override) for each policy,
                        // device variants rotated through the masks.
                        if (((mask + (if (show) 1 else 0) + (if (lockOnly) 2 else 0)) % 4) != 0 && !(show == false && lockOnly == false)) continue
                        val al = always(show, lockOnly)
                        val view = adapter.view(input(store, stored, released, o, al, times[(mask + views) % 2]))
                        val eff = Today.effective(stored, o, mono, released)
                        views++
                        val ctx = "path=$path mode=$mode allow=$allow contacts=${cs.size} released=$released override=${o?.mode}/${o?.baseRev} show=$show lockOnly=$lockOnly"
                        if (view.openAll() != (eff.mode == Mode.FULL)) fail("openAll $ctx")
                        for (pkg in probes) {
                            val want = Today.isAllowed(eff, al, prot, pkg)
                            val got = view.app(pkg)
                            if (got.allowed != want) fail("app $pkg want=$want $ctx")
                            if (got.visible != want) fail("visible $pkg want=$want $ctx")
                            for (clearable in listOf(true, false)) {
                                val wantHide = Today.notifHide(eff, al, prot, pkg, clearable)
                                val gotHide = NotifRule.shouldHide(view.openAll(), al, OWN, pkg, clearable) { view.allowed(it) }
                                if (wantHide != gotHide) fail("notif $pkg clearable=$clearable $ctx")
                            }
                            apps++
                        }
                        val gridToday = (listOf(OWN) + probes).filter { it != OWN && Today.isAllowed(eff, al, prot, it) }
                        assertEquals(ctx, gridToday, HomeGrid.visible(view, OWN, listOf(OWN) + probes) { it })
                        val ownerToday = if (eff.mode == Mode.FULL) emptySet() else probes.filterTo(LinkedHashSet()) {
                            it != OWN && it !in al && it !in prot && it != otherHome && !Today.isAllowed(eff, al, prot, it)
                        }
                        assertEquals(ctx, ownerToday, OwnerPlan.toPause(view.openAll(), al, prot, OWN, setOf(otherHome), probes) { view.allowed(it) })
                        for (g in guardCases) for (pin in listOf(false, true)) for (bs in listOf(false, true)) {
                            val want = Today.guardBlocks(eff, al, prot, g.fg, g.cls, g.under, g.call, pin, setOf(alertApp), bs, homes)
                            val got = GuardBlock.shouldBlock(GuardDecider(), g.fg, g.cls, g.under, OWN, g.call, pin, setOf(alertApp), bs, homes) { view.allowed(it) } &&
                                !view.openAll()
                            if (want != got) fail("guard ${g} pin=$pin blockSwitcher=$bs want=$want $ctx")
                            guards++
                        }
                        for (n in numbers) for (em in listOf(false, true)) {
                            if (view.mayCall(n, em) != Today.mayCall(eff, n, em)) fail("call $n emergency=$em $ctx")
                            calls++
                        }
                    }
                }
            }
        }
        println("KidDecision golden: views=$views apps=$apps calls=$calls guard=$guards")
        assertEquals(views * probes.size, apps)
        assertEquals(views * numbers.size * 2, calls)
        // 256 allowlists × 3 modes × 2 contact sets × 2 store paths × 2 released × 7 overrides × 1.75 device variants = 75,264 views
        org.junit.Assert.assertTrue("golden set too small: $views", views > 70_000)
    }
}
