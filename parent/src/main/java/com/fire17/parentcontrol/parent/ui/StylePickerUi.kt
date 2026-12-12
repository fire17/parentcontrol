package com.fire17.parentcontrol.parent.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.StylePick
import com.fire17.parentcontrol.parent.logic.StylePickView

/*
 * "המראה בטלפון של הילד" on the child's page: one row that opens a small picker of the five looks. Each look
 * is an honest miniature drawn from that look's own tokens (page, a card, the accent, a line of text, the
 * red emergency pill), not a picture. The look in force is marked; one tap saves it as a normal passive edit
 * ([ParentController.applyRules]) through [run], the child page's own action wrapper (app lock, busy,
 * result line). A waiting pick is marked like a waiting mode. Built from Design.kt / RulesUi.kt parts.
 */

/**
 * The tokens a miniature is drawn from: a copy of each kid look's own values (kid ui/Styles.kt; the kid
 * module is a separate app, so the parent keeps these few colours; StylePickTest pins them to the kid's).
 */
internal class StyleSwatch(
    val id: String,
    val page: Color,
    val pageTop: Color,
    val card: Color,
    val edge: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val emergency: Color,
    val cardRadius: Float,
    val glow: Boolean,
)

internal val STYLE_SWATCHES: List<StyleSwatch> = listOf(
    StyleSwatch("default", Color(0xFF070B1E), Color(0xFF0B1433), Color(0xFF1C2547), Color(0x4DFFFFFF), Color(0xFFF4F7FF), Color(0xFFBAC4E2), Color(0xFF5EEAD4), Color(0xFFD42A3B), 28f, glow = true),
    StyleSwatch("light", Color(0xFFF6F5F1), Color(0xFFFBFAF7), Color(0xFFFFFFFF), Color(0xFFE7E5DF), Color(0xFF17191E), Color(0xFF5C606B), Color(0xFF0B7A5E), Color(0xFFD32F3A), 28f, glow = false),
    StyleSwatch("clay", Color(0xFFFFF3E8), Color(0xFFFFF7EF), Color(0xFFFFFBF6), Color(0xCCFFFFFF), Color(0xFF3B2F45), Color(0xFF6B5D77), Color(0xFF1B7F60), Color(0xFFD43C45), 34f, glow = true),
    StyleSwatch("plain", Color(0xFF121316), Color(0xFF121316), Color(0xFF1E1F23), Color(0x00FFFFFF), Color(0xFFECEDF0), Color(0xFFA9ACB5), Color(0xFF5CCB94), Color(0xFFD23A3D), 16f, glow = false),
    StyleSwatch("crisp", Color(0xFF000000), Color(0xFF000000), Color(0xFF0C0C0E), Color(0xFF2C2C32), Color(0xFFF4F4F6), Color(0xFFA3A3AB), Color(0xFF9EE0C6), Color(0xFFD8333D), 12f, glow = false),
)

internal fun styleName(id: String): Int = when (id) {
    "light" -> R.string.style_light
    "clay" -> R.string.style_clay
    "plain" -> R.string.style_plain
    "crisp" -> R.string.style_crisp
    else -> R.string.style_default
}

internal fun styleDesc(id: String): Int = when (id) {
    "light" -> R.string.style_light_desc
    "clay" -> R.string.style_clay_desc
    "plain" -> R.string.style_plain_desc
    "crisp" -> R.string.style_crisp_desc
    else -> R.string.style_default_desc
}

@Composable
internal fun StylePickerSection(controller: ParentController, child: Child, busy: Boolean, initialOpen: Boolean = false, run: (suspend () -> NetResult) -> Unit) {
    when (val v = StylePick.view(child)) {
        StylePickView.Hidden -> Unit
        StylePickView.NeedsKidUpdate -> {
            SectionLabel(stringResource(R.string.style_title))
            Message(stringResource(R.string.style_update_kid), Say.NOTE)
        }
        is StylePickView.Pick -> {
            var open by rememberSaveable(child.id) { mutableStateOf(initialOpen) }
            SectionLabel(stringResource(R.string.style_title))
            ToneCard(Tone.PLAIN) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val pc = LocalPColors.current
                    // The entry: the look shown now (or on its way), a miniature of it, and a fold.
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) { open = !open }.heightIn(min = 56.dp).padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StyleMiniature(swatch(v.shown), Modifier.size(width = 40.dp, height = 64.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(styleName(v.shown)), style = MaterialTheme.typography.titleMedium, color = pc.ink)
                            Text(stringResource(styleDesc(v.shown)), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                        }
                        FoldChevron(open, pc.outline, Modifier.size(18.dp))
                    }
                    if (open) {
                        StyleGrid(v.shown, enabled = !busy) { id ->
                            if (id != v.shown) {
                                val d = StylePick.draft(child, id)
                                if (d != null) run { controller.applyRules(child.id, d, child.v2.editFrom()) }
                            }
                        }
                        Text(stringResource(R.string.style_note), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                        MayChooseRow(v.choose, enabled = !busy) { on ->
                            StylePick.draftMayChoose(child, on)?.let { d -> run { controller.applyRules(child.id, d, child.v2.editFrom()) } }
                        }
                    } else if (v.choose?.on == true) {
                        Text(stringResource(R.string.ownlook_closed), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
                    }
                    if (v.waiting != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClockGlyph(Wait, Modifier.size(16.dp))
                        Text(stringResource(R.string.style_waiting), style = MaterialTheme.typography.bodySmall, color = Wait)
                    }
                }
            }
        }
    }
}

