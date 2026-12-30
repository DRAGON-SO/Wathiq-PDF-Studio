package com.wathiq.pdfstudio.feature.organizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTranslateLogicTest {

    // -- detectScriptRatio ---------------------------------------------------

    @Test fun scriptRatioPureArabic() {
        assertEquals(1.0 to 0.0, detectScriptRatio("سلام عليكم"))
    }

    @Test fun scriptRatioPureLatin() {
        assertEquals(0.0 to 1.0, detectScriptRatio("Hello World"))
    }

    @Test fun scriptRatioMixedIgnoresDigitsAndPunctuation() {
        // سلام = 4 Arabic letters, abc = 3 Latin letters; digits ignored.
        val (arabic, latin) = detectScriptRatio("سلام abc 123!")
        assertEquals(4.0 / 7.0, arabic, 1e-9)
        assertEquals(3.0 / 7.0, latin, 1e-9)
    }

    @Test fun scriptRatioNoLetters() {
        assertEquals(0.0 to 0.0, detectScriptRatio(""))
        assertEquals(0.0 to 0.0, detectScriptRatio("123 ؟!"))
    }

    // -- shapeArabicForDisplay ----------------------------------------------
    // Expected values are Presentation Forms-B glyphs in visual (draw) order.

    @Test fun shapesLamAlefLigature() {
        // لا -> isolated lam-alef ligature U+FEFB
        assertEquals("\uFEFB", shapeArabicForDisplay("لا"))
    }

    @Test fun shapesSalam() {
        // سلام: م isolated, لا final ligature, س initial (visual order)
        assertEquals("\uFEE1\uFEFC\uFEB3", shapeArabicForDisplay("سلام"))
    }

    @Test fun shapesMadrasa() {
        // مدرسة: ة final, س initial, ر isolated, د final, م initial
        assertEquals("\uFE94\uFEB3\uFEAD\uFEAA\uFEE3", shapeArabicForDisplay("مدرسة"))
    }

    @Test fun shapesKitab() {
        // كتاب: ب isolated, ا final, ت medial, ك initial
        assertEquals("\uFE8F\uFE8E\uFE98\uFEDB", shapeArabicForDisplay("كتاب"))
    }

    @Test fun shapingKeepsHarakatAttachedToTheirLetter() {
        // سَلَام with fatha on س and ل: marks stay with their base glyph.
        assertEquals(
            "\uFEE1\uFE8E\uFEE0\u064E\uFEB3\u064E",
            shapeArabicForDisplay("سَلَام")
        )
    }

    @Test fun shapingKeepsNumbersReadable() {
        // العدد 123 -> number drawn at the visual left, digits in order.
        assertEquals(
            "123 \uFEA9\uFEAA\uFECC\uFEDF\uFE8D",
            shapeArabicForDisplay("العدد 123")
        )
    }

    @Test fun shapingKeepsLatinPhraseReadable() {
        val visual = shapeArabicForDisplay("مرحبا Hello World بالعالم")
        assertTrue(visual.contains("Hello World"))
        // بالعالم is the last logical word, so it is drawn first (leftmost);
        // مرحبا is drawn last (rightmost).
        assertTrue(visual.startsWith("\uFEE2\uFEDF\uFE8E\uFECC\uFEDF\uFE8E\uFE91"))
        assertTrue(visual.endsWith("\uFE8E\uFE92\uFEA3\uFEAE\uFEE3"))
    }

    @Test fun shapingMirrorsBrackets() {
        assertEquals("(\uFEE1\uFEFC\uFEB3)", shapeArabicForDisplay("(سلام)"))
    }

    @Test fun shapingLeavesNonArabicUnchanged() {
        assertEquals("Hello 123", shapeArabicForDisplay("Hello 123"))
        assertEquals("", shapeArabicForDisplay(""))
    }

    // -- wrapText ------------------------------------------------------------

    @Test fun wrapsArabicWords() {
        assertEquals(
            listOf("العلم نور", "والجهل", "ظلام"),
            wrapText("العلم نور والجهل ظلام", 10)
        )
    }

    @Test fun wrapPreservesParagraphsAndCollapsesSpaces() {
        assertEquals(listOf("ab cd", "ef"), wrapText("ab   cd\nef", 5))
    }

    @Test fun wrapHardSplitsLongWord() {
        assertEquals(listOf("abcd", "efgh", "ij"), wrapText("abcdefghij", 4))
    }

    @Test fun wrapBlankIsEmpty() {
        assertEquals(emptyList<String>(), wrapText("   \n ", 10))
    }

    // -- groupOcrWords -------------------------------------------------------

    private fun word(text: String, left: Float, top: Float, right: Float, bottom: Float) =
        OcrWordBox(text, left, top, right, bottom, 0.95f)

    @Test fun groupsArabicLineInRtlReadingOrder() {
        // Image coordinates: first Arabic word is the rightmost box.
        val lines = groupOcrWords(
            listOf(
                word("جدا", 100f, 12f, 170f, 40f),
                word("المدرسة", 300f, 10f, 420f, 42f),
                word("كبيرة", 180f, 11f, 290f, 41f),
            )
        )
        assertEquals(1, lines.size)
        assertEquals("المدرسة كبيرة جدا", lines[0].text)
        assertEquals(100f, lines[0].left, 0f)
        assertEquals(10f, lines[0].top, 0f)
        assertEquals(420f, lines[0].right, 0f)
        assertEquals(42f, lines[0].bottom, 0f)
    }

    @Test fun groupsLinesTopToBottomAndLatinLeftToRight() {
        val lines = groupOcrWords(
            listOf(
                word("World", 70f, 60f, 130f, 90f),
                word("سلام", 300f, 10f, 380f, 40f),
                word("Hello", 10f, 62f, 60f, 88f),
                word("عليكم", 200f, 10f, 290f, 40f),
            )
        )
        assertEquals(2, lines.size)
        assertEquals("سلام عليكم", lines[0].text)
        assertEquals("Hello World", lines[1].text)
    }

    @Test fun arabicLineKeepsNumberAtLogicalEnd() {
        val lines = groupOcrWords(
            listOf(
                word("123", 100f, 10f, 160f, 40f),
                word("العدد", 200f, 10f, 300f, 40f),
            )
        )
        assertEquals(listOf("العدد 123"), lines.map { it.text })
    }

    @Test fun groupingDropsBlanksAndHandlesEmpty() {
        assertEquals(emptyList<OcrLine>(), groupOcrWords(emptyList()))
        val lines = groupOcrWords(listOf(word("  ", 0f, 0f, 10f, 10f)))
        assertEquals(emptyList<OcrLine>(), lines)
    }
}
