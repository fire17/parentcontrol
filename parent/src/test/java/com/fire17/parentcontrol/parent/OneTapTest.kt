package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.KnownState
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.OneTap.Action
import com.fire17.parentcontrol.parent.logic.OneTap.Outcome
import com.fire17.parentcontrol.parent.logic.OneTap.Verdict
import com.fire17.parentcontrol.parent.logic.PendingChange
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.QuickGate
import com.fire17.parentcontrol.parent.logic.WatchWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One-tap's pure rules (OneTap.kt). The v2 paths run against the real controller in OneTapRunnerTest. */
class OneTapTest {
    private val health = Health(true, true, true, true, true, true)
    private val dad = Contact("אבא", "+972501234567")

    private fun child(mode: Mode, allow: List<String> = emptyList(), contacts: List<Contact> = emptyList(), pending: PolicyDraft? = null) =
        Child(
            id = "c1", name = "נועה", nodeId = "n".repeat(64),
            known = KnownState(Policy(4, mode, allow, contacts, "", 0), 2, health, "0.2.0"),
            pending = pending?.let { PendingChange(it, 4, 0) },
        )

    @Test fun action_names_are_parsed_strictly() {
        for (a in Action.entries) assertEquals(a, OneTap.parse(a.name))
        assertNull(OneTap.parse(null))
        assertNull(OneTap.parse(""))
        assertNull(OneTap.parse("lock_all"))
        assertNull(OneTap.parse(" FULL"))
        assertNull(OneTap.parse("OFF"))
        assertNull(OneTap.parse("FULL,LIMITED"))
    }

    @Test fun the_switch_is_off_unless_exactly_on() {
        assertTrue(OneTap.switchFrom("on"))
        assertTrue(OneTap.switchFrom("on\n"))
        for (raw in listOf(null, "", "off", "ON", "1", "true", "onn")) assertFalse("$raw", OneTap.switchFrom(raw))
    }

    @Test fun switch_off_never_applies_anything() {
        val c = child(Mode.FULL, allow = listOf("a.b"), contacts = listOf(dad))
        for (a in Action.entries + listOf<Action?>(null)) {
            assertEquals("$a", Verdict.OFF, OneTap.decide(switchOn = false, a = a, child = c, now = T0))
            assertEquals("$a", Verdict.OFF, OneTap.decide(switchOn = false, a = a, child = null, now = T0))
        }
        assertEquals(Outcome.OFF, OneTap.refused(Verdict.OFF))
    }

    @Test fun switch_on_applies_a_valid_mode_to_a_known_child() {
        val c = child(Mode.FULL, allow = listOf("a.b"), contacts = listOf(dad))
        assertEquals(Verdict.APPLY, OneTap.decide(true, Action.FULL, c, T0))
        assertEquals(Verdict.APPLY, OneTap.decide(true, Action.PARTIAL, c, T0))
        assertEquals(Verdict.APPLY, OneTap.decide(true, Action.LIMITED, c, T0))
        assertEquals(Verdict.UNKNOWN_ACTION, OneTap.decide(true, null, c, T0))
        assertEquals(Verdict.UNKNOWN_CHILD, OneTap.decide(true, Action.FULL, null, T0))
    }

    @Test fun empty_list_modes_need_the_app_exactly_like_QuickGate() {
        val c = child(Mode.FULL)
        assertEquals(Verdict.NEEDS_APP, OneTap.decide(true, Action.PARTIAL, c, T0))
        assertEquals(Verdict.NEEDS_APP, OneTap.decide(true, Action.LIMITED, c, T0))
        assertEquals(Verdict.APPLY, OneTap.decide(true, Action.FULL, c, T0))
        assertEquals(Outcome.NEEDS_APP, OneTap.refused(Verdict.NEEDS_APP))
        // The same drafts as the quick screen for an older (v1) child, with and without a pending change.
        val full = child(Mode.FULL, allow = listOf("a.b"), contacts = listOf(dad))
        val pend = child(Mode.FULL, pending = PolicyDraft(Mode.PARTIAL, listOf("x.y"), listOf(dad)))
        for (c2 in listOf(c, full, pend)) for (m in Mode.entries) assertEquals("$m", QuickGate.draftFor(c2, m), OneTap.modeDraft(c2, m))
    }

