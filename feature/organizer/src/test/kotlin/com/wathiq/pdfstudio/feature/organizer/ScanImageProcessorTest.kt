package com.wathiq.pdfstudio.feature.organizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pure-logic tests for the scanner models/math. Bitmap-level work
 * (ScanImageProcessor) needs a device and is not covered here.
 */
class ScanImageProcessorTest {

    private fun gray(v: Int) =
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    private fun argb(r: Int, g: Int, b: Int) =
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun red(p: Int) = (p ushr 16) and 0xFF
    private fun green(p: Int) = (p ushr 8) and 0xFF
    private fun blue(p: Int) = p and 0xFF

    // ---------------- models ----------------

    @Test fun adjustmentsNormalizeAndReset() {
        val adj = ScanAdjustments(2f, -2f, 0.5f, 3f).normalized()
        assertEquals(1f, adj.brightness, 0f)
        assertEquals(-1f, adj.contrast, 0f)
        assertEquals(0.5f, adj.saturation, 0f)
        assertEquals(1f, adj.sharpness, 0f)
        assertFalse(adj.isNeutral)
        assertTrue(adj.reset().isNeutral)
        assertEquals(ScanAdjustments.DEFAULT, adj.reset())
    }

    @Test fun optionsNormalizeClampsLimitsAndRotation() {
        val opts = ScanProcessOptions(
            rotationDegrees = 100,
            maxDimension = 999_999,
            maxPixels = 999_999_999
        ).normalized()
        assertEquals(90, opts.rotationDegrees)
        assertEquals(ScanImageLimits.HARD_MAX_DIMENSION, opts.maxDimension)
        assertEquals(ScanImageLimits.HARD_MAX_PIXELS, opts.maxPixels)

        val save = ScanSaveOptions(
            jpegQuality = 250, minQuality = 300, maxBytes = -5L
        ).normalized()
        assertEquals(100, save.jpegQuality)
        assertEquals(100, save.minQuality)
        assertNull(save.maxBytes)
    }

    @Test fun allRequiredFiltersExist() {
        assertEquals(
            listOf(
                ScanFilter.ORIGINAL, ScanFilter.AUTO, ScanFilter.MAGIC,
                ScanFilter.GRAY, ScanFilter.BLACK_AND_WHITE,
                ScanFilter.DOCUMENT, ScanFilter.LIGHTEN, ScanFilter.DARKEN
            ),
            ScanFilter.entries.toList()
        )
    }

    // ---------------- corners ----------------

    @Test fun cornersValidity() {
        assertTrue(ScanCorners.fullFrame().isValid())
        assertTrue(ScanCorners.inset().isValid())
        // Bow-tie (crossed corners) is not convex.
        val bowTie = ScanCorners(
            ScanCornerPoint(0f, 0f), ScanCornerPoint(1f, 1f),
            ScanCornerPoint(1f, 0f), ScanCornerPoint(0f, 1f)
        )
        assertFalse(bowTie.isValid())
        // Too small.
        assertFalse(ScanCorners.inset(0.49f).isValid())
        // Outside the frame until clamped.
        val outside = ScanCorners(
            ScanCornerPoint(-0.1f, 0f), ScanCornerPoint(1f, 0f),
            ScanCornerPoint(1f, 1f), ScanCornerPoint(0f, 1f)
        )
        assertFalse(outside.isValid())
        assertTrue(outside.clampedToFrame().isValid())
    }

    @Test fun cornersToPixelsAndRotationRoundTrip() {
        val corners = ScanCorners.inset(0.1f)
        val px = corners.toPixels(101, 201)
        assertEquals(10f, px[0].x, 0.01f)
        assertEquals(20f, px[0].y, 0.01f)
        assertEquals(90f, px[2].x, 0.01f)
        assertEquals(180f, px[2].y, 0.01f)

        val rotated = corners.rotatedClockwise(1)
        assertTrue(rotated.isValid())
        val back = rotated.rotatedClockwise(3)
        for ((a, b) in corners.points.zip(back.points)) {
            assertEquals(a.x, b.x, 0.0001f)
            assertEquals(a.y, b.y, 0.0001f)
        }
        assertEquals(corners, corners.rotatedClockwise(4))
    }

