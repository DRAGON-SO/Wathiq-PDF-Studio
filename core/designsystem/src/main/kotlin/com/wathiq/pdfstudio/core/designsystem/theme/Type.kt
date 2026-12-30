package com.wathiq.pdfstudio.core.designsystem.theme

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Typeface
import androidx.compose.ui.unit.sp
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.designsystem.R

/**
 * Bundled fonts (both SIL OFL 1.1; licenses and notices in
 * `assets/licenses/`):
 * - Roboto 3.015 (official Google Fonts release) — Latin letters and
 *   Western digits. Its cmap has no Arabic glyphs (verified: U+0627 and
 *   Arabic-Indic digits absent).
 * - Noto Sans Arabic 2.009 (official notofonts/noto-fonts hinted TTFs,
 *   weights 400/500/600/700) — Arabic letters and Arabic-Indic digits.
 *   Its cmap has no Latin letters (verified: A-Z/a-z absent), so it can
 *   never swallow Latin text.
 *
 * Script routing: a plain Compose [FontFamily] list does NOT do glyph
 * fallback in ui-text 1.7.6 — `AndroidFontListTypeface.getNativeTypeface`
 * takes `firstOrNull()` of the weight-matched fonts, so only the first
 * listed family would ever render and the other script would fall back
 * to the device system font, not to the next bundled font. Verified
 * against the shipped ui-text-android 1.7.6 bytecode.
 *
 * A custom `FontFamily.Resolver` cannot fix this either: the interface
 * is sealed. Instead, on API 29+ [wathiqTypographyFor] rewrites every
 * text style's family to a per-weight platform fallback chain built
 * with `Typeface.CustomFallbackBuilder` (Roboto first, Noto Sans
 * Arabic as custom fallback), wrapped as a loaded [FontFamily].
 * Result in both UI languages and in mixed text: Latin + Western
 * digits render in Roboto, Arabic renders in the bundled Noto Sans
 * Arabic. On API 24-28 (no CustomFallbackBuilder) the list families
 * below are used as written, so the first-listed family is primary
 * (Arabic UI: Noto; English UI: Roboto) and the other script uses
 * Android system fallback. Note the chain family is fixed per text
 * style weight: overriding `fontWeight` on a style does not re-pick
 * the chain weight.
 */
val WathiqArabicFontFamily: FontFamily = FontFamily(
    Font(R.font.noto_sans_arabic_regular, FontWeight.Normal),
    Font(R.font.noto_sans_arabic_medium, FontWeight.Medium),
    Font(R.font.noto_sans_arabic_semibold, FontWeight.SemiBold),
    Font(R.font.noto_sans_arabic_bold, FontWeight.Bold),
    Font(R.font.roboto_regular, FontWeight.Normal),
    Font(R.font.roboto_medium, FontWeight.Medium),
    Font(R.font.roboto_semibold, FontWeight.SemiBold),
    Font(R.font.roboto_bold, FontWeight.Bold)
)

/** Latin-primary twin of [WathiqArabicFontFamily]; see its documentation. */
val WathiqLatinFontFamily: FontFamily = FontFamily(
    Font(R.font.roboto_regular, FontWeight.Normal),
    Font(R.font.roboto_medium, FontWeight.Medium),
    Font(R.font.roboto_semibold, FontWeight.SemiBold),
    Font(R.font.roboto_bold, FontWeight.Bold),
    Font(R.font.noto_sans_arabic_regular, FontWeight.Normal),
    Font(R.font.noto_sans_arabic_medium, FontWeight.Medium),
    Font(R.font.noto_sans_arabic_semibold, FontWeight.SemiBold),
    Font(R.font.noto_sans_arabic_bold, FontWeight.Bold)
)

/** Default composite family (Arabic-primary list order). */
val WathiqFontFamily: FontFamily = WathiqArabicFontFamily

