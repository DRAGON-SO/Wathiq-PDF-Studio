package com.wathiq.pdfstudio.feature.organizer

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure geometry and scoring for the Wathiq document scanner, kept free of
 * Android/CameraX/OpenCV so it is unit-testable on the JVM. Coordinates are
 * image pixels with the origin at the top-left, x growing right and y
 * growing down, unless a function says otherwise (normalised coordinates are
 * fractions of the frame size, in 0..1 for points inside the frame).
 *
 * Nothing here touches a camera or a bitmap: [DocumentDetector] finds the
 * corners on a luma plane, and the caller uses [Homography] (or the quad
 * itself) to warp the captured frame.
 */

/** A 2D point in image coordinates. */
data class ScanPoint(val x: Double, val y: Double) {
    operator fun plus(other: ScanPoint) = ScanPoint(x + other.x, y + other.y)
    operator fun minus(other: ScanPoint) = ScanPoint(x - other.x, y - other.y)
    operator fun times(scale: Double) = ScanPoint(x * scale, y * scale)

    fun distanceTo(other: ScanPoint): Double = hypot(x - other.x, y - other.y)

    /** Linear interpolation towards [other]; [t] = 0 is this point, 1 is [other]. */
    fun lerp(other: ScanPoint, t: Double) = ScanPoint(
        x + (other.x - x) * t,
        y + (other.y - y) * t
    )
}

/**
 * A document quadrilateral with corners in reading order:
 * top-left, top-right, bottom-right, bottom-left. Instances built by
 * [orderCorners] always follow that order; the primary constructor trusts
 * the caller, so prefer [orderCorners] for unordered input.
 */
data class ScanQuad(
    val topLeft: ScanPoint,
    val topRight: ScanPoint,
    val bottomRight: ScanPoint,
    val bottomLeft: ScanPoint
) {
    /** Corners in order TL, TR, BR, BL (clockwise in image coordinates). */
    val corners: List<ScanPoint> get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    /** Polygon area in square pixels (always non-negative). */
    val area: Double get() = abs(signedPolygonArea(corners))

    val centroid: ScanPoint
        get() = ScanPoint(
            corners.sumOf { it.x } / 4.0,
            corners.sumOf { it.y } / 4.0
        )

    /** Side lengths in order: top, right, bottom, left. */
    val sideLengths: List<Double>
        get() = listOf(
            topLeft.distanceTo(topRight),
            topRight.distanceTo(bottomRight),
            bottomRight.distanceTo(bottomLeft),
            bottomLeft.distanceTo(topLeft)
        )

    val perimeter: Double get() = sideLengths.sum()

    /** Mean width of the top/bottom edges. */
    val width: Double get() = (sideLengths[0] + sideLengths[2]) / 2.0

    /** Mean height of the left/right edges. */
    val height: Double get() = (sideLengths[1] + sideLengths[3]) / 2.0

    /** Long side over short side; 1.0 is square, A4 portrait is about 1.414. */
    val aspectRatio: Double
        get() {
            val w = width
            val h = height
            if (w <= 0.0 || h <= 0.0) return Double.POSITIVE_INFINITY
            return max(w, h) / min(w, h)
        }

    /** True when every interior angle is below 180 degrees (no dent, no bow-tie). */
    val isConvex: Boolean get() = isConvexPolygon(corners)

    /** Interior angles in degrees, in corner order TL, TR, BR, BL. */
    val interiorAnglesDeg: List<Double> get() = interiorAnglesDeg(corners)

    /** This quad expressed as fractions of a [frameWidth] x [frameHeight] frame. */
    fun normalised(frameWidth: Double, frameHeight: Double): ScanQuad {
        require(frameWidth > 0.0 && frameHeight > 0.0) { "frame size must be positive" }
        fun n(p: ScanPoint) = ScanPoint(p.x / frameWidth, p.y / frameHeight)
        return ScanQuad(n(topLeft), n(topRight), n(bottomRight), n(bottomLeft))
    }

    /** Inverse of [normalised]: fractions of the frame back to pixels. */
    fun denormalised(frameWidth: Double, frameHeight: Double): ScanQuad {
        require(frameWidth > 0.0 && frameHeight > 0.0) { "frame size must be positive" }
        fun d(p: ScanPoint) = ScanPoint(p.x * frameWidth, p.y * frameHeight)
        return ScanQuad(d(topLeft), d(topRight), d(bottomRight), d(bottomLeft))
    }

    /** Corner-wise linear interpolation towards [other] (temporal smoothing). */
    fun lerp(other: ScanQuad, t: Double) = ScanQuad(
        topLeft.lerp(other.topLeft, t),
        topRight.lerp(other.topRight, t),
        bottomRight.lerp(other.bottomRight, t),
        bottomLeft.lerp(other.bottomLeft, t)
    )

    /** Largest corner-to-corner distance to [other], in pixels. */
    fun maxCornerDistanceTo(other: ScanQuad): Double =
        corners.zip(other.corners).maxOf { (a, b) -> a.distanceTo(b) }

    companion object {
        /**
         * The full frame shrunk by [marginFraction] on every side: the
         * fallback quad shown when no document is detected, so the user can
         * still drag corners manually or capture the whole frame.
         */
        fun fullFrame(frameWidth: Double, frameHeight: Double, marginFraction: Double = 0.04): ScanQuad {
            val mx = frameWidth * marginFraction
            val my = frameHeight * marginFraction
            return ScanQuad(
                ScanPoint(mx, my),
                ScanPoint(frameWidth - mx, my),
                ScanPoint(frameWidth - mx, frameHeight - my),
                ScanPoint(mx, frameHeight - my)
            )
        }
    }
}

