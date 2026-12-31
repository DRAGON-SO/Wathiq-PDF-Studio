package com.wathiq.pdfstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferencesState
import com.wathiq.pdfstudio.core.common.preferences.isArabic
import com.wathiq.pdfstudio.core.common.preferences.resolveEffectiveLanguage
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqTheme
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import com.wathiq.pdfstudio.navigation.WathiqNavHost
import com.wathiq.pdfstudio.update.UpdateManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    // Singleton update engine: injected here and handed to the nav host,
    // which runs one automatic check on open and shows the HOME update
    // dialog / Settings updates card from its state.
    @Inject
    lateinit var updateManager: UpdateManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every screen's top bar is the fixed navy brand bar in both
        // themes, so status-bar icons must always be light; the default
        // auto style would use dark icons (and a light scrim) whenever
        // the system is in light mode, unreadable on navy.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            // The repository converts DataStore read failures to Error
            // centrally, so this collector cannot crash on a corrupted
            // store and never receives defaults disguised as saved values.
            val state by userPreferencesRepository.preferences
                .collectAsStateWithLifecycle(initialValue = UserPreferencesState.Loading)

            // Single central resolution: the stored choice (including
            // SYSTEM) is untouched; only the effective language flows to
            // theme, navigation and screens. LocalConfiguration updates
            // when the device language changes, so SYSTEM follows it.
            val systemLanguageTag = LocalConfiguration.current.locales[0]?.language

            when (val current = state) {
                UserPreferencesState.Loading -> {
                    // Nothing is rendered with default settings while the
                    // saved values are still loading.
                    val deviceLanguage =
                        resolveEffectiveLanguage(AppLanguage.SYSTEM, systemLanguageTag)
                    WathiqTheme(themeMode = ThemeMode.SYSTEM, language = deviceLanguage) {
                        Surface(modifier = Modifier.fillMaxSize()) {}
                    }
                }
                UserPreferencesState.Error -> {
                    // The saved language is unknown, so the failure is
                    // reported in the device language (English fallback).
                    val deviceLanguage =
                        resolveEffectiveLanguage(AppLanguage.SYSTEM, systemLanguageTag)
                    WathiqTheme(themeMode = ThemeMode.SYSTEM, language = deviceLanguage) {
                        Surface(modifier = Modifier.fillMaxSize()) {
                            Box(
                                // Edge-to-edge: keep the message clear of the
                                // status/navigation bars and display cutouts.
                                modifier = Modifier
                                    .fillMaxSize()
                                    .safeDrawingPadding()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (deviceLanguage.isArabic) {
                                        "تعذّر تحميل الإعدادات. أعد تشغيل التطبيق."
                                    } else {
                                        "Could not load settings. Please restart the app."
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
                is UserPreferencesState.Loaded -> {
                    val prefs = current.preferences
                    val effectiveLanguage =
                        resolveEffectiveLanguage(prefs.language, systemLanguageTag)
                    WathiqTheme(
                        themeMode = prefs.themeMode,
                        language = effectiveLanguage
                    ) {
                        WathiqNavHost(language = effectiveLanguage, updateManager = updateManager)
                    }
                }
            }
        }
    }
}