/**
 * Per-weight Roboto -> Noto Sans Arabic platform fallback chains,
 * cached process-wide. Only call on API 29+.
 */
private object WathiqChainFamilies {
    private val cache = mutableMapOf<Int, FontFamily>()

    @RequiresApi(Build.VERSION_CODES.Q)
    fun familyFor(context: Context, weight: FontWeight): FontFamily {
        val bucket = when {
            weight.weight <= 450 -> 400
            weight.weight <= 550 -> 500
            weight.weight <= 650 -> 600
            else -> 700
        }
        return cache.getOrPut(bucket) {
            val resources = context.applicationContext.resources
            val (robotoRes, notoRes) = when (bucket) {
                500 -> R.font.roboto_medium to R.font.noto_sans_arabic_medium
                600 -> R.font.roboto_semibold to R.font.noto_sans_arabic_semibold
                700 -> R.font.roboto_bold to R.font.noto_sans_arabic_bold
                else -> R.font.roboto_regular to R.font.noto_sans_arabic_regular
            }
            fun platformFamily(resId: Int): android.graphics.fonts.FontFamily =
                android.graphics.fonts.FontFamily.Builder(
                    android.graphics.fonts.Font.Builder(resources, resId).build()
                ).build()
            val native = android.graphics.Typeface.CustomFallbackBuilder(
                platformFamily(robotoRes)
            )
                .addCustomFallback(platformFamily(notoRes))
                .setStyle(
                    android.graphics.fonts.FontStyle(
                        bucket,
                        android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT
                    )
                )
                .build()
            FontFamily(Typeface(native))
        }
    }
}

/** Rewrites every style to its per-weight fallback-chain family (API 29+). */
@RequiresApi(Build.VERSION_CODES.Q)
private fun Typography.withChainFamilies(context: Context): Typography {
    fun TextStyle.chain(): TextStyle = copy(
        fontFamily = WathiqChainFamilies.familyFor(context, fontWeight ?: FontWeight.Normal)
    )
    return Typography(
        displayLarge = displayLarge.chain(),
        displayMedium = displayMedium.chain(),
        displaySmall = displaySmall.chain(),
        headlineLarge = headlineLarge.chain(),
        headlineMedium = headlineMedium.chain(),
        headlineSmall = headlineSmall.chain(),
        titleLarge = titleLarge.chain(),
        titleMedium = titleMedium.chain(),
        titleSmall = titleSmall.chain(),
        bodyLarge = bodyLarge.chain(),
        bodyMedium = bodyMedium.chain(),
        bodySmall = bodySmall.chain(),
        labelLarge = labelLarge.chain(),
        labelMedium = labelMedium.chain(),
        labelSmall = labelSmall.chain()
    )
}

/**
 * Wathiq type scale, applied to all interfaces by [WathiqTheme].
 *
 * Two language variants exist because Arabic needs different metrics:
 * - letter spacing is always 0 for Arabic (tracking breaks letter joining),
 * - line heights are taller so ascenders, descenders and diacritics are
 *   never clipped.
 *
 * Font sizes follow the Material 3 scale so existing layouts keep their
 * proportions; only weights, line heights and tracking are tuned.
 */
private fun wathiqTextStyle(
    fontFamily: FontFamily,
    fontSize: Int,
    lineHeight: Int,
    fontWeight: FontWeight,
    letterSpacing: Double = 0.0
): TextStyle = TextStyle(
    fontFamily = fontFamily,
    fontWeight = fontWeight,
    fontSize = fontSize.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp
)

private fun arabicTextStyle(
    fontSize: Int,
    lineHeight: Int,
    fontWeight: FontWeight
): TextStyle = wathiqTextStyle(WathiqArabicFontFamily, fontSize, lineHeight, fontWeight)

private fun englishTextStyle(
    fontSize: Int,
    lineHeight: Int,
    fontWeight: FontWeight,
    letterSpacing: Double = 0.0
): TextStyle = wathiqTextStyle(WathiqLatinFontFamily, fontSize, lineHeight, fontWeight, letterSpacing)

