package com.wathiq.pdfstudio.feature.organizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrScreenLogicTest {

    @Test fun a4At300DpiIsNotCapped() {
        // A4 = 595 x 842 pt -> 2479 x 3508 px at 300 dpi.
        val size = ocrRenderSize(595f, 842f)
        assertEquals(300, size.effectiveDpi)
        assertTrue(size.widthPx in 2470..2490)
        assertTrue(size.heightPx in 3500..3520)
        assertTrue(
            size.widthPx.toLong() * size.heightPx <= OCR_MAX_RENDER_PIXELS
        )
    }

    @Test fun hugePageIsCappedByPixelsAndDimension() {
        // A0-ish page would be ~140 MP at 300 dpi.
        val size = ocrRenderSize(2384f, 3370f)
        assertTrue(size.effectiveDpi < 300)
        assertTrue(size.widthPx <= OCR_MAX_RENDER_DIMENSION)
        assertTrue(size.heightPx <= OCR_MAX_RENDER_DIMENSION)
        assertTrue(
            size.widthPx.toLong() * size.heightPx <=
                OCR_MAX_RENDER_PIXELS + OCR_MAX_RENDER_DIMENSION
        )
        // Aspect ratio roughly preserved.
        val ratio = size.widthPx.toDouble() / size.heightPx
        assertTrue(kotlin.math.abs(ratio - 2384.0 / 3370.0) < 0.01)
    }

    @Test fun degeneratePageStillRendersOnePixel() {
        val size = ocrRenderSize(0f, -5f)
        assertTrue(size.widthPx >= 1 && size.heightPx >= 1)
    }

    @Test fun scopePages() {
        assertEquals(
            listOf(2), ocrPagesForScope(OcrScope.SINGLE, "3", "", 10)
        )
        assertNull(ocrPagesForScope(OcrScope.SINGLE, "3-5", "", 10))
        assertNull(ocrPagesForScope(OcrScope.SINGLE, "11", "", 10))
        assertNull(ocrPagesForScope(OcrScope.SINGLE, "", "", 10))
        assertEquals(
            listOf(1, 2, 3, 4),
            ocrPagesForScope(OcrScope.RANGE, "", "2-5", 10)
        )
        // Arabic-Indic digits via parsePageRange.
        assertEquals(
            listOf(1, 2), ocrPagesForScope(OcrScope.RANGE, "", "٢-٣", 10)
        )
        assertNull(ocrPagesForScope(OcrScope.RANGE, "", "9-12", 10))
        assertEquals(
            listOf(0, 1, 2), ocrPagesForScope(OcrScope.ALL, "", "", 3)
        )
        assertNull(ocrPagesForScope(OcrScope.ALL, "", "", 0))
    }

    @Test fun autoLanguagePicksHigherConfidence() {
        assertEquals(
            "ara",
            chooseAutoOcrLanguage(82, "نص عربي", 41, "gibberish")
        )
        assertEquals(
            "eng",
            chooseAutoOcrLanguage(30, "نص", 90, "English text")
        )
        // Tie: more letters in its own script wins; empty tie -> Arabic.
        assertEquals(
            "eng",
            chooseAutoOcrLanguage(50, "نص", 50, "longer english text")
        )
        assertEquals("ara", chooseAutoOcrLanguage(0, "", 0, ""))
    }

    @Test fun boxConversionFlipsYAndScales() {
        // Render 2480x3508 for a 595x842 pt page; word near the top.
        val box = ocrBoxToPdfPoints(
            leftPx = 248f, topPx = 350f, rightPx = 496f, bottomPx = 420f,
            renderWidthPx = 2480, renderHeightPx = 3508,
            pageWidthPoints = 595f, pageHeightPoints = 842f
        )
        assertNotNull(box)
        box!!
        assertEquals(59.5f, box[0], 0.6f) // left
        assertEquals(119.0f, box[2], 0.6f) // right
        // top of image -> high PDF y; bottom below it.
        assertEquals(842f - 84.0f, box[3], 1.0f) // top
        assertEquals(842f - 100.8f, box[1], 1.0f) // bottom
        assertTrue(box[1] < box[3] && box[0] < box[2])
        assertTrue(box[4] in 3f..200f)
    }

    @Test fun degenerateBoxesAreRejected() {
        assertNull(
            ocrBoxToPdfPoints(
                10f, 10f, 10f, 20f, 100, 100, 595f, 842f
            )
        )
        assertNull(
            ocrBoxToPdfPoints(
                10f, 20f, 30f, 20f, 100, 100, 595f, 842f
            )
        )
        assertNull(
            ocrBoxToPdfPoints(
                10f, 10f, 30f, 20f, 0, 100, 595f, 842f
            )
        )
    }

    @Test fun boxIsClampedToPage() {
        val box = ocrBoxToPdfPoints(
            leftPx = -50f, topPx = -50f, rightPx = 5000f, bottomPx = 5000f,
            renderWidthPx = 2480, renderHeightPx = 3508,
            pageWidthPoints = 595f, pageHeightPoints = 842f
        )
        assertNotNull(box)
        box!!
        assertEquals(0f, box[0], 0.01f)
        assertEquals(595f, box[2], 0.01f)
        assertEquals(0f, box[1], 0.01f)
        assertEquals(842f, box[3], 0.01f)
    }

    @Test fun displayTextInsertsParagraphBreaks() {
        val lines = listOf(
            OcrLine("سطر أول", 0f, 0f, 100f, 20f),
            OcrLine("سطر ثانٍ", 0f, 24f, 100f, 44f),
            OcrLine("فقرة جديدة", 0f, 90f, 100f, 110f)
        )
        assertEquals(
            "سطر أول\nسطر ثانٍ\n\nفقرة جديدة",
            ocrDisplayText(lines)
        )
        assertEquals("", ocrDisplayText(emptyList()))
    }

    @Test fun cleanLayerTextDropsUnsafeCharacters() {
        assertEquals("نص نظيف", ocrCleanLayerText("  نص\u0000  نظيف \n"))
        assertEquals("", ocrCleanLayerText("\u0000\u0001  "))
        // Unpaired surrogate dropped, valid pair kept.
        assertEquals("a", ocrCleanLayerText("a\uD800"))
        assertEquals("a\uD83D\uDE00", ocrCleanLayerText("a\uD83D\uDE00"))
    }
}
