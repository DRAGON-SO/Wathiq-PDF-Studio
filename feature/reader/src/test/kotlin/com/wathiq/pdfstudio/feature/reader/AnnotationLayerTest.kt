package com.wathiq.pdfstudio.feature.reader

import com.wathiq.pdfstudio.core.pdfium.PdfiumPageSize
import com.wathiq.pdfstudio.core.pdfium.PdfiumVectorAnnotation
import com.wathiq.pdfstudio.core.storage.annotations.AnnotationKind
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedRect
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedPoint
import com.wathiq.pdfstudio.core.storage.annotations.PdfAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationLayerTest {

    private fun drag(
        tool: AnnotationTool,
        points: List<NormalizedPoint>,
        mode: HighlightMode = HighlightMode.RECT
    ) = annotationFromDrag(
        tool = tool,
        highlightMode = mode,
        pageIndex = 2,
        colorArgb = 0xFFD32F2F.toInt(),
        highlightColorArgb = 0xFFF9A825.toInt(),
        strokeWidthNorm = 0.005f,
        points = points
    )

    @Test
    fun `ink keeps all points and page`() {
        val points = listOf(
            NormalizedPoint(0.1f, 0.1f),
            NormalizedPoint(0.2f, 0.3f),
            NormalizedPoint(0.4f, 0.3f)
        )
        val annotation = drag(AnnotationTool.INK, points)
        assertNotNull(annotation)
        assertEquals(AnnotationKind.INK, annotation!!.kind)
        assertEquals(2, annotation.pageIndex)
        assertEquals(points, annotation.points)
    }

    @Test
    fun `highlight rect is translucent and ordered`() {
        val annotation = drag(
            AnnotationTool.HIGHLIGHT,
            listOf(NormalizedPoint(0.8f, 0.6f), NormalizedPoint(0.2f, 0.4f))
        )
        assertNotNull(annotation)
        assertEquals(AnnotationKind.HIGHLIGHT, annotation!!.kind)
        assertEquals(0.2f, annotation.rect!!.left, 0.0001f)
        assertEquals(0.8f, annotation.rect!!.right, 0.0001f)
        val alpha = (annotation.colorArgb ushr 24) and 0xFF
        assertTrue("alpha=$alpha", alpha in 1..0x99)
    }

    @Test
    fun `highlight freehand uses thick translucent stroke`() {
        val annotation = drag(
            AnnotationTool.HIGHLIGHT,
            listOf(NormalizedPoint(0.1f, 0.5f), NormalizedPoint(0.9f, 0.5f)),
            HighlightMode.FREEHAND
        )
        assertNotNull(annotation)
        assertTrue(annotation!!.strokeWidthNorm >= 0.025f)
        assertTrue(annotation.points.size == 2)
    }

    @Test
    fun `tiny shapes and lines are rejected`() {
        val tiny = listOf(NormalizedPoint(0.5f, 0.5f), NormalizedPoint(0.501f, 0.501f))
        assertNull(drag(AnnotationTool.RECT, tiny))
        assertNull(drag(AnnotationTool.ELLIPSE, tiny))
        assertNull(drag(AnnotationTool.LINE, tiny))
        assertNull(drag(AnnotationTool.ARROW, tiny))
        assertNull(drag(AnnotationTool.HIGHLIGHT, tiny))
    }

    @Test
    fun `arrow keeps exactly start and end`() {
        val annotation = drag(
            AnnotationTool.ARROW,
            listOf(
                NormalizedPoint(0.1f, 0.9f),
                NormalizedPoint(0.5f, 0.5f),
                NormalizedPoint(0.9f, 0.1f)
            )
        )
        assertEquals(
            listOf(NormalizedPoint(0.1f, 0.9f), NormalizedPoint(0.9f, 0.1f)),
            annotation!!.points
        )
    }

    @Test
    fun `hit test finds nearest annotation on the page only`() {
        val line = PdfAnnotation(
            id = "a", pageIndex = 0, kind = AnnotationKind.LINE,
            colorArgb = 0, strokeWidthNorm = 0.005f,
            points = listOf(NormalizedPoint(0.1f, 0.5f), NormalizedPoint(0.9f, 0.5f)),
            createdAtEpochMs = 0L
        )
        val otherPage = line.copy(id = "b", pageIndex = 1)
        val hit = hitTestAnnotation(
            listOf(line, otherPage), 0, NormalizedPoint(0.5f, 0.51f), 0.707f
        )
        assertEquals("a", hit?.id)
        assertNull(
            hitTestAnnotation(
                listOf(line), 0, NormalizedPoint(0.5f, 0.9f), 0.707f
            )
        )
    }

    @Test
    fun `hit test inside highlight rect selects it`() {
        val highlight = drag(
            AnnotationTool.HIGHLIGHT,
            listOf(NormalizedPoint(0.2f, 0.2f), NormalizedPoint(0.8f, 0.3f))
        )!!.copy(id = "h", pageIndex = 0)
        val hit = hitTestAnnotation(
            listOf(highlight), 0, NormalizedPoint(0.5f, 0.25f), 0.707f
        )
        assertEquals("h", hit?.id)
    }

    @Test
    fun `export conversion flips y and scales to page points`() {
        // Page 600x800 pt. Normalized top-left (0.1, 0.25) is PDF
        // (60, 600): y measured up from the bottom-left origin.
        val ink = PdfAnnotation(
            id = "i", pageIndex = 0, kind = AnnotationKind.INK,
            colorArgb = 0xFFD32F2F.toInt(), strokeWidthNorm = 0.01f,
            points = listOf(
                NormalizedPoint(0.1f, 0.25f), NormalizedPoint(0.5f, 0.5f)
            ),
            createdAtEpochMs = 0L
        )
        val converted = toPdfiumAnnotations(
            listOf(ink), mapOf(0 to PdfiumPageSize(600f, 800f))
        )
        val out = converted.single() as PdfiumVectorAnnotation.Ink
        assertEquals(60f, out.points[0].x, 0.001f)
        assertEquals(600f, out.points[0].y, 0.001f)
        assertEquals(300f, out.points[1].x, 0.001f)
        assertEquals(400f, out.points[1].y, 0.001f)
        assertEquals(6f, out.strokeWidthPoints, 0.001f)
    }

    @Test
    fun `export rect top and bottom are flipped`() {
        val rect = PdfAnnotation(
            id = "r", pageIndex = 1, kind = AnnotationKind.RECT,
            colorArgb = 0xFF1565C0.toInt(), strokeWidthNorm = 0.005f,
            rect = NormalizedRect(0.2f, 0.1f, 0.8f, 0.3f),
            createdAtEpochMs = 0L
        )
        val highlight = rect.copy(id = "h", kind = AnnotationKind.HIGHLIGHT)
        val converted = toPdfiumAnnotations(
            listOf(rect, highlight), mapOf(1 to PdfiumPageSize(600f, 800f))
        )
        val square = converted[0] as PdfiumVectorAnnotation.Rectangle
        assertEquals(120f, square.rect.left, 0.001f)
        assertEquals(480f, square.rect.right, 0.001f)
        assertEquals(720f, square.rect.top, 0.001f)
        assertEquals(560f, square.rect.bottom, 0.001f)
        assertNull(square.fillArgb)
        assertTrue(converted[1] is PdfiumVectorAnnotation.Highlight)
    }

    @Test
    fun `ellipse arrow and note become ink paths, missing size skipped`() {
        val base = PdfAnnotation(
            id = "e", pageIndex = 0, kind = AnnotationKind.ELLIPSE,
            colorArgb = 0xFF2E7D32.toInt(), strokeWidthNorm = 0.005f,
            rect = NormalizedRect(0.2f, 0.2f, 0.6f, 0.4f),
            createdAtEpochMs = 0L
        )
        val arrow = base.copy(
            id = "a", kind = AnnotationKind.ARROW, rect = null,
            points = listOf(NormalizedPoint(0.1f, 0.9f), NormalizedPoint(0.9f, 0.1f))
        )
        val note = base.copy(
            id = "n", kind = AnnotationKind.NOTE, rect = null,
            points = listOf(NormalizedPoint(0.5f, 0.5f)), text = "ملاحظة"
        )
        val noSize = base.copy(id = "x", pageIndex = 7)
        val converted = toPdfiumAnnotations(
            listOf(base, arrow, note, noSize),
            mapOf(0 to PdfiumPageSize(600f, 800f))
        )
        // ellipse 1 + arrow 1 + note marker 2; page 7 skipped.
        assertEquals(4, converted.size)
        assertTrue(converted.all { it is PdfiumVectorAnnotation.Ink })
        val ellipse = converted[0] as PdfiumVectorAnnotation.Ink
        assertTrue(ellipse.points.size > 40)
        assertEquals(ellipse.points.first().x, ellipse.points.last().x, 0.01f)
        val arrowOut = converted[1] as PdfiumVectorAnnotation.Ink
        assertEquals(5, arrowOut.points.size)
    }
}
