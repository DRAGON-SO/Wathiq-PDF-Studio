package com.wathiq.pdfstudio.core.security.contract

import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.OperationProgress
import com.wathiq.pdfstudio.core.common.model.OperationRequest
import kotlinx.coroutines.flow.Flow
import java.util.UUID

enum class EncryptionAlgorithm {
    AES_128,
    AES_256
}

data class PdfPermissions(
    val allowPrinting: Boolean = true,
    val allowCopying: Boolean = false,
    val allowModifying: Boolean = false,
    val allowAnnotations: Boolean = true
)

data class EncryptPdfRequest(
    override val sourceUri: DocumentUri,
    val userPassword: String,
    val ownerPassword: String,
    val algorithm: EncryptionAlgorithm = EncryptionAlgorithm.AES_256,
    val permissions: PdfPermissions = PdfPermissions(),
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

data class DecryptPdfRequest(
    override val sourceUri: DocumentUri,
    val password: String,
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

data class RedactionRegion(
    val pageIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class RedactPdfRequest(
    override val sourceUri: DocumentUri,
    val regions: List<RedactionRegion>,
    val scrubMetadata: Boolean = true,
    val rasterizeComplexPages: Boolean = true,
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

data class DigitalSignRequest(
    override val sourceUri: DocumentUri,
    val certificateUri: DocumentUri,
    val certificatePassword: String,
    val reason: String = "",
    val location: String = "",
    override val outputUri: DocumentUri,
    override val preserveOriginal: Boolean = true,
    override val requestId: String = UUID.randomUUID().toString()
) : OperationRequest

interface PdfSecurityEngine {
    val engineId: String
    fun encrypt(request: EncryptPdfRequest): Flow<OperationProgress<DocumentUri>>
    fun decrypt(request: DecryptPdfRequest): Flow<OperationProgress<DocumentUri>>
    fun redact(request: RedactPdfRequest): Flow<OperationProgress<DocumentUri>>
    fun sign(request: DigitalSignRequest): Flow<OperationProgress<DocumentUri>>
}
