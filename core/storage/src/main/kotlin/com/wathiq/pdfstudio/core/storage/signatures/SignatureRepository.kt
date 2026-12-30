package com.wathiq.pdfstudio.core.storage.signatures

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * A point in normalized signature-box coordinates: [x] and [y] are fractions
 * of the signature box width/height, so 0 is the left/top edge of the box
 * and 1 is the right/bottom edge, independent of the size at which the
 * signature is later placed on a page. Values are clamped into 0..1 before
 * storage; non-finite values make the whole signature invalid.
 */
data class SignaturePoint(val x: Float, val y: Float)

/**
 * One freehand stroke of a drawn signature: an ordered polyline of
 * [SignaturePoint]s (a single point is a dot) drawn with [widthNorm], the
 * stroke width as a fraction of the signature box width, clamped to
 * [MIN_SIGNATURE_STROKE_WIDTH_NORM]..[MAX_SIGNATURE_STROKE_WIDTH_NORM]
 * before storage.
 */
data class SignatureStroke(
    val points: List<SignaturePoint>,
    val widthNorm: Float
)

/** How a saved signature was created. */
enum class SavedSignatureKind(internal val storageName: String) {
    /** Freehand ink: [SavedSignature.strokes] carry the signature. */
    DRAWN("drawn"),

    /** Typed name rendered in a script style: [SavedSignature.text] carries it. */
    TEXT("text");

    internal companion object {
        fun fromStorageName(name: String): SavedSignatureKind? =
            entries.firstOrNull { it.storageName == name }
    }
}

/**
 * One reusable visible signature in the user's signature library.
 *
 * Payload by [kind] (enforced by normalization before storage; a signature
 * that does not satisfy its kind's rule is invalid and is never stored):
 * - [SavedSignatureKind.DRAWN]: [strokes] non-empty, every stroke holding at
 *   least one point; [text] is dropped.
 * - [SavedSignatureKind.TEXT]: non-blank [text]; [strokes] are dropped.
 *
 * [style] is an opaque caller-owned style identifier (for example a script
 * font key for [SavedSignatureKind.TEXT]); this layer stores it verbatim
 * (trimmed, capped) and never interprets it, and a blank style is stored as
 * null. [name] is the user-visible library label (trimmed, capped, must be
 * non-blank). [colorArgb] is a packed ARGB int (alpha in the top byte).
 * [aspectRatio] is the signature box width divided by its height, so a
 * caller can place the signature on a page without distorting it; it must be
 * finite and positive and is clamped to
 * [MIN_SIGNATURE_ASPECT_RATIO]..[MAX_SIGNATURE_ASPECT_RATIO]. [id] is
 * caller-supplied (a UUID is expected) and must be non-blank; this layer
 * does not generate ids. [createdAtEpochMs] is clamped to be non-negative.
 */
data class SavedSignature(
    val id: String,
    val name: String,
    val kind: SavedSignatureKind,
    val text: String?,
    val style: String?,
    val strokes: List<SignatureStroke>,
    val colorArgb: Int,
    val aspectRatio: Float,
    val createdAtEpochMs: Long
)

/**
 * The saved-signature library: a small, ordered collection of reusable
 * visible signatures, independent of any document.
 *
 * Signatures are emitted in stored order (insertion order, with an updated
 * signature keeping its original position); ids are unique in the library.
 * Store read/write failures propagate to the caller instead of being
 * disguised as an empty list or a refusal.
 */
interface SignatureRepository {
    fun signatures(): Flow<List<SavedSignature>>

    /**
     * Inserts [signature], or replaces the existing entry with the same id
     * in place (keeping its position) when one is already saved. Returns
     * `false` without changing anything when the input is invalid, or when
     * it is a new signature and the library limit
     * ([MAX_SAVED_SIGNATURES]) is already reached; replacing an existing
     * signature is always allowed.
     */
    suspend fun save(signature: SavedSignature): Boolean

