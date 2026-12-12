package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.ContactBadge
import org.junit.Assert.assertEquals
import org.junit.Test

class PolishTest {

    private fun badges(vararg names: String): List<String> = names.indices.map { ContactBadge.of(names.toList(), it) }

    // ------------------------------------------------------------ contacts badge

    @Test fun different_first_letters_keep_one_letter() {
        assertEquals(listOf("א", "ד"), badges("אמא", "דנה"))
        assertEquals(listOf("M", "D"), badges("Mom", "Dad"))
        assertEquals(listOf("א"), badges("אמא"))
    }

    @Test fun same_first_letter_shows_two_letters() {
        assertEquals(listOf("אמ", "אב"), badges("אמא", "אבא"))
        // Latin compares without case, and keeps the name's own case.
        assertEquals(listOf("Mo", "mi"), badges("Mom", "mia"))
    }

    @Test fun same_two_letters_or_identical_names_show_the_position() {
        assertEquals(listOf("1", "2"), badges("אמא", "אמא"))
        assertEquals(listOf("1", "2"), badges("סבתא רחל", "סבתא שרה"))
        assertEquals(listOf("1", "2"), badges("Mom", "mom"))
    }

    @Test fun one_letter_names() {
        assertEquals(listOf("א", "אב"), badges("א", "אבא"))
        assertEquals(listOf("1", "2"), badges("א", "א"))
        assertEquals(listOf("א", "אב", "אג"), badges("א", "אב", "אג"))
    }

    @Test fun empty_or_letterless_names_show_the_position() {
        assertEquals(listOf("1", "א"), badges("", "אבא"))
        assertEquals(listOf("1", "2"), badges("  ", "--"))
    }

    @Test fun spaces_and_marks_before_the_name_are_skipped() {
        assertEquals(listOf("אמ", "אב"), badges("  אמא", "\"אבא\""))
    }

    @Test fun digits_are_not_letters_so_a_badge_never_looks_like_a_position() {
        assertEquals(listOf("1", "2", "3"), badges("אמא", "אמא", "2"))
        assertEquals(listOf("א", "2"), badges("אמא", "050"))
    }

    @Test fun mixed_hebrew_and_latin() {
        assertEquals(listOf("א", "D"), badges("אמא", "Dad"))
    }

    @Test fun badges_in_the_list_are_all_different() {
        val lists = listOf(
            listOf("אמא", "אבא"), listOf("אמא", "אמא", "אבא"), listOf("א", "אב", "אבא"), listOf("", "", "אמא"),
            listOf("Mom", "Dad", "mom"), listOf("סבתא", "סבא", "סבתא"), listOf("אמא", "אמא", "2"),
        )
        for (l in lists) {
            val b = l.indices.map { ContactBadge.of(l, it) }
            assertEquals("$l -> $b", b.size, b.toSet().size)
        }
    }
}
