package com.wathiq.pdfstudio.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.isArabic
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Matches the Settings screen palette so the two screens read as one. */
private object LicensesPalette {
    val Navy = Color(0xFF0A2540)
    val Teal = Color(0xFF0B7F86)
    val TealBright = Color(0xFF2EC4B6)
    val LightBackground = Color(0xFFF2F7F9)
    val DarkBackground = Color(0xFF071523)
    val LightCard = Color(0xFFFFFFFF)
    val DarkCard = Color(0xFF0E2438)
    val LightBorder = Color(0xFFD7E6EC)
    val DarkBorder = Color(0xFF21445E)
}

private sealed interface LicensesUiState {
    data object Loading : LicensesUiState
    data object Error : LicensesUiState
    data class Loaded(val entries: List<LicenseEntry>) : LicensesUiState
}

private sealed interface LicenseTextState {
    data object Loading : LicenseTextState
    data object Error : LicenseTextState
    data class Loaded(val lines: List<String>) : LicenseTextState
}

/**
 * Third-party notices: lists every licence text bundled under
 * `assets/licenses/` (including subdirectories such as `pdfium/`) and
 * shows the full text of the selected one. Discovery is at runtime from
 * the merged assets, so notices can never drift from what actually ships.
 * Chrome follows [effectiveLanguage] (Arabic/RTL or English/LTR); licence
 * bodies themselves are always rendered left-to-right as written.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(
    onNavigateBack: () -> Unit,
    effectiveLanguage: AppLanguage
) {
    val isArabic = effectiveLanguage.isArabic
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pageBackground =
        if (dark) LicensesPalette.DarkBackground else LicensesPalette.LightBackground
    val cardColor = if (dark) LicensesPalette.DarkCard else LicensesPalette.LightCard
    val borderColor = if (dark) LicensesPalette.DarkBorder else LicensesPalette.LightBorder

    var selected by remember { mutableStateOf<LicenseEntry?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    // System back from a licence text returns to the list first.
    BackHandler(enabled = selected != null) { selected = null }

    val listState by produceState<LicensesUiState>(
        initialValue = LicensesUiState.Loading,
        reloadKey
    ) {
        value = LicensesUiState.Loading
        value = withContext(Dispatchers.IO) {
            try {
                val entries = collectLicenseEntries { path ->
                    context.assets.list(path)
                }
                LicensesUiState.Loaded(entries)
            } catch (e: IOException) {
                LicensesUiState.Error
            }
        }
    }

    Scaffold(
        containerColor = pageBackground,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = selected?.title
                            ?: if (isArabic) {
                                "إشعارات الطرف الثالث"
                            } else {
                                "Third-party notices"
                            },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (selected != null) selected = null else onNavigateBack()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isArabic) "رجوع" else "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = LicensesPalette.Navy,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                )
            )
        }
    ) { innerPadding ->
        val entry = selected
        if (entry != null) {
            LicenseTextContent(
                entry = entry,
                isArabic = isArabic,
                cardColor = cardColor,
                borderColor = borderColor,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else {
            when (val state = listState) {
                LicensesUiState.Loading -> LicensesStateMessage(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    CircularProgressIndicator(
                        color = LicensesPalette.Teal,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = if (isArabic) {
                            "جارٍ تحميل التراخيص…"
                        } else {
                            "Loading licences…"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                LicensesUiState.Error -> LicensesStateMessage(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = if (isArabic) {
                            "تعذّر تحميل إشعارات الطرف الثالث"
                        } else {
                            "Could not load third-party notices"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                    TextButton(onClick = { reloadKey++ }) {
                        Text(if (isArabic) "إعادة المحاولة" else "Retry")
                    }
                }
                is LicensesUiState.Loaded -> {
                    if (state.entries.isEmpty()) {
                        LicensesStateMessage(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(30.dp)
                            )
                            Text(
                                text = if (isArabic) {
                                    "لا توجد إشعارات تراخيص مدمجة"
                                } else {
                                    "No bundled licence notices"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LicenseEntryList(
                            entries = state.entries,
                            isArabic = isArabic,
                            cardColor = cardColor,
                            borderColor = borderColor,
                            dark = dark,
                            onSelect = { selected = it },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseEntryList(
    entries: List<LicenseEntry>,
    isArabic: Boolean,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    onSelect: (LicenseEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val grouped = remember(entries) { entries.groupBy { it.group } }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "intro") {
            Text(
                text = if (isArabic) {
                    "تراخيص المكونات والخطوط مفتوحة المصدر المدمجة في وثيق " +
                        "(${entries.size}). اضغط أي عنصر لعرض نص الترخيص الكامل."
                } else {
                    "Licences of the open-source components and fonts bundled " +
                        "with Wathiq (${entries.size}). Tap an item to read " +
                        "the full licence text."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        grouped.forEach { (group, groupEntries) ->
            if (group.isNotEmpty()) {
                item(key = "group-$group") {
                    Text(
                        text = licenseGroupTitle(group),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (dark) LicensesPalette.TealBright else LicensesPalette.Teal,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                    )
                }
            }
            items(groupEntries, key = { it.assetPath }) { entry ->
                LicenseEntryRow(
                    entry = entry,
                    isArabic = isArabic,
                    cardColor = cardColor,
                    borderColor = borderColor,
                    dark = dark,
                    onClick = { onSelect(entry) }
                )
            }
        }
    }
}

@Composable
private fun LicenseEntryRow(
    entry: LicenseEntry,
    isArabic: Boolean,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .semantics {
                contentDescription = if (isArabic) {
                    "عرض ترخيص ${entry.title}"
                } else {
                    "View licence: ${entry.title}"
                }
            },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (dark) {
                            LicensesPalette.Teal.copy(alpha = 0.28f)
                        } else {
                            LicensesPalette.Teal.copy(alpha = 0.12f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Description,
                    contentDescription = null,
                    tint = if (dark) LicensesPalette.TealBright else LicensesPalette.Teal,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                // The exact shipped file, so the notice is traceable.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = "assets/${entry.assetPath}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (dark) LicensesPalette.TealBright else LicensesPalette.Teal
            )
        }
    }
}

@Composable
private fun LicenseTextContent(
    entry: LicenseEntry,
    isArabic: Boolean,
    cardColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var reloadKey by remember(entry.assetPath) { mutableIntStateOf(0) }
    val textState by produceState<LicenseTextState>(
        initialValue = LicenseTextState.Loading,
        entry.assetPath,
        reloadKey
    ) {
        value = LicenseTextState.Loading
        value = withContext(Dispatchers.IO) {
            try {
                val bytes = context.assets.open(entry.assetPath).use { input ->
                    // Bounded read: never load an unbounded asset into memory.
                    val buffer = ByteArray(MAX_LICENSE_BYTES + 1)
                    var total = 0
                    while (total < buffer.size) {
                        val read = input.read(buffer, total, buffer.size - total)
                        if (read < 0) break
                        total += read
                    }
                    if (total > MAX_LICENSE_BYTES) {
                        throw IOException("Licence asset too large: ${entry.assetPath}")
                    }
                    buffer.copyOf(total)
                }
                val text = licensePlainText(
                    entry.assetPath,
                    bytes.toString(Charsets.UTF_8)
                )
                LicenseTextState.Loaded(text.lines())
            } catch (e: IOException) {
                LicenseTextState.Error
            }
        }
    }

    when (val state = textState) {
        LicenseTextState.Loading -> LicensesStateMessage(modifier = modifier) {
            CircularProgressIndicator(
                color = LicensesPalette.Teal,
                modifier = Modifier.size(28.dp)
            )
            Text(
                text = if (isArabic) "جارٍ تحميل الترخيص…" else "Loading licence…",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        LicenseTextState.Error -> LicensesStateMessage(modifier = modifier) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = if (isArabic) {
                    "تعذّر تحميل نص هذا الترخيص"
                } else {
                    "Could not load this licence text"
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center
            )
            TextButton(onClick = { reloadKey++ }) {
                Text(if (isArabic) "إعادة المحاولة" else "Retry")
            }
        }
        is LicenseTextState.Loaded -> {
            // Licence bodies are written left-to-right even in Arabic UI.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Card(
                    modifier = modifier
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .border(1.dp, borderColor, RoundedCornerShape(16.dp)),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardColor),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        items(state.lines.size) { index ->
                            Text(
                                text = state.lines[index].ifEmpty { " " },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LicensesStateMessage(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
    ) { content() }
}