    /**
     * Removes the signature with [id]. Returns `true` when one was removed,
     * `false` when none matched (or [id] is blank).
     */
    suspend fun delete(id: String): Boolean
}

/** Reasonable bounds so a corrupt or abusive value cannot grow without limit. */
internal const val MAX_SAVED_SIGNATURES = 50
internal const val MAX_STROKES_PER_SIGNATURE = 200
internal const val MAX_POINTS_PER_STROKE = 1_000
internal const val MAX_TOTAL_POINTS_PER_SIGNATURE = 10_000
internal const val MAX_SIGNATURE_ID_LENGTH = 128
internal const val MAX_SIGNATURE_NAME_LENGTH = 80
internal const val MAX_SIGNATURE_TEXT_LENGTH = 120
internal const val MAX_SIGNATURE_STYLE_LENGTH = 64
internal const val MIN_SIGNATURE_STROKE_WIDTH_NORM = 0.0001f
internal const val MAX_SIGNATURE_STROKE_WIDTH_NORM = 0.25f
internal const val MIN_SIGNATURE_ASPECT_RATIO = 0.1f
internal const val MAX_SIGNATURE_ASPECT_RATIO = 10f

/**
 * Dedicated store, deliberately separate from the annotations, bookmarks,
 * reading-session and preferences files: the signature library is
 * document-independent user data with its own size/churn profile, and must
 * never share or corrupt those files. A DataStore delegate may only be
 * created once per file name.
 */
private val Context.wathiqSignaturesDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "wathiq_signatures")

private val savedSignaturesKey = stringPreferencesKey("saved_signatures")

@Singleton
class DefaultSignatureRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : SignatureRepository {

    override fun signatures(): Flow<List<SavedSignature>> {
        // Read failures deliberately propagate: emitting an empty list
        // would look exactly like "no saved signatures" and could hide data.
        return context.wathiqSignaturesDataStore.data
            .map { prefs -> decodeSignatures(prefs[savedSignaturesKey]) }
            .distinctUntilChanged()
    }

    override suspend fun save(signature: SavedSignature): Boolean {
        val normalized = normalizeSavedSignature(signature) ?: return false
        var saved = false
        context.wathiqSignaturesDataStore.edit { prefs ->
            // Reset first: the transform may run again on a fresh value.
            saved = false
            val current = decodeSignatures(prefs[savedSignaturesKey])
            val existingIndex = current.indexOfFirst { it.id == normalized.id }
            when {
                existingIndex >= 0 -> {
                    val updated = current.toMutableList()
                    updated[existingIndex] = normalized
                    prefs[savedSignaturesKey] = encodeSignatures(updated)
                    saved = true
                }
                current.size < MAX_SAVED_SIGNATURES -> {
                    prefs[savedSignaturesKey] =
                        encodeSignatures(current + normalized)
                    saved = true
                }
            }
        }
        return saved
    }

    override suspend fun delete(id: String): Boolean {
        if (id.isBlank()) return false
        var removed = false
        context.wathiqSignaturesDataStore.edit { prefs ->
            removed = false
            val current = decodeSignatures(prefs[savedSignaturesKey])
            val remaining = current.filterNot { it.id == id }
            if (remaining.size != current.size) {
                removed = true
                if (remaining.isEmpty()) {
                    prefs.remove(savedSignaturesKey)
                } else {
                    prefs[savedSignaturesKey] = encodeSignatures(remaining)
                }
            }
        }
        return removed
    }
}

/**
 * Returns the storable form of [signature], or null when it is invalid:
 * blank/over-long id, blank name, non-finite or non-positive aspect ratio,
 * or payload that does not satisfy the kind's rule (see [SavedSignature]) —
 * for drawn signatures that includes an empty stroke, a non-finite
 * coordinate (NaN/infinity), a non-finite or non-positive stroke width, and
 * exceeding the stroke/point limits. Finite out-of-range coordinates,
 * stroke widths and aspect ratios are clamped rather than rejected; name,
 * text and style are trimmed and capped without splitting a surrogate pair.
 */
