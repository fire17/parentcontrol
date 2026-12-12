package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Anchor
import com.fire17.parentcontrol.core.AnchorSource
import com.fire17.parentcontrol.core.ChildRequest
import com.fire17.parentcontrol.core.ClockReading
import com.fire17.parentcontrol.core.ClockState
import com.fire17.parentcontrol.core.PolicyStorage
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesDevice
import com.fire17.parentcontrol.core.RulesStorage
import com.fire17.parentcontrol.core.TrustClock
import com.fire17.parentcontrol.core.TrustedTime
import org.json.JSONObject

/**
 * core's [RulesStorage] over [FileKv] on NEW keys: the v1 policy files (`policy_primary`,
 * `policy_last_good`) are left untouched as the fallback (RULES-V2 §5 failure rule). Atomic like
 * them (FileKv: temp file, fsync, rename).
 */
class KvRulesStorage(private val kv: FileKv) : RulesStorage {
    override fun read(slot: PolicyStorage.Slot): String? = kv.read(key(slot))
    override fun write(slot: PolicyStorage.Slot, text: String) {
        kv.write(key(slot), text)
    }

    companion object {
        const val PRIMARY = "rules_primary"
        const val LAST_GOOD = "rules_last_good"

        fun key(slot: PolicyStorage.Slot) = when (slot) {
            PolicyStorage.Slot.PRIMARY -> PRIMARY
            PolicyStorage.Slot.LAST_GOOD -> LAST_GOOD
        }

        /** The rules inside a stored envelope (`{"rules":…,"ops":…,…}`), or null if unreadable. */
        fun rulesOf(text: String?): Rules? = try {
            if (text == null) null else Rules.fromJson(JSONObject(text).getJSONObject("rules"))
        } catch (e: Exception) {
            null
        }
    }
}

/** Like [NotifyingPolicyStorage]: every successful write bumps the kid's version (guard, grid, notification re-evaluate). */
class NotifyingRulesStorage(private val inner: RulesStorage, private val onChange: () -> Unit) : RulesStorage {
    override fun read(slot: PolicyStorage.Slot): String? = inner.read(slot)
    override fun write(slot: PolicyStorage.Slot, text: String) {
        inner.write(slot, text)
        runCatching(onChange)
    }
}

/** What the phone's clocks say right now (Android side). Never stored as such. */
interface ClockPort {
    fun reading(): ClockReading

    /** The platform's network time as an anchor (API 33+, no permission), or null. */
    fun network(): Anchor? = null
}

/**
 * The kid's trusted clock (RULES-V2 §7, §4.8): core's pure [TrustClock] with its state kept in
 * [FileKv] (key [KEY], kid-local only, never sent). Anchors come from the parent's `now` on every
 * v2 contact and, when the platform has it, from network time (which wins when they disagree by
 * more than 2 minutes). A checkpoint is written every minute so a reboot can only delay time.
 * Never throws: an unreadable state is a fresh one (low confidence until the next anchor).
 */
class TrustKeeper(private val kv: FileKv, private val port: ClockPort) {
    private val lock = Any()
    private var cached: ClockState? = null

    /**
     * Trusted time now. Cheap (the guard asks several times a second): no network-time call here,
     * [checkpoint] adopts network time once a minute. A phone that never had ANY trusted time yet
     * (no anchor, nothing checkpointed) and has automatic time off gets its own clock with
     * `ok = false`: core's low-confidence source would otherwise count from 1970.
     */
    fun now(): TrustedTime = synchronized(lock) { nowOf(state(), port.reading()) }

    /** §7: the parent's wall clock at contact time (`now` of a v2 command). */
    fun anchorParent(parentNow: Long) = synchronized(lock) {
        val r = port.reading()
        if (r.boot == ClockState.UNKNOWN || parentNow <= 0L) return@synchronized
        val parent = Anchor(parentNow, r.elapsedMs, r.boot, AnchorSource.PARENT)
        val chosen = TrustClock.choose(parent, safeNetwork()) ?: return@synchronized
        save(TrustClock.anchor(state(), chosen, r))
    }

    /** Every minute (guard service): adopt network time if it is better, then checkpoint. */
    fun checkpoint() = synchronized(lock) {
        val r = port.reading()
        var s = state()
        val net = safeNetwork()
        if (net != null) {
            val keep = s.anchor?.takeIf { TrustClock.anchorValid(it, r) }
            val chosen = TrustClock.choose(keep, net)
            if (chosen != null && chosen != keep) s = TrustClock.anchor(s, chosen, r)
        }
        val t = nowOf(s, r).wallMs
        save(s.copy(floorWallMs = maxOf(s.floorWallMs, t), checkpointWallMs = t, checkpointElapsedMs = r.elapsedMs, checkpointBoot = r.boot))
    }

    private fun nowOf(s: ClockState, r: ClockReading): TrustedTime =
        if (s.anchor == null && s.floorWallMs == 0L && !r.autoTimeOn) TrustedTime(r.systemWallMs, ok = false) else TrustClock.now(s, r)

    private fun safeNetwork(): Anchor? = try { port.network() } catch (t: Throwable) { null }

    private fun state(): ClockState = cached ?: (decode(try { kv.read(KEY) } catch (t: Throwable) { null }) ?: ClockState()).also { cached = it }

    private fun save(s: ClockState) {
        cached = s
        try { kv.write(KEY, encode(s)) } catch (t: Throwable) { /* kept in memory; the next checkpoint retries */ }
    }

    companion object {
        const val KEY = "trust_clock"

        fun encode(s: ClockState): String {
            val a = s.anchor
            val anchor = if (a == null) "-|-|-|-" else "${a.wallMs}|${a.elapsedMs}|${a.boot}|${a.src.name}"
            return "$anchor|${s.floorWallMs}|${s.checkpointWallMs}|${s.checkpointElapsedMs}|${s.checkpointBoot}"
        }

        /** Null for anything malformed (the caller starts fresh). */
        fun decode(raw: String?): ClockState? {
            val p = raw?.split('|') ?: return null
            if (p.size != 8) return null
            val anchor = if (p[0] == "-") null else {
                val w = p[0].toLongOrNull() ?: return null
                val e = p[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
                val b = p[2].toIntOrNull() ?: return null
                val src = AnchorSource.entries.firstOrNull { it.name == p[3] } ?: return null
                Anchor(w, e, b, src)
            }
            val floor = p[4].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val cw = p[5].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val ce = p[6].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val cb = p[7].toIntOrNull() ?: return null
            return ClockState(anchor, floor, cw, ce, cb)
        }
    }
}

/**
 * core's [RulesDevice] for this phone. [alwaysAllowed] = what no rule may name here (the always-
 * allowed set minus protected packages: an OEM extra that is also Settings stays nameable, as v1).
 * Requests come from the child's outbox ([AskSource], AskOutbox.kt); without one, none are waiting.
 */
class KidRulesDevice(
    private val always: () -> Set<String>,
    private val trust: TrustKeeper,
    private val ask: AskSource? = null,
) : RulesDevice {
    override fun alwaysAllowed(): Set<String> = always()
    override fun anchor(parentNow: Long) = trust.anchorParent(parentNow)
    override fun trustedTime(): TrustedTime? = trust.now()
    override fun waitingRequests(): List<ChildRequest> = ask?.waiting() ?: emptyList()
    override fun onAnswered(id: String, yes: Boolean) { ask?.answered(id, yes) }
}
