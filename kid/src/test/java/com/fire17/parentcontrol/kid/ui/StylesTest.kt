package com.fire17.parentcontrol.kid.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fire17.parentcontrol.core.RuleIds
import com.fire17.parentcontrol.kid.logic.StyleChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The looks (Styles.kt): the id -> tokens mapping, "default" = exactly the values the app had before styles,
 * the accessibility floor of every look (computed from the token values), and the live switch.
 */
class StylesTest {
    @After fun back() = KidStyles.follow("default")

    // ---------------------------------------------------------------- mapping

    @Test fun `ids - five shipped, valid on the wire, in step with StyleChoice, unknown is default`() {
        assertEquals(listOf("default", "light", "clay", "plain", "crisp"), KidStyles.ALL.map { it.id })
        assertEquals(StyleChoice.KNOWN, KidStyles.ALL.map { it.id }.toSet())
        for (s in KidStyles.ALL) assertTrue(s.id, RuleIds.isStyle(s.id))
        for (s in KidStyles.ALL) assertSame(s, KidStyles.of(s.id))
        for (id in listOf(null, "", "neon", "DEFAULT", "light ")) assertSame(KidStyles.Default, KidStyles.of(id))
        assertSame(KidStyles.Default, KidStyles.current) // what every phone shows until a parent picks
    }

    @Test fun `live - follow switches every token at once, unknown goes back to default`() {
        KidStyles.follow("crisp")
        assertEquals(Color(0xFF000000), KidColors.Night)
        assertSame(KidStyles.Crisp.full, KidAccents.Full)
        assertSame(KidStyles.Crisp.shapes.card, KidShapes.Card)
        assertSame(KidStyles.Crisp.type.body, KidType.Body)
        assertSame(KidStyles.Crisp.colorScheme, KidMaterial.colorScheme)
        KidStyles.follow("light")
        assertEquals(Color(0xFFF6F5F1), KidColors.Night)
        KidStyles.follow("no-such-look")
        assertSame(KidStyles.Default, KidStyles.current)
        assertEquals(Color(0xFF070B1E), KidColors.Night)
    }

    // ---------------------------------------------------------------- default = the app before styles

