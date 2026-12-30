package com.wathiq.pdfstudio.feature.organizer

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PictureAsPdf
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.googlecode.tesseract.android.TessBaseAPI
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.pdfium.PdfiumActorException
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import com.wathiq.pdfstudio.core.pdfium.PdfiumOpenResult
import com.wathiq.pdfstudio.core.pdfium.PdfiumTextLayerItem
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * OCR tool: renders selected pages at 300 dpi through the PDFium actor
 * (one page at a time, dimension-capped), recognises them on-device
 * with Tesseract (Arabic / English / mixed / auto-detected), shows the
 * extracted text in reading order with copy support, and can write a
 * NEW searchable PDF by adding an invisible text layer
 * ([PdfiumDocumentSession.addTextLayer]) and saving a copy to a SAF
 * destination. The source file is never modified; an encrypted source
 * keeps its encryption in the copy and digital signatures in it become
 * invalid, as with any re-save.
 *
 * Language data (ara from tessdata_best, eng from tessdata_fast) and
 * the Noto Naskh Arabic font ship as assets; see assets/licenses/.
 * Reading-order grouping and script detection come from
 * OcrTranslateLogic.kt ([groupOcrWords], [detectScriptRatio],
 * [shapeArabicForDisplay]). Display/copy text stays in logical order
 * (Compose shapes Arabic itself); text-layer items are converted to
 * visual order with [shapeArabicForDisplay], which the PDFium layer
 * contract requires so Arabic extracts/searches back in logical
 * order.
 */

private enum class OcrLanguageChoice { AUTO, ARABIC, ENGLISH, MIXED }

internal enum class OcrScope { SINGLE, RANGE, ALL }

/** Bundled traineddata sizes, verified after copying out of assets. */
internal const val OCR_ARA_TRAINEDDATA_BYTES = 12_603_724L
internal const val OCR_ENG_TRAINEDDATA_BYTES = 4_113_088L

/** Render target and safety caps (a 300 dpi A4 page is ~8.7 MP). */
internal const val OCR_TARGET_DPI = 300
internal const val OCR_MAX_RENDER_PIXELS = 12_000_000L
internal const val OCR_MAX_RENDER_DIMENSION = 5_000

/** Items per addTextLayer call (the core caps one call at 10,000). */
internal const val OCR_TEXT_LAYER_CHUNK_ITEMS = 8_000

internal data class OcrRenderSize(
    val widthPx: Int,
    val heightPx: Int,
    val effectiveDpi: Int
)

/**
 * Pixel size for rendering a page of [pageWidthPoints] x
 * [pageHeightPoints] at [targetDpi], scaled down proportionally when
 * the pixel/dimension caps would be exceeded. Never below 1 px.
 */
internal fun ocrRenderSize(
    pageWidthPoints: Float,
    pageHeightPoints: Float,
    targetDpi: Int = OCR_TARGET_DPI,
    maxPixels: Long = OCR_MAX_RENDER_PIXELS,
    maxDimension: Int = OCR_MAX_RENDER_DIMENSION
): OcrRenderSize {
    val safeWidth = pageWidthPoints.coerceAtLeast(1f)
    val safeHeight = pageHeightPoints.coerceAtLeast(1f)
    var scale = targetDpi / 72.0
    val rawWidth = safeWidth * scale
    val rawHeight = safeHeight * scale
    val pixelScale = if (rawWidth * rawHeight > maxPixels) {
        kotlin.math.sqrt(maxPixels / (rawWidth * rawHeight))
    } else {
        1.0
    }
    val dimensionScale = min(
        1.0,
        min(maxDimension / rawWidth, maxDimension / rawHeight)
    )
    scale *= min(pixelScale, dimensionScale)
    return OcrRenderSize(
        widthPx = (safeWidth * scale).roundToInt().coerceAtLeast(1),
        heightPx = (safeHeight * scale).roundToInt().coerceAtLeast(1),
        effectiveDpi = (scale * 72.0).roundToInt().coerceAtLeast(1)
    )
}

/**
 * 0-based pages for the chosen scope, or null when the entered page /
 * range text is invalid for [pageCount]. Reuses [parsePageRange]
 * (Arabic-Indic digits accepted).
 */
internal fun ocrPagesForScope(
    scope: OcrScope,
    singlePageText: String,
    rangeText: String,
    pageCount: Int
): List<Int>? {
    if (pageCount <= 0) return null
    return when (scope) {
        OcrScope.ALL -> (0 until pageCount).toList()
        OcrScope.SINGLE -> parsePageRange(singlePageText, pageCount)
            ?.let { range ->
                // A single-page entry must name exactly one page.
                if (range.first == range.last) listOf(range.first) else null
            }
        OcrScope.RANGE -> parsePageRange(rangeText, pageCount)?.toList()
    }
}

/**
 * Auto language choice: the higher mean confidence wins; an exact tie
 * goes to the text with more letters in its own script, then Arabic.
 * Returns the Tesseract language code, "ara" or "eng".
 */
