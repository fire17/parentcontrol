package com.fire17.parentcontrol.core

/**
 * Durable key/value text storage the kid app provides (e.g. two files written atomically, or
 * SharedPreferences with `commit()`). [read] returns null when nothing is stored. Either call may
 * throw; [PolicyStore] treats a throwing [read] as corrupt and a throwing [write] as a failed apply.
 */
public interface PolicyStorage {
    public fun read(slot: Slot): String?
    public fun write(slot: Slot, text: String)

    public enum class Slot {
        /** The current policy. */
        PRIMARY,

        /** The last known good policy (a copy written after every successful PRIMARY write). */
        LAST_GOOD,
    }
}

/** Where the policy in force came from — the kid app shows this on its health line. */
public enum class LoadSource {
    /** PRIMARY decoded. */
    PRIMARY,

    /** PRIMARY was corrupt/unreadable; LAST_GOOD was used (failure rule). */
    LAST_GOOD,

    /** Nothing stored: [Policy.UNPAIRED] (FULL). */
    NONE,

    /** Something was stored but nothing decoded: FULL, flagged (see [PolicyStore]). */
    CORRUPT_NO_GOOD,
}

/** Result of [PolicyStore.propose]: [policy] is the policy in force afterwards, applied or not. */
public data class ApplyResult(val status: Status, val policy: Policy) {
    public val applied: Boolean get() = status == Status.APPLIED

    public enum class Status {
        /** Stored and now in force. */
        APPLIED,

        /** Rejected: rev not greater than the current rev. */
        STALE,

        /** rev was newer but the PRIMARY write failed; the previous policy stays in force. */
        WRITE_FAILED,
    }
}

/**
 * The kid's policy state machine (DESIGN §Policy object + failure rule). Thread-safe.
 *
 * - [load]: PRIMARY if it decodes; else LAST_GOOD (and PRIMARY is repaired from it, best effort);
 *   else, if nothing was stored, [Policy.UNPAIRED] (FULL). If a policy is already in memory, a
 *   failed reload keeps it ("corrupt → keep last known good").
 * - **Corrupt with no good copy anywhere** (cold start, both slots unreadable): FULL,
 *   [LoadSource.CORRUPT_NO_GOOD]. Rationale: DESIGN says "never fail into a state where the child
 *   cannot call" and LIMITED without known contacts would block calling the parents; FULL keeps
 *   calls working. The kid app should surface this state to the parent via `health`/notification.
 * - [propose]: applies only if `proposed.rev > current.rev`; the kid stamps `setBy` and `ts`
 *   (never trusts the sender's values). A storage write failure leaves the current policy in force.
 */
public class PolicyStore(private val storage: PolicyStorage) {
    private val lock = Any()
    private var current: Policy? = null
    private var source: LoadSource = LoadSource.NONE

    /** (Re)loads from storage per the failure rule and returns the policy in force. */
    public fun load(): Policy = synchronized(lock) {
        val primaryRaw = readOrCorrupt(PolicyStorage.Slot.PRIMARY)
        decode(primaryRaw)?.let { return set(it, LoadSource.PRIMARY) }
        val goodRaw = readOrCorrupt(PolicyStorage.Slot.LAST_GOOD)
        decode(goodRaw)?.let { good ->
            runCatching { storage.write(PolicyStorage.Slot.PRIMARY, good.toJson().toString()) }
            return set(good, LoadSource.LAST_GOOD)
        }
        current?.let { return it } // in memory = last known good; keep it and its source
        val nothingStored = primaryRaw == Raw.Absent && goodRaw == Raw.Absent
        set(Policy.UNPAIRED, if (nothingStored) LoadSource.NONE else LoadSource.CORRUPT_NO_GOOD)
    }

    /** The policy in force (loads on first use). */
    public fun current(): Policy = synchronized(lock) { current ?: load() }

    /** Where [current] came from. */
    public fun source(): LoadSource = synchronized(lock) { current(); source }

    /**
     * Apply [proposed] iff its rev is strictly greater than the current rev. The stored policy is
     * `proposed.copy(setBy = setBy, ts = now)`. Returns the policy in force afterwards either way.
     */
    public fun propose(proposed: Policy, setBy: String, now: Long): ApplyResult = synchronized(lock) {
        val cur = current()
        if (proposed.rev <= cur.rev) return ApplyResult(ApplyResult.Status.STALE, cur)
        val next = proposed.copy(setBy = setBy, ts = now)
        val text = next.toJson().toString()
        try {
            storage.write(PolicyStorage.Slot.PRIMARY, text)
        } catch (e: Exception) {
            return ApplyResult(ApplyResult.Status.WRITE_FAILED, cur)
        }
        runCatching { storage.write(PolicyStorage.Slot.LAST_GOOD, text) }
        set(next, LoadSource.PRIMARY)
        ApplyResult(ApplyResult.Status.APPLIED, next)
    }

    private fun set(p: Policy, s: LoadSource): Policy { current = p; source = s; return p }

    /** What a slot held: nothing, unreadable (read threw), or text. */
    private sealed interface Raw {
        object Absent : Raw
        object Unreadable : Raw
        class Text(val text: String) : Raw
    }

    private fun readOrCorrupt(slot: PolicyStorage.Slot): Raw = try {
        storage.read(slot)?.let { Raw.Text(it) } ?: Raw.Absent
    } catch (e: Exception) {
        Raw.Unreadable
    }

    private fun decode(raw: Raw): Policy? =
        if (raw !is Raw.Text) null else try { Policy.parse(raw.text) } catch (e: Exception) { null }
}