    // ---------------- sizing / sampling ----------------

    @Test fun cappedSizePreservesAspectAndNeverUpscales() {
        assertEquals(
            ScanSize(800, 600),
            ScanImageMath.cappedSize(800, 600, 3508, 12_000_000)
        )
        assertEquals(
            ScanSize(3508, 2631),
            ScanImageMath.cappedSize(4000, 3000, 3508, 12_000_000)
        )
        // Pixel cap binds even when the long side fits.
        val byPixels = ScanImageMath.cappedSize(4000, 4000, 6000, 4_000_000)
        assertEquals(ScanSize(2000, 2000), byPixels)
        assertEquals(ScanSize(1, 1), ScanImageMath.cappedSize(0, 10, 100, 1000))
    }

    @Test fun inSampleSizeIsPowerOfTwoAndBoundsMemory() {
        assertEquals(1, ScanImageMath.calculateInSampleSize(1000, 800, 3508, 12_000_000))
        // 8000x6000: sample 2 -> 4000x3000 (12 MP, within 2x cap).
        assertEquals(2, ScanImageMath.calculateInSampleSize(8000, 6000, 3508, 12_000_000))
        // Huge square: keeps doubling until pixels are bounded.
        val sample = ScanImageMath.calculateInSampleSize(16000, 16000, 3508, 12_000_000)
        assertTrue(sample >= 4)
        assertEquals(0, sample and (sample - 1)) // power of two
        assertEquals(1, ScanImageMath.calculateInSampleSize(0, 0, 100, 1000))
    }

    @Test fun outputSizeForQuadUsesLongerEdges() {
        val quad = listOf(
            ScanCornerPoint(10f, 10f), ScanCornerPoint(110f, 20f),
            ScanCornerPoint(100f, 220f), ScanCornerPoint(0f, 200f)
        )
        val size = ScanImageMath.outputSizeForQuad(quad, 3508, 12_000_000)
        // Top edge ~100.5, bottom ~101.98 -> 102; sides ~190.3/200.2 -> 200.
        assertEquals(102, size.width)
        assertEquals(200, size.height)
    }

    // ---------------- homography / warp ----------------

    @Test fun homographyMapsCornersExactly() {
        val from = listOf(
            ScanCornerPoint(0f, 0f), ScanCornerPoint(99f, 0f),
            ScanCornerPoint(99f, 99f), ScanCornerPoint(0f, 99f)
        )
        val to = listOf(
            ScanCornerPoint(10f, 5f), ScanCornerPoint(80f, 15f),
            ScanCornerPoint(90f, 85f), ScanCornerPoint(5f, 75f)
        )
        val h = ScanImageMath.homography(from, to)
        assertNotNull(h)
        for ((f, t) in from.zip(to)) {
            val mapped = ScanImageMath.applyHomography(h!!, f.x.toDouble(), f.y.toDouble())
            assertNotNull(mapped)
            assertEquals(t.x, mapped!!.x, 0.01f)
            assertEquals(t.y, mapped.y, 0.01f)
        }
        // Degenerate (collinear) input has no homography.
        val collinear = listOf(
            ScanCornerPoint(0f, 0f), ScanCornerPoint(1f, 0f),
            ScanCornerPoint(2f, 0f), ScanCornerPoint(3f, 0f)
        )
        assertNull(ScanImageMath.homography(collinear, to))
    }

    @Test fun warpIdentityPreservesPixels() {
        val w = 4
        val h = 3
        val pixels = IntArray(w * h) { gray(it * 20) }
        val cornersPx = ScanCorners.fullFrame().toPixels(w, h)
        val warped = ScanImageMath.warpPixels(pixels, w, h, cornersPx, w, h)
        assertNotNull(warped)
        assertTrue(pixels.contentEquals(warped!!))
    }

