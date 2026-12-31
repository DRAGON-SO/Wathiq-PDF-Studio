package com.wathiq.pdfstudio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * Guards the brand identity: every text/background role pair in both
 * schemes (and the extended semantic colors) must keep WCAG AA contrast
 * for normal text, and Arabic typography must never use letter spacing,
 * which would break Arabic letter joining.
 */
class WathiqThemeTokensTest {

    private fun contrastRatio(foreground: Color, background: Color): Float {
        val lighter = max(foreground.luminance(), background.luminance())
        val darker = min(foreground.luminance(), background.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun assertSchemeContrast(name: String, scheme: ColorScheme) {
        val pairs = listOf(
            "onPrimary/primary" to (scheme.onPrimary to scheme.primary),
            "onPrimaryContainer/primaryContainer" to
                (scheme.onPrimaryContainer to scheme.primaryContainer),
            "onSecondary/secondary" to (scheme.onSecondary to scheme.secondary),
            "onSecondaryContainer/secondaryContainer" to
                (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "onTertiary/tertiary" to (scheme.onTertiary to scheme.tertiary),
            "onTertiaryContainer/tertiaryContainer" to
                (scheme.onTertiaryContainer to scheme.tertiaryContainer),
            "onError/error" to (scheme.onError to scheme.error),
            "onErrorContainer/errorContainer" to
                (scheme.onErrorContainer to scheme.errorContainer),
            "onBackground/background" to (scheme.onBackground to scheme.background),
            "onSurface/surface" to (scheme.onSurface to scheme.surface),
            "onSurfaceVariant/surfaceVariant" to
                (scheme.onSurfaceVariant to scheme.surfaceVariant),
            "onSurfaceVariant/surface" to (scheme.onSurfaceVariant to scheme.surface),
            "inverseOnSurface/inverseSurface" to
                (scheme.inverseOnSurface to scheme.inverseSurface)
        )
        for ((pairName, colors) in pairs) {
            val ratio = contrastRatio(colors.first, colors.second)
            assertTrue(
                "$name $pairName contrast $ratio is below WCAG AA 4.5",
                ratio >= 4.5f
            )
        }
    }

    @Test
    fun `light scheme text pairs meet WCAG AA contrast`() {
        assertSchemeContrast("light", WathiqLightColorScheme)
    }

    @Test
    fun `dark scheme text pairs meet WCAG AA contrast`() {
        assertSchemeContrast("dark", WathiqDarkColorScheme)
    }

    @Test
    fun `extended semantic colors meet WCAG AA contrast in both themes`() {
        for ((name, colors) in listOf(
            "light" to WathiqLightExtendedColors,
            "dark" to WathiqDarkExtendedColors
        )) {
            val pairs = listOf(
                "onSuccess/success" to (colors.onSuccess to colors.success),
                "onSuccessContainer/successContainer" to
                    (colors.onSuccessContainer to colors.successContainer),
                "onWarning/warning" to (colors.onWarning to colors.warning),
                "onWarningContainer/warningContainer" to
                    (colors.onWarningContainer to colors.warningContainer),
                "onInfo/info" to (colors.onInfo to colors.info),
                "onInfoContainer/infoContainer" to
                    (colors.onInfoContainer to colors.infoContainer)
            )
            for ((pairName, pair) in pairs) {
                val ratio = contrastRatio(pair.first, pair.second)
                assertTrue(
                    "$name $pairName contrast $ratio is below WCAG AA 4.5",
                    ratio >= 4.5f
                )
            }
        }
    }

    @Test
    fun `navigation shell selected state meets WCAG AA contrast`() {
        // Selected icon on its turquoise indicator pill, and the
        // selected label on the shell surface, in both themes.
        val cases = listOf(
            Triple("light", WathiqLightExtendedColors, WathiqLightColorScheme),
            Triple("dark", WathiqDarkExtendedColors, WathiqDarkColorScheme)
        )
        for ((name, extended, scheme) in cases) {
            val iconRatio = contrastRatio(extended.onNavIndicator, extended.navIndicator)
            assertTrue(
                "$name onNavIndicator/navIndicator contrast $iconRatio is below WCAG AA 4.5",
                iconRatio >= 4.5f
            )
            val labelRatio = contrastRatio(extended.navSelectedLabel, scheme.surface)
            assertTrue(
                "$name navSelectedLabel/surface contrast $labelRatio is below WCAG AA 4.5",
                labelRatio >= 4.5f
            )
            // Unselected shell items use onSurfaceVariant on surface.
            val unselectedRatio = contrastRatio(scheme.onSurfaceVariant, scheme.surface)
            assertTrue(
                "$name unselected nav contrast $unselectedRatio is below WCAG AA 4.5",
                unselectedRatio >= 4.5f
            )
        }
    }

    @Test
    fun `arabic typography uses no letter spacing`() {
        val typography = WathiqArabicTypography
        val styles = listOf(
            typography.displayLarge, typography.displayMedium, typography.displaySmall,
            typography.headlineLarge, typography.headlineMedium, typography.headlineSmall,
            typography.titleLarge, typography.titleMedium, typography.titleSmall,
            typography.bodyLarge, typography.bodyMedium, typography.bodySmall,
            typography.labelLarge, typography.labelMedium, typography.labelSmall
        )
        for (style in styles) {
            assertEquals(0f, style.letterSpacing.value, 0.001f)
            // Arabic line height must exceed the font size so ascenders,
            // descenders and diacritics are not clipped.
            assertTrue(style.lineHeight.value > style.fontSize.value)
        }
    }

    @Test
    fun `brand anchors stay navy white and turquoise`() {
        assertEquals(WathiqPalette.Navy800, WathiqLightColorScheme.primary)
        assertEquals(WathiqPalette.White, WathiqLightColorScheme.surface)
        assertEquals(WathiqPalette.Turquoise700, WathiqLightColorScheme.tertiary)
        assertEquals(WathiqPalette.Turquoise300, WathiqDarkColorScheme.tertiary)
    }
}
