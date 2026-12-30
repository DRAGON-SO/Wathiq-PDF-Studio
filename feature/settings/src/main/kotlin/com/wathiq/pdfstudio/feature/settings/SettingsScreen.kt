package com.wathiq.pdfstudio.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferencesState
import com.wathiq.pdfstudio.core.common.preferences.isArabic

/** Local visual tokens for this screen only; persistence/theme logic is unchanged. */
private object SettingsPalette {
    val Navy = Color(0xFF0A2540)
    val NavyDeep = Color(0xFF061A30)
    val Teal = Color(0xFF0B7F86)
    val TealBright = Color(0xFF2EC4B6)
    val LightBackground = Color(0xFFF2F7F9)
    val DarkBackground = Color(0xFF071523)
    val LightCard = Color(0xFFFFFFFF)
    val DarkCard = Color(0xFF0E2438)
    val LightBorder = Color(0xFFD7E6EC)
    val DarkBorder = Color(0xFF21445E)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onOpenHistory: () -> Unit,
    effectiveLanguage: AppLanguage,
    onOpenLicenses: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.preferences.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    // Texts follow the centrally resolved language; selection below still
    // reflects the stored choice, so SYSTEM remains selected when chosen.
    val isArabic = effectiveLanguage.isArabic
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pageBackground = if (dark) SettingsPalette.DarkBackground else SettingsPalette.LightBackground
    val cardColor = if (dark) SettingsPalette.DarkCard else SettingsPalette.LightCard
    val borderColor = if (dark) SettingsPalette.DarkBorder else SettingsPalette.LightBorder

