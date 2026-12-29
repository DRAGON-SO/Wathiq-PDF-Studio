package com.wathiq.pdfstudio.core.pdfengine.contract

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.OperationProgress
import com.wathiq.pdfstudio.core.common.model.OperationRequest
import kotlinx.coroutines.flow.Flow
import java.util.UUID

data class MergePdfRequest(
    override val sourceUri: DocumentUri,
    val additionalUris: List<DocumentUri>,
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

data class SplitPdfRequest(
    override val sourceUri: DocumentUri,
    val pageRanges: List<IntRange>,
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

data class ExtractPagesRequest(
    override val sourceUri: DocumentUri,
    val pageIndices: List<Int>,
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

data class RotatePagesRequest(
    override val sourceUri: DocumentUri,
    val rotationsDegrees: Map<Int, Int>,
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

enum class CompressionLevel {
    LOW,
    MEDIUM,
    HIGH
}

data class CompressPdfRequest(
    override val sourceUri: DocumentUri,
    val level: CompressionLevel,
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

interface PdfProcessingEngine {
    val engineId: String
    fun merge(request: MergePdfRequest): Flow<OperationProgress<DocumentUri>>
    fun split(request: SplitPdfRequest): Flow<OperationProgress<List<DocumentUri>>>
    fun extractPages(request: ExtractPagesRequest): Flow<OperationProgress<DocumentUri>>
    fun rotatePages(request: RotatePagesRequest): Flow<OperationProgress<DocumentUri>>
    fun compress(request: CompressPdfRequest): Flow<OperationProgress<DocumentUri>>
}
