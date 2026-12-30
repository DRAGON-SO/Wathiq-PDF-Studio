package com.wathiq.pdfstudio.feature.organizer

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.pdfium.PdfiumActorException
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import com.wathiq.pdfstudio.core.pdfium.PdfiumOpenResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure logic lives in CompressConvertLogic.kt (same package):
 * CompressionLevel with maxDpi/jpegQuality, decideImage(...) returning
 * an ImageDecision (shouldReplace=false leaves transparent, small or
 * already low-DPI images untouched), formatBytes and savingPercent.
 */
private class CompressResult(
    val tempFile: File,
    val beforeBytes: Long,
    val afterBytes: Long,
    val replacedImages: Int,
    val skippedImages: Int,
    val thumbnail: Bitmap?
)

/** Skip absurdly large images instead of risking OOM on pixel decode. */
private const val CMP_MAX_IMAGE_PIXELS = 48_000_000L

/**
 * PDF compression by recompressing embedded images in place on a
 * dedicated session: eligible images are downscaled to the level's
 * max DPI and re-encoded as JPEG, and only replaced when the JPEG is
 * actually smaller than the stored raw data. The result is saved to a
 * cache temp file first and previewed (honest before/after sizes,
 * first-page thumbnail, replaced/skipped counts) before the user
 * approves copying it to a SAF destination. The source is never
 * written; an encrypted source stays encrypted in the output and any
 * digital signatures become invalid, as with any re-save.
 */
