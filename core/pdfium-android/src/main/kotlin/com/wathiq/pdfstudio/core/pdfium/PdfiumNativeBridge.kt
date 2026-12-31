package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong

/**
 * Raw JNI surface. Internal to this module and, since batch 2B, invoked
 * exclusively by [PdfiumNativeBridgePort] on the single PdfiumActor thread.
 * No other Kotlin code may call these functions directly.
 */
internal object PdfiumNativeBridge {

    init {
        System.loadLibrary("pdfium")
        System.loadLibrary("wathiq_pdfium")
    }

    external fun nativeInitLibrary(): Int
    external fun nativeReleaseLibrary()
    external fun nativeLastError(): Int
    external fun nativeOpenDocument(fd: Int, fileSize: Long, password: ByteArray?): Long
    external fun nativePageCount(token: Long): Int
    external fun nativePageSize(token: Long, pageIndex: Int): FloatArray?
    external fun nativeRenderPage(
        token: Long,
        pageIndex: Int,
        width: Int,
        height: Int
    ): IntArray?

    /**
     * Searches one page for [queryUtf16] (UTF-16 code units, no NUL
     * terminator; native must not retain the array). [flags] is the
     * PDFium search-flags bitmask; the bridge always passes 0.
     *
     * On success returns the grouped wire format
     * `[matchCount, truncated, rectCount0, left, top, right, bottom, ...,
     * rectCount1, ...]`: [truncated] is exactly 0 or 1, each match is
     * preceded by its own rect count, and the array ends exactly after
     * the last match's rects. A rect count of 0 (a match with no
     * readable highlight geometry) is skipped by the parser instead of
     * failing the page. Rect coordinates are PDF points with origin at
     * the page's bottom-left; PDFium may report a rect with
     * `left > right` or `bottom > top` (e.g. rotated text), so the
     * parser normalizes each pair to `left <= right`,
     * `bottom <= top`. Returns null on failure, with
     * [nativeLastError] classifying it.
     */
    external fun nativeSearchPage(
        token: Long,
        pageIndex: Int,
        queryUtf16: CharArray,
        flags: Int
    ): FloatArray?
    /**
     * Writes a copy of the document with the encoded vector annotations
     * embedded to [destinationFd] (a writable regular file, truncated
     * and rewritten; must not be the source file). Wire format is
     * produced by [encodePdfiumExportAnnotations]. Returns bytes
     * written (> 0), or -1 on failure with [nativeLastError] set; the
     * destination may then be empty or partially written. The live
     * document is restored without the annotations before returning,
     * on success and on failure; the source file is never written.
     */
    external fun nativeExportAnnotatedCopy(
        token: Long,
        destinationFd: Int,
        wireInts: IntArray,
        wireFloats: FloatArray
    ): Long

    /**
     * Builds a new PDF by importing planned pages from [tokens] (one per
     * source, in order) via FPDF_ImportPagesByIndex and saving to
     * [destinationFd]. Wire ints: `[sourceCount, totalPages, then per
     * source: itemCount, (pageIndex, rotationDelta) * itemCount]`.
     * [progress] (nullable) is called on this same thread after each
     * imported run; returning false aborts before saving. Returns bytes
     * written (> 0) or -1 with [nativeLastError] set; -2 means aborted
     * by the progress callback. Sources are never written.
     */
    external fun nativeBuildDocument(
        tokens: LongArray,
        wireInts: IntArray,
        destinationFd: Int,
        progress: PdfiumProgressCallback?
    ): Long

    /**
     * Creates a new PDF with one page per JPEG in [jpegs] (in
     * order), each embedded unchanged as a DCTDecode stream
     * (FPDFPage_New + FPDFPageObj_NewImageObj +
     * FPDFImageObj_LoadJpegFileInline + FPDFPageObj_SetMatrix), and
     * saves it to [destinationFd] (a writable regular file,
     * truncated only once the document is ready to save). Wire
     * ints: `[pageCount, then per page: jpegBytes, widthPx,
     * heightPx]`; wire floats per page: `[pageWidthPoints,
     * pageHeightPoints, imageXPoints, imageYPoints,
     * imageWidthPoints, imageHeightPoints]`. The declared pixel
     * dimensions are verified against each JPEG header natively.
     * [progress] (nullable) is called on this same thread after
     * each page; returning false aborts before saving. Returns
     * bytes written (> 0) or -1 with [nativeLastError] set; -2
     * means aborted by the progress callback. Native must not
     * retain any array.
     */
    external fun nativeCreatePdfFromJpegs(
        jpegs: Array<ByteArray>,
        wireInts: IntArray,
        wireFloats: FloatArray,
        destinationFd: Int,
        progress: PdfiumProgressCallback?
    ): Long

    /**
     * Lists the image XObjects on one page. On success returns
     * `[count, then 8 doubles per image: objectIndex, widthPx,
     * heightPx, rawBytes, filterCode, hasTransparency,
     * boundsWidthPoints, boundsHeightPoints]` with filterCode
     * 0=NONE, 1=DCT, 2=FLATE, 3=JPX, 4=JBIG2, 5=CCITT, 6=OTHER and
     * hasTransparency exactly 0 or 1. Returns null on failure, with
     * [nativeLastError] classifying it.
     */
    external fun nativePageImages(token: Long, pageIndex: Int): DoubleArray?

