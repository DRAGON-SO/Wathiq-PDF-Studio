package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Logical identity of one document session. Values are never reused. */
data class PdfiumSessionId(val actorEpoch: Long, val value: Long, val generation: Long)

enum class PdfiumSessionState { OPENING, OPEN, CLOSING, CLOSED, FAILED }

class PdfiumActorException(
    val error: PdfiumError,
    cause: Throwable? = null
) : Exception(error.name, cause)

/** Page dimensions in PDF points (1/72 inch), as reported by PDFium. */
data class PdfiumPageSize(val widthPoints: Float, val heightPoints: Float)

/**
 * One rendered page as packed ARGB pixels, row-major, top row first.
 * [argbPixels] has exactly `widthPx * heightPx` entries. Not a data class:
 * equality and hashing compare pixel contents, not array identity.
 */
class PdfiumRenderedPage(
    val pageIndex: Int,
    val widthPx: Int,
    val heightPx: Int,
    val argbPixels: IntArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PdfiumRenderedPage) return false
        return pageIndex == other.pageIndex &&
            widthPx == other.widthPx &&
            heightPx == other.heightPx &&
            argbPixels.contentEquals(other.argbPixels)
    }

    override fun hashCode(): Int {
        var result = pageIndex
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        result = 31 * result + argbPixels.contentHashCode()
        return result
    }
}

/** Longest accepted search query, in UTF-16 code units. */
internal const val PDFIUM_SEARCH_MAX_QUERY_LENGTH = 1024

/** Sanity caps for one page search; exceeding them is a bridge error. */
internal const val PDFIUM_SEARCH_MAX_MATCHES = 100_000
internal const val PDFIUM_SEARCH_MAX_RECTS = 100_000

/**
 * One search-highlight rectangle in PDF page coordinates (points, origin
 * at the page's bottom-left, as reported by PDFium): [left] <= [right]
 * and [bottom] <= [top]. Coordinates may legitimately extend slightly
 * beyond the page box, so they are not clamped to it; they must be
 * finite and correctly ordered.
 */
data class PdfiumSearchRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    init {
        require(
            left.isFinite() && top.isFinite() &&
                right.isFinite() && bottom.isFinite() &&
                left <= right && bottom <= top
        ) { "Invalid search rect" }
    }
}

/**
 * Result of searching one page.
 *
 * [matches] preserves native grouping and order: one entry per text
 * match, each holding that match's highlight rects in order (a match
 * spanning a line break has several; every match has at least one).
 * [truncated] is true when native search stopped at its result cap, so
 * more matches may exist on the page than [matches] contains; it is
 * never silently dropped. [matchCount] is `matches.size`.
 */
data class PdfiumSearchPageResult(
    val pageIndex: Int,
    val matches: List<List<PdfiumSearchRect>>,
    val truncated: Boolean
) {
    val matchCount: Int get() = matches.size

    init {
        require(pageIndex >= 0) { "Invalid search page index" }
        require(matches.size <= PDFIUM_SEARCH_MAX_MATCHES) {
            "Invalid search match count"
        }
        var totalRects = 0L
        for (match in matches) {
            require(match.isNotEmpty()) { "Search match without rects" }
            totalRects += match.size.toLong()
        }
        require(totalRects <= PDFIUM_SEARCH_MAX_RECTS.toLong()) {
            "Invalid search rect count"
        }
    }
}

/** Point in PDF page coordinates (points, origin bottom-left, y up). */
data class PdfiumPoint(val x: Float, val y: Float) {
    init {
        require(x.isFinite() && y.isFinite()) { "Invalid point" }
    }
}

/** Rect in PDF page coordinates: [left] < [right], [bottom] < [top]. */
data class PdfiumAnnotationRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    init {
        require(
            left.isFinite() && top.isFinite() &&
                right.isFinite() && bottom.isFinite() &&
                left < right && bottom < top
        ) { "Invalid annotation rect" }
    }
}

/** Caps for one annotated export; exceeding them rejects the export. */
internal const val PDFIUM_EXPORT_MAX_ANNOTATIONS = 10_000
internal const val PDFIUM_EXPORT_MAX_POINTS_PER_INK = 100_000
internal const val PDFIUM_EXPORT_MAX_TOTAL_POINTS = 1_000_000
internal const val PDFIUM_EXPORT_MAX_STROKE_WIDTH_POINTS = 144f

/**
 * One simple vector annotation to embed in an exported copy. Coordinates
 * are PDF page points (origin bottom-left, y up), exactly like
 * [PdfiumSearchRect]; callers convert from rendered pixels themselves.
 * Colors are packed ARGB. These become real PDF annotations
 * (/Ink, /Square, /Highlight) in the exported file, not page content
 * and not rasterized pixels.
 */
sealed interface PdfiumVectorAnnotation {
    val pageIndex: Int

    /**
     * Freehand stroke: an /Ink annotation carrying both the editable
     * /InkList points and a generated appearance stream (path object),
     * so viewers that do not regenerate appearances still show it.
     * A single point renders as a round dot.
     */
    data class Ink(
        override val pageIndex: Int,
        val points: List<PdfiumPoint>,
        val argb: Int,
        val strokeWidthPoints: Float
    ) : PdfiumVectorAnnotation {
        init {
            require(pageIndex >= 0) { "Invalid page index" }
            require(points.isNotEmpty()) { "Ink needs at least one point" }
            require(points.size <= PDFIUM_EXPORT_MAX_POINTS_PER_INK) {
                "Too many ink points"
            }
            requireValidStrokeWidth(strokeWidthPoints)
        }
    }

    /**
     * Rectangle: a /Square annotation with a generated appearance
     * stream. [fillArgb] null means no fill; a fill alpha different
     * from the stroke alpha is kept in the dictionary but the
     * appearance uses the stroke alpha.
     */
    data class Rectangle(
        override val pageIndex: Int,
        val rect: PdfiumAnnotationRect,
        val strokeArgb: Int,
        val strokeWidthPoints: Float,
        val fillArgb: Int? = null
    ) : PdfiumVectorAnnotation {
        init {
            require(pageIndex >= 0) { "Invalid page index" }
            requireValidStrokeWidth(strokeWidthPoints)
        }
    }

    /**
     * Text highlight over [rect]: a /Highlight annotation with one set
     * of quadpoints and a generated appearance stream.
     */
    data class Highlight(
        override val pageIndex: Int,
        val rect: PdfiumAnnotationRect,
        val argb: Int
    ) : PdfiumVectorAnnotation {
        init {
            require(pageIndex >= 0) { "Invalid page index" }
        }
    }
}

private fun requireValidStrokeWidth(width: Float) {
    require(
        width.isFinite() && width > 0f &&
            width <= PDFIUM_EXPORT_MAX_STROKE_WIDTH_POINTS
    ) { "Invalid stroke width" }
}

/** True when [annotations] is within the export caps (may be empty). */
internal fun isValidPdfiumExportAnnotations(
    annotations: List<PdfiumVectorAnnotation>
): Boolean {
    if (annotations.size > PDFIUM_EXPORT_MAX_ANNOTATIONS) return false
    var totalPoints = 0L
    for (annotation in annotations) {
        if (annotation is PdfiumVectorAnnotation.Ink) {
            totalPoints += annotation.points.size
            if (totalPoints > PDFIUM_EXPORT_MAX_TOTAL_POINTS) return false
        }
    }
    return true
}

/** Outcome of a successful annotated export. */
data class PdfiumExportResult(
    val bytesWritten: Long,
    val annotationCount: Int
) {
    init {
        require(bytesWritten > 0L && annotationCount >= 0) {
            "Invalid export result"
        }
    }
}

/**
 * One page chosen for a page-management build: [pageIndex] in its source
 * document plus a clockwise rotation delta in quarter turns (0..3) added
 * to the page's existing /Rotate in the output only.
 */
data class PdfiumPagePlanItem(val pageIndex: Int, val rotationDeltaQuarterTurns: Int = 0) {
    init {
        require(pageIndex >= 0) { "pageIndex must be >= 0" }
        require(rotationDeltaQuarterTurns in 0..3) { "rotation delta must be 0..3" }
    }
}

/** Outcome of a successful page-management build. */
data class PdfiumBuildResult(val bytesWritten: Long, val pageCount: Int) {
    init { require(bytesWritten > 0L && pageCount > 0) { "Invalid build result" } }
}

/** Upper bound on pages in one build; keeps wire/native work bounded. */
internal const val PDFIUM_BUILD_MAX_PAGES = 100_000
internal const val PDFIUM_BUILD_MAX_SOURCES = 512

internal fun isValidPdfiumBuildPlan(
    sources: List<List<PdfiumPagePlanItem>>
): Boolean {
    if (sources.isEmpty() || sources.size > PDFIUM_BUILD_MAX_SOURCES) return false
    var total = 0
    for (items in sources) {
        if (items.isEmpty()) return false
        total += items.size
        if (total > PDFIUM_BUILD_MAX_PAGES) return false
    }
    return total > 0
}

