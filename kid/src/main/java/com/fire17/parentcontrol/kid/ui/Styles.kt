package com.fire17.parentcontrol.kid.ui

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fire17.parentcontrol.core.Mode

/*
 * Kid app looks ("styles"; owner 2026-12-02 14:44 and 2026-12-03 02:29: "keep the current style as the main
 * style"). The parent picks one per child (`rules.look.style`); the kid follows it live (Kid.changed() ->
 * [KidStyles.follow]). Every token in Tokens.kt (KidColors, KidAccents, KidShapes, KidType, KidBrushes,
 * KidMaterial) is now a getter over [KidStyles.current], a Compose snapshot state: a screen that reads a token
 * recomposes / redraws by itself when the style changes. Names and signatures in Tokens.kt are unchanged.
 *
 * Five looks, all with the same controls in the same places (only values and surface treatment change):
 *  - "default": Aurora glass, EXACTLY the values the app had before (the main style; what every phone shows
 *    until a parent picks another, and for unknown ids / v1-only rules). Pinned by StylesTest.
 *  - "light":  quiet paper. Warm near-white page, white cards lifted by a soft shadow, one mode glow at the top.
 *  - "clay":   soft clay. Cream page with soft matte colour blobs, very round cards with a warm clay shadow.
 *  - "plain":  a plain everyday phone. Flat dark-neutral surfaces, system-like type, no glow, no ornament.
 *  - "crisp":  premium minimal. True black, hairline edges, small radii, light display type, one quiet accent.
 * No brand, logo, wallpaper or icon set of any phone maker: generic tokens and vector drawing only.
 * Accessibility floor (StylesTest): body text >= 4.5:1 on every surface, emergency red and white-on-red >= 4.5:1.
 */

/** What is drawn behind the screen. */
enum class StyleSky { AURORA, PAPER, CLAY, PLAIN, BLACK }

/** How a card is lifted off the page. */
enum class StyleLift { NONE, SOFT, CLAY }

/** The colour roles (same names as [KidColors]); the last group was literals in the screens before. */
@Immutable
class StyleColors(
    val night: Color,
    val nightTop: Color,
    val nightBottom: Color,
    val star: Color,
    val glassTop: Color,
    val glassBottom: Color,
    val glassStrong: Color,
    val glassEdgeTop: Color,
    val glassEdgeBottom: Color,
    val glassHighlight: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val onSurfaceFaint: Color,
    val onLight: Color,
    val ice: Color,
    val lineGlow: Color,
    val call: Color,
    val onCall: Color,
    val success: Color,
    val onSuccess: Color,
    val attention: Color,
    val warning: Color,
    val emergency: Color,
    val emergencyDeep: Color,
    val emergencyGlow: Color,
    val onEmergency: Color,
    // Added with styles. In "default" each is exactly the literal the screen used before.
    val heart: Color,
    val starAvatar: Color,
    val dock: Color,
    val menu: Color,
    val ghost: Color,
    val press: Color,
    val buttonEdgeTop: Color,
    val buttonEdgeBottom: Color,
    val emergencyEdgeTop: Color,
    val emergencyEdgeBottom: Color,
    val shadow: Color,
)

@Immutable
class StyleShapes(
    val card: Shape,
    val button: Shape,
    val row: Shape,
    val tile: Shape,
    val small: Shape,
    val pill: Shape,
    val emergency: Shape,
    val modeFull: Shape,
    val modePartial: Shape,
    val modeLimited: Shape,
)

@Immutable
class StyleType(
    val display: TextStyle,
    val headline: TextStyle,
    val title: TextStyle,
    val titleSmall: TextStyle,
    val body: TextStyle,
    val bodySmall: TextStyle,
    val label: TextStyle,
    val caption: TextStyle,
    val callName: TextStyle,
    val emergency: TextStyle,
)

/** Brushes of one style, allocated once per style (never per frame). */
class StyleBrushes(c: StyleColors) {
    val glassFill: Brush = Brush.verticalGradient(listOf(c.glassTop, c.glassBottom))
    val glassEdge: Brush = Brush.verticalGradient(listOf(c.glassEdgeTop, c.glassEdgeBottom))
    val glassBorder = BorderStroke(1.dp, glassEdge)
    val emergency: Brush = Brush.verticalGradient(listOf(c.emergency, c.emergencyDeep))
    val emergencyEdge: Brush = Brush.verticalGradient(listOf(c.emergencyEdgeTop, c.emergencyEdgeBottom))
    val buttonEdge: Brush = Brush.verticalGradient(listOf(c.buttonEdgeTop, c.buttonEdgeBottom))
}

