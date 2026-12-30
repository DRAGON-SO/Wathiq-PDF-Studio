package com.wathiq.pdfstudio.core.storage.repository

import com.wathiq.pdfstudio.core.common.model.OperationHistoryEntry
import com.wathiq.pdfstudio.core.common.model.OperationStatus
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.common.preferences.DispatcherProvider
import com.wathiq.pdfstudio.core.database.dao.OperationHistoryDao
import com.wathiq.pdfstudio.core.database.entity.OperationHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

interface OperationHistoryRepository {
    fun observeHistory(): Flow<List<OperationHistoryEntry>>
    fun observeHistoryByType(operationType: OperationType): Flow<List<OperationHistoryEntry>>
    fun observeHistoryByStatus(status: OperationStatus): Flow<List<OperationHistoryEntry>>

    suspend fun recordOperation(
        operationType: OperationType,
        sourceUri: String,
        outputUri: String? = null,
        status: OperationStatus,
        createdAtEpochMs: Long = System.currentTimeMillis()
    ): StorageResult<Long>

    /**
     * Records an operation without throwing or failing the caller's primary flow
     * if the database write fails.
     */
    suspend fun recordSafely(
        operationType: OperationType,
        sourceUri: String,
        outputUri: String? = null,
        status: OperationStatus,
        createdAtEpochMs: Long = System.currentTimeMillis()
    )

    suspend fun deleteEntry(id: Long): StorageResult<Unit>
    suspend fun clearHistory(): StorageResult<Unit>
}

@Singleton
class DefaultOperationHistoryRepository @Inject constructor(
    private val operationHistoryDao: OperationHistoryDao,
    private val dispatchers: DispatcherProvider
) : OperationHistoryRepository {

    // Read failures propagate to the collector so the UI can show a real
    // Error state with retry instead of a misleading empty list. The
    // by-type/by-status flows below keep their previous behaviour until
    // the filtering step revisits them.
    override fun observeHistory(): Flow<List<OperationHistoryEntry>> =
        operationHistoryDao.observeHistory()
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override fun observeHistoryByType(operationType: OperationType): Flow<List<OperationHistoryEntry>> =
        operationHistoryDao.observeByType(operationType.storageValue)
            .map { entities -> entities.map { it.toDomain() } }
            .catch { throwable ->
                if (throwable is CancellationException) throw throwable
                emit(emptyList())
            }
            .flowOn(dispatchers.io)

    override fun observeHistoryByStatus(status: OperationStatus): Flow<List<OperationHistoryEntry>> =
        operationHistoryDao.observeByStatus(status.storageValue)
            .map { entities -> entities.map { it.toDomain() } }
            .catch { throwable ->
                if (throwable is CancellationException) throw throwable
                emit(emptyList())
            }
            .flowOn(dispatchers.io)

    override suspend fun recordOperation(
        operationType: OperationType,
        sourceUri: String,
        outputUri: String?,
        status: OperationStatus,
        createdAtEpochMs: Long
    ): StorageResult<Long> = withContext(dispatchers.io) {
        if (sourceUri.isBlank()) {
            return@withContext StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.INVALID_URI,
                    message = "Source URI cannot be blank for operation history"
                )
            )
        }

        try {
            val entity = OperationHistoryEntity(
                operationType = operationType.storageValue,
                sourceUri = sourceUri,
                outputUri = outputUri?.takeIf { it.isNotBlank() },
                status = status.storageValue,
                createdAtEpochMs = createdAtEpochMs
            )
            val insertedId = operationHistoryDao.insertAndReturnId(entity)
            StorageResult.Success(insertedId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.IO_ERROR,
                    message = t.message ?: "Failed to record operation history",
                    cause = t
                )
            )
        }
    }

    override suspend fun recordSafely(
        operationType: OperationType,
        sourceUri: String,
        outputUri: String?,
        status: OperationStatus,
        createdAtEpochMs: Long
    ) {
        recordOperation(
            operationType = operationType,
            sourceUri = sourceUri,
            outputUri = outputUri,
            status = status,
            createdAtEpochMs = createdAtEpochMs
        )
    }

    override suspend fun deleteEntry(id: Long): StorageResult<Unit> = withContext(dispatchers.io) {
        try {
            operationHistoryDao.deleteById(id)
            StorageResult.Success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.IO_ERROR,
                    message = t.message ?: "Failed to delete operation history entry",
                    cause = t
                )
            )
        }
    }

    override suspend fun clearHistory(): StorageResult<Unit> = withContext(dispatchers.io) {
        try {
            operationHistoryDao.clearAll()
            StorageResult.Success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.IO_ERROR,
                    message = t.message ?: "Failed to clear operation history",
                    cause = t
                )
            )
        }
    }
}

fun OperationHistoryEntity.toDomain(): OperationHistoryEntry = OperationHistoryEntry(
    id = id,
    operationType = OperationType.fromStorageValue(operationType),
    rawOperationType = operationType,
    sourceUri = sourceUri,
    outputUri = outputUri,
    status = OperationStatus.fromStorageValue(status),
    rawStatus = status,
    createdAtEpochMs = createdAtEpochMs
)

fun OperationHistoryEntry.toEntity(): OperationHistoryEntity = OperationHistoryEntity(
    id = id,
    operationType = if (operationType == OperationType.UNKNOWN && rawOperationType.isNotBlank()) {
        rawOperationType
    } else {
        operationType.storageValue
    },
    sourceUri = sourceUri,
    outputUri = outputUri?.takeIf { it.isNotBlank() },
    status = if (status == OperationStatus.UNKNOWN && rawStatus.isNotBlank()) {
        rawStatus
    } else {
        status.storageValue
    },
    createdAtEpochMs = createdAtEpochMs
)
