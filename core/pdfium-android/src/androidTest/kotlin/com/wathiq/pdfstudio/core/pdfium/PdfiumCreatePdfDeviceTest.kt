package com.wathiq.pdfstudio.core.pdfium

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device test for session-less JPEG-to-PDF creation (scanner
 * output): real pages created with FPDFPage_New, JPEGs embedded
 * unchanged as DCTDecode, A4/original page sizes, upright
 * orientation verified by rendering, and progress-abort leaving
 * the destination untouched. NOT run until a device run is
 * reported; compiling this file proves nothing about PDFium.
 */
@RunWith(AndroidJUnit4::class)
class PdfiumCreatePdfDeviceTest {

    private val cacheDir: File
        get() = InstrumentationRegistry.getInstrumentation()
            .targetContext.cacheDir

    private fun success(result: PdfiumOpenResult): PdfiumDocumentSession =
        when (result) {
            is PdfiumOpenResult.Success -> result.session
            is PdfiumOpenResult.Failure ->
                fail("expected success, got ${result.error}")
                    .let { throw AssertionError("unreachable") }
        }

    /** JPEG with a red top half and a blue bottom half. */
    private fun twoToneJpeg(widthPx: Int, heightPx: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        for (y in 0 until heightPx) {
            val color = if (y < heightPx / 2) Color.RED else Color.BLUE
            for (x in 0 until widthPx) bitmap.setPixel(x, y, color)
        }
        val out = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out))
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun destination(file: File): ParcelFileDescriptor =
        ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_READ_WRITE or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE
        )

    @Test
    fun createsA4PdfFromJpegsAndReopensUprightDct() = runBlocking {
        val portraitJpeg = twoToneJpeg(200, 300)
        val landscapeJpeg = twoToneJpeg(300, 200)
        val file = File(cacheDir, "create-from-jpegs-a4.pdf")
        val progress = mutableListOf<Pair<Int, Int>>()
        val result = PdfiumDocumentSession.createPdfFromJpegs(
            listOf(
                PdfiumJpegPage(portraitJpeg, 200, 300),
                PdfiumJpegPage(landscapeJpeg, 300, 200)
            ),
            destination(file),
            PdfiumJpegPageSizeMode.A4_FIT
        ) { done, total -> progress.add(done to total); true }
        assertEquals(2, result.pageCount)
        assertEquals(file.length(), result.bytesWritten)
        assertTrue(result.bytesWritten > 0)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
        assertTrue(
            file.readBytes().toString(Charsets.ISO_8859_1)
                .startsWith("%PDF-")
        )

        val session = success(PdfiumTestFixtures.open(file))
        try {
            assertEquals(2, session.pageCount)
            // Portrait image -> portrait A4; landscape -> landscape A4.
            val first = session.pageSize(0)
            assertTrue(abs(first.widthPoints - 595.28f) < 1f)
            assertTrue(abs(first.heightPoints - 841.89f) < 1f)
            val second = session.pageSize(1)
            assertTrue(abs(second.widthPoints - 841.89f) < 1f)
            assertTrue(abs(second.heightPoints - 595.28f) < 1f)

            // The embedded image is the JPEG itself: DCT filter,
            // original pixel dimensions, raw stream byte-identical.
            val images = session.pageImages(0)
            assertEquals(1, images.size)
            assertEquals(PdfiumImageFilter.DCT, images[0].filter)
            assertEquals(200, images[0].widthPx)
            assertEquals(300, images[0].heightPx)
            val raw = session.imageRawData(0, images[0].objectIndex)
            assertTrue(raw.contentEquals(portraitJpeg))

            // Upright: rendered top is red, bottom is blue.
            val rendered = session.renderPage(0, 100, 141)
            val top = rendered.argbPixels[10 * 100 + 50]
            val bottom = rendered.argbPixels[130 * 100 + 50]
            assertTrue(Color.red(top) > 150 && Color.blue(top) < 100)
            assertTrue(Color.blue(bottom) > 150 && Color.red(bottom) < 100)
        } finally {
            session.close()
        }
    }

    @Test
    fun createsOriginalPointsPdf() = runBlocking {
        val file = File(cacheDir, "create-from-jpegs-original.pdf")
        val result = PdfiumDocumentSession.createPdfFromJpegs(
            listOf(PdfiumJpegPage(twoToneJpeg(200, 300), 200, 300)),
            destination(file),
            PdfiumJpegPageSizeMode.ORIGINAL_POINTS
        )
        assertEquals(1, result.pageCount)
        val session = success(PdfiumTestFixtures.open(file))
        try {
            assertEquals(1, session.pageCount)
            val size = session.pageSize(0)
            assertTrue(abs(size.widthPoints - 200f) < 0.5f)
            assertTrue(abs(size.heightPoints - 300f) < 0.5f)
        } finally {
            session.close()
        }
    }

    @Test
    fun mismatchedDimensionsAndCorruptJpegAreRejected() = runBlocking {
        val file = File(cacheDir, "create-from-jpegs-bad.pdf")
        try {
            PdfiumDocumentSession.createPdfFromJpegs(
                // Real JPEG is 200x300; declaring 201x300 must fail
                // instead of stretching.
                listOf(PdfiumJpegPage(twoToneJpeg(200, 300), 201, 300)),
                destination(file)
            )
            fail("Expected dimension-mismatch rejection")
        } catch (e: PdfiumActorException) {
            assertEquals(PdfiumError.INVALID_OR_CORRUPTED, e.error)
        }
        try {
            PdfiumDocumentSession.createPdfFromJpegs(
                listOf(
                    PdfiumJpegPage(
                        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4),
                        200,
                        300
                    )
                ),
                destination(file)
            )
            fail("Expected corrupt-JPEG rejection")
        } catch (e: PdfiumActorException) {
            assertEquals(PdfiumError.INVALID_OR_CORRUPTED, e.error)
        }
    }

    @Test
    fun progressAbortLeavesDestinationUntouched() = runBlocking {
        val file = File(cacheDir, "create-from-jpegs-abort.pdf")
        val sentinel = byteArrayOf(9, 8, 7, 6)
        file.writeBytes(sentinel)
        try {
            PdfiumDocumentSession.createPdfFromJpegs(
                listOf(
                    PdfiumJpegPage(twoToneJpeg(200, 300), 200, 300),
                    PdfiumJpegPage(twoToneJpeg(200, 300), 200, 300)
                ),
                ParcelFileDescriptor.open(
                    file, ParcelFileDescriptor.MODE_READ_WRITE
                )
            ) { _, _ -> false }
            fail("Expected cancellation")
        } catch (_: CancellationException) {
        }
        // Abort happens before saving/truncating, exactly like
        // buildDocument; the caller deletes the file on failure.
        assertTrue(file.readBytes().contentEquals(sentinel))
    }
}
