package com.wathiq.pdfstudio.core.common.model

enum class EngineErrorCode {
    FILE_NOT_FOUND,
    OUTPUT_SAME_AS_INPUT,
    PASSWORD_REQUIRED,
    INVALID_PASSWORD,
    CORRUPTED_PDF,
    OUT_OF_MEMORY,
    UNSUPPORTED_FEATURE,
    INSUFFICIENT_STORAGE,
    OCR_DATA_MISSING,
    INVALID_PAGE_RANGE,
    CANCELLED,
    UNKNOWN
}

data class EngineError(
    val code: EngineErrorCode,
    val message: String,
    val cause: Throwable? = null
)

sealed interface OperationResult<out T> {
    data class Success<out T>(
        val data: T,
        val bytesProcessed: Long = 0L,
        val bytesSaved: Long = 0L,
        val summary: String = ""
    ) : OperationResult<T>

    data class Failure(
        val error: EngineError
    ) : OperationResult<Nothing>

    data object Cancelled : OperationResult<Nothing>
}

sealed interface OperationProgress<out T> {
    data object Queued : OperationProgress<Nothing>

    data class Running(
        val progress: Float,
        val currentPage: Int = 0,
        val totalPages: Int = 0,
        val statusMessage: String = ""
    ) : OperationProgress<Nothing> {
        init {
            require(progress in 0f..1f) { "Progress must be between 0.0 and 1.0, was $progress" }
        }
    }

    data class Completed<out T>(
        val result: OperationResult.Success<T>
    ) : OperationProgress<T>

    data class Failed(
        val error: EngineError
    ) : OperationProgress<Nothing>

    data object Cancelled : OperationProgress<Nothing>
}
