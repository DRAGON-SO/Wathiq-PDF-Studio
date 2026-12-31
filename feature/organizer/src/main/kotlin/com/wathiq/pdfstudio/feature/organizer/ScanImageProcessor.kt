package com.wathiq.pdfstudio.feature.organizer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Android bitmap pipeline for Wathiq Scanner: perspective warp from
 * manual/detected corners, 90-degree rotation, scan filters with
 * preview, manual adjustments, and bounded JPEG export.
 *
 * All heavy work runs on [Dispatchers.Default] split into parallel
 * row chunks, so the UI thread never blocks and cancellation (e.g.
 * the user dragging a slider) stops stale work promptly —
 * [CancellationException] is always rethrown, never swallowed.
 *
 * Ownership: the source bitmap is never mutated or recycled; every
 * returned bitmap is new and owned by the caller. Intermediate
 * bitmaps created here are recycled before returning.
 *
 * Memory: output dimensions/pixels are capped (see
 * [ScanImageLimits]); an oversized source is downscaled first.
 * Decoding helpers use power-of-two sampling so a huge camera JPEG
 * is never decoded at full size just to be shrunk.
 */
object ScanImageProcessor {

    // -----------------------------------------------------------------
    // Main pipeline
    // -----------------------------------------------------------------

    /**
     * Full pipeline: warp (if [ScanProcessOptions.corners] given)
     * -> rotate -> filter -> adjustments -> sharpening.
     *
     * @throws IllegalArgumentException on a recycled/empty source or
     * invalid corners.
     */
    suspend fun process(source: Bitmap, options: ScanProcessOptions): Bitmap {
        val opts = options.normalized()
        requireUsable(source)
        opts.corners?.let {
            require(it.isValid()) { "Invalid scan corners: $it" }
        }
        return withContext(Dispatchers.Default) {
            processInternal(source, opts)
        }
    }

    /**
     * Same pipeline on a downscaled copy (long side at most
     * [previewMaxDimension]) for live filter/adjustment preview.
     * Normalized corners make the preview match the full result.
     */
    suspend fun preview(
        source: Bitmap,
        options: ScanProcessOptions,
        previewMaxDimension: Int = ScanImageLimits.DEFAULT_PREVIEW_MAX_DIMENSION
    ): Bitmap {
        requireUsable(source)
        val cap = previewMaxDimension.coerceIn(
            ScanImageLimits.MIN_MAX_DIMENSION,
            ScanImageLimits.HARD_PREVIEW_MAX_DIMENSION
        )
        val previewOptions = options.normalized().copy(
            maxDimension = min(options.normalized().maxDimension, cap),
            maxPixels = min(
                options.normalized().maxPixels,
                cap * cap
            )
        )
        return withContext(Dispatchers.Default) {
            val small = downscaleToCap(source, cap, cap * cap)
            try {
                processInternal(small, previewOptions)
            } finally {
                if (small !== source) small.recycle()
            }
        }
    }

    /**
     * One thumbnail per [ScanFilter] (enum order) for the filter
     * strip, using the current [adjustments]/[rotationDegrees]/
     * [corners]. Caller owns every returned bitmap.
     */
    suspend fun filterPreviews(
        source: Bitmap,
        adjustments: ScanAdjustments = ScanAdjustments.DEFAULT,
        rotationDegrees: Int = 0,
        corners: ScanCorners? = null,
        thumbnailMaxDimension: Int = 256
    ): Map<ScanFilter, Bitmap> {
        requireUsable(source)
        val cap = thumbnailMaxDimension.coerceIn(32, 1024)
        return withContext(Dispatchers.Default) {
            val small = downscaleToCap(source, cap, cap * cap)
            try {
                val result = LinkedHashMap<ScanFilter, Bitmap>()
                for (filter in ScanFilter.entries) {
                    currentCoroutineContext().ensureActive()
                    result[filter] = processInternal(
                        small,
                        ScanProcessOptions(
                            filter = filter,
                            adjustments = adjustments,
                            rotationDegrees = rotationDegrees,
                            corners = corners,
                            maxDimension = cap,
                            maxPixels = cap * cap
                        ).normalized()
                    )
                }
                result
            } finally {
                if (small !== source) small.recycle()
            }
        }
    }

    // -----------------------------------------------------------------
    // Individual operations (also usable stand-alone by the screen)
    // -----------------------------------------------------------------

