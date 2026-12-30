package com.wathiq.pdfstudio.core.storage.annotations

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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Kinds of user annotation that can be stored on a page. */
enum class AnnotationKind(internal val storageName: String) {
    INK("ink"),
    HIGHLIGHT("highlight"),
    NOTE("note"),
    ARROW("arrow"),
    RECT("rect"),
    ELLIPSE("ellipse"),
    LINE("line");

    internal companion object {
        fun fromStorageName(name: String): AnnotationKind? =
            entries.firstOrNull { it.storageName == name }
    }
}

/**
 * A point in normalized page-content coordinates: [x] and [y] are fractions
 * of the page width/height, so 0 is the left/top edge of the page content
 * and 1 is the right/bottom edge, independent of zoom or render size.
 * Values are clamped into 0..1 before storage.
 */
data class NormalizedPoint(val x: Float, val y: Float)

/**
 * A rectangle in the same normalized page-content coordinates as
 * [NormalizedPoint]. Corners are ordered (left <= right, top <= bottom)
 * and clamped into 0..1 before storage.
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/**
 * One user annotation on one page of one document.
 *
 * Geometry by [kind] (enforced by normalization before storage; an
 * annotation that does not satisfy its kind's rule is invalid and is never
 * stored):
 * - [AnnotationKind.INK]: [points] with at least one point (freehand stroke).
 * - [AnnotationKind.HIGHLIGHT]: a [rect], or [points] with at least two
 *   points (freehand highlight), or both.
 * - [AnnotationKind.NOTE]: non-blank [text], anchored by a [rect] or by a
 *   single point in [points] (at least one of the two must be present).
 * - [AnnotationKind.ARROW] / [AnnotationKind.LINE]: exactly two [points]
 *   (start, end).
 * - [AnnotationKind.RECT] / [AnnotationKind.ELLIPSE]: a non-degenerate
 *   [rect] (positive width and height after ordering/clamping).
 *
 * [text] is only kept for [AnnotationKind.NOTE]; it is dropped for every
 * other kind. [colorArgb] is a packed ARGB int (alpha in the top byte).
 * [strokeWidthNorm] is the stroke width as a fraction of the page width,
 * clamped to [MIN_STROKE_WIDTH_NORM]..[MAX_STROKE_WIDTH_NORM].
 * [pageIndex] is zero-based. [id] is caller-supplied (a UUID is expected)
 * and must be non-blank; this layer does not generate, de-duplicate or
 * interpret ids, and provides no undo — those belong to the caller.
 */
data class PdfAnnotation(
    val id: String,
    val pageIndex: Int,
    val kind: AnnotationKind,
    val colorArgb: Int,
    val strokeWidthNorm: Float,
    val points: List<NormalizedPoint> = emptyList(),
    val rect: NormalizedRect? = null,
    val text: String? = null,
    val createdAtEpochMs: Long
)

/**
 * Per-document annotations, keyed by the same opaque document identity used
 * for bookmarks and reading sessions (the SHA-256 content fingerprint from
 * `DocumentFingerprint`), so annotations follow the document itself rather
 * than the URI it was opened through.
 *
 * Annotations are emitted in stored (insertion) order, which doubles as
 * draw/z-order; they are deliberately not sorted by page and not
 * de-duplicated by id. Store read/write failures propagate to the caller
 * instead of being disguised as an empty list or a refusal.
 */
interface AnnotationRepository {
    fun annotations(documentKey: String): Flow<List<PdfAnnotation>>

    /**
     * Appends [annotation] after the existing ones. Returns `false` without
     * changing anything when the input is invalid, the key is blank, or the
     * per-document limit is already reached.
     */
    suspend fun addAnnotation(documentKey: String, annotation: PdfAnnotation): Boolean

    /**
     * Removes every annotation with [annotationId]. Returns `true` when at
     * least one was removed, `false` when none matched (or the key/id is
     * blank).
     */
    suspend fun removeAnnotation(documentKey: String, annotationId: String): Boolean

