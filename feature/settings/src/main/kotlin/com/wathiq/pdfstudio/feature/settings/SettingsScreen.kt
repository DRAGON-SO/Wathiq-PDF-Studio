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
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferencesState
import com.wathiq.pdfstudio.core.common.preferences.isArabic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onOpenHistory: () -> Unit,
    effectiveLanguage: AppLanguage,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.preferences.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    // Texts follow the centrally resolved language; chip selection below still
    // reflects the stored choice, so SYSTEM remains selected when chosen.
    val isArabic = effectiveLanguage.isArabic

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
            error?.let { settingsError ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when (settingsError) {
                            SettingsError.LANGUAGE_SAVE_FAILED ->
                                if (isArabic) "تعذّر حفظ اللغة" else "Could not save language"
                            SettingsError.THEME_SAVE_FAILED ->
                                if (isArabic) "تعذّر حفظ المظهر" else "Could not save theme"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = viewModel::dismissError) {
                        Text(if (isArabic) "إغلاق" else "Dismiss")
                    }
                }
            }

            // Selection chips exist only for Loaded values, so defaults are
            // never shown as the user's saved settings. A load failure
            // stays visible here and is not dismissible or erased by a
            // later successful save.
            when (val current = state) {
                UserPreferencesState.Loading -> Text(
                    text = if (isArabic) "جارٍ تحميل الإعدادات…" else "Loading settings…",
                    style = MaterialTheme.typography.bodyMedium
                )
                UserPreferencesState.Error -> Text(
                    text = if (isArabic) "تعذّر تحميل الإعدادات" else "Could not load settings",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                is UserPreferencesState.Loaded -> {
                    val prefs = current.preferences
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

                    Button(
                        onClick = onOpenHistory,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isArabic) "سجل العمليات" else "Operation history")
                    }
                }
            }
        }
    }
}
