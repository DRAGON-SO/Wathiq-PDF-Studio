package com.wathiq.pdfstudio.feature.reader

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Built-in OCR for Wathiq AI: when a page's text layer is missing or
 * garbled, the rendered page is recognised on-device with the same
 * bundled Tesseract data as the OCR tool, and the recognised text
 * replaces the broken layer in the assistant index. Nothing leaves
 * the device. Results are cached per document (never for
 * password-protected documents) so reopening does not re-OCR.
 */

internal const val ASSISTANT_OCR_ARA_BYTES = 12_603_724L
internal const val ASSISTANT_OCR_ENG_BYTES = 4_113_088L
internal const val ASSISTANT_OCR_MAX_PAGES_PER_DOC = 1000
internal const val ASSISTANT_OCR_MAX_CHARS_PER_DOC = 6_000_000

/** Render size for OCR: 300 dpi, capped like the OCR tool. */
internal fun assistantOcrRenderSize(
    widthPoints: Float,
    heightPoints: Float
): Pair<Int, Int> {
    val w = if (widthPoints > 0f) widthPoints else 595f
    val h = if (heightPoints > 0f) heightPoints else 842f
    var scale = 300f / 72f
    val maxPixels = 12_000_000.0
    val pixels = w * scale * h * scale
    if (pixels > maxPixels) {
        scale = (scale * kotlin.math.sqrt(maxPixels / pixels)).toFloat()
    }
    val widthPx = min(5000, maxOf(1, (w * scale).roundToInt()))
    val heightPx = min(5000, maxOf(1, (h * scale).roundToInt()))
    return widthPx to heightPx
}

/*
 * OCR index cache format v1, one page per line:
 *   v1
 *   <pageIndex>\t<base64url-no-padding UTF-8 text>
 * Pure codec, tolerant parse, bounded size.
 */
internal fun encodeAssistantOcrIndex(
    pages: Map<Int, String>
): String {
    val usable = pages.entries
        .filter { it.key >= 0 && it.value.isNotBlank() }
        .sortedBy { it.key }
        .take(ASSISTANT_OCR_MAX_PAGES_PER_DOC)
    val out = StringBuilder("v1")
    var chars = 0
    for ((page, text) in usable) {
        if (chars + text.length > ASSISTANT_OCR_MAX_CHARS_PER_DOC) break
        chars += text.length
        out.append('\n').append(page).append('\t')
            .append(ocrBase64UrlEncode(text.toByteArray(Charsets.UTF_8)))
    }
    return out.toString()
}

internal fun decodeAssistantOcrIndex(raw: String?): Map<Int, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    val lines = raw.lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != "v1") return emptyMap()
    val out = LinkedHashMap<Int, String>()
    var chars = 0
    while (lines.hasNext() && out.size < ASSISTANT_OCR_MAX_PAGES_PER_DOC) {
        val line = lines.next()
        if (line.isBlank()) continue
        val tab = line.indexOf('\t')
        if (tab <= 0) continue
        val page = line.substring(0, tab).trim().toIntOrNull() ?: continue
        if (page < 0) continue
        val bytes = ocrBase64UrlDecode(line.substring(tab + 1).trim())
            ?: continue
        val text = String(bytes, Charsets.UTF_8)
        if (text.isBlank()) continue
        if (chars + text.length > ASSISTANT_OCR_MAX_CHARS_PER_DOC) break
        chars += text.length
        out[page] = text
    }
    return out
}

private const val OCR_B64 =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

internal fun ocrBase64UrlEncode(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val out = StringBuilder((bytes.size + 2) / 3 * 4)
    var i = 0
    while (i + 3 <= bytes.size) {
        val v = ((bytes[i].toInt() and 0xFF) shl 16) or
            ((bytes[i + 1].toInt() and 0xFF) shl 8) or
            (bytes[i + 2].toInt() and 0xFF)
        out.append(OCR_B64[(v shr 18) and 0x3F])
        out.append(OCR_B64[(v shr 12) and 0x3F])
        out.append(OCR_B64[(v shr 6) and 0x3F])
        out.append(OCR_B64[v and 0x3F])
        i += 3
    }
    when (bytes.size - i) {
        1 -> {
            val v = (bytes[i].toInt() and 0xFF) shl 16
            out.append(OCR_B64[(v shr 18) and 0x3F])
            out.append(OCR_B64[(v shr 12) and 0x3F])
        }
        2 -> {
            val v = ((bytes[i].toInt() and 0xFF) shl 16) or
                ((bytes[i + 1].toInt() and 0xFF) shl 8)
            out.append(OCR_B64[(v shr 18) and 0x3F])
            out.append(OCR_B64[(v shr 12) and 0x3F])
            out.append(OCR_B64[(v shr 6) and 0x3F])
        }
    }
    return out.toString()
}

internal fun ocrBase64UrlDecode(text: String): ByteArray? {
    if (text.isEmpty()) return ByteArray(0)
    val values = IntArray(text.length)
    for (i in text.indices) {
        val v = OCR_B64.indexOf(text[i])
        if (v < 0) return null
        values[i] = v
    }
    val out = ArrayList<Byte>(text.length * 3 / 4 + 3)
    var i = 0
    while (i + 4 <= values.size) {
        val v = (values[i] shl 18) or (values[i + 1] shl 12) or
            (values[i + 2] shl 6) or values[i + 3]
        out += ((v shr 16) and 0xFF).toByte()
        out += ((v shr 8) and 0xFF).toByte()
        out += (v and 0xFF).toByte()
        i += 4
    }
    when (values.size - i) {
        0 -> Unit
        2 -> {
            val v = (values[i] shl 18) or (values[i + 1] shl 12)
            out += ((v shr 16) and 0xFF).toByte()
        }
        3 -> {
            val v = (values[i] shl 18) or (values[i + 1] shl 12) or
                (values[i + 2] shl 6)
            out += ((v shr 16) and 0xFF).toByte()
            out += ((v shr 8) and 0xFF).toByte()
        }
        else -> return null
    }
    return ByteArray(out.size) { out[it] }
}