    /**
     * Replaces the whole list for [documentKey] with [annotations], in the
     * given order (invalid entries are dropped and the per-document limit
     * applies; an empty result removes the stored value). Returns `false`
     * only when [documentKey] is blank. This is the persistence primitive a
     * caller-side undo/redo stack can snapshot through; undo itself is not
     * implemented here.
     */
    suspend fun replaceAnnotations(
        documentKey: String,
        annotations: List<PdfAnnotation>
    ): Boolean

    /** Removes all annotations for [documentKey]. No-op when none. */
    suspend fun clearAnnotations(documentKey: String)
}

/** Reasonable bounds so a corrupt or abusive value cannot grow without limit. */
internal const val MAX_ANNOTATIONS_PER_DOCUMENT = 1_000
internal const val MAX_POINTS_PER_ANNOTATION = 1_000
internal const val MAX_ANNOTATION_ID_LENGTH = 128
internal const val MAX_NOTE_TEXT_LENGTH = 2_000
internal const val MIN_STROKE_WIDTH_NORM = 0.0001f
internal const val MAX_STROKE_WIDTH_NORM = 0.25f

/**
 * Dedicated store, deliberately separate from the bookmarks, reading-session
 * and preferences files: annotation payloads (ink strokes) are far larger
 * and churn differently, and must never share or corrupt those files. A
 * DataStore delegate may only be created once per file name.
 */
private val Context.wathiqAnnotationsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "wathiq_annotations")

@Singleton
class DefaultAnnotationRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : AnnotationRepository {

    override fun annotations(documentKey: String): Flow<List<PdfAnnotation>> {
        if (documentKey.isBlank()) return flowOf(emptyList())
        val key = stringPreferencesKey(annotationPreferenceKeyName(documentKey))
        // Read failures deliberately propagate: emitting an empty list
        // would look exactly like "no annotations" and could hide data.
        return context.wathiqAnnotationsDataStore.data
            .map { prefs -> decodeAnnotations(prefs[key]) }
            .distinctUntilChanged()
    }

    override suspend fun addAnnotation(
        documentKey: String,
        annotation: PdfAnnotation
    ): Boolean {
        if (documentKey.isBlank()) return false
        val normalized = normalizeAnnotation(annotation) ?: return false
        val key = stringPreferencesKey(annotationPreferenceKeyName(documentKey))
        var added = false
        context.wathiqAnnotationsDataStore.edit { prefs ->
            // Reset first: the transform may run again on a fresh value.
            added = false
            val current = decodeAnnotations(prefs[key])
            if (current.size < MAX_ANNOTATIONS_PER_DOCUMENT) {
                prefs[key] = encodeAnnotations(current + normalized)
                added = true
            }
        }
        return added
    }

    override suspend fun removeAnnotation(
        documentKey: String,
        annotationId: String
    ): Boolean {
        if (documentKey.isBlank() || annotationId.isBlank()) return false
        val key = stringPreferencesKey(annotationPreferenceKeyName(documentKey))
        var removed = false
        context.wathiqAnnotationsDataStore.edit { prefs ->
            removed = false
            val current = decodeAnnotations(prefs[key])
            val remaining = current.filterNot { it.id == annotationId }
            if (remaining.size != current.size) {
                removed = true
                if (remaining.isEmpty()) {
                    prefs.remove(key)
                } else {
                    prefs[key] = encodeAnnotations(remaining)
                }
            }
        }
        return removed
    }

    override suspend fun replaceAnnotations(
        documentKey: String,
        annotations: List<PdfAnnotation>
    ): Boolean {
        if (documentKey.isBlank()) return false
        val key = stringPreferencesKey(annotationPreferenceKeyName(documentKey))
        val normalized = normalizeAnnotationList(annotations)
        context.wathiqAnnotationsDataStore.edit { prefs ->
            if (normalized.isEmpty()) {
                prefs.remove(key)
            } else {
                prefs[key] = encodeAnnotations(normalized)
            }
        }
        return true
    }

