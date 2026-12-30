package com.wathiq.pdfstudio.feature.settings

import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.PageAppearanceMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferences
import com.wathiq.pdfstudio.core.common.preferences.UserPreferencesState
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeRepository(
        initial: UserPreferences = UserPreferences()
    ) : UserPreferencesRepository {
        private val state = MutableStateFlow(initial)
        override val preferences: Flow<UserPreferencesState> =
            state.map { UserPreferencesState.Loaded(it) }
        var failLanguageSave = false
        var failThemeSave = false

        override suspend fun setLanguage(language: AppLanguage) {
            if (failLanguageSave) throw IllegalStateException("save failed")
            state.value = state.value.copy(language = language)
        }

        override suspend fun setThemeMode(themeMode: ThemeMode) {
            if (failThemeSave) throw IllegalStateException("save failed")
            state.value = state.value.copy(themeMode = themeMode)
        }

        override suspend fun setPageAppearanceMode(mode: PageAppearanceMode) {
            state.value = state.value.copy(pageAppearanceMode = mode)
        }

        override suspend fun setPageBrightness(brightness: Float) {
            state.value = state.value.copy(pageBrightness = brightness)
        }
    }

    /**
     * preferences is WhileSubscribed, so tests must actually collect it;
     * reading .value alone would only ever see the Loading initial value.
     */
    private fun TestScope.collectPreferences(viewModel: SettingsViewModel) {
        backgroundScope.launch { viewModel.preferences.collect { } }
    }

    private fun SettingsViewModel.loadedPreferences(): UserPreferences =
        (preferences.value as UserPreferencesState.Loaded).preferences

    @Test
    fun `language choices including system are stored unchanged`() = runTest(dispatcher) {
        val viewModel = SettingsViewModel(FakeRepository())
        collectPreferences(viewModel)
        advanceUntilIdle()

        viewModel.updateLanguage(AppLanguage.SYSTEM)
        advanceUntilIdle()
        assertEquals(AppLanguage.SYSTEM, viewModel.loadedPreferences().language)
        assertNull(viewModel.error.value)

        viewModel.updateLanguage(AppLanguage.ENGLISH)
        advanceUntilIdle()
        assertEquals(AppLanguage.ENGLISH, viewModel.loadedPreferences().language)

        viewModel.updateLanguage(AppLanguage.ARABIC)
        advanceUntilIdle()
        assertEquals(AppLanguage.ARABIC, viewModel.loadedPreferences().language)
    }

    @Test
    fun `theme choices are stored unchanged`() = runTest(dispatcher) {
        val viewModel = SettingsViewModel(FakeRepository())
        collectPreferences(viewModel)
        advanceUntilIdle()

        ThemeMode.entries.forEach { mode ->
            viewModel.updateThemeMode(mode)
            advanceUntilIdle()
            assertEquals(mode, viewModel.loadedPreferences().themeMode)
            assertNull(viewModel.error.value)
        }
    }

    @Test
    fun `failed language save surfaces a clear error and keeps previous choice`() = runTest(dispatcher) {
        val repository = FakeRepository(UserPreferences(language = AppLanguage.ARABIC))
        val viewModel = SettingsViewModel(repository)
        collectPreferences(viewModel)
        advanceUntilIdle()

        repository.failLanguageSave = true
        viewModel.updateLanguage(AppLanguage.ENGLISH)
        advanceUntilIdle()

        assertEquals(SettingsError.LANGUAGE_SAVE_FAILED, viewModel.error.value)
        assertEquals(AppLanguage.ARABIC, viewModel.loadedPreferences().language)

        viewModel.dismissError()
        assertNull(viewModel.error.value)
    }

    @Test
    fun `failed theme save surfaces a clear error and keeps previous choice`() = runTest(dispatcher) {
        val repository = FakeRepository(UserPreferences(themeMode = ThemeMode.LIGHT))
        val viewModel = SettingsViewModel(repository)
        collectPreferences(viewModel)
        advanceUntilIdle()

        repository.failThemeSave = true
        viewModel.updateThemeMode(ThemeMode.DARK)
        advanceUntilIdle()

        assertEquals(SettingsError.THEME_SAVE_FAILED, viewModel.error.value)
        assertEquals(ThemeMode.LIGHT, viewModel.loadedPreferences().themeMode)
    }

    @Test
    fun `preferences load failure is Error state, never defaults presented as saved`() =
        runTest(dispatcher) {
            val repository = object : UserPreferencesRepository {
                override val preferences: Flow<UserPreferencesState> =
                    flow { throw IllegalStateException("datastore corrupted") }
                override suspend fun setLanguage(language: AppLanguage) = Unit
                override suspend fun setThemeMode(themeMode: ThemeMode) = Unit
                override suspend fun setPageAppearanceMode(mode: PageAppearanceMode) = Unit
                override suspend fun setPageBrightness(brightness: Float) = Unit
            }
            val viewModel = SettingsViewModel(repository)
            collectPreferences(viewModel)
            advanceUntilIdle()

            // This fake throws instead of emitting Error, bypassing the
            // repository's central catch; the state must still become
            // Error, never Loaded with default values.
            assertEquals(UserPreferencesState.Error, viewModel.preferences.value)
        }

    @Test
    fun `load error state survives a later successful save`() = runTest(dispatcher) {
        val repository = object : UserPreferencesRepository {
            override val preferences: Flow<UserPreferencesState> =
                flow { emit(UserPreferencesState.Error) }
            override suspend fun setLanguage(language: AppLanguage) = Unit
            override suspend fun setThemeMode(themeMode: ThemeMode) = Unit
            override suspend fun setPageAppearanceMode(mode: PageAppearanceMode) = Unit
            override suspend fun setPageBrightness(brightness: Float) = Unit
        }
        val viewModel = SettingsViewModel(repository)
        collectPreferences(viewModel)
        advanceUntilIdle()
        assertEquals(UserPreferencesState.Error, viewModel.preferences.value)

        viewModel.updateLanguage(AppLanguage.ENGLISH)
        advanceUntilIdle()

        assertEquals(UserPreferencesState.Error, viewModel.preferences.value)
        assertNull(viewModel.error.value)
    }
}
