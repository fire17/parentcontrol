package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.ChildRequest
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.RequestKind
import com.fire17.parentcontrol.core.RulesLimits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * The child's requests on the parent (RULES-V2 §4.7, §6.4 pull only, §9 c). They arrive in the
 * `rules_state` reply whenever this app reads the child's phone (on open, on refresh, and in the
 * optional background check). They are kept in MEMORY only: never written to the vault, so the parent
 * phone holds no history of what the child asked for. Answering is the existing `act` op
 * `answer{request, yes, once?}`, queued and retried like every "right now" action.
 */

/** The waiting requests per child, as the child's phone last reported them. Memory only. */
class RequestInbox {
    private val _all = MutableStateFlow<Map<String, List<ChildRequest>>>(emptyMap())
    val all: StateFlow<Map<String, List<ChildRequest>>> get() = _all

    /** The child's phone answered `rules_state`: its list replaces ours (it is the truth). */
    fun put(childId: String, requests: List<ChildRequest>) = update { it + (childId to requests) }

    /** The phone handled [requestId] (answered, already gone, or refused): drop it until the next pull. */
    fun drop(childId: String, requestId: String) = update { m -> m[childId]?.let { l -> m + (childId to l.filterNot { it.id == requestId }) } ?: m }

    fun clear(childId: String) = update { it - childId }

    /** The APP requests of [childId] (the only kind the child's phone sends today). */
    fun of(childId: String): List<ChildRequest> = _all.value[childId].orEmpty().filter { it.kind == RequestKind.APP && it.pkg != null }

    private fun update(f: (Map<String, List<ChildRequest>>) -> Map<String, List<ChildRequest>>) {
        synchronized(this) { _all.value = f(_all.value) }
    }
}

/** Builds the `answer` op (pure: ids and clock injected). */
object RequestOps {
    /** The durations a parent can approve (the same three the child can ask for). */
    val CHOICES: List<Int> = RulesLimits.WANT_MIN.sorted()

    /** What "approve" starts with: what the child asked for, else 30 minutes. */
    fun defaultMinutes(r: ChildRequest): Int = r.wantMin?.takeIf { it in RulesLimits.WANT_MIN } ?: 30

    /**
     * A yes = a one-time change that opens the app for [minutes] FROM ARRIVAL (§10: the child gets the
     * full time however late the answer reaches the phone; it can never come back EXPIRED). [name] is
     * shown on the child's phone (the parent app's usual "open: <app>" words). A no carries nothing.
     * [opId] is also the one-time change's id.
     */
    fun answer(opId: String, r: ChildRequest, yes: Boolean, minutes: Int, name: String, now: Long): ActOp.Answer {
        require(minutes in 1..RulesLimits.MAX_FOR_MIN) { "minutes out of range" }
        val pkg = requireNotNull(r.pkg) { "not an app request" }
        val once = if (yes) Once(opId, name.trim().take(RulesLimits.MAX_WINDOW_NAME_LEN).ifBlank { pkg.take(RulesLimits.MAX_WINDOW_NAME_LEN) },
            null, null, minutes, now, "", Change(apps = listOf(AppAccess(pkg, Access.OPEN)))) else null
        return ActOp.Answer(opId, r.id, yes, once)
    }

    /** An answer to [requestId] is queued for the child's phone (not confirmed yet). */
    fun isAnswering(v: ChildV2, requestId: String): Boolean = v.acts.any { (it.op as? ActOp.Answer)?.request == requestId }
}

/** For the optional background check: which request ids are new since the last look. */
object RequestNews {
    /** Remembered ids are capped; the oldest go first. */
    const val MAX_SEEN: Int = 64

    fun fresh(seen: Set<String>, now: Collection<String>): Set<String> = now.filterNot { it in seen }.toSet()

    /** What to remember after a look: the old ids (still capped) plus every id seen now. */
    fun remember(seen: List<String>, now: Collection<String>): List<String> = (seen.filterNot { it in now } + now).distinct().takeLast(MAX_SEEN)
}