/**
 * Orders four unordered points as TL, TR, BR, BL using the classic
 * sum/difference extremes: TL minimises x+y, BR maximises it, TR maximises
 * x-y and BL minimises it. Returns null unless exactly four distinct,
 * finite points forming a convex quad are supplied.
 */
fun orderCorners(points: List<ScanPoint>): ScanQuad? {
    if (points.size != 4) return null
    if (points.any { !it.x.isFinite() || !it.y.isFinite() }) return null
    if (points.distinct().size != 4) return null
    val topLeft = points.minByOrNull { it.x + it.y } ?: return null
    val bottomRight = points.maxByOrNull { it.x + it.y } ?: return null
    val topRight = points.maxByOrNull { it.x - it.y } ?: return null
    val bottomLeft = points.minByOrNull { it.x - it.y } ?: return null
    val quad = ScanQuad(topLeft, topRight, bottomRight, bottomLeft)
    if (quad.corners.distinct().size != 4) return null
    if (!quad.isConvex || quad.area <= 0.0) return null
    return quad
}

/** Signed shoelace area; positive for clockwise winding in image coordinates. */
fun signedPolygonArea(points: List<ScanPoint>): Double {
    if (points.size < 3) return 0.0
    var sum = 0.0
    for (i in points.indices) {
        val a = points[i]
        val b = points[(i + 1) % points.size]
        sum += a.x * b.y - b.x * a.y
    }
    return sum / 2.0
}

/** True when all turns of the polygon go the same way (strictly convex). */
fun isConvexPolygon(points: List<ScanPoint>): Boolean {
    if (points.size < 3) return false
    var sign = 0
    for (i in points.indices) {
        val a = points[i]
        val b = points[(i + 1) % points.size]
        val c = points[(i + 2) % points.size]
        val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        if (abs(cross) < 1e-9) return false // collinear triple: degenerate corner
        val s = if (cross > 0) 1 else -1
        if (sign == 0) sign = s else if (s != sign) return false
    }
    return true
}

/** Interior angle at every vertex, in degrees (0..180 for convex polygons). */
fun interiorAnglesDeg(points: List<ScanPoint>): List<Double> {
    if (points.size < 3) return emptyList()
    return points.indices.map { i ->
        val prev = points[(i - 1 + points.size) % points.size]
        val vertex = points[i]
        val next = points[(i + 1) % points.size]
        val v1 = prev - vertex
        val v2 = next - vertex
        val len1 = hypot(v1.x, v1.y)
        val len2 = hypot(v2.x, v2.y)
        if (len1 < 1e-9 || len2 < 1e-9) {
            0.0
        } else {
            val cos = ((v1.x * v2.x + v1.y * v2.y) / (len1 * len2)).coerceIn(-1.0, 1.0)
            Math.toDegrees(acos(cos))
        }
    }
}

