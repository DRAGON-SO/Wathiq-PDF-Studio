package com.wathiq.pdfstudio.feature.organizer

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Public models for the Wathiq Scanner image processor, plus the pure
 * (Android-free) image math behind it. Everything in this file is
 * JVM-unit-testable: pixels are plain ARGB [IntArray]s.
 *
 * Contract for the scanner screen:
 * - Corners are NORMALIZED (0f..1f relative to the source image), so
 *   the same [ScanCorners] work for the preview and the full-size
 *   image, whether the user dragged them manually or they came from
 *   [ScanImageMath.detectCorners].
 * - Pipeline order in [ScanImageProcessor.process] is: perspective
 *   warp (corners in ORIGINAL source coordinates) -> rotate ->
 *   filter -> adjustments -> sharpening. If the screen rotates the
 *   preview first and lets the user place corners on the rotated
 *   image, convert them back with [ScanCorners.rotatedClockwise]
 *   using the inverse rotation, or simply keep rotation at 0 while
 *   cropping and apply it afterwards.
 * - The processor never recycles or mutates the caller's bitmap;
 *   every returned bitmap is newly allocated and owned by the caller.
 */

// ---------------------------------------------------------------------
// Limits (memory guards)
// ---------------------------------------------------------------------

object ScanImageLimits {
    /** Default long-side cap: A4 at 300 dpi is 2480x3508. */
    const val DEFAULT_MAX_DIMENSION = 3508

    /** Absolute ceiling even if the caller asks for more. */
    const val HARD_MAX_DIMENSION = 6000

    /**
     * Default pixel-count cap. One ARGB pixel array at this size is
     * ~48 MB; the pipeline holds at most three such arrays plus the
     * source/output bitmaps, so this keeps peak memory bounded on
     * mid-range phones.
     */
    const val DEFAULT_MAX_PIXELS = 12_000_000

    const val HARD_MAX_PIXELS = 24_000_000

    const val DEFAULT_PREVIEW_MAX_DIMENSION = 1280
    const val HARD_PREVIEW_MAX_DIMENSION = 2048

    const val MIN_MAX_DIMENSION = 64
    const val MIN_MAX_PIXELS = 100_000
}

// ---------------------------------------------------------------------
// Filters and adjustments (screen-facing models)
// ---------------------------------------------------------------------

enum class ScanFilter(val labelAr: String, val labelEn: String) {
    /** Untouched colours; manual adjustments still apply. */
    ORIGINAL("الأصلي", "Original"),

    /** Percentile contrast stretch + mild saturation/sharpening. */
    AUTO("تلقائي", "Auto"),

    /** White balance + stronger stretch, saturation and sharpening. */
    MAGIC("سحري", "Magic"),

    /** Plain luminance grayscale. */
    GRAY("رمادي", "Gray"),

    /** Pure black/white via Otsu threshold. */
    BLACK_AND_WHITE("أبيض وأسود", "B&W"),

    /** Grayscale, background whitening stretch, gamma lift, sharpen. */
    DOCUMENT("مستند", "Document"),

    /** Gamma lift for dark captures. */
    LIGHTEN("تفتيح", "Lighten"),

    /** Gamma deepen for washed-out captures. */
    DARKEN("تغميق", "Darken")
}

/**
 * Manual adjustments, slider-friendly ranges:
 * [brightness]/[contrast]/[saturation] in -1f..1f (0 = neutral),
 * [sharpness] in 0f..1f (0 = none). Out-of-range values are clamped
 * by [normalized]; the processor always normalizes before use.
 */
data class ScanAdjustments(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val sharpness: Float = 0f
) {
    val isNeutral: Boolean
        get() = brightness == 0f && contrast == 0f &&
            saturation == 0f && sharpness == 0f

    fun normalized(): ScanAdjustments = ScanAdjustments(
        brightness = brightness.coerceIn(-1f, 1f),
        contrast = contrast.coerceIn(-1f, 1f),
        saturation = saturation.coerceIn(-1f, 1f),
        sharpness = sharpness.coerceIn(0f, 1f)
    )

    /** Reset button: back to neutral. */
    fun reset(): ScanAdjustments = DEFAULT

    companion object {
        val DEFAULT = ScanAdjustments()
    }
}

// ---------------------------------------------------------------------
// Geometry models
// ---------------------------------------------------------------------

/** A point; normalized 0f..1f in [ScanCorners], pixels elsewhere. */
data class ScanCornerPoint(val x: Float, val y: Float)

data class ScanSize(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height.toLong()
}

/**
 * Document quadrilateral in normalized coordinates (0f..1f of the
 * source width/height), ordered top-left, top-right, bottom-right,
 * bottom-left as seen in the source image.
 */