    @Test fun `default - every colour is the literal it was before`() {
        KidStyles.follow("default")
        val want = mapOf(
            "Night" to 0xFF070B1E, "NightTop" to 0xFF0B1433, "NightBottom" to 0xFF03050D, "Star" to 0xFFDCE6FF,
            "GlassTop" to 0x6B1A2347, "GlassBottom" to 0x5C0B1230, "GlassStrong" to 0x8C1A2347,
            "GlassEdgeTop" to 0x4DFFFFFF, "GlassEdgeBottom" to 0x12FFFFFF, "GlassHighlight" to 0x24FFFFFF,
            "OnSurface" to 0xFFF4F7FF, "OnSurfaceMuted" to 0xFFBAC4E2, "OnSurfaceFaint" to 0xFF8C96BA, "OnLight" to 0xFF06101F,
            "Ice" to 0xFF9BD8FF, "LineGlow" to 0xFF7DD3FC, "Call" to 0xFF4ADE80, "OnCall" to 0xFF052E16,
            "Success" to 0xFF6EE7B7, "OnSuccess" to 0xFF022C22, "Attention" to 0xFFFDBA74, "Warning" to 0xFFFCA5A5,
            "Emergency" to 0xFFD42A3B, "EmergencyDeep" to 0xFF9F1027, "EmergencyGlow" to 0xFFFF4D5E, "OnEmergency" to 0xFFFFFFFF,
            "Heart" to 0xFFF5A3E8, "StarAvatar" to 0xFF8CC8FF, "Menu" to 0xF2101736,
        )
        val got = mapOf(
            "Night" to KidColors.Night, "NightTop" to KidColors.NightTop, "NightBottom" to KidColors.NightBottom, "Star" to KidColors.Star,
            "GlassTop" to KidColors.GlassTop, "GlassBottom" to KidColors.GlassBottom, "GlassStrong" to KidColors.GlassStrong,
            "GlassEdgeTop" to KidColors.GlassEdgeTop, "GlassEdgeBottom" to KidColors.GlassEdgeBottom, "GlassHighlight" to KidColors.GlassHighlight,
            "OnSurface" to KidColors.OnSurface, "OnSurfaceMuted" to KidColors.OnSurfaceMuted, "OnSurfaceFaint" to KidColors.OnSurfaceFaint, "OnLight" to KidColors.OnLight,
            "Ice" to KidColors.Ice, "LineGlow" to KidColors.LineGlow, "Call" to KidColors.Call, "OnCall" to KidColors.OnCall,
            "Success" to KidColors.Success, "OnSuccess" to KidColors.OnSuccess, "Attention" to KidColors.Attention, "Warning" to KidColors.Warning,
            "Emergency" to KidColors.Emergency, "EmergencyDeep" to KidColors.EmergencyDeep, "EmergencyGlow" to KidColors.EmergencyGlow, "OnEmergency" to KidColors.OnEmergency,
            "Heart" to KidColors.Heart, "StarAvatar" to KidColors.StarAvatar, "Menu" to KidColors.Menu,
        )
        for ((k, v) in want) assertEquals(k, Color(v), got[k])
        // former inline literals in Launcher.kt / Components.kt
        assertEquals(Color.White.copy(alpha = 0.05f), KidColors.Dock)
        assertEquals(Color.White.copy(alpha = 0.12f), KidColors.Ghost)
        assertEquals(Color.White, KidColors.Press)
        val c = KidStyles.Default.colors
        assertEquals(Color(0x99FFFFFF), c.buttonEdgeTop); assertEquals(Color(0x1AFFFFFF), c.buttonEdgeBottom)
        assertEquals(Color(0x80FFFFFF), c.emergencyEdgeTop); assertEquals(Color(0x1AFFFFFF), c.emergencyEdgeBottom)
        // and its drawing switches: the aurora sky, no lift, the same breath and halo
        val d = KidStyles.Default
        assertEquals(StyleSky.AURORA, d.sky); assertEquals(StyleLift.NONE, d.lift)
        assertEquals(0.13f, d.breath); assertEquals(0.22f, d.emergencyHalo); assertTrue(d.dark)
        assertEquals(1f, d.glyphGlow); assertEquals(0f, KidStyles.Plain.glyphGlow) // plain: no glow at all
        assertEquals(0xFF070B1E.toInt(), d.coverArgb) // = BlockCover.NIGHT
    }

