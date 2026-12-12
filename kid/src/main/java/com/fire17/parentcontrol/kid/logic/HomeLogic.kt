package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.DirectAddrs
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.Limits
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.Privacy
import com.fire17.parentcontrol.core.RelayUrls

/** The home grid: installed launchables the effective policy allows, own package excluded. */
object HomeGrid {
    fun <T> visible(
        decider: GuardDecider,
        policy: Policy,
        alwaysAllowed: Set<String>,
        protectedPackages: Set<String>,
        ownPackage: String,
        installed: List<T>,
        pkgOf: (T) -> String,
    ): List<T> = installed.filter {
        val p = pkgOf(it)
        p != ownPackage && decider.isAllowed(policy, alwaysAllowed, protectedPackages, p)
    }

    /** The grid under the kid's rule in force ([KidDecision]): apps allowed now and shown. */
    fun <T> visible(view: KidDecision.View, ownPackage: String, installed: List<T>, pkgOf: (T) -> String): List<T> =
        installed.filter {
            val p = pkgOf(it)
            p != ownPackage && view.app(p).visible
        }
}

/** Who set the mode, as a human name. Never returns a node id (DESIGN iroh facts: ids are secrets). */
object SetBy {
    sealed interface Who {
        object Unpaired : Who
        object UnknownParent : Who
        data class Parent(val name: String) : Who
    }

    fun of(policy: Policy, parents: List<PinnedParent>): Who {
        if (policy.setBy.isEmpty()) return Who.Unpaired
        return parents.firstOrNull { it.nodeId == policy.setBy }?.let { Who.Parent(it.name) } ?: Who.UnknownParent
    }
}

/** The `tier` in the `state` reply (DESIGN D6). T2 (device owner) does not exist yet in this build. */
object Tiers {
    /**
     * T1 = the guard can see the foreground app (usage access) AND act on it. Acting means starting
     * the kid's Home activity from the service, which Android allows from the background only
     * while the overlay permission ("display over other apps") is granted (lead review, point 3).
     * So `overlay = false` → tier 0, whatever else is granted.
     */
    fun of(health: Health, deviceOwner: Boolean = false): Int = when {
        deviceOwner -> 2
        health.usageAccess && health.overlay -> 1
        else -> 0
    }
}

/** iroh's own address → a [KidAddr] core accepts (invalid parts dropped, never thrown). */
object Addrs {
    fun safe(relayUrl: String?, direct: List<String>): KidAddr? {
        val relay = relayUrl?.takeIf { RelayUrls.isValid(it) }
        val d = direct.filter { DirectAddrs.isValid(it) }.distinct().take(Limits.MAX_DIRECT_ADDRS)
        val a = try { KidAddr(relay, d) } catch (e: Exception) { return null }
        return a.takeUnless { it.isEmpty }
    }

    /** The pairing QR carries the relay only (no LAN addresses on a screen anyone can photograph). */
    fun forPairing(addr: KidAddr?): KidAddr = addr?.relayUrl?.let { KidAddr(it) } ?: KidAddr.NONE
}

/**
 * The "מה ההורה רואה" screen, GENERATED from core's [Privacy.REPLY_FIELD_PATHS]: every path
 * appears exactly once, grouped by its top-level field. A unit test pins that the union is
 * exactly the contract, so the screen can never drift from what is actually sent.
 */
object PrivacyView {
    data class Group(val top: String, val paths: List<String>)

    fun groups(paths: Set<String> = Privacy.REPLY_FIELD_PATHS): List<Group> =
        paths.groupBy { it.substringBefore('.').substringBefore('[') }
            .map { (top, ps) -> Group(top, ps.sorted()) }
            .sortedBy { ORDER.indexOf(it.top).let { i -> if (i < 0) Int.MAX_VALUE else i } }

    /** String-resource name of a path's label: `policy.contacts[].name` → `pv_policy_contacts_name`. */
    fun resName(path: String): String = "pv_" + path.lowercase().replace("[]", "").replace('.', '_')

    private val ORDER = listOf("ok", "error", "deviceName", "policy", "tier", "health", "appVersion", "addr", "apps", "png", "code",
        // rules protocol (v2): the parents' rules echoed back, and requests the child chose to send
        "v", "timeOk", "applied", "st", "rules", "requests",
        // the phone's own switches the parent can see and change from the parent app
        "opts", "prefs")
}

/**
 * CORRUPT_NO_GOOD (lead review, point 6). core is frozen and its replies have no field for it, so
 * nothing new goes on the wire. How the parent sees it: the stored policy could not be read, so
 * `state` reports [com.fire17.parentcontrol.core.Policy.UNPAIRED] (rev 0, FULL, setBy "") even
 * though the parent remembers a higher rev. The parent app can detect "kid rev < my last applied
 * rev" and re-send. On the kid, the notification and the home chip show it.
 */
object PolicyHealth {
    fun isCorrupt(source: com.fire17.parentcontrol.core.LoadSource): Boolean =
        source == com.fire17.parentcontrol.core.LoadSource.CORRUPT_NO_GOOD
}