/** Even-odd point-in-polygon test; points on an edge may go either way. */
fun pointInPolygon(point: ScanPoint, polygon: List<ScanPoint>): Boolean {
    var inside = false
    var j = polygon.size - 1
    for (i in polygon.indices) {
        val a = polygon[i]
        val b = polygon[j]
        if ((a.y > point.y) != (b.y > point.y)) {
            val xAtY = a.x + (point.y - a.y) * (b.x - a.x) / (b.y - a.y)
            if (point.x < xAtY) inside = !inside
        }
        j = i
    }
    return inside
}

// ---------------------------------------------------------------------
// Quad scoring (pure): how document-like is this quadrilateral?
// ---------------------------------------------------------------------

/**
 * Scores a candidate quad in 0..1 from geometry plus caller-measured
 * [edgeSupport] (0..1: how much image gradient lies along the four edges;
 * see [DocumentDetector]). A non-convex or degenerate quad scores 0.
 *
 * Geometry terms, each 0..1:
 * - area: fraction of the frame covered; full marks for 0.30..0.88,
 *   tapering to 0 at 0.03 (a speck) and 0.995 (the whole frame, i.e. the
 *   background itself rather than a document on it). The peak starts at
 *   0.30 because the user frames the page to fill much of the view, and
 *   because a sub-rectangle of the page (its lit half under a shadow, a
 *   photo printed on it) must not outscore the whole page.
 * - angles: mean deviation of the interior angles from 90 degrees;
 *   perspective legitimately bends angles, so full marks up to 12 degrees
 *   of mean deviation, 0 at 45.
 * - aspect: long/short side; full marks up to 1.75 (covers A4/Letter with
 *   perspective), 0 at 4.0 (a strip, not a page).
 *
 * Weights: edge support 0.40, area 0.25, angles 0.20, aspect 0.15. Edge
 * support dominates because a real page boundary is a strong, continuous
 * gradient, while random quads over clutter score well geometrically.
 */
fun scoreQuad(
    quad: ScanQuad,
    frameWidth: Double,
    frameHeight: Double,
    edgeSupport: Double
): Double {
    if (frameWidth <= 0.0 || frameHeight <= 0.0) return 0.0
    if (!quad.isConvex || quad.area <= 0.0) return 0.0

    val areaFraction = quad.area / (frameWidth * frameHeight)
    val areaScore = when {
        areaFraction <= 0.03 || areaFraction >= 0.995 -> 0.0
        areaFraction < 0.30 -> (areaFraction - 0.03) / (0.30 - 0.03)
        areaFraction > 0.88 -> (0.995 - areaFraction) / (0.995 - 0.88)
        else -> 1.0
    }

    val meanAngleDeviation = quad.interiorAnglesDeg.map { abs(it - 90.0) }.average()
    val angleScore = when {
        meanAngleDeviation <= 12.0 -> 1.0
        meanAngleDeviation >= 45.0 -> 0.0
        else -> 1.0 - (meanAngleDeviation - 12.0) / (45.0 - 12.0)
    }

    val aspect = quad.aspectRatio
    val aspectScore = when {
        !aspect.isFinite() -> 0.0
        aspect <= 1.75 -> 1.0
        aspect >= 4.0 -> 0.0
        else -> 1.0 - (aspect - 1.75) / (4.0 - 1.75)
    }

    val edge = edgeSupport.coerceIn(0.0, 1.0)
    val weighted = 0.40 * edge + 0.25 * areaScore + 0.20 * angleScore + 0.15 * aspectScore
    // Area also gates multiplicatively: a speck or the whole frame must
    // not score well just because its edges are strong and square.
    return (weighted * (0.55 + 0.45 * areaScore)).coerceIn(0.0, 1.0)
}

// ---------------------------------------------------------------------
// Homography: perspective warp from the detected quad to a rectangle.
// ---------------------------------------------------------------------

/**
 * A 3x3 projective transform, row-major:
 *   x' = (m0 x + m1 y + m2) / (m6 x + m7 y + m8)
 *   y' = (m3 x + m4 y + m5) / (m6 x + m7 y + m8)
 * Build one with [computeHomography]; [inverse] gives the reverse mapping
 * (rectangle back to camera frame), which is what a warp loop needs when
 * it iterates over output pixels and samples the source.
 */
class Homography(val matrix: DoubleArray) {
    init {
        require(matrix.size == 9) { "homography matrix must have 9 elements" }
    }

    fun map(point: ScanPoint): ScanPoint {
        val w = matrix[6] * point.x + matrix[7] * point.y + matrix[8]
        return ScanPoint(
            (matrix[0] * point.x + matrix[1] * point.y + matrix[2]) / w,
            (matrix[3] * point.x + matrix[4] * point.y + matrix[5]) / w
        )
    }

