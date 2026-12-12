package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RuleIds
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.ZoneTime
import java.security.SecureRandom

/*
 * Rules v2 on the parent side (notes/RULES-V2.md §6, RULES-V2-BUILD-NOTES "PARENT lane").
 *
 * Two kinds of change, never mixed:
 * - PASSIVE (the normal day): `set_rules(baseRev, …)`, compare-and-swap like v1 `set_policy`.
 *   At most one pending per child ([PendingRules]); a newer edit replaces it.
 * - ACTIVE ("right now"): `act` with ONE op id per user action ([PendingAct]); the op id is saved
 *   with the op and reused on every retry, so a retry after a lost reply applies once (DUP = success).
 *
 * Privacy (§9): nothing here carries usage. The parent knows the rules it wrote, the kid's `timeOk`
 * bit, and nothing about minutes used or left.
 */

/** Does this child's phone speak rules v2? Learned from the `rules_state` probe. */
enum class RulesSupport {
    /** Not probed yet (e.g. a vault written by 0.4.0). */
    UNKNOWN,

    /** The probe got `bad_request`: today's three-mode screens, plus "update the app on the child's phone". */
    V1_ONLY,

    /** The probe answered `ok` with `v >= 2`. */
    V2,
}

/** The kid's last v2 reply: the rules in force (incl. `baseRev`) and its `timeOk` bit (§9 b). */
data class RulesKnown(val rules: Rules, val timeOk: Boolean)

/**
 * A passive edit the kid has not confirmed. [baseRev] = the kid's `baseRev` the parent was looking at.
 * [blocked] = retrying cannot help (the kid no longer accepts this phone).
 * [base] = the rules the parent was looking at (null = an edit stored before parent 0.8.3): what
 * [RulesMerge] needs to lay only this phone's change on top after losing to another parent.
 */
data class PendingRules(
    val draft: PassiveRules,
    val baseRev: Long,
    val createdAt: Long,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val blocked: Boolean = false,
    val base: PassiveRules? = null,
)

/**
 * What an edit is built from: the kid's `baseRev` at that moment and the rules then. A screen takes it
 * when it OPENS and hands it back with Save, so a draft made from older rules is never stamped as if it
 * were made from the newest ones (that would defeat the kid's compare-and-set).
 */
data class EditFrom(val baseRev: Long, val rules: PassiveRules)

/** This phone's edit that was not applied, with what it was built from ([from] null = unknown: no "on top"). */
data class LostRules(val mine: PassiveRules, val from: PassiveRules?)

/**
 * One "right now" action the kid has not confirmed. [op] carries its op id ([ActOp.id]); it never
 * changes on retry. [forMin] = the duration the parent chose (null = an absolute end or no end), used
 * only to offer "send again" with a fresh end after `EXPIRED`.
 */
data class PendingAct(
    val op: ActOp,
    val createdAt: Long,
    val forMin: Int? = null,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val blocked: Boolean = false,
) {
    val opId: String get() = op.id
}

/** What the parent must be told about a v2 change (strings `rn_notice_*`). */
enum class RulesNotice {
    /** Another parent changed the normal day first: theirs is shown, this phone's edit can be re-applied on top. */
    CONFLICT,

    /** The kid phone answered but could not save. Retried. */
    KID_COULD_NOT_SAVE,

    /** The kid phone refused the change as invalid. */
    REJECTED,

    /** A "right now" change did not reach the phone before it would have ended. */
    EXPIRED,

    /** Already answered / already ended (by the other parent, or it ran out). */
    GONE,
}

/** Everything v2 about one child. Default = a child from a 0.4.0 vault (never probed). */
data class ChildV2(
    val support: RulesSupport = RulesSupport.UNKNOWN,
    /** The kid's appVersion when the probe said v1-only; a different version is probed again. */
    val v1OnlyVersion: String? = null,
    val known: RulesKnown? = null,
    val pending: PendingRules? = null,
    val acts: List<PendingAct> = emptyList(),
    val notice: RulesNotice? = null,
    /** This phone's passive edit that was NOT applied (conflict / rejected), for a re-apply on top. */
    val discarded: PassiveRules? = null,
    /** What [discarded] was built from (null = unknown, an edit lost before parent 0.8.3: it cannot go "on top"). */
    val discardedFrom: PassiveRules? = null,
    /** The "right now" action that came back EXPIRED, for "send again?". */
    val expired: PendingAct? = null,
) {
    val isV2: Boolean get() = support == RulesSupport.V2 && known != null

    /** What a new passive edit starts from: the pending edit if any, else the rules in force. */
    fun editBase(): PassiveRules? = pending?.draft ?: known?.rules?.let { PassiveRules.of(it) }

    /**
     * What an edit starting from [editBase] is built from. On top of a waiting edit it is still built from
     * what THAT edit was built from (its rev, its base), never from a rev this phone learned later.
     */
    fun editFrom(): EditFrom? {
        val k = known?.rules ?: return null
        val p = pending
        return if (p != null) EditFrom(p.baseRev, p.base ?: PassiveRules.of(k)) else EditFrom(k.baseRev, PassiveRules.of(k))
    }

    /** "Apply mine on top" can be offered: the lost edit and what it was built from are both known. */
    val canRedo: Boolean get() = discarded != null && discardedFrom != null

    fun hasRetryable(): Boolean = pending?.blocked == false || acts.any { !it.blocked }

    fun nextRetryAt(): Long? =
        (listOfNotNull(pending?.takeUnless { it.blocked }?.nextAttemptAt) + acts.filterNot { it.blocked }.map { it.nextAttemptAt }).minOrNull()
}