    @Test fun warpCropsQuadrantWithBilinearSampling() {
        // 4x4: left half black, right half white.
        val w = 4
        val pixels = IntArray(w * w) { i ->
            if (i % w < 2) gray(0) else gray(255)
        }
        // Warp only the right half (x from 2..3) to 2x4.
        val cornersPx = listOf(
            ScanCornerPoint(2f, 0f), ScanCornerPoint(3f, 0f),
            ScanCornerPoint(3f, 3f), ScanCornerPoint(2f, 3f)
        )
        val warped = ScanImageMath.warpPixels(pixels, w, w, cornersPx, 2, 4)
        assertNotNull(warped)
        assertTrue(warped!!.all { red(it) == 255 })

        // Bilinear midpoint between black and white columns is ~128.
        val mid = ScanImageMath.bilinearSample(pixels, w, w, 1.5, 0.0)
        assertTrue(abs(red(mid) - 128) <= 1)
    }

    @Test fun warpPerspectiveActuallyRectifies() {
        // White trapezoid (narrow top) on black; after warp the
        // output corners must be white (page fills the rectangle).
        val w = 100
        val h = 100
        val pixels = IntArray(w * h) { gray(0) }
        val quad = listOf(
            ScanCornerPoint(30f, 10f), ScanCornerPoint(70f, 10f),
            ScanCornerPoint(90f, 90f), ScanCornerPoint(10f, 90f)
        )
        for (y in 0 until h) for (x in 0 until w) {
            // Inside trapezoid: half-width grows 20 -> 40 over y 10..90.
            if (y in 10..90) {
                val half = 20.0 + (y - 10) * 20.0 / 80.0
                if (abs(x - 50) <= half) pixels[y * w + x] = gray(255)
            }
        }
        val warped = ScanImageMath.warpPixels(pixels, w, h, quad, 80, 80)
        assertNotNull(warped)
        // Centre and near-corner samples are page-white.
        assertEquals(255, red(warped!![40 * 80 + 40]))
        assertTrue(red(warped[2 * 80 + 2]) > 200)
        assertTrue(red(warped[77 * 80 + 77]) > 200)
    }

    // ---------------- rotation ----------------

    @Test fun rotatePixelsQuarterTurns() {
        // 2x3:
        // a b
        // c d
        // e f
        val a = gray(10); val b = gray(20); val c = gray(30)
        val d = gray(40); val e = gray(50); val f = gray(60)
        val pixels = intArrayOf(a, b, c, d, e, f)

        val (r90, s90) = ScanImageMath.rotatePixels(pixels, 2, 3, 90)
        assertEquals(ScanSize(3, 2), s90)
        // e c a / f d b
        assertTrue(intArrayOf(e, c, a, f, d, b).contentEquals(r90))

        val (r180, s180) = ScanImageMath.rotatePixels(pixels, 2, 3, 180)
        assertEquals(ScanSize(2, 3), s180)
        assertTrue(intArrayOf(f, e, d, c, b, a).contentEquals(r180))

        val (r270, _) = ScanImageMath.rotatePixels(pixels, 2, 3, 270)
        assertTrue(intArrayOf(b, d, f, a, c, e).contentEquals(r270))

        // Four quarter-turns return to the original; -90 == 270.
        var current = pixels
        var size = ScanSize(2, 3)
        repeat(4) {
            val next = ScanImageMath.rotatePixels(current, size.width, size.height, 90)
            current = next.first; size = next.second
        }
        assertTrue(pixels.contentEquals(current))
        assertEquals(270, ScanImageMath.normalizeRotationDegrees(-90))
        assertEquals(0, ScanImageMath.normalizeRotationDegrees(360))
        assertEquals(90, ScanImageMath.nextRotationDegrees(0))
        assertEquals(270, ScanImageMath.nextRotationDegrees(0, clockwise = false))
    }

    // ---------------- statistics ----------------