    Scaffold(
        containerColor = pageBackground,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isArabic) "الإعدادات" else "Settings",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isArabic) "رجوع" else "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SettingsPalette.Navy,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsHeader(isArabic = isArabic)

            error?.let { settingsError ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = when (settingsError) {
                                SettingsError.LANGUAGE_SAVE_FAILED ->
                                    if (isArabic) "تعذّر حفظ اللغة" else "Could not save language"
                                SettingsError.THEME_SAVE_FAILED ->
                                    if (isArabic) "تعذّر حفظ المظهر" else "Could not save theme"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::dismissError) {
                            Text(if (isArabic) "إغلاق" else "Dismiss")
                        }
                    }
                }
            }

            // Selection controls exist only for Loaded values, so defaults are
            // never shown as the user's saved settings. A load failure stays
            // visible here and is not dismissible or erased by a later save.
            when (val current = state) {
                UserPreferencesState.Loading -> SettingsStateCard(
                    cardColor = cardColor,
                    borderColor = borderColor
                ) {
                    CircularProgressIndicator(
                        color = SettingsPalette.Teal,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = if (isArabic) "جارٍ تحميل الإعدادات…" else "Loading settings…",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                UserPreferencesState.Error -> SettingsStateCard(
                    cardColor = cardColor,
                    borderColor = borderColor
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = if (isArabic) "تعذّر تحميل الإعدادات" else "Could not load settings",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
                is UserPreferencesState.Loaded -> {
                    val prefs = current.preferences

                    SettingsSectionCard(
                        title = if (isArabic) "اللغة" else "Language",
                        subtitle = if (isArabic) {
                            "لغة واجهة التطبيق واتجاهها"
                        } else {
                            "App interface language and direction"
                        },
                        icon = Icons.Filled.Language,
                        cardColor = cardColor,
                        borderColor = borderColor,
                        dark = dark
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ChoiceOption(
                                label = "العربية",
                                icon = null,
                                selected = prefs.language == AppLanguage.ARABIC,
                                dark = dark,
                                modifier = Modifier.weight(1f)
                            ) { viewModel.updateLanguage(AppLanguage.ARABIC) }
                            ChoiceOption(
                                label = "English",
                                icon = null,
                                selected = prefs.language == AppLanguage.ENGLISH,
                                dark = dark,
                                modifier = Modifier.weight(1f)
                            ) { viewModel.updateLanguage(AppLanguage.ENGLISH) }
                            ChoiceOption(
                                label = if (isArabic) "النظام" else "System",
                                icon = null,
                                selected = prefs.language == AppLanguage.SYSTEM,
                                dark = dark,
                                modifier = Modifier.weight(1f)
                            ) { viewModel.updateLanguage(AppLanguage.SYSTEM) }
                        }
                    }

                    SettingsSectionCard(
                        title = if (isArabic) "المظهر" else "Theme",
                        subtitle = if (isArabic) {
                            "يُحفظ اختيارك ويُطبَّق على التطبيق"
                        } else {
                            "Your choice is saved and applied across the app"
                        },
                        icon = Icons.Filled.Brightness6,
                        cardColor = cardColor,
                        borderColor = borderColor,
                        dark = dark
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ChoiceOption(
                                label = if (isArabic) "النظام" else "System",
                                icon = Icons.Filled.Settings,
                                selected = prefs.themeMode == ThemeMode.SYSTEM,
                                dark = dark,
                                modifier = Modifier.weight(1f)
                            ) { viewModel.updateThemeMode(ThemeMode.SYSTEM) }
                            ChoiceOption(
                                label = if (isArabic) "فاتح" else "Light",
                                icon = Icons.Filled.LightMode,
                                selected = prefs.themeMode == ThemeMode.LIGHT,
                                dark = dark,
                                modifier = Modifier.weight(1f)
                            ) { viewModel.updateThemeMode(ThemeMode.LIGHT) }
                            ChoiceOption(
                                label = if (isArabic) "داكن" else "Dark",
                                icon = Icons.Filled.DarkMode,
                                selected = prefs.themeMode == ThemeMode.DARK,
                                dark = dark,
                                modifier = Modifier.weight(1f)
                            ) { viewModel.updateThemeMode(ThemeMode.DARK) }
                        }
                    }

                    HistoryEntryCard(
                        isArabic = isArabic,
                        cardColor = cardColor,
                        borderColor = borderColor,
                        dark = dark,
                        onClick = onOpenHistory
                    )
                }
            }

            // Legal notices stay reachable even while preferences load or
            // fail: they describe what ships in the app, not user settings.
            SettingsEntryCard(
                title = if (isArabic) "إشعارات الطرف الثالث" else "Third-party notices",
                subtitle = if (isArabic) {
                    "تراخيص المكونات والخطوط المدمجة في التطبيق"
                } else {
                    "Licences of bundled components and fonts"
                },
                icon = Icons.Filled.Description,
                contentDescription = if (isArabic) {
                    "فتح إشعارات الطرف الثالث"
                } else {
                    "Open third-party notices"
                },
                cardColor = cardColor,
                borderColor = borderColor,
                dark = dark,
                onClick = onOpenLicenses
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SettingsHeader(isArabic: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(SettingsPalette.NavyDeep, SettingsPalette.Navy, SettingsPalette.Teal)
                )
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(25.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isArabic) "تخصيص وثيق" else "Personalise Wathiq",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = if (isArabic) {
                        "اللغة والمظهر وسجل العمليات وإشعارات الطرف الثالث في مكان واحد"
                    } else {
                        "Language, theme, history and third-party notices in one place"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.86f)
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (dark) SettingsPalette.Teal.copy(alpha = 0.28f)
                            else SettingsPalette.Teal.copy(alpha = 0.12f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun ChoiceOption(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val container = when {
        selected && dark -> SettingsPalette.Teal.copy(alpha = 0.32f)
        selected -> SettingsPalette.Teal.copy(alpha = 0.13f)
        dark -> Color.White.copy(alpha = 0.04f)
        else -> SettingsPalette.LightBackground
    }
    val outline = if (selected) {
        if (dark) SettingsPalette.TealBright else SettingsPalette.Teal
    } else {
        if (dark) SettingsPalette.DarkBorder else SettingsPalette.LightBorder
    }
    val contentColor = if (selected) {
        if (dark) Color.White else SettingsPalette.Navy
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier
            .heightIn(min = 52.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .border(if (selected) 1.5.dp else 1.dp, outline, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) outline else contentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2
            )
            if (selected) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = outline,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun HistoryEntryCard(
    isArabic: Boolean,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    onClick: () -> Unit
) {
    SettingsEntryCard(
        title = if (isArabic) "سجل العمليات" else "Operation history",
        subtitle = if (isArabic) {
            "عرض العمليات السابقة وحالاتها"
        } else {
            "View previous operations and their status"
        },
        icon = Icons.Filled.History,
        contentDescription = if (isArabic) "فتح سجل العمليات" else "Open operation history",
        cardColor = cardColor,
        borderColor = borderColor,
        dark = dark,
        onClick = onClick
    )
}

@Composable
private fun SettingsEntryCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    contentDescription: String,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .semantics {
                this.contentDescription = contentDescription
            },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SettingsPalette.Navy),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = SettingsPalette.TealBright,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal
            )
        }
    }
}

@Composable
private fun SettingsStateCard(
    cardColor: Color,
    borderColor: Color,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) { content() }
    }
}
