package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.ErrorCode
import com.fire17.parentcontrol.core.KidOpts
import com.fire17.parentcontrol.core.Reply
import org.json.JSONObject

/*
 * The three switches on the child's phone, from the parent app (core KidOpts.kt: `opts_state` /
 * `set_opts`). Owner: "it needs to be a separate toggle because it is extra restrictive. So it needs
 * to be separate in the parents app."
 *
 * - Probed with `opts_state` only after the rules v2 probe succeeded (kid 0.7.0 speaks v2 but not
 *   this). `bad_request` = the kid's app is older: remembered with its app version, shown as one calm
 *   line, and NEVER treated as a rejected change (nothing was being changed).
 * - `set_opts` is sent only after an `opts_state` succeeded, at once, no pending queue: on any failure
 *   the toggles keep showing what the kid last reported.
 * - The kid's stored value is the one source of truth; this phone only remembers the last reply.
 */

/** Does this child's phone take `opts_state` / `set_opts`? */
enum class OptsSupport {
    /** Not asked yet, or the phone was not reachable when we asked. */
    UNKNOWN,

    /** The phone answered `bad_request`: its app is older. "Update the app on the child's phone". */
    NOT_SUPPORTED,

    /** The phone answered with the three switches. */
    SUPPORTED,
}

/**
 * What this phone knows about a child's switches. [known] = the kid's last reply (null unless
 * SUPPORTED). [notSupportedVersion] = the kid's app version when it said no: a newer one is asked again.
 */
data class ChildOpts(
    val support: OptsSupport = OptsSupport.UNKNOWN,
    val known: KidOpts? = null,
    val notSupportedVersion: String? = null,
)

/** What the "On the child's phone" screen shows. */
sealed interface OptsView {
    /** The three toggles, as the kid last reported them. */
    data class Toggles(val opts: KidOpts) : OptsView

    /** The kid's app is too old for this: one calm line, no toggles. */
    object NeedsKidUpdate : OptsView

    /** Not known yet (not reached since this app was updated): "could not check", try again. */
    object NotYetKnown : OptsView
}

object KidOptsLogic {

    /** Ask `opts_state` now? Only for a phone that speaks rules v2, and not again for the same app version that said no. */
    fun shouldProbe(c: Child, appVersion: String): Boolean =
        c.v2.isV2 && !(c.opts.support == OptsSupport.NOT_SUPPORTED && c.opts.notSupportedVersion == appVersion)

    /**
     * The probe's answer. Three switches → SUPPORTED. `bad_request` → NOT_SUPPORTED (the old-kid probe,
     * not a rejected change). Anything else (auth, internal, a broken stream) teaches nothing: keep what we had.
     */
    fun onProbe(o: ChildOpts, reply: Reply, appVersion: String?): ChildOpts = when {
        reply is Reply.OptsResult -> ChildOpts(OptsSupport.SUPPORTED, reply.opts, null)
        reply is Reply.Error && reply.error == ErrorCode.BAD_REQUEST -> ChildOpts(OptsSupport.NOT_SUPPORTED, null, appVersion)
        else -> o
    }

    /** `set_opts` may be sent: the rules v2 probe AND an `opts_state` both succeeded. */
    fun canSet(c: Child): Boolean = c.v2.isV2 && c.opts.support == OptsSupport.SUPPORTED && c.opts.known != null

    /**
     * The answer to `set_opts`: the new state to remember and what to tell the parent. Only the kid's own
     * reply changes what is shown; every failure keeps the last reported values.
     */
    fun onSet(o: ChildOpts, reply: Reply, appVersion: String?): Pair<ChildOpts, NetResult> = when (reply) {
        is Reply.OptsResult -> ChildOpts(OptsSupport.SUPPORTED, reply.opts, null) to NetResult.OK
        is Reply.Error -> when (reply.error) {
            // The phone no longer knows the command (its app went back to an older version).
            ErrorCode.BAD_REQUEST -> ChildOpts(OptsSupport.NOT_SUPPORTED, null, appVersion) to NetResult.REJECTED
            ErrorCode.AUTH -> o to NetResult.NOT_PAIRED
            ErrorCode.NOT_FOUND, ErrorCode.INTERNAL -> o to NetResult.KID_ERROR
        }
        else -> o to NetResult.BROKEN
    }