internal fun chooseAutoOcrLanguage(
    arabicConfidence: Int,
    arabicText: String,
    englishConfidence: Int,
    englishText: String
): String {
    if (arabicConfidence != englishConfidence) {
        return if (arabicConfidence > englishConfidence) "ara" else "eng"
    }
    val arabicLetters = detectScriptRatio(arabicText).first *
        arabicText.count { it.isLetter() }
    val englishLetters = detectScriptRatio(englishText).second *
        englishText.count { it.isLetter() }
    return if (englishLetters > arabicLetters) "eng" else "ara"
}

/**
 * Converts an OCR box in image pixels (top-left origin) to PDF points
 * (bottom-left origin), clamped to the page. Returns
 * [left, bottom, right, top, fontSizePoints], or null for a
 * degenerate box. Font size is estimated from the box height.
 */
internal fun ocrBoxToPdfPoints(
    leftPx: Float,
    topPx: Float,
    rightPx: Float,
    bottomPx: Float,
    renderWidthPx: Int,
    renderHeightPx: Int,
    pageWidthPoints: Float,
    pageHeightPoints: Float
): FloatArray? {
    if (renderWidthPx <= 0 || renderHeightPx <= 0) return null
    if (pageWidthPoints <= 0f || pageHeightPoints <= 0f) return null
    val scaleX = pageWidthPoints / renderWidthPx
    val scaleY = pageHeightPoints / renderHeightPx
    val left = (leftPx * scaleX).coerceIn(0f, pageWidthPoints)
    val right = (rightPx * scaleX).coerceIn(0f, pageWidthPoints)
    val top = (pageHeightPoints - topPx * scaleY)
        .coerceIn(0f, pageHeightPoints)
    val bottom = (pageHeightPoints - bottomPx * scaleY)
        .coerceIn(0f, pageHeightPoints)
    if (right - left < 0.5f || top - bottom < 0.5f) return null
    val fontSize = ((top - bottom) * 0.8f).coerceIn(3f, 200f)
    return floatArrayOf(left, bottom, right, top, fontSize)
}

/**
 * Joins reading-order lines into display text, inserting a blank line
 * where the vertical gap suggests a paragraph break.
 */
internal fun ocrDisplayText(lines: List<OcrLine>): String {
    if (lines.isEmpty()) return ""
    val out = StringBuilder()
    var previous: OcrLine? = null
    for (line in lines) {
        val prev = previous
        if (prev != null) {
            val prevHeight = (prev.bottom - prev.top).coerceAtLeast(1f)
            val gap = line.top - prev.bottom
            out.append(if (gap > prevHeight * 0.9f) "\n\n" else "\n")
        }
        out.append(line.text.trim())
        previous = line
    }
    return out.toString()
}

/**
 * Makes OCR text safe for one text-layer item: drops NUL/control
 * characters and unpaired surrogates (both rejected by the core),
 * collapses whitespace and trims. Empty result means skip the item.
 */
internal fun ocrCleanLayerText(text: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        when {
            ch.isHighSurrogate() -> {
                if (i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                    out.append(ch).append(text[i + 1])
                    i++
                }
            }
            ch.isLowSurrogate() -> Unit // unpaired: drop
            ch.code < 0x20 || ch.code == 0x7F -> out.append(' ')
            else -> out.append(ch)
        }
        i++
    }
    return out.toString().replace(Regex("\\s+"), " ").trim()
}

/** Raw recognition output for one rendered page. */
private class OcrPageRaw(
    val text: String,
    val meanConfidence: Int,
    val words: List<OcrWordBox>,
    /** Line boxes, only filled when no word boxes were available. */
    val fallbackLines: List<OcrLine>
)

/** One finished page: display text plus everything the text layer needs. */
private class OcrPageResult(
    val pageIndex: Int,
    val displayText: String,
    val meanConfidence: Int,
    val words: List<OcrWordBox>,
    val fallbackLines: List<OcrLine>,
    val renderWidthPx: Int,
    val renderHeightPx: Int,
    val pageWidthPoints: Float,
    val pageHeightPoints: Float,
    val effectiveDpi: Int
) {
    val itemCount: Int
        get() = if (words.isNotEmpty()) words.size else fallbackLines.size
}

private class OcrRunResult(
    val pages: List<OcrPageResult>,
    /** Human-readable language actually used, for the summary card. */
    val languageLabel: String,
    /** Auto-mode explanation (confidences compared), or null. */
    val autoNote: String?
) {
    val fullText: String
        get() = pages.joinToString("\n\n") { page ->
            "— ${page.pageIndex + 1} —\n${page.displayText}"
        }
    val totalItems: Int get() = pages.sumOf { it.itemCount }
    val averageConfidence: Int
        get() = if (pages.isEmpty()) 0
        else pages.sumOf { it.meanConfidence } / pages.size
}