/** One complete look. */
@Immutable
class KidStyle(
    /** The id carried in `rules.look.style` (RuleIds.isStyle). */
    val id: String,
    /** Light text on dark surfaces (light system-bar icons). */
    val dark: Boolean,
    val sky: StyleSky,
    val lift: StyleLift,
    /** The accent's soft breath in a card's upper corner (0 = none). */
    val breath: Float,
    /** Alpha of the red halo around the emergency button (0 = none). */
    val emergencyHalo: Float,
    /** Soft glows behind drawn glyphs (clock face, block shield, clock hands): 1 = as designed, 0 = none. */
    val glyphGlow: Float = 1f,
    val colors: StyleColors,
    val full: ModeAccent,
    val partial: ModeAccent,
    val limited: ModeAccent,
    val neutral: ModeAccent,
    val shapes: StyleShapes,
    val type: StyleType,
    val materialShapes: Shapes,
    scheme: () -> ColorScheme,
) {
    val colorScheme: ColorScheme by lazy(scheme)
    val typography: Typography by lazy { materialTypography(type) }
    val brushes: StyleBrushes by lazy { StyleBrushes(colors) }

    /** The page colour as an ARGB int, for the overlay window drawn outside Compose (BlockCover). */
    val coverArgb: Int get() = colors.night.toArgb()

    fun accent(mode: Mode?): ModeAccent = when (mode) {
        Mode.FULL -> full
        Mode.PARTIAL -> partial
        Mode.LIMITED -> limited
        null -> neutral
    }
}

/** The catalogue shipped in the kid app, and the style in force (a snapshot state: reads recompose). */
object KidStyles {
    val Default: KidStyle = aurora()
    val Light: KidStyle = light()
    val Clay: KidStyle = clay()
    val Plain: KidStyle = plain()
    val Crisp: KidStyle = crisp()

    /** In the order the parent's picker shows them. */
    val ALL: List<KidStyle> = listOf(Default, Light, Clay, Plain, Crisp)

    /** Unknown, null or empty id -> [Default]. */
    fun of(id: String?): KidStyle = ALL.firstOrNull { it.id == id } ?: Default

    private val state = mutableStateOf(Default)

    /** The style every token reads now. */
    val current: KidStyle get() = state.value

    /** Switch to [id] (unknown -> default). Writes only when it changes; any thread. */
    fun follow(id: String?) {
        val next = of(id)
        if (state.value !== next) state.value = next
    }
}

/**
 * Keeps [KidStyles.current] on the look the parent chose (`rules.look.style`, StyleChoice). Called first in
 * KidTheme: every stored change bumps Kid.version, so a new style shows on every kid screen at once, no restart.
 * The write happens before anything below reads a token, and is a no-op when the look did not change.
 */
@Composable
fun FollowKidStyle() {
    val ctx = LocalContext.current
    val kid = remember { com.fire17.parentcontrol.kid.Kid.get(ctx) }
    val version by kid.version.collectAsState()
    // The child's own look (StyleChooserUi.kt) counts only while the rules say he may choose (StyleChoice).
    val own = remember { com.fire17.parentcontrol.kid.OwnLookStore.get(ctx) }
    val ownVersion by own.version.collectAsState()
    val id = remember(version, ownVersion) { com.fire17.parentcontrol.kid.logic.StyleChoice.read(kid.rules, own = { own.read() }) }
    KidStyles.follow(id)
}

// ---- drawing used by Components.kt for the non-aurora looks -------------------------------------

/** The page behind a screen for [StyleSky.PAPER] / [StyleSky.CLAY] / [StyleSky.PLAIN] / [StyleSky.BLACK]. */
@Composable
internal fun StyleSkyCanvas(style: KidStyle, accent: ModeAccent, modifier: Modifier) {
    val shift = tween<Color>(KidMotion.ModeShiftMs)
    val c1 by animateColorAsState(accent.aurora1, shift, label = "sky1")
    val c2 by animateColorAsState(accent.aurora2, shift, label = "sky2")
    val c3 by animateColorAsState(accent.aurora3, shift, label = "sky3")
    val glow by animateFloatAsState(accent.glow, tween(KidMotion.ModeShiftMs), label = "skyGlow")
    val colors = style.colors
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(colors.nightTop, colors.night, colors.nightBottom)))
        when (style.sky) {
            StyleSky.PAPER -> {
                // One soft glow of the mode at the top of the page; everything else stays neutral.
                val o = Offset(w * 0.5f, 0f)
                val r = w * 1.1f
                drawCircle(Brush.radialGradient(listOf(c1.copy(alpha = glow * 0.55f), Color.Transparent), o, r), r, o)
            }
            StyleSky.CLAY -> {
                // Three matte clay blobs (still: calm, no motion), the biggest in the mode's colour.
                blob(Offset(w * 0.94f, h * 0.04f), w * 0.46f, c1, glow * 0.55f)
                blob(Offset(w * 0.02f, h * 0.58f), w * 0.30f, c2, glow * 0.40f)
                blob(Offset(w * 0.82f, h * 0.99f), w * 0.48f, c3, glow * 0.40f)
            }
            StyleSky.AURORA, StyleSky.PLAIN, StyleSky.BLACK -> Unit
        }
    }
}

