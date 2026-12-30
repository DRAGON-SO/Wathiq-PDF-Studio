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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

interface OperationHistoryRepository {
    /**
     * Latest 100 entries matching the optional type/status filters
     * (null means all) and the optional file-name [searchQuery], newest
     * first. The query is trimmed; a blank query adds no text condition.
     * Matching is a case-insensitive partial match against the entry's
     * displayed name (safely extracted from the stored URIs, because the
     * schema has no file-name column), so search never matches a name
     * the user cannot see. All conditions apply before the 100-result
     * limit. Read failures propagate to the collector; they are never
     * converted to an empty list.
     */
    fun observeHistory(
        operationType: OperationType? = null,
        status: OperationStatus? = null,
        searchQuery: String = ""
    ): Flow<List<OperationHistoryEntry>>

    /** One entry by id, or Success(null) when it no longer exists. */
    suspend fun getEntryById(id: Long): StorageResult<OperationHistoryEntry?>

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

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeHistory(
        operationType: OperationType?,
        status: OperationStatus?,
        searchQuery: String
    ): Flow<List<OperationHistoryEntry>> {
        val normalizedQuery = searchQuery.trim()
        if (normalizedQuery.isEmpty()) {
            // Plain browsing: the DAO applies LIMIT 100 directly.
            return operationHistoryDao.observeFiltered(
                operationType?.storageValue,
                status?.storageValue,
                HISTORY_LIMIT
            ).map { entities -> entities.map { it.toDomain() } }
                .flowOn(dispatchers.io)
        }
        // Text search cannot run in SQL (no stored file name), so scan
        // type/status matches in bounded keyset pages and stop as soon
        // as 100 name matches are collected, instead of loading every
        // filtered row into memory. The version flow is only an
        // invalidation signal (count/newest-id of the filtered rows):
        // when it changes, flatMapLatest cancels the previous scan and
        // restarts paging from the newest row, so results never mix
        // pages from before and after a table change. Room re-emits
        // the signal on any table invalidation even when its value is
        // unchanged (e.g. a write outside the active filters), so
        // distinctUntilChanged drops those repeats instead of
        // rescanning every page; a real insert/delete/clear of
        // filtered rows always changes the value and still restarts.
        return operationHistoryDao.observeFilteredVersion(
            operationType?.storageValue,
            status?.storageValue
        ).distinctUntilChanged().flatMapLatest {
            flow { emit(searchLatestMatches(operationType, status, normalizedQuery)) }
        }.flowOn(dispatchers.io)
    }

    private suspend fun searchLatestMatches(
        operationType: OperationType?,
        status: OperationStatus?,
        normalizedQuery: String
    ): List<OperationHistoryEntry> {
        val matches = ArrayList<OperationHistoryEntry>(HISTORY_LIMIT)
        var afterCreatedAtEpochMs: Long? = null
        var afterId: Long? = null
        while (matches.size < HISTORY_LIMIT) {
            val page = operationHistoryDao.getFilteredPage(
                operationType = operationType?.storageValue,
                status = status?.storageValue,
                afterCreatedAtEpochMs = afterCreatedAtEpochMs,
                afterId = afterId,
                pageSize = SEARCH_PAGE_SIZE
            )
            if (page.isEmpty()) break
            for (entity in page) {
                val entry = entity.toDomain()
                if (entry.displayName?.contains(normalizedQuery, ignoreCase = true) == true) {
                    matches += entry
                    if (matches.size == HISTORY_LIMIT) break
                }
            }
            if (page.size < SEARCH_PAGE_SIZE) break
            val last = page.last()
            afterCreatedAtEpochMs = last.createdAtEpochMs
            afterId = last.id
        }
        return matches
    }

    private companion object {
        const val HISTORY_LIMIT = 100
        const val SEARCH_PAGE_SIZE = 64
    }

    override suspend fun getEntryById(id: Long): StorageResult<OperationHistoryEntry?> =
        withContext(dispatchers.io) {
            try {
                StorageResult.Success(operationHistoryDao.getById(id)?.toDomain())
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.IO_ERROR,
                        message = "Failed to load operation history entry",
                        cause = t
                    )
                )
            }
        }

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
