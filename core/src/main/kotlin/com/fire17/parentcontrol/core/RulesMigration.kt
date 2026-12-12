package com.fire17.parentcontrol.core

/**
 * v1 [Policy] ⇄ [Rules] (§4.9 presets, §6.3 projection and kid migration). Both directions keep
 * the rev, so an old parent never sees rev go down.
 */
public object RulesMigration {

    /**
     * The normal day a v1 mode stands for (§4.9). FULL keeps its allowlist as OPEN cards (no
     * behavioural effect while `others` is OPEN, and it lets [project] give the allowlist back);
     * PARTIAL = `others LOCKED` + an OPEN card per allowlisted package; LIMITED = `others LOCKED,
     * calls PARENTS`, no apps (v1 ignores its allowlist in LIMITED; it is dropped).
     * Packages in [AlwaysAllowed.SYSTEM_PACKAGES] are dropped from cards (they are allowed anyway
     * and a card may not name them).
     */
    public fun baseOf(mode: Mode, allowlist: List<String>): Base {
        val cards = allowlist.filter { it !in AlwaysAllowed.SYSTEM_PACKAGES }.map { AppCard(it, Access.OPEN) }
        return when (mode) {
            Mode.FULL -> Base(Access.OPEN, Calls.ANYONE, cards)
            Mode.PARTIAL -> Base(Access.LOCKED, Calls.ANYONE, cards)
            Mode.LIMITED -> Base(Access.LOCKED, Calls.PARENTS, emptyList())
        }
    }

    /** Kid migration on first start (§6.3): same rev, `baseRev = rev`, base from the mode preset, nothing else. */
    public fun migrate(p: Policy, tz: String = RulesLimits.DEFAULT_TZ): Rules = Rules(
        rev = p.rev,
        baseRev = p.rev,
        setBy = p.setBy,
        ts = p.ts,
        tz = tz,
        contacts = p.contacts,
        base = baseOf(p.mode, p.allowlist),
    )

    /**
     * The v1 policy an old parent sees (§6.3), projected from the normal day ONLY (it reveals
     * nothing about timers, windows or one-time changes): others OPEN → FULL; others LOCKED, no
     * OPEN card and calls PARENTS → LIMITED; else PARTIAL. The allowlist is the OPEN cards (timed
     * ones count as OPEN), sorted.
     */
    public fun project(r: Rules): Policy {
        val open = r.base.apps.filter { it.access == Access.OPEN }.map { it.pkg }.sorted()
        val mode = when {
            r.base.others == Access.OPEN -> Mode.FULL
            open.isEmpty() && r.base.calls == Calls.PARENTS -> Mode.LIMITED
            else -> Mode.PARTIAL
        }
        return Policy(r.rev, mode, open, r.contacts, r.setBy, r.ts)
    }

    /**
     * An old parent's `set_policy` on a kid that never received `set_rules` (§6.3): the preset
     * replaces `base` and `contacts`; rev/setBy/ts are the kid's stamps as in v1. Everything else
     * (look, tz, enforce, windows, one-time changes) is kept.
     */
    public fun applyV1(r: Rules, p: Policy): Rules =
        r.copy(rev = p.rev, baseRev = p.rev, setBy = p.setBy, ts = p.ts, contacts = p.contacts, base = baseOf(p.mode, p.allowlist))
}
