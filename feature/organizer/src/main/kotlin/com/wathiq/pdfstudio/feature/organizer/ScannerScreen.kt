package com.wathiq.pdfstudio.feature.organizer

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.pdfium.PdfiumActorException
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumJpegPage
import com.wathiq.pdfstudio.core.pdfium.PdfiumJpegPageSizeMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One scanned page. The images themselves are JPEG files in the app
 * cache ([originalName] is the upright capture/import, [processedName]
 * the cropped/filtered preview); this record only carries the edit
 * state, so a long document never holds a list of bitmaps in memory.
 */
private data class ScanPage(
    val id: Long,
    val originalName: String,
    val processedName: String,
    val corners: ScanCorners,
    val filter: ScanFilter,
    val adjustments: ScanAdjustments,
    val rotationDegrees: Int,
    val width: Int,
    val height: Int,
    val version: Int,
    val fromCamera: Boolean
)

private fun ScanPage.encode(): String = listOf(
    id.toString(), originalName, processedName,
    corners.topLeft.x.toString(), corners.topLeft.y.toString(),
    corners.topRight.x.toString(), corners.topRight.y.toString(),
    corners.bottomRight.x.toString(), corners.bottomRight.y.toString(),
    corners.bottomLeft.x.toString(), corners.bottomLeft.y.toString(),
    filter.name,
    adjustments.brightness.toString(), adjustments.contrast.toString(),
    adjustments.saturation.toString(), adjustments.sharpness.toString(),
    rotationDegrees.toString(), width.toString(), height.toString(),
    version.toString(), fromCamera.toString()
).joinToString("|")

private fun decodeScanPage(encoded: String): ScanPage? {
    val parts = encoded.split("|")
    if (parts.size != 21) return null
    return try {
        ScanPage(
            id = parts[0].toLong(),
            originalName = parts[1],
            processedName = parts[2],
            corners = ScanCorners(
                ScanCornerPoint(parts[3].toFloat(), parts[4].toFloat()),
                ScanCornerPoint(parts[5].toFloat(), parts[6].toFloat()),
                ScanCornerPoint(parts[7].toFloat(), parts[8].toFloat()),
                ScanCornerPoint(parts[9].toFloat(), parts[10].toFloat())
            ),
            filter = ScanFilter.valueOf(parts[11]),
            adjustments = ScanAdjustments(
                parts[12].toFloat(), parts[13].toFloat(),
                parts[14].toFloat(), parts[15].toFloat()
            ),
            rotationDegrees = parts[16].toInt(),
            width = parts[17].toInt(),
            height = parts[18].toInt(),
            version = parts[19].toInt(),
            fromCamera = parts[20].toBoolean()
        )
    } catch (_: Exception) {
        null
    }
}

private enum class ScannerStage { CAMERA, PAGES }

private enum class ScanQuality(
    val jpegQuality: Int,
    val maxDimension: Int,
    val labelAr: String,
    val labelEn: String
) {
    HIGH(92, ScanImageLimits.DEFAULT_MAX_DIMENSION, "عالية", "High"),
    MEDIUM(82, 2480, "متوسطة", "Medium"),
    SMALL(68, 1600, "صغيرة الحجم", "Small file")
}

private const val SCANNER_MAX_PAGES = 100
private const val SCANNER_MAX_TOTAL_JPEG_BYTES = 192L * 1024 * 1024
private const val SCANNER_SESSION_DIR = "wathiq-scanner"

private class ScanBuildCancelled : Exception()

/**
 * Wathiq document scanner: CameraX preview with live document-boundary
 * detection, multi-page capture, gallery import, per-page crop/filter
 * editing, page reordering, and PDF creation through
 * [PdfiumDocumentSession.createPdfFromJpegs] into a new SAF file
 * (never overwriting an existing one; partial output is deleted).
 * The saved PDF can be opened in the reader or shared.
 */
