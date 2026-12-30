package com.wathiq.pdfstudio.feature.organizer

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.pdfium.PdfiumActorException
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import com.wathiq.pdfstudio.core.pdfium.PdfiumOpenResult
import com.wathiq.pdfstudio.core.pdfium.PdfiumTextChar
import com.wathiq.pdfstudio.core.pdfium.PdfiumTextLayerItem
import java.text.Normalizer
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * On-device Arabic <-> English PDF translation (ML Kit Translate).
 *
 * Flow: pick a PDF through SAF (password dialog when encrypted),
 * extract positioned glyphs with [PdfiumDocumentSession.extractTextChars],
 * rebuild reading-order text with [glyphsToReadingOrderText], group
 * glyphs into paragraph blocks with their page bounds, translate each
 * block locally, show an original/translation comparison per page,
 * and optionally write a NEW translated PDF through SAF.
 *
 * The translated PDF is produced from a dedicated session over the
 * original pages (never re-rendered, so images and tables stay as
 * they are): every translated block gets a white cover plus visible
 * text (Arabic visually shaped) via `addTextLayer` + `saveCopy`.
 * The visible text is itself the searchable/copyable layer (Arabic
 * in visual order extracts and searches back in logical order per
 * the PDFium layer contract), so no duplicate invisible
 * logical-order layer is added over it. The source file is never
 * modified.
 *
 * Privacy/network: translation itself runs fully on-device and works
 * offline once the language models are present. Models (~30 MB per
 * language) are downloaded ONLY when the user explicitly taps the
 * download button after a warning dialog; that first download needs
 * internet (Wi-Fi is required by the download conditions) and, as
 * with any ML Kit use, Google may collect usage/diagnostic telemetry
 * for the ML Kit SDK. Nothing is downloaded silently and document
 * text never leaves the device.
 */

private enum class TranslateLang(val mlKitCode: String) {
    ARABIC(TranslateLanguage.ARABIC),
    ENGLISH(TranslateLanguage.ENGLISH)
}

private enum class TranslateScope { ALL, SINGLE, RANGE }

/** One paragraph-like text block on a page, with PDF-point bounds. */
private class TranslateBlock(
    val originalText: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val fontSizePoints: Float,
    /** Original line segments merged into this block. */
    val lineCount: Int
) {
    var translatedText: String? = null
    var failure: String? = null
}

private class TranslatePageResult(
    val pageIndex: Int,
    val pageWidthPoints: Float,
    val pageHeightPoints: Float,
    val originalText: String,
    val blocks: List<TranslateBlock>,
    /** Set when the page had no extractable text at all. */
    val pageFailure: String?
) {
    val translatedText: String
        get() = blocks.mapNotNull { it.translatedText }
            .joinToString("\n\n")
    val translatedBlocks: Int
        get() = blocks.count { !it.translatedText.isNullOrBlank() }
}

private class TranslateExportTask(
    val sourceUri: Uri,
    val pages: List<TranslatePageResult>,
    val target: TranslateLang
)

/** Awaits a Play-services [Task] without the coroutines-play-services dep. */
private suspend fun <T> Task<T>.awaitTask(): T =
    suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { value ->
            if (continuation.isActive) continuation.resume(value)
        }
        addOnFailureListener { error ->
            if (continuation.isActive) {
                continuation.resumeWithException(error)
            }
        }
        addOnCanceledListener {
            if (continuation.isActive) {
                continuation.resumeWithException(
                    CancellationException("ML Kit task cancelled")
                )
            }
        }
    }

private fun createTranslator(
    source: TranslateLang,
    target: TranslateLang
): Translator = Translation.getClient(
    TranslatorOptions.Builder()
        .setSourceLanguage(source.mlKitCode)
        .setTargetLanguage(target.mlKitCode)
        .build()
)

/**
 * Groups one page's glyphs into paragraph blocks. Lines are found by
 * vertical band overlap (same heuristic family as
 * [glyphsToReadingOrderText]); a line is split at wide horizontal
 * gaps so table cells / side-by-side columns become separate blocks
 * (their white cover then cannot erase neighbouring cells or grid
 * lines); vertically adjacent segments merge into one paragraph only
 * when the gap is small, the x-ranges substantially overlap and the
 * glyph heights are similar (so headings stay separate).
 */
