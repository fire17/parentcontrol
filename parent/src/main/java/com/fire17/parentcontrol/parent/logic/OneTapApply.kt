package com.fire17.parentcontrol.parent.logic

/**
 * The controller part of one-tap, without Android: [OneTap.decide] then the SAME controller calls the app
 * makes by hand. Mode = [ParentController.applyChange] with [OneTap.modeDraft] (Home's segments); lock
 * everything = [ParentController.act] with [NowAction.LockAll] (Home's "לנעול הכול" → "עד שאסיים"); end =
 * [ParentController.act] with [NowAction.End] of that lock (the "לסיים" on its active row); until the morning = the
 * same [NowAction.LockAll] with untilAt = [Morning.next] (the child's phone ends it then). Nothing else is
 * sent. android/OneTapRunner.kt adds the switch file, the stored child and the retry kick around this.
 */
object OneTapApply {
    /**
     * [kidAppOld] = the child's phone cannot do this at all (lock / end on a kid app without rules v2): the
     * outcome stays FAILED (nothing was sent), and the words say a newer kid app is needed, not "open the app".
     */
    data class Result(val outcome: OneTap.Outcome, val now: OneTap.Now?, val kidAppOld: Boolean = false)

    /**
     * [lockName] is the name the child sees on the lock (the same "נעול עכשיו" Home uses). [switchOn] false:
     * nothing is applied and the answer is OFF with no mode (the watch is told nothing more).
     */
    suspend fun run(
        controller: ParentController,
        switchOn: Boolean,
        action: OneTap.Action?,
        childId: String?,
        lockName: String,
        /** LOCK_MORNING: the morning hour (minute of day) and the phone's zone. */
        morningMinute: Int = Morning.DEFAULT_MINUTE,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): Result {
        if (!switchOn) return Result(OneTap.Outcome.OFF, null)
        val child = childId?.let { controller.vault.value.child(it) }
        val now = controller.now()
        val verdict = OneTap.decide(switchOn, action, child, now)
        if (verdict != OneTap.Verdict.APPLY || child == null || action == null) {
            return Result(OneTap.refused(verdict), OneTap.now(child, now), kidAppOld = verdict == OneTap.Verdict.NOT_SUPPORTED)
        }
        val id = child.id
        val outcome = when (action) {
            OneTap.Action.FULL, OneTap.Action.PARTIAL, OneTap.Action.LIMITED -> {
                val draft = OneTap.modeDraft(child, OneTap.modeOf(action)!!)
                    ?: return Result(OneTap.Outcome.NEEDS_APP, OneTap.now(child, now))
                val r = safe { controller.applyChange(id, draft) }
                val after = controller.vault.value.child(id)
                // A mode change waits as the v1 pending change or the v2 pending day; kept = it will be retried.
                OneTap.outcome(r, after != null && (after.pending?.blocked == false || after.v2.pending?.blocked == false))
            }
            OneTap.Action.LOCK_ALL -> actOutcome(controller, id) { controller.act(id, NowAction.LockAll(lockName)) }
            // The same lock-everything, with an end time: Home's "לנעול הכול" with untilAt (as "calls only until 07:00").
            OneTap.Action.LOCK_MORNING -> actOutcome(controller, id) {
                controller.act(id, NowAction.LockAll(lockName, untilAt = Morning.next(now, morningMinute, zone)))
            }
            OneTap.Action.END_LOCK -> {
                // A lock still on its way is cancelled here (nothing sent), like "לבטל" on the waiting row.
                val queued = OneTap.queuedLocks(child)
                for (op in queued) controller.cancelAct(id, op)
                // EVERY active lock-everything is ended (two parents, the app and the watch may each have started
                // one): one `act end_once` per lock, the same call as "לסיים" on its row. The worst outcome wins.
                val ends = OneTap.activeLocks(child, now).map { onceId ->
                    actOutcome(controller, id) { controller.act(id, NowAction.End(onceId)) }
                }
                if (ends.isEmpty() && queued.isEmpty()) return Result(OneTap.Outcome.FAILED, OneTap.now(child, now))
                if (ends.isEmpty()) OneTap.Outcome.SENT else OneTap.worst(ends)
            }
        }
        return Result(outcome, OneTap.now(controller.vault.value.child(id), controller.now()))
    }

    /** One `act`: SENT if the child's phone confirmed; WAITING if this act is kept for a retry; else FAILED. */
    private suspend fun actOutcome(controller: ParentController, id: String, call: suspend () -> NetResult): OneTap.Outcome {
        val before = controller.vault.value.child(id)?.v2?.acts.orEmpty().map { it.opId }.toSet()
        val r = safe(call)
        val kept = controller.vault.value.child(id)?.v2?.acts.orEmpty().any { it.opId !in before && !it.blocked }
        return OneTap.outcome(r, kept)
    }

    private suspend fun safe(call: suspend () -> NetResult): NetResult = try { call() } catch (e: Exception) { NetResult.BROKEN }
}
