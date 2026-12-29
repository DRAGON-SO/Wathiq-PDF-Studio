package com.wathiq.pdfstudio.core.storage.repository

import com.wathiq.pdfstudio.core.common.model.DocumentSourceType
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.ManagedDocument
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.common.preferences.DispatcherProvider
import com.wathiq.pdfstudio.core.database.dao.AuthorizedFolderDao
import com.wathiq.pdfstudio.core.database.dao.RecentDocumentDao
import com.wathiq.pdfstudio.core.database.entity.AuthorizedFolderEntity
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import com.wathiq.pdfstudio.core.storage.uri.SafStorageGateway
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
    fun searchDocuments(query: String): Flow<List<ManagedDocument>>

    suspend fun importDocument(
        uri: DocumentUri,
        takePersistablePermission: Boolean = true
    ): StorageResult<ManagedDocument>

    suspend fun authorizeAndSyncFolder(folderUri: DocumentUri): StorageResult<List<ManagedDocument>>
    suspend fun syncAuthorizedFolders(): StorageResult<Int>

    suspend fun setFavorite(uri: DocumentUri, isFavorite: Boolean): StorageResult<Unit>
    suspend fun markAsOpened(uri: DocumentUri): StorageResult<Unit>
    suspend fun renameDocument(uri: DocumentUri, newName: String): StorageResult<ManagedDocument>
    suspend fun verifyDocumentAvailability(uri: DocumentUri): StorageResult<Boolean>
    suspend fun removeFromLibrary(uri: DocumentUri): StorageResult<Unit>
}

@Singleton
class DefaultDocumentRepository @Inject constructor(
    private val storageGateway: SafStorageGateway,
    private val recentDocumentDao: RecentDocumentDao,
    private val authorizedFolderDao: AuthorizedFolderDao,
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
        if (takePersistablePermission) {
            val permResult = storageGateway.takePersistablePermission(uri, writeAccess = true)
            if (permResult is StorageResult.Failure) {
                return@withContext permResult
            }
        }

        val metadata = when (val inspected = storageGateway.inspectDocument(uri)) {
            is StorageResult.Success -> inspected.data
            is StorageResult.Failure -> return@withContext inspected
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
        StorageResult.Success(saved.toDomain())
    }

    override suspend fun authorizeAndSyncFolder(
        folderUri: DocumentUri
    ): StorageResult<List<ManagedDocument>> = withContext(dispatchers.io) {
        val permResult = storageGateway.takePersistablePermission(folderUri, writeAccess = true)
        if (permResult is StorageResult.Failure) {
            return@withContext permResult
        }

        val folderMeta = when (val inspected = storageGateway.inspectFolder(folderUri)) {
            is StorageResult.Success -> inspected.data
            is StorageResult.Failure -> return@withContext inspected
        }

        val files = when (val listed = storageGateway.listFolderPdfDocuments(folderUri)) {
            is StorageResult.Success -> listed.data
            is StorageResult.Failure -> return@withContext listed
        }

        val now = System.currentTimeMillis()
        authorizedFolderDao.upsert(
            AuthorizedFolderEntity(
                uri = folderUri.value,
                displayName = folderMeta.displayName,
                addedAtEpochMs = now,
                lastSyncedAtEpochMs = now
            )
        )

        val imported = mutableListOf<ManagedDocument>()
        for (fileMeta in files) {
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
            imported.add((recentDocumentDao.getByUri(fileMeta.uri.value) ?: entity).toDomain())
        }

        StorageResult.Success(imported)
    }

    override suspend fun syncAuthorizedFolders(): StorageResult<Int> = withContext(dispatchers.io) {
        val folders = authorizedFolderDao.getAllFolders()
        var totalSynced = 0
        for (folder in folders) {
            val folderUri = DocumentUri(folder.uri)
            when (val listed = storageGateway.listFolderPdfDocuments(folderUri)) {
                is StorageResult.Success -> {
                    val now = System.currentTimeMillis()
                    for (fileMeta in listed.data) {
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
                            sourceFolderUri = folder.uri
                        )
                        recentDocumentDao.upsertPreservingMetadata(entity)
                        totalSynced++
                    }
                    authorizedFolderDao.updateLastSynced(folder.uri, now)
                }
                is StorageResult.Failure -> {
                    // Folder may have been deleted or permission revoked; keep existing records marked unavailable if needed
                }
            }
        }
        StorageResult.Success(totalSynced)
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
            if (!storageGateway.isUriAccessible(uri)) {
                recentDocumentDao.updateAvailability(uri.value, false)
                return@withContext StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.FILE_NOT_FOUND,
                        message = "Document is no longer accessible or was deleted externally"
                    )
                )
            }
            if (recentDocumentDao.getByUri(uri.value) == null) {
                val imported = importDocument(uri, takePersistablePermission = false)
                if (imported is StorageResult.Failure) {
                    return@withContext imported
                }
            }
            recentDocumentDao.markOpened(uri.value, System.currentTimeMillis())
            StorageResult.Success(Unit)
        }

    override suspend fun renameDocument(
        uri: DocumentUri,
        newName: String
    ): StorageResult<ManagedDocument> = withContext(dispatchers.io) {
        val existing = recentDocumentDao.getByUri(uri.value)
            ?: return@withContext StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.FILE_NOT_FOUND,
                    message = "Document not found in library"
                )
            )

        val renamed = when (val result = storageGateway.renameDocument(uri, newName)) {
            is StorageResult.Success -> result.data
            is StorageResult.Failure -> return@withContext result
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
        StorageResult.Success(updated.toDomain())
    }

    override suspend fun verifyDocumentAvailability(uri: DocumentUri): StorageResult<Boolean> =
        withContext(dispatchers.io) {
            val accessible = storageGateway.isUriAccessible(uri)
            recentDocumentDao.updateAvailability(uri.value, accessible)
            StorageResult.Success(accessible)
        }

    override suspend fun removeFromLibrary(uri: DocumentUri): StorageResult<Unit> =
        withContext(dispatchers.io) {
            // Only removes the database index entry; never deletes the original file from storage.
            recentDocumentDao.deleteByUri(uri.value)
            StorageResult.Success(Unit)
        }
}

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
