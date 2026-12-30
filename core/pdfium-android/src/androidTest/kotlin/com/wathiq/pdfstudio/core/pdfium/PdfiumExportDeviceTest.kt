package com.wathiq.pdfstudio.core.pdfium

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device test for the annotated export: real /Ink, /Square and
 * /Highlight annotations embedded in a new file, source untouched,
 * live session not polluted (a second export has the same annotation
 * count, not double), and same-file destination rejected.
 *
 * Annotation presence is verified from the exported bytes (annotation
 * dictionaries are written uncompressed by the full rewrite) and by
 * reopening the export as a normal document. NOT run until a device
 * run is reported; compiling this file proves nothing about PDFium.
 */
@RunWith(AndroidJUnit4::class)
class PdfiumExportDeviceTest {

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

    private fun annotations() = listOf(
        PdfiumVectorAnnotation.Ink(
            pageIndex = 0,
            points = listOf(
                PdfiumPoint(100f, 700f),
                PdfiumPoint(200f, 650f),
                PdfiumPoint(300f, 700f)
            ),
            argb = 0xFFFF0000.toInt(),
            strokeWidthPoints = 3f
        ),
        PdfiumVectorAnnotation.Rectangle(
            pageIndex = 1,
            rect = PdfiumAnnotationRect(80f, 760f, 320f, 640f),
            strokeArgb = 0xFF0000FF.toInt(),
            strokeWidthPoints = 2f,
            fillArgb = 0x3300FF00
        ),
        PdfiumVectorAnnotation.Highlight(
            pageIndex = 0,
            rect = PdfiumAnnotationRect(90f, 620f, 360f, 600f),
            argb = 0x66FFFF00
        )
    )

    @Test
    fun exportEmbedsRealAnnotationsAndLeavesSourceUntouched() = runBlocking {
        val sourceBytes = PdfiumTestFixtures.minimalPdf(pageCount = 2)
        val source = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "export-source.pdf", sourceBytes
        )
        val session = success(PdfiumTestFixtures.open(source))
        try {
            val destination = File(cacheDir, "export-annotated.pdf")
            destination.writeBytes(byteArrayOf(1, 2, 3)) // must be replaced
            val result = session.exportAnnotatedCopy(
                ParcelFileDescriptor.open(
                    destination,
                    ParcelFileDescriptor.MODE_READ_WRITE or
                        ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                ),
                annotations()
            )
            assertEquals(3, result.annotationCount)
            assertEquals(destination.length(), result.bytesWritten)
            assertTrue(result.bytesWritten > 0)

            // Source file byte-identical.
            assertTrue(source.readBytes().contentEquals(sourceBytes))

            val exported = destination.readBytes()
                .toString(Charsets.ISO_8859_1)
            assertTrue(exported.startsWith("%PDF-"))
            assertTrue(exported.contains("/Ink"))
            assertTrue(exported.contains("/InkList"))
            assertTrue(exported.contains("/Square"))
            assertTrue(exported.contains("/Highlight"))
            assertTrue(exported.contains("/QuadPoints"))
            assertTrue(exported.contains("/Annots"))

            // The export reopens as a normal 2-page document.
            val reopened = success(PdfiumTestFixtures.open(destination))
            assertEquals(2, reopened.pageCount)
            reopened.close()

            // Second export from the same live session: rollback means
            // the annotation count does not double.
            val second = File(cacheDir, "export-annotated-2.pdf")
            session.exportAnnotatedCopy(
                ParcelFileDescriptor.open(
                    second,
                    ParcelFileDescriptor.MODE_READ_WRITE or
                        ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                ),
                annotations()
            )
            val secondText = second.readBytes().toString(Charsets.ISO_8859_1)
            assertEquals(
                exported.split("/Subtype").size,
                secondText.split("/Subtype").size
            )
        } finally {
            session.close()
        }
    }

    @Test
    fun exportToSourceFileIsRejected() = runBlocking {
        val sourceBytes = PdfiumTestFixtures.minimalPdf(pageCount = 1)
        val source = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "export-same-file.pdf", sourceBytes
        )
        val session = success(PdfiumTestFixtures.open(source))
        try {
            try {
                session.exportAnnotatedCopy(
                    ParcelFileDescriptor.open(
                        source, ParcelFileDescriptor.MODE_READ_WRITE
                    ),
                    annotations().filter { it.pageIndex == 0 }
                )
                fail("Expected same-file rejection")
            } catch (e: PdfiumActorException) {
                assertEquals(PdfiumError.INVALID_HANDLE, e.error)
            }
            assertTrue(source.readBytes().contentEquals(sourceBytes))
        } finally {
            session.close()
        }
    }

    @Test
    fun emptyExportIsPlainResavedCopy() = runBlocking {
        val source = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "export-empty-source.pdf",
            PdfiumTestFixtures.minimalPdf(pageCount = 1)
        )
        val session = success(PdfiumTestFixtures.open(source))
        try {
            val destination = File(cacheDir, "export-empty.pdf")
            val result = session.exportAnnotatedCopy(
                ParcelFileDescriptor.open(
                    destination,
                    ParcelFileDescriptor.MODE_READ_WRITE or
                        ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                ),
                emptyList()
            )
            assertEquals(0, result.annotationCount)
            val text = destination.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(text.startsWith("%PDF-"))
            assertFalse(text.contains("/InkList"))
        } finally {
            session.close()
        }
    }
}
