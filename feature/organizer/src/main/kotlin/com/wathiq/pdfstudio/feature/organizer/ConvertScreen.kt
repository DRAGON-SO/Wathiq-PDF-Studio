package com.wathiq.pdfstudio.feature.organizer

import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.automirrored.filled.TextSnippet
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.pdfium.PdfiumActorException
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import com.wathiq.pdfstudio.core.pdfium.PdfiumImageFilter
import com.wathiq.pdfstudio.core.pdfium.PdfiumOpenResult
import com.wathiq.pdfstudio.core.pdfium.PdfiumPageSize
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ConvertMode { PAGES, TEXT, EXTRACTED_IMAGES }
private enum class ConvertScope { ALL, SINGLE, RANGE }
private enum class ConvertImageFormat { PNG, JPEG }

private class PageExportTask(
    val pages: List<Int>,
    val format: ConvertImageFormat,
    val dpi: Int,
    val jpegQuality: Int
)

private sealed interface TreeTask {
    class Pages(val task: PageExportTask) : TreeTask
    object ExtractedImages : TreeTask
}

private class TextResult(
    val tempFile: File,
    val preview: String,
    val totalChars: Long,
    val pages: Int,
    val blankPages: Int
)

/** Same render caps as the reader's page export: 4096 px/side, 9 MP. */
private const val CVT_MAX_DIMENSION_PX = 4096
private const val CVT_MAX_PIXELS = 9_000_000L
private const val CVT_MAX_IMAGE_PIXELS = 48_000_000L
private const val CVT_TEXT_PREVIEW_CHARS = 2000

/**
 * PDF conversion: pages to PNG/JPEG, embedded text to TXT, and
 * embedded images extracted as-is (DCT/JPEG originals) or converted
 * to PNG. Every operation opens a dedicated read-only session and
 * processes one page/image at a time, so memory stays bounded and
 * the original file is never modified.
 */
