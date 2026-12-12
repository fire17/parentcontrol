package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PhoneNumbers
import com.fire17.parentcontrol.core.Policy

/*
 * The parent app's own data model. Everything here is what the kid is allowed to send (core's
 * Privacy.REPLY_FIELD_PATHS) plus what the parent typed. No usage, no location, no timestamps of
 * when the kid phone was reachable (DESIGN privacy rule: no "what is the child doing" signal).
 *
 * SECRET: a child's nodeId (and its addr) is a privacy-relevant secret (DESIGN iroh facts). Every
 * type that holds it overrides toString() so it can never reach a log, crash report or debug string.
 */

/** What the parent wants the kid's policy to be. rev/setBy/ts are stamped later (rev) or by the kid. */
data class PolicyDraft(val mode: Mode, val allowlist: List<String>, val contacts: List<Contact>) {

    /** The wire policy for `set_policy`; setBy/ts are ignored by the kid (it stamps them). */
    fun toPolicy(rev: Long): Policy = Policy(rev, mode, allowlist, contacts, "", 0)

    /** Same rules in force: same mode, same allowlist (as a set), same contacts (name + normalized number). */
    fun sameAs(p: Policy): Boolean =
        mode == p.mode && allowlist.toSet() == p.allowlist.toSet() && contactKeys(contacts) == contactKeys(p.contacts)

    fun withMode(m: Mode): PolicyDraft = copy(mode = m)
    fun withAllowlist(a: List<String>): PolicyDraft = copy(allowlist = a)
    fun withContacts(c: List<Contact>): PolicyDraft = copy(contacts = c)

    companion object {
        fun of(p: Policy): PolicyDraft = PolicyDraft(p.mode, p.allowlist, p.contacts)

        private fun contactKeys(cs: List<Contact>): Set<Pair<String, String>> =
            cs.map { it.name.trim() to (PhoneNumbers.normalize(it.number) ?: it.number) }.toSet()
    }
}

/** The kid's last `state` reply, exactly the allowlisted fields minus the dialing address. */
data class KnownState(val policy: Policy, val tier: Int, val health: Health, val appVersion: String)

/**
 * A change the parent made that the kid has not confirmed yet. At most one per child: a newer edit
 * replaces it. [baseRev] is the kid policy rev the parent was looking at when editing it.
 * [blocked] = retrying cannot help (e.g. the kid no longer accepts this phone); stays visible.
 */
data class PendingChange(
    val draft: PolicyDraft,
    val baseRev: Long,
    val createdAt: Long,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val blocked: Boolean = false,
)

/** Something the parent must be told about a child, in plain words (see strings `notice_*`). */
enum class Notice {
    /** Another parent changed the rules first. Their rules are shown; this phone's change was not applied. */
    CONFLICT,

    /** The kid phone answered but could not save the change. It will be retried. */
    KID_COULD_NOT_SAVE,

    /** The kid phone no longer accepts this phone (it was reset or this parent was removed). Pair again. */
    NOT_PAIRED_ANYMORE,

    /** The kid phone refused the change as invalid (should not happen; a bug in one of the apps). */
    REJECTED,

    /** The kid phone's rules went BACKWARDS (it lost its saved settings and fell back to FULL). */
    POLICY_RESET,

    /**
     * The kid phone lost its settings AND another parent has already set new rules since. Re-applying
     * this phone's old rules would overwrite that choice, so the UI shows both and asks.
     */
    POLICY_RESET_SET_BY_OTHER,
}

/** One paired child phone. */
data class Child(
    /** Local random id (never sent anywhere). */
    val id: String,
    /**
     * Display name: the kid's deviceName at pairing, or what the parent renamed it to (local only,
     * never sent). Empty = unknown: the UI shows a default label ("הטלפון של הילד"), never "".
     */
    val name: String,
    /** SECRET: the kid's iroh endpoint id. */
    val nodeId: String,
    /** SECRET: optional relay / direct hints to reach the kid. */
    val addr: KidAddr = KidAddr.NONE,
    val known: KnownState? = null,
    val pending: PendingChange? = null,
    val notice: Notice? = null,
    /** This phone's change that was NOT applied (another parent won, or it was rejected); the parent may redo it. */
    val discarded: PolicyDraft? = null,
    /**
     * The rules the kid had before it lost its settings (its rev went DOWN, see [Notice.POLICY_RESET]).
     * Offered as a one-tap re-apply; never re-applied without the parent asking.
     */
    val lostPolicy: PolicyDraft? = null,
    /** Rules v2 (timers, "right now"): what the probe learned and what is waiting. Default = never probed. */
    val v2: ChildV2 = ChildV2(),
    /** The three switches on the child's phone (KidOpts.kt): what the `opts_state` probe learned. */
    val opts: ChildOpts = ChildOpts(),
    /** The child's phone prefs (core KidPrefs.kt): what the `prefs_state` probe learned. */
    val prefs: ChildPrefs = ChildPrefs(),
) {
    /** Never prints the node id or the address. */
    override fun toString(): String =
        "Child(id=$id, name=$name, known=${known?.policy?.rev}, pending=${pending != null}, notice=$notice, lost=${lostPolicy != null}, " +
            "v2=${v2.support}/${v2.known?.rules?.rev}, v2pending=${v2.pending != null}, acts=${v2.acts.size})"

    /** The draft a new edit starts from: the pending change if any, else the kid's current rules. */
    fun editBase(): PolicyDraft? = pending?.draft ?: known?.policy?.let { PolicyDraft.of(it) }
}

/** Everything the parent app stores (encrypted at rest). */
data class Vault(
    /** The name this parent gives the kid on `pair` ("אמא", "אבא"). */
    val parentName: String? = null,
    /** This phone's own iroh endpoint id, learned after the first bind (used to tell "you" from "another parent"). */
    val myNodeId: String? = null,
    /**
     * SECRET: this phone's iroh secret key (Base64). It must stay the same forever: every kid phone
     * pinned the id derived from it (DESIGN D5). Losing it means pairing every child again.
     */
    val secretKeyB64: String? = null,
    val children: List<Child> = emptyList(),
) {
    override fun toString(): String = "Vault(parentName=${parentName != null}, key=${secretKeyB64 != null}, children=$children)"

    fun child(id: String): Child? = children.firstOrNull { it.id == id }

    fun upsert(c: Child): Vault =
        copy(children = if (children.any { it.id == c.id }) children.map { if (it.id == c.id) c else it } else children + c)

    fun remove(id: String): Vault = copy(children = children.filterNot { it.id == id })

    companion object {
        val EMPTY: Vault = Vault()
    }
}

/** Who set the policy the kid has now. */
enum class SetBy { NOBODY, ME, OTHER_PARENT }

object SetByMapper {
    fun of(p: Policy, myNodeId: String?): SetBy = when {
        p.setBy.isEmpty() -> SetBy.NOBODY
        myNodeId != null && p.setBy == myNodeId -> SetBy.ME
        else -> SetBy.OTHER_PARENT
    }
}
