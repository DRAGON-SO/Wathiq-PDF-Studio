package com.wathiq.pdfstudio.core.pdfengine.contract

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.OperationResult
import kotlinx.coroutines.flow.Flow

data class PdfDocumentMetadata(
    val pageCount: Int,
    val title: String? = null,
    val author: String? = null,
    val isEncrypted: Boolean = false
)

data class PdfPageRenderRequest(
    val sourceUri: DocumentUri,
    val pageIndex: Int,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
    val scale: Float = 1.0f,
    val password: String? = null
)

data class RenderedPageFrame(
    val pageIndex: Int,
    val widthPx: Int,
    val heightPx: Int,
    val argbPixels: IntArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RenderedPageFrame) return false
        return pageIndex == other.pageIndex &&
            widthPx == other.widthPx &&
            heightPx == other.heightPx &&
            argbPixels.contentEquals(other.argbPixels)
    }

    override fun hashCode(): Int {
        var result = pageIndex
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        result = 31 * result + argbPixels.contentHashCode()
        return result
    }
}

data class TextSearchHit(
    val pageIndex: Int,
    val snippet: String
)

interface PdfRenderingEngine {
    val engineId: String
    suspend fun inspectDocument(uri: DocumentUri, password: String? = null): OperationResult<PdfDocumentMetadata>
    suspend fun renderPage(request: PdfPageRenderRequest): OperationResult<RenderedPageFrame>
    suspend fun extractPageText(uri: DocumentUri, pageIndex: Int, password: String? = null): OperationResult<String>
    fun search(uri: DocumentUri, query: String, password: String? = null): Flow<TextSearchHit>
}
