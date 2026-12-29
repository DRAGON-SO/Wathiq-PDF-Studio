package com.wathiq.pdfstudio.core.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OperationContractTest {

    private data class TestRequest(
        override val sourceUri: DocumentUri,
        override val outputUri: DocumentUri?,
        override val preserveOriginal: Boolean = true,
        override val requestId: String = "req-1"
    ) : OperationRequest

    @Test
    fun `document uri rejects blank values`() {
        assertThrows(IllegalArgumentException::class.java) {
            DocumentUri("   ")
        }
    }

    @Test
    fun `operation request enforces original file immutability`() {
        val sameUri = DocumentUri("content://com.wathiq/doc/1.pdf")
        val request = TestRequest(sourceUri = sameUri, outputUri = sameUri, preserveOriginal = true)

        assertThrows(IllegalArgumentException::class.java) {
            request.validateImmutability()
        }
    }

    @Test
    fun `operation request allows distinct output uri`() {
        val source = DocumentUri("content://com.wathiq/doc/1.pdf")
        val target = DocumentUri("content://com.wathiq/doc/1_out.pdf")
        val request = TestRequest(sourceUri = source, outputUri = target)

        request.validateImmutability()
        assertEquals(target, request.outputUri)
    }

    @Test
    fun `running progress validates bounds`() {
        assertThrows(IllegalArgumentException::class.java) {
            OperationProgress.Running(progress = 1.5f)
        }
        val valid = OperationProgress.Running(progress = 0.5f, currentPage = 5, totalPages = 10)
        assertEquals(0.5f, valid.progress)
    }
}
