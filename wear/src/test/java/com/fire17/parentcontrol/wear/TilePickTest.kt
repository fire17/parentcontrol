package com.fire17.parentcontrol.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TilePickTest {
    private fun on(vararg b: String, now: String = "FULL") = Wire.State(true, b.toList(), now)
    private val off = Wire.State(false, emptyList(), "-")

    @Test fun off_or_unknown_shows_no_button_on_any_tile() {
        for (s in listOf(null, off)) {
            assertEquals(emptyList<String>(), TilePick.oneTap(s))
            assertEquals(emptyList<String>(), TilePick.modes(s))
            assertNull(TilePick.lock(s, "FULL"))
            assertNull(TilePick.lock(s, "LOCKED"))
        }
    }

    @Test fun the_one_tap_tile_keeps_the_first_three_chosen_buttons_in_the_parents_order() {
        assertEquals(listOf("LOCK_ALL", "FULL", "LIMITED"), TilePick.oneTap(on("LOCK_ALL", "FULL", "LIMITED", "END_LOCK")))
    }

    @Test fun the_mode_tile_shows_only_chosen_modes_in_the_fixed_order() {
        assertEquals(listOf("FULL", "LIMITED"), TilePick.modes(on("LIMITED", "LOCK_ALL", "FULL", "END_LOCK")))
        assertEquals(listOf("FULL", "PARTIAL", "LIMITED"), TilePick.modes(on("PARTIAL", "LIMITED", "FULL")))
    }

    @Test fun a_mode_the_parent_left_out_is_never_offered() {
        assertEquals(emptyList<String>(), TilePick.modes(on("LOCK_ALL", "END_LOCK")))
        assertEquals(false, "PARTIAL" in TilePick.modes(on("FULL", "LIMITED", "LOCK_ALL")))
    }

    @Test fun only_a_mode_in_force_is_marked() {
        assertEquals("LIMITED", TilePick.marked("LIMITED"))
        for (n in listOf("LOCKED", "CUSTOM", "-", null)) assertNull(TilePick.marked(n))
    }

    @Test fun the_lock_tile_locks_when_not_locked_and_ends_the_lock_when_locked() {
        val s = on("LOCK_ALL", "END_LOCK")
        assertEquals("LOCK_ALL", TilePick.lock(s, "FULL"))
        assertEquals("LOCK_ALL", TilePick.lock(s, "CUSTOM"))
        assertEquals("LOCK_ALL", TilePick.lock(s, "-"))
        assertEquals("END_LOCK", TilePick.lock(s, "LOCKED"))
    }

    @Test fun the_lock_tile_offers_nothing_the_parent_did_not_choose() {
        assertNull(TilePick.lock(on("FULL", "END_LOCK"), "FULL"))      // lock not chosen
        assertNull(TilePick.lock(on("FULL", "LOCK_ALL"), "LOCKED"))    // end-lock not chosen
    }

    @Test fun the_state_line_is_parsed_strictly() {
        assertEquals(Wire.State(true, listOf("FULL", "LOCK_ALL"), "LIMITED"), Wire.parseState("1|FULL,LOCK_ALL|LIMITED"))
        assertEquals(Wire.State(false, emptyList(), "-"), Wire.parseState("0||-"))
        for (bad in listOf(null, "", "1|FULL", "2|FULL|FULL", "1|FULL|NOPE", "1|FULL|FULL|x")) assertNull(Wire.parseState(bad))
    }

    @Test fun the_morning_tile_shows_only_when_chosen_and_ends_the_lock_while_locked() {
        assertNull(TilePick.morning(on("FULL", "LOCK_ALL", "END_LOCK"), "FULL"))           // not chosen: nothing
        assertEquals("LOCK_MORNING", TilePick.morning(on("LOCK_MORNING"), "FULL"))
        assertEquals("LOCK_MORNING", TilePick.morning(on("LOCK_MORNING", "END_LOCK"), "CUSTOM"))
        assertEquals("END_LOCK", TilePick.morning(on("LOCK_MORNING", "END_LOCK"), "LOCKED"))
        assertNull("end-lock not chosen", TilePick.morning(on("LOCK_MORNING"), "LOCKED"))
        assertNull(TilePick.morning(off, "FULL"))
        assertNull(TilePick.morning(null, "FULL"))
    }

    @Test fun the_watch_knows_the_new_action_and_it_is_not_a_default() {
        assertEquals(Wire.State(true, listOf("LOCK_MORNING", "END_LOCK"), "FULL"), Wire.parseState("1|LOCK_MORNING,END_LOCK|FULL"))
        assertEquals(false, "LOCK_MORNING" in Wire.DEFAULT_BUTTONS)
    }
}
