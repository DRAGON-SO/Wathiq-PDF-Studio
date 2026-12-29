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

    @Test
    fun `11_syncAuthorizedFolders marks externally deleted file unavailable while preserving record and favorite`() =
        runTest(testDispatcher) {
            val folderUri = DocumentUri("content://provider/tree/contracts")
            val doc1 = DocumentUri("content://provider/tree/contracts/a.pdf")
            val doc2 = DocumentUri("content://provider/tree/contracts/b.pdf")
            fakeGateway.putFileInFolder(folderUri, doc1, "a.pdf")
            fakeGateway.putFileInFolder(folderUri, doc2, "b.pdf")

            val initial = repository.authorizeAndSyncFolder(folderUri)
            assertTrue(initial is StorageResult.Success)
            repository.setFavorite(doc2, true)
            repository.markAsOpened(doc2)

            // Externally delete doc2 from folder
            fakeGateway.deleteFileExternally(doc2)

            val syncResult = repository.syncAuthorizedFolders()
            assertTrue(syncResult is StorageResult.Success)
            assertEquals(1, (syncResult as StorageResult.Success).data)

            val savedDoc1 = fakeDao.getByUri(doc1.value)!!
            val savedDoc2 = fakeDao.getByUri(doc2.value)!!
            assertTrue(savedDoc1.isAvailable)
            assertFalse(savedDoc2.isAvailable)
            assertTrue("Favorite flag must be preserved", savedDoc2.isFavorite)
            assertTrue("Last opened timestamp must be preserved", savedDoc2.lastOpenedAtEpochMs > 0L)
        }

    @Test
    fun `12_syncAuthorizedFolders marks folder documents unavailable when folder permission is revoked`() =
        runTest(testDispatcher) {
            val folderUri = DocumentUri("content://provider/tree/work")
            val docUri = DocumentUri("content://provider/tree/work/report.pdf")
            fakeGateway.putFileInFolder(folderUri, docUri, "report.pdf")
            repository.authorizeAndSyncFolder(folderUri)
            repository.setFavorite(docUri, true)

            // Simulate user revoking SAF tree permission
            fakeGateway.revokedUris.add(folderUri)

            val syncResult = repository.syncAuthorizedFolders()
            assertTrue(syncResult is StorageResult.Failure)
            assertEquals(StorageErrorCode.PERMISSION_REVOKED, (syncResult as StorageResult.Failure).error.code)

            val saved = fakeDao.getByUri(docUri.value)!!
            assertFalse(saved.isAvailable)
            assertTrue("Favorite flag must be preserved on permission loss", saved.isFavorite)
        }

    @Test
    fun `13_syncAuthorizedFolders does not mark files unavailable on transient IO error`() =
        runTest(testDispatcher) {
            val folderUri = DocumentUri("content://provider/tree/cloud")
            val docUri = DocumentUri("content://provider/tree/cloud/manual.pdf")
            fakeGateway.putFileInFolder(folderUri, docUri, "manual.pdf")
            repository.authorizeAndSyncFolder(folderUri)

            // Simulate temporary I/O failure (e.g. provider busy / transient error)
            fakeGateway.transientIoErrorUris.add(folderUri)

            val syncResult = repository.syncAuthorizedFolders()
            assertTrue(syncResult is StorageResult.Failure)
            assertEquals(StorageErrorCode.IO_ERROR, (syncResult as StorageResult.Failure).error.code)

            val saved = fakeDao.getByUri(docUri.value)!!
            assertTrue("Transient error must NOT mark file unavailable", saved.isAvailable)
        }

    @Test
    fun `14_syncAuthorizedFolders prevents duplicate records and preserves favorites on resync`() =
        runTest(testDispatcher) {
            val folderUri = DocumentUri("content://provider/tree/archive")
            val docUri = DocumentUri("content://provider/tree/archive/statement.pdf")
            fakeGateway.putFileInFolder(folderUri, docUri, "statement.pdf", sizeBytes = 1024L)
            repository.authorizeAndSyncFolder(folderUri)
            repository.setFavorite(docUri, true)

            // Update size and resync multiple times
            fakeGateway.putFileInFolder(folderUri, docUri, "statement.pdf", sizeBytes = 2048L)
            repository.syncAuthorizedFolders()
            repository.syncAuthorizedFolders()

            assertEquals(1, fakeDao.count())
            val saved = fakeDao.getByUri(docUri.value)!!
            assertTrue(saved.isFavorite)
            assertEquals(2048L, saved.sizeBytes)
            assertTrue(saved.isAvailable)
        }

    @Test
    fun `15_syncAuthorizedFolders does not affect single files or other authorized folders`() =
        runTest(testDispatcher) {
            val singleUri = DocumentUri("content://provider/docs/standalone.pdf")
            fakeGateway.putFile(singleUri, "standalone.pdf")
            repository.importDocument(singleUri)

            val folderA = DocumentUri("content://provider/tree/folderA")
            val docA = DocumentUri("content://provider/tree/folderA/a.pdf")
            fakeGateway.putFileInFolder(folderA, docA, "a.pdf")
            repository.authorizeAndSyncFolder(folderA)

            val folderB = DocumentUri("content://provider/tree/folderB")
            val docB = DocumentUri("content://provider/tree/folderB/b.pdf")
            fakeGateway.putFileInFolder(folderB, docB, "b.pdf")
            repository.authorizeAndSyncFolder(folderB)

            // Revoke folderA only
            fakeGateway.revokedUris.add(folderA)

            val syncResult = repository.syncAuthorizedFolders()
            assertTrue(syncResult is StorageResult.Success)
            assertFalse(fakeDao.getByUri(docA.value)!!.isAvailable)
            assertTrue("Single-file import must stay available", fakeDao.getByUri(singleUri.value)!!.isAvailable)
            assertTrue("Other folder doc must stay available", fakeDao.getByUri(docB.value)!!.isAvailable)
        }

    @Test
    fun `16_verifyAllDocumentsAvailability distinguishes permission revocation from transient IO errors`() =
        runTest(testDispatcher) {
            val okUri = DocumentUri("content://provider/docs/ok.pdf")
            val deletedUri = DocumentUri("content://provider/docs/deleted.pdf")
            val revokedUri = DocumentUri("content://provider/docs/revoked.pdf")
            val transientUri = DocumentUri("content://provider/docs/transient.pdf")

            fakeGateway.putFile(okUri, "ok.pdf")
            fakeGateway.putFile(deletedUri, "deleted.pdf")
            fakeGateway.putFile(revokedUri, "revoked.pdf")
            fakeGateway.putFile(transientUri, "transient.pdf")

            repository.importDocument(okUri)
            repository.importDocument(deletedUri)
            repository.importDocument(revokedUri)
            repository.importDocument(transientUri)

            fakeGateway.deleteFileExternally(deletedUri)
            fakeGateway.revokedUris.add(revokedUri)
            fakeGateway.transientIoErrorUris.add(transientUri)

            val result = repository.verifyAllDocumentsAvailability()
            assertTrue(result is StorageResult.Success)
            val report = (result as StorageResult.Success).data

            assertEquals(4, report.totalChecked)
            assertEquals(1, report.availableCount)
            assertEquals(2, report.unavailableCount)
            assertEquals(1, report.permissionRevokedCount)
            assertEquals(1, report.transientErrorCount)

            assertTrue(fakeDao.getByUri(okUri.value)!!.isAvailable)
            assertFalse(fakeDao.getByUri(deletedUri.value)!!.isAvailable)
            assertFalse(fakeDao.getByUri(revokedUri.value)!!.isAvailable)
            assertTrue("Transient IO error must keep availability true", fakeDao.getByUri(transientUri.value)!!.isAvailable)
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

        override suspend fun getAllDocumentsSnapshot(): List<RecentDocumentEntity> =
            items.value

        override suspend fun getBySourceFolder(
            sourceType: String,
            folderUri: String
        ): List<RecentDocumentEntity> =
            items.value.filter { it.sourceType == sourceType && it.sourceFolderUri == folderUri }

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

        override suspend fun updateAvailabilityForUris(uris: List<String>, isAvailable: Boolean) {
            val uriSet = uris.toSet()
            items.value = items.value.map {
                if (it.uri in uriSet) it.copy(isAvailable = isAvailable) else it
            }
        }

        override suspend fun updateAvailabilityBySourceFolder(
            sourceType: String,
            folderUri: String,
            isAvailable: Boolean
        ) {
            items.value = items.value.map {
                if (it.sourceType == sourceType && it.sourceFolderUri == folderUri) {
                    it.copy(isAvailable = isAvailable)
                } else {
                    it
                }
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
        private val folderChildren = linkedMapOf<DocumentUri, LinkedHashSet<DocumentUri>>()
        val failRenameFor = mutableSetOf<DocumentUri>()
        val revokedUris = mutableSetOf<DocumentUri>()
        val transientIoErrorUris = mutableSetOf<DocumentUri>()

        fun putFile(uri: DocumentUri, name: String, sizeBytes: Long = 1024L) {
            files[uri] = StorageDocumentMetadata(
                uri = uri,
                displayName = name,
                mimeType = "application/pdf",
                sizeBytes = sizeBytes,
                lastModifiedEpochMs = 1_700_000_000_000L
            )
        }

        fun putFileInFolder(
            folderUri: DocumentUri,
            fileUri: DocumentUri,
            name: String,
            sizeBytes: Long = 1024L
        ) {
            putFile(fileUri, name, sizeBytes)
            folderChildren.getOrPut(folderUri) { linkedSetOf() }.add(fileUri)
        }

        fun deleteFileExternally(uri: DocumentUri) {
            files.remove(uri)
            folderChildren.values.forEach { it.remove(uri) }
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
            if (uri in revokedUris) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.PERMISSION_REVOKED, "Permission revoked")
                )
            }
            return StorageResult.Success(Unit)
        }

        override suspend fun isUriAccessible(uri: DocumentUri): Boolean =
            uri !in revokedUris && uri !in transientIoErrorUris && files.containsKey(uri)

        override suspend fun inspectDocument(uri: DocumentUri): StorageResult<StorageDocumentMetadata> {
            if (!uri.value.startsWith("content://") && !uri.value.startsWith("file://")) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.INVALID_URI, "Invalid URI scheme")
                )
            }
            if (uri in revokedUris) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.PERMISSION_REVOKED, "Permission revoked")
                )
            }
            if (uri in transientIoErrorUris) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.IO_ERROR, "Transient I/O error")
                )
            }
            val file = files[uri] ?: return StorageResult.Failure(
                StorageError(StorageErrorCode.FILE_NOT_FOUND, "File not found")
            )
            return StorageResult.Success(file)
        }

        override suspend fun inspectFolder(folderUri: DocumentUri): StorageResult<StorageFolderMetadata> =
            when (folderUri) {
                in revokedUris -> StorageResult.Failure(
                    StorageError(StorageErrorCode.PERMISSION_REVOKED, "Folder permission revoked")
                )
                in transientIoErrorUris -> StorageResult.Failure(
                    StorageError(StorageErrorCode.IO_ERROR, "Transient folder I/O error")
                )
                else -> StorageResult.Success(StorageFolderMetadata(folderUri, "Docs"))
            }

        override suspend fun listFolderPdfDocuments(
            folderUri: DocumentUri
        ): StorageResult<List<StorageDocumentMetadata>> {
            if (folderUri in revokedUris) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.PERMISSION_REVOKED, "Folder permission revoked")
                )
            }
            if (folderUri in transientIoErrorUris) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.IO_ERROR, "Transient folder I/O error")
                )
            }
            val childUris = folderChildren[folderUri] ?: return StorageResult.Success(emptyList())
            return StorageResult.Success(childUris.mapNotNull { files[it] })
        }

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
