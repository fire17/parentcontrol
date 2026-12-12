package com.fire17.parentcontrol.kid

import android.content.Intent
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.kid.logic.AppAt
import com.fire17.parentcontrol.kid.logic.ConnectCard
import com.fire17.parentcontrol.kid.logic.DropTarget
import com.fire17.parentcontrol.kid.logic.FileKv
import com.fire17.parentcontrol.kid.logic.HomeGrid
import com.fire17.parentcontrol.kid.logic.LauncherGeometry
import com.fire17.parentcontrol.kid.logic.CardRules
import com.fire17.parentcontrol.kid.logic.LauncherLayout
import com.fire17.parentcontrol.kid.logic.Placed
import com.fire17.parentcontrol.kid.logic.PolicyHealth
import com.fire17.parentcontrol.kid.logic.WidgetAt
import com.fire17.parentcontrol.kid.logic.WidgetId
import com.fire17.parentcontrol.kid.logic.WidgetKind
import com.fire17.parentcontrol.kid.ui.BigCallButton
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidEmergencyButton
import com.fire17.parentcontrol.kid.ui.KidMotion
import com.fire17.parentcontrol.kid.ui.KidScreen
import com.fire17.parentcontrol.kid.ui.KidShapes
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.LocalKidAccent
import com.fire17.parentcontrol.kid.ui.ModeChip
import com.fire17.parentcontrol.kid.ui.QuietButton
import com.fire17.parentcontrol.kid.ui.drawAuroraClock
import com.fire17.parentcontrol.kid.ui.drawShieldBell
import com.fire17.parentcontrol.kid.ui.kidAnimationsEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * The kid home screen as a normal launcher (owner, 2026-12-02): apps on a grid with NO frame around
 * them, long-press an app or widget to drag it, pages swiped sideways, a dock, and our own widgets
 * (mode, clock, call a parent, a small emergency button). Long-press on empty space opens the menu:
 * Emergency (always), arrange, add widget, new page, and the grown-up screens.
 *
 * Stateless part: [Launcher] takes the layout model + data + callbacks (rendered on the Mac by the
 * screenshot test). Stateful part: [LauncherHome] loads apps/policy and stores the layout.
 * The layout is looks only: what appears is still decided by HomeGrid.visible.
 */

/** One launchable app as drawn (no frame: icon + label). */
class LauncherApp(
    val pkg: String, val label: String, val icon: ImageBitmap?,
    /** Locked, shown because the parent chose "always" (CardRules): same icon, same place, dimmed. */
    val dimmed: Boolean = false,
    /** Dimmed and the parent chose "nothing happens": no click at all (no press, no sound). */
    val inert: Boolean = false,
)

/** What the widgets show. */
class LauncherData(
    val mode: Mode?,
    val modeTitle: String,
    val modeLine: String,
    val modeWarning: Boolean,
    val contacts: List<Contact>,
)

enum class LauncherMenu { NONE, MAIN, WIDGETS, OWN_LOOK }

class LauncherActions(
    val onLaunch: (String) -> Unit,
    val onCall: (Contact) -> Unit,
    val onEmergency: () -> Unit,
    val onSetup: () -> Unit,
    val onPrivacy: () -> Unit,
    val onPin: () -> Unit,
    /** A new DISPLAY layout after a move / add / remove (the wrapper merges and stores it). */
    val onLayout: (LauncherLayout) -> Unit,
    val onMenu: (LauncherMenu) -> Unit,
    val onEditing: (Boolean) -> Unit,
)

private class DragState(val item: Placed, val grab: Offset, val from: Offset) {
    var pointer by mutableStateOf(Offset.Zero)
}

