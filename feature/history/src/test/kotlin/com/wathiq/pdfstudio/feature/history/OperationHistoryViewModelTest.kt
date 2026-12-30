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
        sourceUri: String = "content://provider/document/primary%3Afile.pdf"
    ): OperationHistoryEntry = OperationHistoryEntry(
        id = id,
        operationType = type,
        sourceUri = sourceUri,
        status = OperationStatus.SUCCESS,
        createdAtEpochMs = 1_700_000_000_000L
    )

    private class FakeOperationHistoryRepository(
        initial: Flow<List<OperationHistoryEntry>>
    ) : OperationHistoryRepository {

        private var history: Flow<List<OperationHistoryEntry>> = initial

        fun replaceWith(flow: Flow<List<OperationHistoryEntry>>) {
            history = flow
        }

        override fun observeHistory(): Flow<List<OperationHistoryEntry>> = history

        override fun observeHistoryByType(
            operationType: OperationType
        ): Flow<List<OperationHistoryEntry>> = history

        override fun observeHistoryByStatus(
            status: OperationStatus
        ): Flow<List<OperationHistoryEntry>> = history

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
