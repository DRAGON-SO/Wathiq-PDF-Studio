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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentRepositoryTest {

    private lateinit var fakeDao: FakeRecentDocumentDao
    private lateinit var fakeFolderDao: FakeAuthorizedFolderDao
    private lateinit var fakeHistoryRepository: FakeOperationHistoryRepository
    private lateinit var fakeGateway: FakeSafStorageGateway
    private lateinit var repository: DefaultDocumentRepository
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        fakeDao = FakeRecentDocumentDao()
        fakeFolderDao = FakeAuthorizedFolderDao()
        fakeHistoryRepository = FakeOperationHistoryRepository()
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
            operationRecorder = DocumentOperationRecorder(fakeHistoryRepository),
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

    @Test
    fun `17_observeAuthorizedFolders emits authorized folders`() = runTest(testDispatcher) {
        val folderUri = DocumentUri("content://provider/tree/work")
        val docUri = DocumentUri("content://provider/tree/work/doc.pdf")
        fakeGateway.putFileInFolder(folderUri, docUri, "doc.pdf")

        repository.authorizeAndSyncFolder(folderUri)

        repository.observeAuthorizedFolders().test {
            val folders = awaitItem()
            assertEquals(1, folders.size)
            assertEquals(folderUri, folders.first().uri)
            assertEquals("Docs", folders.first().displayName)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `18_removeAuthorizedFolder keeps indexed docs by default and never deletes originals`() =
        runTest(testDispatcher) {
            val folderUri = DocumentUri("content://provider/tree/keep")
            val docUri = DocumentUri("content://provider/tree/keep/file.pdf")
            fakeGateway.putFileInFolder(folderUri, docUri, "file.pdf")

            repository.authorizeAndSyncFolder(folderUri)
            val result = repository.removeAuthorizedFolder(folderUri, removeDocumentsFromLibrary = false)

            assertTrue(result is StorageResult.Success)
            assertTrue(fakeFolderDao.getAllFolders().isEmpty())
            assertEquals(1, fakeDao.count())
            assertTrue("Original file in storage must remain untouched", fakeGateway.exists(docUri))
        }

    @Test
    fun `19_removeAuthorizedFolder removes linked entries when requested without deleting originals`() =
        runTest(testDispatcher) {
            val folderUri = DocumentUri("content://provider/tree/unlink")
            val docUri = DocumentUri("content://provider/tree/unlink/file.pdf")
            val singleUri = DocumentUri("content://provider/docs/single.pdf")
            fakeGateway.putFileInFolder(folderUri, docUri, "file.pdf")
            fakeGateway.putFile(singleUri, "single.pdf")

            repository.authorizeAndSyncFolder(folderUri)
            repository.importDocument(singleUri)

            val result = repository.removeAuthorizedFolder(folderUri, removeDocumentsFromLibrary = true)

            assertTrue(result is StorageResult.Success)
            assertTrue(fakeFolderDao.getAllFolders().isEmpty())
            assertEquals(1, fakeDao.count())
            assertTrue(fakeDao.getByUri(singleUri.value) != null)
            assertTrue(fakeDao.getByUri(docUri.value) == null)
            assertTrue("Original file in storage must remain untouched", fakeGateway.exists(docUri))
        }

    @Test
    fun `20_reauthorizing existing folder preserves addedAtEpochMs and marks missing files unavailable`() =
        runTest(testDispatcher) {
            val folderUri = DocumentUri("content://provider/tree/reauth")
            val keptUri = DocumentUri("content://provider/tree/reauth/kept.pdf")
            val deletedUri = DocumentUri("content://provider/tree/reauth/deleted.pdf")

            fakeGateway.putFileInFolder(folderUri, keptUri, "kept.pdf")
            fakeGateway.putFileInFolder(folderUri, deletedUri, "deleted.pdf")
            repository.authorizeAndSyncFolder(folderUri)

            val originalAddedAt = 1_650_000_000_000L
            fakeFolderDao.upsert(
                fakeFolderDao.getByUri(folderUri.value)!!.copy(addedAtEpochMs = originalAddedAt)
            )
            repository.setFavorite(deletedUri, true)
            fakeGateway.deleteFileExternally(deletedUri)

            val result = repository.authorizeAndSyncFolder(folderUri)
            assertTrue(result is StorageResult.Success)

            val updatedFolder = fakeFolderDao.getByUri(folderUri.value)!!
            assertEquals(originalAddedAt, updatedFolder.addedAtEpochMs)
            assertTrue(fakeDao.getByUri(keptUri.value)!!.isAvailable)
            val missingRecord = fakeDao.getByUri(deletedUri.value)!!
            assertFalse("Missing file must be marked unavailable on re-authorization", missingRecord.isAvailable)
            assertTrue("Favorite flag must be preserved", missingRecord.isFavorite)
        }

    @Test
    fun `21_prepareShare returns payload for accessible content uri`() = runTest(testDispatcher) {
        val uri = DocumentUri("content://provider/docs/shareable.pdf")
        fakeGateway.putFile(uri, "shareable.pdf")
        repository.importDocument(uri)

        val result = repository.prepareShare(uri)
        assertTrue(result is StorageResult.Success)
        val payload = (result as StorageResult.Success).data
        assertEquals(uri, payload.uri)
        assertEquals("shareable.pdf", payload.displayName)
        assertEquals("application/pdf", payload.mimeType)
    }

    @Test
    fun `22_prepareShare rejects non-content file uri safely`() = runTest(testDispatcher) {
        val fileUri = DocumentUri("file:///storage/emulated/0/secret.pdf")
        fakeGateway.putFile(fileUri, "secret.pdf")
        repository.importDocument(fileUri, takePersistablePermission = false)

        val result = repository.prepareShare(fileUri)
        assertTrue(result is StorageResult.Failure)
        assertEquals(StorageErrorCode.INVALID_URI, (result as StorageResult.Failure).error.code)
    }

    @Test
    fun `23_prepareShare marks document unavailable when deleted or permission revoked`() =
        runTest(testDispatcher) {
            val deletedUri = DocumentUri("content://provider/docs/gone.pdf")
            val revokedUri = DocumentUri("content://provider/docs/revoked_share.pdf")
            fakeGateway.putFile(deletedUri, "gone.pdf")
            fakeGateway.putFile(revokedUri, "revoked_share.pdf")

            repository.importDocument(deletedUri)
            repository.importDocument(revokedUri)

            fakeGateway.deleteFileExternally(deletedUri)
            fakeGateway.revokedUris.add(revokedUri)

            val deletedResult = repository.prepareShare(deletedUri)
            assertTrue(deletedResult is StorageResult.Failure)
            assertEquals(StorageErrorCode.FILE_NOT_FOUND, (deletedResult as StorageResult.Failure).error.code)
            assertFalse(fakeDao.getByUri(deletedUri.value)!!.isAvailable)

            val revokedResult = repository.prepareShare(revokedUri)
            assertTrue(revokedResult is StorageResult.Failure)
            assertEquals(StorageErrorCode.PERMISSION_REVOKED, (revokedResult as StorageResult.Failure).error.code)
            assertFalse(fakeDao.getByUri(revokedUri.value)!!.isAvailable)
        }

    @Test
    fun `24_operations record SUCCESS and FAILURE entries with sourceUri and outputUri`() =
        runTest(testDispatcher) {
            val docUri = DocumentUri("content://provider/docs/contract.pdf")
            val missingUri = DocumentUri("content://provider/docs/missing.pdf")
            val folderUri = DocumentUri("content://provider/tree/legal")
            fakeGateway.putFile(docUri, "contract.pdf", sizeBytes = 4096L)
            fakeGateway.putFileInFolder(
                folderUri = folderUri,
                fileUri = DocumentUri("content://provider/tree/legal/a.pdf"),
                name = "a.pdf",
                sizeBytes = 1024L
            )

            assertTrue(repository.importDocument(docUri) is StorageResult.Success)
            assertTrue(repository.importDocument(missingUri) is StorageResult.Failure)
            assertTrue(repository.authorizeAndSyncFolder(folderUri) is StorageResult.Success)
            assertTrue(repository.syncAuthorizedFolders() is StorageResult.Success)
            assertTrue(repository.prepareShare(docUri) is StorageResult.Success)
            val renamed = repository.renameDocument(docUri, "contract_v2.pdf")
            assertTrue(renamed is StorageResult.Success)
            val renamedUri = (renamed as StorageResult.Success).data.uri
            assertTrue(repository.markAsOpened(renamedUri) is StorageResult.Success)
            assertTrue(repository.removeFromLibrary(renamedUri) is StorageResult.Success)
            assertTrue(repository.removeAuthorizedFolder(folderUri, removeDocumentsFromLibrary = true) is StorageResult.Success)

            val recorded = fakeHistoryRepository.recordedEntries()
            assertEquals(9, recorded.size)

            assertEquals(OperationType.IMPORT_DOCUMENT, recorded[0].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[0].status)
            assertEquals(docUri.value, recorded[0].sourceUri)
            assertNull(recorded[0].outputUri)

            assertEquals(OperationType.IMPORT_DOCUMENT, recorded[1].operationType)
            assertEquals(OperationStatus.FAILURE, recorded[1].status)
            assertEquals(missingUri.value, recorded[1].sourceUri)

            assertEquals(OperationType.AUTHORIZE_FOLDER, recorded[2].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[2].status)
            assertEquals(folderUri.value, recorded[2].sourceUri)

            assertEquals(OperationType.SYNC_FOLDERS, recorded[3].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[3].status)

            assertEquals(OperationType.SHARE_DOCUMENT, recorded[4].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[4].status)
            assertEquals(docUri.value, recorded[4].sourceUri)

            assertEquals(OperationType.RENAME_DOCUMENT, recorded[5].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[5].status)
            assertEquals(docUri.value, recorded[5].sourceUri)
            assertEquals(renamedUri.value, recorded[5].outputUri)

            assertEquals(OperationType.OPEN_DOCUMENT, recorded[6].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[6].status)
            assertEquals(renamedUri.value, recorded[6].sourceUri)

            assertEquals(OperationType.REMOVE_FROM_LIBRARY, recorded[7].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[7].status)
            assertEquals(renamedUri.value, recorded[7].sourceUri)

            assertEquals(OperationType.REMOVE_FOLDER, recorded[8].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[8].status)
            assertEquals(folderUri.value, recorded[8].sourceUri)
        }

    @Test
    fun `25_markAsOpened on unimported document does not double record IMPORT_DOCUMENT and OPEN_DOCUMENT`() =
        runTest(testDispatcher) {
            val uri = DocumentUri("content://provider/docs/direct_open.pdf")
            fakeGateway.putFile(uri, "direct_open.pdf", sizeBytes = 2048L)

            val result = repository.markAsOpened(uri)
            assertTrue(result is StorageResult.Success)

            val recorded = fakeHistoryRepository.recordedEntries()
            assertEquals(1, recorded.size)
            assertEquals(OperationType.OPEN_DOCUMENT, recorded[0].operationType)
            assertEquals(OperationStatus.SUCCESS, recorded[0].status)
            assertEquals(uri.value, recorded[0].sourceUri)
        }

    @Test
    fun `26_history recording failure does not disrupt import, rename, or share`() =
        runTest(testDispatcher) {
            val uri = DocumentUri("content://provider/docs/resilient.pdf")
            fakeGateway.putFile(uri, "resilient.pdf", sizeBytes = 1024L)
            fakeHistoryRepository.throwOnRecord = true

            val imported = repository.importDocument(uri)
            assertTrue(imported is StorageResult.Success)

            val share = repository.prepareShare(uri)
            assertTrue(share is StorageResult.Success)

            val renamed = repository.renameDocument(uri, "resilient_renamed.pdf")
            assertTrue(renamed is StorageResult.Success)
            assertEquals("resilient_renamed.pdf", (renamed as StorageResult.Success).data.displayName)
        }

    @Test
    fun `27_internal availability checks do not flood operation history`() =
        runTest(testDispatcher) {
            val uri = DocumentUri("content://provider/docs/checked.pdf")
            fakeGateway.putFile(uri, "checked.pdf", sizeBytes = 1024L)
            repository.importDocument(uri)
            fakeHistoryRepository.clearRecorded()

            assertTrue(repository.verifyDocumentAvailability(uri) is StorageResult.Success)
            assertTrue(repository.verifyAllDocumentsAvailability() is StorageResult.Success)

            assertEquals(0, fakeHistoryRepository.recordedEntries().size)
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

        override suspend fun deleteBySourceFolder(sourceType: String, folderUri: String) {
            items.value = items.value.filterNot {
                it.sourceType == sourceType && it.sourceFolderUri == folderUri
            }
        }
    }

    private class FakeAuthorizedFolderDao : AuthorizedFolderDao {
        private val folders = MutableStateFlow<List<AuthorizedFolderEntity>>(emptyList())

        override fun observeFolders(): Flow<List<AuthorizedFolderEntity>> = folders
        override suspend fun getByUri(uri: String): AuthorizedFolderEntity? =
            folders.value.firstOrNull { it.uri == uri }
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

    private class FakeOperationHistoryRepository : OperationHistoryRepository {
        private val entries = MutableStateFlow<List<OperationHistoryEntry>>(emptyList())
        private var nextId = 1L
        var throwOnRecord: Boolean = false

        fun recordedEntries(): List<OperationHistoryEntry> = entries.value
        fun clearRecorded() {
            entries.value = emptyList()
        }

        override fun observeHistory(
            operationType: OperationType?,
            status: OperationStatus?,
            searchQuery: String
        ): Flow<List<OperationHistoryEntry>> = entries.map { list ->
            list.filter {
                (operationType == null || it.operationType == operationType) &&
                    (status == null || it.status == status)
            }
        }

        override suspend fun getEntryById(id: Long): StorageResult<OperationHistoryEntry?> =
            StorageResult.Success(entries.value.firstOrNull { it.id == id })

        override suspend fun recordOperation(
            operationType: OperationType,
            sourceUri: String,
            outputUri: String?,
            status: OperationStatus,
            createdAtEpochMs: Long
        ): StorageResult<Long> {
            if (throwOnRecord) {
                return StorageResult.Failure(
                    StorageError(StorageErrorCode.IO_ERROR, "Simulated history DB failure")
                )
            }
            val id = nextId++
            entries.value = entries.value + OperationHistoryEntry(
                id = id,
                operationType = operationType,
                sourceUri = sourceUri,
                outputUri = outputUri,
                status = status,
                createdAtEpochMs = createdAtEpochMs
            )
            return StorageResult.Success(id)
        }

        override suspend fun recordSafely(
            operationType: OperationType,
            sourceUri: String,
            outputUri: String?,
            status: OperationStatus,
            createdAtEpochMs: Long
        ) {
            // Simulate resilience: even if DB fails, never throw to caller
            if (throwOnRecord) return
            recordOperation(operationType, sourceUri, outputUri, status, createdAtEpochMs)
        }

        override suspend fun deleteEntry(id: Long): StorageResult<Unit> {
            entries.value = entries.value.filterNot { it.id == id }
            return StorageResult.Success(Unit)
        }

        override suspend fun clearHistory(): StorageResult<Unit> {
            entries.value = emptyList()
            return StorageResult.Success(Unit)
        }
    }
}
