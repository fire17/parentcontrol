package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.PassiveRules

/**
 * Parent v2: save the parents' numbers ONLY (Settings › child › "מספרי ההורים"). The mode, the normal day,
 * the week and the looks stay exactly as they are.
 *
 * Why not `applyChange(base.withContacts(…))`: for a rules-v2 child, [ParentController.applyChange] rebuilds the
 * normal day from a preset ([RulesPresets.apply]) of the v1 PROJECTION of that day. A day that matches no preset
 * would be rewritten (e.g. every other app open with one card locked projects to FULL, and FULL opens that card).
 * So a v2 child gets a passive edit that changes `contacts` alone, through the usual compare-and-set.
 */
object NumbersSave {
    /** The passive rules with only [contacts] changed, on top of a waiting edit if any. Null = not a v2 child. */
    fun v2Draft(c: Child, contacts: List<Contact>): PassiveRules? =
        c.v2.takeIf { it.isV2 }?.editBase()?.copy(contacts = contacts)

    suspend fun save(controller: ParentController, id: String, contacts: List<Contact>): NetResult {
        val c = controller.vault.value.child(id) ?: return NetResult.NO_CHILD
        v2Draft(c, contacts)?.let { return controller.applyRules(id, it, c.v2.editFrom()) }
        val base = c.editBase() ?: return NetResult.NO_CHILD
        return controller.applyChange(id, base.withContacts(contacts))
    }
}
