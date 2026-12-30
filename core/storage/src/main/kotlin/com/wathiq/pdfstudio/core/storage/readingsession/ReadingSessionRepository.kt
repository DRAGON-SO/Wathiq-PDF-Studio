package com.wathiq.pdfstudio.core.storage.readingsession

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.wathiq.pdfstudio.core.storage.bookmarks.bookmarkPreferenceKeyName
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Last reading position for one document. [pageIndex] is zero-based,
 * [offsetFraction] is the fraction of that page scrolled past the top of
 * the viewport (0 = page top at viewport top), and [zoom] is the reader
 * zoom factor. All values are normalized before storage.
 */
data class ReadingSession(
    val pageIndex: Int,
    val offsetFraction: Float,
    val zoom: Float,
    val updatedAtEpochMs: Long
)

/**
 * Per-document reading sessions, keyed by the same opaque document identity
 * used for bookmarks (the SHA-256 content fingerprint), so a document
 * restores its position even when reopened through a different URI.
 */
interface ReadingSessionRepository {
    /** Stored session for [documentKey], or null when none/corrupt. */
    suspend fun session(documentKey: String): ReadingSession?

    /** Stores [session] for [documentKey], replacing any previous one. */
    suspend fun saveSession(documentKey: String, session: ReadingSession)
}

internal const val MIN_READING_ZOOM = 0.5f
internal const val MAX_READING_ZOOM = 4f

/**
 * Dedicated store, separate from bookmarks and preferences: reading
 * positions churn far more often than bookmarks and must never share (or
 * corrupt) their file. A DataStore delegate may only be created once per
 * file name.
 */
private val Context.wathiqReadingSessionsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "wathiq_reading_sessions")

@Singleton
class DefaultReadingSessionRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : ReadingSessionRepository {

    override suspend fun session(documentKey: String): ReadingSession? {
        if (documentKey.isBlank()) return null
        val key = stringPreferencesKey(readingSessionPreferenceKeyName(documentKey))
        val prefs = context.wathiqReadingSessionsDataStore.data.first()
        return decodeReadingSession(prefs[key])
    }

    override suspend fun saveSession(documentKey: String, session: ReadingSession) {
        if (documentKey.isBlank()) return
        val normalized = normalizeReadingSession(session) ?: return
        val key = stringPreferencesKey(readingSessionPreferenceKeyName(documentKey))
        context.wathiqReadingSessionsDataStore.edit { prefs ->
            // Skip identical writes: scroll/zoom observers may re-emit the
            // same position, and DataStore rewrites the whole file per
            // edit. The timestamp is excluded from the comparison, or it
            // would make every save look different.
            val existing = decodeReadingSession(prefs[key])
            val unchanged = existing != null &&
                existing.pageIndex == normalized.pageIndex &&
                existing.offsetFraction == normalized.offsetFraction &&
                existing.zoom == normalized.zoom
            if (!unchanged) prefs[key] = encodeReadingSession(normalized)
        }
    }
}

/**
 * Same key derivation as bookmarks (safe hex as-is, anything else hashed),
 * so the document identity is interpreted identically across both stores.
 * The stores are separate files, so sharing the key name cannot collide.
 */
internal fun readingSessionPreferenceKeyName(documentKey: String): String =
    bookmarkPreferenceKeyName(documentKey)

/** Returns the storable form of [session], or null when it is invalid. */
internal fun normalizeReadingSession(session: ReadingSession): ReadingSession? {
    if (session.pageIndex < 0) return null
    if (!session.offsetFraction.isFinite() || !session.zoom.isFinite()) return null
    return session.copy(
        offsetFraction = session.offsetFraction.coerceIn(0f, 1f),
        zoom = session.zoom.coerceIn(MIN_READING_ZOOM, MAX_READING_ZOOM),
        updatedAtEpochMs = session.updatedAtEpochMs.coerceAtLeast(0L)
    )
}

/*
 * Stored format, version 1 (single line):
 *
 *   v1\t<pageIndex>\t<offsetFraction>\t<zoom>\t<updatedAtEpochMs>
 *
 * Floats use Float.toString, which round-trips exactly. Pure Kotlin so the
 * codec is directly unit-testable on the JVM.
 */
internal fun encodeReadingSession(session: ReadingSession): String {
    val normalized = normalizeReadingSession(session)
        ?: return READING_SESSION_FORMAT_VERSION
    return buildString {
        append(READING_SESSION_FORMAT_VERSION)
        append('\t'); append(normalized.pageIndex)
        append('\t'); append(normalized.offsetFraction)
        append('\t'); append(normalized.zoom)
        append('\t'); append(normalized.updatedAtEpochMs)
    }
}

/**
 * Tolerant parse: missing/blank, unknown version, or malformed fields yield
 * null (start from the beginning) instead of throwing. Out-of-range numbers
 * are clamped by normalization rather than trusted.
 */
internal fun decodeReadingSession(raw: String?): ReadingSession? {
    if (raw.isNullOrBlank() || raw.length > MAX_STORED_SESSION_LENGTH) {
        return null
    }
    val parts = raw.trim().split('\t')
    if (parts.size != 5 || parts[0] != READING_SESSION_FORMAT_VERSION) return null
    val pageIndex = parts[1].toIntOrNull() ?: return null
    val offsetFraction = parts[2].toFloatOrNull() ?: return null
    val zoom = parts[3].toFloatOrNull() ?: return null
    val updatedAt = parts[4].toLongOrNull() ?: return null
    return normalizeReadingSession(
        ReadingSession(pageIndex, offsetFraction, zoom, updatedAt)
    )
}

private const val READING_SESSION_FORMAT_VERSION = "v1"

/** Bounds work on a corrupt oversized value; valid data is far shorter. */
private const val MAX_STORED_SESSION_LENGTH = 128
