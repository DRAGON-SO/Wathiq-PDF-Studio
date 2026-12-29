package com.wathiq.pdfstudio.core.pdfengine.contract

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.OperationProgress
import com.wathiq.pdfstudio.core.common.model.OperationRequest
import kotlinx.coroutines.flow.Flow
import java.util.UUID

enum class OcrLanguage(val isoCode: String) {
    ARABIC("ara"),
    ENGLISH("eng")
}

data class OcrRequest(
    override val sourceUri: DocumentUri,
    val languages: Set<OcrLanguage>,
    val pageIndices: List<Int>? = null,
    override val outputUri: DocumentUri? = null,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

data class OcrPageText(
    val pageIndex: Int,
    val text: String,
    val confidence: Float
)

data class OcrOutput(
    val pages: List<OcrPageText>,
    val searchablePdfUri: DocumentUri? = null
)

interface OcrEngine {
    val engineId: String
    suspend fun isLanguageInstalled(language: OcrLanguage): Boolean
    fun recognize(request: OcrRequest): Flow<OperationProgress<OcrOutput>>
}

enum class ConversionTargetFormat {
    PDF_FROM_IMAGES,
    WORD_DOCX,
    EXCEL_XLSX
}

data class PdfConversionRequest(
    override val sourceUri: DocumentUri,
    val targetFormat: ConversionTargetFormat,
    val additionalInputUris: List<DocumentUri> = emptyList(),
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

interface PdfConversionEngine {
    val engineId: String
    fun convert(request: PdfConversionRequest): Flow<OperationProgress<DocumentUri>>
}

/**
 * Registry contract allowing new or alternative engine implementations to be plugged in
 * without modifying feature/UI modules.
 */
interface PdfEngineRegistry {
    val renderingEngine: PdfRenderingEngine?
    val processingEngine: PdfProcessingEngine?
    val ocrEngine: OcrEngine?
    val conversionEngine: PdfConversionEngine?
}