    fun view(c: Child): OptsView {
        val known = c.opts.known
        return when {
            c.v2.support == RulesSupport.V1_ONLY || c.opts.support == OptsSupport.NOT_SUPPORTED -> OptsView.NeedsKidUpdate
            c.v2.isV2 && c.opts.support == OptsSupport.SUPPORTED && known != null -> OptsView.Toggles(known)
            else -> OptsView.NotYetKnown
        }
    }

    // ---- vault: ONE optional object per child, "opts" (VaultCodec; VERSION stays 1) ----

    fun toVault(o: ChildOpts): JSONObject = JSONObject()
        .put("support", o.support.name)
        .also { j -> o.known?.let { j.put("known", it.toJson()) } }
        .also { j -> o.notSupportedVersion?.let { j.put("nsVer", it) } }

    /** Tolerant: an unknown support name is UNKNOWN; damaged values are dropped (they are asked again on the next contact). */
    fun fromVault(j: JSONObject): ChildOpts {
        val support = OptsSupport.entries.firstOrNull { it.name == j.optString("support") } ?: OptsSupport.UNKNOWN
        val known = j.optJSONObject("known")?.let { runCatching { KidOpts.fromJson(it) }.getOrNull() }
        val ns = if (j.has("nsVer") && !j.isNull("nsVer")) j.optString("nsVer") else null
        return when {
            support == OptsSupport.SUPPORTED && known == null -> ChildOpts()
            support == OptsSupport.SUPPORTED -> ChildOpts(support, known, null)
            support == OptsSupport.NOT_SUPPORTED -> ChildOpts(support, null, ns)
            else -> ChildOpts()
        }
    }
}

// ---- the switcher choice: regular / ours / blocked (core KidPrefs.kt: `prefs_state` / `set_prefs`) ----
//
// - Probed with `prefs_state` only after `opts_state` succeeded. `bad_request` = the kid's app predates
//   prefs (kid 0.8.1): remembered with its app version; that kid still offers regular / blocked through
//   the old on/off (opts `blockSwitcher`), and "ours" shows one calm "update the app" line.
// - The kid's stored value is the one source of truth; this phone remembers the last reply.

/** Does this child's phone take `prefs_state` / `set_prefs`? Same states as [OptsSupport]. */
data class ChildPrefs(
    val support: OptsSupport = OptsSupport.UNKNOWN,
    val known: com.fire17.parentcontrol.core.KidPrefs? = null,
    val notSupportedVersion: String? = null,
)

/** What the switcher row of the "On the child's phone" screen shows. */
sealed interface SwitcherView {
    /** The three choices; [current] = what the kid holds. [oursNeedsUpdate] = "ours" needs a newer kid app. */
    data class Choice(val current: com.fire17.parentcontrol.core.SwitcherMode, val oursNeedsUpdate: Boolean) : SwitcherView

    /** Nothing known about the switcher (opts not known either). */
    object Hidden : SwitcherView

    /** The kid holds a value this parent app does not know (a newer kid app): one calm line, no choice. */
    object UpdateThisApp : SwitcherView
}

object KidPrefsLogic {
    enum class Route { PREFS, OLD_SWITCH, NONE }

    /** Ask `prefs_state` now? Only after `opts_state` succeeded, and not again for the same app version that said no. */
    fun shouldProbe(c: Child, appVersion: String): Boolean =
        c.opts.support == OptsSupport.SUPPORTED &&
            !(c.prefs.support == OptsSupport.NOT_SUPPORTED && c.prefs.notSupportedVersion == appVersion)

    fun onProbe(p: ChildPrefs, reply: com.fire17.parentcontrol.core.Reply, appVersion: String?): ChildPrefs = when {
        reply is com.fire17.parentcontrol.core.Reply.PrefsResult -> ChildPrefs(OptsSupport.SUPPORTED, reply.prefs, null)
        reply is com.fire17.parentcontrol.core.Reply.Error && reply.error == com.fire17.parentcontrol.core.ErrorCode.BAD_REQUEST ->
            ChildPrefs(OptsSupport.NOT_SUPPORTED, null, appVersion)
        else -> p
    }

    /** Only when the kid's current value is one this app knows: never send a change against a value it cannot show. */
    fun canSet(c: Child): Boolean = c.prefs.support == OptsSupport.SUPPORTED && c.prefs.known?.switcher != null