    /** Inverse transform, or null when the matrix is singular. */
    fun inverse(): Homography? {
        val a = matrix[0]; val b = matrix[1]; val c = matrix[2]
        val d = matrix[3]; val e = matrix[4]; val f = matrix[5]
        val g = matrix[6]; val h = matrix[7]; val i = matrix[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (abs(det) < 1e-12) return null
        val inv = 1.0 / det
        return Homography(
            doubleArrayOf(
                (e * i - f * h) * inv, (c * h - b * i) * inv, (b * f - c * e) * inv,
                (f * g - d * i) * inv, (a * i - c * g) * inv, (c * d - a * f) * inv,
                (d * h - e * g) * inv, (b * g - a * h) * inv, (a * e - b * d) * inv
            )
        )
    }

    companion object {
        val IDENTITY = Homography(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))
    }
}

/**
 * Solves the homography mapping each of the four [source] points onto the
 * matching [destination] point (direct linear transform, Gaussian
 * elimination with partial pivoting). Returns null for degenerate input
 * (collinear/duplicate points, wrong counts).
 */
fun computeHomography(source: List<ScanPoint>, destination: List<ScanPoint>): Homography? {
    if (source.size != 4 || destination.size != 4) return null
    if (source.any { !it.x.isFinite() || !it.y.isFinite() } ||
        destination.any { !it.x.isFinite() || !it.y.isFinite() }
    ) return null

    // Unknowns h0..h7 with h8 fixed to 1. Each correspondence gives:
    //   x h0 + y h1 + h2 - X x h6 - X y h7 = X
    //   x h3 + y h4 + h5 - Y x h6 - Y y h7 = Y
    val n = 8
    val a = Array(n) { DoubleArray(n + 1) }
    for (k in 0 until 4) {
        val s = source[k]
        val d = destination[k]
        a[2 * k] = doubleArrayOf(s.x, s.y, 1.0, 0.0, 0.0, 0.0, -d.x * s.x, -d.x * s.y, d.x)
        a[2 * k + 1] = doubleArrayOf(0.0, 0.0, 0.0, s.x, s.y, 1.0, -d.y * s.x, -d.y * s.y, d.y)
    }

    for (col in 0 until n) {
        var pivot = col
        for (row in col + 1 until n) {
            if (abs(a[row][col]) > abs(a[pivot][col])) pivot = row
        }
        if (abs(a[pivot][col]) < 1e-10) return null
        if (pivot != col) {
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
        }
        val divisor = a[col][col]
        for (row in 0 until n) {
            if (row == col) continue
            val factor = a[row][col] / divisor
            if (factor == 0.0) continue
            for (j in col..n) a[row][j] -= factor * a[col][j]
        }
    }
    val h = DoubleArray(9)
    for (i in 0 until n) h[i] = a[i][n] / a[i][i]
    h[8] = 1.0
    if (h.any { !it.isFinite() }) return null
    return Homography(h)
}

/**
 * Output size for warping [quad] flat: the longer of each pair of opposite
 * edges, so no side is downscaled. At least 1x1.
 */
fun warpOutputSize(quad: ScanQuad): Pair<Int, Int> {
    val sides = quad.sideLengths
    val w = max(sides[0], sides[2]).roundToInt().coerceAtLeast(1)
    val h = max(sides[1], sides[3]).roundToInt().coerceAtLeast(1)
    return w to h
}

/**
 * Homography mapping [quad] (camera frame) onto the rectangle
 * (0,0)-(outWidth,outHeight), ready for perspective correction.
 */
fun quadToRectHomography(quad: ScanQuad, outWidth: Int, outHeight: Int): Homography? {
    if (outWidth <= 0 || outHeight <= 0) return null
    return computeHomography(
        quad.corners,
        listOf(
            ScanPoint(0.0, 0.0),
            ScanPoint(outWidth.toDouble(), 0.0),
            ScanPoint(outWidth.toDouble(), outHeight.toDouble()),
            ScanPoint(0.0, outHeight.toDouble())
        )
    )
}

/** Diagonal length of a frame, handy for normalising distances. */
fun frameDiagonal(frameWidth: Double, frameHeight: Double): Double =
    sqrt(frameWidth * frameWidth + frameHeight * frameHeight)
