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

sealed interface OperationHistoryUiState {
    data object Loading : OperationHistoryUiState
    data object Empty : OperationHistoryUiState
    data class Content(val items: List<OperationHistoryItem>) : OperationHistoryUiState
    data object Error : OperationHistoryUiState
}

@HiltViewModel
class OperationHistoryViewModel @Inject constructor(
    private val repository: OperationHistoryRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow<OperationHistoryUiState>(OperationHistoryUiState.Loading)
    val uiState: StateFlow<OperationHistoryUiState> = _uiState.asStateFlow()

    private var collectJob: Job? = null

    init {
        observe()
    }

    /** Restarts collection after a failure; also safe to call while healthy. */
    fun retry() {
        _uiState.value = OperationHistoryUiState.Loading
        observe()
    }

    private fun observe() {
        collectJob?.cancel()
        collectJob = viewModelScope.launch {
            try {
                // observeHistory() already returns the latest 100 entries,
                // newest first, from the existing repository/DAO.
                repository.observeHistory().collect { entries ->
                    _uiState.value = if (entries.isEmpty()) {
                        OperationHistoryUiState.Empty
                    } else {
                        OperationHistoryUiState.Content(entries.map { it.toItem() })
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
