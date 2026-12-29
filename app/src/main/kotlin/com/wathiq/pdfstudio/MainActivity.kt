package com.wathiq.pdfstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wathiq.pdfstudio.core.common.preferences.UserPreferences
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqTheme
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import com.wathiq.pdfstudio.navigation.WathiqNavHost
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by userPreferencesRepository.preferences
                .collectAsStateWithLifecycle(initialValue = UserPreferences())

            WathiqTheme(
                themeMode = prefs.themeMode,
                language = prefs.language
            ) {
                WathiqNavHost(language = prefs.language)
            }
        }
    }
}
