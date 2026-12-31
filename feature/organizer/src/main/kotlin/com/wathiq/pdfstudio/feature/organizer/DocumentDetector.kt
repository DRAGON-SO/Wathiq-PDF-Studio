package com.wathiq.pdfstudio.feature.organizer

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real document-boundary detection for the Wathiq scanner, implemented from
 * scratch on a plain luma (Y) plane: no OpenCV, no ML model, no external
 * library. Input is the Y plane of a camera frame (e.g. CameraX
 * ImageAnalysis YUV_420_888 plane 0) as a [ByteArray] plus its dimensions
 * and row stride; output corners are in original frame pixels.
 *
 * Pipeline (classic edge/contour approach, cf. OpenCV findContours +
 * approxPolyDP, reimplemented here):
 *  1. Downscale (box average) so the long side is at most
 *     [DetectorConfig.maxDimension] — detection does not need full res.
 *  2. Separable Gaussian blur [1,4,6,4,1] to suppress sensor noise/texture.
 *  3. Sobel gradient magnitude for edge support scoring.
 *  4. Candidate foreground masks: Otsu threshold (bright-on-dark and
 *     dark-on-bright), adaptive local-mean threshold (both polarities, for
 *     uneven lighting), and a thresholded gradient (edge) mask.
 *  5. Morphological closing on each mask to bridge gaps (text, shadows).
 *  6. Connected components; the largest few per mask are examined.
 *  7. Component contour -> convex hull (Andrew monotone chain) ->
 *     Douglas-Peucker simplification to four points (with a
 *     least-area-vertex reduction when DP stops above four), plus an
 *     extreme-corner candidate from the hull.
 *  8. Corner refinement: hull points are assigned to the nearest quad
 *     edge, a total-least-squares line is fitted per edge, and adjacent
 *     lines are intersected — this recovers the true corner even when
 *     simplification cut it.
 *  9. Each candidate is scored by [scoreQuad] (area, angles, aspect, edge
 *     support along the perimeter) combined with inside/outside luma
 *     contrast. The best candidate wins if it clears
 *     [DetectorConfig.minConfidence]; otherwise the result is the
 *     full-frame fallback quad with `found = false`, so the UI can show
 *     draggable default corners instead of nothing.
 *
 * Honest limits: this finds a page whose brightness differs from its
 * background. A white page on a white desk, heavy shadow across an edge,
 * or another large bright rectangle (screen, window) can fool it; the
 * confidence and the manual corner editor exist for exactly those cases.
 * It is not a learned model and makes no claim beyond the tests.
 */
data class DetectorConfig(
    /** Long side of the working image; larger frames are box-downscaled. */
    val maxDimension: Int = 512,
    /** Smallest accepted document area, as a fraction of the frame. */
    val minAreaFraction: Double = 0.06,
    /** Largest accepted area fraction; above this it is the background. */
    val maxAreaFraction: Double = 0.97,
    /** Minimum combined confidence (0..1) to report a detection. */
    val minConfidence: Double = 0.45,
    /** Minimum mean luma difference between inside and outside the quad. */
    val minContrast: Double = 15.0,
    /** Adaptive threshold: pixel must beat its local mean by this much. */
    val adaptiveOffset: Double = 12.0,
    /** Radius (working pixels) of the morphological closing. */
    val closingRadius: Int = 2,
    /** Inset of the fallback quad, as a fraction of each frame side. */
    val fallbackMarginFraction: Double = 0.04
)

enum class DetectionSource { DETECTED, FALLBACK_FULL_FRAME }

/**
 * One detection. [quad] is always usable (the fallback frame when
 * [found] is false); [confidence] is 0..1; [areaFraction], [edgeSupport]
 * and [contrast] expose why, for UI hints and tests.
 */
data class DetectionResult(
    val quad: ScanQuad,
    val confidence: Double,
    val found: Boolean,
    val source: DetectionSource,
    val areaFraction: Double,
    val edgeSupport: Double,
    val contrast: Double
)

/**
 * Stateful detector for a live preview: [detect] is stateless per frame,
 * [detectSmoothed] additionally runs the result through a
 * [DocumentQuadSmoother] so the overlay does not jitter.
 */
class DocumentDetector(private val config: DetectorConfig = DetectorConfig()) {
    private val smoother = DocumentQuadSmoother()

