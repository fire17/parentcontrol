package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RulesStore

/**
 * `rules.enforce` is the shared truth about the home screen (owner's request, 2026-12-02 14:44): the
 * parent app chooses it, and the parent's switch ON this phone writes it. Pure decision here; the
 * Android side ([HomeSyncer] over a [HomePort]) only executes it.
 *
 * - The kid acts on the rules only when their value CHANGED from the one it last acted on ([acted],
 *   kid-local, never sent). Nothing remembered yet (first run of this version): the phone's real
 *   state wins; if real v2 rules disagree, the RULES are corrected, never the phone.
 * - v1-only rules ([RulesStore.v2Set] false): nothing is written (a write would turn them into v2 and
 *   make an old parent app view-only) and the phone is not touched; only their value is remembered.
 * - Released: nothing at all (release wins; [KidControl.releaseAll]/restoreAll are not fought).
 * - The rules unchanged but the phone changed (restoreAll offers the home screen again): the phone's
 *   state is written into the rules, so the parent sees it.
 */
object HomeEnforce {
    enum class Act {
        NOTHING,

        /** Stop offering our home screen (the phone's own comes back). */
        HOME_OFF,

        /** Offer our home screen again; Android asks a person on the phone to choose it. */
        OFFER_HOME,

        /** Write [Plan.remember] into the stored rules (a kid-local `setRules`; setBy and ts kept). */
        WRITE_RULES,
    }

    /** [remember] = the value to store as "acted on" once [act] succeeded (null = keep what is stored). */
    data class Plan(val act: Act, val remember: Enforce? = null)

    fun plan(rules: Enforce?, v2: Boolean, phone: Enforce, acted: Enforce?, released: Boolean): Plan = when {
        released || rules == null -> Plan(Act.NOTHING)
        // v1-only rules: never written (no silent migration), never followed. Their value (LAUNCHER, from
        // the migration) is remembered, so the FIRST set_rules is judged as a change: a parent's deliberate
        // LOCK_ONLY is followed, while an unrelated edit carrying LAUNCHER is not a change (the phone wins).
        !v2 -> Plan(Act.NOTHING, rules)
        // First sight: the phone's real state wins; disagreeing rules are corrected, the phone is not touched.
        acted == null -> if (rules == phone) Plan(Act.NOTHING, phone) else Plan(Act.WRITE_RULES, phone)
        // A parent changed it: follow (only the change is acted on, never the old value again).
        rules != acted -> when {
            rules == phone -> Plan(Act.NOTHING, rules)
            rules == Enforce.LOCK_ONLY -> Plan(Act.HOME_OFF, rules)
            else -> Plan(Act.OFFER_HOME, rules)
        }
        // Nobody changed the rules, but the phone moved (restoreAll): the phone's state goes into the rules.
        phone != acted -> Plan(Act.WRITE_RULES, phone)
        else -> Plan(Act.NOTHING)
    }

    enum class Local {
        /** Released: the switch is not offered then; refused if called anyway. */
        REFUSE,

        /** v1-only rules (or already equal): switch the home screen as today, write nothing. */
        SWITCH_ONLY,

        /** Write the rules first; switch only if the write applied. */
        WRITE_THEN_SWITCH,
    }

    /** The parent's PIN-gated switch on this phone (the PIN gate itself is [ControlAccess], checked before). */
    fun local(v2: Boolean, released: Boolean, rules: Enforce?, target: Enforce): Local = when {
        released -> Local.REFUSE
        v2 && rules != target -> Local.WRITE_THEN_SWITCH
        else -> Local.SWITCH_ONLY
    }

    fun of(offersHome: Boolean): Enforce = if (offersHome) Enforce.LAUNCHER else Enforce.LOCK_ONLY

    fun of(e: Enforcement): Enforce = if (e == Enforcement.LAUNCHER) Enforce.LAUNCHER else Enforce.LOCK_ONLY

