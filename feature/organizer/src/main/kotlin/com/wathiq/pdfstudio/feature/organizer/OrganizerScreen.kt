package com.wathiq.pdfstudio.feature.organizer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.pdfium.PdfiumActorException
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import com.wathiq.pdfstudio.core.pdfium.PdfiumOpenResult
import com.wathiq.pdfstudio.core.pdfium.PdfiumPageOperations
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class OrganizerSource(
    val id: Long,
    val uri: Uri,
    val name: String,
    val session: PdfiumDocumentSession
) {
    val pageCount: Int get() = session.pageCount
}

/**
 * Page management: merge / split by range / extract / reorder by
 * drag-and-drop / delete from output / rotate, with thumbnails.
 * The plan list is exactly the output document; building imports the
 * planned pages with PDFium (no re-rendering) into a new SAF file.
 * Sources are opened read-only and never modified.
 */
@Composable
fun OrganizerScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    ToolTheme {
        OrganizerScreenContent(language, onNavigateBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrganizerScreenContent(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    val isArabic = language != AppLanguage.ENGLISH
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val nextId = remember { AtomicLong(1) }

    val sources = remember { mutableStateListOf<OrganizerSource>() }
    val plan = remember { mutableStateListOf<OrganizerPage>() }
    val thumbnails = remember { mutableStateMapOf<Long, Bitmap>() }
    var openingCount by remember { mutableStateOf(0) }
    val opening = openingCount > 0
    var building by remember { mutableStateOf(false) }
    var buildDone by remember { mutableStateOf(0) }
    var buildTotal by remember { mutableStateOf(0) }
    var buildJob by remember { mutableStateOf<Job?>(null) }
    var pendingPlan by remember { mutableStateOf<List<OrganizerPage>?>(null) }
    var pendingName by remember { mutableStateOf("وثيق-جديد.pdf") }
    var showSplit by remember { mutableStateOf(false) }
    var previewKey by remember { mutableStateOf<Long?>(null) }
    var gridFullscreen by remember { mutableStateOf(false) }
    val passwordQueue = remember { mutableStateListOf<Uri>() }
    var passwordWrong by remember { mutableStateOf(false) }
    // True while a picked batch is paused on a password prompt, so
    // later files keep their picked order behind the protected one.
    var awaitingPassword by remember { mutableStateOf(false) }

    fun t(ar: String, en: String) = if (isArabic) ar else en

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun displayName(uri: Uri): String {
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
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: t("مستند.pdf", "document.pdf")
    }

    /**
     * Opens one source and appends all its pages to the plan.
     * Returns true when a password prompt was queued for [uri], so a
     * picked batch can wait for it and keep the picked file order.
     */
    suspend fun openSource(uri: Uri, password: String?): Boolean {
        if (building) return false
        openingCount++
        try {
            val name = withContext(Dispatchers.IO) { displayName(uri) }
            val descriptor = withContext(NonCancellable + Dispatchers.IO) {
                context.contentResolver.openFileDescriptor(uri, "r")
            } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
            when (val result = PdfiumDocumentSession.openAsync(
                descriptor, password?.toByteArray(Charsets.UTF_8)
            )) {
                is PdfiumOpenResult.Success -> {
                    if (result.session.pageCount <= 0) {
                        // A page-less document can never contribute to
                        // a merge; reject it instead of adding a dead
                        // source chip.
                        Thread {
                            runCatching { result.session.close() }
                        }.start()
                        passwordQueue.remove(uri)
                        passwordWrong = false
                        showMessage(
                            t(
                                "تعذر إضافة «$name»: " +
                                    organizerPdfErrorMessage(
                                        PdfiumError.EMPTY_FILE, isArabic
                                    ),
                                "Could not add \"$name\": " +
                                    organizerPdfErrorMessage(
                                        PdfiumError.EMPTY_FILE, isArabic
                                    )
                            )
                        )
                        return false
                    }
                    val source = OrganizerSource(
                        id = nextId.getAndIncrement(),
                        uri = uri,
                        name = name,
                        session = result.session
                    )
                    sources.add(source)
                    for (index in 0 until source.pageCount) {
                        plan.add(
                            OrganizerPage(
                                key = nextId.getAndIncrement(),
                                sourceId = source.id,
                                pageIndex = index
                            )
                        )
                    }
                    passwordQueue.remove(uri)
                    passwordWrong = false
                }
                is PdfiumOpenResult.Failure -> {
                    if (result.error ==
                        PdfiumError.PASSWORD_REQUIRED_OR_INVALID
                    ) {
                        passwordWrong = password != null
                        if (uri !in passwordQueue) passwordQueue.add(uri)
                        return true
                    }
                    showMessage(
                        t(
                            "تعذر فتح «$name»: " +
                                organizerPdfErrorMessage(
                                    result.error, isArabic
                                ),
                            "Could not open \"$name\": " +
                                organizerPdfErrorMessage(
                                    result.error, isArabic
                                )
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PdfiumActorException) {
            val name = withContext(Dispatchers.IO) { displayName(uri) }
            showMessage(
                t(
                    "تعذر فتح «$name»: " +
                        organizerPdfErrorMessage(e.error, isArabic),
                    "Could not open \"$name\": " +
                        organizerPdfErrorMessage(e.error, isArabic)
                )
            )
        } catch (e: Exception) {
            val name = withContext(Dispatchers.IO) { displayName(uri) }
            showMessage(
                t(
                    "تعذر فتح «$name»؛ تأكد أن الملف PDF سليم ويمكن الوصول إليه",
                    "Could not open \"$name\"; check it is a valid, " +
                        "accessible PDF"
                )
            )
        } finally {
            openingCount--
        }
        return false
    }

    fun addSource(uri: Uri, password: String?) {
        scope.launch { openSource(uri, password) }
    }

    val addFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        // No persistable grant: sessions hold the descriptor, and
        // unreleased grants would consume the app's grant quota.
        // Files open sequentially in picked order, so a full-file
        // merge starts in exactly the order the user picked; a
        // password prompt pauses the batch instead of letting later
        // files jump ahead of the protected one.
        scope.launch {
            for (uri in uris) {
                if (openSource(uri, password = null)) {
                    awaitingPassword = true
                    try {
                        snapshotFlow { passwordQueue.toList() }
                            .first { uri !in it }
                    } finally {
                        awaitingPassword = false
                    }
                }
            }
        }
    }

    fun startBuild(pages: List<OrganizerPage>, outputUri: Uri) {
        if (pages.isEmpty() || building) return
        building = true
        buildDone = 0
        buildTotal = pages.size
        buildJob = scope.launch {
            var success = false
            var handedOff = false
            var openedDescriptor: android.os.ParcelFileDescriptor? = null
            try {
                // Never truncate an existing file the user picked for
                // replacement (it could be a source): refuse instead.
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
                                } else null
                            } else null
                        }
                    }.getOrNull()
                }
                if (existingSize != null && existingSize > 0L) {
                    showMessage(
                        t(
                            "الملف المختار موجود مسبقاً؛ اختر اسماً جديداً " +
                                "حتى لا يُستبدل أي ملف",
                            "Chosen file already exists; pick a new name " +
                                "so nothing is replaced"
                        )
                    )
                    return@launch
                }
                if (sources.any { it.uri == outputUri }) {
                    showMessage(
                        t(
                            "لا يمكن الكتابة فوق ملف مصدر",
                            "Cannot write over a source file"
                        )
                    )
                    return@launch
                }
                val descriptor = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openFileDescriptor(
                            outputUri, "rw"
                        )
                    }.getOrNull() ?: context.contentResolver
                        .openFileDescriptor(outputUri, "wt")
                } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
                openedDescriptor = descriptor
                val byId = sources.associateBy { it.id }
                val runs = groupPageRuns(pages).map { run ->
                    val source = byId[run.sourceId]
                        ?: throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
                    source.session to run.items
                }
                handedOff = true
                val result = PdfiumPageOperations.buildDocument(
                    runs, descriptor
                ) { done, total ->
                    buildDone = done
                    buildTotal = total
                    true
                }
                success = true
                showMessage(
                    t(
                        "تم إنشاء الملف: ${result.pageCount} صفحة",
                        "Created file: ${result.pageCount} pages"
                    )
                )
            } catch (e: CancellationException) {
                showMessage(t("أُلغيت العملية", "Operation cancelled"))
                // Remove the partial output the user just created.
                runCatching {
                    withContext(NonCancellable + Dispatchers.IO) {
                        android.provider.DocumentsContract.deleteDocument(
                            context.contentResolver, outputUri
                        )
                    }
                }
            } catch (e: Exception) {
                val detail = (e as? PdfiumActorException)?.let {
                    organizerPdfErrorMessage(it.error, isArabic)
                } ?: t(
                    "تحقق من مساحة التخزين وإذن الكتابة ثم حاول مجدداً",
                    "check storage space and write permission, then retry"
                )
                showMessage(
                    t(
                        "فشل إنشاء الملف: $detail. لم تُعدَّل الملفات الأصلية",
                        "Failed to create file: $detail. " +
                            "Original files were not modified"
                    )
                )
                runCatching {
                    withContext(NonCancellable + Dispatchers.IO) {
                        android.provider.DocumentsContract.deleteDocument(
                            context.contentResolver, outputUri
                        )
                    }
                }
            } finally {
                if (!handedOff) {
                    runCatching { openedDescriptor?.close() }
                }
                building = false
                buildJob = null
                if (!success) {
                    buildDone = 0
                    buildTotal = 0
                }
            }
        }
    }

    val createOutputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val pages = pendingPlan
        pendingPlan = null
        if (uri != null && pages != null) {
            startBuild(pages, uri)
        } else if (uri != null) {
            // Plan was lost (e.g. rotation during the picker): remove
            // the empty file the picker just created.
            scope.launch {
                runCatching {
                    withContext(NonCancellable + Dispatchers.IO) {
                        android.provider.DocumentsContract.deleteDocument(
                            context.contentResolver, uri
                        )
                    }
                }
            }
        }
    }

    fun requestBuild(pages: List<OrganizerPage>, suffixAr: String, suffixEn: String) {
        if (pages.size > 100_000) {
            showMessage(
                t(
                    "تجاوزت الخطة حد 100000 صفحة",
                    "Plan exceeds the 100,000 page limit"
                )
            )
            return
        }
        if (pages.isEmpty()) {
            showMessage(t("لا توجد صفحات محددة", "No pages selected"))
            return
        }
        pendingPlan = pages.toList()
        pendingName = suggestedOutputName(
            sources.firstOrNull()?.name, t(suffixAr, suffixEn)
        )
        createOutputLauncher.launch(pendingName)
    }

    DisposableEffect(Unit) {
        onDispose {
            buildJob?.cancel()
            val toClose = sources.map { it.session }
            sources.clear()
            plan.clear()
            thumbnails.clear()
            // Sessions release through the actor; close() is the
            // blocking facade and must not run on the UI thread.
            Thread {
                for (session in toClose) runCatching { session.close() }
            }.start()
        }
    }

    val selectedCount = plan.count { it.selected }
    val selectedSourceCount =
        plan.filter { it.selected }.map { it.sourceId }.distinct().size
    val layoutDirection =
        if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    SystemBarsHidden(hidden = gridFullscreen && previewKey == null)

    androidx.compose.runtime.CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                if (!gridFullscreen) ToolTopBar(
                    title = t(
                        "دمج وإدارة صفحات PDF",
                        "Merge & Manage PDF Pages"
                    ),
                    icon = Icons.AutoMirrored.Filled.MergeType,
                    onNavigateBack = onNavigateBack,
                    backContentDescription = t("رجوع", "Back"),
                    backEnabled = !building,
                    actions = {
                        IconButton(
                            onClick = {
                                addFilesLauncher.launch(
                                    arrayOf("application/pdf")
                                )
                            },
                            enabled = !opening && !building &&
                                !awaitingPassword
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = t(
                                    "إضافة ملفات PDF", "Add PDF files"
                                )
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
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                if (sources.isEmpty()) {
                    EmptyState(
                        isArabic = isArabic,
                        opening = opening || awaitingPassword,
                        onAdd = {
                            addFilesLauncher.launch(arrayOf("application/pdf"))
                        }
                    )
                } else {
                    if (!gridFullscreen) {
                    SourceChips(
                        sources = sources,
                        enabled = !building && !opening,
                        isArabic = isArabic,
                        onRemove = { source ->
                            sources.remove(source)
                            plan.removeAll { it.sourceId == source.id }
                            Thread {
                                runCatching { source.session.close() }
                            }.start()
                        }
                    )
                    Spacer(Modifier.height(6.dp))
                    // Counts and every option live at the top as
                    // labelled icons; the preview below is the main
                    // area. No build/edit while picked files are
                    // still opening or paused on a password: the
                    // plan would be silently incomplete.
                    TopControlPanel(
                        isArabic = isArabic,
                        enabled = !building && !opening &&
                            !awaitingPassword,
                        sourceCount = sources.size,
                        pageCount = plan.size,
                        selectedCount = selectedCount,
                        selectedSourceCount = selectedSourceCount,
                        onSelectAll = {
                            for (i in plan.indices) {
                                plan[i] = plan[i].copy(selected = true)
                            }
                        },
                        onSelectNone = {
                            for (i in plan.indices) {
                                plan[i] = plan[i].copy(selected = false)
                            }
                        },
                        onRotateSelected = {
                            for (i in plan.indices) {
                                if (plan[i].selected) {
                                    plan[i] = plan[i].copy(
                                        rotationDeltaQuarterTurns =
                                            (plan[i].rotationDeltaQuarterTurns + 1) % 4
                                    )
                                }
                            }
                        },
                        onDeleteSelected = {
                            plan.removeAll { it.selected }
                        },
                        onSplit = { showSplit = true },
                        onExtractSelected = {
                            requestBuild(
                                plan.filter { it.selected },
                                if (selectedSourceCount > 1) {
                                    "صفحات-مدمجة"
                                } else {
                                    "مستخرج"
                                },
                                if (selectedSourceCount > 1) {
                                    "merged-pages"
                                } else {
                                    "extracted"
                                }
                            )
                        },
                        onBuildAll = {
                            requestBuild(
                                plan.toList(),
                                if (sources.size > 1) "مدمج" else "منظم",
                                if (sources.size > 1) "merged" else "organized"
                            )
                        }
                    )
                    }
                    Spacer(Modifier.height(8.dp))
                    // Preview is the main area: directly under the
                    // top counts/options, taking every remaining dp
                    // with large cells.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            t("معاينة الصفحات", "Page preview"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            t(
                                "اضغط الصفحة لمعاينتها • علامة الصح للتحديد • " +
                                    "اضغط مطولاً واسحب للترتيب",
                                "Tap a page to preview \u2022 tick to select " +
                                    "\u2022 long-press & drag to reorder"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { gridFullscreen = !gridFullscreen },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                if (gridFullscreen) {
                                    Icons.Filled.FullscreenExit
                                } else {
                                    Icons.Filled.Fullscreen
                                },
                                contentDescription = if (gridFullscreen) {
                                    t(
                                        "الخروج من ملء الشاشة",
                                        "Exit full screen"
                                    )
                                } else {
                                    t(
                                        "عرض الصفحات ملء الشاشة",
                                        "Show pages full screen"
                                    )
                                },
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (plan.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    t(
                                        "لا توجد صفحات في الخطة. أضف ملفاً " +
                                            "آخر أو أزل ملفاً وأعد إضافته.",
                                        "No pages in the plan. Add another " +
                                            "file, or remove and re-add one."
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                    } else {
                        PageGrid(
                            plan = plan,
                            sources = sources,
                            thumbnails = thumbnails,
                            enabled = !building,
                            isArabic = isArabic,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            onToggle = { index ->
                                plan[index] = plan[index].copy(
                                    selected = !plan[index].selected
                                )
                            },
                            onOpenPreview = { key -> previewKey = key },
                            onMove = { from, to ->
                                val moved = moveItem(plan.toList(), from, to)
                                plan.clear()
                                plan.addAll(moved)
                            }
                        )
                    }
                    if (!gridFullscreen) {
                        Spacer(Modifier.height(6.dp))
                        GuidanceNote(isArabic = isArabic)
                    }
                }
            }
        }
    }

    val openPreviewKey = previewKey
    if (openPreviewKey != null) {
        PagePreviewDialog(
            plan = plan,
            sources = sources,
            initialKey = openPreviewKey,
            isArabic = isArabic,
            enabled = !building,
            onClose = { previewKey = null },
            onToggle = { key ->
                val i = plan.indexOfFirst { it.key == key }
                if (i >= 0) {
                    plan[i] = plan[i].copy(selected = !plan[i].selected)
                }
            },
            onRotate = { key ->
                val i = plan.indexOfFirst { it.key == key }
                if (i >= 0) {
                    plan[i] = plan[i].copy(
                        rotationDeltaQuarterTurns =
                            (plan[i].rotationDeltaQuarterTurns + 1) % 4
                    )
                }
            }
        )
    }

    if (building) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(t("جارٍ إنشاء الملف…", "Creating file…")) },
            text = {
                Column {
                    if (buildTotal > 0) {
                        ToolProgressBar(
                            progress = {
                                buildDone.toFloat() / buildTotal.toFloat()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("$buildDone / $buildTotal")
                    } else {
                        ToolProgressBar(Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { buildJob?.cancel() }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }

    if (showSplit) {
        SplitDialog(
            isArabic = isArabic,
            sources = sources,
            onDismiss = { showSplit = false },
            onConfirm = { source, range ->
                showSplit = false
                val pages = range.map { pageIndex ->
                    OrganizerPage(
                        key = nextId.getAndIncrement(),
                        sourceId = source.id,
                        pageIndex = pageIndex
                    )
                }
                requestBuild(pages, "نطاق", "range")
            }
        )
    }

    val pwdUri = passwordQueue.firstOrNull()
    if (pwdUri != null) {
        var input by remember(pwdUri, passwordWrong) { mutableStateOf("") }
        var pwdName by remember(pwdUri) { mutableStateOf("") }
        LaunchedEffect(pwdUri) {
            pwdName = withContext(Dispatchers.IO) { displayName(pwdUri) }
        }
        AlertDialog(
            onDismissRequest = { passwordQueue.remove(pwdUri) },
            title = {
                Text(t("المستند محمي بكلمة مرور", "Password-protected document"))
            },
            text = {
                Column {
                    Text(
                        t(
                            "أدخل كلمة مرور «$pwdName» لفتحه " +
                                "وإضافته بترتيبه بين الملفات المختارة.",
                            "Enter the password for \"$pwdName\" to open " +
                                "it in its picked position."
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(t("كلمة المرور", "Password")) },
                        visualTransformation = PasswordVisualTransformation(),
                        isError = passwordWrong,
                        supportingText = if (passwordWrong) {
                            {
                                Text(
                                    t(
                                        "كلمة المرور غير صحيحة",
                                        "Incorrect password"
                                    )
                                )
                            }
                        } else null,
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val entered = input
                        input = ""
                        addSource(pwdUri, entered)
                    },
                    enabled = input.isNotEmpty() && !opening
                ) { Text(t("فتح", "Open")) }
            },
            dismissButton = {
                TextButton(onClick = { passwordQueue.remove(pwdUri) }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }
}

@Composable
private fun EmptyState(isArabic: Boolean, opening: Boolean, onAdd: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ToolIconChip(
            Icons.AutoMirrored.Filled.MergeType,
            chipSize = 76.dp,
            iconSize = 38.dp
        )
        Spacer(Modifier.height(18.dp))
        Text(
            if (isArabic) {
                "دمج وإدارة صفحات PDF"
            } else {
                "Merge & Manage PDF Pages"
            },
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (isArabic) {
                "أضف ملفات PDF لدمجها كاملة بترتيب اختيارها، أو حدّد " +
                    "صفحات من ملفات مختلفة وادمجها، مع إعادة الترتيب " +
                    "والتقسيم والاستخراج والحذف والتدوير قبل الإنشاء. " +
                    "الملفات الأصلية لا تُعدَّل أبداً."
            } else {
                "Add PDFs to merge them whole in picked order, or select " +
                    "pages from different files and merge those, with " +
                    "reorder, split, extract, delete and rotate before " +
                    "creating. Originals are never modified."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onAdd,
            enabled = !opening,
            modifier = Modifier.height(50.dp)
        ) {
            if (opening) {
                CircularProgressIndicator(Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(if (isArabic) "إضافة ملفات PDF" else "Add PDF files")
        }
    }
}

@Composable
private fun SourceChips(
    sources: List<OrganizerSource>,
    enabled: Boolean,
    isArabic: Boolean,
    onRemove: (OrganizerSource) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp)
    ) {
        items(sources, key = { it.id }) { source ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, MaterialTheme.colorScheme.outlineVariant
                ),
                shadowElevation = 1.dp
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 264.dp)
                        .padding(start = 10.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.FileOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        source.name,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            "${source.pageCount}",
                            modifier = Modifier.padding(
                                horizontal = 6.dp, vertical = 1.dp
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme
                                .onSecondaryContainer
                        )
                    }
                    IconButton(
                        onClick = { onRemove(source) },
                        enabled = enabled,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription =
                                if (isArabic) {
                                    "إزالة ${source.name}"
                                } else {
                                    "Remove ${source.name}"
                                },
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Top control panel: one compact row of labelled count icons
 * (files / pages / selected / select-all toggle), then one row of
 * labelled option icons (rotate / delete / split / merge selected /
 * merge all). Equal weights only — no horizontal scrolling — so
 * nothing is clipped in RTL/LTR or under large fonts; short visible
 * labels carry the full action in their accessibility description.
 */
@Composable
private fun TopControlPanel(
    isArabic: Boolean,
    enabled: Boolean,
    sourceCount: Int,
    pageCount: Int,
    selectedCount: Int,
    selectedSourceCount: Int,
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    onRotateSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onSplit: () -> Unit,
    onExtractSelected: () -> Unit,
    onBuildAll: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val allSelected = pageCount > 0 && selectedCount == pageCount
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outlineVariant
        ),
        shadowElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatItem(
                    icon = Icons.Filled.FileOpen,
                    value = "$sourceCount",
                    label = t("ملفات", "Files"),
                    description = t(
                        "عدد الملفات: $sourceCount",
                        "File count: $sourceCount"
                    ),
                    modifier = Modifier.weight(1f)
                )
                StatItem(
                    icon = Icons.Filled.Description,
                    value = "$pageCount",
                    label = t("صفحات", "Pages"),
                    description = t(
                        "عدد الصفحات: $pageCount",
                        "Page count: $pageCount"
                    ),
                    modifier = Modifier.weight(1f)
                )
                StatItem(
                    icon = Icons.Filled.CheckCircle,
                    value = "$selectedCount",
                    label = t("محدد", "Selected"),
                    description = t(
                        "الصفحات المحددة: $selectedCount",
                        "Selected pages: $selectedCount"
                    ),
                    highlighted = selectedCount > 0,
                    modifier = Modifier.weight(1f)
                )
                OptionItem(
                    icon = Icons.Filled.DoneAll,
                    label = if (allSelected) {
                        t("إلغاء التحديد", "Clear")
                    } else {
                        t("تحديد الكل", "Select all")
                    },
                    description = if (allSelected) {
                        t("إلغاء تحديد كل الصفحات", "Clear selection")
                    } else {
                        t("تحديد كل الصفحات", "Select all pages")
                    },
                    enabled = enabled && pageCount > 0,
                    highlighted = allSelected,
                    modifier = Modifier.weight(1.2f),
                    onClick = if (allSelected) onSelectNone else onSelectAll
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionItem(
                    icon = Icons.AutoMirrored.Filled.RotateRight,
                    label = t("تدوير", "Rotate"),
                    description = t(
                        "تدوير الصفحات المحددة", "Rotate selected pages"
                    ),
                    enabled = enabled && selectedCount > 0,
                    modifier = Modifier.weight(1f),
                    onClick = onRotateSelected
                )
                OptionItem(
                    icon = Icons.Filled.Delete,
                    label = t("حذف", "Delete"),
                    description = t(
                        "حذف الصفحات المحددة من الناتج",
                        "Delete selected pages from output"
                    ),
                    enabled = enabled && selectedCount > 0,
                    modifier = Modifier.weight(1f),
                    onClick = onDeleteSelected
                )
                OptionItem(
                    icon = Icons.Filled.ContentCut,
                    label = t("تقسيم", "Split"),
                    description = t(
                        "تقسيم حسب نطاق صفحات", "Split by page range"
                    ),
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    onClick = onSplit
                )
                OptionItem(
                    icon = Icons.Filled.Save,
                    label = if (selectedSourceCount > 1) {
                        t("دمج المحدد", "Merge sel.")
                    } else {
                        t("استخراج", "Extract")
                    },
                    description = selectedPagesLabel(
                        selectedSourceCount, isArabic
                    ),
                    enabled = enabled && selectedCount > 0,
                    primary = true,
                    modifier = Modifier.weight(1.2f),
                    onClick = onExtractSelected
                )
                OptionItem(
                    icon = Icons.AutoMirrored.Filled.MergeType,
                    label = if (sourceCount > 1) {
                        t("دمج الكل", "Merge all")
                    } else {
                        t("إنشاء", "Create")
                    },
                    description = buildAllLabel(sourceCount, isArabic),
                    enabled = enabled && pageCount > 0,
                    primary = true,
                    modifier = Modifier.weight(1.2f),
                    onClick = onBuildAll
                )
            }
        }
    }
}

@Composable
private fun StatItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    label: String,
    description: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = description
            }
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (highlighted) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun OptionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    description: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    val container = when {
        !enabled -> MaterialTheme.colorScheme.surfaceContainerLow
        primary -> MaterialTheme.colorScheme.primary
        highlighted -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
            .copy(alpha = 0.55f)
    }
    val content = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
            .copy(alpha = 0.55f)
        primary -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        modifier = modifier
            .heightIn(min = 52.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = description
            }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = description,
                onClick = onClick
            ),
        shape = RoundedCornerShape(12.dp),
        color = container,
        contentColor = content
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** One short warning line under the preview. */
@Composable
private fun GuidanceNote(isArabic: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            Icons.Filled.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(16.dp)
        )
        Text(
            if (isArabic) {
                "الأصلية لا تُعدَّل. الناتج غير مشفر، وقد لا تنتقل " +
                    "العلامات والنماذج والتوقيعات."
            } else {
                "Originals are untouched. Output is unencrypted; " +
                    "bookmarks, forms and signatures may not carry over."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Page bitmap fitted by its *rotated* bounds, so 90/270-degree pages
 * are scaled to fit instead of being clipped by a bare rotationZ.
 * Optional [scale]/[offset] apply zoom/pan around the fitted box.
 */
@Composable
private fun RotatedPageImage(
    bitmap: Bitmap,
    quarterTurns: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    offset: Offset = Offset.Zero
) {
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val (fitW, fitH) = fittedRotatedSize(
            maxWidth.value, maxHeight.value,
            bitmap.width, bitmap.height, quarterTurns
        )
        if (fitW > 0f && fitH > 0f) {
            val odd = ((quarterTurns % 4) + 4) % 4 % 2 == 1
            Box(
                modifier = Modifier
                    .size(fitW.dp, fitH.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = contentDescription,
                    modifier = Modifier
                        .size(
                            if (odd) fitH.dp else fitW.dp,
                            if (odd) fitW.dp else fitH.dp
                        )
                        .graphicsLayer {
                            rotationZ = quarterTurns * 90f
                        },
                    contentScale = ContentScale.FillBounds
                )
            }
        }
    }
}

/**
 * Hides the system bars while [hidden] is true (full-screen grid or
 * page preview) and always restores them when it turns false or the
 * composable leaves composition. Works for the activity window and
 * for a Dialog window. A swipe temporarily reveals the bars.
 */
@Composable
private fun SystemBarsHidden(hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(hidden, view) {
        if (!hidden || view.isInEditMode) {
            return@DisposableEffect onDispose {}
        }
        val window = (view.parent as? DialogWindowProvider)?.window
            ?: run {
                var context: Context? = view.context
                var activity: Activity? = null
                while (context != null && activity == null) {
                    activity = context as? Activity
                    context = (context as? ContextWrapper)?.baseContext
                }
                activity?.window
            }
            ?: return@DisposableEffect onDispose {}
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat
                .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
    }
}

/**
 * Individual large preview of one planned page: previous/next,
 * pinch + button zoom, select and rotate for this page, its own
 * full-screen mode hiding the bars, and a clear close. Selection and
 * rotation write back to the same plan items as the grid.
 */
@Composable
private fun PagePreviewDialog(
    plan: List<OrganizerPage>,
    sources: List<OrganizerSource>,
    initialKey: Long,
    isArabic: Boolean,
    enabled: Boolean,
    onClose: () -> Unit,
    onToggle: (Long) -> Unit,
    onRotate: (Long) -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    var currentKey by remember(initialKey) { mutableStateOf(initialKey) }
    var fullscreen by remember { mutableStateOf(false) }
    var scale by remember(currentKey) { mutableFloatStateOf(1f) }
    var offset by remember(currentKey) { mutableStateOf(Offset.Zero) }
    val index = plan.indexOfFirst { it.key == currentKey }
    val page = plan.getOrNull(index)
    LaunchedEffect(page == null) {
        if (page == null) onClose()
    }
    if (page == null) return
    val source = sources.firstOrNull { it.id == page.sourceId }
    var bitmap by remember(currentKey) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(currentKey, source) {
        bitmap = null
        val session = source?.session ?: return@LaunchedEffect
        bitmap = runCatching {
            val size = session.pageSize(page.pageIndex)
            val width = 1080
            val height = (width * size.heightPoints / size.widthPoints)
                .roundToInt().coerceIn(160, 2160)
            val pixels = session.renderPage(page.pageIndex, width, height)
            Bitmap.createBitmap(
                pixels.argbPixels, width, height, Bitmap.Config.ARGB_8888
            )
        }.getOrNull()
    }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    fun clamped(candidate: Offset, atScale: Float): Offset {
        val bmp = bitmap ?: return Offset.Zero
        val (fitW, fitH) = fittedRotatedSize(
            containerSize.width.toFloat(),
            containerSize.height.toFloat(),
            bmp.width, bmp.height,
            page.rotationDeltaQuarterTurns
        )
        val (x, y) = clampPanOffset(
            candidate.x, candidate.y,
            containerSize.width.toFloat(),
            containerSize.height.toFloat(),
            fitW, fitH, atScale
        )
        return Offset(x, y)
    }
    // Re-clamp when zooming out by button, rotating, or resizing.
    LaunchedEffect(
        scale, page.rotationDeltaQuarterTurns, containerSize, bitmap
    ) {
        offset = clamped(offset, scale)
    }
    val transformState = rememberTransformableState {
            zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 4f)
        offset = clamped(offset + panChange, scale)
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
      androidx.compose.runtime.CompositionLocalProvider(
        LocalLayoutDirection provides
            if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
      ) {
        SystemBarsHidden(hidden = fullscreen)
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(Modifier.fillMaxSize()) {
                if (!fullscreen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = t(
                                    "إغلاق المعاينة", "Close preview"
                                )
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                t(
                                    "صفحة ${index + 1} من ${plan.size}",
                                    "Page ${index + 1} of ${plan.size}"
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1
                            )
                            Text(
                                source?.name ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { onToggle(page.key) },
                            enabled = enabled,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                if (page.selected) {
                                    Icons.Filled.CheckCircle
                                } else {
                                    Icons.Filled.RadioButtonUnchecked
                                },
                                contentDescription = if (page.selected) {
                                    t(
                                        "إلغاء تحديد هذه الصفحة",
                                        "Deselect this page"
                                    )
                                } else {
                                    t(
                                        "تحديد هذه الصفحة",
                                        "Select this page"
                                    )
                                },
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        IconButton(
                            onClick = { onRotate(page.key) },
                            enabled = enabled,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.RotateRight,
                                contentDescription = t(
                                    "تدوير هذه الصفحة", "Rotate this page"
                                )
                            )
                        }
                        IconButton(
                            onClick = { fullscreen = true },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Filled.Fullscreen,
                                contentDescription = t(
                                    "معاينة ملء الشاشة",
                                    "Full-screen preview"
                                )
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerLow
                        )
                        .transformable(transformState),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = bitmap
                    if (bmp != null) {
                        RotatedPageImage(
                            bitmap = bmp,
                            quarterTurns =
                                page.rotationDeltaQuarterTurns,
                            contentDescription = t(
                                "معاينة صفحة ${page.pageIndex + 1} من " +
                                    "${source?.name ?: ""}",
                                "Preview of page ${page.pageIndex + 1} " +
                                    "of ${source?.name ?: ""}"
                            ),
                            scale = scale,
                            offset = offset,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                                .onSizeChanged { containerSize = it }
                        )
                    } else {
                        CircularProgressIndicator(Modifier.size(36.dp))
                    }
                    if (fullscreen) {
                        Button(
                            onClick = { fullscreen = false },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(
                                Icons.Filled.FullscreenExit,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                t(
                                    "الخروج من ملء الشاشة",
                                    "Exit full screen"
                                )
                            )
                        }
                    }
                }
                if (!fullscreen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                plan.getOrNull(index - 1)?.let {
                                    currentKey = it.key
                                }
                            },
                            enabled = index > 0,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(t("السابق", "Previous"))
                        }
                        IconButton(
                            onClick = {
                                scale = (scale - 0.5f).coerceAtLeast(1f)
                                if (scale <= 1f) offset = Offset.Zero
                            },
                            enabled = scale > 1f,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Filled.ZoomOut,
                                contentDescription = t(
                                    "تصغير", "Zoom out"
                                )
                            )
                        }
                        Text(
                            "${(scale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.widthIn(min = 48.dp),
                            textAlign = TextAlign.Center
                        )
                        IconButton(
                            onClick = {
                                scale = (scale + 0.5f).coerceAtMost(4f)
                            },
                            enabled = scale < 4f,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Filled.ZoomIn,
                                contentDescription = t("تكبير", "Zoom in")
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                plan.getOrNull(index + 1)?.let {
                                    currentKey = it.key
                                }
                            },
                            enabled = index < plan.lastIndex,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text(t("التالي", "Next"))
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null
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
private fun PageGrid(
    plan: MutableList<OrganizerPage>,
    sources: List<OrganizerSource>,
    thumbnails: MutableMap<Long, Bitmap>,
    enabled: Boolean,
    isArabic: Boolean,
    modifier: Modifier = Modifier,
    onToggle: (Int) -> Unit,
    onOpenPreview: (Long) -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val gridState = rememberLazyGridState()
    var draggingKey by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val byId = remember(sources.toList()) { sources.associateBy { it.id } }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 132.dp),
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(plan, key = { _, page -> page.key }) { index, page ->
            val source = byId[page.sourceId]
            val isDragging = draggingKey == page.key
            PageCell(
                page = page,
                position = index + 1,
                sourceName = source?.name ?: "",
                session = source?.session,
                thumbnails = thumbnails,
                isArabic = isArabic,
                enabled = enabled,
                onToggle = {
                    val current = plan.indexOfFirst { it.key == page.key }
                    if (current >= 0) onToggle(current)
                },
                modifier = Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .offset {
                        if (isDragging) {
                            IntOffset(
                                dragOffset.x.roundToInt(),
                                dragOffset.y.roundToInt()
                            )
                        } else IntOffset.Zero
                    }
                    .graphicsLayer {
                        if (isDragging) {
                            scaleX = 1.05f
                            scaleY = 1.05f
                            shadowElevation = 12f
                        }
                    }
                    .pointerInput(page.key, enabled) {
                        if (!enabled) return@pointerInput
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                draggingKey = page.key
                                dragOffset = Offset.Zero
                            },
                            onDragEnd = {
                                draggingKey = null
                                dragOffset = Offset.Zero
                            },
                            onDragCancel = {
                                draggingKey = null
                                dragOffset = Offset.Zero
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount
                                val currentIndex =
                                    plan.indexOfFirst { it.key == page.key }
                                if (currentIndex < 0) return@detectDragGesturesAfterLongPress
                                val visible =
                                    gridState.layoutInfo.visibleItemsInfo
                                val dragged = visible.firstOrNull {
                                    it.key == page.key
                                } ?: return@detectDragGesturesAfterLongPress
                                val center = Offset(
                                    dragged.offset.x + dragged.size.width / 2f +
                                        dragOffset.x,
                                    dragged.offset.y + dragged.size.height / 2f +
                                        dragOffset.y
                                )
                                val target = visible.firstOrNull { info ->
                                    info.key != page.key &&
                                        center.x >= info.offset.x &&
                                        center.x <= info.offset.x + info.size.width &&
                                        center.y >= info.offset.y &&
                                        center.y <= info.offset.y + info.size.height
                                }
                                if (target != null) {
                                    val targetIndex = plan.indexOfFirst {
                                        it.key == target.key
                                    }
                                    if (targetIndex >= 0 &&
                                        targetIndex != currentIndex
                                    ) {
                                        onMove(currentIndex, targetIndex)
                                        // Keep the visual offset anchored
                                        // to the new cell.
                                        dragOffset -= Offset(
                                            (target.offset.x - dragged.offset.x)
                                                .toFloat(),
                                            (target.offset.y - dragged.offset.y)
                                                .toFloat()
                                        )
                                    }
                                }
                            }
                        )
                    }
                    .semantics {
                        selected = page.selected
                        contentDescription = if (isArabic) {
                            "معاينة صفحة ${page.pageIndex + 1} من " +
                                "${source?.name ?: ""}" +
                                if (page.selected) "، محددة" else ""
                        } else {
                            "Preview page ${page.pageIndex + 1} of " +
                                "${source?.name ?: ""}" +
                                if (page.selected) ", selected" else ""
                        }
                    }
                    .clickable(enabled = enabled) {
                        onOpenPreview(page.key)
                    }
            )
        }
    }
}

@Composable
private fun PageCell(
    page: OrganizerPage,
    position: Int,
    sourceName: String,
    session: PdfiumDocumentSession?,
    thumbnails: MutableMap<Long, Bitmap>,
    isArabic: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(page.key) { mutableStateOf(thumbnails[page.key]) }
    LaunchedEffect(page.key, session) {
        if (bitmap == null && session != null) {
            val rendered = runCatching {
                val size = session.pageSize(page.pageIndex)
                val width = 360
                val height = (width * size.heightPoints / size.widthPoints)
                    .roundToInt().coerceIn(64, 720)
                val pixels = session.renderPage(page.pageIndex, width, height)
                Bitmap.createBitmap(
                    pixels.argbPixels, width, height, Bitmap.Config.ARGB_8888
                )
            }.getOrNull()
            if (rendered != null) {
                if (thumbnails.size > 80) thumbnails.clear()
                thumbnails[page.key] = rendered
                bitmap = rendered
            }
        }
    }
    val borderColor = if (page.selected) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = if (page.selected) 3.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp)
            ),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = if (page.selected) 4.dp else 1.dp
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                contentAlignment = Alignment.Center
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    RotatedPageImage(
                        bitmap = bmp,
                        quarterTurns = page.rotationDeltaQuarterTurns,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CircularProgressIndicator(Modifier.size(22.dp))
                }
                IconButton(
                    onClick = onToggle,
                    enabled = enabled,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(48.dp)
                ) {
                    Icon(
                        if (page.selected) {
                            Icons.Filled.CheckCircle
                        } else {
                            Icons.Filled.RadioButtonUnchecked
                        },
                        contentDescription = if (page.selected) {
                            if (isArabic) {
                                "إلغاء تحديد صفحة ${page.pageIndex + 1}"
                            } else {
                                "Deselect page ${page.pageIndex + 1}"
                            }
                        } else {
                            if (isArabic) {
                                "تحديد صفحة ${page.pageIndex + 1}"
                            } else {
                                "Select page ${page.pageIndex + 1}"
                            }
                        },
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .size(26.dp)
                            .background(
                                MaterialTheme.colorScheme.surface,
                                androidx.compose.foundation.shape.CircleShape
                            )
                    )
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp),
                    shape = RoundedCornerShape(7.dp),
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        "$position",
                        modifier = Modifier.padding(
                            horizontal = 7.dp, vertical = 2.dp
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(
                    if (isArabic) {
                        "صفحة ${page.pageIndex + 1}" +
                            if (page.rotationDeltaQuarterTurns != 0) {
                                " • ${page.rotationDeltaQuarterTurns * 90}°"
                            } else ""
                    } else {
                        "Page ${page.pageIndex + 1}" +
                            if (page.rotationDeltaQuarterTurns != 0) {
                                " • ${page.rotationDeltaQuarterTurns * 90}°"
                            } else ""
                    },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1
                )
                Text(
                    sourceName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitDialog(
    isArabic: Boolean,
    sources: List<OrganizerSource>,
    onDismiss: () -> Unit,
    onConfirm: (OrganizerSource, IntRange) -> Unit
) {
    var sourceId by remember(sources.firstOrNull()?.id) {
        mutableStateOf(sources.firstOrNull()?.id)
    }
    var rangeText by remember { mutableStateOf("") }
    val source = sources.firstOrNull { it.id == sourceId }
    val range = source?.let { parsePageRange(rangeText, it.pageCount) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (isArabic) "تقسيم حسب نطاق" else "Split by range")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (sources.size > 1) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (candidate in sources) {
                            AssistChip(
                                onClick = { sourceId = candidate.id },
                                label = {
                                    Text(
                                        candidate.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = if (candidate.id == sourceId) {
                                    {
                                        Icon(
                                            Icons.Filled.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null
                            )
                        }
                    }
                }
                Text(
                    if (isArabic) {
                        "عدد الصفحات: ${source?.pageCount ?: 0}. " +
                            "أدخل نطاقاً مثل 2-5."
                    } else {
                        "Pages: ${source?.pageCount ?: 0}. " +
                            "Enter a range like 2-5."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = rangeText,
                    onValueChange = { rangeText = it },
                    label = {
                        Text(if (isArabic) "نطاق الصفحات" else "Page range")
                    },
                    placeholder = { Text("2-5") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text
                    ),
                    isError = rangeText.isNotEmpty() && range == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (source != null && range != null) {
                        onConfirm(source, range)
                    }
                },
                enabled = source != null && range != null
            ) {
                Text(if (isArabic) "إنشاء ملف النطاق" else "Create range file")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isArabic) "إلغاء" else "Cancel")
            }
        }
    )
}
