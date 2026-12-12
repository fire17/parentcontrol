package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.Show
import com.fire17.parentcontrol.core.Tap

/*
 * Per app, beyond Open / Locked (owner, 2026-12-02 14:44: "what is allowed, what is visible, what can be
 * tapped, and what is seen when it is tapped"): `show`, `tap`, `msg` of the app's card, and the general
 * `msg` of the rules (RULES-V2 §4.1, §4.2, §8). Passive edits on the "apps and time" draft, sent with the
 * screen's ONE save (set_rules). No wire change: all four fields already travel and are already in the
 * privacy contract. Pure, tested (CardOptionsTest).
 *
 * Only a kid app that ACTS on these fields is offered them ([FIRST_KID]): an older kid stores them and
 * ignores some, so the parent would be told something the child's phone does not do.
 */

/** What the per-app choices show for one child. */
sealed interface CardOptionsView {
    /** The choices. [lockOnly] = the phone keeps its own home screen: `show` is ignored, NOTHING acts as MESSAGE. */
    data class Edit(val lockOnly: Boolean) : CardOptionsView

    /** The child's app is too old to act on them: one calm line, no choices. */
    object NeedsKidUpdate : CardOptionsView

    /** Not a rules-v2 phone, or not known yet: nothing. */
    object Hidden : CardOptionsView
}

/** The parent's text, checked: [Ok.value] null = no text. */
sealed interface MsgCheck {
    data class Ok(val value: String?) : MsgCheck
    object Bad : MsgCheck
}

object CardOptions {
    /** The first kid app version that acts on show / tap / msg (kid 0.9.0 shipped without it). */
    const val FIRST_KID = "0.9.1"

    const val MAX_MSG = RulesLimits.MAX_MSG_LEN

    fun view(c: Child): CardOptionsView {
        if (c.v2.known == null || !c.v2.isV2) return CardOptionsView.Hidden
        val version = c.known?.appVersion ?: return CardOptionsView.Hidden
        if (!kidActs(version)) return CardOptionsView.NeedsKidUpdate
        return CardOptionsView.Edit(HomeChoice.lockOnly(c))
    }

    /** "0.9.1", "0.9.1-owner", "1.0" ≥ [FIRST_KID]? Unreadable → false (the choices are not offered). */
    fun kidActs(appVersion: String): Boolean {
        val have = parse(appVersion) ?: return false
        val need = parse(FIRST_KID) ?: return false
        for (i in 0 until maxOf(have.size, need.size)) {
            val a = have.getOrElse(i) { 0 }
            val b = need.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return true
    }

    private fun parse(v: String): List<Int>? {
        val core = v.trim().substringBefore('-').substringBefore('+')
        if (core.isEmpty()) return null
        return core.split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    }

    // ---- which choices an app's card shows -----------------------------------------------------

    /**
     * The choices are about a locked app, or one with a daily time (locked when its time is up). Also
     * shown while the card still carries a non-default choice (e.g. an app opened again with "never"),
     * so nothing the child's phone acts on is ever out of the parent's sight.
     */
    fun applies(p: PassiveRules, pkg: String): Boolean {
        val card = p.base.card(pkg)
        return RulesEdit.accessOf(p, pkg) == Access.LOCKED || card?.minutes != null || (card != null && !isDefault(card))
    }

    /** "When tapped" matters only when the app can be shown locked; in lock-only every block shows our card. */
    fun showsTap(p: PassiveRules, pkg: String, lockOnly: Boolean): Boolean = lockOnly || p.base.card(pkg)?.show == Show.ALWAYS

    fun showOf(p: PassiveRules, pkg: String): Show = p.base.card(pkg)?.show ?: Show.WHEN_OPEN
    fun tapOf(p: PassiveRules, pkg: String): Tap = p.base.card(pkg)?.tap ?: Tap.ASK
    fun msgOf(p: PassiveRules, pkg: String): String? = p.base.card(pkg)?.msg

    // ---- edits ---------------------------------------------------------------------------------

    fun setShow(p: PassiveRules, pkg: String, s: Show): PassiveRules = edit(p, pkg) { it.copy(show = s) }
    fun setTap(p: PassiveRules, pkg: String, t: Tap): PassiveRules = edit(p, pkg) { it.copy(tap = t) }

    /** The app's own text (already checked: [checkMsg]); null removes it. */
    fun setMsg(p: PassiveRules, pkg: String, msg: String?): PassiveRules {
        require(msg == null || checkMsg(msg) == MsgCheck.Ok(msg)) { "message not clean" }
        return edit(p, pkg) { it.copy(msg = msg) }
    }

    /** The general text (every app without its own). */
    fun setGeneralMsg(p: PassiveRules, msg: String?): PassiveRules {
        require(msg == null || checkMsg(msg) == MsgCheck.Ok(msg)) { "message not clean" }
        return p.copy(msg = msg)
    }

    /**
     * An app without a card gets one holding the access it has now ("every other app"), so a choice here
     * never opens anything. A choice back to the defaults on an app that had no card leaves it without one.
     */
    private fun edit(p: PassiveRules, pkg: String, f: (AppCard) -> AppCard): PassiveRules {
        val cur = p.base.card(pkg)
        val next = f(cur ?: AppCard(pkg, p.base.others))
        if (cur == null && next == AppCard(pkg, p.base.others)) return p
        val apps = p.base.apps
        val list = if (cur != null) apps.map { if (it.pkg == pkg) next else it } else apps + next
        return p.copy(base = p.base.copy(apps = list))
    }

    private fun isDefault(c: AppCard): Boolean = c.show == Show.WHEN_OPEN && c.tap == Tap.ASK && c.msg == null

    // ---- the text field --------------------------------------------------------------------------

    /** What the field may hold while typing: at most [MAX_MSG] characters (more is not taken). */
    fun cap(raw: String): String = if (raw.length <= MAX_MSG) raw else raw.take(MAX_MSG)

    fun left(raw: String): Int = (MAX_MSG - raw.length).coerceAtLeast(0)

    /** Trimmed; empty = no text; control characters (line breaks, tabs, hidden codes) are refused. */
    fun checkMsg(raw: String): MsgCheck {
        val t = raw.trim()
        if (t.isEmpty()) return MsgCheck.Ok(null)
        if (t.length > MAX_MSG || t.any { it.isISOControl() }) return MsgCheck.Bad
        return MsgCheck.Ok(t)
    }

    // ---- what is not saved yet -------------------------------------------------------------------

    /** Did [pkg]'s show / tap / text change? */
    fun changed(base: PassiveRules, draft: PassiveRules, pkg: String): Boolean =
        showOf(base, pkg) != showOf(draft, pkg) || tapOf(base, pkg) != tapOf(draft, pkg) || msgOf(base, pkg) != msgOf(draft, pkg)

    /** Changes [RulesEdit.changeCount] does not count: apps changed only here, plus the general text. */
    fun extraCount(base: PassiveRules, draft: PassiveRules): Int {
        val pkgs = (base.base.apps.map { it.pkg } + draft.base.apps.map { it.pkg }).toSet()
        return pkgs.count { changed(base, draft, it) && !RulesEdit.changed(base, draft, it) } + (if (base.msg != draft.msg) 1 else 0)
    }
}