private fun DrawScope.blob(center: Offset, r: Float, c: Color, a: Float) {
    drawCircle(
        Brush.radialGradient(0f to c.copy(alpha = a), 0.70f to c.copy(alpha = a * 0.85f), 1f to c.copy(alpha = 0f), center = center, radius = r),
        r, center,
    )
}

/**
 * Lifts a surface off the page: nothing for flat looks (returns this modifier unchanged, so the default
 * look draws exactly as before), a soft paper shadow, or a longer warm clay shadow. Drawn with stacked
 * outlines (no blur, no elevation API), so it looks the same on every API level.
 */
internal fun Modifier.styleLift(shape: Shape): Modifier {
    val s = KidStyles.current
    if (s.lift == StyleLift.NONE) return this
    val clay = s.lift == StyleLift.CLAY
    val shadow = s.colors.shadow
    return this.drawBehind {
        val layers = if (clay) 4 else 3
        for (i in 1..layers) {
            val grow = (if (clay) 1.6f else 1.0f).dp.toPx() * i
            val dy = (if (clay) 2.6f else 1.2f).dp.toPx() * i
            val o = shape.createOutline(Size(size.width + grow * 2, size.height + grow * 2), layoutDirection, this)
            translate(-grow, dy - grow) { drawOutline(o, shadow.copy(alpha = if (clay) 0.055f else 0.035f)) }
        }
    }
}

/**
 * Status / navigation bar icons that stay readable on the page: light icons on dark looks, dark icons on
 * light ones. HomeActivity already set light icons in onCreate, so the first run with a dark look does nothing.
 */
@Composable
fun KidSystemBars(activity: ComponentActivity) {
    val dark = KidStyles.current.dark
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(dark) {
        val skip = first[0] && dark
        first[0] = false
        if (skip) return@LaunchedEffect
        val t = android.graphics.Color.TRANSPARENT
        try {
            activity.enableEdgeToEdge(
                statusBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                navigationBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
            )
        } catch (e: Throwable) { /* bars keep their icons: looks only */ }
    }
}

// ---- the five looks -------------------------------------------------------------------------------

private val Family = FontFamily.SansSerif

private fun ts(weight: FontWeight, size: Int, line: Int, spacing: TextUnit = TextUnit.Unspecified) =
    TextStyle(fontFamily = Family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing)

