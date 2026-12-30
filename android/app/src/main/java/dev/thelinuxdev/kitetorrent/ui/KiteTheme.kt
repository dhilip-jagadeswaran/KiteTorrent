package dev.thelinuxdev.kitetorrent.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.thelinuxdev.kitetorrent.R
import dev.thelinuxdev.kitetorrent.data.ThemeMode

/** Bundled Google Stitch typography families (`Wix Madefor Display`, `Instrument Sans`, `Red Hat Mono`). */
object KiteFonts {
    val Headline = FontFamily(
        Font(R.font.wix_madefor_display_semibold, FontWeight.SemiBold),
        Font(R.font.wix_madefor_display_bold, FontWeight.Bold)
    )
    val Body = FontFamily(
        Font(R.font.instrument_sans_regular, FontWeight.Normal),
        Font(R.font.instrument_sans_semibold, FontWeight.Medium),
        Font(R.font.instrument_sans_semibold, FontWeight.SemiBold),
        Font(R.font.instrument_sans_semibold, FontWeight.Bold)
    )
    val Mono = FontFamily(
        Font(R.font.red_hat_mono_medium, FontWeight.Normal),
        Font(R.font.red_hat_mono_medium, FontWeight.Medium),
        Font(R.font.red_hat_mono_medium, FontWeight.SemiBold)
    )

    val MonoSm = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum"
    )
}

private val KiteTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = KiteFonts.Headline,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = KiteFonts.Headline,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = KiteFonts.Headline,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = KiteFonts.Headline,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = KiteFonts.Headline,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = KiteFonts.Body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = KiteFonts.Body,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = KiteFonts.Body,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodySmall = TextStyle(
        fontFamily = KiteFonts.Body,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp
    ),
    labelLarge = TextStyle(
        fontFamily = KiteFonts.Body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = KiteFonts.Body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = KiteFonts.Body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp
    )
)

/** Exact Google Stitch Design System palette (`kitetorrent_design_system.md`). */
data class KitePalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceLow: Color,
    val surfaceContainer: Color,
    val surfaceSubtle: Color,
    val surfaceHighest: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val error: Color,
    val errorContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val outlineStrong: Color,
    val outline: Color
)

private val StitchLight = KitePalette(
    isDark = false,
    background = Color(0xFFF9F9FE),
    surface = Color(0xFFFFFFFF),
    surfaceLow = Color(0xFFF2F3FA),
    surfaceContainer = Color(0xFFECEEF5),
    surfaceSubtle = Color(0xFFE5E8F0),
    surfaceHighest = Color(0xFFDFE2EC),
    primary = Color(0xFF416189),
    onPrimary = Color(0xFFF8F8FF),
    primaryContainer = Color(0xFFA9C9F7),
    onPrimaryContainer = Color(0xFF204168),
    secondary = Color(0xFF546071),
    secondaryContainer = Color(0xFFD8E3F8),
    onSecondaryContainer = Color(0xFF475263),
    tertiaryContainer = Color(0xFFDACDFF),
    onTertiaryContainer = Color(0xFF4C436C),
    success = Color(0xFF236B4E),
    successContainer = Color(0xFFBCEAD3),
    onSuccessContainer = Color(0xFF0B3D29),
    error = Color(0xFFA83836),
    errorContainer = Color(0xFFFADAD9),
    warning = Color(0xFF9A6200),
    warningContainer = Color(0xFFFDECC8),
    textPrimary = Color(0xFF2E333A),
    textSecondary = Color(0xFF5B5F67),
    outlineStrong = Color(0xFF777B83),
    outline = Color(0xFFAEB2BB)
)

private val StitchDark = KitePalette(
    isDark = true,
    background = Color(0xFF0C0E12),
    surface = Color(0xFF161A1F),
    surfaceLow = Color(0xFF111418),
    surfaceContainer = Color(0xFF161A1F),
    surfaceSubtle = Color(0xFF1C2026),
    surfaceHighest = Color(0xFF21262D),
    primary = Color(0xFFB0C8EC),
    onPrimary = Color(0xFF2A415F),
    primaryContainer = Color(0xFF3D5472),
    onPrimaryContainer = Color(0xFFD4E4FF),
    secondary = Color(0xFFBCC7DB),
    secondaryContainer = Color(0xFF313C4C),
    onSecondaryContainer = Color(0xFFB4C0D4),
    tertiaryContainer = Color(0xFFDACDFF),
    onTertiaryContainer = Color(0xFF4C436C),
    success = Color(0xFF88D6B2),
    successContainer = Color(0xFF16513A),
    onSuccessContainer = Color(0xFFBCEAD3),
    error = Color(0xFFFA746F),
    errorContainer = Color(0xFF871F21),
    warning = Color(0xFFF6C465),
    warningContainer = Color(0xFF3C2D12),
    textPrimary = Color(0xFFE2E5EF),
    textSecondary = Color(0xFFA7ABB4),
    outlineStrong = Color(0xFF71767E),
    outline = Color(0xFF444850)
)

private val StitchAmoled = StitchDark.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF0B0D11),
    surfaceLow = Color(0xFF000000),
    surfaceContainer = Color(0xFF101318),
    surfaceSubtle = Color(0xFF171B22),
    surfaceHighest = Color(0xFF1F242C),
    outline = Color(0xFF2B303A)
)

val LocalKitePalette = staticCompositionLocalOf { StitchLight }

object KiteTheme {
    val palette: KitePalette
        @Composable get() = LocalKitePalette.current
}

private fun KitePalette.toColorScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceSubtle,
        onSurfaceVariant = textSecondary,
        error = error,
        errorContainer = errorContainer,
        outline = outlineStrong
    )
} else {
    lightColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceSubtle,
        onSurfaceVariant = textSecondary,
        error = error,
        errorContainer = errorContainer,
        outline = outlineStrong
    )
}

@Composable
fun KiteTorrentTheme(
    mode: ThemeMode,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val palette = when (mode) {
        ThemeMode.SYSTEM -> if (systemDark) StitchDark else StitchLight
        ThemeMode.LIGHT -> StitchLight
        ThemeMode.DARK -> StitchDark
        ThemeMode.AMOLED -> StitchAmoled
    }
    CompositionLocalProvider(LocalKitePalette provides palette) {
        MaterialTheme(
            colorScheme = palette.toColorScheme(),
            typography = KiteTypography,
            content = content
        )
    }
}
