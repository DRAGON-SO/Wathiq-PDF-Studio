package com.wathiq.pdfstudio.feature.organizer

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Result of loading one sampled bitmap from a cache file. The bitmap
 * is owned by [rememberFileBitmap] and recycled when the key changes
 * or the composable leaves; callers must not keep or recycle it.
 */
internal class FileBitmapState(
    val bitmap: Bitmap?,
    val loading: Boolean,
    val failed: Boolean
)

/**
 * Loads [file] sampled to [maxDimension] (never the full-size image),
 * keyed by [key] so a regenerated page file reloads. Exactly one
 * bitmap is held at a time; the previous one is recycled on replace.
 */
@Composable
internal fun rememberFileBitmap(
    file: File,
    key: Any,
    maxDimension: Int
): FileBitmapState {
    var state by remember(key) {
        mutableStateOf(FileBitmapState(null, loading = true, failed = false))
    }
    val holder = remember { arrayOfNulls<Bitmap>(1) }
    var disposed by remember { mutableStateOf(false) }
    LaunchedEffect(key) {
        state = FileBitmapState(null, loading = true, failed = false)
        val loaded = try {
            ScanImageProcessor.decodeSampledFile(
                file,
                maxDimension = maxDimension,
                maxPixels = maxDimension * maxDimension
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (disposed) {
            loaded?.recycle()
            return@LaunchedEffect
        }
        holder[0]?.let { if (it !== loaded) it.recycle() }
        holder[0] = loaded
        state = FileBitmapState(loaded, loading = false, failed = loaded == null)
    }
    DisposableEffect(Unit) {
        onDispose {
            disposed = true
            holder[0]?.recycle()
            holder[0] = null
        }
    }
    return state
}

private enum class CropEditorTab { CROP, FILTER, ADJUST }

/**
 * Full-screen page editor: manual perspective corners (drag, or
 * select-and-nudge for accessibility), 90-degree rotation, the eight
 * scan filters with live thumbnails and preview, and manual
 * brightness/contrast/saturation/sharpness adjustments with reset.
 *
 * Corners are edited in the rotated view the user sees and converted
 * back to original-image coordinates for [onApply], matching the
 * [ScanImageProcessor] pipeline contract (warp in original
 * coordinates, then rotate). Only sampled bitmaps are held (source,
 * one preview, small filter thumbnails); the page itself stays a
 * JPEG file in cache.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CropEditor(
    originalFile: File,
    pageKey: Any,
    initialCorners: ScanCorners,
    initialFilter: ScanFilter,
    initialAdjustments: ScanAdjustments,
    initialRotationDegrees: Int,
    isArabic: Boolean,
    canRetake: Boolean,
    onApply: (
        corners: ScanCorners,
        filter: ScanFilter,
        adjustments: ScanAdjustments,
        rotationDegrees: Int
    ) -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onRetake: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val scope = rememberCoroutineScope()

    var tab by remember(pageKey) { mutableStateOf(CropEditorTab.CROP) }
    var rotation by remember(pageKey) {
        mutableIntStateOf(ScanImageMath.normalizeRotationDegrees(initialRotationDegrees))
    }
    // Corners as seen in the rotated crop view.
    var corners by remember(pageKey) {
        mutableStateOf(
            initialCorners.rotatedClockwise(
                ScanImageMath.normalizeRotationDegrees(initialRotationDegrees) / 90
            )
        )
    }
    var filter by remember(pageKey) { mutableStateOf(initialFilter) }
    var adjustments by remember(pageKey) { mutableStateOf(initialAdjustments) }
    var selectedCorner by remember(pageKey) { mutableIntStateOf(0) }
    var detecting by remember(pageKey) { mutableStateOf(false) }

    val sourceState = rememberFileBitmap(originalFile, pageKey, maxDimension = 1600)
    val source = sourceState.bitmap

    // Rotated source for the crop view (the source itself at 0 degrees).
    var rotatedSource by remember(pageKey) { mutableStateOf<Bitmap?>(null) }
    val rotatedHolder = remember { arrayOfNulls<Bitmap>(1) }
    LaunchedEffect(source, rotation) {
        val src = source
        if (src == null) {
            rotatedSource = null
            return@LaunchedEffect
        }
        val rotated = if (rotation == 0) {
            src
        } else {
            try {
                ScanImageProcessor.rotate(src, rotation)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                src
            }
        }
        rotatedHolder[0]?.let { if (it !== rotated && it !== src) it.recycle() }
        rotatedHolder[0] = if (rotated === src) null else rotated
        rotatedSource = rotated
    }
    DisposableEffect(Unit) {
        onDispose {
            rotatedHolder[0]?.recycle()
            rotatedHolder[0] = null
        }
    }

    val cornersOriginal = corners.rotatedClockwise(-(rotation / 90))

    // Processed preview for the filter/adjust tabs, debounced so
    // slider drags do not queue stale work.
    var preview by remember(pageKey) { mutableStateOf<Bitmap?>(null) }
    var previewBusy by remember(pageKey) { mutableStateOf(false) }
    val previewHolder = remember { arrayOfNulls<Bitmap>(1) }
    LaunchedEffect(source, tab, cornersOriginal, filter, adjustments, rotation) {
        val src = source ?: return@LaunchedEffect
        if (tab == CropEditorTab.CROP) return@LaunchedEffect
        if (!cornersOriginal.isValid()) return@LaunchedEffect
        previewBusy = true
        try {
            delay(220)
            val result = ScanImageProcessor.preview(
                src,
                ScanProcessOptions(
                    filter = filter,
                    adjustments = adjustments,
                    rotationDegrees = rotation,
                    corners = cornersOriginal
                ),
                previewMaxDimension = 1280
            )
            previewHolder[0]?.let { if (it !== result) it.recycle() }
            previewHolder[0] = result
            preview = result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the previous preview; apply will surface real errors.
        } finally {
            previewBusy = false
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            previewHolder[0]?.recycle()
            previewHolder[0] = null
        }
    }

    // One thumbnail per filter for the filter strip.
    var filterThumbs by remember(pageKey) {
        mutableStateOf<Map<ScanFilter, Bitmap>>(emptyMap())
    }
    val thumbsHolder = remember { arrayOfNulls<Map<ScanFilter, Bitmap>>(1) }
    LaunchedEffect(source, tab, cornersOriginal, adjustments, rotation) {
        val src = source ?: return@LaunchedEffect
        if (tab != CropEditorTab.FILTER) return@LaunchedEffect
        if (!cornersOriginal.isValid()) return@LaunchedEffect
        try {
            delay(300)
            val result = ScanImageProcessor.filterPreviews(
                src,
                adjustments = adjustments,
                rotationDegrees = rotation,
                corners = cornersOriginal,
                thumbnailMaxDimension = 192
            )
            thumbsHolder[0]?.values?.forEach { it.recycle() }
            thumbsHolder[0] = result
            filterThumbs = result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Thumbnails are decorative; the main preview still works.
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            thumbsHolder[0]?.values?.forEach { it.recycle() }
            thumbsHolder[0] = null
        }
    }

    fun setCorner(index: Int, point: ScanCornerPoint) {
        val pts = corners.points.toMutableList()
        pts[index] = ScanCornerPoint(
            point.x.coerceIn(0f, 1f),
            point.y.coerceIn(0f, 1f)
        )
        corners = ScanCorners(pts[0], pts[1], pts[2], pts[3])
    }

    fun nudge(dx: Float, dy: Float) {
        val p = corners.points[selectedCorner]
        setCorner(selectedCorner, ScanCornerPoint(p.x + dx, p.y + dy))
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ToolTopBar(
                title = t("قصّ وتحسين الصفحة", "Crop & Enhance Page"),
                icon = Icons.Default.Crop,
                onNavigateBack = onCancel,
                backContentDescription = t("إلغاء التحرير", "Cancel editing")
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.semantics {
                            contentDescription =
                                t("حذف هذه الصفحة", "Delete this page")
                        }
                    ) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                    if (canRetake) {
                        IconButton(
                            onClick = onRetake,
                            modifier = Modifier.semantics {
                                contentDescription =
                                    t("إعادة التقاط الصفحة", "Retake this page")
                            }
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = onCancel) {
                        Text(t("إلغاء", "Cancel"))
                    }
                    Button(
                        onClick = {
                            onApply(cornersOriginal, filter, adjustments, rotation)
                        },
                        enabled = corners.isValid() && source != null
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(t("تطبيق", "Apply"))
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = tab == CropEditorTab.CROP,
                    onClick = { tab = CropEditorTab.CROP },
                    label = { Text(t("القصّ", "Crop")) },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Crop,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = tab == CropEditorTab.FILTER,
                    onClick = { tab = CropEditorTab.FILTER },
                    label = { Text(t("الفلاتر", "Filters")) },
                    leadingIcon = {
                        Icon(
                            Icons.Default.AutoFixHigh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = tab == CropEditorTab.ADJUST,
                    onClick = { tab = CropEditorTab.ADJUST },
                    label = { Text(t("التعديلات", "Adjust")) },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            when {
                sourceState.loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
                source == null -> {
                    Text(
                        text = t(
                            "تعذّر فتح صورة الصفحة؛ احذفها والتقطها مجدداً",
                            "Could not open the page image; delete it and capture again"
                        ),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 32.dp)
                    )
                }
                tab == CropEditorTab.CROP -> {
                    val display = rotatedSource ?: source
                    CropCanvas(
                        bitmap = display,
                        corners = corners,
                        selectedCorner = selectedCorner,
                        isArabic = isArabic,
                        onCornerSelected = { selectedCorner = it },
                        onCornerMoved = { index, point -> setCorner(index, point) }
                    )
                    if (!corners.isValid()) {
                        Text(
                            text = t(
                                "الزوايا غير صالحة؛ حرّكها بحيث تحيط بالمستند دون تقاطع",
                                "Corners are invalid; move them so they surround the document without crossing"
                            ),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Text(
                            text = t(
                                "اسحب الزوايا لتحديد حدود المستند",
                                "Drag the corners to mark the document edges"
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                    }
                    // Accessible corner placement: select a corner,
                    // then nudge it with buttons (no drag needed).
                    val cornerNames = listOf(
                        t("أعلى يسار", "Top-left"),
                        t("أعلى يمين", "Top-right"),
                        t("أسفل يمين", "Bottom-right"),
                        t("أسفل يسار", "Bottom-left")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                    ) {
                        cornerNames.forEachIndexed { index, name ->
                            FilterChip(
                                selected = selectedCorner == index,
                                onClick = { selectedCorner = index },
                                label = {
                                    Text(
                                        name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(onClick = { nudge(-0.01f, 0f) }) {
                            Icon(
                                Icons.Default.ChevronLeft,
                                contentDescription = t(
                                    "تحريك الزاوية لليسار",
                                    "Move corner left"
                                )
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = { nudge(0f, -0.01f) }) {
                                Icon(
                                    Icons.Default.KeyboardArrowUp,
                                    contentDescription = t(
                                        "تحريك الزاوية لأعلى",
                                        "Move corner up"
                                    )
                                )
                            }
                            IconButton(onClick = { nudge(0f, 0.01f) }) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = t(
                                        "تحريك الزاوية لأسفل",
                                        "Move corner down"
                                    )
                                )
                            }
                        }
                        IconButton(onClick = { nudge(0.01f, 0f) }) {
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = t(
                                    "تحريك الزاوية لليمين",
                                    "Move corner right"
                                )
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                rotation = ScanImageMath.nextRotationDegrees(rotation)
                                corners = corners.rotatedClockwise(1)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.RotateRight,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(t("تدوير", "Rotate"))
                        }
                        OutlinedButton(
                            onClick = {
                                val src = source
                                if (!detecting) {
                                    detecting = true
                                    scope.launch {
                                        try {
                                            val detected =
                                                ScanImageProcessor.detectCorners(src)
                                            if (detected != null) {
                                                corners = detected.rotatedClockwise(
                                                    rotation / 90
                                                )
                                            } else {
                                                corners = ScanCorners.inset()
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            corners = ScanCorners.inset()
                                        } finally {
                                            detecting = false
                                        }
                                    }
                                }
                            },
                            enabled = !detecting,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (detecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    Icons.Default.AutoFixHigh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(t("اكتشاف تلقائي", "Auto-detect"))
                        }
                        OutlinedButton(
                            onClick = { corners = ScanCorners.inset() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Default.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(t("إعادة الزوايا", "Reset corners"))
                        }
                    }
                }
                else -> {
                    // Filter / adjust preview.
                    Box(
                        modifier = Modifier
                            .widthIn(max = 720.dp)
                            .fillMaxWidth()
                            .heightIn(max = 460.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val shown = preview
                        if (shown != null && !shown.isRecycled) {
                            Image(
                                bitmap = shown.asImageBitmap(),
                                contentDescription = t(
                                    "معاينة الصفحة بعد التحسين",
                                    "Enhanced page preview"
                                ),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 460.dp)
                                    .aspectRatio(
                                        shown.width.toFloat() /
                                            shown.height.toFloat()
                                    )
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(12.dp)
                                    )
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(320.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                        if (previewBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                                    .size(22.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }

                    if (tab == CropEditorTab.FILTER) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                        ) {
                            items(ScanFilter.entries, key = { it.name }) { entry ->
                                val thumb = filterThumbs[entry]
                                val label = if (isArabic) entry.labelAr else entry.labelEn
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(76.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (filter == entry) {
                                                MaterialTheme.colorScheme
                                                    .secondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            }
                                        )
                                        .border(
                                            width = if (filter == entry) 2.dp else 1.dp,
                                            color = if (filter == entry) {
                                                MaterialTheme.colorScheme.secondary
                                            } else {
                                                MaterialTheme.colorScheme.outlineVariant
                                            },
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        .selectable(
                                            selected = filter == entry,
                                            role = Role.RadioButton
                                        ) { filter = entry }
                                        .padding(6.dp)
                                        .semantics {
                                            contentDescription = label
                                            selected = filter == entry
                                        }
                                ) {
                                    if (thumb != null && !thumb.isRecycled) {
                                        Image(
                                            bitmap = thumb.asImageBitmap(),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(width = 64.dp, height = 80.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 64.dp, height = 80.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(
                                                    MaterialTheme.colorScheme
                                                        .surfaceVariant
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (filter == entry) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AdjustmentSlider(
                                label = t("السطوع", "Brightness"),
                                value = adjustments.brightness,
                                valueRange = -1f..1f,
                                onValueChange = {
                                    adjustments = adjustments.copy(brightness = it)
                                }
                            )
                            AdjustmentSlider(
                                label = t("التباين", "Contrast"),
                                value = adjustments.contrast,
                                valueRange = -1f..1f,
                                onValueChange = {
                                    adjustments = adjustments.copy(contrast = it)
                                }
                            )
                            AdjustmentSlider(
                                label = t("التشبع", "Saturation"),
                                value = adjustments.saturation,
                                valueRange = -1f..1f,
                                onValueChange = {
                                    adjustments = adjustments.copy(saturation = it)
                                }
                            )
                            AdjustmentSlider(
                                label = t("الحدة", "Sharpness"),
                                value = adjustments.sharpness,
                                valueRange = 0f..1f,
                                onValueChange = {
                                    adjustments = adjustments.copy(sharpness = it)
                                }
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        adjustments = adjustments.reset()
                                    },
                                    enabled = !adjustments.isNeutral,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Default.RestartAlt,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(t("إعادة التعديلات", "Reset adjustments"))
                                }
                                OutlinedButton(
                                    onClick = {
                                        filter = ScanFilter.ORIGINAL
                                        adjustments = ScanAdjustments.DEFAULT
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(t("إعادة الكل", "Reset all"))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AdjustmentSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(84.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = label }
        )
        Text(
            text = "${(value * 100).toInt()}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(40.dp),
            textAlign = TextAlign.End
        )
    }
}

/**
 * The page image with the draggable perspective quad over it. The box
 * keeps the image aspect ratio, so normalized corner coordinates map
 * linearly to pixels in both directions (RTL does not mirror image
 * coordinates: x always grows to the physical right).
 */
@Composable
private fun CropCanvas(
    bitmap: Bitmap,
    corners: ScanCorners,
    selectedCorner: Int,
    isArabic: Boolean,
    onCornerSelected: (Int) -> Unit,
    onCornerMoved: (Int, ScanCornerPoint) -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    // The gesture detector must not restart when a corner moves
    // mid-drag, so it reads the latest values through updated state
    // instead of pointerInput keys.
    val currentCorners by rememberUpdatedState(corners)
    val currentBoxSize by rememberUpdatedState(boxSize)
    val currentOnSelected by rememberUpdatedState(onCornerSelected)
    val currentOnMoved by rememberUpdatedState(onCornerMoved)
    val turquoise = MaterialTheme.colorScheme.secondary
    val navy = MaterialTheme.colorScheme.primary

    BoxWithConstraints(
        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
        val maxHeight = 460.dp
        val width = minOf(maxWidth, maxHeight * aspect)
        Box(
            modifier = Modifier
                .width(width)
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black)
                .onSizeChanged { boxSize = it }
                .semantics {
                    contentDescription = if (isArabic) {
                        "صورة الصفحة مع زوايا القصّ؛ اسحب الزوايا أو استخدم أزرار التحريك"
                    } else {
                        "Page image with crop corners; drag the corners or use the nudge buttons"
                    }
                }
                .pointerInput(Unit) {
                    if (currentBoxSize.width <= 0 || currentBoxSize.height <= 0) {
                        return@pointerInput
                    }
                    detectDragGestures(
                        onDragStart = { offset ->
                            val pts = currentCorners.points
                            var best = -1
                            var bestDistance = Float.MAX_VALUE
                            pts.forEachIndexed { index, point ->
                                val dx = point.x * currentBoxSize.width - offset.x
                                val dy = point.y * currentBoxSize.height - offset.y
                                val distance = hypot(dx, dy)
                                if (distance < bestDistance) {
                                    bestDistance = distance
                                    best = index
                                }
                            }
                            // Only grab a corner the finger is near.
                            dragIndex = if (bestDistance <= 72.dp.toPx()) best else -1
                            if (dragIndex >= 0) currentOnSelected(dragIndex)
                        },
                        onDragEnd = { dragIndex = -1 },
                        onDragCancel = { dragIndex = -1 },
                        onDrag = { change, dragAmount ->
                            val index = dragIndex
                            if (index >= 0) {
                                change.consume()
                                val current = currentCorners.points[index]
                                currentOnMoved(
                                    index,
                                    ScanCornerPoint(
                                        current.x + dragAmount.x / currentBoxSize.width,
                                        current.y + dragAmount.y / currentBoxSize.height
                                    )
                                )
                            }
                        }
                    )
                }
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val pts = currentCorners.points.map {
                    Offset(it.x * size.width, it.y * size.height)
                }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                    close()
                }
                drawPath(path, color = turquoise.copy(alpha = 0.18f))
                drawPath(path, color = turquoise, style = Stroke(width = 3.dp.toPx()))
                pts.forEachIndexed { index, point ->
                    val selected = index == selectedCorner
                    drawCircle(
                        color = if (selected) navy else Color.White,
                        radius = (if (selected) 13.dp else 11.dp).toPx(),
                        center = point
                    )
                    drawCircle(
                        color = turquoise,
                        radius = (if (selected) 13.dp else 11.dp).toPx(),
                        center = point,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawCircle(
                        color = if (selected) Color.White else turquoise,
                        radius = 3.5.dp.toPx(),
                        center = point
                    )
                }
            }
        }
    }
}