/**
 * Page size for a PDF created from JPEG pages (scanner output).
 *
 * [A4_FIT] puts every image on an A4 page (595.28 x 841.89 pt,
 * landscape when the image is landscape), scaled to fit inside the
 * page preserving aspect ratio and centred; nothing is cropped and
 * the JPEG itself is embedded unchanged, so its resolution is fully
 * preserved regardless of the display size. [ORIGINAL_POINTS] makes
 * the page exactly `widthPx` x `heightPx` points (1 px = 1 pt =
 * 1/72 inch) with the image filling it edge to edge.
 */
enum class PdfiumJpegPageSizeMode { A4_FIT, ORIGINAL_POINTS }

/** Caps for one JPEG-to-PDF creation; exceeding them rejects the call. */
internal const val PDFIUM_JPEG_PDF_MAX_PAGES = 1_000
internal const val PDFIUM_JPEG_PDF_MAX_JPEG_BYTES_PER_PAGE = 64 * 1024 * 1024
internal const val PDFIUM_JPEG_PDF_MAX_TOTAL_JPEG_BYTES = 256L * 1024 * 1024
internal const val PDFIUM_JPEG_PDF_MAX_DIMENSION_PX = 50_000
internal const val PDFIUM_JPEG_PDF_MAX_PIXELS_PER_PAGE = 100_000_000L

/** Largest page side in PDF points (200 inch, the PDF user-unit limit). */
internal const val PDFIUM_JPEG_PDF_MAX_PAGE_POINTS = 14_400f

/** A4 in PDF points: 210 x 297 mm at 72 pt/inch. */
internal const val PDFIUM_A4_WIDTH_POINTS = 595.2756f
internal const val PDFIUM_A4_HEIGHT_POINTS = 841.8898f

/**
 * One JPEG page for [PdfiumDocumentSession.createPdfFromJpegs]. The
 * [jpeg] bytes are embedded as-is as a DCTDecode image stream: never
 * decoded, re-encoded or recompressed, so quality is exactly the
 * caller's. [widthPx]/[heightPx] must be the JPEG's real pixel
 * dimensions (the native layer verifies them against the JPEG
 * header and rejects a mismatch instead of stretching the image).
 * EXIF orientation is not applied by PDF: pass an already-upright
 * JPEG (e.g. re-encoded from the oriented bitmap) with matching
 * dimensions. The array is copied on submission, so the caller may
 * reuse it afterwards; it must not mutate it concurrently with the
 * submission itself.
 */
class PdfiumJpegPage(
    val jpeg: ByteArray,
    val widthPx: Int,
    val heightPx: Int
) {
    init {
        require(widthPx in 1..PDFIUM_JPEG_PDF_MAX_DIMENSION_PX) {
            "Invalid JPEG page width"
        }
        require(heightPx in 1..PDFIUM_JPEG_PDF_MAX_DIMENSION_PX) {
            "Invalid JPEG page height"
        }
        require(
            widthPx.toLong() * heightPx.toLong() <=
                PDFIUM_JPEG_PDF_MAX_PIXELS_PER_PAGE
        ) { "JPEG page has too many pixels" }
        require(
            jpeg.size in 4..PDFIUM_JPEG_PDF_MAX_JPEG_BYTES_PER_PAGE &&
                jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()
        ) { "JPEG page bytes are not a bounded JPEG" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PdfiumJpegPage) return false
        return widthPx == other.widthPx && heightPx == other.heightPx &&
            jpeg.contentEquals(other.jpeg)
    }

    override fun hashCode(): Int {
        var result = jpeg.contentHashCode()
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        return result
    }
}

/**
 * True when [pages] is within the JPEG-to-PDF caps for [mode].
 * Per-page invariants are re-checked because the byte arrays are
 * mutable and may have changed after [PdfiumJpegPage] construction;
 * [PdfiumJpegPageSizeMode.ORIGINAL_POINTS] additionally requires
 * each side to fit the PDF page-points limit.
 */
internal fun isValidPdfiumJpegPages(
    pages: List<PdfiumJpegPage>,
    mode: PdfiumJpegPageSizeMode
): Boolean {
    if (pages.isEmpty() || pages.size > PDFIUM_JPEG_PDF_MAX_PAGES) {
        return false
    }
    var totalBytes = 0L
    for (page in pages) {
        if (page.widthPx !in 1..PDFIUM_JPEG_PDF_MAX_DIMENSION_PX ||
            page.heightPx !in 1..PDFIUM_JPEG_PDF_MAX_DIMENSION_PX ||
            page.widthPx.toLong() * page.heightPx.toLong() >
            PDFIUM_JPEG_PDF_MAX_PIXELS_PER_PAGE ||
            page.jpeg.size !in
            4..PDFIUM_JPEG_PDF_MAX_JPEG_BYTES_PER_PAGE ||
            page.jpeg[0] != 0xFF.toByte() ||
            page.jpeg[1] != 0xD8.toByte()
        ) {
            return false
        }
        if (mode == PdfiumJpegPageSizeMode.ORIGINAL_POINTS &&
            (page.widthPx.toFloat() > PDFIUM_JPEG_PDF_MAX_PAGE_POINTS ||
                page.heightPx.toFloat() > PDFIUM_JPEG_PDF_MAX_PAGE_POINTS)
        ) {
            return false
        }
        totalBytes += page.jpeg.size
        if (totalBytes > PDFIUM_JPEG_PDF_MAX_TOTAL_JPEG_BYTES) return false
    }
    return true
}

/** Page and image placement for one JPEG page, in PDF points. */
internal data class PdfiumJpegPageGeometry(
    val pageWidthPoints: Float,
    val pageHeightPoints: Float,
    val imageXPoints: Float,
    val imageYPoints: Float,
    val imageWidthPoints: Float,
    val imageHeightPoints: Float
)

/**
 * Geometry for [page] under [mode]; assumes
 * [isValidPdfiumJpegPages] already holds. A4 orientation follows the
 * image (landscape image, landscape page); the image is scaled by
 * the smaller side ratio so it fits whole and centred, preserving
 * aspect ratio exactly (computed in Double, rounded once to Float).
 */
internal fun pdfiumJpegPageGeometry(
    page: PdfiumJpegPage,
    mode: PdfiumJpegPageSizeMode
): PdfiumJpegPageGeometry = when (mode) {
    PdfiumJpegPageSizeMode.ORIGINAL_POINTS -> PdfiumJpegPageGeometry(
        pageWidthPoints = page.widthPx.toFloat(),
        pageHeightPoints = page.heightPx.toFloat(),
        imageXPoints = 0f,
        imageYPoints = 0f,
        imageWidthPoints = page.widthPx.toFloat(),
        imageHeightPoints = page.heightPx.toFloat()
    )
    PdfiumJpegPageSizeMode.A4_FIT -> {
        val landscape = page.widthPx > page.heightPx
        val pageWidth =
            if (landscape) PDFIUM_A4_HEIGHT_POINTS else PDFIUM_A4_WIDTH_POINTS
        val pageHeight =
            if (landscape) PDFIUM_A4_WIDTH_POINTS else PDFIUM_A4_HEIGHT_POINTS
        val scale = minOf(
            pageWidth.toDouble() / page.widthPx.toDouble(),
            pageHeight.toDouble() / page.heightPx.toDouble()
        )
        val imageWidth = page.widthPx.toDouble() * scale
        val imageHeight = page.heightPx.toDouble() * scale
        PdfiumJpegPageGeometry(
            pageWidthPoints = pageWidth,
            pageHeightPoints = pageHeight,
            imageXPoints = ((pageWidth.toDouble() - imageWidth) / 2.0)
                .toFloat(),
            imageYPoints = ((pageHeight.toDouble() - imageHeight) / 2.0)
                .toFloat(),
            imageWidthPoints = imageWidth.toFloat(),
            imageHeightPoints = imageHeight.toFloat()
        )
    }
}

/** Sanity caps for page-image / text extraction; exceeding them rejects. */
internal const val PDFIUM_PAGE_IMAGE_MAX_COUNT = 100_000
internal const val PDFIUM_IMAGE_MAX_DIMENSION_PX = 1_000_000
internal const val PDFIUM_IMAGE_MAX_PIXELS = 268_435_456L
internal const val PDFIUM_IMAGE_MAX_RAW_BYTES = 1L shl 40
internal const val PDFIUM_IMAGE_MAX_BOUNDS_POINTS = 1_000_000f
internal const val PDFIUM_TEXT_MAX_CHARS = 1_000_000
internal const val PDFIUM_REPLACE_JPEG_MAX_BYTES = 128 * 1024 * 1024

/** Compression filter of an embedded image XObject's stream. */
enum class PdfiumImageFilter { NONE, DCT, FLATE, JPX, JBIG2, CCITT, OTHER }