/** Stateless launcher. [layout] must already be the DISPLAY layout (LauncherLayout.forDisplay). */
@Composable
fun Launcher(
    layout: LauncherLayout,
    apps: Map<String, LauncherApp>,
    data: LauncherData,
    editing: Boolean,
    menu: LauncherMenu,
    actions: LauncherActions,
    modifier: Modifier = Modifier,
    initialPage: Int = 0,
    /** Non-null only while the rules let the child choose his look (StyleChooserUi.kt): the menu entry + picker. */
    ownLook: OwnLookChoice? = null,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val animate = kidAnimationsEnabled()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = initialPage.coerceIn(0, layout.pages - 1)) { layout.pages }
    var drag by remember { mutableStateOf<DragState?>(null) }
    var host by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var gridBox by remember { mutableStateOf<Rect?>(null) }
    var dockBox by remember { mutableStateOf<Rect?>(null) }
    val currentLayout by rememberUpdatedState(layout)

    fun toHost(c: LayoutCoordinates, local: Offset): Offset? = try {
        host?.localPositionOf(c, local)
    } catch (t: Throwable) {
        null
    }

    val dragCallbacks = DragCallbacks(
        start = { item, coords, local ->
            val p = toHost(coords, local)
            val tl = toHost(coords, Offset.Zero)
            if (p != null && tl != null) drag = DragState(item, p - tl, p).also { it.pointer = p }
        },
        move = { coords, local -> toHost(coords, local)?.let { p -> drag?.pointer = p } },
        end = {
            val d = drag
            drag = null
            when {
                d == null -> {}
                // Long-press and let go without moving: the home menu (so Emergency is reachable even
                // from a page with no free space).
                (d.pointer - d.from).getDistance() < with(density) { 12.dp.toPx() } -> actions.onMenu(LauncherMenu.MAIN)
                else -> dropAt(d, currentLayout, pager.currentPage, gridBox, dockBox, rtl)?.let { actions.onLayout(it) }
            }
        },
    )

    // Hold a dragged item at a side edge to go to the next/previous page (mirrored in Hebrew).
    LaunchedEffect(drag != null) {
        val edge = with(density) { 32.dp.toPx() }
        var held = 0L
        var side = 0
        while (drag != null) {
            delay(100)
            val d = drag ?: break
            val w = host?.size?.width?.toFloat() ?: break
            val now = when {
                d.pointer.x < edge -> -1
                d.pointer.x > w - edge -> 1
                else -> 0
            }
            if (now != side) { side = now; held = 0 } else if (now != 0) held += 100
            if (side != 0 && held >= 700) {
                LauncherGeometry.edgePage(pager.currentPage, side, currentLayout.pages, rtl)?.let {
                    if (animate) pager.animateScrollToPage(it) else pager.scrollToPage(it)
                }
                held = 0
            }
        }
    }

    BackHandler(enabled = editing) { actions.onEditing(false) }

    Box(modifier.fillMaxWidth().onGloballyPositioned { host = it }) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
            if (editing) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
                    QuietButton(stringResource(R.string.launcher_add_widget), { actions.onMenu(LauncherMenu.WIDGETS) }, Modifier.weight(1f))
                    QuietButton(stringResource(R.string.launcher_add_page), {
                        val next = layout.addPage()
                        if (next !== layout) {
                            actions.onLayout(next)
                            scope.launch { pager.scrollToPage(next.pages - 1) }
                        }
                    }, Modifier.weight(1f))
                    QuietButton(stringResource(R.string.launcher_done), { actions.onEditing(false) }, Modifier.weight(1f))
                }
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { c -> host?.let { h -> gridBox = h.localBoundingBoxOf(c) } },
                beyondViewportPageCount = layout.pages, // keep every page composed, so a drag survives a page change
                userScrollEnabled = drag == null,
                key = { it },
            ) { page ->
                LauncherPage(page, layout, apps, data, editing, drag?.item, actions, dragCallbacks)
            }
            if (layout.pages > 1) PageDots(layout.pages, pager.currentPage)
            Dock(layout, apps, editing, drag?.item, actions, dragCallbacks, Modifier.onGloballyPositioned { c -> host?.let { h -> dockBox = h.localBoundingBoxOf(c) } })
        }
        drag?.let { d -> Ghost(d, apps, data, gridBox) }
    }

    when (menu) {
        LauncherMenu.NONE -> {}
        LauncherMenu.MAIN -> MainMenu(actions, ownLook != null)
        LauncherMenu.OWN_LOOK -> ownLook?.let { OwnLookDialog(it) { actions.onMenu(LauncherMenu.NONE) } }
        LauncherMenu.WIDGETS -> WidgetMenu(layout, data, actions, onAdded = { id ->
            val next = layout.addWidget(id)
            if (next !== layout) {
                actions.onLayout(next)
                next.widgets.firstOrNull { it.id == id }?.let { w -> scope.launch { pager.scrollToPage(w.page) } }
            }
            actions.onMenu(LauncherMenu.NONE)
        })
    }
}