    override suspend fun clearAnnotations(documentKey: String) {
        if (documentKey.isBlank()) return
        val key = stringPreferencesKey(annotationPreferenceKeyName(documentKey))
        context.wathiqAnnotationsDataStore.edit { prefs -> prefs.remove(key) }
    }
}

/**
 * Same key derivation as bookmarks/reading sessions (safe hex as-is,
 * anything else SHA-256 hashed, never stored raw), so the document identity
 * is interpreted identically across all per-document stores. The stores are
 * separate files, so sharing the key name cannot collide.
 */
internal fun annotationPreferenceKeyName(documentKey: String): String =
    bookmarkPreferenceKeyName(documentKey)

/**
 * Returns the storable form of [annotation], or null when it is invalid:
 * blank/over-long id, negative page, non-finite or non-positive stroke
 * width, non-finite coordinates, more than [MAX_POINTS_PER_ANNOTATION]
 * points, or geometry/text that does not satisfy the kind's rule (see
 * [PdfAnnotation]). Finite out-of-range coordinates and stroke widths are
 * clamped rather than rejected; rect corners are ordered; note text is
 * capped at [MAX_NOTE_TEXT_LENGTH] without splitting a surrogate pair.
 */
internal fun normalizeAnnotation(annotation: PdfAnnotation): PdfAnnotation? {
    if (annotation.id.isBlank() || annotation.id.length > MAX_ANNOTATION_ID_LENGTH) {
        return null
    }
    if (annotation.pageIndex < 0) return null
    if (!annotation.strokeWidthNorm.isFinite() || annotation.strokeWidthNorm <= 0f) {
        return null
    }
    if (annotation.points.size > MAX_POINTS_PER_ANNOTATION) return null
    val points = ArrayList<NormalizedPoint>(annotation.points.size)
    for (point in annotation.points) {
        if (!point.x.isFinite() || !point.y.isFinite()) return null
        points += NormalizedPoint(point.x.coerceIn(0f, 1f), point.y.coerceIn(0f, 1f))
    }
    val rect = annotation.rect?.let { raw ->
        if (!raw.left.isFinite() || !raw.top.isFinite() ||
            !raw.right.isFinite() || !raw.bottom.isFinite()
        ) {
            return null
        }
        NormalizedRect(
            left = minOf(raw.left, raw.right).coerceIn(0f, 1f),
            top = minOf(raw.top, raw.bottom).coerceIn(0f, 1f),
            right = maxOf(raw.left, raw.right).coerceIn(0f, 1f),
            bottom = maxOf(raw.top, raw.bottom).coerceIn(0f, 1f)
        )
    }
    val text = if (annotation.kind == AnnotationKind.NOTE) {
        val rawText = annotation.text ?: return null
        if (rawText.isBlank()) return null
        truncateNoteText(rawText)
    } else {
        null
    }
    val geometryValid = when (annotation.kind) {
        AnnotationKind.INK -> points.isNotEmpty()
        AnnotationKind.HIGHLIGHT -> rect != null || points.size >= 2
        AnnotationKind.NOTE -> rect != null || points.isNotEmpty()
        AnnotationKind.ARROW, AnnotationKind.LINE -> points.size == 2
        AnnotationKind.RECT, AnnotationKind.ELLIPSE ->
            rect != null && rect.right > rect.left && rect.bottom > rect.top
    }
    if (!geometryValid) return null
    return annotation.copy(
        strokeWidthNorm = annotation.strokeWidthNorm
            .coerceIn(MIN_STROKE_WIDTH_NORM, MAX_STROKE_WIDTH_NORM),
        points = points,
        rect = rect,
        text = text,
        createdAtEpochMs = annotation.createdAtEpochMs.coerceAtLeast(0L)
    )
}

