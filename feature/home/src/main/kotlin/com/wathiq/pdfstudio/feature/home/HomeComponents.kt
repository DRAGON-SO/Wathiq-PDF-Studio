package com.wathiq.pdfstudio.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wathiq.pdfstudio.core.common.model.AuthorizedFolder
import com.wathiq.pdfstudio.core.common.model.DocumentSourceType
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.ManagedDocument
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqPalette

// Wathiq home identity: deep navy, white and turquoise accents, taken
// from the design-system palette so Home cannot drift from the shell,
// top bars and theme. Surfaces and text outside the hero still come
// from MaterialTheme so dark mode stays legible.
private val WathiqNavy = WathiqPalette.Navy800
private val WathiqNavyDeep = WathiqPalette.Navy900
private val WathiqTurquoise = WathiqPalette.Turquoise500
// Dark enough for white text/icons on it (5.24:1) and for foreground
// use on white (5.24:1); the bright Turquoise500 is decorative only
// (2.93:1 on white, so never text or a meaningful icon in light theme).
private val WathiqTurquoiseDark = WathiqPalette.Turquoise700

// Navy/turquoise-dark are identity colours on the (always dark) hero, but as
// foreground on a themed surface they need lighter variants in dark mode.
// Luminance of the theme background reflects the app's chosen theme mode.
@Composable
private fun navyOnSurface(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFA9CBE8) else WathiqNavy

@Composable
private fun turquoiseOnSurface(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF4FD1C5) else WathiqTurquoiseDark

/** One main-tool card on Home; see the uniform grid in [WorkspaceQuickActions]. */
private data class HomeToolSpec(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
    val featuredAi: Boolean = false
)

/**
 * Grid columns for the main tools, from available width and font scale:
 * three on wide screens, two on phones, one only when very narrow or
 * when large fonts would crush two columns into ellipses.
 */
internal fun homeToolColumns(widthDp: Float, fontScale: Float): Int = when {
    fontScale >= 1.3f && widthDp >= 720f -> 3
    fontScale >= 1.3f && widthDp >= 440f -> 2
    fontScale >= 1.3f -> 1
    widthDp >= 560f -> 3
    widthDp >= 320f -> 2
    else -> 1
}

