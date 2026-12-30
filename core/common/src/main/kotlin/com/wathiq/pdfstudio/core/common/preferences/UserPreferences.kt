package com.wathiq.pdfstudio.core.common.preferences

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

enum class AppLanguage(val tag: String) {
    SYSTEM("system"),
    ARABIC("ar"),
    ENGLISH("en")
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

/**
 * How rendered PDF pages themselves are tinted in the reader. This is a
 * display-time page treatment only: it never modifies the document file
 * and is independent of the app [ThemeMode].
 */
enum class PageAppearanceMode {
    ORIGINAL,
    NIGHT,
    SEPIA
}

/** Allowed range for the reader page-brightness preference. */
const val PAGE_BRIGHTNESS_MIN = 0.5f
const val PAGE_BRIGHTNESS_MAX = 1.15f
const val PAGE_BRIGHTNESS_DEFAULT = 1f

/** Clamps a stored/user brightness value; non-finite values fall back to 1. */
fun sanitizePageBrightness(value: Float): Float =
    if (value.isFinite()) {
        value.coerceIn(PAGE_BRIGHTNESS_MIN, PAGE_BRIGHTNESS_MAX)
    } else {
        PAGE_BRIGHTNESS_DEFAULT
    }

/**
 * Resolves the language actually used for texts, layout direction and formatting.
 * The stored choice itself is never rewritten: [AppLanguage.SYSTEM] stays stored
 * and selected in Settings, while this returns only ARABIC or ENGLISH.
 * An unsupported system language falls back to English, the app's second language.
 */
fun resolveEffectiveLanguage(selected: AppLanguage, systemLanguageTag: String?): AppLanguage =
    when (selected) {
        AppLanguage.ARABIC -> AppLanguage.ARABIC
        AppLanguage.ENGLISH -> AppLanguage.ENGLISH
        AppLanguage.SYSTEM -> {
            val primary = systemLanguageTag
                ?.trim()
                ?.lowercase()
                ?.substringBefore('-')
                ?.substringBefore('_')
            if (primary == AppLanguage.ARABIC.tag) AppLanguage.ARABIC else AppLanguage.ENGLISH
        }
    }

/** True only for the resolved Arabic language; SYSTEM must be resolved first. */
val AppLanguage.isArabic: Boolean
    get() = this == AppLanguage.ARABIC

/** Pure theme decision, so SYSTEM/LIGHT/DARK behaviour is unit-testable. */
fun ThemeMode.isDark(systemInDarkTheme: Boolean): Boolean = when (this) {
    ThemeMode.SYSTEM -> systemInDarkTheme
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

data class UserPreferences(
    val language: AppLanguage = AppLanguage.ARABIC,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pageAppearanceMode: PageAppearanceMode = PageAppearanceMode.ORIGINAL,
    val pageBrightness: Float = PAGE_BRIGHTNESS_DEFAULT
)

/**
 * Explicit load state for [UserPreferences]. [Loading] and [Error] carry no
 * preferences value, so defaults can never be presented as if they were the
 * user's saved settings, and a read failure is surfaced instead of being
 * silently converted to defaults or crashing the collector.
 */
sealed interface UserPreferencesState {
    data object Loading : UserPreferencesState
    data class Loaded(val preferences: UserPreferences) : UserPreferencesState
    data object Error : UserPreferencesState
}

interface DispatcherProvider {
    val main: CoroutineDispatcher
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
}

class DefaultDispatcherProvider : DispatcherProvider {
    override val main: CoroutineDispatcher = Dispatchers.Main
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default
}