private class DragCallbacks(
    val start: (Placed, LayoutCoordinates, Offset) -> Unit,
    val move: (LayoutCoordinates, Offset) -> Unit,
    val end: () -> Unit,
)

/** Where a released drag lands: apps by the cell/dock slot under the finger, widgets by their top-start corner. */
private fun dropAt(d: DragState, layout: LauncherLayout, page: Int, grid: Rect?, dock: Rect?, rtl: Boolean): LauncherLayout? {
    val p = d.pointer
    val item = d.item
    if (item is AppAt) {
        if (dock != null && dock.contains(p)) {
            val slot = LauncherGeometry.dockSlot(p.x, dock.left, dock.width, rtl) ?: return null
            return layout.moveApp(item.pkg, DropTarget.Dock(slot))
        }
        val g = grid ?: return null
        val cw = g.width / LauncherLayout.COLS
        val ch = g.height / LauncherLayout.ROWS
        val (c, r) = LauncherGeometry.cellFor(p.x - cw / 2, p.y - ch / 2, 1, 1, g.left, g.top, g.width, g.height, rtl) ?: return null
        return layout.moveApp(item.pkg, DropTarget.Cell(page, c, r))
    }
    val w = item as WidgetAt
    val g = grid ?: return null
    val tl = p - d.grab
    val (c, r) = LauncherGeometry.cellFor(tl.x, tl.y, w.w, w.h, g.left, g.top, g.width, g.height, rtl) ?: return null
    return layout.moveWidget(w.id, page, c, r)
}

/**
 * Long-press then drag. The Initial-pass guard swallows the finger-up after a drag, so the item's own
 * click (launch an app, CALL a parent) never fires at the end of a move.
 */
private class DragHold {
    var coords: LayoutCoordinates? = null
    var dragged = false
}

@Composable
private fun Modifier.draggableItem(item: Placed, callbacks: DragCallbacks): Modifier {
    val h = remember { DragHold() }
    val cb by rememberUpdatedState(callbacks)
    return this
        .onGloballyPositioned { h.coords = it }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.any { it.changedToDown() }) h.dragged = false
                    if (h.dragged) e.changes.forEach { if (it.changedToUpIgnoreConsumed()) it.consume() }
                }
            }
        }
        .pointerInput(item) {
            detectDragGesturesAfterLongPress(
                onDragStart = { off -> h.coords?.let { h.dragged = true; cb.start(item, it, off) } },
                onDrag = { change, _ -> change.consume(); h.coords?.let { cb.move(it, change.position) } },
                onDragEnd = { cb.end() },
                onDragCancel = { cb.end() },
            )
        }
}

/** Empty space: long-press opens the home menu. */
@Composable
private fun Modifier.menuOnLongPress(actions: LauncherActions): Modifier {
    val label = stringResource(R.string.launcher_menu_hint)
    return this
        .pointerInput(Unit) { detectTapGestures(onLongPress = { actions.onMenu(LauncherMenu.MAIN) }) }
        .semantics { onLongClick(label) { actions.onMenu(LauncherMenu.MAIN); true } }
}

