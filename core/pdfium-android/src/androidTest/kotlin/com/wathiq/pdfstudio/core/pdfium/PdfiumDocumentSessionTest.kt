package com.wathiq.pdfstudio.core.pdfium

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.random.Random

/**
 * Device tests for the PDFium spike, first verification stage: open/close
 * lifecycle over a real seekable descriptor, corrupted/truncated inputs,
 * repeated close, interleaved sessions, non-seekable descriptors, and
 * fd/native-heap/PSS measurements logged under
 * [PdfiumTestFixtures.LOG_TAG]. Rendering/search/text are out of scope.
 */
@RunWith(AndroidJUnit4::class)
class PdfiumDocumentSessionTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val cacheDir: File get() = context.cacheDir

    private fun success(result: PdfiumOpenResult): PdfiumDocumentSession = when (result) {
        is PdfiumOpenResult.Success -> result.session
        is PdfiumOpenResult.Failure -> fail("expected success, got ${result.error}")
            .let { throw AssertionError("unreachable") }
    }

    @Test
    fun openValidPdfAndCloseRepeatedly() {
        val file = PdfiumTestFixtures.writeTempPdf(cacheDir, "valid.pdf", PdfiumTestFixtures.minimalPdf())
        val session = success(PdfiumTestFixtures.open(file))
        assertEquals(1, session.pageCount)
        session.close()
        session.close() // double close: idempotent
        session.close() // triple close: still idempotent
        assertTrue(session.isClosed)
    }

    @Test(timeout = 180_000)
    fun twoHundredOpenCloseCyclesDoNotLeak() {
        val file = PdfiumTestFixtures.writeTempPdf(cacheDir, "loop200.pdf", PdfiumTestFixtures.minimalPdf())
        // Warm up library init, class loading and allocator arenas first.
        repeat(3) { success(PdfiumTestFixtures.open(file)).close() }
        System.gc()
        val before = PdfiumTestFixtures.resourceSnapshot()

        repeat(200) { cycle ->
            val session = success(PdfiumTestFixtures.open(file))
            assertEquals("cycle $cycle", 1, session.pageCount)
            session.close()
            assertTrue("cycle $cycle", session.isClosed)
        }

        System.gc()
        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources("200 open/close cycles", before, after)
        assertTrue(
            "fd count grew from ${before.fdCount} to ${after.fdCount}",
            after.fdCount <= before.fdCount + 1
        )
        // Generous bound: catches a per-cycle native leak (200 x anything
        // document-sized) without flaking on allocator behaviour. The exact
        // numbers are in the log for the verification report.
        assertTrue(
            "native heap grew by ${after.nativeHeapBytes - before.nativeHeapBytes} bytes",
            after.nativeHeapBytes - before.nativeHeapBytes < 32L * 1024 * 1024
        )
    }

    @Test(timeout = 120_000)
    fun fiftyCorruptedOrTruncatedFilesFailCleanly() {
        val valid = PdfiumTestFixtures.minimalPdf()
        val variants = mutableListOf<Pair<String, ByteArray>>()
        // 10 garbage-text files.
        repeat(10) { i ->
            variants += "garbage-$i" to "not a pdf at all, variant $i ".repeat(i + 1).toByteArray()
        }
        // 10 seeded-random files (deterministic across runs).
        repeat(10) { i ->
            variants += "random-$i" to Random(10_000 + i).nextBytes(256 + i * 37)
        }
        // 10 single-byte-filled files.
        repeat(10) { i ->
            variants += "filled-$i" to ByteArray(128 + i * 64) { (0x25 + i).toByte() }
        }
        // 10 truncations inside the header/first objects, before any
        // complete page tree exists for PDFium xref recovery to rebuild.
        repeat(10) { i ->
            variants += "truncated-$i" to valid.copyOf(8 + i * 8)
        }
        // 10 files with a valid header and a garbage body.
        repeat(10) { i ->
            variants += "header-garbage-$i" to
                ("%PDF-1.4\n" + "junk object body $i\n".repeat(i + 2)).toByteArray()
        }
        assertEquals(50, variants.size)

        // Warm up so first-load allocations do not pollute the measurement.
        success(PdfiumTestFixtures.open(
            PdfiumTestFixtures.writeTempPdf(cacheDir, "warmup.pdf", valid)
        )).close()
        val before = PdfiumTestFixtures.resourceSnapshot()

        val errorCounts = mutableMapOf<PdfiumError, Int>()
        variants.forEach { (name, bytes) ->
            val file = PdfiumTestFixtures.writeTempPdf(cacheDir, "$name.pdf", bytes)
            when (val result = PdfiumTestFixtures.open(file)) {
                is PdfiumOpenResult.Success -> {
                    result.session.close()
                    fail("$name unexpectedly opened")
                }
                is PdfiumOpenResult.Failure ->
                    errorCounts[result.error] = (errorCounts[result.error] ?: 0) + 1
            }
        }

        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources("50 corrupted/truncated", before, after)
        Log.i(PdfiumTestFixtures.LOG_TAG, "50 corrupted/truncated errors=$errorCounts")
        assertTrue(
            "fd count grew from ${before.fdCount} to ${after.fdCount}",
            after.fdCount <= before.fdCount + 1
        )
    }

    @Test
    fun emptyFileFailsClassified() {
        val empty = PdfiumTestFixtures.writeTempPdf(cacheDir, "empty.pdf", ByteArray(0))
        val result = PdfiumTestFixtures.open(empty)
        assertTrue(result is PdfiumOpenResult.Failure)
        assertEquals(
            PdfiumError.EMPTY_FILE,
            (result as PdfiumOpenResult.Failure).error
        )
    }

    /**
     * A failed open returns no session to close; the contract under test is
     * that the descriptor is already released by [PdfiumDocumentSession.open]
     * (no fd leak), the library refcount is balanced, and a later session
     * opens and closes (repeatedly) normally.
     */
    @Test
    fun closeAfterFailedOpenAndRecovery() {
        val valid = PdfiumTestFixtures.writeTempPdf(cacheDir, "recover-valid.pdf", PdfiumTestFixtures.minimalPdf())
        success(PdfiumTestFixtures.open(valid)).close() // warm up
        val before = PdfiumTestFixtures.resourceSnapshot()

        val bad = PdfiumTestFixtures.writeTempPdf(cacheDir, "recover-bad.pdf", "broken".toByteArray())
        assertTrue(PdfiumTestFixtures.open(bad) is PdfiumOpenResult.Failure)

        val session = success(PdfiumTestFixtures.open(valid))
        assertEquals(1, session.pageCount)
        session.close()
        session.close()
        session.close()
        assertTrue(session.isClosed)

        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources("failed open then recovery", before, after)
        assertTrue(
            "fd count grew from ${before.fdCount} to ${after.fdCount}",
            after.fdCount <= before.fdCount + 1
        )
    }

    @Test
    fun twoInterleavedSessionsStayIndependent() {
        val onePage = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "interleaved-1.pdf", PdfiumTestFixtures.minimalPdf(pageCount = 1)
        )
        val twoPages = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "interleaved-2.pdf", PdfiumTestFixtures.minimalPdf(pageCount = 2)
        )
        success(PdfiumTestFixtures.open(onePage)).close() // warm up
        val before = PdfiumTestFixtures.resourceSnapshot()

        val first = success(PdfiumTestFixtures.open(onePage))
        val second = success(PdfiumTestFixtures.open(twoPages))
        assertEquals(1, first.pageCount)
        assertEquals(2, second.pageCount)

        // Closing the first (twice) must not disturb the second: the native
        // library refcount and the second document stay alive.
        first.close()
        first.close()
        assertTrue(first.isClosed)
        assertTrue(!second.isClosed)
        assertEquals(2, second.pageCount)

        // A third session can open while the second is still open.
        val third = success(PdfiumTestFixtures.open(onePage))
        assertEquals(1, third.pageCount)
        second.close()
        third.close()
        third.close()
        third.close()
        assertTrue(second.isClosed && third.isClosed)

        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources("interleaved sessions", before, after)
        assertTrue(
            "fd count grew from ${before.fdCount} to ${after.fdCount}",
            after.fdCount <= before.fdCount + 1
        )
    }

    /**
     * Non-seekable descriptor: the read end of a pipe. The open must fail
     * classified and release the descriptor. Note the classification may be
     * [PdfiumError.EMPTY_FILE] rather than
     * [PdfiumError.NON_SEEKABLE_PROVIDER]: a pipe reports statSize 0, and
     * the session checks size before seekability. Either classified failure
     * is accepted here; the actual value is logged for the report.
     */
    @Test
    fun nonSeekablePipeDescriptorFailsClassified() {
        val valid = PdfiumTestFixtures.writeTempPdf(cacheDir, "pipe-warmup.pdf", PdfiumTestFixtures.minimalPdf())
        success(PdfiumTestFixtures.open(valid)).close() // warm up
        val before = PdfiumTestFixtures.resourceSnapshot()

        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        val writer = Thread {
            try {
                FileOutputStream(writeEnd.fileDescriptor).use { out ->
                    out.write(PdfiumTestFixtures.minimalPdf())
                }
            } catch (e: IOException) {
                // Read end closed by the failed open first: expected race.
                Log.i(PdfiumTestFixtures.LOG_TAG, "pipe writer ended: ${e.message}")
            } finally {
                try {
                    writeEnd.close()
                } catch (e: IOException) {
                    Log.i(PdfiumTestFixtures.LOG_TAG, "pipe write end close: ${e.message}")
                }
            }
        }
        writer.start()

        // Ownership of readEnd passes to open() in all outcomes.
        val result = PdfiumDocumentSession.open(readEnd)
        writer.join(5_000)
        assertTrue("pipe writer thread stuck", !writer.isAlive)
        assertTrue("pipe descriptor unexpectedly opened", result is PdfiumOpenResult.Failure)
        val error = (result as PdfiumOpenResult.Failure).error
        Log.i(PdfiumTestFixtures.LOG_TAG, "non-seekable pipe classified as $error")
        assertTrue(
            "unexpected classification $error",
            error == PdfiumError.NON_SEEKABLE_PROVIDER || error == PdfiumError.EMPTY_FILE
        )

        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources("non-seekable pipe", before, after)
        assertTrue(
            "fd count grew from ${before.fdCount} to ${after.fdCount}",
            after.fdCount <= before.fdCount + 1
        )
    }

    /**
     * Records the system page size (4 KiB vs 16 KiB devices) for the
     * verification report. Deliberately does not fail on 4 KiB: both are
     * supported, the value only tells which device class ran the suite.
     */
    @Test
    fun recordSystemPageSize() {
        val pageSize = Os.sysconf(OsConstants._SC_PAGESIZE)
        val classification = when (pageSize) {
            4096L -> "4KB"
            16384L -> "16KB"
            else -> "other"
        }
        Log.i(
            PdfiumTestFixtures.LOG_TAG,
            "system page size bytes=$pageSize classification=$classification"
        )
        assertTrue("page size must be positive, was $pageSize", pageSize > 0)
    }
}
