package com.fire17.parentcontrol.kid.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherLayoutTest {
    private val sos = WidgetId(WidgetKind.EMERGENCY)
    private val clock = WidgetId(WidgetKind.CLOCK)
    private val apps = (1..10).map { "com.example.app$it" }

    private fun empty(pages: Int = 1) = LauncherLayout(pages, emptyList(), List(LauncherLayout.DOCK_SLOTS) { null })

    @Test fun defaultIsValidAndHasEmergencyAndTwoParentButtons() {
        val d = LauncherLayout.default()
        assertTrue(d.isValid())
        assertTrue(d.has(sos))
        assertTrue(d.has(WidgetId(WidgetKind.CALL, 0)))
        assertTrue(d.has(WidgetId(WidgetKind.CALL, 1)))
        assertTrue(d.has(WidgetId(WidgetKind.MODE)))
        assertTrue(d.has(clock))
    }

    @Test fun newAppsGoToFirstFreeCellsInOrder() {
        val l = empty().forDisplay(apps.take(3))
        assertEquals(listOf(AppAt(apps[0], 0, 0, 0), AppAt(apps[1], 0, 1, 0), AppAt(apps[2], 0, 2, 0)), l.apps)
        // Around the default widgets: the clock takes cols 0-1 of rows 1-2, so the first app is at col 2 row 1.
        val d = LauncherLayout.default().forDisplay(apps.take(6))
        assertEquals(AppAt(apps[0], 0, 2, 1), d.apps[0])
        assertEquals(AppAt(apps[4], 0, 0, 5), d.apps[4])
        assertTrue(d.isValid())
    }

    @Test fun fullPageGrowsANewPage() {
        val many = (1..30).map { "com.example.a$it" }
        val l = empty().forDisplay(many)
        assertEquals(2, l.pages)
        assertEquals(30, l.apps.size)
        assertTrue(l.isValid())
        assertEquals(AppAt("com.example.a25", 1, 0, 0), l.apps[24])
    }

    @Test fun neverShowsAnAppThatIsNotVisible() {
        val stored = empty().forDisplay(apps.take(4)).moveApp(apps[0], DropTarget.Dock(0))
        val shown = stored.forDisplay(listOf(apps[1], apps[3]))
        assertEquals(setOf(apps[1], apps[3]), (shown.apps.map { it.pkg } + shown.dock.filterNotNull()).toSet())
        assertFalse(shown.hasApp(apps[0]))
        assertFalse(shown.hasApp(apps[2]))
    }

    @Test fun duplicatesInStoredLayoutShowOnce() {
        val l = LauncherLayout(1, listOf(AppAt(apps[0], 0, 0, 0)), listOf(apps[0], null, null, null))
        val shown = l.forDisplay(listOf(apps[0]))
        assertEquals(1, shown.apps.size + shown.dock.count { it != null })
    }

    @Test fun dockFirstAppsTakeADockSlot() {
        val l = empty().forDisplay(listOf(apps[0], "com.android.dialer"), dockFirst = setOf("com.android.dialer"))
        assertEquals("com.android.dialer", l.dock[0])
        assertEquals(listOf(AppAt(apps[0], 0, 0, 0)), l.apps)
    }

    @Test fun hiddenAppsKeepTheirPlaceAcrossModes() {
        val full = empty().forDisplay(apps.take(3))
        val limited = full.forDisplay(listOf(apps[2]))
        val stored = limited.keepHidden(full, installed = apps.toSet())
        assertEquals(full.apps.toSet(), stored.apps.toSet())
        // Uninstalled apps are dropped for good.
        val gone = limited.keepHidden(full, installed = setOf(apps[2]))
        assertEquals(listOf(apps[2]), gone.apps.map { it.pkg })
    }

    @Test fun moveToEmptyCellAndSwap() {
        val l = empty().forDisplay(apps.take(2))
        val moved = l.moveApp(apps[0], DropTarget.Cell(0, 3, 5))
        assertEquals(AppAt(apps[0], 0, 3, 5), moved.apps.first { it.pkg == apps[0] })
        val swapped = l.moveApp(apps[0], DropTarget.Cell(0, 1, 0))
        assertEquals(AppAt(apps[0], 0, 1, 0), swapped.apps.first { it.pkg == apps[0] })
        assertEquals(AppAt(apps[1], 0, 0, 0), swapped.apps.first { it.pkg == apps[1] })
        assertTrue(swapped.isValid())
    }

    @Test fun moveAcrossPagesAndIntoAndOutOfDock() {
        val l = empty(2).forDisplay(apps.take(2))
        val p2 = l.moveApp(apps[0], DropTarget.Cell(1, 2, 2))
        assertEquals(AppAt(apps[0], 1, 2, 2), p2.apps.first { it.pkg == apps[0] })
        val docked = p2.moveApp(apps[1], DropTarget.Dock(3))
        assertEquals(apps[1], docked.dock[3])
        assertFalse(docked.apps.any { it.pkg == apps[1] })
        // Dock → occupied cell swaps the grid app into the dock slot.
        val back = docked.moveApp(apps[1], DropTarget.Cell(1, 2, 2))
        assertEquals(apps[0], back.dock[3])
        assertEquals(AppAt(apps[1], 1, 2, 2), back.apps.single())
        assertTrue(back.isValid())
    }

    @Test fun moveOntoWidgetOrOutsideIsRefused() {
        val l = LauncherLayout.default().forDisplay(apps.take(2))
        assertSame(l, l.moveApp(apps[0], DropTarget.Cell(0, 0, 0))) // mode widget
        assertSame(l, l.moveApp(apps[0], DropTarget.Cell(5, 0, 0))) // no such page
        assertSame(l, l.moveApp(apps[0], DropTarget.Cell(0, 4, 0))) // off grid
        assertSame(l, l.moveApp(apps[0], DropTarget.Dock(9)))
        assertSame(l, l.moveApp("com.example.nothere", DropTarget.Dock(0)))
    }

    @Test fun widgetsAddMoveRemove() {
        val d = LauncherLayout.default()
        val noSos = d.removeWidget(sos)
        assertFalse(noSos.has(sos))
        val back = noSos.addWidget(sos)
        assertTrue(back.has(sos))
        assertTrue(back.isValid())
        assertSame(back, back.addWidget(sos)) // already there
        assertSame(back, back.addWidget(WidgetId(WidgetKind.CALL, 99))) // invalid id
        // Moving the clock onto the mode widget is refused; onto free space works.
        val bare = empty(2).addWidget(clock)
        assertSame(bare, bare.moveWidget(clock, 0, 3, 0)) // 2 wide at col 3 does not fit
        val moved = bare.moveWidget(clock, 1, 2, 4)
        assertEquals(WidgetAt(clock, 1, 2, 4), moved.widgets.single())
    }

    @Test fun addWidgetToFullPageAddsAPage() {
        val full = empty().forDisplay((1..24).map { "com.example.f$it" })
        assertEquals(1, full.pages)
        val l = full.addWidget(clock)
        assertEquals(2, l.pages)
        assertEquals(WidgetAt(clock, 1, 0, 0), l.widgets.single())
    }

    @Test fun pagesAddAndDropEmpty() {
        val l = empty().addPage().addPage()
        assertEquals(3, l.pages)
        val withApp = l.forDisplay(listOf(apps[0])).moveApp(apps[0], DropTarget.Cell(2, 1, 1))
        val dropped = withApp.dropEmptyPages()
        assertEquals(2, dropped.pages)
        assertEquals(AppAt(apps[0], 1, 1, 1), dropped.apps.single())
        var max = empty()
        repeat(20) { max = max.addPage() }
        assertEquals(LauncherLayout.MAX_PAGES, max.pages)
    }

    @Test fun encodeDecodeRoundTrip() {
        val l = LauncherLayout.default().forDisplay(apps).moveApp(apps[3], DropTarget.Dock(2)).addPage()
        assertEquals(l, LauncherLayout.decode(l.encode()))
        assertEquals(l.encode(), LauncherLayout.decode(l.encode())!!.encode())
    }

    @Test fun corruptTextFallsBackToDefaultWithEmergency() {
        val good = LauncherLayout.default().forDisplay(apps.take(2)).encode()
        val bad = listOf(
            "", "garbage", "launcher 2\npages 1\ndock - - - -\n", good.replace("pages 1", "pages 0"),
            good.replace("pages 1", "pages 99"), good.replace("dock - - - -", "dock - - -"),
            good + "widget clock 0 0 3 3\n", // overlaps an app / out of order
            good + "app 0 9 0 com.example.x\n", good + "app 0 0 0 com.example.app1\n",
            good + "widget nope 0 0 0 0\n", good + "app 0 1 1 not a pkg\n", good + "widget call 50 0 0 0\n",
            good + "app 0 -1 0 com.example.neg\n", good + "app 0 01 0 com.example.lead\n",
            "x".repeat(40_000),
        )
        for (t in bad) {
            assertNull(t, LauncherLayout.decode(t))
            val l = LauncherLayout.load(t)
            assertEquals(LauncherLayout.default(), l)
            assertTrue(l.has(sos))
        }
        assertEquals(LauncherLayout.default(), LauncherLayout.load(null))
        assertNotNull(LauncherLayout.decode(good))
    }

    @Test fun geometryMirrorsInRtl() {
        // 400 px wide grid, 4 columns of 100; 600 px high, 6 rows of 100.
        fun cell(x: Float, y: Float, w: Int, rtl: Boolean) = LauncherGeometry.cellFor(x, y, w, 1, 0f, 0f, 400f, 600f, rtl)
        assertEquals(0 to 0, cell(0f, 0f, 1, rtl = false))
        assertEquals(3 to 0, cell(0f, 0f, 1, rtl = true)) // physical left = logical end in Hebrew
        assertEquals(0 to 2, cell(310f, 190f, 1, rtl = true)) // physical right = logical start
        assertEquals(2 to 0, cell(0f, 0f, 2, rtl = true)) // a 2-wide widget at the left edge
        assertNull(cell(900f, 0f, 1, rtl = false))
        assertEquals(0, LauncherGeometry.dockSlot(10f, 0f, 400f, rtl = false))
        assertEquals(3, LauncherGeometry.dockSlot(10f, 0f, 400f, rtl = true))
        assertNull(LauncherGeometry.dockSlot(500f, 0f, 400f, rtl = true))
        // In Hebrew the next page is on the LEFT.
        assertEquals(1, LauncherGeometry.edgePage(0, -1, 3, rtl = true))
        assertNull(LauncherGeometry.edgePage(0, 1, 3, rtl = true))
        assertEquals(1, LauncherGeometry.edgePage(0, 1, 3, rtl = false))
    }
}
