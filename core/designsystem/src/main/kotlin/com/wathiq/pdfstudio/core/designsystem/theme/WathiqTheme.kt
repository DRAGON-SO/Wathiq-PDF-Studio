package com.wathiq.pdfstudio.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.isDark

/**
 * Root theme of Wathiq PDF Studio: navy / white / turquoise identity with
 * complete light and dark Material 3 color schemes, an Arabic-safe type
 * scale, rounded shapes and extended semantic colors
 * ([LocalWathiqExtendedColors]).
 *
 * Colors are always the fixed brand schemes — there is intentionally no
 * dynamic (wallpaper-based) color path or parameter.
 *
 * @param themeMode stored user choice; SYSTEM follows the device.
 * @param language resolved effective language; drives layout direction and
 *   typography metrics (Arabic gets zero letter spacing and taller lines).
 */
@Composable
fun WathiqTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    language: AppLanguage = AppLanguage.ARABIC,
    content: @Composable () -> Unit
) {
    val isDark = themeMode.isDark(isSystemInDarkTheme())

    val colorScheme = if (isDark) WathiqDarkColorScheme else WathiqLightColorScheme
    val extendedColors = if (isDark) WathiqDarkExtendedColors else WathiqLightExtendedColors

    val layoutDirection = when (language) {
        AppLanguage.ARABIC -> LayoutDirection.Rtl
        AppLanguage.ENGLISH -> LayoutDirection.Ltr
        // Callers pass the centrally resolved language; this branch only
        // preserves the previous fallback if SYSTEM is passed directly.
        AppLanguage.SYSTEM -> LocalLayoutDirection.current
    }

    // Latin/digits render in bundled Roboto, Arabic in bundled
    // Noto Sans Arabic, via per-weight platform fallback chains;
    // see Type.kt.
    val context = LocalContext.current
    val typography = remember(context, language) {
        wathiqTypographyFor(language, context)
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalWathiqExtendedColors provides extendedColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = WathiqShapes,
            content = content
        )
    }
}
