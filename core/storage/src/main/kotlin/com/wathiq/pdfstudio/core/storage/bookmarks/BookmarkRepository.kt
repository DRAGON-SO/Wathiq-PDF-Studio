package com.wathiq.pdfstudio.core.storage.bookmarks

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * A single user bookmark inside one document. [pageIndex] is zero-based.
 */
data class PdfBookmark(
    val pageIndex: Int,
    val name: String,
    val createdAtEpochMs: Long
)

/**
 * Per-document bookmarks, keyed by an opaque [documentKey] supplied by the
 * caller (expected to be a stable document identity, ideally hex such as a
 * content hash). Bookmarks are always emitted sorted by page index with at
 * most one bookmark per page.
 */
interface BookmarkRepository {
    fun bookmarks(documentKey: String): Flow<List<PdfBookmark>>

    /**
     * Adds [bookmark]. Returns `false` without changing anything when the
     * page already has a bookmark (the existing one is never replaced), when
     * the input is invalid, or when the per-document limit is reached.
     * Store read/write failures propagate to the caller instead of being
     * disguised as a refusal, so the UI can report them accurately.
     */
    suspend fun addBookmark(documentKey: String, bookmark: PdfBookmark): Boolean

    /**
     * Removes the bookmark on [pageIndex], if any. No-op when absent.
     * Store failures propagate so callers do not mistake a failed delete
     * for a successful one.
     */
    suspend fun removeBookmark(documentKey: String, pageIndex: Int)
}

/** Reasonable bounds so a corrupt or abusive value cannot grow without limit. */
internal const val MAX_BOOKMARKS_PER_DOCUMENT = 500
internal const val MAX_BOOKMARK_NAME_LENGTH = 200

/**
 * Dedicated store, deliberately separate from the `wathiq_prefs` delegate in
 * the preferences repository: bookmarks must not share that file, and a
 * DataStore delegate may only be created once per file name.
 */
private val Context.wathiqBookmarksDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "wathiq_bookmarks")

@Singleton
class DefaultBookmarkRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : BookmarkRepository {

    override fun bookmarks(documentKey: String): Flow<List<PdfBookmark>> {
        if (documentKey.isBlank()) return flowOf(emptyList())
        val key = stringPreferencesKey(bookmarkPreferenceKeyName(documentKey))
        // Read failures deliberately propagate: emitting an empty list
        // would look exactly like "no bookmarks" and could hide data.
        return context.wathiqBookmarksDataStore.data
            .map { prefs -> decodeBookmarks(prefs[key]) }
            .distinctUntilChanged()
    }

    override suspend fun addBookmark(documentKey: String, bookmark: PdfBookmark): Boolean {
        val normalized = normalizeBookmark(bookmark) ?: return false
        if (documentKey.isBlank()) return false
        val key = stringPreferencesKey(bookmarkPreferenceKeyName(documentKey))
        var added = false
        context.wathiqBookmarksDataStore.edit { prefs ->
            // Reset first: the transform may run again on a fresh value.
            added = false
            val current = decodeBookmarks(prefs[key])
            when {
                current.any { it.pageIndex == normalized.pageIndex } -> Unit
                current.size >= MAX_BOOKMARKS_PER_DOCUMENT -> Unit
                else -> {
                    prefs[key] = encodeBookmarks(current + normalized)
                    added = true
                }
            }
        }
        return added
    }

    override suspend fun removeBookmark(documentKey: String, pageIndex: Int) {
        if (documentKey.isBlank() || pageIndex < 0) return
        val key = stringPreferencesKey(bookmarkPreferenceKeyName(documentKey))
        context.wathiqBookmarksDataStore.edit { prefs ->
            val current = decodeBookmarks(prefs[key])
            val remaining = current.filterNot { it.pageIndex == pageIndex }
            when {
                remaining.size == current.size -> Unit
                remaining.isEmpty() -> prefs.remove(key)
                else -> prefs[key] = encodeBookmarks(remaining)
            }
        }
    }
}

