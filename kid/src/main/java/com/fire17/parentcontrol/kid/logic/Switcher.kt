package com.fire17.parentcontrol.kid.logic

/**
 * The phone's own "switch between apps" screen (recents). Owner, 2026-12-02 18:47: since the guard
 * began looking five times a second (0.4.1) it also caught this screen and showed the block card
 * while switching apps; "it wasn't like that before… it is extra restrictive… it needs to be a
 * separate toggle".
 *
 * So blocking the app switcher is its own switch, OFF by default (as it was before 0.4.1). With it
 * off, the switcher screen is let through; every app the child then picks is still checked as usual.
 *
 * The switcher is drawn by the phone's own home-screen app (also when ours is the home screen), in
 * an activity whose class name contains "Recents" (AOSP / Pixel / Samsung: quickstep RecentsActivity).
 * NOT verified on a device: a maker that names it differently is simply not let through.
 */
object AppSwitcher {
    /** Stored as "1" = block it. Anything else, or an unreadable value, means not blocked (the default). */
    const val BLOCK = "1"
    fun decodeBlock(raw: String?): Boolean = raw == BLOCK

    fun isSwitcher(pkg: String?, cls: String?, homeScreens: Set<String>): Boolean =
        pkg != null && cls != null && pkg in homeScreens &&
            cls.substringAfterLast('.').contains("Recents", ignoreCase = true)

    /** True = the guard leaves this screen alone. */
    fun allows(blockSwitcher: Boolean, pkg: String?, cls: String?, homeScreens: Set<String>): Boolean =
        !blockSwitcher && isSwitcher(pkg, cls, homeScreens)
}
