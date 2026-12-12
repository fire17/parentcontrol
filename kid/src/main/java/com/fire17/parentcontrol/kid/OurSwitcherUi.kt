package com.fire17.parentcontrol.kid

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.kid.ui.KidColors
import com.fire17.parentcontrol.kid.ui.KidMotion
import com.fire17.parentcontrol.kid.ui.KidScreen
import com.fire17.parentcontrol.kid.ui.KidShapes
import com.fire17.parentcontrol.kid.ui.KidSpacing
import com.fire17.parentcontrol.kid.ui.KidType
import com.fire17.parentcontrol.kid.ui.LocalKidAccent
import com.fire17.parentcontrol.kid.ui.kidAnimationsEnabled
import kotlin.math.absoluteValue

/*
 * OUR app switcher, as the child sees it (owner, 2026-12-02: "in our switcher, we can only see apps
 * that are allowed, that are opened… state of the art and seamless… zooming into the app"). No title:
 * a card carousel of the apps allowed right now, most recently used first, each with the app's own
 * icon and name; tap = open it with a zoom from the card. One home button. An empty sky says so calmly.
 * Stateless (drawn on the Mac by the screenshot test); OurSwitcherActivity.kt feeds it.
 * Only the theme tokens by name (KidColors, KidType, KidSpacing, KidShapes, KidScreen).
 */

/** One card: an allowed app (its own label and icon). Never a locked app. */
class SwitcherCard(val pkg: String, val label: String, val icon: ImageBitmap?)

/**
 * [cards] null = not prepared yet (nothing drawn but the sky and the home button: no spinner).
 * [onOpen] gets the tapped card's bounds in the root view (for the zoom-in).
 */
@Composable
fun OurSwitcher(
    mode: Mode?,
    cards: List<SwitcherCard>?,
    onOpen: (pkg: String, bounds: Rect?) -> Unit,
    onHome: () -> Unit,
) {
    KidScreen(mode = mode, scroll = false) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                cards == null -> Unit
                cards.isEmpty() -> EmptySky()
                else -> Carousel(cards, onOpen)
            }
        }
        HomeButton(onHome)
    }
}

@Composable
private fun Carousel(cards: List<SwitcherCard>, onOpen: (String, Rect?) -> Unit) {
    val pager = rememberPagerState { cards.size }
    val animate = kidAnimationsEnabled()
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // The card fills most of the width; its neighbours peek in at the sides.
        val cardWidth = (maxWidth * 0.68f).coerceAtMost(320.dp)
        val side = (maxWidth - cardWidth) / 2
        val cardHeight = (maxHeight * 0.72f).coerceIn(260.dp, 460.dp)
        HorizontalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = side),
            pageSpacing = KidSpacing.M,
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            key = { cards[it].pkg },
        ) { page ->
            val f = if (animate) pageOffset(pager, page).absoluteValue.coerceIn(0f, 1f) else 0f
            Card(
                card = cards[page],
                modifier = Modifier
                    .heightIn(min = cardHeight, max = cardHeight)
                    .graphicsLayer {
                        val s = 1f - 0.12f * f
                        scaleX = s; scaleY = s
                        alpha = 1f - 0.35f * f
                    },
                onOpen = onOpen,
            )
        }
    }
}

private fun pageOffset(p: PagerState, page: Int): Float = (p.currentPage - page) + p.currentPageOffsetFraction

@Composable
private fun Card(card: SwitcherCard, modifier: Modifier, onOpen: (String, Rect?) -> Unit) {
    val accent = LocalKidAccent.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val animate = kidAnimationsEnabled()
    val scale by animateFloatAsState(
        if (pressed && animate) KidMotion.PressScale else 1f,
        tween(if (animate) KidMotion.PressMs else 0),
        label = "cardPress",
    )
    val bounds = remember { arrayOfNulls<Rect>(1) } // where the card is on screen, for the zoom-in
    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { bounds[0] = it.boundsInRoot() }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(KidShapes.Card)
            .background(Brush.verticalGradient(listOf(KidColors.GlassStrong, KidColors.GlassBottom)))
            .border(1.dp, Brush.verticalGradient(listOf(KidColors.GlassEdgeTop, KidColors.GlassEdgeBottom)), KidShapes.Card)
            .clickable(interactionSource = source, indication = null, role = Role.Button) { onOpen(card.pkg, bounds[0]) }
            .clearAndSetSemantics { contentDescription = card.label; role = Role.Button }
            .padding(KidSpacing.XL),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KidSpacing.L, Alignment.CenterVertically),
    ) {
        // A soft halo in the mode's accent behind the app's own icon.
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(168.dp)) {
                drawCircle(Brush.radialGradient(listOf(accent.primary.copy(alpha = 0.30f), accent.primary.copy(alpha = 0f))), radius = size.minDimension / 2)
            }
            if (card.icon != null) Image(card.icon, contentDescription = null, modifier = Modifier.size(112.dp))
            else Box(Modifier.size(112.dp).clip(KidShapes.Tile).background(KidColors.GlassTop))
        }
        Text(
            card.label, style = KidType.Title, color = KidColors.OnSurface,
            maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EmptySky() {
    Text(
        stringResource(R.string.sw2_empty),
        style = KidType.TitleSmall, color = KidColors.OnSurfaceMuted, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = KidSpacing.XL),
    )
}