/** Caps [text] without splitting a surrogate pair at the cut point. */
private fun truncateNoteText(text: String): String {
    if (text.length <= MAX_NOTE_TEXT_LENGTH) return text
    var end = MAX_NOTE_TEXT_LENGTH
    if (text[end - 1].isHighSurrogate()) end--
    return text.substring(0, end)
}

/**
 * Normalizes each entry, drops invalid ones, and caps the list at
 * [MAX_ANNOTATIONS_PER_DOCUMENT]. Order and duplicate ids are preserved:
 * de-duplication is the caller's concern, not this layer's.
 */
private fun normalizeAnnotationList(
    annotations: List<PdfAnnotation>
): List<PdfAnnotation> =
    annotations.asSequence()
        .mapNotNull { normalizeAnnotation(it) }
        .take(MAX_ANNOTATIONS_PER_DOCUMENT)
        .toList()

/*
 * Stored format, version 1:
 *
 *   v1
 *   <id>\t<pageIndex>\t<kind>\t<colorArgb>\t<strokeWidthNorm>\t<createdAtEpochMs>\t<points>\t<rect>\t<text>
 *   ...
 *
 * <id> and <text> are Base64url-no-padding of their UTF-8 bytes, so Arabic
 * note text, newlines, tabs and any other characters survive verbatim
 * without escaping rules. <kind> is the lowercase storage name (ink,
 * highlight, note, arrow, rect, ellipse, line). <colorArgb> is 8 lowercase
 * hex digits of the unsigned ARGB value. <points> is "-" when empty, else
 * "x,y;x,y;..."; <rect> is "-" when absent, else "left,top,right,bottom";
 * <text> is "-" when absent. Floats use Float.toString, which round-trips
 * exactly. The codec is pure Kotlin (no android.util.Base64, unavailable to
 * JVM unit tests, and no java.util.Base64, which needs API 26 while minSdk
 * is 24), so encode and decode are directly unit-testable.
 */

internal fun encodeAnnotations(annotations: List<PdfAnnotation>): String {
    val normalized = normalizeAnnotationList(annotations)
    if (normalized.isEmpty()) return ANNOTATIONS_FORMAT_VERSION
    return buildString {
        append(ANNOTATIONS_FORMAT_VERSION)
        for (annotation in normalized) {
            append('\n')
            append(base64UrlEncode(annotation.id.toByteArray(Charsets.UTF_8)))
            append('\t'); append(annotation.pageIndex)
            append('\t'); append(annotation.kind.storageName)
            append('\t')
            append(annotation.colorArgb.toUInt().toString(16).padStart(8, '0'))
            append('\t'); append(annotation.strokeWidthNorm)
            append('\t'); append(annotation.createdAtEpochMs)
            append('\t')
            if (annotation.points.isEmpty()) {
                append('-')
            } else {
                annotation.points.joinTo(this, separator = ";") { point ->
                    "${point.x},${point.y}"
                }
            }
            append('\t')
            val rect = annotation.rect
            if (rect == null) {
                append('-')
            } else {
                append(rect.left); append(',')
                append(rect.top); append(',')
                append(rect.right); append(',')
                append(rect.bottom)
            }
            append('\t')
            val text = annotation.text
            if (text == null) {
                append('-')
            } else {
                append(base64UrlEncode(text.toByteArray(Charsets.UTF_8)))
            }
        }
    }
}

/**
 * Tolerant parse: a missing/blank value or an unknown version yields an
 * empty list, and individual malformed lines (wrong field count, unknown
 * kind, non-numeric or non-finite numbers, invalid Base64, geometry that
 * fails the kind's rule, over-limit point counts) are skipped while valid
 * entries are kept, in stored order. Nothing here throws on corrupt data.
 */
