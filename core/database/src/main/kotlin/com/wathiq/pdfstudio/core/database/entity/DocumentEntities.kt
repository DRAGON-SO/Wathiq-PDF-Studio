package com.wathiq.pdfstudio.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "recent_documents")
data class RecentDocumentEntity(
    @PrimaryKey val uri: String,
    val displayName: String,
    val sizeBytes: Long,
    val pageCount: Int = 0,
    val lastOpenedAtEpochMs: Long = 0L,
    val isFavorite: Boolean = false,
    val id: String = "",
    val mimeType: String = "application/pdf",
    val addedAtEpochMs: Long = 0L,
    val lastModifiedEpochMs: Long = 0L,
    val isAvailable: Boolean = true,
    val sourceType: String = "SINGLE_FILE",
    val sourceFolderUri: String? = null
)

@Entity(tableName = "authorized_folders")
data class AuthorizedFolderEntity(
    @PrimaryKey val uri: String,
    val displayName: String,
    val addedAtEpochMs: Long,
    val lastSyncedAtEpochMs: Long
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
