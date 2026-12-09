package com.nova.ai.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.nova.ai.core.AppLanguage
import com.nova.ai.data.prefs.ThemeMode

object NovaColors {
    val Black = Color(0xFF05060F)
    val Midnight = Color(0xFF0B1026)
    val MidnightHigh = Color(0xFF131A3A)
    val Electric = Color(0xFF2F6BFF)
    val Cyan = Color(0xFF5CE1FF)
    val Purple = Color(0xFF7B2FF7)
    val Magenta = Color(0xFFC04BFF)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFFF4D6D)
    val TextHigh = Color(0xFFF2F5FF)
    val TextMid = Color(0xFFA8B3D6)
    val GlassFill = Color(0x1AFFFFFF)
    val GlassStroke = Color(0x33FFFFFF)

    val accentBrush = Brush.linearGradient(listOf(Electric, Purple))
    val backgroundBrush = Brush.verticalGradient(listOf(Black, Midnight, Black))
    val lightBackgroundBrush = Brush.verticalGradient(listOf(Color(0xFFF4F6FF), Color(0xFFE6EBFF)))
}

private val Dark = darkColorScheme(
    primary = NovaColors.Electric, onPrimary = Color.White, secondary = NovaColors.Purple, onSecondary = Color.White,
    tertiary = NovaColors.Cyan, background = NovaColors.Black, onBackground = NovaColors.TextHigh,
    surface = NovaColors.Midnight, onSurface = NovaColors.TextHigh, surfaceVariant = NovaColors.MidnightHigh,
    onSurfaceVariant = NovaColors.TextMid, error = NovaColors.Danger, outline = NovaColors.GlassStroke,
    surfaceContainer = NovaColors.MidnightHigh, surfaceContainerHigh = Color(0xFF1A2250),
)
private val Light = lightColorScheme(
    primary = NovaColors.Electric, secondary = NovaColors.Purple, tertiary = Color(0xFF0091C2),
    background = Color(0xFFF4F6FF), surface = Color.White, surfaceVariant = Color(0xFFE6EBFF),
    onSurfaceVariant = Color(0xFF4A5480), error = Color(0xFFD81B4A),
)

private val typography = Typography(
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Light, fontSize = 34.sp, letterSpacing = 0.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 16.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp),
)

val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.HEBREW }
val LocalDarkTheme = staticCompositionLocalOf { true }

/** Inline bilingual text for Compose: t("שלום", "Hello"). */
@Composable fun t(he: String, en: String): String = if (LocalAppLanguage.current == AppLanguage.HEBREW) he else en

@Composable
fun NovaTheme(theme: ThemeMode, language: AppLanguage, content: @Composable () -> Unit) {
    val dark = when (theme) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> isSystemInDarkTheme() }
    CompositionLocalProvider(
        LocalAppLanguage provides language,
        LocalDarkTheme provides dark,
        // Hebrew is fully RTL regardless of the system locale.
        LocalLayoutDirection provides if (language == AppLanguage.HEBREW) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = typography, content = content)
    }
}
