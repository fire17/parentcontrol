package com.fire17.parentcontrol.kid

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.kid.logic.FileKv
import com.fire17.parentcontrol.kid.logic.OwnLook
import com.fire17.parentcontrol.kid.logic.StyleChoice
import com.fire17.parentcontrol.kid.ui.KidBrushes
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidShapes
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidStyle
import com.fire17.parentcontrol.kid.ui.KidStyles
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.LocalKidAccent
import com.fire17.parentcontrol.kid.ui.QuietButton
import com.fire17.parentcontrol.kid.ui.StyleSky
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/*
 * "המראה שלי": the child chooses his own look (owner 2026-12-02 14:44), offered ONLY while the rules in force
 * say `look.childMayChoose` (OwnLook.offered). An entry in the launcher's long-press menu opens [OwnLookDialog]:
 * the five looks as honest miniatures drawn from the kid's OWN tokens (Styles.kt), one tap applies at once
 * (every screen follows, FollowKidStyle), the dialog stays open so he can try another.
 *
 * His choice lives in [OwnLookStore] only: its own file on this phone, never sent, never in a reply, never
 * seen by the parent. When the parent turns the switch off it is ignored (StyleChoice) but kept, so turning
 * it on again brings his look back.
 */

/** The child's own look on this phone (FileKv dir [OwnLook.DIR]). Process-wide; any thread. */
class OwnLookStore internal constructor(private val kv: FileKv?) {
    private val _version = MutableStateFlow(0L)

    /** Bumped on every write, so the look follows at once. */
    val version: StateFlow<Long> = _version

    /** His stored id, or null. Never throws. Not a check of "offered": StyleChoice decides whether it counts. */
    fun read(): String? = try { OwnLook.decode(kv?.read(OwnLook.KEY)) } catch (t: Throwable) { null }

    /** Stores [id] (a look this app ships; anything else is ignored). False if it could not be stored. */
    fun write(id: String): Boolean {
        val text = OwnLook.encode(id) ?: return false
        return try {
            kv?.write(OwnLook.KEY, text) ?: return false
            _version.value = _version.value + 1
            true
        } catch (t: Throwable) {
            false
        }
    }

    companion object {
        @Volatile private var instance: OwnLookStore? = null

        fun get(ctx: Context): OwnLookStore = instance ?: synchronized(this) {
            instance ?: OwnLookStore(try { FileKv(File(ctx.applicationContext.filesDir, OwnLook.DIR)) } catch (t: Throwable) { null })
                .also { instance = it }
        }
    }
}

/** The look this phone shows now: the parent's pick, or the child's own while he may choose. Never throws. */
fun lookInForce(ctx: Context): String = try {
    val own = OwnLookStore.get(ctx)
    StyleChoice.read(Kid.get(ctx).rules, own = { own.read() })
} catch (t: Throwable) {
    StyleChoice.DEFAULT
}

/** What the launcher menu needs for the entry: the look shown now and how to apply a tap. */
class OwnLookChoice(val shown: String, val onPick: (String) -> Unit)

/** The child-facing names: the parent's names, except "default" ("Stars": "Current" stops being true once he picks another). */
internal fun ownLookName(id: String): Int = when (id) {
    "light" -> R.string.ownlook_light
    "clay" -> R.string.ownlook_clay
    "plain" -> R.string.ownlook_plain
    "crisp" -> R.string.ownlook_crisp
    else -> R.string.ownlook_default
}

/** The picker as a dialog (from the long-press menu), in the same frame as the launcher's own menus. */
@Composable
fun OwnLookDialog(choice: OwnLookChoice, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.border(1.dp, KidBrushes.GlassEdge, KidShapes.Card),
        shape = KidShapes.Card,
        containerColor = KidColors.Menu,
        titleContentColor = KidColors.OnSurface,
        textContentColor = KidColors.OnSurface,
        confirmButton = { QuietButton(stringResource(R.string.close), onClose) },
        title = { Text(stringResource(R.string.ownlook_title), style = KidType.Title, textAlign = TextAlign.Center) },
        text = { OwnLookPicker(choice.shown, choice.onPick) },
    )
}