/**
 * Tesseract wrapper confined to one dedicated thread: [TessBaseAPI] is
 * not thread-safe, so init / recognition / recycle all run on
 * [dispatcher]. Language data is copied from assets to
 * filesDir/tessdata on first use and size-verified on every run; a
 * truncated or stale copy is replaced atomically (temp file + rename).
 */
private class OcrEngine(private val context: Context) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wathiq-ocr").apply { isDaemon = true }
    }
    private val dispatcher: CoroutineDispatcher =
        executor.asCoroutineDispatcher()

    // Written only on the engine thread, but read by [requestStop]
    // from the caller's thread, hence @Volatile. [apiLanguage] is
    // confined to the engine thread and needs no such publication.
    @Volatile
    private var api: TessBaseAPI? = null
    private var apiLanguage: String? = null

    /** Best-effort interrupt of a recognition already running. */
    fun requestStop() {
        runCatching { api?.stop() }
    }

    suspend fun ensureLanguageData() {
        withContext(dispatcher) {
            val dir = File(context.filesDir, "tessdata")
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IOException("tessdata directory unavailable")
            }
            ensureTrainedData(dir, "ara", OCR_ARA_TRAINEDDATA_BYTES)
            ensureTrainedData(dir, "eng", OCR_ENG_TRAINEDDATA_BYTES)
        }
    }

    private fun ensureTrainedData(dir: File, language: String, bytes: Long) {
        val target = File(dir, "$language.traineddata")
        if (target.isFile && target.length() == bytes) return
        val temp = File(dir, "$language.traineddata.tmp")
        context.assets.open("tessdata/$language.traineddata").use { input ->
            temp.outputStream().use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
                output.flush()
            }
        }
        if (temp.length() != bytes) {
            runCatching { temp.delete() }
            throw IOException("traineddata size mismatch: $language")
        }
        if (target.exists() && !target.delete()) {
            runCatching { temp.delete() }
            throw IOException("traineddata replace failed: $language")
        }
        if (!temp.renameTo(target)) {
            runCatching { temp.delete() }
            throw IOException("traineddata rename failed: $language")
        }
    }

    /**
     * Recognises [bitmap] with Tesseract [language] ("ara", "eng" or
     * "ara+eng"). The bitmap stays owned by the caller and is only read
     * synchronously on the engine thread.
     */
    suspend fun recognize(bitmap: Bitmap, language: String): OcrPageRaw {
        return withContext(dispatcher) {
            val tess = apiFor(language)
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            tess.setImage(bitmap)
            try {
                val text = tess.getUTF8Text().orEmpty()
                val confidence = tess.meanConfidence()
                val words = extractBoxes(
                    tess, TessBaseAPI.PageIteratorLevel.RIL_WORD
                ).map { (boxText, rect, conf) ->
                    OcrWordBox(
                        text = boxText,
                        left = rect.left.toFloat(),
                        top = rect.top.toFloat(),
                        right = rect.right.toFloat(),
                        bottom = rect.bottom.toFloat(),
                        confidence = conf
                    )
                }
                val fallbackLines = if (words.isEmpty()) {
                    extractBoxes(
                        tess, TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
                    ).map { (boxText, rect, _) ->
                        OcrLine(
                            text = boxText,
                            left = rect.left.toFloat(),
                            top = rect.top.toFloat(),
                            right = rect.right.toFloat(),
                            bottom = rect.bottom.toFloat()
                        )
                    }.sortedBy { it.top }
                } else {
                    emptyList()
                }
                OcrPageRaw(text, confidence, words, fallbackLines)
            } finally {
                runCatching { tess.clear() }
            }
        }
    }

    private data class RawBox(
        val text: String,
        val rect: android.graphics.Rect,
        val confidence: Float
    )

    /** Word/line boxes from the result iterator, empty when unavailable. */
    private fun extractBoxes(tess: TessBaseAPI, level: Int): List<RawBox> {
        val iterator = runCatching { tess.resultIterator }.getOrNull()
            ?: return emptyList()
        val boxes = mutableListOf<RawBox>()
        try {
            iterator.begin()
            do {
                val boxText = iterator.getUTF8Text(level)?.trim().orEmpty()
                val rect = iterator.getBoundingRect(level)
                if (boxText.isNotEmpty() && rect != null &&
                    rect.width() > 0 && rect.height() > 0
                ) {
                    boxes += RawBox(
                        boxText, rect, iterator.confidence(level)
                    )
                }
            } while (iterator.next(level))
        } catch (e: Exception) {
            // Iterator unavailable for this page: caller falls back to
            // line boxes, then to the plain recognised text.
            if (boxes.isEmpty()) return emptyList()
        } finally {
            runCatching { iterator.delete() }
        }
        return boxes
    }

    private fun apiFor(language: String): TessBaseAPI {
        val current = api
        if (current != null && apiLanguage == language) return current
        if (current != null) {
            runCatching { current.recycle() }
            api = null
            apiLanguage = null
        }
        val created = TessBaseAPI()
        val ok = created.init(context.filesDir.absolutePath, language)
        if (!ok) {
            runCatching { created.recycle() }
            throw IOException("Tesseract init failed: $language")
        }
        api = created
        apiLanguage = language
        return created
    }

    /** Recycles Tesseract on its own thread, then stops the thread. */
    suspend fun close() {
        withContext(NonCancellable + dispatcher) {
            api?.let { runCatching { it.recycle() } }
            api = null
            apiLanguage = null
        }
        executor.shutdown()
    }
}