    /** Stored as the enum name; anything else (or unreadable) = nothing remembered = first sight again. */
    fun decode(raw: String?): Enforce? = raw?.let { Enforce.fromWire(it) }

    fun encode(e: Enforce): String = e.name
}

/** What [HomeSyncer] needs from the phone. Android: Kid.kt / KidControl.kt. */
interface HomePort {
    /** Our home screen is offered now ([HomeEnforce.of]). */
    fun phone(): Enforce

    /** Switch our home alias; true only if it took. */
    fun setHome(e: Enforce): Boolean

    fun acted(): Enforce?

    fun setActed(e: Enforce): Boolean

    fun released(): Boolean

    /** A kid-local write bumped rev from [fromRev] to [toRev] (e.g. keep an active PIN override alive). */
    fun afterLocalWrite(fromRev: Long, toRev: Long) {}
}

/**
 * Executes [HomeEnforce] over the real [RulesStore]. One lock: the reconciler and the local switch
 * never interleave. Loop-free by construction: a write or a switch changes exactly what the next
 * [reconcile] compares, and the remembered value is stored right after it.
 */
class HomeSyncer(private val store: RulesStore, private val port: HomePort) {
    private val lock = Any()

    /** Run on every stored change (and at start). Never throws. */
    fun reconcile(): HomeEnforce.Act = synchronized(lock) {
        try {
            val rules = try { store.current().enforce } catch (t: Throwable) { null }
            val v2 = try { store.v2Set() } catch (t: Throwable) { false }
            val p = HomeEnforce.plan(rules, v2, port.phone(), port.acted(), port.released())
            val e = p.remember
            when (p.act) {
                HomeEnforce.Act.NOTHING -> if (e != null && e != port.acted()) port.setActed(e)
                HomeEnforce.Act.HOME_OFF, HomeEnforce.Act.OFFER_HOME -> if (e != null && port.setHome(e)) port.setActed(e)
                HomeEnforce.Act.WRITE_RULES -> if (e != null && write(e)) port.setActed(e)
            }
            p.act
        } catch (t: Throwable) {
            HomeEnforce.Act.NOTHING
        }
    }

    /** The parent's switch on this phone. False = refused / not done (nothing half-done: rules first). */
    fun local(target: Enforce): Boolean = synchronized(lock) {
        try {
            val v2 = store.v2Set()
            when (HomeEnforce.local(v2, port.released(), store.current().enforce, target)) {
                HomeEnforce.Local.REFUSE -> return false
                HomeEnforce.Local.WRITE_THEN_SWITCH -> if (!write(target)) return false
                HomeEnforce.Local.SWITCH_ONLY -> Unit
            }
            val ok = port.setHome(target)
            if (ok && v2) port.setActed(target)
            ok
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * A kid-local `setRules`: only `enforce` changes; baseRev = the current one, so a parent's edit based
     * on the old baseRev ends in the parent's existing conflict flow (RulesReconcile.plan also checks
     * `enforce` before sending on top of rules stamped with its own id).
     * The stored `setBy` and `ts` are KEPT (`t = cur.ts`): the child's "set by Mom · since 15:10" line,
     * and the parent's "set by you, 15:10", stay exactly as they were. Pruning with that older time is
     * harmless: it can only keep one-time changes that already ended, and every reader prunes or checks
     * `hasEndedAt` with the real time anyway.
     * No always-allowed check: the write names no package that was not already stored, and the set
     * itself changes with the mode (lock-only adds the phone's own home screens), which would refuse
     * the way back for rules that were valid when written.
     */
    private fun write(e: Enforce): Boolean = try {
        val cur = store.current()
        val r = store.setRules(cur.baseRev, PassiveRules.of(cur).copy(enforce = e), setBy = cur.setBy, t = cur.ts, alwaysAllowed = emptySet())
        if (r.applied) runCatching { port.afterLocalWrite(cur.rev, r.rules.rev) }
        r.applied
    } catch (t: Throwable) {
        false
    }
}
