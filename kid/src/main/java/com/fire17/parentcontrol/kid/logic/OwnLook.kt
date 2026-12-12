package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.RuleIds
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesStore

/*
 * The child's OWN look (owner 2026-12-02 14:44: the parent may let the child choose how his phone looks;
 * it changes only how it looks to him, never what is allowed).
 *
 * Offered only while the rules in force say `rules.look.childMayChoose == true` ([offered]). His choice is
 * an id of a look this app ships, kept in its OWN FileKv directory ([DIR], key [KEY]) on this phone only:
 * not the "pcontrol" directory core's KidSession and the rules store read, so no reply can carry it and the
 * parent cannot see it ("he chooses" means just that). Nothing here is sent; allowBackup is false.
 *
 * Read by the style code only (StyleChoice via StyleChooserUi.kt's OwnLookStore). Pure; unit-tested.
 */
object OwnLook {
    /** Its own directory under filesDir (never the session's "pcontrol" one). */
    const val DIR = "ownlook"
    const val KEY = "own_look"

    /** The menu entry and the picker exist only while the rules a parent set say the child may choose. */
    fun offered(v2Set: Boolean, rules: Rules?): Boolean = v2Set && rules?.look?.childMayChoose == true

    /** From the store. Never throws: any doubt is "not offered". */
    fun offered(store: RulesStore?): Boolean = try {
        store != null && offered(store.v2Set(), store.current())
    } catch (t: Throwable) {
        false
    }

    /** The stored text as an id, or null (nothing stored, blank, or not a valid style id). */
    fun decode(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() && RuleIds.isStyle(it) }

    /** What to store for [id]: only a look this app ships ([known]); anything else is never written. */
    fun encode(id: String, known: Set<String> = StyleChoice.KNOWN): String? = id.takeIf { it in known && RuleIds.isStyle(it) }
}