    @Test fun `default - accents, shapes and type are the values they were before`() {
        KidStyles.follow("default")
        assertEquals(
            ModeAccent(Color(0xFF5EEAD4), Color(0xFF042F2E), Color(0xFF0F766E), Color(0xFF14B8A6), Color(0xFF22C55E), Color(0xFF0EA5E9), 3, 0.46f),
            KidAccents.Full,
        )
        assertEquals(
            ModeAccent(Color(0xFFFCD34D), Color(0xFF422006), Color(0xFFB45309), Color(0xFFF59E0B), Color(0xFFFB923C), Color(0xFFFACC15), 2, 0.42f),
            KidAccents.Partial,
        )
        assertEquals(
            ModeAccent(Color(0xFFC4B5FD), Color(0xFF1E1046), Color(0xFF5B21B6), Color(0xFF7C3AED), Color(0xFF4F46E5), Color(0xFFC084FC), 1, 0.34f),
            KidAccents.Limited,
        )
        assertEquals(
            ModeAccent(Color(0xFF9BD8FF), Color(0xFF04213A), Color(0xFF1D4ED8), Color(0xFF2563EB), Color(0xFF0EA5E9), Color(0xFF6366F1), 0, 0.36f),
            KidAccents.Neutral,
        )
        assertEquals(RoundedCornerShape(28.dp), KidShapes.Card)
        assertEquals(RoundedCornerShape(24.dp), KidShapes.Button)
        assertEquals(RoundedCornerShape(20.dp), KidShapes.Row)
        assertEquals(RoundedCornerShape(22.dp), KidShapes.Tile)
        assertEquals(RoundedCornerShape(14.dp), KidShapes.Small)
        assertEquals(RoundedCornerShape(percent = 50), KidShapes.Pill)
        assertEquals(RoundedCornerShape(22.dp), KidShapes.Emergency)
        assertEquals(RoundedCornerShape(percent = 50), KidShapes.ModeFull)
        assertEquals(RoundedCornerShape(topStart = 28.dp, topEnd = 8.dp, bottomEnd = 28.dp, bottomStart = 8.dp), KidShapes.ModePartial)
        assertEquals(RoundedCornerShape(16.dp), KidShapes.ModeLimited)
        fun t(w: FontWeight, s: Int, l: Int) = Triple(w, s.sp, l.sp)
        fun of(x: androidx.compose.ui.text.TextStyle) = Triple(x.fontWeight, x.fontSize, x.lineHeight)
        assertEquals(t(FontWeight.Bold, 34, 40), of(KidType.Display))
        assertEquals(t(FontWeight.Bold, 28, 34), of(KidType.Headline))
        assertEquals(t(FontWeight.Bold, 22, 28), of(KidType.Title))
        assertEquals(t(FontWeight.SemiBold, 18, 24), of(KidType.TitleSmall))
        assertEquals(t(FontWeight.Normal, 17, 24), of(KidType.Body))
        assertEquals(t(FontWeight.Normal, 15, 21), of(KidType.BodySmall))
        assertEquals(t(FontWeight.SemiBold, 16, 20), of(KidType.Label))
        assertEquals(t(FontWeight.Medium, 13, 18), of(KidType.Caption))
        assertEquals(t(FontWeight.Bold, 24, 30), of(KidType.CallName))
        assertEquals(t(FontWeight.Bold, 22, 28), of(KidType.Emergency))
        for (x in listOf(KidType.Display, KidType.Body, KidType.Label)) assertEquals(androidx.compose.ui.text.font.FontFamily.SansSerif, x.fontFamily)
        val m = KidMaterial.colorScheme
        assertEquals(Color(0xFF9BD8FF), m.primary); assertEquals(Color(0xFF0C1230), m.surface); assertEquals(Color(0xFF4A5684), m.outline)
        assertEquals(Color(0xFF12305A), m.primaryContainer); assertEquals(Color(0xFF1B2349), m.surfaceContainerHighest)
        assertEquals(RoundedCornerShape(28.dp), KidMaterial.shapes.large)
        assertEquals(40.sp, KidMaterial.typography.displayLarge.fontSize)
    }

    // ---------------------------------------------------------------- the accessibility floor, from the tokens