    fun detect(luma: ByteArray, width: Int, height: Int, rowStride: Int = width): DetectionResult =
        detectDocument(luma, width, height, rowStride, config)

    fun detectSmoothed(
        luma: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int = width
    ): DetectionResult = smoother.update(detect(luma, width, height, rowStride), width, height)

    /** Forget temporal state (camera switch, leaving the scanner). */
    fun reset() = smoother.reset()
}

/**
 * Stateless single-frame detection. Invalid input (tiny frame, short
 * buffer, stride smaller than width) yields the fallback result rather
 * than throwing, because a camera pipeline should never crash on a
 * malformed frame.
 */
fun detectDocument(
    luma: ByteArray,
    width: Int,
    height: Int,
    rowStride: Int = width,
    config: DetectorConfig = DetectorConfig()
): DetectionResult {
    fun fallback(confidence: Double = 0.0) = DetectionResult(
        quad = ScanQuad.fullFrame(
            max(width, 1).toDouble(), max(height, 1).toDouble(), config.fallbackMarginFraction
        ),
        confidence = confidence,
        found = false,
        source = DetectionSource.FALLBACK_FULL_FRAME,
        areaFraction = 0.0,
        edgeSupport = 0.0,
        contrast = 0.0
    )

    if (width < 16 || height < 16 || rowStride < width) return fallback()
    if (luma.size < rowStride * (height - 1) + width) return fallback()

    // ---- 1. Downscale -------------------------------------------------
    val factor = max(1, ceil(max(width, height).toDouble() / config.maxDimension).toInt())
    val w = width / factor
    val h = height / factor
    if (w < 16 || h < 16) return fallback()
    val gray = FloatArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            var sum = 0
            var count = 0
            for (dy in 0 until factor) {
                val rowBase = (y * factor + dy) * rowStride + x * factor
                for (dx in 0 until factor) {
                    sum += luma[rowBase + dx].toInt() and 0xFF
                    count++
                }
            }
            gray[y * w + x] = sum.toFloat() / count
        }
    }

    // ---- 2. Blur ------------------------------------------------------
    val blurred = gaussianBlur(gray, w, h)

    // A (near-)uniform frame cannot contain a detectable boundary.
    var mean = 0.0
    for (v in blurred) mean += v
    mean /= blurred.size
    var variance = 0.0
    for (v in blurred) variance += (v - mean) * (v - mean)
    val stdDev = sqrt(variance / blurred.size)
    if (stdDev < 4.0) return fallback()

    // ---- 3. Sobel gradient --------------------------------------------
    val gradient = sobelMagnitude(blurred, w, h)

    // ---- 4. Candidate masks -------------------------------------------
    val otsu = otsuThreshold(blurred)
    val integral = integralImage(blurred, w, h)
    val localRadius = max(8, w / 16)
    val gradOtsu = otsuThreshold(gradient)
    // Capped: Otsu on a mostly-zero gradient image can set the bar above
    // a real but shadowed page edge (a 60-level step reads ~35 after
    // blur+Sobel), leaving only the lit half in the edge mask. The
    // contrast/edge-support gates downstream are what keep the lower
    // bar from admitting noise.
    val gradThreshold = max(18.0, min(gradOtsu, 22.0))

    data class MaskSpec(val mask: BooleanArray, val filled: Boolean, val closing: Int)

    val bright = BooleanArray(w * h) { blurred[it] > otsu }
    val dark = BooleanArray(w * h) { blurred[it] <= otsu }
    val adaptiveBright = BooleanArray(w * h)
    val adaptiveDark = BooleanArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            val i = y * w + x
            val localMean = boxMean(integral, w, h, x, y, localRadius)
            adaptiveBright[i] = blurred[i] > localMean + config.adaptiveOffset
            adaptiveDark[i] = blurred[i] < localMean - config.adaptiveOffset
        }
    }
    val edges = BooleanArray(w * h) { gradient[it] > gradThreshold }

    val masks = listOf(
        MaskSpec(bright, filled = true, closing = config.closingRadius),
        MaskSpec(dark, filled = true, closing = config.closingRadius),
        MaskSpec(adaptiveBright, filled = false, closing = config.closingRadius + 1),
        MaskSpec(adaptiveDark, filled = false, closing = config.closingRadius + 1),
        MaskSpec(edges, filled = false, closing = config.closingRadius + 2)
    )

    // ---- 5-9. Components -> hull -> quad -> score ----------------------
    var best: Candidate? = null
    for (spec in masks) {
        val closed = morphologicalClosing(spec.mask, w, h, spec.closing)
        val components = connectedComponents(closed, w, h)
        // Largest components first; a document is big. Edge/adaptive masks
        // form bands/rings, so their pixel count is far below the area
        // they enclose and the floor is lower.
        val minPixels = if (spec.filled) 0.02 * w * h else 0.004 * w * h
        val examined = components.filter { it.pixels.size >= minPixels }
            .sortedByDescending { it.pixels.size }
            .take(4)
        for (component in examined) {
            val boundary = boundaryPoints(component, w, h)
            if (boundary.size < 4) continue
            val hull = convexHull(boundary)
            if (hull.size < 4) continue
            val hullArea = abs(signedPolygonArea(hull))
            val hullFraction = hullArea / (w * h)
            if (hullFraction < config.minAreaFraction * 0.8 ||
                hullFraction > config.maxAreaFraction
            ) continue
            // A filled mask's component should mostly fill its hull; a
            // scattered texture that happens to span the frame should not.
            if (spec.filled && component.pixels.size / hullArea < 0.50) continue

            val quads = mutableListOf<ScanQuad>()
            simplifyHullToQuad(hull)?.let { quads += it }
            extremeCorners(hull)?.let { if (it !in quads) quads += it }

            for (rawQuad in quads) {
                val quad = refineCorners(rawQuad, hull, w, h)
                val candidate = evaluateCandidate(quad, blurred, gradient, w, h, config)
                    ?: continue
                val currentBest = best
                // Near-tie break towards the larger quad: when a shadow
                // splits the page, the bright half alone can score as
                // confidently as the whole page found from the edge mask,
                // and the whole page is the right answer.
                if (currentBest == null ||
                    candidate.confidence > currentBest.confidence + 0.02 ||
                    (candidate.confidence >= currentBest.confidence - 0.02 &&
                        candidate.areaFraction > currentBest.areaFraction * 1.15)
                ) {
                    best = candidate
                }
            }
        }
    }

    val winner = best
    if (winner == null || winner.confidence < config.minConfidence) {
        return fallback(winner?.confidence ?: 0.0)
    }

    // ---- Map working coordinates back to the original frame -----------
    fun toOriginal(p: ScanPoint) = ScanPoint(
        ((p.x + 0.5) * factor - 0.5).coerceIn(0.0, width.toDouble()),
        ((p.y + 0.5) * factor - 0.5).coerceIn(0.0, height.toDouble())
    )
    val quad = ScanQuad(
        toOriginal(winner.quad.topLeft),
        toOriginal(winner.quad.topRight),
        toOriginal(winner.quad.bottomRight),
        toOriginal(winner.quad.bottomLeft)
    )
    return DetectionResult(
        quad = quad,
        confidence = winner.confidence,
        found = true,
        source = DetectionSource.DETECTED,
        areaFraction = winner.areaFraction,
        edgeSupport = winner.edgeSupport,
        contrast = winner.contrast
    )
}

