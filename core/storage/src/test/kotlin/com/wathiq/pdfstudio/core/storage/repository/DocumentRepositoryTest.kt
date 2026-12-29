package com.wathiq.pdfstudio.core.storage.repository

import app.cash.turbine.test
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.common.preferences.DispatcherProvider
import com.wathiq.pdfstudio.core.database.dao.AuthorizedFolderDao
import com.wathiq.pdfstudio.core.database.dao.RecentDocumentDao
import com.wathiq.pdfstudio.core.database.entity.AuthorizedFolderEntity
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import com.wathiq.pdfstudio.core.storage.uri.RenamedDocument
import com.wathiq.pdfstudio.core.storage.uri.SafStorageGateway
import com.wathiq.pdfstudio.core.storage.uri.StorageDocumentMetadata
import com.wathiq.pdfstudio.core.storage.uri.StorageFolderMetadata
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentRepositoryTest {

    private lateinit var fakeDao: FakeRecentDocumentDao
    private lateinit var fakeFolderDao: FakeAuthorizedFolderDao
    private lateinit var fakeGateway: FakeSafStorageGateway
    private lateinit var repository: DefaultDocumentRepository
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        fakeDao = FakeRecentDocumentDao()
        fakeFolderDao = FakeAuthorizedFolderDao()
        fakeGateway = FakeSafStorageGateway()
        val dispatchers = object : DispatcherProvider {
            override val main: CoroutineDispatcher = testDispatcher
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
        }
        repository = DefaultDocumentRepository(
            storageGateway = fakeGateway,
            recentDocumentDao = fakeDao,
            authorizedFolderDao = fakeFolderDao,
            dispatchers = dispatchers
        )
    }

    @Test
    fun `1_importDocument adds document to database`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/contract.pdf")
        fakeGateway.putFile(uri, "contract.pdf", sizeBytes = 4096L)

        val result = repository.importDocument(uri)

        assertTrue(result is StorageResult.Success)
        val doc = (result as StorageResult.Success).data
        assertEquals("contract.pdf", doc.displayName)
        assertEquals(4096L, doc.sizeBytes)
        assertTrue(doc.isAvailable)
    }

    @Test
    fun `2_importDocument prevents duplicate records for same uri`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/report.pdf")
        fakeGateway.putFile(uri, "report.pdf", sizeBytes = 2048L)

        val first = (repository.importDocument(uri) as StorageResult.Success).data
        repository.setFavorite(uri, true)

        fakeGateway.putFile(uri, "report.pdf", sizeBytes = 4096L)
        val second = (repository.importDocument(uri) as StorageResult.Success).data

        assertEquals(1, fakeDao.count())
        assertEquals(first.id, second.id)
        assertTrue(second.isFavorite)
        assertEquals(4096L, second.sizeBytes)
    }

    @Test
    fun `3_searchDocuments matches arabic and english names`() = runTest(testDispatcher) {
        val arUri = DocumentUri("content://provider/docs/1.pdf")
        val enUri = DocumentUri("content://provider/docs/2.pdf")
        fakeGateway.putFile(arUri, "عقد_إيجار.pdf")
        fakeGateway.putFile(enUri, "invoice_2026.pdf")

        repository.importDocument(arUri)
        repository.importDocument(enUri)

        repository.searchDocuments("عقد").test {
            val items = awaitItem()
            assertEquals(1, items.size)
            assertEquals("عقد_إيجار.pdf", items.first().displayName)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `4_setFavorite adds and removes document from favorites`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/fav.pdf")
        fakeGateway.putFile(uri, "fav.pdf")
        repository.importDocument(uri)

        repository.setFavorite(uri, true)
        repository.observeFavorites().test {
            assertEquals(1, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }

        repository.setFavorite(uri, false)
        repository.observeFavorites().test {
            assertEquals(0, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `5_markAsOpened updates recent documents list`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/recent.pdf")
        fakeGateway.putFile(uri, "recent.pdf")
        repository.importDocument(uri)

        repository.observeRecentDocuments().test {
            assertEquals(0, awaitItem().size)
            repository.markAsOpened(uri)
            val recent = awaitItem()
            assertEquals(1, recent.size)
            assertEquals("recent.pdf", recent.first().displayName)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `6_renameDocument updates name and uri in database`() = runTest(testDispatcher) {
        val oldUri = DocumentUri("content://provider/docs/old.pdf")
        fakeGateway.putFile(oldUri, "old.pdf")
        repository.importDocument(oldUri)

        val result = repository.renameDocument(oldUri, "new_name")
        assertTrue(result is StorageResult.Success)
        val renamed = (result as StorageResult.Success).data
        assertEquals("new_name.pdf", renamed.displayName)
        assertTrue(fakeGateway.exists(renamed.uri))
        assertEquals("new_name.pdf", fakeDao.snapshot().single().displayName)
    }

    @Test
    fun `7_importDocument handles invalid uri gracefully`() = runTest(testDispatcher) {
        val invalidUri = DocumentUri("http://example.com/not-local.pdf")

        val result = repository.importDocument(invalidUri)

        assertTrue(result is StorageResult.Failure)
        assertEquals(StorageErrorCode.INVALID_URI, (result as StorageResult.Failure).error.code)
        assertEquals(0, fakeDao.count())
    }

    @Test
    fun `8_externally deleted file marks document unavailable`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/deleted.pdf")
        fakeGateway.putFile(uri, "deleted.pdf")
        repository.importDocument(uri)

        // Simulate external deletion outside the app
        fakeGateway.deleteFileExternally(uri)

        val availability = repository.verifyDocumentAvailability(uri)
        assertTrue(availability is StorageResult.Success)
        assertFalse((availability as StorageResult.Success).data)
        assertFalse(fakeDao.snapshot().single().isAvailable)

        val openResult = repository.markAsOpened(uri)
        assertTrue(openResult is StorageResult.Failure)
        assertEquals(StorageErrorCode.FILE_NOT_FOUND, (openResult as StorageResult.Failure).error.code)
    }

    @Test
    fun `9_renameFailure preserves original document in database and storage`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/locked.pdf")
        fakeGateway.putFile(uri, "locked.pdf")
        fakeGateway.failRenameFor.add(uri)
        repository.importDocument(uri)

        val result = repository.renameDocument(uri, "attempted_rename")

        assertTrue(result is StorageResult.Failure)
        assertEquals(StorageErrorCode.RENAME_FAILED, (result as StorageResult.Failure).error.code)
        assertTrue(fakeGateway.exists(uri))
        assertEquals("locked.pdf", fakeDao.snapshot().single().displayName)
    }

    @Test
    fun `10_removeFromLibrary deletes database record without deleting original file`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/keep_original.pdf")
        fakeGateway.putFile(uri, "keep_original.pdf")
        repository.importDocument(uri)

        val result = repository.removeFromLibrary(uri)

        assertTrue(result is StorageResult.Success)
        assertEquals(0, fakeDao.count())
        assertTrue(fakeGateway.exists(uri))
    }

    private class FakeRecentDocumentDao : RecentDocumentDao {
        private val items = MutableStateFlow<List<RecentDocumentEntity>>(emptyList())

        fun count(): Int = items.value.size
        fun snapshot(): List<RecentDocumentEntity> = items.value

        override fun observeAllDocuments(): Flow<List<RecentDocumentEntity>> =
            items.map { list -> list.sortedByDescending { it.addedAtEpochMs } }

        override fun observeRecentDocuments(): Flow<List<RecentDocumentEntity>> =
            items.map { list ->
                list.filter { it.lastOpenedAtEpochMs > 0L }
                    .sortedByDescending { it.lastOpenedAtEpochMs }
            }

        override fun observeFavorites(): Flow<List<RecentDocumentEntity>> =
            items.map { list -> list.filter { it.isFavorite } }

        override fun searchByName(query: String): Flow<List<RecentDocumentEntity>> =
            items.map { list ->
                list.filter { it.displayName.contains(query, ignoreCase = true) }
            }

        override suspend fun getByUri(uri: String): RecentDocumentEntity? =
            items.value.firstOrNull { it.uri == uri }

        override suspend fun upsert(document: RecentDocumentEntity) {
            items.value = items.value.filterNot { it.uri == document.uri } + document
        }

        override suspend fun setFavorite(uri: String, favorite: Boolean) {
            items.value = items.value.map {
                if (it.uri == uri) it.copy(isFavorite = favorite) else it
            }
        }

        override suspend fun markOpened(uri: String, openedAtEpochMs: Long) {
            items.value = items.value.map {
                if (it.uri == uri) it.copy(lastOpenedAtEpochMs = openedAtEpochMs, isAvailable = true) else it
            }
        }

        override suspend fun updateAvailability(uri: String, isAvailable: Boolean) {
            items.value = items.value.map {
                if (it.uri == uri) it.copy(isAvailable = isAvailable) else it
            }
        }

        override suspend fun deleteByUri(uri: String) {
            items.value = items.value.filterNot { it.uri == uri }
        }
    }

    private class FakeAuthorizedFolderDao : AuthorizedFolderDao {
        private val folders = MutableStateFlow<List<AuthorizedFolderEntity>>(emptyList())

        override fun observeFolders(): Flow<List<AuthorizedFolderEntity>> = folders
        override suspend fun getAllFolders(): List<AuthorizedFolderEntity> = folders.value

        override suspend fun upsert(folder: AuthorizedFolderEntity) {
            folders.value = folders.value.filterNot { it.uri == folder.uri } + folder
        }

        override suspend fun updateLastSynced(uri: String, syncedAtEpochMs: Long) {
            folders.value = folders.value.map {
                if (it.uri == uri) it.copy(lastSyncedAtEpochMs = syncedAtEpochMs) else it
            }
        }

        override suspend fun deleteByUri(uri: String) {
            folders.value = folders.value.filterNot { it.uri == uri }
        }
    }

    private class FakeSafStorageGateway : SafStorageGateway {
        private val files = linkedMapOf<DocumentUri, StorageDocumentMetadata>()
        val failRenameFor = mutableSetOf<DocumentUri>()

        fun putFile(uri: DocumentUri, name: String, sizeBytes: Long = 1024L) {
            files[uri] = StorageDocumentMetadata(
                uri = uri,
                displayName = name,
                mimeType = "application/pdf",
                sizeBytes = sizeBytes,
                lastModifiedEpochMs = 1_700_000_000_000L
            )
        }

        fun deleteFileExternally(uri: DocumentUri) {
            files.remove(uri)
        }

        fun exists(uri: DocumentUri): Boolean = files.containsKey(uri)

        override suspend fun takePersistablePermission(
            uri: DocumentUri,
            writeAccess: Boolean
        ): StorageResult<Unit> {
            if (!uri.value.startsWith("content://") && !uri.value.startsWith("file://")) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.INVALID_URI, "Invalid URI scheme")
                )
            }
            return StorageResult.Success(Unit)
        }

        override suspend fun isUriAccessible(uri: DocumentUri): Boolean = files.containsKey(uri)

        override suspend fun inspectDocument(uri: DocumentUri): StorageResult<StorageDocumentMetadata> {
            if (!uri.value.startsWith("content://") && !uri.value.startsWith("file://")) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.INVALID_URI, "Invalid URI scheme")
                )
            }
            val file = files[uri] ?: return StorageResult.Failure(
                StorageError(StorageErrorCode.FILE_NOT_FOUND, "File not found")
            )
            return StorageResult.Success(file)
        }

        override suspend fun inspectFolder(folderUri: DocumentUri): StorageResult<StorageFolderMetadata> =
            StorageResult.Success(StorageFolderMetadata(folderUri, "Docs"))

        override suspend fun listFolderPdfDocuments(
            folderUri: DocumentUri
        ): StorageResult<List<StorageDocumentMetadata>> = StorageResult.Success(files.values.toList())

        override suspend fun renameDocument(
            uri: DocumentUri,
            newDisplayName: String
        ): StorageResult<RenamedDocument> {
            if (failRenameFor.contains(uri)) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.RENAME_FAILED, "Provider rejected rename")
                )
            }
            val existing = files.remove(uri) ?: return StorageResult.Failure(
                StorageError(StorageErrorCode.FILE_NOT_FOUND, "File not found")
            )
            val finalName = if (newDisplayName.endsWith(".pdf", ignoreCase = true)) {
                newDisplayName
            } else {
                "$newDisplayName.pdf"
            }
            val newUri = DocumentUri("content://provider/docs/$finalName")
            files[newUri] = existing.copy(uri = newUri, displayName = finalName)
            return StorageResult.Success(
                RenamedDocument(
                    uri = newUri,
                    displayName = finalName,
                    lastModifiedEpochMs = 1_700_000_001_000L
                )
            )
        }
    }
}