/** Arabic-safe type scale; also the default [WathiqTypography]. */
val WathiqArabicTypography: Typography = Typography(
    displayLarge = arabicTextStyle(57, 74, FontWeight.Bold),
    displayMedium = arabicTextStyle(45, 60, FontWeight.Bold),
    displaySmall = arabicTextStyle(36, 50, FontWeight.Bold),
    headlineLarge = arabicTextStyle(32, 46, FontWeight.Bold),
    headlineMedium = arabicTextStyle(28, 42, FontWeight.SemiBold),
    headlineSmall = arabicTextStyle(24, 36, FontWeight.SemiBold),
    titleLarge = arabicTextStyle(22, 32, FontWeight.SemiBold),
    titleMedium = arabicTextStyle(16, 26, FontWeight.SemiBold),
    titleSmall = arabicTextStyle(14, 22, FontWeight.SemiBold),
    bodyLarge = arabicTextStyle(16, 27, FontWeight.Normal),
    bodyMedium = arabicTextStyle(14, 24, FontWeight.Normal),
    bodySmall = arabicTextStyle(12, 20, FontWeight.Normal),
    labelLarge = arabicTextStyle(14, 22, FontWeight.SemiBold),
    labelMedium = arabicTextStyle(12, 19, FontWeight.Medium),
    labelSmall = arabicTextStyle(11, 17, FontWeight.Medium)
)

/** English type scale with Material 3 tracking. */
val WathiqEnglishTypography: Typography = Typography(
    displayLarge = englishTextStyle(57, 64, FontWeight.Bold, -0.25),
    displayMedium = englishTextStyle(45, 52, FontWeight.Bold),
    displaySmall = englishTextStyle(36, 44, FontWeight.Bold),
    headlineLarge = englishTextStyle(32, 40, FontWeight.Bold),
    headlineMedium = englishTextStyle(28, 36, FontWeight.SemiBold),
    headlineSmall = englishTextStyle(24, 32, FontWeight.SemiBold),
    titleLarge = englishTextStyle(22, 28, FontWeight.SemiBold),
    titleMedium = englishTextStyle(16, 24, FontWeight.SemiBold, 0.15),
    titleSmall = englishTextStyle(14, 20, FontWeight.SemiBold, 0.1),
    bodyLarge = englishTextStyle(16, 24, FontWeight.Normal, 0.15),
    bodyMedium = englishTextStyle(14, 20, FontWeight.Normal, 0.25),
    bodySmall = englishTextStyle(12, 16, FontWeight.Normal, 0.4),
    labelLarge = englishTextStyle(14, 20, FontWeight.SemiBold, 0.1),
    labelMedium = englishTextStyle(12, 16, FontWeight.Medium, 0.5),
    labelSmall = englishTextStyle(11, 16, FontWeight.Medium, 0.5)
)

/**
 * Default type scale. Arabic metrics are the safe default because they also
 * render English correctly (only slightly airier), while English tracking
 * would break Arabic letter joining.
 */
val WathiqTypography: Typography = WathiqArabicTypography

/**
 * Picks the type scale for a resolved [language]; SYSTEM stays
 * Arabic-safe. On API 29+ styles carry the Roboto -> Noto Sans Arabic
 * fallback-chain families (see [WathiqArabicFontFamily] documentation);
 * building them can fail only if a bundled font resource is unreadable,
 * in which case the plain list families are used.
 */
internal fun wathiqTypographyFor(language: AppLanguage, context: Context): Typography {
    val base = when (language) {
        AppLanguage.ENGLISH -> WathiqEnglishTypography
        AppLanguage.ARABIC, AppLanguage.SYSTEM -> WathiqArabicTypography
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return base
    return runCatching { base.withChainFamilies(context) }.getOrDefault(base)
}