internal fun normalizeSavedSignature(signature: SavedSignature): SavedSignature? {
    if (signature.id.isBlank() || signature.id.length > MAX_SIGNATURE_ID_LENGTH) {
        return null
    }
    val name = truncateSignatureField(
        signature.name.trim(), MAX_SIGNATURE_NAME_LENGTH
    )
    if (name.isEmpty()) return null
    if (!signature.aspectRatio.isFinite() || signature.aspectRatio <= 0f) {
        return null
    }
    val style = signature.style
        ?.let { truncateSignatureField(it.trim(), MAX_SIGNATURE_STYLE_LENGTH) }
        ?.takeIf { it.isNotEmpty() }
    val text: String?
    val strokes: List<SignatureStroke>
    when (signature.kind) {
        SavedSignatureKind.DRAWN -> {
            text = null
            strokes = normalizeStrokes(signature.strokes) ?: return null
            if (strokes.isEmpty()) return null
        }
        SavedSignatureKind.TEXT -> {
            val rawText = signature.text ?: return null
            val trimmed = truncateSignatureField(
                rawText.trim(), MAX_SIGNATURE_TEXT_LENGTH
            )
            if (trimmed.isEmpty()) return null
            text = trimmed
            strokes = emptyList()
        }
    }
    return signature.copy(
        name = name,
        text = text,
        style = style,
        strokes = strokes,
        aspectRatio = signature.aspectRatio
            .coerceIn(MIN_SIGNATURE_ASPECT_RATIO, MAX_SIGNATURE_ASPECT_RATIO),
        createdAtEpochMs = signature.createdAtEpochMs.coerceAtLeast(0L)
    )
}

/**
 * Returns the storable form of [strokes], or null when any stroke is empty,
 * holds a non-finite coordinate, has a non-finite or non-positive width, or
 * the stroke/point limits are exceeded. Coordinates are clamped into 0..1
 * (with -0.0 folded to 0.0 so equality is stable) and widths are clamped.
 */
private fun normalizeStrokes(
    strokes: List<SignatureStroke>
): List<SignatureStroke>? {
    if (strokes.size > MAX_STROKES_PER_SIGNATURE) return null
    var totalPoints = 0
    val normalized = ArrayList<SignatureStroke>(strokes.size)
    for (stroke in strokes) {
        if (stroke.points.isEmpty() ||
            stroke.points.size > MAX_POINTS_PER_STROKE
        ) {
            return null
        }
        if (!stroke.widthNorm.isFinite() || stroke.widthNorm <= 0f) return null
        totalPoints += stroke.points.size
        if (totalPoints > MAX_TOTAL_POINTS_PER_SIGNATURE) return null
        val points = ArrayList<SignaturePoint>(stroke.points.size)
        for (point in stroke.points) {
            if (!point.x.isFinite() || !point.y.isFinite()) return null
            points += SignaturePoint(
                point.x.coerceIn(0f, 1f) + 0f,
                point.y.coerceIn(0f, 1f) + 0f
            )
        }
        normalized += SignatureStroke(
            points = points,
            widthNorm = stroke.widthNorm.coerceIn(
                MIN_SIGNATURE_STROKE_WIDTH_NORM,
                MAX_SIGNATURE_STROKE_WIDTH_NORM
            )
        )
    }
    return normalized
}

/** Caps [value] at [maxLength] without splitting a surrogate pair. */
private fun truncateSignatureField(value: String, maxLength: Int): String {
    if (value.length <= maxLength) return value
    var end = maxLength
    if (value[end - 1].isHighSurrogate()) end--
    return value.substring(0, end)
}

/**
 * Normalizes each entry, drops invalid ones, de-duplicates by id (first
 * occurrence wins, so the library invariant of unique ids holds even for
 * corrupt stored data), and caps the list at [MAX_SAVED_SIGNATURES]. Order
 * is otherwise preserved.
 */
