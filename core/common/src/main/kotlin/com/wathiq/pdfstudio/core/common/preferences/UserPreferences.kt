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
    val themeMode: ThemeMode = ThemeMode.SYSTEM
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