    @Test fun otsuSeparatesBimodalHistogram() {
        val histogram = IntArray(256)
        histogram[30] = 500
        histogram[220] = 500
        val threshold = ScanImageMath.otsuThreshold(histogram)
        assertTrue(threshold in 30..219)
        assertEquals(127, ScanImageMath.otsuThreshold(IntArray(256)))
    }

    @Test fun computeStatsSamplesAndPercentiles() {
        val pixels = IntArray(1000) { if (it < 500) gray(40) else gray(200) }
        val stats = ScanImageMath.computeStats(pixels, maxSamples = 100)
        assertEquals(100, stats.sampleCount)
        assertEquals(40, stats.lowPercentile)
        assertEquals(200, stats.highPercentile)
        assertTrue(stats.otsuThreshold in 40..199)
    }

    @Test fun detectCornersFindsBrightPageOnDarkBackground() {
        val w = 100
        val h = 100
        val pixels = IntArray(w * h) { gray(20) }
        for (y in 20 until 80) for (x in 15 until 85) {
            pixels[y * w + x] = gray(240)
        }
        val corners = ScanImageMath.detectCorners(pixels, w, h)
        assertNotNull(corners)
        assertEquals(0.15f, corners!!.topLeft.x, 0.03f)
        assertEquals(0.20f, corners.topLeft.y, 0.03f)
        assertEquals(0.85f, corners.bottomRight.x, 0.03f)
        assertEquals(0.80f, corners.bottomRight.y, 0.03f)
        assertTrue(corners.isValid())

        // Uniform image: no confident page.
        val flat = IntArray(w * h) { gray(128) }
        assertNull(ScanImageMath.detectCorners(flat, w, h))
    }

    // ---------------- filters / adjustments ----------------

    private fun transformed(
        pixels: IntArray,
        filter: ScanFilter,
        adjustments: ScanAdjustments = ScanAdjustments.DEFAULT
    ): IntArray {
        val copy = pixels.copyOf()
        ScanImageMath.transformPixels(copy, copy.size, 1, filter, adjustments)
        return copy
    }

    @Test fun originalWithNeutralAdjustmentsIsIdentity() {
        val pixels = intArrayOf(argb(10, 100, 200), argb(255, 0, 128))
        assertTrue(ScanImageMath.isIdentity(ScanFilter.ORIGINAL, ScanAdjustments()))
        assertTrue(
            pixels.contentEquals(transformed(pixels, ScanFilter.ORIGINAL))
        )
    }

    @Test fun grayFilterEqualizesChannels() {
        val out = transformed(intArrayOf(argb(255, 0, 0)), ScanFilter.GRAY)
        assertEquals(red(out[0]), green(out[0]))
        assertEquals(green(out[0]), blue(out[0]))
        // Luminance of pure red ~76.
        assertTrue(abs(red(out[0]) - 76) <= 1)
    }

    @Test fun blackAndWhiteFilterThresholds() {
        val pixels = IntArray(100) { if (it < 50) gray(30) else gray(230) }
        val out = transformed(pixels, ScanFilter.BLACK_AND_WHITE)
        assertTrue(out.take(50).all { red(it) == 0 })
        assertTrue(out.drop(50).all { red(it) == 255 })
    }

    @Test fun lightenAndDarkenMoveMidtones() {
        val mid = intArrayOf(gray(100))
        assertTrue(red(transformed(mid, ScanFilter.LIGHTEN)[0]) > 100)
        assertTrue(red(transformed(mid, ScanFilter.DARKEN)[0]) < 100)
        // Extremes stay put.
        assertEquals(0, red(transformed(intArrayOf(gray(0)), ScanFilter.LIGHTEN)[0]))
        assertEquals(
            255, red(transformed(intArrayOf(gray(255)), ScanFilter.DARKEN)[0])
        )
    }

    @Test fun autoAndDocumentStretchContrast() {
        // Washed-out page: values only in 80..180.
        val pixels = IntArray(1000) { gray(80 + (it % 101)) }
        val auto = transformed(pixels, ScanFilter.AUTO)
        assertTrue(auto.minOf { red(it) } < 20)
        assertTrue(auto.maxOf { red(it) } > 235)

        val doc = transformed(pixels, ScanFilter.DOCUMENT)
        assertTrue(doc.all { red(it) == green(it) && green(it) == blue(it) })
        assertTrue(doc.maxOf { red(it) } > 235)
    }

