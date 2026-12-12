package com.fire17.parentcontrol.kid.logic

import kotlin.math.floor

/*
 * The kid home screen as a launcher: pages of a fixed grid, a dock, and our own four widgets.
 *
 * LOOKS ONLY. This layout is stored on the phone under its own key and is never sent to the parent.
 * It never decides what the child can do: which apps exist on screen is decided by HomeGrid.visible
 * every time ([forDisplay] drops anything not in that list), so a stored layout can only arrange
 * apps the policy already allows. Pure JVM, unit-tested (LauncherLayoutTest).
 *
 * Coordinates are LOGICAL: col 0 is the START side (the right edge in Hebrew), page 0 is the first
 * page. The UI mirrors them; nothing here knows about left/right except [LauncherGeometry].
 */

/** Our own widgets (no AppWidgetHost). [w]×[h] is the span in grid cells. */
enum class WidgetKind(val code: String, val w: Int, val h: Int) {
    MODE("mode", 4, 1),
    CLOCK("clock", 2, 2),
    /** One per parent contact: [WidgetId.arg] is the contact's index in the policy. */
    CALL("call", 4, 1),
    /** The SMALL emergency widget (the owner's choice). Emergency is also in the long-press menu, always. */
    EMERGENCY("sos", 2, 1);

    companion object {
        fun of(code: String): WidgetKind? = entries.firstOrNull { it.code == code }
    }
}

data class WidgetId(val kind: WidgetKind, val arg: Int = 0)

sealed interface Placed {
    val page: Int
    val col: Int
    val row: Int
    val w: Int
    val h: Int

    fun covers(p: Int, c: Int, r: Int): Boolean = p == page && c >= col && c < col + w && r >= row && r < row + h
}

data class AppAt(val pkg: String, override val page: Int, override val col: Int, override val row: Int) : Placed {
    override val w: Int get() = 1
    override val h: Int get() = 1
}

data class WidgetAt(val id: WidgetId, override val page: Int, override val col: Int, override val row: Int) : Placed {
    override val w: Int get() = id.kind.w
    override val h: Int get() = id.kind.h
}

/** Where a dragged app is dropped. */
sealed interface DropTarget {
    data class Cell(val page: Int, val col: Int, val row: Int) : DropTarget
    data class Dock(val slot: Int) : DropTarget
}

