package com.fire17.parentcontrol.wear

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The tiles. A button is a LoadAction with the action name as its clickable id: the tile host calls
 * [onTileRequest] again with that id as the last clickable, the tap is sent to the phone right here (the
 * activity is not opened), and the new tile shows the outcome. Nothing is queued; a phone that does not
 * answer is reported as not reached. Each tile shows only buttons the parent chose on the phone ([TilePick]).
 */
abstract class BaseTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The layout of this tile for what is known now. */
    protected abstract fun layout(ctx: Context, state: Wire.State?, now: String?, outcome: PhoneLink.Outcome?): LayoutElementBuilders.LayoutElement

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        CallbackToFutureAdapter.getFuture { done ->
            val clicked = requestParams.currentState.lastClickableId.takeIf { it in Wire.ACTIONS }
            scope.launch {
                try {
                    var outcome: PhoneLink.Outcome? = null
                    var now: String? = null
                    if (clicked != null) {
                        val r = PhoneLink.tap(this@BaseTile, clicked)
                        outcome = r.outcome
                        now = r.now
                        // The other tiles show the mode in force too: redraw them after a tap here.
                        TileUpdate.request(this@BaseTile, except = this@BaseTile.javaClass)
                    }
                    val state = PhoneLink.state(this@BaseTile)
                    val root = layout(this@BaseTile, state, now ?: state?.now, outcome)
                    done.set(TileBuilders.Tile.Builder()
                        .setResourcesVersion(TileUi.RES_VERSION)
                        .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                        .build())
                } catch (e: Exception) {
                    done.setException(e)
                }
            }
            "pc-tile"
        }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { done ->
            done.set(ResourceBuilders.Resources.Builder().setVersion(TileUi.RES_VERSION).build())
            "pc-tile-res"
        }

    override fun onDestroy() {
        super.onDestroy()
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}

/** The one-tap tile: the mode in force and up to three of the chosen buttons. */
class OneTapTile : BaseTile() {
    override fun layout(ctx: Context, state: Wire.State?, now: String?, outcome: PhoneLink.Outcome?) =
        TileUi.page(ctx, state, now, outcome, TilePick.oneTap(state).map { TileUi.button(ctx, it, strong = it == "LOCK_ALL" || it == "LOCK_MORNING") })
}

/** The mode tile: full / partial / limited (those the parent chose), the one in force marked. */
class ModeTile : BaseTile() {
    override fun layout(ctx: Context, state: Wire.State?, now: String?, outcome: PhoneLink.Outcome?): LayoutElementBuilders.LayoutElement {
        val marked = TilePick.marked(now)
        return TileUi.page(ctx, state, now, outcome, TilePick.modes(state).map { TileUi.button(ctx, it, strong = it == marked) })
    }
}

/** The lock tile: one large button, "lock everything", or "end the lock" while everything is locked. */
class LockTile : BaseTile() {
    override fun layout(ctx: Context, state: Wire.State?, now: String?, outcome: PhoneLink.Outcome?): LayoutElementBuilders.LayoutElement {
        val a = TilePick.lock(state, now)
        return TileUi.page(ctx, state, now, outcome, if (a == null) emptyList() else listOf(TileUi.button(ctx, a, strong = a == "LOCK_ALL", height = 72f, size = 18f)))
    }
}

/** The "until the morning" tile: one large button, "lock until the morning", or "end the lock" while locked. */
class MorningTile : BaseTile() {
    override fun layout(ctx: Context, state: Wire.State?, now: String?, outcome: PhoneLink.Outcome?): LayoutElementBuilders.LayoutElement {
        val a = TilePick.morning(state, now)
        return TileUi.page(ctx, state, now, outcome, if (a == null) emptyList() else listOf(TileUi.button(ctx, a, strong = a == "LOCK_MORNING", height = 72f, size = 17f)))
    }
}

