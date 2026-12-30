package com.wathiq.pdfstudio.feature.reader

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumPageSize
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Export resolution choices. PNG itself is lossless, so the meaningful
 * quality control is the render density; dimensions are still capped in
 * [exportDimensions] (4096 px per side, 9 MP — below the native 16 MP
 * limit so peak buffer memory stays bounded), scaling down
 * proportionally when needed.
 */
internal enum class PageExportQuality(val dpi: Int) {
    STANDARD(150),
    HIGH(200),
    PRINT(300)
}

internal data class PageExportRequest(
    /** Zero-based inclusive page range. */
    val firstPage: Int,
    val lastPage: Int,
    val quality: PageExportQuality
) {
    val pageCount: Int get() = lastPage - firstPage + 1
}

/** Validates a 1-based inclusive range; null when invalid for [pageCount]. */
internal fun validPageRange(
    firstPageOneBased: Int?,
    lastPageOneBased: Int?,
    pageCount: Int,
    quality: PageExportQuality
): PageExportRequest? {
    if (pageCount <= 0 || firstPageOneBased == null || lastPageOneBased == null) {
        return null
    }
    if (firstPageOneBased !in 1..pageCount ||
        lastPageOneBased !in firstPageOneBased..pageCount
    ) {
        return null
    }
    return PageExportRequest(
        firstPage = firstPageOneBased - 1,
        lastPage = lastPageOneBased - 1,
        quality = quality
    )
}

private const val MAX_EXPORT_DIMENSION_PX = 4096
private const val MAX_EXPORT_PIXELS = 9_000_000L

/**
 * Pixel dimensions for rendering [size] at [quality], preserving aspect
 * ratio and respecting the native render caps. Never upscales beyond the
 * requested density.
 */
internal fun exportDimensions(
    size: PdfiumPageSize,
    quality: PageExportQuality
): Pair<Int, Int> {
    require(size.widthPoints.isFinite() && size.widthPoints > 0f)
    require(size.heightPoints.isFinite() && size.heightPoints > 0f)
    val scale = quality.dpi / 72.0
    var width = (size.widthPoints * scale).roundToInt().coerceAtLeast(1)
    var height = (size.heightPoints * scale).roundToInt().coerceAtLeast(1)
    val dimensionScale = minOf(
        1.0,
        MAX_EXPORT_DIMENSION_PX.toDouble() / width,
        MAX_EXPORT_DIMENSION_PX.toDouble() / height
    )
    if (dimensionScale < 1.0) {
        width = (width * dimensionScale).toInt().coerceAtLeast(1)
        height = (height * dimensionScale).toInt().coerceAtLeast(1)
    }
    val pixels = width.toLong() * height.toLong()
    if (pixels > MAX_EXPORT_PIXELS) {
        val pixelScale = kotlin.math.sqrt(
            MAX_EXPORT_PIXELS.toDouble() / pixels.toDouble()
        )
        width = (width * pixelScale).toInt().coerceAtLeast(1)
        height = (height * pixelScale).toInt().coerceAtLeast(1)
    }
    return width to height
}

private val ILLEGAL_FILE_NAME_CHARS = Regex("""[/\\:*?"<>|\u0000-\u001F\u007F]""")
private const val MAX_EXPORT_BASE_NAME_LENGTH = 80

/**
 * Safe PNG file name for one exported page. Arabic (and any other
 * Unicode) letters are preserved; only path separators, characters that
 * are illegal on common filesystems, and control characters are
 * replaced. The document extension is stripped and the page number is
 * zero-padded to the width of [pageCount] so files sort in page order.
 */
internal fun exportFileName(
    documentName: String?,
    pageIndex: Int,
    pageCount: Int,
    fallbackBase: String
): String {
    val rawBase = documentName
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.replace(Regex("""(?i)\.pdf$"""), "")
        .orEmpty()
    val cleaned = rawBase
        .replace(ILLEGAL_FILE_NAME_CHARS, "_")
        .trim()
        .trim('.', ' ')
        .take(MAX_EXPORT_BASE_NAME_LENGTH)
        .trim('.', ' ')
    val base = cleaned.ifBlank { fallbackBase }
    val width = pageCount.toString().length.coerceAtLeast(1)
    val page = (pageIndex + 1).toString().padStart(width, '0')
    return "$base-$page.png"
}

/**
 * Renders the requested pages one at a time through the session (and
 * therefore the process-wide Actor FIFO) and writes each PNG to the
 * stream supplied by [openOutput] before rendering the next page, so at
 * most one rendered page plus its bitmap are in memory at any moment.
 *
 * [onProgress] is invoked on the caller's context after each page with
 * (completedPages, totalPages, lastCompletedPageIndex). Cancellation is
 * honoured between pages and before writing; a native render already
 * running cannot be interrupted, but its result is discarded when the
 * coroutine was cancelled meanwhile. The reader session, its cache and
 * all reader state are untouched: export only reads through the session.
 *
 * Returns the file names written, in page order. Throws
 * [CancellationException] when cancelled and [IOException] when a PNG
 * cannot be encoded or a stream cannot be opened.
 */