private fun swatch(id: String): StyleSwatch = STYLE_SWATCHES.firstOrNull { it.id == id } ?: STYLE_SWATCHES.first()

/** The five looks, three then two to a row; the one shown is outlined in ink and ticked. */
@Composable
private fun StyleGrid(shown: String, enabled: Boolean, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in STYLE_SWATCHES.chunked(3)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (s in row) StyleOption(s, selected = s.id == shown, enabled = enabled, modifier = Modifier.weight(1f)) { onPick(s.id) }
                repeat(3 - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun StyleOption(s: StyleSwatch, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val pc = LocalPColors.current
    val shape = RoundedCornerShape(16.dp)
    val name = stringResource(styleName(s.id))
    Column(
        modifier.clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) pc.ink else pc.hairline, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = name }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StyleMiniature(s, Modifier.fillMaxWidth().aspectRatio(0.62f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (selected) Canvas(Modifier.size(14.dp)) {
                val w = size.minDimension
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(0.12f * w, 0.54f * w); lineTo(0.40f * w, 0.80f * w); lineTo(0.90f * w, 0.22f * w) }
                drawPath(p, pc.ink, style = Stroke(width = 0.16f * w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            Text(name, style = MaterialTheme.typography.labelLarge, color = pc.ink, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

/**
 * A phone in miniature, drawn from the look's tokens: its page (with the glow if it has one), a card with
 * its edge and radius, a line of text and a muted line in its own colours, an accent pill, the red pill.
 */
@Composable
internal fun StyleMiniature(s: StyleSwatch, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(10.dp))) { drawMiniature(s) }
}

private fun DrawScope.drawMiniature(s: StyleSwatch) {
    val w = size.width
    val h = size.height
    val u = w / 100f
    drawRect(Brush.verticalGradient(listOf(s.pageTop, s.page)))
    if (s.glow) {
        val o = Offset(w * 0.8f, 0f)
        drawCircle(Brush.radialGradient(listOf(s.accent.copy(alpha = 0.35f), Color.Transparent), o, w * 0.9f), w * 0.9f, o)
    }
    // a card
    val r = CornerRadius(s.cardRadius * u * 0.45f)
    val cardTop = Offset(8 * u, h * 0.16f)
    val cardSize = Size(84 * u, h * 0.40f)
    drawRoundRect(s.card, cardTop, cardSize, r)
    if (s.edge.alpha > 0f) drawRoundRect(s.edge, cardTop, cardSize, r, style = Stroke(1.2f * u.coerceAtLeast(1f)))
    // a line of text and a muted line (as bars, in the text colours)
    drawRoundRect(s.text, Offset(18 * u, h * 0.23f), Size(58 * u, h * 0.045f), CornerRadius(h))
    drawRoundRect(s.muted, Offset(18 * u, h * 0.31f), Size(40 * u, h * 0.035f), CornerRadius(h))
    // the accent: a button on the card
    drawRoundRect(s.accent, Offset(18 * u, h * 0.42f), Size(64 * u, h * 0.08f), CornerRadius(h))
    // the emergency pill at the bottom, always red
    drawRoundRect(s.emergency, Offset(14 * u, h * 0.84f), Size(72 * u, h * 0.09f), CornerRadius(h))
}

/**
 * "The child may choose the look himself" (owner 2026-12-02 14:44): only the look on his phone, never what is
 * allowed. Saved as a normal passive edit (`look.childMayChoose`, same app lock / pending / conflict flow as a
 * pick). A child's app too old to act on it ([StylePick.FIRST_KID_CHOOSE]) gets one calm "update" line instead.
 */
@Composable
private fun MayChooseRow(choose: StylePickView.MayChoose?, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val pc = LocalPColors.current
    if (choose == null) {
        Message(stringResource(R.string.ownlook_update_kid), Say.NOTE)
        return
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.ownlook_switch), style = MaterialTheme.typography.titleSmall, color = pc.ink)
            Text(stringResource(R.string.ownlook_switch_desc), style = MaterialTheme.typography.bodySmall, color = pc.inkMuted)
        }
        androidx.compose.material3.Switch(checked = choose.on, enabled = enabled, onCheckedChange = onChange)
    }
    if (choose.on) Message(stringResource(R.string.ownlook_on), Say.NOTE)
    if (choose.waiting) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ClockGlyph(Wait, Modifier.size(16.dp))
        Text(stringResource(R.string.style_waiting), style = MaterialTheme.typography.bodySmall, color = Wait)
    }
}
