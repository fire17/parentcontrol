package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Mode

/**
 * The quick switch (notification buttons, Quick Settings tile) in pure, tested rules.
 *
 * SECURITY RULE: a control reachable from a locked phone can be pressed by anyone holding it,
 * including the child. A quick change is applied ONLY from the visible QuickChangeActivity, and only
 * when [decide] says [Verdict.APPLY]: the phone is unlocked AND a fresh app-lock prompt passed in
 * that activity. The activity calls [decide] right before ParentController.applyChange.
 */
object QuickGate {
    enum class Verdict { APPLY, PHONE_LOCKED, NO_FRESH_PROMPT, UNKNOWN_CHILD, INVALID_MODE }

    /** What the parent is told after a quick change. */
    enum class Outcome { SENT, WAITING, FAILED }

    /** A prompt older than this is not "fresh": the activity asks again before applying. */
    const val FRESH_MS: Long = 120_000

    /** May this change be applied now? Checked in this order; anything but APPLY means "do not apply". */
    fun decide(keyguardLocked: Boolean, freshPromptPassed: Boolean, childKnown: Boolean, modeValid: Boolean): Verdict = when {
        !modeValid -> Verdict.INVALID_MODE
        !childKnown -> Verdict.UNKNOWN_CHILD
        keyguardLocked -> Verdict.PHONE_LOCKED
        !freshPromptPassed -> Verdict.NO_FRESH_PROMPT
        else -> Verdict.APPLY
    }

    /** True if the app-lock prompt passed at [promptOkAt] (in this activity) and is younger than [FRESH_MS]. */
    fun isFresh(promptOkAt: Long?, now: Long): Boolean =
        promptOkAt != null && now >= promptOkAt && now - promptOkAt <= FRESH_MS

    /** The mode named in an intent extra; null for anything else (never a default). */
    fun parseMode(s: String?): Mode? = Mode.entries.firstOrNull { it.name == s }

    /**
     * The change to send: the child's pending change (else the rules it has now) with only the mode
     * changed, exactly like the child screen. Null when the mode needs a list first (PARTIAL with no
     * apps, LIMITED with no parents' numbers): an empty list would leave the child with nothing, so
     * the parent must open the app.
     */
    fun draftFor(child: Child, m: Mode): PolicyDraft? {
        val base = child.editBase() ?: PolicyDraft(Mode.FULL, emptyList(), emptyList())
        return when {
            m == Mode.PARTIAL && base.allowlist.isEmpty() -> null
            m == Mode.LIMITED && base.contacts.isEmpty() -> null
            else -> base.withMode(m)
        }
    }

    /** OK = the child's phone confirmed it. Still pending (not blocked) = it will be retried. Else failed. */
    fun outcome(r: NetResult, stillPending: Boolean): Outcome = when {
        r == NetResult.OK -> Outcome.SENT
        stillPending -> Outcome.WAITING
        else -> Outcome.FAILED
    }

    /** Notification action order: tightest first. */
    val ACTION_ORDER: List<Mode> = listOf(Mode.LIMITED, Mode.PARTIAL, Mode.FULL)
}