/** Op ids (`[a-z0-9]{1,16}`), random. One per user action; also the id of the one-time change it adds. */
object OpIds {
    private val rnd = SecureRandom()
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

    fun random(): String = String(CharArray(12) { ALPHABET[rnd.nextInt(ALPHABET.length)] })

    fun isValid(s: String): Boolean = RuleIds.isWindowId(s)
}

/** Compare-and-swap for passive edits, the v2 twin of [Reconcile.plan]. */
object RulesReconcile {
    sealed interface Plan {
        object AlreadyApplied : Plan
        data class Conflict(val kid: Rules) : Plan
        data class Send(val baseRev: Long) : Plan
    }

    fun plan(p: PendingRules, kid: Rules, myNodeId: String?): Plan = when {
        PassiveRules.of(kid) == p.draft -> Plan.AlreadyApplied
        kid.baseRev == p.baseRev -> Plan.Send(kid.baseRev)
        // The normal day changed since the parent looked. Only when the LAST write was this phone's own
        // set_rules (rev == baseRev, setBy me: an earlier edit whose reply was lost) is it safe to send on
        // top; otherwise another parent changed it: theirs is shown, this edit can be re-applied.
        // A kid-local home-screen write (kid HomeEnforce.kt) keeps setBy, so it looks like ours: when the
        // home-screen choice differs from this edit's, it is NOT ours to overwrite → the conflict flow.
        kid.rev == kid.baseRev && myNodeId != null && kid.setBy == myNodeId && kid.enforce == p.draft.enforce -> Plan.Send(kid.baseRev)
        else -> Plan.Conflict(kid)
    }

    fun reschedule(p: PendingRules, now: Long, backoff: Backoff): PendingRules =
        p.copy(attempts = p.attempts + 1, nextAttemptAt = now + backoff.delayMs(p.attempts))

    fun reschedule(a: PendingAct, now: Long, backoff: Backoff): PendingAct =
        a.copy(attempts = a.attempts + 1, nextAttemptAt = now + backoff.delayMs(a.attempts))
}

/**
 * The three modes as one-tap presets that write the normal day (§4.9). Per-app timers, `show`,
 * `tap` and messages are kept; only Open/Locked, "every other app" and calls change.
 * - FULL: every other app OPEN, calls ANYONE, every card OPEN.
 * - PARTIAL: every other app LOCKED, calls ANYONE; the draft's apps OPEN, every other card LOCKED.
 * - LIMITED: every other app LOCKED, calls PARENTS, every card LOCKED.
 */
object RulesPresets {
    fun apply(cur: PassiveRules, d: PolicyDraft): PassiveRules {
        val cards = cur.base.apps
        val base = when (d.mode) {
            Mode.FULL -> Base(Access.OPEN, Calls.ANYONE, cards.map { it.copy(access = Access.OPEN) })
            Mode.PARTIAL -> {
                val allow = d.allowlist.filter { it !in AlwaysAllowed.SYSTEM_PACKAGES }.toSet()
                val have = cards.map { it.pkg }.toSet()
                Base(
                    Access.LOCKED, Calls.ANYONE,
                    cards.map { it.copy(access = if (it.pkg in allow) Access.OPEN else Access.LOCKED) } +
                        allow.filter { it !in have }.sorted().map { AppCard(it, Access.OPEN) },
                )
            }
            Mode.LIMITED -> Base(Access.LOCKED, Calls.PARENTS, cards.map { it.copy(access = Access.LOCKED) })
        }
        return cur.copy(contacts = d.contacts, base = base)
    }

