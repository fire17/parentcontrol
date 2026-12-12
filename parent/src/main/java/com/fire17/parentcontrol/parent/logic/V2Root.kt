package com.fire17.parentcontrol.parent.logic

/**
 * Parent v2: which root the app shows (PARENT-V2-DESIGN §4.9, §6). Pure, so the app lock's place is pinned by tests.
 *
 * Order: unreadable saved data skips the first run, but still behind the lock (as in the old app: that screen offers
 * "start over", which must never be reachable without the lock); else the first run, ONLY while no child is
 * connected; then the lock screen whenever the app is locked; then the shell. From the moment a child exists the lock screen comes first on every
 * open, exactly as in the old arrangement: the first run is never shown then, whatever its stage says.
 */
enum class V2Root { UNREADABLE, FIRST_RUN, LOCK, SHELL }

object V2RootRule {
    /**
     * [firstRunDue] = [OnboardingStage.start] said Run or NameOnly. [firstRunShowing] = the first run is on screen
     * and has not reported done yet (its "connected" page follows the pairing, when a child already exists);
     * it holds only while the app is not locked, so leaving the app during it brings the lock screen back.
     */
    fun of(unreadable: Boolean, children: Int, firstRunDue: Boolean, firstRunShowing: Boolean, locked: Boolean): V2Root = when {
        unreadable -> if (locked) V2Root.LOCK else V2Root.UNREADABLE
        children == 0 && firstRunDue -> V2Root.FIRST_RUN
        firstRunShowing && !locked -> V2Root.FIRST_RUN
        locked -> V2Root.LOCK
        else -> V2Root.SHELL
    }
}