@Composable
private fun LauncherPage(
    page: Int,
    layout: LauncherLayout,
    apps: Map<String, LauncherApp>,
    data: LauncherData,
    editing: Boolean,
    dragging: Placed?,
    actions: LauncherActions,
    cb: DragCallbacks,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cw = maxWidth / LauncherLayout.COLS
        val ch = maxHeight / LauncherLayout.ROWS
        // Free cells first (underneath): each one opens the menu on long-press.
        for (r in 0 until LauncherLayout.ROWS) for (c in 0 until LauncherLayout.COLS) {
            if (layout.at(page, c, r) == null) {
                Box(Modifier.offset(cw * c, ch * r).size(cw, ch).menuOnLongPress(actions))
            }
        }
        for (item in layout.items) {
            if (item.page != page) continue
            val k: Any = when (item) { is AppAt -> item.pkg; is WidgetAt -> item.id }
            key(k) {
                val isDragged = dragging != null && sameItem(dragging, item)
                Box(
                    Modifier
                        .offset(cw * item.col, ch * item.row) // offset mirrors in RTL: col 0 is the start side
                        .size(cw * item.w, ch * item.h)
                        .alpha(if (isDragged) 0.25f else 1f)
                        .draggableItem(item, cb)
                        .padding(KidSpacing.XS),
                    contentAlignment = Alignment.Center,
                ) {
                    when (item) {
                        is AppAt -> apps[item.pkg]?.let { AppIcon(it, labelled = true) { if (!editing) actions.onLaunch(it.pkg) } }
                        is WidgetAt -> LauncherWidget(item.id, data, editing, actions, layout)
                    }
                }
            }
        }
    }
}

private fun sameItem(a: Placed, b: Placed): Boolean = when {
    a is AppAt && b is AppAt -> a.pkg == b.pkg
    a is WidgetAt && b is WidgetAt -> a.id == b.id
    else -> false
}

/** An app as it looked before, minus the glass tile: icon + label, soft press. */
@Composable
private fun AppIcon(app: LauncherApp, labelled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val animate = kidAnimationsEnabled()
    val notNow = stringResource(R.string.rules_block_not_now)
    val scale by animateFloatAsState(
        if (pressed && animate) KidMotion.PressScale else 1f,
        tween(if (animate) KidMotion.PressMs else 0),
        label = "iconPress",
    )
    Column(
        Modifier
            .heightIn(min = KidSpacing.MinTouch)
            .graphicsLayer { scaleX = scale; scaleY = scale; if (app.dimmed) alpha = CardRules.DIM_ALPHA }
            .clip(KidShapes.Small)
            .then(if (app.inert) Modifier else Modifier.clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick))
            .semantics { if (!labelled) contentDescription = app.label }
            // Dimmed: a screen reader says "not available right now" (the block card's own words); inert = no click at all.
            .then(if (app.dimmed) Modifier.semantics { stateDescription = notNow } else Modifier)
            .padding(KidSpacing.XS),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KidSpacing.XS, Alignment.CenterVertically),
    ) {
        if (app.icon != null) Image(app.icon, contentDescription = null, modifier = Modifier.size(if (labelled) 56.dp else 52.dp))
        else Box(Modifier.size(if (labelled) 56.dp else 52.dp).clip(KidShapes.Small).background(KidColors.GlassTop))
        if (labelled) {
            Text(
                app.label, style = KidType.Caption, color = KidColors.OnSurface,
                maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LauncherWidget(id: WidgetId, data: LauncherData, editing: Boolean, actions: LauncherActions, layout: LauncherLayout) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (id.kind) {
            WidgetKind.MODE -> ModeChip(data.mode, data.modeTitle, data.modeLine, data.modeWarning)
            WidgetKind.CLOCK -> AuroraClock(Modifier.fillMaxSize())
            WidgetKind.CALL -> data.contacts.getOrNull(id.arg)?.let { c ->
                BigCallButton(
                    name = c.name, index = id.arg,
                    description = stringResource(R.string.call_parent, c.name),
                    onClick = { if (!editing) actions.onCall(c) },
                )
            } ?: run {
                // No such parent (yet): nothing for the child; an outline while arranging.
                if (editing) Box(Modifier.fillMaxSize().border(1.dp, KidColors.GlassEdgeTop, KidShapes.Button))
            }
            WidgetKind.EMERGENCY -> SmallEmergency(actions.onEmergency)
        }
        if (editing) {
            val removeLabel = stringResource(R.string.launcher_remove, widgetName(id, data))
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(KidSpacing.MinTouch)
                    .clickable(role = Role.Button) { actions.onLayout(layout.removeWidget(id)) }
                    .clearAndSetSemantics { contentDescription = removeLabel },
                contentAlignment = Alignment.Center,
            ) {
                RemoveBadge()
            }
        }
    }
}

