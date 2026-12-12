package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Rules

/**
 * One-tap (watch and home-screen widget) in pure, tested rules. No Android types.
 *
 * SECURITY: unlike [QuickGate], a one-tap change is applied WITHOUT the phone unlock and WITHOUT the app
 * lock. That is why it exists only behind its own switch, OFF by default, which the parent turns on behind
 * the app lock after reading the warning. With the switch off, [decide] never answers [Verdict.APPLY].
 * One-tap only sends what the parent could already send by hand from Home: a mode (the same draft
 * [QuickGate.draftFor] builds) or the "lock everything" one-time change and its end.
 */
object OneTap {
    /**
     * What one button does. The names travel to/from the watch as plain ASCII (see [parse]); each is at most 16
     * bytes (WatchWire.parseTap). LOCK_MORNING = "lock everything until the morning": the SAME lock-everything one-time
     * change Home sends, with an end time (NowAction.LockAll untilAt = [Morning.next]); the child's phone ends it.
     */
    enum class Action { FULL, PARTIAL, LIMITED, LOCK_ALL, END_LOCK, LOCK_MORNING }

    /** What the watch / widget is told. */
    enum class Outcome { SENT, WAITING, FAILED, NEEDS_APP, OFF }

    enum class Verdict {
        APPLY,
        /** The one-tap switch is off: nothing is applied. */
        OFF,
        UNKNOWN_ACTION,
        UNKNOWN_CHILD,
        /** PARTIAL with no apps or LIMITED with no parents' numbers: open the app (it lets the parent choose the list). */
        NEEDS_APP,
        /** "Lock everything" / "end the lock" on a child's phone without rules v2: it cannot do it at all (not even from the app). */
        NOT_SUPPORTED,
        /** "End the lock" when no lock started from here is in force (or waiting). Nothing to send. */
        NOTHING_TO_END,
    }

    /** Default buttons: free, limited, lock everything, end the lock. */
    val DEFAULT_BUTTONS: List<Action> = listOf(Action.FULL, Action.LIMITED, Action.LOCK_ALL, Action.END_LOCK)

    const val MIN_BUTTONS = 1
    const val MAX_BUTTONS = 5

    /** The stored switch: only the exact word "on" turns it on. Nothing stored, unreadable or anything else = OFF. */
    fun switchFrom(raw: String?): Boolean = raw?.trim() == "on"

    /** The action named by [s]; null for anything else (never a default, never case-folded). */
    fun parse(s: String?): Action? = Action.entries.firstOrNull { it.name == s }

    fun modeOf(a: Action): Mode? = when (a) {
        Action.FULL -> Mode.FULL
        Action.PARTIAL -> Mode.PARTIAL
        Action.LIMITED -> Mode.LIMITED
        Action.LOCK_ALL, Action.END_LOCK, Action.LOCK_MORNING -> null
    }

    /**
     * The stored button list ("FULL,LIMITED,..."): unknown names and repeats are dropped, order kept, at
     * most [MAX_BUTTONS]. Nothing stored, or nothing usable left: [DEFAULT_BUTTONS].
     */
    fun decodeButtons(raw: String?): List<Action> {
        val list = raw?.split(',')?.mapNotNull { parse(it.trim()) }?.distinct()?.take(MAX_BUTTONS).orEmpty()
        return if (list.size < MIN_BUTTONS) DEFAULT_BUTTONS else list
    }

    fun encodeButtons(list: List<Action>): String = list.distinct().take(MAX_BUTTONS).joinToString(",") { it.name }

    /**
     * Turns [a] on or off in [current] (the settings page's check rows). Order stays the canonical order of
     * [Action] so the watch shows the same order as the phone. The last button cannot be removed.
     */
    fun toggle(current: List<Action>, a: Action): List<Action> {
        val set = current.toMutableSet()
        // The last button cannot be removed, and a sixth cannot be added (the widget has five slots): unchanged.
        if (a in set) { if (set.size > MIN_BUTTONS) set -= a } else if (set.size < MAX_BUTTONS) set += a
        return Action.entries.filter { it in set }.take(MAX_BUTTONS)
    }

    /**
     * Which child one-tap acts on: the stored id if that child still exists; else, with exactly one child,
     * that child; else none (several children and no choice made, or no child at all).
     */
    fun childFor(storedId: String?, childIds: List<String>): String? = when {
        storedId != null && storedId in childIds -> storedId
        childIds.size == 1 -> childIds[0]
        else -> null
    }

