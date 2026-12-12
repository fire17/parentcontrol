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
 * The one-tap tile: the mode in force and the chosen buttons. A button is a LoadAction with the action
 * name as its clickable id: the tile host calls [onTileRequest] again with that id as the last clickable,
 * the tap is sent to the phone right here (the activity is not opened), and the new tile shows the
 * outcome. Nothing is queued; a phone that does not answer is reported as not reached.
 */
class OneTapTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        CallbackToFutureAdapter.getFuture { done ->
            val clicked = requestParams.currentState.lastClickableId.takeIf { it in Wire.ACTIONS }
            scope.launch {
                try {
                    var outcome: PhoneLink.Outcome? = null
                    var now: String? = null
                    if (clicked != null) {
                        val r = PhoneLink.tap(this@OneTapTile, clicked)
                        outcome = r.outcome
                        now = r.now
                    }
                    val state = PhoneLink.state(this@OneTapTile)
                    done.set(tile(this@OneTapTile, state, now ?: state?.now, outcome))
                } catch (e: Exception) {
                    done.setException(e)
                }
            }
            "onetap-tile"
        }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { done ->
            done.set(ResourceBuilders.Resources.Builder().setVersion(RES_VERSION).build())
            "onetap-res"
        }

    override fun onDestroy() {
        super.onDestroy()
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    private companion object {
        const val RES_VERSION = "1"
        val INK = 0xFFFFFFFF.toInt()
        val MUTED = 0xFFBDC1C6.toInt()
        val CHIP = 0xFF303133.toInt()
        val LOCK = 0xFFAECBFA.toInt()
        val LOCK_INK = 0xFF202124.toInt()
        val BAD = 0xFFF28B82.toInt()

        fun text(s: String, color: Int, size: Float, lines: Int = 1) = LayoutElementBuilders.Text.Builder()
            .setText(s).setMaxLines(lines)
            .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setColor(argb(color)).setSize(sp(size)).build())
            .build()

        fun button(ctx: Context, action: String): LayoutElementBuilders.LayoutElement {
            val lock = action == "LOCK_ALL"
            val click = ModifiersBuilders.Clickable.Builder().setId(action)
                .setOnClick(ActionBuilders.LoadAction.Builder().build()).build()
            return LayoutElementBuilders.Box.Builder()
                .setWidth(expand()).setHeight(dp(40f))
                .setModifiers(
                    ModifiersBuilders.Modifiers.Builder()
                        .setClickable(click)
                        .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(if (lock) LOCK else CHIP))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(20f)).build()).build())
                        .setSemantics(ModifiersBuilders.Semantics.Builder().setContentDescription(ctx.getString(PhoneLink.label(action))).build())
                        .build(),
                )
                .addContent(text(ctx.getString(PhoneLink.label(action)), if (lock) LOCK_INK else INK, 15f))
                .build()
        }

        fun gap(h: Float) = LayoutElementBuilders.Spacer.Builder().setHeight(dp(h)).build()

        fun tile(ctx: Context, state: Wire.State?, now: String?, outcome: PhoneLink.Outcome?): TileBuilders.Tile {
            val col = LayoutElementBuilders.Column.Builder().setWidth(expand()).setHeight(wrap())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            col.addContent(text(ctx.getString(R.string.w_now, ctx.getString(PhoneLink.nowWords(now))), MUTED, 13f))
            col.addContent(gap(4f))
            // No state item at all (the phone never had one-tap on) = off, like an explicit "0||-".
            if (state == null || !state.on) {
                col.addContent(text(ctx.getString(R.string.w_out_off), INK, 13f, 3))
            } else {
                // A tile has little room: at most 3 buttons fit (the app shows them all).
                val buttons = state.buttons.take(3)
                buttons.forEachIndexed { i, a -> if (i > 0) col.addContent(gap(4f)); col.addContent(button(ctx, a)) }
            }
            if (outcome != null) {
                col.addContent(gap(4f))
                col.addContent(text(ctx.getString(PhoneLink.outcomeWords(outcome)), if (outcome == PhoneLink.Outcome.SENT) INK else BAD, 12f, 2))
            }
            val root = LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
                .setModifiers(ModifiersBuilders.Modifiers.Builder()
                    .setPadding(ModifiersBuilders.Padding.Builder().setAll(dp(18f)).build()).build())
                .addContent(col.build())
                .build()
            return TileBuilders.Tile.Builder()
                .setResourcesVersion(RES_VERSION)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                .build()
        }
    }
}

/** Asks the system to redraw the tile (after a tap in the app, or when the phone sent new buttons). */
object TileUpdate {
    fun request(ctx: Context) {
        try { TileService.getUpdater(ctx.applicationContext).requestUpdate(OneTapTile::class.java) } catch (e: Exception) { }
    }
}
