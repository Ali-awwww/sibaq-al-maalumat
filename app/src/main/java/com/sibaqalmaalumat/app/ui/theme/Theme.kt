package com.sibaqalmaalumat.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sibaqalmaalumat.app.R

/**
 * Sibaq design system — luxurious dark with gold (Ali's direction:
 * «داكن فخم بألوان ذهبية», for everyone).
 *
 * One system for every screen: warm near-black background, deep
 * bronze-brown cards, gold as the primary/action colour, warm ivory
 * text, champagne muted text, and emerald kept only as a secondary
 * accent (correct answers, progress). Cairo for display, Tajawal for
 * body. Every screen consumes these tokens through [MaterialTheme] —
 * no screen invents its own palette.
 *
 * Contrast (WCAG): gold on warm black 9.9:1, black on gold 10.8:1,
 * ivory on card 13+:1, champagne muted on card 8+:1. The light scheme
 * is the same identity on ivory (deep gold primary, white text 4.7:1).
 */
object SibaqColors {
    // Gold scale — the identity.
    val Gold = Color(0xFFE4B24F)
    val GoldLight = Color(0xFFFAD882)
    val GoldPale = Color(0xFFF3DFA8)
    val GoldDeep = Color(0xFF8A5A0B)
    val Bronze = Color(0xFF8A6D2F)

    // Emerald — secondary accent only.
    val Emerald = Color(0xFF10B981)
    val EmeraldLight = Color(0xFF4CE6AE)
    val EmeraldDeep = Color(0xFF066E4E)
    val RaceEmerald = Color(0xFF18B889)

    val Red = Color(0xFFFF8A80)
    val Blue = Color(0xFF7AB0FB)

    // Luxurious dark surfaces (warm, never blue/grey-black).
    val DarkBg = Color(0xFF0B0906)
    val DarkBgGlow = Color(0xFF1D1508)
    val DarkCard = Color(0xFF171208)
    val DarkCardRaised = Color(0xFF241B0E)
    val DarkOutline = Color(0xFF8A6D2F)
    val DarkOutlineVariant = Color(0xFF3A2E18)
    val DarkText = Color(0xFFF7EEDD)
    val DarkMuted = Color(0xFFC9B995)

    // Light identity: ivory + deep gold.
    val LightBg = Color(0xFFFAF3E3)
    val LightCard = Color(0xFFFFFDF7)
    val LightText = Color(0xFF211806)
    val LightMuted = Color(0xFF5C4D33)

    /** Fixed answer colours by position (SPEC §2.7-أ). */
    val AnswerRed = Color(0xFFE21B3C)
    val AnswerBlue = Color(0xFF1368CE)
    val AnswerYellow = Color(0xFFD89E00)
    val AnswerGreen = Color(0xFF26890C)
    val AnswerColors = listOf(AnswerRed, AnswerBlue, AnswerYellow, AnswerGreen)

    /** Gold sheen for hero surfaces and the primary call to action. */
    val GoldGradient: Brush
        get() = Brush.linearGradient(listOf(GoldLight, Gold, GoldDeep))

    /** Warm vignette behind every screen (applied once in navigation). */
    val BackgroundGradient: Brush
        get() = Brush.verticalGradient(listOf(DarkBgGlow, DarkBg, DarkBg))
}

/** Shared spacing / corner tokens so cards and buttons match everywhere. */
object SibaqDesign {
    val ScreenPadding = 16.dp
    val CardPadding = 16.dp
    val CardCorner = 18.dp
    val ButtonCorner = 16.dp
    val MinTouchTarget = 48.dp
}

private val DarkScheme = darkColorScheme(
    primary = SibaqColors.Gold,
    onPrimary = Color(0xFF1A1206),
    primaryContainer = SibaqColors.DarkCardRaised,
    onPrimaryContainer = SibaqColors.GoldPale,
    secondary = SibaqColors.EmeraldLight,
    onSecondary = Color(0xFF04110C),
    secondaryContainer = Color(0xFF0E2A20),
    onSecondaryContainer = Color(0xFFB9F2DC),
    tertiary = SibaqColors.GoldLight,
    onTertiary = Color(0xFF1A1206),
    background = SibaqColors.DarkBg,
    onBackground = SibaqColors.DarkText,
    surface = SibaqColors.DarkCard,
    onSurface = SibaqColors.DarkText,
    surfaceVariant = SibaqColors.DarkCardRaised,
    onSurfaceVariant = SibaqColors.DarkMuted,
    surfaceTint = SibaqColors.Gold,
    outline = SibaqColors.DarkOutline,
    outlineVariant = SibaqColors.DarkOutlineVariant,
    error = SibaqColors.Red,
    onError = Color(0xFF2A0605),
)

private val LightScheme = lightColorScheme(
    primary = SibaqColors.GoldDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF3DFA8),
    onPrimaryContainer = Color(0xFF3A2A08),
    secondary = SibaqColors.EmeraldDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8F2E6),
    onSecondaryContainer = Color(0xFF06301F),
    tertiary = SibaqColors.Bronze,
    onTertiary = Color.White,
    background = SibaqColors.LightBg,
    onBackground = SibaqColors.LightText,
    surface = SibaqColors.LightCard,
    onSurface = SibaqColors.LightText,
    surfaceVariant = Color(0xFFF0E3C4),
    onSurfaceVariant = SibaqColors.LightMuted,
    surfaceTint = SibaqColors.GoldDeep,
    outline = SibaqColors.Bronze,
    outlineVariant = Color(0xFFD9C69A),
    error = Color(0xFFB3261E),
    onError = Color.White,
)

val CairoFamily = FontFamily(
    Font(R.font.cairo_semibold, FontWeight.SemiBold),
    Font(R.font.cairo_bold, FontWeight.Bold),
    Font(R.font.cairo_extrabold, FontWeight.ExtraBold),
    Font(R.font.cairo_black, FontWeight.Black),
)

val TajawalFamily = FontFamily(
    Font(R.font.tajawal_regular, FontWeight.Normal),
    Font(R.font.tajawal_medium, FontWeight.Medium),
    Font(R.font.tajawal_bold, FontWeight.Bold),
    Font(R.font.tajawal_extrabold, FontWeight.ExtraBold),
)

private val SibaqShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(SibaqDesign.CardCorner),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/**
 * Theme entry point. [theme] is "dark" | "light" | "system"; dark is
 * the default identity. Cairo display + Tajawal body, one shape scale.
 */
@Composable
fun SibaqTheme(
    theme: String = "dark",
    content: @Composable () -> Unit,
) {
    val dark = when (theme) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        shapes = SibaqShapes,
        typography = MaterialTheme.typography.copy(
            displayLarge = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Black, fontSize = 36.sp, lineHeight = 44.sp),
            displayMedium = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 38.sp),
            displaySmall = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 34.sp),
            headlineLarge = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 32.sp),
            headlineMedium = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 29.sp),
            headlineSmall = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 27.sp),
            titleLarge = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 27.sp),
            titleMedium = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 25.sp),
            titleSmall = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp),
            bodyLarge = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 26.sp),
            bodyMedium = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 23.sp),
            bodySmall = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 20.sp),
            labelLarge = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 21.sp),
            labelMedium = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 19.sp),
            labelSmall = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 17.sp),
        ),
        content = content,
    )
}