/** Per-document OCR text cache in app-private files. */
internal class AssistantOcrIndexStore(context: Context) {
    private val dir = File(context.filesDir, "wathiq_ai_ocr")

    private fun fileFor(documentKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(documentKey.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$name.txt")
    }

    fun load(documentKey: String?): Map<Int, String> {
        if (documentKey.isNullOrBlank()) return emptyMap()
        return runCatching {
            val file = fileFor(documentKey)
            if (!file.isFile) emptyMap()
            else decodeAssistantOcrIndex(file.readText(Charsets.UTF_8))
        }.getOrDefault(emptyMap())
    }

    /**
     * Returns how many pages were actually saved (caps may truncate),
     * or -1 when the cache could not be written.
     */
    fun save(documentKey: String?, pages: Map<Int, String>): Int {
        if (documentKey.isNullOrBlank() || pages.isEmpty()) return -1
        return runCatching {
            if (!dir.isDirectory && !dir.mkdirs()) return -1
            val target = fileFor(documentKey)
            val temp = File(dir, target.name + ".tmp")
            val encoded = encodeAssistantOcrIndex(pages)
            temp.writeText(encoded, Charsets.UTF_8)
            if (target.exists() && !target.delete()) {
                temp.delete()
                return -1
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return -1
            }
            pruneOldest(keep = target)
            decodeAssistantOcrIndex(encoded).size
        }.getOrDefault(-1)
    }

    private fun pruneOldest(keep: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        for ((index, file) in files.withIndex()) {
            total += file.length()
            if (file != keep && (index >= 20 || total > 24_000_000L)) {
                runCatching { file.delete() }
            }
        }
    }
}

internal data class AssistantOcrResult(
    val text: String,
    val confidence: Int
)

/**
 * Tesseract confined to one thread (not thread-safe). Language data
 * ships in the app assets (organizer module) and is copied to
 * filesDir/tessdata size-verified, exactly like the OCR tool.
 */
internal class AssistantOcrEngine(private val context: Context) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wathiq-ai-ocr").apply { isDaemon = true }
    }
    private val dispatcher: CoroutineDispatcher =
        executor.asCoroutineDispatcher()

    @Volatile
    private var api: TessBaseAPI? = null
    private var apiLanguage: String? = null

    fun requestStop() {
        runCatching { api?.stop() }
    }

    suspend fun ensureLanguageData() {
        withContext(dispatcher) {
            val dir = File(context.filesDir, "tessdata")
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IOException("tessdata directory unavailable")
            }
            ensureTrainedData(dir, "ara", ASSISTANT_OCR_ARA_BYTES)
            ensureTrainedData(dir, "eng", ASSISTANT_OCR_ENG_BYTES)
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

    suspend fun recognize(bitmap: Bitmap, language: String): AssistantOcrResult {
        return withContext(dispatcher) {
            val tess = apiFor(language)
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            tess.setImage(bitmap)
            try {
                AssistantOcrResult(
                    text = tess.getUTF8Text().orEmpty().trim(),
                    confidence = tess.meanConfidence()
                )
            } finally {
                runCatching { tess.clear() }
            }
        }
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
        if (!created.init(context.filesDir.absolutePath, language)) {
            runCatching { created.recycle() }
            throw IOException("Tesseract init failed: $language")
        }
        api = created
        apiLanguage = language
        return created
    }

    suspend fun close() {
        withContext(NonCancellable + dispatcher) {
            api?.let { runCatching { it.recycle() } }
            api = null
            apiLanguage = null
        }
        executor.shutdown()
    }
}

/**
 * OCR one rendered page. Arabic UI tries Arabic first and retries
 * mixed only when the first pass is empty/garbled, so a 152-page
 * book is not recognised twice per page by default.
 */
internal suspend fun assistantOcrPage(
    session: PdfiumDocumentSession,
    engine: AssistantOcrEngine,
    pageIndex: Int,
    arabic: Boolean
): AssistantOcrResult {
    val size = session.pageSize(pageIndex)
    val (widthPx, heightPx) = assistantOcrRenderSize(
        size.widthPoints, size.heightPoints
    )
    val rendered = session.renderPage(pageIndex, widthPx, heightPx)
    val bitmap = Bitmap.createBitmap(
        rendered.argbPixels, widthPx, heightPx, Bitmap.Config.ARGB_8888
    )
    try {
        val first = engine.recognize(bitmap, if (arabic) "ara" else "eng")
        val firstQuality = assessAssistantTextQuality(first.text)
        if (first.text.isNotBlank() && !firstQuality.garbled) return first
        val mixed = engine.recognize(bitmap, "ara+eng")
        val mixedQuality = assessAssistantTextQuality(mixed.text)
        return if (mixedQuality.score > firstQuality.score) mixed else first
    } finally {
        bitmap.recycle()
    }
}