private data class Candidate(
    val quad: ScanQuad,
    val confidence: Double,
    val areaFraction: Double,
    val edgeSupport: Double,
    val contrast: Double
)

/** Scores one quad in working coordinates; null when hard gates reject it. */
private fun evaluateCandidate(
    quad: ScanQuad,
    blurred: FloatArray,
    gradient: FloatArray,
    w: Int,
    h: Int,
    config: DetectorConfig
): Candidate? {
    if (!quad.isConvex) return null
    val areaFraction = quad.area / (w * h)
    if (areaFraction < config.minAreaFraction || areaFraction > config.maxAreaFraction) return null

    val edgeSupport = edgeSupport(quad, gradient, w, h)
    if (edgeSupport < 0.22) return null

    val contrast = insideOutsideContrast(quad, blurred, w, h)
    if (contrast < config.minContrast) return null

    val geometry = scoreQuad(quad, w.toDouble(), h.toDouble(), edgeSupport)
    val contrastScore = (contrast / 60.0).coerceIn(0.0, 1.0)
    val confidence = (0.75 * geometry + 0.25 * contrastScore).coerceIn(0.0, 1.0)
    return Candidate(quad, confidence, areaFraction, edgeSupport, contrast)
}

/**
 * Mean gradient strength along the four edges, normalised to 0..1.
 * Each sample takes the strongest gradient within +-2 px perpendicular to
 * the edge, so a quad inset by a pixel or two still finds its boundary.
 */