data class LauncherLayout(
    val pages: Int,
    val items: List<Placed>,
    /** Exactly [DOCK_SLOTS] entries, null = empty slot. Index 0 = start side. */
    val dock: List<String?>,
) {
    val apps: List<AppAt> get() = items.filterIsInstance<AppAt>()
    val widgets: List<WidgetAt> get() = items.filterIsInstance<WidgetAt>()

    fun at(page: Int, col: Int, row: Int): Placed? = items.firstOrNull { it.covers(page, col, row) }

    fun has(id: WidgetId): Boolean = widgets.any { it.id == id }

    fun hasApp(pkg: String): Boolean = dock.contains(pkg) || apps.any { it.pkg == pkg }

    fun pageIsEmpty(page: Int): Boolean = items.none { it.page == page }

    /** Does a w×h block fit at (page, col, row), ignoring [ignore] (the item being moved)? */
    fun fits(page: Int, col: Int, row: Int, w: Int, h: Int, ignore: Placed? = null): Boolean {
        if (page !in 0 until pages || col < 0 || row < 0 || col + w > COLS || row + h > ROWS) return false
        return items.none { o ->
            o !== ignore && o.page == page &&
                col < o.col + o.w && o.col < col + w && row < o.row + o.h && o.row < row + h
        }
    }

    /** First free w×h spot, page by page, row by row, start side first. Null if every page is full. */
    fun firstFree(w: Int, h: Int): DropTarget.Cell? {
        for (p in 0 until pages) for (r in 0..ROWS - h) for (c in 0..COLS - w) {
            if (fits(p, c, r, w, h)) return DropTarget.Cell(p, c, r)
        }
        return null
    }

    /** First free spot, adding pages (up to [MAX_PAGES]) when needed. Null only if everything is full. */
    private fun place(w: Int, h: Int): Pair<LauncherLayout, DropTarget.Cell>? {
        var l = this
        while (true) {
            l.firstFree(w, h)?.let { return l to it }
            if (l.pages >= MAX_PAGES) return null
            l = l.copy(pages = l.pages + 1)
        }
    }

    // ---- apps ----------------------------------------------------------------------------------

    /**
     * What is drawn now: apps not in [visible] removed (grid and dock), duplicates removed, and every
     * visible app that has no place yet put in the first free cell (in [visible] order). Apps listed in
     * [dockFirst] (e.g. the phone app) take a free dock slot instead, if there is one.
     */
    fun forDisplay(visible: List<String>, dockFirst: Collection<String> = emptyList()): LauncherLayout {
        val allowed = visible.toSet()
        val seen = HashSet<String>()
        val dock = dock.map { p -> p?.takeIf { it in allowed && seen.add(it) } }.toMutableList()
        val kept = items.filter { it !is AppAt || (it.pkg in allowed && seen.add(it.pkg)) }
        var l = copy(items = kept, dock = dock)
        for (pkg in visible.distinct()) {
            if (pkg in seen) continue
            seen += pkg
            val free = l.dock.indexOfFirst { it == null }
            if (pkg in dockFirst && free >= 0) {
                l = l.copy(dock = l.dock.toMutableList().also { it[free] = pkg })
                continue
            }
            val (grown, cell) = l.place(1, 1) ?: break // every page full: the rest stay off screen
            l = grown.copy(items = grown.items + AppAt(pkg, cell.page, cell.col, cell.row))
        }
        return l
    }

    /**
     * What is stored after a change made on [this] display layout: the display layout, plus apps from
     * [previous] that are only HIDDEN now (still installed, not visible in this mode) and whose old
     * place is still free, so switching modes back and forth keeps the child's arrangement.
     * [installed] null = unknown (the app list has not loaded yet): every hidden app is kept.
     */
    fun keepHidden(previous: LauncherLayout, installed: Set<String>?): LauncherLayout {
        fun keep(pkg: String) = !hasApp(pkg) && (installed == null || pkg in installed)
        val dock = dock.toMutableList()
        previous.dock.forEachIndexed { i, p ->
            if (p != null && keep(p) && dock[i] == null) dock[i] = p
        }
        var l = copy(dock = dock)
        for (a in previous.apps) {
            if (keep(a.pkg) && !l.hasApp(a.pkg) && l.fits(a.page, a.col, a.row, 1, 1)) l = l.copy(items = l.items + a)
        }
        return l
    }

    /**
     * Move an app to a grid cell or a dock slot. An app already there swaps into the moved app's old
     * place; a widget there refuses the move (unchanged). Unknown app or bad target: unchanged.
     */
    fun moveApp(pkg: String, to: DropTarget): LauncherLayout {
        val fromGrid = apps.firstOrNull { it.pkg == pkg }
        val fromDock = dock.indexOf(pkg)
        if (fromGrid == null && fromDock < 0) return this
        val displaced: String? = when (to) {
            is DropTarget.Cell -> {
                if (to.page !in 0 until pages || to.col !in 0 until COLS || to.row !in 0 until ROWS) return this
                when (val o = at(to.page, to.col, to.row)) {
                    null -> null
                    is WidgetAt -> return this
                    is AppAt -> if (o.pkg == pkg) return this else o.pkg
                }
            }
            is DropTarget.Dock -> {
                if (to.slot !in 0 until DOCK_SLOTS) return this
                dock[to.slot].also { if (it == pkg) return this }
            }
        }
        val items = items.filterNot { it is AppAt && (it.pkg == pkg || it.pkg == displaced) }.toMutableList()
        val dock = dock.map { if (it == pkg || it == displaced) null else it }.toMutableList()
        when (to) {
            is DropTarget.Cell -> items += AppAt(pkg, to.page, to.col, to.row)
            is DropTarget.Dock -> dock[to.slot] = pkg
        }
        if (displaced != null) {
            if (fromGrid != null) items += AppAt(displaced, fromGrid.page, fromGrid.col, fromGrid.row)
            else dock[fromDock] = displaced
        }
        return copy(items = items, dock = dock)
    }

    // ---- widgets -------------------------------------------------------------------------------

    /** Move a widget so its top-start cell is (page, col, row). Refused (unchanged) if it does not fit. */
    fun moveWidget(id: WidgetId, page: Int, col: Int, row: Int): LauncherLayout {
        val wi = widgets.firstOrNull { it.id == id } ?: return this
        if (!fits(page, col, row, wi.w, wi.h, ignore = wi)) return this
        return copy(items = items.map { if (it === wi) WidgetAt(id, page, col, row) else it })
    }

    /** Add a widget in the first free spot (a new page if needed). Already there / invalid / no room: unchanged. */
    fun addWidget(id: WidgetId): LauncherLayout {
        if (!validId(id) || has(id)) return this
        val (l, cell) = place(id.kind.w, id.kind.h) ?: return this
        return l.copy(items = l.items + WidgetAt(id, cell.page, cell.col, cell.row))
    }

    fun removeWidget(id: WidgetId): LauncherLayout = copy(items = items.filterNot { it is WidgetAt && it.id == id })

    // ---- pages ---------------------------------------------------------------------------------

    fun addPage(): LauncherLayout = if (pages >= MAX_PAGES) this else copy(pages = pages + 1)

    /** Empty pages removed (the first page always stays), later pages renumbered. */
    fun dropEmptyPages(): LauncherLayout {
        val keep = (0 until pages).filter { it == 0 || !pageIsEmpty(it) }
        if (keep.size == pages) return this
        val newIndex = keep.withIndex().associate { (i, p) -> p to i }
        return copy(
            pages = keep.size,
            items = items.map {
                val p = newIndex.getValue(it.page)
                when (it) {
                    is AppAt -> it.copy(page = p)
                    is WidgetAt -> it.copy(page = p)
                }
            },
        )
    }

    // ---- storage -------------------------------------------------------------------------------

    /** Line-based text; [decode] reads it back. Deterministic (same layout → same text). */
    fun encode(): String = buildString {
        append(HEADER).append('\n')
        append("pages ").append(pages).append('\n')
        append("dock ").append(dock.joinToString(" ") { it ?: "-" }).append('\n')
        for (it in items) when (it) {
            is AppAt -> append("app ${it.page} ${it.col} ${it.row} ${it.pkg}\n")
            is WidgetAt -> append("widget ${it.id.kind.code} ${it.id.arg} ${it.page} ${it.col} ${it.row}\n")
        }
    }

    /** Every rule a stored layout must satisfy (bounds, no overlap, no duplicates, well-formed names). */
    fun isValid(): Boolean {
        if (pages !in 1..MAX_PAGES || dock.size != DOCK_SLOTS) return false
        val pkgs = HashSet<String>()
        for (p in dock) if (p != null && (!PKG_RE.matches(p) || !pkgs.add(p))) return false
        val ids = HashSet<WidgetId>()
        val cells = HashSet<Triple<Int, Int, Int>>()
        for (it in items) {
            if (it.page !in 0 until pages || it.col < 0 || it.row < 0 || it.col + it.w > COLS || it.row + it.h > ROWS) return false
            when (it) {
                is AppAt -> if (!PKG_RE.matches(it.pkg) || !pkgs.add(it.pkg)) return false
                is WidgetAt -> if (!validId(it.id) || !ids.add(it.id)) return false
            }
            for (c in it.col until it.col + it.w) for (r in it.row until it.row + it.h) {
                if (!cells.add(Triple(it.page, c, r))) return false
            }
        }
        return true
    }

    companion object {
        const val COLS = 4
        const val ROWS = 6
        const val DOCK_SLOTS = 4
        const val MAX_PAGES = 8
        /** Call widgets exist for contact indices 0 until this (core caps contacts well below it). */
        const val MAX_CALLS = 8
        /** The FileKv key. */
        const val KEY = "launcher_layout"

        private const val HEADER = "launcher 1"
        private const val MAX_TEXT = 32_000
        private val PKG_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        private val INT_RE = Regex("^(0|[1-9][0-9]{0,2})$")

        fun validId(id: WidgetId): Boolean =
            if (id.kind == WidgetKind.CALL) id.arg in 0 until MAX_CALLS else id.arg == 0

        /**
         * The first-run layout (also what a corrupt stored layout falls back to). Page 0, start side
         * first: mode chip on top, clock + four apps, two parent call buttons, then two apps and the
         * small emergency widget at the end side. Apps fill the free cells via [forDisplay].
         */
        fun default(): LauncherLayout = LauncherLayout(
            pages = 1,
            items = listOf(
                WidgetAt(WidgetId(WidgetKind.MODE), 0, 0, 0),
                WidgetAt(WidgetId(WidgetKind.CLOCK), 0, 0, 1),
                WidgetAt(WidgetId(WidgetKind.CALL, 0), 0, 0, 3),
                WidgetAt(WidgetId(WidgetKind.CALL, 1), 0, 0, 4),
                WidgetAt(WidgetId(WidgetKind.EMERGENCY), 0, 2, 5),
            ),
            dock = List(DOCK_SLOTS) { null },
        )

        /** Strict: anything unexpected (unknown line, bad number, overlap, duplicate...) → null. Never throws. */
        fun decode(text: String): LauncherLayout? = try {
            parse(text)?.takeIf { it.isValid() }
        } catch (e: Exception) {
            null
        }

        /** Stored text → layout; missing or corrupt → [default]. Never throws. */
        fun load(text: String?): LauncherLayout = text?.let { decode(it) } ?: default()

        private fun num(s: String): Int? = if (INT_RE.matches(s)) s.toInt() else null

        private fun parse(text: String): LauncherLayout? {
            if (text.length > MAX_TEXT) return null
            val lines = text.split('\n').filter { it.isNotEmpty() }
            if (lines.size < 3 || lines[0] != HEADER) return null
            val pagesParts = lines[1].split(' ')
            if (pagesParts.size != 2 || pagesParts[0] != "pages") return null
            val pages = num(pagesParts[1]) ?: return null
            val dockParts = lines[2].split(' ')
            if (dockParts.size != DOCK_SLOTS + 1 || dockParts[0] != "dock") return null
            val dock = dockParts.drop(1).map { if (it == "-") null else it }
            val items = ArrayList<Placed>()
            for (line in lines.drop(3)) {
                val p = line.split(' ')
                when (p[0]) {
                    "app" -> {
                        if (p.size != 5) return null
                        items += AppAt(p[4], num(p[1]) ?: return null, num(p[2]) ?: return null, num(p[3]) ?: return null)
                    }
                    "widget" -> {
                        if (p.size != 6) return null
                        val kind = WidgetKind.of(p[1]) ?: return null
                        val id = WidgetId(kind, num(p[2]) ?: return null)
                        items += WidgetAt(id, num(p[3]) ?: return null, num(p[4]) ?: return null, num(p[5]) ?: return null)
                    }
                    else -> return null
                }
            }
            return LauncherLayout(pages, items, dock)
        }
    }
}

