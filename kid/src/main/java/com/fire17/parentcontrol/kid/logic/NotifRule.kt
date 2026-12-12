package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy

/**
 * Should the notification guard hide (cancel) a notification? Pure, and it sees ONLY the posting
 * package name and whether the notification can be cleared: never its content (owner-approved
 * privacy rule, see notes/NOTIFICATIONS.md).
 *
 * The allow rule is [GuardDecider.isAllowed], the same one the block screen and the home grid use:
 * no second rule here. On top of it, hard exclusions that are never hidden:
 * - FULL (which includes a released phone: [Released.enforced] makes it FULL) hides nothing;
 * - ongoing / non-clearable notifications (calls, media, navigation, foreground services);
 * - our own package;
 * - anything in the always-allowed set (system UI, telecom, phone, emergency, default dialer).
 */
object NotifRule {
    private val decider = GuardDecider()

    fun shouldHide(
        policy: Policy,
        alwaysAllowed: Set<String>,
        protectedPackages: Set<String>,
        ownPackage: String,
        pkg: String?,
        clearable: Boolean,
    ): Boolean {
        return shouldHide(policy.mode == Mode.FULL, alwaysAllowed, ownPackage, pkg, clearable) {
            decider.isAllowed(policy, alwaysAllowed, protectedPackages, it)
        }
    }

    /** The same over any allow rule: [openAll] = nothing is blocked now; [allowed] = the kid's [KidDecision]. */
    fun shouldHide(
        openAll: Boolean,
        alwaysAllowed: Set<String>,
        ownPackage: String,
        pkg: String?,
        clearable: Boolean,
        allowed: (String) -> Boolean,
    ): Boolean {
        if (openAll) return false
        if (!clearable) return false
        val p = pkg?.takeIf { it.isNotBlank() } ?: return false
        if (p == ownPackage || p in alwaysAllowed) return false
        return !allowed(p)
    }
}