@Composable
fun ScannerScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit,
    onOpenReader: (uri: Uri, displayName: String) -> Unit
) {
    ToolTheme {
        ScannerScreenContent(language, onNavigateBack, onOpenReader)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScannerScreenContent(
    language: AppLanguage,
    onNavigateBack: () -> Unit,
    onOpenReader: (uri: Uri, displayName: String) -> Unit
) {
    val isArabic = language != AppLanguage.ENGLISH
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val sessionDir = remember { File(context.cacheDir, SCANNER_SESSION_DIR) }

    // Page edit state survives rotation/process death; the JPEGs live
    // in the cache session directory named by each record.
    val pages = rememberSaveable(
        saver = listSaver(
            save = { list -> list.map { it.encode() } },
            restore = { saved ->
                mutableStateListOf<ScanPage>().apply {
                    saved.mapNotNull { decodeScanPage(it) }
                        .filter {
                            File(sessionDir, it.originalName).isFile &&
                                File(sessionDir, it.processedName).isFile
                        }
                        .forEach { add(it) }
                }
            }
        )
    ) { mutableStateListOf<ScanPage>() }
    val nextId = remember {
        AtomicLong((pages.maxOfOrNull { it.id } ?: 0L) + 1L)
    }

    var stageName by rememberSaveable { mutableStateOf(ScannerStage.CAMERA.name) }
    val stage = ScannerStage.valueOf(stageName)
    var editingId by rememberSaveable { mutableLongStateOf(-1L) }
    var editingReturnStage by rememberSaveable {
        mutableStateOf(ScannerStage.CAMERA.name)
    }
    var previewId by rememberSaveable { mutableLongStateOf(-1L) }
    var qualityName by rememberSaveable { mutableStateOf(ScanQuality.HIGH.name) }
    val quality = ScanQuality.valueOf(qualityName)
    var pageSizeName by rememberSaveable {
        mutableStateOf(PdfiumJpegPageSizeMode.A4_FIT.name)
    }
    val pageSizeMode = PdfiumJpegPageSizeMode.valueOf(pageSizeName)
    var fileName by rememberSaveable {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        mutableStateOf(
            if (isArabic) "وثيق-ممسوح-$stamp.pdf" else "wathiq-scan-$stamp.pdf"
        )
    }
    var resultUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var resultName by rememberSaveable { mutableStateOf("") }
    var resultSize by rememberSaveable { mutableLongStateOf(0L) }

    var capturing by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var building by remember { mutableStateOf(false) }
    var buildCancelRequested by remember { mutableStateOf(false) }
    var buildDone by remember { mutableIntStateOf(0) }
    var buildTotal by remember { mutableIntStateOf(0) }
    var buildJob by remember { mutableStateOf<Job?>(null) }
    var pendingBuild by remember { mutableStateOf(false) }
    var regeneratingId by remember { mutableLongStateOf(-1L) }

    val hasCameraHardware = remember {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            scope.launch {
                snackbar.showSnackbar(
                    t(
                        "بدون إذن الكاميرا يمكنك الاستيراد من المعرض",
                        "Without camera permission you can import from the gallery"
                    )
                )
            }
        }
    }
    // Re-check after returning from system settings.
    val activity = context as? Activity
    DisposableEffect(activity) {
        val lifecycle = (activity as? androidx.activity.ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun pageFile(name: String) = File(sessionDir, name)

    /** Rebuilds the processed preview JPEG for [page] from its original. */
    suspend fun regenerateProcessed(page: ScanPage) {
        regeneratingId = page.id
        try {
            val source = ScanImageProcessor.decodeSampledFile(
                pageFile(page.originalName),
                maxDimension = 2048,
                maxPixels = 2048 * 2048
            )
            try {
                val processed = ScanImageProcessor.process(
                    source,
                    ScanProcessOptions(
                        filter = page.filter,
                        adjustments = page.adjustments,
                        rotationDegrees = page.rotationDegrees,
                        corners = page.corners,
                        maxDimension = 2048,
                        maxPixels = 2048 * 2048
                    )
                )
                try {
                    ScanImageProcessor.saveJpeg(
                        processed,
                        pageFile(page.processedName),
                        ScanSaveOptions(
                            jpegQuality = 88,
                            maxDimension = 2048,
                            maxPixels = 2048 * 2048
                        )
                    )
                    val index = pages.indexOfFirst { it.id == page.id }
                    if (index >= 0) {
                        pages[index] = pages[index].copy(
                            width = processed.width,
                            height = processed.height,
                            version = pages[index].version + 1
                        )
                    }
                } finally {
                    processed.recycle()
                }
            } finally {
                source.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            showMessage(
                t(
                    "تعذّر تحديث معاينة الصفحة",
                    "Could not update the page preview"
                )
            )
        } finally {
            if (regeneratingId == page.id) regeneratingId = -1L
        }
    }

    /**
     * Stores [upright] as a new page (original JPEG in cache) and
     * builds its processed preview. The caller keeps ownership of
     * [upright] and recycles it. Returns the new page, or null.
     */
    suspend fun addPage(
        upright: Bitmap,
        corners: ScanCorners,
        fromCamera: Boolean
    ): ScanPage? {
        if (pages.size >= SCANNER_MAX_PAGES) {
            showMessage(
                t(
                    "الحد الأقصى $SCANNER_MAX_PAGES صفحة في المستند الواحد",
                    "Maximum $SCANNER_MAX_PAGES pages per document"
                )
            )
            return null
        }
        val id = nextId.getAndIncrement()
        val page = ScanPage(
            id = id,
            originalName = "page_${id}_original.jpg",
            processedName = "page_${id}_processed.jpg",
            corners = if (corners.isValid()) corners else ScanCorners.inset(),
            filter = ScanFilter.AUTO,
            adjustments = ScanAdjustments.DEFAULT,
            rotationDegrees = 0,
            width = upright.width,
            height = upright.height,
            version = 0,
            fromCamera = fromCamera
        )
        return try {
            withContext(Dispatchers.IO) { sessionDir.mkdirs() }
            ScanImageProcessor.saveJpeg(
                upright,
                pageFile(page.originalName),
                ScanSaveOptions(
                    jpegQuality = 95,
                    maxDimension = ScanImageLimits.DEFAULT_MAX_DIMENSION,
                    maxPixels = ScanImageLimits.DEFAULT_MAX_PIXELS
                )
            )
            pages.add(page)
            regenerateProcessed(page)
            pages.firstOrNull { it.id == id } ?: page
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            withContext(NonCancellable + Dispatchers.IO) {
                pageFile(page.originalName).delete()
                pageFile(page.processedName).delete()
            }
            showMessage(
                t("تعذّرت إضافة الصفحة", "Could not add the page")
            )
            null
        }
    }

    fun deletePage(page: ScanPage) {
        pages.removeAll { it.id == page.id }
        if (previewId == page.id) previewId = -1L
        scope.launch(Dispatchers.IO) {
            pageFile(page.originalName).delete()
            pageFile(page.processedName).delete()
        }
    }

    fun clearAllPages() {
        val removed = pages.toList()
        pages.clear()
        previewId = -1L
        editingId = -1L
        scope.launch(Dispatchers.IO) {
            removed.forEach {
                pageFile(it.originalName).delete()
                pageFile(it.processedName).delete()
            }
        }
    }

    // Fresh entry with no restored pages: drop stale cache from an
    // abandoned session. Restored pages keep their files.
    LaunchedEffect(Unit) {
        if (pages.isEmpty()) {
            withContext(Dispatchers.IO) {
                sessionDir.listFiles()?.forEach { it.delete() }
            }
        }
        if (hasCameraHardware && !hasCameraPermission && !permissionRequested) {
            permissionRequested = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(
            maxItems = 20
        )
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            importing = true
            var added = 0
            var failed = 0
            try {
                for (uri in uris) {
                    if (pages.size >= SCANNER_MAX_PAGES) {
                        showMessage(
                            t(
                                "الحد الأقصى $SCANNER_MAX_PAGES صفحة في المستند الواحد",
                                "Maximum $SCANNER_MAX_PAGES pages per document"
                            )
                        )
                        break
                    }
                    val bitmap = try {
                        decodeGalleryImage(context, uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (bitmap == null) {
                        failed++
                        continue
                    }
                    try {
                        val corners = try {
                            ScanImageProcessor.detectCorners(bitmap)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        } ?: ScanCorners.inset()
                        if (addPage(bitmap, corners, fromCamera = false) != null) {
                            added++
                        } else {
                            failed++
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            } finally {
                importing = false
            }
            if (added > 0) {
                stageName = ScannerStage.PAGES.name
                showMessage(
                    t(
                        "أُضيفت $added صفحة من المعرض",
                        "Added $added page(s) from the gallery"
                    )
                )
            }
            if (failed > 0) {
                showMessage(
                    t(
                        "تعذّر استيراد $failed صورة",
                        "Could not import $failed image(s)"
                    )
                )
            }
        }
    }

    fun launchGallery() {
        galleryLauncher.launch(
            PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageOnly
            )
        )
    }

    fun displayName(uri: Uri): String? {
        var name: String? = null
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx)
                }
            }
        }
        return name?.takeIf { it.isNotBlank() }
    }

    fun startBuild(outputUri: Uri) {
        if (pages.isEmpty() || building) return
        val snapshot = pages.toList()
        val selectedQuality = quality
        val selectedMode = pageSizeMode
        building = true
        buildCancelRequested = false
        buildDone = 0
        buildTotal = snapshot.size
        buildJob = scope.launch {
            var handedOff = false
            var descriptor: android.os.ParcelFileDescriptor? = null
            var mayDeletePartial = true
            try {
                // Never overwrite an existing file: refuse instead,
                // and never delete a file that was already there.
                val existingSize = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.query(
                            outputUri,
                            arrayOf(OpenableColumns.SIZE), null, null, null
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val idx = cursor.getColumnIndex(
                                    OpenableColumns.SIZE
                                )
                                if (idx >= 0 && !cursor.isNull(idx)) {
                                    cursor.getLong(idx)
                                } else {
                                    null
                                }
                            } else {
                                null
                            }
                        }
                    }.getOrNull()
                }
                if (existingSize != null && existingSize > 0L) {
                    mayDeletePartial = false
                    showMessage(
                        t(
                            "الملف المختار موجود مسبقاً؛ اختر اسماً جديداً حتى لا يُستبدل أي ملف",
                            "Chosen file already exists; pick a new name so nothing is replaced"
                        )
                    )
                    return@launch
                }

                // Encode every page first (one bitmap at a time), so
                // a failure never leaves a half-written PDF behind.
                val jpegPages = ArrayList<PdfiumJpegPage>(snapshot.size)
                var totalBytes = 0L
                for ((index, page) in snapshot.withIndex()) {
                    if (buildCancelRequested) throw ScanBuildCancelled()
                    val source = ScanImageProcessor.decodeSampledFile(
                        pageFile(page.originalName),
                        maxDimension = selectedQuality.maxDimension,
                        maxPixels = ScanImageLimits.DEFAULT_MAX_PIXELS
                    )
                    try {
                        val processed = ScanImageProcessor.process(
                            source,
                            ScanProcessOptions(
                                filter = page.filter,
                                adjustments = page.adjustments,
                                rotationDegrees = page.rotationDegrees,
                                corners = page.corners,
                                maxDimension = selectedQuality.maxDimension,
                                maxPixels = ScanImageLimits.DEFAULT_MAX_PIXELS
                            )
                        )
                        try {
                            val encoded = ScanImageProcessor.encodeJpeg(
                                processed,
                                ScanSaveOptions(
                                    jpegQuality = selectedQuality.jpegQuality,
                                    maxDimension = selectedQuality.maxDimension,
                                    maxPixels = ScanImageLimits.DEFAULT_MAX_PIXELS
                                )
                            )
                            totalBytes += encoded.bytes.size
                            if (totalBytes > SCANNER_MAX_TOTAL_JPEG_BYTES) {
                                throw IllegalStateException("too-large")
                            }
                            jpegPages.add(
                                PdfiumJpegPage(
                                    encoded.bytes, encoded.width, encoded.height
                                )
                            )
                        } finally {
                            processed.recycle()
                        }
                    } finally {
                        source.recycle()
                    }
                    buildDone = index + 1
                }
                if (buildCancelRequested) throw ScanBuildCancelled()

                descriptor = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openFileDescriptor(outputUri, "rw")
                    }.getOrNull()
                        ?: context.contentResolver.openFileDescriptor(outputUri, "wt")
                } ?: throw IllegalStateException("no-descriptor")
                handedOff = true
                val result = PdfiumDocumentSession.createPdfFromJpegs(
                    jpegPages,
                    descriptor,
                    selectedMode
                ) { done, total ->
                    buildDone = done
                    buildTotal = total
                    !buildCancelRequested
                }
                if (buildCancelRequested) throw ScanBuildCancelled()
                // Keep access for the reader/share after process death.
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        outputUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                resultUriString = outputUri.toString()
                resultName = withContext(Dispatchers.IO) {
                    displayName(outputUri)
                } ?: fileName
                resultSize = result.bytesWritten
                showMessage(
                    t(
                        "تم إنشاء PDF: ${result.pageCount} صفحة",
                        "PDF created: ${result.pageCount} page(s)"
                    )
                )
            } catch (e: ScanBuildCancelled) {
                showMessage(t("أُلغي إنشاء PDF", "PDF creation cancelled"))
                if (mayDeletePartial) {
                    runCatching {
                        withContext(NonCancellable + Dispatchers.IO) {
                            DocumentsContract.deleteDocument(
                                context.contentResolver, outputUri
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                if (mayDeletePartial) {
                    runCatching {
                        withContext(NonCancellable + Dispatchers.IO) {
                            DocumentsContract.deleteDocument(
                                context.contentResolver, outputUri
                            )
                        }
                    }
                }
                throw e
            } catch (e: Exception) {
                if (buildCancelRequested) {
                    showMessage(
                        t("أُلغي إنشاء PDF", "PDF creation cancelled")
                    )
                    if (mayDeletePartial) {
                        runCatching {
                            withContext(NonCancellable + Dispatchers.IO) {
                                DocumentsContract.deleteDocument(
                                    context.contentResolver, outputUri
                                )
                            }
                        }
                    }
                    return@launch
                }
                val detail = when {
                    e is PdfiumActorException ->
                        organizerPdfErrorMessage(e.error, isArabic)
                    e.message == "too-large" -> t(
                        "المستند كبير جداً؛ جرّب جودة أصغر أو صفحات أقل",
                        "Document is too large; try a smaller quality or fewer pages"
                    )
                    else -> t(
                        "تحقق من مساحة التخزين وإذن الكتابة ثم حاول مجدداً",
                        "check storage space and write permission, then retry"
                    )
                }
                showMessage(
                    t(
                        "فشل إنشاء PDF: $detail",
                        "PDF creation failed: $detail"
                    )
                )
                if (mayDeletePartial) {
                    runCatching {
                        withContext(NonCancellable + Dispatchers.IO) {
                            DocumentsContract.deleteDocument(
                                context.contentResolver, outputUri
                            )
                        }
                    }
                }
            } finally {
                if (!handedOff) runCatching { descriptor?.close() }
                building = false
                buildJob = null
            }
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val wasPending = pendingBuild
        pendingBuild = false
        if (uri != null && wasPending) {
            startBuild(uri)
        } else if (uri != null) {
            // Build state was lost (e.g. rotation during the picker):
            // remove the empty file the picker just created.
            scope.launch {
                runCatching {
                    withContext(NonCancellable + Dispatchers.IO) {
                        DocumentsContract.deleteDocument(
                            context.contentResolver, uri
                        )
                    }
                }
            }
        }
    }

    fun requestBuild() {
        if (pages.isEmpty()) {
            showMessage(t("لا توجد صفحات بعد", "No pages yet"))
            return
        }
        val cleanName = fileName.trim()
            .replace('/', '-').replace('\\', '-')
            .ifBlank { t("وثيق-ممسوح", "wathiq-scan") }
        val finalName = if (cleanName.endsWith(".pdf", ignoreCase = true)) {
            cleanName
        } else {
            "$cleanName.pdf"
        }
        fileName = finalName
        pendingBuild = true
        createDocumentLauncher.launch(finalName)
    }

    fun shareResult() {
        val uri = resultUriString?.let { Uri.parse(it) } ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, resultName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(
                Intent.createChooser(
                    intent,
                    t("مشاركة $resultName", "Share $resultName")
                )
            )
        } catch (_: ActivityNotFoundException) {
            showMessage(
                t("لا يوجد تطبيق للمشاركة", "No app available to share with")
            )
        } catch (_: SecurityException) {
            showMessage(
                t("تعذّرت المشاركة", "Sharing failed")
            )
        }
    }

    val editingPage = pages.firstOrNull { it.id == editingId }
    BackHandler(enabled = editingPage != null) {
        editingId = -1L
        stageName = editingReturnStage
    }
    BackHandler(
        enabled = editingPage == null && !building &&
            stage == ScannerStage.PAGES
    ) {
        stageName = ScannerStage.CAMERA.name
    }
    BackHandler(enabled = building) {
        // Building owns the destination file; cancel explicitly instead.
        showMessage(
            t(
                "جارٍ إنشاء PDF؛ يمكنك إلغاؤه من الزر أدناه",
                "Creating the PDF; you can cancel it below"
            )
        )
    }

    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        if (editingPage != null) {
            key(editingPage.id) {
                CropEditor(
                    originalFile = pageFile(editingPage.originalName),
                    pageKey = editingPage.id,
                    initialCorners = editingPage.corners,
                    initialFilter = editingPage.filter,
                    initialAdjustments = editingPage.adjustments,
                    initialRotationDegrees = editingPage.rotationDegrees,
                    isArabic = isArabic,
                    canRetake = editingPage.fromCamera && hasCameraHardware &&
                        hasCameraPermission,
                    onApply = { corners, filter, adjustments, rotation ->
                        val index = pages.indexOfFirst { it.id == editingPage.id }
                        if (index >= 0) {
                            val updated = pages[index].copy(
                                corners = corners,
                                filter = filter,
                                adjustments = adjustments,
                                rotationDegrees = rotation
                            )
                            pages[index] = updated
                            scope.launch { regenerateProcessed(updated) }
                        }
                        editingId = -1L
                        stageName = editingReturnStage
                    },
                    onCancel = {
                        editingId = -1L
                        stageName = editingReturnStage
                        if (editingReturnStage == ScannerStage.CAMERA.name) {
                            showMessage(
                                t(
                                    "حُفظت الصفحة كما هي؛ يمكنك حذفها من قائمة الصفحات",
                                    "Page kept as-is; you can delete it from the pages list"
                                )
                            )
                        }
                    },
                    onDelete = {
                        deletePage(editingPage)
                        editingId = -1L
                        stageName = editingReturnStage
                    },
                    onRetake = {
                        deletePage(editingPage)
                        editingId = -1L
                        stageName = ScannerStage.CAMERA.name
                    }
                )
            }
            return@CompositionLocalProvider
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                ToolTopBar(
                    title = t("ماسح مستندات", "Document Scanner"),
                    icon = Icons.Default.DocumentScanner,
                    onNavigateBack = onNavigateBack,
                    backContentDescription = t("رجوع", "Back"),
                    backEnabled = !building
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (stage) {
                    ScannerStage.CAMERA -> {
                        when {
                            !hasCameraHardware -> ScannerMessageState(
                                isArabic = isArabic,
                                title = t(
                                    "لا توجد كاميرا في هذا الجهاز",
                                    "This device has no camera"
                                ),
                                body = t(
                                    "يمكنك استيراد صور المستند من المعرض وتحويلها إلى PDF",
                                    "You can import document images from the gallery and turn them into a PDF"
                                ),
                                primaryLabel = t(
                                    "استيراد من المعرض",
                                    "Import from gallery"
                                ),
                                onPrimary = ::launchGallery,
                                secondaryLabel = if (pages.isNotEmpty()) {
                                    t(
                                        "الصفحات (${pages.size})",
                                        "Pages (${pages.size})"
                                    )
                                } else {
                                    null
                                },
                                onSecondary = {
                                    stageName = ScannerStage.PAGES.name
                                }
                            )
                            !hasCameraPermission -> ScannerMessageState(
                                isArabic = isArabic,
                                title = t(
                                    "يلزم إذن الكاميرا للمسح",
                                    "Camera permission is needed to scan"
                                ),
                                body = t(
                                    "يستخدم وَثيق الكاميرا لالتقاط صفحات المستند واكتشاف حدودها على الجهاز فقط. بدون الإذن يمكنك الاستيراد من المعرض.",
                                    "Wathiq uses the camera only to capture document pages and detect their edges on-device. Without permission you can import from the gallery."
                                ),
                                primaryLabel = t(
                                    "منح إذن الكاميرا",
                                    "Grant camera permission"
                                ),
                                onPrimary = {
                                    permissionRequested = true
                                    permissionLauncher.launch(
                                        Manifest.permission.CAMERA
                                    )
                                },
                                secondaryLabel = t(
                                    "استيراد من المعرض",
                                    "Import from gallery"
                                ),
                                onSecondary = ::launchGallery,
                                tertiaryLabel = t(
                                    "فتح إعدادات التطبيق",
                                    "Open app settings"
                                ),
                                onTertiary = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings
                                                    .ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts(
                                                    "package",
                                                    context.packageName,
                                                    null
                                                )
                                            )
                                        )
                                    }
                                }
                            )
                            else -> CameraStage(
                                isArabic = isArabic,
                                pageCount = pages.size,
                                capturing = capturing || importing,
                                onCaptured = { jpegBytes, rotationDegrees, corners ->
                                    scope.launch {
                                        capturing = true
                                        try {
                                            val decoded =
                                                ScanImageProcessor.decodeSampled(
                                                    jpegBytes
                                                )
                                            val upright = rotateBitmap(
                                                decoded, rotationDegrees
                                            )
                                            try {
                                                val page = addPage(
                                                    upright,
                                                    corners
                                                        ?: ScanCorners.inset(),
                                                    fromCamera = true
                                                )
                                                if (page != null) {
                                                    editingReturnStage =
                                                        ScannerStage.CAMERA.name
                                                    editingId = page.id
                                                }
                                            } finally {
                                                upright.recycle()
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            showMessage(
                                                t(
                                                    "تعذّر حفظ الصفحة الملتقطة",
                                                    "Could not save the captured page"
                                                )
                                            )
                                        } finally {
                                            capturing = false
                                        }
                                    }
                                },
                                onCaptureError = {
                                    showMessage(
                                        t(
                                            "تعذّر الالتقاط؛ حاول مجدداً",
                                            "Capture failed; try again"
                                        )
                                    )
                                },
                                onImport = ::launchGallery,
                                onShowPages = {
                                    stageName = ScannerStage.PAGES.name
                                }
                            )
                        }
                    }
                    ScannerStage.PAGES -> {
                        PagesStage(
                            isArabic = isArabic,
                            pages = pages,
                            sessionDir = sessionDir,
                            quality = quality,
                            onQualityChange = { qualityName = it.name },
                            pageSizeMode = pageSizeMode,
                            onPageSizeModeChange = { pageSizeName = it.name },
                            fileName = fileName,
                            onFileNameChange = { fileName = it },
                            building = building,
                            buildDone = buildDone,
                            buildTotal = buildTotal,
                            importing = importing,
                            regeneratingId = regeneratingId,
                            resultName = resultName.takeIf {
                                resultUriString != null
                            },
                            resultSize = resultSize,
                            onAddPage = {
                                stageName = ScannerStage.CAMERA.name
                            },
                            onImport = ::launchGallery,
                            onPreview = { previewId = it.id },
                            onEdit = { page ->
                                editingReturnStage = ScannerStage.PAGES.name
                                editingId = page.id
                            },
                            onRotate = { page ->
                                val index = pages.indexOfFirst {
                                    it.id == page.id
                                }
                                if (index >= 0) {
                                    val updated = pages[index].copy(
                                        rotationDegrees =
                                            ScanImageMath.nextRotationDegrees(
                                                pages[index].rotationDegrees
                                            )
                                    )
                                    pages[index] = updated
                                    scope.launch {
                                        regenerateProcessed(updated)
                                    }
                                }
                            },
                            onDelete = { deletePage(it) },
                            onMove = { from, to ->
                                if (from in pages.indices &&
                                    to in pages.indices && from != to
                                ) {
                                    val moved = pages.removeAt(from)
                                    pages.add(to, moved)
                                }
                            },
                            onCreatePdf = ::requestBuild,
                            onCancelBuild = { buildCancelRequested = true },
                            onOpenResult = {
                                val uri = resultUriString?.let {
                                    Uri.parse(it)
                                }
                                if (uri != null) onOpenReader(uri, resultName)
                            },
                            onShareResult = ::shareResult,
                            onNewScan = {
                                clearAllPages()
                                resultUriString = null
                                resultName = ""
                                resultSize = 0L
                                stageName = ScannerStage.CAMERA.name
                            }
                        )
                    }
                }

                if (importing) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(16.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = 16.dp, vertical = 10.dp
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                t(
                                    "جارٍ استيراد الصور…",
                                    "Importing images…"
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }

        val previewPage = pages.firstOrNull { it.id == previewId }
        if (previewPage != null) {
            PagePreviewDialog(
                page = previewPage,
                processedFile = pageFile(previewPage.processedName),
                isArabic = isArabic,
                onDismiss = { previewId = -1L },
                onEdit = {
                    previewId = -1L
                    editingReturnStage = ScannerStage.PAGES.name
                    editingId = previewPage.id
                }
            )
        }
    }
}

// ---------------------------------------------------------------------
// Camera stage
// ---------------------------------------------------------------------

/**
 * CameraX preview with live document-boundary overlay. Analysis runs
 * on the Y plane only, throttled, on a single background thread; the
 * detector sees the upright frame so overlay and capture corners
 * share normalized coordinates. Preview/analysis/capture all target
 * 4:3 so their fields of view line up as closely as the device allows.
 */
@Composable
private fun CameraStage(
    isArabic: Boolean,
    pageCount: Int,
    capturing: Boolean,
    onCaptured: (
        jpegBytes: ByteArray,
        rotationDegrees: Int,
        corners: ScanCorners?
    ) -> Unit,
    onCaptureError: () -> Unit,
    onImport: () -> Unit,
    onShowPages: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val context = LocalContext.current
    val activity = context as? androidx.activity.ComponentActivity
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var flashAvailable by remember { mutableStateOf(false) }
    var flashOn by remember { mutableStateOf(false) }
    var bindError by remember { mutableStateOf(false) }
    var detection by remember { mutableStateOf<DetectionResult?>(null) }
    var detectionAtMs by remember { mutableLongStateOf(0L) }
    var analysisWidth by remember { mutableIntStateOf(0) }
    var analysisHeight by remember { mutableIntStateOf(0) }

    val currentOnCaptured by rememberUpdatedState(onCaptured)
    val currentOnCaptureError by rememberUpdatedState(onCaptureError)
    val currentDetection by rememberUpdatedState(detection)
    val currentDetectionAt by rememberUpdatedState(detectionAtMs)
    val currentAnalysisWidth by rememberUpdatedState(analysisWidth)
    val currentAnalysisHeight by rememberUpdatedState(analysisHeight)

    LaunchedEffect(camera, flashOn) {
        val cam = camera ?: return@LaunchedEffect
        if (flashAvailable) {
            runCatching { cam.cameraControl.enableTorch(flashOn) }
        }
    }

    DisposableEffect(activity) {
        val owner = activity
        if (owner == null) {
            bindError = true
            return@DisposableEffect onDispose { }
        }
        val detector = DocumentDetector()
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val captureExecutor = Executors.newSingleThreadExecutor()
        var lastAnalysisMs = 0L
        var disposed = false
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            if (disposed) return@addListener
            try {
                val provider = providerFuture.get()
                val view = previewView ?: return@addListener
                val resolutionSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(
                        AspectRatioStrategy(
                            AspectRatio.RATIO_4_3,
                            AspectRatioStrategy.FALLBACK_RULE_AUTO
                        )
                    )
                    .build()
                val preview = Preview.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .build()
                    .also { it.surfaceProvider = view.surfaceProvider }
                val capture = ImageCapture.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setJpegQuality(95)
                    .build()
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(
                        ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                    )
                    .setOutputImageFormat(
                        ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888
                    )
                    .build()
                analysis.setAnalyzer(analysisExecutor) { proxy ->
                    try {
                        val now = System.currentTimeMillis()
                        if (now - lastAnalysisMs < 160L) return@setAnalyzer
                        lastAnalysisMs = now
                        val plane = proxy.planes.firstOrNull()
                            ?: return@setAnalyzer
                        val luma = extractLuma(
                            plane.buffer,
                            proxy.width,
                            proxy.height,
                            plane.rowStride,
                            plane.pixelStride
                        ) ?: return@setAnalyzer
                        val rotation = proxy.imageInfo.rotationDegrees
                        val (upright, uprightWidth, uprightHeight) =
                            rotateLuma(luma, proxy.width, proxy.height, rotation)
                        val result = detector.detectSmoothed(
                            upright, uprightWidth, uprightHeight
                        )
                        mainHandler.post {
                            if (!disposed) {
                                detection = result
                                detectionAtMs = System.currentTimeMillis()
                                analysisWidth = uprightWidth
                                analysisHeight = uprightHeight
                            }
                        }
                    } catch (_: Exception) {
                        // A malformed frame must never crash the scanner.
                    } finally {
                        proxy.close()
                    }
                }
                provider.unbindAll()
                val bound = try {
                    provider.bindToLifecycle(
                        owner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview, capture, analysis
                    )
                } catch (_: Exception) {
                    provider.bindToLifecycle(
                        owner,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        preview, capture, analysis
                    )
                }
                camera = bound
                imageCapture = capture
                flashAvailable = bound.cameraInfo.hasFlashUnit()
                bindError = false
            } catch (_: Exception) {
                if (!disposed) bindError = true
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            disposed = true
            runCatching { camera?.cameraControl?.enableTorch(false) }
            runCatching {
                if (providerFuture.isDone) providerFuture.get().unbindAll()
            }
            detector.reset()
            analysisExecutor.shutdown()
            captureExecutor.shutdown()
            camera = null
            imageCapture = null
        }
    }

    fun capture() {
        val capture = imageCapture ?: return
        if (capturing) return
        val executor = Executors.newSingleThreadExecutor()
        capture.takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val plane = image.planes.firstOrNull()
                            ?: throw IllegalStateException("no plane")
                        val buffer = plane.buffer.duplicate()
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val rotation = image.imageInfo.rotationDegrees
                        val fresh = System.currentTimeMillis() -
                            currentDetectionAt < 2000L
                        val detected = currentDetection
                        val corners = if (
                            fresh && detected != null && detected.found &&
                            currentAnalysisWidth > 1 && currentAnalysisHeight > 1
                        ) {
                            ScanCorners.fromPixelCorners(
                                detected.quad.corners.map { it.x to it.y },
                                currentAnalysisWidth,
                                currentAnalysisHeight
                            )
                        } else {
                            null
                        }
                        mainHandler.post {
                            currentOnCaptured(bytes, rotation, corners)
                        }
                    } catch (_: Exception) {
                        mainHandler.post { currentOnCaptureError() }
                    } finally {
                        image.close()
                        executor.shutdown()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    executor.shutdown()
                    mainHandler.post { currentOnCaptureError() }
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode =
                        PreviewView.ImplementationMode.COMPATIBLE
                    previewView = this
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(camera) {
                    detectTapGestures { offset ->
                        val view = previewView ?: return@detectTapGestures
                        val cam = camera ?: return@detectTapGestures
                        runCatching {
                            val point = view.meteringPointFactory
                                .createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(
                                point,
                                FocusMeteringAction.FLAG_AF or
                                    FocusMeteringAction.FLAG_AE
                            )
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    }
                }
        )

        // Live boundary overlay. The preview fills the box and crops
        // the overflow (FILL_CENTER), so map normalized analysis
        // coordinates through the same scale/offset.
        val result = detection
        if (result != null && analysisWidth > 0 && analysisHeight > 0) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val scale = max(
                    size.width / analysisWidth,
                    size.height / analysisHeight
                )
                val drawnWidth = analysisWidth * scale
                val drawnHeight = analysisHeight * scale
                val offsetX = (size.width - drawnWidth) / 2f
                val offsetY = (size.height - drawnHeight) / 2f
                val pts = result.quad.corners.map { point ->
                    Offset(
                        offsetX + (point.x / analysisWidth).toFloat() * drawnWidth,
                        offsetY + (point.y / analysisHeight).toFloat() * drawnHeight
                    )
                }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                    close()
                }
                if (result.found) {
                    drawPath(
                        path,
                        color = Color(0xFF14B8A6).copy(alpha = 0.16f)
                    )
                    drawPath(
                        path,
                        color = Color(0xFF2DD4BF),
                        style = Stroke(width = 3.dp.toPx())
                    )
                    pts.forEach { point ->
                        drawCircle(Color.White, radius = 7.dp.toPx(), center = point)
                        drawCircle(
                            Color(0xFF14B8A6),
                            radius = 7.dp.toPx(),
                            center = point,
                            style = Stroke(width = 3.dp.toPx())
                        )
                    }
                } else {
                    drawPath(
                        path,
                        color = Color.White.copy(alpha = 0.55f),
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(14f, 10f)
                            )
                        )
                    )
                }
            }
        }

        // Status hint.
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 14.dp, start = 64.dp, end = 64.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                },
            shape = RoundedCornerShape(24.dp),
            color = Color(0xCC06182C)
        ) {
            Text(
                text = when {
                    bindError -> t(
                        "تعذّر تشغيل الكاميرا؛ جرّب الاستيراد من المعرض",
                        "Could not start the camera; try importing from the gallery"
                    )
                    detection?.found == true -> t(
                        "تم اكتشاف حدود المستند",
                        "Document edges detected"
                    )
                    else -> t(
                        "وجّه الكاميرا نحو المستند",
                        "Point the camera at the document"
                    )
                },
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
            )
        }

        // Flash toggle.
        IconButton(
            onClick = { flashOn = !flashOn },
            enabled = flashAvailable,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0xCC06182C))
                .semantics {
                    contentDescription = if (flashOn) {
                        t("إيقاف الفلاش", "Turn flash off")
                    } else {
                        t("تشغيل الفلاش", "Turn flash on")
                    }
                }
        ) {
            Icon(
                if (flashOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                contentDescription = null,
                tint = if (flashAvailable) {
                    Color(0xFF5EEAD4)
                } else {
                    Color.White.copy(alpha = 0.35f)
                }
            )
        }

        // Bottom controls.
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter),
            color = Color(0xE606182C)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = onImport,
                        enabled = !capturing,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .semantics {
                                contentDescription =
                                    t("استيراد من المعرض", "Import from gallery")
                            }
                    ) {
                        Icon(
                            Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = Color.White
                        )
                    }
                    Text(
                        t("المعرض", "Gallery"),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .clip(CircleShape)
                        .background(
                            if (capturing) {
                                Color.White.copy(alpha = 0.5f)
                            } else {
                                Color.White
                            }
                        )
                        .border(4.dp, Color(0xFF14B8A6), CircleShape)
                        .clickable(enabled = !capturing && !bindError) {
                            capture()
                        }
                        .semantics {
                            contentDescription =
                                t("التقاط صفحة", "Capture page")
                            role = Role.Button
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (capturing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(30.dp),
                            color = Color(0xFF0A2540)
                        )
                    } else {
                        Icon(
                            Icons.Default.DocumentScanner,
                            contentDescription = null,
                            tint = Color(0xFF0A2540),
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box {
                        IconButton(
                            onClick = onShowPages,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .semantics {
                                    contentDescription = t(
                                        "عرض الصفحات ($pageCount)",
                                        "Show pages ($pageCount)"
                                    )
                                }
                        ) {
                            Icon(
                                Icons.Default.PictureAsPdf,
                                contentDescription = null,
                                tint = Color.White
                            )
                        }
                        if (pageCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF14B8A6)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    pageCount.toString(),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Text(
                        t("الصفحات", "Pages"),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Pages stage
// ---------------------------------------------------------------------

@Composable
private fun PagesStage(
    isArabic: Boolean,
    pages: List<ScanPage>,
    sessionDir: File,
    quality: ScanQuality,
    onQualityChange: (ScanQuality) -> Unit,
    pageSizeMode: PdfiumJpegPageSizeMode,
    onPageSizeModeChange: (PdfiumJpegPageSizeMode) -> Unit,
    fileName: String,
    onFileNameChange: (String) -> Unit,
    building: Boolean,
    buildDone: Int,
    buildTotal: Int,
    importing: Boolean,
    regeneratingId: Long,
    resultName: String?,
    resultSize: Long,
    onAddPage: () -> Unit,
    onImport: () -> Unit,
    onPreview: (ScanPage) -> Unit,
    onEdit: (ScanPage) -> Unit,
    onRotate: (ScanPage) -> Unit,
    onDelete: (ScanPage) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onCreatePdf: () -> Unit,
    onCancelBuild: () -> Unit,
    onOpenResult: () -> Unit,
    onShareResult: () -> Unit,
    onNewScan: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    var draggingId by remember { mutableLongStateOf(-1L) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { 120.dp.toPx() }
    val currentPages by rememberUpdatedState(pages)
    val currentOnMove by rememberUpdatedState(onMove)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 820.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (resultName != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    t("تم إنشاء PDF", "PDF created"),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "$resultName • ${formatScanBytes(resultSize)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = onOpenResult,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.MenuBook,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    t("فتح في القارئ", "Open in reader"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = onShareResult,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(t("مشاركة", "Share"))
                            }
                            OutlinedButton(
                                onClick = onNewScan,
                                enabled = !building,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    t("مسح جديد", "New scan"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        t("صفحات المستند", "Document pages"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        t(
                            "${pages.size} صفحة • اسحب من المقبض أو استخدم الأسهم للترتيب",
                            "${pages.size} page(s) • drag the handle or use arrows to reorder"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onImport,
                    enabled = !building && !importing
                ) {
                    Icon(
                        Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(t("المعرض", "Gallery"))
                }
                Button(
                    onClick = onAddPage,
                    enabled = !building && !importing
                ) {
                    Icon(
                        Icons.Default.AddAPhoto,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(t("إضافة صفحة", "Add page"))
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (pages.isEmpty()) {
            Box(
                modifier = Modifier
                    .widthIn(max = 820.dp)
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        Icons.Default.DocumentScanner,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(56.dp)
                    )
                    Text(
                        t("لا توجد صفحات بعد", "No pages yet"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        t(
                            "التقط صفحة بالكاميرا أو استورد صورة من المعرض",
                            "Capture a page with the camera or import an image from the gallery"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 820.dp)
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 4.dp)
            ) {
                itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
                    val dragging = draggingId == page.id
                    ScanPageRow(
                        page = page,
                        index = index,
                        pageCount = pages.size,
                        processedFile = File(sessionDir, page.processedName),
                        isArabic = isArabic,
                        busy = regeneratingId == page.id,
                        enabled = !building,
                        modifier = Modifier
                            .zIndex(if (dragging) 1f else 0f)
                            .offset {
                                IntOffset(
                                    0,
                                    if (dragging) dragOffsetY.roundToInt() else 0
                                )
                            },
                        dragHandleModifier = Modifier.pointerInput(page.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggingId = page.id
                                    dragOffsetY = 0f
                                },
                                onDragEnd = {
                                    draggingId = -1L
                                    dragOffsetY = 0f
                                },
                                onDragCancel = {
                                    draggingId = -1L
                                    dragOffsetY = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragOffsetY += dragAmount.y
                                    var current = currentPages
                                        .indexOfFirst { it.id == page.id }
                                    while (dragOffsetY > rowHeightPx &&
                                        current >= 0 &&
                                        current < currentPages.lastIndex
                                    ) {
                                        currentOnMove(current, current + 1)
                                        dragOffsetY -= rowHeightPx
                                        current++
                                    }
                                    while (dragOffsetY < -rowHeightPx &&
                                        current > 0
                                    ) {
                                        currentOnMove(current, current - 1)
                                        dragOffsetY += rowHeightPx
                                        current--
                                    }
                                }
                            )
                        },
                        onPreview = { onPreview(page) },
                        onEdit = { onEdit(page) },
                        onRotate = { onRotate(page) },
                        onDelete = { onDelete(page) },
                        onMoveUp = { onMove(index, index - 1) },
                        onMoveDown = { onMove(index, index + 1) }
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier.widthIn(max = 820.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    t("الجودة", "Quality"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(64.dp)
                )
                ScanQuality.entries.forEach { entry ->
                    FilterChip(
                        selected = quality == entry,
                        onClick = { onQualityChange(entry) },
                        enabled = !building,
                        label = {
                            Text(
                                if (isArabic) entry.labelAr else entry.labelEn,
                                maxLines = 1
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    t("حجم الصفحة", "Page size"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(64.dp)
                )
                FilterChip(
                    selected = pageSizeMode == PdfiumJpegPageSizeMode.A4_FIT,
                    onClick = {
                        onPageSizeModeChange(PdfiumJpegPageSizeMode.A4_FIT)
                    },
                    enabled = !building,
                    label = { Text(t("A4", "A4")) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = pageSizeMode ==
                        PdfiumJpegPageSizeMode.ORIGINAL_POINTS,
                    onClick = {
                        onPageSizeModeChange(
                            PdfiumJpegPageSizeMode.ORIGINAL_POINTS
                        )
                    },
                    enabled = !building,
                    label = {
                        Text(
                            t("الحجم الأصلي", "Original size"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = fileName,
                onValueChange = onFileNameChange,
                enabled = !building,
                singleLine = true,
                label = { Text(t("اسم ملف PDF", "PDF file name")) },
                modifier = Modifier.fillMaxWidth()
            )
            if (building) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToolProgressBar(
                        modifier = Modifier.fillMaxWidth(),
                        progress = {
                            if (buildTotal > 0) {
                                buildDone.toFloat() / buildTotal
                            } else {
                                0f
                            }
                        }
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            t(
                                "جارٍ إنشاء PDF… $buildDone من $buildTotal",
                                "Creating PDF… $buildDone of $buildTotal"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                }
                        )
                        TextButton(onClick = onCancelBuild) {
                            Text(t("إلغاء", "Cancel"))
                        }
                    }
                }
            }
            Button(
                onClick = onCreatePdf,
                enabled = pages.isNotEmpty() && !building && !importing,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Icon(
                    Icons.Default.PictureAsPdf,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    t("إنشاء PDF وحفظه", "Create & save PDF"),
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun ScanPageRow(
    page: ScanPage,
    index: Int,
    pageCount: Int,
    processedFile: File,
    isArabic: Boolean,
    busy: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    dragHandleModifier: Modifier = Modifier,
    onPreview: () -> Unit,
    onEdit: () -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val thumbState = rememberFileBitmap(
        processedFile,
        key = "${page.id}-${page.version}",
        maxDimension = 256
    )
    Card(
        onClick = onPreview,
        enabled = enabled,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(112.dp)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(16.dp)
            )
            .semantics {
                contentDescription = t(
                    "صفحة ${index + 1} من $pageCount؛ اضغط للمعاينة",
                    "Page ${index + 1} of $pageCount; tap to preview"
                )
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 62.dp, height = 88.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val thumb = thumbState.bitmap
                if (thumb != null && !thumb.isRecycled) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                }
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    t("صفحة ${index + 1}", "Page ${index + 1}"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    text = buildString {
                        append(
                            if (isArabic) page.filter.labelAr
                            else page.filter.labelEn
                        )
                        if (page.width > 0 && page.height > 0) {
                            append(" • ${page.width}×${page.height}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    IconButton(
                        onClick = onMoveUp,
                        enabled = enabled && index > 0,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowUp,
                            contentDescription = t(
                                "نقل الصفحة لأعلى",
                                "Move page up"
                            ),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onMoveDown,
                        enabled = enabled && index < pageCount - 1,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = t(
                                "نقل الصفحة لأسفل",
                                "Move page down"
                            ),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onRotate,
                        enabled = enabled && !busy,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.RotateRight,
                            contentDescription = t(
                                "تدوير الصفحة",
                                "Rotate page"
                            ),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onEdit,
                        enabled = enabled,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.Crop,
                            contentDescription = t(
                                "قصّ وتحسين الصفحة",
                                "Crop & enhance page"
                            ),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        enabled = enabled,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = t(
                                "حذف الصفحة",
                                "Delete page"
                            ),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Box(
                modifier = dragHandleModifier
                    .size(44.dp)
                    .semantics {
                        contentDescription = t(
                            "مقبض سحب لترتيب الصفحة؛ اضغط مطولاً واسحب",
                            "Drag handle to reorder page; long-press and drag"
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.DragHandle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PagePreviewDialog(
    page: ScanPage,
    processedFile: File,
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val imageState = rememberFileBitmap(
        processedFile,
        key = "preview-${page.id}-${page.version}",
        maxDimension = 1600
    )
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        t("معاينة الصفحة", "Page preview"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = t("إغلاق", "Close")
                        )
                    }
                }
                val bitmap = imageState.bitmap
                if (bitmap != null && !bitmap.isRecycled) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = t(
                            "صورة الصفحة الممسوحة",
                            "Scanned page image"
                        ),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 520.dp)
                            .aspectRatio(
                                bitmap.width.toFloat() / bitmap.height.toFloat()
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
                            .height(280.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (imageState.failed) {
                            Text(
                                t(
                                    "تعذّر فتح المعاينة",
                                    "Could not open the preview"
                                ),
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(t("إغلاق", "Close"))
                    }
                    Button(onClick = onEdit, modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.Default.Crop,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(t("قصّ وتحسين", "Crop & enhance"))
                    }
                }
            }
        }
    }
}

@Composable
private fun ScannerMessageState(
    isArabic: Boolean,
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: () -> Unit = {},
    tertiaryLabel: String? = null,
    onTertiary: () -> Unit = {}
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.DocumentScanner,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(38.dp)
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Text(primaryLabel, fontWeight = FontWeight.Bold)
            }
            if (secondaryLabel != null) {
                OutlinedButton(
                    onClick = onSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Text(secondaryLabel)
                }
            }
            if (tertiaryLabel != null) {
                TextButton(onClick = onTertiary) {
                    Text(tertiaryLabel)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Image helpers (bounded memory, upright orientation)
// ---------------------------------------------------------------------

/** Rotates [source] clockwise; recycles it when a new bitmap is made. */
private fun rotateBitmap(source: Bitmap, rotationDegrees: Int): Bitmap {
    val normalized = ScanImageMath.normalizeRotationDegrees(rotationDegrees)
    if (normalized == 0) return source
    val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
    val rotated = Bitmap.createBitmap(
        source, 0, 0, source.width, source.height, matrix, true
    )
    if (rotated !== source) source.recycle()
    return rotated
}

private fun transformBitmap(
    source: Bitmap,
    rotationDegrees: Int,
    flipHorizontal: Boolean,
    flipVertical: Boolean
): Bitmap {
    if (rotationDegrees == 0 && !flipHorizontal && !flipVertical) return source
    val matrix = Matrix().apply {
        if (flipHorizontal) postScale(-1f, 1f)
        if (flipVertical) postScale(1f, -1f)
        if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
    }
    val transformed = Bitmap.createBitmap(
        source, 0, 0, source.width, source.height, matrix, true
    )
    if (transformed !== source) source.recycle()
    return transformed
}

/**
 * Decodes a gallery image sampled to the scanner caps and applies its
 * EXIF orientation, so stored pages are always upright. The full-size
 * image is never materialised. Null when undecodable.
 */
private suspend fun decodeGalleryImage(
    context: android.content.Context,
    uri: Uri
): Bitmap? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
    val options = BitmapFactory.Options().apply {
        inSampleSize = ScanImageMath.calculateInSampleSize(
            bounds.outWidth,
            bounds.outHeight,
            ScanImageLimits.DEFAULT_MAX_DIMENSION,
            ScanImageLimits.DEFAULT_MAX_PIXELS
        )
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, options)
    } ?: return@withContext null

    var rotation = 0
    var flipHorizontal = false
    var flipVertical = false
    runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            when (
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            ) {
                ExifInterface.ORIENTATION_ROTATE_90 -> rotation = 90
                ExifInterface.ORIENTATION_ROTATE_180 -> rotation = 180
                ExifInterface.ORIENTATION_ROTATE_270 -> rotation = 270
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                    flipHorizontal = true
                ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                    flipVertical = true
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    rotation = 90
                    flipHorizontal = true
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    rotation = 270
                    flipHorizontal = true
                }
            }
        }
    }
    val upright = transformBitmap(decoded, rotation, flipHorizontal, flipVertical)
    val capped = ScanImageProcessor.ensureWithinLimits(upright)
    if (capped !== upright) upright.recycle()
    capped
}

/** Copies the Y plane into a compact array, honouring strides. */
private fun extractLuma(
    buffer: java.nio.ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int
): ByteArray? {
    if (width <= 0 || height <= 0 || rowStride < width || pixelStride < 1) {
        return null
    }
    val needed = rowStride * (height - 1) + (width - 1) * pixelStride + 1
    val source = buffer.duplicate()
    if (source.remaining() < needed) return null
    val out = ByteArray(width * height)
    if (pixelStride == 1 && rowStride == width) {
        source.get(out)
        return out
    }
    val row = ByteArray(rowStride)
    for (y in 0 until height) {
        source.position(y * rowStride)
        val rowBytes = minOf(rowStride, source.remaining())
        source.get(row, 0, rowBytes)
        if (pixelStride == 1) {
            System.arraycopy(row, 0, out, y * width, width)
        } else {
            for (x in 0 until width) {
                out[y * width + x] = row[x * pixelStride]
            }
        }
    }
    return out
}

/** Rotates a luma plane clockwise; returns (bytes, width, height). */
private fun rotateLuma(
    luma: ByteArray,
    width: Int,
    height: Int,
    rotationDegrees: Int
): Triple<ByteArray, Int, Int> {
    return when (ScanImageMath.normalizeRotationDegrees(rotationDegrees)) {
        0 -> Triple(luma, width, height)
        90 -> {
            val out = ByteArray(luma.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[x * height + (height - 1 - y)] = luma[y * width + x]
                }
            }
            Triple(out, height, width)
        }
        180 -> {
            val out = ByteArray(luma.size)
            for (i in luma.indices) out[luma.size - 1 - i] = luma[i]
            Triple(out, width, height)
        }
        else -> {
            val out = ByteArray(luma.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[(width - 1 - x) * height + y] = luma[y * width + x]
                }
            }
            Triple(out, height, width)
        }
    }
}

private fun formatScanBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 ->
        String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 ->
        String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
