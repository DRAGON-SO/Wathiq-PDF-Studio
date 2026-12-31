package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Session-less JPEG-to-PDF creation: actor sequencing with a fake
 * bridge (library lease without any open session, progress,
 * cancellation between pages, destination ownership, caps), pure
 * A4/original geometry, and the real bridge port's wire encoding
 * and abort/error mapping with fake native functions. The real
 * PDFium embedding is covered by the device test.
 */
class PdfiumCreatePdfFromJpegsTest {

    private class Resource : Closeable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private fun jpegPage(widthPx: Int, heightPx: Int, fill: Byte = 0x11) =
        PdfiumJpegPage(
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), fill, fill, fill, fill),
            widthPx,
            heightPx
        )

    private class FakeBridge : PdfiumBridgePort {
        private val nextToken = AtomicLong(0)
        val acquireCount = AtomicInteger(0)
        val releaseCount = AtomicInteger(0)
        val creations = mutableListOf<Pair<List<PdfiumJpegPage>, PdfiumJpegPageSizeMode>>()
        @Volatile var abortAtProgress = false

        override fun acquireLibrary() {
            acquireCount.incrementAndGet()
        }

        override fun openDocument(
            resource: Closeable,
            password: ByteArray?
        ): PdfiumBridgePort.BridgeDocument =
            PdfiumBridgePort.BridgeDocument(nextToken.incrementAndGet(), 5)

        override fun pageCount(token: Long): Int = 5

        override fun createPdfFromJpegs(
            pages: List<PdfiumJpegPage>,
            mode: PdfiumJpegPageSizeMode,
            destination: Closeable,
            onProgress: (done: Int, total: Int) -> Boolean
        ): PdfiumBuildResult {
            creations.add(pages to mode)
            pages.forEachIndexed { index, _ ->
                if (!onProgress(index + 1, pages.size) || abortAtProgress) {
                    throw CancellationException("aborted")
                }
            }
            return PdfiumBuildResult(bytesWritten = 4321, pageCount = pages.size)
        }

        override fun closeDocument(token: Long) {}

        override fun releaseLibrary() {
            releaseCount.incrementAndGet()
        }
    }

    @Test
    fun createsWithoutSessionAndReleasesLibrary() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val destination = Resource()
                val progress = mutableListOf<Pair<Int, Int>>()
                val pages = listOf(jpegPage(2480, 3508), jpegPage(3508, 2480))
                val result = actor.createPdfFromJpegs(
                    pages,
                    PdfiumJpegPageSizeMode.A4_FIT,
                    destination
                ) { done, total -> progress.add(done to total); true }
                assertEquals(2, result.pageCount)
                assertEquals(4321L, result.bytesWritten)
                assertEquals(listOf(1 to 2, 2 to 2), progress)
                assertEquals(1, destination.closeCount.get())
                // No session was ever opened, yet the library was
                // acquired for the command and released after it.
                assertEquals(1, bridge.acquireCount.get())
                assertEquals(1, bridge.releaseCount.get())
                // Snapshot copies: equal pages, not the caller's arrays.
                val created = bridge.creations.single().first
                assertEquals(pages, created)
                assertTrue(created[0].jpeg !== pages[0].jpeg)
                assertEquals(
                    PdfiumJpegPageSizeMode.A4_FIT,
                    bridge.creations.single().second
                )
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun creationDoesNotReleaseLibraryUnderOpenSession() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(Resource())
                val result = actor.createPdfFromJpegs(
                    listOf(jpegPage(100, 100)),
                    PdfiumJpegPageSizeMode.ORIGINAL_POINTS,
                    Resource()
                )
                assertEquals(1, result.pageCount)
                // One acquire total; the session lease keeps the
                // library alive after the creation lease ends.
                assertEquals(1, bridge.acquireCount.get())
                assertEquals(0, bridge.releaseCount.get())
                assertEquals(5, session.pageCount())
                session.closeAndAwait()
                assertEquals(1, bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun cancelledCreationAbortsBetweenPagesAndQueueStaysAlive() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge().apply { abortAtProgress = true }
            val actor = PdfiumActor(bridge)
            try {
                val destination = Resource()
                val creating = async {
                    actor.createPdfFromJpegs(
                        listOf(jpegPage(100, 200), jpegPage(100, 200)),
                        PdfiumJpegPageSizeMode.A4_FIT,
                        destination
                    )
                }
                delay(100)
                creating.cancel()
                try {
                    creating.await()
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }
                assertEquals(1, destination.closeCount.get())
                assertEquals(1, bridge.releaseCount.get())
                // Queue still serves later commands.
                val session = actor.open(Resource())
                assertEquals(5, session.pageCount())
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun progressReturningFalseAbortsAsCancellation() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val destination = Resource()
                try {
                    actor.createPdfFromJpegs(
                        listOf(jpegPage(100, 200), jpegPage(100, 200)),
                        PdfiumJpegPageSizeMode.A4_FIT,
                        destination
                    ) { _, _ -> false }
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }
                assertEquals(1, destination.closeCount.get())
                assertEquals(1, bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun invalidPagesRejectAndCloseDestinationWithoutNativeWork() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                // Empty list.
                val emptyDestination = Resource()
                try {
                    actor.createPdfFromJpegs(
                        emptyList(),
                        PdfiumJpegPageSizeMode.A4_FIT,
                        emptyDestination
                    )
                    fail("Expected INVALID_HANDLE")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                }
                assertEquals(1, emptyDestination.closeCount.get())

                // Original-points page beyond the PDF points limit.
                val wideDestination = Resource()
                try {
                    actor.createPdfFromJpegs(
                        listOf(jpegPage(20_000, 100)),
                        PdfiumJpegPageSizeMode.ORIGINAL_POINTS,
                        wideDestination
                    )
                    fail("Expected INVALID_HANDLE")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                }
                assertEquals(1, wideDestination.closeCount.get())

                assertTrue(bridge.creations.isEmpty())
                assertEquals(0, bridge.acquireCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun pageModelAndCapsValidation() {
        assertTrue(
            isValidPdfiumJpegPages(
                listOf(jpegPage(2480, 3508)),
                PdfiumJpegPageSizeMode.A4_FIT
            )
        )
        assertTrue(
            !isValidPdfiumJpegPages(
                emptyList(),
                PdfiumJpegPageSizeMode.A4_FIT
            )
        )
        assertTrue(
            !isValidPdfiumJpegPages(
                List(PDFIUM_JPEG_PDF_MAX_PAGES + 1) { jpegPage(10, 10) },
                PdfiumJpegPageSizeMode.A4_FIT
            )
        )
        // A wide page is fine on A4, rejected as original points.
        assertTrue(
            isValidPdfiumJpegPages(
                listOf(jpegPage(20_000, 100)),
                PdfiumJpegPageSizeMode.A4_FIT
            )
        )
        assertTrue(
            !isValidPdfiumJpegPages(
                listOf(jpegPage(20_000, 100)),
                PdfiumJpegPageSizeMode.ORIGINAL_POINTS
            )
        )
        // Mutated after construction: no longer a JPEG.
        val mutated = jpegPage(100, 100)
        mutated.jpeg[1] = 0
        assertTrue(
            !isValidPdfiumJpegPages(
                listOf(mutated),
                PdfiumJpegPageSizeMode.A4_FIT
            )
        )
        // Model invariants reject at construction.
        try {
            jpegPage(0, 100)
            fail("Expected invalid width")
        } catch (_: IllegalArgumentException) {
        }
        try {
            PdfiumJpegPage(byteArrayOf(1, 2, 3, 4), 100, 100)
            fail("Expected non-JPEG rejection")
        } catch (_: IllegalArgumentException) {
        }
        try {
            // 50,000 x 50,000 exceeds the per-page pixel cap.
            jpegPage(50_000, 50_000)
            fail("Expected pixel-cap rejection")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun a4GeometryFitsWholeImageCentredPreservingAspect() {
        // Exact A4-aspect scan fills the portrait page edge to edge.
        val exact = pdfiumJpegPageGeometry(
            jpegPage(2480, 3508),
            PdfiumJpegPageSizeMode.A4_FIT
        )
        assertEquals(PDFIUM_A4_WIDTH_POINTS, exact.pageWidthPoints, 0.001f)
        assertEquals(PDFIUM_A4_HEIGHT_POINTS, exact.pageHeightPoints, 0.001f)
        assertTrue(abs(exact.imageWidthPoints - exact.pageWidthPoints) < 0.5f)
        assertTrue(abs(exact.imageHeightPoints - exact.pageHeightPoints) < 0.5f)
        assertTrue(exact.imageXPoints >= 0f && exact.imageXPoints < 0.5f)
        assertTrue(exact.imageYPoints >= 0f && exact.imageYPoints < 0.5f)

        // Square image on portrait A4: full width, centred vertically.
        val square = pdfiumJpegPageGeometry(
            jpegPage(1000, 1000),
            PdfiumJpegPageSizeMode.A4_FIT
        )
        assertEquals(PDFIUM_A4_WIDTH_POINTS, square.pageWidthPoints, 0.001f)
        assertEquals(square.pageWidthPoints, square.imageWidthPoints, 0.001f)
        assertEquals(square.imageWidthPoints, square.imageHeightPoints, 0.001f)
        assertEquals(0f, square.imageXPoints, 0.001f)
        assertEquals(
            (square.pageHeightPoints - square.imageHeightPoints) / 2f,
            square.imageYPoints,
            0.001f
        )

        // Landscape image gets a landscape A4 page.
        val landscape = pdfiumJpegPageGeometry(
            jpegPage(3508, 2480),
            PdfiumJpegPageSizeMode.A4_FIT
        )
        assertEquals(PDFIUM_A4_HEIGHT_POINTS, landscape.pageWidthPoints, 0.001f)
        assertEquals(PDFIUM_A4_WIDTH_POINTS, landscape.pageHeightPoints, 0.001f)
        assertTrue(
            abs(landscape.imageWidthPoints - landscape.pageWidthPoints) < 0.5f
        )
        assertTrue(
            abs(landscape.imageHeightPoints - landscape.pageHeightPoints) < 0.5f
        )

        // Aspect ratio preserved for an arbitrary shape.
        val odd = pdfiumJpegPageGeometry(
            jpegPage(1234, 567),
            PdfiumJpegPageSizeMode.A4_FIT
        )
        assertEquals(
            1234.0 / 567.0,
            odd.imageWidthPoints.toDouble() / odd.imageHeightPoints.toDouble(),
            0.0001
        )
        assertTrue(odd.imageXPoints + odd.imageWidthPoints <= odd.pageWidthPoints + 0.001f)
        assertTrue(odd.imageYPoints + odd.imageHeightPoints <= odd.pageHeightPoints + 0.001f)
    }

    @Test
    fun originalGeometryIsOnePixelOnePoint() {
        val geometry = pdfiumJpegPageGeometry(
            jpegPage(2480, 3508),
            PdfiumJpegPageSizeMode.ORIGINAL_POINTS
        )
        assertEquals(2480f, geometry.pageWidthPoints, 0f)
        assertEquals(3508f, geometry.pageHeightPoints, 0f)
        assertEquals(0f, geometry.imageXPoints, 0f)
        assertEquals(0f, geometry.imageYPoints, 0f)
        assertEquals(2480f, geometry.imageWidthPoints, 0f)
        assertEquals(3508f, geometry.imageHeightPoints, 0f)
    }

    @Test
    fun bridgePortEncodesWireAndMapsAbortAndError() = runBlocking {
        withTimeout(10_000) {
            val native = FakeNativeFunctions()
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val pages = listOf(jpegPage(200, 300), jpegPage(300, 200))
                val progress = mutableListOf<Pair<Int, Int>>()
                val result = actor.createPdfFromJpegs(
                    pages,
                    PdfiumJpegPageSizeMode.ORIGINAL_POINTS,
                    FakeDescriptor()
                ) { done, total -> progress.add(done to total); true }
                assertEquals(2, result.pageCount)
                assertEquals(999L, result.bytesWritten)
                assertEquals(listOf(1 to 2, 2 to 2), progress)
                assertEquals(1, native.initCount.get())
                assertEquals(1, native.releaseCount.get())
                // Wire: header + per page (bytes, widthPx, heightPx).
                assertEquals(
                    listOf(2, 6, 200, 300, 6, 300, 200),
                    native.lastWireInts!!.toList()
                )
                // Original-points floats per page.
                assertEquals(
                    listOf(
                        200f, 300f, 0f, 0f, 200f, 300f,
                        300f, 200f, 0f, 0f, 300f, 200f
                    ),
                    native.lastWireFloats!!.toList()
                )
                assertTrue(native.lastJpegs!![0].contentEquals(pages[0].jpeg))

                // Native -2 (progress abort) surfaces as cancellation.
                native.createResult = -2L
                try {
                    actor.createPdfFromJpegs(
                        pages,
                        PdfiumJpegPageSizeMode.A4_FIT,
                        FakeDescriptor()
                    )
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }

                // Native -1 maps through lastError (3 = corrupted).
                native.createResult = -1L
                native.lastError = 3
                try {
                    actor.createPdfFromJpegs(
                        pages,
                        PdfiumJpegPageSizeMode.A4_FIT,
                        FakeDescriptor()
                    )
                    fail("Expected INVALID_OR_CORRUPTED")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_OR_CORRUPTED, e.error)
                }
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    private class FakeDescriptor : PdfiumDescriptorResource {
        override val fd: Int = 42
        override val fileSize: Long = 0L
        override fun isSeekable(): Boolean = true
        override fun close() {}
    }

    private class FakeNativeFunctions : PdfiumNativeFunctions {
        val initCount = AtomicInteger(0)
        val releaseCount = AtomicInteger(0)
        @Volatile var createResult: Long = 999L
        @Volatile var lastError: Int = 0
        @Volatile var lastJpegs: Array<ByteArray>? = null
        @Volatile var lastWireInts: IntArray? = null
        @Volatile var lastWireFloats: FloatArray? = null

        override fun initLibrary(): Int {
            initCount.incrementAndGet()
            return 0
        }

        override fun releaseLibrary() {
            releaseCount.incrementAndGet()
        }

        override fun lastError(): Int = lastError

        override fun openDocument(
            fd: Int,
            fileSize: Long,
            password: ByteArray?
        ): Long = 1L

        override fun pageCount(token: Long): Int = 1

        override fun createPdfFromJpegs(
            jpegs: Array<ByteArray>,
            wireInts: IntArray,
            wireFloats: FloatArray,
            destinationFd: Int,
            progress: PdfiumProgressCallback?
        ): Long {
            lastJpegs = jpegs
            lastWireInts = wireInts
            lastWireFloats = wireFloats
            if (createResult > 0) {
                // Drive progress like the real native layer.
                for (done in 1..jpegs.size) {
                    if (progress?.onProgress(done, jpegs.size) == false) {
                        return -2L
                    }
                }
            }
            return createResult
        }

        override fun closeDocument(token: Long): Int = 0
    }
}