    /**
     * May [a] be applied to [child] now? Checked in this order; anything but APPLY means "apply nothing".
     * [switchOn] first: with the switch off the answer is always [Verdict.OFF].
     */
    fun decide(switchOn: Boolean, a: Action?, child: Child?, now: Long): Verdict = when {
        !switchOn -> Verdict.OFF
        a == null -> Verdict.UNKNOWN_ACTION
        child == null -> Verdict.UNKNOWN_CHILD
        else -> when (a) {
            Action.FULL, Action.PARTIAL, Action.LIMITED ->
                if (modeDraft(child, modeOf(a)!!) == null) Verdict.NEEDS_APP else Verdict.APPLY
            Action.LOCK_ALL, Action.LOCK_MORNING -> if (child.v2.isV2) Verdict.APPLY else Verdict.NOT_SUPPORTED
            Action.END_LOCK -> when {
                !child.v2.isV2 -> Verdict.NOT_SUPPORTED
                activeLocks(child, now).isEmpty() && queuedLocks(child).isEmpty() -> Verdict.NOTHING_TO_END
                else -> Verdict.APPLY
            }
        }
    }

    /**
     * The mode change to send, built EXACTLY as Home's mode segments build it: a rules-v2 child starts from
     * its waiting normal day (else the one in force) projected to a policy; an older child from its pending
     * change (else its policy). Then the same rule as [QuickGate.draftFor]: PARTIAL with no apps or LIMITED
     * with no parents' numbers is null (open the app: an empty list would leave the child with nothing).
     */
    fun modeDraft(child: Child, m: Mode): PolicyDraft? {
        val v2Edit = child.v2.editBase()
        val known = child.v2.known
        val base = if (child.v2.isV2 && v2Edit != null && known != null)
            PolicyDraft.of(com.fire17.parentcontrol.core.RulesMigration.project(v2Edit.applyTo(known.rules)))
        else child.editBase() ?: PolicyDraft(Mode.FULL, emptyList(), emptyList())
        return when {
            m == Mode.PARTIAL && base.allowlist.isEmpty() -> null
            m == Mode.LIMITED && base.contacts.isEmpty() -> null
            else -> base.withMode(m)
        }
    }

    /**
     * Every "lock everything" that "end the lock" ends, newest first: each one-time change ACTIVE at [now]
     * (started, not ended; a change scheduled for later is not active) whose change is exactly "every other
     * app locked" (what [NowAction.LockAll] sends), whoever started it (this phone, the other parent, the app
     * or the watch) and whatever its name. Never a scheduled one, never a routine (routines are not one-time
     * changes), never "calls only" or "open an app" (their change is not exactly lock-everything).
     */
    fun activeLocks(child: Child, now: Long): List<String> {
        val rules = child.v2.known?.rules?.takeIf { child.v2.isV2 } ?: return emptyList()
        return NowOps.live(rules, now).filter { o -> o.isActiveAt(now) && isLockAll(o) }.map { it.id }
    }

    /** The newest of [activeLocks], or null. Kept for callers that only need "is one in force"; END_LOCK ends them ALL. */
    @Suppress("UNUSED_PARAMETER")
    fun lockToEnd(child: Child, now: Long, lockName: String? = null): String? = activeLocks(child, now).firstOrNull()

    /** Several calls for one tap (END_LOCK with several locks): the worst outcome wins (FAILED > WAITING > SENT). */
    fun worst(list: List<Outcome>): Outcome = when {
        list.isEmpty() -> Outcome.FAILED
        Outcome.FAILED in list -> Outcome.FAILED
        Outcome.WAITING in list -> Outcome.WAITING
        else -> Outcome.SENT
    }

    private fun isLockAll(o: com.fire17.parentcontrol.core.Once): Boolean =
        o.change.others == com.fire17.parentcontrol.core.Access.LOCKED && o.change.calls == null && o.change.apps.isEmpty()

    /**
     * "Lock everything" changes that have NOT reached the child's phone yet (waiting to be retried). "End the
     * lock" cancels them the way the "לבטל" on the waiting row does (ParentController.cancelAct, nothing sent):
     * otherwise a lock tapped while the child's phone was away would still arrive after the parent ended it.
     */
    fun queuedLocks(child: Child): List<String> = child.v2.acts.filter { a ->
        !a.blocked && (a.op as? com.fire17.parentcontrol.core.ActOp.AddOnce)?.once?.let { isLockAll(it) } == true
    }.map { it.opId }

    /** OK = the child's phone confirmed. Still waiting (not blocked) = it will be retried. Else failed. */
    fun outcome(r: NetResult, stillWaiting: Boolean): Outcome = when {
        r == NetResult.OK -> Outcome.SENT
        stillWaiting -> Outcome.WAITING
        else -> Outcome.FAILED
    }

