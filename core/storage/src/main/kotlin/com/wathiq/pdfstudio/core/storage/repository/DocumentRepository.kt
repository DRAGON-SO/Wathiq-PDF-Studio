package com.wathiq.pdfstudio.core.storage.repository

import com.wathiq.pdfstudio.core.common.model.AuthorizedFolder
import com.wathiq.pdfstudio.core.common.model.DocumentSourceType
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.ManagedDocument
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.common.model.ShareDocumentPayload
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.common.preferences.DispatcherProvider
import com.wathiq.pdfstudio.core.database.dao.AuthorizedFolderDao
import com.wathiq.pdfstudio.core.database.dao.RecentDocumentDao
import com.wathiq.pdfstudio.core.database.entity.AuthorizedFolderEntity
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import com.wathiq.pdfstudio.core.storage.uri.SafStorageGateway
import com.wathiq.pdfstudio.core.storage.uri.StorageDocumentMetadata
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

interface DocumentRepository {
    fun observeAllDocuments(): Flow<List<ManagedDocument>>
    fun observeRecentDocuments(): Flow<List<ManagedDocument>>
    fun observeFavorites(): Flow<List<ManagedDocument>>
    fun observeAuthorizedFolders(): Flow<List<AuthorizedFolder>>
    fun searchDocuments(query: String): Flow<List<ManagedDocument>>

    suspend fun importDocument(
        uri: DocumentUri,
        takePersistablePermission: Boolean = true
    ): StorageResult<ManagedDocument>

    suspend fun authorizeAndSyncFolder(folderUri: DocumentUri): StorageResult<List<ManagedDocument>>
    suspend fun removeAuthorizedFolder(
        folderUri: DocumentUri,
        removeDocumentsFromLibrary: Boolean = false
    ): StorageResult<Unit>
    suspend fun syncAuthorizedFolders(): StorageResult<Int>

    suspend fun setFavorite(uri: DocumentUri, isFavorite: Boolean): StorageResult<Unit>
    suspend fun markAsOpened(uri: DocumentUri): StorageResult<Unit>
    suspend fun renameDocument(uri: DocumentUri, newName: String): StorageResult<ManagedDocument>
    suspend fun prepareShare(uri: DocumentUri): StorageResult<ShareDocumentPayload>
    suspend fun verifyDocumentAvailability(uri: DocumentUri): StorageResult<Boolean>
    suspend fun verifyAllDocumentsAvailability(): StorageResult<LibraryAvailabilityReport>
    suspend fun removeFromLibrary(uri: DocumentUri): StorageResult<Unit>
}

data class LibraryAvailabilityReport(
    val totalChecked: Int,
    val availableCount: Int,
    val unavailableCount: Int,
    val permissionRevokedCount: Int,
    val transientErrorCount: Int
)

