package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Privacy
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.RulesEdit
import com.fire17.parentcontrol.parent.logic.RulesPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The "apps and time" editor and the presets, as pure functions. */
class RulesEditTest {
    private val yt = "com.example.video"
    private val base = PassiveRules(base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard("com.example.math", Access.OPEN))))

    @Test fun a_new_timer_opens_the_app_and_resets_at_midnight_by_default(): Unit = run {
        val d = RulesEdit.setMinutes(base, yt, 45)
        val c = d.base.card(yt)!!
        assertEquals(Access.OPEN, c.access); assertEquals(45, c.minutes); assertEquals(0, c.resetAt) // Q4
        // "only when a parent resets it", then no limit at all
        assertNull(RulesEdit.setResetAt(d, yt, null).base.card(yt)!!.resetAt)
        val none = RulesEdit.setMinutes(d, yt, null).base.card(yt)!!
        assertNull(none.minutes); assertNull(none.resetAt)
    }

    @Test fun locking_keeps_the_timer_and_no_card_is_made_when_nothing_differs(): Unit = run {
        val d = RulesEdit.setAccess(RulesEdit.setMinutes(base, yt, 30), yt, Access.LOCKED)
        assertEquals(Access.LOCKED, d.base.card(yt)!!.access); assertEquals(30, d.base.card(yt)!!.minutes)
        assertEquals(base, RulesEdit.setAccess(base, "com.example.books", Access.LOCKED)) // others is already LOCKED
    }

    @Test fun unsaved_changes_are_counted_per_app_and_for_every_other_app(): Unit = run {
        var d = RulesEdit.setMinutes(base, yt, 30)
        d = RulesEdit.setOthers(d, Access.OPEN)
        assertEquals(2, RulesEdit.changeCount(base, d))
        val rows = RulesEdit.rows(listOf(AppInfo(yt, "סרטונים"), AppInfo("com.example.books", "ספריה")), base, d, "")
        assertTrue(rows.first { it.pkg == yt }.changed)
        // ספריה has no card: it follows "every other app", which is now OPEN in the draft.
        val books = rows.first { it.pkg == "com.example.books" }
        assertTrue(books.followsOthers); assertEquals(Access.OPEN, books.access); assertTrue(books.changed)
        assertEquals(0, RulesEdit.changeCount(base, base))
    }

    @Test fun presets_write_the_normal_day_and_keep_timers(): Unit = run {
        val timed = RulesEdit.setMinutes(base, yt, 45)
        val lim = RulesPresets.apply(timed, PolicyDraft(Mode.LIMITED, emptyList(), emptyList()))
        assertEquals(Mode.LIMITED, RulesPresets.matching(lim)); assertEquals(45, lim.base.card(yt)!!.minutes)
        val full = RulesPresets.apply(lim, PolicyDraft(Mode.FULL, emptyList(), emptyList()))
        assertEquals(Mode.FULL, RulesPresets.matching(full))
        val part = RulesPresets.apply(full, PolicyDraft(Mode.PARTIAL, listOf(yt, "com.example.new"), emptyList()))
        assertEquals(Access.OPEN, part.base.card(yt)!!.access); assertEquals(Access.LOCKED, part.base.card("com.example.math")!!.access)
        assertEquals(Access.OPEN, part.base.card("com.example.new")!!.access)
        assertEquals(Mode.PARTIAL, RulesPresets.matching(part))
        assertFalse(RulesPresets.matching(part) == Mode.FULL)
    }

    /**
     * §9 honesty, checked on the words: no parent-facing string talks about time used or time left.
     * The only time words allowed are the limit the parent set and "counted on the child's phone".
     */
    @Test fun no_string_suggests_the_parent_sees_usage() {
        val res = listOf("src/main/res/values/strings_rules.xml", "src/main/res/values-en/strings_rules.xml").map { File(it) }.filter { it.exists() }
        assertEquals(2, res.size)
        val bad = listOf("נשאר", "נותר", "כמה השתמש", "how much was used", "used today", "left today", "time left", "minutes left", "remaining", "usage")
        for (f in res) {
            val text = f.readText().lowercase()
            for (b in bad) assertFalse("${f.name} contains \"$b\"", text.contains(b.lowercase()))
        }
        // And the wire: nothing the kid may send names usage.
        // (health.usageAccess is the v1 permission bit "usage access granted", not usage; it is excluded by name.)
        assertTrue(Privacy.REPLY_FIELD_PATHS.filter { it != "health.usageAccess" }
            .none { it.contains("used", true) || it.contains("left", true) || it.contains("usage", true) || it.contains("minutesLeft", true) })
    }
}

class ClockNoteTest {
    private fun rules(timer: Boolean = false): com.fire17.parentcontrol.core.Rules {
        val r = com.fire17.parentcontrol.core.RulesMigration.migrate(
            com.fire17.parentcontrol.core.Policy(1, com.fire17.parentcontrol.core.Mode.FULL, emptyList(), emptyList(), "", 1),
        )
        if (!timer) return r
        val card = com.fire17.parentcontrol.core.AppCard(pkg = "com.example.video", access = com.fire17.parentcontrol.core.Access.OPEN, minutes = 45, resetAt = 0)
        return r.copy(base = r.base.copy(apps = listOf(card)))
    }

    @org.junit.Test fun `no note when the clock is verified`() {
        org.junit.Assert.assertFalse(com.fire17.parentcontrol.parent.logic.ClockNote.show(true, rules(timer = true)))
    }

    @org.junit.Test fun `no note when nothing depends on time`() {
        org.junit.Assert.assertFalse(com.fire17.parentcontrol.parent.logic.ClockNote.show(false, rules()))
    }

    @org.junit.Test fun `a note when a timer exists and the clock is not verified`() {
        org.junit.Assert.assertTrue(com.fire17.parentcontrol.parent.logic.ClockNote.show(false, rules(timer = true)))
    }
}