    /** The outcome for a verdict that is not APPLY (nothing was sent). */
    fun refused(v: Verdict): Outcome = when (v) {
        Verdict.OFF -> Outcome.OFF
        Verdict.NEEDS_APP, Verdict.UNKNOWN_CHILD -> Outcome.NEEDS_APP
        Verdict.UNKNOWN_ACTION, Verdict.NOT_SUPPORTED, Verdict.NOTHING_TO_END, Verdict.APPLY -> Outcome.FAILED
    }

    /**
     * The mode in force for the watch's top line: v2 = the preset the normal day matches (null = a custom
     * day), v1 = the policy's mode. A "lock everything" in force is reported as [locked] = true.
     */
    data class Now(val mode: Mode?, val locked: Boolean)

    fun now(child: Child?, now: Long): Now? {
        child ?: return null
        val rules: Rules? = child.v2.known?.rules?.takeIf { child.v2.isV2 }
        return if (rules != null) Now(RulesPresets.matching(PassiveRules.of(rules)), activeLocks(child, now).isNotEmpty())
        else child.known?.policy?.mode?.let { Now(it, false) }
    }
}

/**
 * "Until the morning" (LOCK_MORNING): the next occurrence of the morning hour, in the phone's time zone. Pure, tested.
 * At 01:00 → today 06:00; at 07:00 → tomorrow 06:00; pressed at exactly 06:00 → tomorrow 06:00 (strictly after now,
 * so the lock never ends the instant it starts). DST: a morning hour inside a spring gap is the first instant after
 * the gap; in an autumn overlap, the earlier one (core ZoneTime's rule).
 */
object Morning {
    const val DEFAULT_MINUTE = 6 * 60
    /** The settings page's choices: 05:00 … 09:00 every 30 minutes. */
    val CHOICES: List<Int> = (10..18).map { it * 30 }

    fun next(now: Long, minuteOfDay: Int, zone: java.time.ZoneId): Long =
        com.fire17.parentcontrol.core.ZoneTime.nextAfter(now, minuteOfDay.coerceIn(0, 24 * 60 - 1), zone)

    /** The stored hour ("360" = 06:00): only a value from [CHOICES]; anything else is [DEFAULT_MINUTE]. */
    fun minuteFrom(raw: String?): Int = raw?.trim()?.toIntOrNull()?.takeIf { it in CHOICES } ?: DEFAULT_MINUTE

    fun label(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)
}

/**
 * The exact bytes between phone and watch (Wearable Data Layer). Pure so it is tested here; the watch
 * module carries a copy of the same constants and format (it cannot depend on :parent).
 *
 * watch -> phone, MessageClient, path [PATH_TAP]: the action name, ASCII, e.g. `LOCK_ALL`. Nothing else.
 * phone -> watch, the reply to that message: `<OUTCOME>|<NOW>` e.g. `SENT|LIMITED`, or `FAILED|FULL|KID_OLD`
 *   when the child's phone needs a newer kid app for "lock everything" / "end the lock".
 * phone -> watch, DataClient item at [PATH_STATE]: one string [KEY_STATE] = `<on>|<buttons>|<NOW>`,
 *   e.g. `1|FULL,LIMITED,LOCK_ALL,END_LOCK|FULL`.
 * <NOW> = FULL / PARTIAL / LIMITED / LOCKED (a lock-everything in force) / CUSTOM (a day that matches no
 * mode) / - (unknown: no child chosen, never read, or one-tap off).
 * No child name, id, number, app, usage or request is ever in any of these.
 */
object WatchWire {
    const val PATH_TAP = "/pc/onetap"
    const val PATH_STATE = "/pc/onetap/state"
    const val KEY_STATE = "s"

    fun nowWord(n: OneTap.Now?): String = when {
        n == null -> "-"
        n.locked -> "LOCKED"
        else -> n.mode?.name ?: "CUSTOM"
    }

    /**
     * "<OUTCOME>|<NOW>", plus "|KID_OLD" only when the child's phone needs a newer kid app for this action
     * (the outcome is then FAILED). No new outcome value: b-genie and the watch read the same five.
     */
    fun reply(o: OneTap.Outcome, now: OneTap.Now?, kidAppOld: Boolean = false): ByteArray =
        ("${o.name}|${nowWord(now)}" + if (kidAppOld) "|KID_OLD" else "").encodeToByteArray()

    /** With one-tap off the watch is told only "off": no buttons, no mode. */
    fun state(on: Boolean, buttons: List<OneTap.Action>, now: OneTap.Now?): String =
        if (!on) "0||-" else "1|${OneTap.encodeButtons(buttons)}|${nowWord(now)}"

    /** The action in a tap message; null for anything that is not exactly one action name. */
    fun parseTap(payload: ByteArray?): OneTap.Action? {
        if (payload == null || payload.isEmpty() || payload.size > 16) return null
        return OneTap.parse(payload.decodeToString())
    }
}