@Composable
private fun HomeButton(onHome: () -> Unit) {
    val accent = LocalKidAccent.current
    val label = stringResource(R.string.sw2_home)
    Box(Modifier.fillMaxWidth().padding(bottom = KidSpacing.M), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .heightIn(min = KidSpacing.MinTouch + KidSpacing.S)
                .clip(KidShapes.Pill)
                .background(KidColors.GlassStrong)
                .border(1.dp, KidColors.GlassEdgeTop, KidShapes.Pill)
                .clickable(role = Role.Button, onClick = onHome)
                .clearAndSetSemantics { contentDescription = label; role = Role.Button }
                .padding(horizontal = KidSpacing.XL, vertical = KidSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KidSpacing.S),
        ) {
            Canvas(Modifier.size(22.dp)) { drawHouse(accent.primary) }
            Text(label, style = KidType.Label, color = KidColors.OnSurface)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHouse(tint: androidx.compose.ui.graphics.Color) {
    val w = size.width
    val h = size.height
    val p = Path().apply {
        moveTo(w * 0.12f, h * 0.48f)
        lineTo(w * 0.5f, h * 0.12f)
        lineTo(w * 0.88f, h * 0.48f)
        moveTo(w * 0.24f, h * 0.40f)
        lineTo(w * 0.24f, h * 0.88f)
        lineTo(w * 0.76f, h * 0.88f)
        lineTo(w * 0.76f, h * 0.40f)
    }
    drawPath(p, tint, style = Stroke(width = w * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(tint, radius = w * 0.06f, center = Offset(w * 0.5f, h * 0.66f))
}

// ---- The kid phone's own (PIN-gated) choice, inside the parent switches (Screens.kt ControlSection) ----

/** Regular / ours / blocked: one sentence for what is set now, three buttons, the chosen one filled. */
@Composable
internal fun SwitcherModeCard(kid: Kid, version: Long) {
    val mode = remember(version) { kid.switcherMode() }
    SwitcherModeCardView(mode) { kid.setSwitcherMode(it) }
}

@Composable
internal fun SwitcherModeCardView(mode: com.fire17.parentcontrol.core.SwitcherMode, onPick: (com.fire17.parentcontrol.core.SwitcherMode) -> Unit) {
    com.fire17.parentcontrol.kid.ui.SectionTitle(stringResource(R.string.sw_title))
    com.fire17.parentcontrol.kid.ui.GlassCard(Modifier.fillMaxWidth()) {
        com.fire17.parentcontrol.kid.ui.BodyText(stringResource(SwitcherWords.now(mode)))
        for (m in com.fire17.parentcontrol.core.SwitcherMode.entries) {
            if (m == mode) com.fire17.parentcontrol.kid.ui.PrimaryButton(stringResource(SwitcherWords.name(m)), onClick = {}, modifier = Modifier.fillMaxWidth())
            else com.fire17.parentcontrol.kid.ui.QuietButton(stringResource(SwitcherWords.name(m)), onClick = { onPick(m) }, modifier = Modifier.fillMaxWidth())
        }
    }
}

object SwitcherWords {
    fun now(m: com.fire17.parentcontrol.core.SwitcherMode): Int = when (m) {
        com.fire17.parentcontrol.core.SwitcherMode.REGULAR -> R.string.sw2_now_regular
        com.fire17.parentcontrol.core.SwitcherMode.OURS -> R.string.sw2_now_ours
        com.fire17.parentcontrol.core.SwitcherMode.BLOCKED -> R.string.sw2_now_blocked
    }

    fun name(m: com.fire17.parentcontrol.core.SwitcherMode): Int = when (m) {
        com.fire17.parentcontrol.core.SwitcherMode.REGULAR -> R.string.sw2_regular
        com.fire17.parentcontrol.core.SwitcherMode.OURS -> R.string.sw2_ours
        com.fire17.parentcontrol.core.SwitcherMode.BLOCKED -> R.string.sw2_blocked
    }
}