data class ScanCorners(
    val topLeft: ScanCornerPoint,
    val topRight: ScanCornerPoint,
    val bottomRight: ScanCornerPoint,
    val bottomLeft: ScanCornerPoint
) {
    val points: List<ScanCornerPoint>
        get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    /** Shoelace area as a fraction of the frame (0f..1f). */
    fun areaFraction(): Float {
        val p = points
        var sum = 0f
        for (i in p.indices) {
            val a = p[i]
            val b = p[(i + 1) % p.size]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) / 2f
    }

    /**
     * True when the quad is usable for warping: finite, inside the
     * frame, convex (no bow-tie / folded corner) and covering at
     * least [MIN_AREA_FRACTION] of the frame.
     */
    fun isValid(): Boolean {
        val p = points
        if (p.any { !it.x.isFinite() || !it.y.isFinite() }) return false
        if (p.any { it.x < 0f || it.x > 1f || it.y < 0f || it.y > 1f }) return false
        if (areaFraction() < MIN_AREA_FRACTION) return false
        var sign = 0f
        for (i in p.indices) {
            val a = p[i]
            val b = p[(i + 1) % p.size]
            val c = p[(i + 2) % p.size]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-6f) return false
            if (sign == 0f) sign = cross
            else if ((cross > 0f) != (sign > 0f)) return false
        }
        return true
    }

    /** Clamp every point into the frame (for drag gestures). */
    fun clampedToFrame(): ScanCorners = ScanCorners(
        topLeft.clamped(), topRight.clamped(),
        bottomRight.clamped(), bottomLeft.clamped()
    )

    /** Pixel coordinates for an image of [width]x[height]. */
    fun toPixels(width: Int, height: Int): List<ScanCornerPoint> {
        val maxX = (width - 1).coerceAtLeast(0).toFloat()
        val maxY = (height - 1).coerceAtLeast(0).toFloat()
        return points.map { ScanCornerPoint(it.x * maxX, it.y * maxY) }
    }

    /**
     * The same physical corners expressed in an image rotated
     * [stepsClockwise] quarter-turns clockwise, re-ordered so
     * topLeft is again the visual top-left. Use the inverse step
     * count to convert corners placed on a rotated preview back to
     * original-image coordinates.
     */
    fun rotatedClockwise(stepsClockwise: Int): ScanCorners {
        val steps = ((stepsClockwise % 4) + 4) % 4
        var pts = points
        repeat(steps) {
            pts = pts.map { ScanCornerPoint(1f - it.y, it.x) }
            // After a clockwise turn the old bottom-left is top-left.
            pts = listOf(pts[3], pts[0], pts[1], pts[2])
        }
        return ScanCorners(pts[0], pts[1], pts[2], pts[3])
    }

    private fun ScanCornerPoint.clamped() =
        ScanCornerPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

    companion object {
        const val MIN_AREA_FRACTION = 0.01f

        fun fullFrame(): ScanCorners = ScanCorners(
            ScanCornerPoint(0f, 0f), ScanCornerPoint(1f, 0f),
            ScanCornerPoint(1f, 1f), ScanCornerPoint(0f, 1f)
        )

        /**
         * Convert detected pixel corners (TL, TR, BR, BL, e.g. from
         * DocumentDetector's ScanQuad) to normalized corners.
         */
        fun fromPixelCorners(
            pixelCorners: List<Pair<Double, Double>>,
            imageWidth: Int,
            imageHeight: Int
        ): ScanCorners? {
            if (pixelCorners.size != 4 || imageWidth <= 1 || imageHeight <= 1) {
                return null
            }
            val pts = pixelCorners.map { (x, y) ->
                ScanCornerPoint(
                    (x / (imageWidth - 1)).toFloat(),
                    (y / (imageHeight - 1)).toFloat()
                )
            }
            return ScanCorners(pts[0], pts[1], pts[2], pts[3])
                .clampedToFrame()
                .takeIf { it.isValid() }
        }

        /** Default manual-crop starting quad, inset by [margin]. */
        fun inset(margin: Float = 0.05f): ScanCorners {
            val m = margin.coerceIn(0f, 0.45f)
            return ScanCorners(
                ScanCornerPoint(m, m), ScanCornerPoint(1f - m, m),
                ScanCornerPoint(1f - m, 1f - m), ScanCornerPoint(m, 1f - m)
            )
        }
    }
}

// ---------------------------------------------------------------------
// Options / results
// ---------------------------------------------------------------------