    /** Perspective-correct [source] to the [corners] quad. */
    suspend fun warpPerspective(
        source: Bitmap,
        corners: ScanCorners,
        maxDimension: Int = ScanImageLimits.DEFAULT_MAX_DIMENSION,
        maxPixels: Int = ScanImageLimits.DEFAULT_MAX_PIXELS
    ): Bitmap = process(
        source,
        ScanProcessOptions(
            corners = corners, maxDimension = maxDimension, maxPixels = maxPixels
        )
    )

    /** Rotate clockwise by a multiple of 90 degrees. */
    suspend fun rotate(source: Bitmap, rotationDegrees: Int): Bitmap =
        process(source, ScanProcessOptions(rotationDegrees = rotationDegrees))

    /** Apply one [filter] plus manual [adjustments] (incl. sharpening). */
    suspend fun applyFilter(
        source: Bitmap,
        filter: ScanFilter,
        adjustments: ScanAdjustments = ScanAdjustments.DEFAULT
    ): Bitmap = process(
        source,
        ScanProcessOptions(filter = filter, adjustments = adjustments)
    )

    /**
     * Heuristic corner detection on a downscaled copy; null when no
     * confident page quad is found (fall back to
     * [ScanCorners.inset] for manual placement).
     */
    suspend fun detectCorners(source: Bitmap): ScanCorners? {
        requireUsable(source)
        return withContext(Dispatchers.Default) {
            val small = downscaleToCap(source, 1024, 1024 * 1024)
            try {
                val pixels = IntArray(small.width * small.height)
                small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
                ScanImageMath.detectCorners(pixels, small.width, small.height)
            } finally {
                if (small !== source) small.recycle()
            }
        }
    }

    /** Downscale (never upscale) to the caps; returns [source] itself if already inside. */
    fun ensureWithinLimits(
        source: Bitmap,
        maxDimension: Int = ScanImageLimits.DEFAULT_MAX_DIMENSION,
        maxPixels: Int = ScanImageLimits.DEFAULT_MAX_PIXELS
    ): Bitmap {
        requireUsable(source)
        val opts = ScanProcessOptions(
            maxDimension = maxDimension, maxPixels = maxPixels
        ).normalized()
        return downscaleToCap(source, opts.maxDimension, opts.maxPixels)
    }

    // -----------------------------------------------------------------
    // Decoding with sampling (memory-bounded)
    // -----------------------------------------------------------------

