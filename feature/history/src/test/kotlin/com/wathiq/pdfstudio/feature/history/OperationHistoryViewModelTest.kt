package com.wathiq.pdfstudio.feature.history

import com.wathiq.pdfstudio.core.common.model.OperationHistoryEntry
import com.wathiq.pdfstudio.core.common.model.OperationStatus
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.storage.repository.OperationHistoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OperationHistoryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `content state exposes entries with safely derived display names`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(
                MutableStateFlow(
                    listOf(
                        entry(
                            id = 2,
                            sourceUri = "content://com.android.externalstorage.documents/" +
                                "document/primary%3ADownload%2Freport.pdf"
                        ),
                        entry(
                            id = 1,
                            type = OperationType.SYNC_FOLDERS,
                            sourceUri = "wathiq://library/authorized_folders"
                        )
                    )
                )
            )
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state is OperationHistoryUiState.Content)
            val items = (state as OperationHistoryUiState.Content).items
            assertEquals(2, items.size)
            assertEquals("report.pdf", items[0].displayName)
            assertNull(items[1].displayName)
        }

    @Test
    fun `empty history shows Empty state`() = runTest(testDispatcher) {
        val repository = FakeOperationHistoryRepository(MutableStateFlow(emptyList()))
        val viewModel = OperationHistoryViewModel(repository)
        advanceUntilIdle()

        assertEquals(OperationHistoryUiState.Empty, viewModel.uiState.value)
    }

    @Test
    fun `read failure shows Error and retry recovers`() = runTest(testDispatcher) {
        val repository = FakeOperationHistoryRepository(
            flow { throw IllegalStateException("database unavailable") }
        )
        val viewModel = OperationHistoryViewModel(repository)
        advanceUntilIdle()
        assertEquals(OperationHistoryUiState.Error, viewModel.uiState.value)

        repository.replaceWith(MutableStateFlow(listOf(entry(id = 1))))
        viewModel.retry()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is OperationHistoryUiState.Content)
        assertEquals(1, (state as OperationHistoryUiState.Content).items.size)
    }

    @Test
    fun `filter by type then status combined then clear restores all`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))

            viewModel.selectType(OperationType.IMPORT_DOCUMENT)
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L), contentIds(viewModel))

            viewModel.selectStatus(OperationStatus.FAILURE)
            advanceUntilIdle()
            assertEquals(listOf(2L), contentIds(viewModel))
            assertEquals(
                OperationHistoryFilter(OperationType.IMPORT_DOCUMENT, OperationStatus.FAILURE),
                viewModel.filter.value
            )

            viewModel.clearFilters()
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
            assertEquals(OperationHistoryFilter(), viewModel.filter.value)
        }

    @Test
    fun `filter by status alone and no matching results shows NoResults`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.selectStatus(OperationStatus.FAILURE)
            advanceUntilIdle()
            assertEquals(listOf(2L, 3L), contentIds(viewModel))

            viewModel.selectType(OperationType.OPEN_DOCUMENT)
            advanceUntilIdle()
            assertEquals(OperationHistoryUiState.NoResults, viewModel.uiState.value)

            viewModel.clearFilters()
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
        }

    @Test
    fun `filtered read failure shows Error and retry keeps filter`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(
                flow { throw IllegalStateException("database unavailable") }
            )
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            assertEquals(OperationHistoryUiState.Error, viewModel.uiState.value)

            viewModel.selectType(OperationType.IMPORT_DOCUMENT)
            advanceUntilIdle()
            assertEquals(OperationHistoryUiState.Error, viewModel.uiState.value)

            repository.replaceWith(MutableStateFlow(sampleEntries()))
            viewModel.retry()
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L), contentIds(viewModel))
            assertEquals(OperationType.IMPORT_DOCUMENT, viewModel.filter.value.type)
        }

    @Test
    fun `display name extraction rejects synthetic and unsafe values`() {
        assertNull(extractDisplayName(null))
        assertNull(extractDisplayName(""))
        assertNull(extractDisplayName("wathiq://library/authorized_folders"))
        assertEquals(
            "my file.pdf",
            extractDisplayName("content://provider/document/primary%3AMy%20Docs%2Fmy%20file.pdf")
        )
    }

    private fun entry(
        id: Long,
        type: OperationType = OperationType.IMPORT_DOCUMENT,
        status: OperationStatus = OperationStatus.SUCCESS,
        sourceUri: String = "content://provider/document/primary%3Afile.pdf"
    ): OperationHistoryEntry = OperationHistoryEntry(
        id = id,
        operationType = type,
        sourceUri = sourceUri,
        status = status,
        createdAtEpochMs = 1_700_000_000_000L
    )

    private fun sampleEntries() = listOf(
        entry(id = 1, type = OperationType.IMPORT_DOCUMENT, status = OperationStatus.SUCCESS),
        entry(id = 2, type = OperationType.IMPORT_DOCUMENT, status = OperationStatus.FAILURE),
        entry(id = 3, type = OperationType.SHARE_DOCUMENT, status = OperationStatus.FAILURE),
        entry(id = 4, type = OperationType.SYNC_FOLDERS, status = OperationStatus.IN_PROGRESS)
    )

    private fun contentIds(viewModel: OperationHistoryViewModel): List<Long> {
        val state = viewModel.uiState.value
        assertTrue(state is OperationHistoryUiState.Content)
        return (state as OperationHistoryUiState.Content).items.map { it.id }
    }

    private class FakeOperationHistoryRepository(
        initial: Flow<List<OperationHistoryEntry>>
    ) : OperationHistoryRepository {

        private var history: Flow<List<OperationHistoryEntry>> = initial

        fun replaceWith(flow: Flow<List<OperationHistoryEntry>>) {
            history = flow
        }

        override fun observeHistory(
            operationType: OperationType?,
            status: OperationStatus?
        ): Flow<List<OperationHistoryEntry>> = history.map { list ->
            list.filter {
                (operationType == null || it.operationType == operationType) &&
                    (status == null || it.status == status)
            }
        }

        override suspend fun recordOperation(
            operationType: OperationType,
            sourceUri: String,
            outputUri: String?,
            status: OperationStatus,
            createdAtEpochMs: Long
        ): StorageResult<Long> = StorageResult.Success(0L)

        override suspend fun recordSafely(
            operationType: OperationType,
            sourceUri: String,
            outputUri: String?,
            status: OperationStatus,
            createdAtEpochMs: Long
        ) = Unit

        override suspend fun deleteEntry(id: Long): StorageResult<Unit> =
            StorageResult.Success(Unit)

        override suspend fun clearHistory(): StorageResult<Unit> =
            StorageResult.Success(Unit)
    }
}
