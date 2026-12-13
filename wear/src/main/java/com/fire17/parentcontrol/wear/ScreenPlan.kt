package com.fire17.parentcontrol.wear

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How the watch's one screen places 1 to [Wire.MAX_BUTTONS] buttons with NO scrolling (owner, 2026-12-13: "I expected
 * to see the buttons right away"). Pure, tested (ScreenPlanTest); MainActivity draws exactly what [plan] returns.
 *
 * Layout, top to bottom, centred vertically: one short text line (the mode in force, or the last tap's outcome), then
 * the button rows from [rows]. On a ROUND screen every row's usable width is the circle's chord at the row's edge
 * farthest from the centre (minus a small inset), so nothing is clipped by the curve. If a row cannot give each of its
 * buttons [minButtonWidth], or the whole stack is taller than the screen, [Plan.fits] is false and the screen falls back
 * to the scrolling list rather than clipping (large font scales).
 *
 * Sizes are dp; text sizes scale with the font scale (sp), so heights and widths that hold text scale with it too.
 */
object ScreenPlan {
    /** Label text: 12sp, at most two lines (e.g. "לנעול עד הבוקר"). */
    const val LABEL_SP = 12f
    /** The top line: 13sp, one line. */
    const val LINE_SP = 13f
    const val GAP = 4f
    /** Kept free at the top and bottom of the screen. */
    const val EDGE = 4f
    /** Kept free between a button and the curve, on each side. */
    const val INSET = 2f
    const val MIN_TARGET = 48f

    /**
     * Buttons per row, top row first. The widest rows are in the middle of a round screen and the top line sits above
     * the first row, so a lone button goes LAST (the narrow bottom), pairs go higher up:
     * 1 → [1], 2 → [1,1] (two wide buttons), 3 → [2,1], 4 → [2,2], 5 → [2,2,1].
     */
    fun rows(n: Int): List<Int> = when (n.coerceIn(0, Wire.MAX_BUTTONS)) {
        0 -> emptyList()
        1 -> listOf(1)
        2 -> listOf(1, 1)
        3 -> listOf(2, 1)
        4 -> listOf(2, 2)
        else -> listOf(2, 2, 1)
    }

    /** Height of a button row: room for two label lines at this font scale, never under [MIN_TARGET]; a bit taller when there are few rows. */
    fun rowHeight(rowCount: Int, fontScale: Float): Float {
        val twoLines = 2 * LABEL_SP * 1.25f * fontScale + 8f
        return max(if (rowCount <= 2) 56f else MIN_TARGET, twoLines)
    }

    /** One line of the top text at this font scale. */
    fun lineHeight(fontScale: Float): Float = LINE_SP * 1.3f * fontScale

    /** The narrowest width a button may get: [MIN_TARGET], or wide enough for a two-line label word at this font scale. */
    fun minButtonWidth(fontScale: Float): Float = max(MIN_TARGET, 60f * fontScale)

    data class Plan(
        val rows: List<Int>,
        val rowHeight: Float,
        val lineHeight: Float,
        /** Top of the content block (the top line), from the screen's top. */
        val top: Float,
        /** Each row's usable width (the chord on a round screen), top row first. */
        val rowWidths: List<Float>,
        /** The width each button of a row gets. */
        val buttonWidths: List<Float>,
        val lineWidth: Float,
        val fits: Boolean,
    )

    /**
     * The width the top line must have at least: the mode word "נעול הכול" (the longest mode word, 9 characters) by the
     * per-character ESTIMATE ([CHAR_EM]), never under [minButtonWidth]. With less the line could not even show the mode.
     */
    fun minLineWidth(fontScale: Float): Float = max(minButtonWidth(fontScale), 9 * LINE_SP * CHAR_EM * fontScale)

    /** A button this wide is comfortable: once every button can have it, the block stays as close to centred as possible. */
    const val COMFORT = 76f

    fun comfortWidth(fontScale: Float): Float = COMFORT * fontScale

    /** The step of the vertical search for the block's position, dp. */
    const val SEARCH_STEP = 0.5f

    /**
     * The plan for [n] buttons on a [width]×[height] dp screen ([round]: a circle of diameter min(width, height)).
     *
     * VERTICAL POSITION (lead's rule): over every allowed top (top line at least [minLineWidth], every button at least
     * [minButtonWidth], [EDGE] margins; [SEARCH_STEP] steps): if some give every button [comfortWidth], take the one
     * closest to centred among them; otherwise maximise the NARROWEST button (ties: closest to centred). On a square
     * screen every position is equal, so it stays centred.
     */
    fun plan(n: Int, width: Float, height: Float, round: Boolean, fontScale: Float): Plan {
        val r = rows(n)
        val rowH = rowHeight(r.size, fontScale)
        val lineH = lineHeight(fontScale)
        val total = lineH + (if (r.isEmpty()) 0f else GAP + r.size * rowH + (r.size - 1) * GAP)
        val d = if (round) minOf(width, height) else height
        fun usable(y0: Float, y1: Float): Float {
            if (!round) return width - 2 * INSET
            val radius = d / 2f
            val cy = height / 2f
            val far = max(abs(y0 - cy), abs(y1 - cy))
            if (far >= radius) return 0f
            return 2f * sqrt(radius * radius - far * far) - 2 * INSET
        }
        fun layoutAt(top: Float): Triple<Float, List<Float>, List<Float>> {
            val lineW = usable(top, top + lineH)
            var y = top + lineH + GAP
            val widths = r.map { usable(y, y + rowH).also { y += rowH + GAP } }
            val per = r.zip(widths).map { (k, w) -> (w - (k - 1) * GAP) / k }
            return Triple(lineW, widths, per)
        }
        val centred = (height - total) / 2f
        val lo = (height - d) / 2f + EDGE
        val hi = (height + d) / 2f - EDGE - total
        val minBtn = minButtonWidth(fontScale)
        val minLine = minLineWidth(fontScale)
        // Every allowed position (top line wide enough, every button at least minBtn), with its narrowest button.
        val allowed = ArrayList<Pair<Float, Float>>()
        if (r.isNotEmpty() && hi >= lo) {
            var t = lo
            while (t <= hi + 1e-3f) {
                val (lineW, _, per) = layoutAt(t)
                val narrow = per.minOrNull() ?: 0f
                if (lineW >= minLine && narrow >= minBtn) allowed += t to narrow
                t += SEARCH_STEP
            }
        }
        // If some positions give every button the comfortable width: the one closest to centred among them.
        // Otherwise: the widest narrowest button (ties: closest to centred).
        val comfy = allowed.filter { it.second >= comfortWidth(fontScale) }
        val chosen = if (comfy.isNotEmpty()) comfy.minByOrNull { abs(it.first - centred) }
        else allowed.maxWithOrNull(compareBy<Pair<Float, Float>>({ it.second }, { -abs(it.first - centred) }))
        val bestTop = chosen?.first ?: centred
        val bestMin = chosen?.second ?: -1f
        val (lineW, widths, per) = layoutAt(bestTop)
        val fits = r.isNotEmpty() && bestMin > 0f && total <= d - 2 * EDGE && bestTop >= EDGE
        return Plan(r, rowH, lineH, bestTop, widths, per, lineW, fits)
    }

    /**
     * ESTIMATE (text cannot be measured in a pure test): the average width of one character of the top line, as a
     * fraction of its font size. 0.55 is a deliberately generous figure for Hebrew/Latin UI text at 13sp (Hebrew letters
     * are mostly narrower). The pictures (WatchShotsTest) are the check.
     */
    const val CHAR_EM = 0.55f

    /** Does [text] fit on one top line of width [lineWidth] at [fontScale]? (estimate, see [CHAR_EM]). */
    fun lineFits(text: String, lineWidth: Float, fontScale: Float): Boolean =
        text.length * LINE_SP * CHAR_EM * fontScale <= lineWidth

    /**
     * The normal top line: "עכשיו: <mode>" if it fits, else the mode word alone ("נעול הכול"), never ellipsized.
     * If even the word does not fit, it is still the word: the caller then lets it wrap (never cut).
     */
    fun topLine(full: String, wordOnly: String, lineWidth: Float, fontScale: Float): String =
        if (lineFits(full, lineWidth, fontScale)) full else wordOnly

    /** A tap's answer: SENT stays a short word on the top line; every other outcome is a full message over the screen. */
    fun outcomeAsMessage(outcome: String): Boolean = outcome != "SENT"

    /** How long the full message stays before the buttons come back by themselves (a tap anywhere dismisses it earlier). */
    const val MESSAGE_MS = 6_000L

    /** How long "נשלח" stays on the top line before it goes back to the mode in force (by then the new mode from the reply). */
    const val SENT_MS = 2_000L

    /** Does the outcome need clearing after a while? SENT after [SENT_MS], every other outcome after [MESSAGE_MS]. */
    fun clearAfterMs(outcome: String): Long = if (outcome == "SENT") SENT_MS else MESSAGE_MS
}
