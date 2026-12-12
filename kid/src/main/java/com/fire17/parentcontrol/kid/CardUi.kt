package com.fire17.parentcontrol.kid

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.fire17.parentcontrol.kid.logic.BlockReason
import com.fire17.parentcontrol.kid.logic.CardRules
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidType

/*
 * The Android side of the per-app choices (logic/CardRules.kt): a tap on a dimmed icon of our home
 * grid, and the parent's own text on the block card. Neither can open a blocked app.
 */

object CardTap {
    /**
     * A tap on an icon of our grid. Not dimmed → [launch], exactly as before. Dimmed + `tap = NOTHING`
     * → nothing at all. Dimmed otherwise → our block card for that app (the same card the guard shows,
     * with "ask" only when the parent allows it and the app's tap is ASK), without opening the app first.
     */
    fun onTap(ctx: Context, kid: Kid, pkg: String, launch: (String) -> Unit) {
        val view = try { kid.decisionView() } catch (t: Throwable) { null }
        val v = view?.let { runCatching { it.app(pkg) }.getOrNull() }
        if (view == null || v == null) { launch(pkg); return } // as before: the guard decides
        when (CardRules.tap(v)) {
            CardRules.TapAction.LAUNCH -> launch(pkg)
            CardRules.TapAction.NOTHING -> Unit
            CardRules.TapAction.CARD -> {
                kid.setBlock(BlockReason.of(v, view.zone(), view.input.time.wallMs), pkg) // pkg: for "ask permission" only, as the guard sets it; never shown
                try {
                    ctx.startActivity(
                        Intent(ctx, HomeActivity::class.java)
                            .putExtra(HomeActivity.EXTRA_BLOCKED, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                    )
                } catch (t: Throwable) { /* nothing opened: the app stays closed */ }
            }
        }
    }
}

/**
 * The parent's own text on the block card, as written: plain body text under the reason line, never a
 * title and never with the app's name around it. Nothing at all when there is none. At most
 * [MAX_LINES] lines (ellipsis), so even 120 characters can never push "call a parent", "הבנתי" or the
 * emergency button off the screen.
 */
@Composable
internal fun ParentNote(text: String?) {
    val t = text?.trim()?.takeIf { it.isNotEmpty() } ?: return
    Text(
        t, style = KidType.Body, color = KidColors.OnSurface, textAlign = TextAlign.Center,
        maxLines = ParentNoteLimits.MAX_LINES, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
    )
}

object ParentNoteLimits {
    const val MAX_LINES = 4
}
