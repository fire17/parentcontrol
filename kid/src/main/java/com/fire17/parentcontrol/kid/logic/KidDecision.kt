package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Device
import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.core.Layer
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PhoneNumbers
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.PolicyEngine
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesEngine
import com.fire17.parentcontrol.core.RulesMigration
import com.fire17.parentcontrol.core.Tap
import com.fire17.parentcontrol.core.TrustedTime
import com.fire17.parentcontrol.core.Usage
import com.fire17.parentcontrol.core.Verdict

/**
 * Everything one decision needs, read once (the guard builds one per tick, the grid one per load).
 *
 * @property rules the rules in force (RulesStore.current()), or null if they could not be read.
 * @property lastGood the LAST_GOOD copy, read only when [rules] cannot be used (failure rule).
 * @property v1 the stored v1 policy (failure rule step 3); read only when needed. May throw: then
 *   everything is open (failure rule step 4).
 * @property v1Exact the exact v1 policy an old parent stored, while no `set_rules` was ever applied
 *   (RulesStore.v1View() when !v2Set()), else null. See [KidDecision.View.usable].
 * @property override the stored PIN override; the adapter checks [LocalOverride.isActive] itself.
 * @property usage the kid-local ledger entry of a timed app. Never leaves the phone.
 */
data class DecisionInput(
    val rules: Rules?,
    val lastGood: () -> Rules? = { null },
    val v1: () -> Policy,
    val v1Exact: Policy? = null,
    val released: Boolean,
    val override: LocalOverride?,
    val mono: MonoTime,
    val alwaysAllowed: Set<String>,
    val protectedPackages: Set<String>,
    val time: TrustedTime,
    val usage: (String) -> Usage? = { null },
)

/** Why an app is (not) allowed, in words the block card can say. */
enum class Why {
    /** Allowed by the rules. */
    OPEN,

    /** Dialer, in-call UI, system UI, emergency, own app: never blocked. */
    ALWAYS,

    /** A parent released the phone, or nothing could be read (failure rule: everything open). */
    NOTHING_ENFORCED,

    /** Locked by the normal day or by the PIN override (no named window). */
    LOCKED,

    /** Locked by a named weekly window or one-time change ([AppVerdict.name]). */
    WINDOW,

    /** The app's timer ran out. */
    TIME_UP,
}

/**
 * One answer about one app. [until] = when this ends by itself (trusted wall ms); null = no known
 * end (for [Why.TIME_UP]: "when a parent resets"). [name] = the window's name for [Why.WINDOW].
 * [visible] = shown on our home grid. [counted] = foreground time counts against its timer.
 * [minutes] = the app's timer when the rules engine decided (the ledger and warnings use it).
 */
data class AppVerdict(
    val allowed: Boolean,
    val why: Why,
    val until: Long? = null,
    val name: String? = null,
    val visible: Boolean = allowed,
    val counted: Boolean = false,
    val minutes: Int? = null,
    /** Timer time left in this period, when [counted] (kid-only: warnings and the child's own screens). */
    val leftMs: Long? = null,
    /** Blocked, yet the parent chose `show = ALWAYS`: on our home grid, dimmed (CardRules.kt). Never in lock-only. */
    val dimmed: Boolean = false,
    /** The card's `tap` as the engine resolved it (lock-only: NOTHING is already MESSAGE). */
    val tap: Tap = Tap.ASK,
    /** The parent's text for the block card: the app's own, else the general one; null = none. */
    val msg: String? = null,
)

/**
 * THE kid's rule (RULES-V2 §5 through core's [RulesEngine]), the only one in force: the guard, the
 * home grid, the call rule, the notification guard and the device-owner plan all ask this. Pure.
 *
 * Layers, in this order: [Released] (a released phone enforces nothing) → the rules engine with the
 * PIN override passed in as its `Mode?` (protected packages and the always-allowed set are the
 * engine's [Device]) → failure rule: rules in force → LAST_GOOD → the stored v1 policy through
 * today's rule ([GuardDecider.isAllowed], [CallRule]) → everything open. Never throws. A call is
 * never refused because of a failure: any doubt places it.
 */
class KidDecision(countryCode: String = PhoneNumbers.DEFAULT_COUNTRY_CODE) {
    private val engine = RulesEngine(countryCode)
    private val legacy = GuardDecider(PolicyEngine(countryCode))
    private val legacyCalls = CallRule(PolicyEngine(countryCode))

    /** The last cleaned rules (the guard asks 5×/s; the inputs rarely change). Keyed by identity/equality. */
    private class Clean(val stored: Rules, val exact: Policy?, val unnameable: Set<String>, val prot: Set<String>, val rules: Rules)