/** What the tiles are drawn with. */
internal object TileUi {
    const val RES_VERSION = "1"
    private val INK = 0xFFFFFFFF.toInt()
    private val MUTED = 0xFFBDC1C6.toInt()
    private val CHIP = 0xFF303133.toInt()
    private val STRONG = 0xFFAECBFA.toInt()
    private val STRONG_INK = 0xFF202124.toInt()
    private val BAD = 0xFFF28B82.toInt()

    fun text(s: String, color: Int, size: Float, lines: Int = 1) = LayoutElementBuilders.Text.Builder()
        .setText(s).setMaxLines(lines)
        .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setColor(argb(color)).setSize(sp(size)).build())
        .build()

    /** [strong]: the light, filled look (lock everything; the mode in force). */
    fun button(ctx: Context, action: String, strong: Boolean, height: Float = 40f, size: Float = 15f): LayoutElementBuilders.LayoutElement {
        val click = ModifiersBuilders.Clickable.Builder().setId(action)
            .setOnClick(ActionBuilders.LoadAction.Builder().build()).build()
        return LayoutElementBuilders.Box.Builder()
            .setWidth(expand()).setHeight(dp(height))
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(click)
                    .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(if (strong) STRONG else CHIP))
                        .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(height / 2f)).build()).build())
                    .setSemantics(ModifiersBuilders.Semantics.Builder().setContentDescription(ctx.getString(PhoneLink.label(action))).build())
                    .build(),
            )
            .addContent(text(ctx.getString(PhoneLink.label(action)), if (strong) STRONG_INK else INK, size))
            .build()
    }

    private fun gap(h: Float) = LayoutElementBuilders.Spacer.Builder().setHeight(dp(h)).build()

    /**
     * One tile page: "now: …", then [buttons]; with one-tap off, the "off" line; with one-tap on and no button
     * for this tile, the "choose on the phone" line; then the outcome of the tap, if there was one.
     */
    fun page(ctx: Context, state: Wire.State?, now: String?, outcome: PhoneLink.Outcome?,
             buttons: List<LayoutElementBuilders.LayoutElement>): LayoutElementBuilders.LayoutElement {
        val col = LayoutElementBuilders.Column.Builder().setWidth(expand()).setHeight(wrap())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        col.addContent(text(ctx.getString(R.string.w_now, ctx.getString(PhoneLink.nowWords(now))), MUTED, 13f))
        col.addContent(gap(4f))
        when {
            // No state item at all (the phone never had one-tap on) = off, like an explicit "0||-".
            state == null || !state.on -> col.addContent(text(ctx.getString(R.string.w_out_off), INK, 13f, 3))
            buttons.isEmpty() -> col.addContent(text(ctx.getString(R.string.w_none_chosen), INK, 13f, 3))
            else -> buttons.forEachIndexed { i, b -> if (i > 0) col.addContent(gap(4f)); col.addContent(b) }
        }
        if (outcome != null) {
            col.addContent(gap(4f))
            col.addContent(text(ctx.getString(PhoneLink.outcomeWords(outcome)), if (outcome == PhoneLink.Outcome.SENT) INK else BAD, 12f, 2))
        }
        return LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
            .setModifiers(ModifiersBuilders.Modifiers.Builder()
                .setPadding(ModifiersBuilders.Padding.Builder().setAll(dp(18f)).build()).build())
            .addContent(col.build())
            .build()
    }
}

/** Asks the system to redraw the tiles (after a tap, or when the phone sent new buttons or a new mode). */
object TileUpdate {
    private val ALL: List<Class<out TileService>> = listOf(OneTapTile::class.java, ModeTile::class.java, LockTile::class.java, MorningTile::class.java)

    fun request(ctx: Context, except: Class<*>? = null) {
        for (c in ALL) {
            if (c == except) continue
            try { TileService.getUpdater(ctx.applicationContext).requestUpdate(c) } catch (e: Exception) { }
        }
    }
}