/**
 * One image XObject on a page. [objectIndex] is the page-object index
 * (stable only while the session document is unmodified) used to fetch
 * pixels/raw data or replace the image. [widthPx]/[heightPx] are the
 * image's intrinsic pixel dimensions, [rawBytes] the encoded stream
 * size, and the bounds its displayed size in PDF points.
 */
data class PdfiumPageImageInfo(
    val objectIndex: Int,
    val widthPx: Int,
    val heightPx: Int,
    val rawBytes: Long,
    val filter: PdfiumImageFilter,
    val hasTransparency: Boolean,
    val boundsWidthPoints: Float,
    val boundsHeightPoints: Float
) {
    init {
        require(objectIndex >= 0) { "Invalid image object index" }
        require(widthPx in 1..PDFIUM_IMAGE_MAX_DIMENSION_PX) {
            "Invalid image width"
        }
        require(heightPx in 1..PDFIUM_IMAGE_MAX_DIMENSION_PX) {
            "Invalid image height"
        }
        require(rawBytes in 0..PDFIUM_IMAGE_MAX_RAW_BYTES) {
            "Invalid image raw size"
        }
        require(
            boundsWidthPoints.isFinite() &&
                boundsWidthPoints >= 0f &&
                boundsWidthPoints <= PDFIUM_IMAGE_MAX_BOUNDS_POINTS &&
                boundsHeightPoints.isFinite() &&
                boundsHeightPoints >= 0f &&
                boundsHeightPoints <= PDFIUM_IMAGE_MAX_BOUNDS_POINTS
        ) { "Invalid image bounds" }
    }
}

/**
 * Decoded pixels of one embedded image: packed ARGB, row-major, top
 * row first, exactly `widthPx * heightPx` entries. Not a data class:
 * equality and hashing compare pixel contents, not array identity.
 */
class PdfiumImagePixels(
    val widthPx: Int,
    val heightPx: Int,
    val argbPixels: IntArray
) {
    init {
        require(widthPx in 1..PDFIUM_IMAGE_MAX_DIMENSION_PX) {
            "Invalid image width"
        }
        require(heightPx in 1..PDFIUM_IMAGE_MAX_DIMENSION_PX) {
            "Invalid image height"
        }
        require(
            widthPx.toLong() * heightPx.toLong() <= PDFIUM_IMAGE_MAX_PIXELS &&
                argbPixels.size.toLong() ==
                widthPx.toLong() * heightPx.toLong()
        ) { "Invalid image pixel count" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PdfiumImagePixels) return false
        return widthPx == other.widthPx &&
            heightPx == other.heightPx &&
            argbPixels.contentEquals(other.argbPixels)
    }

    override fun hashCode(): Int {
        var result = widthPx
        result = 31 * result + heightPx
        result = 31 * result + argbPixels.contentHashCode()
        return result
    }
}

/**
 * One extracted text character: Unicode code point (0 when PDFium
 * cannot map the glyph) and its bounding box in PDF page coordinates
 * (points, origin bottom-left), ordered `left <= right`,
 * `bottom <= top`.
 */
data class PdfiumTextChar(
    val unicode: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    init {
        require(unicode in 0..0x10FFFF && unicode !in 0xD800..0xDFFF) {
            "Invalid unicode code point"
        }
        require(
            left.isFinite() && top.isFinite() &&
                right.isFinite() && bottom.isFinite() &&
                left <= right && bottom <= top
        ) { "Invalid text char box" }
    }
}

/** Caps for one text-layer insertion; exceeding them rejects the call. */
internal const val PDFIUM_TEXT_LAYER_MAX_ITEMS = 10_000
internal const val PDFIUM_TEXT_LAYER_MAX_CHARS_PER_ITEM = 8_192
internal const val PDFIUM_TEXT_LAYER_MAX_TOTAL_CHARS = 1_000_000
internal const val PDFIUM_TEXT_LAYER_MAX_FONT_BYTES = 32 * 1024 * 1024
internal const val PDFIUM_TEXT_LAYER_MIN_FONT_BYTES = 12
internal const val PDFIUM_TEXT_LAYER_MAX_FONT_SIZE_POINTS = 10_000f
internal const val PDFIUM_TEXT_LAYER_MAX_COORDINATE_POINTS = 1_000_000f

/**
 * One real text object to add to a page's content stream (not an
 * annotation and not rasterized pixels), e.g. one OCR line. The box is
 * in PDF page points (origin bottom-left, y up): the text baseline is
 * placed at [bottom], its left edge at [left], and it is scaled
 * horizontally so its rendered width fills `right - left` at
 * [fontSizePoints]; if the required scale falls outside
 * [0.01, 100] the native layer clamps it to the nearest bound (the
 * item then under- or overfills its box) instead of rejecting the
 * item and failing the whole batch. [argb] 0 means invisible text
 * (PDF text render
 * mode 3, the classic searchable OCR layer); any other value renders
 * filled text in that ARGB color (render mode 0). [coverArgb] non-zero
 * first inserts a filled rectangle over the whole box (e.g. to cover
 * the original glyphs under replacement text), then the text on top
 * of it; 0 inserts no rectangle.
 *
 * [text] is inserted exactly as given, as UTF-16 code units: no
 * Unicode normalization, shaping or bidi reordering is applied here.
 * Verified against the pinned PDFium: Arabic passed in visual order
 * extracts and searches in logical order, while Arabic passed in
 * logical order extracts/searches reversed, so callers adding Arabic
 * OCR text must pass each line in visual order.
 */
data class PdfiumTextLayerItem(
    val pageIndex: Int,
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val fontSizePoints: Float,
    val argb: Int = 0,
    val coverArgb: Int = 0
) {
    init {
        require(pageIndex >= 0) { "Invalid page index" }
        require(isValidPdfiumTextLayerText(text)) { "Invalid text layer text" }
        require(
            left.isFinite() && top.isFinite() &&
                right.isFinite() && bottom.isFinite() &&
                left >= -PDFIUM_TEXT_LAYER_MAX_COORDINATE_POINTS &&
                right <= PDFIUM_TEXT_LAYER_MAX_COORDINATE_POINTS &&
                bottom >= -PDFIUM_TEXT_LAYER_MAX_COORDINATE_POINTS &&
                top <= PDFIUM_TEXT_LAYER_MAX_COORDINATE_POINTS &&
                left < right && bottom < top
        ) { "Invalid text layer box" }
        require(
            fontSizePoints.isFinite() && fontSizePoints > 0f &&
                fontSizePoints <= PDFIUM_TEXT_LAYER_MAX_FONT_SIZE_POINTS
        ) { "Invalid text layer font size" }
    }
}

/**
 * True for text the actor may queue as one text-layer item: non-empty,
 * bounded, no NUL (which would silently truncate the native string)
 * and no unpaired surrogate.
 */
internal fun isValidPdfiumTextLayerText(text: String): Boolean {
    if (text.isEmpty() ||
        text.length > PDFIUM_TEXT_LAYER_MAX_CHARS_PER_ITEM
    ) {
        return false
    }
    var i = 0
    while (i < text.length) {
        val char = text[i]
        when {
            char == '\u0000' -> return false
            char.isHighSurrogate() -> {
                if (i + 1 >= text.length ||
                    !text[i + 1].isLowSurrogate()
                ) {
                    return false
                }
                i++
            }
            char.isLowSurrogate() -> return false
        }
        i++
    }
    return true
}

/**
 * True when [items]/[fontBytes] are within the text-layer caps. An
 * empty [items] list is valid (a no-op returning 0) and then
 * [fontBytes] is ignored; otherwise the font must be a plausible
 * TrueType file size — its real validity is decided natively by
 * FPDFText_LoadFont. Page-range checks need the session record and
 * happen in the actor/native layers.
 */
internal fun isValidPdfiumTextLayer(
    items: List<PdfiumTextLayerItem>,
    fontBytes: ByteArray
): Boolean {
    if (items.isEmpty()) return true
    if (items.size > PDFIUM_TEXT_LAYER_MAX_ITEMS) return false
    if (fontBytes.size < PDFIUM_TEXT_LAYER_MIN_FONT_BYTES ||
        fontBytes.size > PDFIUM_TEXT_LAYER_MAX_FONT_BYTES
    ) {
        return false
    }
    var totalChars = 0L
    for (item in items) {
        // Item init already enforces per-item invariants; re-check the
        // text because a data-class copy cannot bypass init, but the
        // aggregate caps live only here.
        totalChars += item.text.length
        if (totalChars > PDFIUM_TEXT_LAYER_MAX_TOTAL_CHARS) return false
    }
    return true
}

/**
 * True for bytes the actor may queue as a replacement JPEG: bounded,
 * non-empty and starting with the JPEG SOI marker. Full decoding is
 * validated natively; this only rejects obvious non-JPEG input early.
 */
internal fun isValidPdfiumJpeg(jpeg: ByteArray): Boolean =
    jpeg.size in 4..PDFIUM_REPLACE_JPEG_MAX_BYTES &&
        jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()