    @Volatile private var last: Clean? = null

    /** What one input resolved to. */
    sealed interface Source {
        /** The rules engine over [rules], with the active PIN override's mode (null = none). */
        data class V2(val rules: Rules, val override: Mode?) : Source

        /** Failure rule step 3: the stored v1 policy, override applied, through today's rule. */
        data class V1(val effective: Policy) : Source

        /** Released, or nothing readable: everything open, every call placed. */
        object Open : Source
    }

    /** One resolved input: build it once, ask it many questions. */
    inner class View(val input: DecisionInput) {
        private val device = Device(input.alwaysAllowed, input.protectedPackages)

        /** What a rule may not name on this phone: always allowed and not protected (protected wins, as v1). */
        private val unnameable = input.alwaysAllowed - input.protectedPackages

        val source: Source = resolve()

        private fun resolve(): Source {
            if (input.released) return Source.Open
            val candidates: List<() -> Rules?> = listOf({ input.rules }, input.lastGood)
            for (candidate in candidates) {
                val r = try { candidate() } catch (t: Throwable) { null } ?: continue
                val usable = try { usable(r) } catch (t: Throwable) { null } ?: continue
                val mode = input.override?.takeIf { it.isActive(input.mono, usable.rev) }?.mode
                return Source.V2(forOverride(usable, mode), mode)
            }
            return try {
                Source.V1(EffectivePolicy.of(input.v1(), input.override, input.mono))
            } catch (t: Throwable) {
                Source.Open
            }
        }

        /**
         * The rules as the engine may read them, or throws.
         * - While no `set_rules` was ever applied ([DecisionInput.v1Exact]), the normal day is
         *   re-derived from that exact v1 policy with THIS phone's always-allowed set (the stored
         *   cards were filtered with the set of the moment they were written; the alert switch or
         *   lock-only may have changed it since).
         * - `requireNoAlwaysAllowed`: a card or window naming a package that is always allowed here
         *   (e.g. an app that became the default dialer after a parent named it) has that name
         *   removed instead of discarding the rules: step 0 allows it anyway, so the answer is the
         *   same, while falling back would loosen everything else.
         * - A probe decision proves the rules evaluate on this phone (e.g. its time-zone data).
         */
        private fun usable(stored: Rules): Rules {
            last?.let { c ->
                if (c.stored === stored && c.exact == input.v1Exact && c.unnameable == unnameable && c.prot == input.protectedPackages) return c.rules
            }
            return clean(stored).also { last = Clean(stored, input.v1Exact, unnameable, input.protectedPackages, it) }
        }

        private fun clean(stored: Rules): Rules {
            val exact = input.v1Exact
            val r = if (exact != null) stored.copy(contacts = exact.contacts, base = baseOf(exact.mode, exact.allowlist)) else stored
            val clean = try {
                r.requireNoAlwaysAllowed(unnameable)
            } catch (e: IllegalArgumentException) {
                stripNames(r, unnameable)
            }
            engine.decide(clean, PROBE, input.time, null, null, device)
            engine.callsInForce(clean, input.time, null)
            return clean
        }

        private fun baseOf(mode: Mode, allowlist: List<String>) = RulesMigration.baseOf(mode, allowlist.filter { it !in unnameable })

        /**
         * PIN override PARTIAL today means "the stored policy with mode PARTIAL": its allowlist opens.
         * The migration drops a LIMITED policy's allowlist (v1 LIMITED ignores it), so while the
         * rules are still that v1 policy the override reads its cards from the exact policy.
         */
        private fun forOverride(r: Rules, mode: Mode?): Rules {
            val exact = input.v1Exact ?: return r
            if (mode != Mode.PARTIAL) return r
            return r.copy(base = r.base.copy(apps = baseOf(Mode.PARTIAL, exact.allowlist).apps))
        }

        /** True when no app is blocked at all (the guard and the listeners skip their work). */
        fun openAll(): Boolean = when (val s = source) {
            Source.Open -> true
            is Source.V1 -> s.effective.mode == Mode.FULL
            is Source.V2 -> s.override == Mode.FULL ||
                (s.override == null && try { engine.restrictsNothing(s.rules, input.time.wallMs) } catch (t: Throwable) { false })
        }

        /** Is [pkg] allowed now, why, until when, is it shown. */
        fun app(pkg: String): AppVerdict = when (val s = source) {
            Source.Open -> AppVerdict(true, Why.NOTHING_ENFORCED)
            is Source.V1 -> legacyApp(s.effective, pkg)
            is Source.V2 -> try {
                fromVerdict(s.rules, pkg, engine.decide(s.rules, pkg, input.time, input.usage(pkg), s.override, device))
            } catch (t: Throwable) {
                // Not expected after the probe: the failure rule for this one answer.
                try { legacyApp(EffectivePolicy.of(input.v1(), input.override, input.mono), pkg) } catch (u: Throwable) { AppVerdict(true, Why.NOTHING_ENFORCED) }
            }
        }

        fun allowed(pkg: String): Boolean = app(pkg).allowed

        /**
         * May [number] be called? Emergency (core's list or the platform's) and the parents' numbers:
         * always, in every state. A missing number, released, unreadable, or any error: placed.
         */
        fun mayCall(number: String?, platformSaysEmergency: Boolean): Boolean {
            if (platformSaysEmergency || number.isNullOrBlank()) return true
            return when (val s = source) {
                Source.Open -> true
                is Source.V1 -> legacyCalls.decide(s.effective, number, false) == CallVerdict.PLACE
                is Source.V2 -> try { engine.mayCall(s.rules, number, input.time, s.override) } catch (t: Throwable) { true }
            }
        }

        private fun left(r: Rules, pkg: String): Long? {
            val card = r.base.card(pkg) ?: return null
            val min = card.minutes ?: return null
            return (min * 60_000L - engine.usedInPeriod(r, card, pkg, input.time, input.usage(pkg))).coerceAtLeast(0L)
        }

        /** The parent's time zone of the rules in force (display of "until"), or null without v2 rules. */
        fun zone(): java.time.ZoneId? = (source as? Source.V2)?.let { try { it.rules.zone } catch (t: Throwable) { null } }

        /** Apps with a timer in the rules in force; null = no rules readable (the ledger keeps its entries). */
        fun timedApps(): Set<String>? = (source as? Source.V2)?.rules?.base?.apps?.filter { it.minutes != null }?.map { it.pkg }?.toSet()

        /**
         * True when [u] belongs to a period that is over: a reset time was crossed in trusted time
         * (at low confidence only after 12 h of real time, core's rule) or a parent reset the timer
         * after it started. The ledger then starts a new period from 0 (§4.8: overwritten, no history).
         */
        fun periodEnded(pkg: String, u: Usage): Boolean {
            val r = (source as? Source.V2)?.rules ?: return false
            val card = r.base.card(pkg)?.takeIf { it.minutes != null } ?: return false
            return try { engine.usedInPeriod(r, card, pkg, input.time, u.copy(usedMs = 1L)) == 0L } catch (t: Throwable) { false }
        }

        private fun legacyApp(effective: Policy, pkg: String): AppVerdict {
            val allowed = legacy.isAllowed(effective, input.alwaysAllowed, input.protectedPackages, pkg)
            val always = pkg in input.alwaysAllowed && pkg !in input.protectedPackages
            return AppVerdict(allowed, if (always) Why.ALWAYS else if (allowed) Why.OPEN else Why.LOCKED)
        }

        private fun fromVerdict(r: Rules, pkg: String, v: Verdict): AppVerdict {
            val why = when {
                v.layer == Layer.ALWAYS -> Why.ALWAYS
                v.allowed -> Why.OPEN
                v.reason == Verdict.TIME_UP -> Why.TIME_UP
                v.layer == Layer.ONCE || v.layer == Layer.WEEKLY -> Why.WINDOW
                else -> Why.LOCKED
            }
            val timed = v.layer != Layer.ALWAYS && v.layer != Layer.OVERRIDE
            return AppVerdict(
                allowed = v.allowed,
                why = why,
                until = v.until,
                name = if (why == Why.WINDOW) v.reason else null,
                visible = v.allowed && v.visible,
                counted = v.counted,
                minutes = if (timed) r.base.card(pkg)?.minutes else null,
                leftMs = if (v.counted) left(r, pkg) else null,
                dimmed = !v.allowed && v.visible && r.enforce == Enforce.LAUNCHER,
                tap = v.tap,
                msg = v.msg,
            )
        }
    }

    fun view(input: DecisionInput): View = View(input)

    companion object {
        /** A package no rule names (valid syntax): proves a rules object evaluates here. */
        private const val PROBE = "pcontrol.probe.none"

        /** [r] without any card or window entry naming one of [names]. */
        fun stripNames(r: Rules, names: Set<String>): Rules = r.copy(
            base = r.base.copy(apps = r.base.apps.filter { it.pkg !in names }),
            weekly = r.weekly.map { w -> w.copy(change = w.change.copy(apps = w.change.apps.filter { it.pkg !in names })) },
            once = r.once.map { o -> o.copy(change = o.change.copy(apps = o.change.apps.filter { it.pkg !in names })) },
        )
    }
}