@Singleton
class DefaultDocumentRepository @Inject constructor(
    private val storageGateway: SafStorageGateway,
    private val recentDocumentDao: RecentDocumentDao,
    private val authorizedFolderDao: AuthorizedFolderDao,
    private val operationRecorder: DocumentOperationRecorder,
    private val dispatchers: DispatcherProvider
) : DocumentRepository {

    override fun observeAllDocuments(): Flow<List<ManagedDocument>> =
        recentDocumentDao.observeAllDocuments()
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override fun observeRecentDocuments(): Flow<List<ManagedDocument>> =
        recentDocumentDao.observeRecentDocuments()
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override fun observeFavorites(): Flow<List<ManagedDocument>> =
        recentDocumentDao.observeFavorites()
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override fun observeAuthorizedFolders(): Flow<List<AuthorizedFolder>> =
        authorizedFolderDao.observeFolders()
            .map { folders -> folders.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override fun searchDocuments(query: String): Flow<List<ManagedDocument>> {
        val trimmed = query.trim()
        val source = if (trimmed.isEmpty()) {
            recentDocumentDao.observeAllDocuments()
        } else {
            recentDocumentDao.searchByName(trimmed)
        }
        return source
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(dispatchers.io)
    }

    override suspend fun importDocument(
        uri: DocumentUri,
        takePersistablePermission: Boolean
    ): StorageResult<ManagedDocument> = withContext(dispatchers.io) {
        val result = importDocumentInternal(uri, takePersistablePermission)
        operationRecorder.recordResult(
            operationType = OperationType.IMPORT_DOCUMENT,
            sourceUri = uri,
            result = result,
            outputUriSelector = { doc -> doc.uri.takeIf { it != uri } }
        )
    }

    private suspend fun importDocumentInternal(
        uri: DocumentUri,
        takePersistablePermission: Boolean
    ): StorageResult<ManagedDocument> {
        if (takePersistablePermission) {
            val permResult = storageGateway.takePersistablePermission(uri, writeAccess = true)
            if (permResult is StorageResult.Failure) {
                return permResult
            }
        }

        val metadata = when (val inspected = storageGateway.inspectDocument(uri)) {
            is StorageResult.Success -> inspected.data
            is StorageResult.Failure -> return inspected
        }

        val now = System.currentTimeMillis()
        val existing = recentDocumentDao.getByUri(uri.value)
        val entity = RecentDocumentEntity(
            uri = metadata.uri.value,
            displayName = metadata.displayName,
            sizeBytes = metadata.sizeBytes,
            pageCount = existing?.pageCount ?: 0,
            lastOpenedAtEpochMs = existing?.lastOpenedAtEpochMs ?: 0L,
            isFavorite = existing?.isFavorite ?: false,
            id = existing?.id?.ifBlank { null } ?: UUID.randomUUID().toString(),
            mimeType = metadata.mimeType,
            addedAtEpochMs = existing?.addedAtEpochMs?.takeIf { it > 0L } ?: now,
            lastModifiedEpochMs = metadata.lastModifiedEpochMs,
            isAvailable = true,
            sourceType = existing?.sourceType ?: DocumentSourceType.SINGLE_FILE.name,
            sourceFolderUri = existing?.sourceFolderUri
        )

        recentDocumentDao.upsertPreservingMetadata(entity)
        val saved = recentDocumentDao.getByUri(uri.value) ?: entity
        return StorageResult.Success(saved.toDomain())
    }

    override suspend fun authorizeAndSyncFolder(
        folderUri: DocumentUri
    ): StorageResult<List<ManagedDocument>> = withContext(dispatchers.io) {
        val permResult = storageGateway.takePersistablePermission(folderUri, writeAccess = true)
        if (permResult is StorageResult.Failure) {
            return@withContext operationRecorder.recordResult(
                operationType = OperationType.AUTHORIZE_FOLDER,
                sourceUri = folderUri,
                result = permResult
            )
        }

        val folderMeta = when (val inspected = storageGateway.inspectFolder(folderUri)) {
            is StorageResult.Success -> inspected.data
            is StorageResult.Failure -> {
                return@withContext operationRecorder.recordResult(
                    operationType = OperationType.AUTHORIZE_FOLDER,
                    sourceUri = folderUri,
                    result = inspected
                )
            }
        }

        val files = when (val listed = storageGateway.listFolderPdfDocuments(folderUri)) {
            is StorageResult.Success -> listed.data
            is StorageResult.Failure -> {
                return@withContext operationRecorder.recordResult(
                    operationType = OperationType.AUTHORIZE_FOLDER,
                    sourceUri = folderUri,
                    result = listed
                )
            }
        }

        val now = System.currentTimeMillis()
        val existingFolder = authorizedFolderDao.getByUri(folderUri.value)
        authorizedFolderDao.upsert(
            AuthorizedFolderEntity(
                uri = folderUri.value,
                displayName = folderMeta.displayName,
                addedAtEpochMs = existingFolder?.addedAtEpochMs?.takeIf { it > 0L } ?: now,
                lastSyncedAtEpochMs = now
            )
        )

        val imported = syncFolderDocuments(folderUri = folderUri, files = files, now = now)
        operationRecorder.recordResult(
            operationType = OperationType.AUTHORIZE_FOLDER,
            sourceUri = folderUri,
            result = StorageResult.Success(imported)
        )
    }

    override suspend fun removeAuthorizedFolder(
        folderUri: DocumentUri,
        removeDocumentsFromLibrary: Boolean
    ): StorageResult<Unit> = withContext(dispatchers.io) {
        // Removes only database index entries; never deletes original files from storage.
        authorizedFolderDao.deleteByUri(folderUri.value)
        if (removeDocumentsFromLibrary) {
            recentDocumentDao.deleteBySourceFolder(
                sourceType = DocumentSourceType.AUTHORIZED_FOLDER.name,
                folderUri = folderUri.value
            )
        }
        operationRecorder.recordResult(
            operationType = OperationType.REMOVE_FOLDER,
            sourceUri = folderUri,
            result = StorageResult.Success(Unit)
        )
    }

    override suspend fun syncAuthorizedFolders(): StorageResult<Int> = withContext(dispatchers.io) {
        val folders = authorizedFolderDao.getAllFolders()
        val syncSourceUri = folders.firstOrNull()?.let { DocumentUri(it.uri) }
            ?: DocumentUri(LIBRARY_FOLDERS_SYNC_URI)
        if (folders.isEmpty()) {
            return@withContext operationRecorder.recordResult(
                operationType = OperationType.SYNC_FOLDERS,
                sourceUri = syncSourceUri,
                result = StorageResult.Success(0)
            )
        }

        var totalSynced = 0
        var succeededFolders = 0
        var lastFailure: StorageResult.Failure? = null

        for (folder in folders) {
            val folderUri = DocumentUri(folder.uri)
            when (val listed = storageGateway.listFolderPdfDocuments(folderUri)) {
                is StorageResult.Success -> {
                    succeededFolders++
                    val now = System.currentTimeMillis()
                    totalSynced += syncFolderDocuments(
                        folderUri = folderUri,
                        files = listed.data,
                        now = now
                    ).size
                    authorizedFolderDao.updateLastSynced(folder.uri, now)
                }
                is StorageResult.Failure -> {
                    lastFailure = listed
                    when (listed.error.code) {
                        StorageErrorCode.PERMISSION_REVOKED,
                        StorageErrorCode.FILE_NOT_FOUND -> {
                            recentDocumentDao.updateAvailabilityBySourceFolder(
                                sourceType = DocumentSourceType.AUTHORIZED_FOLDER.name,
                                folderUri = folder.uri,
                                isAvailable = false
                            )
                        }
                        // Do not treat transient I/O or temporary access errors as external deletion.
                        StorageErrorCode.IO_ERROR,
                        StorageErrorCode.INVALID_URI,
                        StorageErrorCode.UNSUPPORTED_MIME_TYPE,
                        StorageErrorCode.RENAME_UNSUPPORTED,
                        StorageErrorCode.RENAME_FAILED -> Unit
                    }
                }
            }
        }

        val result = if (succeededFolders == 0 && lastFailure != null) {
            lastFailure
        } else {
            StorageResult.Success(totalSynced)
        }
        operationRecorder.recordResult(
            operationType = OperationType.SYNC_FOLDERS,
            sourceUri = syncSourceUri,
            result = result
        )
    }

    private suspend fun syncFolderDocuments(
        folderUri: DocumentUri,
        files: List<StorageDocumentMetadata>,
        now: Long
    ): List<ManagedDocument> {
        val listedUris = HashSet<String>(files.size)
        val syncedDocs = mutableListOf<ManagedDocument>()

        for (fileMeta in files) {
            listedUris.add(fileMeta.uri.value)
            val existing = recentDocumentDao.getByUri(fileMeta.uri.value)
            val entity = RecentDocumentEntity(
                uri = fileMeta.uri.value,
                displayName = fileMeta.displayName,
                sizeBytes = fileMeta.sizeBytes,
                pageCount = existing?.pageCount ?: 0,
                lastOpenedAtEpochMs = existing?.lastOpenedAtEpochMs ?: 0L,
                isFavorite = existing?.isFavorite ?: false,
                id = existing?.id?.ifBlank { null } ?: UUID.randomUUID().toString(),
                mimeType = fileMeta.mimeType,
                addedAtEpochMs = existing?.addedAtEpochMs?.takeIf { it > 0L } ?: now,
                lastModifiedEpochMs = fileMeta.lastModifiedEpochMs,
                isAvailable = true,
                sourceType = DocumentSourceType.AUTHORIZED_FOLDER.name,
                sourceFolderUri = folderUri.value
            )
            recentDocumentDao.upsertPreservingMetadata(entity)
            syncedDocs.add((recentDocumentDao.getByUri(fileMeta.uri.value) ?: entity).toDomain())
        }

        // Mark documents previously synced from this folder that no longer exist externally as unavailable,
        // without deleting their records or affecting favorites, metadata, or files from other sources.
        val existingFolderDocs = recentDocumentDao.getBySourceFolder(
            sourceType = DocumentSourceType.AUTHORIZED_FOLDER.name,
            folderUri = folderUri.value
        )
        val missingUris = existingFolderDocs
            .filter { it.uri !in listedUris && it.isAvailable }
            .map { it.uri }
        if (missingUris.isNotEmpty()) {
            recentDocumentDao.updateAvailabilityForUris(missingUris, false)
        }

        return syncedDocs
    }

    override suspend fun setFavorite(uri: DocumentUri, isFavorite: Boolean): StorageResult<Unit> =
        withContext(dispatchers.io) {
            val existing = recentDocumentDao.getByUri(uri.value)
                ?: return@withContext StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.FILE_NOT_FOUND,
                        message = "Document not found in library"
                    )
                )
            recentDocumentDao.setFavorite(existing.uri, isFavorite)
            StorageResult.Success(Unit)
        }

    override suspend fun markAsOpened(uri: DocumentUri): StorageResult<Unit> =
        withContext(dispatchers.io) {
            val result = when (val inspected = storageGateway.inspectDocument(uri)) {
                is StorageResult.Success -> {
                    if (recentDocumentDao.getByUri(uri.value) == null) {
                        val imported = importDocumentInternal(uri, takePersistablePermission = false)
                        if (imported is StorageResult.Failure) {
                            return@withContext operationRecorder.recordResult(
                                operationType = OperationType.OPEN_DOCUMENT,
                                sourceUri = uri,
                                result = imported
                            )
                        }
                    }
                    recentDocumentDao.markOpened(uri.value, System.currentTimeMillis())
                    StorageResult.Success(Unit)
                }
                is StorageResult.Failure -> {
                    if (inspected.error.code == StorageErrorCode.FILE_NOT_FOUND ||
                        inspected.error.code == StorageErrorCode.PERMISSION_REVOKED
                    ) {
                        recentDocumentDao.updateAvailability(uri.value, false)
                    }
                    inspected
                }
            }
            operationRecorder.recordResult(
                operationType = OperationType.OPEN_DOCUMENT,
                sourceUri = uri,
                result = result
            )
        }

    override suspend fun renameDocument(
        uri: DocumentUri,
        newName: String
    ): StorageResult<ManagedDocument> = withContext(dispatchers.io) {
        val existing = recentDocumentDao.getByUri(uri.value)
            ?: return@withContext operationRecorder.recordResult(
                operationType = OperationType.RENAME_DOCUMENT,
                sourceUri = uri,
                result = StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.FILE_NOT_FOUND,
                        message = "Document not found in library"
                    )
                )
            )

        val renamed = when (val result = storageGateway.renameDocument(uri, newName)) {
            is StorageResult.Success -> result.data
            is StorageResult.Failure -> {
                return@withContext operationRecorder.recordResult(
                    operationType = OperationType.RENAME_DOCUMENT,
                    sourceUri = uri,
                    result = result
                )
            }
        }

        recentDocumentDao.renameDocument(
            oldUri = existing.uri,
            newUri = renamed.uri.value,
            newDisplayName = renamed.displayName,
            lastModifiedEpochMs = renamed.lastModifiedEpochMs
        )

        val updated = recentDocumentDao.getByUri(renamed.uri.value)
            ?: existing.copy(
                uri = renamed.uri.value,
                displayName = renamed.displayName,
                lastModifiedEpochMs = renamed.lastModifiedEpochMs
            )
        operationRecorder.recordResult(
            operationType = OperationType.RENAME_DOCUMENT,
            sourceUri = uri,
            result = StorageResult.Success(updated.toDomain()),
            outputUriSelector = { it.uri }
        )
    }

    override suspend fun prepareShare(uri: DocumentUri): StorageResult<ShareDocumentPayload> =
        withContext(dispatchers.io) {
            if (!uri.value.startsWith("content://", ignoreCase = true)) {
                return@withContext operationRecorder.recordResult(
                    operationType = OperationType.SHARE_DOCUMENT,
                    sourceUri = uri,
                    result = StorageResult.Failure(
                        StorageError(
                            code = StorageErrorCode.INVALID_URI,
                            message = "Only content:// URIs can be safely shared"
                        )
                    )
                )
            }

            val existing = recentDocumentDao.getByUri(uri.value)
                ?: return@withContext operationRecorder.recordResult(
                    operationType = OperationType.SHARE_DOCUMENT,
                    sourceUri = uri,
                    result = StorageResult.Failure(
                        StorageError(
                            code = StorageErrorCode.FILE_NOT_FOUND,
                            message = "Document not found in library"
                        )
                    )
                )

            val result = when (val inspected = storageGateway.inspectDocument(uri)) {
                is StorageResult.Success -> {
                    if (!existing.isAvailable) {
                        recentDocumentDao.updateAvailability(existing.uri, true)
                    }
                    StorageResult.Success(
                        ShareDocumentPayload(
                            uri = uri,
                            displayName = existing.displayName.ifBlank { inspected.data.displayName },
                            mimeType = inspected.data.mimeType
                        )
                    )
                }
                is StorageResult.Failure -> {
                    when (inspected.error.code) {
                        StorageErrorCode.FILE_NOT_FOUND,
                        StorageErrorCode.PERMISSION_REVOKED,
                        StorageErrorCode.INVALID_URI,
                        StorageErrorCode.UNSUPPORTED_MIME_TYPE -> {
                            recentDocumentDao.updateAvailability(existing.uri, false)
                        }
                        // Do not treat transient I/O errors as deletion.
                        StorageErrorCode.IO_ERROR,
                        StorageErrorCode.RENAME_UNSUPPORTED,
                        StorageErrorCode.RENAME_FAILED -> Unit
                    }
                    inspected
                }
            }
            operationRecorder.recordResult(
                operationType = OperationType.SHARE_DOCUMENT,
                sourceUri = uri,
                result = result
            )
        }

    override suspend fun verifyDocumentAvailability(uri: DocumentUri): StorageResult<Boolean> =
        withContext(dispatchers.io) {
            when (val inspected = storageGateway.inspectDocument(uri)) {
                is StorageResult.Success -> {
                    recentDocumentDao.updateAvailability(uri.value, true)
                    StorageResult.Success(true)
                }
                is StorageResult.Failure -> {
                    when (inspected.error.code) {
                        StorageErrorCode.FILE_NOT_FOUND,
                        StorageErrorCode.PERMISSION_REVOKED,
                        StorageErrorCode.INVALID_URI,
                        StorageErrorCode.UNSUPPORTED_MIME_TYPE -> {
                            recentDocumentDao.updateAvailability(uri.value, false)
                            StorageResult.Success(false)
                        }
                        // Do not mark document unavailable on transient I/O errors
                        StorageErrorCode.IO_ERROR,
                        StorageErrorCode.RENAME_UNSUPPORTED,
                        StorageErrorCode.RENAME_FAILED -> inspected
                    }
                }
            }
        }

    override suspend fun verifyAllDocumentsAvailability(): StorageResult<LibraryAvailabilityReport> =
        withContext(dispatchers.io) {
            val docs = recentDocumentDao.getAllDocumentsSnapshot()
            var availableCount = 0
            var unavailableCount = 0
            var permissionRevokedCount = 0
            var transientErrorCount = 0

            for (doc in docs) {
                val uri = DocumentUri(doc.uri)
                when (val inspected = storageGateway.inspectDocument(uri)) {
                    is StorageResult.Success -> {
                        if (!doc.isAvailable) {
                            recentDocumentDao.updateAvailability(doc.uri, true)
                        }
                        availableCount++
                    }
                    is StorageResult.Failure -> {
                        when (inspected.error.code) {
                            StorageErrorCode.PERMISSION_REVOKED -> {
                                if (doc.isAvailable) {
                                    recentDocumentDao.updateAvailability(doc.uri, false)
                                }
                                unavailableCount++
                                permissionRevokedCount++
                            }
                            StorageErrorCode.FILE_NOT_FOUND,
                            StorageErrorCode.INVALID_URI,
                            StorageErrorCode.UNSUPPORTED_MIME_TYPE -> {
                                if (doc.isAvailable) {
                                    recentDocumentDao.updateAvailability(doc.uri, false)
                                }
                                unavailableCount++
                            }
                            StorageErrorCode.IO_ERROR,
                            StorageErrorCode.RENAME_UNSUPPORTED,
                            StorageErrorCode.RENAME_FAILED -> {
                                transientErrorCount++
                            }
                        }
                    }
                }
            }

            StorageResult.Success(
                LibraryAvailabilityReport(
                    totalChecked = docs.size,
                    availableCount = availableCount,
                    unavailableCount = unavailableCount,
                    permissionRevokedCount = permissionRevokedCount,
                    transientErrorCount = transientErrorCount
                )
            )
        }

    override suspend fun removeFromLibrary(uri: DocumentUri): StorageResult<Unit> =
        withContext(dispatchers.io) {
            // Only removes the database index entry; never deletes the original file from storage.
            recentDocumentDao.deleteByUri(uri.value)
            operationRecorder.recordResult(
                operationType = OperationType.REMOVE_FROM_LIBRARY,
                sourceUri = uri,
                result = StorageResult.Success(Unit)
            )
        }
}

private const val LIBRARY_FOLDERS_SYNC_URI = "wathiq://library/authorized_folders"

private fun RecentDocumentEntity.toDomain(): ManagedDocument {
    val resolvedSource = runCatching { DocumentSourceType.valueOf(sourceType) }
        .getOrDefault(DocumentSourceType.SINGLE_FILE)
    return ManagedDocument(
        id = id.ifBlank { uri },
        uri = DocumentUri(uri),
        displayName = displayName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        addedAtEpochMs = addedAtEpochMs,
        lastModifiedEpochMs = lastModifiedEpochMs,
        isAvailable = isAvailable,
        isFavorite = isFavorite,
        lastOpenedAtEpochMs = lastOpenedAtEpochMs.takeIf { it > 0L },
        sourceType = resolvedSource,
        sourceFolderUri = sourceFolderUri?.let(::DocumentUri)
    )
}

private fun AuthorizedFolderEntity.toDomain(): AuthorizedFolder = AuthorizedFolder(
    uri = DocumentUri(uri),
    displayName = displayName,
    addedAtEpochMs = addedAtEpochMs,
    lastSyncedAtEpochMs = lastSyncedAtEpochMs
)