/** Material type derived from a style's scale (the same derivation the app always used). */
private fun materialTypography(t: StyleType) = Typography(
    displayLarge = t.display.copy(fontSize = 40.sp, lineHeight = 46.sp),
    displayMedium = t.display,
    displaySmall = t.display.copy(fontSize = 30.sp, lineHeight = 36.sp),
    headlineLarge = t.headline.copy(fontSize = 30.sp, lineHeight = 36.sp),
    headlineMedium = t.headline,
    headlineSmall = t.headline.copy(fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = t.title,
    titleMedium = t.titleSmall,
    titleSmall = t.label,
    bodyLarge = t.body,
    bodyMedium = t.bodySmall,
    bodySmall = t.caption,
    labelLarge = t.label,
    labelMedium = t.label.copy(fontSize = 14.sp, lineHeight = 18.sp),
    labelSmall = t.caption.copy(fontSize = 12.sp, lineHeight = 16.sp),
)

private fun shapes(card: Int, button: Int, row: Int, tile: Int, small: Int, emergency: Shape, partial: Shape, limited: Int) = StyleShapes(
    card = RoundedCornerShape(card.dp),
    button = RoundedCornerShape(button.dp),
    row = RoundedCornerShape(row.dp),
    tile = RoundedCornerShape(tile.dp),
    small = RoundedCornerShape(small.dp),
    pill = RoundedCornerShape(percent = 50),
    emergency = emergency,
    modeFull = RoundedCornerShape(percent = 50),
    modePartial = partial,
    modeLimited = RoundedCornerShape(limited.dp),
)

private fun materialShapes(xs: Int, s: Int, m: Int, l: Int, xl: Int) = Shapes(
    extraSmall = RoundedCornerShape(xs.dp),
    small = RoundedCornerShape(s.dp),
    medium = RoundedCornerShape(m.dp),
    large = RoundedCornerShape(l.dp),
    extraLarge = RoundedCornerShape(xl.dp),
)

/** Material roles for the looks other than "default" (the text field on the PIN screen, dialogs). */
private fun scheme(dark: Boolean, c: StyleColors, n: ModeAccent, p: ModeAccent, l: ModeAccent): ColorScheme =
    if (dark) {
        darkColorScheme(
            primary = n.primary, onPrimary = n.onPrimary, primaryContainer = c.glassStrong, onPrimaryContainer = c.onSurface,
            secondary = l.primary, onSecondary = l.onPrimary, secondaryContainer = c.glassStrong, onSecondaryContainer = c.onSurface,
            tertiary = p.primary, onTertiary = p.onPrimary, tertiaryContainer = c.glassStrong, onTertiaryContainer = c.onSurface,
            background = c.night, onBackground = c.onSurface, surface = c.glassTop, onSurface = c.onSurface,
            surfaceVariant = c.glassStrong, onSurfaceVariant = c.onSurfaceMuted, surfaceTint = n.primary,
            inverseSurface = c.onSurface, inverseOnSurface = c.night, inversePrimary = n.deep,
            error = c.warning, onError = c.night, errorContainer = c.glassStrong, onErrorContainer = c.warning,
            outline = c.onSurfaceFaint, outlineVariant = c.onSurfaceFaint.copy(alpha = 0.4f), scrim = Color(0xFF000000),
            surfaceBright = c.glassStrong, surfaceDim = c.night, surfaceContainerLowest = c.night, surfaceContainerLow = c.glassTop,
            surfaceContainer = c.glassTop, surfaceContainerHigh = c.glassStrong, surfaceContainerHighest = c.glassStrong,
        )
    } else {
        lightColorScheme(
            primary = n.primary, onPrimary = n.onPrimary, primaryContainer = c.glassStrong, onPrimaryContainer = c.onSurface,
            secondary = l.primary, onSecondary = l.onPrimary, secondaryContainer = c.glassStrong, onSecondaryContainer = c.onSurface,
            tertiary = p.primary, onTertiary = p.onPrimary, tertiaryContainer = c.glassStrong, onTertiaryContainer = c.onSurface,
            background = c.night, onBackground = c.onSurface, surface = c.glassTop, onSurface = c.onSurface,
            surfaceVariant = c.nightBottom, onSurfaceVariant = c.onSurfaceMuted, surfaceTint = n.primary,
            inverseSurface = c.onSurface, inverseOnSurface = c.night, inversePrimary = n.deep,
            error = c.warning, onError = Color(0xFFFFFFFF), errorContainer = c.nightBottom, onErrorContainer = c.warning,
            outline = c.onSurfaceFaint, outlineVariant = c.onSurfaceFaint.copy(alpha = 0.4f), scrim = Color(0xFF000000),
            surfaceBright = c.glassTop, surfaceDim = c.nightBottom, surfaceContainerLowest = c.glassTop, surfaceContainerLow = c.glassTop,
            surfaceContainer = c.glassTop, surfaceContainerHigh = c.glassStrong, surfaceContainerHighest = c.nightBottom,
        )
    }

/** "default": Aurora glass. Every value here is the literal Tokens.kt / the screens had before styles. */
private fun aurora(): KidStyle {
    val c = StyleColors(
        night = Color(0xFF070B1E), nightTop = Color(0xFF0B1433), nightBottom = Color(0xFF03050D), star = Color(0xFFDCE6FF),
        glassTop = Color(0x6B1A2347), glassBottom = Color(0x5C0B1230), glassStrong = Color(0x8C1A2347),
        glassEdgeTop = Color(0x4DFFFFFF), glassEdgeBottom = Color(0x12FFFFFF), glassHighlight = Color(0x24FFFFFF),
        onSurface = Color(0xFFF4F7FF), onSurfaceMuted = Color(0xFFBAC4E2), onSurfaceFaint = Color(0xFF8C96BA), onLight = Color(0xFF06101F),
        ice = Color(0xFF9BD8FF), lineGlow = Color(0xFF7DD3FC), call = Color(0xFF4ADE80), onCall = Color(0xFF052E16),
        success = Color(0xFF6EE7B7), onSuccess = Color(0xFF022C22), attention = Color(0xFFFDBA74), warning = Color(0xFFFCA5A5),
        emergency = Color(0xFFD42A3B), emergencyDeep = Color(0xFF9F1027), emergencyGlow = Color(0xFFFF4D5E), onEmergency = Color(0xFFFFFFFF),
        heart = Color(0xFFF5A3E8), starAvatar = Color(0xFF8CC8FF), dock = Color.White.copy(alpha = 0.05f), menu = Color(0xF2101736),
        ghost = Color.White.copy(alpha = 0.12f), press = Color.White,
        buttonEdgeTop = Color(0x99FFFFFF), buttonEdgeBottom = Color(0x1AFFFFFF),
        emergencyEdgeTop = Color(0x80FFFFFF), emergencyEdgeBottom = Color(0x1AFFFFFF), shadow = Color.Transparent,
    )
    val full = ModeAccent(
        primary = Color(0xFF5EEAD4), onPrimary = Color(0xFF042F2E), deep = Color(0xFF0F766E),
        aurora1 = Color(0xFF14B8A6), aurora2 = Color(0xFF22C55E), aurora3 = Color(0xFF0EA5E9), level = 3, glow = 0.46f,
    )
    val partial = ModeAccent(
        primary = Color(0xFFFCD34D), onPrimary = Color(0xFF422006), deep = Color(0xFFB45309),
        aurora1 = Color(0xFFF59E0B), aurora2 = Color(0xFFFB923C), aurora3 = Color(0xFFFACC15), level = 2, glow = 0.42f,
    )
    val limited = ModeAccent(
        primary = Color(0xFFC4B5FD), onPrimary = Color(0xFF1E1046), deep = Color(0xFF5B21B6),
        aurora1 = Color(0xFF7C3AED), aurora2 = Color(0xFF4F46E5), aurora3 = Color(0xFFC084FC), level = 1, glow = 0.34f,
    )
    val neutral = ModeAccent(
        primary = Color(0xFF9BD8FF), onPrimary = Color(0xFF04213A), deep = Color(0xFF1D4ED8),
        aurora1 = Color(0xFF2563EB), aurora2 = Color(0xFF0EA5E9), aurora3 = Color(0xFF6366F1), level = 0, glow = 0.36f,
    )
    val type = StyleType(
        display = ts(FontWeight.Bold, 34, 40), headline = ts(FontWeight.Bold, 28, 34), title = ts(FontWeight.Bold, 22, 28),
        titleSmall = ts(FontWeight.SemiBold, 18, 24), body = ts(FontWeight.Normal, 17, 24), bodySmall = ts(FontWeight.Normal, 15, 21),
        label = ts(FontWeight.SemiBold, 16, 20), caption = ts(FontWeight.Medium, 13, 18),
        callName = ts(FontWeight.Bold, 24, 30), emergency = ts(FontWeight.Bold, 22, 28),
    )
    return KidStyle(
        id = "default", dark = true, sky = StyleSky.AURORA, lift = StyleLift.NONE, breath = 0.13f, emergencyHalo = 0.22f,
        colors = c, full = full, partial = partial, limited = limited, neutral = neutral,
        shapes = shapes(
            card = 28, button = 24, row = 20, tile = 22, small = 14, emergency = RoundedCornerShape(22.dp),
            partial = RoundedCornerShape(topStart = 28.dp, topEnd = 8.dp, bottomEnd = 28.dp, bottomStart = 8.dp), limited = 16,
        ),
        type = type,
        materialShapes = materialShapes(10, 14, 20, 28, 32),
        scheme = {
            darkColorScheme(
                primary = c.ice,
                onPrimary = c.onLight,
                primaryContainer = Color(0xFF12305A),
                onPrimaryContainer = Color(0xFFD6EEFF),
                secondary = limited.primary,
                onSecondary = limited.onPrimary,
                secondaryContainer = Color(0xFF24204A),
                onSecondaryContainer = Color(0xFFEDE9FE),
                tertiary = partial.primary,
                onTertiary = partial.onPrimary,
                tertiaryContainer = Color(0xFF3D2A08),
                onTertiaryContainer = Color(0xFFFEF3C7),
                background = c.night,
                onBackground = c.onSurface,
                surface = Color(0xFF0C1230),
                onSurface = c.onSurface,
                surfaceVariant = Color(0xFF1A2142),
                onSurfaceVariant = c.onSurfaceMuted,
                surfaceTint = c.ice,
                inverseSurface = c.onSurface,
                inverseOnSurface = c.night,
                inversePrimary = Color(0xFF1D4ED8),
                error = c.warning,
                onError = Color(0xFF3B0A10),
                errorContainer = Color(0xFF4A1220),
                onErrorContainer = Color(0xFFFFDADF),
                outline = Color(0xFF4A5684),
                outlineVariant = Color(0xFF262E52),
                scrim = Color(0xFF000000),
                surfaceBright = Color(0xFF222A52),
                surfaceDim = Color(0xFF070B1E),
                surfaceContainerLowest = Color(0xFF050817),
                surfaceContainerLow = Color(0xFF0C1230),
                surfaceContainer = Color(0xFF111838),
                surfaceContainerHigh = Color(0xFF151C40),
                surfaceContainerHighest = Color(0xFF1B2349),
            )
        },
    )
}

/** "light": quiet paper. White cards on a warm page, soft shadow, one mode glow, calm semibold type. */
private fun light(): KidStyle {
    val c = StyleColors(
        night = Color(0xFFF6F5F1), nightTop = Color(0xFFFBFAF7), nightBottom = Color(0xFFEFEEE8), star = Color(0x00FFFFFF),
        glassTop = Color(0xFFFFFFFF), glassBottom = Color(0xFFFFFFFF), glassStrong = Color(0xFFFFFFFF),
        glassEdgeTop = Color(0xFFE7E5DF), glassEdgeBottom = Color(0xFFE7E5DF), glassHighlight = Color(0x00FFFFFF),
        onSurface = Color(0xFF17191E), onSurfaceMuted = Color(0xFF5C606B), onSurfaceFaint = Color(0xFF8B8F98), onLight = Color(0xFFFFFFFF),
        ice = Color(0xFF1E5BD8), lineGlow = Color(0xFF1E5BD8), call = Color(0xFF15803D), onCall = Color(0xFFFFFFFF),
        success = Color(0xFF157A4C), onSuccess = Color(0xFFFFFFFF), attention = Color(0xFFB45309), warning = Color(0xFFB42318),
        emergency = Color(0xFFD32F3A), emergencyDeep = Color(0xFFB3202B), emergencyGlow = Color(0xFFE5383B), onEmergency = Color(0xFFFFFFFF),
        heart = Color(0xFFD6336C), starAvatar = Color(0xFF2563EB), dock = Color(0xB3FFFFFF), menu = Color(0xFAFFFFFF),
        ghost = Color(0x14000000), press = Color.Black,
        buttonEdgeTop = Color(0x33FFFFFF), buttonEdgeBottom = Color(0x00FFFFFF),
        emergencyEdgeTop = Color(0x40FFFFFF), emergencyEdgeBottom = Color(0x00FFFFFF), shadow = Color(0xFF1B1D22),
    )
    val full = ModeAccent(Color(0xFF0B7A5E), Color(0xFFFFFFFF), Color(0xFF065C46), Color(0xFF1FA971), Color(0xFF1E6BFF), Color(0xFF1FA971), 3, 0.18f)
    val partial = ModeAccent(Color(0xFF9A5C00), Color(0xFFFFFFFF), Color(0xFF754400), Color(0xFFE8912B), Color(0xFFE8912B), Color(0xFFE8912B), 2, 0.18f)
    val limited = ModeAccent(Color(0xFF5B3FD1), Color(0xFFFFFFFF), Color(0xFF4329A8), Color(0xFF6C5CE7), Color(0xFF6C5CE7), Color(0xFF6C5CE7), 1, 0.16f)
    val neutral = ModeAccent(Color(0xFF1E5BD8), Color(0xFFFFFFFF), Color(0xFF1747A8), Color(0xFF1E6BFF), Color(0xFF1E6BFF), Color(0xFF1E6BFF), 0, 0.16f)
    val type = StyleType(
        display = ts(FontWeight.Light, 34, 40), headline = ts(FontWeight.SemiBold, 28, 34), title = ts(FontWeight.SemiBold, 22, 28),
        titleSmall = ts(FontWeight.SemiBold, 18, 24), body = ts(FontWeight.Normal, 17, 24), bodySmall = ts(FontWeight.Normal, 15, 21),
        label = ts(FontWeight.SemiBold, 16, 20), caption = ts(FontWeight.Medium, 13, 18),
        callName = ts(FontWeight.SemiBold, 24, 30), emergency = ts(FontWeight.Bold, 22, 28),
    )
    return KidStyle(
        id = "light", dark = false, sky = StyleSky.PAPER, lift = StyleLift.SOFT, breath = 0f, emergencyHalo = 0.12f,
        colors = c, full = full, partial = partial, limited = limited, neutral = neutral,
        shapes = shapes(
            card = 28, button = 24, row = 20, tile = 22, small = 14, emergency = RoundedCornerShape(percent = 50),
            partial = RoundedCornerShape(topStart = 28.dp, topEnd = 8.dp, bottomEnd = 28.dp, bottomStart = 8.dp), limited = 16,
        ),
        type = type,
        materialShapes = materialShapes(10, 14, 20, 28, 32),
        scheme = { scheme(false, c, neutral, partial, limited) },
    )
}

/** "clay": soft, warm, rounded. Cream page with matte blobs, very round cards with a warm clay shadow, bold type. */
private fun clay(): KidStyle {
    val c = StyleColors(
        night = Color(0xFFFFF3E8), nightTop = Color(0xFFFFF7EF), nightBottom = Color(0xFFFCE6D6), star = Color(0x00FFFFFF),
        glassTop = Color(0xFFFFFBF6), glassBottom = Color(0xFFFFF5EC), glassStrong = Color(0xFFFFFFFF),
        glassEdgeTop = Color(0xCCFFFFFF), glassEdgeBottom = Color(0x00FFFFFF), glassHighlight = Color(0x66FFFFFF),
        onSurface = Color(0xFF3B2F45), onSurfaceMuted = Color(0xFF6B5D77), onSurfaceFaint = Color(0xFF958AA0), onLight = Color(0xFFFFFFFF),
        ice = Color(0xFF2F6CC0), lineGlow = Color(0xFF2F6CC0), call = Color(0xFF16753F), onCall = Color(0xFFFFFFFF),
        success = Color(0xFF1C7A55), onSuccess = Color(0xFFFFFFFF), attention = Color(0xFFA75A06), warning = Color(0xFFB0322E),
        emergency = Color(0xFFD43C45), emergencyDeep = Color(0xFFB52A33), emergencyGlow = Color(0xFFFF5A5F), onEmergency = Color(0xFFFFFFFF),
        heart = Color(0xFFD2477F), starAvatar = Color(0xFF2F7FD0), dock = Color(0x99FFFFFF), menu = Color(0xFAFFF9F3),
        ghost = Color(0x1A3B2F45), press = Color(0xFF3B2F45),
        buttonEdgeTop = Color(0x59FFFFFF), buttonEdgeBottom = Color(0x00FFFFFF),
        emergencyEdgeTop = Color(0x59FFFFFF), emergencyEdgeBottom = Color(0x00FFFFFF), shadow = Color(0xFF8A5A44),
    )
    val full = ModeAccent(Color(0xFF1B7F60), Color(0xFFFFFFFF), Color(0xFF0F5E46), Color(0xFF5CC8A8), Color(0xFF7EC4FF), Color(0xFFFFB547), 3, 0.42f)
    val partial = ModeAccent(Color(0xFFA75A06), Color(0xFFFFFFFF), Color(0xFF7E4200), Color(0xFFFFB547), Color(0xFFFF9EB5), Color(0xFF5CC8A8), 2, 0.42f)
    val limited = ModeAccent(Color(0xFF6A54D6), Color(0xFFFFFFFF), Color(0xFF4E3AB0), Color(0xFF9C8CF0), Color(0xFF7EC4FF), Color(0xFFFF9EB5), 1, 0.40f)
    val neutral = ModeAccent(Color(0xFF2F6CC0), Color(0xFFFFFFFF), Color(0xFF1F4F96), Color(0xFF7EC4FF), Color(0xFF9C8CF0), Color(0xFFFFB547), 0, 0.40f)
    val type = StyleType(
        display = ts(FontWeight.Bold, 34, 40), headline = ts(FontWeight.Bold, 28, 34), title = ts(FontWeight.Bold, 22, 28),
        titleSmall = ts(FontWeight.Bold, 18, 24), body = ts(FontWeight.Normal, 17, 24), bodySmall = ts(FontWeight.Normal, 15, 21),
        label = ts(FontWeight.Bold, 16, 20), caption = ts(FontWeight.SemiBold, 13, 18),
        callName = ts(FontWeight.Bold, 24, 30), emergency = ts(FontWeight.ExtraBold, 22, 28),
    )
    return KidStyle(
        id = "clay", dark = false, sky = StyleSky.CLAY, lift = StyleLift.CLAY, breath = 0.10f, emergencyHalo = 0.16f,
        colors = c, full = full, partial = partial, limited = limited, neutral = neutral,
        shapes = shapes(
            card = 34, button = 30, row = 26, tile = 26, small = 18, emergency = RoundedCornerShape(percent = 50),
            partial = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp, bottomEnd = 14.dp, bottomStart = 14.dp), limited = 22,
        ),
        type = type,
        materialShapes = materialShapes(14, 18, 24, 32, 36),
        scheme = { scheme(false, c, neutral, partial, limited) },
    )
}

