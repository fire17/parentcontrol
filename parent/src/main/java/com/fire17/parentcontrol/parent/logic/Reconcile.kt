package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.ErrorCode
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.Reply

/**
 * Rev handling for a pending change (DESIGN: `rev` is monotonic; the kid applies a change only if
 * its rev is greater than the current one, and answers with the resulting policy either way).
 *
 * The parent never shows a change as applied until the kid's own reply contains it.
 */
object Reconcile {

    /** What to do with a pending change after reading the kid's current policy (`state`). */
    sealed interface Plan {
        /** The kid already has these rules (e.g. our earlier send applied but its reply was lost). */
        object AlreadyApplied : Plan

        /** Another parent changed the rules after this parent last looked: theirs win, parent redoes. */
        data class Conflict(val kid: Policy) : Plan

        /** Send this policy (rev = kid rev + 1). */
        data class Send(val policy: Policy) : Plan
    }

    fun plan(pending: PendingChange, kid: Policy, myNodeId: String?): Plan = when {
        pending.draft.sameAs(kid) -> Plan.AlreadyApplied
        // Newer than what the parent saw AND not written by this phone → another parent won.
        // (Written by this phone = our own earlier send that applied while its reply was lost.)
        kid.rev > pending.baseRev && SetByMapper.of(kid, myNodeId) != SetBy.ME -> Plan.Conflict(kid)
        else -> Plan.Send(pending.draft.toPolicy(kid.rev + 1))
    }

    /** Result of a `set_policy` round trip, judged only from the kid's reply. */
    enum class Result {
        /** The kid's resulting policy has our rules. */
        APPLIED,

        /** The kid kept a policy with rev ≥ ours that is not ours: another parent got there first. */
        CONFLICT,

        /** The kid answered with an older rev: it could not save (WRITE_FAILED). Retry later. */
        NOT_SAVED,
    }

    fun result(sent: Policy, draft: PolicyDraft, kidResult: Policy): Result = when {
        kidResult.rev >= sent.rev && draft.sameAs(kidResult) -> Result.APPLIED
        kidResult.rev >= sent.rev -> Result.CONFLICT
        else -> Result.NOT_SAVED
    }

    /** How an error reply affects the pending change. */
    enum class ErrorEffect { RETRY_LATER, STOP_NOT_PAIRED, DROP_REJECTED }

    fun onError(code: ErrorCode): ErrorEffect = when (code) {
        ErrorCode.AUTH -> ErrorEffect.STOP_NOT_PAIRED
        ErrorCode.BAD_REQUEST -> ErrorEffect.DROP_REJECTED
        ErrorCode.NOT_FOUND, ErrorCode.INTERNAL -> ErrorEffect.RETRY_LATER
    }

    /**
     * The kid's rev went DOWN compared to the last policy this phone saw: it lost its stored
     * settings (unreadable → it falls back to FULL, rev 0, setBy "") or fell back to an older copy.
     */
    fun isReset(previous: Policy?, now: Policy): Boolean = previous != null && now.rev < previous.rev

    /**
     * A child after a `state` reply: the kid's policy becomes the known one. On a reset the rules
     * it had before are kept in [Child.lostPolicy] for a one-tap re-apply and the parent is told
     * ([Notice.POLICY_RESET]). Nothing is sent from here: a reset is never repaired silently.
     */
    fun applyState(c: Child, st: Reply.State, myNodeId: String? = null): Child {
        val prev = c.known?.policy
        val reset = isReset(prev, st.policy)
        return c.copy(
            known = KnownState(st.policy, st.tier, st.health, st.appVersion),
            addr = st.addr ?: c.addr,
            notice = when {
                // Another parent already set rules after the reset: never offer a silent overwrite.
                reset && SetByMapper.of(st.policy, myNodeId) == SetBy.OTHER_PARENT -> Notice.POLICY_RESET_SET_BY_OTHER
                reset -> Notice.POLICY_RESET
                c.notice == Notice.NOT_PAIRED_ANYMORE -> null // it answered `state`, so it accepts us
                else -> c.notice
            },
            lostPolicy = if (reset && prev != null) PolicyDraft.of(prev) else c.lostPolicy,
        )
    }

    /** A pending change after a failed attempt (unreachable / not saved / kid internal error). */
    fun reschedule(p: PendingChange, now: Long, backoff: Backoff): PendingChange =
        p.copy(attempts = p.attempts + 1, nextAttemptAt = now + backoff.delayMs(p.attempts))

    /**
     * The pending change after a new edit. A newer edit replaces the old one and is tried at once;
     * [baseRev] is the kid rev the parent is looking at now.
     */
    fun newPending(draft: PolicyDraft, knownRev: Long, now: Long): PendingChange =
        PendingChange(draft = draft, baseRev = knownRev, createdAt = now, attempts = 0, nextAttemptAt = now)
}
