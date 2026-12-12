package com.fire17.parentcontrol.kid.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.core.Mode

/*
 * Kid app design tokens. Since styles (Styles.kt) every value is read from the style in force
 * ([KidStyles.current]); the "default" style is direction A, "Aurora glass" (its values: aurora() in Styles.kt).
 *
 * Everything visual lives here as VALUES: colour roles, one accent set per Mode, shapes, spacing,
 * type scale and motion timings. Another visual direction (B "Soft clay", C "Quiet light") is a
 * values change in this file, not a rewrite of the components or screens.
 *
 * Contrast notes (WCAG relative luminance, worst case = brightest aurora behind smoked glass):
 *  - OnSurface on glass        >= 7:1
 *  - OnSurfaceMuted on glass   >= 6:1   (secondary text)
 *  - OnSurfaceFaint on glass   ~3.8:1   (only for non-essential captions / large text)
 *  - OnEmergency on Emergency  ~5.0:1
 *  - OnLight on any accent      > 9:1   (dark text on bright accent fills)
 */

/** Raw colour roles. Never use a mode accent for meaning on its own: pair it with a shape or glyph. */
object KidColors {
    // Night sky
    val Night: Color get() = KidStyles.current.colors.night
    val NightTop: Color get() = KidStyles.current.colors.nightTop
    val NightBottom: Color get() = KidStyles.current.colors.nightBottom
    val Star: Color get() = KidStyles.current.colors.star

    // Smoked glass: a dark translucent tint (keeps text contrast over bright aurora) + a white edge.
    val GlassTop: Color get() = KidStyles.current.colors.glassTop
    val GlassBottom: Color get() = KidStyles.current.colors.glassBottom
    val GlassStrong: Color get() = KidStyles.current.colors.glassStrong
    val GlassEdgeTop: Color get() = KidStyles.current.colors.glassEdgeTop
    val GlassEdgeBottom: Color get() = KidStyles.current.colors.glassEdgeBottom
    val GlassHighlight: Color get() = KidStyles.current.colors.glassHighlight

    // Content on night / glass
    val OnSurface: Color get() = KidStyles.current.colors.onSurface
    val OnSurfaceMuted: Color get() = KidStyles.current.colors.onSurfaceMuted
    val OnSurfaceFaint: Color get() = KidStyles.current.colors.onSurfaceFaint
    /** Dark text for bright accent fills (primary buttons, done badges, avatars). */
    val OnLight: Color get() = KidStyles.current.colors.onLight

    // Neutral luminous accent (no mode): links, focus, primary buttons outside a mode context.
    val Ice: Color get() = KidStyles.current.colors.ice
    val LineGlow: Color get() = KidStyles.current.colors.lineGlow

    // Calling a parent: the same green in every mode, so "call" always looks like "call".
    val Call: Color get() = KidStyles.current.colors.call
    val OnCall: Color get() = KidStyles.current.colors.onCall

    // Status
    val Success: Color get() = KidStyles.current.colors.success
    val OnSuccess: Color get() = KidStyles.current.colors.onSuccess
    val Attention: Color get() = KidStyles.current.colors.attention
    val Warning: Color get() = KidStyles.current.colors.warning

    // Emergency: fixed, never mode-tinted.
    val Emergency: Color get() = KidStyles.current.colors.emergency
    val EmergencyDeep: Color get() = KidStyles.current.colors.emergencyDeep
    val EmergencyGlow: Color get() = KidStyles.current.colors.emergencyGlow
    val OnEmergency: Color get() = KidStyles.current.colors.onEmergency

    // Added with styles (Styles.kt): literals the screens drew before; in "default" each is that same literal.
    val Heart: Color get() = KidStyles.current.colors.heart
    val StarAvatar: Color get() = KidStyles.current.colors.starAvatar
    val Dock: Color get() = KidStyles.current.colors.dock
    val Menu: Color get() = KidStyles.current.colors.menu
    val Ghost: Color get() = KidStyles.current.colors.ghost
    val Press: Color get() = KidStyles.current.colors.press
}

/**
 * One accent set per Mode.
 * [primary] is luminous and safe for icons/lines/large text on night; [onPrimary] is the text/icon
 * colour ON a [primary] fill; [deep] is the shadow end of gradients; [aurora1..3] tint the sky;
 * [level] drives the 3-bar ModeMeter (3 = free, 2 = partial, 1 = limited, 0 = unknown).
 */
@Immutable
data class ModeAccent(
    val primary: Color,
    val onPrimary: Color,
    val deep: Color,
    val aurora1: Color,
    val aurora2: Color,
    val aurora3: Color,
    val level: Int,
    /** Peak aurora alpha: lower = calmer sky. */
    val glow: Float,
)

