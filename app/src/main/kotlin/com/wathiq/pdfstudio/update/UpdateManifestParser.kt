package com.wathiq.pdfstudio.update

/**
 * Parsed `wathiq-update.json` (schemaVersion 1). [sha256] is normalised
 * to lowercase hex; [apkAssetName] names the release asset whose
 * `browser_download_url` becomes the download URL (the URL itself is
 * never read from the manifest).
 */
internal data class UpdateMetadata(
    val versionCode: Long,
    val versionName: String,
    val apkAssetName: String,
    val sha256: String,
    val sizeBytes: Long,
    val notesAr: String,
    val notesEn: String
)

/**
 * Pure-JVM parser/validator for `wathiq-update.json`, extracted from
 * [UpdateManager] with its validation rules unchanged (same required
 * fields, same type strictness, same caps). It deliberately does not use
 * `org.json`: that is an Android stub on the unit-test classpath, and a
 * dependency-free parse keeps the engine dependency-free too. Malformed,
 * incomplete or invalid input yields null; this never throws. Unknown
 * extra fields are ignored for forward compatibility.
 */
internal object UpdateManifestParser {

    private const val SUPPORTED_SCHEMA_VERSION = 1L
    private const val MAX_APK_BYTES = 2_000_000_000L
    private val SHA256_HEX = Regex("[0-9a-f]{64}")

    fun parse(json: String): UpdateMetadata? {
        val root = try {
            // Tolerate a UTF-8 BOM from a hand-edited manifest file.
            JsonReader(json.removePrefix("\uFEFF")).readDocument()
        } catch (e: Exception) {
            return null
        }
        val obj = root as? Map<*, *> ?: return null

        val schemaVersion = reqLong(obj, "schemaVersion") ?: return null
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) return null
        val versionCode = reqLong(obj, "versionCode") ?: return null
        val versionName = reqString(obj, "versionName") ?: return null
        val apkAssetName = reqString(obj, "apkAssetName") ?: return null
        val sha256 = (reqString(obj, "sha256") ?: return null).lowercase()
        val sizeBytes = reqLong(obj, "sizeBytes") ?: return null
        val notes = obj["notes"] as? Map<*, *> ?: return null
        val notesAr = reqString(notes, "ar") ?: return null
        val notesEn = reqString(notes, "en") ?: return null

        if (versionCode <= 0L ||
            versionName.isBlank() ||
            apkAssetName.isBlank() ||
            apkAssetName.contains('/') ||
            apkAssetName.contains('\\') ||
            !apkAssetName.endsWith(".apk", ignoreCase = true) ||
            !SHA256_HEX.matches(sha256) ||
            sizeBytes <= 0L ||
            sizeBytes > MAX_APK_BYTES
        ) {
            return null
        }
        return UpdateMetadata(
            versionCode, versionName, apkAssetName, sha256, sizeBytes, notesAr, notesEn
        )
    }

    private fun reqString(obj: Map<*, *>, key: String): String? =
        obj[key] as? String

    /**
     * Mirrors the previous `org.json` rule: the value must be a JSON
     * number with no fractional part (`10` and `10.0` pass, `"10"` and
     * `10.5` do not). Out-of-range magnitudes saturate like
     * [Double.toLong], after which the caller's caps reject them.
     */
    private fun reqLong(obj: Map<*, *>, key: String): Long? {
        val number = obj[key] as? JsonNumber ?: return null
        number.raw.toLongOrNull()?.let { return it }
        val asDouble = number.raw.toDoubleOrNull() ?: return null
        if (asDouble != Math.floor(asDouble)) return null
        return asDouble.toLong()
    }
}

/** A JSON number kept as its raw token so [UpdateManifestParser] can
 * apply the exact integral-value rule above. */
private class JsonNumber(val raw: String)

/**
 * Minimal strict JSON reader (objects, arrays, strings with escapes,
 * numbers, booleans, null) producing `Map<String, Any?>` / `List<Any?>` /
 * [String] / [JsonNumber] / [Boolean] / null. Duplicate object keys keep
 * the last value, matching `org.json`. Nesting is capped so a hostile
 * manifest cannot overflow the stack. Any syntax error throws
 * [IllegalArgumentException]; the caller converts that to null.
 */
private class JsonReader(private val text: String) {

    private var pos = 0

    fun readDocument(): Any? {
        val value = readValue(depth = 0)
        skipWhitespace()
        if (pos != text.length) fail()
        return value
    }

    private fun readValue(depth: Int): Any? {
        if (depth > MAX_DEPTH) fail()
        skipWhitespace()
        if (pos >= text.length) fail()
        return when (text[pos]) {
            '{' -> readObject(depth)
            '[' -> readArray(depth)
            '"' -> readString()
            't' -> readLiteral("true", true)
            'f' -> readLiteral("false", false)
            'n' -> readLiteral("null", null)
            '-', in '0'..'9' -> readNumber()
            else -> fail()
        }
    }

    private fun readObject(depth: Int): Map<String, Any?> {
        expect('{')
        val map = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (consume('}')) return map
        while (true) {
            skipWhitespace()
            if (pos >= text.length || text[pos] != '"') fail()
            val key = readString()
            skipWhitespace()
            expect(':')
            map[key] = readValue(depth + 1)
            skipWhitespace()
            if (consume('}')) return map
            expect(',')
        }
    }

    private fun readArray(depth: Int): List<Any?> {
        expect('[')
        val list = mutableListOf<Any?>()
        skipWhitespace()
        if (consume(']')) return list
        while (true) {
            list += readValue(depth + 1)
            skipWhitespace()
            if (consume(']')) return list
            expect(',')
        }
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (true) {
            if (pos >= text.length) fail()
            val c = text[pos++]
            when {
                c == '"' -> return out.toString()
                c == '\\' -> {
                    if (pos >= text.length) fail()
                    when (val esc = text[pos++]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) fail()
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16) ?: fail()
                            out.append(code.toChar())
                            pos += 4
                        }
                        else -> fail()
                    }
                }
                c < ' ' -> fail() // unescaped control character
                else -> out.append(c)
            }
        }
    }

    private fun readNumber(): JsonNumber {
        val start = pos
        consume('-')
        if (pos >= text.length) fail()
        when {
            text[pos] == '0' -> pos++
            text[pos] in '1'..'9' -> {
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            else -> fail()
        }
        if (pos < text.length && text[pos] == '.') {
            pos++
            if (pos >= text.length || text[pos] !in '0'..'9') fail()
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            if (pos >= text.length || text[pos] !in '0'..'9') fail()
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        return JsonNumber(text.substring(start, pos))
    }

    private fun readLiteral(word: String, value: Any?): Any? {
        if (!text.startsWith(word, pos)) fail()
        pos += word.length
        return value
    }

    private fun skipWhitespace() {
        while (pos < text.length &&
            (text[pos] == ' ' || text[pos] == '\t' ||
                text[pos] == '\n' || text[pos] == '\r')
        ) {
            pos++
        }
    }

    private fun consume(c: Char): Boolean =
        if (pos < text.length && text[pos] == c) {
            pos++
            true
        } else {
            false
        }

    private fun expect(c: Char) {
        if (!consume(c)) fail()
    }

    private fun fail(): Nothing = throw IllegalArgumentException("Invalid JSON")

    private companion object {
        const val MAX_DEPTH = 64
    }
}
