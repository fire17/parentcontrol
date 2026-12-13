package com.fire17.parentcontrol.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/** The no-scroll watch screen's arrangement (ScreenPlan): rows, sizes, nothing clipped by the round edge. */
class ScreenPlanTest {

    @Test fun rowsFor1To5Buttons() {
        assertEquals(listOf(1), ScreenPlan.rows(1))
        assertEquals(listOf(1, 1), ScreenPlan.rows(2))
        assertEquals(listOf(2, 1), ScreenPlan.rows(3))
        assertEquals(listOf(2, 2), ScreenPlan.rows(4))
        assertEquals(listOf(2, 2, 1), ScreenPlan.rows(5))
        assertEquals(emptyList<Int>(), ScreenPlan.rows(0))
        assertEquals("never more than MAX_BUTTONS", listOf(2, 2, 1), ScreenPlan.rows(9))
        for (n in 1..Wire.MAX_BUTTONS) assertEquals("every button has a place", n, ScreenPlan.rows(n).sum())
    }

    @Test fun oneToFiveButtonsFitWithoutScrollingOnSmallAndLargeRoundWatches() {
        for (d in listOf(192f, 225f)) for (n in 1..Wire.MAX_BUTTONS) {
            val p = ScreenPlan.plan(n, d, d, round = true, fontScale = 1f)
            assertTrue("$n buttons on ${d}dp at the default font size", p.fits)
        }
    }

    @Test fun everyTouchTargetIsAtLeast48dpBothWays() {
        for (d in listOf(192f, 225f)) for (fs in listOf(1f, 1.15f, 1.3f)) for (n in 1..Wire.MAX_BUTTONS) {
            val p = ScreenPlan.plan(n, d, d, true, fs)
            if (!p.fits) continue
            assertTrue("$n@$d fs=$fs height ${p.rowHeight}", p.rowHeight >= 48f)
            for (w in p.buttonWidths) assertTrue("$n@$d fs=$fs width $w", w >= 48f)
        }
    }

    @Test fun nothingReachesTheRoundEdge() {
        // Every corner of every button rectangle lies inside the circle (the row width is the chord at its outer edge).
        for (d in listOf(192f, 225f)) for (n in 1..Wire.MAX_BUTTONS) {
            val p = ScreenPlan.plan(n, d, d, true, 1f)
            val r = d / 2f
            var y = p.top + p.lineHeight + ScreenPlan.GAP
            p.rows.forEachIndexed { i, k ->
                val total = k * p.buttonWidths[i] + (k - 1) * ScreenPlan.GAP
                val x = total / 2f
                for (yy in listOf(y, y + p.rowHeight)) {
                    val dy = abs(yy - d / 2f)
                    assertTrue("$n@$d row $i corner outside the circle", sqrt(x * x + dy * dy) <= r + 0.01f)
                }
                y += p.rowHeight + ScreenPlan.GAP
            }
            // and the whole block stays inside the screen with an edge
            assertTrue(p.top >= ScreenPlan.EDGE)
        }
    }

    @Test fun twoLineLabelsHaveRoom() {
        // the row is tall enough for two label lines at the font scale, so "לנעול עד הבוקר" is never cut to one line
        for (fs in listOf(1f, 1.15f, 1.3f)) {
            val p = ScreenPlan.plan(5, 225f, 225f, true, fs)
            assertTrue(p.rowHeight >= 2 * ScreenPlan.LABEL_SP * 1.2f * fs)
        }
    }

    @Test fun aVeryLargeFontFallsBackToScrollingInsteadOfClipping() {
        // 192dp watch, largest font: 4 and 5 buttons do not fit → the screen scrolls (fits = false), never clips
        assertFalse(ScreenPlan.plan(5, 192f, 192f, true, 1.3f).fits)
        assertFalse(ScreenPlan.plan(4, 192f, 192f, true, 1.3f).fits)
        assertFalse(ScreenPlan.plan(5, 192f, 192f, true, 2f).fits)
        // the big watch still fits them at 1.3
        assertTrue(ScreenPlan.plan(5, 225f, 225f, true, 1.3f).fits)
        // no buttons at all is not a button layout (the screen shows its message instead)
        assertFalse(ScreenPlan.plan(0, 192f, 192f, true, 1f).fits)
    }

    @Test fun aSquareScreenUsesTheFullWidth() {
        val p = ScreenPlan.plan(4, 192f, 192f, round = false, fontScale = 1f)
        assertTrue(p.fits)
        assertEquals(192f - 2 * ScreenPlan.INSET, p.rowWidths.first(), 0.01f)
    }

    // ---- the top line is never cut (ESTIMATE: ScreenPlan.CHAR_EM per character; the pictures are the check)

    @Test fun theTopLineFallsBackToTheModeWordWhenTheFullLineDoesNotFit() {
        val full = "עכשיו: נעול הכול"   // 16 characters
        val word = "נעול הכול"          // 9 characters
        val small5 = ScreenPlan.plan(5, 192f, 192f, true, 1f)
        assertEquals("5 buttons on 192dp: the narrow top chord takes the word alone", word, ScreenPlan.topLine(full, word, small5.lineWidth, 1f))
        assertTrue("and the word fits there (estimate)", ScreenPlan.lineFits(word, small5.lineWidth, 1f))
        val big3 = ScreenPlan.plan(3, 225f, 225f, true, 1f)
        assertEquals("plenty of room: the full line", full, ScreenPlan.topLine(full, word, big3.lineWidth, 1f))
        // every mode word fits the narrowest top line we lay out at the default font size
        for (w in listOf("מלא", "חלקי", "מוגבל", "נעול הכול", "מותאם", "לא ידוע")) assertTrue(w, ScreenPlan.lineFits(w, small5.lineWidth, 1f))
    }

    @Test fun onlySentStaysOnTheTopLineEveryOtherOutcomeIsAFullMessage() {
        assertFalse(ScreenPlan.outcomeAsMessage("SENT"))
        for (o in listOf("WAITING", "FAILED", "NEEDS_APP", "OFF", "UNREACHABLE", "KID_OLD")) assertTrue(o, ScreenPlan.outcomeAsMessage(o))
        for (o in PhoneLink.Outcome.entries) assertEquals(o.name, o != PhoneLink.Outcome.SENT, ScreenPlan.outcomeAsMessage(o.name))
        assertEquals(6_000L, ScreenPlan.MESSAGE_MS)
    }

    @Test fun theLongFailureTextsWouldNotFitTheTopLineWhichIsWhyTheyAreAMessage() {
        val small5 = ScreenPlan.plan(5, 192f, 192f, true, 1f)
        for (t in listOf("ממתין לטלפון של הילד", "הטלפון לא זמין. לא נשלח", "צריך לפתוח את האפליקציה בטלפון", "דרושה גרסה חדשה של אפליקציית הילד"))
            assertFalse(t, ScreenPlan.lineFits(t, small5.lineWidth, 1f))
    }
}
