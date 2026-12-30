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
import kotlinx.coroutines.test.advanceUntilIdle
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
    fun `search matches partial file name case-insensitively and trims spaces`() = runTest(testDispatcher) {
        repository.recordOperation(
            OperationType.IMPORT_DOCUMENT,
            "content://provider/document/primary%3ADownload%2FAnnual%20Report.PDF",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 1L
        )
        repository.recordOperation(
            OperationType.IMPORT_DOCUMENT,
            "content://provider/document/primary%3ADownload%2Finvoice.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 2L
        )

        repository.observeHistory(searchQuery = "  annual rep  ").test {
            val items = awaitItem()
            assertEquals(1, items.size)
            assertTrue(items.single().sourceUri.contains("Annual"))
            cancelAndIgnoreRemainingEvents()
        }
        // Folder segment alone must not match: search is by file name.
        repository.observeHistory(searchQuery = "Download").test {
            assertTrue(awaitItem().isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `search combines with type and status and blank search adds no condition`() = runTest(testDispatcher) {
        repository.recordOperation(OperationType.SHARE_DOCUMENT, "content://docs/report.pdf", status = OperationStatus.SUCCESS, createdAtEpochMs = 1L)
        repository.recordOperation(OperationType.SHARE_DOCUMENT, "content://docs/report.pdf", status = OperationStatus.FAILURE, createdAtEpochMs = 2L)
        repository.recordOperation(OperationType.IMPORT_DOCUMENT, "content://docs/report.pdf", status = OperationStatus.SUCCESS, createdAtEpochMs = 3L)
        repository.recordOperation(OperationType.SHARE_DOCUMENT, "content://docs/other.pdf", status = OperationStatus.SUCCESS, createdAtEpochMs = 4L)

        repository.observeHistory(
            operationType = OperationType.SHARE_DOCUMENT,
            status = OperationStatus.SUCCESS,
            searchQuery = "report"
        ).test {
            val items = awaitItem()
            assertEquals(1, items.size)
            assertEquals(1L, items.single().createdAtEpochMs)
            cancelAndIgnoreRemainingEvents()
        }
        repository.observeHistory(searchQuery = "   ").test {
            assertEquals(4, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }
        repository.observeHistory(searchQuery = "missing").test {
            assertTrue(awaitItem().isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `search returns latest 100 matches after all conditions`() = runTest(testDispatcher) {
        for (i in 1..120) {
            repository.recordOperation(
                OperationType.SHARE_DOCUMENT,
                "content://docs/report_$i.pdf",
                status = OperationStatus.SUCCESS,
                createdAtEpochMs = i * 10L
            )
            if (i <= 30) {
                repository.recordOperation(
                    OperationType.SHARE_DOCUMENT,
                    "content://docs/other_$i.pdf",
                    status = OperationStatus.SUCCESS,
                    createdAtEpochMs = i * 10L + 5L
                )
            }
        }

        repository.observeHistory(
            operationType = OperationType.SHARE_DOCUMENT,
            status = OperationStatus.SUCCESS,
            searchQuery = "report_"
        ).test {
            val items = awaitItem()
            assertEquals(100, items.size)
            assertTrue(items.all { it.sourceUri.contains("report_") })
            assertEquals("content://docs/report_120.pdf", items.first().sourceUri)
            assertEquals("content://docs/report_21.pdf", items.last().sourceUri)
            // Paged scan: more than one page fetched, no duplicates, and
            // it stopped before reading all 150 filtered rows.
            assertTrue(fakeDao.pageCalls > 1)
            assertTrue(fakeDao.pageRowsFetched < 150)
            assertEquals(100, items.map { it.id }.distinct().size)
            assertEquals(
                items.map { it.createdAtEpochMs }.sortedDescending(),
                items.map { it.createdAtEpochMs }
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `search finds arabic name with encoded spaces and output name only`() = runTest(testDispatcher) {
        repository.recordOperation(
            OperationType.IMPORT_DOCUMENT,
            "content://provider/document/primary%3ADownload%2F" +
                "%D8%AA%D9%82%D8%B1%D9%8A%D8%B1%20%D8%B3%D9%86%D9%88%D9%8A.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 1L
        )
        repository.recordOperation(
            OperationType.RENAME_DOCUMENT,
            "content://docs/old name.pdf",
            outputUri = "content://docs/new name.pdf",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 2L
        )
        repository.recordOperation(
            OperationType.SHARE_DOCUMENT,
            "content://provider/document/12345",
            status = OperationStatus.SUCCESS,
            createdAtEpochMs = 3L
        )

        repository.observeHistory(searchQuery = "تقرير سن").test {
            val items = awaitItem()
            assertEquals(1, items.size)
            assertEquals("تقرير سنوي.pdf", items.single().displayName)
            cancelAndIgnoreRemainingEvents()
        }
        // Displayed name is the searchable name: new name matches, the
        // pre-rename name and opaque provider ids do not.
        repository.observeHistory(searchQuery = "new name").test {
            assertEquals(1, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }
        repository.observeHistory(searchQuery = "old name").test {
            assertTrue(awaitItem().isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
        repository.observeHistory(searchQuery = "12345").test {
            assertTrue(awaitItem().isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `paged search loses and repeats nothing across pages with equal timestamps`() = runTest(testDispatcher) {
        // 150 matches sharing only 3 timestamps: the id tie-breaker in
        // the keyset cursor must page through them exactly once.
        for (i in 1..150) {
            repository.recordOperation(
                OperationType.SHARE_DOCUMENT,
                "content://docs/report_$i.pdf",
                status = OperationStatus.SUCCESS,
                createdAtEpochMs = (i % 3) * 1000L
            )
        }
        repository.observeHistory(searchQuery = "report_").test {
            val items = awaitItem()
            assertEquals(100, items.size)
            assertEquals(100, items.map { it.id }.distinct().size)
            val expectedOrder = items.sortedWith(
                compareByDescending<OperationHistoryEntry> { it.createdAtEpochMs }
                    .thenByDescending { it.id }
            )
            assertEquals(expectedOrder.map { it.id }, items.map { it.id })
            assertTrue(fakeDao.pageCalls > 1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `repeated version signal does not rescan but real insert delete and clear do`() = runTest(testDispatcher) {
        val firstId = (repository.recordOperation(
            OperationType.SHARE_DOCUMENT, "content://docs/report.pdf",
            status = OperationStatus.SUCCESS, createdAtEpochMs = 1L
        ) as StorageResult.Success).data

        repository.observeHistory(
            operationType = OperationType.SHARE_DOCUMENT,
            searchQuery = "report"
        ).test {
            assertEquals(1, awaitItem().size)
            val pageCallsAfterFirstScan = fakeDao.pageCalls

            // A write outside the active type filter leaves the version
            // value unchanged; Room would still re-emit the same signal,
            // and that repeat must not rescan the search pages.
            repository.recordOperation(
                OperationType.IMPORT_DOCUMENT, "content://docs/report_import.pdf",
                status = OperationStatus.SUCCESS, createdAtEpochMs = 2L
            )
            advanceUntilIdle()
            expectNoEvents()
            assertEquals(pageCallsAfterFirstScan, fakeDao.pageCalls)

            // A matching insert changes the version and restarts search.
            repository.recordOperation(
                OperationType.SHARE_DOCUMENT, "content://docs/report_new.pdf",
                status = OperationStatus.SUCCESS, createdAtEpochMs = 3L
            )
            assertEquals(2, awaitItem().size)
            assertTrue(fakeDao.pageCalls > pageCallsAfterFirstScan)

            // Deleting a matching row restarts search too.
            repository.deleteEntry(firstId)
            val afterDelete = awaitItem()
            assertEquals(1, afterDelete.size)
            assertEquals("content://docs/report_new.pdf", afterDelete.single().sourceUri)

            // Clearing the history restarts search with no results.
            repository.clearHistory()
            assertTrue(awaitItem().isEmpty())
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
        repository.observeHistory(searchQuery = "report").test {
            assertTrue(awaitError() is IllegalStateException)
        }
    }

    @Test
    fun `getEntryById returns entry missing as null and read failure as Failure`() =
        runTest(testDispatcher) {
            val id = (repository.recordOperation(
                OperationType.RENAME_DOCUMENT, "content://docs/old.pdf",
                outputUri = "content://docs/new.pdf",
                status = OperationStatus.FAILURE, createdAtEpochMs = 42L
            ) as StorageResult.Success).data

            val found = repository.getEntryById(id)
            assertTrue(found is StorageResult.Success)
            val entry = (found as StorageResult.Success).data
            assertEquals(id, entry?.id)
            assertEquals(OperationStatus.FAILURE, entry?.status)
            assertEquals("content://docs/new.pdf", entry?.outputUri)

            val missing = repository.getEntryById(999L)
            assertTrue(missing is StorageResult.Success)
            assertNull((missing as StorageResult.Success).data)

            fakeDao.throwOnRead = true
            val failed = repository.getEntryById(id)
            assertTrue(failed is StorageResult.Failure)
            assertEquals(
                StorageErrorCode.IO_ERROR,
                (failed as StorageResult.Failure).error.code
            )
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
        var pageCalls: Int = 0
        var pageRowsFetched: Int = 0

        private fun filteredSorted(
            operationType: String?,
            status: String?
        ): List<OperationHistoryEntity> = entries.value.filter {
            (operationType == null || it.operationType == operationType) &&
                (status == null || it.status == status)
        }.sortedWith(
            compareByDescending<OperationHistoryEntity> { it.createdAtEpochMs }
                .thenByDescending { it.id }
        )

        override fun observeFiltered(
            operationType: String?,
            status: String?,
            limit: Int
        ): Flow<List<OperationHistoryEntity>> =
            entries.map {
                if (throwOnRead) error("Simulated DB read error")
                val sorted = filteredSorted(operationType, status)
                if (limit < 0) sorted else sorted.take(limit)
            }

        override fun observeFilteredVersion(
            operationType: String?,
            status: String?
        ): Flow<String> = entries.map {
            if (throwOnRead) error("Simulated DB read error")
            val filtered = filteredSorted(operationType, status)
            "${filtered.size}:${filtered.maxOfOrNull { e -> e.id } ?: 0L}"
        }

        override suspend fun getFilteredPage(
            operationType: String?,
            status: String?,
            afterCreatedAtEpochMs: Long?,
            afterId: Long?,
            pageSize: Int
        ): List<OperationHistoryEntity> {
            if (throwOnRead) error("Simulated DB read error")
            pageCalls++
            // Same keyset semantics as the DAO SQL: strictly after the
            // (createdAtEpochMs, id) cursor in newest-first order.
            val page = filteredSorted(operationType, status).filter {
                afterCreatedAtEpochMs == null ||
                    it.createdAtEpochMs < afterCreatedAtEpochMs ||
                    (it.createdAtEpochMs == afterCreatedAtEpochMs &&
                        it.id < (afterId ?: Long.MAX_VALUE))
            }.take(pageSize)
            pageRowsFetched += page.size
            return page
        }

        override suspend fun getById(id: Long): OperationHistoryEntity? {
            if (throwOnRead) error("Simulated DB read error")
            return entries.value.firstOrNull { it.id == id }
        }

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
