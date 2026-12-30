package com.wathiq.pdfstudio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.wathiq.pdfstudio.core.database.entity.AuthorizedFolderEntity
import com.wathiq.pdfstudio.core.database.entity.OperationHistoryEntity
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentDocumentDao {
    @Query("SELECT * FROM recent_documents ORDER BY addedAtEpochMs DESC, lastOpenedAtEpochMs DESC")
    fun observeAllDocuments(): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents WHERE lastOpenedAtEpochMs > 0 ORDER BY lastOpenedAtEpochMs DESC")
    fun observeRecentDocuments(): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents WHERE isFavorite = 1 ORDER BY lastOpenedAtEpochMs DESC, addedAtEpochMs DESC")
    fun observeFavorites(): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents WHERE displayName LIKE '%' || :query || '%' ORDER BY lastOpenedAtEpochMs DESC, addedAtEpochMs DESC")
    fun searchByName(query: String): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents WHERE uri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): RecentDocumentEntity?

    @Query("SELECT * FROM recent_documents")
    suspend fun getAllDocumentsSnapshot(): List<RecentDocumentEntity>

    @Query("SELECT * FROM recent_documents WHERE sourceType = :sourceType AND sourceFolderUri = :folderUri")
    suspend fun getBySourceFolder(sourceType: String, folderUri: String): List<RecentDocumentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(document: RecentDocumentEntity)

    @Transaction
    suspend fun upsertPreservingMetadata(document: RecentDocumentEntity) {
        val existing = getByUri(document.uri)
        val merged = if (existing != null) {
            document.copy(
                id = existing.id.ifBlank { document.id },
                isFavorite = existing.isFavorite,
                addedAtEpochMs = if (existing.addedAtEpochMs > 0L) existing.addedAtEpochMs else document.addedAtEpochMs,
                lastOpenedAtEpochMs = maxOf(existing.lastOpenedAtEpochMs, document.lastOpenedAtEpochMs),
                pageCount = if (existing.pageCount > 0) existing.pageCount else document.pageCount
            )
        } else {
            document
        }
        upsert(merged)
    }

    @Query("UPDATE recent_documents SET isFavorite = :favorite WHERE uri = :uri")
    suspend fun setFavorite(uri: String, favorite: Boolean)

    @Query("UPDATE recent_documents SET lastOpenedAtEpochMs = :openedAtEpochMs, isAvailable = 1 WHERE uri = :uri")
    suspend fun markOpened(uri: String, openedAtEpochMs: Long)

    @Query("UPDATE recent_documents SET isAvailable = :isAvailable WHERE uri = :uri")
    suspend fun updateAvailability(uri: String, isAvailable: Boolean)

    @Query("UPDATE recent_documents SET isAvailable = :isAvailable WHERE uri IN (:uris)")
    suspend fun updateAvailabilityForUris(uris: List<String>, isAvailable: Boolean)

    @Query("UPDATE recent_documents SET isAvailable = :isAvailable WHERE sourceType = :sourceType AND sourceFolderUri = :folderUri")
    suspend fun updateAvailabilityBySourceFolder(sourceType: String, folderUri: String, isAvailable: Boolean)

    @Transaction
    suspend fun renameDocument(
        oldUri: String,
        newUri: String,
        newDisplayName: String,
        lastModifiedEpochMs: Long
    ) {
        val existing = getByUri(oldUri) ?: return
        if (oldUri == newUri) {
            upsert(
                existing.copy(
                    displayName = newDisplayName,
                    lastModifiedEpochMs = lastModifiedEpochMs
                )
            )
        } else {
            deleteByUri(oldUri)
            upsert(
                existing.copy(
                    uri = newUri,
                    displayName = newDisplayName,
                    lastModifiedEpochMs = lastModifiedEpochMs
                )
            )
        }
    }

    @Query("DELETE FROM recent_documents WHERE uri = :uri")
    suspend fun deleteByUri(uri: String)

    @Query("DELETE FROM recent_documents WHERE sourceType = :sourceType AND sourceFolderUri = :folderUri")
    suspend fun deleteBySourceFolder(sourceType: String, folderUri: String)
}

@Dao
interface AuthorizedFolderDao {
    @Query("SELECT * FROM authorized_folders ORDER BY addedAtEpochMs DESC")
    fun observeFolders(): Flow<List<AuthorizedFolderEntity>>

    @Query("SELECT * FROM authorized_folders WHERE uri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): AuthorizedFolderEntity?

    @Query("SELECT * FROM authorized_folders")
    suspend fun getAllFolders(): List<AuthorizedFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: AuthorizedFolderEntity)

    @Query("UPDATE authorized_folders SET lastSyncedAtEpochMs = :syncedAtEpochMs WHERE uri = :uri")
    suspend fun updateLastSynced(uri: String, syncedAtEpochMs: Long)

    @Query("DELETE FROM authorized_folders WHERE uri = :uri")
    suspend fun deleteByUri(uri: String)
}

@Dao
interface OperationHistoryDao {
    /**
     * Latest 100 entries matching the optional type/status filters
     * (null means all), newest first. One unified query serves the
     * unfiltered, single-filter and combined-filter cases.
     */
    @Query(
        "SELECT * FROM operation_history " +
            "WHERE (:operationType IS NULL OR operationType = :operationType) " +
            "AND (:status IS NULL OR status = :status) " +
            "ORDER BY createdAtEpochMs DESC, id DESC LIMIT 100"
    )
    fun observeFiltered(
        operationType: String?,
        status: String?
    ): Flow<List<OperationHistoryEntity>>

    @Query("SELECT * FROM operation_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): OperationHistoryEntity?

    @Query("SELECT COUNT(*) FROM operation_history")
    suspend fun count(): Int

    @Insert
    suspend fun insert(entry: OperationHistoryEntity)

    @Insert
    suspend fun insertAndReturnId(entry: OperationHistoryEntity): Long

    @Query("DELETE FROM operation_history WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM operation_history")
    suspend fun clearAll(): Int
}
