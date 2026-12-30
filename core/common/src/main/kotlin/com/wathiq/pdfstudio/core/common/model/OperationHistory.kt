package com.wathiq.pdfstudio.core.common.model

import java.net.URLDecoder

enum class OperationType(val storageValue: String) {
    // Phase 3: File management operations
    IMPORT_DOCUMENT("IMPORT_DOCUMENT"),
    AUTHORIZE_FOLDER("AUTHORIZE_FOLDER"),
    REMOVE_FOLDER("REMOVE_FOLDER"),
    SYNC_FOLDERS("SYNC_FOLDERS"),
    RENAME_DOCUMENT("RENAME_DOCUMENT"),
    SHARE_DOCUMENT("SHARE_DOCUMENT"),
    REMOVE_FROM_LIBRARY("REMOVE_FROM_LIBRARY"),
    VERIFY_AVAILABILITY("VERIFY_AVAILABILITY"),
    OPEN_DOCUMENT("OPEN_DOCUMENT"),

    // Phase 4-7: PDF engine operations
    MERGE("MERGE"),
    SPLIT("SPLIT"),
    COMPRESS("COMPRESS"),
    PROTECT("PROTECT"),
    REDACT("REDACT"),
    SIGN("SIGN"),
    OCR("OCR"),
    CONVERT("CONVERT"),
    REPAIR("REPAIR"),

    // Fallback for forward/backward compatibility with stored strings
    UNKNOWN("UNKNOWN");

    companion object {
        fun fromStorageValue(raw: String?): OperationType {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            if (normalized.isEmpty()) return UNKNOWN
            return entries.firstOrNull { it.storageValue == normalized } ?: UNKNOWN
        }
    }
}

enum class OperationStatus(val storageValue: String) {
    SUCCESS("SUCCESS"),
    FAILURE("FAILURE"),
    CANCELLED("CANCELLED"),
    IN_PROGRESS("IN_PROGRESS"),
    UNKNOWN("UNKNOWN");

    companion object {
        fun fromStorageValue(raw: String?): OperationStatus {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            if (normalized.isEmpty()) return UNKNOWN
            return entries.firstOrNull { it.storageValue == normalized } ?: UNKNOWN
        }
    }
}

data class OperationHistoryEntry(
    val id: Long = 0L,
    val operationType: OperationType,
    val rawOperationType: String = operationType.storageValue,
    val sourceUri: String,
    val outputUri: String? = null,
    val status: OperationStatus,
    val rawStatus: String = status.storageValue,
    val createdAtEpochMs: Long
) {
    val sourceDocumentUri: DocumentUri?
        get() = sourceUri.takeIf { it.isNotBlank() }?.let(::DocumentUri)

    val outputDocumentUri: DocumentUri?
        get() = outputUri?.takeIf { it.isNotBlank() }?.let(::DocumentUri)

    /**
     * The one name shown for this operation and the only name text search
     * matches, so search never finds a name the user cannot see. The
     * schema stores no file-name column, so it is extracted safely from
     * the stored URIs: output-producing operations (rename, import and
     * the future PDF-engine operations) prefer the output URI and fall
     * back to the source; operations acting on an existing document or
     * folder prefer the source URI and fall back to the output. After a
     * rename the displayed/searchable name is therefore the new name;
     * the old name intentionally no longer matches. Synthetic, opaque
     * or undecodable URIs yield null and never throw.
     */
    val displayName: String?
        get() = when (operationType) {
            OperationType.SHARE_DOCUMENT,
            OperationType.OPEN_DOCUMENT,
            OperationType.REMOVE_FROM_LIBRARY,
            OperationType.VERIFY_AVAILABILITY,
            OperationType.AUTHORIZE_FOLDER,
            OperationType.REMOVE_FOLDER,
            OperationType.SYNC_FOLDERS ->
                extractOperationFileName(sourceUri) ?: extractOperationFileName(outputUri)
            else ->
                extractOperationFileName(outputUri) ?: extractOperationFileName(sourceUri)
        }
}

/**
 * Best-effort, safe file-name extraction from a stored URI.
 * SAF document URIs usually end with an encoded path such as
 * `primary%3ADownload%2Ffile.pdf`; anything that does not decode to a
 * plausible short name returns null. Synthetic URIs (for example
 * `wathiq://library/authorized_folders`) deliberately yield null.
 */
fun extractOperationFileName(uri: String?): String? {
    if (uri.isNullOrBlank()) return null
    if (uri.startsWith("wathiq://")) return null
    // Drop any query/fragment (encoded %3F/%23 stay intact), and protect
    // literal '+' from URLDecoder's form decoding, which would turn a
    // file named "a+b.pdf" into "a b.pdf".
    val path = uri.substringBefore('?').substringBefore('#').trimEnd('/')
    val decoded = try {
        URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
    } catch (t: Throwable) {
        return null
    }
    // A scheme://authority URI with no path segment names a host, not a
    // file (for example https://example.com).
    val afterAuthority = decoded.substringAfter("://", missingDelimiterValue = "")
    if ("://" in decoded && afterAuthority.substringAfter('/', "").isEmpty()) return null
    val name = decoded
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .substringAfterLast(':')
        .trim()
    if (name.isEmpty() || name.length > 255) return null
    if (name.contains("://") || name.any { it.isISOControl() }) return null
    // Bidirectional-format controls and the UTF-8 replacement character
    // mark a spoofed or undecodable name, not a displayable file name.
    if (name.any { it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }) return null
    if ('\uFFFD' in name) return null
    if (isOpaqueIdentifier(name)) return null
    return name
}

/**
 * Provider document ids are not file names: purely numeric ids
 * (`.../document/12345`), UUIDs, long hex strings and long separator-free
 * alphanumeric tokens with both letters and digits are opaque. A name
 * with a space or a plausible extension is never treated as opaque, so
 * real names such as "report2026.pdf" or "Annual Report" stay visible.
 */
private fun isOpaqueIdentifier(name: String): Boolean {
    if (name.all { it.isDigit() }) return true
    if (' ' in name) return false
    val stem = name.substringBeforeLast('.', missingDelimiterValue = name)
    val extension = name.substringAfterLast('.', missingDelimiterValue = "")
    val hasPlausibleExtension = extension.length in 1..10 &&
        extension.all { it.isLetterOrDigit() } && stem.isNotEmpty()
    if (hasPlausibleExtension) return false
    if (name.matches(Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))) return true
    if (name.length >= 16 && name.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return true
    return name.length >= 24 &&
        name.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
        name.any { it.isDigit() } && name.any { it.isLetter() }
}
