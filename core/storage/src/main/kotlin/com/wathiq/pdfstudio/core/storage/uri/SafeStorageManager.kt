package com.wathiq.pdfstudio.core.storage.uri

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import com.wathiq.pdfstudio.core.common.model.StorageResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import javax.inject.Inject
import javax.inject.Singleton

fun Uri.toDocumentUri(): DocumentUri = DocumentUri(toString())

fun DocumentUri.toAndroidUri(): Uri = Uri.parse(value)

@Singleton
class SafeStorageManager @Inject constructor(
    @ApplicationContext private val context: Context
) : SafStorageGateway {

    companion object {
        const val PDF_MIME_TYPE = "application/pdf"
        val SUPPORTED_OPEN_MIME_TYPES = arrayOf(PDF_MIME_TYPE)
        private val PDF_MAGIC_HEADER = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // %PDF-
    }

    fun getDisplayName(uri: DocumentUri): String? =
        runCatching { DocumentFile.fromSingleUri(context, uri.toAndroidUri())?.name }.getOrNull()

    fun getWorkTempDir(): File {
        val dir = File(context.cacheDir, "wathiq_work")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun clearWorkTempDir() {
        getWorkTempDir().listFiles()?.forEach { it.deleteRecursively() }
    }

    override suspend fun takePersistablePermission(
        uri: DocumentUri,
        writeAccess: Boolean
    ): StorageResult<Unit> {
        val androidUri = parseValidUri(uri) ?: return invalidUriResult(uri)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            if (writeAccess) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0

        return try {
            context.contentResolver.takePersistableUriPermission(androidUri, flags)
            StorageResult.Success(Unit)
        } catch (sec: SecurityException) {
            // Some providers only grant read-only persistable permissions
            if (writeAccess) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        androidUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    StorageResult.Success(Unit)
                } catch (readSec: SecurityException) {
                    StorageResult.Failure(
                        StorageError(
                            code = StorageErrorCode.PERMISSION_REVOKED,
                            message = "Unable to persist URI permission",
                            cause = readSec
                        )
                    )
                }
            } else {
                StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.PERMISSION_REVOKED,
                        message = "Unable to persist URI permission",
                        cause = sec
                    )
                )
            }
        } catch (e: Exception) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.IO_ERROR,
                    message = "Failed to persist URI permission: ${e.message}",
                    cause = e
                )
            )
        }
    }

    override suspend fun isUriAccessible(uri: DocumentUri): Boolean {
        val androidUri = parseValidUri(uri) ?: return false
        return try {
            val doc = DocumentFile.fromSingleUri(context, androidUri)
            doc != null && doc.exists() && doc.canRead()
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun inspectDocument(uri: DocumentUri): StorageResult<StorageDocumentMetadata> {
        val androidUri = parseValidUri(uri) ?: return invalidUriResult(uri)
        return try {
            val docFile = DocumentFile.fromSingleUri(context, androidUri)
            if (docFile == null || !docFile.exists()) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.FILE_NOT_FOUND,
                        message = "Document does not exist or was deleted"
                    )
                )
            }
            if (!docFile.canRead()) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.PERMISSION_REVOKED,
                        message = "Read permission missing for document"
                    )
                )
            }

            val resolver = context.contentResolver
            var displayName = docFile.name ?: "document.pdf"
            var sizeBytes = docFile.length().coerceAtLeast(0L)
            var lastModified = docFile.lastModified().coerceAtLeast(0L)
            var mimeType = resolver.getType(androidUri) ?: docFile.type ?: ""

            resolver.query(
                androidUri,
                arrayOf(
                    OpenableColumns.DISPLAY_NAME,
                    OpenableColumns.SIZE,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx) ?: displayName
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) {
                        mimeType = cursor.getString(mimeIdx) ?: mimeType
                    }
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                        lastModified = cursor.getLong(modIdx).coerceAtLeast(0L)
                    }
                }
            }

            val isPdf = isVerifiedPdf(androidUri, mimeType)
            if (!isPdf) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.UNSUPPORTED_MIME_TYPE,
                        message = "File is not a valid PDF (mimeType=$mimeType)"
                    )
                )
            }

            StorageResult.Success(
                StorageDocumentMetadata(
                    uri = uri,
                    displayName = displayName,
                    mimeType = PDF_MIME_TYPE,
                    sizeBytes = sizeBytes,
                    lastModifiedEpochMs = lastModified
                )
            )
        } catch (sec: SecurityException) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.PERMISSION_REVOKED,
                    message = "Permission denied while inspecting document",
                    cause = sec
                )
            )
        } catch (fnf: FileNotFoundException) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.FILE_NOT_FOUND,
                    message = "Document not found",
                    cause = fnf
                )
            )
        } catch (e: Exception) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.IO_ERROR,
                    message = "Failed to inspect document: ${e.message}",
                    cause = e
                )
            )
        }
    }

    override suspend fun inspectFolder(folderUri: DocumentUri): StorageResult<StorageFolderMetadata> {
        val androidUri = parseValidUri(folderUri) ?: return invalidUriResult(folderUri)
        return try {
            val treeDoc = DocumentFile.fromTreeUri(context, androidUri)
            if (treeDoc == null || !treeDoc.exists() || !treeDoc.isDirectory) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.FILE_NOT_FOUND,
                        message = "Folder does not exist"
                    )
                )
            }
            if (!treeDoc.canRead()) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.PERMISSION_REVOKED,
                        message = "Read permission missing for folder"
                    )
                )
            }
            StorageResult.Success(
                StorageFolderMetadata(
                    uri = folderUri,
                    displayName = treeDoc.name ?: "Folder"
                )
            )
        } catch (sec: SecurityException) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.PERMISSION_REVOKED,
                    message = "Permission denied for folder",
                    cause = sec
                )
            )
        } catch (e: Exception) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.IO_ERROR,
                    message = "Failed to inspect folder: ${e.message}",
                    cause = e
                )
            )
        }
    }

    override suspend fun listFolderPdfDocuments(
        folderUri: DocumentUri
    ): StorageResult<List<StorageDocumentMetadata>> {
        val androidUri = parseValidUri(folderUri) ?: return invalidUriResult(folderUri)
        return try {
            val treeDoc = DocumentFile.fromTreeUri(context, androidUri)
            if (treeDoc == null || !treeDoc.exists() || !treeDoc.isDirectory) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.FILE_NOT_FOUND,
                        message = "Authorized folder no longer exists"
                    )
                )
            }
            if (!treeDoc.canRead()) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.PERMISSION_REVOKED,
                        message = "Folder read permission revoked"
                    )
                )
            }

            val pdfDocs = treeDoc.listFiles()
                .asSequence()
                .filter { it.isFile && it.canRead() }
                .filter { file ->
                    val mime = file.type.orEmpty()
                    mime.equals(PDF_MIME_TYPE, ignoreCase = true) ||
                        (file.name?.endsWith(".pdf", ignoreCase = true) == true &&
                            hasPdfMagicHeader(file.uri))
                }
                .map { file ->
                    StorageDocumentMetadata(
                        uri = file.uri.toDocumentUri(),
                        displayName = file.name ?: "document.pdf",
                        mimeType = PDF_MIME_TYPE,
                        sizeBytes = file.length().coerceAtLeast(0L),
                        lastModifiedEpochMs = file.lastModified().coerceAtLeast(0L)
                    )
                }
                .toList()

            StorageResult.Success(pdfDocs)
        } catch (sec: SecurityException) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.PERMISSION_REVOKED,
                    message = "Folder permission revoked",
                    cause = sec
                )
            )
        } catch (e: Exception) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.IO_ERROR,
                    message = "Failed to list folder documents: ${e.message}",
                    cause = e
                )
            )
        }
    }

    override suspend fun renameDocument(
        uri: DocumentUri,
        newDisplayName: String
    ): StorageResult<RenamedDocument> {
        val androidUri = parseValidUri(uri) ?: return invalidUriResult(uri)
        val sanitizedName = newDisplayName.trim()
        if (sanitizedName.isEmpty()) {
            return StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.RENAME_FAILED,
                    message = "New file name cannot be blank"
                )
            )
        }
        val finalName = if (sanitizedName.endsWith(".pdf", ignoreCase = true)) {
            sanitizedName
        } else {
            "$sanitizedName.pdf"
        }

        return try {
            val docFile = DocumentFile.fromSingleUri(context, androidUri)
            if (docFile == null || !docFile.exists()) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.FILE_NOT_FOUND,
                        message = "Document not found for rename"
                    )
                )
            }
            if (!docFile.canWrite()) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.RENAME_UNSUPPORTED,
                        message = "Storage provider does not grant write/rename permission"
                    )
                )
            }

            val renamedUri = try {
                DocumentsContract.renameDocument(context.contentResolver, androidUri, finalName)
            } catch (_: UnsupportedOperationException) {
                if (docFile.renameTo(finalName)) docFile.uri else null
            }

            if (renamedUri == null) {
                return StorageResult.Failure(
                    StorageError(
                        code = StorageErrorCode.RENAME_FAILED,
                        message = "Storage provider rejected rename; original file preserved"
                    )
                )
            }

            val updatedDoc = DocumentFile.fromSingleUri(context, renamedUri)
            StorageResult.Success(
                RenamedDocument(
                    uri = renamedUri.toDocumentUri(),
                    displayName = updatedDoc?.name ?: finalName,
                    lastModifiedEpochMs = updatedDoc?.lastModified()?.coerceAtLeast(0L)
                        ?: System.currentTimeMillis()
                )
            )
        } catch (sec: SecurityException) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.PERMISSION_REVOKED,
                    message = "Permission denied while renaming document",
                    cause = sec
                )
            )
        } catch (e: Exception) {
            StorageResult.Failure(
                StorageError(
                    code = StorageErrorCode.RENAME_FAILED,
                    message = "Rename failed without modifying original file: ${e.message}",
                    cause = e
                )
            )
        }
    }

    private fun isVerifiedPdf(uri: Uri, declaredMimeType: String): Boolean {
        if (declaredMimeType.equals(PDF_MIME_TYPE, ignoreCase = true)) {
            return hasPdfMagicHeader(uri)
        }
        if (declaredMimeType.isBlank() || declaredMimeType.equals("application/octet-stream", ignoreCase = true)) {
            return hasPdfMagicHeader(uri)
        }
        return false
    }

    private fun hasPdfMagicHeader(uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(PDF_MAGIC_HEADER.size)
                val bytesRead = stream.read(header)
                bytesRead == PDF_MAGIC_HEADER.size && header.contentEquals(PDF_MAGIC_HEADER)
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun parseValidUri(uri: DocumentUri): Uri? {
        val parsed = runCatching { Uri.parse(uri.value) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        if (scheme != ContentResolver.SCHEME_CONTENT && scheme != ContentResolver.SCHEME_FILE) {
            return null
        }
        return parsed
    }

    private fun invalidUriResult(uri: DocumentUri): StorageResult.Failure =
        StorageResult.Failure(
            StorageError(
                code = StorageErrorCode.INVALID_URI,
                message = "Invalid or unsupported URI: ${uri.value}"
            )
        )
}