object KidAccents {
    /** חופשי — green-teal aurora, open sun. */
    val Full: ModeAccent get() = KidStyles.current.full

    /** חלקי — warm amber aurora, half-filled circle. */
    val Partial: ModeAccent get() = KidStyles.current.partial

    /** מוגבל — calm violet night, crescent moon. A quiet mode, not a punishment. */
    val Limited: ModeAccent get() = KidStyles.current.limited

    /** No mode known (before the first policy, or outside a mode context). */
    val Neutral: ModeAccent get() = KidStyles.current.neutral

    fun forMode(mode: Mode?): ModeAccent = when (mode) {
        Mode.FULL -> Full
        Mode.PARTIAL -> Partial
        Mode.LIMITED -> Limited
        null -> Neutral
    }
}

object KidShapes {
    val Card: Shape get() = KidStyles.current.shapes.card
    val Button: Shape get() = KidStyles.current.shapes.button
    val Row: Shape get() = KidStyles.current.shapes.row
    val Tile: Shape get() = KidStyles.current.shapes.tile
    val Small: Shape get() = KidStyles.current.shapes.small
    val Pill: Shape get() = KidStyles.current.shapes.pill
    /** Emergency: one fixed shape everywhere. */
    val Emergency: Shape get() = KidStyles.current.shapes.emergency

    /** Mode chip outline — a second, non-colour cue per mode. */
    val ModeFull: Shape get() = KidStyles.current.shapes.modeFull // open pill
    val ModePartial: Shape get() = KidStyles.current.shapes.modePartial // leaf
    val ModeLimited: Shape get() = KidStyles.current.shapes.modeLimited // calm tile

    fun forMode(mode: Mode?): Shape = when (mode) {
        Mode.FULL -> ModeFull
        Mode.PARTIAL -> ModePartial
        Mode.LIMITED -> ModeLimited
        null -> Card
    }
}

object KidSpacing {
    val XS = 4.dp
    val S = 8.dp
    val M = 12.dp
    val L = 16.dp
    val XL = 24.dp
    val XXL = 32.dp
    /** Screen side gutter. */
    val Gutter = 16.dp
    /** Smallest tap target for anything a child presses. */
    val MinTouch = 48.dp
    /** Call-a-parent / emergency targets (brief: at least 64 dp). */
    val BigTouch = 76.dp
    val EmergencyHeight = 68.dp
}

/** Type scale. System fonts only (Hebrew renders in the platform's Noto Sans Hebrew). */
object KidType {
    val Display: TextStyle get() = KidStyles.current.type.display
    val Headline: TextStyle get() = KidStyles.current.type.headline
    val Title: TextStyle get() = KidStyles.current.type.title
    val TitleSmall: TextStyle get() = KidStyles.current.type.titleSmall
    val Body: TextStyle get() = KidStyles.current.type.body
    val BodySmall: TextStyle get() = KidStyles.current.type.bodySmall
    val Label: TextStyle get() = KidStyles.current.type.label
    val Caption: TextStyle get() = KidStyles.current.type.caption
    /** Big names on call buttons. */
    val CallName: TextStyle get() = KidStyles.current.type.callName
    /** Emergency label. */
    val Emergency: TextStyle get() = KidStyles.current.type.emergency
}

/** Motion with restraint. Every animated component checks kidAnimationsEnabled() first. */
object KidMotion {
    /** One full aurora drift loop. Slow on purpose. */
    const val AuroraCycleMs = 28_000L
    /** Aurora frame pacing (~30 fps): slow drift does not need 60 fps, and it halves GPU work. */
    const val AuroraFrameMs = 33L
    const val ModeShiftMs = 1_200
    const val ScreenMs = 320
    const val PressMs = 110
    const val PressScale = 0.965f
}

/** Shared brushes/strokes, allocated once (never per frame). */
object KidBrushes {
    val GlassFill: Brush get() = KidStyles.current.brushes.glassFill
    val GlassEdge: Brush get() = KidStyles.current.brushes.glassEdge
    val GlassBorder: BorderStroke get() = KidStyles.current.brushes.glassBorder
    val Emergency: Brush get() = KidStyles.current.brushes.emergency
    val EmergencyEdge: Brush get() = KidStyles.current.brushes.emergencyEdge
    /** The thin light edge on a primary button (added with styles; default = the literal it had). */
    val ButtonEdge: Brush get() = KidStyles.current.brushes.buttonEdge
}

/** Material 3 mapping of the tokens, consumed by KidTheme. */
object KidMaterial {
    val colorScheme: ColorScheme get() = KidStyles.current.colorScheme
    val typography: Typography get() = KidStyles.current.typography
    val shapes: Shapes get() = KidStyles.current.materialShapes
}
