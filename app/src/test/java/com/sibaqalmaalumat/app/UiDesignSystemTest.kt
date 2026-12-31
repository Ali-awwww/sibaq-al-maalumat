package com.sibaqalmaalumat.app

import androidx.compose.ui.graphics.Color
import com.sibaqalmaalumat.app.navigation.Route
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * Round-1 package C guards: route arguments are encoded (Arabic category
 * names must not corrupt navigation) and the luxurious dark-gold design
 * tokens keep WCAG contrast for the text placed on them.
 */
class UiDesignSystemTest {

    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double {
            val x = v.toDouble()
            return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun raceRouteEncodesArabicAndSpecialCharacters() {
        val route = Route.Race.build(
            mode = "training",
            category = "السيرة & التاريخ?",
            opponent = "siraj",
        )
        assertFalse("raw & would split arguments: $route", route.contains(" & "))
        assertFalse("raw ? would start a second query: $route", route.count { it == '?' } > 1)
        assertTrue(route.startsWith("race?mode=training&level=0"))
    }

    @Test
    fun goldDesignTokensMeetContrast() {
        // Gold primary text / buttons on the luxurious dark surfaces.
        assertTrue(contrast(SibaqColors.Gold, SibaqColors.DarkBg) >= 4.5)
        assertTrue(contrast(SibaqColors.Gold, SibaqColors.DarkCard) >= 4.5)
        assertTrue(contrast(Color(0xFF1A1206), SibaqColors.Gold) >= 4.5)
        // Ivory + champagne text on dark cards.
        assertTrue(contrast(SibaqColors.DarkText, SibaqColors.DarkCard) >= 4.5)
        assertTrue(contrast(SibaqColors.DarkMuted, SibaqColors.DarkCard) >= 4.5)
        // Secondary violet accent text on dark.
        assertTrue(contrast(SibaqColors.AccentLight, SibaqColors.DarkCard) >= 4.5)
        // Deep gold on the light identity.
        assertTrue(contrast(SibaqColors.GoldDeep, SibaqColors.LightBg) >= 4.5)
        assertTrue(contrast(Color.White, SibaqColors.GoldDeep) >= 4.5)
        // Answer colours with their chosen text colours.
        assertTrue(contrast(Color(0xFF1A1206), SibaqColors.AnswerYellow) >= 4.5)
        assertTrue(contrast(Color.White, SibaqColors.AnswerBlue) >= 4.5)
        assertTrue(contrast(Color.White, SibaqColors.AnswerRed) >= 4.5)
        assertTrue(contrast(Color.White, SibaqColors.AnswerGreen) >= 4.5)
    }
}
