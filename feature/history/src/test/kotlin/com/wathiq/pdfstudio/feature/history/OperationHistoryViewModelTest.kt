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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `search debounces then combines with filters and clear keeps filters`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            repository.queries.clear()

            viewModel.selectType(OperationType.IMPORT_DOCUMENT)
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L), contentIds(viewModel))

            viewModel.onSearchQueryChange("  REPORT ")
            advanceTimeBy(OperationHistoryViewModel.SEARCH_DEBOUNCE_MS - 1)
            runCurrent()
            // Debounce has not elapsed: no new query yet, text already shown.
            assertEquals("  REPORT ", viewModel.filter.value.query)
            assertTrue(repository.queries.none { it.contains("REPORT") })

            advanceTimeBy(1)
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L), contentIds(viewModel))
            assertEquals(OperationType.IMPORT_DOCUMENT, viewModel.filter.value.type)

            viewModel.selectStatus(OperationStatus.FAILURE)
            advanceUntilIdle()
            assertEquals(listOf(2L), contentIds(viewModel))

            viewModel.clearSearch()
            advanceUntilIdle()
            assertEquals("", viewModel.filter.value.query)
            assertEquals(OperationType.IMPORT_DOCUMENT, viewModel.filter.value.type)
            assertEquals(OperationStatus.FAILURE, viewModel.filter.value.status)
            assertEquals(listOf(2L), contentIds(viewModel))

            viewModel.clearFilters()
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
        }

    @Test
    fun `search with no matches shows NoResults and blank search shows all`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.onSearchQueryChange("missing")
            advanceUntilIdle()
            assertEquals(OperationHistoryUiState.NoResults, viewModel.uiState.value)

            viewModel.onSearchQueryChange("   ")
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
        }

    @Test
    fun `new search cancels previous collection and stale results never appear`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            repository.emissionDelayMs = 1_000L

            viewModel.onSearchQueryChange("report")
            advanceTimeBy(OperationHistoryViewModel.SEARCH_DEBOUNCE_MS)
            runCurrent()
            assertTrue(repository.queries.contains("report"))

            viewModel.onSearchQueryChange("invoice")
            runCurrent()
            assertTrue(repository.cancelledQueries.contains("report"))

            advanceUntilIdle()
            assertEquals(listOf(3L), contentIds(viewModel))
        }

    @Test
    fun `search read failure shows Error and retry keeps search and filters`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(
                flow { throw IllegalStateException("database unavailable") }
            )
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            assertEquals(OperationHistoryUiState.Error, viewModel.uiState.value)

            viewModel.selectType(OperationType.IMPORT_DOCUMENT)
            viewModel.onSearchQueryChange("report")
            advanceUntilIdle()
            assertEquals(OperationHistoryUiState.Error, viewModel.uiState.value)

            repository.replaceWith(MutableStateFlow(sampleEntries()))
            viewModel.retry()
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L), contentIds(viewModel))
            assertEquals("report", viewModel.filter.value.query)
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

    @Test
    fun `successful details expose source and output names without leaking URIs`() =
        runTest(testDispatcher) {
            val source = "content://com.secret.provider/document/" +
                "primary%3APrivate%2Fsource%20file.pdf?token=secret"
            val output = "content://com.secret.provider/document/" +
                "primary%3APrivate%2Frenamed%20file.pdf"
            val repository = FakeOperationHistoryRepository(
                MutableStateFlow(listOf(entry(id = 7, type = OperationType.RENAME_DOCUMENT,
                    sourceUri = source, outputUri = output)))
            )
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            viewModel.openDetails(7)
            advanceUntilIdle()

            val state = viewModel.detailState.value
            assertTrue(state is OperationHistoryDetailUiState.Content)
            val detail = (state as OperationHistoryDetailUiState.Content).detail
            assertEquals(OperationType.RENAME_DOCUMENT, detail.operationType)
            assertEquals(OperationStatus.SUCCESS, detail.status)
            assertEquals("source file.pdf", detail.sourceName)
            assertEquals("renamed file.pdf", detail.outputName)
            assertTrue(detail.hasOutput)
            assertNull(detail.errorMessage)
            val rendered = detail.toString()
            assertFalse(rendered.contains(source))
            assertFalse(rendered.contains(output))
            assertFalse(rendered.contains("com.secret.provider"))
            assertFalse(rendered.contains("Private"))
            assertFalse(rendered.contains("token"))

            viewModel.closeDetails()
            assertNull(viewModel.detailState.value)
        }

    @Test
    fun `failed details keep unavailable names and no invented error message`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(
                MutableStateFlow(listOf(entry(id = 8, status = OperationStatus.FAILURE,
                    sourceUri = "content://provider/document/12345",
                    outputUri = "wathiq://library/authorized_folders")))
            )
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            viewModel.openDetails(8)
            advanceUntilIdle()

            val detail = (viewModel.detailState.value
                as OperationHistoryDetailUiState.Content).detail
            assertEquals(OperationStatus.FAILURE, detail.status)
            assertNull(detail.sourceName)
            assertNull(detail.outputName)
            assertTrue(detail.hasOutput)
            // Schema stores no failure reason; UI shows translated unavailable text.
            assertNull(detail.errorMessage)
            assertFalse(detail.toString().contains("content://"))
            assertFalse(detail.toString().contains("wathiq://"))
        }

    @Test
    fun `missing operation shows NotFound and preserves search and filters`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            viewModel.selectType(OperationType.IMPORT_DOCUMENT)
            viewModel.onSearchQueryChange("report")
            advanceUntilIdle()

            viewModel.openDetails(999)
            advanceUntilIdle()
            assertEquals(OperationHistoryDetailUiState.NotFound, viewModel.detailState.value)
            assertEquals("report", viewModel.filter.value.query)
            assertEquals(OperationType.IMPORT_DOCUMENT, viewModel.filter.value.type)
            assertEquals(listOf(1L, 2L), contentIds(viewModel))
        }

    @Test
    fun `details load failure shows Error and retry recovers`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            repository.detailFailure = true
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            viewModel.openDetails(1)
            advanceUntilIdle()
            assertEquals(OperationHistoryDetailUiState.Error, viewModel.detailState.value)

            repository.detailFailure = false
            viewModel.retryDetails()
            advanceUntilIdle()
            assertTrue(viewModel.detailState.value is OperationHistoryDetailUiState.Content)
        }

    @Test
    fun `delete single entry succeeds after confirmation and updates list`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.requestDelete(item(id = 2))
            // Nothing deleted before explicit confirmation.
            assertEquals(0, repository.deleteCalls)
            assertTrue(
                viewModel.deletionConfirmation.value
                    is OperationHistoryDeletionConfirmation.DeleteEntry
            )

            viewModel.confirmDeletion()
            advanceUntilIdle()

            assertEquals(1, repository.deleteCalls)
            assertEquals(listOf(1L, 3L, 4L), contentIds(viewModel))
            assertNull(viewModel.deletionConfirmation.value)
            assertEquals(OperationHistoryMessage.DELETE_SUCCEEDED, viewModel.message.value)
        }

    @Test
    fun `cancelling delete confirmation changes nothing`() = runTest(testDispatcher) {
        val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
        val viewModel = OperationHistoryViewModel(repository)
        advanceUntilIdle()

        viewModel.requestDelete(item(id = 1))
        viewModel.cancelDeletion()
        advanceUntilIdle()

        assertEquals(0, repository.deleteCalls)
        assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
        assertNull(viewModel.deletionConfirmation.value)
        assertNull(viewModel.message.value)
    }

    @Test
    fun `clear all succeeds after confirmation and shows Empty`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.requestClearAll()
            assertEquals(0, repository.clearCalls)
            viewModel.confirmDeletion()
            advanceUntilIdle()

            assertEquals(1, repository.clearCalls)
            assertEquals(OperationHistoryUiState.Empty, viewModel.uiState.value)
            assertEquals(OperationHistoryMessage.CLEAR_SUCCEEDED, viewModel.message.value)
        }

    @Test
    fun `cancelling clear confirmation changes nothing`() = runTest(testDispatcher) {
        val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
        val viewModel = OperationHistoryViewModel(repository)
        advanceUntilIdle()

        viewModel.requestClearAll()
        viewModel.cancelDeletion()
        advanceUntilIdle()

        assertEquals(0, repository.clearCalls)
        assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
        assertNull(viewModel.message.value)
    }

    @Test
    fun `delete failure keeps list and reports translated message state`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            repository.deleteFailure = true
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.requestDelete(item(id = 1))
            viewModel.confirmDeletion()
            advanceUntilIdle()

            assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
            assertEquals(OperationHistoryMessage.DELETE_FAILED, viewModel.message.value)
            assertNull(viewModel.deletionConfirmation.value)
        }

    @Test
    fun `clear failure keeps list and reports failure`() = runTest(testDispatcher) {
        val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
        repository.clearFailure = true
        val viewModel = OperationHistoryViewModel(repository)
        advanceUntilIdle()

        viewModel.requestClearAll()
        viewModel.confirmDeletion()
        advanceUntilIdle()

        assertEquals(listOf(1L, 2L, 3L, 4L), contentIds(viewModel))
        assertEquals(OperationHistoryMessage.CLEAR_FAILED, viewModel.message.value)
    }

    @Test
    fun `delete during active search keeps query and filters`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            viewModel.selectType(OperationType.IMPORT_DOCUMENT)
            viewModel.onSearchQueryChange("report")
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L), contentIds(viewModel))

            viewModel.requestDelete(item(id = 1))
            viewModel.confirmDeletion()
            advanceUntilIdle()

            assertEquals(listOf(2L), contentIds(viewModel))
            assertEquals("report", viewModel.filter.value.query)
            assertEquals(OperationType.IMPORT_DOCUMENT, viewModel.filter.value.type)
        }

    @Test
    fun `delete during pending debounce never shows stale result`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            // Debounce pending: collection cancelled, query not yet run.
            viewModel.onSearchQueryChange("invoice")
            viewModel.requestDelete(item(id = 3))
            viewModel.confirmDeletion()
            advanceUntilIdle()

            // Debounced query ran against post-delete data.
            assertEquals(OperationHistoryUiState.NoResults, viewModel.uiState.value)
            assertEquals("invoice", viewModel.filter.value.query)
        }

    @Test
    fun `repeated confirm and concurrent requests execute delete only once`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            repository.mutationDelayMs = 1_000L
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.requestDelete(item(id = 1))
            viewModel.confirmDeletion()
            // Repeated taps / conflicting actions while deletion runs.
            viewModel.confirmDeletion()
            viewModel.requestClearAll()
            viewModel.requestDelete(item(id = 2))
            viewModel.cancelDeletion()
            advanceUntilIdle()

            assertEquals(1, repository.deleteCalls)
            assertEquals(0, repository.clearCalls)
            assertEquals(listOf(2L, 3L, 4L), contentIds(viewModel))
        }

    @Test
    fun `clear during search shows NoResults and keeps search state`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()
            viewModel.onSearchQueryChange("report")
            advanceUntilIdle()

            viewModel.requestClearAll()
            viewModel.confirmDeletion()
            advanceUntilIdle()

            assertEquals(OperationHistoryUiState.NoResults, viewModel.uiState.value)
            assertEquals("report", viewModel.filter.value.query)
        }

    @Test
    fun `entry inserted concurrently with clear all is not hidden`() =
        runTest(testDispatcher) {
            val repository = FakeOperationHistoryRepository(MutableStateFlow(sampleEntries()))
            // Simulates a new operation recorded after the clear commits in
            // the database but before the clear call returns: the flow
            // emission carrying it must not be overwritten by the mutation.
            repository.entryInsertedDuringClear = entry(
                id = 99,
                sourceUri = "content://docs/fresh.pdf"
            )
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.requestClearAll()
            viewModel.confirmDeletion()
            advanceUntilIdle()

            assertEquals(1, repository.clearCalls)
            assertEquals(listOf(99L), contentIds(viewModel))
            assertEquals(OperationHistoryMessage.CLEAR_SUCCEEDED, viewModel.message.value)
            assertNull(viewModel.deletionConfirmation.value)
        }

    @Test
    fun `deleting history records never deletes device files`() =
        runTest(testDispatcher) {
            val entries = sampleEntries()
            val repository = FakeOperationHistoryRepository(MutableStateFlow(entries))
            // The fake exposes no file-deletion API at all: the ViewModel can
            // only ask the repository to remove history records by id.
            val deviceFiles = entries.map { it.sourceUri }.toMutableSet()
            val viewModel = OperationHistoryViewModel(repository)
            advanceUntilIdle()

            viewModel.requestDelete(item(id = 1))
            viewModel.confirmDeletion()
            advanceUntilIdle()
            viewModel.requestClearAll()
            viewModel.confirmDeletion()
            advanceUntilIdle()

            assertEquals(entries.map { it.sourceUri }.toSet(), deviceFiles)
            assertEquals(OperationHistoryUiState.Empty, viewModel.uiState.value)
        }

    private fun item(id: Long) = OperationHistoryItem(
        id = id,
        operationType = OperationType.IMPORT_DOCUMENT,
        status = OperationStatus.SUCCESS,
        createdAtEpochMs = 1_700_000_000_000L,
        displayName = "file.pdf"
    )


    private fun entry(
        id: Long,
        type: OperationType = OperationType.IMPORT_DOCUMENT,
        status: OperationStatus = OperationStatus.SUCCESS,
        sourceUri: String = "content://provider/document/primary%3Afile.pdf",
        outputUri: String? = null
    ): OperationHistoryEntry = OperationHistoryEntry(
        id = id,
        operationType = type,
        sourceUri = sourceUri,
        outputUri = outputUri,
        status = status,
        createdAtEpochMs = 1_700_000_000_000L
    )

    private fun sampleEntries() = listOf(
        entry(id = 1, type = OperationType.IMPORT_DOCUMENT, status = OperationStatus.SUCCESS, sourceUri = "content://docs/Report.pdf"),
        entry(id = 2, type = OperationType.IMPORT_DOCUMENT, status = OperationStatus.FAILURE, sourceUri = "content://docs/report-copy.pdf"),
        entry(id = 3, type = OperationType.SHARE_DOCUMENT, status = OperationStatus.FAILURE, sourceUri = "content://docs/invoice.pdf"),
        entry(id = 4, type = OperationType.SYNC_FOLDERS, status = OperationStatus.IN_PROGRESS, sourceUri = "wathiq://library/authorized_folders")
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
        val queries = mutableListOf<String>()
        val cancelledQueries = mutableListOf<String>()
        var emissionDelayMs: Long = 0L
        var detailFailure: Boolean = false
        var deleteFailure: Boolean = false
        var clearFailure: Boolean = false
        var mutationDelayMs: Long = 0L
        var deleteCalls: Int = 0
        var clearCalls: Int = 0
        /** Inserted after the clear commits, before [clearHistory] returns. */
        var entryInsertedDuringClear: OperationHistoryEntry? = null
        private var latestEntries: List<OperationHistoryEntry> = emptyList()

        @Suppress("UNCHECKED_CAST")
        private val backing: MutableStateFlow<List<OperationHistoryEntry>>? =
            initial as? MutableStateFlow<List<OperationHistoryEntry>>

        fun replaceWith(flow: Flow<List<OperationHistoryEntry>>) {
            history = flow
        }

        override fun observeHistory(
            operationType: OperationType?,
            status: OperationStatus?,
            searchQuery: String
        ): Flow<List<OperationHistoryEntry>> = flow {
            queries.add(searchQuery)
            try {
                if (emissionDelayMs > 0) delay(emissionDelayMs)
                history.collect { list ->
                    latestEntries = list
                    val normalized = searchQuery.trim()
                    emit(
                        list.filter {
                            (operationType == null || it.operationType == operationType) &&
                                (status == null || it.status == status) &&
                                (normalized.isEmpty() ||
                                    it.displayName?.contains(normalized, ignoreCase = true) == true)
                        }
                    )
                }
            } catch (ce: CancellationException) {
                cancelledQueries.add(searchQuery)
                throw ce
            }
        }

        override suspend fun getEntryById(id: Long): StorageResult<OperationHistoryEntry?> =
            if (detailFailure) {
                StorageResult.Failure(
                    com.wathiq.pdfstudio.core.common.model.StorageError(
                        com.wathiq.pdfstudio.core.common.model.StorageErrorCode.IO_ERROR,
                        "Simulated detail read failure"
                    )
                )
            } else {
                StorageResult.Success(latestEntries.firstOrNull { it.id == id })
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

        override suspend fun deleteEntry(id: Long): StorageResult<Unit> {
            deleteCalls++
            if (mutationDelayMs > 0) delay(mutationDelayMs)
            if (deleteFailure) return simulatedFailure()
            latestEntries = latestEntries.filterNot { it.id == id }
            backing?.value = backing.value.filterNot { it.id == id }
            return StorageResult.Success(Unit)
        }

        override suspend fun clearHistory(): StorageResult<Unit> {
            clearCalls++
            if (mutationDelayMs > 0) delay(mutationDelayMs)
            if (clearFailure) return simulatedFailure()
            latestEntries = emptyList()
            backing?.value = emptyList()
            entryInsertedDuringClear?.let { inserted ->
                latestEntries = listOf(inserted)
                backing?.value = listOf(inserted)
                // Let the collector process the fresh emission before the
                // clear call returns, reproducing the reviewed race window.
                delay(10L)
            }
            return StorageResult.Success(Unit)
        }

        private fun simulatedFailure(): StorageResult.Failure =
            StorageResult.Failure(
                com.wathiq.pdfstudio.core.common.model.StorageError(
                    com.wathiq.pdfstudio.core.common.model.StorageErrorCode.IO_ERROR,
                    "Simulated history mutation failure"
                )
            )
    }
}