private fun normalizeSignatureList(
    signatures: List<SavedSignature>
): List<SavedSignature> {
    val seenIds = HashSet<String>()
    val normalized = ArrayList<SavedSignature>()
    for (signature in signatures) {
        val entry = normalizeSavedSignature(signature) ?: continue
        if (!seenIds.add(entry.id)) continue
        normalized += entry
        if (normalized.size >= MAX_SAVED_SIGNATURES) break
    }
    return normalized
}

/*
 * Stored format, version 1:
 *
 *   v1
 *   <id>\t<name>\t<kind>\t<text>\t<style>\t<colorArgb>\t<aspectRatio>\t<createdAtEpochMs>\t<strokes>
 *   ...
 *
 * <id>, <name>, <text> and <style> are Base64url-no-padding of their UTF-8
 * bytes, so Arabic names/text, newlines, tabs and any other characters
 * survive verbatim without escaping rules; <text>/<style> are "-" when
 * absent. <kind> is the lowercase storage name (drawn, text). <colorArgb>
 * is 8 lowercase hex digits of the unsigned ARGB value. <strokes> is "-"
 * when empty, else strokes joined by "|", each stroke
 * "<widthNorm>:x,y;x,y;...". Floats use Float.toString, which round-trips
 * exactly. The codec is pure Kotlin (no android.util.Base64, unavailable to
 * JVM unit tests, and no java.util.Base64, which needs API 26 while minSdk
 * is 24), so encode and decode are directly unit-testable.
 */

internal fun encodeSignatures(signatures: List<SavedSignature>): String {
    val normalized = normalizeSignatureList(signatures)
    if (normalized.isEmpty()) return SIGNATURES_FORMAT_VERSION
    return buildString {
        append(SIGNATURES_FORMAT_VERSION)
        for (signature in normalized) {
            append('\n')
            append(base64UrlEncode(signature.id.toByteArray(Charsets.UTF_8)))
            append('\t')
            append(base64UrlEncode(signature.name.toByteArray(Charsets.UTF_8)))
            append('\t'); append(signature.kind.storageName)
            append('\t')
            val text = signature.text
            if (text == null) {
                append('-')
            } else {
                append(base64UrlEncode(text.toByteArray(Charsets.UTF_8)))
            }
            append('\t')
            val style = signature.style
            if (style == null) {
                append('-')
            } else {
                append(base64UrlEncode(style.toByteArray(Charsets.UTF_8)))
            }
            append('\t')
            append(signature.colorArgb.toUInt().toString(16).padStart(8, '0'))
            append('\t'); append(signature.aspectRatio)
            append('\t'); append(signature.createdAtEpochMs)
            append('\t')
            if (signature.strokes.isEmpty()) {
                append('-')
            } else {
                signature.strokes.joinTo(this, separator = "|") { stroke ->
                    buildString {
                        append(stroke.widthNorm)
                        append(':')
                        stroke.points.joinTo(this, separator = ";") { point ->
                            "${point.x},${point.y}"
                        }
                    }
                }
            }
        }
    }
}

/**
 * Tolerant parse: a missing/blank value or an unknown version yields an
 * empty list, and individual malformed lines (wrong field count, unknown
 * kind, non-numeric or non-finite numbers, invalid Base64, payload that
 * fails the kind's rule, over-limit stroke/point counts, duplicate ids) are
 * skipped while valid entries are kept, in stored order. Nothing here
 * throws on corrupt data.
 */
internal fun decodeSignatures(raw: String?): List<SavedSignature> {
    if (raw.isNullOrBlank() || raw.length > MAX_STORED_SIGNATURES_LENGTH) {
        return emptyList()
    }
    val lines = raw.lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != SIGNATURES_FORMAT_VERSION) {
        return emptyList()
    }
    val parsed = ArrayList<SavedSignature>()
    val seenIds = HashSet<String>()
    var examined = 0
    while (lines.hasNext() && examined < MAX_STORED_LINES_EXAMINED) {
        examined++
        val line = lines.next()
        if (line.isBlank()) continue
        val signature = decodeSignatureLine(line) ?: continue
        if (!seenIds.add(signature.id)) continue
        parsed += signature
        if (parsed.size >= MAX_SAVED_SIGNATURES) break
    }
    return parsed
}

