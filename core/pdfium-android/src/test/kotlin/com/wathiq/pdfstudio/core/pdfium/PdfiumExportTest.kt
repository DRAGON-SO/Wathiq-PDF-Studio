package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Annotated-export model, wire encoding and actor sequencing with a
 * fake bridge. Real annotation embedding is covered by the device
 * test (PdfiumExportDeviceTest); nothing here touches JNI.
 */
class PdfiumExportTest {

    private val ink = PdfiumVectorAnnotation.Ink(
        pageIndex = 1,
        points = listOf(PdfiumPoint(10f, 20f), PdfiumPoint(30f, 40f)),
        argb = 0xFF112233.toInt(),
        strokeWidthPoints = 2.5f
    )
    private val rectangle = PdfiumVectorAnnotation.Rectangle(
        pageIndex = 0,
        rect = PdfiumAnnotationRect(5f, 100f, 50f, 60f),
        strokeArgb = 0xFF0000FF.toInt(),
        strokeWidthPoints = 1f,
        fillArgb = 0x80123456.toInt()
    )
    private val highlight = PdfiumVectorAnnotation.Highlight(
        pageIndex = 0,
        rect = PdfiumAnnotationRect(5f, 90f, 55f, 70f),
        argb = 0x66FFFF00
    )

    @Test
    fun wireEncodingMatchesNativeContract() {
        val (ints, floats) = encodePdfiumExportAnnotations(
            listOf(ink, rectangle, highlight)
        )
        assertArrayEquals(
            intArrayOf(
                3,
                1, 1, 0xFF112233.toInt(), 0, 0, 2,
                2, 0, 0xFF0000FF.toInt(), 0x80123456.toInt(), 1, 0,
                3, 0, 0x66FFFF00, 0, 0, 0
            ),
            ints
        )
        assertArrayEquals(
            floatArrayOf(
                2.5f, 10f, 20f, 30f, 40f,
                1f, 5f, 100f, 50f, 60f,
                0f, 5f, 90f, 55f, 70f
            ),
            floats,
            0f
        )
        val (emptyInts, emptyFloats) = encodePdfiumExportAnnotations(emptyList())
        assertArrayEquals(intArrayOf(0), emptyInts)
        assertEquals(0, emptyFloats.size)
    }

    @Test
    fun modelRejectsInvalidGeometryAndWidths() {
        expectIllegalArgument {
            PdfiumAnnotationRect(50f, 100f, 50f, 60f)
        }
        expectIllegalArgument {
            PdfiumVectorAnnotation.Ink(0, emptyList(), 0, 1f)
        }
        expectIllegalArgument {
            PdfiumVectorAnnotation.Ink(
                0, listOf(PdfiumPoint(0f, 0f)), 0, 0f
            )
        }
        expectIllegalArgument { PdfiumPoint(Float.NaN, 0f) }
        assertTrue(isValidPdfiumExportAnnotations(listOf(ink, rectangle)))
        assertFalse(
            isValidPdfiumExportAnnotations(
                List(PDFIUM_EXPORT_MAX_ANNOTATIONS + 1) { highlight }
            )
        )
    }

    @Test
    fun actorExportClosesDestinationAndReportsResult() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeExportBridge()
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(FakeResource())
                val destination = FakeResource()
                val result = session.exportAnnotatedCopy(
                    destination, listOf(ink, rectangle)
                )
                assertEquals(1234L, result.bytesWritten)
                assertEquals(2, result.annotationCount)
                assertEquals(1, destination.closeCount.get())
                assertEquals(2, bridge.lastAnnotationCount)
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun actorExportRejectsOutOfRangePageAndStillClosesDestination() =
        runBlocking {
            withTimeout(10_000) {
                val bridge = FakeExportBridge()
                val actor = PdfiumActor(bridge)
                try {
                    val session = actor.open(FakeResource())
                    val destination = FakeResource()
                    try {
                        // Fake document has 2 pages; page 5 is invalid.
                        session.exportAnnotatedCopy(
                            destination,
                            listOf(highlight.copy(pageIndex = 5))
                        )
                        fail("Expected invalid page rejection")
                    } catch (e: PdfiumActorException) {
                        assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                    }
                    assertEquals(1, destination.closeCount.get())
                    assertEquals(0, bridge.exportCount.get())
                    session.closeAndAwait()
                } finally {
                    actor.shutdownAndAwait()
                }
            }
        }

    @Test
    fun actorExportFailureStillClosesDestination() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeExportBridge().apply { failExport = true }
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(FakeResource())
                val destination = FakeResource()
                try {
                    session.exportAnnotatedCopy(destination, listOf(ink))
                    fail("Expected export failure")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.UNKNOWN, e.error)
                }
                assertEquals(1, destination.closeCount.get())
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    private fun expectIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }

    private class FakeResource : Closeable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class FakeExportBridge : PdfiumBridgePort {
        val exportCount = AtomicInteger(0)
        @Volatile var lastAnnotationCount = -1
        @Volatile var failExport = false

        override fun acquireLibrary() = Unit
        override fun openDocument(
            resource: Closeable,
            password: ByteArray?
        ) = PdfiumBridgePort.BridgeDocument(token = 7L, pageCount = 2)
        override fun pageCount(token: Long): Int = 2
        override fun exportAnnotatedCopy(
            token: Long,
            destination: Closeable,
            annotations: List<PdfiumVectorAnnotation>
        ): PdfiumExportResult {
            exportCount.incrementAndGet()
            lastAnnotationCount = annotations.size
            if (failExport) throw PdfiumActorException(PdfiumError.UNKNOWN)
            return PdfiumExportResult(1234L, annotations.size)
        }
        override fun closeDocument(token: Long) = Unit
        override fun releaseLibrary() = Unit
    }
}
