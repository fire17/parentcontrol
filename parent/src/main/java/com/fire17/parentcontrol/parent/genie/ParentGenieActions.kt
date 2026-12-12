package com.fire17.parentcontrol.parent.genie

import android.content.Context
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.parentApp
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.OneTapApply
import com.fire17.parentcontrol.parent.logic.ParentController

/*
 * ==================================================================================================
 *  MERGE POINT: the ONE file where the Genie link meets the parent app's one-tap change.
 * ==================================================================================================
 * The Genie link never decides HOW a change is applied. [apply] hands the action to [OneTapApply.run], the
 * same controller calls the watch / widget one-tap makes, which are the calls Home makes by hand: a mode is
 * `applyChange` with Home's draft, "lock everything" is `act LockAll(lockName)`, its end is `act End` of EVERY
 * active lock-everything (and a lock still waiting to be delivered is cancelled here, nothing sent).
 *
 * Rules kept here (SAFETY.md):
 *  - switchOn = true: the Genie's OWN switch (GenieBinding.switchOn) was already checked by GenieRouter
 *    before this file is reached. The watch's one-tap switch never blocks a Genie command.
 *  - PARTIAL with no apps chosen and LIMITED with no parents' numbers: OneTapApply answers NEEDS_APP and
 *    makes no controller call (OneTap.modeDraft, the same rule as QuickGate.draftFor).
 *  - Nothing new on the wire to the kid: OneTapApply sends only what Home already sends.
 *  - Notes carry no name: "no_lock" (END_LOCK with nothing to end) or "kid_app_old" (the child's kid app
 *    has no rules v2, so lock / end cannot be done at all; the outcome is FAILED).
 * ==================================================================================================
 */
class ParentGenieActions(
    private val controller: () -> ParentController,
    /** The name the child sees on the lock: the same "נעול עכשיו" Home uses (R.string.rn_name_lock). */
    private val lockName: () -> String,
    /** A WAITING change is kept by the controller; this (re)starts the app's retry loop, as the quick change does. */
    private val afterWaiting: () -> Unit = {},
) : GenieActions {

    constructor(context: Context) : this(
        controller = { context.parentApp.controller },
        lockName = { context.getString(R.string.rn_name_lock) },
        afterWaiting = { context.parentApp.kickRetry() },
    )

    private fun children(): List<Child> = controller().vault.value.children

    /** Slot n = the n-th child in the order the parent app lists them (Settings, chips). */
    override fun status(): List<SlotState> {
        val now = controller().now()
        return children().mapIndexed { i, c ->
            // OneTap.now: the same projection the one-tap answer carries (mode in force; a lock-everything in force).
            val n = OneTap.now(c, now)
            SlotState(slot = i + 1, mode = n?.mode?.name, lockOn = n?.locked == true, waiting = waiting(c))
        }
    }

    override suspend fun apply(action: GenieAction, childSlot: Int): Applied {
        val c = controller()
        val child = c.vault.value.children.getOrNull(childSlot - 1) ?: return Applied(Outcome.FAILED)
        val a = OneTap.Action.valueOf(action.name)
        // Nothing active and nothing waiting to end: the protocol's SENT + "no_lock" (OneTapApply would say FAILED).
        if (OneTap.decide(true, a, child, c.now()) == OneTap.Verdict.NOTHING_TO_END) return Applied(Outcome.SENT, "no_lock")
        val r = OneTapApply.run(c, switchOn = true, action = a, childId = child.id, lockName = lockName())
        val o = when (r.outcome) {
            OneTap.Outcome.SENT -> Outcome.SENT
            OneTap.Outcome.WAITING -> Outcome.WAITING
            OneTap.Outcome.NEEDS_APP -> Outcome.NEEDS_APP
            OneTap.Outcome.FAILED -> Outcome.FAILED
            OneTap.Outcome.OFF -> Outcome.FAILED // cannot happen with switchOn = true; the watch's switch is not ours
        }
        if (o == Outcome.WAITING) afterWaiting()
        return Applied(o, if (r.kidAppOld) "kid_app_old" else null)
    }

    private fun waiting(c: Child): Boolean = c.pending != null || c.v2.pending != null || c.v2.acts.isNotEmpty()
}
