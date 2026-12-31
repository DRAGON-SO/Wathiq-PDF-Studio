package com.wathiq.pdfstudio.feature.organizer

import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePlanTest {
    private fun page(key: Long, source: Long, index: Int, rot: Int = 0) =
        OrganizerPage(key, source, index, rot)

    @Test fun runsPreserveInterleavedOrder() {
        val pages = listOf(
            page(1, 10, 0), page(2, 10, 1), page(3, 20, 0),
            page(4, 10, 2, rot = 1)
        )
        val runs = groupPageRuns(pages)
        assertEquals(3, runs.size)
        assertEquals(listOf(10L, 20L, 10L), runs.map { it.sourceId })
        assertEquals(listOf(0, 1), runs[0].items.map { it.pageIndex })
        assertEquals(1, runs[2].items[0].rotationDeltaQuarterTurns)
    }

    @Test fun moveReorders() {
        assertEquals(listOf("b", "c", "a"), moveItem(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("a", "b", "c"), moveItem(listOf("a", "b", "c"), 5, 0))
    }

    @Test fun rangeParsing() {
        assertEquals(1..4, parsePageRange("2-5", 10))
        assertEquals(1..4, parsePageRange("5-2", 10))
        assertEquals(2..2, parsePageRange("٣", 10))
        assertNull(parsePageRange("0-3", 10))
        assertNull(parsePageRange("2-11", 10))
        assertNull(parsePageRange("أ-ب", 10))
        assertNull(parsePageRange("", 10))
    }

    @Test fun errorMessagesAreClearInBothLanguages() {
        for (error in PdfiumError.entries) {
            for (isArabic in listOf(true, false)) {
                val message = organizerPdfErrorMessage(error, isArabic)
                assertTrue(message.isNotBlank())
                // Raw enum names must never leak into the UI.
                assertFalse(message.contains(error.name))
            }
        }
        assertTrue(
            organizerPdfErrorMessage(
                PdfiumError.INVALID_OR_CORRUPTED, isArabic = true
            ).contains("تالف")
        )
        assertTrue(
            organizerPdfErrorMessage(
                PdfiumError.EMPTY_FILE, isArabic = false
            ).contains("empty")
        )
    }

    @Test fun mergeLabelsAreExplicit() {
        assertEquals("دمج الكل وإنشاء الملف", buildAllLabel(3, isArabic = true))
        assertEquals("Merge all & create", buildAllLabel(2, isArabic = false))
        assertEquals("إنشاء الملف الناتج", buildAllLabel(1, isArabic = true))
        assertEquals(
            "دمج الصفحات المحددة", selectedPagesLabel(2, isArabic = true)
        )
        assertEquals(
            "Merge selected pages", selectedPagesLabel(4, isArabic = false)
        )
        assertEquals(
            "استخراج المحدد", selectedPagesLabel(1, isArabic = true)
        )
        assertEquals(
            "Extract selected", selectedPagesLabel(0, isArabic = false)
        )
    }

    @Test fun arabicOutputName() {
        assertEquals("كتاب-مدمج.pdf", suggestedOutputName("كتاب.pdf", "مدمج"))
        assertEquals("وثيق-مستخرج.pdf", suggestedOutputName(null, "مستخرج"))
        assertEquals("ab-مدمج.pdf", suggestedOutputName("a/b.pdf", "مدمج"))
    }

    @Test fun rotatedFitNeverClips() {
        // Portrait A4-ish bitmap in a portrait cell, rotated 90/270:
        // fitted bounds must stay inside the container on both axes.
        for (turns in 0..3) {
            val (w, h) = fittedRotatedSize(300f, 417f, 360, 509, turns)
            assertTrue("turns=$turns w=$w", w <= 300f + 0.01f)
            assertTrue("turns=$turns h=$h", h <= 417f + 0.01f)
            // And it must actually fill one axis (a real fit).
            assertTrue(
                "turns=$turns w=$w h=$h",
                w > 299f || h > 416f
            )
        }
        // Landscape container, portrait page rotated 90 -> landscape fit.
        val (w, h) = fittedRotatedSize(800f, 400f, 360, 509, 1)
        assertTrue(w <= 800f && h <= 400f && h > 399f)
        assertEquals(0f to 0f, fittedRotatedSize(0f, 400f, 360, 509, 1))
    }

    @Test fun panIsClampedToPageEdges() {
        // Fitted 300x400 at 2x in a 300x400 container: max pan is
        // half the overflow on each axis.
        assertEquals(
            150f to 200f,
            clampPanOffset(9999f, 9999f, 300f, 400f, 300f, 400f, 2f)
        )
        assertEquals(
            -150f to -200f,
            clampPanOffset(-9999f, -9999f, 300f, 400f, 300f, 400f, 2f)
        )
        // At 1x the page fits: no pan at all.
        assertEquals(
            0f to 0f,
            clampPanOffset(120f, -80f, 300f, 400f, 300f, 400f, 1f)
        )
        // Page narrower than container even when zoomed: X centred.
        assertEquals(
            0f to 100f,
            clampPanOffset(500f, 500f, 400f, 400f, 200f, 400f, 1.5f)
        )
    }
}