/** True for a query the actor may queue: non-empty, bounded, no NUL. */
internal fun isValidPdfiumSearchQuery(query: String): Boolean =
    query.isNotEmpty() &&
        query.length <= PDFIUM_SEARCH_MAX_QUERY_LENGTH &&
        '\u0000' !in query

/**
 * Replaceable bridge port used by [PdfiumActor].
 *
 * Since batch 2B the production implementation is [PdfiumNativeBridgePort],
 * wired through the process-wide [PdfiumRuntime] actor; tests may provide a
 * fake implementation. Every method is invoked only from the actor consumer,
 * in FIFO command order. Implementations must clean up partial allocations
 * before throwing and must not retain the password array after
 * [openDocument] returns.
 */
internal interface PdfiumBridgePort {
    fun acquireLibrary()
    fun openDocument(resource: Closeable, password: ByteArray?): BridgeDocument
    fun pageCount(token: Long): Int

    /**
     * Default keeps existing test fakes compiling; a bridge without render
     * support reports the request as an invalid handle rather than faking
     * a result.
     */
    fun pageSize(token: Long, pageIndex: Int): PdfiumPageSize =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    fun renderPage(
        token: Long,
        pageIndex: Int,
        widthPx: Int,
        heightPx: Int
    ): PdfiumRenderedPage =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /** Same default contract as [pageSize]/[renderPage]. */
    fun searchPage(
        token: Long,
        pageIndex: Int,
        query: String
    ): PdfiumSearchPageResult =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /**
     * Writes a copy of the document with [annotations] embedded to
     * [destination] (a writable descriptor resource). The actor owns
     * and closes [destination] after this returns or throws; the
     * implementation must not retain or close it. Same default
     * contract as [pageSize]/[renderPage].
     */
    fun exportAnnotatedCopy(
        token: Long,
        destination: Closeable,
        annotations: List<PdfiumVectorAnnotation>
    ): PdfiumExportResult =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /**
     * Builds a NEW document by importing the planned pages from the
     * source tokens (in order) with FPDF_ImportPagesByIndex — real page
     * import, never re-rendering, so text/links/quality survive — applies
     * rotation deltas, and saves to [destination]. [onProgress] is called
     * on the actor thread after each imported run with (done, total);
     * returning false aborts the build (destination may be partial).
     * The actor owns and closes [destination]; do not retain/close it.
     */
    fun buildDocument(
        sources: List<BridgePageSource>,
        destination: Closeable,
        onProgress: (done: Int, total: Int) -> Boolean
    ): PdfiumBuildResult =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /**
     * Creates a NEW document with one page per JPEG in [pages] (in
     * order), each JPEG embedded unchanged as a DCTDecode stream on
     * a page sized/placed per [mode], and saves it to [destination].
     * Session-less: no source document is involved. [onProgress] is
     * called on the actor thread after each page is added with
     * (done, total); returning false aborts before saving
     * (destination may be partial). The actor owns and closes
     * [destination]; do not retain/close it, and do not retain or
     * mutate the pages' byte arrays.
     */
    fun createPdfFromJpegs(
        pages: List<PdfiumJpegPage>,
        mode: PdfiumJpegPageSizeMode,
        destination: Closeable,
        onProgress: (done: Int, total: Int) -> Boolean
    ): PdfiumBuildResult =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /** Same default contract as [pageSize]/[renderPage]. */
    fun pageImages(token: Long, pageIndex: Int): List<PdfiumPageImageInfo> =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /** Same default contract as [pageSize]/[renderPage]. */
    fun imagePixels(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): PdfiumImagePixels =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /** Same default contract as [pageSize]/[renderPage]. */
    fun imageRawData(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): ByteArray =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /**
     * Replaces the image at [objectIndex] with [jpeg] in the live
     * in-memory document only; nothing is written to the source file.
     * Returns false when the object is not a replaceable image.
     * Same default contract as [pageSize]/[renderPage].
     */
    fun replaceImageWithJpeg(
        token: Long,
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Boolean =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /** Same default contract as [pageSize]/[renderPage]. */
    fun extractTextChars(token: Long, pageIndex: Int): List<PdfiumTextChar> =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /**
     * Saves a copy of the live document (including any in-memory
     * replacements) to [destination], preserving its encryption.
     * The actor owns and closes [destination]; do not retain/close
     * it. Returns bytes written. Same default contract as
     * [pageSize]/[renderPage].
     */
    fun saveCopy(token: Long, destination: Closeable): Long =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    /**
     * Adds [items] as real text objects (plus optional cover
     * rectangles) to the live in-memory document only, using the
     * TrueType font in [fontBytes] (embedded as a CID font); nothing
     * is written to the source file — persist with [saveCopy].
     * Returns the number of items added, which is either
     * `items.size` or the call throws with every inserted object
     * rolled back. The implementation must not retain [fontBytes].
     * Same default contract as [pageSize]/[renderPage].
     */
    fun addTextLayer(
        token: Long,
        items: List<PdfiumTextLayerItem>,
        fontBytes: ByteArray
    ): Int =
        throw PdfiumActorException(PdfiumError.INVALID_HANDLE)

    fun closeDocument(token: Long)
    fun releaseLibrary()

    data class BridgePageSource(val token: Long, val items: List<PdfiumPagePlanItem>)

    data class BridgeDocument(val token: Long, val pageCount: Int)
}

/** Logical session handle. It contains no native token or descriptor. */
class PdfiumActorSession internal constructor(
    val id: PdfiumSessionId,
    val pageCount: Int,
    private val actor: PdfiumActor
) : Closeable {
    suspend fun pageCount(): Int = actor.pageCount(id)

    suspend fun pageSize(pageIndex: Int): PdfiumPageSize = actor.pageSize(id, pageIndex)

    suspend fun renderPage(
        pageIndex: Int,
        widthPx: Int,
        heightPx: Int
    ): PdfiumRenderedPage = actor.renderPage(id, pageIndex, widthPx, heightPx)

    suspend fun searchPage(pageIndex: Int, query: String): PdfiumSearchPageResult =
        actor.searchPage(id, pageIndex, query)

    suspend fun exportAnnotatedCopy(
        destination: Closeable,
        annotations: List<PdfiumVectorAnnotation>
    ): PdfiumExportResult = actor.exportAnnotatedCopy(id, destination, annotations)

    suspend fun pageImages(pageIndex: Int): List<PdfiumPageImageInfo> =
        actor.pageImages(id, pageIndex)

    suspend fun imagePixels(
        pageIndex: Int,
        objectIndex: Int
    ): PdfiumImagePixels = actor.imagePixels(id, pageIndex, objectIndex)

    suspend fun imageRawData(pageIndex: Int, objectIndex: Int): ByteArray =
        actor.imageRawData(id, pageIndex, objectIndex)

    suspend fun replaceImageWithJpeg(
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Boolean = actor.replaceImageWithJpeg(id, pageIndex, objectIndex, jpeg)

    suspend fun extractTextChars(pageIndex: Int): List<PdfiumTextChar> =
        actor.extractTextChars(id, pageIndex)

    suspend fun saveCopy(destination: Closeable): Long =
        actor.saveCopy(id, destination)

    suspend fun addTextLayer(
        items: List<PdfiumTextLayerItem>,
        fontBytes: ByteArray
    ): Int = actor.addTextLayer(id, items, fontBytes)

    suspend fun closeAndAwait() = actor.close(id)

    /** Non-blocking close request; use [closeAndAwait] to await release. */
    override fun close() {
        actor.requestClose(id)
    }
}

/**
 * Single-consumer FIFO actor for all future PDFium operations.
 *
 * Acceptance order is assigned under a lock together with channel insertion,
 * so concurrent callers cannot reorder commands after acceptance. Session
 * state and library leases are touched only by the consumer coroutine.
 *
 * Queue limits: the channel is deliberately unbounded FIFO in this batch.
 * Queued opens therefore retain their descriptors and password arrays until
 * the consumer reaches them, and one long native call head-of-line blocks
 * later closes. Priorities/backpressure are a later reader-batch decision;
 * cancellation never interrupts a native call already running.
 */
internal class PdfiumActor(
    private val bridge: PdfiumBridgePort
) : Closeable {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wathiq-pdfium-actor").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + dispatcher)
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val acceptanceLock = Any()
    private val nextSequence = AtomicLong(0)
    private val nextSessionValue = AtomicLong(0)
    private val nextGeneration = AtomicLong(0)
    private val shutdownRequested = AtomicBoolean(false)
    private val shutdownFailed = AtomicBoolean(false)
    private var shutdownDeferred = CompletableDeferred<Unit>()
    private val actorEpoch = NEXT_ACTOR_EPOCH.incrementAndGet()

    // Consumer-owned state.
    private val sessions = LinkedHashMap<PdfiumSessionId, SessionRecord>()
    private var libraryLeases = 0
    private var libraryAcquired = false
    private var libraryReleaseCause: Throwable? = null

    private val consumer: Job = scope.launch {
        for (command in commands) {
            val stop = try {
                process(command)
            } catch (_: Throwable) {
                // A failing command must never kill the consumer or stall FIFO.
                command is Command.Shutdown
            }
            if (stop) break
        }
    }

    /**
     * Opens a session. Ownership of [resource] and [password] transfers to
     * the actor on submission: the caller must not touch either afterwards,
     * even if its coroutine is cancelled while JNI is still reading the
     * password. The actor alone closes the resource and wipes the password
     * when the attempt finishes, is cancelled before execution, or fails.
     */
    suspend fun open(resource: Closeable, password: ByteArray? = null): PdfiumActorSession {
        val deferred = CompletableDeferred<PdfiumActorSession>()
        val command = Command.Open(resource, password, deferred)
        if (!enqueue(command)) {
            cleanupUnaccepted(resource, password)
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            if (!command.tryCancel()) {
                // Consumer won the completion race: take ownership only to
                // close it, so no orphan session can remain. A failing
                // native close must not mask the cancellation: the record
                // stays CLOSING with its lease for a later close/shutdown
                // retry, exactly as when the consumer itself discards a
                // cancelled open.
                withContext(NonCancellable) {
                    runCatching { deferred.await() }.getOrNull()
                        ?.let { runCatching { it.closeAndAwait() } }
                }
            }
            throw e
        }
    }

    suspend fun pageCount(id: PdfiumSessionId): Int {
        val deferred = CompletableDeferred<Int>()
        val command = Command.PageCount(id, deferred)
        if (!enqueue(command)) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    suspend fun pageSize(id: PdfiumSessionId, pageIndex: Int): PdfiumPageSize {
        val deferred = CompletableDeferred<PdfiumPageSize>()
        val command = Command.PageSize(id, pageIndex, deferred)
        if (!enqueue(command)) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    suspend fun renderPage(
        id: PdfiumSessionId,
        pageIndex: Int,
        widthPx: Int,
        heightPx: Int
    ): PdfiumRenderedPage {
        val deferred = CompletableDeferred<PdfiumRenderedPage>()
        val command = Command.RenderPage(id, pageIndex, widthPx, heightPx, deferred)
        if (!enqueue(command)) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    /**
     * Searches one page through the FIFO queue. Cancellation before the
     * command is accepted throws without queueing; cancellation while
     * queued marks the command so the consumer skips the native call;
     * cancellation while the native call is already running cannot
     * interrupt it, but its result is discarded instead of delivered.
     */
    suspend fun searchPage(
        id: PdfiumSessionId,
        pageIndex: Int,
        query: String
    ): PdfiumSearchPageResult {
        currentCoroutineContext().ensureActive()
        val deferred = CompletableDeferred<PdfiumSearchPageResult>()
        val command = Command.SearchPage(id, pageIndex, query, deferred)
        if (!enqueue(command)) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    /**
     * Exports an annotated copy through the FIFO queue. Ownership of
     * [destination] transfers to the actor on submission and it is
     * closed in every outcome (success, failure, cancellation,
     * shutdown, invalid input); the caller must not touch it after
     * submitting and deletes the destination file itself on failure,
     * where it may be empty or partially written. Cancellation while
     * queued skips the native call; cancellation while it runs cannot
     * interrupt it and its result is discarded, so the destination may
     * still receive a complete file. The source document and the live
     * session are left without the exported annotations.
     */
    suspend fun exportAnnotatedCopy(
        id: PdfiumSessionId,
        destination: Closeable,
        annotations: List<PdfiumVectorAnnotation>
    ): PdfiumExportResult {
        // Defensive copy: the caller may mutate its list while queued.
        val snapshot = annotations.toList()
        val deferred = CompletableDeferred<PdfiumExportResult>()
        val command = Command.Export(id, destination, snapshot, deferred)
        if (!enqueue(command)) {
            runCatching { destination.close() }
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    /**
     * Page-management build through the FIFO queue. Ownership of
     * [destination] transfers and it is closed in every outcome.
     * Cancellation while queued skips native work; cancellation while
     * running is observed at the next imported-run boundary via the
     * progress callback, which then aborts before saving, so a
     * cancelled build never produces a complete-looking file (the
     * destination may still exist empty/partial for the caller to
     * delete). [onProgress] runs on the actor thread: keep it cheap
     * and thread-safe (e.g. update a StateFlow).
     */
    suspend fun buildDocument(
        sources: List<Pair<PdfiumSessionId, List<PdfiumPagePlanItem>>>,
        destination: Closeable,
        onProgress: (done: Int, total: Int) -> Boolean = { _, _ -> true }
    ): PdfiumBuildResult {
        val snapshot = sources.map { (id, items) -> id to items.toList() }
        val deferred = CompletableDeferred<PdfiumBuildResult>()
        val command = Command.Build(snapshot, destination, onProgress, deferred)
        if (!enqueue(command)) {
            runCatching { destination.close() }
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    /**
     * Creates a PDF from JPEG pages through the FIFO queue, without
     * any open session: the command takes its own library lease, so
     * it works when no document is open and never releases the
     * library under open sessions. Ownership of [destination]
     * transfers on submission and it is closed in every outcome
     * (success, failure, cancellation, shutdown, invalid input);
     * the caller must not touch it after submitting and deletes the
     * destination file itself on failure/cancellation, where it may
     * be empty or partially written (exactly the [buildDocument]
     * contract; an abort before saving leaves its previous contents
     * untouched). The pages' JPEG bytes are copied on submission.
     * Cancellation while queued skips native work; cancellation
     * while running is observed between pages via the progress
     * callback, which then aborts before saving, so a cancelled
     * creation never produces a complete-looking file. [onProgress]
     * runs on the actor thread after each page: keep it cheap and
     * thread-safe (e.g. update a StateFlow); returning false (or
     * throwing) aborts the same way.
     */
    suspend fun createPdfFromJpegs(
        pages: List<PdfiumJpegPage>,
        mode: PdfiumJpegPageSizeMode,
        destination: Closeable,
        onProgress: (done: Int, total: Int) -> Boolean = { _, _ -> true }
    ): PdfiumBuildResult {
        // Defensive copies: the caller may mutate its list/arrays
        // while queued. A page mutated into an invalid state since
        // construction fails the copy; the destination is still
        // owned (and closed) here, per the contract above.
        val snapshot = try {
            pages.map { PdfiumJpegPage(it.jpeg.copyOf(), it.widthPx, it.heightPx) }
        } catch (e: Throwable) {
            runCatching { destination.close() }
            throw e
        }
        val deferred = CompletableDeferred<PdfiumBuildResult>()
        val command = Command.CreatePdfFromJpegs(
            snapshot, mode, destination, onProgress, deferred
        )
        if (!enqueue(command)) {
            runCatching { destination.close() }
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    /** Lists the image XObjects on one page through the FIFO queue. */
    suspend fun pageImages(
        id: PdfiumSessionId,
        pageIndex: Int
    ): List<PdfiumPageImageInfo> = submitSessionOp(
        id = id,
        validate = { record -> pageIndex in 0 until record.pageCount },
        run = { token -> bridge.pageImages(token, pageIndex) },
        validateResult = { images ->
            images.size <= PDFIUM_PAGE_IMAGE_MAX_COUNT &&
                images.map { it.objectIndex }.toSet().size == images.size
        }
    )

    /** Decodes one embedded image's pixels through the FIFO queue. */
    suspend fun imagePixels(
        id: PdfiumSessionId,
        pageIndex: Int,
        objectIndex: Int
    ): PdfiumImagePixels = submitSessionOp(
        id = id,
        validate = { record ->
            pageIndex in 0 until record.pageCount && objectIndex >= 0
        },
        run = { token -> bridge.imagePixels(token, pageIndex, objectIndex) }
    )

    /** Returns one embedded image's raw encoded stream bytes. */
    suspend fun imageRawData(
        id: PdfiumSessionId,
        pageIndex: Int,
        objectIndex: Int
    ): ByteArray = submitSessionOp(
        id = id,
        validate = { record ->
            pageIndex in 0 until record.pageCount && objectIndex >= 0
        },
        run = { token -> bridge.imageRawData(token, pageIndex, objectIndex) },
        validateResult = { raw ->
            raw.isNotEmpty() &&
                raw.size.toLong() <= PDFIUM_IMAGE_MAX_RAW_BYTES
        }
    )

    /**
     * Replaces one image with [jpeg] in the session's in-memory
     * document only; the source file is never written. Use a
     * dedicated session for editing so other readers never observe a
     * half-edited document, then persist with [saveCopy]. Returns
     * false when the object is not a replaceable image. Cancellation
     * while queued skips the replacement; cancellation while the
     * native call runs cannot undo it, so the document may already
     * be modified even though this call throws.
     */
    suspend fun replaceImageWithJpeg(
        id: PdfiumSessionId,
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Boolean {
        // Defensive copy: the caller may mutate its array while queued.
        val snapshot = jpeg.copyOf()
        return submitSessionOp(
            id = id,
            validate = { record ->
                pageIndex in 0 until record.pageCount &&
                    objectIndex >= 0 && isValidPdfiumJpeg(snapshot)
            },
            run = { token ->
                bridge.replaceImageWithJpeg(
                    token, pageIndex, objectIndex, snapshot
                )
            }
        )
    }

    /** Extracts every text character of one page with its box. */
    suspend fun extractTextChars(
        id: PdfiumSessionId,
        pageIndex: Int
    ): List<PdfiumTextChar> = submitSessionOp(
        id = id,
        validate = { record -> pageIndex in 0 until record.pageCount },
        run = { token -> bridge.extractTextChars(token, pageIndex) },
        validateResult = { chars -> chars.size <= PDFIUM_TEXT_MAX_CHARS }
    )

    /**
     * Saves a copy of the live document to [destination] through the
     * FIFO queue, preserving encryption (signatures are invalidated
     * by any re-save). Ownership of [destination] transfers on
     * submission and it is closed in every outcome, exactly like
     * [exportAnnotatedCopy]; on failure it may be empty or partially
     * written and the caller deletes the file itself. Cancellation
     * while queued skips the save; once running it cannot be
     * interrupted and may still complete the file.
     */
    suspend fun saveCopy(id: PdfiumSessionId, destination: Closeable): Long =
        submitSessionOp(
            id = id,
            destination = destination,
            validate = { true },
            run = { token -> bridge.saveCopy(token, destination) },
            validateResult = { bytes -> bytes > 0L }
        )

    /**
     * Adds a real text layer to the session's in-memory document
     * only; the source file is never written. Use a dedicated
     * session for editing, then persist with [saveCopy]. Returns
     * the number of items added (`items.size`, or 0 for an empty
     * list); on failure every object this call inserted is rolled
     * back natively. Cancellation while queued skips the insertion;
     * cancellation while the native call runs cannot undo it, so
     * the document may already be modified even though this call
     * throws.
     */
    suspend fun addTextLayer(
        id: PdfiumSessionId,
        items: List<PdfiumTextLayerItem>,
        fontBytes: ByteArray
    ): Int {
        // Defensive copies: the caller may mutate its list/array
        // while queued.
        val itemsSnapshot = items.toList()
        val fontSnapshot = fontBytes.copyOf()
        return submitSessionOp(
            id = id,
            validate = { record ->
                isValidPdfiumTextLayer(itemsSnapshot, fontSnapshot) &&
                    itemsSnapshot.all { it.pageIndex < record.pageCount }
            },
            run = { token ->
                bridge.addTextLayer(token, itemsSnapshot, fontSnapshot)
            },
            validateResult = { added -> added == itemsSnapshot.size }
        )
    }

    /**
     * Generic FIFO session operation: one command type for every
     * operation above so cancellation, closed-session and page-range
     * rejection, destination ownership and result validation cannot
     * drift between operations. [validate] runs on the consumer
     * against the live session record; [run] receives the native
     * token and runs only on the consumer; [destination], when
     * given, is owned by the actor from submission and closed in
     * every outcome (including pre-acceptance cancellation and
     * shutdown rejection).
     */
    private suspend fun <T> submitSessionOp(
        id: PdfiumSessionId,
        destination: Closeable? = null,
        validate: (SessionRecord) -> Boolean,
        run: (token: Long) -> T,
        validateResult: (T) -> Boolean = { true }
    ): T {
        try {
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            if (destination != null) runCatching { destination.close() }
            throw e
        }
        val deferred = CompletableDeferred<T>()
        val command = Command.SessionOp(
            id, destination, validate, run, validateResult, deferred
        )
        if (!enqueue(command)) {
            if (destination != null) runCatching { destination.close() }
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            command.cancelRequested.set(true)
            throw e
        }
    }

    suspend fun close(id: PdfiumSessionId) {
        val deferred = CompletableDeferred<Unit>()
        val command = Command.Close(id, deferred)
        if (!enqueue(command)) {
            // Shutdown already requested: it owns closing every session.
            // Await it (retrying it if a previous shutdown failed during
            // release) instead of reporting success while this session
            // may still be open native-side. Batch 2C review fix.
            withContext(NonCancellable) { requestShutdown().await() }
            return
        }
        // Once accepted, resource release must finish even if caller cancels.
        withContext(NonCancellable) { deferred.await() }
    }

    fun requestClose(id: PdfiumSessionId) {
        if (!enqueue(Command.Close(id, CompletableDeferred()))) {
            // Shutdown owns the close; retry it if it previously failed.
            requestShutdown()
        }
    }

    /** Test/lifecycle shutdown: closes sessions in FIFO order, then stops. */
    suspend fun shutdownAndAwait() {
        val deferred = requestShutdown()
        withContext(NonCancellable) { deferred.await() }
        consumer.join()
        dispatcher.close()
    }

    override fun close() {
        requestShutdown()
    }

    private fun requestShutdown(): CompletableDeferred<Unit> =
        synchronized(acceptanceLock) {
            if (shutdownFailed.compareAndSet(true, false)) {
                // A previous shutdown failed during release and the consumer
                // is still alive: allow a fresh retry instead of stranding
                // sessions whose native close failed.
                shutdownDeferred = CompletableDeferred()
                shutdownRequested.set(false)
            }
            if (shutdownRequested.compareAndSet(false, true)) {
                val command = Command.Shutdown(shutdownDeferred)
                command.sequence = nextSequence.incrementAndGet()
                commands.trySend(command)
            }
            shutdownDeferred
        }

    private fun enqueue(command: Command): Boolean = synchronized(acceptanceLock) {
        if (shutdownRequested.get()) {
            false
        } else {
            command.sequence = nextSequence.incrementAndGet()
            commands.trySend(command).isSuccess
        }
    }

    private fun cleanupUnaccepted(resource: Closeable, password: ByteArray?) {
        try {
            runCatching { resource.close() }
        } finally {
            password?.fill(0)
        }
    }

    private fun process(command: Command): Boolean = when (command) {
        is Command.Open -> { processOpen(command); false }
        is Command.PageCount -> { processPageCount(command); false }
        is Command.PageSize -> { processPageSize(command); false }
        is Command.RenderPage -> { processRenderPage(command); false }
        is Command.SearchPage -> { processSearchPage(command); false }
        is Command.Export -> { processExport(command); false }
        is Command.Build -> { processBuild(command); false }
        is Command.CreatePdfFromJpegs -> {
            processCreatePdfFromJpegs(command); false
        }
        is Command.SessionOp<*> -> { processSessionOp(command); false }
        is Command.Close -> { processClose(command); false }
        is Command.Shutdown -> processShutdown(command)
    }

    private fun processOpen(command: Command.Open) {
        if (command.cancelRequested.get()) {
            cleanupUnaccepted(command.resource, command.password)
            command.deferred.cancel()
            return
        }
        val id = PdfiumSessionId(
            actorEpoch = actorEpoch,
            value = nextSessionValue.incrementAndGet(),
            generation = nextGeneration.incrementAndGet()
        )
        val record = SessionRecord(id, PdfiumSessionState.OPENING, command.resource)
        sessions[id] = record
        try {
            if (!libraryAcquired) {
                bridge.acquireLibrary()
                libraryAcquired = true
            }
            libraryLeases++
            record.leaseHeld = true
            val document = bridge.openDocument(command.resource, command.password)
            // Record a positive token before validating pageCount, so a
            // BridgeDocument(token > 0, pageCount < 0) is closed in the
            // failure path instead of leaking the native document.
            if (document.token > 0L) record.token = document.token
            require(document.token > 0L && document.pageCount >= 0) {
                "Invalid bridge document"
            }
            record.pageCount = document.pageCount
            record.state = PdfiumSessionState.OPEN
            // Wipe before completing the deferred so a resumed caller can
            // never observe the password still present after open returns.
            command.password?.fill(0)
            if (!command.tryComplete()) {
                if (releaseSession(record)) sessions.remove(id)
                command.deferred.cancel()
            } else {
                command.deferred.complete(
                    PdfiumActorSession(id, document.pageCount, this)
                )
            }
        } catch (e: Throwable) {
            record.state = PdfiumSessionState.FAILED
            // Release anything partially acquired exactly once. If closing
            // a partial native document fails, retain the record, resource
            // and library lease for shutdown retry; never release the
            // lease/library under a possibly still-open document.
            if (releaseSession(record)) {
                sessions.remove(id)
            }
            command.password?.fill(0)
            if (command.cancelRequested.get()) {
                command.deferred.cancel()
            } else {
                command.deferred.completeExceptionally(
                    e as? PdfiumActorException
                        ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
                )
            }
        } finally {
            command.password?.fill(0)
        }
    }

    private fun processPageCount(command: Command.PageCount) {
        if (command.cancelRequested.get()) {
            command.deferred.cancel()
            return
        }
        val record = sessions[command.id]
        val token = record?.token
        if (record == null || record.state != PdfiumSessionState.OPEN || token == null) {
            command.deferred.completeExceptionally(
                PdfiumActorException(PdfiumError.INVALID_HANDLE)
            )
            return
        }
        try {
            val count = bridge.pageCount(token)
            require(count >= 0) { "Invalid bridge page count" }
            record.pageCount = count
            if (command.cancelRequested.get()) command.deferred.cancel()
            else command.deferred.complete(count)
        } catch (e: Throwable) {
            command.deferred.completeExceptionally(
                e as? PdfiumActorException ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
            )
        }
    }

    private fun processPageSize(command: Command.PageSize) {
        if (command.cancelRequested.get()) {
            command.deferred.cancel()
            return
        }
        val record = sessions[command.id]
        val token = record?.token
        if (record == null || record.state != PdfiumSessionState.OPEN || token == null ||
            command.pageIndex < 0
        ) {
            command.deferred.completeExceptionally(
                PdfiumActorException(PdfiumError.INVALID_HANDLE)
            )
            return
        }
        try {
            val size = bridge.pageSize(token, command.pageIndex)
            require(
                size.widthPoints.isFinite() && size.widthPoints > 0f &&
                    size.heightPoints.isFinite() && size.heightPoints > 0f
            ) { "Invalid bridge page size" }
            if (command.cancelRequested.get()) command.deferred.cancel()
            else command.deferred.complete(size)
        } catch (e: Throwable) {
            command.deferred.completeExceptionally(
                e as? PdfiumActorException ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
            )
        }
    }

    private fun processRenderPage(command: Command.RenderPage) {
        if (command.cancelRequested.get()) {
            command.deferred.cancel()
            return
        }
        val record = sessions[command.id]
        val token = record?.token
        if (record == null || record.state != PdfiumSessionState.OPEN || token == null ||
            command.pageIndex < 0 || command.widthPx <= 0 || command.heightPx <= 0 ||
            command.widthPx.toLong() * command.heightPx.toLong() > Int.MAX_VALUE
        ) {
            command.deferred.completeExceptionally(
                PdfiumActorException(PdfiumError.INVALID_HANDLE)
            )
            return
        }
        try {
            val page = bridge.renderPage(
                token, command.pageIndex, command.widthPx, command.heightPx
            )
            require(
                page.pageIndex == command.pageIndex &&
                    page.widthPx == command.widthPx &&
                    page.heightPx == command.heightPx &&
                    page.argbPixels.size.toLong() ==
                    command.widthPx.toLong() * command.heightPx.toLong()
            ) { "Invalid bridge rendered page" }
            if (command.cancelRequested.get()) command.deferred.cancel()
            else command.deferred.complete(page)
        } catch (e: Throwable) {
            command.deferred.completeExceptionally(
                e as? PdfiumActorException ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
            )
        }
    }

    private fun processSearchPage(command: Command.SearchPage) {
        if (command.cancelRequested.get()) {
            command.deferred.cancel()
            return
        }
        val record = sessions[command.id]
        val token = record?.token
        if (record == null || record.state != PdfiumSessionState.OPEN || token == null ||
            command.pageIndex < 0 || !isValidPdfiumSearchQuery(command.query)
        ) {
            command.deferred.completeExceptionally(
                PdfiumActorException(PdfiumError.INVALID_HANDLE)
            )
            return
        }
        try {
            val result = bridge.searchPage(token, command.pageIndex, command.query)
            // PdfiumSearchPageResult/PdfiumSearchRect init already enforce
            // count consistency, caps, finiteness and rect ordering;
            // the actor additionally pins the result to this page.
            require(result.pageIndex == command.pageIndex) {
                "Invalid bridge search result"
            }
            if (command.cancelRequested.get()) command.deferred.cancel()
            else command.deferred.complete(result)
        } catch (e: Throwable) {
            if (command.cancelRequested.get()) {
                command.deferred.cancel()
            } else {
                command.deferred.completeExceptionally(
                    e as? PdfiumActorException
                        ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
                )
            }
        }
    }

    private fun processExport(command: Command.Export) {
        // The actor owns the destination from submission; close it on
        // every path, after the bridge is done with its descriptor.
        // Completion is delivered only after the destination is
        // closed (finally below): a resumed caller must never
        // observe its destination still open.
        var completion: () -> Unit = { command.deferred.cancel() }
        try {
            if (command.cancelRequested.get()) {
                completion = { command.deferred.cancel() }
                return
            }
            val record = sessions[command.id]
            val token = record?.token
            if (record == null || record.state != PdfiumSessionState.OPEN ||
                token == null ||
                !isValidPdfiumExportAnnotations(command.annotations) ||
                command.annotations.any { it.pageIndex >= record.pageCount }
            ) {
                completion = { command.deferred.completeExceptionally(
                    PdfiumActorException(PdfiumError.INVALID_HANDLE)
                ) }
                return
            }
            try {
                val result = bridge.exportAnnotatedCopy(
                    token, command.destination, command.annotations
                )
                require(result.annotationCount == command.annotations.size) {
                    "Invalid bridge export result"
                }
                if (command.cancelRequested.get()) completion = { command.deferred.cancel() }
                else completion = { command.deferred.complete(result) }
            } catch (e: Throwable) {
                if (command.cancelRequested.get()) {
                    completion = { command.deferred.cancel() }
                } else {
                    completion = { command.deferred.completeExceptionally(
                        e as? PdfiumActorException
                            ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
                    ) }
                }
            }
        } finally {
            runCatching { command.destination.close() }
            completion()
        }
    }

    private fun processBuild(command: Command.Build) {
        // Completion is delivered only after the destination is
        // closed (finally below): a resumed caller must never
        // observe its destination still open.
        var completion: () -> Unit = { command.deferred.cancel() }
        try {
            if (command.cancelRequested.get()) {
                completion = { command.deferred.cancel() }
                return
            }
            val plans = command.sources.map { it.second }
            val bridgeSources = ArrayList<PdfiumBridgePort.BridgePageSource>()
            var valid = isValidPdfiumBuildPlan(plans)
            if (valid) {
                for ((id, items) in command.sources) {
                    val record = sessions[id]
                    val token = record?.token
                    if (record == null || record.state != PdfiumSessionState.OPEN ||
                        token == null || token <= 0L ||
                        items.any { it.pageIndex >= record.pageCount }
                    ) {
                        valid = false
                        break
                    }
                    bridgeSources.add(
                        PdfiumBridgePort.BridgePageSource(token, items)
                    )
                }
            }
            if (!valid) {
                completion = { command.deferred.completeExceptionally(
                    PdfiumActorException(PdfiumError.INVALID_HANDLE)
                ) }
                return
            }
            val total = plans.sumOf { it.size }
            try {
                val result = bridge.buildDocument(
                    bridgeSources, command.destination
                ) { done, _ ->
                    !command.cancelRequested.get() &&
                        runCatching { command.onProgress(done, total) }
                            .getOrDefault(false)
                }
                require(result.pageCount == total) { "Invalid bridge build result" }
                if (command.cancelRequested.get()) completion = { command.deferred.cancel() }
                else completion = { command.deferred.complete(result) }
            } catch (e: Throwable) {
                if (command.cancelRequested.get() ||
                    e is CancellationException
                ) {
                    // Bridge aborted via the progress callback: that is
                    // cancellation, never an UNKNOWN failure.
                    completion = { command.deferred.cancel() }
                } else {
                    completion = { command.deferred.completeExceptionally(
                        e as? PdfiumActorException
                            ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
                    ) }
                }
            }
        } finally {
            runCatching { command.destination.close() }
            completion()
        }
    }

    private fun processCreatePdfFromJpegs(
        command: Command.CreatePdfFromJpegs
    ) {
        // The actor owns the destination from submission; close it on
        // every path, after the bridge is done with its descriptor.
        // Completion is delivered only after the destination is
        // closed (finally below): a resumed caller must never
        // observe its destination still open.
        var completion: () -> Unit = { command.deferred.cancel() }
        try {
            if (command.cancelRequested.get()) {
                completion = { command.deferred.cancel() }
                return
            }
            if (!isValidPdfiumJpegPages(command.pages, command.mode)) {
                completion = { command.deferred.completeExceptionally(
                    PdfiumActorException(PdfiumError.INVALID_HANDLE)
                ) }
                return
            }
            val total = command.pages.size
            // Session-less library lease: acquire on first use, hold
            // for exactly this command, then release if idle. Open
            // sessions hold their own leases, so this never releases
            // the library under them, and a failed release is left
            // for the next idle point / shutdown retry instead of
            // failing a creation whose file is already written.
            var leaseHeld = false
            try {
                if (!libraryAcquired) {
                    bridge.acquireLibrary()
                    libraryAcquired = true
                }
                libraryLeases++
                leaseHeld = true
                val result = bridge.createPdfFromJpegs(
                    command.pages, command.mode, command.destination
                ) { done, _ ->
                    !command.cancelRequested.get() &&
                        runCatching { command.onProgress(done, total) }
                            .getOrDefault(false)
                }
                require(result.pageCount == total) {
                    "Invalid bridge JPEG-PDF result"
                }
                if (command.cancelRequested.get()) completion = { command.deferred.cancel() }
                else completion = { command.deferred.complete(result) }
            } catch (e: Throwable) {
                if (command.cancelRequested.get() ||
                    e is CancellationException
                ) {
                    // Bridge aborted via the progress callback: that
                    // is cancellation, never an UNKNOWN failure.
                    completion = { command.deferred.cancel() }
                } else {
                    completion = { command.deferred.completeExceptionally(
                        e as? PdfiumActorException
                            ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
                    ) }
                }
            } finally {
                if (leaseHeld) {
                    libraryLeases--
                    releaseLibraryIfIdle()
                }
            }
        } finally {
            runCatching { command.destination.close() }
            completion()
        }
    }

    private fun <T> processSessionOp(command: Command.SessionOp<T>) {
        // The actor owns the destination (saveCopy) from submission;
        // close it on every path, after the bridge is done with it.
        // Completion is delivered only after the destination is
        // closed (finally below): a resumed caller must never
        // observe its destination still open.
        var completion: () -> Unit = { command.deferred.cancel() }
        try {
            if (command.cancelRequested.get()) {
                completion = { command.deferred.cancel() }
                return
            }
            val record = sessions[command.id]
            val token = record?.token
            if (record == null || record.state != PdfiumSessionState.OPEN ||
                token == null || token <= 0L || !command.validate(record)
            ) {
                completion = { command.deferred.completeExceptionally(
                    PdfiumActorException(PdfiumError.INVALID_HANDLE)
                ) }
                return
            }
            try {
                val result = command.run(token)
                require(command.validateResult(result)) {
                    "Invalid bridge session-op result"
                }
                if (command.cancelRequested.get()) completion = { command.deferred.cancel() }
                else completion = { command.deferred.complete(result) }
            } catch (e: Throwable) {
                if (command.cancelRequested.get()) {
                    completion = { command.deferred.cancel() }
                } else {
                    completion = { command.deferred.completeExceptionally(
                        e as? PdfiumActorException
                            ?: PdfiumActorException(PdfiumError.UNKNOWN, e)
                    ) }
                }
            }
        } finally {
            if (command.destination != null) {
                runCatching { command.destination.close() }
            }
            completion()
        }
    }

    private fun processClose(command: Command.Close) {
        val record = sessions[command.id]
        if (record == null || record.state == PdfiumSessionState.CLOSED) {
            sessions.remove(command.id)
            command.deferred.complete(Unit)
            return
        }
        if (releaseSession(record)) {
            sessions.remove(command.id)
            command.deferred.complete(Unit)
        } else {
            // Native close failed: session, resource and lease are retained
            // in CLOSING state so a later close/shutdown can retry. The
            // failure is surfaced, never swallowed as success.
            command.deferred.completeExceptionally(
                PdfiumActorException(PdfiumError.UNKNOWN, record.lastReleaseCause)
            )
        }
    }

    /** Returns true only when shutdown completed and consumer may stop. */
    private fun processShutdown(command: Command.Shutdown): Boolean {
        val records = sessions.values.toList()
        var allReleased = true
        for (record in records) {
            if (record.state == PdfiumSessionState.CLOSED) {
                sessions.remove(record.id)
            } else if (releaseSession(record)) {
                sessions.remove(record.id)
            } else {
                allReleased = false
            }
        }
        // A failed library release is also a failed shutdown: never
        // report success (or stop the consumer) while the library was
        // not actually released. Retry remains possible. Batch 2C fix.
        if (!allReleased || !releaseLibraryIfIdle()) {
            shutdownFailed.set(true)
            command.deferred.completeExceptionally(
                PdfiumActorException(
                    PdfiumError.UNKNOWN,
                    records.firstNotNullOfOrNull { it.lastReleaseCause }
                        ?: libraryReleaseCause
                )
            )
            return false
        }
        commands.close()
        command.deferred.complete(Unit)
        return true
    }

    /**
     * Consumer-only release. Returns false if native close failed, in
     * which case token, resource and lease are all retained for retry and
     * the library is not released. Resource/lease release happens only
     * after native close succeeds, and each exactly once.
     */
    private fun releaseSession(record: SessionRecord): Boolean {
        if (record.state == PdfiumSessionState.CLOSED) return true
        record.state = PdfiumSessionState.CLOSING
        val token = record.token
        if (token != null) {
            try {
                bridge.closeDocument(token)
            } catch (e: Throwable) {
                record.lastReleaseCause = e
                return false
            }
            record.token = null
        }
        if (!record.resourceReleased) {
            record.resourceReleased = true
            runCatching { record.resource.close() }
        }
        record.state = PdfiumSessionState.CLOSED
        if (record.leaseHeld) {
            record.leaseHeld = false
            if (libraryLeases > 0) libraryLeases--
        }
        releaseLibraryIfIdle()
        return true
    }

    /** True when the library is released or was never acquired. */
    private fun releaseLibraryIfIdle(): Boolean {
        if (libraryAcquired && libraryLeases == 0) {
            try {
                bridge.releaseLibrary()
                libraryAcquired = false
            } catch (e: Throwable) {
                libraryReleaseCause = e
                // Keep libraryAcquired=true so a later idle point retries;
                // never claim the library was released when it was not.
                return false
            }
        }
        return !libraryAcquired
    }

    private class SessionRecord(
        val id: PdfiumSessionId,
        var state: PdfiumSessionState,
        val resource: Closeable
    ) {
        var token: Long? = null
        var pageCount: Int = 0
        var resourceReleased: Boolean = false
        var leaseHeld: Boolean = false
        var lastReleaseCause: Throwable? = null
    }

    private sealed interface Command {
        var sequence: Long

        class Open(
            val resource: Closeable,
            val password: ByteArray?,
            val deferred: CompletableDeferred<PdfiumActorSession>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
            private val outcome = AtomicReference(Outcome.ACTIVE)

            fun tryCancel(): Boolean {
                val cancelled = outcome.compareAndSet(Outcome.ACTIVE, Outcome.CANCELLED)
                if (cancelled) cancelRequested.set(true)
                return cancelled
            }

            fun tryComplete(): Boolean =
                outcome.compareAndSet(Outcome.ACTIVE, Outcome.COMPLETED)

            private enum class Outcome { ACTIVE, CANCELLED, COMPLETED }
        }

        class PageCount(
            val id: PdfiumSessionId,
            val deferred: CompletableDeferred<Int>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class PageSize(
            val id: PdfiumSessionId,
            val pageIndex: Int,
            val deferred: CompletableDeferred<PdfiumPageSize>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class RenderPage(
            val id: PdfiumSessionId,
            val pageIndex: Int,
            val widthPx: Int,
            val heightPx: Int,
            val deferred: CompletableDeferred<PdfiumRenderedPage>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class SearchPage(
            val id: PdfiumSessionId,
            val pageIndex: Int,
            val query: String,
            val deferred: CompletableDeferred<PdfiumSearchPageResult>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class Export(
            val id: PdfiumSessionId,
            val destination: Closeable,
            val annotations: List<PdfiumVectorAnnotation>,
            val deferred: CompletableDeferred<PdfiumExportResult>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class Build(
            val sources: List<Pair<PdfiumSessionId, List<PdfiumPagePlanItem>>>,
            val destination: Closeable,
            val onProgress: (done: Int, total: Int) -> Boolean,
            val deferred: CompletableDeferred<PdfiumBuildResult>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class CreatePdfFromJpegs(
            val pages: List<PdfiumJpegPage>,
            val mode: PdfiumJpegPageSizeMode,
            val destination: Closeable,
            val onProgress: (done: Int, total: Int) -> Boolean,
            val deferred: CompletableDeferred<PdfiumBuildResult>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class SessionOp<T>(
            val id: PdfiumSessionId,
            val destination: Closeable?,
            val validate: (SessionRecord) -> Boolean,
            val run: (token: Long) -> T,
            val validateResult: (T) -> Boolean,
            val deferred: CompletableDeferred<T>
        ) : Command {
            override var sequence: Long = 0
            val cancelRequested = AtomicBoolean(false)
        }

        class Close(
            val id: PdfiumSessionId,
            val deferred: CompletableDeferred<Unit>
        ) : Command {
            override var sequence: Long = 0
        }

        class Shutdown(
            val deferred: CompletableDeferred<Unit>
        ) : Command {
            override var sequence: Long = 0
        }
    }

    private companion object {
        val NEXT_ACTOR_EPOCH = AtomicLong(0)
    }
}
