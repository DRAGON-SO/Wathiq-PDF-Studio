package com.wathiq.pdfstudio.core.storage.repository

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.OperationStatus
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.common.model.StorageResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified, non-disruptive recorder for DocumentRepository operations.
 * Guarantees that history persistence failures never alter or fail the primary operation result.
 */
@Singleton
class DocumentOperationRecorder @Inject constructor(
    private val historyRepository: OperationHistoryRepository
) {
    suspend fun recordSuccess(
        operationType: OperationType,
        sourceUri: DocumentUri,
        outputUri: DocumentUri? = null
    ) {
        historyRepository.recordSafely(
            operationType = operationType,
            sourceUri = sourceUri.value,
            outputUri = outputUri?.value,
            status = OperationStatus.SUCCESS
        )
    }

    suspend fun recordFailure(
        operationType: OperationType,
        sourceUri: DocumentUri,
        outputUri: DocumentUri? = null
    ) {
        historyRepository.recordSafely(
            operationType = operationType,
            sourceUri = sourceUri.value,
            outputUri = outputUri?.value,
            status = OperationStatus.FAILURE
        )
    }

    suspend fun <T> recordResult(
        operationType: OperationType,
        sourceUri: DocumentUri,
        result: StorageResult<T>,
        outputUriSelector: (T) -> DocumentUri? = { null }
    ): StorageResult<T> {
        when (result) {
            is StorageResult.Success -> {
                recordSuccess(
                    operationType = operationType,
                    sourceUri = sourceUri,
                    outputUri = outputUriSelector(result.data)
                )
            }
            is StorageResult.Failure -> {
                recordFailure(
                    operationType = operationType,
                    sourceUri = sourceUri
                )
            }
        }
        return result
    }
}