/** Returns the storable form of [bookmark], or null when it is invalid. */
private fun normalizeBookmark(bookmark: PdfBookmark): PdfBookmark? {
    if (bookmark.pageIndex < 0) return null
    val name = truncateBookmarkName(bookmark.name.trim())
    if (name.isBlank()) return null
    return bookmark.copy(
        name = name,
        createdAtEpochMs = bookmark.createdAtEpochMs.coerceAtLeast(0L)
    )
}

/** Caps [name] without splitting a surrogate pair at the cut point. */
private fun truncateBookmarkName(name: String): String {
    if (name.length <= MAX_BOOKMARK_NAME_LENGTH) return name
    var end = MAX_BOOKMARK_NAME_LENGTH
    if (name[end - 1].isHighSurrogate()) end--
    return name.substring(0, end)
}

/**
 * Preference key for one document. A [documentKey] that is already safe hex
 * (8..128 hex characters) is used as-is, lower-cased; anything else (a URI, a
 * path, arbitrary text) is SHA-256 hashed so the key stays a fixed safe
 * string and never leaks the raw identifier into the store. The distinct
 * prefixes keep a hashed key from ever colliding with a raw hex key.
 */
internal fun bookmarkPreferenceKeyName(documentKey: String): String {
    val trimmed = documentKey.trim()
    val isSafeHex = trimmed.length in 8..128 &&
        trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    if (isSafeHex) return "doc_" + trimmed.lowercase()
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(trimmed.toByteArray(Charsets.UTF_8))
    return "doc_h_" + digest.joinToString("") { byte -> "%02x".format(byte) }
}

/*
 * Stored format, version 1:
 *
 *   v1
 *   <pageIndex>\t<createdAtEpochMs>\t<base64url-no-padding of UTF-8 name>
 *   ...
 *
 * The name is Base64url-encoded so Arabic text, newlines, tabs and any other
 * characters survive verbatim without escaping rules. The codec is pure
 * Kotlin (no android.util.Base64, which is unavailable to JVM unit tests, and
 * no java.util.Base64, which needs API 26 while minSdk is 24), so encode and
 * decode are directly unit-testable.
 */

internal fun encodeBookmarks(bookmarks: List<PdfBookmark>): String {
    val normalized = normalizeBookmarkList(bookmarks)
    if (normalized.isEmpty()) return BOOKMARKS_FORMAT_VERSION
    return buildString {
        append(BOOKMARKS_FORMAT_VERSION)
        for (bookmark in normalized) {
            append('\n')
            append(bookmark.pageIndex)
            append('\t')
            append(bookmark.createdAtEpochMs)
            append('\t')
            append(base64UrlEncode(bookmark.name.toByteArray(Charsets.UTF_8)))
        }
    }
}

/**
 * Tolerant parse: a missing/blank value, an unknown version, or individual
 * malformed lines yield an empty/partial list instead of throwing. The
 * result is de-duplicated by page index (first occurrence wins), sorted by
 * page index and capped at [MAX_BOOKMARKS_PER_DOCUMENT].
 */
internal fun decodeBookmarks(raw: String?): List<PdfBookmark> {
    if (raw.isNullOrBlank()) return emptyList()
    val lines = raw.lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != BOOKMARKS_FORMAT_VERSION) {
        return emptyList()
    }
    val parsed = ArrayList<PdfBookmark>()
    var examined = 0
    while (lines.hasNext() && examined < MAX_STORED_LINES_EXAMINED) {
        examined++
        val line = lines.next()
        if (line.isBlank()) continue
        val parts = line.split('\t')
        if (parts.size != 3) continue
        val pageIndex = parts[0].trim().toIntOrNull() ?: continue
        if (pageIndex < 0) continue
        val createdAt = parts[1].trim().toLongOrNull() ?: continue
        val nameBytes = base64UrlDecode(parts[2].trim()) ?: continue
        val name = truncateBookmarkName(String(nameBytes, Charsets.UTF_8))
        if (name.isBlank()) continue
        parsed += PdfBookmark(
            pageIndex = pageIndex,
            name = name,
            createdAtEpochMs = createdAt.coerceAtLeast(0L)
        )
    }
    return normalizeBookmarkList(parsed)
}

