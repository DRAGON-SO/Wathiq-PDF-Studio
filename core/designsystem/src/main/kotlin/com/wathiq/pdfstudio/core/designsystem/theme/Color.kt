package com.wathiq.pdfstudio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Wathiq PDF Studio brand palette: deep navy, white and turquoise.
 *
 * Navy carries structure and primary actions, white (and its blue-tinted
 * off-whites) carries content surfaces, and turquoise is the accent for
 * highlights, progress and success-adjacent emphasis. Screens should consume
 * colors through [androidx.compose.material3.MaterialTheme.colorScheme]
 * rather than these raw values; the palette is public only for the few
 * places that need a fixed brand color in both themes (for example the
 * branded top app bar).
 */
object WathiqPalette {
    // Navy scale (primary / structure).
    val Navy950 = Color(0xFF04101E)
    val Navy900 = Color(0xFF071C33)
    val Navy800 = Color(0xFF0A2A4D)
    val Navy700 = Color(0xFF103A66)
    val Navy600 = Color(0xFF174E85)
    val Navy300 = Color(0xFF7E97AD)
    val Navy200 = Color(0xFFA8C8EC)
    val Navy100 = Color(0xFFD6E4F5)

    // Turquoise scale (accent).
    val Turquoise700 = Color(0xFF007A6E)
    val Turquoise600 = Color(0xFF00907F)
    val Turquoise500 = Color(0xFF00A99D)
    val Turquoise300 = Color(0xFF3ED6C0)
    val Turquoise100 = Color(0xFFB8F1E6)
    val Turquoise900 = Color(0xFF00382F)

    // Deep teal-navy (secondary).
    val Teal700 = Color(0xFF0F5E68)
    val Teal300 = Color(0xFF7FD1D9)
    val Teal100 = Color(0xFFCDEDEF)
    val Teal900 = Color(0xFF04323A)

    val White = Color(0xFFFFFFFF)
}

/** Signature navy-to-turquoise gradient for brand surfaces and headers. */
val WathiqBrandGradient: Brush = Brush.horizontalGradient(
    colors = listOf(
        WathiqPalette.Navy800,
        WathiqPalette.Navy600,
        WathiqPalette.Turquoise600
    )
)

/**
 * Complete light color scheme. Every Material 3 role is set explicitly so
 * no component falls back to the baseline purple-tinted defaults.
 */
val WathiqLightColorScheme: ColorScheme = lightColorScheme(
    primary = WathiqPalette.Navy800,
    onPrimary = WathiqPalette.White,
    primaryContainer = WathiqPalette.Navy100,
    onPrimaryContainer = WathiqPalette.Navy900,
    inversePrimary = WathiqPalette.Navy200,
    secondary = WathiqPalette.Teal700,
    onSecondary = WathiqPalette.White,
    secondaryContainer = WathiqPalette.Teal100,
    onSecondaryContainer = WathiqPalette.Teal900,
    tertiary = WathiqPalette.Turquoise700,
    onTertiary = WathiqPalette.White,
    tertiaryContainer = WathiqPalette.Turquoise100,
    onTertiaryContainer = WathiqPalette.Turquoise900,
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF6F9FC),
    onBackground = Color(0xFF0C1B2A),
    surface = WathiqPalette.White,
    onSurface = Color(0xFF0C1B2A),
    surfaceVariant = Color(0xFFE1EAF2),
    onSurfaceVariant = Color(0xFF40566B),
    surfaceTint = WathiqPalette.Navy800,
    inverseSurface = Color(0xFF12293F),
    inverseOnSurface = Color(0xFFEAF2F9),
    outline = Color(0xFF6B8299),
    outlineVariant = Color(0xFFC3D2DF),
    scrim = WathiqPalette.Navy950,
    surfaceBright = WathiqPalette.White,
    surfaceDim = Color(0xFFD8E2EC),
    surfaceContainerLowest = WathiqPalette.White,
    surfaceContainerLow = Color(0xFFF0F5FA),
    surfaceContainer = Color(0xFFE8F0F7),
    surfaceContainerHigh = Color(0xFFDEE9F2),
    surfaceContainerHighest = Color(0xFFD3E1ED)
)

/**
 * Complete dark color scheme: deep-navy surfaces (never pure black) with
 * the same navy/turquoise identity lifted to dark-theme contrast levels.
 */
