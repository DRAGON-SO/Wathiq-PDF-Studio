package com.wathiq.pdfstudio.feature.reader

import com.wathiq.pdfstudio.core.pdfium.PdfiumPageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageExportTest {

    @Test
    fun `arabic document name is preserved in png file name`() {
        assertEquals(
            "عقد العمل-03.png",
            exportFileName("عقد العمل.pdf", pageIndex = 2, pageCount = 12, "صفحة")
        )
    }

    @Test
    fun `illegal characters and path separators are sanitized`() {
        val name = exportFileName(
            "../a/b:c*d?e\"f<g>h|i.pdf", pageIndex = 0, pageCount = 9, "page"
        )
        assertTrue(name.endsWith("-1.png"))
        assertTrue(name.none { it in "/\\:*?\"<>|" })
    }

    @Test
    fun `blank name falls back`() {
        assertEquals(
            "صفحة-1.png",
            exportFileName(" .pdf", pageIndex = 0, pageCount = 1, "صفحة")
        )
        assertEquals(
            "page-1.png",
            exportFileName(null, pageIndex = 0, pageCount = 1, "page")
        )
    }

    @Test
    fun `a4 dimensions scale with dpi`() {
        val a4 = PdfiumPageSize(595.28f, 841.89f)
        val (w150, h150) = exportDimensions(a4, PageExportQuality.STANDARD)
        val (w300, h300) = exportDimensions(a4, PageExportQuality.PRINT)
        assertEquals(1240, w150)
        assertEquals(1754, h150)
        assertEquals(2480, w300)
        assertEquals(3508, h300)
    }

    @Test
    fun `huge page is capped preserving aspect`() {
        val huge = PdfiumPageSize(5000f, 5000f)
        val (width, height) = exportDimensions(huge, PageExportQuality.PRINT)
        assertTrue(width <= 4096 && height <= 4096)
        assertTrue(width.toLong() * height <= 9_000_000L)
        assertEquals(width, height)
    }

    @Test
    fun `range validation`() {
        val request = validPageRange(2, 5, 10, PageExportQuality.HIGH)
        assertEquals(1, request?.firstPage)
        assertEquals(4, request?.lastPage)
        assertEquals(4, request?.pageCount)
        assertNull(validPageRange(0, 1, 10, PageExportQuality.HIGH))
        assertNull(validPageRange(5, 2, 10, PageExportQuality.HIGH))
        assertNull(validPageRange(1, 11, 10, PageExportQuality.HIGH))
        assertNull(validPageRange(null, 1, 10, PageExportQuality.HIGH))
        assertNull(validPageRange(1, 1, 0, PageExportQuality.HIGH))
    }
}
