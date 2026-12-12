package com.fire17.parentcontrol.parent.logic

/**
 * Parent v2, the first run (PARENT-V2-DESIGN §4.7): which step to show when the app opens, or that the
 * first run is over. Pure; the Android side reads and writes one small file (`onboarding.flag`, outside
 * the vault) holding the step to resume at: `signin`, `name`, `perms`, `pair` or `done`.
 *
 * The file is written when a step is left (it then holds the step arrived at), so a process killed
 * mid-way resumes at the same step. `done` is written on leaving the connect step, by "later" or by a
 * successful connection.
 */
object OnboardingStage {

    /** The steps that can be shown at open. The "connected" page is never resumed: `done` is written before it. */
    enum class Step(val word: String?) {
        /** The welcome animation. Never stored: an empty file means "start here". */
        WELCOME(null),
        SIGNIN("signin"),
        NAME("name"),
        PERMS("perms"),
        PAIR("pair"),
    }

    const val DONE = "done"

    sealed interface Start {
        /** Show nothing. [markDone]: an installation from before the first run existed; write `done` now so it is never asked again. */
        data class Over(val markDone: Boolean) : Start

        /** The first run, from [step] on. */
        data class Run(val step: Step) : Start

        /** `done` but no name (the parent started over on the unreadable-data screen): the name step alone, then Home. */
        object NameOnly : Start {
            override fun toString() = "NameOnly"
        }
    }

    /**
     * [stored] = the file's text, or null when there is no file. [hasName] = the vault has a parent name.
     * [hasChildren] = at least one child phone is connected.
     *
     * The design's one-line rule ("shows only when the file is not done AND there is no name AND no
     * children") would never resume a run killed after the name step, because the name is saved at step 3.
     * So: the name decides only when there is NO file (an existing installation); a file that names a step
     * resumes it; a connected child ends the first run whatever the file says.
     */
    fun start(stored: String?, hasName: Boolean, hasChildren: Boolean): Start {
        val word = stored?.trim()?.lowercase()
        // A child is connected: the first run is over whatever the file says (it was killed between pairing and
        // writing `done`, or it predates the first run). Nothing of it is ever shown before the lock screen then.
        if (hasChildren) return Start.Over(markDone = word != DONE)
        if (word == DONE) return if (hasName) Start.Over(markDone = false) else Start.NameOnly
        val step = Step.entries.firstOrNull { it.word != null && it.word == word }
            // No file, or one this version cannot read: a name means an installation from before the first run.
            ?: return if (hasName) Start.Over(markDone = true) else Start.Run(Step.WELCOME)
        // Every step after the name needs one (pairing refuses without it): ask for it first, then go on as usual.
        if (!hasName && step.ordinal > Step.NAME.ordinal) return Start.Run(Step.NAME)
        return Start.Run(step)
    }

    /** What to write when the parent arrives at [step]; null = write nothing (the welcome is never stored). */
    fun wordFor(step: Step): String? = step.word

    /** The step after [step] in the first run, or null after the connect step. */
    fun next(step: Step): Step? = Step.entries.getOrNull(step.ordinal + 1)

    /** The step before [step] (system back), or null on the welcome, where back leaves the app. */
    fun previous(step: Step): Step? = Step.entries.getOrNull(step.ordinal - 1)
}
