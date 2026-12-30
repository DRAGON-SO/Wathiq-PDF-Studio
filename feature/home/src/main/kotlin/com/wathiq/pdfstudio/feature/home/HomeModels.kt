package com.wathiq.pdfstudio.feature.home

import com.wathiq.pdfstudio.core.common.model.AuthorizedFolder
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.ManagedDocument
import com.wathiq.pdfstudio.core.common.model.ShareDocumentPayload
import com.wathiq.pdfstudio.core.common.model.StorageError

enum class HomeFilter {
    ALL,
    RECENT,
    FAVORITES,
    UNAVAILABLE
}

enum class DocumentSortOption {
    DATE_DESC,
    NAME_ASC,
    NAME_DESC,
    SIZE_DESC,
    SIZE_ASC
}

sealed interface HomeUiMessage {
    data class Imported(val displayName: String) : HomeUiMessage
    data class FolderAuthorized(val displayName: String, val importedCount: Int) : HomeUiMessage
    data class FolderRemoved(val displayName: String, val removedLinkedDocuments: Boolean) : HomeUiMessage
    data class Synced(
        val availableCount: Int,
        val unavailableCount: Int,
        val permissionRevokedCount: Int,
        val transientErrorCount: Int
    ) : HomeUiMessage
    data class Renamed(val newDisplayName: String) : HomeUiMessage
    data class FavoriteUpdated(val displayName: String, val isFavorite: Boolean) : HomeUiMessage
    data class RemovedFromLibrary(val displayName: String) : HomeUiMessage
    data class DocumentAvailable(val displayName: String) : HomeUiMessage
    data class DocumentUnavailable(val displayName: String) : HomeUiMessage
    data class Error(val error: StorageError) : HomeUiMessage
    data object BlankRenameName : HomeUiMessage
    data object ShareFailed : HomeUiMessage
}

sealed interface HomeEvent {
    data class OpenDocument(val document: ManagedDocument) : HomeEvent
    data class ShareDocument(val payload: ShareDocumentPayload) : HomeEvent
    data class ShowMessage(val message: HomeUiMessage) : HomeEvent
}

data class HomeUiState(
    val isLoading: Boolean = true,
    val isSyncing: Boolean = false,
    val isBusy: Boolean = false,
    val allDocuments: List<ManagedDocument> = emptyList(),
    val recentDocuments: List<ManagedDocument> = emptyList(),
    val favoriteDocuments: List<ManagedDocument> = emptyList(),
    val unavailableDocuments: List<ManagedDocument> = emptyList(),
    val authorizedFolders: List<AuthorizedFolder> = emptyList(),
    val displayedDocuments: List<ManagedDocument> = emptyList(),
    val searchQuery: String = "",
    val selectedFilter: HomeFilter = HomeFilter.ALL,
    val selectedSort: DocumentSortOption = DocumentSortOption.DATE_DESC,
    val selectedFolderFilter: DocumentUri? = null,
    val renameTarget: ManagedDocument? = null,
    val renameError: HomeUiMessage? = null,
    val removeDocumentTarget: ManagedDocument? = null,
    val removeFolderTarget: AuthorizedFolder? = null,
    val errorMessage: HomeUiMessage? = null
) {
    val allCount: Int get() = allDocuments.size
    val recentCount: Int get() = recentDocuments.size
    val favoriteCount: Int get() = favoriteDocuments.size
    val unavailableCount: Int get() = unavailableDocuments.size
    val hasActiveFilters: Boolean
        get() = searchQuery.isNotBlank() ||
            selectedFilter != HomeFilter.ALL ||
            selectedFolderFilter != null
    val isLibraryEmpty: Boolean
        get() = !isLoading && allDocuments.isEmpty() && authorizedFolders.isEmpty()
    val isFilteredEmpty: Boolean
        get() = !isLoading && allDocuments.isNotEmpty() && displayedDocuments.isEmpty()
}

internal fun filterAndSortDocuments(
    allDocuments: List<ManagedDocument>,
    recentDocuments: List<ManagedDocument>,
    favoriteDocuments: List<ManagedDocument>,
    filter: HomeFilter,
    folderFilter: DocumentUri?,
    searchQuery: String,
    sortOption: DocumentSortOption
): List<ManagedDocument> {
    val baseList = when (filter) {
        HomeFilter.ALL -> allDocuments
        HomeFilter.RECENT -> recentDocuments
        HomeFilter.FAVORITES -> favoriteDocuments
        HomeFilter.UNAVAILABLE -> allDocuments.filterNot { it.isAvailable }
    }

    val folderScoped = if (folderFilter != null) {
        baseList.filter { it.sourceFolderUri == folderFilter }
    } else {
        baseList
    }

    val trimmedQuery = searchQuery.trim()
    val searched = if (trimmedQuery.isEmpty()) {
        folderScoped
    } else {
        folderScoped.filter { it.displayName.contains(trimmedQuery, ignoreCase = true) }
    }

    return when (sortOption) {
        DocumentSortOption.DATE_DESC -> searched.sortedWith(
            compareByDescending<ManagedDocument> {
                maxOf(it.lastOpenedAtEpochMs ?: 0L, it.lastModifiedEpochMs, it.addedAtEpochMs)
            }.thenBy { it.displayName.lowercase() }
        )
        DocumentSortOption.NAME_ASC -> searched.sortedWith(
            compareBy<ManagedDocument> { it.displayName.lowercase() }
                .thenByDescending { it.addedAtEpochMs }
        )
        DocumentSortOption.NAME_DESC -> searched.sortedWith(
            compareByDescending<ManagedDocument> { it.displayName.lowercase() }
                .thenByDescending { it.addedAtEpochMs }
        )
        DocumentSortOption.SIZE_DESC -> searched.sortedWith(
            compareByDescending<ManagedDocument> { it.sizeBytes }
                .thenBy { it.displayName.lowercase() }
        )
        DocumentSortOption.SIZE_ASC -> searched.sortedWith(
            compareBy<ManagedDocument> { it.sizeBytes }
                .thenBy { it.displayName.lowercase() }
        )
    }
}