private fun glyphsToBlocks(chars: List<PdfiumTextChar>): List<TranslateBlock> {
    val glyphs = chars.map {
        TextGlyph(
            unicode = it.unicode,
            left = it.left.toDouble(),
            top = it.top.toDouble(),
            right = it.right.toDouble(),
            bottom = it.bottom.toDouble()
        )
    }.filter { it.unicode > 0x20 || it.unicode == ' '.code }
    val ink = glyphs.filter { it.unicode != ' '.code }
    if (ink.isEmpty()) return emptyList()

    // --- lines by vertical overlap, top first ---
    val lines = ArrayList<MutableList<TextGlyph>>()
    val bands = ArrayList<DoubleArray>() // [minY, maxY]
    for (glyph in glyphs.sortedByDescending { it.centerY }) {
        var placed = false
        for (i in lines.indices) {
            val overlap = minOf(glyph.maxY, bands[i][1]) -
                maxOf(glyph.minY, bands[i][0])
            val bandHeight = bands[i][1] - bands[i][0]
            val joins = if (glyph.height > 0.0 && bandHeight > 0.0) {
                overlap >= 0.5 * minOf(glyph.height, bandHeight)
            } else {
                glyph.centerY in bands[i][0]..bands[i][1]
            }
            if (joins) {
                lines[i].add(glyph)
                bands[i][0] = minOf(bands[i][0], glyph.minY)
                bands[i][1] = maxOf(bands[i][1], glyph.maxY)
                placed = true
                break
            }
        }
        if (!placed) {
            lines.add(arrayListOf(glyph))
            bands.add(doubleArrayOf(glyph.minY, glyph.maxY))
        }
    }
    val orderedLines = lines.indices
        .sortedByDescending { bands[it][1] }
        .map { lines[it] }

    // --- split each line at wide horizontal gaps (cells/columns) ---
    class Segment(val glyphs: List<TextGlyph>) {
        val inkGlyphs = glyphs.filter { it.unicode != ' '.code }
        val minX = inkGlyphs.minOf { it.minX }
        val maxX = inkGlyphs.maxOf { it.maxX }
        val minY = inkGlyphs.minOf { it.minY }
        val maxY = inkGlyphs.maxOf { it.maxY }
        val height = maxY - minY
    }
    val segments = ArrayList<Segment>()
    for (line in orderedLines) {
        val lineInk = line.filter { it.unicode != ' '.code }
        if (lineInk.isEmpty()) continue
        val heights = lineInk.filter { it.height > 0.0 }.map { it.height }
        val avgHeight = if (heights.isEmpty()) 10.0 else heights.average()
        val gapLimit = maxOf(18.0, 2.5 * avgHeight)
        val sorted = line.sortedBy { it.minX }
        var current = ArrayList<TextGlyph>()
        var currentMaxX = Double.NEGATIVE_INFINITY
        for (glyph in sorted) {
            if (current.isNotEmpty() && glyph.unicode != ' '.code &&
                glyph.minX - currentMaxX > gapLimit
            ) {
                if (current.any { it.unicode != ' '.code }) {
                    segments.add(Segment(current))
                }
                current = ArrayList()
                currentMaxX = Double.NEGATIVE_INFINITY
            }
            current.add(glyph)
            if (glyph.unicode != ' '.code) {
                currentMaxX = maxOf(currentMaxX, glyph.maxX)
            }
        }
        if (current.any { it.unicode != ' '.code }) {
            segments.add(Segment(current))
        }
    }
    if (segments.isEmpty()) return emptyList()

    // --- merge vertically adjacent segments into paragraphs ---
    val blockGlyphs = ArrayList<MutableList<TextGlyph>>()
    val blockLineCounts = ArrayList<Int>()
    var last: Segment? = null
    for (segment in segments) {
        val prev = last
        val merge = prev != null && run {
            val gap = prev.minY - segment.maxY
            val refHeight = maxOf(prev.height, segment.height)
            val overlapX = minOf(prev.maxX, segment.maxX) -
                maxOf(prev.minX, segment.minX)
            val narrower = minOf(
                prev.maxX - prev.minX, segment.maxX - segment.minX
            )
            val heightRatio = if (minOf(prev.height, segment.height) > 0.0) {
                refHeight / minOf(prev.height, segment.height)
            } else {
                Double.MAX_VALUE
            }
            gap >= -0.2 * refHeight && gap <= 0.9 * refHeight &&
                narrower > 0.0 && overlapX > 0.5 * narrower &&
                heightRatio < 1.6
        }
        if (merge) {
            blockGlyphs.last().addAll(segment.glyphs)
            blockLineCounts[blockLineCounts.lastIndex]++
        } else {
            blockGlyphs.add(ArrayList(segment.glyphs))
            blockLineCounts.add(1)
        }
        last = segment
    }

    return blockGlyphs.mapIndexedNotNull { blockIndex, block ->
        val blockInk = block.filter { it.unicode != ' '.code }
        if (blockInk.isEmpty()) return@mapIndexedNotNull null
        // NFKC folds Arabic presentation forms back to standard code
        // points, which ML Kit and search both expect.
        val text = Normalizer.normalize(
            glyphsToReadingOrderText(block), Normalizer.Form.NFKC
        ).trim()
        if (text.isBlank()) return@mapIndexedNotNull null
        val heights = blockInk.filter { it.height > 0.0 }
            .map { it.height }.sorted()
        val medianHeight = if (heights.isEmpty()) {
            10.0
        } else {
            heights[heights.size / 2]
        }
        TranslateBlock(
            originalText = text,
            left = blockInk.minOf { it.minX }.toFloat(),
            top = blockInk.maxOf { it.maxY }.toFloat(),
            right = blockInk.maxOf { it.maxX }.toFloat(),
            bottom = blockInk.minOf { it.minY }.toFloat(),
            // Glyph boxes are ink boxes, smaller than the em size.
            fontSizePoints = (medianHeight * 1.25).toFloat()
                .coerceIn(6f, 40f),
            lineCount = blockLineCounts[blockIndex]
        )
    }
}

/** Paragraph text flattened for translation (undo line wrapping). */
private fun flattenForTranslation(text: String): String = text
    .replace(Regex("-\\s*\\n\\s*"), "")
    .replace('\n', ' ')
    .replace(Regex("\\s+"), " ")
    .trim()

/** Splits long paragraphs into ML-Kit-friendly chunks at sentences. */
private fun chunkForTranslation(text: String, maxChars: Int = 900): List<String> {
    if (text.length <= maxChars) return listOf(text)
    val chunks = ArrayList<String>()
    var rest = text
    while (rest.length > maxChars) {
        val window = rest.substring(0, maxChars)
        var cut = maxOf(
            window.lastIndexOf(". "),
            window.lastIndexOf("؟ "),
            window.lastIndexOf("! "),
            window.lastIndexOf("؛ ")
        )
        if (cut < maxChars / 3) cut = window.lastIndexOf(' ')
        if (cut <= 0) cut = maxChars
        chunks.add(rest.substring(0, cut).trim())
        rest = rest.substring(cut).trim()
    }
    if (rest.isNotBlank()) chunks.add(rest)
    return chunks.filter { it.isNotBlank() }
}

/** Greedy word wrap to at most [maxChars] characters per line. */
private fun wrapWords(text: String, maxChars: Int): List<String> {
    val limit = maxChars.coerceAtLeast(4)
    val lines = ArrayList<String>()
    var current = StringBuilder()
    fun flush() {
        if (current.isNotEmpty()) {
            lines.add(current.toString())
            current = StringBuilder()
        }
    }
    for (rawWord in text.split(' ')) {
        var word = rawWord
        if (word.isEmpty()) continue
        while (word.length > limit) {
            flush()
            lines.add(word.substring(0, limit))
            word = word.substring(limit)
        }
        if (current.isEmpty()) {
            current.append(word)
        } else if (current.length + 1 + word.length <= limit) {
            current.append(' ').append(word)
        } else {
            flush()
            current.append(word)
        }
    }
    flush()
    return lines.ifEmpty { listOf(text) }
}