internal fun decodeAnnotations(raw: String?): List<PdfAnnotation> {
    if (raw.isNullOrBlank() || raw.length > MAX_STORED_ANNOTATIONS_LENGTH) {
        return emptyList()
    }
    val lines = raw.lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != ANNOTATIONS_FORMAT_VERSION) {
        return emptyList()
    }
    val parsed = ArrayList<PdfAnnotation>()
    var examined = 0
    while (lines.hasNext() && examined < MAX_STORED_LINES_EXAMINED) {
        examined++
        val line = lines.next()
        if (line.isBlank()) continue
        decodeAnnotationLine(line)?.let { parsed += it }
        if (parsed.size >= MAX_ANNOTATIONS_PER_DOCUMENT) break
    }
    return parsed
}

/** Parses one stored line, or returns null when it is malformed/invalid. */
private fun decodeAnnotationLine(line: String): PdfAnnotation? {
    val parts = line.split('\t')
    if (parts.size != 9) return null
    val idBytes = base64UrlDecode(parts[0].trim()) ?: return null
    val pageIndex = parts[1].trim().toIntOrNull() ?: return null
    val kind = AnnotationKind.fromStorageName(parts[2].trim()) ?: return null
    val colorArgb = parts[3].trim().toUIntOrNull(16)?.toInt() ?: return null
    val strokeWidthNorm = parts[4].trim().toFloatOrNull() ?: return null
    val createdAt = parts[5].trim().toLongOrNull() ?: return null
    val points = decodePoints(parts[6].trim()) ?: return null
    val rectField = parts[7].trim()
    val rect = if (rectField == "-") null else decodeRect(rectField) ?: return null
    val textField = parts[8].trim()
    val text = if (textField == "-") {
        null
    } else {
        val textBytes = base64UrlDecode(textField) ?: return null
        String(textBytes, Charsets.UTF_8)
    }
    // Normalization is the single validity gate, shared with the write
    // path: clamping, ordering, per-kind geometry and limits all apply
    // identically to data read back from disk.
    return normalizeAnnotation(
        PdfAnnotation(
            id = String(idBytes, Charsets.UTF_8),
            pageIndex = pageIndex,
            kind = kind,
            colorArgb = colorArgb,
            strokeWidthNorm = strokeWidthNorm,
            points = points,
            rect = rect,
            text = text,
            createdAtEpochMs = createdAt
        )
    )
}

/** "-" decodes to no points; null return means the field is malformed. */
private fun decodePoints(field: String): List<NormalizedPoint>? {
    if (field == "-") return emptyList()
    if (field.isEmpty()) return null
    val entries = field.split(';')
    if (entries.size > MAX_POINTS_PER_ANNOTATION) return null
    val points = ArrayList<NormalizedPoint>(entries.size)
    for (entry in entries) {
        val coords = entry.split(',')
        if (coords.size != 2) return null
        val x = coords[0].toFloatOrNull() ?: return null
        val y = coords[1].toFloatOrNull() ?: return null
        points += NormalizedPoint(x, y)
    }
    return points
}

/** Parses a "left,top,right,bottom" field; null means it is malformed. */
private fun decodeRect(field: String): NormalizedRect? {
    val coords = field.split(',')
    if (coords.size != 4) return null
    val values = FloatArray(4)
    for (index in coords.indices) {
        values[index] = coords[index].toFloatOrNull() ?: return null
    }
    return NormalizedRect(values[0], values[1], values[2], values[3])
}

private const val ANNOTATIONS_FORMAT_VERSION = "v1"

/** Bounds work on a corrupt oversized value; valid data needs far fewer. */
private const val MAX_STORED_LINES_EXAMINED = MAX_ANNOTATIONS_PER_DOCUMENT * 4

/**
 * Bounds work/memory on a corrupt oversized value. The largest valid value
 * (1,000 annotations of 1,000 points each) is well under this.
 */
private const val MAX_STORED_ANNOTATIONS_LENGTH = 64 * 1024 * 1024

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
