package com.wathiq.pdfstudio.feature.organizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressConvertLogicTest {

    // ---------------- Compression levels ----------------

    @Test fun levelConstants() {
        assertEquals(300, CompressionLevel.LIGHT.maxDpi)
        assertEquals(88, CompressionLevel.LIGHT.jpegQuality)
        assertEquals(200, CompressionLevel.MEDIUM.maxDpi)
        assertEquals(80, CompressionLevel.MEDIUM.jpegQuality)
        assertEquals(150, CompressionLevel.STRONG.maxDpi)
        assertEquals(70, CompressionLevel.STRONG.jpegQuality)
    }

    // ---------------- decideImage ----------------

    private fun decide(
        widthPx: Int = 6000,
        heightPx: Int = 4000,
        boundsWidthPoints: Double = 720.0, // 10 inch -> 600 dpi at 6000px
        boundsHeightPoints: Double = 480.0,
        rawBytes: Long = 2_000_000L,
        hasTransparency: Boolean = false,
        level: CompressionLevel = CompressionLevel.LIGHT,
        estimatedJpegBytes: Long? = null
    ) = decideImage(
        widthPx, heightPx, boundsWidthPoints, boundsHeightPoints,
        rawBytes, hasTransparency, level, estimatedJpegBytes
    )

    @Test fun downscalesToLevelDpiPreservingAspect() {
        val light = decide() // 600 dpi -> 300
        assertTrue(light.shouldReplace)
        assertEquals(ImageDecisionReason.DOWNSCALED, light.reason)
        assertEquals(3000, light.targetWidth)
        assertEquals(2000, light.targetHeight)

        val medium = decide(widthPx = 3000, heightPx = 2000, level = CompressionLevel.MEDIUM)
        assertTrue(medium.shouldReplace) // 300 dpi -> 200
        assertEquals(2000, medium.targetWidth)
        assertEquals(1333, medium.targetHeight)

        val strong = decide(widthPx = 3000, heightPx = 2000, level = CompressionLevel.STRONG)
        assertTrue(strong.shouldReplace) // 300 dpi -> 150
        assertEquals(1500, strong.targetWidth)
        assertEquals(1000, strong.targetHeight)
    }

    @Test fun skipsAlreadyWithinDpiIncludingExactCap() {
        val atCap = decide(widthPx = 3000, heightPx = 2000) // exactly 300 dpi
        assertFalse(atCap.shouldReplace)
        assertEquals(ImageDecisionReason.ALREADY_WITHIN_DPI, atCap.reason)
        assertEquals(3000, atCap.targetWidth) // original size kept
        assertEquals(2000, atCap.targetHeight)

        val below = decide(widthPx = 1000, heightPx = 500)
        assertFalse(below.shouldReplace)
        assertEquals(ImageDecisionReason.ALREADY_WITHIN_DPI, below.reason)
    }

    @Test fun skipsTransparentAndSmallImages() {
        val transparent = decide(hasTransparency = true)
        assertFalse(transparent.shouldReplace)
        assertEquals(ImageDecisionReason.HAS_TRANSPARENCY, transparent.reason)

        val small = decide(rawBytes = 10_000L)
        assertFalse(small.shouldReplace)
        assertEquals(ImageDecisionReason.TOO_SMALL, small.reason)
    }

    @Test fun rejectsWhenJpegNotSmaller() {
        val equal = decide(estimatedJpegBytes = 2_000_000L)
        assertFalse(equal.shouldReplace)
        assertEquals(ImageDecisionReason.JPEG_NOT_SMALLER, equal.reason)
        assertEquals(6000, equal.targetWidth) // original size kept

        val bigger = decide(estimatedJpegBytes = 3_000_000L)
        assertFalse(bigger.shouldReplace)
        assertEquals(ImageDecisionReason.JPEG_NOT_SMALLER, bigger.reason)

        assertTrue(decide(estimatedJpegBytes = 1_999_999L).shouldReplace)
        assertTrue(decide(estimatedJpegBytes = null).shouldReplace)
        // A non-positive estimate is unknown, not a veto.
        assertTrue(decide(estimatedJpegBytes = 0L).shouldReplace)
    }

    @Test fun targetDimensionNeverBelowOne() {
        // 10000 px over 1 inch = 10000 dpi; STRONG scales by 0.015,
        // so height 30 -> 0.45 -> rounded 0 -> clamped to 1.
        val d = decide(
            widthPx = 10_000, heightPx = 30,
            boundsWidthPoints = 72.0, boundsHeightPoints = 0.216,
            level = CompressionLevel.STRONG
        )
        assertTrue(d.shouldReplace)
        assertEquals(150, d.targetWidth)
        assertEquals(1, d.targetHeight)
    }

    @Test fun invalidInputKept() {
        assertEquals(
            ImageDecisionReason.INVALID_INPUT,
            decide(boundsWidthPoints = 0.0).reason
        )
        assertEquals(
            ImageDecisionReason.INVALID_INPUT,
            decide(widthPx = 0).reason
        )
        assertFalse(decide(boundsHeightPoints = -5.0).shouldReplace)
    }

    // ---------------- formatBytes / savingPercent ----------------

    @Test fun formatBytesEnglish() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("512 B", formatBytes(512))
        assertEquals("1023 B", formatBytes(1023))
        assertEquals("1 KB", formatBytes(1024))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("5 MB", formatBytes(5L * 1024 * 1024))
        assertEquals("1.5 GB", formatBytes(1610612736L))
        assertEquals("-1.5 KB", formatBytes(-1536))
        // 1023.999 KB rounds up and promotes instead of "1024.0 KB".
        assertEquals("1 MB", formatBytes(1048575))
    }

    @Test fun formatBytesArabic() {
        assertEquals("512 بايت", formatBytes(512, arabic = true))
        assertEquals("1.5 كيلوبايت", formatBytes(1536, arabic = true))
        assertEquals("2 كيلوبايت", formatBytes(2048, arabic = true))
        assertEquals("5 ميغابايت", formatBytes(5L * 1024 * 1024, arabic = true))
    }

    @Test fun savingPercentHonestlySigned() {
        assertEquals(75.0, savingPercent(1000, 250), 0.001)
        assertEquals(0.0, savingPercent(1000, 1000), 0.001)
        assertEquals(100.0, savingPercent(1000, 0), 0.001)
        // Growing the file is a negative saving, never clamped.
        assertEquals(-25.0, savingPercent(1000, 1250), 0.001)
        assertEquals(0.0, savingPercent(0, 100), 0.001)
    }

    // ---------------- parsePageSelection ----------------

    @Test fun pageSelectionForms() {
        assertEquals(listOf(2), parsePageSelection("3", 10))
        assertEquals(listOf(1, 2, 3, 4), parsePageSelection("2-5", 10))
        assertEquals(listOf(1, 2, 3, 4), parsePageSelection("5-2", 10))
        assertEquals(listOf(0, 2, 4, 5, 6), parsePageSelection("1,3,5-7", 10))
        // Sorted and de-duplicated regardless of input order.
        assertEquals(listOf(0, 2, 4, 5, 6), parsePageSelection("5-7,1,3,3", 10))
        assertEquals(listOf(0, 1, 2, 3), parsePageSelection("all", 4))
        assertEquals(listOf(0, 1, 2, 3), parsePageSelection("ALL", 4))
        assertEquals(listOf(0, 1, 2, 3), parsePageSelection("الكل", 4))
        assertEquals(listOf(0, 2), parsePageSelection("١,٣", 10))
        assertEquals(listOf(0, 2), parsePageSelection("1،3", 10))
        assertEquals(listOf(1, 2, 3, 5), parsePageSelection(" 2 - 4 , 6 ", 10))
    }

    @Test fun pageSelectionRejectsBadInput() {
        assertNull(parsePageSelection("", 10))
        assertNull(parsePageSelection("abc", 10))
        assertNull(parsePageSelection("0", 10))
        assertNull(parsePageSelection("11", 10))
        assertNull(parsePageSelection("1,11", 10)) // one bad token rejects all
        assertNull(parsePageSelection("1,,2", 10))
        assertNull(parsePageSelection("3", 0))
    }

    // ---------------- glyphsToReadingOrderText ----------------

    /** Latin word laid left-to-right starting at [left]. */
    private fun latin(
        word: String, left: Double, bottom: Double = 700.0
    ): List<TextGlyph> = word.mapIndexed { i, ch ->
        val x = left + i * 11.0
        TextGlyph(ch.code, x, bottom + 14.0, x + 10.0, bottom)
    }

    /** Arabic word in logical order, first letter at the right edge. */
    private fun arabic(
        word: String, rightEdge: Double, bottom: Double = 700.0
    ): List<TextGlyph> = word.mapIndexed { i, ch ->
        val right = rightEdge - i * 11.0
        TextGlyph(ch.code, right - 10.0, bottom + 14.0, right, bottom)
    }

    @Test fun latinWordFromShuffledGlyphs() {
        assertEquals("Hello", glyphsToReadingOrderText(latin("Hello", 100.0).reversed()))
    }

    @Test fun latinWordsSeparatedByGap() {
        val glyphs = latin("Hello", 100.0) + latin("World", 180.0)
        assertEquals("Hello World", glyphsToReadingOrderText(glyphs))
    }

    @Test fun existingSpaceGlyphRespectedNotDoubled() {
        val space = TextGlyph(' '.code, 156.0, 714.0, 162.0, 700.0)
        val space2 = TextGlyph(' '.code, 163.0, 714.0, 167.0, 700.0)
        val glyphs = latin("Hello", 100.0) + space + space2 + latin("World", 174.0)
        assertEquals("Hello World", glyphsToReadingOrderText(glyphs))
    }

    @Test fun arabicWordRtl() {
        assertEquals("سلام", glyphsToReadingOrderText(arabic("سلام", 400.0).reversed()))
    }

    @Test fun arabicTwoWordsSeparatedByGap() {
        val glyphs = arabic("سلام", 400.0) + arabic("عليكم", 330.0)
        assertEquals("سلام عليكم", glyphsToReadingOrderText(glyphs.shuffled()))
    }

    @Test fun arabicDominantLineKeepsLatinWordIntact() {
        // مرحبا on the right, PDF on the left: logical order starts
        // with the Arabic, and PDF must not be letter-reversed.
        val glyphs = arabic("مرحبا", 400.0) + latin("PDF", 300.0)
        assertEquals("مرحبا PDF", glyphsToReadingOrderText(glyphs))
    }

    @Test fun latinDominantLineKeepsArabicWordIntact() {
        val glyphs = latin("Hello", 100.0) + latin("world", 170.0) +
            arabic("سلام", 290.0)
        assertEquals("Hello world سلام", glyphsToReadingOrderText(glyphs))
    }

    @Test fun digitsKeepOrderInsideArabicLine() {
        val glyphs = arabic("العدد", 400.0) + latin("123", 300.0)
        assertEquals("العدد 123", glyphsToReadingOrderText(glyphs))
    }

    @Test fun arabicPunctuationEndsSentence() {
        val question = TextGlyph('؟'.code, 348.0, 714.0, 356.0, 700.0)
        val glyphs = arabic("سلام", 400.0) + question
        assertEquals("سلام؟", glyphsToReadingOrderText(glyphs))
    }

    @Test fun tashkeelStaysWithBaseLetter() {
        val baa = TextGlyph('ب'.code, 390.0, 714.0, 400.0, 700.0)
        val fatha = TextGlyph(0x064E, 392.0, 716.0, 398.0, 708.0)
        assertEquals("بَ", glyphsToReadingOrderText(listOf(baa, fatha)))
    }

    @Test fun linesOrderedTopFirst() {
        // PDF origin is bottom-left: the line at bottom=700 is above
        // the line at bottom=660 and must come first.
        val glyphs = latin("CD", 100.0, bottom = 660.0) +
            latin("AB", 100.0, bottom = 700.0)
        assertEquals("AB\nCD", glyphsToReadingOrderText(glyphs))
    }

    @Test fun explicitNewlinesMakeBlankLine() {
        val marker = TextGlyph('\n'.code, 100.0, 694.0, 105.0, 680.0)
        val glyphs = latin("AB", 100.0, bottom = 700.0) + marker + marker +
            latin("CD", 100.0, bottom = 640.0)
        assertEquals("AB\n\nCD", glyphsToReadingOrderText(glyphs))
    }

    @Test fun junkGlyphsDropped() {
        val junk = listOf(
            TextGlyph(0, 130.0, 714.0, 140.0, 700.0),
            TextGlyph(0x07, 141.0, 714.0, 151.0, 700.0),
            TextGlyph(0x202E, 152.0, 714.0, 162.0, 700.0),
            TextGlyph('\n'.code, 0.0, 0.0, 0.0, 0.0) // degenerate box
        )
        assertEquals("AB", glyphsToReadingOrderText(latin("AB", 100.0) + junk))
        assertEquals("", glyphsToReadingOrderText(emptyList()))
        assertEquals("", glyphsToReadingOrderText(junk))
    }

    @Test fun presentationFormsEmittedAsIs() {
        // Documented limit: visual presentation forms are not
        // reshaped back to standard code points.
        val glyph = TextGlyph(0xFE8D, 390.0, 714.0, 400.0, 700.0)
        assertEquals("\uFE8D", glyphsToReadingOrderText(listOf(glyph)))
    }
}