    /**
     * Decodes the image at [objectIndex] on one page. On success
     * returns `[widthPx, heightPx, then widthPx*heightPx packed ARGB
     * pixels, row-major, top row first]`. Returns null on failure
     * (including a non-image object), with [nativeLastError] set.
     */
    external fun nativeImagePixels(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): IntArray?

    /**
     * Returns the raw encoded stream bytes of the image at
     * [objectIndex] (non-empty on success), or null on failure with
     * [nativeLastError] set.
     */
    external fun nativeImageRaw(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): ByteArray?

    /**
     * Replaces the image at [objectIndex] with the JPEG in [jpeg]
     * (native must not retain the array) in the live in-memory
     * document only; the source file is never written. Returns 1
     * when replaced, 0 when the object is not a replaceable image,
     * or -1 on failure with [nativeLastError] set.
     */
    external fun nativeReplaceImageJpeg(
        token: Long,
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Int

    /**
     * Extracts every text character of one page. On success returns
     * `[count, then 5 floats per char: unicode, left, top, right,
     * bottom]` in PDF points (origin bottom-left); unicode is a code
     * point, 0 when unmapped. Returns null on failure, with
     * [nativeLastError] classifying it.
     */
    external fun nativeExtractText(token: Long, pageIndex: Int): FloatArray?

    /**
     * Saves a copy of the live document (including in-memory image
     * replacements) to [destinationFd] (a writable regular file,
     * truncated and rewritten; must not be the source file),
     * preserving encryption (no FPDF_REMOVE_SECURITY); signatures
     * are invalidated by the re-save. Returns bytes written (> 0),
     * or -1 on failure with [nativeLastError] set; the destination
     * may then be empty or partially written.
     */
    external fun nativeSaveCopy(token: Long, destinationFd: Int): Long

    /**
     * Adds a real text layer to the live in-memory document only;
     * the source file is never written. Wire format is produced by
     * [encodePdfiumTextLayer]; [fontBytes] is a TrueType font loaded
     * with FPDFText_LoadFont as a CID font (native must not retain
     * any array). Returns the number of items added (the encoded
     * count, or 0 for an empty layer), or -1 on failure with
     * [nativeLastError] set and every object this call inserted
     * rolled back, so the document is left as it was.
     */
    external fun nativeAddTextLayer(
        token: Long,
        wireInts: IntArray,
        wireFloats: FloatArray,
        textUtf16: CharArray,
        fontBytes: ByteArray
    ): Int

    external fun nativeCloseDocument(token: Long): Int
}

/** JNI progress/abort callback; invoked only on the actor thread. */
internal class PdfiumProgressCallback(
    private val fn: (done: Int, total: Int) -> Boolean
) {
    fun onProgress(done: Int, total: Int): Boolean = fn(done, total)
}

/** Descriptor data needed by the real bridge, without exposing it publicly. */
internal interface PdfiumDescriptorResource : Closeable {
    val fd: Int
    val fileSize: Long
    fun isSeekable(): Boolean
}

/** Injectable native surface so adapter sequencing is unit-testable on JVM. */
internal interface PdfiumNativeFunctions {
    fun initLibrary(): Int
    fun releaseLibrary()
    fun lastError(): Int
    fun openDocument(fd: Int, fileSize: Long, password: ByteArray?): Long
    fun pageCount(token: Long): Int

    /**
     * Defaults return null (the native failure signal) so existing test
     * fakes still compile; only the real implementation renders.
     * [pageSize] returns `[widthPoints, heightPoints]` on success.
     */
    fun pageSize(token: Long, pageIndex: Int): FloatArray? = null

    fun renderPage(token: Long, pageIndex: Int, width: Int, height: Int): IntArray? = null

    /**
     * Same default contract as [pageSize]/[renderPage]. Wire format is
     * documented on [PdfiumNativeBridge.nativeSearchPage].
     */
    fun searchPage(
        token: Long,
        pageIndex: Int,
        queryUtf16: CharArray,
        flags: Int
    ): FloatArray? = null

    /** Same default contract as [pageSize]/[renderPage]. */
    fun exportAnnotatedCopy(
        token: Long,
        destinationFd: Int,
        wireInts: IntArray,
        wireFloats: FloatArray
    ): Long = -1L

    /** Same default contract as [pageSize]/[renderPage]. */
    fun buildDocument(
        tokens: LongArray,
        wireInts: IntArray,
        destinationFd: Int,
        progress: PdfiumProgressCallback?
    ): Long = -1L

    /** Same default contract as [pageSize]/[renderPage]. */
    fun createPdfFromJpegs(
        jpegs: Array<ByteArray>,
        wireInts: IntArray,
        wireFloats: FloatArray,
        destinationFd: Int,
        progress: PdfiumProgressCallback?
    ): Long = -1L

    /** Same default contract as [pageSize]/[renderPage]. */
    fun pageImages(token: Long, pageIndex: Int): DoubleArray? = null

    /** Same default contract as [pageSize]/[renderPage]. */
    fun imagePixels(token: Long, pageIndex: Int, objectIndex: Int): IntArray? =
        null

    /** Same default contract as [pageSize]/[renderPage]. */
    fun imageRaw(token: Long, pageIndex: Int, objectIndex: Int): ByteArray? =
        null