    @Test fun magicBalancesColourCast() {
        // Strong red cast over a mid-gray page.
        val pixels = IntArray(100) { argb(200, 120, 120) }
        val out = transformed(pixels, ScanFilter.MAGIC)
        val spreadBefore = 200 - 120
        val spreadAfter = red(out[0]) - green(out[0])
        assertTrue(spreadAfter < spreadBefore)
    }

    @Test fun manualAdjustments() {
        val mid = intArrayOf(gray(128))
        val brighter = transformed(
            mid, ScanFilter.ORIGINAL, ScanAdjustments(brightness = 0.5f)
        )
        assertTrue(red(brighter[0]) > 128)
        val darker = transformed(
            mid, ScanFilter.ORIGINAL, ScanAdjustments(brightness = -0.5f)
        )
        assertTrue(red(darker[0]) < 128)

        // Contrast -1 flattens toward mid-gray; +contrast pushes out.
        val flat = transformed(
            intArrayOf(gray(200)), ScanFilter.ORIGINAL,
            ScanAdjustments(contrast = -1f)
        )
        assertEquals(128, red(flat[0]))
        val punchy = transformed(
            intArrayOf(gray(200)), ScanFilter.ORIGINAL,
            ScanAdjustments(contrast = 0.5f)
        )
        assertTrue(red(punchy[0]) > 200)

        // Saturation -1 desaturates; +1 saturates.
        val desat = transformed(
            intArrayOf(argb(200, 100, 100)), ScanFilter.ORIGINAL,
            ScanAdjustments(saturation = -1f)
        )
        assertEquals(red(desat[0]), green(desat[0]))
        val sat = transformed(
            intArrayOf(argb(200, 100, 100)), ScanFilter.ORIGINAL,
            ScanAdjustments(saturation = 1f)
        )
        assertTrue(red(sat[0]) - green(sat[0]) > 100)
    }

    @Test fun sharpeningEnhancesEdgesOnly() {
        val flat = IntArray(25) { gray(120) }
        val flatOut = ScanImageMath.sharpenPixels(flat, 5, 5, 1f)
        assertTrue(flat.contentEquals(flatOut))

        // Vertical edge: left dark, right bright.
        val edge = IntArray(25) { i -> if (i % 5 < 2) gray(60) else gray(190) }
        val out = ScanImageMath.sharpenPixels(edge, 5, 5, 1f)
        // Pixel just left of the edge gets darker, just right brighter.
        assertTrue(red(out[2 * 5 + 1]) < 60)
        assertTrue(red(out[2 * 5 + 2]) > 190)
        // Zero amount is a plain copy.
        assertTrue(edge.contentEquals(ScanImageMath.sharpenPixels(edge, 5, 5, 0f)))
        assertEquals(
            0.95f,
            ScanImageMath.totalSharpness(
                ScanFilter.DOCUMENT, ScanAdjustments(sharpness = 0.45f)
            ),
            0.001f
        )
    }

    // ---------------- JPEG planning ----------------

    @Test fun qualityLadderAndDownscaleFactor() {
        assertEquals(
            listOf(90, 82, 74, 66, 58, 50, 42, 40),
            ScanImageMath.qualitySteps(90, 40)
        )
        assertEquals(listOf(90), ScanImageMath.qualitySteps(90, 90))
        assertEquals(1.0, ScanImageMath.downscaleFactorForBytes(100, 200), 0.0)
        // 4x too big -> sqrt(1/4) = 0.5 (clamp floor).
        assertEquals(0.5, ScanImageMath.downscaleFactorForBytes(400, 100), 0.001)
        // Slightly too big -> clamped to 0.92 so it actually shrinks.
        assertEquals(0.92, ScanImageMath.downscaleFactorForBytes(105, 100), 0.001)
    }
}
