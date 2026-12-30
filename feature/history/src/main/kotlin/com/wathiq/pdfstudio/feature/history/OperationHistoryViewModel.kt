package com.wathiq.pdfstudio.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wathiq.pdfstudio.core.common.model.OperationHistoryEntry
import com.wathiq.pdfstudio.core.common.model.OperationStatus
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.storage.repository.OperationHistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.net.URLDecoder
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
 * Active history filter. A null dimension means "all" for that dimension.
 * Filtering is applied by the repository/DAO, so every combination
 * returns the latest 100 entries matching the active filter(s).
 */
data class OperationHistoryFilter(
    val type: OperationType? = null,
    val status: OperationStatus? = null
) {
    val isActive: Boolean get() = type != null || status != null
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

    init {
        observe()
    }

    /** Restarts collection for the current filter after a failure. */
    fun retry() {
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    /** Selects a type filter, or null for all types. Keeps the status filter. */
    fun selectType(type: OperationType?) {
        if (_filter.value.type == type) return
        _filter.value = _filter.value.copy(type = type)
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    /** Selects a status filter, or null for all statuses. Keeps the type filter. */
    fun selectStatus(status: OperationStatus?) {
        if (_filter.value.status == status) return
        _filter.value = _filter.value.copy(status = status)
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    /** Clears both dimensions and returns to showing all operations. */
    fun clearFilters() {
        if (!_filter.value.isActive) return
        _filter.value = OperationHistoryFilter()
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
        repository.observeHistory(operationType = filter.type, status = filter.status)
}

private fun OperationHistoryEntry.toItem(): OperationHistoryItem = OperationHistoryItem(
    id = id,
    operationType = operationType,
    status = status,
    createdAtEpochMs = createdAtEpochMs,
    displayName = extractDisplayName(outputUri) ?: extractDisplayName(sourceUri)
)

/**
 * Best-effort, safe display-name extraction from a stored URI.
 * SAF document URIs usually end with an encoded path such as
 * `primary%3ADownload%2Ffile.pdf`; anything that does not decode to a
 * plausible short name returns null and the screen shows a generic label.
 * Synthetic URIs (for example `wathiq://library/authorized_folders`)
 * deliberately yield null.
 */
internal fun extractDisplayName(uri: String?): String? {
    if (uri.isNullOrBlank()) return null
    if (uri.startsWith("wathiq://")) return null
    val decoded = try {
        URLDecoder.decode(uri, "UTF-8")
    } catch (t: Throwable) {
        return null
    }
    val name = decoded
        .substringAfterLast('/')
        .substringAfterLast(':')
        .trim()
    if (name.isEmpty() || name.length > 255) return null
    if (name.contains("://") || name.any { it.isISOControl() }) return null
    return name
}
