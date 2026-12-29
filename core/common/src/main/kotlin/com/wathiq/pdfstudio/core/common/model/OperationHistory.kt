package com.wathiq.pdfstudio.core.common.model

enum class OperationType(val storageValue: String) {
    // Phase 3: File management operations
    IMPORT_DOCUMENT("IMPORT_DOCUMENT"),
    AUTHORIZE_FOLDER("AUTHORIZE_FOLDER"),
    REMOVE_FOLDER("REMOVE_FOLDER"),
    SYNC_FOLDERS("SYNC_FOLDERS"),
    RENAME_DOCUMENT("RENAME_DOCUMENT"),
    SHARE_DOCUMENT("SHARE_DOCUMENT"),
    REMOVE_FROM_LIBRARY("REMOVE_FROM_LIBRARY"),
    VERIFY_AVAILABILITY("VERIFY_AVAILABILITY"),
    OPEN_DOCUMENT("OPEN_DOCUMENT"),

    // Phase 4-7: PDF engine operations
    MERGE("MERGE"),
    SPLIT("SPLIT"),
    COMPRESS("COMPRESS"),
    PROTECT("PROTECT"),
    REDACT("REDACT"),
    SIGN("SIGN"),
    OCR("OCR"),
    CONVERT("CONVERT"),
    REPAIR("REPAIR"),

    // Fallback for forward/backward compatibility with stored strings
    UNKNOWN("UNKNOWN");

    companion object {
        fun fromStorageValue(raw: String?): OperationType {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            if (normalized.isEmpty()) return UNKNOWN
            return entries.firstOrNull { it.storageValue == normalized } ?: UNKNOWN
        }
    }
}

enum class OperationStatus(val storageValue: String) {
    SUCCESS("SUCCESS"),
    FAILURE("FAILURE"),
    CANCELLED("CANCELLED"),
    IN_PROGRESS("IN_PROGRESS"),
    UNKNOWN("UNKNOWN");

    companion object {
        fun fromStorageValue(raw: String?): OperationStatus {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            if (normalized.isEmpty()) return UNKNOWN
            return entries.firstOrNull { it.storageValue == normalized } ?: UNKNOWN
        }
    }
}

data class OperationHistoryEntry(
    val id: Long = 0L,
    val operationType: OperationType,
    val rawOperationType: String = operationType.storageValue,
    val sourceUri: String,
    val outputUri: String? = null,
    val status: OperationStatus,
    val rawStatus: String = status.storageValue,
    val createdAtEpochMs: Long
) {
    val sourceDocumentUri: DocumentUri?
        get() = sourceUri.takeIf { it.isNotBlank() }?.let(::DocumentUri)

    val outputDocumentUri: DocumentUri?
        get() = outputUri?.takeIf { it.isNotBlank() }?.let(::DocumentUri)
}