private fun edgeSupport(quad: ScanQuad, gradient: FloatArray, w: Int, h: Int): Double {
    var total = 0.0
    var samples = 0
    val corners = quad.corners
    for (e in 0 until 4) {
        val a = corners[e]
        val b = corners[(e + 1) % 4]
        val length = a.distanceTo(b)
        if (length < 1.0) return 0.0
        val steps = max(8, (length / 2.0).toInt())
        // Unit perpendicular to the edge.
        val px = -(b.y - a.y) / length
        val py = (b.x - a.x) / length
        for (s in 0..steps) {
            // Skip the immediate corner neighbourhood: corners of a
            // simplified quad are the least reliable part.
            val t = 0.04 + 0.92 * s / steps
            val cx = a.x + (b.x - a.x) * t
            val cy = a.y + (b.y - a.y) * t
            var strongest = 0f
            for (offset in -2..2) {
                val x = (cx + px * offset).toInt().coerceIn(0, w - 1)
                val y = (cy + py * offset).toInt().coerceIn(0, h - 1)
                strongest = max(strongest, gradient[y * w + x])
            }
            total += min(1.0, strongest / 55.0)
            samples++
        }
    }
    return if (samples == 0) 0.0 else total / samples
}

/** Absolute difference between mean luma inside the quad and outside it. */
private fun insideOutsideContrast(quad: ScanQuad, blurred: FloatArray, w: Int, h: Int): Double {
    val step = max(2, w / 90)
    var insideSum = 0.0; var insideCount = 0
    var outsideSum = 0.0; var outsideCount = 0
    val polygon = quad.corners
    var y = step / 2
    while (y < h) {
        var x = step / 2
        while (x < w) {
            val v = blurred[y * w + x]
            if (pointInPolygon(ScanPoint(x.toDouble(), y.toDouble()), polygon)) {
                insideSum += v; insideCount++
            } else {
                outsideSum += v; outsideCount++
            }
            x += step
        }
        y += step
    }
    if (insideCount == 0 || outsideCount == 0) return 0.0
    return abs(insideSum / insideCount - outsideSum / outsideCount)
}

// ---------------------------------------------------------------------
// Image primitives (working resolution, FloatArray luma 0..255)
// ---------------------------------------------------------------------

/** Separable Gaussian blur, kernel [1,4,6,4,1]/16, clamped borders. */
internal fun gaussianBlur(src: FloatArray, w: Int, h: Int): FloatArray {
    val kernel = floatArrayOf(1f, 4f, 6f, 4f, 1f)
    val tmp = FloatArray(w * h)
    val out = FloatArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            var sum = 0f
            for (k in -2..2) {
                sum += kernel[k + 2] * src[y * w + (x + k).coerceIn(0, w - 1)]
            }
            tmp[y * w + x] = sum / 16f
        }
    }
    for (y in 0 until h) {
        for (x in 0 until w) {
            var sum = 0f
            for (k in -2..2) {
                sum += kernel[k + 2] * tmp[(y + k).coerceIn(0, h - 1) * w + x]
            }
            out[y * w + x] = sum / 16f
        }
    }
    return out
}

/**
 * Sobel gradient magnitude, scaled so an ideal step edge of height D
 * (before blur) reads roughly D at its centre.
 */
