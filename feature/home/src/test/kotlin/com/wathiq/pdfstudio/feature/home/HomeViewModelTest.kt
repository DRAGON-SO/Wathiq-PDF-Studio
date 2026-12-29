package com.wathiq.pdfstudio.feature.home

import app.cash.turbine.test
import com.wathiq.pdfstudio.core.common.model.AuthorizedFolder
import com.wathiq.pdfstudio.core.common.model.DocumentSourceType
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.ManagedDocument
import com.wathiq.pdfstudio.core.common.model.ShareDocumentPayload
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.storage.repository.DocumentRepository
import com.wathiq.pdfstudio.core.storage.repository.LibraryAvailabilityReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeRepo: FakeDocumentRepository
    private lateinit var viewModel: HomeViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeDocumentRepository()
        viewModel = HomeViewModel(fakeRepo)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `1_initial state exposes all recent favorite unavailable documents and folders`() =
        runTest(testDispatcher) {
            val collectJob = launch { viewModel.uiState.collect {} }
            val folder = sampleFolder("content://provider/tree/work", "Work")
            fakeRepo.addFolder(folder)
            fakeRepo.addDoc(sampleDoc("content://provider/1.pdf", "alpha.pdf", size = 100L, lastOpened = 5000L, fav = true))
            fakeRepo.addDoc(sampleDoc("content://provider/2.pdf", "beta.pdf", size = 500L, available = false))
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertEquals(2, state.allCount)
            assertEquals(1, state.recentCount)
            assertEquals(1, state.favoriteCount)
            assertEquals(1, state.unavailableCount)
            assertEquals(1, state.authorizedFolders.size)
            collectJob.cancel()
        }

    @Test
    fun `2_search matches arabic and english document names`() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.uiState.collect {} }
        fakeRepo.addDoc(sampleDoc("content://provider/ar.pdf", "عقد_إيجار_2026.pdf"))
        fakeRepo.addDoc(sampleDoc("content://provider/en.pdf", "Annual_Report.pdf"))
        advanceUntilIdle()

        viewModel.updateSearchQuery("عقد")
        advanceUntilIdle()
        assertEquals(listOf("عقد_إيجار_2026.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

        viewModel.updateSearchQuery("report")
        advanceUntilIdle()
        assertEquals(listOf("Annual_Report.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

        viewModel.updateSearchQuery("nonexistent")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isFilteredEmpty)
        collectJob.cancel()
    }

    @Test
    fun `3_sorting orders documents by name date and size`() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.uiState.collect {} }
        fakeRepo.addDoc(sampleDoc("content://provider/a.pdf", "Bravo.pdf", size = 300L, modified = 2000L))
        fakeRepo.addDoc(sampleDoc("content://provider/b.pdf", "Alpha.pdf", size = 900L, modified = 1000L))
        fakeRepo.addDoc(sampleDoc("content://provider/c.pdf", "Charlie.pdf", size = 100L, modified = 3000L))
        advanceUntilIdle()

        viewModel.selectSortOption(DocumentSortOption.NAME_ASC)
        advanceUntilIdle()
        assertEquals(listOf("Alpha.pdf", "Bravo.pdf", "Charlie.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

        viewModel.selectSortOption(DocumentSortOption.NAME_DESC)
        advanceUntilIdle()
        assertEquals(listOf("Charlie.pdf", "Bravo.pdf", "Alpha.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

        viewModel.selectSortOption(DocumentSortOption.SIZE_DESC)
        advanceUntilIdle()
        assertEquals(listOf("Alpha.pdf", "Bravo.pdf", "Charlie.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

        viewModel.selectSortOption(DocumentSortOption.SIZE_ASC)
        advanceUntilIdle()
        assertEquals(listOf("Charlie.pdf", "Bravo.pdf", "Alpha.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

        viewModel.selectSortOption(DocumentSortOption.DATE_DESC)
        advanceUntilIdle()
        assertEquals(listOf("Charlie.pdf", "Bravo.pdf", "Alpha.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })
        collectJob.cancel()
    }

    @Test
    fun `4_filtering switches cleanly between all recent favorites unavailable and folder scope`() =
        runTest(testDispatcher) {
            val collectJob = launch { viewModel.uiState.collect {} }
            val folderUri = DocumentUri("content://provider/tree/contracts")
            fakeRepo.addFolder(sampleFolder(folderUri.value, "Contracts"))
            fakeRepo.addDoc(sampleDoc("content://provider/1.pdf", "recent.pdf", lastOpened = 9000L))
            fakeRepo.addDoc(sampleDoc("content://provider/2.pdf", "fav.pdf", fav = true, sourceFolder = folderUri))
            fakeRepo.addDoc(sampleDoc("content://provider/3.pdf", "missing.pdf", available = false, sourceFolder = folderUri))
            advanceUntilIdle()

            viewModel.selectFilter(HomeFilter.RECENT)
            advanceUntilIdle()
            assertEquals(listOf("recent.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

            viewModel.selectFilter(HomeFilter.FAVORITES)
            advanceUntilIdle()
            assertEquals(listOf("fav.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

            viewModel.selectFilter(HomeFilter.UNAVAILABLE)
            advanceUntilIdle()
            assertEquals(listOf("missing.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName })

            viewModel.selectFilter(HomeFilter.ALL)
            viewModel.toggleFolderFilter(folderUri)
            advanceUntilIdle()
            assertEquals(setOf("fav.pdf", "missing.pdf"), viewModel.uiState.value.displayedDocuments.map { it.displayName }.toSet())

            viewModel.clearFilters()
            advanceUntilIdle()
            assertEquals(3, viewModel.uiState.value.displayedDocuments.size)
            collectJob.cancel()
        }

    @Test
    fun `5_importDocument updates library and emits Imported event`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/new.pdf")
        fakeRepo.nextImportResult = StorageResult.Success(sampleDoc(uri.value, "new.pdf"))

        viewModel.events.test {
            viewModel.importDocument(uri)
            advanceUntilIdle()
            val event = awaitItem()
            assertTrue(event is HomeEvent.ShowMessage)
            assertEquals(HomeUiMessage.Imported("new.pdf"), (event as HomeEvent.ShowMessage).message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `6_importDocument error sets errorMessage and emits Error event`() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.uiState.collect {} }
        val error = StorageError(StorageErrorCode.UNSUPPORTED_MIME_TYPE, "Not a PDF")
        fakeRepo.nextImportResult = StorageResult.Failure(error)

        viewModel.events.test {
            viewModel.importDocument(DocumentUri("content://provider/docs/fake.txt"))
            advanceUntilIdle()
            val event = awaitItem()
            assertTrue(event is HomeEvent.ShowMessage)
            assertEquals(HomeUiMessage.Error(error), (event as HomeEvent.ShowMessage).message)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(HomeUiMessage.Error(error), viewModel.uiState.value.errorMessage)
        viewModel.clearError()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.errorMessage)
        collectJob.cancel()
    }

    @Test
    fun `7_authorizeFolder and removeAuthorizedFolder manage folders without deleting originals`() =
        runTest(testDispatcher) {
            val collectJob = launch { viewModel.uiState.collect {} }
            val folderUri = DocumentUri("content://provider/tree/invoices")
            val docUri = DocumentUri("content://provider/tree/invoices/inv1.pdf")
            fakeRepo.folderFiles[folderUri] = listOf(sampleDoc(docUri.value, "inv1.pdf", sourceFolder = folderUri))

            viewModel.authorizeFolder(folderUri)
            advanceUntilIdle()
            assertEquals(1, viewModel.uiState.value.authorizedFolders.size)
            assertEquals(1, viewModel.uiState.value.allCount)

            val folder = viewModel.uiState.value.authorizedFolders.first()
            viewModel.requestRemoveFolder(folder)
            advanceUntilIdle()
            viewModel.confirmRemoveFolder(removeLinkedDocuments = false)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.authorizedFolders.isEmpty())
            assertEquals(1, viewModel.uiState.value.allCount)
            assertTrue(fakeRepo.originalStorageUris.contains(docUri))
            collectJob.cancel()
        }

    @Test
    fun `8_syncLibrary runs sync and availability verification and emits report message`() =
        runTest(testDispatcher) {
            fakeRepo.nextAvailabilityReport = StorageResult.Success(
                LibraryAvailabilityReport(
                    totalChecked = 5,
                    availableCount = 3,
                    unavailableCount = 1,
                    permissionRevokedCount = 1,
                    transientErrorCount = 1
                )
            )

            viewModel.events.test {
                viewModel.syncLibrary()
                advanceUntilIdle()
                val event = awaitItem() as HomeEvent.ShowMessage
                assertEquals(
                    HomeUiMessage.Synced(
                        availableCount = 3,
                        unavailableCount = 1,
                        permissionRevokedCount = 1,
                        transientErrorCount = 1
                    ),
                    event.message
                )
                cancelAndIgnoreRemainingEvents()
            }
            assertEquals(1, fakeRepo.syncCalls)
            assertEquals(1, fakeRepo.verifyAllCalls)
        }

    @Test
    fun `9_toggleFavorite updates favorite state and emits confirmation`() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.uiState.collect {} }
        val doc = sampleDoc("content://provider/fav.pdf", "fav.pdf", fav = false)
        fakeRepo.addDoc(doc)
        advanceUntilIdle()

        viewModel.toggleFavorite(doc)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.favoriteCount)

        viewModel.toggleFavorite(doc.copy(isFavorite = true))
        advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.favoriteCount)
        collectJob.cancel()
    }

    @Test
    fun `10_renameDocument validates blank name and updates document on success`() =
        runTest(testDispatcher) {
            val collectJob = launch { viewModel.uiState.collect {} }
            val doc = sampleDoc("content://provider/old.pdf", "old.pdf")
            fakeRepo.addDoc(doc)
            advanceUntilIdle()

            viewModel.requestRename(doc)
            advanceUntilIdle()
            viewModel.confirmRename("   ")
            advanceUntilIdle()
            assertEquals(HomeUiMessage.BlankRenameName, viewModel.uiState.value.renameError)

            viewModel.confirmRename("renamed_file")
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.renameTarget)
            assertEquals(listOf("renamed_file.pdf"), viewModel.uiState.value.allDocuments.map { it.displayName })
            collectJob.cancel()
        }

    @Test
    fun `11_renameDocument failure preserves original document and surfaces error`() =
        runTest(testDispatcher) {
            val collectJob = launch { viewModel.uiState.collect {} }
            val doc = sampleDoc("content://provider/locked.pdf", "locked.pdf")
            fakeRepo.addDoc(doc)
            fakeRepo.failRename = true
            advanceUntilIdle()

            viewModel.requestRename(doc)
            advanceUntilIdle()
            viewModel.confirmRename("new_name")
            advanceUntilIdle()

            assertNotNull(viewModel.uiState.value.renameError)
            assertEquals(listOf("locked.pdf"), viewModel.uiState.value.allDocuments.map { it.displayName })
            collectJob.cancel()
        }

    @Test
    fun `12_requestShare emits ShareDocument event for valid content uri and Error for invalid uri`() =
        runTest(testDispatcher) {
            val validDoc = sampleDoc("content://provider/share.pdf", "share.pdf")
            val invalidDoc = sampleDoc("file:///sdcard/private.pdf", "private.pdf")
            fakeRepo.addDoc(validDoc)
            fakeRepo.addDoc(invalidDoc)

            viewModel.events.test {
                viewModel.requestShare(validDoc)
                advanceUntilIdle()
                val shareEvent = awaitItem()
                assertTrue(shareEvent is HomeEvent.ShareDocument)
                assertEquals(validDoc.uri, (shareEvent as HomeEvent.ShareDocument).payload.uri)

                viewModel.requestShare(invalidDoc)
                advanceUntilIdle()
                val errEvent = awaitItem()
                assertTrue(errEvent is HomeEvent.ShowMessage)
                assertTrue((errEvent as HomeEvent.ShowMessage).message is HomeUiMessage.Error)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `13_removeFromLibrary deletes index entry without deleting original file`() =
        runTest(testDispatcher) {
            val collectJob = launch { viewModel.uiState.collect {} }
            val doc = sampleDoc("content://provider/remove.pdf", "remove.pdf")
            fakeRepo.addDoc(doc)
            advanceUntilIdle()

            viewModel.requestRemoveFromLibrary(doc)
            advanceUntilIdle()
            viewModel.confirmRemoveFromLibrary()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.allDocuments.isEmpty())
            assertTrue(fakeRepo.originalStorageUris.contains(doc.uri))
            collectJob.cancel()
        }

    @Test
    fun `14_onDocumentClicked opens available doc and reports unavailable doc`() =
        runTest(testDispatcher) {
            val okDoc = sampleDoc("content://provider/ok.pdf", "ok.pdf", available = true)
            val deadDoc = sampleDoc("content://provider/dead.pdf", "dead.pdf", available = false)
            fakeRepo.addDoc(okDoc)
            fakeRepo.addDoc(deadDoc)

            viewModel.events.test {
                viewModel.onDocumentClicked(okDoc)
                advanceUntilIdle()
                val openEvent = awaitItem()
                assertTrue(openEvent is HomeEvent.OpenDocument)

                viewModel.onDocumentClicked(deadDoc)
                advanceUntilIdle()
                val msgEvent = awaitItem() as HomeEvent.ShowMessage
                assertEquals(HomeUiMessage.DocumentUnavailable("dead.pdf"), msgEvent.message)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun sampleDoc(
        uri: String,
        name: String,
        size: Long = 1024L,
        modified: Long = 1_700_000_000_000L,
        lastOpened: Long? = null,
        fav: Boolean = false,
        available: Boolean = true,
        sourceFolder: DocumentUri? = null
    ) = ManagedDocument(
        id = uri,
        uri = DocumentUri(uri),
        displayName = name,
        mimeType = "application/pdf",
        sizeBytes = size,
        addedAtEpochMs = modified,
        lastModifiedEpochMs = modified,
        isAvailable = available,
        isFavorite = fav,
        lastOpenedAtEpochMs = lastOpened,
        sourceType = if (sourceFolder != null) DocumentSourceType.AUTHORIZED_FOLDER else DocumentSourceType.SINGLE_FILE,
        sourceFolderUri = sourceFolder
    )

    private fun sampleFolder(uri: String, name: String) = AuthorizedFolder(
        uri = DocumentUri(uri),
        displayName = name,
        addedAtEpochMs = 1_700_000_000_000L,
        lastSyncedAtEpochMs = 1_700_000_000_000L
    )

    private class FakeDocumentRepository : DocumentRepository {
        private val docs = MutableStateFlow<List<ManagedDocument>>(emptyList())
        private val folders = MutableStateFlow<List<AuthorizedFolder>>(emptyList())
        val originalStorageUris = mutableSetOf<DocumentUri>()
        val folderFiles = mutableMapOf<DocumentUri, List<ManagedDocument>>()
        var nextImportResult: StorageResult<ManagedDocument>? = null
        var nextAvailabilityReport: StorageResult<LibraryAvailabilityReport> = StorageResult.Success(
            LibraryAvailabilityReport(0, 0, 0, 0, 0)
        )
        var failRename: Boolean = false
        var syncCalls: Int = 0
        var verifyAllCalls: Int = 0

        fun addDoc(doc: ManagedDocument) {
            originalStorageUris.add(doc.uri)
            docs.value = docs.value.filterNot { it.uri == doc.uri } + doc
        }

        fun addFolder(folder: AuthorizedFolder) {
            folders.value = folders.value.filterNot { it.uri == folder.uri } + folder
        }

        override fun observeAllDocuments(): Flow<List<ManagedDocument>> = docs
        override fun observeRecentDocuments(): Flow<List<ManagedDocument>> =
            docs.map { list -> list.filter { it.lastOpenedAtEpochMs != null } }
        override fun observeFavorites(): Flow<List<ManagedDocument>> =
            docs.map { list -> list.filter { it.isFavorite } }
        override fun observeAuthorizedFolders(): Flow<List<AuthorizedFolder>> = folders
        override fun searchDocuments(query: String): Flow<List<ManagedDocument>> =
            docs.map { list -> list.filter { it.displayName.contains(query, ignoreCase = true) } }

        override suspend fun importDocument(
            uri: DocumentUri,
            takePersistablePermission: Boolean
        ): StorageResult<ManagedDocument> {
            val forced = nextImportResult
            if (forced != null) {
                if (forced is StorageResult.Success) addDoc(forced.data)
                return forced
            }
            val created = ManagedDocument(
                id = uri.value,
                uri = uri,
                displayName = uri.value.substringAfterLast('/'),
                mimeType = "application/pdf",
                sizeBytes = 1024L,
                addedAtEpochMs = 1_700_000_000_000L,
                lastModifiedEpochMs = 1_700_000_000_000L,
                isAvailable = true,
                isFavorite = false,
                lastOpenedAtEpochMs = null,
                sourceType = DocumentSourceType.SINGLE_FILE
            )
            addDoc(created)
            return StorageResult.Success(created)
        }

        override suspend fun authorizeAndSyncFolder(folderUri: DocumentUri): StorageResult<List<ManagedDocument>> {
            val files = folderFiles[folderUri].orEmpty()
            addFolder(
                AuthorizedFolder(
                    uri = folderUri,
                    displayName = folderUri.value.substringAfterLast('/'),
                    addedAtEpochMs = 1_700_000_000_000L,
                    lastSyncedAtEpochMs = 1_700_000_000_000L
                )
            )
            files.forEach { addDoc(it) }
            return StorageResult.Success(files)
        }

        override suspend fun removeAuthorizedFolder(
            folderUri: DocumentUri,
            removeDocumentsFromLibrary: Boolean
        ): StorageResult<Unit> {
            folders.value = folders.value.filterNot { it.uri == folderUri }
            if (removeDocumentsFromLibrary) {
                docs.value = docs.value.filterNot { it.sourceFolderUri == folderUri }
            }
            return StorageResult.Success(Unit)
        }

        override suspend fun syncAuthorizedFolders(): StorageResult<Int> {
            syncCalls++
            return StorageResult.Success(docs.value.size)
        }

        override suspend fun setFavorite(uri: DocumentUri, isFavorite: Boolean): StorageResult<Unit> {
            docs.value = docs.value.map { if (it.uri == uri) it.copy(isFavorite = isFavorite) else it }
            return StorageResult.Success(Unit)
        }

        override suspend fun markAsOpened(uri: DocumentUri): StorageResult<Unit> {
            val doc = docs.value.firstOrNull { it.uri == uri }
                ?: return StorageResult.Failure(StorageError(StorageErrorCode.FILE_NOT_FOUND, "Not found"))
            if (!doc.isAvailable) {
                return StorageResult.Failure(StorageError(StorageErrorCode.FILE_NOT_FOUND, "Unavailable"))
            }
            docs.value = docs.value.map { if (it.uri == uri) it.copy(lastOpenedAtEpochMs = 1_700_000_005_000L) else it }
            return StorageResult.Success(Unit)
        }

        override suspend fun renameDocument(uri: DocumentUri, newName: String): StorageResult<ManagedDocument> {
            if (failRename) {
                return StorageResult.Failure(StorageError(StorageErrorCode.RENAME_FAILED, "Rename failed"))
            }
            val finalName = if (newName.endsWith(".pdf", ignoreCase = true)) newName else "$newName.pdf"
            val updated = docs.value.firstOrNull { it.uri == uri }?.copy(displayName = finalName)
                ?: return StorageResult.Failure(StorageError(StorageErrorCode.FILE_NOT_FOUND, "Not found"))
            docs.value = docs.value.map { if (it.uri == uri) updated else it }
            return StorageResult.Success(updated)
        }

        override suspend fun prepareShare(uri: DocumentUri): StorageResult<ShareDocumentPayload> {
            if (!uri.value.startsWith("content://")) {
                return StorageResult.Failure(StorageError(StorageErrorCode.INVALID_URI, "Invalid URI"))
            }
            val doc = docs.value.firstOrNull { it.uri == uri }
                ?: return StorageResult.Failure(StorageError(StorageErrorCode.FILE_NOT_FOUND, "Not found"))
            return StorageResult.Success(ShareDocumentPayload(doc.uri, doc.displayName, doc.mimeType))
        }

        override suspend fun verifyDocumentAvailability(uri: DocumentUri): StorageResult<Boolean> {
            val doc = docs.value.firstOrNull { it.uri == uri }
                ?: return StorageResult.Success(false)
            return StorageResult.Success(doc.isAvailable)
        }

        override suspend fun verifyAllDocumentsAvailability(): StorageResult<LibraryAvailabilityReport> {
            verifyAllCalls++
            return nextAvailabilityReport
        }

        override suspend fun removeFromLibrary(uri: DocumentUri): StorageResult<Unit> {
            docs.value = docs.value.filterNot { it.uri == uri }
            return StorageResult.Success(Unit)
        }
    }
}