/**
 * Builds the text-layer items replacing one original block with its
 * translation.
 *
 * A [PdfiumTextLayerItem] is a single line: its baseline sits at
 * `bottom` and it is scaled horizontally to fill its box width, with
 * no wrapping. So a paragraph is emitted as:
 * 1. the white cover (`coverArgb`) that hides the original ink,
 *    carried by a first visible-mode item over the whole block box
 *    whose text is a single space. The cover rectangle is exactly
 *    the carrying item's box, so attaching it to the first wrapped
 *    line would cover only that line's slice and leave the original
 *    ink showing below it; the space carrier covers the whole block
 *    while adding no duplicate searchable text, then
 * 2. one visible item per wrapped line, Arabic visually shaped via
 *    [shapeArabicForDisplay], each in its own horizontal slice of
 *    the block, right-aligned for Arabic and left-aligned for
 *    English, with the box width set to the estimated line width so
 *    the native horizontal scaling stays near 1 (no stretched short
 *    last line). These visible lines are the searchable/copyable
 *    text: Arabic in visual order extracts and searches back in
 *    logical order per the PDFium layer contract, so no invisible
 *    logical-order copy is laid over them (it would only duplicate
 *    every block in extraction/search, in reversed order for
 *    Arabic).
 *
 * Only when no visible line could be emitted at all (e.g. a blank
 * translation) is an invisible (`argb = 0`) item kept instead: the
 * translation visually shaped via [shapeArabicForDisplay] (identity
 * for non-Arabic text), chunked under the native per-item character
 * cap, with the white cover on its first chunk.
 *
 * The font size shrinks when the translation is longer than the
 * original so the wrapped lines still fit the block height; line
 * width is estimated at 0.48 em average character advance, so exact
 * fit is approximate and a line may be slightly squashed/stretched
 * by the native scaling. That is the honest limit of replacing text
 * in place without re-laying-out the page.
 */
private fun blockToTextLayerItems(
    pageIndex: Int,
    pageWidthPoints: Float,
    pageHeightPoints: Float,
    block: TranslateBlock,
    translated: String,
    target: TranslateLang
): List<PdfiumTextLayerItem> {
    // Slight padding so the white cover fully hides the original
    // ink, clamped to the page.
    val pad = 1.5f
    val left = (block.left - pad).coerceIn(0f, pageWidthPoints)
    val right = (block.right + pad).coerceIn(0f, pageWidthPoints)
    val bottom = (block.bottom - pad).coerceIn(0f, pageHeightPoints)
    val top = (block.top + pad).coerceIn(0f, pageHeightPoints)
    val width = right - left
    val height = top - bottom
    if (width < 4f || height < 4f) return emptyList()

    // Visible wrapped lines first: whether any exists decides how
    // the white cover is carried (see the function doc above).
    val visibleItems = ArrayList<PdfiumTextLayerItem>()
    val originalChars = flattenForTranslation(block.originalText).length
        .coerceAtLeast(1)
    val lengthRatio = originalChars.toFloat() /
        translated.length.coerceAtLeast(1).toFloat()
    var fontSize = block.fontSizePoints *
        sqrt(lengthRatio).coerceIn(0.6f, 1f)
    val avgAdvanceEm = 0.48f
    fun estimatedLines(size: Float): Int = ceil(
        translated.length * avgAdvanceEm * size / width
    ).toInt().coerceAtLeast(1)
    val maxLines = floor(height / (1.12f * fontSize)).toInt()
        .coerceAtLeast(1)
    val needed = estimatedLines(fontSize)
    if (needed > maxLines) {
        fontSize *= sqrt(maxLines.toFloat() / needed.toFloat())
    }
    val charsPerLine = floor(width / (avgAdvanceEm * fontSize)).toInt()
        .coerceAtLeast(4)
    val lines = wrapWords(translated, charsPerLine)
    val sliceHeight = height / lines.size
    // Keep glyphs inside their slice; never below a readable floor
    // unless the block itself is tiny.
    fontSize = minOf(fontSize, sliceHeight / 1.05f)
        .coerceAtLeast(minOf(5f, sliceHeight))
    for ((index, line) in lines.withIndex()) {
        val sliceTop = top - index * sliceHeight
        val sliceBottom = sliceTop - sliceHeight
        val estimatedWidth = (line.length * avgAdvanceEm * fontSize)
            .coerceIn(4f, width)
        val lineLeft: Float
        val lineRight: Float
        if (target == TranslateLang.ARABIC) {
            lineRight = right
            lineLeft = right - estimatedWidth
        } else {
            lineLeft = left
            lineRight = left + estimatedWidth
        }
        val visibleText = if (target == TranslateLang.ARABIC) {
            shapeArabicForDisplay(line)
        } else {
            line
        }
        if (visibleText.isBlank()) continue
        visibleItems.add(
            PdfiumTextLayerItem(
                pageIndex = pageIndex,
                text = visibleText,
                left = lineLeft,
                top = sliceTop,
                right = lineRight,
                bottom = sliceBottom,
                fontSizePoints = fontSize,
                argb = 0xFF000000.toInt(),
                coverArgb = 0
            )
        )
    }

    if (visibleItems.isEmpty()) {
        // No visible line at all: keep an invisible layer instead,
        // visually shaped so Arabic extracts/searches in logical
        // order, chunked under the native per-item character cap
        // (shaped per chunk so chunk order stays logical). The
        // first chunk carries the white cover over the whole block.
        val items = ArrayList<PdfiumTextLayerItem>()
        var rest = translated
        while (rest.isNotEmpty()) {
            val piece = rest.take(4_000)
            rest = rest.drop(4_000)
            items.add(
                PdfiumTextLayerItem(
                    pageIndex = pageIndex,
                    text = shapeArabicForDisplay(piece),
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    fontSizePoints = block.fontSizePoints,
                    argb = 0,
                    coverArgb = if (items.isEmpty()) {
                        0xFFFFFFFF.toInt()
                    } else {
                        0
                    }
                )
            )
        }
        return items
    }

    // White cover over the whole block, carried by a first
    // visible-mode single-space item (no duplicate searchable
    // text), then the visible shaped lines on top of it. The
    // visible lines themselves are the search/copy layer; no
    // invisible logical-order duplicate is added.
    val items = ArrayList<PdfiumTextLayerItem>(visibleItems.size + 1)
    items.add(
        PdfiumTextLayerItem(
            pageIndex = pageIndex,
            text = " ",
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            fontSizePoints = block.fontSizePoints,
            argb = 0xFF000000.toInt(),
            coverArgb = 0xFFFFFFFF.toInt()
        )
    )
    items.addAll(visibleItems)
    return items
}

