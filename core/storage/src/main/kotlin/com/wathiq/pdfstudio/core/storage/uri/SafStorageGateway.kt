package com.wathiq.pdfstudio.core.storage.uri

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.StorageResult

data class StorageDocumentMetadata(
    val uri: DocumentUri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModifiedEpochMs: Long
)

data class StorageFolderMetadata(
    val uri: DocumentUri,
    val displayName: String
)

data class RenamedDocument(
    val uri: DocumentUri,
    val displayName: String,
    val lastModifiedEpochMs: Long
)

interface SafStorageGateway {
    suspend fun takePersistablePermission(uri: DocumentUri, writeAccess: Boolean = true): StorageResult<Unit>
    suspend fun isUriAccessible(uri: DocumentUri): Boolean
    suspend fun inspectDocument(uri: DocumentUri): StorageResult<StorageDocumentMetadata>
    suspend fun inspectFolder(folderUri: DocumentUri): StorageResult<StorageFolderMetadata>
    suspend fun listFolderPdfDocuments(folderUri: DocumentUri): StorageResult<List<StorageDocumentMetadata>>
    suspend fun renameDocument(uri: DocumentUri, newDisplayName: String): StorageResult<RenamedDocument>
}
