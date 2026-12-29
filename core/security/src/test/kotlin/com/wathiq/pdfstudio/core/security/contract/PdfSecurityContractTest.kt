package com.wathiq.pdfstudio.core.security.contract

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import org.junit.Assert.assertThrows
import org.junit.Test

class PdfSecurityContractTest {

    @Test
    fun `redact request rejects overwriting original document`() {
        val uri = DocumentUri("content://docs/secret.pdf")
        val request = RedactPdfRequest(
            sourceUri = uri,
            regions = listOf(RedactionRegion(0, 10f, 10f, 100f, 30f)),
            outputUri = uri
        )
        assertThrows(IllegalArgumentException::class.java) {
            request.validateImmutability()
        }
    }
}