    /** Which preset the normal day matches exactly (for the "now" mark on a mode card), or null. */
    fun matching(p: PassiveRules): Mode? {
        val b = p.base
        return when {
            b.others == Access.OPEN && b.calls == Calls.ANYONE && b.apps.all { it.access == Access.OPEN } -> Mode.FULL
            b.others == Access.LOCKED && b.calls == Calls.PARENTS && b.apps.all { it.access == Access.LOCKED } -> Mode.LIMITED
            b.others == Access.LOCKED && b.calls == Calls.ANYONE -> Mode.PARTIAL
            else -> null
        }
    }
}

/** One "right now" action as the parent chose it, before it becomes an `act` op. */
sealed interface NowAction {
    /** Shown to the child (≤ 32 chars), e.g. "נעול עכשיו". */
    val name: String

    /** Every other app locked (calls as the normal day says). [forMin] null + [untilAt] null = until a parent ends it. */
    data class LockAll(override val name: String, val forMin: Int? = null, val untilAt: Long? = null) : NowAction

    /** Everything locked and calls only to the parents, until [untilAt] (null = until a parent ends it). */
    data class CallsOnly(override val name: String, val forMin: Int? = null, val untilAt: Long? = null) : NowAction

    /** Open [pkg] for [forMin] minutes (its timer is not counted meanwhile, §5 step 2). */
    data class OpenApp(override val name: String, val pkg: String, val forMin: Int) : NowAction

    /** End the one-time change [onceId] now. */
    data class End(val onceId: String) : NowAction { override val name: String get() = "" }

    /** Start [pkg]'s timer over now. */
    data class ResetTimer(val pkg: String) : NowAction { override val name: String get() = "" }
}

/** Builds the `act` op for a [NowAction] (pure: ids and clock are injected). */
object NowOps {
    /**
     * [opId] is also the one-time change's id. Ends are absolute (`now + forMin`) and the start is
     * `ARRIVAL`: a change that arrives late does only what remains, and one that arrives after its end
     * comes back EXPIRED (§10 "late delivery") instead of being shifted silently.
     */
    fun op(a: NowAction, opId: String, now: Long): ActOp = when (a) {
        is NowAction.LockAll -> ActOp.AddOnce(opId, once(opId, a.name, end(now, a.forMin, a.untilAt), now, Change(others = Access.LOCKED)))
        is NowAction.CallsOnly -> ActOp.AddOnce(opId, once(opId, a.name, end(now, a.forMin, a.untilAt), now, Change(others = Access.LOCKED, calls = Calls.PARENTS)))
        is NowAction.OpenApp -> ActOp.AddOnce(opId, once(opId, a.name, end(now, a.forMin, null), now, Change(apps = listOf(AppAccess(a.pkg, Access.OPEN)))))
        is NowAction.End -> ActOp.EndOnce(opId, a.onceId)
        is NowAction.ResetTimer -> ActOp.ResetTimer(opId, a.pkg)
    }

    fun forMin(a: NowAction): Int? = when (a) {
        is NowAction.LockAll -> a.forMin
        is NowAction.CallsOnly -> a.forMin
        is NowAction.OpenApp -> a.forMin
        else -> null
    }

    /** The same action again after EXPIRED: a NEW op id and, for a duration, a fresh end from [now]. */
    fun again(a: PendingAct, opId: String, now: Long): ActOp? {
        val op = a.op as? ActOp.AddOnce ?: return null
        val m = a.forMin ?: return null
        val o = op.once
        return ActOp.AddOnce(opId, Once(opId, o.name, null, now + m * 60_000L, null, now, "", o.change))
    }

    private fun end(now: Long, forMin: Int?, untilAt: Long?): Long? = untilAt ?: forMin?.let { now + it * 60_000L }

    private fun once(id: String, name: String, until: Long?, now: Long, change: Change) =
        Once(id, name.trim().take(RulesLimits.MAX_WINDOW_NAME_LEN), null, until, null, now, "", change)

    /** The next local [minuteOfDay] strictly after [now] in [rules]' zone (e.g. "until 07:00"). */
    fun nextAt(rules: Rules, minuteOfDay: Int, now: Long): Long {
        val zone = rules.zone
        val d = ZoneTime.date(now, zone)
        return listOf(d, d.plusDays(1), d.plusDays(2)).map { ZoneTime.instant(it, minuteOfDay, zone) }.first { it > now }
    }

    /** One-time changes not ended at [now] (the kid's `until` is authoritative), newest first. */
    fun live(rules: Rules, now: Long): List<Once> = rules.once.filterNot { it.hasEndedAt(now) }.reversed()
}
