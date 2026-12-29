package com.wathiq.pdfstudio.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "recent_documents")
data class RecentDocumentEntity(
    @PrimaryKey val uri: String,
    val displayName: String,
    val sizeBytes: Long,
    val pageCount: Int,
    val lastOpenedAtEpochMs: Long,
    val isFavorite: Boolean = false
)

@Entity(tableName = "operation_history")
data class OperationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val operationType: String,
    val sourceUri: String,
    val outputUri: String?,
    val status: String,
    val createdAtEpochMs: Long
)
