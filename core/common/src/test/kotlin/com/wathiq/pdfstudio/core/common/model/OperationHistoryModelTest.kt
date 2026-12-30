package com.wathiq.pdfstudio.core.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OperationHistoryModelTest {

    @Test
    fun `operation type parses known values case insensitively and falls back to unknown`() {
        assertEquals(OperationType.IMPORT_DOCUMENT, OperationType.fromStorageValue("IMPORT_DOCUMENT"))
        assertEquals(OperationType.RENAME_DOCUMENT, OperationType.fromStorageValue("  rename_document "))
        assertEquals(OperationType.MERGE, OperationType.fromStorageValue("merge"))
        assertEquals(OperationType.UNKNOWN, OperationType.fromStorageValue("LEGACY_CUSTOM_OP"))
        assertEquals(OperationType.UNKNOWN, OperationType.fromStorageValue("   "))
        assertEquals(OperationType.UNKNOWN, OperationType.fromStorageValue(null))
    }

    @Test
    fun `operation status parses known values case insensitively and falls back to unknown`() {
        assertEquals(OperationStatus.SUCCESS, OperationStatus.fromStorageValue("SUCCESS"))
        assertEquals(OperationStatus.FAILURE, OperationStatus.fromStorageValue(" failure "))
        assertEquals(OperationStatus.CANCELLED, OperationStatus.fromStorageValue("cancelled"))
        assertEquals(OperationStatus.IN_PROGRESS, OperationStatus.fromStorageValue("in_progress"))
        assertEquals(OperationStatus.UNKNOWN, OperationStatus.fromStorageValue("PARTIAL"))
        assertEquals(OperationStatus.UNKNOWN, OperationStatus.fromStorageValue(null))
    }

    @Test
    fun `operation history entry exposes safe document uris without throwing on blank`() {
        val valid = OperationHistoryEntry(
            id = 1L,
            operationType = OperationType.SHARE_DOCUMENT,
            sourceUri = "content://provider/docs/sample.pdf",
            outputUri = "content://provider/docs/out.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 1_700_000_000_000L
        )
        assertEquals(DocumentUri("content://provider/docs/sample.pdf"), valid.sourceDocumentUri)
        assertEquals(DocumentUri("content://provider/docs/out.pdf"), valid.outputDocumentUri)

        val blank = OperationHistoryEntry(
            id = 2L,
            operationType = OperationType.UNKNOWN,
            rawOperationType = "CUSTOM_OP",
            sourceUri = "   ",
            outputUri = "",
            status = OperationStatus.UNKNOWN,
            rawStatus = "CUSTOM_STATUS",
            createdAtEpochMs = 1_700_000_001_000L
        )
        assertNull(blank.sourceDocumentUri)
        assertNull(blank.outputDocumentUri)
    }

    @Test
    fun `display name decodes safely and synthetic uris yield none`() {
        val renamed = OperationHistoryEntry(
            id = 3L,
            operationType = OperationType.RENAME_DOCUMENT,
            sourceUri = "content://provider/document/primary%3ADownload%2Fmy%20file.pdf",
            outputUri = "content://provider/document/primary%3ADownload%2Fnew%20name.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 1_700_000_002_000L
        )
        assertEquals("new name.pdf", renamed.displayName)

        val synthetic = renamed.copy(
            sourceUri = "wathiq://library/authorized_folders",
            outputUri = null
        )
        assertNull(synthetic.displayName)
        assertNull(extractOperationFileName("content://provider/%ZZ"))
        assertEquals("a+b.pdf", extractOperationFileName("content://docs/a+b.pdf?token=1#page"))
        assertEquals("folder", extractOperationFileName("content://docs/folder/"))
    }

    @Test
    fun `opaque provider ids are not file names but real names stay`() {
        assertNull(extractOperationFileName("content://provider/document/12345"))
        assertNull(extractOperationFileName("content://provider/document/msf%3A98765"))
        assertNull(extractOperationFileName("content://provider/document/550e8400-e29b-41d4-a716-446655440000"))
        assertNull(extractOperationFileName("content://provider/document/0123456789abcdef0123456789abcdef"))
        assertNull(extractOperationFileName("https://example.com"))
        assertEquals("report2026.pdf", extractOperationFileName("content://docs/report2026.pdf"))
        assertEquals("Annual Report", extractOperationFileName("content://docs/Annual%20Report"))
        assertEquals(
            "تقرير سنوي.pdf",
            extractOperationFileName(
                "content://provider/document/primary%3ADownload%2F" +
                    "%D8%AA%D9%82%D8%B1%D9%8A%D8%B1%20%D8%B3%D9%86%D9%88%D9%8A.pdf"
            )
        )
    }

    @Test
    fun `display name follows operation type source and output`() {
        val renamed = OperationHistoryEntry(
            id = 4L,
            operationType = OperationType.RENAME_DOCUMENT,
            sourceUri = "content://docs/old name.pdf",
            outputUri = "content://docs/new name.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 1L
        )
        assertEquals("new name.pdf", renamed.displayName)
        val shared = renamed.copy(operationType = OperationType.SHARE_DOCUMENT)
        assertEquals("old name.pdf", shared.displayName)
        val opaqueOutput = renamed.copy(outputUri = "content://provider/document/12345")
        assertEquals("old name.pdf", opaqueOutput.displayName)
    }
}
