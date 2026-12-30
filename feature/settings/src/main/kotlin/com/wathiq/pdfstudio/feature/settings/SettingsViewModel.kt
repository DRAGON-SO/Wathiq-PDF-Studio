package com.wathiq.pdfstudio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferencesState
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * A settings save operation that failed; the screen renders it in the
 * effective language. A load failure is not reported here: it stays visible
 * as [UserPreferencesState.Error] in [SettingsViewModel.preferences], so a
 * later successful save can never erase it.
 */
enum class SettingsError {
    LANGUAGE_SAVE_FAILED,
    THEME_SAVE_FAILED
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: UserPreferencesRepository
) : ViewModel() {

    private val _error = MutableStateFlow<SettingsError?>(null)
    val error: StateFlow<SettingsError?> = _error.asStateFlow()

    /**
     * Loading until DataStore answers, then Loaded with the saved values or
     * Error. Defaults are never exposed as if they were saved settings; the
     * repository already converts read failures to Error centrally.
     */
    val preferences: StateFlow<UserPreferencesState> = repository.preferences
        // Defence in depth: the repository already maps read failures to
        // Error centrally; if any implementation threw instead, it still
        // surfaces as Error here rather than crashing or showing defaults.
        .catch { throwable ->
            if (throwable is CancellationException) throw throwable
            emit(UserPreferencesState.Error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferencesState.Loading)

    fun updateLanguage(language: AppLanguage) {
        viewModelScope.launch {
            try {
                repository.setLanguage(language)
                _error.value = null
            } catch (throwable: CancellationException) {
                throw throwable
            } catch (_: Exception) {
                _error.value = SettingsError.LANGUAGE_SAVE_FAILED
            }
        }
    }

    fun updateThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch {
            try {
                repository.setThemeMode(themeMode)
                _error.value = null
            } catch (throwable: CancellationException) {
                throw throwable
            } catch (_: Exception) {
                _error.value = SettingsError.THEME_SAVE_FAILED
            }
        }
    }

    fun dismissError() {
        _error.value = null
    }
}
