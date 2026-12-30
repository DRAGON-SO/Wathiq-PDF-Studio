package com.wathiq.pdfstudio.feature.organizer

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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
    val passwordQueue = remember { mutableStateListOf<Uri>() }
    var passwordWrong by remember { mutableStateOf(false) }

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

    fun addSource(uri: Uri, password: String?) {
        // Multiple files may open concurrently; the actor FIFO
        // serializes the native opens.
        if (building) return
        openingCount++
        scope.launch {
            try {
                val descriptor = withContext(NonCancellable + Dispatchers.IO) {
                    context.contentResolver.openFileDescriptor(uri, "r")
                } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
                when (val result = PdfiumDocumentSession.openAsync(
                    descriptor, password?.toByteArray(Charsets.UTF_8)
                )) {
                    is PdfiumOpenResult.Success -> {
                        val source = OrganizerSource(
                            id = nextId.getAndIncrement(),
                            uri = uri,
                            name = withContext(Dispatchers.IO) {
                                displayName(uri)
                            },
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
                        } else {
                            showMessage(
                                t(
                                    "تعذر فتح الملف (${result.error.name})",
                                    "Could not open file (${result.error.name})"
                                )
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage(
                    t("تعذر فتح الملف", "Could not open file") +
                        ": ${e.javaClass.simpleName}"
                )
            } finally {
                openingCount--
            }
        }
    }

    val addFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        // No persistable grant: sessions hold the descriptor, and
        // unreleased grants would consume the app's grant quota.
        for (uri in uris) addSource(uri, password = null)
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
                showMessage(
                    t("فشل إنشاء الملف", "Failed to create file") +
                        ": ${(e as? PdfiumActorException)?.error?.name
                            ?: e.javaClass.simpleName}"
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
    val layoutDirection =
        if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    androidx.compose.runtime.CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                ToolTopBar(
                    title = t(
                        "إدارة صفحات PDF",
                        "PDF Page Management"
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
                            enabled = !opening && !building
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
                    .padding(horizontal = 12.dp)
            ) {
                if (sources.isEmpty()) {
                    EmptyState(
                        isArabic = isArabic,
                        opening = opening,
                        onAdd = {
                            addFilesLauncher.launch(arrayOf("application/pdf"))
                        }
                    )
                } else {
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
                    Spacer(Modifier.height(8.dp))
                    ActionBar(
                        isArabic = isArabic,
                        enabled = !building,
                        pageCount = plan.size,
                        selectedCount = selectedCount,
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
                                "مستخرج", "extracted"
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
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = t(
                            "اضغط لتحديد صفحة، واضغط مطولاً واسحب لإعادة الترتيب. " +
                                "الحذف والتدوير يطبقان على النسخة الناتجة فقط.",
                            "Tap to select, long-press and drag to reorder. " +
                                "Delete/rotate apply to the output only."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = t(
                            "الملف الناتج غير مشفر حتى لو كان المصدر محمياً، " +
                                "وقد لا تنتقل العلامات المرجعية وحقول النماذج " +
                                "والتوقيعات الرقمية.",
                            "The output is unencrypted even if a source was " +
                                "protected; bookmarks, form fields and " +
                                "digital signatures may not carry over."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                    PageGrid(
                        plan = plan,
                        sources = sources,
                        thumbnails = thumbnails,
                        enabled = !building,
                        isArabic = isArabic,
                        onToggle = { index ->
                            plan[index] =
                                plan[index].copy(selected = !plan[index].selected)
                        },
                        onMove = { from, to ->
                            val moved = moveItem(plan.toList(), from, to)
                            plan.clear()
                            plan.addAll(moved)
                        }
                    )
                }
            }
        }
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
        AlertDialog(
            onDismissRequest = { passwordQueue.remove(pwdUri) },
            title = {
                Text(t("المستند محمي بكلمة مرور", "Password-protected document"))
            },
            text = {
                Column {
                    Text(
                        t(
                            "أدخل كلمة مرور المستند لفتحه.",
                            "Enter the document password to open it."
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
            if (isArabic) "إدارة صفحات PDF" else "PDF Page Management",
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (isArabic) {
                "أضف ملف PDF واحداً أو أكثر لدمج الصفحات أو تقسيمها أو " +
                    "استخراجها أو إعادة ترتيبها أو حذفها أو تدويرها. " +
                    "الملفات الأصلية لا تُعدَّل أبداً."
            } else {
                "Add one or more PDFs to merge, split, extract, reorder, " +
                    "delete or rotate pages. Originals are never modified."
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
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(sources, key = { it.id }) { source ->
            AssistChip(
                onClick = {},
                enabled = enabled,
                label = {
                    Text(
                        "${source.name} (${source.pageCount})",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.Filled.FileOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                },
                trailingIcon = {
                    IconButton(
                        onClick = { onRemove(source) },
                        enabled = enabled,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription =
                                if (isArabic) "إزالة" else "Remove",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            )
        }
    }
}

@Composable
private fun ActionBar(
    isArabic: Boolean,
    enabled: Boolean,
    pageCount: Int,
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    onRotateSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onSplit: () -> Unit,
    onExtractSelected: () -> Unit,
    onBuildAll: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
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
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                t(
                    "الصفحات: $pageCount — المحدد: $selectedCount",
                    "Pages: $pageCount — selected: $selectedCount"
                ),
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onSelectAll, enabled = enabled) {
                Text(t("تحديد الكل", "Select all"))
            }
            TextButton(
                onClick = onSelectNone,
                enabled = enabled && selectedCount > 0
            ) { Text(t("إلغاء التحديد", "Clear")) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilledTonalButton(
                    onClick = onRotateSelected,
                    enabled = enabled && selectedCount > 0
                ) {
                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("تدوير المحدد", "Rotate"))
                }
            }
            item {
                FilledTonalButton(
                    onClick = onDeleteSelected,
                    enabled = enabled && selectedCount > 0
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("حذف المحدد", "Delete"))
                }
            }
            item {
                OutlinedButton(onClick = onSplit, enabled = enabled) {
                    Icon(Icons.Filled.ContentCut, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("تقسيم نطاق", "Split range"))
                }
            }
            item {
                OutlinedButton(
                    onClick = onExtractSelected,
                    enabled = enabled && selectedCount > 0
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("استخراج المحدد", "Extract"))
                }
            }
            item {
                Button(
                    onClick = onBuildAll,
                    enabled = enabled && pageCount > 0
                ) {
                    Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("إنشاء الملف الناتج", "Create output"))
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
    onToggle: (Int) -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val gridState = rememberLazyGridState()
    var draggingKey by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val byId = remember(sources.toList()) { sources.associateBy { it.id } }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    .clickable(enabled = enabled) {
                        val current = plan.indexOfFirst { it.key == page.key }
                        if (current >= 0) onToggle(current)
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
    modifier: Modifier = Modifier
) {
    var bitmap by remember(page.key) { mutableStateOf(thumbnails[page.key]) }
    LaunchedEffect(page.key, session) {
        if (bitmap == null && session != null) {
            val rendered = runCatching {
                val size = session.pageSize(page.pageIndex)
                val width = 220
                val height = (width * size.heightPoints / size.widthPoints)
                    .roundToInt().coerceIn(40, 440)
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
                width = if (page.selected) 2.5.dp else 1.dp,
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
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                rotationZ =
                                    page.rotationDeltaQuarterTurns * 90f
                            },
                        contentScale = ContentScale.Fit
                    )
                } else {
                    CircularProgressIndicator(Modifier.size(22.dp))
                }
                if (page.selected) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription =
                            if (isArabic) "محددة" else "Selected",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .size(23.dp)
                            .background(
                                Color.White,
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
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sources, key = { it.id }) { candidate ->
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
