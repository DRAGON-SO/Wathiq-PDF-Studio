package com.wathiq.pdfstudio.core.pdfium

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Batch 2C device stress test: real PDFium through the single actor under
 * parallel open/read/close/cancel pressure. The scenarios themselves live
 * in [PdfiumStressRunner], shared verbatim with the standalone device
 * harness (button 7) so a manual phone run executes identical code.
 */
@RunWith(AndroidJUnit4::class)
class PdfiumConcurrencyStressTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test(timeout = 600_000)
    fun concurrencyStressMatrixPasses() = runBlocking {
        val summary = PdfiumStressRunner.runAll(context.cacheDir) { line ->
            Log.i(PdfiumTestFixtures.LOG_TAG, line)
        }
        assertTrue(
            "2C stress failures: ${summary.failures}\n" +
                summary.lines.joinToString("\n"),
            summary.failures.isEmpty()
        )
    }
}
