package com.fire17.parentcontrol.parent.logic

/**
 * App lock rules (brief: device credential / biometric before any change and on app open).
 * - Locked on start and whenever the app goes to the background.
 * - A change needs a fresh unlock unless the last one is younger than [graceMs] (so opening the app
 *   and pressing a button right away asks once, not twice).
 * Pure; the Android side runs the system prompt and reports the result here.
 */
class LockPolicy(private val graceMs: Long = 30_000) {
    private var lastAuthAt: Long? = null

    val isLocked: Boolean get() = lastAuthAt == null

    fun onAuthenticated(now: Long) { lastAuthAt = now }

    fun onBackground() { lastAuthAt = null }

    fun needsAuthForChange(now: Long): Boolean {
        val t = lastAuthAt ?: return true
        return now < t || now - t > graceMs
    }
}