    @Test fun lock_all_and_end_need_a_rules_v2_phone() {
        // An older child's phone cannot lock everything at all (not even from the app): FAILED, nothing sent.
        val old = child(Mode.FULL, allow = listOf("a.b"), contacts = listOf(dad))
        assertEquals(Verdict.NOT_SUPPORTED, OneTap.decide(true, Action.LOCK_ALL, old, T0))
        assertEquals(Verdict.NOT_SUPPORTED, OneTap.decide(true, Action.END_LOCK, old, T0))
        assertEquals(Outcome.FAILED, OneTap.refused(Verdict.NOT_SUPPORTED))
        assertEquals(emptyList<String>(), OneTap.activeLocks(old, T0))
    }

    @Test fun buttons_default_order_and_limits() {
        assertEquals(listOf(Action.FULL, Action.LIMITED, Action.LOCK_ALL, Action.END_LOCK), OneTap.DEFAULT_BUTTONS)
        assertEquals(OneTap.DEFAULT_BUTTONS, OneTap.decodeButtons(null))
        assertEquals(OneTap.DEFAULT_BUTTONS, OneTap.decodeButtons(""))
        assertEquals(OneTap.DEFAULT_BUTTONS, OneTap.decodeButtons("NOPE,,x"))
        assertEquals(listOf(Action.LOCK_ALL, Action.FULL), OneTap.decodeButtons("LOCK_ALL,FULL"))
        assertEquals(listOf(Action.LIMITED), OneTap.decodeButtons("LIMITED,LIMITED,bad"))
        // six actions exist, five buttons fit (the widget has five slots): the first five in the stored order
        assertEquals(Action.entries.take(5), OneTap.decodeButtons(Action.entries.joinToString(",") + ",FULL"))
        assertEquals("LOCK_ALL,FULL", OneTap.encodeButtons(listOf(Action.LOCK_ALL, Action.FULL)))
        for (l in listOf(listOf(Action.END_LOCK), OneTap.DEFAULT_BUTTONS, Action.entries.take(5), listOf(Action.LOCK_MORNING, Action.END_LOCK)))
            assertEquals(l, OneTap.decodeButtons(OneTap.encodeButtons(l)))
    }

    @Test fun toggle_keeps_at_least_one_and_the_canonical_order() {
        val two = OneTap.toggle(listOf(Action.LOCK_ALL), Action.FULL)
        assertEquals(listOf(Action.FULL, Action.LOCK_ALL), two)
        assertEquals(listOf(Action.LOCK_ALL), OneTap.toggle(two, Action.FULL))
        assertEquals("the last one stays", listOf(Action.LOCK_ALL), OneTap.toggle(listOf(Action.LOCK_ALL), Action.LOCK_ALL))
        var all = listOf<Action>(Action.FULL)
        for (a in Action.entries) if (a !in all) all = OneTap.toggle(all, a)
        assertEquals("a sixth is refused, nothing else changes", Action.entries.take(5), all)
        // "until the morning" is NOT a default: it shows only when the parent ticks it
        assertFalse(Action.LOCK_MORNING in OneTap.DEFAULT_BUTTONS)
        assertEquals(listOf(Action.LOCK_ALL, Action.LOCK_MORNING), OneTap.toggle(listOf(Action.LOCK_ALL), Action.LOCK_MORNING))
    }

    @Test fun child_choice() {
        assertEquals("c1", OneTap.childFor(null, listOf("c1")))
        assertEquals("c1", OneTap.childFor("gone", listOf("c1")))
        assertNull(OneTap.childFor(null, listOf("c1", "c2")))
        assertNull(OneTap.childFor("gone", listOf("c1", "c2")))
        assertEquals("c2", OneTap.childFor("c2", listOf("c1", "c2")))
        assertNull(OneTap.childFor(null, emptyList()))
        assertNull(OneTap.childFor("c1", emptyList()))
    }

