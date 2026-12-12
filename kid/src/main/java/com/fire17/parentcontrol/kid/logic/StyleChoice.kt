package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.RuleIds
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.RulesStore

/*
 * Which look the child's phone shows (owner 2026-12-02 14:44: the parent decides, per child, live).
 * Only `rules.look.style` of rules a parent set with `set_rules` counts. Everything else is "default", the
 * look the phone always had: no rules, v1-only rules (an old parent: no `look` at all), unreadable rules,
 * an id this kid app does not ship ([known]). A look never changes what is allowed (core: Look is not an
 * input of the engine). Pure; the caller maps the id to its tokens (ui/Styles.kt).
 *
 * The child's own choice (OwnLook.kt: kid-local, never sent) wins ONLY while the rules in force say
 * `look.childMayChoose`. When the parent turns that off, the stored choice is ignored here but KEPT on the
 * phone, so turning it on again brings his look back; the parent's pick shows meanwhile, live.
 */
object StyleChoice {
    const val DEFAULT: String = RulesLimits.DEFAULT_STYLE

    /**
     * [v2Set] = a `set_rules` was ever applied (RulesStore.v2Set); [rules] = the rules in force;
     * [own] = the child's own stored choice (null = none). An [own] id this app does not ship is ignored.
     */
    fun of(v2Set: Boolean, rules: Rules?, known: Set<String>, own: String? = null): String {
        if (!v2Set || rules == null) return DEFAULT
        if (rules.look.childMayChoose && own != null && RuleIds.isStyle(own) && own in known) return own
        val id = rules.look.style
        return if (RuleIds.isStyle(id) && id in known) id else DEFAULT
    }

    /**
     * From the store. Never throws: any doubt is [DEFAULT]. [own] is asked ONLY while the rules in force
     * let the child choose, so with `childMayChoose` off his stored choice is not even read.
     */
    fun read(store: RulesStore?, known: Set<String> = KNOWN, own: () -> String? = { null }): String = try {
        if (store == null) DEFAULT else {
            val v2 = store.v2Set()
            val rules = store.current()
            of(v2, rules, known, if (OwnLook.offered(v2, rules)) own() else null)
        }
    } catch (t: Throwable) {
        DEFAULT
    }

    /** The ids this kid app ships (ui/Styles.kt KidStyles.ALL; StylesTest keeps the two in step). */
    val KNOWN: Set<String> = setOf("default", "light", "clay", "plain", "crisp")
}
