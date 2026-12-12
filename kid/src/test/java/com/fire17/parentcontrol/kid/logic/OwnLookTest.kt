package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.Request
import com.fire17.parentcontrol.core.RulesRequest
import com.fire17.parentcontrol.core.RulesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The child's own look (OwnLook.kt, StyleChoice own input). Offered only while `look.childMayChoose`; stored in its
 * OWN directory on the kid phone; never in any reply of core's REAL KidSession; never an input of what is allowed.
 */
class OwnLookTest {
    private val day = PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE))

    @Test fun `offered only while the rules a parent set say the child may choose`() {
        val s = RulesStore(MemSlots(), PolicyStore(MemSlots()))
        assertFalse(OwnLook.offered(s)) // no rules at all (every phone today)
        assertFalse(OwnLook.offered(null))
        assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = "clay")), PARENT_A, 1L, emptySet()).applied)
        assertFalse(OwnLook.offered(s)) // v2 rules, childMayChoose false (the default)
        assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = "clay", childMayChoose = true)), PARENT_A, 2L, emptySet()).applied)
        assertTrue(OwnLook.offered(s))
        assertTrue(s.setRules(s.current().baseRev, day.copy(look = Look(style = "clay", childMayChoose = false)), PARENT_A, 3L, emptySet()).applied)
        assertFalse(OwnLook.offered(s)) // the parent turned it off: gone at once
        val broken = MemSlots().also { it.failRead = true }
        assertFalse(OwnLook.offered(RulesStore(broken, PolicyStore(broken)))) // unreadable: not offered, never a throw
    }

    @Test fun `only a shipped id is ever stored, and a stored text is read back as a valid id or nothing`() {
        for (id in StyleChoice.KNOWN) assertEquals(id, OwnLook.encode(id))
        for (id in listOf("neon-2049", "", "DEFAULT", "light ", "../x")) assertNull(id, OwnLook.encode(id))
        assertEquals("clay", OwnLook.decode("clay"))
        assertEquals("neon-2049", OwnLook.decode("neon-2049")) // a valid id this app does not ship: StyleChoice ignores it
        for (t in listOf(null, "", "   ", "Not An Id!", "x".repeat(200))) assertNull(t, OwnLook.decode(t))
    }

    @Test fun `its own directory and key, apart from everything the session reads`() {
        assertEquals("ownlook", OwnLook.DIR)
        assertTrue(OwnLook.DIR != "pcontrol") // Kid.kt: the session's stores live in filesDir/pcontrol
        FileKv(tempDir()).write(OwnLook.KEY, "clay") // a valid FileKv key
    }

    /** A kid phone as Kid.kt wires it (stores in filesDir/pcontrol), plus the child's own look in filesDir/ownlook. */
    private class Phone {
        val files = tempDir()
        val kv = FileKv(File(files, "pcontrol"))
        val own = FileKv(File(files, OwnLook.DIR))
        val policies = PolicyStore(KvPolicyStorage(kv))
        val store = RulesStore(KvRulesStorage(kv), policies)
        val parents = KvParentStore(kv).also { it.pin(PinnedParent(PARENT_A, "אבא", 1)) }
        val session = KidSession(policies, parents, KvPairingCodeStore(kv), TestCatalogue(), TestDevice(), TestClock(), rules = store)
    }

    @Test fun `the child's choice is never sent - no reply carries it and the parent cannot see it`() {
        val p = Phone()
        assertTrue(p.store.setRules(p.store.current().baseRev, day.copy(look = Look(style = "light", childMayChoose = true)), PARENT_A, 1L, emptySet()).applied)
        // He chooses "crisp" (a look the parent did NOT pick) on his phone.
        p.own.write(OwnLook.KEY, OwnLook.encode("crisp")!!)
        assertEquals("crisp", StyleChoice.read(p.store, own = { OwnLook.decode(p.own.read(OwnLook.KEY)) }))
        // Every reply the parent can get: no "crisp" anywhere, and the rules still say the parent's "light".
        val replies = listOf(
            p.session.handle(PARENT_A, Request.State).reply,
            p.session.handle(PARENT_A, RulesRequest.RulesState(1_796_200_000_000L)).reply,
        )
        for (r in replies) {
            val text = r.toJson().toString()
            assertFalse(text, text.contains("crisp"))
            assertFalse(text, text.contains(OwnLook.KEY))
        }
        val state = replies[1] as Reply.RulesState
        assertEquals("light", state.rules.look.style)
        assertTrue(state.rules.look.childMayChoose)
        // Nothing of his was written where the session reads: the "pcontrol" files never hold it.
        for (f in File(p.files, "pcontrol").listFiles().orEmpty()) assertFalse(f.name, f.readText().contains("crisp"))
    }

    @Test fun `the look never changes what is allowed`() {
        val p = Phone()
        assertTrue(p.store.setRules(p.store.current().baseRev, day.copy(look = Look(style = "light", childMayChoose = true)), PARENT_A, 1L, emptySet()).applied)
        val before = p.store.current()
        for (id in StyleChoice.KNOWN) {
            p.own.write(OwnLook.KEY, id)
            assertEquals(before, p.store.current()) // the rules in force (the only input of the engine) are untouched
        }
    }

    @Test fun `no reader of the child's choice outside the style code`() {
        val root = File("src/main/java")
        assertTrue("run from the kid module", root.isDirectory)
        val allowed = setOf("OwnLook.kt", "StyleChoice.kt", "StyleChooserUi.kt", "Styles.kt", "Launcher.kt", "BlockCover.kt")
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val t = f.readText()
            if (t.contains("OwnLookStore") || t.contains("OwnLook.") || t.contains("lookInForce(")) assertTrue(f.name, f.name in allowed)
        }
    }
}