internal fun sobelMagnitude(src: FloatArray, w: Int, h: Int): FloatArray {
    val out = FloatArray(w * h)
    fun at(x: Int, y: Int) = src[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
    for (y in 0 until h) {
        for (x in 0 until w) {
            val gx = (at(x + 1, y - 1) + 2 * at(x + 1, y) + at(x + 1, y + 1) -
                at(x - 1, y - 1) - 2 * at(x - 1, y) - at(x - 1, y + 1)) / 4f
            val gy = (at(x - 1, y + 1) + 2 * at(x, y + 1) + at(x + 1, y + 1) -
                at(x - 1, y - 1) - 2 * at(x, y - 1) - at(x + 1, y - 1)) / 4f
            out[y * w + x] = hypot(gx.toDouble(), gy.toDouble()).toFloat()
        }
    }
    return out
}

/** Otsu's threshold: the level maximising between-class variance. */
internal fun otsuThreshold(values: FloatArray): Double {
    val histogram = LongArray(256)
    for (v in values) histogram[v.toInt().coerceIn(0, 255)]++
    val total = values.size.toDouble()
    var sumAll = 0.0
    for (i in 0..255) sumAll += i * histogram[i]
    var sumBackground = 0.0
    var weightBackground = 0L
    var bestVariance = -1.0
    var bestThreshold = 127.0
    for (t in 0..255) {
        weightBackground += histogram[t]
        if (weightBackground == 0L) continue
        val weightForeground = values.size - weightBackground
        if (weightForeground == 0L) break
        sumBackground += t * histogram[t]
        val meanBackground = sumBackground / weightBackground
        val meanForeground = (sumAll - sumBackground) / weightForeground
        val between = weightBackground * weightForeground.toDouble() *
            (meanBackground - meanForeground) * (meanBackground - meanForeground) / total
        if (between > bestVariance) {
            bestVariance = between
            bestThreshold = t.toDouble()
        }
    }
    return bestThreshold
}

private fun integralImage(src: FloatArray, w: Int, h: Int): DoubleArray {
    val integral = DoubleArray((w + 1) * (h + 1))
    for (y in 0 until h) {
        var rowSum = 0.0
        for (x in 0 until w) {
            rowSum += src[y * w + x]
            integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + rowSum
        }
    }
    return integral
}

private fun boxSum(integral: DoubleArray, w: Int, h: Int, x: Int, y: Int, radius: Int): Double {
    val x0 = max(0, x - radius); val x1 = min(w - 1, x + radius)
    val y0 = max(0, y - radius); val y1 = min(h - 1, y + radius)
    val stride = w + 1
    return integral[(y1 + 1) * stride + x1 + 1] - integral[y0 * stride + x1 + 1] -
        integral[(y1 + 1) * stride + x0] + integral[y0 * stride + x0]
}

private fun boxMean(integral: DoubleArray, w: Int, h: Int, x: Int, y: Int, radius: Int): Double {
    val x0 = max(0, x - radius); val x1 = min(w - 1, x + radius)
    val y0 = max(0, y - radius); val y1 = min(h - 1, y + radius)
    return boxSum(integral, w, h, x, y, radius) / ((x1 - x0 + 1) * (y1 - y0 + 1))
}

/** Dilation then erosion with a square structuring element (via integral image). */
internal fun morphologicalClosing(mask: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
    if (radius <= 0) return mask.copyOf()
    fun integralOf(m: BooleanArray): DoubleArray {
        val f = FloatArray(w * h) { if (m[it]) 1f else 0f }
        return integralImage(f, w, h)
    }
    val dilated = BooleanArray(w * h)
    val maskIntegral = integralOf(mask)
    for (y in 0 until h) for (x in 0 until w) {
        dilated[y * w + x] = boxSum(maskIntegral, w, h, x, y, radius) > 0.0
    }
    val eroded = BooleanArray(w * h)
    val dilatedIntegral = integralOf(dilated)
    for (y in 0 until h) for (x in 0 until w) {
        val x0 = max(0, x - radius); val x1 = min(w - 1, x + radius)
        val y0 = max(0, y - radius); val y1 = min(h - 1, y + radius)
        val windowArea = (x1 - x0 + 1) * (y1 - y0 + 1)
        eroded[y * w + x] = boxSum(dilatedIntegral, w, h, x, y, radius) >= windowArea - 0.5
    }
    return eroded
}

// ---------------------------------------------------------------------
// Components, contour, hull, simplification
// ---------------------------------------------------------------------

internal class Component(val pixels: IntArray)

internal fun connectedComponents(mask: BooleanArray, w: Int, h: Int): List<Component> {
    val labels = IntArray(w * h) { -1 }
    val components = mutableListOf<Component>()
    val stack = IntArray(w * h)
    for (start in mask.indices) {
        if (!mask[start] || labels[start] != -1) continue
        val id = components.size
        val pixels = mutableListOf<Int>()
        var sp = 0
        stack[sp++] = start
        labels[start] = id
        while (sp > 0) {
            val p = stack[--sp]
            pixels += p
            val x = p % w
            val y = p / w
            if (x > 0 && mask[p - 1] && labels[p - 1] == -1) { labels[p - 1] = id; stack[sp++] = p - 1 }
            if (x < w - 1 && mask[p + 1] && labels[p + 1] == -1) { labels[p + 1] = id; stack[sp++] = p + 1 }
            if (y > 0 && mask[p - w] && labels[p - w] == -1) { labels[p - w] = id; stack[sp++] = p - w }
            if (y < h - 1 && mask[p + w] && labels[p + w] == -1) { labels[p + w] = id; stack[sp++] = p + w }
        }
        components += Component(pixels.toIntArray())
    }
    return components
}

/** Pixels of the component touching background (its contour, unordered). */
private fun boundaryPoints(component: Component, w: Int, h: Int): List<ScanPoint> {
    val inComponent = BooleanArray(w * h)
    for (p in component.pixels) inComponent[p] = true
    val boundary = mutableListOf<ScanPoint>()
    for (p in component.pixels) {
        val x = p % w
        val y = p / w
        val touchesOutside =
            x == 0 || !inComponent[p - 1] ||
                x == w - 1 || !inComponent[p + 1] ||
                y == 0 || !inComponent[p - w] ||
                y == h - 1 || !inComponent[p + w]
        if (touchesOutside) boundary += ScanPoint(x.toDouble(), y.toDouble())
    }
    return boundary
}

/** Andrew monotone chain convex hull, counter-clockwise, no repeated start. */
internal fun convexHull(points: List<ScanPoint>): List<ScanPoint> {
    val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
    if (sorted.size < 3) return sorted
    fun cross(o: ScanPoint, a: ScanPoint, b: ScanPoint) =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    val lower = mutableListOf<ScanPoint>()
    for (p in sorted) {
        while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0) {
            lower.removeAt(lower.size - 1)
        }
        lower += p
    }
    val upper = mutableListOf<ScanPoint>()
    for (p in sorted.asReversed()) {
        while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0) {
            upper.removeAt(upper.size - 1)
        }
        upper += p
    }
    // Drop the last point of each chain: it repeats the other's first.
    return lower.dropLast(1) + upper.dropLast(1)
}

