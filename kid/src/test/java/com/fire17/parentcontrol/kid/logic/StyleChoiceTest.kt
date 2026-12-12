package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.RulesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which look the kid shows (StyleChoice.kt), against core's REAL RulesStore. Nothing changes until a parent picks. */
class StyleChoiceTest {
    private val day = PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE))
    private val parentA = "aaaa1111bbbb2222cccc3333" // an invented node id

    private fun store() = RulesStore(MemSlots(), PolicyStore(MemSlots()))

    private fun RulesStore.parentSets(style: String) =
        assertTrue(setRules(current().baseRev, day.copy(look = Look(style = style)), parentA, 1_800_000_000_000L, emptySet()).applied)

    @Test fun `no rules at all - default`() {
        assertEquals("default", StyleChoice.read(store()))
        assertEquals("default", StyleChoice.read(null))
    }

    @Test fun `v1-only rules (an old parent) - default`() {
        val s = store()
        val v1 = s.proposeV1(Policy(1, Mode.PARTIAL, listOf("com.example.math"), emptyList(), "", 0), parentA, 1L, emptySet())
        assertEquals(com.fire17.parentcontrol.core.V1Result.Status.APPLIED, v1.status)
        assertEquals("default", StyleChoice.read(s))
    }

    @Test fun `v2 rules that never named a style - default`() {
        val s = store()
        assertTrue(s.setRules(s.current().baseRev, day, parentA, 1L, emptySet()).applied)
        assertEquals("default", StyleChoice.read(s))
    }

    @Test fun `each shipped style is followed, an unknown id is default`() {
        val s = store()
        for (id in listOf("light", "clay", "plain", "crisp", "default")) {
            s.parentSets(id)
            assertEquals(id, StyleChoice.read(s))
        }
        s.parentSets("neon-2049") // valid on the wire, not shipped in this kid app
        assertEquals("default", StyleChoice.read(s))
    }

    @Test fun `live - the next stored rules switch the look, nothing else needed`() {
        val s = store()
        s.parentSets("clay")
        assertEquals("clay", StyleChoice.read(s))
        s.parentSets("crisp")
        assertEquals("crisp", StyleChoice.read(s))
        s.parentSets("default")
        assertEquals("default", StyleChoice.read(s))
    }

    @Test fun `unreadable store - default, never a throw`() {
        val broken = MemSlots().also { it.failRead = true }
        assertEquals("default", StyleChoice.read(RulesStore(broken, PolicyStore(broken))))
    }

    @Test fun `pure - v2Set false or null rules are default whatever the id`() {
        val r = com.fire17.parentcontrol.core.Rules(rev = 1, baseRev = 1, setBy = parentA, ts = 0, base = day.base, look = Look(style = "clay"))
        assertEquals("default", StyleChoice.of(false, r, StyleChoice.KNOWN))
        assertEquals("default", StyleChoice.of(true, null, StyleChoice.KNOWN))
        assertEquals("clay", StyleChoice.of(true, r, StyleChoice.KNOWN))
        assertEquals("default", StyleChoice.of(true, r, setOf("default")))
    }

    // ---- the child's own choice (OwnLook.kt): counts only while look.childMayChoose -------------------------

    /**
     * Every combination: (v2 rules or not) × (mayChoose on / off) × (own choice none / valid / unknown id) ×
     * (parent style default / other / unknown). Expected, written out by hand per rule:
     * not v2 → "default"; v2 + mayChoose + a valid own id → his id; otherwise the parent's id if shipped, else "default".
     */
    @Test fun `pure - the whole matrix`() {
        val parentStyles = listOf("default", "clay", "neon-2049")
        val owns = listOf<String?>(null, "crisp", "galaxy-9")
        for (v2 in listOf(true, false)) for (may in listOf(true, false)) for (own in owns) for (ps in parentStyles) {
            val r = com.fire17.parentcontrol.core.Rules(rev = 1, baseRev = 1, setBy = parentA, ts = 0, base = day.base,
                look = Look(style = ps, childMayChoose = may))
            val want = when {
                !v2 -> "default"
                may && own == "crisp" -> "crisp"
                ps == "clay" -> "clay"
                else -> "default" // "default", or a parent id this app does not ship
            }
            val label = "v2=$v2 may=$may own=$own parent=$ps"
            assertEquals(label, want, StyleChoice.of(v2, r, StyleChoice.KNOWN, own))
            assertEquals(label, "default", StyleChoice.of(v2, null, StyleChoice.KNOWN, own)) // no rules: always default
        }
    }

    @Test fun `own choice through the real store - on, off, on again restores it, live`() {
        val s = store()
        var stored: String? = "plain" // what OwnLookStore would hold: kept while the switch is off
        val own = { stored }
        fun parent(style: String, may: Boolean) =
            assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = style, childMayChoose = may)), parentA, 1_800_000_000_000L, emptySet()).applied)

        assertEquals("default", StyleChoice.read(s, own = own)) // no rules: his stored choice does nothing
        parent("clay", may = false)
        assertEquals("clay", StyleChoice.read(s, own = own)) // not allowed: the parent's pick
        parent("clay", may = true)
        assertEquals("plain", StyleChoice.read(s, own = own)) // allowed: his own wins
        stored = "light"
        assertEquals("light", StyleChoice.read(s, own = own)) // a new tap shows at once
        parent("crisp", may = false)
        assertEquals("crisp", StyleChoice.read(s, own = own)) // switched off: the parent's pick again, his kept
        parent("crisp", may = true)
        assertEquals("light", StyleChoice.read(s, own = own)) // on again: his choice is back
        stored = "neon-2049"
        assertEquals("crisp", StyleChoice.read(s, own = own)) // an id this app does not ship: ignored
        stored = null
        assertEquals("crisp", StyleChoice.read(s, own = own)) // never chose: the parent's pick
    }

    @Test fun `allowed but nothing chosen yet - exactly the parent's pick, and it follows the parent`() {
        val s = store()
        for (ps in listOf("clay", "crisp", "default", "light")) {
            assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = ps, childMayChoose = true)), parentA, 1L, emptySet()).applied)
            assertEquals(ps, StyleChoice.read(s, own = { null }))
        }
    }

    @Test fun `once he has chosen, a parent changing his pick does not change what the child sees`() {
        val s = store()
        val own = { "plain" }
        for (ps in listOf("clay", "crisp", "default", "light", "neon-2049")) {
            assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = ps, childMayChoose = true)), parentA, 1L, emptySet()).applied)
            assertEquals(ps, "plain", StyleChoice.read(s, own = own))
        }
    }

    @Test fun `while not allowed his stored choice is not even read`() {
        val s = store()
        var reads = 0
        val own = { reads++; "plain" }
        StyleChoice.read(s, own = own)
        s.parentSets("clay")
        StyleChoice.read(s, own = own)
        assertEquals(0, reads)
        assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = "clay", childMayChoose = true)), parentA, 1L, emptySet()).applied)
        assertEquals("plain", StyleChoice.read(s, own = own))
        assertEquals(1, reads)
    }

    @Test fun `a throwing own reader is default-safe`() {
        val s = store()
        assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = "clay", childMayChoose = true)), parentA, 1L, emptySet()).applied)
        assertEquals("default", StyleChoice.read(s, own = { throw java.io.IOException("disk") }))
    }
}
