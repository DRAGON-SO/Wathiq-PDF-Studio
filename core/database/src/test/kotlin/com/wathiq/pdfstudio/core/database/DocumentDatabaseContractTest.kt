package com.wathiq.pdfstudio.core.database

import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class DocumentDatabaseContractTest {

    @Test
    fun `migration 1 to 2 is configured`() {
        assertNotNull(WathiqDatabase.MIGRATION_1_2)
        assertEquals(1, WathiqDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, WathiqDatabase.MIGRATION_1_2.endVersion)
    }

    @Test
    fun `recent document entity defaults preserve backward compatibility`() {
        val entity = RecentDocumentEntity(
            uri = "content://docs/sample.pdf",
            displayName = "sample.pdf",
            sizeBytes = 1024L
        )
        assertEquals("application/pdf", entity.mimeType)
        assertEquals(true, entity.isAvailable)
        assertEquals("SINGLE_FILE", entity.sourceType)
    }
}