/**
 * Full processing request. [rotationDegrees] is clockwise and is
 * snapped to the nearest multiple of 90. [corners] null means no
 * perspective crop. [maxDimension]/[maxPixels] bound the OUTPUT;
 * an oversized source is downscaled before processing.
 */
data class ScanProcessOptions(
    val filter: ScanFilter = ScanFilter.ORIGINAL,
    val adjustments: ScanAdjustments = ScanAdjustments.DEFAULT,
    val rotationDegrees: Int = 0,
    val corners: ScanCorners? = null,
    val maxDimension: Int = ScanImageLimits.DEFAULT_MAX_DIMENSION,
    val maxPixels: Int = ScanImageLimits.DEFAULT_MAX_PIXELS
) {
    fun normalized(): ScanProcessOptions = copy(
        adjustments = adjustments.normalized(),
        rotationDegrees = ScanImageMath.normalizeRotationDegrees(rotationDegrees),
        maxDimension = maxDimension.coerceIn(
            ScanImageLimits.MIN_MAX_DIMENSION, ScanImageLimits.HARD_MAX_DIMENSION
        ),
        maxPixels = maxPixels.coerceIn(
            ScanImageLimits.MIN_MAX_PIXELS, ScanImageLimits.HARD_MAX_PIXELS
        )
    )
}

/**
 * JPEG export request: [jpegQuality] 1..100, output bounded by
 * [maxDimension]/[maxPixels], and optionally by [maxBytes] — the
 * encoder lowers quality toward [minQuality] and then downscales
 * until the result fits (see [ScanJpegResult.withinSizeLimit]).
 */
data class ScanSaveOptions(
    val jpegQuality: Int = 90,
    val maxDimension: Int = ScanImageLimits.DEFAULT_MAX_DIMENSION,
    val maxPixels: Int = ScanImageLimits.DEFAULT_MAX_PIXELS,
    val maxBytes: Long? = null,
    val minQuality: Int = 40
) {
    fun normalized(): ScanSaveOptions {
        val quality = jpegQuality.coerceIn(1, 100)
        return copy(
            jpegQuality = quality,
            maxDimension = maxDimension.coerceIn(
                ScanImageLimits.MIN_MAX_DIMENSION, ScanImageLimits.HARD_MAX_DIMENSION
            ),
            maxPixels = maxPixels.coerceIn(
                ScanImageLimits.MIN_MAX_PIXELS, ScanImageLimits.HARD_MAX_PIXELS
            ),
            maxBytes = maxBytes?.takeIf { it > 0L },
            minQuality = minQuality.coerceIn(1, quality)
        )
    }
}

data class ScanJpegResult(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val qualityUsed: Int,
    /** False only when even min quality + downscaling could not fit maxBytes. */
    val withinSizeLimit: Boolean
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScanJpegResult) return false
        return width == other.width && height == other.height &&
            qualityUsed == other.qualityUsed &&
            withinSizeLimit == other.withinSizeLimit &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + qualityUsed
        result = 31 * result + withinSizeLimit.hashCode()
        return result
    }
}

/** Clear failure type for decode/encode problems. */
class ScanImageException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

// ---------------------------------------------------------------------
// Pure image math
// ---------------------------------------------------------------------

object ScanImageMath {

    // ---------------- sizing / sampling ----------------

    /** Nearest clockwise quarter-turn: one of 0, 90, 180, 270. */
    fun normalizeRotationDegrees(degrees: Int): Int {
        val snapped = (degrees / 90.0).roundToInt() * 90
        return ((snapped % 360) + 360) % 360
    }

    fun nextRotationDegrees(current: Int, clockwise: Boolean = true): Int =
        normalizeRotationDegrees(current + if (clockwise) 90 else -90)

    /**
     * [width]x[height] scaled down (never up) so the long side is at
     * most [maxDimension] and the pixel count at most [maxPixels],
     * preserving aspect ratio. Invalid input returns 1x1.
     */
    fun cappedSize(
        width: Int,
        height: Int,
        maxDimension: Int,
        maxPixels: Int
    ): ScanSize {
        if (width <= 0 || height <= 0) return ScanSize(1, 1)
        var scale = 1.0
        val longSide = max(width, height)
        if (longSide > maxDimension) {
            scale = min(scale, maxDimension.toDouble() / longSide)
        }
        val pixels = width.toLong() * height.toLong()
        if (pixels > maxPixels) {
            scale = min(scale, sqrt(maxPixels.toDouble() / pixels.toDouble()))
        }
        if (scale >= 1.0) return ScanSize(width, height)
        return ScanSize(
            max(1, (width * scale).roundToInt()),
            max(1, (height * scale).roundToInt())
        )
    }