private const val BOOKMARKS_FORMAT_VERSION = "v1"

/** Bounds work on a corrupt oversized value; valid data needs far fewer. */
private const val MAX_STORED_LINES_EXAMINED = MAX_BOOKMARKS_PER_DOCUMENT * 4

/** De-duplicates by page (first wins), sorts by page, applies the cap. */
private fun normalizeBookmarkList(bookmarks: List<PdfBookmark>): List<PdfBookmark> =
    bookmarks
        .filter { it.pageIndex >= 0 && it.name.isNotBlank() }
        .distinctBy { it.pageIndex }
        .sortedBy { it.pageIndex }
        .take(MAX_BOOKMARKS_PER_DOCUMENT)
        .map {
            it.copy(
                name = truncateBookmarkName(it.name),
                createdAtEpochMs = it.createdAtEpochMs.coerceAtLeast(0L)
            )
        }

private const val BASE64_URL_ALPHABET =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

/** Base64url encoding without padding. */
private fun base64UrlEncode(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val out = StringBuilder((bytes.size * 4 + 2) / 3)
    var i = 0
    while (i + 3 <= bytes.size) {
        val value = ((bytes[i].toInt() and 0xFF) shl 16) or
            ((bytes[i + 1].toInt() and 0xFF) shl 8) or
            (bytes[i + 2].toInt() and 0xFF)
        out.append(BASE64_URL_ALPHABET[(value shr 18) and 0x3F])
        out.append(BASE64_URL_ALPHABET[(value shr 12) and 0x3F])
        out.append(BASE64_URL_ALPHABET[(value shr 6) and 0x3F])
        out.append(BASE64_URL_ALPHABET[value and 0x3F])
        i += 3
    }
    when (bytes.size - i) {
        1 -> {
            val value = (bytes[i].toInt() and 0xFF) shl 16
            out.append(BASE64_URL_ALPHABET[(value shr 18) and 0x3F])
            out.append(BASE64_URL_ALPHABET[(value shr 12) and 0x3F])
        }
        2 -> {
            val value = ((bytes[i].toInt() and 0xFF) shl 16) or
                ((bytes[i + 1].toInt() and 0xFF) shl 8)
            out.append(BASE64_URL_ALPHABET[(value shr 18) and 0x3F])
            out.append(BASE64_URL_ALPHABET[(value shr 12) and 0x3F])
            out.append(BASE64_URL_ALPHABET[(value shr 6) and 0x3F])
        }
    }
    return out.toString()
}

/** Decodes unpadded Base64url, or returns null on any invalid input. */
private fun base64UrlDecode(text: String): ByteArray? {
    if (text.isEmpty()) return ByteArray(0)
    if (text.length % 4 == 1) return null
    val values = IntArray(text.length)
    for ((index, char) in text.withIndex()) {
        val value = BASE64_URL_ALPHABET.indexOf(char)
        if (value < 0) return null
        values[index] = value
    }
    val out = ByteArray(text.length * 3 / 4)
    var outIndex = 0
    var i = 0
    while (i + 4 <= text.length) {
        val value = (values[i] shl 18) or (values[i + 1] shl 12) or
            (values[i + 2] shl 6) or values[i + 3]
        out[outIndex++] = (value shr 16).toByte()
        out[outIndex++] = (value shr 8).toByte()
        out[outIndex++] = value.toByte()
        i += 4
    }
    when (text.length - i) {
        2 -> {
            val value = (values[i] shl 18) or (values[i + 1] shl 12)
            out[outIndex] = (value shr 16).toByte()
        }
        3 -> {
            val value = (values[i] shl 18) or (values[i + 1] shl 12) or
                (values[i + 2] shl 6)
            out[outIndex++] = (value shr 16).toByte()
            out[outIndex] = (value shr 8).toByte()
        }
    }
    return out
}
