package com.wathiq.pdfstudio.feature.organizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Synthetic-frame tests: a filled quad of known corners is rendered into a
 * luma plane, so corner error is measured against ground truth, not
 * eyeballed. These prove the pipeline on clean synthetic data only; real
 * camera frames (shadow, glare, textured desks) are harder and are not
 * claimed here.
 */
class DocumentDetectorTest {

    private val width = 320
    private val height = 240

    // ---------------- synthetic rendering ----------------

    private fun insideQuad(x: Double, y: Double, quad: ScanQuad): Boolean {
        // Same-side test against the four directed edges (convex quad).
        var sign = 0
        val corners = quad.corners
        for (i in 0 until 4) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            val cross = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
            if (cross == 0.0) continue
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    private fun render(
        quad: ScanQuad?,
        paper: Int = 225,
        background: Int = 45,
        noiseSigma: Double = 0.0,
        textLines: Boolean = false,
        seed: Int = 42
    ): ByteArray {
        val random = Random(seed)
        val luma = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var value = if (quad != null && insideQuad(x + 0.5, y + 0.5, quad)) {
                    // Dark "text" stripes inside the paper: holes the
                    // closing/fill logic must survive.
                    if (textLines && (y % 18) in 0..3 && x % 90 in 10..80) 60 else paper
                } else {
                    background
                }
                if (noiseSigma > 0.0) {
                    value += (random.nextGaussian() * noiseSigma).toInt()
                }
                luma[y * width + x] = value.coerceIn(0, 255).toByte()
            }
        }
        return luma
    }

    private fun Random.nextGaussian(): Double {
        // Box-Muller.
        val u1 = nextDouble().coerceAtLeast(1e-9)
        val u2 = nextDouble()
        return kotlin.math.sqrt(-2.0 * kotlin.math.ln(u1)) *
            kotlin.math.cos(2.0 * Math.PI * u2)
    }

    private fun cornerErrors(detected: ScanQuad, truth: ScanQuad): List<Double> =
        detected.corners.zip(truth.corners).map { (a, b) -> hypot(a.x - b.x, a.y - b.y) }

    private fun assertDetectedAccurately(
        result: DetectionResult,
        truth: ScanQuad,
        maxMeanError: Double = 5.0,
        maxCornerError: Double = 10.0
    ) {
        assertTrue("expected detection, got fallback (conf=${result.confidence})", result.found)
        assertEquals(DetectionSource.DETECTED, result.source)
        val errors = cornerErrors(result.quad, truth)
        assertTrue(
            "mean corner error ${errors.average()} px (errors=$errors)",
            errors.average() <= maxMeanError
        )
        assertTrue(
            "worst corner error ${errors.max()} px (errors=$errors)",
            errors.max() <= maxCornerError
        )
    }

    // ---------------- detection ----------------

    @Test fun detectsTiltedLightDocumentOnDarkBackground() {
        val truth = ScanQuad(
            ScanPoint(70.0, 35.0), ScanPoint(250.0, 55.0),
            ScanPoint(235.0, 210.0), ScanPoint(55.0, 185.0)
        )
        val result = detectDocument(render(truth), width, height)
        assertDetectedAccurately(result, truth)
        assertTrue("confidence ${result.confidence}", result.confidence > 0.7)
        assertTrue(result.contrast > 100.0)
        assertTrue(result.edgeSupport > 0.7)
    }

    @Test fun detectsAxisAlignedDocument() {
        val truth = ScanQuad(
            ScanPoint(60.0, 30.0), ScanPoint(260.0, 30.0),
            ScanPoint(260.0, 210.0), ScanPoint(60.0, 210.0)
        )
        assertDetectedAccurately(detectDocument(render(truth), width, height), truth)
    }

    @Test fun detectsPerspectiveDocument() {
        // Strong keystone: far edge much shorter than near edge.
        val truth = ScanQuad(
            ScanPoint(110.0, 25.0), ScanPoint(215.0, 25.0),
            ScanPoint(285.0, 220.0), ScanPoint(35.0, 220.0)
        )
        assertDetectedAccurately(
            detectDocument(render(truth), width, height), truth,
            maxMeanError = 6.0, maxCornerError = 12.0
        )
    }

    @Test fun detectsDarkDocumentOnLightBackground() {
        val truth = ScanQuad(
            ScanPoint(75.0, 40.0), ScanPoint(245.0, 30.0),
            ScanPoint(260.0, 200.0), ScanPoint(60.0, 215.0)
        )
        val result = detectDocument(render(truth, paper = 50, background = 215), width, height)
        assertDetectedAccurately(result, truth)
    }

    @Test fun detectsDocumentWithTextAndNoise() {
        val truth = ScanQuad(
            ScanPoint(65.0, 40.0), ScanPoint(255.0, 60.0),
            ScanPoint(240.0, 205.0), ScanPoint(50.0, 180.0)
        )
        val result = detectDocument(
            render(truth, noiseSigma = 8.0, textLines = true), width, height
        )
        assertDetectedAccurately(result, truth, maxMeanError = 6.0, maxCornerError = 12.0)
    }

    @Test fun shadowAcrossHalfThePageStillFindsWholePage() {
        // Right half of the paper in shadow (105 vs lit 225, desk 45):
        // the bright half alone is a tempting smaller quad; the edge-mask
        // candidate outlines the whole page and must win the tie-break.
        val truth = ScanQuad(
            ScanPoint(70.0, 35.0), ScanPoint(250.0, 55.0),
            ScanPoint(235.0, 210.0), ScanPoint(55.0, 185.0)
        )
        val luma = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                luma[y * width + x] = when {
                    !insideQuad(x + 0.5, y + 0.5, truth) -> 45
                    x < width / 2 -> 225
                    else -> 105
                }.toByte()
            }
        }
        assertDetectedAccurately(
            detectDocument(luma, width, height), truth,
            maxMeanError = 6.0, maxCornerError = 12.0
        )
    }

    @Test fun respectsRowStride() {
        val truth = ScanQuad(
            ScanPoint(70.0, 35.0), ScanPoint(250.0, 55.0),
            ScanPoint(235.0, 210.0), ScanPoint(55.0, 185.0)
        )
        val tight = render(truth)
        val stride = width + 32
        val padded = ByteArray(stride * height) { 0 }
        for (y in 0 until height) {
            tight.copyInto(padded, y * stride, y * width, (y + 1) * width)
        }
        assertDetectedAccurately(detectDocument(padded, width, height, stride), truth)
    }

    // ---------------- no document ----------------

    @Test fun uniformFrameFallsBackToFullFrame() {
        val result = detectDocument(render(null, background = 128), width, height)
        assertFalse(result.found)
        assertEquals(DetectionSource.FALLBACK_FULL_FRAME, result.source)
        assertEquals(0.0, result.confidence, 0.0)
        // Fallback quad is the frame inset by the configured margin.
        assertEquals(width * 0.04, result.quad.topLeft.x, 1e-9)
        assertEquals(height * 0.04, result.quad.topLeft.y, 1e-9)
        assertEquals(width * 0.96, result.quad.bottomRight.x, 1e-9)
    }

    @Test fun pureNoiseIsNotADocument() {
        val random = Random(7)
        val luma = ByteArray(width * height) { random.nextInt(0, 256).toByte() }
        val result = detectDocument(luma, width, height)
        assertFalse("noise detected as document (conf=${result.confidence})", result.found)
    }

    @Test fun gentleNoiseWithoutDocumentIsNotDetected() {
        val result = detectDocument(
            render(null, background = 120, noiseSigma = 6.0), width, height
        )
        assertFalse(result.found)
    }

    @Test fun veryLowContrastIsNotDetected() {
        // Paper only 8 gray levels above the desk: below the contrast gate,
        // the honest answer is "not found", not a guessed quad.
        val truth = ScanQuad(
            ScanPoint(70.0, 35.0), ScanPoint(250.0, 55.0),
            ScanPoint(235.0, 210.0), ScanPoint(55.0, 185.0)
        )
        val result = detectDocument(render(truth, paper = 128, background = 120), width, height)
        assertFalse(result.found)
    }

    @Test fun invalidInputFallsBackInsteadOfThrowing() {
        assertFalse(detectDocument(ByteArray(0), 0, 0).found)
        assertFalse(detectDocument(ByteArray(100), width, height).found)
        assertFalse(detectDocument(ByteArray(width * height), width, height, rowStride = 10).found)
    }

    // ---------------- primitives ----------------

    @Test fun otsuSeparatesTwoLevels() {
        val values = FloatArray(1000) { if (it < 500) 40f else 220f }
        val threshold = otsuThreshold(values)
        assertTrue(threshold >= 40.0 && threshold < 220.0)
    }

    @Test fun closingFillsSmallHole() {
        val w = 21; val h = 21
        val mask = BooleanArray(w * h) { true }
        mask[10 * w + 10] = false
        val closed = morphologicalClosing(mask, w, h, radius = 2)
        assertTrue(closed[10 * w + 10])
    }

    @Test fun convexHullOfSquareWithInteriorPoints() {
        val points = listOf(
            ScanPoint(0.0, 0.0), ScanPoint(10.0, 0.0),
            ScanPoint(10.0, 10.0), ScanPoint(0.0, 10.0),
            ScanPoint(5.0, 5.0), ScanPoint(3.0, 7.0)
        )
        val hull = convexHull(points)
        assertEquals(4, hull.size)
        assertEquals(100.0, kotlin.math.abs(signedPolygonArea(hull)), 1e-9)
    }

    // ---------------- temporal smoothing ----------------

    private fun detection(quad: ScanQuad, confidence: Double = 0.9) = DetectionResult(
        quad = quad, confidence = confidence, found = true,
        source = DetectionSource.DETECTED, areaFraction = 0.5,
        edgeSupport = 0.9, contrast = 150.0
    )

    private fun fallback() = DetectionResult(
        quad = ScanQuad.fullFrame(width.toDouble(), height.toDouble()),
        confidence = 0.0, found = false,
        source = DetectionSource.FALLBACK_FULL_FRAME,
        areaFraction = 0.0, edgeSupport = 0.0, contrast = 0.0
    )

    @Test fun smootherEasesTowardsNewQuad() {
        val smoother = DocumentQuadSmoother(alpha = 0.4)
        val first = ScanQuad(
            ScanPoint(60.0, 30.0), ScanPoint(260.0, 30.0),
            ScanPoint(260.0, 210.0), ScanPoint(60.0, 210.0)
        )
        val moved = first.lerp(
            ScanQuad(
                ScanPoint(80.0, 30.0), ScanPoint(280.0, 30.0),
                ScanPoint(280.0, 210.0), ScanPoint(80.0, 210.0)
            ), 1.0
        )
        assertEquals(first, smoother.update(detection(first), width, height).quad)
        val smoothed = smoother.update(detection(moved), width, height).quad
        // 40% of the 20px move, not the whole jump.
        assertEquals(68.0, smoothed.topLeft.x, 1e-9)
    }

    @Test fun smootherHoldsOutlierThenAcceptsSceneChange() {
        val smoother = DocumentQuadSmoother()
        val first = ScanQuad(
            ScanPoint(30.0, 20.0), ScanPoint(150.0, 20.0),
            ScanPoint(150.0, 140.0), ScanPoint(30.0, 140.0)
        )
        val farAway = ScanQuad(
            ScanPoint(180.0, 100.0), ScanPoint(300.0, 100.0),
            ScanPoint(300.0, 220.0), ScanPoint(180.0, 220.0)
        )
        smoother.update(detection(first), width, height)
        // One far frame: held.
        assertEquals(first, smoother.update(detection(farAway), width, height).quad)
        // Second consecutive agreeing far frame: accepted as scene change.
        assertEquals(farAway, smoother.update(detection(farAway), width, height).quad)
    }

    @Test fun smootherHoldsThroughBriefMissThenFallsBack() {
        val smoother = DocumentQuadSmoother(holdMissedFrames = 2)
        val quad = ScanQuad(
            ScanPoint(60.0, 30.0), ScanPoint(260.0, 30.0),
            ScanPoint(260.0, 210.0), ScanPoint(60.0, 210.0)
        )
        smoother.update(detection(quad), width, height)
        val held1 = smoother.update(fallback(), width, height)
        assertTrue(held1.found)
        assertEquals(quad, held1.quad)
        assertTrue(held1.confidence < 0.9)
        assertTrue(smoother.update(fallback(), width, height).found)
        val givenUp = smoother.update(fallback(), width, height)
        assertFalse(givenUp.found)
        assertEquals(DetectionSource.FALLBACK_FULL_FRAME, givenUp.source)
    }

    @Test fun detectorClassSmoothsAcrossFrames() {
        val detector = DocumentDetector()
        val truth = ScanQuad(
            ScanPoint(70.0, 35.0), ScanPoint(250.0, 55.0),
            ScanPoint(235.0, 210.0), ScanPoint(55.0, 185.0)
        )
        val frame = render(truth)
        val first = detector.detectSmoothed(frame, width, height)
        val second = detector.detectSmoothed(frame, width, height)
        assertTrue(first.found && second.found)
        // Identical frames: smoothed quad is stable.
        assertTrue(first.quad.maxCornerDistanceTo(second.quad) < 1.0)
        detector.reset()
        assertTrue(detector.detectSmoothed(frame, width, height).found)
    }
}
