package com.wathiq.pdfstudio.core.pdfium

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException

/**
 * Test-only [DocumentsProvider] serving PDF files from the test app's cache
 * directory, so the suite can open a document exactly the way SAF does:
 * a `content://` document URI plus
 * `ContentResolver.openFileDescriptor(uri, "r")`.
 *
 * Declared only in the androidTest manifest; it never ships in the library.
 * A documentId is a plain cache file name (no path separators), which keeps
 * the provider from serving anything outside the test cache.
 */
class TestDocumentsProvider : DocumentsProvider() {

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        cursor.newRow()
            .add(DocumentsContract.Root.COLUMN_ROOT_ID, ROOT_ID)
            .add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, ROOT_ID)
            .add(DocumentsContract.Root.COLUMN_TITLE, "Wathiq PDFium test documents")
            .add(DocumentsContract.Root.COLUMN_FLAGS, 0)
            .add(DocumentsContract.Root.COLUMN_MIME_TYPES, "application/pdf")
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        addDocumentRow(cursor, documentId)
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        cacheDir().listFiles()
            ?.filter { it.isFile && it.name.endsWith(".pdf") }
            ?.sortedBy { it.name }
            ?.forEach { addDocumentRow(cursor, it.name) }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        if (mode != "r") {
            throw FileNotFoundException("test provider is read-only, mode=$mode")
        }
        val file = documentFile(documentId)
        if (!file.isFile) {
            throw FileNotFoundException("no test document $documentId")
        }
        // Seekable regular-file descriptor, like a local SAF provider gives.
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun addDocumentRow(cursor: MatrixCursor, documentId: String) {
        val file = documentFile(documentId)
        cursor.newRow()
            .add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, documentId)
            .add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, documentId)
            .add(DocumentsContract.Document.COLUMN_MIME_TYPE, "application/pdf")
            .add(DocumentsContract.Document.COLUMN_FLAGS, 0)
            .add(
                DocumentsContract.Document.COLUMN_SIZE,
                if (file.isFile) file.length() else 0L
            )
    }

    private fun cacheDir(): File =
        context?.cacheDir ?: throw FileNotFoundException("provider has no context")

    private fun documentFile(documentId: String): File {
        require(documentId.isNotEmpty() && !documentId.contains('/') && !documentId.contains('\\')) {
            "documentId must be a plain file name: $documentId"
        }
        return File(cacheDir(), documentId)
    }

    companion object {
        const val AUTHORITY = "com.wathiq.pdfstudio.core.pdfium.test.documents"
        private const val ROOT_ID = "wathiq-pdfium-test-root"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_MIME_TYPES
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE
        )
    }
}