    /** Same default contract as [pageSize]/[renderPage]. */
    fun replaceImageJpeg(
        token: Long,
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Int = -1

    /** Same default contract as [pageSize]/[renderPage]. */
    fun extractText(token: Long, pageIndex: Int): FloatArray? = null

    /** Same default contract as [pageSize]/[renderPage]. */
    fun saveCopy(token: Long, destinationFd: Int): Long = -1L

    /** Same default contract as [pageSize]/[renderPage]. */
    fun addTextLayer(
        token: Long,
        wireInts: IntArray,
        wireFloats: FloatArray,
        textUtf16: CharArray,
        fontBytes: ByteArray
    ): Int = -1

    fun closeDocument(token: Long): Int
}

internal object RealPdfiumNativeFunctions : PdfiumNativeFunctions {
    override fun initLibrary(): Int = PdfiumNativeBridge.nativeInitLibrary()
    override fun releaseLibrary() = PdfiumNativeBridge.nativeReleaseLibrary()
    override fun lastError(): Int = PdfiumNativeBridge.nativeLastError()
    override fun openDocument(fd: Int, fileSize: Long, password: ByteArray?): Long =
        PdfiumNativeBridge.nativeOpenDocument(fd, fileSize, password)
    override fun pageCount(token: Long): Int = PdfiumNativeBridge.nativePageCount(token)
    override fun pageSize(token: Long, pageIndex: Int): FloatArray? =
        PdfiumNativeBridge.nativePageSize(token, pageIndex)
    override fun renderPage(
        token: Long,
        pageIndex: Int,
        width: Int,
        height: Int
    ): IntArray? = PdfiumNativeBridge.nativeRenderPage(token, pageIndex, width, height)
    override fun searchPage(
        token: Long,
        pageIndex: Int,
        queryUtf16: CharArray,
        flags: Int
    ): FloatArray? =
        PdfiumNativeBridge.nativeSearchPage(token, pageIndex, queryUtf16, flags)
    override fun exportAnnotatedCopy(
        token: Long,
        destinationFd: Int,
        wireInts: IntArray,
        wireFloats: FloatArray
    ): Long = PdfiumNativeBridge.nativeExportAnnotatedCopy(
        token, destinationFd, wireInts, wireFloats
    )

    override fun buildDocument(
        tokens: LongArray,
        wireInts: IntArray,
        destinationFd: Int,
        progress: PdfiumProgressCallback?
    ): Long = PdfiumNativeBridge.nativeBuildDocument(
        tokens, wireInts, destinationFd, progress
    )

    override fun createPdfFromJpegs(
        jpegs: Array<ByteArray>,
        wireInts: IntArray,
        wireFloats: FloatArray,
        destinationFd: Int,
        progress: PdfiumProgressCallback?
    ): Long = PdfiumNativeBridge.nativeCreatePdfFromJpegs(
        jpegs, wireInts, wireFloats, destinationFd, progress
    )

    override fun pageImages(token: Long, pageIndex: Int): DoubleArray? =
        PdfiumNativeBridge.nativePageImages(token, pageIndex)

    override fun imagePixels(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): IntArray? =
        PdfiumNativeBridge.nativeImagePixels(token, pageIndex, objectIndex)

    override fun imageRaw(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): ByteArray? =
        PdfiumNativeBridge.nativeImageRaw(token, pageIndex, objectIndex)