@Composable
internal fun WorkspaceQuickActions(
    isArabic: Boolean,
    isBusy: Boolean,
    documentCount: Int,
    favoriteCount: Int,
    folderCount: Int,
    onOpenReader: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenOrganizer: () -> Unit,
    onOpenCompress: () -> Unit,
    onOpenConvert: () -> Unit,
    onOpenOcr: () -> Unit,
    onOpenScanner: () -> Unit,
    onOpenTranslate: () -> Unit,
    onImportPdf: () -> Unit,
    onAddFolder: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        HomeHero(
            isArabic = isArabic,
            isBusy = isBusy,
            documentCount = documentCount,
            favoriteCount = favoriteCount,
            folderCount = folderCount,
            onImportPdf = onImportPdf,
            onAddFolder = onAddFolder
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                title = if (isArabic) "الأدوات الرئيسية" else "Main tools",
                subtitle = if (isArabic) {
                    "كل ما تحتاجه للعمل على ملفات PDF"
                } else {
                    "Everything you need for your PDFs"
                }
            )
            // One spec list for every tool: same filled Material icon
            // style, same badge, same layout, so no card looks like it
            // came from a different app. Directional glyphs (reader,
            // merge) are AutoMirrored and flip correctly in RTL; the
            // reader glyph matches the bottom-bar/rail destination.
            val tools = listOf(
                HomeToolSpec(
                    icon = Icons.AutoMirrored.Filled.MenuBook,
                    title = if (isArabic) "قارئ PDF" else "PDF Reader",
                    subtitle = if (isArabic) "اقرأ وتصفّح" else "Read & browse",
                    onClick = onOpenReader
                ),
                HomeToolSpec(
                    icon = Icons.Default.AutoAwesome,
                    title = "Wathiq AI",
                    subtitle = if (isArabic) {
                        "اسأل مستندك"
                    } else {
                        "Ask your document"
                    },
                    onClick = onOpenAssistant,
                    featuredAi = true
                ),
                HomeToolSpec(
                    icon = Icons.Default.DocumentScanner,
                    title = if (isArabic) "ماسح مستندات" else "Document Scanner",
                    subtitle = if (isArabic) {
                        "امسح بالكاميرا"
                    } else {
                        "Scan with camera"
                    },
                    onClick = onOpenScanner
                ),
                HomeToolSpec(
                    icon = Icons.AutoMirrored.Filled.CallMerge,
                    // Named for what it opens (the organizer merges,
                    // splits and reorders pages) instead of the vague
                    // "PDF Tools", so merge is findable at a glance.
                    title = if (isArabic) "دمج وإدارة PDF" else "Merge & Manage PDF",
                    subtitle = if (isArabic) {
                        "دمج وتقسيم وترتيب"
                    } else {
                        "Merge, split & reorder"
                    },
                    onClick = onOpenOrganizer
                ),
                HomeToolSpec(
                    icon = Icons.Default.Compress,
                    title = if (isArabic) "ضغط PDF" else "Compress PDF",
                    subtitle = if (isArabic) "تقليل حجم الملف" else "Reduce file size",
                    onClick = onOpenCompress
                ),
                HomeToolSpec(
                    icon = Icons.Default.SwapHoriz,
                    title = if (isArabic) "تحويل PDF" else "Convert PDF",
                    subtitle = if (isArabic) "تحويل الصيغ" else "Convert formats",
                    onClick = onOpenConvert
                ),
                HomeToolSpec(
                    icon = Icons.Default.TextFields,
                    title = if (isArabic) "مسح ضوئي OCR" else "OCR Scan",
                    subtitle = if (isArabic) "استخراج النص" else "Extract text",
                    onClick = onOpenOcr
                ),
                HomeToolSpec(
                    icon = Icons.Default.Translate,
                    title = if (isArabic) "ترجمة PDF" else "Translate PDF",
                    subtitle = if (isArabic) "عربي ↔ إنجليزي" else "Arabic ↔ English",
                    onClick = onOpenTranslate
                )
            )
            // Columns follow the available width (and the user's font
            // scale), not the device class: three across on wide
            // screens, two on phones, one on very narrow screens or
            // with large fonts so titles never crush into ellipses.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val fontScale = LocalDensity.current.fontScale
                val columns = homeToolColumns(maxWidth.value, fontScale)
                // One height for every card, growing with font scale so
                // Arabic/Latin text is not clipped at large fonts.
                val cardHeight = if (columns == 1) {
                    maxOf(96.dp, (72.dp * fontScale) + 24.dp)
                } else {
                    maxOf(112.dp, (88.dp * fontScale) + 24.dp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Reader and Wathiq AI are the two primary tools and
                    // always share the first row side by side (stacked
                    // only in the one-column layout), so the assistant
                    // is visible immediately. The remaining six tools
                    // then form complete uniform rows on phones
                    // (2 columns) and wide screens (3), with no lone
                    // Translate card or blank grid cell.
                    if (columns == 1) {
                        tools.take(2).forEach { tool ->
                            CompactToolCard(
                                tool = tool,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(cardHeight)
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(cardHeight),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            tools.take(2).forEach { tool ->
                                CompactToolCard(
                                    tool = tool,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                    }
                    tools.drop(2).chunked(columns).forEach { rowTools ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(cardHeight),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowTools.forEach { tool ->
                                CompactToolCard(
                                    tool = tool,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHero(
    isArabic: Boolean,
    isBusy: Boolean,
    documentCount: Int,
    favoriteCount: Int,
    folderCount: Int,
    onImportPdf: () -> Unit,
    onAddFolder: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    // Teal700 (not bright turquoise) at the end keeps the white
                    // subtitle/stats at WCAG AA over every gradient stop.
                    colors = listOf(WathiqNavyDeep, WathiqNavy, WathiqPalette.Teal700)
                )
            )
    ) {
        // Decorative identity circles, kept behind the content.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 34.dp, y = (-42).dp)
                .size(128.dp)
                .clip(CircleShape)
                .background(WathiqTurquoise.copy(alpha = 0.22f))
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-30).dp, y = 44.dp)
                .size(96.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.07f))
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = null,
                        tint = WathiqTurquoiseDark,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isArabic) "مرحباً بك في وَثيق" else "Welcome to Wathiq",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isArabic) {
                            "مستنداتك وأدوات PDF في مكان واحد"
                        } else {
                            "Your documents and PDF tools in one place"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.92f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HeroStat(
                    value = documentCount,
                    label = if (isArabic) "مستند" else "Documents",
                    modifier = Modifier.weight(1f)
                )
                HeroStat(
                    value = favoriteCount,
                    label = if (isArabic) "في المفضلة" else "Favorites",
                    modifier = Modifier.weight(1f)
                )
                HeroStat(
                    value = folderCount,
                    label = if (isArabic) "مجلد مصرح" else "Folders",
                    modifier = Modifier.weight(1f)
                )
            }

            // Side by side normally; stacked full-width on very narrow
            // screens or with large fonts so neither label ellipsises.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stacked = maxWidth < 320.dp ||
                    LocalDensity.current.fontScale >= 1.3f
                HeroActions(
                    isArabic = isArabic,
                    isBusy = isBusy,
                    stacked = stacked,
                    onImportPdf = onImportPdf,
                    onAddFolder = onAddFolder
                )
            }
        }
    }
}

