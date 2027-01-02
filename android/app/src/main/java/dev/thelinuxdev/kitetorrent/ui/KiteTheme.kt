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

private val KiteTypography = kiteTypography(KiteFonts.Headline, KiteFonts.Body)
private val DeviceTypography = kiteTypography(FontFamily.Default, FontFamily.Default)

private fun kiteTypography(headline: FontFamily, body: FontFamily) = Typography(
    headlineLarge = TextStyle(
        fontFamily = headline,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = headline,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = headline,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = headline,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = headline,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodySmall = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp
    ),
    labelLarge = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = body,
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
    background = Color(0xFFF6F8FC),
    surface = Color(0xFFFFFFFF),
    surfaceLow = Color(0xFFF0F4FA),
    surfaceContainer = Color(0xFFE9EFF8),
    surfaceSubtle = Color(0xFFE2E8F2),
    surfaceHighest = Color(0xFFD8E1EE),
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFF8FAFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF475569),
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = Color(0xFF334155),
    tertiaryContainer = Color(0xFFE5DCFF),
    onTertiaryContainer = Color(0xFF44376A),
    success = Color(0xFF0D7A4E),
    successContainer = Color(0xFFCCF3E2),
    onSuccessContainer = Color(0xFF064E3B),
    error = Color(0xFFA83836),
    errorContainer = Color(0xFFFADAD9),
    warning = Color(0xFF9A6200),
    warningContainer = Color(0xFFFDECC8),
    textPrimary = Color(0xFF161E2B),
    textSecondary = Color(0xFF525F72),
    outlineStrong = Color(0xFF6B7789),
    outline = Color(0xFFB5C0D0)
)

private val StitchDark = KitePalette(
    isDark = true,
    background = Color(0xFF070A10),
    surface = Color(0xFF0E131D),
    surfaceLow = Color(0xFF0A0D14),
    surfaceContainer = Color(0xFF111724),
    surfaceSubtle = Color(0xFF161E2E),
    surfaceHighest = Color(0xFF1C2638),
    primary = Color(0xFF7DD3FC),
    onPrimary = Color(0xFF06253A),
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFFB8C6DA),
    secondaryContainer = Color(0xFF1F2A3D),
    onSecondaryContainer = Color(0xFFC7D3E6),
    tertiaryContainer = Color(0xFF33295A),
    onTertiaryContainer = Color(0xFFE5DCFF),
    success = Color(0xFF34D399),
    successContainer = Color(0xFF0D3A2B),
    onSuccessContainer = Color(0xFFA7F3D0),
    error = Color(0xFFFA746F),
    errorContainer = Color(0xFF6E1C1E),
    warning = Color(0xFFF6C465),
    warningContainer = Color(0xFF3C2D12),
    textPrimary = Color(0xFFE8EEF7),
    textSecondary = Color(0xFF9AA8BC),
    outlineStrong = Color(0xFF64748B),
    outline = Color(0xFF283244)
)

private val StitchAmoled = StitchDark.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF090C12),
    surfaceLow = Color(0xFF000000),
    surfaceContainer = Color(0xFF0D1119),
    surfaceSubtle = Color(0xFF121722),
    surfaceHighest = Color(0xFF182030),
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF021A2B),
    primaryContainer = Color(0xFF102A43),
    onPrimaryContainer = Color(0xFFE0F2FE),
    outline = Color(0xFF222A3A)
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
    useDeviceFont: Boolean = false,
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
            typography = if (useDeviceFont) DeviceTypography else KiteTypography,
            content = content
        )
    }
}