/** "plain": an everyday phone. Flat dark-neutral surfaces, no border, no glow, medium system-like type. */
private fun plain(): KidStyle {
    val bg = Color(0xFF121316)
    val c = StyleColors(
        night = bg, nightTop = bg, nightBottom = bg, star = Color(0x00FFFFFF),
        glassTop = Color(0xFF1E1F23), glassBottom = Color(0xFF1E1F23), glassStrong = Color(0xFF26272C),
        glassEdgeTop = Color(0x00FFFFFF), glassEdgeBottom = Color(0x00FFFFFF), glassHighlight = Color(0x00FFFFFF),
        onSurface = Color(0xFFECEDF0), onSurfaceMuted = Color(0xFFA9ACB5), onSurfaceFaint = Color(0xFF767A84), onLight = Color(0xFF0B0C0E),
        ice = Color(0xFF8DB3F5), lineGlow = Color(0xFF8DB3F5), call = Color(0xFF5CCB72), onCall = Color(0xFF06210F),
        success = Color(0xFF6FD3A0), onSuccess = Color(0xFF062014), attention = Color(0xFFEDB45A), warning = Color(0xFFF2A3A0),
        emergency = Color(0xFFD23A3D), emergencyDeep = Color(0xFFD23A3D), emergencyGlow = Color(0xFFE5484D), onEmergency = Color(0xFFFFFFFF),
        heart = Color(0xFFF29BC3), starAvatar = Color(0xFF8DB3F5), dock = Color(0xFF1A1B1E), menu = Color(0xFF1E1F23),
        ghost = Color(0x1FFFFFFF), press = Color.White,
        buttonEdgeTop = Color(0x00FFFFFF), buttonEdgeBottom = Color(0x00FFFFFF),
        emergencyEdgeTop = Color(0x00FFFFFF), emergencyEdgeBottom = Color(0x00FFFFFF), shadow = Color.Transparent,
    )
    fun flat(p: Long, on: Long, level: Int) = ModeAccent(Color(p), Color(on), Color(p), Color(p), Color(p), Color(p), level, 0f)
    val full = flat(0xFF5CCB94, 0xFF0B1F15, 3)
    val partial = flat(0xFFEDB45A, 0xFF2A1A00, 2)
    val limited = flat(0xFFA99CF2, 0xFF1B1440, 1)
    val neutral = flat(0xFF8DB3F5, 0xFF0A1B36, 0)
    val type = StyleType(
        display = ts(FontWeight.Normal, 32, 38), headline = ts(FontWeight.Medium, 26, 32), title = ts(FontWeight.Medium, 20, 26),
        titleSmall = ts(FontWeight.Medium, 17, 23), body = ts(FontWeight.Normal, 16, 23), bodySmall = ts(FontWeight.Normal, 14, 20),
        label = ts(FontWeight.Medium, 15, 20), caption = ts(FontWeight.Normal, 12, 16),
        callName = ts(FontWeight.Medium, 21, 27), emergency = ts(FontWeight.Bold, 20, 26),
    )
    return KidStyle(
        id = "plain", dark = true, sky = StyleSky.PLAIN, lift = StyleLift.NONE, breath = 0f, emergencyHalo = 0f, glyphGlow = 0f,
        colors = c, full = full, partial = partial, limited = limited, neutral = neutral,
        shapes = shapes(
            card = 16, button = 14, row = 14, tile = 14, small = 10, emergency = RoundedCornerShape(14.dp),
            partial = RoundedCornerShape(topStart = 16.dp, topEnd = 6.dp, bottomEnd = 16.dp, bottomStart = 6.dp), limited = 8,
        ),
        type = type,
        materialShapes = materialShapes(6, 10, 12, 16, 20),
        scheme = { scheme(true, c, neutral, partial, limited) },
    )
}

