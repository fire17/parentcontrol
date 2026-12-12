package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.KidPrefs
import com.fire17.parentcontrol.core.KidPrefsPatch
import com.fire17.parentcontrol.core.PrefsDevice
import com.fire17.parentcontrol.core.SwitcherMode

/*
 * What happens when the child opens the phone's app-switcher screen while anything is restricted
 * (owner, 2026-12-02 18:51: "our own task app switcher… regular mode or our task switcher… or simply
 * blocked… only see apps that are allowed, that are opened"; "advance it", 12-03 02:29).
 *
 * ONE stored value, the same key the old on/off switch used ("block_switcher"), so it stays the one
 * source of truth and a phone that is blocked today is still blocked after the update:
 *   nothing / anything unknown = REGULAR (the default, as before) · "1" = BLOCKED (the old "on") ·
 *   "ours" = OURS.
 * The old boolean (opts `blockSwitcher`, Kid.blockSwitcher()) is a view of it: true ⇔ BLOCKED.
 */
object SwitcherStore {
    const val OURS = "ours"

    fun decode(raw: String?): SwitcherMode = when (raw) {
        AppSwitcher.BLOCK -> SwitcherMode.BLOCKED
        OURS -> SwitcherMode.OURS
        else -> SwitcherMode.REGULAR
    }

    /** null = nothing stored (REGULAR leaves the key empty, as the old "off" did). */
    fun encode(m: SwitcherMode): String? = when (m) {
        SwitcherMode.REGULAR -> null
        SwitcherMode.BLOCKED -> AppSwitcher.BLOCK
        SwitcherMode.OURS -> OURS
    }

    /** The old boolean an old parent (opts `blockSwitcher`) sees: true ⇔ BLOCKED. */
    fun asOldSwitch(m: SwitcherMode): Boolean = m == SwitcherMode.BLOCKED

    /**
     * An old parent's on/off (opts `blockSwitcher`) applied to the stored mode: on = BLOCKED; off ends
     * BLOCKED (→ REGULAR) and leaves REGULAR or OURS as they are (both already mean "not blocked"), so
     * an old parent changing another switch never silently drops "ours".
     */
    fun fromOldSwitch(on: Boolean, current: SwitcherMode): SwitcherMode = when {
        on -> SwitcherMode.BLOCKED
        current == SwitcherMode.BLOCKED -> SwitcherMode.REGULAR
        else -> current
    }
}

/**
 * The kid side of `prefs_state` / `set_prefs` (core KidPrefs.kt). Reads and writes the SAME key as the
 * kid's own (PIN-gated) choice and the old opts switch. NO PIN here: the pinned parent decides.
 * [onChange] = Kid.changed(), so the guard and the settings card see it at once.
 */
class KvKidPrefs(
    private val kv: FileKv,
    private val keySwitcher: String,
    private val onChange: () -> Unit,
) : PrefsDevice {
    private val lock = Any()

    override fun prefs(): KidPrefs = KidPrefs(SwitcherStore.decode(readOrNull()))

    override fun setPrefs(patch: KidPrefsPatch): KidPrefs = synchronized(lock) {
        patch.switcher?.let {
            kv.write(keySwitcher, SwitcherStore.encode(it))
            runCatching(onChange)
        }
        prefs()
    }

    private fun readOrNull(): String? = try { kv.read(keySwitcher) } catch (t: Throwable) { null }
}

/** What the guard does with the foreground screen this tick. */
enum class GuardStep { NONE, BLOCK, SHOW_OURS }

/**
 * The guard tick's decision with the switcher mode. Pure.
 * - Everything open (released, FULL, an override to FULL, nothing restricted): NONE, whatever the mode.
 * - The phone's switcher screen + OURS: SHOW_OURS (never during a call: the guard never acts then).
 * - Otherwise today's [GuardBlock] rule, with "block the switcher" = (mode == BLOCKED).
 * Our own activity is in our own package, so it is never "the switcher" ([AppSwitcher.isSwitcher]
 * needs a home-screen package, and our package is never in that set): no loop.
 */
object SwitcherGuard {
    fun step(
        openAll: Boolean,
        mode: SwitcherMode,
        foreground: String?,
        foregroundClass: String?,
        ownPackage: String,
        callActive: Boolean,
        homeScreens: Set<String>,
        shouldBlock: (blockSwitcher: Boolean) -> Boolean,
    ): GuardStep {
        if (openAll) return GuardStep.NONE
        if (mode == SwitcherMode.OURS && !callActive && foreground != ownPackage &&
            AppSwitcher.isSwitcher(foreground, foregroundClass, homeScreens - ownPackage)) return GuardStep.SHOW_OURS
        return if (shouldBlock(mode == SwitcherMode.BLOCKED)) GuardStep.BLOCK else GuardStep.NONE
    }
}

/**
 * Which apps our switcher lists. Pure. Only launchable apps that were used within [windowMs] before
 * [now], that the rule in force allows AND shows right now ([allowedNow]: the home grid's decision),
 * never our own app, never an always-allowed package or another home screen; most recent first;
 * at most [cap]. The last-use times are read in memory only: never stored, logged or sent.
 */
object SwitcherList {
    const val WINDOW_MS: Long = 24L * 60 * 60 * 1000
    const val CAP: Int = 12

    data class Entry(val pkg: String, val label: String)

    /**
     * What a CACHED list may draw right now (lead review: never a stale card). Keeps the cards whose
     * app is allowed and shown now, in their order, at most [cap] lookups. [allowedNow] null = the rule
     * in force could not be read: nothing is drawn. Any failure for one app = that app is left out.
     */
    fun <T> stillAllowed(cached: List<T>?, pkgOf: (T) -> String, allowedNow: ((String) -> Boolean)?, cap: Int = CAP): List<T>? {
        if (cached == null) return null
        val rule = allowedNow ?: return emptyList()
        return cached.take(cap.coerceAtLeast(0)).filter { runCatching { rule(pkgOf(it)) }.getOrDefault(false) }
    }

    fun build(
        lastUsed: Map<String, Long>,
        launchable: List<Entry>,
        ownPackage: String,
        excluded: Set<String>,
        now: Long,
        allowedNow: (String) -> Boolean,
        windowMs: Long = WINDOW_MS,
        cap: Int = CAP,
    ): List<Entry> {
        val byPkg = launchable.associateBy { it.pkg }
        return lastUsed.entries
            .asSequence()
            .filter { (p, t) -> t > 0 && t <= now + 60_000 && now - t <= windowMs }
            .filter { (p, _) -> p != ownPackage && p !in excluded && p in byPkg }
            .filter { (p, _) -> runCatching { allowedNow(p) }.getOrDefault(false) }
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(cap.coerceAtLeast(0))
            .map { byPkg.getValue(it.key) }
            .toList()
    }
}
