package com.sibaqalmaalumat.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sibaqalmaalumat.app.R

/** Sibaq theme (SPEC §6.3): emerald #10b981 / gold #e4b24f, Cairo + Tajawal. */
object SibaqColors {
    val Emerald = Color(0xFF10B981)
    val EmeraldLight = Color(0xFF4CE6AE)
    val EmeraldDeep = Color(0xFF066E4E)
    val Gold = Color(0xFFE4B24F)
    val GoldLight = Color(0xFFFAD882)
    val GoldDeep = Color(0xFF9C6A16)
    val RaceEmerald = Color(0xFF18B889)
    val Red = Color(0xFFF1787D)
    val Blue = Color(0xFF7AB0FB)
    val DarkBg = Color(0xFF04110C)
    val DarkCard = Color(0xFF0A1F18)
    val DarkText = Color(0xFFF3F9F5)
    val DarkMuted = Color(0xFFB6CDC1)
    val LightBg = Color(0xFFEEF5F0)
    val LightCard = Color(0xFFFFFFFF)
    val LightText = Color(0xFF0A1F18)
    val LightMuted = Color(0xFF4A6356)

    /** Kahoot-style fixed answer colours by position (SPEC §2.7-أ). */
    val AnswerRed = Color(0xFFE21B3C)
    val AnswerBlue = Color(0xFF1368CE)
    val AnswerYellow = Color(0xFFD89E00)
    val AnswerGreen = Color(0xFF26890C)
    val AnswerColors = listOf(AnswerRed, AnswerBlue, AnswerYellow, AnswerGreen)
}

private val DarkScheme = darkColorScheme(
    primary = SibaqColors.Emerald,
    onPrimary = Color.White,
    secondary = SibaqColors.Gold,
    onSecondary = Color.Black,
    background = SibaqColors.DarkBg,
    onBackground = SibaqColors.DarkText,
    surface = SibaqColors.DarkCard,
    onSurface = SibaqColors.DarkText,
    surfaceVariant = Color(0xFF123527),
    onSurfaceVariant = SibaqColors.DarkMuted,
    error = SibaqColors.Red,
    tertiary = SibaqColors.Blue,
)

private val LightScheme = lightColorScheme(
    primary = SibaqColors.EmeraldDeep,
    onPrimary = Color.White,
    secondary = SibaqColors.GoldDeep,
    onSecondary = Color.White,
    background = SibaqColors.LightBg,
    onBackground = SibaqColors.LightText,
    surface = SibaqColors.LightCard,
    onSurface = SibaqColors.LightText,
    surfaceVariant = Color(0xFFDCE9DF),
    onSurfaceVariant = SibaqColors.LightMuted,
    error = Color(0xFFB3261E),
    tertiary = Color(0xFF2F6FED),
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

/**
 * Theme entry point. [theme] is "dark" | "light" | "system".
 * Cairo for display text, Tajawal for body (SPEC §6.3).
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
    val scheme = if (dark) DarkScheme else LightScheme
    MaterialTheme(
        colorScheme = scheme,
        typography = MaterialTheme.typography.copy(
            displayLarge = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Black, fontSize = 32.sp),
            displayMedium = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp),
            displaySmall = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp),
            headlineLarge = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp),
            headlineMedium = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp),
            headlineSmall = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp),
            titleLarge = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp),
            titleMedium = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp),
            titleSmall = TextStyle(fontFamily = CairoFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
            bodyLarge = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Normal, fontSize = 17.sp),
            bodyMedium = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp),
            bodySmall = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp),
            labelLarge = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp),
            labelMedium = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp),
            labelSmall = TextStyle(fontFamily = TajawalFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp),
        ),
        content = content,
    )
}