/** "crisp": premium minimal. True black, hairline edges, small radii, light display type, one restrained accent. */
private fun crisp(): KidStyle {
    val c = StyleColors(
        night = Color(0xFF000000), nightTop = Color(0xFF000000), nightBottom = Color(0xFF000000), star = Color(0x00FFFFFF),
        glassTop = Color(0xFF0C0C0E), glassBottom = Color(0xFF0C0C0E), glassStrong = Color(0xFF111114),
        glassEdgeTop = Color(0xFF2C2C32), glassEdgeBottom = Color(0xFF2C2C32), glassHighlight = Color(0x00FFFFFF),
        onSurface = Color(0xFFF4F4F6), onSurfaceMuted = Color(0xFFA3A3AB), onSurfaceFaint = Color(0xFF75757D), onLight = Color(0xFF000000),
        ice = Color(0xFFE6E8EE), lineGlow = Color(0xFFE6E8EE), call = Color(0xFF7BD88F), onCall = Color(0xFF04140A),
        success = Color(0xFF8EDDB5), onSuccess = Color(0xFF03140C), attention = Color(0xFFEBCF8E), warning = Color(0xFFF5A8A8),
        emergency = Color(0xFFD8333D), emergencyDeep = Color(0xFFD8333D), emergencyGlow = Color(0xFFE5484D), onEmergency = Color(0xFFFFFFFF),
        heart = Color(0xFFF0B3D0), starAvatar = Color(0xFFB8CCF5), dock = Color(0xFF0C0C0E), menu = Color(0xFF0C0C0E),
        ghost = Color(0x1AFFFFFF), press = Color.White,
        buttonEdgeTop = Color(0x00FFFFFF), buttonEdgeBottom = Color(0x00FFFFFF),
        emergencyEdgeTop = Color(0x00FFFFFF), emergencyEdgeBottom = Color(0x00FFFFFF), shadow = Color.Transparent,
    )
    fun quiet(p: Long, on: Long, level: Int) = ModeAccent(Color(p), Color(on), Color(p), Color(p), Color(p), Color(p), level, 0f)
    val full = quiet(0xFF9EE0C6, 0xFF06140F, 3)
    val partial = quiet(0xFFEBCF8E, 0xFF1E1500, 2)
    val limited = quiet(0xFFC7BFF6, 0xFF150F33, 1)
    val neutral = quiet(0xFFE6E8EE, 0xFF0A0A0C, 0)
    val type = StyleType(
        display = ts(FontWeight.Light, 36, 42), headline = ts(FontWeight.Light, 30, 36), title = ts(FontWeight.Normal, 22, 28),
        titleSmall = ts(FontWeight.Medium, 17, 23), body = ts(FontWeight.Normal, 17, 24), bodySmall = ts(FontWeight.Normal, 15, 21),
        label = ts(FontWeight.Medium, 15, 20, 0.2.sp), caption = ts(FontWeight.Medium, 12, 16, 0.3.sp),
        callName = ts(FontWeight.Normal, 23, 29), emergency = ts(FontWeight.SemiBold, 21, 27, 0.2.sp),
    )
    return KidStyle(
        id = "crisp", dark = true, sky = StyleSky.BLACK, lift = StyleLift.NONE, breath = 0f, emergencyHalo = 0f, glyphGlow = 0f,
        colors = c, full = full, partial = partial, limited = limited, neutral = neutral,
        shapes = shapes(
            card = 12, button = 12, row = 10, tile = 12, small = 8, emergency = RoundedCornerShape(12.dp),
            partial = RoundedCornerShape(topStart = 12.dp, topEnd = 3.dp, bottomEnd = 12.dp, bottomStart = 3.dp), limited = 4,
        ),
        type = type,
        materialShapes = materialShapes(4, 8, 10, 12, 14),
        scheme = { scheme(true, c, neutral, partial, limited) },
    )
}
