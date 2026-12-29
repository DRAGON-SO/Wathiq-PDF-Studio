package com.wathiq.pdfstudio.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferences
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: UserPreferencesRepository
) : ViewModel() {
    val preferences: StateFlow<UserPreferences> = repository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    fun updateLanguage(language: AppLanguage) {
        viewModelScope.launch { repository.setLanguage(language) }
    }

    fun updateThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch { repository.setThemeMode(themeMode) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val isArabic = prefs.language != AppLanguage.ENGLISH

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isArabic) "الإعدادات" else "Settings") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isArabic) "رجوع" else "Back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = if (isArabic) "اللغة" else "Language",
                style = MaterialTheme.typography.titleMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = prefs.language == AppLanguage.ARABIC,
                    onClick = { viewModel.updateLanguage(AppLanguage.ARABIC) },
                    label = { Text("العربية") }
                )
                FilterChip(
                    selected = prefs.language == AppLanguage.ENGLISH,
                    onClick = { viewModel.updateLanguage(AppLanguage.ENGLISH) },
                    label = { Text("English") }
                )
                FilterChip(
                    selected = prefs.language == AppLanguage.SYSTEM,
                    onClick = { viewModel.updateLanguage(AppLanguage.SYSTEM) },
                    label = { Text(if (isArabic) "النظام" else "System") }
                )
            }

            Text(
                text = if (isArabic) "المظهر" else "Theme",
                style = MaterialTheme.typography.titleMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = prefs.themeMode == ThemeMode.SYSTEM,
                    onClick = { viewModel.updateThemeMode(ThemeMode.SYSTEM) },
                    label = { Text(if (isArabic) "النظام" else "System") }
                )
                FilterChip(
                    selected = prefs.themeMode == ThemeMode.LIGHT,
                    onClick = { viewModel.updateThemeMode(ThemeMode.LIGHT) },
                    label = { Text(if (isArabic) "فاتح" else "Light") }
                )
                FilterChip(
                    selected = prefs.themeMode == ThemeMode.DARK,
                    onClick = { viewModel.updateThemeMode(ThemeMode.DARK) },
                    label = { Text(if (isArabic) "داكن" else "Dark") }
                )
            }
        }
    }
}