    /** How a choice reaches this kid: the new command, the old on/off (regular/blocked only), or not at all. */
    fun route(c: Child, mode: com.fire17.parentcontrol.core.SwitcherMode): Route = when {
        canSet(c) -> Route.PREFS
        c.prefs.support == OptsSupport.SUPPORTED -> Route.NONE // the kid holds a value this app does not know
        // prefs not supported (kid 0.8.1) or not learned yet: regular / blocked still reach it as the old on/off
        KidOptsLogic.canSet(c) && mode != com.fire17.parentcontrol.core.SwitcherMode.OURS -> Route.OLD_SWITCH
        else -> Route.NONE
    }

    /**
     * The answer to `set_prefs`. `applied: false` = the kid refused the value (it echoes what it holds):
     * shown as REJECTED, the screen shows the echoed value. Only the kid's reply changes what is shown.
     */
    fun onSet(p: ChildPrefs, reply: com.fire17.parentcontrol.core.Reply, appVersion: String?): Pair<ChildPrefs, NetResult> = when (reply) {
        is com.fire17.parentcontrol.core.Reply.PrefsResult ->
            ChildPrefs(OptsSupport.SUPPORTED, reply.prefs, null) to (if (reply.applied == false) NetResult.REJECTED else NetResult.OK)
        is com.fire17.parentcontrol.core.Reply.Error -> when (reply.error) {
            com.fire17.parentcontrol.core.ErrorCode.BAD_REQUEST -> ChildPrefs(OptsSupport.NOT_SUPPORTED, null, appVersion) to NetResult.REJECTED
            com.fire17.parentcontrol.core.ErrorCode.AUTH -> p to NetResult.NOT_PAIRED
            com.fire17.parentcontrol.core.ErrorCode.NOT_FOUND, com.fire17.parentcontrol.core.ErrorCode.INTERNAL -> p to NetResult.KID_ERROR
        }
        else -> p to NetResult.BROKEN
    }

    /**
     * The row: prefs known → its value, all three offered. Kid without prefs but with opts → the old
     * on/off as regular / blocked, "ours" marked "needs an update". Prefs not asked yet but opts known
     * → the same as an old kid's view, without marking "ours" (we do not know yet).
     */
    fun view(c: Child): SwitcherView {
        val prefs = c.prefs.known
        val opts = c.opts.known
        return when {
            c.opts.support != OptsSupport.SUPPORTED || opts == null -> SwitcherView.Hidden
            c.prefs.support == OptsSupport.SUPPORTED && prefs != null ->
                prefs.switcher?.let { SwitcherView.Choice(it, oursNeedsUpdate = false) } ?: SwitcherView.UpdateThisApp
            else -> SwitcherView.Choice(
                if (opts.blockSwitcher) com.fire17.parentcontrol.core.SwitcherMode.BLOCKED else com.fire17.parentcontrol.core.SwitcherMode.REGULAR,
                oursNeedsUpdate = c.prefs.support == OptsSupport.NOT_SUPPORTED,
            )
        }
    }

    // ---- vault: ONE optional object per child, "prefs" (VaultCodec; VERSION stays 1) ----

    fun toVault(p: ChildPrefs): JSONObject = JSONObject()
        .put("support", p.support.name)
        .also { j -> p.known?.takeIf { it.switcher != null }?.let { j.put("known", it.toJson()) } }
        .also { j -> p.notSupportedVersion?.let { j.put("nsVer", it) } }

    fun fromVault(j: JSONObject): ChildPrefs {
        val support = OptsSupport.entries.firstOrNull { it.name == j.optString("support") } ?: OptsSupport.UNKNOWN
        val known = j.optJSONObject("known")?.let { runCatching { com.fire17.parentcontrol.core.KidPrefs.fromJson(it) }.getOrNull() }
        val ns = if (j.has("nsVer") && !j.isNull("nsVer")) j.optString("nsVer") else null
        return when {
            support == OptsSupport.SUPPORTED && known?.switcher != null -> ChildPrefs(support, known, null)
            support == OptsSupport.NOT_SUPPORTED -> ChildPrefs(support, null, ns)
            else -> ChildPrefs()
        }
    }
}