@Composable
fun OcrScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    ToolTheme {
        OcrScreenContent(language, onNavigateBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OcrScreenContent(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    val isArabic = language != AppLanguage.ENGLISH
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var sourceUri by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var pageCount by remember { mutableStateOf(0) }
    // Kept only in memory so dedicated sessions can reopen the document;
    // never persisted or logged. Each openAsync call gets a fresh
    // ByteArray, which the actor wipes after the attempt.
    var password by remember { mutableStateOf<String?>(null) }

    var choice by remember { mutableStateOf(OcrLanguageChoice.AUTO) }
    var ocrScope by remember { mutableStateOf(OcrScope.ALL) }
    var singlePageText by remember { mutableStateOf("1") }
    var rangeText by remember { mutableStateOf("") }

    var opening by remember { mutableStateOf(false) }
    var pendingPasswordUri by remember { mutableStateOf<Uri?>(null) }
    var passwordWrong by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var busyTitle by remember { mutableStateOf("") }
    var progressDone by remember { mutableStateOf(0) }
    var progressTotal by remember { mutableStateOf(0) }
    var progressStage by remember { mutableStateOf("") }
    val jobHolder = remember { mutableStateOf<Job?>(null) }
    val engineHolder = remember { mutableStateOf<OcrEngine?>(null) }
    var result by remember { mutableStateOf<OcrRunResult?>(null) }

    fun t(ar: String, en: String) = if (isArabic) ar else en

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun queryName(uri: Uri): String {
        var name: String? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx =
                        cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx)
                }
            }
        }
        return name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: t("مستند.pdf", "document.pdf")
    }

    fun querySize(uri: Uri): Long? {
        var size: Long? = null
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.SIZE), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        size = cursor.getLong(idx)
                    }
                }
            }
        }
        return size
    }

    /** Probe-open [uri] to learn the page count; closes the session. */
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
                        val name = withContext(Dispatchers.IO) {
                            queryName(uri)
                        }
                        result = null
                        sourceUri = uri
                        sourceName = name
                        pageCount = pages
                        password = enteredPassword
                        pendingPasswordUri = null
                        passwordWrong = false
                        if (pages > 0) rangeText = "1-$pages"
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

    fun languageLabel(code: String): String = when (code) {
        "ara" -> t("العربية", "Arabic")
        "eng" -> t("الإنجليزية", "English")
        else -> t("العربية + الإنجليزية", "Arabic + English")
    }

    fun startOcr() {
        val uri = sourceUri ?: return
        if (busy || opening) return
        val pages = ocrPagesForScope(
            ocrScope, singlePageText, rangeText, pageCount
        )
        if (pages.isNullOrEmpty()) {
            showMessage(
                t(
                    "أدخل رقم صفحة أو نطاقاً صحيحاً ضمن عدد الصفحات",
                    "Enter a valid page or range within the page count"
                )
            )
            return
        }
        result = null
        busy = true
        busyTitle = t("جارٍ التعرف على النص…", "Recognising text…")
        progressDone = 0
        progressTotal = pages.size
        progressStage = t(
            "جارٍ تجهيز بيانات اللغة…", "Preparing language data…"
        )
        jobHolder.value = scope.launch {
            var session: PdfiumDocumentSession? = null
            val engine = OcrEngine(context.applicationContext)
            engineHolder.value = engine
            try {
                engine.ensureLanguageData()
                currentCoroutineContext().ensureActive()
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

                var effectiveLanguage: String? = when (choice) {
                    OcrLanguageChoice.ARABIC -> "ara"
                    OcrLanguageChoice.ENGLISH -> "eng"
                    OcrLanguageChoice.MIXED -> "ara+eng"
                    OcrLanguageChoice.AUTO -> null
                }
                var autoNote: String? = null
                val pageResults = mutableListOf<OcrPageResult>()

                for ((position, pageIndex) in pages.withIndex()) {
                    // Cancellation lands between pages; a recognition
                    // already running is asked to stop via requestStop.
                    currentCoroutineContext().ensureActive()
                    progressStage = t(
                        "صفحة ${pageIndex + 1} (${position + 1} من " +
                            "${pages.size}) — جارٍ التصيير والتعرف…",
                        "Page ${pageIndex + 1} (${position + 1} of " +
                            "${pages.size}) — rendering and recognising…"
                    )
                    val size = activeSession.pageSize(pageIndex)
                    val renderSize = ocrRenderSize(
                        size.widthPoints, size.heightPoints
                    )
                    val rendered = activeSession.renderPage(
                        pageIndex, renderSize.widthPx, renderSize.heightPx
                    )
                    currentCoroutineContext().ensureActive()
                    val bitmap = Bitmap.createBitmap(
                        rendered.argbPixels,
                        renderSize.widthPx,
                        renderSize.heightPx,
                        Bitmap.Config.ARGB_8888
                    )
                    try {
                        val raw: OcrPageRaw
                        val lang = effectiveLanguage
                        if (lang == null) {
                            // Auto: compare Arabic vs English confidence
                            // on the first selected page, reuse the
                            // winning pass for that page, and say so.
                            progressStage = t(
                                "جارٍ اكتشاف اللغة تلقائياً من أول " +
                                    "صفحة مختارة…",
                                "Detecting language from the first " +
                                    "selected page…"
                            )
                            val arabicRaw =
                                engine.recognize(bitmap, "ara")
                            currentCoroutineContext().ensureActive()
                            val englishRaw =
                                engine.recognize(bitmap, "eng")
                            val chosen = chooseAutoOcrLanguage(
                                arabicRaw.meanConfidence, arabicRaw.text,
                                englishRaw.meanConfidence, englishRaw.text
                            )
                            effectiveLanguage = chosen
                            autoNote = t(
                                "اللغة المكتشفة تلقائياً: " +
                                    "${languageLabel(chosen)} (ثقة " +
                                    "العربية ${arabicRaw.meanConfidence}٪، " +
                                    "ثقة الإنجليزية " +
                                    "${englishRaw.meanConfidence}٪ على " +
                                    "أول صفحة مختارة)",
                                "Auto-detected language: " +
                                    "${languageLabel(chosen)} (Arabic " +
                                    "confidence " +
                                    "${arabicRaw.meanConfidence}%, " +
                                    "English confidence " +
                                    "${englishRaw.meanConfidence}% on " +
                                    "the first selected page)"
                            )
                            raw = if (chosen == "ara") {
                                arabicRaw
                            } else {
                                englishRaw
                            }
                        } else {
                            raw = engine.recognize(bitmap, lang)
                        }
                        val displayText = when {
                            raw.words.isNotEmpty() ->
                                ocrDisplayText(groupOcrWords(raw.words))
                            raw.fallbackLines.isNotEmpty() ->
                                ocrDisplayText(raw.fallbackLines)
                            else -> raw.text.trim()
                        }
                        pageResults += OcrPageResult(
                            pageIndex = pageIndex,
                            displayText = displayText,
                            meanConfidence = raw.meanConfidence,
                            words = raw.words,
                            fallbackLines = raw.fallbackLines,
                            renderWidthPx = renderSize.widthPx,
                            renderHeightPx = renderSize.heightPx,
                            pageWidthPoints = size.widthPoints,
                            pageHeightPoints = size.heightPoints,
                            effectiveDpi = renderSize.effectiveDpi
                        )
                    } finally {
                        bitmap.recycle()
                    }
                    progressDone = position + 1
                }

                val finished = OcrRunResult(
                    pages = pageResults,
                    languageLabel = languageLabel(
                        effectiveLanguage ?: "ara"
                    ),
                    autoNote = autoNote
                )
                result = finished
                if (finished.pages.all { it.displayText.isBlank() }) {
                    showMessage(
                        t(
                            "لم يُعثر على نص قابل للتعرف في الصفحات " +
                                "المختارة",
                            "No recognisable text found on the " +
                                "selected pages"
                        )
                    )
                }
            } catch (e: CancellationException) {
                showMessage(t("أُلغيت العملية", "Operation cancelled"))
            } catch (e: Exception) {
                showMessage(
                    t("فشل التعرف على النص", "OCR failed") +
                        ": ${(e as? PdfiumActorException)?.error?.name
                            ?: e.javaClass.simpleName}"
                )
            } finally {
                withContext(NonCancellable) {
                    runCatching { engine.close() }
                    session?.let { runCatching { it.closeAndAwait() } }
                }
                engineHolder.value = null
                busy = false
                jobHolder.value = null
            }
        }
    }

    /**
     * Writes a NEW searchable PDF: reopens the source in a dedicated
     * session, adds the invisible text layer from the OCR boxes, then
     * saves a copy to [destinationUri]. The source is never written,
     * and an existing destination file is never replaced.
     */
    fun createSearchablePdf(destinationUri: Uri) {
        val uri = sourceUri ?: return
        val current = result ?: return
        if (busy) return
        if (destinationUri == uri) {
            showMessage(
                t(
                    "لا يمكن الكتابة فوق الملف المصدر",
                    "Cannot write over the source file"
                )
            )
            return
        }
        if (current.totalItems == 0) {
            showMessage(
                t(
                    "لا توجد صناديق نص لإضافتها؛ جرّب لغة أو صفحات أخرى",
                    "No text boxes to add; try another language or pages"
                )
            )
            return
        }
        busy = true
        busyTitle = t(
            "جارٍ إنشاء PDF قابل للبحث…", "Creating searchable PDF…"
        )
        progressDone = 0
        progressTotal = 0
        progressStage = t(
            "جارٍ إضافة طبقة النص وحفظ نسخة جديدة…",
            "Adding the text layer and saving a new copy…"
        )
        jobHolder.value = scope.launch {
            var session: PdfiumDocumentSession? = null
            var createdEmpty = false
            try {
                val existingSize = withContext(Dispatchers.IO) {
                    querySize(destinationUri)
                }
                if (existingSize != null && existingSize > 0L) {
                    // Refuse to replace an existing file (it could be
                    // the source under another URI); leave it untouched.
                    showMessage(
                        t(
                            "الملف المختار موجود مسبقاً؛ اختر اسماً " +
                                "جديداً حتى لا يُستبدل أي ملف",
                            "Chosen file already exists; pick a new " +
                                "name so nothing is replaced"
                        )
                    )
                    return@launch
                }
                createdEmpty = true

                val items = mutableListOf<PdfiumTextLayerItem>()
                for (page in current.pages) {
                    if (page.words.isNotEmpty()) {
                        for (word in page.words) {
                            val box = ocrBoxToPdfPoints(
                                word.left, word.top, word.right, word.bottom,
                                page.renderWidthPx, page.renderHeightPx,
                                page.pageWidthPoints, page.pageHeightPoints
                            ) ?: continue
                            val cleaned = ocrCleanLayerText(word.text)
                            if (cleaned.isEmpty()) continue
                            items += PdfiumTextLayerItem(
                                pageIndex = page.pageIndex,
                                text = shapeArabicForDisplay(cleaned),
                                left = box[0],
                                bottom = box[1],
                                right = box[2],
                                top = box[3],
                                fontSizePoints = box[4]
                            )
                        }
                    } else {
                        for (line in page.fallbackLines) {
                            val box = ocrBoxToPdfPoints(
                                line.left, line.top, line.right, line.bottom,
                                page.renderWidthPx, page.renderHeightPx,
                                page.pageWidthPoints, page.pageHeightPoints
                            ) ?: continue
                            val cleaned = ocrCleanLayerText(line.text)
                            if (cleaned.isEmpty()) continue
                            items += PdfiumTextLayerItem(
                                pageIndex = page.pageIndex,
                                text = shapeArabicForDisplay(cleaned),
                                left = box[0],
                                bottom = box[1],
                                right = box[2],
                                top = box[3],
                                fontSizePoints = box[4]
                            )
                        }
                    }
                }
                if (items.isEmpty()) {
                    throw IOException("No usable text boxes")
                }

                val fontBytes = withContext(Dispatchers.IO) {
                    context.assets
                        .open("fonts/NotoNaskhArabic-Regular.ttf")
                        .use { it.readBytes() }
                }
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
                currentCoroutineContext().ensureActive()
                // Invisible layer (default argb/coverArgb = 0) over
                // the original page image. Arabic items are already
                // in visual order per the core contract. Chunked to
                // stay under the per-call item cap; if any chunk
                // fails nothing is saved, so no partial file appears.
                var added = 0
                val chunks = items.chunked(OCR_TEXT_LAYER_CHUNK_ITEMS)
                for ((index, chunk) in chunks.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    progressStage = t(
                        "جارٍ إضافة طبقة النص (${index + 1} من " +
                            "${chunks.size})…",
                        "Adding the text layer (${index + 1} of " +
                            "${chunks.size})…"
                    )
                    added += activeSession.addTextLayer(chunk, fontBytes)
                }
                currentCoroutineContext().ensureActive()
                val destination = withContext(NonCancellable + Dispatchers.IO) {
                    context.contentResolver
                        .openFileDescriptor(destinationUri, "wt")
                } ?: throw IOException("Destination unavailable")
                // Ownership transfers to saveCopy; the core always
                // closes the descriptor, even on failure/cancel.
                activeSession.saveCopy(destination)
                showMessage(
                    t(
                        "تم حفظ PDF قابل للبحث ($added عنصر " +
                            "نص). الملف الأصلي لم يتغير.",
                        "Searchable PDF saved ($added text " +
                            "items). The original is unchanged."
                    )
                )
            } catch (e: CancellationException) {
                if (createdEmpty) deleteOcrSafDocument(context, destinationUri)
                showMessage(t("أُلغيت العملية", "Operation cancelled"))
            } catch (e: Exception) {
                if (createdEmpty) deleteOcrSafDocument(context, destinationUri)
                showMessage(
                    t(
                        "فشل إنشاء PDF القابل للبحث",
                        "Creating the searchable PDF failed"
                    ) + ": ${(e as? PdfiumActorException)?.error?.name
                        ?: e.javaClass.simpleName}"
                )
            } finally {
                withContext(NonCancellable) {
                    session?.let { runCatching { it.closeAndAwait() } }
                }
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
                createSearchablePdf(uri)
            } else {
                // Result was lost (e.g. rotation in the picker): remove
                // the empty file the picker just created.
                scope.launch { deleteOcrSafDocument(context, uri) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            engineHolder.value?.requestStop()
            jobHolder.value?.cancel()
        }
    }

    val layoutDirection =
        if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val selectedPages = ocrPagesForScope(
        ocrScope, singlePageText, rangeText, pageCount
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                ToolTopBar(
                    title = t(
                        "التعرف على النص (OCR)",
                        "Text recognition (OCR)"
                    ),
                    icon = Icons.Filled.DocumentScanner,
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
                    icon = Icons.Filled.DocumentScanner,
                    text = t(
                        "يُصيَّر كل صفحة مختارة بدقة 300 نقطة/بوصة " +
                            "ويُتعرف على نصها على الجهاز نفسه دون " +
                            "اتصال. يمكنك نسخ النص المستخرج أو إنشاء " +
                            "نسخة PDF جديدة قابلة للبحث بطبقة نص غير " +
                            "مرئية فوق الصورة الأصلية. الملف الأصلي " +
                            "لا يُعدَّل أبداً.",
                        "Each selected page is rendered at 300 dpi and " +
                            "recognised on-device, offline. Copy the " +
                            "extracted text or create a new searchable " +
                            "PDF with an invisible text layer over the " +
                            "original page image. The original is " +
                            "never modified."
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
                                    "عدد الصفحات: $pageCount",
                                    "Pages: $pageCount"
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (password != null) {
                                Text(
                                    t(
                                        "المستند محمي: ستحتفظ النسخة " +
                                            "القابلة للبحث بالتشفير " +
                                            "نفسه، وستبطل أي توقيعات " +
                                            "رقمية فيها.",
                                        "Protected document: the " +
                                            "searchable copy keeps the " +
                                            "same encryption, and any " +
                                            "digital signatures in it " +
                                            "become invalid."
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    Text(
                        t("لغة النص", "Text language"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    OcrChoiceRow(
                        label = t(
                            "تلقائي (اكتشاف من أول صفحة مختارة)",
                            "Auto (detect from first selected page)"
                        ),
                        selected = choice == OcrLanguageChoice.AUTO,
                        enabled = !busy,
                        onSelect = { choice = OcrLanguageChoice.AUTO }
                    )
                    OcrChoiceRow(
                        label = t("العربية", "Arabic"),
                        selected = choice == OcrLanguageChoice.ARABIC,
                        enabled = !busy,
                        onSelect = { choice = OcrLanguageChoice.ARABIC }
                    )
                    OcrChoiceRow(
                        label = t("الإنجليزية", "English"),
                        selected = choice == OcrLanguageChoice.ENGLISH,
                        enabled = !busy,
                        onSelect = { choice = OcrLanguageChoice.ENGLISH }
                    )
                    OcrChoiceRow(
                        label = t(
                            "مختلط (عربي + إنجليزي)",
                            "Mixed (Arabic + English)"
                        ),
                        selected = choice == OcrLanguageChoice.MIXED,
                        enabled = !busy,
                        onSelect = { choice = OcrLanguageChoice.MIXED }
                    )

                    Text(
                        t("الصفحات", "Pages"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    OcrChoiceRow(
                        label = t("صفحة واحدة", "Single page"),
                        selected = ocrScope == OcrScope.SINGLE,
                        enabled = !busy,
                        onSelect = { ocrScope = OcrScope.SINGLE }
                    )
                    if (ocrScope == OcrScope.SINGLE) {
                        OutlinedTextField(
                            value = singlePageText,
                            onValueChange = { singlePageText = it },
                            label = {
                                Text(
                                    t(
                                        "رقم الصفحة (1–$pageCount)",
                                        "Page number (1–$pageCount)"
                                    )
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number
                            ),
                            isError = selectedPages == null,
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OcrChoiceRow(
                        label = t("نطاق صفحات", "Page range"),
                        selected = ocrScope == OcrScope.RANGE,
                        enabled = !busy,
                        onSelect = { ocrScope = OcrScope.RANGE }
                    )
                    if (ocrScope == OcrScope.RANGE) {
                        OutlinedTextField(
                            value = rangeText,
                            onValueChange = { rangeText = it },
                            label = {
                                Text(
                                    t(
                                        "النطاق مثل 2-5",
                                        "Range, e.g. 2-5"
                                    )
                                )
                            },
                            placeholder = { Text("2-5") },
                            isError = selectedPages == null,
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OcrChoiceRow(
                        label = t(
                            "كل الصفحات ($pageCount)",
                            "All pages ($pageCount)"
                        ),
                        selected = ocrScope == OcrScope.ALL,
                        enabled = !busy,
                        onSelect = { ocrScope = OcrScope.ALL }
                    )
                    if (selectedPages != null) {
                        Text(
                            t(
                                "سيُعالج ${selectedPages.size} صفحة. " +
                                    "التعرف قد يستغرق وقتاً في " +
                                    "المستندات الطويلة.",
                                "${selectedPages.size} page(s) will be " +
                                    "processed. Recognition can take a " +
                                    "while on long documents."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color =
                                MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { startOcr() },
                        enabled = !busy && !opening &&
                            !selectedPages.isNullOrEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Filled.DocumentScanner,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(t("بدء التعرف", "Start recognition"))
                    }
                }

                result?.let { current ->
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
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                t("النص المستخرج", "Extracted text"),
                                style = MaterialTheme.typography.titleMedium
                            )
                            val (arabicRatio, _) = detectScriptRatio(
                                current.fullText
                            )
                            Text(
                                t(
                                    "اللغة المستخدمة: " +
                                        "${current.languageLabel} — " +
                                        "الصفحات: " +
                                        "${current.pages.size} — متوسط " +
                                        "الثقة: " +
                                        "${current.averageConfidence}٪ — " +
                                        "عناصر النص: " +
                                        "${current.totalItems} — نسبة " +
                                        "الحروف العربية: " +
                                        "${(arabicRatio * 100).roundToInt()}٪",
                                    "Language used: " +
                                        "${current.languageLabel} — " +
                                        "pages: ${current.pages.size} — " +
                                        "average confidence: " +
                                        "${current.averageConfidence}% — " +
                                        "text items: " +
                                        "${current.totalItems} — Arabic " +
                                        "letters: " +
                                        "${(arabicRatio * 100).roundToInt()}%"
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                            current.autoNote?.let { note ->
                                Text(
                                    note,
                                    style =
                                        MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                )
                            }
                            val reducedDpi = current.pages
                                .minOfOrNull { it.effectiveDpi }
                            if (reducedDpi != null &&
                                reducedDpi < OCR_TARGET_DPI
                            ) {
                                Text(
                                    t(
                                        "خُفّضت دقة تصيير بعض الصفحات " +
                                            "الكبيرة إلى $reducedDpi " +
                                            "نقطة/بوصة حفاظاً على " +
                                            "الذاكرة.",
                                        "Some large pages were rendered " +
                                            "at $reducedDpi dpi instead " +
                                            "of $OCR_TARGET_DPI to " +
                                            "protect memory."
                                    ),
                                    style =
                                        MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                )
                            }
                            if (current.averageConfidence in 1..39) {
                                Text(
                                    t(
                                        "الثقة منخفضة: قد يحتوي النص " +
                                            "على أخطاء كثيرة. جرّب لغة " +
                                            "أخرى أو نسخة أوضح من " +
                                            "المستند.",
                                        "Low confidence: the text may " +
                                            "contain many errors. Try " +
                                            "another language or a " +
                                            "clearer copy."
                                    ),
                                    style =
                                        MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(
                                    AnnotatedString(current.fullText)
                                )
                                showMessage(
                                    t(
                                        "نُسخ النص المستخرج",
                                        "Extracted text copied"
                                    )
                                )
                            },
                            enabled = !busy &&
                                current.fullText.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(t("نسخ النص", "Copy text"))
                        }
                        Button(
                            onClick = {
                                createOutputLauncher.launch(
                                    suggestedOutputName(
                                        sourceName,
                                        t("قابل-للبحث", "searchable")
                                    )
                                )
                            },
                            enabled = !busy && current.totalItems > 0,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Filled.PictureAsPdf,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                t(
                                    "PDF قابل للبحث",
                                    "Searchable PDF"
                                )
                            )
                        }
                    }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        SelectionContainer {
                            Text(
                                current.fullText.ifBlank {
                                    t(
                                        "(لا نص مستخرج)",
                                        "(no extracted text)"
                                    )
                                },
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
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
                    } else {
                        ToolProgressBar(Modifier.fillMaxWidth())
                    }
                    Text(
                        progressStage,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = {
                        engineHolder.value?.requestStop()
                        jobHolder.value?.cancel()
                    }
                ) {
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
                            "أدخل كلمة مرور المستند لفتحه. ستحتفظ " +
                                "النسخة القابلة للبحث بالتشفير نفسه، " +
                                "وستبطل أي توقيعات رقمية فيها.",
                            "Enter the document password to open it. " +
                                "The searchable copy keeps the same " +
                                "encryption, and any digital " +
                                "signatures in it become invalid."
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
                        pendingPasswordUri = null
                        probe(pwdUri, enteredPassword = input)
                    },
                    enabled = input.isNotEmpty() && !opening
                ) {
                    Text(t("فتح", "Open"))
                }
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
private fun OcrChoiceRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
            enabled = enabled
        )
        TextButton(onClick = onSelect, enabled = enabled) {
            Text(label)
        }
    }
}

private suspend fun deleteOcrSafDocument(context: Context, uri: Uri) {
    runCatching {
        withContext(NonCancellable + Dispatchers.IO) {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        }
    }
}
