package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.KidOpts
import com.fire17.parentcontrol.core.KidOptsPatch
import com.fire17.parentcontrol.core.OptsDevice

/**
 * The three kid-phone switches as core's [OptsDevice] (`opts_state` / `set_opts`, a pinned parent
 * from the parent app). It reads and writes the SAME keys, with the SAME encodings, as the kid
 * phone's own switches in Kid.kt ([AppSwitcher] "1" = blocked, nothing = open; [RulesDisplay] "0" =
 * off, nothing = on), so the stored value stays the one source of truth whichever side changed it.
 *
 * NO PIN gate here, on purpose: the authority is the pinned parent (like `set_policy`). The kid
 * phone's own buttons keep going through Kid.kt's PIN-gated setters. [onChange] = Kid.changed(), the
 * same call the local setters make, so the guard, the block card and the notification see it at once.
 */
class KvKidOpts(
    private val kv: FileKv,
    private val keyBlockSwitcher: String,
    private val keyBlockReasons: String,
    private val keyTimerWarnings: String,
    private val onChange: () -> Unit,
) : OptsDevice {
    private val lock = Any()

    /** What the kid's getters return. An unreadable value reads as its default, as there. */
    override fun opts(): KidOpts = KidOpts(
        blockSwitcher = AppSwitcher.decodeBlock(readOrNull(keyBlockSwitcher)),
        blockReasons = RulesDisplay.decode(readOrNull(keyBlockReasons)),
        timerWarnings = RulesDisplay.decode(readOrNull(keyTimerWarnings)),
    )

    /**
     * Writes only the switches [patch] names, each durably, then reports all three. Throws if a write
     * did not become durable (the session answers `internal`); what was already written stays.
     */
    override fun setOpts(patch: KidOptsPatch): KidOpts = synchronized(lock) {
        var wrote = false
        try {
            // The same key holds the three-way switcher mode (SwitcherMode.kt): on = blocked; off ends
            // "blocked" and leaves "ours" as it is (an old parent never silently drops it).
            patch.blockSwitcher?.let { kv.write(keyBlockSwitcher, SwitcherStore.encode(SwitcherStore.fromOldSwitch(it, SwitcherStore.decode(readOrNull(keyBlockSwitcher))))); wrote = true }
            patch.blockReasons?.let { kv.write(keyBlockReasons, if (it) null else RulesDisplay.OFF); wrote = true }
            patch.timerWarnings?.let { kv.write(keyTimerWarnings, if (it) null else RulesDisplay.OFF); wrote = true }
        } finally {
            if (wrote) runCatching(onChange)
        }
        opts()
    }

    private fun readOrNull(k: String): String? = try { kv.read(k) } catch (t: Throwable) { null }
}