/**
 * Douglas-Peucker simplification of a closed hull down to exactly four
 * points: DP with epsilon = 1% of perimeter (halved while it overshoots
 * below four), then least-triangle-area vertex removal while above four.
 */
internal fun simplifyHullToQuad(hull: List<ScanPoint>): ScanQuad? {
    if (hull.size < 4) return null
    if (hull.size == 4) return orderCorners(hull)
    var perimeter = 0.0
    for (i in hull.indices) perimeter += hull[i].distanceTo(hull[(i + 1) % hull.size])
    var epsilon = 0.01 * perimeter
    var simplified: List<ScanPoint> = emptyList()
    for (attempt in 0 until 8) {
        simplified = douglasPeuckerClosed(hull, epsilon)
        if (simplified.size >= 4) break
        epsilon /= 2.0
    }
    if (simplified.size < 4) return null
    val points = simplified.toMutableList()
    while (points.size > 4) {
        var worstIndex = 0
        var worstArea = Double.MAX_VALUE
        for (i in points.indices) {
            val prev = points[(i - 1 + points.size) % points.size]
            val next = points[(i + 1) % points.size]
            val area = abs(signedPolygonArea(listOf(prev, points[i], next)))
            if (area < worstArea) {
                worstArea = area
                worstIndex = i
            }
        }
        points.removeAt(worstIndex)
    }
    return orderCorners(points)
}

/** DP on a closed ring: split at the two farthest-apart hull points. */
private fun douglasPeuckerClosed(ring: List<ScanPoint>, epsilon: Double): List<ScanPoint> {
    var aIndex = 0
    var bIndex = 0
    var farthest = -1.0
    for (i in ring.indices) {
        for (j in i + 1 until ring.size) {
            val d = ring[i].distanceTo(ring[j])
            if (d > farthest) {
                farthest = d; aIndex = i; bIndex = j
            }
        }
    }
    fun chain(from: Int, to: Int): List<ScanPoint> {
        val out = mutableListOf<ScanPoint>()
        var i = from
        while (true) {
            out += ring[i]
            if (i == to) break
            i = (i + 1) % ring.size
        }
        return out
    }
    val first = douglasPeucker(chain(aIndex, bIndex), epsilon)
    val second = douglasPeucker(chain(bIndex, aIndex), epsilon)
    // Each chain includes both split points; drop the duplicates.
    return first.dropLast(1) + second.dropLast(1)
}

