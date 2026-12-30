package com.wathiq.pdfstudio.core.pdfium

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SAF-route coverage for the first verification stage: the document is
 * opened through the test [TestDocumentsProvider] with a `content://`
 * document URI and `ContentResolver.openFileDescriptor(uri, "r")`, exactly
 * the descriptor route the reader will use, then handed to
 * [PdfiumDocumentSession.open] which takes ownership of it.
 */
@RunWith(AndroidJUnit4::class)
class PdfiumDocumentsProviderTest {

    // The provider lives in the test APK, so its cache is the
    // instrumentation context's cache, not the target context's.
    private val testContext get() = InstrumentationRegistry.getInstrumentation().context

    @Test
    fun openThroughDocumentsProviderContentUri() {
        val documentId = "provider-valid.pdf"
        val file = PdfiumTestFixtures.writeTempPdf(
            testContext.cacheDir, documentId, PdfiumTestFixtures.minimalPdf(pageCount = 2)
        )
        val uri: Uri = DocumentsContract.buildDocumentUri(
            TestDocumentsProvider.AUTHORITY, documentId
        )
        assertEquals("content", uri.scheme)
        Log.i(PdfiumTestFixtures.LOG_TAG, "provider document uri=$uri size=${file.length()}")

        // The provider is protected by MANAGE_DOCUMENTS as the platform
        // requires; grant our own package read access to this document URI
        // the same way DocumentsUI would grant the reader app.
        testContext.grantUriPermission(
            testContext.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
        )

        // The provider answers document queries for the URI.
        testContext.contentResolver.query(uri, null, null, null, null).use { cursor ->
            assertNotNull("provider query returned no cursor", cursor)
            assertTrue("provider query returned no row", cursor!!.moveToFirst())
            val nameIndex = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            assertTrue("display name column missing", nameIndex >= 0)
            assertEquals(documentId, cursor.getString(nameIndex))
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            assertTrue("size column missing", sizeIndex >= 0)
            assertEquals(file.length(), cursor.getLong(sizeIndex))
        }

        val before = PdfiumTestFixtures.resourceSnapshot()
        val descriptor = testContext.contentResolver.openFileDescriptor(uri, "r")
        assertNotNull("openFileDescriptor returned null for $uri", descriptor)

        // Ownership of the descriptor passes to open() in all outcomes.
        val result = PdfiumDocumentSession.open(descriptor!!)
        assertTrue(
            "provider document failed to open: " +
                (result as? PdfiumOpenResult.Failure)?.error,
            result is PdfiumOpenResult.Success
        )
        val session = (result as PdfiumOpenResult.Success).session
        assertEquals(2, session.pageCount)
        session.close()
        session.close()
        assertTrue(session.isClosed)

        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources("documents provider open/close", before, after)
        assertTrue(
            "fd count grew from ${before.fdCount} to ${after.fdCount}",
            after.fdCount <= before.fdCount + 1
        )
    }
}