@Composable
private fun HeroActions(
    isArabic: Boolean,
    isBusy: Boolean,
    stacked: Boolean,
    onImportPdf: () -> Unit,
    onAddFolder: () -> Unit
) {
    val importButton: @Composable (Modifier) -> Unit = { modifier ->
        Button(
            onClick = onImportPdf,
            enabled = !isBusy,
            modifier = modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White,
                contentColor = WathiqNavy,
                disabledContainerColor = Color.White.copy(alpha = 0.55f),
                disabledContentColor = WathiqNavy.copy(alpha = 0.6f)
            )
        ) {
            Icon(
                imageVector = Icons.Default.UploadFile,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (isArabic) "استيراد PDF" else "Import PDF",
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    val addFolderButton: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedButton(
            onClick = onAddFolder,
            enabled = !isBusy,
            modifier = modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = Color.White,
                disabledContentColor = Color.White.copy(alpha = 0.55f)
            ),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.65f))
        ) {
            Icon(
                imageVector = Icons.Default.CreateNewFolder,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (isArabic) "إضافة مجلد" else "Add Folder",
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            importButton(Modifier.fillMaxWidth())
            addFolderButton(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            importButton(Modifier.weight(1f))
            addFolderButton(Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeroStat(value: Int, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: $value"
            }
    ) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.92f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(WathiqTurquoise)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun CompactToolCard(
    tool: HomeToolSpec,
    modifier: Modifier = Modifier
) {
    // Every tool shares one accent (turquoise, theme-adjusted for
    // contrast) and one badge shape/size; navy is reserved for the
    // hero and primary actions. The card is one merged accessibility
    // node ("title, subtitle", button role from the clickable card).
    val accent = turquoiseOnSurface()
    val featured = tool.featuredAi
    OutlinedCard(
        onClick = tool.onClick,
        modifier = modifier
            .semantics(mergeDescendants = true) {
                contentDescription = "${tool.title}، ${tool.subtitle}"
            },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (featured) {
                WathiqPalette.Navy800
            } else {
                MaterialTheme.colorScheme.surface
            },
            contentColor = if (featured) {
                Color.White
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        ),
        border = BorderStroke(
            width = if (featured) 1.5.dp else 1.dp,
            color = if (featured) {
                WathiqPalette.Turquoise500
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(if (featured) 54.dp else 42.dp)
                    .clip(RoundedCornerShape(if (featured) 16.dp else 12.dp))
                    .background(
                        if (featured) {
                            WathiqPalette.Turquoise500
                        } else {
                            accent.copy(alpha = 0.13f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = tool.icon,
                    contentDescription = null,
                    tint = if (featured) WathiqPalette.Navy900 else accent,
                    modifier = Modifier.size(if (featured) 32.dp else 22.dp)
                )
                if (featured) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clip(RoundedCornerShape(7.dp))
                            .background(WathiqPalette.Navy900)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "AI",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                // Reserved line counts keep every title/subtitle pair
                // on the same baseline grid, whether it wraps or not.
                Text(
                    text = tool.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = tool.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (featured) {
                        Color.White.copy(alpha = 0.88f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Compact horizontal strip of the most recently used documents. Tapping a
 * card opens the document through the exact same callback as the list below.
 */
@Composable
internal fun RecentDocumentsSection(
    documents: List<ManagedDocument>,
    isArabic: Boolean,
    onOpen: (ManagedDocument) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(
            title = if (isArabic) "المستندات الأخيرة" else "Recent documents",
            subtitle = if (isArabic) "تابع من حيث توقفت" else "Pick up where you left off"
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(documents, key = { it.uri.value }) { document ->
                OutlinedCard(
                    onClick = { onOpen(document) },
                    modifier = Modifier.width(148.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (document.isAvailable) {
                            MaterialTheme.colorScheme.outlineVariant
                        } else {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            DocumentThumbnail(document = document, width = 38.dp, height = 48.dp)
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = turquoiseOnSurface(),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Text(
                            text = document.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.heightIn(min = 36.dp)
                        )
                        Text(
                            text = if (document.isAvailable) {
                                "${formatFileSize(document.sizeBytes, isArabic)} • ${
                                    formatTimestamp(displayDocumentDateEpoch(document), isArabic)
                                }"
                            } else if (isArabic) {
                                "غير متاح حالياً"
                            } else {
                                "Currently unavailable"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (document.isAvailable) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Stylised page preview used instead of a plain file icon. */
@Composable
private fun DocumentThumbnail(
    document: ManagedDocument,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp
) {
    val pageColor = if (document.isAvailable) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val lineColor = if (document.isAvailable) {
        MaterialTheme.colorScheme.outlineVariant
    } else {
        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.35f)
    }
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 6.dp, bottomStart = 6.dp))
            .background(pageColor)
            .border(
                1.dp,
                if (document.isAvailable) {
                    MaterialTheme.colorScheme.outlineVariant
                } else {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                },
                RoundedCornerShape(6.dp)
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height * 0.3f)
                    .background(
                        if (document.isAvailable) WathiqTurquoiseDark else MaterialTheme.colorScheme.error
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "PDF",
                    color = if (document.isAvailable) {
                        Color.White
                    } else {
                        MaterialTheme.colorScheme.onError
                    },
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            Column(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                repeat(3) { index ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (index == 2) 0.62f else 1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(lineColor)
                    )
                }
            }
        }
        if (!document.isAvailable) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .size(13.dp)
            )
        }
    }
}

@Composable
internal fun HomeSearchBar(
    query: String,
    isArabic: Boolean,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp),
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = turquoiseOnSurface(),
            // outline (not outlineVariant) keeps the field boundary
            // >=3:1 in both themes (was 1.54 light / 1.72 dark).
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedLeadingIconColor = turquoiseOnSurface(),
            unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
        ),
        placeholder = {
            Text(
                text = if (isArabic) "ابحث في مستنداتك بالعربية أو الإنجليزية..." else "Search PDFs by name...",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = if (isArabic) "بحث" else "Search"
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (isArabic) "مسح البحث" else "Clear search"
                    )
                }
            }
        }
    )
}

@Composable
internal fun FilterAndSortBar(
    uiState: HomeUiState,
    isArabic: Boolean,
    onSelectFilter: (HomeFilter) -> Unit,
    onSelectSort: (DocumentSortOption) -> Unit
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            items(HomeFilter.entries) { filter ->
                val count = when (filter) {
                    HomeFilter.ALL -> uiState.allCount
                    HomeFilter.RECENT -> uiState.recentCount
                    HomeFilter.FAVORITES -> uiState.favoriteCount
                    HomeFilter.UNAVAILABLE -> uiState.unavailableCount
                }
                FilterChip(
                    selected = uiState.selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        containerColor = MaterialTheme.colorScheme.surface,
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = uiState.selectedFilter == filter,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        selectedBorderColor = MaterialTheme.colorScheme.primary
                    ),
                    label = {
                        Text(
                            text = "${filter.label(isArabic)} ($count)",
                            maxLines = 1,
                            fontWeight = if (uiState.selectedFilter == filter) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            }
                        )
                    }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isArabic) {
                    "المستندات (${uiState.displayedDocuments.size})"
                } else {
                    "Documents (${uiState.displayedDocuments.size})"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Box {
                Surface(
                    onClick = { sortMenuExpanded = true },
                    shape = RoundedCornerShape(12.dp),
                    color = WathiqTurquoise.copy(alpha = 0.12f),
                    contentColor = turquoiseOnSurface()
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = if (isArabic) "فرز المستندات" else "Sort documents",
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = uiState.selectedSort.label(isArabic),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false }
                ) {
                    DocumentSortOption.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label(isArabic),
                                    fontWeight = if (option == uiState.selectedSort) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                onSelectSort(option)
                                sortMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AuthorizedFoldersSection(
    folders: List<AuthorizedFolder>,
    documentsByFolder: Map<DocumentUri, Int>,
    selectedFolderUri: DocumentUri?,
    isArabic: Boolean,
    onToggleFolderFilter: (DocumentUri) -> Unit,
    onRemoveFolder: (AuthorizedFolder) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(
            title = if (isArabic) {
                "المجلدات المصرح بها (${folders.size})"
            } else {
                "Authorized Folders (${folders.size})"
            },
            subtitle = if (isArabic) {
                "اختر مجلداً لتصفية مستنداته"
            } else {
                "Select a folder to filter its documents"
            },
            trailing = if (selectedFolderUri != null) {
                {
                    TextButton(
                        onClick = { onToggleFolderFilter(selectedFolderUri) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(if (isArabic) "عرض الكل" else "Show all")
                    }
                }
            } else {
                null
            }
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(folders, key = { it.uri.value }) { folder ->
                val isSelected = selectedFolderUri == folder.uri
                val count = documentsByFolder[folder.uri] ?: 0
                Card(
                    onClick = { onToggleFolderFilter(folder.uri) },
                    modifier = Modifier.widthIn(min = 196.dp, max = 240.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) {
                            WathiqTurquoise.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            turquoiseOnSurface()
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isSelected) WathiqTurquoiseDark else navyOnSurface().copy(alpha = 0.12f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = null,
                                tint = if (isSelected) Color.White else navyOnSurface(),
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = folder.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isArabic) {
                                    "$count ملف • ${formatTimestamp(folder.lastSyncedAtEpochMs, true)}"
                                } else {
                                    "$count files • ${formatTimestamp(folder.lastSyncedAtEpochMs, false)}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { onRemoveFolder(folder) }) {
                            Icon(
                                imageVector = Icons.Default.FolderOff,
                                contentDescription = if (isArabic) "إزالة المجلد" else "Remove folder",
                                modifier = Modifier.size(19.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DocumentCard(
    document: ManagedDocument,
    isArabic: Boolean,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onVerifyAvailability: () -> Unit,
    onRemove: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    OutlinedCard(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (document.isAvailable) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 11.dp, top = 10.dp, bottom = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DocumentThumbnail(document = document, width = 42.dp, height = 54.dp)

            Spacer(modifier = Modifier.width(11.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = document.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "${formatFileSize(document.sizeBytes, isArabic)} • ${
                        formatTimestamp(displayDocumentDateEpoch(document), isArabic)
                    }",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadge(
                        text = when (document.sourceType) {
                            DocumentSourceType.SINGLE_FILE -> if (isArabic) "ملف منفرد" else "Single"
                            DocumentSourceType.AUTHORIZED_FOLDER -> if (isArabic) "مجلد مصرح" else "Folder"
                        },
                        containerColor = WathiqTurquoise.copy(alpha = 0.13f),
                        contentColor = turquoiseOnSurface()
                    )
                    if (document.isFavorite) {
                        StatusBadge(
                            text = if (isArabic) "مفضلة" else "Favorite",
                            containerColor = navyOnSurface().copy(alpha = 0.12f),
                            contentColor = navyOnSurface()
                        )
                    }
                    if (!document.isAvailable) {
                        StatusBadge(
                            text = if (isArabic) "غير متاح" else "Unavailable",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (document.isFavorite) {
                        Icons.Default.Favorite
                    } else {
                        Icons.Default.FavoriteBorder
                    },
                    contentDescription = if (document.isFavorite) {
                        if (isArabic) "إزالة من المفضلة" else "Remove from favorites"
                    } else {
                        if (isArabic) "إضافة للمفضلة" else "Add to favorites"
                    },
                    tint = if (document.isFavorite) {
                        turquoiseOnSurface()
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(21.dp)
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = if (isArabic) "خيارات الملف" else "File options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(if (isArabic) "فتح" else "Open") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onOpen()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (document.isFavorite) {
                                    if (isArabic) "إزالة من المفضلة" else "Remove favorite"
                                } else {
                                    if (isArabic) "إضافة للمفضلة" else "Add to favorites"
                                }
                            )
                        },
                        leadingIcon = {
                            Icon(
                                if (document.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleFavorite()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (isArabic) "إعادة التسمية" else "Rename") },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (isArabic) "مشاركة" else "Share") },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        }
                    )
                    if (!document.isAvailable) {
                        DropdownMenuItem(
                            text = { Text(if (isArabic) "إعادة التحقق من التوفر" else "Recheck availability") },
                            leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onVerifyAvailability()
                            }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (isArabic) "إزالة من المكتبة" else "Remove from library",
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRemove()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun ErrorBanner(
    message: String,
    isArabic: Boolean,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 13.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(21.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isArabic) "حدث خطأ" else "Something went wrong",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = if (isArabic) "إغلاق" else "Dismiss",
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@Composable
internal fun HomeLoadingState(isArabic: Boolean) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = if (isArabic) {
                    "جارٍ تحميل مكتبتك"
                } else {
                    "Loading your library"
                }
            },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(color = turquoiseOnSurface())
            Text(
                text = if (isArabic) "جارٍ تحميل مكتبتك..." else "Loading your library...",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(3) { index ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 44.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(if (index == 1) 0.68f else 0.86f)
                                    .height(11.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.45f)
                                    .height(9.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EmptyLibraryState(
    isArabic: Boolean,
    onImportPdf: () -> Unit,
    onAddFolder: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(WathiqTurquoise.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PictureAsPdf,
                    contentDescription = null,
                    tint = turquoiseOnSurface(),
                    modifier = Modifier.size(32.dp)
                )
            }
            Text(
                text = if (isArabic) "مكتبتك فارغة حالياً" else "Your library is empty",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (isArabic) {
                    "ابدأ باستيراد ملف PDF من جهازك أو أضف مجلداً مصرحاً لمزامنة مستنداتك محلياً بخصوصية تامة."
                } else {
                    "Import a PDF from your device or authorize a folder to keep your documents synced offline."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onImportPdf,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isArabic) "استيراد PDF" else "Import PDF")
                }
                OutlinedButton(
                    onClick = onAddFolder,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = turquoiseOnSurface()),
                    border = BorderStroke(1.dp, turquoiseOnSurface())
                ) {
                    Text(if (isArabic) "إضافة مجلد" else "Add Folder")
                }
            }
        }
    }
}

@Composable
internal fun EmptyFilterResultsState(
    isArabic: Boolean,
    hasActiveFilters: Boolean,
    onClearFilters: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 26.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(navyOnSurface().copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.SearchOff,
                    contentDescription = null,
                    tint = navyOnSurface(),
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(
                text = if (isArabic) "لا توجد نتائج مطابقة" else "No matching documents",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (isArabic) {
                    "جرّب تغيير كلمة البحث أو التبديل بين التبويبات."
                } else {
                    "Try changing your search query or switching filter tabs."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (hasActiveFilters) {
                OutlinedButton(
                    onClick = onClearFilters,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = turquoiseOnSurface()),
                    border = BorderStroke(1.dp, turquoiseOnSurface())
                ) {
                    Text(if (isArabic) "مسح عوامل التصفية" else "Clear filters")
                }
            }
        }
    }
}

@Composable
internal fun RenameDocumentDialog(
    document: ManagedDocument,
    error: HomeUiMessage?,
    isArabic: Boolean,
    isBusy: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val initialName = remember(document.id, document.displayName) {
        document.displayName.removeSuffix(".pdf").removeSuffix(".PDF")
    }
    var text by rememberSaveable(document.id) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Icon(
                imageVector = Icons.Default.DriveFileRenameOutline,
                contentDescription = null,
                tint = turquoiseOnSurface()
            )
        },
        title = { Text(if (isArabic) "إعادة تسمية الملف" else "Rename Document") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(if (isArabic) "الاسم الجديد" else "New name") },
                    suffix = { Text(".pdf") },
                    singleLine = true,
                    isError = error != null,
                    shape = RoundedCornerShape(13.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = turquoiseOnSurface(),
                        focusedLabelColor = turquoiseOnSurface()
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        text = formatHomeMessage(error, isArabic),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = !isBusy,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(if (isArabic) "حفظ" else "Save")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(if (isArabic) "إلغاء" else "Cancel")
            }
        }
    )
}

@Composable
internal fun RemoveDocumentDialog(
    document: ManagedDocument,
    isArabic: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text(if (isArabic) "إزالة من المكتبة" else "Remove from library") },
        text = {
            Text(
                if (isArabic) {
                    "هل تريد إزالة \"${document.displayName}\" من قائمة المكتبة؟ لن يتم حذف الملف الأصلي من جهازك."
                } else {
                    "Remove \"${document.displayName}\" from your library list? The original file on your device will not be deleted."
                }
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(if (isArabic) "إزالة" else "Remove")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(if (isArabic) "إلغاء" else "Cancel")
            }
        }
    )
}

@Composable
internal fun RemoveFolderDialog(
    folder: AuthorizedFolder,
    isArabic: Boolean,
    onConfirm: (removeLinkedDocuments: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var removeLinked by rememberSaveable(folder.uri.value) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Icon(
                imageVector = Icons.Default.FolderOff,
                contentDescription = null,
                tint = turquoiseOnSurface()
            )
        },
        title = { Text(if (isArabic) "إزالة المجلد المصرح به" else "Remove authorized folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (isArabic) {
                        "سيتم إيقاف مزامنة المجلد \"${folder.displayName}\". لن يتم حذف أي ملف أصلي من جهازك."
                    } else {
                        "Syncing will stop for \"${folder.displayName}\". No original files on your device will be deleted."
                    }
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = removeLinked,
                            role = Role.Checkbox,
                            onValueChange = { removeLinked = it }
                        )
                ) {
                    Checkbox(
                        checked = removeLinked,
                        onCheckedChange = null
                    )
                    Text(
                        text = if (isArabic) {
                            "إزالة فهارس ملفات هذا المجلد من المكتبة أيضاً"
                        } else {
                            "Also remove this folder's indexed entries from the library"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(removeLinked) },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(if (isArabic) "تأكيد" else "Confirm")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(if (isArabic) "إلغاء" else "Cancel")
            }
        }
    )
}
