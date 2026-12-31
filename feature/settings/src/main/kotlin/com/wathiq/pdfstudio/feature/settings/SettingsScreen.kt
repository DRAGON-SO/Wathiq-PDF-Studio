package com.wathiq.pdfstudio.feature.settings

import android.os.Build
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import java.util.Locale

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

/**
 * UI-only mirror of the app-module update engine's state. The engine
 * (UpdateManager) lives in the app module, which this feature module must
 * not depend on, so the navigation host maps the engine state into this
 * model and passes it in with the action callbacks below. Every value
 * here is display-ready: no URLs, hashes or engine types cross over.
 */
sealed interface SettingsUpdateState {
    data object Idle : SettingsUpdateState
    data object Checking : SettingsUpdateState
    data object UpToDate : SettingsUpdateState

    data class Available(
        val versionName: String,
        val apkSizeBytes: Long,
        val notesAr: String,
        val notesEn: String
    ) : SettingsUpdateState

    data class Downloading(
        val versionName: String,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : SettingsUpdateState

    data object Verifying : SettingsUpdateState

    data class ReadyToInstall(val versionName: String?) : SettingsUpdateState

    data object Installing : SettingsUpdateState

    /**
     * [failureName] is the engine failure enum's name, kept as text so
     * this module never imports engine types; [updateFailureMessage]
     * turns it into a clear Arabic/English message.
     */
    data class Failed(
        val failureName: String,
        val hasUpdate: Boolean
    ) : SettingsUpdateState
}

/**
 * True when retrying can plausibly succeed (network, server, download…).
 * A signature/package mismatch, a downgrade or malformed metadata will
 * fail identically on retry, so those offer no retry button.
 */
fun isUpdateFailureRetryable(failureName: String): Boolean {
    val name = failureName.uppercase(Locale.US)
    return !name.contains("SIGNATURE") &&
        !name.contains("PACKAGE_MISMATCH") &&
        !name.contains("DOWNGRADE") &&
        !name.contains("BAD_METADATA") &&
        !name.contains("INCOMPATIBLE") &&
        !name.contains("UNSUPPORTED")
}

/** True when the failure is the missing "install unknown apps" permission. */
fun isInstallPermissionFailure(failureName: String): Boolean =
    failureName.uppercase(Locale.US).contains("INSTALL_PERMISSION")

/** Clear user-facing message for an engine failure, by enum name. */
fun updateFailureMessage(failureName: String, isArabic: Boolean): String {
    val name = failureName.uppercase(Locale.US)
    return when {
        isInstallPermissionFailure(name) -> if (isArabic) {
            "إذن تثبيت التطبيقات غير مفعّل لوثيق. فعّله من إعدادات النظام ثم حاول التثبيت مجددًا."
        } else {
            "Installing apps is not allowed for Wathiq yet. Enable it in system settings, then try installing again."
        }
        name.contains("NO_NETWORK") || name.contains("NETWORK") ||
            name.contains("OFFLINE") || name.contains("NO_CONNECTION") ->
            if (isArabic) {
                "تعذّر الاتصال بخادم التحديث. تحقق من اتصالك بالإنترنت ثم حاول مجددًا."
            } else {
                "Could not reach the update server. Check your internet connection and try again."
            }
        name.contains("RATE_LIMIT") -> if (isArabic) {
            "تم تجاوز حد طلبات خادم التحديث مؤقتًا. حاول بعد قليل."
        } else {
            "The update server's request limit was reached temporarily. Try again in a little while."
        }
        name.contains("NO_RELEASE") -> if (isArabic) {
            "لا يوجد إصدار منشور متاح حاليًا. حاول لاحقًا."
        } else {
            "No published release is available right now. Please try later."
        }
        name.contains("BAD_METADATA") -> if (isArabic) {
            "بيانات التحديث المنشورة غير صالحة، فلم يُنزَّل شيء."
        } else {
            "The published update information is invalid, so nothing was downloaded."
        }
        name.contains("PACKAGE_MISMATCH") -> if (isArabic) {
            "ملف التحديث لا يطابق تطبيق وثيق، فلم يُثبَّت."
        } else {
            "The update file does not match the Wathiq app, so it was not installed."
        }
        name.contains("DOWNGRADE") -> if (isArabic) {
            "الإصدار المتاح أقدم من الإصدار المثبّت، فلم يُثبَّت."
        } else {
            "The available version is older than the installed one, so it was not installed."
        }
        name.contains("TIMEOUT") || name.contains("TIMED_OUT") ->
            if (isArabic) {
                "انتهت مهلة الاتصال بخادم التحديث. حاول مجددًا."
            } else {
                "The connection to the update server timed out. Please try again."
            }
        name.contains("SERVER") || name.contains("HTTP") ||
            name.contains("NOT_FOUND") || name.contains("MANIFEST") ->
            if (isArabic) {
                "تعذّر الوصول إلى خادم التحديث حاليًا. حاول لاحقًا."
            } else {
                "The update server could not be reached right now. Please try later."
            }
        name.contains("STORAGE") || name.contains("SPACE") || name.contains("DISK") ->
            if (isArabic) {
                "مساحة التخزين المتاحة غير كافية لتنزيل التحديث."
            } else {
                "There is not enough free storage to download the update."
            }
        name.contains("SIGNATURE") ->
            if (isArabic) {
                "توقيع ملف التحديث لا يطابق توقيع تطبيق وثيق المثبّت، فلم يُثبَّت."
            } else {
                "The update file is not signed with the installed Wathiq app's key, so it was not installed."
            }
        name.contains("VERIF") || name.contains("HASH") ||
            name.contains("CHECKSUM") || name.contains("INTEGRITY") ->
            if (isArabic) {
                "فشل التحقق من سلامة ملف التحديث، فلم يُثبَّت. حاول التنزيل مجددًا."
            } else {
                "The update file failed its integrity check, so it was not installed. Try downloading again."
            }
        name.contains("DOWNLOAD") -> if (isArabic) {
            "فشل تنزيل التحديث. تحقق من الاتصال ثم حاول مجددًا."
        } else {
            "Downloading the update failed. Check your connection and try again."
        }
        name.contains("INSTALL") -> if (isArabic) {
            "تعذّر بدء تثبيت التحديث. حاول مجددًا."
        } else {
            "Installing the update could not be started. Please try again."
        }
        name.contains("CANCEL") -> if (isArabic) {
            "أُلغي تنزيل التحديث."
        } else {
            "The update download was cancelled."
        }
        else -> if (isArabic) {
            "حدث خطأ أثناء التحديث. حاول مجددًا."
        } else {
            "Something went wrong while updating. Please try again."
        }
    }
}

/** "12.3 MB" — Western digits so Roboto renders them in both languages. */
fun formatUpdateMegabytes(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes.coerceAtLeast(0L) / 1_000_000.0)

/** Whole-percent download progress, or null when the total is unknown. */
fun updateProgressPercent(downloadedBytes: Long, totalBytes: Long): Int? =
    if (totalBytes > 0L) {
        ((downloadedBytes.coerceIn(0L, totalBytes) * 100L) / totalBytes).toInt()
    } else {
        null
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onOpenHistory: () -> Unit,
    effectiveLanguage: AppLanguage,
    onOpenLicenses: () -> Unit = {},
    // In-app update state and actions, supplied by the navigation host.
    // Defaults keep every existing call site working unchanged: with no
    // engine wired in, the card simply offers a manual check that does
    // nothing rather than breaking the screen.
    updateState: SettingsUpdateState = SettingsUpdateState.Idle,
    onCheckForUpdate: () -> Unit = {},
    onDownloadUpdate: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onRetryUpdate: () -> Unit = {},
    onDismissUpdateFailure: () -> Unit = {},
    onOpenInstallPermissionSettings: () -> Unit = {},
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

            // Updates also live outside when(state): checking for a new
            // version must work even while preferences load or fail, and
            // a manual check always answers — a new version to download,
            // or an explicit "you are on the latest version".
            UpdatesCard(
                isArabic = isArabic,
                cardColor = cardColor,
                borderColor = borderColor,
                dark = dark,
                updateState = updateState,
                onCheckForUpdate = onCheckForUpdate,
                onDownloadUpdate = onDownloadUpdate,
                onCancelUpdateDownload = onCancelUpdateDownload,
                onInstallUpdate = onInstallUpdate,
                onRetryUpdate = onRetryUpdate,
                onDismissUpdateFailure = onDismissUpdateFailure,
                onOpenInstallPermissionSettings = onOpenInstallPermissionSettings
            )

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

            DeveloperSignatureCard(isArabic = isArabic)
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

/**
 * The «التحديثات» / Updates card: current version, a manual check with a
 * loading state, an explicit up-to-date answer, and — when a newer
 * version exists — its notes, size and a download that continues here
 * through progress, verification and install.
 */
@Composable
private fun UpdatesCard(
    isArabic: Boolean,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    updateState: SettingsUpdateState,
    onCheckForUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onInstallUpdate: () -> Unit,
    onRetryUpdate: () -> Unit,
    onDismissUpdateFailure: () -> Unit,
    onOpenInstallPermissionSettings: () -> Unit
) {
    val context = LocalContext.current
    val currentVersion = remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION") info.versionCode.toLong()
            }
            val name = info.versionName?.takeIf { it.isNotBlank() }
            if (name != null) "$name ($code)" else code.toString()
        }.getOrNull()
    }

    SettingsSectionCard(
        title = if (isArabic) "التحديثات" else "Updates",
        subtitle = when {
            currentVersion == null ->
                if (isArabic) "التحقق من وجود إصدار جديد" else "Check for a new version"
            isArabic -> "الإصدار الحالي $currentVersion"
            else -> "Current version $currentVersion"
        },
        icon = Icons.Filled.Refresh,
        cardColor = cardColor,
        borderColor = borderColor,
        dark = dark
    ) {
        when (val update = updateState) {
            SettingsUpdateState.Idle -> {
                UpdatePrimaryButton(
                    label = if (isArabic) "التحقق من التحديثات" else "Check for updates",
                    icon = Icons.Filled.Refresh,
                    dark = dark,
                    onClick = onCheckForUpdate
                )
            }
            SettingsUpdateState.Checking -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        color = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = if (isArabic) {
                            "جارٍ التحقق من التحديثات…"
                        } else {
                            "Checking for updates…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            SettingsUpdateState.UpToDate -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = if (isArabic) {
                            "أنت على آخر إصدار"
                        } else {
                            "You are on the latest version"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
                UpdatePrimaryButton(
                    label = if (isArabic) "التحقق مجددًا" else "Check again",
                    icon = Icons.Filled.Refresh,
                    dark = dark,
                    onClick = onCheckForUpdate
                )
            }
            is SettingsUpdateState.Available -> {
                Text(
                    text = if (isArabic) {
                        "يتوفر تحديث جديد: الإصدار ${update.versionName}"
                    } else {
                        "A new update is available: version ${update.versionName}"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isArabic) {
                        "حجم التنزيل ${formatUpdateMegabytes(update.apkSizeBytes)}"
                    } else {
                        "Download size ${formatUpdateMegabytes(update.apkSizeBytes)}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val notes = (if (isArabic) update.notesAr else update.notesEn).trim()
                if (notes.isNotEmpty()) {
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                UpdatePrimaryButton(
                    label = if (isArabic) "تنزيل وتثبيت" else "Download and install",
                    icon = Icons.Filled.Download,
                    dark = dark,
                    onClick = onDownloadUpdate
                )
            }
            is SettingsUpdateState.Downloading -> {
                val percent = updateProgressPercent(
                    update.downloadedBytes,
                    update.totalBytes
                )
                Text(
                    text = if (isArabic) {
                        "جارٍ تنزيل الإصدار ${update.versionName}…"
                    } else {
                        "Downloading version ${update.versionName}…"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
                if (percent != null) {
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        color = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal,
                        trackColor = if (dark) {
                            SettingsPalette.DarkBorder
                        } else {
                            SettingsPalette.LightBorder
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .semantics {
                                contentDescription = if (isArabic) {
                                    "تقدم التنزيل $percent بالمئة"
                                } else {
                                    "Download progress $percent percent"
                                }
                            }
                    )
                    Text(
                        text = "$percent%  •  " +
                            "${formatUpdateMegabytes(update.downloadedBytes)} / " +
                            formatUpdateMegabytes(update.totalBytes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LinearProgressIndicator(
                        color = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = formatUpdateMegabytes(update.downloadedBytes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                UpdateSecondaryButton(
                    label = if (isArabic) "إلغاء التنزيل" else "Cancel download",
                    icon = Icons.Filled.Close,
                    dark = dark,
                    onClick = onCancelUpdateDownload
                )
            }
            SettingsUpdateState.Verifying -> {
                UpdateBusyRow(
                    label = if (isArabic) {
                        "جارٍ التحقق من سلامة ملف التحديث…"
                    } else {
                        "Verifying the update file…"
                    },
                    dark = dark
                )
            }
            is SettingsUpdateState.ReadyToInstall -> {
                Text(
                    text = when {
                        update.versionName == null ->
                            if (isArabic) {
                                "اكتمل التنزيل، والتحديث جاهز للتثبيت"
                            } else {
                                "Download complete. The update is ready to install"
                            }
                        isArabic ->
                            "اكتمل تنزيل الإصدار ${update.versionName}، وهو جاهز للتثبيت"
                        else ->
                            "Version ${update.versionName} is downloaded and ready to install"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
                UpdatePrimaryButton(
                    label = if (isArabic) "تثبيت التحديث" else "Install update",
                    icon = Icons.Filled.Download,
                    dark = dark,
                    onClick = onInstallUpdate
                )
            }
            SettingsUpdateState.Installing -> {
                UpdateBusyRow(
                    label = if (isArabic) {
                        "جارٍ فتح مثبّت التحديث…"
                    } else {
                        "Opening the update installer…"
                    },
                    dark = dark
                )
            }
            is SettingsUpdateState.Failed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = updateFailureMessage(update.failureName, isArabic),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (isInstallPermissionFailure(update.failureName)) {
                    UpdatePrimaryButton(
                        label = if (isArabic) {
                            "فتح إعدادات إذن التثبيت"
                        } else {
                            "Open install permission settings"
                        },
                        icon = Icons.Filled.Settings,
                        dark = dark,
                        onClick = onOpenInstallPermissionSettings
                    )
                }
                if (isUpdateFailureRetryable(update.failureName)) {
                    UpdatePrimaryButton(
                        label = if (isArabic) "إعادة المحاولة" else "Try again",
                        icon = Icons.Filled.Refresh,
                        dark = dark,
                        onClick = onRetryUpdate
                    )
                }
                UpdateSecondaryButton(
                    label = if (isArabic) "إغلاق" else "Dismiss",
                    icon = Icons.Filled.Close,
                    dark = dark,
                    onClick = onDismissUpdateFailure
                )
            }
        }
    }
}

@Composable
private fun UpdateBusyRow(label: String, dark: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CircularProgressIndicator(
            color = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** Full-width navy/teal action, at least 48dp tall for touch access. */
@Composable
private fun UpdatePrimaryButton(
    label: String,
    icon: ImageVector,
    dark: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal,
            contentColor = if (dark) SettingsPalette.NavyDeep else Color.White
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun UpdateSecondaryButton(
    label: String,
    icon: ImageVector,
    dark: Boolean,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = if (dark) SettingsPalette.TealBright else SettingsPalette.Teal
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
    }
}


/**
 * Developer signature, shown inside Settings only. It is a plain UI
 * label: it is never written into exported, merged, scanned or
 * shared files.
 */
@Composable
private fun DeveloperSignatureCard(isArabic: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        SettingsPalette.NavyDeep,
                        SettingsPalette.Navy,
                        SettingsPalette.Teal
                    )
                )
            )
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = if (isArabic) {
                    "مطوّر البرنامج Mr_Salman"
                } else {
                    "App developer Mr_Salman"
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (isArabic) "مطوّر البرنامج" else "App Developer",
                style = MaterialTheme.typography.labelLarge,
                color = SettingsPalette.TealBright,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Mr_Salman",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Wathiq PDF Studio",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.82f),
                textAlign = TextAlign.Center
            )
        }
    }
}