/**
 * The small emergency widget (2×1): same red, same shield-bell and shape as the big button, a smaller
 * label so "Emergency" fits in English too. Never disabled, also not while arranging.
 */
@Composable
private fun SmallEmergency(onClick: () -> Unit) {
    val label = stringResource(R.string.emergency)
    Row(
        Modifier
            .fillMaxSize()
            .heightIn(min = KidSpacing.MinTouch)
            .clip(KidShapes.Emergency)
            .background(com.fire17.parentcontrol.kid.ui.KidBrushes.Emergency)
            .border(1.dp, com.fire17.parentcontrol.kid.ui.KidBrushes.EmergencyEdge, KidShapes.Emergency)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = label }
            .padding(horizontal = KidSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KidSpacing.S, Alignment.CenterHorizontally),
    ) {
        Canvas(Modifier.size(28.dp)) {
            drawShieldBell(Offset.Zero, size.minDimension, KidColors.OnEmergency)
        }
        Text(label, style = KidType.Label, color = KidColors.OnEmergency, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RemoveBadge() {
    Canvas(Modifier.size(26.dp)) {
        drawCircle(KidColors.Night.copy(alpha = 0.9f))
        drawCircle(KidColors.OnSurface, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        val a = size.minDimension * 0.32f
        val b = size.minDimension * 0.68f
        val w = 2.dp.toPx()
        drawLine(KidColors.OnSurface, Offset(a, a), Offset(b, b), w)
        drawLine(KidColors.OnSurface, Offset(b, a), Offset(a, b), w)
    }
}

@Composable
private fun widgetName(id: WidgetId, data: LauncherData): String = when (id.kind) {
    WidgetKind.MODE -> stringResource(R.string.launcher_w_mode)
    WidgetKind.CLOCK -> stringResource(R.string.launcher_w_clock)
    WidgetKind.CALL -> stringResource(R.string.launcher_w_call, data.contacts.getOrNull(id.arg)?.name ?: "")
    WidgetKind.EMERGENCY -> stringResource(R.string.emergency)
}

/** Glowing analog clock in the mode's colour. Ticks once a minute; nothing stored. */
@Composable
private fun AuroraClock(modifier: Modifier = Modifier) {
    val tint = LocalKidAccent.current.primary
    var now by remember { mutableStateOf(java.util.Calendar.getInstance()) }
    LaunchedEffect(Unit) {
        while (true) {
            val ms = System.currentTimeMillis()
            delay(60_000L - ms % 60_000L + 50L)
            now = java.util.Calendar.getInstance()
        }
    }
    val h = now.get(java.util.Calendar.HOUR_OF_DAY)
    val m = now.get(java.util.Calendar.MINUTE)
    val desc = String.format(java.util.Locale.ROOT, "%02d:%02d", h, m)
    Canvas(modifier.semantics { contentDescription = desc }) { drawAuroraClock(h, m, tint, ring = true) }
}

@Composable
private fun PageDots(pages: Int, current: Int) {
    val accent = LocalKidAccent.current
    val desc = stringResource(R.string.launcher_page, current + 1, pages)
    Row(
        Modifier.fillMaxWidth().semantics { contentDescription = desc },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        for (i in 0 until pages) {
            Box(
                Modifier.size(if (i == current) 8.dp else 6.dp).clip(CircleShape)
                    .background(if (i == current) accent.primary else KidColors.OnSurfaceFaint.copy(alpha = 0.5f)),
            )
        }
    }
}

@Composable
private fun Dock(
    layout: LauncherLayout,
    apps: Map<String, LauncherApp>,
    editing: Boolean,
    dragging: Placed?,
    actions: LauncherActions,
    cb: DragCallbacks,
    modifier: Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(KidShapes.Card)
            .background(KidColors.Dock)
            .padding(vertical = KidSpacing.XS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        layout.dock.forEachIndexed { i, pkg ->
            val app = pkg?.let { apps[it] }
            Box(Modifier.weight(1f).heightIn(min = 68.dp), contentAlignment = Alignment.Center) {
                if (app != null) {
                    val item = AppAt(app.pkg, 0, 0, 0)
                    key(app.pkg) {
                        val isDragged = dragging is AppAt && dragging.pkg == app.pkg
                        Box(Modifier.alpha(if (isDragged) 0.25f else 1f).draggableItem(item, cb)) {
                            AppIcon(app, labelled = false) { if (!editing) actions.onLaunch(app.pkg) }
                        }
                    }
                } else {
                    Box(
                        Modifier.size(KidSpacing.MinTouch).menuOnLongPress(actions).then(
                            if (editing) Modifier.border(1.dp, KidColors.GlassEdgeTop, CircleShape) else Modifier,
                        ),
                    )
                }
            }
        }
    }
}

/** The item under the finger while dragging (drawn above everything, physical coordinates). */
@Composable
private fun Ghost(d: DragState, apps: Map<String, LauncherApp>, data: LauncherData, grid: Rect?) {
    val density = LocalDensity.current
    val tl = d.pointer - d.grab
    Box(Modifier.absoluteOffset { IntOffset(tl.x.toInt(), tl.y.toInt()) }) {
        when (val item = d.item) {
            is AppAt -> apps[item.pkg]?.let { a ->
                Box(Modifier.graphicsLayer { scaleX = 1.12f; scaleY = 1.12f }) { AppIcon(a, labelled = false) {} }
            }
            is WidgetAt -> {
                val g = grid ?: return@Box
                val w = with(density) { (g.width / LauncherLayout.COLS * item.w).toDp() }
                val h = with(density) { (g.height / LauncherLayout.ROWS * item.h).toDp() }
                Box(
                    Modifier.size(w, h).padding(KidSpacing.XS).clip(KidShapes.Button)
                        .background(KidColors.Ghost)
                        .border(1.dp, KidColors.GlassEdgeTop, KidShapes.Button),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(widgetName(item.id, data), style = KidType.Label, color = KidColors.OnSurface, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

// ---- menus --------------------------------------------------------------------------------------

@Composable
private fun MenuDialog(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.border(1.dp, com.fire17.parentcontrol.kid.ui.KidBrushes.GlassEdge, KidShapes.Card),
        shape = KidShapes.Card,
        containerColor = KidColors.Menu,
        titleContentColor = KidColors.OnSurface,
        textContentColor = KidColors.OnSurface,
        confirmButton = { QuietButton(stringResource(R.string.close), onClose) },
        title = { Text(title, style = KidType.Title, textAlign = TextAlign.Center) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(KidSpacing.S),
            ) { content() }
        },
    )
}

/** The long-press menu. Emergency is ALWAYS the first entry, whatever the layout holds. */
@Composable
private fun MainMenu(actions: LauncherActions, ownLook: Boolean = false) {
    MenuDialog(stringResource(R.string.launcher_menu_title), { actions.onMenu(LauncherMenu.NONE) }) { MainMenuItems(actions, ownLook) }
}

/** The menu's entries ([ownLook]: "my look", only while the child may choose). Also drawn inline by KidShotsTest. */
@Composable
internal fun MainMenuItems(actions: LauncherActions, ownLook: Boolean = false) {
    val close = { actions.onMenu(LauncherMenu.NONE) }
    run {
        KidEmergencyButton(stringResource(R.string.emergency), { close(); actions.onEmergency() })
        QuietButton(stringResource(R.string.launcher_edit), { close(); actions.onEditing(true) }, Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.launcher_add_widget), { actions.onMenu(LauncherMenu.WIDGETS) }, Modifier.fillMaxWidth())
        if (ownLook) QuietButton(stringResource(R.string.ownlook_entry), { actions.onMenu(LauncherMenu.OWN_LOOK) }, Modifier.fillMaxWidth())
        Text(
            stringResource(R.string.launcher_for_parents), style = KidType.Caption, color = KidColors.OnSurfaceMuted,
            modifier = Modifier.fillMaxWidth().padding(top = KidSpacing.S),
        )
        QuietButton(stringResource(R.string.setup_title), { close(); actions.onSetup() }, Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.privacy_title), { close(); actions.onPrivacy() }, Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.pin_title), { close(); actions.onPin() }, Modifier.fillMaxWidth())
    }
}

/** Widgets not on the screen yet (one call button per parent contact). */
fun missingWidgets(layout: LauncherLayout, contacts: Int): List<WidgetId> =
    (listOf(WidgetId(WidgetKind.EMERGENCY)) +
        (0 until minOf(contacts, LauncherLayout.MAX_CALLS)).map { WidgetId(WidgetKind.CALL, it) } +
        listOf(WidgetId(WidgetKind.MODE), WidgetId(WidgetKind.CLOCK)))
        .filterNot { layout.has(it) }

@Composable
private fun WidgetMenu(layout: LauncherLayout, data: LauncherData, actions: LauncherActions, onAdded: (WidgetId) -> Unit) {
    val missing = missingWidgets(layout, data.contacts.size)
    MenuDialog(stringResource(R.string.launcher_widgets_title), { actions.onMenu(LauncherMenu.NONE) }) {
        if (missing.isEmpty()) {
            Text(stringResource(R.string.launcher_widgets_none), style = KidType.Body, color = KidColors.OnSurfaceMuted)
        }
        for (id in missing) QuietButton(widgetName(id, data), { onAdded(id) }, Modifier.fillMaxWidth())
    }
}

// ---- stateful wrapper (HomeActivity) ------------------------------------------------------------

/** [installed] null = unknown (the list could not be read): then no stored app is forgotten. */
private class Loaded(val apps: List<LauncherApp>, val installed: Set<String>?, val dialer: String?)

/**
 * The launcher with its state: apps the policy allows (HomeGrid.visible), the policy's contacts and
 * mode, and the stored layout (own FileKv dir + key; never sent anywhere).
 */
@Composable
fun LauncherHome(onEmergency: () -> Unit, onSetup: () -> Unit, onPrivacy: () -> Unit, onPin: () -> Unit, onConnect: () -> Unit) {
    val ctx = LocalContext.current
    val kid = remember { Kid.get(ctx) }
    val version by kid.version.collectAsState()
    val mode = remember(version) { kid.displayMode() }
    val contacts = remember(version) { kid.contacts() }
    val kv = remember { try { FileKv(File(ctx.filesDir, "launcher")) } catch (t: Throwable) { null } }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<Loaded?>(null) }
    var stored by remember { mutableStateOf<LauncherLayout?>(null) }
    var editing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(LauncherMenu.NONE) }

    LaunchedEffect(Unit) {
        stored = withContext(Dispatchers.IO) { LauncherLayout.load(try { kv?.read(LauncherLayout.KEY) } catch (t: Throwable) { null }) }
    }
    LaunchedEffect(version) {
        loaded = withContext(Dispatchers.IO) { loadApps(ctx, kid) }
    }

    fun save(l: LauncherLayout) {
        stored = l
        scope.launch(Dispatchers.IO) { try { kv?.write(LauncherLayout.KEY, l.encode()) } catch (t: Throwable) { /* looks only: keep going */ } }
    }

    // A corrupt/missing layout is the default one, which always has the emergency widget.
    val base = stored ?: LauncherLayout.default()
    val l = loaded
    val display = remember(base, l) {
        if (l == null) base.forDisplay(emptyList()) else base.forDisplay(l.apps.map { it.pkg }, listOfNotNull(l.dialer))
    }
    // First placement of newly installed/allowed apps is remembered, so icons do not jump around later.
    LaunchedEffect(display, l) {
        val s = stored ?: return@LaunchedEffect
        if (l == null) return@LaunchedEffect
        val merged = display.keepHidden(s, l.installed)
        if (merged != s) save(merged)
    }

    val ctxTitle = remember(version) { ctx.getString(R.string.chip_mode, Texts.modeName(ctx, mode)) }
    val line = remember(version) { Texts.statusLine(ctx, kid) }
    val corrupt = remember(version) { PolicyHealth.isCorrupt(kid.loadSource()) }
    val data = LauncherData(mode, ctxTitle, line, corrupt, contacts)
    val appMap = remember(l) { l?.apps?.associateBy { it.pkg } ?: emptyMap() }
    // "My look": only while the rules in force let the child choose (OwnLook.offered); his choice stays on this phone.
    val own = remember { OwnLookStore.get(ctx) }
    val ownVersion by own.version.collectAsState()
    val ownLook = remember(version, ownVersion) {
        if (com.fire17.parentcontrol.kid.logic.OwnLook.offered(kid.rules)) OwnLookChoice(lookInForce(ctx)) { id -> own.write(id) } else null
    }

    // 0.9.4: while NO parent is connected, the way to the pairing code is a card at the top. Paired:
    // nothing here at all, the home screen is exactly 0.9.3's (ConnectCard.visible, ConnectCardTest).
    val showConnect = remember(version) { ConnectCard.visible(kid.isPaired()) }
    // Short screens get the compact card (title + button): the full one pushed the mode chip's second line out at 640dp.
    val compactConnect = ConnectCard.compact(LocalConfiguration.current.screenHeightDp)

    KidScreen(mode = mode, scroll = false) {
        if (showConnect) {
            // 0.9.5: the card opens first setup's code page (Root: ConnectCard.codeToShow, then the code).
            ConnectParentCard(compact = compactConnect, onShowCode = onConnect)
        }
        Launcher(
            layout = display,
            apps = appMap,
            data = data,
            editing = editing,
            menu = menu,
            modifier = Modifier.weight(1f),
            ownLook = ownLook,
            actions = LauncherActions(
                onLaunch = { CardTap.onTap(ctx, kid, it) { p -> launchApp(ctx, p) } }, // not dimmed: launches as before
                onCall = { Dialer.callParent(ctx, it.number) },
                onEmergency = onEmergency,
                onSetup = onSetup,
                onPrivacy = onPrivacy,
                onPin = onPin,
                onLayout = { next -> save(next.keepHidden(stored ?: base, l?.installed)) },
                onMenu = { menu = it },
                onEditing = { on ->
                    editing = on
                    if (!on) (stored ?: base).dropEmptyPages().let { if (it != stored) save(it) }
                },
            ),
        )
    }
}

private fun loadApps(ctx: android.content.Context, kid: Kid): Loaded = try {
    val all = kid.catalogue.launchableApps()
    // HomeGrid.visible plus the locked apps a parent wants shown dimmed (CardRules; none by default).
    val grid = CardRules.grid(kid.decisionView(), ctx.packageName, all) { it.pkg }
    val apps = grid.map { g ->
        val a = g.app
        val icon = try {
            val d: Drawable = ctx.packageManager.getApplicationIcon(a.pkg)
            drawableBitmap(d, 144).asImageBitmap()
        } catch (t: Throwable) {
            null
        }
        LauncherApp(a.pkg, a.label.ifBlank { a.pkg }, icon, dimmed = g.dimmed, inert = g.inert)
    }
    Loaded(apps, all.map { it.pkg }.toSet().ifEmpty { null }, Platform.defaultDialer(ctx))
} catch (t: Throwable) {
    Loaded(emptyList(), null, null)
}

private fun drawableBitmap(d: Drawable, px: Int): android.graphics.Bitmap {
    val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    d.setBounds(0, 0, px, px)
    d.draw(c)
    return bmp
}

private fun launchApp(ctx: android.content.Context, pkg: String) {
    try {
        ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(it)
        }
    } catch (t: Throwable) { /* app gone */ }
}

/**
 * 0.9.4: the way to the pairing code while NO parent is connected (ConnectCard.visible). One tap
 * shows the code (LauncherHome issues it if none is active) and opens setup with the QR up.
 */
@Composable
private fun ConnectParentCard(compact: Boolean, onShowCode: () -> Unit) {
    com.fire17.parentcontrol.kid.ui.GlassCard(Modifier.fillMaxWidth()) {
        com.fire17.parentcontrol.kid.ui.SectionTitle(stringResource(R.string.connect_card_title))
        if (!compact) com.fire17.parentcontrol.kid.ui.BodyText(stringResource(R.string.connect_card_body))
        com.fire17.parentcontrol.kid.ui.PrimaryButton(stringResource(R.string.connect_card_button), onClick = onShowCode)
    }
}
