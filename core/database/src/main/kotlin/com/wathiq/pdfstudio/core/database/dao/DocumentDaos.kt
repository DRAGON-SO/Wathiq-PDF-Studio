package com.wathiq.pdfstudio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.wathiq.pdfstudio.core.database.entity.OperationHistoryEntity
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentDocumentDao {
    @Query("SELECT * FROM recent_documents ORDER BY lastOpenedAtEpochMs DESC")
    fun observeRecentDocuments(): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents WHERE isFavorite = 1 ORDER BY lastOpenedAtEpochMs DESC")
    fun observeFavorites(): Flow<List<RecentDocumentEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(document: RecentDocumentEntity)

    @Query("UPDATE recent_documents SET isFavorite = :favorite WHERE uri = :uri")
    suspend fun setFavorite(uri: String, favorite: Boolean)
}

@Dao
interface OperationHistoryDao {
    @Query("SELECT * FROM operation_history ORDER BY createdAtEpochMs DESC LIMIT 100")
    fun observeHistory(): Flow<List<OperationHistoryEntity>>

    @Insert
    suspend fun insert(entry: OperationHistoryEntity)
}