    private fun lin(c: Float): Double = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun lum(c: Color): Double = 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    private fun over(fg: Color, bg: Color): Color =
        Color(fg.red * fg.alpha + bg.red * (1 - fg.alpha), fg.green * fg.alpha + bg.green * (1 - fg.alpha), fg.blue * fg.alpha + bg.blue * (1 - fg.alpha))
    private fun ratio(a: Color, b: Color): Double {
        val x = lum(a); val y = lum(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    /** The opaque surfaces body text sits on in [s]: the page (top, middle, bottom) and a card over each. */
    private fun surfaces(s: KidStyle): List<Pair<String, Color>> {
        val c = s.colors
        val pages = listOf("nightTop" to c.nightTop, "night" to c.night, "nightBottom" to c.nightBottom)
        val cards = pages.flatMap { (n, p) ->
            listOf("glassTop/$n" to over(c.glassTop, p), "glassBottom/$n" to over(c.glassBottom, p), "glassStrong/$n" to over(c.glassStrong, p),
                "glassTop+highlight/$n" to over(c.glassHighlight, over(c.glassTop, p)))
        }
        // The non-aurora skies tint the page with the mode colour: check the strongest tint too.
        val tinted = if (s.sky == StyleSky.PAPER || s.sky == StyleSky.CLAY) {
            listOf(s.full, s.partial, s.limited, s.neutral).flatMap { a ->
                listOf(a.aurora1, a.aurora2, a.aurora3).map { t -> "tint ${t.value}" to over(t.copy(alpha = a.glow * 0.55f), c.nightTop) }
            }
        } else emptyList()
        return pages + cards + tinted
    }

    @Test fun `contrast - body and muted text at least 4_5 to 1 on every surface of every look`() {
        for (s in KidStyles.ALL) {
            for ((name, bg) in surfaces(s)) {
                assertTrue("${s.id} onSurface on $name = ${ratio(s.colors.onSurface, bg)}", ratio(s.colors.onSurface, bg) >= 4.5)
                assertTrue("${s.id} onSurfaceMuted on $name = ${ratio(s.colors.onSurfaceMuted, bg)}", ratio(s.colors.onSurfaceMuted, bg) >= 4.5)
            }
        }
    }

    @Test fun `contrast - status words, call green and button labels hold 4_5 to 1 on cards`() {
        for (s in KidStyles.ALL) {
            val c = s.colors
            val card = over(c.glassTop, c.night)
            for ((n, fg) in listOf("success" to c.success, "warning" to c.warning, "call" to c.call)) {
                assertTrue("${s.id} $n = ${ratio(fg, card)}", ratio(fg, card) >= 4.5)
            }
            for (a in listOf(s.full, s.partial, s.limited, s.neutral)) {
                assertTrue("${s.id} onPrimary on primary ${ratio(a.onPrimary, a.primary)}", ratio(a.onPrimary, a.primary) >= 4.5)
                // the far end of the primary button's gradient (Components.PrimaryButton: lerp 0.30 towards deep)
                val end = androidx.compose.ui.graphics.lerp(a.primary, a.deep, 0.30f)
                assertTrue("${s.id} onPrimary on button end ${ratio(a.onPrimary, end)}", ratio(a.onPrimary, end) >= 4.5)
                // accent used as text/glyph on a card (QR code line, chip glyph)
                assertTrue("${s.id} primary on card ${ratio(a.primary, card)}", ratio(a.primary, card) >= 3.0)
            }
        }
    }

    @Test fun `emergency - unmistakably red in every look, white label at least 4_5 to 1, seen against the page`() {
        for (s in KidStyles.ALL) {
            val c = s.colors
            for (red in listOf(c.emergency, c.emergencyDeep)) {
                assertTrue("${s.id} red ${red.value}", red.red > 0.6f && red.green < 0.3f && red.blue < 0.3f)
                assertTrue("${s.id} white on red ${ratio(c.onEmergency, red)}", ratio(c.onEmergency, red) >= 4.5)
            }
            assertEquals(Color.White, c.onEmergency)
            assertTrue("${s.id} red vs page ${ratio(c.emergency, c.night)}", ratio(c.emergency, c.night) >= 3.0)
            // no mode accent is red: the emergency button stays the one red control on the block screen
            for (a in listOf(s.full, s.partial, s.limited, s.neutral)) {
                val p = a.primary
                assertTrue("${s.id} accent ${p.value} too close to red", !(p.red > 0.6f && p.green < 0.3f && p.blue < 0.3f))
            }
        }
    }

    @Test fun `looks differ in more than colour - surface treatment, shape and type`() {
        val all = KidStyles.ALL
        for (i in all.indices) for (j in i + 1 until all.size) {
            val a = all[i]; val b = all[j]
            val differs = listOf(
                a.sky != b.sky, a.lift != b.lift, a.shapes.card != b.shapes.card,
                a.type.headline.fontWeight != b.type.headline.fontWeight || a.type.headline.fontSize != b.type.headline.fontSize,
            ).count { it }
            assertTrue("${a.id} vs ${b.id}: only $differs non-colour differences", differs >= 2)
        }
        // dark looks get light bar icons, light looks dark ones
        assertEquals(listOf(true, false, false, true, true), all.map { it.dark })
        for (s in all) assertNotEquals(s.id, Color.Unspecified, s.colors.night)
    }
}
