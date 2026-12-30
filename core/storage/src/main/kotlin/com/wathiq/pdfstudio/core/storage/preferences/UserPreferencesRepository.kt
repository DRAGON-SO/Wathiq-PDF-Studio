package com.wathiq.pdfstudio.core.storage.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.PAGE_BRIGHTNESS_DEFAULT
import com.wathiq.pdfstudio.core.common.preferences.PageAppearanceMode
import com.wathiq.pdfstudio.core.common.preferences.sanitizePageBrightness
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferences
import com.wathiq.pdfstudio.core.common.preferences.UserPreferencesState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.wathiqDataStore: DataStore<Preferences> by preferencesDataStore(name = "wathiq_prefs")

/**
 * Contract used by MainActivity and SettingsViewModel. Extracted only so the
 * ViewModel can be unit-tested with a fake; storage keys and behaviour are
 * unchanged from the previous concrete class.
 *
 * [preferences] emits [UserPreferencesState.Loaded] for every stored value
 * and [UserPreferencesState.Error] if DataStore cannot be read, so every
 * collector (MainActivity included) gets a clear failure result centrally
 * instead of a crash or silently substituted defaults. Collectors supply
 * [UserPreferencesState.Loading] as their initial value.
 */
interface UserPreferencesRepository {
    val preferences: Flow<UserPreferencesState>
    suspend fun setLanguage(language: AppLanguage)
    suspend fun setThemeMode(themeMode: ThemeMode)
    suspend fun setPageAppearanceMode(mode: PageAppearanceMode)
    suspend fun setPageBrightness(brightness: Float)
}

@Singleton
class DefaultUserPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : UserPreferencesRepository {
    private object Keys {
        val LANGUAGE = stringPreferencesKey("app_language")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PAGE_APPEARANCE_MODE = stringPreferencesKey("page_appearance_mode")
        val PAGE_BRIGHTNESS = floatPreferencesKey("page_brightness")
    }

    override val preferences: Flow<UserPreferencesState> = context.wathiqDataStore.data
        .map<Preferences, UserPreferencesState> { prefs ->
            val language = prefs[Keys.LANGUAGE]?.let { tag ->
                AppLanguage.entries.firstOrNull { it.tag == tag }
            } ?: AppLanguage.ARABIC

            val themeMode = prefs[Keys.THEME_MODE]?.let { name ->
                ThemeMode.entries.firstOrNull { it.name == name }
            } ?: ThemeMode.SYSTEM

            val pageAppearanceMode = prefs[Keys.PAGE_APPEARANCE_MODE]?.let { name ->
                PageAppearanceMode.entries.firstOrNull { it.name == name }
            } ?: PageAppearanceMode.ORIGINAL

            val pageBrightness = sanitizePageBrightness(
                prefs[Keys.PAGE_BRIGHTNESS] ?: PAGE_BRIGHTNESS_DEFAULT
            )

            UserPreferencesState.Loaded(
                UserPreferences(
                    language = language,
                    themeMode = themeMode,
                    pageAppearanceMode = pageAppearanceMode,
                    pageBrightness = pageBrightness
                )
            )
        }
        .catch { throwable ->
            if (throwable is CancellationException) throw throwable
            emit(UserPreferencesState.Error)
        }

    override suspend fun setLanguage(language: AppLanguage) {
        context.wathiqDataStore.edit { prefs ->
            prefs[Keys.LANGUAGE] = language.tag
        }
    }

    override suspend fun setThemeMode(themeMode: ThemeMode) {
        context.wathiqDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = themeMode.name
        }
    }

    override suspend fun setPageAppearanceMode(mode: PageAppearanceMode) {
        context.wathiqDataStore.edit { prefs ->
            prefs[Keys.PAGE_APPEARANCE_MODE] = mode.name
        }
    }

    override suspend fun setPageBrightness(brightness: Float) {
        context.wathiqDataStore.edit { prefs ->
            prefs[Keys.PAGE_BRIGHTNESS] = sanitizePageBrightness(brightness)
        }
    }
}
