package com.fire17.parentcontrol.parent.logic

/*
 * Band B (PARENT-V2-DESIGN §4.8, `A-home-guide`): the five-step setup card on Home, as pure logic.
 *
 * G3 and G5 are read from what the child's phone reported (the health lines, the rules' parents' numbers), so a
 * second parent who joins a phone that is already set up sees them ticked at once. G4, G6 and G7 have no state
 * on the child's phone: they live in one small file per child on THIS phone ([GuideFlags], [GuideStore]).
 *
 * Nothing here talks to the child's phone. [GuideBook] only reads and writes this phone's flag file, and the
 * card's taps only open places (§4.8 "Nothing is ever sent to the child's phone by the card itself").
 */

/** The five steps, in the order a careful parent would take them (G3…G7). The order is a suggestion. */
enum class GuideStep { READY, TRY, NUMBERS, DAY, PIN }

/**
 * What this phone remembers about one child's card: G4 [tried], G6 [day], G7 [pin], whether the card is [hidden],
 * and [finished] = the "setup complete" line was shown once (the card is then gone for good).
 */
data class GuideFlags(
    val tried: Boolean = false,
    val day: Boolean = false,
    val pin: Boolean = false,
    val hidden: Boolean = false,
    val finished: Boolean = false,
) {
    /** One line of words, e.g. "tried pin hidden". Unknown words are ignored when read back. */
    fun encode(): String = listOfNotNull(
        "tried".takeIf { tried }, "day".takeIf { day }, "pin".takeIf { pin },
        "hidden".takeIf { hidden }, "finished".takeIf { finished },
    ).joinToString(" ")

    companion object {
        val NONE = GuideFlags()

        /** No file, an empty file, or words it does not know: those steps are simply not done. */
        fun decode(text: String?): GuideFlags {
            val w = text?.trim()?.split(Regex("\\s+"))?.toSet() ?: return NONE
            return GuideFlags("tried" in w, "day" in w, "pin" in w, "hidden" in w, "finished" in w)
        }

        /** `guide-<child id>.flag`; only ASCII letters, digits, '-' and '_' of the id are kept (it names a file). */
        fun fileName(childId: String): String =
            "guide-" + childId.filter { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '-' || it == '_' } + ".flag"
    }
}

/** Where the flag files live (Android: AtomicFile in filesDir, `android/GuideFlag.kt`; tests: memory). */
interface GuideStore {
    fun read(childId: String): String?

    /** False if it could not be saved (the card then shows the change for this visit only). */
    fun write(childId: String, text: String): Boolean
    fun delete(childId: String)
}

/** The card's only side effects: this phone's flag file. It holds no controller and sends nothing. */
class GuideBook(private val store: GuideStore) {
    fun flags(childId: String): GuideFlags = GuideFlags.decode(store.read(childId))

    /** Applies [f], saves it, and returns the new flags (also when saving failed: this visit still shows them). */
    fun update(childId: String, f: (GuideFlags) -> GuideFlags): GuideFlags {
        val old = flags(childId)
        val n = f(old)
        if (n != old) store.write(childId, n.encode())
        return n
    }

    fun hide(childId: String) = update(childId) { it.copy(hidden = true) }
    fun show(childId: String) = update(childId) { it.copy(hidden = false) }

    /** G4: a temporary change (or, on an older kid app, a mode change) was confirmed by the child's phone. */
    fun markTried(childId: String) = update(childId) { it.copy(tried = true) }

    /** G6: the parent chose in the "normal day" sheet, including "leave it as it is". */
    fun markDay(childId: String) = update(childId) { it.copy(day = true) }

    /** G7: an override code was saved from this phone (`setPin` answered OK). */
    fun markPin(childId: String) = update(childId) { it.copy(pin = true) }

    /** "Setup complete" was shown once: the card is gone from now on. */
    fun markFinished(childId: String) = update(childId) { it.copy(finished = true) }

    /** The child was removed from this phone: its file goes too. */
    fun forget(childId: String) = store.delete(childId)
}

/**
 * One child's card: which steps are [done], whether a permission is missing on the child's phone ([healthMissing],
 * the `S-health-fix` form of G3), and the [hidden] / [finished] flags.
 */
data class GuideState(val done: Set<GuideStep>, val healthMissing: Boolean, val hidden: Boolean, val finished: Boolean) {
    /** "n of 5". */
    val count: Int get() = done.size
    val complete: Boolean get() = done.size == GuideStep.entries.size

    /** The first step not done (the order is a suggestion: any step can be tapped); null when complete. */
    val next: GuideStep? get() = GuideStep.entries.firstOrNull { it !in done }

    /** The card with its steps on Home. (When complete and not yet [finished], Home shows the "complete" line once.) */
    val showCard: Boolean get() = !hidden && !finished && !complete

    /** Hidden: one row at the top of the child's settings page that puts the card back. Gone once complete. */
    val showRow: Boolean get() = hidden && !finished && !complete

    fun isDone(step: GuideStep): Boolean = step in done

    companion object {
        /** [ready] = G3, [numbers] = G5 (both read from the child's phone); G4, G6, G7 from [flags]. */
        fun of(ready: Boolean, numbers: Boolean, flags: GuideFlags, healthMissing: Boolean = false): GuideState {
            val done = buildSet {
                if (ready) add(GuideStep.READY)
                if (flags.tried) add(GuideStep.TRY)
                if (numbers) add(GuideStep.NUMBERS)
                if (flags.day) add(GuideStep.DAY)
                if (flags.pin) add(GuideStep.PIN)
            }
            return GuideState(done, healthMissing, flags.hidden, flags.finished)
        }

        /**
         * From what the parent app already has. G3: the child's phone reported its health and no line is a problem
         * (`HealthMapper.lines` minus INFO, as Home's missing-permission line). G5: the rules hold a parents' number.
         * Never read yet = G3 not done and not "missing" either.
         */
        fun of(child: Child, flags: GuideFlags): GuideState {
            val k = child.known
            val missing = k != null &&
                HealthMapper.lines(k.health, k.policy.mode, k.tier, HomeChoice.lockOnly(child)).any { it.impact != Impact.INFO }
            val numbers = !(child.v2.editBase()?.contacts ?: child.editBase()?.contacts).isNullOrEmpty()
            return of(ready = k != null && !missing, numbers = numbers, flags = flags, healthMissing = missing)
        }
    }
}

/** Where a step's tap leads. Every one of them only OPENS a place; nothing is sent. */
enum class GuideTarget {
    /** G3 when ticked: nothing to open. */
    NONE,
    HEALTH,

    /** G4 on a rules-v2 phone: Home's existing "lock everything" row, opened and scrolled to. */
    LOCK_ROW,

    /** G4 on an older kid app (or before the phone's rules were read): Home's mode segments, scrolled to. */
    MODES,
    NUMBERS,
    DAY_SHEET,
    PIN,
}

object GuideNav {
    /** [hasLockRow] = Home shows the "right now" rows for this child (a rules-v2 phone whose rules were read). */
    fun target(step: GuideStep, state: GuideState, hasLockRow: Boolean): GuideTarget = when (step) {
        GuideStep.READY -> if (state.isDone(GuideStep.READY)) GuideTarget.NONE else GuideTarget.HEALTH
        GuideStep.TRY -> if (hasLockRow) GuideTarget.LOCK_ROW else GuideTarget.MODES
        GuideStep.NUMBERS -> GuideTarget.NUMBERS
        GuideStep.DAY -> GuideTarget.DAY_SHEET
        GuideStep.PIN -> GuideTarget.PIN
    }
}