val WathiqDarkColorScheme: ColorScheme = darkColorScheme(
    primary = WathiqPalette.Navy200,
    onPrimary = WathiqPalette.Navy800,
    primaryContainer = WathiqPalette.Navy600,
    onPrimaryContainer = WathiqPalette.Navy100,
    inversePrimary = WathiqPalette.Navy800,
    secondary = WathiqPalette.Teal300,
    onSecondary = WathiqPalette.Teal900,
    secondaryContainer = Color(0xFF0F4A54),
    onSecondaryContainer = WathiqPalette.Teal100,
    tertiary = WathiqPalette.Turquoise300,
    onTertiary = WathiqPalette.Turquoise900,
    tertiaryContainer = Color(0xFF00594E),
    onTertiaryContainer = WathiqPalette.Turquoise100,
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF061423),
    onBackground = Color(0xFFE6EEF6),
    surface = Color(0xFF0A1E33),
    onSurface = Color(0xFFE6EEF6),
    surfaceVariant = Color(0xFF1B334D),
    onSurfaceVariant = Color(0xFFB9CCDE),
    surfaceTint = WathiqPalette.Navy200,
    inverseSurface = Color(0xFFE6EEF6),
    inverseOnSurface = Color(0xFF12293F),
    outline = WathiqPalette.Navy300,
    outlineVariant = Color(0xFF2C465E),
    scrim = Color(0xFF020A12),
    surfaceBright = Color(0xFF1D3A57),
    surfaceDim = Color(0xFF061423),
    surfaceContainerLowest = WathiqPalette.Navy950,
    surfaceContainerLow = Color(0xFF0A1E33),
    surfaceContainer = Color(0xFF0F2740),
    surfaceContainerHigh = Color(0xFF16324F),
    surfaceContainerHighest = Color(0xFF1D3E5E)
)

/**
 * Semantic colors Material 3 has no roles for. Provided by [WathiqTheme]
 * through [LocalWathiqExtendedColors]; read them with
 * `LocalWathiqExtendedColors.current` inside the theme.
 */
@Immutable
data class WathiqExtendedColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    /**
     * Selected-item pill behind the icon in the app shell (bottom bar /
     * navigation rail): saturated turquoise in both themes, with
     * [onNavIndicator] on it and [navSelectedLabel] for the label below
     * it on the shell surface. Kept here so the shell never hard-codes
     * brand colours that could drift from the palette.
     */
    val navIndicator: Color,
    val onNavIndicator: Color,
    val navSelectedLabel: Color
)

val WathiqLightExtendedColors = WathiqExtendedColors(
    success = Color(0xFF1B7A43),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFD3F0DE),
    onSuccessContainer = Color(0xFF0B3D21),
    warning = Color(0xFF8A5A00),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFCE8C0),
    onWarningContainer = Color(0xFF4A3200),
    info = WathiqPalette.Navy600,
    onInfo = Color(0xFFFFFFFF),
    infoContainer = WathiqPalette.Navy100,
    onInfoContainer = WathiqPalette.Navy800,
    // White icon on this turquoise is 4.95:1; the navy label on the
    // white shell surface is 14.5:1.
    navIndicator = Color(0xFF0E7C86),
    onNavIndicator = WathiqPalette.White,
    navSelectedLabel = Color(0xFF0B2A4A)
)

val WathiqDarkExtendedColors = WathiqExtendedColors(
    success = Color(0xFF7BD88F),
    onSuccess = Color(0xFF0B3D21),
    successContainer = Color(0xFF14532D),
    onSuccessContainer = Color(0xFFD3F0DE),
    warning = Color(0xFFF5C66B),
    onWarning = Color(0xFF4A3200),
    warningContainer = Color(0xFF6B4A00),
    onWarningContainer = Color(0xFFFCE8C0),
    info = WathiqPalette.Navy200,
    onInfo = WathiqPalette.Navy800,
    infoContainer = WathiqPalette.Navy600,
    onInfoContainer = WathiqPalette.Navy100,
    // Deep-navy icon on this bright turquoise is 8.1:1; the pale
    // turquoise label on the dark shell surface is 11.1:1.
    navIndicator = Color(0xFF2DD4BF),
    onNavIndicator = Color(0xFF062A3A),
    navSelectedLabel = Color(0xFF7FE3D4)
)

/** Extended semantic colors for the active theme; defaults to light. */
val LocalWathiqExtendedColors = staticCompositionLocalOf { WathiqLightExtendedColors }
