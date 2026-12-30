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
     * Entries matching the optional type/status filters (null means all),
     * newest first. One unified query serves the unfiltered, single-filter
     * and combined-filter cases. Plain browsing passes limit 100. Text
     * search uses [getFilteredPage] instead, because the schema stores no
     * file name to match in SQL.
     */
    @Query(
        "SELECT * FROM operation_history " +
            "WHERE (:operationType IS NULL OR operationType = :operationType) " +
            "AND (:status IS NULL OR status = :status) " +
            "ORDER BY createdAtEpochMs DESC, id DESC LIMIT :limit"
    )
    fun observeFiltered(
        operationType: String?,
        status: String?,
        limit: Int
    ): Flow<List<OperationHistoryEntity>>

    /**
     * One keyset page of type/status matches, newest first, strictly
     * after the ([afterCreatedAtEpochMs], [afterId]) cursor (null cursor
     * means the first page). The cursor is the last row of the previous
     * page in the same (createdAtEpochMs DESC, id DESC) order, so pages
     * neither repeat nor skip rows, including rows sharing a timestamp.
     * Used by text search, which stops paging once it has 100 name
     * matches instead of loading every filtered row into memory.
     */
    @Query(
        "SELECT * FROM operation_history " +
            "WHERE (:operationType IS NULL OR operationType = :operationType) " +
            "AND (:status IS NULL OR status = :status) " +
            "AND (:afterCreatedAtEpochMs IS NULL " +
            "OR createdAtEpochMs < :afterCreatedAtEpochMs " +
            "OR (createdAtEpochMs = :afterCreatedAtEpochMs AND id < :afterId)) " +
            "ORDER BY createdAtEpochMs DESC, id DESC LIMIT :pageSize"
    )
    suspend fun getFilteredPage(
        operationType: String?,
        status: String?,
        afterCreatedAtEpochMs: Long?,
        afterId: Long?,
        pageSize: Int
    ): List<OperationHistoryEntity>

    /**
     * Version signal for the filtered history: row count and newest id.
     * It changes on every insert, delete and clear affecting the filter,
     * so text search can restart its paged scan when the table changes
     * without observing every row. History rows are never updated in
     * place, so count/max-id covers every mutation the app performs.
     */
    @Query(
        "SELECT COUNT(*) || ':' || COALESCE(MAX(id), 0) FROM operation_history " +
            "WHERE (:operationType IS NULL OR operationType = :operationType) " +
            "AND (:status IS NULL OR status = :status)"
    )
    fun observeFilteredVersion(
        operationType: String?,
        status: String?
    ): Flow<String>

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