internal suspend fun exportPagesToStreams(
    session: PdfiumDocumentSession,
    request: PageExportRequest,
    documentName: String?,
    fallbackBase: String,
    openOutput: suspend (fileName: String) -> OutputStream?,
    onProgress: (completed: Int, total: Int, pageIndex: Int) -> Unit
): List<String> {
    val written = mutableListOf<String>()
    var completed = 0
    for (pageIndex in request.firstPage..request.lastPage) {
        coroutineContext.ensureActive()
        val size = session.pageSize(pageIndex)
        coroutineContext.ensureActive()
        val (width, height) = exportDimensions(size, request.quality)
        val rendered = session.renderPage(pageIndex, width, height)
        // A cancel that landed while the actor was rendering discards
        // the page instead of writing it.
        coroutineContext.ensureActive()
        val fileName = exportFileName(
            documentName, pageIndex, session.pageCount, fallbackBase
        )
        val bitmap = Bitmap.createBitmap(
            rendered.argbPixels, rendered.widthPx, rendered.heightPx,
            Bitmap.Config.ARGB_8888
        )
        try {
            val stream = openOutput(fileName)
                ?: throw IOException("Export destination unavailable")
            stream.use { output ->
                val encoded = withContext(Dispatchers.IO) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
                if (!encoded) throw IOException("PNG encoding failed")
                output.flush()
            }
        } finally {
            bitmap.recycle()
        }
        written += fileName
        completed++
        onProgress(completed, request.pageCount, pageIndex)
    }
    return written
}

private const val EXPORT_CACHE_DIR = "exports"
private const val EXPORT_RETENTION_MS = 24L * 60 * 60 * 1000

/**
 * Deletes shared-export directories older than [EXPORT_RETENTION_MS].
 * The receiving app reads shared files
 * asynchronously and the chooser reports no reliable completion, so the
 * latest export is never deleted immediately after sharing; stale ones
 * are cleaned here before a new export and by cache pressure.
 */
internal fun cleanupStaleExports(context: Context, keep: File? = null) {
    val root = File(context.cacheDir, EXPORT_CACHE_DIR)
    val children = root.listFiles()?.filter { it.isDirectory } ?: return
    val cutoff = System.currentTimeMillis() - EXPORT_RETENTION_MS
    children.forEach { dir ->
        if (dir != keep && dir.lastModified() < cutoff) {
            dir.deleteRecursively()
        }
    }
}

/** Result of rendering pages into the share cache. */
internal class SharedExport(
    val directory: File,
    val uris: List<Uri>,
    val fileNames: List<String>
) {
    fun delete() {
        directory.deleteRecursively()
    }
}

/**
 * Renders [request] into a fresh private cache directory and returns
 * FileProvider URIs for sharing. On cancellation or failure the partial
 * directory is deleted before rethrowing.
 */
internal suspend fun exportPagesForShare(
    context: Context,
    session: PdfiumDocumentSession,
    request: PageExportRequest,
    documentName: String?,
    fallbackBase: String,
    onProgress: (completed: Int, total: Int, pageIndex: Int) -> Unit
): SharedExport {
    cleanupStaleExports(context)
    val directory = File(
        File(context.cacheDir, EXPORT_CACHE_DIR),
        UUID.randomUUID().toString()
    )
    if (!directory.mkdirs() && !directory.isDirectory) {
        throw IOException("Export cache unavailable")
    }
    try {
        val names = exportPagesToStreams(
            session = session,
            request = request,
            documentName = documentName,
            fallbackBase = fallbackBase,
            openOutput = { fileName ->
                withContext(Dispatchers.IO) {
                    FileOutputStream(File(directory, fileName))
                }
            },
            onProgress = onProgress
        )
        val authority = "${context.packageName}.fileprovider"
        val uris = names.map { name ->
            FileProvider.getUriForFile(context, authority, File(directory, name))
        }
        return SharedExport(directory, uris, names)
    } catch (e: CancellationException) {
        directory.deleteRecursively()
        throw e
    } catch (e: Exception) {
        directory.deleteRecursively()
        throw e
    }
}

/**
 * Chooser intent for one or several exported PNGs. Read permission is
 * granted only, via both the flag and ClipData carrying every URI, so
 * receivers can read all pages of a multi-page share.
 */
internal fun createPngShareChooserIntent(
    export: SharedExport,
    chooserTitle: String
): Intent {
    val shareIntent = if (export.uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, export.uris.single())
            putExtra(Intent.EXTRA_TITLE, export.fileNames.single())
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/png"
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM, ArrayList(export.uris)
            )
        }
    }
    val clipData = ClipData.newRawUri(export.fileNames.first(), export.uris.first())
    export.uris.drop(1).forEach { uri ->
        clipData.addItem(ClipData.Item(uri))
    }
    shareIntent.clipData = clipData
    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return Intent.createChooser(shareIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
