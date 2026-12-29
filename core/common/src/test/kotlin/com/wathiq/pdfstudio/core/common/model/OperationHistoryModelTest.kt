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
}