private fun douglasPeucker(points: List<ScanPoint>, epsilon: Double): List<ScanPoint> {
    if (points.size < 3) return points
    val keep = BooleanArray(points.size)
    keep[0] = true
    keep[points.size - 1] = true
    val stack = mutableListOf(0 to points.size - 1)
    while (stack.isNotEmpty()) {
        val (start, end) = stack.removeAt(stack.size - 1)
        if (end <= start + 1) continue
        var maxDistance = 0.0
        var maxIndex = -1
        for (i in start + 1 until end) {
            val d = pointToSegmentDistance(points[i], points[start], points[end])
            if (d > maxDistance) {
                maxDistance = d; maxIndex = i
            }
        }
        if (maxIndex >= 0 && maxDistance > epsilon) {
            keep[maxIndex] = true
            stack += start to maxIndex
            stack += maxIndex to end
        }
    }
    return points.filterIndexed { index, _ -> keep[index] }
}

private fun pointToSegmentDistance(p: ScanPoint, a: ScanPoint, b: ScanPoint): Double {
    val abx = b.x - a.x
    val aby = b.y - a.y
    val lengthSquared = abx * abx + aby * aby
    if (lengthSquared < 1e-9) return p.distanceTo(a)
    val t = (((p.x - a.x) * abx + (p.y - a.y) * aby) / lengthSquared).coerceIn(0.0, 1.0)
    return p.distanceTo(ScanPoint(a.x + abx * t, a.y + aby * t))
}

/** Quad from the hull's sum/difference extreme points. */
private fun extremeCorners(hull: List<ScanPoint>): ScanQuad? {
    val extremes = listOf(
        hull.minByOrNull { it.x + it.y } ?: return null,
        hull.maxByOrNull { it.x - it.y } ?: return null,
        hull.maxByOrNull { it.x + it.y } ?: return null,
        hull.minByOrNull { it.x - it.y } ?: return null
    )
    return orderCorners(extremes)
}

// ---------------------------------------------------------------------
// Corner refinement by edge line fitting
// ---------------------------------------------------------------------

/**
 * Refines [quad] by fitting a straight line (total least squares) to the
 * hull points lying along each edge and intersecting adjacent lines.
 * Falls back to the input quad when a fit is degenerate or would move a
 * corner implausibly far.
 */
private fun refineCorners(quad: ScanQuad, hull: List<ScanPoint>, w: Int, h: Int): ScanQuad {
    val diagonal = frameDiagonal(w.toDouble(), h.toDouble())
    val corners = quad.corners
    // Line per edge as (point on line, unit direction).
    val lines = arrayOfNulls<Pair<ScanPoint, ScanPoint>>(4)
    for (e in 0 until 4) {
        val a = corners[e]
        val b = corners[(e + 1) % 4]
        val edgeLength = a.distanceTo(b)
        if (edgeLength < 1.0) return quad
        val assigned = hull.filter { p ->
            val t = ((p.x - a.x) * (b.x - a.x) + (p.y - a.y) * (b.y - a.y)) /
                (edgeLength * edgeLength)
            // Middle stretch of the edge only: near corners a hull point
            // may belong to either edge and would tilt the fit.
            t in 0.10..0.90 &&
                pointToSegmentDistance(p, a, b) < 0.02 * diagonal &&
                (0 until 4).all { other ->
                    other == e || pointToSegmentDistance(
                        p, corners[other], corners[(other + 1) % 4]
                    ) >= pointToSegmentDistance(p, a, b)
                }
        }
        if (assigned.size < 4) return quad
        lines[e] = fitLine(assigned) ?: return quad
    }
    val refined = (0 until 4).map { corner ->
        val previous = lines[(corner + 3) % 4]!!
        val next = lines[corner]!!
        lineIntersection(previous, next) ?: return quad
    }
    val refinedQuad = ScanQuad(refined[0], refined[1], refined[2], refined[3])
    if (!refinedQuad.isConvex) return quad
    if (refinedQuad.maxCornerDistanceTo(quad) > 0.05 * diagonal) return quad
    val areaRatio = refinedQuad.area / quad.area
    if (areaRatio < 0.7 || areaRatio > 1.4) return quad
    return refinedQuad
}

