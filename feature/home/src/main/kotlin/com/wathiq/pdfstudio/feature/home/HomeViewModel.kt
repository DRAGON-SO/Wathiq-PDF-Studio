package com.wathiq.pdfstudio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wathiq.pdfstudio.core.common.model.AuthorizedFolder
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.ManagedDocument
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import com.wathiq.pdfstudio.core.storage.repository.DocumentRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private data class HomeControlsState(
    val searchQuery: String = "",
    val selectedFilter: HomeFilter = HomeFilter.ALL,
    val selectedSort: DocumentSortOption = DocumentSortOption.DATE_DESC,
    val selectedFolderFilter: DocumentUri? = null,
    val isLoading: Boolean = true,
    val isSyncing: Boolean = false,
    val isBusy: Boolean = false,
    val renameTarget: ManagedDocument? = null,
    val renameError: HomeUiMessage? = null,
    val removeDocumentTarget: ManagedDocument? = null,
    val removeFolderTarget: AuthorizedFolder? = null,
    val errorMessage: HomeUiMessage? = null
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val documentRepository: DocumentRepository
) : ViewModel() {

    private val controls = MutableStateFlow(HomeControlsState())

    private val _events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HomeEvent> = _events.asSharedFlow()

    val uiState: StateFlow<HomeUiState> = combine(
        documentRepository.observeAllDocuments().onEach {
            controls.update { current ->
                if (current.isLoading) current.copy(isLoading = false) else current
            }
        },
        documentRepository.observeRecentDocuments(),
        documentRepository.observeFavorites(),
        documentRepository.observeAuthorizedFolders(),
        controls
    ) { allDocs, recentDocs, favoriteDocs, folders, ctrl ->
        val validFolderFilter = ctrl.selectedFolderFilter?.takeIf { selected ->
            folders.any { it.uri == selected }
        }
        val unavailableDocs = allDocs.filterNot { it.isAvailable }
        val displayed = filterAndSortDocuments(
            allDocuments = allDocs,
            recentDocuments = recentDocs,
            favoriteDocuments = favoriteDocs,
            filter = ctrl.selectedFilter,
            folderFilter = validFolderFilter,
            searchQuery = ctrl.searchQuery,
            sortOption = ctrl.selectedSort
        )

        HomeUiState(
            isLoading = ctrl.isLoading,
            isSyncing = ctrl.isSyncing,
            isBusy = ctrl.isBusy,
            allDocuments = allDocs,
            recentDocuments = recentDocs,
            favoriteDocuments = favoriteDocs,
            unavailableDocuments = unavailableDocs,
            authorizedFolders = folders,
            displayedDocuments = displayed,
            searchQuery = ctrl.searchQuery,
            selectedFilter = ctrl.selectedFilter,
            selectedSort = ctrl.selectedSort,
            selectedFolderFilter = validFolderFilter,
            renameTarget = ctrl.renameTarget,
            renameError = ctrl.renameError,
            removeDocumentTarget = ctrl.removeDocumentTarget,
            removeFolderTarget = ctrl.removeFolderTarget,
            errorMessage = ctrl.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun selectFilter(filter: HomeFilter) {
        controls.update { it.copy(selectedFilter = filter) }
    }

    fun selectSortOption(option: DocumentSortOption) {
        controls.update { it.copy(selectedSort = option) }
    }

    fun toggleFolderFilter(folderUri: DocumentUri) {
        controls.update { current ->
            val next = if (current.selectedFolderFilter == folderUri) null else folderUri
            current.copy(selectedFolderFilter = next)
        }
    }

    fun clearFilters() {
        controls.update {
            it.copy(
                searchQuery = "",
                selectedFilter = HomeFilter.ALL,
                selectedFolderFilter = null
            )
        }
    }

    fun clearError() {
        controls.update { it.copy(errorMessage = null) }
    }

    fun importDocument(uri: DocumentUri) {
        viewModelScope.launch {
            controls.update { it.copy(isBusy = true, errorMessage = null) }
            when (val result = documentRepository.importDocument(uri)) {
                is StorageResult.Success -> {
                    _events.tryEmit(HomeEvent.ShowMessage(HomeUiMessage.Imported(result.data.displayName)))
                }
                is StorageResult.Failure -> {
                    handleError(result.error)
                }
            }
            controls.update { it.copy(isBusy = false) }
        }
    }

    fun authorizeFolder(folderUri: DocumentUri) {
        viewModelScope.launch {
            controls.update { it.copy(isSyncing = true, errorMessage = null) }
            when (val result = documentRepository.authorizeAndSyncFolder(folderUri)) {
                is StorageResult.Success -> {
                    val folderName = uiState.value.authorizedFolders
                        .firstOrNull { it.uri == folderUri }
                        ?.displayName
                        ?: folderUri.value.substringAfterLast('/').ifBlank { "Folder" }
                    _events.tryEmit(
                        HomeEvent.ShowMessage(
                            HomeUiMessage.FolderAuthorized(
                                displayName = folderName,
                                importedCount = result.data.size
                            )
                        )
                    )
                }
                is StorageResult.Failure -> {
                    handleError(result.error)
                }
            }
            controls.update { it.copy(isSyncing = false) }
        }
    }

    fun syncLibrary() {
        if (controls.value.isSyncing) return
        viewModelScope.launch {
            controls.update { it.copy(isSyncing = true, errorMessage = null) }
            val folderSyncResult = documentRepository.syncAuthorizedFolders()
            val availabilityResult = documentRepository.verifyAllDocumentsAvailability()

            when (availabilityResult) {
                is StorageResult.Success -> {
                    val report = availabilityResult.data
                    _events.tryEmit(
                        HomeEvent.ShowMessage(
                            HomeUiMessage.Synced(
                                availableCount = report.availableCount,
                                unavailableCount = report.unavailableCount,
                                permissionRevokedCount = report.permissionRevokedCount,
                                transientErrorCount = report.transientErrorCount
                            )
                        )
                    )
                    if (folderSyncResult is StorageResult.Failure &&
                        folderSyncResult.error.code == StorageErrorCode.IO_ERROR
                    ) {
                        controls.update { it.copy(errorMessage = HomeUiMessage.Error(folderSyncResult.error)) }
                    }
                }
                is StorageResult.Failure -> {
                    handleError(availabilityResult.error)
                }
            }
            controls.update { it.copy(isSyncing = false) }
        }
    }

    fun verifyDocumentAvailability(document: ManagedDocument) {
        viewModelScope.launch {
            controls.update { it.copy(isBusy = true, errorMessage = null) }
            when (val result = documentRepository.verifyDocumentAvailability(document.uri)) {
                is StorageResult.Success -> {
                    val message = if (result.data) {
                        HomeUiMessage.DocumentAvailable(document.displayName)
                    } else {
                        HomeUiMessage.DocumentUnavailable(document.displayName)
                    }
                    _events.tryEmit(HomeEvent.ShowMessage(message))
                }
                is StorageResult.Failure -> handleError(result.error)
            }
            controls.update { it.copy(isBusy = false) }
        }
    }

    fun onDocumentClicked(document: ManagedDocument) {
        viewModelScope.launch {
            controls.update { it.copy(isBusy = true, errorMessage = null) }
            when (val result = documentRepository.markAsOpened(document.uri)) {
                is StorageResult.Success -> {
                    _events.tryEmit(HomeEvent.OpenDocument(document.copy(isAvailable = true)))
                }
                is StorageResult.Failure -> {
                    if (result.error.code == StorageErrorCode.FILE_NOT_FOUND ||
                        result.error.code == StorageErrorCode.PERMISSION_REVOKED
                    ) {
                        _events.tryEmit(HomeEvent.ShowMessage(HomeUiMessage.DocumentUnavailable(document.displayName)))
                    } else {
                        handleError(result.error)
                    }
                }
            }
            controls.update { it.copy(isBusy = false) }
        }
    }

    fun toggleFavorite(document: ManagedDocument) {
        val nextFavorite = !document.isFavorite
        viewModelScope.launch {
            when (val result = documentRepository.setFavorite(document.uri, nextFavorite)) {
                is StorageResult.Success -> {
                    _events.tryEmit(
                        HomeEvent.ShowMessage(
                            HomeUiMessage.FavoriteUpdated(document.displayName, nextFavorite)
                        )
                    )
                }
                is StorageResult.Failure -> handleError(result.error)
            }
        }
    }

    fun requestRename(document: ManagedDocument) {
        controls.update { it.copy(renameTarget = document, renameError = null) }
    }

    fun dismissRenameDialog() {
        controls.update { it.copy(renameTarget = null, renameError = null) }
    }

    fun confirmRename(newName: String) {
        val target = controls.value.renameTarget ?: return
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            controls.update { it.copy(renameError = HomeUiMessage.BlankRenameName) }
            return
        }

        viewModelScope.launch {
            controls.update { it.copy(isBusy = true, renameError = null) }
            when (val result = documentRepository.renameDocument(target.uri, trimmed)) {
                is StorageResult.Success -> {
                    controls.update { it.copy(renameTarget = null, renameError = null) }
                    _events.tryEmit(HomeEvent.ShowMessage(HomeUiMessage.Renamed(result.data.displayName)))
                }
                is StorageResult.Failure -> {
                    controls.update { it.copy(renameError = HomeUiMessage.Error(result.error)) }
                    _events.tryEmit(HomeEvent.ShowMessage(HomeUiMessage.Error(result.error)))
                }
            }
            controls.update { it.copy(isBusy = false) }
        }
    }

    fun requestShare(document: ManagedDocument) {
        viewModelScope.launch {
            controls.update { it.copy(isBusy = true, errorMessage = null) }
            when (val result = documentRepository.prepareShare(document.uri)) {
                is StorageResult.Success -> {
                    _events.tryEmit(HomeEvent.ShareDocument(result.data))
                }
                is StorageResult.Failure -> {
                    handleError(result.error)
                }
            }
            controls.update { it.copy(isBusy = false) }
        }
    }

    fun requestRemoveFromLibrary(document: ManagedDocument) {
        controls.update { it.copy(removeDocumentTarget = document) }
    }

    fun dismissRemoveDocumentDialog() {
        controls.update { it.copy(removeDocumentTarget = null) }
    }

    fun confirmRemoveFromLibrary() {
        val target = controls.value.removeDocumentTarget ?: return
        viewModelScope.launch {
            controls.update { it.copy(isBusy = true, removeDocumentTarget = null) }
            when (val result = documentRepository.removeFromLibrary(target.uri)) {
                is StorageResult.Success -> {
                    _events.tryEmit(HomeEvent.ShowMessage(HomeUiMessage.RemovedFromLibrary(target.displayName)))
                }
                is StorageResult.Failure -> handleError(result.error)
            }
            controls.update { it.copy(isBusy = false) }
        }
    }

    fun requestRemoveFolder(folder: AuthorizedFolder) {
        controls.update { it.copy(removeFolderTarget = folder) }
    }

    fun dismissRemoveFolderDialog() {
        controls.update { it.copy(removeFolderTarget = null) }
    }

    fun confirmRemoveFolder(removeLinkedDocuments: Boolean) {
        val target = controls.value.removeFolderTarget ?: return
        viewModelScope.launch {
            controls.update {
                it.copy(
                    isBusy = true,
                    removeFolderTarget = null,
                    selectedFolderFilter = if (it.selectedFolderFilter == target.uri) null else it.selectedFolderFilter
                )
            }
            when (
                val result = documentRepository.removeAuthorizedFolder(
                    folderUri = target.uri,
                    removeDocumentsFromLibrary = removeLinkedDocuments
                )
            ) {
                is StorageResult.Success -> {
                    _events.tryEmit(
                        HomeEvent.ShowMessage(
                            HomeUiMessage.FolderRemoved(
                                displayName = target.displayName,
                                removedLinkedDocuments = removeLinkedDocuments
                            )
                        )
                    )
                }
                is StorageResult.Failure -> handleError(result.error)
            }
            controls.update { it.copy(isBusy = false) }
        }
    }

    fun reportShareLaunchFailed() {
        _events.tryEmit(HomeEvent.ShowMessage(HomeUiMessage.ShareFailed))
    }

    private fun handleError(error: com.wathiq.pdfstudio.core.common.model.StorageError) {
        val msg = HomeUiMessage.Error(error)
        controls.update { it.copy(errorMessage = msg) }
        _events.tryEmit(HomeEvent.ShowMessage(msg))
    }
}
