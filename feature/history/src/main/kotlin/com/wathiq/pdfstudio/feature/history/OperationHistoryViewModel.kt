package com.wathiq.pdfstudio.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wathiq.pdfstudio.core.common.model.OperationHistoryEntry
import com.wathiq.pdfstudio.core.common.model.OperationStatus
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.common.model.extractOperationFileName
import com.wathiq.pdfstudio.core.storage.repository.OperationHistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One history row as the screen renders it; no database types leak into Compose. */
data class OperationHistoryItem(
    val id: Long,
    val operationType: OperationType,
    val status: OperationStatus,
    val createdAtEpochMs: Long,
    /** Safely derived display name, or null when the URI carries none. */
    val displayName: String?
)

/**
 * Active history filter. A null type/status means "all" for that
 * dimension and a blank [query] adds no text condition. Every condition
 * is independent: clearing one leaves the others untouched. Filtering
 * and search are applied by the repository/DAO, so every combination
 * returns the latest 100 entries matching the active condition(s).
 */
data class OperationHistoryFilter(
    val type: OperationType? = null,
    val status: OperationStatus? = null,
    val query: String = ""
) {
    val isActive: Boolean get() = type != null || status != null || query.isNotBlank()
    val hasTypeOrStatus: Boolean get() = type != null || status != null
}

sealed interface OperationHistoryUiState {
    data object Loading : OperationHistoryUiState
    /** No operations recorded at all (no filter active). */
    data object Empty : OperationHistoryUiState
    /** A filter is active but nothing matches it; distinct from [Empty] and [Error]. */
    data object NoResults : OperationHistoryUiState
    data class Content(val items: List<OperationHistoryItem>) : OperationHistoryUiState
    data object Error : OperationHistoryUiState
}

/** Operation types actually recorded today, offered as filter options. */
val filterableOperationTypes: List<OperationType> = listOf(
    OperationType.IMPORT_DOCUMENT,
    OperationType.OPEN_DOCUMENT,
    OperationType.RENAME_DOCUMENT,
    OperationType.SHARE_DOCUMENT,
    OperationType.AUTHORIZE_FOLDER,
    OperationType.REMOVE_FOLDER,
    OperationType.SYNC_FOLDERS,
    OperationType.REMOVE_FROM_LIBRARY
)

/** Statuses offered as filter options; UNKNOWN is deliberately excluded. */
val filterableOperationStatuses: List<OperationStatus> = listOf(
    OperationStatus.SUCCESS,
    OperationStatus.FAILURE,
    OperationStatus.IN_PROGRESS,
    OperationStatus.CANCELLED
)

@HiltViewModel
class OperationHistoryViewModel @Inject constructor(
    private val repository: OperationHistoryRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow<OperationHistoryUiState>(OperationHistoryUiState.Loading)
    val uiState: StateFlow<OperationHistoryUiState> = _uiState.asStateFlow()

    private val _filter = MutableStateFlow(OperationHistoryFilter())
    val filter: StateFlow<OperationHistoryFilter> = _filter.asStateFlow()

    private var collectJob: Job? = null
    private var searchJob: Job? = null

    init {
        observe()
    }

    /** Restarts collection for the current search and filters after a failure. */
    fun retry() {
        searchJob?.cancel()
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    /**
     * Updates the search text immediately for the field, cancels any
     * in-flight collection so stale results cannot appear, and only
     * queries after a short debounce. Type/status filters are kept.
     */
    fun onSearchQueryChange(query: String) {
        if (_filter.value.query == query) return
        _filter.value = _filter.value.copy(query = query)
        searchJob?.cancel()
        collectJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            _uiState.value = OperationHistoryUiState.Loading
            observe()
        }
    }

    /** Clears only the search text, keeping type/status filters. */
    fun clearSearch() {
        if (_filter.value.query.isEmpty()) return
        searchJob?.cancel()
        _filter.value = _filter.value.copy(query = "")
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    /** Selects a type filter, or null for all types. Keeps the status filter. */
    fun selectType(type: OperationType?) {
        if (_filter.value.type == type) return
        searchJob?.cancel()
        _filter.value = _filter.value.copy(type = type)
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    /** Selects a status filter, or null for all statuses. Keeps the type filter. */
    fun selectStatus(status: OperationStatus?) {
        if (_filter.value.status == status) return
        searchJob?.cancel()
        _filter.value = _filter.value.copy(status = status)
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    /** Clears type and status only, keeping any search text. */
    fun clearFilters() {
        if (!_filter.value.hasTypeOrStatus) return
        searchJob?.cancel()
        _filter.value = _filter.value.copy(type = null, status = null)
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    private fun observe() {
        collectJob?.cancel()
        val activeFilter = _filter.value
        collectJob = viewModelScope.launch {
            try {
                // Each repository flow returns the latest 100 entries
                // matching the active filter(s), newest first.
                historyFlow(activeFilter).collect { entries ->
                    _uiState.value = when {
                        entries.isNotEmpty() ->
                            OperationHistoryUiState.Content(entries.map { it.toItem() })
                        activeFilter.isActive -> OperationHistoryUiState.NoResults
                        else -> OperationHistoryUiState.Empty
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                // A read failure is shown as Error, never as an empty list.
                _uiState.value = OperationHistoryUiState.Error
            }
        }
    }

    private fun historyFlow(filter: OperationHistoryFilter) =
        repository.observeHistory(
            operationType = filter.type,
            status = filter.status,
            searchQuery = filter.query
        )

    companion object {
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}

private fun OperationHistoryEntry.toItem(): OperationHistoryItem = OperationHistoryItem(
    id = id,
    operationType = operationType,
    status = status,
    createdAtEpochMs = createdAtEpochMs,
    displayName = this.displayName
)

/** Delegates to the shared safe extraction in core:common. */
internal fun extractDisplayName(uri: String?): String? = extractOperationFileName(uri)
