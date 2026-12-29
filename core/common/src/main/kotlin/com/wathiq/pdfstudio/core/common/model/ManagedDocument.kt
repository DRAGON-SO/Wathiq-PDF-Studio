package com.wathiq.pdfstudio.core.common.model

enum class DocumentSourceType {
    SINGLE_FILE,
    AUTHORIZED_FOLDER
}

data class ManagedDocument(
    val id: String,
    val uri: DocumentUri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val addedAtEpochMs: Long,
    val lastModifiedEpochMs: Long,
    val isAvailable: Boolean,
    val isFavorite: Boolean,
    val lastOpenedAtEpochMs: Long?,
    val sourceType: DocumentSourceType,
    val sourceFolderUri: DocumentUri? = null
)

enum class StorageErrorCode {
    INVALID_URI,
    FILE_NOT_FOUND,
    PERMISSION_REVOKED,
    UNSUPPORTED_MIME_TYPE,
    RENAME_UNSUPPORTED,
    RENAME_FAILED,
    IO_ERROR
}

data class StorageError(
    val code: StorageErrorCode,
    val message: String,
    val cause: Throwable? = null
)

sealed interface StorageResult<out T> {
    data class Success<out T>(val data: T) : StorageResult<T>
    data class Failure(val error: StorageError) : StorageResult<Nothing>
}

data class AuthorizedFolder(
    val uri: DocumentUri,
    val displayName: String,
    val addedAtEpochMs: Long,
    val lastSyncedAtEpochMs: Long
)

data class ShareDocumentPayload(
    val uri: DocumentUri,
    val displayName: String,
    val mimeType: String = "application/pdf"
)