@Composable
fun ConvertScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    ToolTheme {
        ConvertScreenContent(language, onNavigateBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConvertScreenContent(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    val isArabic = language != AppLanguage.ENGLISH
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var sourceUri by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var pageCount by remember { mutableStateOf(0) }
    // In-memory only, so each operation can open its dedicated
    // session; never persisted or logged. Fresh ByteArray per open.
    var password by remember { mutableStateOf<String?>(null) }

    var mode by remember { mutableStateOf(ConvertMode.PAGES) }
    var pageScope by remember { mutableStateOf(ConvertScope.ALL) }
    var singlePageText by remember { mutableStateOf("1") }
    var rangeText by remember { mutableStateOf("") }
    var imageFormat by remember { mutableStateOf(ConvertImageFormat.PNG) }
    var dpi by remember { mutableStateOf(150) }
    var jpegQuality by remember { mutableStateOf(85) }

    var opening by remember { mutableStateOf(false) }
    var pendingPasswordUri by remember { mutableStateOf<Uri?>(null) }
    var passwordWrong by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var busyTitle by remember { mutableStateOf("") }
    var progressDone by remember { mutableStateOf(0) }
    var progressTotal by remember { mutableStateOf(0) }
    var progressDetail by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf<String?>(null) }
    val jobHolder = remember { mutableStateOf<Job?>(null) }
    val textTempHolder = remember { mutableStateOf<File?>(null) }
    var textResult by remember { mutableStateOf<TextResult?>(null) }

    var pendingTreeTask by remember { mutableStateOf<TreeTask?>(null) }
    var pendingSingleTask by remember { mutableStateOf<PageExportTask?>(null) }

    fun t(ar: String, en: String) = if (isArabic) ar else en

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun discardTextResult() {
        val file = textTempHolder.value
        textTempHolder.value = null
        textResult = null
        if (file != null) {
            scope.launch(Dispatchers.IO) { runCatching { file.delete() } }
        }
    }

    fun queryNameAndSize(uri: Uri): Pair<String, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx =
                        cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        val resolvedName = name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: t("مستند.pdf", "document.pdf")
        return resolvedName to size
    }

    fun probe(uri: Uri, enteredPassword: String?) {
        if (opening || busy) return
        opening = true
        scope.launch {
            try {
                val descriptor = withContext(NonCancellable + Dispatchers.IO) {
                    context.contentResolver.openFileDescriptor(uri, "r")
                } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
                when (val opened = PdfiumDocumentSession.openAsync(
                    descriptor, enteredPassword?.toByteArray(Charsets.UTF_8)
                )) {
                    is PdfiumOpenResult.Success -> {
                        val pages = opened.session.pageCount
                        withContext(NonCancellable) {
                            opened.session.closeAndAwait()
                        }
                        val (name, _) = withContext(Dispatchers.IO) {
                            queryNameAndSize(uri)
                        }
                        discardTextResult()
                        summary = null
                        sourceUri = uri
                        sourceName = name
                        pageCount = pages
                        password = enteredPassword
                        pendingPasswordUri = null
                        passwordWrong = false
                    }
                    is PdfiumOpenResult.Failure -> {
                        if (opened.error ==
                            PdfiumError.PASSWORD_REQUIRED_OR_INVALID
                        ) {
                            passwordWrong = enteredPassword != null
                            pendingPasswordUri = uri
                        } else {
                            showMessage(
                                t(
                                    "تعذر فتح الملف (${opened.error.name})",
                                    "Could not open file (${opened.error.name})"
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
                opening = false
            }
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) probe(uri, enteredPassword = null)
    }

    /** Dedicated read-only session for one operation. */
    suspend fun openSession(uri: Uri): PdfiumDocumentSession {
        val descriptor = withContext(NonCancellable + Dispatchers.IO) {
            context.contentResolver.openFileDescriptor(uri, "r")
        } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
        return when (val opened = PdfiumDocumentSession.openAsync(
            descriptor, password?.toByteArray(Charsets.UTF_8)
        )) {
            is PdfiumOpenResult.Success -> opened.session
            is PdfiumOpenResult.Failure ->
                throw PdfiumActorException(opened.error)
        }
    }

    fun resolvePages(): List<Int>? {
        if (pageCount <= 0) return null
        return when (pageScope) {
            ConvertScope.ALL -> (0 until pageCount).toList()
            ConvertScope.SINGLE -> {
                val page = singlePageText.trim()
                    .map { ch ->
                        if (ch in '٠'..'٩') '0' + (ch - '٠') else ch
                    }.joinToString("").toIntOrNull()
                if (page != null && page in 1..pageCount) {
                    listOf(page - 1)
                } else {
                    null
                }
            }
            ConvertScope.RANGE -> parsePageSelection(rangeText, pageCount)
        }
    }

    fun invalidSelection() {
        showMessage(
            t(
                "تحديد صفحات غير صالح. مثال: 1،3،5-7 (الصفحات 1-$pageCount)",
                "Invalid page selection. Example: 1,3,5-7 " +
                    "(pages 1-$pageCount)"
            )
        )
    }

    fun baseName(): String {
        val cleaned = sourceName
            .substringAfterLast('/')
            .replace(Regex("""(?i)\.pdf$"""), "")
            .replace(Regex("""[/\\:*?"<>|\u0000-\u001F\u007F]"""), "_")
            .trim().trim('.', ' ').take(60).trim('.', ' ')
        return cleaned.ifBlank { t("وثيق", "wathiq") }
    }

    fun pageFileName(pageIndex: Int, format: ConvertImageFormat): String {
        val width = pageCount.toString().length.coerceAtLeast(1)
        val number = (pageIndex + 1).toString().padStart(width, '0')
        val ext = if (format == ConvertImageFormat.PNG) "png" else "jpg"
        return if (isArabic) {
            "${baseName()}-صفحة-$number.$ext"
        } else {
            "${baseName()}-page-$number.$ext"
        }
    }

    /** Creates a document inside a SAF tree; null on provider failure. */
    suspend fun createInTree(
        treeUri: Uri,
        mimeType: String,
        fileName: String
    ): OutputStream? = withContext(Dispatchers.IO) {
        runCatching {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri)
            )
            val documentUri = DocumentsContract.createDocument(
                context.contentResolver, parentUri, mimeType, fileName
            ) ?: return@runCatching null
            context.contentResolver.openOutputStream(documentUri, "wt")
        }.getOrNull()
    }

    /**
     * Renders [task] pages one at a time into streams from
     * [openOutput]; returns (written, failed).
     */
    suspend fun exportPages(
        uri: Uri,
        task: PageExportTask,
        openOutput: suspend (fileName: String, mimeType: String) ->
            OutputStream?
    ): Pair<Int, Int> {
        var session: PdfiumDocumentSession? = null
        var written = 0
        var failed = 0
        try {
            val activeSession = openSession(uri)
            session = activeSession
            progressTotal = task.pages.size
            progressDone = 0
            for ((index, page) in task.pages.withIndex()) {
                currentCoroutineContext().ensureActive()
                progressDetail = t(
                    "صفحة ${page + 1} من $pageCount",
                    "Page ${page + 1} of $pageCount"
                )
                try {
                    val size = activeSession.pageSize(page)
                    val (width, height) = cvtRenderDimensions(size, task.dpi)
                    val rendered = activeSession.renderPage(page, width, height)
                    currentCoroutineContext().ensureActive()
                    val bitmap = Bitmap.createBitmap(
                        rendered.argbPixels, width, height,
                        Bitmap.Config.ARGB_8888
                    )
                    try {
                        val mime = if (task.format == ConvertImageFormat.PNG) {
                            "image/png"
                        } else {
                            "image/jpeg"
                        }
                        val stream = openOutput(pageFileName(page, task.format), mime)
                            ?: throw IOException("Destination unavailable")
                        val encoded = withContext(Dispatchers.IO) {
                            stream.use { out ->
                                val ok = if (task.format ==
                                    ConvertImageFormat.PNG
                                ) {
                                    bitmap.compress(
                                        Bitmap.CompressFormat.PNG, 100, out
                                    )
                                } else {
                                    bitmap.compress(
                                        Bitmap.CompressFormat.JPEG,
                                        task.jpegQuality, out
                                    )
                                }
                                out.flush()
                                ok
                            }
                        }
                        if (!encoded) throw IOException("Encoding failed")
                        written++
                    } finally {
                        bitmap.recycle()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                }
                progressDone = index + 1
            }
        } finally {
            withContext(NonCancellable) {
                session?.let { runCatching { it.closeAndAwait() } }
            }
        }
        return written to failed
    }

    fun runBusy(title: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        busyTitle = title
        progressDone = 0
        progressTotal = 0
        progressDetail = ""
        summary = null
        jobHolder.value = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                showMessage(t("أُلغيت العملية", "Operation cancelled"))
                summary = t(
                    "أُلغيت العملية؛ قد تكون بعض الملفات كُتبت قبل الإلغاء.",
                    "Cancelled; some files may have been written " +
                        "before cancelling."
                )
            } catch (e: Exception) {
                val message = t("فشلت العملية", "Operation failed") +
                    ": ${(e as? PdfiumActorException)?.error?.name
                        ?: e.javaClass.simpleName}"
                showMessage(message)
                summary = message
            } finally {
                busy = false
                jobHolder.value = null
            }
        }
    }

    fun runPagesToTree(treeUri: Uri, task: PageExportTask) {
        val uri = sourceUri ?: return
        runBusy(t("جارٍ تحويل الصفحات…", "Converting pages…")) {
            val (written, failed) = exportPages(uri, task) { name, mime ->
                createInTree(treeUri, mime, name)
            }
            summary = t(
                "كُتبت $written صورة صفحة في المجلد" +
                    if (failed > 0) "، وفشلت $failed." else ".",
                "Wrote $written page images to the folder" +
                    if (failed > 0) ", $failed failed." else "."
            )
            showMessage(summary!!)
        }
    }

    fun runPagesToFile(destinationUri: Uri, task: PageExportTask) {
        val uri = sourceUri ?: return
        runBusy(t("جارٍ تحويل الصفحة…", "Converting page…")) {
            val existingSize = withContext(Dispatchers.IO) {
                queryNameAndSize(destinationUri).second
            }
            if (existingSize != null && existingSize > 0L) {
                summary = t(
                    "الملف المختار موجود مسبقاً؛ اختر اسماً جديداً حتى " +
                        "لا يُستبدل أي ملف.",
                    "Chosen file already exists; pick a new name so " +
                        "nothing is replaced."
                )
                showMessage(summary!!)
                return@runBusy
            }
            var firstStream = true
            val (written, failed) = exportPages(uri, task) { _, _ ->
                if (!firstStream) {
                    null
                } else {
                    firstStream = false
                    withContext(Dispatchers.IO) {
                        context.contentResolver
                            .openOutputStream(destinationUri, "wt")
                    }
                }
            }
            if (written == 0) {
                // Remove the empty file the picker created.
                runCatching {
                    withContext(NonCancellable + Dispatchers.IO) {
                        DocumentsContract.deleteDocument(
                            context.contentResolver, destinationUri
                        )
                    }
                }
                summary = t(
                    "فشل كتابة الصورة ($failed).",
                    "Failed to write the image ($failed)."
                )
            } else {
                summary = t("حُفظت صورة الصفحة.", "Page image saved.")
            }
            showMessage(summary!!)
        }
    }

    fun runTextExtraction(pages: List<Int>) {
        val uri = sourceUri ?: return
        discardTextResult()
        runBusy(t("جارٍ استخراج النص…", "Extracting text…")) {
            var session: PdfiumDocumentSession? = null
            var tempFile: File? = null
            var keepTemp = false
            try {
                val activeSession = openSession(uri)
                session = activeSession
                val temp = withContext(Dispatchers.IO) {
                    File(
                        context.cacheDir,
                        "wathiq-text-${UUID.randomUUID()}.txt"
                    ).apply { createNewFile() }
                }
                tempFile = temp
                textTempHolder.value = temp
                val preview = StringBuilder()
                var totalChars = 0L
                var blankPages = 0
                progressTotal = pages.size
                progressDone = 0
                withContext(Dispatchers.IO) {
                    BufferedWriter(
                        OutputStreamWriter(
                            FileOutputStream(temp), Charsets.UTF_8
                        )
                    ).use { writer ->
                        // UTF-8 BOM so Arabic text opens correctly
                        // in editors that would otherwise guess a
                        // legacy encoding (e.g. older Windows apps).
                        writer.write(0xFEFF)
                        for ((index, page) in pages.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            progressDetail = t(
                                "صفحة ${page + 1} من $pageCount",
                                "Page ${page + 1} of $pageCount"
                            )
                            val chars = activeSession.extractTextChars(page)
                            currentCoroutineContext().ensureActive()
                            val glyphs = chars.map { ch ->
                                TextGlyph(
                                    unicode = ch.unicode,
                                    left = ch.left.toDouble(),
                                    top = ch.top.toDouble(),
                                    right = ch.right.toDouble(),
                                    bottom = ch.bottom.toDouble()
                                )
                            }
                            val text = glyphsToReadingOrderText(glyphs)
                            if (text.isBlank()) blankPages++
                            val chunk = buildString {
                                if (index > 0) append("\n\n")
                                if (pages.size > 1) {
                                    append(
                                        if (isArabic) {
                                            "--- صفحة ${page + 1} ---\n"
                                        } else {
                                            "--- Page ${page + 1} ---\n"
                                        }
                                    )
                                }
                                append(text)
                            }
                            writer.write(chunk)
                            totalChars += text.length
                            if (preview.length < CVT_TEXT_PREVIEW_CHARS) {
                                preview.append(
                                    chunk.take(
                                        CVT_TEXT_PREVIEW_CHARS - preview.length
                                    )
                                )
                            }
                            progressDone = index + 1
                        }
                        writer.flush()
                    }
                }
                textResult = TextResult(
                    tempFile = temp,
                    preview = preview.toString(),
                    totalChars = totalChars,
                    pages = pages.size,
                    blankPages = blankPages
                )
                keepTemp = true
                summary = if (totalChars == 0L) {
                    t(
                        "لم يُعثر على نص: قد يكون المستند ممسوحاً " +
                            "ضوئياً بلا طبقة نص.",
                        "No text found: the document may be a scan " +
                            "without a text layer."
                    )
                } else {
                    t(
                        "استُخرج نص ${pages.size} صفحة " +
                            "($totalChars حرف). راجع المعاينة ثم احفظ.",
                        "Extracted text from ${pages.size} pages " +
                            "($totalChars chars). Review the preview, " +
                            "then save."
                    )
                }
            } finally {
                withContext(NonCancellable) {
                    session?.let { runCatching { it.closeAndAwait() } }
                    if (!keepTemp) {
                        tempFile?.let { runCatching { it.delete() } }
                        if (textTempHolder.value == tempFile) {
                            textTempHolder.value = null
                        }
                    }
                }
            }
        }
    }

    fun saveTextTo(destinationUri: Uri) {
        val current = textResult ?: return
        runBusy(t("جارٍ حفظ النص…", "Saving text…")) {
            val existingSize = withContext(Dispatchers.IO) {
                queryNameAndSize(destinationUri).second
            }
            if (existingSize != null && existingSize > 0L) {
                summary = t(
                    "الملف المختار موجود مسبقاً؛ اختر اسماً جديداً حتى " +
                        "لا يُستبدل أي ملف.",
                    "Chosen file already exists; pick a new name so " +
                        "nothing is replaced."
                )
                showMessage(summary!!)
                return@runBusy
            }
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver
                        .openOutputStream(destinationUri, "wt")
                        ?: throw IOException("Destination unavailable")
                    output.use { out ->
                        FileInputStream(current.tempFile).use { input ->
                            input.copyTo(out, bufferSize = 64 * 1024)
                        }
                        out.flush()
                    }
                }
            } catch (e: Exception) {
                runCatching {
                    withContext(NonCancellable + Dispatchers.IO) {
                        DocumentsContract.deleteDocument(
                            context.contentResolver, destinationUri
                        )
                    }
                }
                throw e
            }
            summary = t("حُفظ ملف النص.", "Text file saved.")
            showMessage(summary!!)
            discardTextResult()
        }
    }

    fun runExtractedImages(treeUri: Uri) {
        val uri = sourceUri ?: return
        runBusy(
            t("جارٍ استخراج الصور…", "Extracting images…")
        ) {
            var session: PdfiumDocumentSession? = null
            var original = 0
            var converted = 0
            var skipped = 0
            var processed = 0
            try {
                val activeSession = openSession(uri)
                session = activeSession
                val totalPages = activeSession.pageCount
                progressTotal = totalPages
                progressDone = 0
                for (page in 0 until totalPages) {
                    currentCoroutineContext().ensureActive()
                    val images = activeSession.pageImages(page)
                    for ((imageIndex, info) in images.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        processed++
                        progressDetail = t(
                            "صفحة ${page + 1} / $totalPages — " +
                                "صور مفحوصة: $processed",
                            "Page ${page + 1} / $totalPages — " +
                                "images checked: $processed"
                        )
                        val pageNumber = (page + 1).toString()
                            .padStart(
                                totalPages.toString().length
                                    .coerceAtLeast(1), '0'
                            )
                        val imageNumber = (imageIndex + 1).toString()
                            .padStart(2, '0')
                        val stem = if (isArabic) {
                            "${baseName()}-صفحة-$pageNumber" +
                                "-صورة-$imageNumber"
                        } else {
                            "${baseName()}-page-$pageNumber" +
                                "-image-$imageNumber"
                        }
                        try {
                            if (info.filter == PdfiumImageFilter.DCT) {
                                val raw = activeSession.imageRawData(
                                    page, info.objectIndex
                                )
                                currentCoroutineContext().ensureActive()
                                if (raw.isEmpty()) {
                                    skipped++
                                    continue
                                }
                                val stream = createInTree(
                                    treeUri, "image/jpeg", "$stem.jpg"
                                ) ?: throw IOException(
                                    "Destination unavailable"
                                )
                                withContext(Dispatchers.IO) {
                                    stream.use { out ->
                                        out.write(raw)
                                        out.flush()
                                    }
                                }
                                original++
                            } else {
                                val pixelCount = info.widthPx.toLong() *
                                    info.heightPx.toLong()
                                if (pixelCount > CVT_MAX_IMAGE_PIXELS) {
                                    skipped++
                                    continue
                                }
                                val pixels = activeSession.imagePixels(
                                    page, info.objectIndex
                                )
                                currentCoroutineContext().ensureActive()
                                val bitmap = Bitmap.createBitmap(
                                    pixels.argbPixels, pixels.widthPx,
                                    pixels.heightPx,
                                    Bitmap.Config.ARGB_8888
                                )
                                try {
                                    val stream = createInTree(
                                        treeUri, "image/png", "$stem.png"
                                    ) ?: throw IOException(
                                        "Destination unavailable"
                                    )
                                    val encoded = withContext(
                                        Dispatchers.IO
                                    ) {
                                        stream.use { out ->
                                            val ok = bitmap.compress(
                                                Bitmap.CompressFormat.PNG,
                                                100, out
                                            )
                                            out.flush()
                                            ok
                                        }
                                    }
                                    if (!encoded) {
                                        throw IOException("PNG failed")
                                    }
                                    converted++
                                } finally {
                                    bitmap.recycle()
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            skipped++
                        }
                    }
                    progressDone = page + 1
                }
            } finally {
                withContext(NonCancellable) {
                    session?.let { runCatching { it.closeAndAwait() } }
                }
            }
            summary = t(
                "صور أصلية (JPEG كما هي): $original — " +
                    "صور محوّلة إلى PNG: $converted — متخطاة: $skipped.",
                "Original images (JPEG as stored): $original — " +
                    "converted to PNG: $converted — skipped: $skipped."
            )
            showMessage(summary!!)
        }
    }

    val treeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val task = pendingTreeTask
        pendingTreeTask = null
        if (treeUri != null && task != null) {
            when (task) {
                is TreeTask.Pages -> runPagesToTree(treeUri, task.task)
                TreeTask.ExtractedImages -> runExtractedImages(treeUri)
            }
        }
    }

    val createPngLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val task = pendingSingleTask
        pendingSingleTask = null
        if (uri != null && task != null) runPagesToFile(uri, task)
    }
    val createJpegLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg")
    ) { uri ->
        val task = pendingSingleTask
        pendingSingleTask = null
        if (uri != null && task != null) runPagesToFile(uri, task)
    }
    val createTextLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            if (textResult != null) {
                saveTextTo(uri)
            } else {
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
    }

    DisposableEffect(Unit) {
        onDispose {
            jobHolder.value?.cancel()
            textTempHolder.value?.let { file ->
                Thread { runCatching { file.delete() } }.start()
            }
            textTempHolder.value = null
        }
    }

    val layoutDirection =
        if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    androidx.compose.runtime.CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                ToolTopBar(
                    title = t("تحويل PDF", "Convert PDF"),
                    icon = Icons.Filled.SwapHoriz,
                    onNavigateBack = onNavigateBack,
                    backContentDescription = t("رجوع", "Back")
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Spacer(Modifier.height(4.dp))
                ToolIntroCard(
                    icon = Icons.Filled.SwapHoriz,
                    text = t(
                        "حوّل صفحات PDF إلى صور، أو استخرج نصه، أو " +
                            "استخرج الصور المضمّنة فيه. الملف الأصلي " +
                            "لا يُعدَّل أبداً.",
                        "Convert PDF pages to images, extract its " +
                            "text, or extract its embedded images. " +
                            "The original is never modified."
                    )
                )

                Button(
                    onClick = {
                        pickLauncher.launch(arrayOf("application/pdf"))
                    },
                    enabled = !opening && !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    if (opening) {
                        CircularProgressIndicator(Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Filled.FileOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (sourceUri == null) {
                            t("اختيار ملف PDF", "Choose a PDF file")
                        } else {
                            t("اختيار ملف آخر", "Choose another file")
                        }
                    )
                }

                if (sourceUri != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp, MaterialTheme.colorScheme.outlineVariant
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor =
                                MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                sourceName,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                t(
                                    "الصفحات: $pageCount",
                                    "Pages: $pageCount"
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    Text(
                        t("نوع التحويل", "Conversion type"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = mode == ConvertMode.PAGES,
                                onClick = { mode = ConvertMode.PAGES },
                                enabled = !busy,
                                label = {
                                    Text(
                                        t(
                                            "صفحات إلى صور",
                                            "Pages to images"
                                        )
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Image,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            )
                        }
                        item {
                            FilterChip(
                                selected = mode == ConvertMode.TEXT,
                                onClick = {
                                    mode = ConvertMode.TEXT
                                    if (pageScope == ConvertScope.SINGLE) {
                                        pageScope = ConvertScope.ALL
                                    }
                                },
                                enabled = !busy,
                                label = {
                                    Text(t("نص TXT", "Text TXT"))
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.TextSnippet,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            )
                        }
                        item {
                            FilterChip(
                                selected =
                                    mode == ConvertMode.EXTRACTED_IMAGES,
                                onClick = {
                                    mode = ConvertMode.EXTRACTED_IMAGES
                                },
                                enabled = !busy,
                                label = {
                                    Text(
                                        t(
                                            "صور مستخرجة",
                                            "Extracted images"
                                        )
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.PhotoLibrary,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            )
                        }
                    }

                    when (mode) {
                        ConvertMode.PAGES -> {
                            ScopeSelector(
                                isArabic = isArabic,
                                scope = pageScope,
                                allowSingle = true,
                                singlePageText = singlePageText,
                                rangeText = rangeText,
                                pageCount = pageCount,
                                enabled = !busy,
                                onScopeChange = { pageScope = it },
                                onSingleChange = { singlePageText = it },
                                onRangeChange = { rangeText = it }
                            )
                            Text(
                                t("الصيغة", "Format"),
                                style = MaterialTheme.typography.titleSmall
                            )
                            LazyRow(
                                horizontalArrangement =
                                    Arrangement.spacedBy(8.dp)
                            ) {
                                items(ConvertImageFormat.entries) { format ->
                                    FilterChip(
                                        selected = imageFormat == format,
                                        onClick = { imageFormat = format },
                                        enabled = !busy,
                                        label = { Text(format.name) }
                                    )
                                }
                            }
                            Text(
                                t(
                                    "الدقة (dpi) — تُحدّ الصورة عند " +
                                        "4096 بكسل للضلع و9 ميغابكسل",
                                    "Resolution (dpi) — capped at " +
                                        "4096 px per side and 9 MP"
                                ),
                                style = MaterialTheme.typography.titleSmall
                            )
                            LazyRow(
                                horizontalArrangement =
                                    Arrangement.spacedBy(8.dp)
                            ) {
                                items(listOf(72, 150, 200, 300)) { value ->
                                    FilterChip(
                                        selected = dpi == value,
                                        onClick = { dpi = value },
                                        enabled = !busy,
                                        label = { Text("$value") }
                                    )
                                }
                            }
                            if (imageFormat == ConvertImageFormat.JPEG) {
                                Text(
                                    t("جودة JPEG", "JPEG quality"),
                                    style =
                                        MaterialTheme.typography.titleSmall
                                )
                                LazyRow(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp)
                                ) {
                                    items(listOf(70, 85, 95)) { value ->
                                        FilterChip(
                                            selected =
                                                jpegQuality == value,
                                            onClick = {
                                                jpegQuality = value
                                            },
                                            enabled = !busy,
                                            label = { Text("$value") }
                                        )
                                    }
                                }
                            }
                            Row(
                                horizontalArrangement =
                                    Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = {
                                        val pages = resolvePages()
                                        if (pages.isNullOrEmpty()) {
                                            invalidSelection()
                                        } else {
                                            pendingTreeTask = TreeTask.Pages(
                                                PageExportTask(
                                                    pages, imageFormat,
                                                    dpi, jpegQuality
                                                )
                                            )
                                            treeLauncher.launch(null)
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Filled.FolderOpen,
                                        contentDescription = null
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        t(
                                            "حفظ في مجلد",
                                            "Save to folder"
                                        )
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val pages = resolvePages()
                                        if (pages.isNullOrEmpty()) {
                                            invalidSelection()
                                        } else if (pages.size != 1) {
                                            showMessage(
                                                t(
                                                    "الحفظ كملف واحد لصفحة " +
                                                        "واحدة فقط؛ اختر " +
                                                        "مجلداً لعدة صفحات",
                                                    "Single-file save is " +
                                                        "for one page; " +
                                                        "choose a folder " +
                                                        "for several"
                                                )
                                            )
                                        } else {
                                            val task = PageExportTask(
                                                pages, imageFormat,
                                                dpi, jpegQuality
                                            )
                                            pendingSingleTask = task
                                            val name = pageFileName(
                                                pages.first(), imageFormat
                                            )
                                            if (imageFormat ==
                                                ConvertImageFormat.PNG
                                            ) {
                                                createPngLauncher.launch(name)
                                            } else {
                                                createJpegLauncher.launch(name)
                                            }
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Filled.Save,
                                        contentDescription = null
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        t(
                                            "حفظ كملف واحد",
                                            "Save as one file"
                                        )
                                    )
                                }
                            }
                        }

                        ConvertMode.TEXT -> {
                            ScopeSelector(
                                isArabic = isArabic,
                                scope = pageScope,
                                allowSingle = false,
                                singlePageText = singlePageText,
                                rangeText = rangeText,
                                pageCount = pageCount,
                                enabled = !busy,
                                onScopeChange = { pageScope = it },
                                onSingleChange = { singlePageText = it },
                                onRangeChange = { rangeText = it }
                            )
                            Text(
                                t(
                                    "تنبيه: المستند الممسوح ضوئياً بلا " +
                                        "طبقة نص يعطي نصاً فارغاً؛ لا " +
                                        "توجد قراءة OCR هنا.",
                                    "Note: a scanned document without a " +
                                        "text layer yields empty text; " +
                                        "there is no OCR here."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = {
                                    val pages = resolvePages()
                                    if (pages.isNullOrEmpty()) {
                                        invalidSelection()
                                    } else {
                                        runTextExtraction(pages)
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.TextSnippet,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    t(
                                        "استخراج النص ومعاينته",
                                        "Extract and preview text"
                                    )
                                )
                            }
                            textResult?.let { current ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Column(
                                        Modifier.padding(14.dp),
                                        verticalArrangement =
                                            Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            t(
                                                "معاينة النص (أول " +
                                                    "$CVT_TEXT_PREVIEW_CHARS " +
                                                    "حرف)",
                                                "Text preview (first " +
                                                    "$CVT_TEXT_PREVIEW_CHARS " +
                                                    "chars)"
                                            ),
                                            style = MaterialTheme
                                                .typography.titleSmall
                                        )
                                        if (current.totalChars == 0L) {
                                            Text(
                                                t(
                                                    "النص فارغ: لا طبقة نص " +
                                                        "في الصفحات المحددة.",
                                                    "Text is empty: no " +
                                                        "text layer in " +
                                                        "the selected pages."
                                                ),
                                                color = MaterialTheme
                                                    .colorScheme.error
                                            )
                                        } else {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 240.dp)
                                                    .verticalScroll(
                                                        rememberScrollState()
                                                    )
                                            ) {
                                                Text(
                                                    current.preview,
                                                    style = MaterialTheme
                                                        .typography.bodySmall,
                                                    fontFamily =
                                                        FontFamily.Monospace
                                                )
                                            }
                                        }
                                        Text(
                                            t(
                                                "الصفحات: ${current.pages} — " +
                                                    "الأحرف: " +
                                                    "${current.totalChars} — " +
                                                    "صفحات بلا نص: " +
                                                    "${current.blankPages}",
                                                "Pages: ${current.pages} — " +
                                                    "chars: " +
                                                    "${current.totalChars} — " +
                                                    "pages without text: " +
                                                    "${current.blankPages}"
                                            ),
                                            style = MaterialTheme
                                                .typography.bodySmall,
                                            color = MaterialTheme
                                                .colorScheme
                                                .onSurfaceVariant
                                        )
                                        Row(
                                            horizontalArrangement =
                                                Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Button(
                                                onClick = {
                                                    createTextLauncher.launch(
                                                        "${baseName()}-" +
                                                            t("نص", "text") +
                                                            ".txt"
                                                    )
                                                },
                                                enabled = !busy,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(
                                                    t(
                                                        "حفظ TXT",
                                                        "Save TXT"
                                                    )
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    discardTextResult()
                                                },
                                                enabled = !busy,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(
                                                    t("تجاهل", "Discard")
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        ConvertMode.EXTRACTED_IMAGES -> {
                            Text(
                                t(
                                    "تُستخرج صور كل الصفحات إلى مجلد: " +
                                        "صور JPEG الأصلية تُحفظ كما هي " +
                                        "(.jpg)، وغيرها يُحوّل إلى PNG " +
                                        "ويُذكر محوّلاً في الملخص.",
                                    "Images from all pages are " +
                                        "extracted to a folder: original " +
                                        "JPEGs are saved as stored " +
                                        "(.jpg); others are converted " +
                                        "to PNG and reported as " +
                                        "converted in the summary."
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme
                                    .colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    pendingTreeTask =
                                        TreeTask.ExtractedImages
                                    treeLauncher.launch(null)
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Filled.FolderOpen,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    t(
                                        "اختيار مجلد واستخراج الصور",
                                        "Choose folder and extract"
                                    )
                                )
                            }
                        }
                    }
                }

                summary?.let { text ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp, MaterialTheme.colorScheme.outlineVariant
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor =
                                MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Text(
                            text,
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (busy) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(busyTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (progressTotal > 0) {
                        ToolProgressBar(
                            progress = {
                                progressDone.toFloat() /
                                    progressTotal.toFloat()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("$progressDone / $progressTotal")
                    } else {
                        ToolProgressBar(Modifier.fillMaxWidth())
                    }
                    if (progressDetail.isNotEmpty()) {
                        Text(
                            progressDetail,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { jobHolder.value?.cancel() }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }

    val pwdUri = pendingPasswordUri
    if (pwdUri != null) {
        var input by remember(pwdUri, passwordWrong) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingPasswordUri = null },
            title = {
                Text(
                    t(
                        "المستند محمي بكلمة مرور",
                        "Password-protected document"
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        t(
                            "أدخل كلمة مرور المستند لفتحه. الصور " +
                                "والنص الناتجان غير مشفرين، والملف " +
                                "الأصلي لا يُعدَّل.",
                            "Enter the document password to open it. " +
                                "Output images/text are unencrypted, " +
                                "and the original is not modified."
                        )
                    )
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
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val entered = input
                        input = ""
                        probe(pwdUri, entered)
                    },
                    enabled = input.isNotEmpty() && !opening
                ) { Text(t("فتح", "Open")) }
            },
            dismissButton = {
                TextButton(onClick = { pendingPasswordUri = null }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }
}

@Composable
private fun ScopeSelector(
    isArabic: Boolean,
    scope: ConvertScope,
    allowSingle: Boolean,
    singlePageText: String,
    rangeText: String,
    pageCount: Int,
    enabled: Boolean,
    onScopeChange: (ConvertScope) -> Unit,
    onSingleChange: (String) -> Unit,
    onRangeChange: (String) -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            t("الصفحات", "Pages"),
            style = MaterialTheme.typography.titleSmall
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = scope == ConvertScope.ALL,
                    onClick = { onScopeChange(ConvertScope.ALL) },
                    enabled = enabled,
                    label = {
                        Text(t("الكل ($pageCount)", "All ($pageCount)"))
                    }
                )
            }
            if (allowSingle) {
                item {
                    FilterChip(
                        selected = scope == ConvertScope.SINGLE,
                        onClick = { onScopeChange(ConvertScope.SINGLE) },
                        enabled = enabled,
                        label = { Text(t("صفحة واحدة", "Single page")) }
                    )
                }
            }
            item {
                FilterChip(
                    selected = scope == ConvertScope.RANGE,
                    onClick = { onScopeChange(ConvertScope.RANGE) },
                    enabled = enabled,
                    label = { Text(t("نطاق", "Range")) }
                )
            }
        }
        when (scope) {
            ConvertScope.SINGLE -> OutlinedTextField(
                value = singlePageText,
                onValueChange = onSingleChange,
                label = {
                    Text(t("رقم الصفحة (1-$pageCount)", "Page (1-$pageCount)"))
                },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            )
            ConvertScope.RANGE -> OutlinedTextField(
                value = rangeText,
                onValueChange = onRangeChange,
                label = {
                    Text(
                        t(
                            "نطاق الصفحات مثل 1،3،5-7",
                            "Page range like 1,3,5-7"
                        )
                    )
                },
                placeholder = { Text("1,3,5-7") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            )
            ConvertScope.ALL -> Unit
        }
    }
}

/**
 * Pixel dimensions for rendering [size] at [dpi], preserving aspect
 * ratio and capped at 4096 px per side / 9 MP (same caps as the
 * reader's page export). Never upscales beyond the requested dpi.
 */
private fun cvtRenderDimensions(size: PdfiumPageSize, dpi: Int): Pair<Int, Int> {
    require(size.widthPoints.isFinite() && size.widthPoints > 0f)
    require(size.heightPoints.isFinite() && size.heightPoints > 0f)
    val scale = dpi / 72.0
    var width = (size.widthPoints * scale).roundToInt().coerceAtLeast(1)
    var height = (size.heightPoints * scale).roundToInt().coerceAtLeast(1)
    val dimensionScale = minOf(
        1.0,
        CVT_MAX_DIMENSION_PX.toDouble() / width,
        CVT_MAX_DIMENSION_PX.toDouble() / height
    )
    if (dimensionScale < 1.0) {
        width = (width * dimensionScale).toInt().coerceAtLeast(1)
        height = (height * dimensionScale).toInt().coerceAtLeast(1)
    }
    val pixels = width.toLong() * height.toLong()
    if (pixels > CVT_MAX_PIXELS) {
        val pixelScale = sqrt(CVT_MAX_PIXELS.toDouble() / pixels.toDouble())
        width = (width * pixelScale).toInt().coerceAtLeast(1)
        height = (height * pixelScale).toInt().coerceAtLeast(1)
    }
    return width to height
}