    /**
     * Power-of-two `inSampleSize` for BitmapFactory: the decoded
     * image stays at or above [maxDimension] on the long side when
     * possible (so the exact downscale afterwards keeps quality)
     * while decoded pixels stay within twice [maxPixels] to bound
     * peak memory. Returns 1 for invalid input.
     */
    fun calculateInSampleSize(
        width: Int,
        height: Int,
        maxDimension: Int,
        maxPixels: Int
    ): Int {
        if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
        var sample = 1
        while (true) {
            val next = sample * 2
            val decodedW = width / next
            val decodedH = height / next
            val stillLarge = decodedW >= maxDimension || decodedH >= maxDimension
            val pixelsNow = (width / sample).toLong() * (height / sample).toLong()
            val tooManyPixels = pixelsNow > maxPixels.toLong() * 2L
            if (!stillLarge && !tooManyPixels) break
            if (decodedW < 1 || decodedH < 1) break
            sample = next
        }
        return sample
    }

    /**
     * Output size for a perspective warp: width from the longer of
     * the top/bottom edges, height from the longer side edge, then
     * capped. [cornersPx] is TL, TR, BR, BL in source pixels.
     */
    fun outputSizeForQuad(
        cornersPx: List<ScanCornerPoint>,
        maxDimension: Int,
        maxPixels: Int
    ): ScanSize {
        require(cornersPx.size == 4) { "cornersPx must contain 4 points" }
        val (tl, tr, br, bl) = cornersPx
        val width = max(distance(tl, tr), distance(bl, br)).roundToInt()
        val height = max(distance(tl, bl), distance(tr, br)).roundToInt()
        return cappedSize(max(1, width), max(1, height), maxDimension, maxPixels)
    }

    private fun distance(a: ScanCornerPoint, b: ScanCornerPoint): Double {
        val dx = (a.x - b.x).toDouble()
        val dy = (a.y - b.y).toDouble()
        return sqrt(dx * dx + dy * dy)
    }

    // ---------------- homography / warp ----------------