    /**
     * Decode [bytes] sampled so the result respects the caps,
     * without ever materialising the full-size image.
     * @throws ScanImageException when the bytes are not a decodable image.
     */
    suspend fun decodeSampled(
        bytes: ByteArray,
        maxDimension: Int = ScanImageLimits.DEFAULT_MAX_DIMENSION,
        maxPixels: Int = ScanImageLimits.DEFAULT_MAX_PIXELS
    ): Bitmap = withContext(Dispatchers.Default) {
        val opts = ScanProcessOptions(
            maxDimension = maxDimension, maxPixels = maxPixels
        ).normalized()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw ScanImageException("Image bytes could not be decoded")
        }
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = ScanImageMath.calculateInSampleSize(
                bounds.outWidth, bounds.outHeight, opts.maxDimension, opts.maxPixels
            )
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
            ?: throw ScanImageException("Image bytes could not be decoded")
        capDecoded(decoded, opts)
    }

    /** File variant of [decodeSampled]. */
    suspend fun decodeSampledFile(
        file: File,
        maxDimension: Int = ScanImageLimits.DEFAULT_MAX_DIMENSION,
        maxPixels: Int = ScanImageLimits.DEFAULT_MAX_PIXELS
    ): Bitmap = withContext(Dispatchers.Default) {
        val opts = ScanProcessOptions(
            maxDimension = maxDimension, maxPixels = maxPixels
        ).normalized()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw ScanImageException("Image file could not be decoded")
        }
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = ScanImageMath.calculateInSampleSize(
                bounds.outWidth, bounds.outHeight, opts.maxDimension, opts.maxPixels
            )
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
            ?: throw ScanImageException("Image file could not be decoded")
        capDecoded(decoded, opts)
    }

    private fun capDecoded(decoded: Bitmap, opts: ScanProcessOptions): Bitmap {
        val capped = downscaleToCap(decoded, opts.maxDimension, opts.maxPixels)
        if (capped !== decoded) decoded.recycle()
        return capped
    }

    // -----------------------------------------------------------------
    // JPEG export
    // -----------------------------------------------------------------

    /**
     * Encode [source] as JPEG honouring [ScanSaveOptions]: quality,
     * dimension/pixel caps and optional byte-size cap (quality is
     * lowered first, then the image is downscaled). Transparency is
     * flattened onto white.
     * @throws ScanImageException when encoding fails.
     */
    suspend fun encodeJpeg(
        source: Bitmap,
        options: ScanSaveOptions = ScanSaveOptions()
    ): ScanJpegResult {
        requireUsable(source)
        val opts = options.normalized()
        return withContext(Dispatchers.Default) {
            var working = downscaleToCap(source, opts.maxDimension, opts.maxPixels)
            var ownsWorking = working !== source
            try {
                var best: ScanJpegResult? = null
                // At most a few downscale rounds; each round tries the
                // full quality ladder.
                repeat(MAX_DOWNSCALE_ROUNDS + 1) { round ->
                    currentCoroutineContext().ensureActive()
                    val flat = flattenOnWhite(working)
                    try {
                        for (quality in ScanImageMath.qualitySteps(
                            opts.jpegQuality, opts.minQuality
                        )) {
                            currentCoroutineContext().ensureActive()
                            val stream = ByteArrayOutputStream()
                            if (!flat.compress(Bitmap.CompressFormat.JPEG, quality, stream)) {
                                throw ScanImageException("JPEG encoding failed")
                            }
                            val bytes = stream.toByteArray()
                            val within = opts.maxBytes == null ||
                                bytes.size.toLong() <= opts.maxBytes
                            val result = ScanJpegResult(
                                bytes = bytes,
                                width = flat.width,
                                height = flat.height,
                                qualityUsed = quality,
                                withinSizeLimit = within
                            )
                            if (best == null || bytes.size < best!!.bytes.size) {
                                best = result
                            }
                            if (within) return@withContext result
                        }
                    } finally {
                        if (flat !== working) flat.recycle()
                    }
                    if (round == MAX_DOWNSCALE_ROUNDS) return@withContext best
                        ?: throw ScanImageException("JPEG encoding failed")
                    val factor = ScanImageMath.downscaleFactorForBytes(
                        best!!.bytes.size.toLong(), opts.maxBytes ?: return@withContext best!!
                    )
                    val newWidth = max(1, (working.width * factor).roundToInt())
                    val newHeight = max(1, (working.height * factor).roundToInt())
                    if (newWidth == working.width && newHeight == working.height) {
                        return@withContext best!!
                    }
                    val scaled = Bitmap.createScaledBitmap(
                        working, newWidth, newHeight, true
                    )
                    if (ownsWorking) working.recycle()
                    working = scaled
                    ownsWorking = true
                }
                best ?: throw ScanImageException("JPEG encoding failed")
            } finally {
                if (ownsWorking && !working.isRecycled) working.recycle()
            }
        }
    }

    /** Encode and write to [file] (parent folders are created). */
    suspend fun saveJpeg(
        source: Bitmap,
        file: File,
        options: ScanSaveOptions = ScanSaveOptions()
    ): ScanJpegResult {
        val result = encodeJpeg(source, options)
        withContext(Dispatchers.IO) {
            try {
                file.parentFile?.mkdirs()
                file.outputStream().use { it.write(result.bytes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ScanImageException("Could not write JPEG file", e)
            }
        }
        return result
    }

    /**
     * Encode and write to [output]; the stream is flushed but NOT
     * closed (the caller owns it, e.g. a SAF stream).
     */
    suspend fun saveJpeg(
        source: Bitmap,
        output: OutputStream,
        options: ScanSaveOptions = ScanSaveOptions()
    ): ScanJpegResult {
        val result = encodeJpeg(source, options)
        withContext(Dispatchers.IO) {
            try {
                output.write(result.bytes)
                output.flush()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ScanImageException("Could not write JPEG stream", e)
            }
        }
        return result
    }

    // -----------------------------------------------------------------
    // Internals
    // -----------------------------------------------------------------

    private const val MAX_DOWNSCALE_ROUNDS = 6

    private fun requireUsable(source: Bitmap) {
        require(!source.isRecycled) { "Source bitmap is recycled" }
        require(source.width > 0 && source.height > 0) { "Source bitmap is empty" }
    }

    /** Scaled copy when over the caps, otherwise [source] itself. */
    private fun downscaleToCap(
        source: Bitmap,
        maxDimension: Int,
        maxPixels: Int
    ): Bitmap {
        val target = ScanImageMath.cappedSize(
            source.width, source.height, maxDimension, maxPixels
        )
        if (target.width == source.width && target.height == source.height) {
            return source
        }
        return Bitmap.createScaledBitmap(source, target.width, target.height, true)
    }

    private fun flattenOnWhite(source: Bitmap): Bitmap {
        if (!source.hasAlpha()) return source
        val flat = Bitmap.createBitmap(
            source.width, source.height, Bitmap.Config.ARGB_8888
        )
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, 0f, 0f, null)
        }
        flat.setHasAlpha(false)
        return flat
    }

    private suspend fun processInternal(
        source: Bitmap,
        opts: ScanProcessOptions
    ): Bitmap {
        currentCoroutineContext().ensureActive()
        // Bound the working size first; normalized corners stay valid.
        val capped = downscaleToCap(source, opts.maxDimension, opts.maxPixels)
        try {
            var pixels = IntArray(capped.width * capped.height)
            capped.getPixels(
                pixels, 0, capped.width, 0, 0, capped.width, capped.height
            )
            var width = capped.width
            var height = capped.height

            // 1) Perspective warp (corners in source coordinates).
            val corners = opts.corners
            if (corners != null && corners != ScanCorners.fullFrame()) {
                val cornersPx = corners.toPixels(width, height)
                val outSize = ScanImageMath.outputSizeForQuad(
                    cornersPx, opts.maxDimension, opts.maxPixels
                )
                val homography = ScanImageMath.inverseWarpHomography(
                    cornersPx, outSize.width, outSize.height
                ) ?: throw IllegalArgumentException("Degenerate scan corners")
                val warped = IntArray(outSize.width * outSize.height)
                runRowsInParallel(outSize.height) { yStart, yEnd ->
                    ScanImageMath.warpRows(
                        pixels, width, height, homography,
                        warped, outSize.width, yStart, yEnd
                    )
                }
                pixels = warped
                width = outSize.width
                height = outSize.height
            }

            // 2) Rotation by quarter-turns.
            if (opts.rotationDegrees != 0) {
                currentCoroutineContext().ensureActive()
                val (rotated, size) = ScanImageMath.rotatePixels(
                    pixels, width, height, opts.rotationDegrees
                )
                pixels = rotated
                width = size.width
                height = size.height
            }

            // 3) Filter + manual adjustments (in place).
            if (!ScanImageMath.isIdentity(opts.filter, opts.adjustments)) {
                val stats = ScanImageMath.computeStats(pixels)
                val params = ScanImageMath.resolveFilterParams(
                    opts.filter, opts.adjustments, stats
                )
                val target = pixels
                runRowsInParallel(height) { yStart, yEnd ->
                    ScanImageMath.transformRows(target, width, params, yStart, yEnd)
                }
            }

            // 4) Sharpening (filter base + user amount).
            val sharpness = ScanImageMath.totalSharpness(
                opts.filter, opts.adjustments
            )
            if (sharpness > 0f) {
                val sharpened = IntArray(pixels.size)
                val input = pixels
                runRowsInParallel(height) { yStart, yEnd ->
                    ScanImageMath.sharpenRows(
                        input, sharpened, width, height, sharpness, yStart, yEnd
                    )
                }
                pixels = sharpened
            }

            currentCoroutineContext().ensureActive()
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        } finally {
            if (capped !== source) capped.recycle()
        }
    }

    /**
     * Run [block] over row ranges [0, height) in parallel chunks
     * (about two chunks per core), checking cancellation per chunk.
     */
    private suspend fun runRowsInParallel(
        height: Int,
        block: (yStart: Int, yEnd: Int) -> Unit
    ) {
        if (height <= 0) return
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val chunkCount = min(height, cores * 2)
        if (chunkCount <= 1) {
            currentCoroutineContext().ensureActive()
            block(0, height)
            return
        }
        val chunkSize = (height + chunkCount - 1) / chunkCount
        coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Deferred<Unit>>()
            var y = 0
            while (y < height) {
                val yStart = y
                val yEnd = min(height, y + chunkSize)
                jobs += async(Dispatchers.Default) {
                    ensureActive()
                    block(yStart, yEnd)
                }
                y = yEnd
            }
            jobs.awaitAll()
        }
    }
}
