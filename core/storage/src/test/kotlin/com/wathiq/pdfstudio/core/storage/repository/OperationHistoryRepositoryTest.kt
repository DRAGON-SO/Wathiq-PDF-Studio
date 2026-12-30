package com.wathiq.pdfstudio.core.storage.repository

import app.cash.turbine.test
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.OperationHistoryEntry
import com.wathiq.pdfstudio.core.common.model.OperationStatus
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.common.preferences.DispatcherProvider
import com.wathiq.pdfstudio.core.database.dao.OperationHistoryDao
import com.wathiq.pdfstudio.core.database.entity.OperationHistoryEntity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OperationHistoryRepositoryTest {

    private lateinit var fakeDao: FakeOperationHistoryDao
    private lateinit var repository: DefaultOperationHistoryRepository
    private lateinit var recorder: DocumentOperationRecorder
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        fakeDao = FakeOperationHistoryDao()
        val dispatchers = object : DispatcherProvider {
            override val main: CoroutineDispatcher = testDispatcher
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
        }
        repository = DefaultOperationHistoryRepository(
            operationHistoryDao = fakeDao,
            dispatchers = dispatchers
        )
        recorder = DocumentOperationRecorder(repository)
    }

    @Test
    fun `recordOperation inserts entry and observeHistory emits newest first up to 100`() = runTest(testDispatcher) {
        repository.recordOperation(
            operationType = OperationType.IMPORT_DOCUMENT,
            sourceUri = "content://docs/first.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 1000L
        )
        repository.recordOperation(
            operationType = OperationType.RENAME_DOCUMENT,
            sourceUri = "content://docs/first.pdf",
            outputUri = "content://docs/renamed.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 2000L
        )

        repository.observeHistory().test {
            val items = awaitItem()
            assertEquals(2, items.size)
            assertEquals(OperationType.RENAME_DOCUMENT, items[0].operationType)
            assertEquals("content://docs/renamed.pdf", items[0].outputUri)
            assertEquals(OperationType.IMPORT_DOCUMENT, items[1].operationType)
            assertNull(items[1].outputUri)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `observeHistory filters by type status and both combined`() = runTest(testDispatcher) {
        repository.recordOperation(OperationType.IMPORT_DOCUMENT, "content://docs/1.pdf", status = OperationStatus.SUCCESS, createdAtEpochMs = 1L)
        repository.recordOperation(OperationType.SHARE_DOCUMENT, "content://docs/1.pdf", status = OperationStatus.FAILURE, createdAtEpochMs = 2L)
        repository.recordOperation(OperationType.IMPORT_DOCUMENT, "content://docs/2.pdf", status = OperationStatus.FAILURE, createdAtEpochMs = 3L)

        repository.observeHistory(operationType = OperationType.IMPORT_DOCUMENT).test {
            val imports = awaitItem()
            assertEquals(2, imports.size)
            assertTrue(imports.all { it.operationType == OperationType.IMPORT_DOCUMENT })
            cancelAndIgnoreRemainingEvents()
        }

        repository.observeHistory(status = OperationStatus.FAILURE).test {
            val failures = awaitItem()
            assertEquals(2, failures.size)
            assertTrue(failures.all { it.status == OperationStatus.FAILURE })
            cancelAndIgnoreRemainingEvents()
        }

        repository.observeHistory(
            operationType = OperationType.IMPORT_DOCUMENT,
            status = OperationStatus.FAILURE
        ).test {
            val combined = awaitItem()
            assertEquals(1, combined.size)
            assertEquals(OperationType.IMPORT_DOCUMENT, combined.single().operationType)
            assertEquals(OperationStatus.FAILURE, combined.single().status)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `read errors propagate instead of becoming empty lists`() = runTest(testDispatcher) {
        fakeDao.throwOnRead = true

        repository.observeHistory(operationType = OperationType.IMPORT_DOCUMENT).test {
            assertTrue(awaitError() is IllegalStateException)
        }
        repository.observeHistory(status = OperationStatus.FAILURE).test {
            assertTrue(awaitError() is IllegalStateException)
        }
        repository.observeHistory(
            operationType = OperationType.IMPORT_DOCUMENT,
            status = OperationStatus.FAILURE
        ).test {
            assertTrue(awaitError() is IllegalStateException)
        }
    }

    @Test
    fun `deleteEntry and clearHistory remove records cleanly`() = runTest(testDispatcher) {
        val id1 = (repository.recordOperation(OperationType.IMPORT_DOCUMENT, "content://docs/1.pdf", status = OperationStatus.SUCCESS, createdAtEpochMs = 10L) as StorageResult.Success).data
        repository.recordOperation(OperationType.SHARE_DOCUMENT, "content://docs/2.pdf", status = OperationStatus.SUCCESS, createdAtEpochMs = 20L)

        val deleteResult = repository.deleteEntry(id1)
        assertTrue(deleteResult is StorageResult.Success)
        assertEquals(1, fakeDao.count())

        val clearResult = repository.clearHistory()
        assertTrue(clearResult is StorageResult.Success)
        assertEquals(0, fakeDao.count())
    }

    @Test
    fun `database errors never crash recordSafely or recorder and return Failure on explicit calls`() = runTest(testDispatcher) {
        fakeDao.throwOnWrite = true

        // recordOperation returns StorageResult.Failure instead of throwing
        val writeResult = repository.recordOperation(
            operationType = OperationType.IMPORT_DOCUMENT,
            sourceUri = "content://docs/1.pdf",
            status = OperationStatus.SUCCESS
        )
        assertTrue(writeResult is StorageResult.Failure)
        assertEquals(StorageErrorCode.IO_ERROR, (writeResult as StorageResult.Failure).error.code)

        // recordSafely does not throw
        repository.recordSafely(
            operationType = OperationType.IMPORT_DOCUMENT,
            sourceUri = "content://docs/1.pdf",
            status = OperationStatus.SUCCESS
        )

        // DocumentOperationRecorder returns original result unchanged even when DB fails
        val primarySuccess = StorageResult.Success("ok")
        val returnedSuccess = recorder.recordResult(
            operationType = OperationType.IMPORT_DOCUMENT,
            sourceUri = DocumentUri("content://docs/1.pdf"),
            result = primarySuccess
        )
        assertEquals(primarySuccess, returnedSuccess)

        val primaryFailure = StorageResult.Failure(
            StorageError(StorageErrorCode.PERMISSION_REVOKED, "revoked")
        )
        val returnedFailure = recorder.recordResult(
            operationType = OperationType.SHARE_DOCUMENT,
            sourceUri = DocumentUri("content://docs/1.pdf"),
            result = primaryFailure
        )
        assertEquals(primaryFailure, returnedFailure)
    }

    @Test
    fun `entity to domain and back preserves known and unknown values`() {
        val unknownEntity = OperationHistoryEntity(
            id = 42L,
            operationType = "FUTURE_OP",
            sourceUri = "content://docs/x.pdf",
            outputUri = null,
            status = "FUTURE_STATUS",
            createdAtEpochMs = 999L
        )
        val domain = unknownEntity.toDomain()
        assertEquals(OperationType.UNKNOWN, domain.operationType)
        assertEquals("FUTURE_OP", domain.rawOperationType)
        assertEquals(OperationStatus.UNKNOWN, domain.status)
        assertEquals("FUTURE_STATUS", domain.rawStatus)

        val roundTrip = domain.toEntity()
        assertEquals(unknownEntity, roundTrip)

        val knownDomain = OperationHistoryEntry(
            id = 7L,
            operationType = OperationType.MERGE,
            sourceUri = "content://docs/a.pdf",
            outputUri = "content://docs/merged.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 12345L
        )
        val knownEntity = knownDomain.toEntity()
        assertEquals("MERGE", knownEntity.operationType)
        assertEquals("SUCCESS", knownEntity.status)
        assertEquals("content://docs/merged.pdf", knownEntity.outputUri)
    }

    private class FakeOperationHistoryDao : OperationHistoryDao {
        private val entries = MutableStateFlow<List<OperationHistoryEntity>>(emptyList())
        private var nextId = 1L
        var throwOnWrite: Boolean = false
        var throwOnRead: Boolean = false

        override fun observeFiltered(
            operationType: String?,
            status: String?
        ): Flow<List<OperationHistoryEntity>> =
            entries.map { list ->
                if (throwOnRead) error("Simulated DB read error")
                list.filter {
                    (operationType == null || it.operationType == operationType) &&
                        (status == null || it.status == status)
                }.sortedWith(
                    compareByDescending<OperationHistoryEntity> { it.createdAtEpochMs }
                        .thenByDescending { it.id }
                ).take(100)
            }

        override suspend fun getById(id: Long): OperationHistoryEntity? =
            entries.value.firstOrNull { it.id == id }

        override suspend fun count(): Int = entries.value.size

        override suspend fun insert(entry: OperationHistoryEntity) {
            insertAndReturnId(entry)
        }

        override suspend fun insertAndReturnId(entry: OperationHistoryEntity): Long {
            if (throwOnWrite) error("Simulated DB write error")
            val assignedId = if (entry.id == 0L) nextId++ else entry.id
            entries.value = entries.value + entry.copy(id = assignedId)
            return assignedId
        }

        override suspend fun deleteById(id: Long): Int {
            if (throwOnWrite) error("Simulated DB delete error")
            val before = entries.value.size
            entries.value = entries.value.filterNot { it.id == id }
            return before - entries.value.size
        }

        override suspend fun clearAll(): Int {
            if (throwOnWrite) error("Simulated DB clear error")
            val count = entries.value.size
            entries.value = emptyList()
            return count
        }
    }
}
