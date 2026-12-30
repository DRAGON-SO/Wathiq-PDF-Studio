package com.wathiq.pdfstudio.feature.organizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun arabicOutputName() {
        assertEquals("كتاب-مدمج.pdf", suggestedOutputName("كتاب.pdf", "مدمج"))
        assertEquals("وثيق-مستخرج.pdf", suggestedOutputName(null, "مستخرج"))
        assertEquals("ab-مدمج.pdf", suggestedOutputName("a/b.pdf", "مدمج"))
    }
}
