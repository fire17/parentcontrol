package com.fire17.parentcontrol.kid.logic

/**
 * The "connect a parent's phone" card on the kid's home screen (kid 0.9.4).
 *
 * Shown ONLY while no parent is connected. Once a parent is connected (or the parent store is
 * unreadable: [com.fire17.parentcontrol.kid.Kid.isPaired] fails closed) nothing of it exists: the
 * home screen and the setup screen are exactly as in 0.9.3.
 */
object ConnectCard {
    /** The card on the home screen. */
    fun visible(paired: Boolean): Boolean = !paired

    /** Short screens (under 720dp tall) get the compact card: title + button, no body line. */
    fun compact(screenHeightDp: Int): Boolean = screenHeightDp < COMPACT_BELOW_DP

    const val COMPACT_BELOW_DP: Int = 720

    /** The "Camera shows no link? Tap Copy…" line under the setup screen's copy button. */
    fun copyHintVisible(paired: Boolean): Boolean = !paired

    /**
     * The card's one tap: a code that is already active is shown as it is (codes stay until used or
     * replaced, so a second tap must not invalidate a QR a parent may be scanning right now); only
     * when none is active is one minted, through [issue] (the kid's `issueCodeFromUi`, which still
     * applies [CodeIssuePolicy]).
     */
    fun codeToShow(active: String?, issue: () -> String?): String? = active ?: issue()
}