    override fun replaceImageJpeg(
        token: Long,
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Int = PdfiumNativeBridge.nativeReplaceImageJpeg(
        token, pageIndex, objectIndex, jpeg
    )

    override fun extractText(token: Long, pageIndex: Int): FloatArray? =
        PdfiumNativeBridge.nativeExtractText(token, pageIndex)

    override fun saveCopy(token: Long, destinationFd: Int): Long =
        PdfiumNativeBridge.nativeSaveCopy(token, destinationFd)

    override fun addTextLayer(
        token: Long,
        wireInts: IntArray,
        wireFloats: FloatArray,
        textUtf16: CharArray,
        fontBytes: ByteArray
    ): Int = PdfiumNativeBridge.nativeAddTextLayer(
        token, wireInts, wireFloats, textUtf16, fontBytes
    )

    override fun closeDocument(token: Long): Int =
        PdfiumNativeBridge.nativeCloseDocument(token)
}

/**
 * Encodes annotations for [PdfiumNativeBridge.nativeExportAnnotatedCopy].
 * Ints: `[count, then per annotation: kind, pageIndex, argb, fillArgb,
 * hasFill, pointCount]` with kind 1 = ink, 2 = rectangle, 3 = highlight
 * (fill/pointCount are 0 where unused). Floats, in the same annotation
 * order: ink = `[strokeWidth, x0, y0, x1, y1, ...]`, rectangle and
 * highlight = `[strokeWidthOrZero, left, top, right, bottom]`.
 * Native re-validates every value; this encoder assumes the model
 * invariants and the export caps already hold.
 */
internal fun encodePdfiumExportAnnotations(
    annotations: List<PdfiumVectorAnnotation>
): Pair<IntArray, FloatArray> {
    val ints = IntArray(1 + annotations.size * 6)
    ints[0] = annotations.size
    var floatCount = 0
    for (annotation in annotations) {
        floatCount += when (annotation) {
            is PdfiumVectorAnnotation.Ink -> 1 + annotation.points.size * 2
            is PdfiumVectorAnnotation.Rectangle -> 5
            is PdfiumVectorAnnotation.Highlight -> 5
        }
    }
    val floats = FloatArray(floatCount)
    var intOffset = 1
    var floatOffset = 0
    for (annotation in annotations) {
        when (annotation) {
            is PdfiumVectorAnnotation.Ink -> {
                ints[intOffset] = 1
                ints[intOffset + 1] = annotation.pageIndex
                ints[intOffset + 2] = annotation.argb
                ints[intOffset + 5] = annotation.points.size
                floats[floatOffset++] = annotation.strokeWidthPoints
                for (point in annotation.points) {
                    floats[floatOffset++] = point.x
                    floats[floatOffset++] = point.y
                }
            }
            is PdfiumVectorAnnotation.Rectangle -> {
                ints[intOffset] = 2
                ints[intOffset + 1] = annotation.pageIndex
                ints[intOffset + 2] = annotation.strokeArgb
                ints[intOffset + 3] = annotation.fillArgb ?: 0
                ints[intOffset + 4] = if (annotation.fillArgb != null) 1 else 0
                floats[floatOffset++] = annotation.strokeWidthPoints
                floatOffset = putRect(floats, floatOffset, annotation.rect)
            }
            is PdfiumVectorAnnotation.Highlight -> {
                ints[intOffset] = 3
                ints[intOffset + 1] = annotation.pageIndex
                ints[intOffset + 2] = annotation.argb
                floats[floatOffset++] = 0f
                floatOffset = putRect(floats, floatOffset, annotation.rect)
            }
        }
        intOffset += 6
    }
    return ints to floats
}

private fun putRect(
    floats: FloatArray,
    offset: Int,
    rect: PdfiumAnnotationRect
): Int {
    floats[offset] = rect.left
    floats[offset + 1] = rect.top
    floats[offset + 2] = rect.right
    floats[offset + 3] = rect.bottom
    return offset + 4
}

/**
 * Encodes a text layer for [PdfiumNativeBridge.nativeAddTextLayer].
 * Ints: `[count, then per item: pageIndex, argb, coverArgb,
 * textLength]`; floats, in the same item order: `[left, top, right,
 * bottom, fontSizePoints]` per item; chars: every item's text as
 * UTF-16 code units concatenated in item order (each item's slice
 * is its declared textLength, no terminator). Native re-validates
 * every value and length; this encoder assumes the model invariants
 * and the text-layer caps already hold.
 */
internal fun encodePdfiumTextLayer(
    items: List<PdfiumTextLayerItem>
): Triple<IntArray, FloatArray, CharArray> {
    val ints = IntArray(1 + items.size * 4)
    ints[0] = items.size
    val floats = FloatArray(items.size * 5)
    var totalChars = 0
    for (item in items) totalChars += item.text.length
    val chars = CharArray(totalChars)
    var intOffset = 1
    var floatOffset = 0
    var charOffset = 0
    for (item in items) {
        ints[intOffset] = item.pageIndex
        ints[intOffset + 1] = item.argb
        ints[intOffset + 2] = item.coverArgb
        ints[intOffset + 3] = item.text.length
        intOffset += 4
        floats[floatOffset++] = item.left
        floats[floatOffset++] = item.top
        floats[floatOffset++] = item.right
        floats[floatOffset++] = item.bottom
        floats[floatOffset++] = item.fontSizePoints
        item.text.toCharArray(chars, charOffset)
        charOffset += item.text.length
    }
    return Triple(ints, floats, chars)
}

/**
 * Encodes JPEG pages for [PdfiumNativeBridge.nativeCreatePdfFromJpegs].
 * Ints: `[pageCount, then per page: jpegBytes, widthPx, heightPx]`;
 * floats per page: `[pageWidthPoints, pageHeightPoints,
 * imageXPoints, imageYPoints, imageWidthPoints, imageHeightPoints]`
 * from [pdfiumJpegPageGeometry]. The JPEG arrays are passed by
 * reference (the actor already snapshotted them); native copies
 * each one and retains none. Native re-validates every value; this
 * encoder assumes [isValidPdfiumJpegPages] already holds.
 */
internal fun encodePdfiumJpegPdf(
    pages: List<PdfiumJpegPage>,
    mode: PdfiumJpegPageSizeMode
): Triple<Array<ByteArray>, IntArray, FloatArray> {
    val jpegs = Array(pages.size) { pages[it].jpeg }
    val ints = IntArray(1 + pages.size * 3)
    ints[0] = pages.size
    val floats = FloatArray(pages.size * 6)
    pages.forEachIndexed { index, page ->
        ints[1 + index * 3] = page.jpeg.size
        ints[2 + index * 3] = page.widthPx
        ints[3 + index * 3] = page.heightPx
        val geometry = pdfiumJpegPageGeometry(page, mode)
        val offset = index * 6
        floats[offset] = geometry.pageWidthPoints
        floats[offset + 1] = geometry.pageHeightPoints
        floats[offset + 2] = geometry.imageXPoints
        floats[offset + 3] = geometry.imageYPoints
        floats[offset + 4] = geometry.imageWidthPoints
        floats[offset + 5] = geometry.imageHeightPoints
    }
    return Triple(jpegs, ints, floats)
}

/**
 * Real [PdfiumBridgePort] adapter.
 *
 * The actor is the serialization guarantee. As a second line of defence this
 * adapter binds itself to the first thread that uses it (the actor consumer)
 * and rejects every later call from another thread before touching JNI.
 * Therefore one port instance must live exactly as long as its one actor:
 * never reuse it with a second actor, and never call it directly first.
 * Passwords stay [ByteArray] end to end; no String copy is created here.
 */
internal class PdfiumNativeBridgePort(
    private val native: PdfiumNativeFunctions = RealPdfiumNativeFunctions
) : PdfiumBridgePort {

    private val boundThreadId = AtomicLong(UNBOUND)

    /** Diagnostic/test evidence: the one thread that has touched native code. */
    val nativeThreadId: Long get() = boundThreadId.get()

    override fun acquireLibrary() {
        assertActorThread()
        val result = native.initLibrary()
        if (result != 0) throw PdfiumActorException(mapNativeError(result))
    }

    override fun openDocument(
        resource: Closeable,
        password: ByteArray?
    ): PdfiumBridgePort.BridgeDocument {
        assertActorThread()
        val descriptor = resource as? PdfiumDescriptorResource
            ?: throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        // Read fd/size exactly once: a provider whose reported size
        // changes between reads must not pass an inconsistent length to
        // native code. Batch 2C review fix.
        val fd = descriptor.fd
        val fileSize = descriptor.fileSize
        if (fileSize <= 0L) {
            throw PdfiumActorException(PdfiumError.EMPTY_FILE)
        }
        if (!descriptor.isSeekable()) {
            throw PdfiumActorException(PdfiumError.NON_SEEKABLE_PROVIDER)
        }
        val token = native.openDocument(fd, fileSize, password)
        if (token == 0L) {
            throw PdfiumActorException(mapNativeError(native.lastError()))
        }
        val pageCount = native.pageCount(token)
        if (pageCount < 0) {
            val error = mapNativeError(native.lastError())
            // The actor still owns resource/lease/password cleanup; close the
            // partially opened native document here exactly once.
            runCatching { native.closeDocument(token) }
            throw PdfiumActorException(error)
        }
        return PdfiumBridgePort.BridgeDocument(token, pageCount)
    }

    override fun pageCount(token: Long): Int {
        assertActorThread()
        val count = native.pageCount(token)
        if (count < 0) throw PdfiumActorException(mapNativeError(native.lastError()))
        return count
    }

    override fun pageSize(token: Long, pageIndex: Int): PdfiumPageSize {
        assertActorThread()
        if (pageIndex < 0) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        val result = native.pageSize(token, pageIndex)
            ?: throw PdfiumActorException(mapNativeError(native.lastError()))
        if (result.size != 2 ||
            !result[0].isFinite() || result[0] <= 0f ||
            !result[1].isFinite() || result[1] <= 0f
        ) {
            throw PdfiumActorException(PdfiumError.UNKNOWN)
        }
        return PdfiumPageSize(result[0], result[1])
    }

    override fun renderPage(
        token: Long,
        pageIndex: Int,
        widthPx: Int,
        heightPx: Int
    ): PdfiumRenderedPage {
        assertActorThread()
        val pixelCount = widthPx.toLong() * heightPx.toLong()
        if (pageIndex < 0 || widthPx <= 0 || heightPx <= 0 ||
            pixelCount > Int.MAX_VALUE
        ) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        val pixels = native.renderPage(token, pageIndex, widthPx, heightPx)
            ?: throw PdfiumActorException(mapNativeError(native.lastError()))
        if (pixels.size.toLong() != pixelCount) {
            throw PdfiumActorException(PdfiumError.UNKNOWN)
        }
        return PdfiumRenderedPage(pageIndex, widthPx, heightPx, pixels)
    }

    override fun searchPage(
        token: Long,
        pageIndex: Int,
        query: String
    ): PdfiumSearchPageResult {
        assertActorThread()
        if (pageIndex < 0 || !isValidPdfiumSearchQuery(query)) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        val queryUtf16 = query.toCharArray()
        val result = try {
            native.searchPage(token, pageIndex, queryUtf16, SEARCH_FLAGS_NONE)
        } finally {
            queryUtf16.fill('\u0000')
        } ?: throw PdfiumActorException(mapNativeError(native.lastError()))
        return parseSearchResult(pageIndex, result)
    }

    /**
     * Parses the grouped wire format documented on
     * [PdfiumNativeBridge.nativeSearchPage], validating as it goes:
     * header present, match count finite/integral/in range, truncated
     * exactly 0 or 1, each per-match rect count finite/integral/>= 0,
     * cumulative rects within cap, enough entries remaining for every
     * declared rect, every coordinate finite, and no trailing entries
     * after the last match. Any violation is [PdfiumError.UNKNOWN].
     * Two native quirks are normalized rather than treated as errors:
     * a match with rect count 0 is skipped (and marks the result
     * truncated, since a real match was omitted), and each rect's
     * left/right and bottom/top pairs are ordered (`left <= right`,
     * `bottom <= top`). Coordinates are otherwise never clamped, and
     * native truncation is reported through
     * [PdfiumSearchPageResult.truncated], never hidden.
     */
    private fun parseSearchResult(
        pageIndex: Int,
        result: FloatArray
    ): PdfiumSearchPageResult {
        fun invalid(): Nothing =
            throw PdfiumActorException(PdfiumError.UNKNOWN)

        if (result.size < 2) invalid()
        val matchCount = exactCount(result[0], PDFIUM_SEARCH_MAX_MATCHES)
            ?: invalid()
        var truncated = when (result[1]) {
            0f -> false
            1f -> true
            else -> invalid()
        }

        val matches = ArrayList<List<PdfiumSearchRect>>(matchCount)
        var offset = 2
        var totalRects = 0
        repeat(matchCount) {
            if (offset >= result.size) invalid()
            val rectCount = exactCount(result[offset], PDFIUM_SEARCH_MAX_RECTS)
                ?: invalid()
            offset++
            if (rectCount == 0) {
                // Match without highlight geometry: skip it instead of
                // failing the whole page; the omission is incomplete
                // results, so report truncation.
                truncated = true
                return@repeat
            }
            totalRects += rectCount
            if (totalRects > PDFIUM_SEARCH_MAX_RECTS) invalid()
            if (result.size - offset < 4L * rectCount.toLong()) invalid()

            val rects = ArrayList<PdfiumSearchRect>(rectCount)
            repeat(rectCount) {
                val rawLeft = result[offset]
                val rawTop = result[offset + 1]
                val rawRight = result[offset + 2]
                val rawBottom = result[offset + 3]
                if (!rawLeft.isFinite() || !rawTop.isFinite() ||
                    !rawRight.isFinite() || !rawBottom.isFinite()
                ) {
                    invalid()
                }
                // PDFium can report inverted pairs (rotated text);
                // normalize ordering instead of rejecting the page.
                rects.add(
                    PdfiumSearchRect(
                        left = minOf(rawLeft, rawRight),
                        top = maxOf(rawTop, rawBottom),
                        right = maxOf(rawLeft, rawRight),
                        bottom = minOf(rawTop, rawBottom)
                    )
                )
                offset += 4
            }
            matches.add(rects)
        }
        if (offset != result.size) invalid()
        return PdfiumSearchPageResult(pageIndex, matches, truncated)
    }

    /** The count as an Int iff [value] is finite, integral and in range. */
    private fun exactCount(value: Float, max: Int): Int? {
        if (!value.isFinite() || value < 0f || value > max.toFloat()) {
            return null
        }
        val count = value.toInt()
        return if (count.toFloat() == value) count else null
    }

    override fun exportAnnotatedCopy(
        token: Long,
        destination: Closeable,
        annotations: List<PdfiumVectorAnnotation>
    ): PdfiumExportResult {
        assertActorThread()
        val descriptor = destination as? PdfiumDescriptorResource
            ?: throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        if (!isValidPdfiumExportAnnotations(annotations)) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        val (wireInts, wireFloats) = encodePdfiumExportAnnotations(annotations)
        val bytes = native.exportAnnotatedCopy(
            token, descriptor.fd, wireInts, wireFloats
        )
        if (bytes <= 0L) {
            throw PdfiumActorException(mapNativeError(native.lastError()))
        }
        return PdfiumExportResult(bytes, annotations.size)
    }

    override fun buildDocument(
        sources: List<PdfiumBridgePort.BridgePageSource>,
        destination: Closeable,
        onProgress: (done: Int, total: Int) -> Boolean
    ): PdfiumBuildResult {
        assertActorThread()
        val descriptor = destination as? PdfiumDescriptorResource
            ?: throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        if (!isValidPdfiumBuildPlan(sources.map { it.items }) ||
            sources.any { it.token <= 0L }
        ) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        val total = sources.sumOf { it.items.size }
        val tokens = LongArray(sources.size) { sources[it].token }
        val wire = IntArray(2 + sources.sumOf { 1 + it.items.size * 2 })
        wire[0] = sources.size
        wire[1] = total
        var offset = 2
        for (source in sources) {
            wire[offset++] = source.items.size
            for (item in source.items) {
                wire[offset++] = item.pageIndex
                wire[offset++] = item.rotationDeltaQuarterTurns
            }
        }
        val bytes = native.buildDocument(
            tokens, wire, descriptor.fd, PdfiumProgressCallback(onProgress)
        )
        if (bytes == -2L) {
            // Aborted by progress callback (cancellation): surface as a
            // cancellation so the actor discards instead of reporting a
            // bogus success/failure classification.
            throw kotlinx.coroutines.CancellationException("build aborted")
        }
        if (bytes <= 0L) {
            throw PdfiumActorException(mapNativeError(native.lastError()))
        }
        return PdfiumBuildResult(bytes, total)
    }

    override fun createPdfFromJpegs(
        pages: List<PdfiumJpegPage>,
        mode: PdfiumJpegPageSizeMode,
        destination: Closeable,
        onProgress: (done: Int, total: Int) -> Boolean
    ): PdfiumBuildResult {
        assertActorThread()
        val descriptor = destination as? PdfiumDescriptorResource
            ?: throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        if (!isValidPdfiumJpegPages(pages, mode)) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        val (jpegs, wireInts, wireFloats) = encodePdfiumJpegPdf(pages, mode)
        val bytes = native.createPdfFromJpegs(
            jpegs, wireInts, wireFloats, descriptor.fd,
            PdfiumProgressCallback(onProgress)
        )
        if (bytes == -2L) {
            // Aborted by progress callback (cancellation): surface
            // as a cancellation so the actor discards instead of
            // reporting a bogus success/failure classification.
            throw kotlinx.coroutines.CancellationException(
                "JPEG-PDF creation aborted"
            )
        }
        if (bytes <= 0L) {
            throw PdfiumActorException(mapNativeError(native.lastError()))
        }
        return PdfiumBuildResult(bytes, pages.size)
    }

    override fun pageImages(
        token: Long,
        pageIndex: Int
    ): List<PdfiumPageImageInfo> {
        assertActorThread()
        if (pageIndex < 0) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        val result = native.pageImages(token, pageIndex)
            ?: throw PdfiumActorException(mapNativeError(native.lastError()))
        return parsePageImages(result)
    }

    /**
     * Parses the wire format documented on
     * [PdfiumNativeBridge.nativePageImages], validating strictly:
     * exact length `1 + 8*count`, count and every integer field
     * finite, integral and in range, filter code 0..6, transparency
     * exactly 0 or 1, bounds finite and in range, and no duplicate
     * object index. Any violation is [PdfiumError.UNKNOWN].
     */
    private fun parsePageImages(result: DoubleArray): List<PdfiumPageImageInfo> {
        fun invalid(): Nothing =
            throw PdfiumActorException(PdfiumError.UNKNOWN)

        if (result.isEmpty()) invalid()
        val count = exactInt(result[0], 0, PDFIUM_PAGE_IMAGE_MAX_COUNT)
            ?: invalid()
        if (result.size.toLong() != 1L + 8L * count.toLong()) invalid()

        val images = ArrayList<PdfiumPageImageInfo>(count)
        val seenObjects = HashSet<Int>(count)
        var offset = 1
        repeat(count) {
            val objectIndex = exactInt(result[offset], 0, Int.MAX_VALUE)
                ?: invalid()
            val widthPx = exactInt(
                result[offset + 1], 1, PDFIUM_IMAGE_MAX_DIMENSION_PX
            ) ?: invalid()
            val heightPx = exactInt(
                result[offset + 2], 1, PDFIUM_IMAGE_MAX_DIMENSION_PX
            ) ?: invalid()
            val rawBytes = exactLong(
                result[offset + 3], 0L, PDFIUM_IMAGE_MAX_RAW_BYTES
            ) ?: invalid()
            val filter = when (
                exactInt(result[offset + 4], 0, 6) ?: invalid()
            ) {
                0 -> PdfiumImageFilter.NONE
                1 -> PdfiumImageFilter.DCT
                2 -> PdfiumImageFilter.FLATE
                3 -> PdfiumImageFilter.JPX
                4 -> PdfiumImageFilter.JBIG2
                5 -> PdfiumImageFilter.CCITT
                else -> PdfiumImageFilter.OTHER
            }
            val hasTransparency = when (result[offset + 5]) {
                0.0 -> false
                1.0 -> true
                else -> invalid()
            }
            val boundsWidth = exactBounds(result[offset + 6]) ?: invalid()
            val boundsHeight = exactBounds(result[offset + 7]) ?: invalid()
            if (!seenObjects.add(objectIndex)) invalid()
            images.add(
                PdfiumPageImageInfo(
                    objectIndex, widthPx, heightPx, rawBytes, filter,
                    hasTransparency, boundsWidth, boundsHeight
                )
            )
            offset += 8
        }
        return images
    }

    /** The value as a Float iff finite and within the bounds cap. */
    private fun exactBounds(value: Double): Float? {
        if (!value.isFinite() || value < 0.0 ||
            value > PDFIUM_IMAGE_MAX_BOUNDS_POINTS.toDouble()
        ) {
            return null
        }
        return value.toFloat()
    }

    /** The value as an Int iff finite, integral and in [min]..[max]. */
    private fun exactInt(value: Double, min: Int, max: Int): Int? {
        val asLong = exactLong(value, min.toLong(), max.toLong())
            ?: return null
        return asLong.toInt()
    }

    /** The value as a Long iff finite, integral and in [min]..[max]. */
    private fun exactLong(value: Double, min: Long, max: Long): Long? {
        if (!value.isFinite() || value < min.toDouble() ||
            value > max.toDouble()
        ) {
            return null
        }
        val asLong = value.toLong()
        return if (asLong.toDouble() == value) asLong else null
    }

    override fun imagePixels(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): PdfiumImagePixels {
        assertActorThread()
        if (pageIndex < 0 || objectIndex < 0) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        val result = native.imagePixels(token, pageIndex, objectIndex)
            ?: throw PdfiumActorException(mapNativeError(native.lastError()))
        if (result.size < 2) throw PdfiumActorException(PdfiumError.UNKNOWN)
        val widthPx = result[0]
        val heightPx = result[1]
        if (widthPx !in 1..PDFIUM_IMAGE_MAX_DIMENSION_PX ||
            heightPx !in 1..PDFIUM_IMAGE_MAX_DIMENSION_PX ||
            widthPx.toLong() * heightPx.toLong() > PDFIUM_IMAGE_MAX_PIXELS ||
            result.size.toLong() !=
            2L + widthPx.toLong() * heightPx.toLong()
        ) {
            throw PdfiumActorException(PdfiumError.UNKNOWN)
        }
        return PdfiumImagePixels(
            widthPx, heightPx, result.copyOfRange(2, result.size)
        )
    }

    override fun imageRawData(
        token: Long,
        pageIndex: Int,
        objectIndex: Int
    ): ByteArray {
        assertActorThread()
        if (pageIndex < 0 || objectIndex < 0) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        val result = native.imageRaw(token, pageIndex, objectIndex)
            ?: throw PdfiumActorException(mapNativeError(native.lastError()))
        if (result.isEmpty() ||
            result.size.toLong() > PDFIUM_IMAGE_MAX_RAW_BYTES
        ) {
            throw PdfiumActorException(PdfiumError.UNKNOWN)
        }
        // Defensive copy: the caller owns the returned array outright.
        return result.copyOf()
    }

    override fun replaceImageWithJpeg(
        token: Long,
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Boolean {
        assertActorThread()
        if (pageIndex < 0 || objectIndex < 0 || !isValidPdfiumJpeg(jpeg)) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return when (native.replaceImageJpeg(
            token, pageIndex, objectIndex, jpeg
        )) {
            1 -> true
            0 -> false
            -1 -> throw PdfiumActorException(
                mapNativeError(native.lastError())
            )
            else -> throw PdfiumActorException(PdfiumError.UNKNOWN)
        }
    }

    override fun extractTextChars(
        token: Long,
        pageIndex: Int
    ): List<PdfiumTextChar> {
        assertActorThread()
        if (pageIndex < 0) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        val result = native.extractText(token, pageIndex)
            ?: throw PdfiumActorException(mapNativeError(native.lastError()))
        return parseTextChars(result)
    }

    /**
     * Parses the wire format documented on
     * [PdfiumNativeBridge.nativeExtractText], validating strictly:
     * exact length `1 + 5*count`, count and every unicode finite,
     * integral and a valid code point, every coordinate finite. Any
     * violation is [PdfiumError.UNKNOWN]. Inverted box pairs
     * (rotated text) are normalized like search rects instead of
     * failing the page.
     */
    private fun parseTextChars(result: FloatArray): List<PdfiumTextChar> {
        fun invalid(): Nothing =
            throw PdfiumActorException(PdfiumError.UNKNOWN)

        if (result.isEmpty()) invalid()
        val count = exactCount(result[0], PDFIUM_TEXT_MAX_CHARS) ?: invalid()
        if (result.size.toLong() != 1L + 5L * count.toLong()) invalid()

        val chars = ArrayList<PdfiumTextChar>(count)
        var offset = 1
        repeat(count) {
            val unicode = exactCount(result[offset], 0x10FFFF) ?: invalid()
            if (unicode in 0xD800..0xDFFF) invalid()
            val rawLeft = result[offset + 1]
            val rawTop = result[offset + 2]
            val rawRight = result[offset + 3]
            val rawBottom = result[offset + 4]
            if (!rawLeft.isFinite() || !rawTop.isFinite() ||
                !rawRight.isFinite() || !rawBottom.isFinite()
            ) {
                invalid()
            }
            chars.add(
                PdfiumTextChar(
                    unicode = unicode,
                    left = minOf(rawLeft, rawRight),
                    top = maxOf(rawTop, rawBottom),
                    right = maxOf(rawLeft, rawRight),
                    bottom = minOf(rawTop, rawBottom)
                )
            )
            offset += 5
        }
        return chars
    }

    override fun saveCopy(token: Long, destination: Closeable): Long {
        assertActorThread()
        val descriptor = destination as? PdfiumDescriptorResource
            ?: throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        val bytes = native.saveCopy(token, descriptor.fd)
        if (bytes <= 0L) {
            throw PdfiumActorException(mapNativeError(native.lastError()))
        }
        return bytes
    }

    override fun addTextLayer(
        token: Long,
        items: List<PdfiumTextLayerItem>,
        fontBytes: ByteArray
    ): Int {
        assertActorThread()
        if (!isValidPdfiumTextLayer(items, fontBytes)) {
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        if (items.isEmpty()) return 0
        val (wireInts, wireFloats, textUtf16) = encodePdfiumTextLayer(items)
        val added = native.addTextLayer(
            token, wireInts, wireFloats, textUtf16, fontBytes
        )
        return when {
            added == items.size -> added
            added == -1 -> throw PdfiumActorException(
                mapNativeError(native.lastError())
            )
            // Native contract is all-or-nothing; any other count is
            // a bridge bug, never a partial success to report.
            else -> throw PdfiumActorException(PdfiumError.UNKNOWN)
        }
    }

    override fun closeDocument(token: Long) {
        assertActorThread()
        val result = native.closeDocument(token)
        if (result != 0) throw PdfiumActorException(mapNativeError(result))
    }

    override fun releaseLibrary() {
        assertActorThread()
        native.releaseLibrary()
    }

    private fun assertActorThread() {
        val current = Thread.currentThread().id
        while (true) {
            val bound = boundThreadId.get()
            when {
                bound == current -> return
                bound == UNBOUND -> if (boundThreadId.compareAndSet(UNBOUND, current)) return
                else -> throw IllegalStateException(
                    "PDFium native call attempted outside the PdfiumActor thread"
                )
            }
        }
    }

    private companion object {
        const val UNBOUND = -1L

        /** PDFium search flags: case-insensitive, no whole-word filter. */
        const val SEARCH_FLAGS_NONE = 0
    }
}

/**
 * Process-wide real actor. Exactly one instance owns every real PDFium call
 * in the process; document sessions are logical handles over it.
 */
internal object PdfiumRuntime {
    val bridgePort: PdfiumNativeBridgePort by lazy { PdfiumNativeBridgePort() }
    val actor: PdfiumActor by lazy { PdfiumActor(bridgePort) }
}