/** The five looks, three then two to a row; the one shown now is outlined and ticked. One tap applies it. */
@Composable
fun OwnLookPicker(shown: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
        for (row in KidStyles.ALL.chunked(3)) {
            Row(horizontalArrangement = Arrangement.spacedBy(KidSpacing.S)) {
                for (s in row) LookOption(s, selected = s.id == shown, modifier = Modifier.weight(1f)) { if (s.id != shown) onPick(s.id) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LookOption(s: KidStyle, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = LocalKidAccent.current
    val shape = RoundedCornerShape(16.dp)
    val name = stringResource(ownLookName(s.id))
    val ink = KidColors.OnSurface
    Column(
        modifier.heightIn(min = KidSpacing.MinTouch).clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) accent.primary else KidColors.GlassEdgeTop, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = name }
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KidSpacing.XS),
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(0.62f).clip(RoundedCornerShape(10.dp))) { drawLook(s) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (selected) Canvas(Modifier.size(13.dp)) {
                val w = size.minDimension
                val p = Path().apply { moveTo(0.12f * w, 0.54f * w); lineTo(0.40f * w, 0.80f * w); lineTo(0.90f * w, 0.22f * w) }
                drawPath(p, ink, style = Stroke(width = 0.16f * w, cap = StrokeCap.Round))
            }
            Text(name, style = KidType.Caption, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/**
 * A phone in miniature, drawn from that look's OWN tokens (not the one in force): its page and glow, a card
 * in its own card shape and edge, a line and a muted line of text, an accent button, the red emergency pill.
 */
private fun DrawScope.drawLook(s: KidStyle) {
    val c = s.colors
    val w = size.width
    val h = size.height
    val u = w / 100f
    drawRect(Brush.verticalGradient(listOf(c.nightTop, c.night, c.nightBottom)))
    if (s.sky == StyleSky.AURORA || s.sky == StyleSky.CLAY || s.sky == StyleSky.PAPER) {
        val o = Offset(w * 0.8f, 0f)
        drawCircle(Brush.radialGradient(listOf(s.full.primary.copy(alpha = 0.35f), Color.Transparent), o, w * 0.9f), w * 0.9f, o)
    }
    // a card, in this look's own card shape (scaled down: the miniature is about a fifth of a phone)
    val cardSize = Size(84 * u, h * 0.40f)
    val outline = s.shapes.card.createOutline(Size(cardSize.width * 2.2f, cardSize.height * 2.2f), layoutDirection, this)
    translate(8 * u, h * 0.16f) {
        scale(1f / 2.2f, pivot = Offset.Zero) {
            drawOutline(outline, Brush.verticalGradient(listOf(c.glassTop, c.glassBottom)))
            if (c.glassEdgeTop.alpha > 0f) drawOutline(outline, c.glassEdgeTop, style = Stroke(2.4f * u.coerceAtLeast(1f)))
        }
    }
    drawRoundRect(c.onSurface, Offset(18 * u, h * 0.23f), Size(58 * u, h * 0.045f), androidx.compose.ui.geometry.CornerRadius(h))
    drawRoundRect(c.onSurfaceMuted, Offset(18 * u, h * 0.31f), Size(40 * u, h * 0.035f), androidx.compose.ui.geometry.CornerRadius(h))
    drawRoundRect(s.full.primary, Offset(18 * u, h * 0.42f), Size(64 * u, h * 0.08f), androidx.compose.ui.geometry.CornerRadius(h))
    drawRoundRect(c.emergency, Offset(14 * u, h * 0.84f), Size(72 * u, h * 0.09f), androidx.compose.ui.geometry.CornerRadius(h))
}
