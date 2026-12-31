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
 * Sibaq design system — luxurious dark violet with gold.
 *
 * One system for every screen: deep violet-black background, raised
 * plum-violet cards, gold as the primary/action colour, soft ivory-white
 * text, lavender muted text, and violet accent as a secondary highlight
 * (correct answers, progress). Cairo for display, Tajawal for body.
 * Every screen consumes these tokens through [MaterialTheme] — no screen
 * invents its own palette.
 *
 * Contrast (WCAG): gold on dark background >= 4.5:1, dark ink on gold
 * >= 4.5:1, primary text and muted text on card >= 4.5:1. The light scheme
 * preserves the same identity on soft lavender-ivory (deep gold primary,
 * white text >= 4.5:1).
 */
object SibaqColors {
    // Gold scale — the identity.
    val Gold = Color(0xFFE4B24F)
    val GoldLight = Color(0xFFFAD882)
    val GoldPale = Color(0xFFF3DFA8)
    val GoldDeep = Color(0xFF8A5A0B)
    val Bronze = Color(0xFF8A6D2F)

    // Violet accent — secondary highlight (progress, success, selections).
    val Accent = Color(0xFF8B5CF6)
    val AccentLight = Color(0xFFC4B5FD)
    val AccentDeep = Color(0xFF5B21B6)
    val RaceAccent = Color(0xFFA78BFA)

    val Red = Color(0xFFFF8A80)
    val Blue = Color(0xFF7AB0FB)

    // Luxurious dark violet surfaces (existing hex values preserved).
    val DarkBg = Color(0xFF0D0716)
    val DarkBgGlow = Color(0xFF241040)
    val DarkCard = Color(0xFF1A0F2E)
    val DarkCardRaised = Color(0xFF271845)
    val DarkOutline = Color(0xFF8A6D2F)
    val DarkOutlineVariant = Color(0xFF3B2A5E)
    val DarkText = Color(0xFFF5EFFF)
    val DarkMuted = Color(0xFFC9B8E8)

    // Light identity: ivory + deep gold.
    val LightBg = Color(0xFFF6F1FF)
    val LightCard = Color(0xFFFFFDF7)
    val LightText = Color(0xFF1D1030)
    val LightMuted = Color(0xFF55466E)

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
    secondary = SibaqColors.AccentLight,
    onSecondary = Color(0xFF150A2E),
    secondaryContainer = Color(0xFF2A1650),
    onSecondaryContainer = Color(0xFFE9E2FF),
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
    secondary = SibaqColors.AccentDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9E2FF),
    onSecondaryContainer = Color(0xFF2A1650),
    tertiary = SibaqColors.Bronze,
    onTertiary = Color.White,
    background = SibaqColors.LightBg,
    onBackground = SibaqColors.LightText,
    surface = SibaqColors.LightCard,
    onSurface = SibaqColors.LightText,
    surfaceVariant = Color(0xFFE9E0FA),
    onSurfaceVariant = SibaqColors.LightMuted,
    surfaceTint = SibaqColors.GoldDeep,
    outline = SibaqColors.Bronze,
    outlineVariant = Color(0xFFC9B8E8),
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