/**
 * Screen geometry → logical cells, with RTL mirroring. All inputs are PHYSICAL pixels (x grows to
 * the right). Pure, so the mirroring is unit-tested without a screen.
 */
object LauncherGeometry {
    /**
     * The logical top-start cell for an item of span [w]×[h] whose physical top-left corner is at
     * ([left], [top]), snapped to the nearest cell and clamped into the grid. Null if the item's
     * centre is outside the grid.
     */
    fun cellFor(
        left: Float, top: Float, w: Int, h: Int,
        gridLeft: Float, gridTop: Float, gridWidth: Float, gridHeight: Float, rtl: Boolean,
    ): Pair<Int, Int>? {
        if (gridWidth <= 0f || gridHeight <= 0f) return null
        val cw = gridWidth / LauncherLayout.COLS
        val ch = gridHeight / LauncherLayout.ROWS
        val cx = left + cw * w / 2
        val cy = top + ch * h / 2
        if (cx < gridLeft || cx > gridLeft + gridWidth || cy < gridTop || cy > gridTop + gridHeight) return null
        val pc = floor((left - gridLeft) / cw + 0.5f).toInt().coerceIn(0, LauncherLayout.COLS - w)
        val row = floor((top - gridTop) / ch + 0.5f).toInt().coerceIn(0, LauncherLayout.ROWS - h)
        return (if (rtl) LauncherLayout.COLS - w - pc else pc) to row
    }

    /** The logical dock slot under physical x, or null if x is outside the dock. */
    fun dockSlot(x: Float, dockLeft: Float, dockWidth: Float, rtl: Boolean): Int? {
        if (dockWidth <= 0f || x < dockLeft || x > dockLeft + dockWidth) return null
        val pc = ((x - dockLeft) / (dockWidth / LauncherLayout.DOCK_SLOTS)).toInt().coerceIn(0, LauncherLayout.DOCK_SLOTS - 1)
        return if (rtl) LauncherLayout.DOCK_SLOTS - 1 - pc else pc
    }

    /**
     * Which page an edge-hold while dragging leads to: -1 / +1 physical edge (left / right) → the
     * page index, mirrored in RTL (in Hebrew the next page is on the LEFT). Null if there is none.
     */
    fun edgePage(current: Int, physicalEdge: Int, pages: Int, rtl: Boolean): Int? {
        if (physicalEdge == 0) return null
        val step = if (rtl) -physicalEdge else physicalEdge
        return (current + step).takeIf { it in 0 until pages }
    }
}