    /**
     * 3x3 homography (row-major, h[8] = 1) mapping [from] points to
     * [to] points, solved as an 8x8 linear system with Gaussian
     * elimination and partial pivoting. Null when degenerate.
     */
    fun homography(from: List<ScanCornerPoint>, to: List<ScanCornerPoint>): DoubleArray? {
        if (from.size != 4 || to.size != 4) return null
        // Rows for unknowns h0..h7:
        // x' = (h0 x + h1 y + h2) / (h6 x + h7 y + 1)
        // y' = (h3 x + h4 y + h5) / (h6 x + h7 y + 1)
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = from[i].x.toDouble()
            val y = from[i].y.toDouble()
            val xp = to[i].x.toDouble()
            val yp = to[i].y.toDouble()
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * xp, -y * xp, xp)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * yp, -y * yp, yp)
        }
        for (col in 0 until 8) {
            var pivot = col
            for (row in col + 1 until 8) {
                if (abs(a[row][col]) > abs(a[pivot][col])) pivot = row
            }
            if (abs(a[pivot][col]) < 1e-12) return null
            if (pivot != col) {
                val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            }
            val div = a[col][col]
            for (row in 0 until 8) {
                if (row == col) continue
                val factor = a[row][col] / div
                if (factor == 0.0) continue
                for (k in col until 9) a[row][k] -= factor * a[col][k]
            }
        }
        val h = DoubleArray(9)
        for (i in 0 until 8) h[i] = a[i][8] / a[i][i]
        h[8] = 1.0
        return h
    }

    /** Apply homography [h] to ([x], [y]); null at the horizon line. */
    fun applyHomography(h: DoubleArray, x: Double, y: Double): ScanCornerPoint? {
        val w = h[6] * x + h[7] * y + h[8]
        if (abs(w) < 1e-12) return null
        return ScanCornerPoint(
            ((h[0] * x + h[1] * y + h[2]) / w).toFloat(),
            ((h[3] * x + h[4] * y + h[5]) / w).toFloat()
        )
    }

    /** Bilinear sample with edge clamping. */
    fun bilinearSample(
        pixels: IntArray,
        width: Int,
        height: Int,
        x: Double,
        y: Double
    ): Int {
        val cx = x.coerceIn(0.0, (width - 1).toDouble())
        val cy = y.coerceIn(0.0, (height - 1).toDouble())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val fx = cx - x0
        val fy = cy - y0
        val p00 = pixels[y0 * width + x0]
        val p10 = pixels[y0 * width + x1]
        val p01 = pixels[y1 * width + x0]
        val p11 = pixels[y1 * width + x1]
        fun channel(shift: Int): Int {
            val top = ((p00 ushr shift) and 0xFF) * (1 - fx) +
                ((p10 ushr shift) and 0xFF) * fx
            val bottom = ((p01 ushr shift) and 0xFF) * (1 - fx) +
                ((p11 ushr shift) and 0xFF) * fx
            return (top * (1 - fy) + bottom * fy).roundToInt().coerceIn(0, 255)
        }
        return (channel(24) shl 24) or (channel(16) shl 16) or
            (channel(8) shl 8) or channel(0)
    }

    /**
     * Inverse-mapped perspective warp: every output pixel is mapped
     * back into the source quad through the homography and sampled
     * bilinearly, so the result has no holes. Sequential version;
     * the processor runs [warpRows] in parallel row chunks.
     */
    fun warpPixels(
        source: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        cornersPx: List<ScanCornerPoint>,
        outputWidth: Int,
        outputHeight: Int
    ): IntArray? {
        val h = inverseWarpHomography(cornersPx, outputWidth, outputHeight)
            ?: return null
        val out = IntArray(outputWidth * outputHeight)
        warpRows(source, sourceWidth, sourceHeight, h, out, outputWidth, 0, outputHeight)
        return out
    }

    /** Homography mapping output-rectangle pixels to source pixels. */
    internal fun inverseWarpHomography(
        cornersPx: List<ScanCornerPoint>,
        outputWidth: Int,
        outputHeight: Int
    ): DoubleArray? {
        if (cornersPx.size != 4 || outputWidth <= 0 || outputHeight <= 0) return null
        val dst = listOf(
            ScanCornerPoint(0f, 0f),
            ScanCornerPoint((outputWidth - 1).toFloat(), 0f),
            ScanCornerPoint((outputWidth - 1).toFloat(), (outputHeight - 1).toFloat()),
            ScanCornerPoint(0f, (outputHeight - 1).toFloat())
        )
        return homography(dst, cornersPx)
    }

    internal fun warpRows(
        source: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        inverseHomography: DoubleArray,
        out: IntArray,
        outputWidth: Int,
        yStart: Int,
        yEnd: Int
    ) {
        val h = inverseHomography
        for (y in yStart until yEnd) {
            var index = y * outputWidth
            for (x in 0 until outputWidth) {
                val w = h[6] * x + h[7] * y + h[8]
                out[index++] = if (abs(w) < 1e-12) {
                    0xFFFFFFFF.toInt()
                } else {
                    bilinearSample(
                        source, sourceWidth, sourceHeight,
                        (h[0] * x + h[1] * y + h[2]) / w,
                        (h[3] * x + h[4] * y + h[5]) / w
                    )
                }
            }
        }
    }

    // ---------------- rotation ----------------

    /** Rotate ARGB pixels by a clockwise multiple of 90 degrees. */
    fun rotatePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        rotationDegrees: Int
    ): Pair<IntArray, ScanSize> {
        return when (normalizeRotationDegrees(rotationDegrees)) {
            0 -> pixels.copyOf() to ScanSize(width, height)
            90 -> {
                val out = IntArray(pixels.size)
                for (y in 0 until height) for (x in 0 until width) {
                    out[x * height + (height - 1 - y)] = pixels[y * width + x]
                }
                out to ScanSize(height, width)
            }
            180 -> {
                val out = IntArray(pixels.size)
                for (y in 0 until height) for (x in 0 until width) {
                    out[(height - 1 - y) * width + (width - 1 - x)] =
                        pixels[y * width + x]
                }
                out to ScanSize(width, height)
            }
            else -> { // 270 clockwise
                val out = IntArray(pixels.size)
                for (y in 0 until height) for (x in 0 until width) {
                    out[(width - 1 - x) * height + y] = pixels[y * width + x]
                }
                out to ScanSize(height, width)
            }
        }
    }

    // ---------------- statistics ----------------

    fun luminance(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    /** Otsu threshold for a 256-bin luminance histogram. */
    fun otsuThreshold(histogram: IntArray): Int {
        val total = histogram.sum().toLong()
        if (total == 0L) return 127
        var sumAll = 0L
        for (i in 0 until 256) sumAll += i.toLong() * histogram[i]
        var sumBackground = 0L
        var weightBackground = 0L
        var bestVariance = -1.0
        var bestThreshold = 127
        for (t in 0 until 256) {
            weightBackground += histogram[t]
            if (weightBackground == 0L) continue
            val weightForeground = total - weightBackground
            if (weightForeground == 0L) break
            sumBackground += t.toLong() * histogram[t]
            val meanBackground = sumBackground.toDouble() / weightBackground
            val meanForeground =
                (sumAll - sumBackground).toDouble() / weightForeground
            val diff = meanBackground - meanForeground
            val variance =
                weightBackground.toDouble() * weightForeground.toDouble() * diff * diff
            if (variance > bestVariance) {
                bestVariance = variance
                bestThreshold = t
            }
        }
        return bestThreshold
    }

    data class ScanImageStats(
        val meanRed: Double,
        val meanGreen: Double,
        val meanBlue: Double,
        /** 1st-percentile luminance, for contrast stretching. */
        val lowPercentile: Int,
        /** 99th-percentile luminance, for contrast stretching. */
        val highPercentile: Int,
        val otsuThreshold: Int,
        val sampleCount: Int
    )

    /**
     * Histogram statistics from at most [maxSamples] evenly strided
     * pixels, so filter setup stays cheap on full-size scans.
     */
    fun computeStats(pixels: IntArray, maxSamples: Int = 200_000): ScanImageStats {
        if (pixels.isEmpty()) {
            return ScanImageStats(0.0, 0.0, 0.0, 0, 255, 127, 0)
        }
        val stride = max(1, ceil(pixels.size.toDouble() / maxSamples).toInt())
        val histogram = IntArray(256)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        var i = 0
        while (i < pixels.size) {
            val p = pixels[i]
            sumR += (p ushr 16) and 0xFF
            sumG += (p ushr 8) and 0xFF
            sumB += p and 0xFF
            histogram[luminance(p)]++
            count++
            i += stride
        }
        fun percentile(fraction: Double): Int {
            val target = (count * fraction).toInt().coerceAtLeast(1)
            var seen = 0
            for (v in 0 until 256) {
                seen += histogram[v]
                if (seen >= target) return v
            }
            return 255
        }
        return ScanImageStats(
            meanRed = sumR.toDouble() / count,
            meanGreen = sumG.toDouble() / count,
            meanBlue = sumB.toDouble() / count,
            lowPercentile = percentile(0.01),
            highPercentile = percentile(0.99),
            otsuThreshold = otsuThreshold(histogram),
            sampleCount = count
        )
    }

    /**
     * Heuristic document-corner detection: Otsu-separates the
     * (brighter) page from the background and takes the extreme
     * mask points as corners. Returns null when the mask covers
     * almost everything/nothing or the quad is not convex — the
     * screen should then fall back to [ScanCorners.inset] and let
     * the user drag the corners manually.
     */
    fun detectCorners(pixels: IntArray, width: Int, height: Int): ScanCorners? {
        if (width < 8 || height < 8 || pixels.size < width * height) return null
        val stats = computeStats(pixels)
        val threshold = stats.otsuThreshold
        val stride = max(1, max(width, height) / 512)
        var maskCount = 0
        var totalCount = 0
        var tl: ScanCornerPoint? = null
        var tr: ScanCornerPoint? = null
        var br: ScanCornerPoint? = null
        var bl: ScanCornerPoint? = null
        var minSum = Int.MAX_VALUE
        var maxSum = Int.MIN_VALUE
        var maxDiff = Int.MIN_VALUE
        var minDiff = Int.MAX_VALUE
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                totalCount++
                if (luminance(pixels[y * width + x]) > threshold) {
                    maskCount++
                    val sum = x + y
                    val diff = x - y
                    if (sum < minSum) { minSum = sum; tl = ScanCornerPoint(x.toFloat(), y.toFloat()) }
                    if (sum > maxSum) { maxSum = sum; br = ScanCornerPoint(x.toFloat(), y.toFloat()) }
                    if (diff > maxDiff) { maxDiff = diff; tr = ScanCornerPoint(x.toFloat(), y.toFloat()) }
                    if (diff < minDiff) { minDiff = diff; bl = ScanCornerPoint(x.toFloat(), y.toFloat()) }
                }
                x += stride
            }
            y += stride
        }
        if (totalCount == 0) return null
        val coverage = maskCount.toDouble() / totalCount
        if (coverage < 0.05 || coverage > 0.95) return null
        val maxX = (width - 1).toFloat()
        val maxY = (height - 1).toFloat()
        fun norm(p: ScanCornerPoint?) = p?.let { ScanCornerPoint(it.x / maxX, it.y / maxY) }
        val corners = ScanCorners(
            norm(tl) ?: return null, norm(tr) ?: return null,
            norm(br) ?: return null, norm(bl) ?: return null
        )
        return corners.takeIf { it.isValid() }
    }

    // ---------------- filters + adjustments ----------------

    /** Extra unsharp amount a filter adds on top of the user's. */
    fun baseSharpness(filter: ScanFilter): Float = when (filter) {
        ScanFilter.AUTO -> 0.25f
        ScanFilter.MAGIC -> 0.45f
        ScanFilter.DOCUMENT -> 0.5f
        else -> 0f
    }

    fun totalSharpness(filter: ScanFilter, adjustments: ScanAdjustments): Float =
        (baseSharpness(filter) + adjustments.normalized().sharpness)
            .coerceIn(0f, 1.5f)

    fun isIdentity(filter: ScanFilter, adjustments: ScanAdjustments): Boolean =
        filter == ScanFilter.ORIGINAL && adjustments.normalized().isNeutral

    internal class FilterParams(
        val grayMode: Boolean,
        val thresholdMode: Boolean,
        val threshold: Int,
        val gainRed: Double,
        val gainGreen: Double,
        val gainBlue: Double,
        val stretchLow: Int,
        val stretchHigh: Int,
        val saturationFactor: Double,
        /** Combined gamma + brightness + contrast lookup table. */
        val lut: IntArray
    )

    internal fun resolveFilterParams(
        filter: ScanFilter,
        adjustments: ScanAdjustments,
        stats: ScanImageStats
    ): FilterParams {
        val adj = adjustments.normalized()
        var gamma = 1.0
        var saturationBoost = 1.0
        var gray = false
        var thresholdMode = false
        var stretchLow = 0
        var stretchHigh = 255
        var gainR = 1.0
        var gainG = 1.0
        var gainB = 1.0
        when (filter) {
            ScanFilter.ORIGINAL -> Unit
            ScanFilter.AUTO -> {
                stretchLow = stats.lowPercentile
                stretchHigh = stats.highPercentile
                saturationBoost = 1.15
            }
            ScanFilter.MAGIC -> {
                stretchLow = stats.lowPercentile
                stretchHigh = stats.highPercentile
                saturationBoost = 1.35
                gamma = 0.92
                // Gray-world white balance, gains clamped for safety.
                val mean = (stats.meanRed + stats.meanGreen + stats.meanBlue) / 3.0
                if (mean > 1.0) {
                    gainR = (mean / max(1.0, stats.meanRed)).coerceIn(0.7, 1.45)
                    gainG = (mean / max(1.0, stats.meanGreen)).coerceIn(0.7, 1.45)
                    gainB = (mean / max(1.0, stats.meanBlue)).coerceIn(0.7, 1.45)
                }
            }
            ScanFilter.GRAY -> gray = true
            ScanFilter.BLACK_AND_WHITE -> {
                gray = true
                thresholdMode = true
            }
            ScanFilter.DOCUMENT -> {
                gray = true
                stretchLow = stats.lowPercentile
                stretchHigh = stats.highPercentile
                gamma = 0.8
            }
            ScanFilter.LIGHTEN -> gamma = 0.65
            ScanFilter.DARKEN -> gamma = 1.45
        }
        if (stretchHigh - stretchLow < 16) {
            stretchLow = 0
            stretchHigh = 255
        }
        val brightnessAdd = adj.brightness * 160.0
        val contrastFactor = 1.0 + adj.contrast
        val lut = IntArray(256) { v ->
            var out = 255.0 * (v / 255.0).pow(gamma)
            out = (out - 128.0) * contrastFactor + 128.0 + brightnessAdd
            out.roundToInt().coerceIn(0, 255)
        }
        return FilterParams(
            grayMode = gray,
            thresholdMode = thresholdMode,
            threshold = stats.otsuThreshold,
            gainRed = gainR,
            gainGreen = gainG,
            gainBlue = gainB,
            stretchLow = stretchLow,
            stretchHigh = stretchHigh,
            saturationFactor = ((1.0 + adj.saturation) * saturationBoost)
                .coerceIn(0.0, 3.0),
            lut = lut
        )
    }

    private fun stretch(value: Int, low: Int, high: Int): Int {
        if (low == 0 && high == 255) return value
        return ((value - low) * 255 / (high - low)).coerceIn(0, 255)
    }

    internal fun transformRows(
        pixels: IntArray,
        width: Int,
        params: FilterParams,
        yStart: Int,
        yEnd: Int
    ) {
        val lut = params.lut
        for (y in yStart until yEnd) {
            var index = y * width
            val end = index + width
            while (index < end) {
                val p = pixels[index]
                val alpha = p and 0xFF000000.toInt()
                var r = ((p ushr 16) and 0xFF)
                var g = ((p ushr 8) and 0xFF)
                var b = (p and 0xFF)
                if (params.gainRed != 1.0 || params.gainGreen != 1.0 ||
                    params.gainBlue != 1.0
                ) {
                    r = (r * params.gainRed).roundToInt().coerceIn(0, 255)
                    g = (g * params.gainGreen).roundToInt().coerceIn(0, 255)
                    b = (b * params.gainBlue).roundToInt().coerceIn(0, 255)
                }
                r = stretch(r, params.stretchLow, params.stretchHigh)
                g = stretch(g, params.stretchLow, params.stretchHigh)
                b = stretch(b, params.stretchLow, params.stretchHigh)
                if (params.grayMode) {
                    val lum = (r * 299 + g * 587 + b * 114) / 1000
                    val v = if (params.thresholdMode) {
                        if (lut[lum] > params.threshold) 255 else 0
                    } else {
                        lut[lum]
                    }
                    pixels[index] = alpha or (v shl 16) or (v shl 8) or v
                } else {
                    if (params.saturationFactor != 1.0) {
                        val lum = (r * 299 + g * 587 + b * 114) / 1000.0
                        val f = params.saturationFactor
                        r = (lum + (r - lum) * f).roundToInt().coerceIn(0, 255)
                        g = (lum + (g - lum) * f).roundToInt().coerceIn(0, 255)
                        b = (lum + (b - lum) * f).roundToInt().coerceIn(0, 255)
                    }
                    pixels[index] = alpha or (lut[r] shl 16) or
                        (lut[g] shl 8) or lut[b]
                }
                index++
            }
        }
    }

    /**
     * Apply [filter] + [adjustments] in place (sequential). Does not
     * include sharpening; see [sharpenPixels].
     */
    fun transformPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        filter: ScanFilter,
        adjustments: ScanAdjustments
    ) {
        if (isIdentity(filter, adjustments)) return
        val params = resolveFilterParams(filter, adjustments, computeStats(pixels))
        transformRows(pixels, width, params, 0, height)
    }

    // ---------------- sharpening (unsharp mask) ----------------

    internal fun sharpenRows(
        source: IntArray,
        out: IntArray,
        width: Int,
        height: Int,
        amount: Float,
        yStart: Int,
        yEnd: Int
    ) {
        val k = amount * 0.8
        for (y in yStart until yEnd) {
            val yUp = max(0, y - 1)
            val yDown = min(height - 1, y + 1)
            for (x in 0 until width) {
                val xLeft = max(0, x - 1)
                val xRight = min(width - 1, x + 1)
                val center = source[y * width + x]
                // 3x3 box blur of the neighbourhood.
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (yy in intArrayOf(yUp, y, yDown)) {
                    for (xx in intArrayOf(xLeft, x, xRight)) {
                        val p = source[yy * width + xx]
                        sumR += (p ushr 16) and 0xFF
                        sumG += (p ushr 8) and 0xFF
                        sumB += p and 0xFF
                    }
                }
                fun sharpenChannel(value: Int, blurSum: Int): Int {
                    val blur = blurSum / 9.0
                    return (value + k * (value - blur)).roundToInt()
                        .coerceIn(0, 255)
                }
                val r = sharpenChannel((center ushr 16) and 0xFF, sumR)
                val g = sharpenChannel((center ushr 8) and 0xFF, sumG)
                val b = sharpenChannel(center and 0xFF, sumB)
                out[y * width + x] =
                    (center and 0xFF000000.toInt()) or
                        (r shl 16) or (g shl 8) or b
            }
        }
    }

    /** Unsharp mask; [amount] 0f returns a copy, flat areas unchanged. */
    fun sharpenPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        amount: Float
    ): IntArray {
        val out = pixels.copyOf()
        if (amount <= 0f || width <= 0 || height <= 0) return out
        sharpenRows(pixels, out, width, height, amount, 0, height)
        return out
    }

    // ---------------- JPEG size planning ----------------

    /** Descending quality ladder from [start] down to [min]. */
    fun qualitySteps(start: Int, min: Int, step: Int = 8): List<Int> {
        val from = start.coerceIn(1, 100)
        val to = min.coerceIn(1, from)
        val steps = mutableListOf<Int>()
        var quality = from
        while (quality > to) {
            steps += quality
            quality -= step.coerceAtLeast(1)
        }
        steps += to
        return steps.distinct()
    }

    /**
     * Downscale factor that should bring [currentBytes] near
     * [maxBytes] (JPEG size scales roughly with pixel count),
     * clamped so each retry shrinks meaningfully but not wildly.
     */
    fun downscaleFactorForBytes(currentBytes: Long, maxBytes: Long): Double {
        if (currentBytes <= 0L || maxBytes <= 0L || currentBytes <= maxBytes) {
            return 1.0
        }
        return sqrt(maxBytes.toDouble() / currentBytes.toDouble())
            .coerceIn(0.5, 0.92)
    }
}