@Composable
fun CompressScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    ToolTheme {
        CompressScreenContent(language, onNavigateBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompressScreenContent(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    val isArabic = language != AppLanguage.ENGLISH
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var sourceUri by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var sourceSize by remember { mutableStateOf<Long?>(null) }
    var pageCount by remember { mutableStateOf(0) }
    // Kept only in memory so the dedicated compression session (and the
    // preview thumbnail of the still-encrypted output) can reopen the
    // document; never persisted or logged. Each openAsync call gets a
    // fresh ByteArray, which the actor wipes after the attempt.
    var password by remember { mutableStateOf<String?>(null) }
    var level by remember { mutableStateOf(CompressionLevel.MEDIUM) }

    var opening by remember { mutableStateOf(false) }
    var pendingPasswordUri by remember { mutableStateOf<Uri?>(null) }
    var passwordWrong by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var busyTitle by remember { mutableStateOf("") }
    var progressPage by remember { mutableStateOf(0) }
    var progressPagesTotal by remember { mutableStateOf(0) }
    var progressImages by remember { mutableStateOf(0) }
    var progressReplaced by remember { mutableStateOf(0) }
    val jobHolder = remember { mutableStateOf<Job?>(null) }
    val tempHolder = remember { mutableStateOf<File?>(null) }
    var result by remember { mutableStateOf<CompressResult?>(null) }

    fun t(ar: String, en: String) = if (isArabic) ar else en

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun discardResult() {
        val file = tempHolder.value
        tempHolder.value = null
        result = null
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

    /** Probe-open [uri] to learn page count/size; closes the session. */
    fun probe(uri: Uri, enteredPassword: String?) {
        if (opening || busy) return
        opening = true
        scope.launch {
            try {
                val descriptor = withContext(NonCancellable + Dispatchers.IO) {
                    context.contentResolver.openFileDescriptor(uri, "r")
                } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
                val descriptorSize = descriptor.statSize
                when (val opened = PdfiumDocumentSession.openAsync(
                    descriptor, enteredPassword?.toByteArray(Charsets.UTF_8)
                )) {
                    is PdfiumOpenResult.Success -> {
                        val pages = opened.session.pageCount
                        withContext(NonCancellable) {
                            opened.session.closeAndAwait()
                        }
                        val (name, queriedSize) = withContext(Dispatchers.IO) {
                            queryNameAndSize(uri)
                        }
                        discardResult()
                        sourceUri = uri
                        sourceName = name
                        sourceSize = queriedSize
                            ?: descriptorSize.takeIf { it > 0L }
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
        // No persistable grant: sessions hold descriptors only.
        if (uri != null) probe(uri, enteredPassword = null)
    }

    fun startCompression() {
        val uri = sourceUri ?: return
        if (busy || opening) return
        // Re-running replaces any previous preview temp file.
        discardResult()
        busy = true
        busyTitle = t("جارٍ الضغط…", "Compressing…")
        progressPage = 0
        progressPagesTotal = pageCount
        progressImages = 0
        progressReplaced = 0
        jobHolder.value = scope.launch {
            var session: PdfiumDocumentSession? = null
            var tempFile: File? = null
            var keepTemp = false
            try {
                val descriptor = withContext(NonCancellable + Dispatchers.IO) {
                    context.contentResolver.openFileDescriptor(uri, "r")
                } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
                val activeSession = when (
                    val opened = PdfiumDocumentSession.openAsync(
                        descriptor, password?.toByteArray(Charsets.UTF_8)
                    )
                ) {
                    is PdfiumOpenResult.Success -> opened.session
                    is PdfiumOpenResult.Failure ->
                        throw PdfiumActorException(opened.error)
                }
                session = activeSession
                val totalPages = activeSession.pageCount
                progressPagesTotal = totalPages
                var replaced = 0
                var skipped = 0
                var processedImages = 0
                for (page in 0 until totalPages) {
                    currentCoroutineContext().ensureActive()
                    progressPage = page + 1
                    val images = activeSession.pageImages(page)
                    for (info in images) {
                        currentCoroutineContext().ensureActive()
                        processedImages++
                        progressImages = processedImages
                        val decision = decideImage(
                            widthPx = info.widthPx,
                            heightPx = info.heightPx,
                            boundsWidthPoints =
                                info.boundsWidthPoints.toDouble(),
                            boundsHeightPoints =
                                info.boundsHeightPoints.toDouble(),
                            rawBytes = info.rawBytes,
                            hasTransparency = info.hasTransparency,
                            level = level,
                            estimatedJpegBytes = null
                        )
                        val pixelCount =
                            info.widthPx.toLong() * info.heightPx.toLong()
                        if (!decision.shouldReplace ||
                            pixelCount > CMP_MAX_IMAGE_PIXELS ||
                            info.widthPx <= 0 || info.heightPx <= 0
                        ) {
                            skipped++
                            continue
                        }
                        val pixels = activeSession.imagePixels(
                            page, info.objectIndex
                        )
                        currentCoroutineContext().ensureActive()
                        val jpeg = withContext(Dispatchers.Default) {
                            encodeDownscaledJpeg(
                                argbPixels = pixels.argbPixels,
                                widthPx = pixels.widthPx,
                                heightPx = pixels.heightPx,
                                targetWidthPx = decision.targetWidth,
                                targetHeightPx = decision.targetHeight,
                                quality = level.jpegQuality
                            )
                        }
                        currentCoroutineContext().ensureActive()
                        if (jpeg != null &&
                            jpeg.size.toLong() < info.rawBytes &&
                            activeSession.replaceImageWithJpeg(
                                page, info.objectIndex, jpeg
                            )
                        ) {
                            replaced++
                            progressReplaced = replaced
                        } else {
                            skipped++
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                val temp = withContext(Dispatchers.IO) {
                    File(
                        context.cacheDir,
                        "wathiq-compress-${UUID.randomUUID()}.pdf"
                    ).apply { createNewFile() }
                }
                tempFile = temp
                tempHolder.value = temp
                // Ownership of the descriptor transfers to saveCopy; it
                // is always closed by the core, even on failure/cancel.
                val destination = ParcelFileDescriptor.open(
                    temp,
                    ParcelFileDescriptor.MODE_READ_WRITE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                )
                val written = activeSession.saveCopy(destination)
                withContext(NonCancellable) { activeSession.closeAndAwait() }
                session = null
                val afterBytes = if (written > 0L) {
                    written
                } else {
                    withContext(Dispatchers.IO) { temp.length() }
                }
                val thumbnail = renderFirstPageThumbnail(
                    temp, password
                )
                result = CompressResult(
                    tempFile = temp,
                    beforeBytes = sourceSize ?: 0L,
                    afterBytes = afterBytes,
                    replacedImages = replaced,
                    skippedImages = skipped,
                    thumbnail = thumbnail
                )
                keepTemp = true
            } catch (e: CancellationException) {
                showMessage(t("أُلغيت العملية", "Operation cancelled"))
            } catch (e: Exception) {
                showMessage(
                    t("فشل الضغط", "Compression failed") +
                        ": ${(e as? PdfiumActorException)?.error?.name
                            ?: e.javaClass.simpleName}"
                )
            } finally {
                withContext(NonCancellable) {
                    session?.let { runCatching { it.closeAndAwait() } }
                    if (!keepTemp) {
                        tempFile?.let { runCatching { it.delete() } }
                        if (tempHolder.value == tempFile) {
                            tempHolder.value = null
                        }
                    }
                }
                busy = false
                jobHolder.value = null
            }
        }
    }

    fun copyResultTo(destinationUri: Uri) {
        val current = result ?: return
        if (busy) return
        if (destinationUri == sourceUri) {
            showMessage(
                t(
                    "لا يمكن الكتابة فوق الملف المصدر",
                    "Cannot write over the source file"
                )
            )
            return
        }
        busy = true
        busyTitle = t("جارٍ الحفظ…", "Saving…")
        jobHolder.value = scope.launch {
            var createdEmpty = false
            try {
                val existingSize = withContext(Dispatchers.IO) {
                    queryNameAndSize(destinationUri).second
                }
                if (existingSize != null && existingSize > 0L) {
                    // Refuse to replace an existing file (it could be
                    // the source under another URI); leave it untouched.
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
                createdEmpty = true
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
                showMessage(
                    t(
                        "تم حفظ الملف المضغوط",
                        "Compressed file saved"
                    )
                )
                discardResult()
            } catch (e: CancellationException) {
                if (createdEmpty) deleteSafDocument(context, destinationUri)
                showMessage(t("أُلغيت العملية", "Operation cancelled"))
            } catch (e: Exception) {
                if (createdEmpty) deleteSafDocument(context, destinationUri)
                showMessage(
                    t("فشل الحفظ", "Save failed") +
                        ": ${e.javaClass.simpleName}"
                )
            } finally {
                busy = false
                jobHolder.value = null
            }
        }
    }

    val createOutputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            if (result != null) {
                copyResultTo(uri)
            } else {
                // Preview was lost (e.g. rotation in the picker): remove
                // the empty file the picker just created.
                scope.launch { deleteSafDocument(context, uri) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            jobHolder.value?.cancel()
            // The job's finally also deletes the temp file; this covers
            // a finished preview abandoned by leaving the screen.
            tempHolder.value?.let { file ->
                Thread { runCatching { file.delete() } }.start()
            }
            tempHolder.value = null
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
                    title = t("ضغط PDF", "Compress PDF"),
                    icon = Icons.Filled.Compress,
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
                    icon = Icons.Filled.Compress,
                    text = t(
                        "يُضغط الملف بإعادة ترميز الصور المضمّنة الكبيرة " +
                            "فقط. الصور الشفافة أو الصغيرة أو منخفضة " +
                            "الدقة أصلاً تُترك كما هي، وملف بلا صور " +
                            "قابلة للضغط قد لا يقلّ حجمه. الملف الأصلي " +
                            "لا يُعدَّل أبداً.",
                        "Compression re-encodes large embedded images " +
                            "only. Transparent, small or already " +
                            "low-resolution images are left untouched, " +
                            "and a file without compressible images may " +
                            "not shrink. The original is never modified."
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
                                    "الصفحات: $pageCount — الحجم قبل: " +
                                        (sourceSize?.let {
                                            formatBytes(it, isArabic)
                                        } ?: "—"),
                                    "Pages: $pageCount — size before: " +
                                        (sourceSize?.let {
                                            formatBytes(it, isArabic)
                                        } ?: "—")
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (password != null) {
                                Text(
                                    t(
                                        "المستند محمي: سيحتفظ الناتج " +
                                            "بالتشفير نفسه، وستبطل أي " +
                                            "توقيعات رقمية فيه.",
                                        "Protected document: the output " +
                                            "keeps the same encryption, " +
                                            "and any digital signatures " +
                                            "in it become invalid."
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    Text(
                        t("مستوى الضغط", "Compression level"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    for (candidate in CompressionLevel.entries) {
                        LevelRow(
                            candidate = candidate,
                            selected = level == candidate,
                            enabled = !busy,
                            isArabic = isArabic,
                            onSelect = { level = candidate }
                        )
                    }

                    Button(
                        onClick = { startCompression() },
                        enabled = !busy && !opening,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Compress, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(t("بدء الضغط", "Start compression"))
                    }
                }

                result?.let { current ->
                    CompressPreviewCard(
                        current = current,
                        isArabic = isArabic,
                        busy = busy,
                        onApprove = {
                            createOutputLauncher.launch(
                                suggestedOutputName(
                                    sourceName,
                                    t("مضغوط", "compressed")
                                )
                            )
                        },
                        onDiscard = { discardResult() }
                    )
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
                    if (progressPagesTotal > 0) {
                        ToolProgressBar(
                            progress = {
                                progressPage.toFloat() /
                                    progressPagesTotal.toFloat()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            t(
                                "صفحة $progressPage / $progressPagesTotal",
                                "Page $progressPage / $progressPagesTotal"
                            )
                        )
                    } else {
                        ToolProgressBar(Modifier.fillMaxWidth())
                    }
                    Text(
                        t(
                            "الصور المفحوصة: $progressImages — " +
                                "المستبدلة: $progressReplaced",
                            "Images checked: $progressImages — " +
                                "replaced: $progressReplaced"
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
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
                            "أدخل كلمة مرور المستند لفتحه. سيحتفظ " +
                                "الملف المضغوط بالتشفير نفسه، وستبطل " +
                                "أي توقيعات رقمية فيه.",
                            "Enter the document password to open it. " +
                                "The compressed file keeps the same " +
                                "encryption, and any digital signatures " +
                                "in it become invalid."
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
private fun LevelRow(
    candidate: CompressionLevel,
    selected: Boolean,
    enabled: Boolean,
    isArabic: Boolean,
    onSelect: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val title = when (candidate) {
        CompressionLevel.LIGHT -> t("خفيف", "Light")
        CompressionLevel.MEDIUM -> t("متوسط", "Medium")
        CompressionLevel.STRONG -> t("قوي", "Strong")
    }
    val explanation = when (candidate) {
        CompressionLevel.LIGHT -> t(
            "أقل تقليل للحجم وأعلى جودة صورة.",
            "Least size reduction, highest image quality."
        )
        CompressionLevel.MEDIUM -> t(
            "توازن بين الحجم والجودة لمعظم الملفات.",
            "Balance of size and quality for most files."
        )
        CompressionLevel.STRONG -> t(
            "أكبر تقليل للحجم مع فقد أوضح في تفاصيل الصور.",
            "Largest size reduction with visibly softer images."
        )
    }
    Card(
        onClick = onSelect,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.secondary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                onClick = onSelect,
                enabled = enabled
            )
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    explanation + " " + t(
                        "حتى ${candidate.maxDpi} dpi، " +
                            "جودة JPEG ${candidate.jpegQuality}.",
                        "Up to ${candidate.maxDpi} dpi, " +
                            "JPEG quality ${candidate.jpegQuality}."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CompressPreviewCard(
    current: CompressResult,
    isArabic: Boolean,
    busy: Boolean,
    onApprove: () -> Unit,
    onDiscard: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val shrank = current.afterBytes < current.beforeBytes &&
        current.beforeBytes > 0L
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolSectionTitle(
                Icons.Filled.Compress,
                t("معاينة النتيجة", "Result preview")
            )
            current.thumbnail?.let { bitmap ->
                ToolPreviewFrame(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = t(
                            "الصفحة الأولى من الناتج",
                            "First page of the result"
                        ),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                }
            }
            Text(
                t(
                    "قبل: ${formatBytes(current.beforeBytes, isArabic)}" +
                        " — بعد: ${formatBytes(current.afterBytes, isArabic)}",
                    "Before: ${formatBytes(current.beforeBytes, isArabic)}" +
                        " — after: " +
                        formatBytes(current.afterBytes, isArabic)
                ),
                style = MaterialTheme.typography.bodyLarge
            )
            if (shrank) {
                val percent = savingPercent(
                    current.beforeBytes, current.afterBytes
                ).toDouble()
                Text(
                    t(
                        "وفّرت ${"%.1f".format(percent)}٪ من الحجم.",
                        "Saved ${"%.1f".format(percent)}% of the size."
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            } else {
                Text(
                    t(
                        "لم يقلّ الحجم: لم توجد صور قابلة للضغط بما " +
                            "يكفي، أو أعاد الحفظ إضافة ما وُفّر. جرّب " +
                            "مستوى أقوى أو تجاهل النتيجة.",
                        "The size did not shrink: there were not " +
                            "enough compressible images, or re-saving " +
                            "added back what was saved. Try a stronger " +
                            "level or discard the result."
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                t(
                    "صور مستبدلة: ${current.replacedImages} — " +
                        "صور متروكة: ${current.skippedImages}",
                    "Images replaced: ${current.replacedImages} — " +
                        "images left untouched: ${current.skippedImages}"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onApprove,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(t("اعتماد وحفظ", "Approve and save"))
                }
                OutlinedButton(
                    onClick = onDiscard,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(t("تجاهل", "Discard"))
                }
            }
        }
    }
}

/**
 * Bitmap from ARGB pixels, downscaled (never upscaled) to the decided
 * target, encoded as JPEG. Null when encoding fails. Runs on the
 * caller's dispatcher; bitmaps are recycled before returning.
 */
private fun encodeDownscaledJpeg(
    argbPixels: IntArray,
    widthPx: Int,
    heightPx: Int,
    targetWidthPx: Int,
    targetHeightPx: Int,
    quality: Int
): ByteArray? {
    if (widthPx <= 0 || heightPx <= 0) return null
    var bitmap: Bitmap? = null
    var scaled: Bitmap? = null
    return try {
        bitmap = Bitmap.createBitmap(
            argbPixels, widthPx, heightPx, Bitmap.Config.ARGB_8888
        )
        val targetW = targetWidthPx.coerceIn(1, widthPx)
        val targetH = targetHeightPx.coerceIn(1, heightPx)
        val toEncode = if (targetW < widthPx || targetH < heightPx) {
            scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            scaled
        } else {
            bitmap
        }
        val stream = ByteArrayOutputStream()
        if (toEncode.compress(
                Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), stream
            )
        ) {
            stream.toByteArray()
        } else {
            null
        }
    } catch (e: Exception) {
        null
    } finally {
        if (scaled != null && scaled !== bitmap) scaled.recycle()
        bitmap?.recycle()
    }
}

/** First-page thumbnail of the compressed temp file, or null. */
private suspend fun renderFirstPageThumbnail(
    tempFile: File,
    password: String?
): Bitmap? {
    var session: PdfiumDocumentSession? = null
    return try {
        val descriptor = withContext(NonCancellable + Dispatchers.IO) {
            ParcelFileDescriptor.open(
                tempFile, ParcelFileDescriptor.MODE_READ_ONLY
            )
        }
        val activeSession = when (
            val opened = PdfiumDocumentSession.openAsync(
                descriptor, password?.toByteArray(Charsets.UTF_8)
            )
        ) {
            is PdfiumOpenResult.Success -> opened.session
            is PdfiumOpenResult.Failure -> return null
        }
        session = activeSession
        if (activeSession.pageCount <= 0) return null
        val size = activeSession.pageSize(0)
        val width = 360
        val height = (width * size.heightPoints / size.widthPoints)
            .roundToInt().coerceIn(40, 720)
        val rendered = activeSession.renderPage(0, width, height)
        Bitmap.createBitmap(
            rendered.argbPixels, width, height, Bitmap.Config.ARGB_8888
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    } finally {
        withContext(NonCancellable) {
            session?.let { runCatching { it.closeAndAwait() } }
        }
    }
}

private suspend fun deleteSafDocument(
    context: android.content.Context,
    uri: Uri
) {
    runCatching {
        withContext(NonCancellable + Dispatchers.IO) {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        }
    }
}