/** Parses one stored line, or returns null when it is malformed/invalid. */
private fun decodeSignatureLine(line: String): SavedSignature? {
    val parts = line.split('\t')
    if (parts.size != 9) return null
    val idBytes = base64UrlDecode(parts[0].trim()) ?: return null
    val nameBytes = base64UrlDecode(parts[1].trim()) ?: return null
    val kind = SavedSignatureKind.fromStorageName(parts[2].trim()) ?: return null
    val textField = parts[3].trim()
    val text = if (textField == "-") {
        null
    } else {
        val textBytes = base64UrlDecode(textField) ?: return null
        String(textBytes, Charsets.UTF_8)
    }
    val styleField = parts[4].trim()
    val style = if (styleField == "-") {
        null
    } else {
        val styleBytes = base64UrlDecode(styleField) ?: return null
        String(styleBytes, Charsets.UTF_8)
    }
    val colorArgb = parts[5].trim().toUIntOrNull(16)?.toInt() ?: return null
    val aspectRatio = parts[6].trim().toFloatOrNull() ?: return null
    val createdAt = parts[7].trim().toLongOrNull() ?: return null
    val strokes = decodeStrokes(parts[8].trim()) ?: return null
    // Normalization is the single validity gate, shared with the write
    // path: clamping, per-kind payload rules and limits all apply
    // identically to data read back from disk.
    return normalizeSavedSignature(
        SavedSignature(
            id = String(idBytes, Charsets.UTF_8),
            name = String(nameBytes, Charsets.UTF_8),
            kind = kind,
            text = text,
            style = style,
            strokes = strokes,
            colorArgb = colorArgb,
            aspectRatio = aspectRatio,
            createdAtEpochMs = createdAt
        )
    )
}

/** "-" decodes to no strokes; null return means the field is malformed. */
private fun decodeStrokes(field: String): List<SignatureStroke>? {
    if (field == "-") return emptyList()
    if (field.isEmpty()) return null
    val entries = field.split('|')
    if (entries.size > MAX_STROKES_PER_SIGNATURE) return null
    var totalPoints = 0
    val strokes = ArrayList<SignatureStroke>(entries.size)
    for (entry in entries) {
        val separator = entry.indexOf(':')
        if (separator <= 0 || separator == entry.length - 1) return null
        val widthNorm = entry.substring(0, separator).toFloatOrNull()
            ?: return null
        val pointEntries = entry.substring(separator + 1).split(';')
        if (pointEntries.size > MAX_POINTS_PER_STROKE) return null
        totalPoints += pointEntries.size
        if (totalPoints > MAX_TOTAL_POINTS_PER_SIGNATURE) return null
        val points = ArrayList<SignaturePoint>(pointEntries.size)
        for (pointEntry in pointEntries) {
            val coords = pointEntry.split(',')
            if (coords.size != 2) return null
            val x = coords[0].toFloatOrNull() ?: return null
            val y = coords[1].toFloatOrNull() ?: return null
            points += SignaturePoint(x, y)
        }
        strokes += SignatureStroke(points, widthNorm)
    }
    return strokes
}

private const val SIGNATURES_FORMAT_VERSION = "v1"

/** Bounds work on a corrupt oversized value; valid data needs far fewer. */
private const val MAX_STORED_LINES_EXAMINED = MAX_SAVED_SIGNATURES * 4

/**
 * Bounds work/memory on a corrupt oversized value. The largest valid value
 * (50 signatures of 10,000 points each) is well under this.
 */
private const val MAX_STORED_SIGNATURES_LENGTH = 32 * 1024 * 1024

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
