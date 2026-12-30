package com.wathiq.pdfstudio.core.pdfium

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Password-encrypted document coverage for the first verification stage:
 * correct user/owner passwords open, wrong/missing/empty passwords fail
 * classified as [PdfiumError.PASSWORD_REQUIRED_OR_INVALID], 50 wrong
 * attempts leak nothing, and the password array handed to
 * [PdfiumDocumentSession.open] is zeroed after every attempt.
 *
 * The fixture is generated (see [PdfiumTestFixtures.encryptedPdfBytes]);
 * no binary PDF is committed to the repository.
 */
@RunWith(AndroidJUnit4::class)
class PdfiumEncryptedDocumentTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var encryptedFile: File

    @Before
    fun setUp() {
        encryptedFile = PdfiumTestFixtures.writeTempPdf(
            context.cacheDir, "encrypted.pdf", PdfiumTestFixtures.encryptedPdfBytes()
        )
    }

    private fun password(value: String): ByteArray = value.toByteArray(Charsets.US_ASCII)

    private fun assertZeroed(array: ByteArray, label: String) {
        assertTrue("$label password array was not zeroed", array.all { it == 0.toByte() })
    }

    private fun assertPasswordFailure(result: PdfiumOpenResult, label: String) {
        when (result) {
            is PdfiumOpenResult.Success -> {
                result.session.close()
                fail("$label unexpectedly opened the encrypted document")
            }
            is PdfiumOpenResult.Failure -> assertEquals(
                label,
                PdfiumError.PASSWORD_REQUIRED_OR_INVALID,
                result.error
            )
        }
    }

    @Test
    fun correctUserPasswordOpensAndArrayIsZeroed() {
        val attempt = password(PdfiumTestFixtures.ENCRYPTED_USER_PASSWORD)
        val result = PdfiumTestFixtures.open(encryptedFile, attempt)
        assertZeroed(attempt, "correct user")
        assertTrue(result is PdfiumOpenResult.Success)
        val session = (result as PdfiumOpenResult.Success).session
        assertEquals(1, session.pageCount)
        session.close()
        session.close()
        assertTrue(session.isClosed)
    }

    @Test
    fun correctOwnerPasswordOpensAndArrayIsZeroed() {
        val attempt = password(PdfiumTestFixtures.ENCRYPTED_OWNER_PASSWORD)
        val result = PdfiumTestFixtures.open(encryptedFile, attempt)
        assertZeroed(attempt, "correct owner")
        assertTrue(result is PdfiumOpenResult.Success)
        val session = (result as PdfiumOpenResult.Success).session
        assertEquals(1, session.pageCount)
        session.close()
    }

    @Test
    fun wrongMissingAndEmptyPasswordsFailClassified() {
        val wrong = password("definitely-wrong")
        assertPasswordFailure(PdfiumTestFixtures.open(encryptedFile, wrong), "wrong password")
        assertZeroed(wrong, "wrong")

        assertPasswordFailure(PdfiumTestFixtures.open(encryptedFile, null), "no password")

        val empty = ByteArray(0)
        assertPasswordFailure(PdfiumTestFixtures.open(encryptedFile, empty), "empty password")
        assertZeroed(empty, "empty")

        // A correct attempt still works after the failures (no stuck state),
        // and closing it repeatedly is safe.
        val attempt = password(PdfiumTestFixtures.ENCRYPTED_USER_PASSWORD)
        val result = PdfiumTestFixtures.open(encryptedFile, attempt)
        assertZeroed(attempt, "correct after failures")
        assertTrue(result is PdfiumOpenResult.Success)
        val session = (result as PdfiumOpenResult.Success).session
        session.close()
        session.close()
        session.close()
        assertTrue(session.isClosed)
    }

    @Test(timeout = 120_000)
    fun fiftyWrongPasswordAttemptsLeakNothingAndZeroEveryArray() {
        // Warm up library init before measuring.
        val warmUp = password(PdfiumTestFixtures.ENCRYPTED_USER_PASSWORD)
        val warmResult = PdfiumTestFixtures.open(encryptedFile, warmUp)
        assertTrue(warmResult is PdfiumOpenResult.Success)
        (warmResult as PdfiumOpenResult.Success).session.close()
        System.gc()
        val before = PdfiumTestFixtures.resourceSnapshot()

        repeat(50) { i ->
            val attempt = password("wrong-password-$i")
            assertPasswordFailure(
                PdfiumTestFixtures.open(encryptedFile, attempt),
                "wrong attempt $i"
            )
            assertZeroed(attempt, "wrong attempt $i")
        }

        System.gc()
        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources("50 wrong password attempts", before, after)
        Log.i(
            PdfiumTestFixtures.LOG_TAG,
            "50 wrong password attempts all classified " +
                PdfiumError.PASSWORD_REQUIRED_OR_INVALID
        )
        assertTrue(
            "fd count grew from ${before.fdCount} to ${after.fdCount}",
            after.fdCount <= before.fdCount + 1
        )
        assertTrue(
            "native heap grew by ${after.nativeHeapBytes - before.nativeHeapBytes} bytes",
            after.nativeHeapBytes - before.nativeHeapBytes < 32L * 1024 * 1024
        )
    }
}
