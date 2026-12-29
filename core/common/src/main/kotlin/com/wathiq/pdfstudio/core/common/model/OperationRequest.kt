package com.wathiq.pdfstudio.core.common.model

import java.util.UUID

/**
 * Platform-independent representation of a document URI (e.g., Android SAF content:// or file:// URI).
 * Keeps core engine contracts testable on the JVM without Android framework coupling.
 */
@JvmInline
value class DocumentUri(val value: String) {
    init {
        require(value.isNotBlank()) { "DocumentUri cannot be blank" }
    }
}

/**
 * Base contract for all PDF engine operation requests.
 * Enforces original-file immutability: [outputUri] must never equal [sourceUri].
 */
interface OperationRequest {
    val requestId: String
    val sourceUri: DocumentUri
    val outputUri: DocumentUri?
    val preserveOriginal: Boolean

    fun validateImmutability() {
        val target = outputUri ?: return
        require(!preserveOriginal || target != sourceUri) {
            "Original file immutability violation: outputUri must differ from sourceUri"
        }
    }
}

data class BasicOperationMetadata(
    val requestId: String = UUID.randomUUID().toString(),
    val createdAtEpochMs: Long = System.currentTimeMillis()
)