    @Test fun outcome_mapping() {
        assertEquals(Outcome.SENT, OneTap.outcome(NetResult.OK, stillWaiting = false))
        assertEquals(Outcome.SENT, OneTap.outcome(NetResult.OK, stillWaiting = true))
        assertEquals(Outcome.WAITING, OneTap.outcome(NetResult.UNREACHABLE, stillWaiting = true))
        assertEquals(Outcome.FAILED, OneTap.outcome(NetResult.UNREACHABLE, stillWaiting = false))
        assertEquals(Outcome.FAILED, OneTap.outcome(NetResult.REJECTED, stillWaiting = false))
    }

    @Test fun wire_bytes_are_exactly_the_three_items() {
        assertEquals("/pc/onetap", WatchWire.PATH_TAP)
        assertEquals(Action.LOCK_ALL, WatchWire.parseTap("LOCK_ALL".encodeToByteArray()))
        assertNull(WatchWire.parseTap(null))
        assertNull(WatchWire.parseTap(ByteArray(0)))
        assertNull(WatchWire.parseTap("LOCK_ALL|c1".encodeToByteArray()))
        assertNull(WatchWire.parseTap(ByteArray(4096) { 'A'.code.toByte() }))
        assertEquals("SENT|LIMITED", WatchWire.reply(Outcome.SENT, OneTap.Now(Mode.LIMITED, false)).decodeToString())
        assertEquals("OFF|-", WatchWire.reply(Outcome.OFF, null).decodeToString())
        assertEquals("FAILED|FULL|KID_OLD", WatchWire.reply(Outcome.FAILED, OneTap.Now(Mode.FULL, false), kidAppOld = true).decodeToString())
        assertEquals("WAITING|LOCKED", WatchWire.reply(Outcome.WAITING, OneTap.Now(Mode.FULL, true)).decodeToString())
        assertEquals("FAILED|CUSTOM", WatchWire.reply(Outcome.FAILED, OneTap.Now(null, false)).decodeToString())
        assertEquals("1|FULL,LIMITED,LOCK_ALL,END_LOCK|FULL", WatchWire.state(true, OneTap.DEFAULT_BUTTONS, OneTap.Now(Mode.FULL, false)))
        // Off: nothing but "off" (no buttons, no mode).
        assertEquals("0||-", WatchWire.state(false, OneTap.DEFAULT_BUTTONS, OneTap.Now(Mode.FULL, false)))
        // No name, id or number of the child can appear: every part is an enum name or a fixed word.
        val c = child(Mode.LIMITED, contacts = listOf(dad))
        val s = WatchWire.state(true, Action.entries.takeLast(5), OneTap.now(c, T0))
        for (secret in listOf(c.name, c.id, c.nodeId, dad.number, dad.name)) assertFalse(s.contains(secret))
        assertTrue(Regex("[01]\\|[A-Z_,]*\\|[A-Z-]+").matches(s))
    }

    @Test fun now_line_for_an_older_child() {
        assertEquals(OneTap.Now(Mode.PARTIAL, false), OneTap.now(child(Mode.PARTIAL), T0))
        assertNull(OneTap.now(null, T0))
        assertNull(OneTap.now(Child(id = "c2", name = "", nodeId = "n".repeat(64)), T0))
    }

    @Test fun every_action_name_fits_the_watch_tap_payload() {
        for (a in Action.entries) {
            assertTrue("${a.name} ≤ 16 bytes", a.name.encodeToByteArray().size <= 16)
            assertEquals(a, WatchWire.parseTap(a.name.encodeToByteArray()))
        }
        assertEquals(Action.LOCK_MORNING, WatchWire.parseTap("LOCK_MORNING".encodeToByteArray()))
    }
}