/** Total-least-squares line through [points]: centroid + principal axis. */
private fun fitLine(points: List<ScanPoint>): Pair<ScanPoint, ScanPoint>? {
    val cx = points.sumOf { it.x } / points.size
    val cy = points.sumOf { it.y } / points.size
    var sxx = 0.0; var syy = 0.0; var sxy = 0.0
    for (p in points) {
        val dx = p.x - cx
        val dy = p.y - cy
        sxx += dx * dx; syy += dy * dy; sxy += dx * dy
    }
    if (sxx + syy < 1e-9) return null
    val theta = 0.5 * atan2(2 * sxy, sxx - syy)
    return ScanPoint(cx, cy) to ScanPoint(cos(theta), sin(theta))
}

private fun lineIntersection(
    first: Pair<ScanPoint, ScanPoint>,
    second: Pair<ScanPoint, ScanPoint>
): ScanPoint? {
    val (p1, d1) = first
    val (p2, d2) = second
    val denominator = d1.x * d2.y - d1.y * d2.x
    if (abs(denominator) < 1e-9) return null
    val t = ((p2.x - p1.x) * d2.y - (p2.y - p1.y) * d2.x) / denominator
    return ScanPoint(p1.x + d1.x * t, p1.y + d1.y * t)
}

// ---------------------------------------------------------------------
// Temporal smoothing for the live overlay
// ---------------------------------------------------------------------

/**
 * Smooths a stream of detections so the preview overlay is stable:
 * - Exponential moving average of corners with weight [alpha] on the new
 *   frame (0.4 default: responsive but not jittery).
 * - A detection whose corners jump more than [maxJumpFraction] of the
 *   frame diagonal is treated as an outlier (or a scene change): the old
 *   quad is held until [outlierFramesToAccept] consecutive detections
 *   agree on the new position, then it snaps.
 * - A missed detection holds the last quad, with decaying confidence, for
 *   up to [holdMissedFrames] frames before giving up to the fallback.
 */
class DocumentQuadSmoother(
    private val alpha: Double = 0.4,
    private val maxJumpFraction: Double = 0.18,
    private val holdMissedFrames: Int = 3,
    private val outlierFramesToAccept: Int = 2
) {
    private var current: ScanQuad? = null
    private var lastConfidence: Double = 0.0
    private var missedFrames: Int = 0
    private var pendingOutlier: ScanQuad? = null
    private var outlierCount: Int = 0

    fun update(result: DetectionResult, frameWidth: Int, frameHeight: Int): DetectionResult {
        val diagonal = frameDiagonal(frameWidth.toDouble(), frameHeight.toDouble())
        if (!result.found) {
            val held = current
            if (held != null && missedFrames < holdMissedFrames) {
                missedFrames++
                var decayed = lastConfidence
                repeat(missedFrames) { decayed *= 0.8 }
                return result.copy(
                    quad = held,
                    confidence = decayed,
                    found = true,
                    source = DetectionSource.DETECTED
                )
            }
            reset()
            return result
        }

        missedFrames = 0
        val existing = current
        if (existing == null) {
            current = result.quad
            lastConfidence = result.confidence
            return result
        }

        val jump = existing.maxCornerDistanceTo(result.quad)
        if (jump > maxJumpFraction * diagonal) {
            val pending = pendingOutlier
            if (pending != null && pending.maxCornerDistanceTo(result.quad) < 0.05 * diagonal) {
                outlierCount++
            } else {
                pendingOutlier = result.quad
                outlierCount = 1
            }
            if (outlierCount >= outlierFramesToAccept) {
                current = result.quad
                lastConfidence = result.confidence
                pendingOutlier = null
                outlierCount = 0
                return result
            }
            return result.copy(quad = existing, confidence = lastConfidence)
        }

        pendingOutlier = null
        outlierCount = 0
        val smoothed = existing.lerp(result.quad, alpha)
        current = smoothed
        lastConfidence = result.confidence
        return result.copy(quad = smoothed)
    }

    fun reset() {
        current = null
        lastConfidence = 0.0
        missedFrames = 0
        pendingOutlier = null
        outlierCount = 0
    }
}