@Composable
fun TranslateScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    ToolTheme {
        TranslateScreenContent(language, onNavigateBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TranslateScreenContent(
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

    var sourceLang by remember { mutableStateOf(TranslateLang.ENGLISH) }
    var targetLang by remember { mutableStateOf(TranslateLang.ARABIC) }
    var pageScope by remember { mutableStateOf(TranslateScope.ALL) }
    var singlePageText by remember { mutableStateOf("1") }
    var rangeText by remember { mutableStateOf("") }

    // null = not checked yet; otherwise which models are on device.
    var downloadedModels by remember { mutableStateOf<Set<String>?>(null) }
    var modelCheckFailed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var showDownloadWarning by remember { mutableStateOf(false) }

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

    var results by remember {
        mutableStateOf<List<TranslatePageResult>>(emptyList())
    }
    var expandedPages by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pendingExport by remember { mutableStateOf<TranslateExportTask?>(null) }

    fun t(ar: String, en: String) = if (isArabic) ar else en

    fun langName(lang: TranslateLang): String = when (lang) {
        TranslateLang.ARABIC -> t("العربية", "Arabic")
        TranslateLang.ENGLISH -> t("الإنجليزية", "English")
    }

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    val modelsReady = downloadedModels?.let { models ->
        sourceLang.mlKitCode in models && targetLang.mlKitCode in models
    } ?: false

    suspend fun refreshModelState() {
        try {
            val models = RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel::class.java)
                .awaitTask()
            downloadedModels = models.map { it.language }.toSet()
            modelCheckFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            downloadedModels = null
            modelCheckFailed = true
        }
    }

    LaunchedEffect(Unit) { refreshModelState() }

    fun downloadModels() {
        if (downloading || busy) return
        downloading = true
        val job = scope.launch {
            val translator = createTranslator(sourceLang, targetLang)
            try {
                // Explicit user action only (after the warning dialog).
                // Wi-Fi is required; afterwards translation is offline.
                translator.downloadModelIfNeeded(
                    DownloadConditions.Builder().requireWifi().build()
                ).awaitTask()
                refreshModelState()
                showMessage(
                    t(
                        "اكتمل تنزيل حزم اللغة. الترجمة تعمل الآن دون إنترنت.",
                        "Language packs downloaded. Translation now " +
                            "works offline."
                    )
                )
            } catch (e: CancellationException) {
                showMessage(
                    t(
                        "أُلغي التنزيل. قد يكمل النظام التنزيل في الخلفية؛ " +
                            "تحقق من الحالة بعد قليل.",
                        "Download cancelled. The system may still finish " +
                            "it in the background; check the status shortly."
                    )
                )
                refreshModelState()
            } catch (e: Exception) {
                showMessage(
                    t(
                        "تعذر تنزيل حزم اللغة. تأكد من الاتصال بشبكة Wi-Fi " +
                            "والإنترنت ثم أعد المحاولة.",
                        "Could not download the language packs. Check " +
                            "your Wi-Fi/internet connection and retry."
                    ) + " (${e.javaClass.simpleName})"
                )
                refreshModelState()
            } finally {
                translator.close()
                downloading = false
            }
        }
        jobHolder.value = job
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
                    val idx = cursor.getColumnIndex(
                        OpenableColumns.DISPLAY_NAME
                    )
                    if (idx >= 0) name = cursor.getString(idx)
                }
            }
        }
        return name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: t("مستند.pdf", "document.pdf")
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
                        val name = withContext(Dispatchers.IO) {
                            queryName(uri)
                        }
                        results = emptyList()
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

    /** Dedicated session for one operation; caller closes it. */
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
            TranslateScope.ALL -> (0 until pageCount).toList()
            TranslateScope.SINGLE -> {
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
            TranslateScope.RANGE -> parsePageSelection(rangeText, pageCount)
        }
    }

    fun runTranslation() {
        val uri = sourceUri ?: return
        if (busy || downloading) return
        if (!modelsReady) {
            showMessage(
                t(
                    "حزم اللغة غير منزّلة بعد. نزّلها أولاً بالزر أعلاه.",
                    "Language packs are not downloaded yet. " +
                        "Download them first with the button above."
                )
            )
            return
        }
        val pages = resolvePages()
        if (pages.isNullOrEmpty()) {
            showMessage(
                t(
                    "تحديد صفحات غير صالح. مثال: 1،3،5-7 (الصفحات 1-$pageCount)",
                    "Invalid page selection. Example: 1,3,5-7 " +
                        "(pages 1-$pageCount)"
                )
            )
            return
        }
        val from = sourceLang
        val to = targetLang
        busy = true
        busyTitle = t("جارٍ الترجمة على الجهاز…", "Translating on-device…")
        progressDone = 0
        progressTotal = pages.size
        progressDetail = ""
        summary = null
        results = emptyList()
        expandedPages = emptySet()
        val job = scope.launch {
            var session: PdfiumDocumentSession? = null
            val translator = createTranslator(from, to)
            val collected = ArrayList<TranslatePageResult>()
            var translatedBlocks = 0
            var failedBlocks = 0
            var emptyPages = 0
            try {
                val activeSession = openSession(uri)
                session = activeSession
                for ((index, page) in pages.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    progressDetail = t(
                        "صفحة ${page + 1} من $pageCount",
                        "Page ${page + 1} of $pageCount"
                    )
                    val size = activeSession.pageSize(page)
                    val chars = activeSession.extractTextChars(page)
                    currentCoroutineContext().ensureActive()
                    val glyphs = chars.map {
                        TextGlyph(
                            unicode = it.unicode,
                            left = it.left.toDouble(),
                            top = it.top.toDouble(),
                            right = it.right.toDouble(),
                            bottom = it.bottom.toDouble()
                        )
                    }
                    val originalText = Normalizer.normalize(
                        glyphsToReadingOrderText(glyphs),
                        Normalizer.Form.NFKC
                    ).trim()
                    val blocks = glyphsToBlocks(chars)
                    if (originalText.isBlank() || blocks.isEmpty()) {
                        emptyPages++
                        collected.add(
                            TranslatePageResult(
                                pageIndex = page,
                                pageWidthPoints = size.widthPoints,
                                pageHeightPoints = size.heightPoints,
                                originalText = originalText,
                                blocks = emptyList(),
                                pageFailure = t(
                                    "لا يوجد نص قابل للاستخراج في هذه " +
                                        "الصفحة؛ قد تكون فارغة أو ممسوحة " +
                                        "ضوئياً. جرّب التعرف الضوئي (OCR) " +
                                        "أولاً ثم ترجم نتيجته.",
                                    "No extractable text on this page; it " +
                                        "may be blank or scanned. Run OCR " +
                                        "first, then translate its result."
                                )
                            )
                        )
                    } else {
                        for ((blockIndex, block) in blocks.withIndex()) {
                            // Cancellation is honoured between
                            // paragraphs (and pages above).
                            currentCoroutineContext().ensureActive()
                            progressDetail = t(
                                "صفحة ${page + 1} — فقرة " +
                                    "${blockIndex + 1} من ${blocks.size}",
                                "Page ${page + 1} — paragraph " +
                                    "${blockIndex + 1} of ${blocks.size}"
                            )
                            val flat = flattenForTranslation(
                                block.originalText
                            )
                            if (flat.isBlank()) {
                                block.failure = t(
                                    "فقرة فارغة، تُركت كما هي.",
                                    "Empty paragraph, left unchanged."
                                )
                                failedBlocks++
                                continue
                            }
                            try {
                                val parts = ArrayList<String>()
                                for (chunk in chunkForTranslation(flat)) {
                                    currentCoroutineContext().ensureActive()
                                    parts.add(
                                        translator.translate(chunk)
                                            .awaitTask().trim()
                                    )
                                }
                                val translated = parts
                                    .filter { it.isNotBlank() }
                                    .joinToString(" ")
                                if (translated.isBlank()) {
                                    block.failure = t(
                                        "أعادت الترجمة نصاً فارغاً؛ " +
                                            "تُرك الأصل كما هو.",
                                        "Translation returned empty text; " +
                                            "the original was kept."
                                    )
                                    failedBlocks++
                                } else {
                                    block.translatedText = translated
                                    translatedBlocks++
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                block.failure = t(
                                    "تعذرت ترجمة هذه الفقرة " +
                                        "(${e.javaClass.simpleName})؛ " +
                                        "تُرك الأصل كما هو.",
                                    "Could not translate this paragraph " +
                                        "(${e.javaClass.simpleName}); " +
                                        "the original was kept."
                                )
                                failedBlocks++
                            }
                        }
                        collected.add(
                            TranslatePageResult(
                                pageIndex = page,
                                pageWidthPoints = size.widthPoints,
                                pageHeightPoints = size.heightPoints,
                                originalText = originalText,
                                blocks = blocks,
                                pageFailure = null
                            )
                        )
                    }
                    progressDone = index + 1
                    // Publish incrementally so finished pages are
                    // readable while later pages still translate.
                    results = ArrayList(collected)
                }
                summary = t(
                    "اكتملت الترجمة: $translatedBlocks فقرة مترجمة، " +
                        "$failedBlocks فقرة تعذرت، $emptyPages صفحة " +
                        "بلا نص قابل للاستخراج. راجع المقارنة أدناه، " +
                        "ثم أنشئ ملف PDF المترجم إن أردت.",
                    "Translation finished: $translatedBlocks paragraphs " +
                        "translated, $failedBlocks failed, $emptyPages " +
                        "pages without extractable text. Review the " +
                        "comparison below, then create the translated " +
                        "PDF if you wish."
                )
                showMessage(summary!!)
            } catch (e: CancellationException) {
                results = ArrayList(collected)
                summary = t(
                    "أُلغيت الترجمة. الصفحات المكتملة قبل الإلغاء " +
                        "معروضة أدناه (${collected.size} صفحة).",
                    "Translation cancelled. Pages finished before " +
                        "cancellation are shown below " +
                        "(${collected.size} pages)."
                )
                showMessage(summary!!)
            } catch (e: Exception) {
                results = ArrayList(collected)
                val detail = if (e is PdfiumActorException) {
                    e.error.name
                } else {
                    e.javaClass.simpleName
                }
                summary = t(
                    "توقفت الترجمة بسبب خطأ ($detail). الصفحات " +
                        "المكتملة معروضة أدناه.",
                    "Translation stopped due to an error ($detail). " +
                        "Finished pages are shown below."
                )
                showMessage(summary!!)
            } finally {
                translator.close()
                withContext(NonCancellable) {
                    session?.let { runCatching { it.closeAndAwait() } }
                }
                busy = false
            }
        }
        jobHolder.value = job
    }

    fun baseName(): String {
        val cleaned = sourceName
            .substringAfterLast('/')
            .replace(Regex("""(?i)\.pdf$"""), "")
            .replace(Regex("""[/\\:*?"<>|\u0000-\u001F\u007F]"""), "_")
            .trim().trim('.', ' ').take(60).trim('.', ' ')
        return cleaned.ifBlank { t("وثيق", "wathiq") }
    }

    /**
     * Writes the translated PDF to [destinationUri] (freshly created
     * through SAF). A dedicated session reopens the original; pages
     * themselves are not re-rendered, so images/tables remain, and
     * each translated block is covered white and overlaid with the
     * visible translation, which is itself searchable/copyable (no
     * duplicate invisible logical-order layer).
     */
    fun runExport(destinationUri: Uri, task: TranslateExportTask) {
        if (busy) return
        busy = true
        busyTitle = t(
            "جارٍ إنشاء ملف PDF المترجم…",
            "Creating the translated PDF…"
        )
        progressDone = 0
        progressTotal = 1
        progressDetail = ""
        val job = scope.launch {
            var session: PdfiumDocumentSession? = null
            var succeeded = false
            try {
                val fontBytes = withContext(Dispatchers.IO) {
                    context.assets
                        .open("fonts/NotoNaskhArabic-Regular.ttf")
                        .use { it.readBytes() }
                }
                val items = ArrayList<PdfiumTextLayerItem>()
                for (page in task.pages) {
                    for (block in page.blocks) {
                        val translated = block.translatedText
                            ?.takeIf { it.isNotBlank() } ?: continue
                        items.addAll(
                            blockToTextLayerItems(
                                pageIndex = page.pageIndex,
                                pageWidthPoints = page.pageWidthPoints,
                                pageHeightPoints = page.pageHeightPoints,
                                block = block,
                                translated = translated,
                                target = task.target
                            )
                        )
                    }
                }
                if (items.isEmpty()) {
                    throw IllegalStateException("No translated blocks")
                }
                currentCoroutineContext().ensureActive()
                val activeSession = openSession(task.sourceUri)
                session = activeSession
                // One call normally (the font is embedded per call);
                // split only past the native per-call item cap.
                // Cancellation is honoured between chunks.
                val chunks = items.chunked(9_000)
                progressTotal = chunks.size + 1
                for ((chunkIndex, chunk) in chunks.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    activeSession.addTextLayer(chunk, fontBytes)
                    progressDone = chunkIndex + 1
                }
                currentCoroutineContext().ensureActive()
                val destination = withContext(NonCancellable + Dispatchers.IO) {
                    context.contentResolver
                        .openFileDescriptor(destinationUri, "wt")
                } ?: throw PdfiumActorException(PdfiumError.FILE_UNAVAILABLE)
                // saveCopy takes ownership of the descriptor. Source
                // encryption, if any, is preserved in the copy.
                val written = activeSession.saveCopy(destination)
                succeeded = true
                progressDone = progressTotal
                summary = t(
                    "أُنشئ ملف PDF المترجم (${written / 1024} كيلوبايت). " +
                        "الملف الأصلي لم يتغير، والصور والجداول باقية " +
                        "كما هي لأن الصفحات الأصلية لم تُعاد رسمها. " +
                        "إن كان الأصل مشفراً فالنسخة مشفرة بكلمة " +
                        "المرور نفسها.",
                    "Translated PDF created (${written / 1024} KB). " +
                        "The original is unchanged and images/tables " +
                        "remain because the original pages were not " +
                        "re-rendered. If the source was encrypted, " +
                        "the copy keeps the same password."
                )
                showMessage(summary!!)
            } catch (e: CancellationException) {
                summary = t(
                    "أُلغي إنشاء الملف المترجم وحُذف الملف الناقص.",
                    "Creating the translated PDF was cancelled and " +
                        "the incomplete file was deleted."
                )
                showMessage(summary!!)
            } catch (e: Exception) {
                val detail = if (e is PdfiumActorException) {
                    e.error.name
                } else {
                    e.javaClass.simpleName
                }
                summary = t(
                    "تعذر إنشاء ملف PDF المترجم ($detail) وحُذف " +
                        "الملف الناقص. تأكد من وجود خط الترجمة داخل " +
                        "التطبيق ومن مساحة التخزين ثم أعد المحاولة.",
                    "Could not create the translated PDF ($detail); " +
                        "the incomplete file was deleted. Check the " +
                        "bundled translation font and free storage, " +
                        "then retry."
                )
                showMessage(summary!!)
            } finally {
                withContext(NonCancellable) {
                    session?.let { runCatching { it.closeAndAwait() } }
                    if (!succeeded) {
                        // Never leave an empty/partial document behind.
                        runCatching {
                            withContext(Dispatchers.IO) {
                                DocumentsContract.deleteDocument(
                                    context.contentResolver, destinationUri
                                )
                            }
                        }
                    }
                }
                busy = false
            }
        }
        jobHolder.value = job
    }

    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val task = pendingExport
        pendingExport = null
        if (uri != null && task != null) {
            runExport(uri, task)
        } else if (uri != null) {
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

    DisposableEffect(Unit) {
        onDispose { jobHolder.value?.cancel() }
    }

    val layoutDirection =
        if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val totalTranslatedBlocks = results.sumOf { it.translatedBlocks }
    val failedEntries = results.flatMap { page ->
        val entries = ArrayList<String>()
        page.pageFailure?.let {
            entries.add(
                t("صفحة ${page.pageIndex + 1}: ", "Page ${page.pageIndex + 1}: ") + it
            )
        }
        page.blocks.forEachIndexed { index, block ->
            block.failure?.let {
                entries.add(
                    t(
                        "صفحة ${page.pageIndex + 1}، فقرة ${index + 1}: ",
                        "Page ${page.pageIndex + 1}, paragraph ${index + 1}: "
                    ) + it
                )
            }
        }
        entries
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                ToolTopBar(
                    title = t("ترجمة PDF", "Translate PDF"),
                    icon = Icons.Filled.Translate,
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
                    icon = Icons.Filled.Translate,
                    text = t(
                        "ترجم نص PDF بين العربية والإنجليزية على جهازك " +
                            "مباشرة، وقارن الأصل بالترجمة صفحةً صفحة، " +
                            "ثم أنشئ ملف PDF مترجماً جديداً إن أردت. " +
                            "الملف الأصلي لا يُعدَّل أبداً، ونص المستند " +
                            "لا يغادر الجهاز.",
                        "Translate PDF text between Arabic and English " +
                            "directly on your device, compare original " +
                            "and translation page by page, then create " +
                            "a new translated PDF if you wish. The " +
                            "original is never modified and document " +
                            "text never leaves the device."
                    )
                )

                // ---------- language model status / download ----------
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (modelsReady) {
                                    Icons.Filled.CheckCircle
                                } else {
                                    Icons.Filled.Warning
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = if (modelsReady) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when {
                                    downloading -> t(
                                        "جارٍ تنزيل حزم اللغة…",
                                        "Downloading language packs…"
                                    )
                                    downloadedModels == null &&
                                        !modelCheckFailed -> t(
                                        "جارٍ التحقق من حزم اللغة…",
                                        "Checking language packs…"
                                    )
                                    modelCheckFailed -> t(
                                        "تعذر التحقق من حالة حزم اللغة",
                                        "Could not check language pack status"
                                    )
                                    modelsReady -> t(
                                        "حزم اللغة (العربية والإنجليزية) " +
                                            "منزّلة — الترجمة تعمل دون إنترنت",
                                        "Language packs (Arabic and " +
                                            "English) downloaded — " +
                                            "translation works offline"
                                    )
                                    else -> t(
                                        "حزم اللغة غير منزّلة بعد",
                                        "Language packs not downloaded yet"
                                    )
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        if (!modelsReady && !downloading) {
                            Text(
                                t(
                                    "التنزيل اختياري وصريح: نحو 30 ميغابايت " +
                                        "لكل لغة، ويتطلب إنترنت في المرة " +
                                        "الأولى فقط وشبكة Wi-Fi. بعدها " +
                                        "تعمل الترجمة دون اتصال. خدمة " +
                                        "ML Kit من Google قد تجمع بيانات " +
                                        "استخدام وتشخيص خاصة بالمكتبة.",
                                    "Downloading is optional and explicit: " +
                                        "about 30 MB per language, needing " +
                                        "internet the first time only and " +
                                        "a Wi-Fi network. Afterwards " +
                                        "translation works offline. " +
                                        "Google's ML Kit may collect SDK " +
                                        "usage/diagnostic telemetry."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant
                            )
                            Button(
                                onClick = { showDownloadWarning = true },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    t(
                                        "تنزيل حزم اللغة الآن",
                                        "Download language packs now"
                                    )
                                )
                            }
                        }
                        if (downloading) {
                            ToolProgressBar(
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(
                                onClick = { jobHolder.value?.cancel() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(t("إلغاء التنزيل", "Cancel download"))
                            }
                        }
                    }
                }

                // ---------- source file ----------
                Button(
                    onClick = {
                        pickLauncher.launch(arrayOf("application/pdf"))
                    },
                    enabled = !opening && !busy && !downloading,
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

                    // ---------- direction ----------
                    Text(
                        t("اتجاه الترجمة", "Translation direction"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = sourceLang == TranslateLang.ARABIC,
                            onClick = {
                                if (sourceLang != TranslateLang.ARABIC) {
                                    sourceLang = TranslateLang.ARABIC
                                    targetLang = TranslateLang.ENGLISH
                                    results = emptyList()
                                    summary = null
                                }
                            },
                            enabled = !busy,
                            label = { Text(langName(TranslateLang.ARABIC)) }
                        )
                        FilterChip(
                            selected = sourceLang == TranslateLang.ENGLISH,
                            onClick = {
                                if (sourceLang != TranslateLang.ENGLISH) {
                                    sourceLang = TranslateLang.ENGLISH
                                    targetLang = TranslateLang.ARABIC
                                    results = emptyList()
                                    summary = null
                                }
                            },
                            enabled = !busy,
                            label = { Text(langName(TranslateLang.ENGLISH)) }
                        )
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(
                            onClick = {
                                val old = sourceLang
                                sourceLang = targetLang
                                targetLang = old
                                results = emptyList()
                                summary = null
                            },
                            enabled = !busy
                        ) {
                            Icon(
                                Icons.Filled.SwapHoriz,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(t("تبديل", "Swap"))
                        }
                    }
                    Text(
                        t(
                            "من ${langName(sourceLang)} إلى ${langName(targetLang)}",
                            "From ${langName(sourceLang)} to ${langName(targetLang)}"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // ---------- page scope ----------
                    Text(
                        t("الصفحات", "Pages"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = pageScope == TranslateScope.ALL,
                            onClick = { pageScope = TranslateScope.ALL },
                            enabled = !busy,
                            label = { Text(t("الكل", "All")) }
                        )
                        FilterChip(
                            selected = pageScope == TranslateScope.SINGLE,
                            onClick = { pageScope = TranslateScope.SINGLE },
                            enabled = !busy,
                            label = { Text(t("صفحة واحدة", "Single page")) }
                        )
                        FilterChip(
                            selected = pageScope == TranslateScope.RANGE,
                            onClick = { pageScope = TranslateScope.RANGE },
                            enabled = !busy,
                            label = { Text(t("نطاق", "Range")) }
                        )
                    }
                    when (pageScope) {
                        TranslateScope.SINGLE -> OutlinedTextField(
                            value = singlePageText,
                            onValueChange = { singlePageText = it },
                            enabled = !busy,
                            singleLine = true,
                            label = {
                                Text(
                                    t(
                                        "رقم الصفحة (1-$pageCount)",
                                        "Page number (1-$pageCount)"
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TranslateScope.RANGE -> OutlinedTextField(
                            value = rangeText,
                            onValueChange = { rangeText = it },
                            enabled = !busy,
                            singleLine = true,
                            label = {
                                Text(
                                    t(
                                        "مثال: 1،3،5-7",
                                        "Example: 1,3,5-7"
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TranslateScope.ALL -> Unit
                    }

                    Button(
                        onClick = { runTranslation() },
                        enabled = !busy && !downloading && modelsReady,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Filled.Translate,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(t("ابدأ الترجمة", "Start translation"))
                    }
                    if (!modelsReady && !downloading) {
                        Text(
                            t(
                                "نزّل حزم اللغة أولاً لتفعيل الترجمة.",
                                "Download the language packs first to " +
                                    "enable translation."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                // ---------- progress / cancel ----------
                if (busy) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                busyTitle,
                                style = MaterialTheme.typography.titleSmall
                            )
                            if (progressTotal > 0) {
                                ToolProgressBar(
                                    progress = {
                                        progressDone.toFloat() /
                                            progressTotal.toFloat()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    "$progressDone / $progressTotal" +
                                        if (progressDetail.isNotBlank()) {
                                            " — $progressDetail"
                                        } else {
                                            ""
                                        },
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                ToolProgressBar(
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OutlinedButton(
                                onClick = { jobHolder.value?.cancel() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(t("إلغاء", "Cancel"))
                            }
                        }
                    }
                }

                if (summary != null && !busy) {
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
                        Text(
                            summary!!,
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                // ---------- failures ----------
                if (failedEntries.isNotEmpty() && !busy) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp, MaterialTheme.colorScheme.outlineVariant
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor =
                                MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Warning,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    t(
                                        "صفحات وفقرات تعذرت ترجمتها " +
                                            "(${failedEntries.size})",
                                        "Pages/paragraphs that could not " +
                                            "be translated " +
                                            "(${failedEntries.size})"
                                    ),
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            failedEntries.forEach { entry ->
                                Text(
                                    "• $entry",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Text(
                                t(
                                    "في ملف PDF المترجم تبقى هذه المواضع " +
                                        "بالنص الأصلي كما هي.",
                                    "In the translated PDF these places " +
                                        "keep their original text."
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                // ---------- create translated PDF ----------
                if (totalTranslatedBlocks > 0 && !busy) {
                    Button(
                        onClick = {
                            val uri = sourceUri ?: return@Button
                            pendingExport = TranslateExportTask(
                                sourceUri = uri,
                                pages = results,
                                target = targetLang
                            )
                            val suffix = if (
                                targetLang == TranslateLang.ARABIC
                            ) {
                                t("-مترجم-عربي", "-translated-arabic")
                            } else {
                                t("-مترجم-إنجليزي", "-translated-english")
                            }
                            createPdfLauncher.launch(
                                "${baseName()}$suffix.pdf"
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            t(
                                "إنشاء PDF مترجم جديد",
                                "Create new translated PDF"
                            )
                        )
                    }
                    Text(
                        t(
                            "يُغطى كل نص مترجم بخلفية بيضاء فوق موضعه " +
                                "الأصلي، والنص المترجم نفسه قابل للبحث " +
                                "والنسخ. الصور والجداول تبقى لأن " +
                                "الصفحات الأصلية لا تُعاد رسمها، وقد " +
                                "يختلف طول الترجمة عن الأصل فيتغير " +
                                "حجم الخط داخل الموضع.",
                            "Each translated block is covered white over " +
                                "its original position, and the translated " +
                                "text itself is searchable/copyable. Images and " +
                                "tables remain because original pages are " +
                                "not re-rendered; translation length may " +
                                "differ, so font size inside a block may " +
                                "change."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // ---------- comparison ----------
                if (results.isNotEmpty()) {
                    Text(
                        t(
                            "مقارنة الأصل والترجمة",
                            "Original vs translation"
                        ),
                        style = MaterialTheme.typography.titleMedium
                    )
                    results.forEach { page ->
                        val expanded = page.pageIndex in expandedPages
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(14.dp),
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    t(
                                        "صفحة ${page.pageIndex + 1}",
                                        "Page ${page.pageIndex + 1}"
                                    ) + if (page.pageFailure == null) {
                                        t(
                                            " — ${page.translatedBlocks} من " +
                                                "${page.blocks.size} فقرة مترجمة",
                                            " — ${page.translatedBlocks} of " +
                                                "${page.blocks.size} " +
                                                "paragraphs translated"
                                        )
                                    } else {
                                        ""
                                    },
                                    style = MaterialTheme.typography.titleSmall
                                )
                                if (page.pageFailure != null) {
                                    Text(
                                        page.pageFailure,
                                        style = MaterialTheme.typography
                                            .bodyMedium,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                } else {
                                    Text(
                                        t(
                                            "النص الأصلي (${langName(sourceLang)})",
                                            "Original (${langName(sourceLang)})"
                                        ),
                                        style = MaterialTheme.typography
                                            .labelLarge,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    )
                                    CompositionLocalProvider(
                                        LocalLayoutDirection provides
                                            if (sourceLang ==
                                                TranslateLang.ARABIC
                                            ) {
                                                LayoutDirection.Rtl
                                            } else {
                                                LayoutDirection.Ltr
                                            }
                                    ) {
                                        SelectionContainer {
                                            Text(
                                                page.originalText,
                                                style = MaterialTheme
                                                    .typography.bodyMedium,
                                                maxLines = if (expanded) {
                                                    Int.MAX_VALUE
                                                } else {
                                                    6
                                                },
                                                overflow =
                                                    TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                            )
                                        }
                                    }
                                    Text(
                                        t(
                                            "الترجمة (${langName(targetLang)})",
                                            "Translation (${langName(targetLang)})"
                                        ),
                                        style = MaterialTheme.typography
                                            .labelLarge,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    )
                                    CompositionLocalProvider(
                                        LocalLayoutDirection provides
                                            if (targetLang ==
                                                TranslateLang.ARABIC
                                            ) {
                                                LayoutDirection.Rtl
                                            } else {
                                                LayoutDirection.Ltr
                                            }
                                    ) {
                                        SelectionContainer {
                                            Text(
                                                page.translatedText.ifBlank {
                                                    t(
                                                        "لا توجد فقرات مترجمة " +
                                                            "في هذه الصفحة.",
                                                        "No translated " +
                                                            "paragraphs on " +
                                                            "this page."
                                                    )
                                                },
                                                style = MaterialTheme
                                                    .typography.bodyMedium,
                                                maxLines = if (expanded) {
                                                    Int.MAX_VALUE
                                                } else {
                                                    6
                                                },
                                                overflow =
                                                    TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            expandedPages = if (expanded) {
                                                expandedPages -
                                                    page.pageIndex
                                            } else {
                                                expandedPages +
                                                    page.pageIndex
                                            }
                                        }
                                    ) {
                                        Text(
                                            if (expanded) {
                                                t("طيّ", "Collapse")
                                            } else {
                                                t(
                                                    "عرض النص كاملاً",
                                                    "Show full text"
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---------- download warning (explicit consent) ----------
    if (showDownloadWarning) {
        AlertDialog(
            onDismissRequest = { showDownloadWarning = false },
            title = {
                Text(
                    t(
                        "تنزيل حزم لغة الترجمة؟",
                        "Download translation language packs?"
                    )
                )
            },
            text = {
                Text(
                    t(
                        "سيُنزَّل نموذجا العربية والإنجليزية من Google " +
                            "(نحو 30 ميغابايت لكل لغة). يلزم اتصال " +
                            "بالإنترنت عبر Wi-Fi في هذه المرة الأولى " +
                            "فقط؛ بعد اكتمال التنزيل تعمل الترجمة " +
                            "كاملة دون اتصال ولا يغادر نص مستنداتك " +
                            "الجهاز. قد تجمع مكتبة ML Kit من Google " +
                            "بيانات استخدام وتشخيص خاصة بها.",
                        "Google's Arabic and English models will be " +
                            "downloaded (about 30 MB per language). " +
                            "Internet over Wi-Fi is needed this first " +
                            "time only; afterwards translation works " +
                            "fully offline and your document text never " +
                            "leaves the device. Google's ML Kit library " +
                            "may collect its own usage/diagnostic " +
                            "telemetry."
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDownloadWarning = false
                        downloadModels()
                    }
                ) {
                    Text(t("تنزيل عبر Wi-Fi", "Download over Wi-Fi"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDownloadWarning = false }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }

    // ---------- password dialog ----------
    val passwordUri = pendingPasswordUri
    if (passwordUri != null) {
        var entered by remember(passwordUri, passwordWrong) {
            mutableStateOf("")
        }
        AlertDialog(
            onDismissRequest = {
                if (!opening) pendingPasswordUri = null
            },
            title = {
                Text(
                    t(
                        "الملف محمي بكلمة مرور",
                        "File is password-protected"
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (passwordWrong) {
                            t(
                                "كلمة المرور غير صحيحة. حاول مرة أخرى.",
                                "Incorrect password. Try again."
                            )
                        } else {
                            t(
                                "أدخل كلمة مرور الملف لفتحه. تبقى في " +
                                    "الذاكرة فقط ولا تُحفظ.",
                                "Enter the file password to open it. " +
                                    "It stays in memory only and is " +
                                    "never stored."
                            )
                        }
                    )
                    OutlinedTextField(
                        value = entered,
                        onValueChange = { entered = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(t("كلمة المرور", "Password")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { probe(passwordUri, entered) },
                    enabled = entered.isNotEmpty() && !opening
                ) {
                    Text(t("فتح", "Open"))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingPasswordUri = null },
                    enabled = !opening
                ) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }
}
