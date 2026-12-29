package com.wathiq.pdfstudio.core.pdfengine.contract

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import org.junit.Assert.assertThrows
import org.junit.Test

class PdfEngineContractTest {

    @Test
    fun `merge request rejects overwriting source uri`() {
        val uri = DocumentUri("content://docs/a.pdf")
        val request = MergePdfRequest(
            sourceUri = uri,
            additionalUris = listOf(DocumentUri("content://docs/b.pdf")),
            outputUri = uri
        )
        assertThrows(IllegalArgumentException::class.java) {
            request.validateImmutability()
        }
    }

    @Test
    fun `compress request accepts distinct output uri`() {
        val request = CompressPdfRequest(
            sourceUri = DocumentUri("content://docs/a.pdf"),
            level = CompressionLevel.MEDIUM,
            outputUri = DocumentUri("content://docs/a_compressed.pdf")
        )
        request.validateImmutability()
    }
}
