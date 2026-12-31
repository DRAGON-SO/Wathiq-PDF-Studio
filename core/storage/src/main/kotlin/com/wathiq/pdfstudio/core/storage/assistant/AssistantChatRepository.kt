package com.wathiq.pdfstudio.core.storage.assistant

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
import kotlinx.coroutines.flow.map

/**
 * Wathiq AI conversation history, saved per document.
 *
 * Deliberately a dedicated DataStore file (`wathiq_ai_chats`), separate
 * from preferences/bookmarks and completely outside Room — the Room v2
 * schema is untouched by the assistant. Keyed by the same opaque
 * document identity (fingerprint) the reader uses for bookmarks.
 * Nothing here leaves the device.
 */
enum class AssistantRole { USER, ASSISTANT }

data class AssistantChatMessage(
    val role: AssistantRole,
    val text: String,
    /** Zero-based pages cited by an assistant answer, for tap-to-jump. */
    val citationPages: List<Int> = emptyList(),
    val createdAtEpochMs: Long = 0L
)

/**
 * Outcome of an append. [prunedDocuments] > 0 means the storage caps
 * (50 documents / 6M chars) deleted that many oldest other documents'
 * chats in the same edit — the UI must tell the user, never silent.
 */
data class AssistantAppendResult(val prunedDocuments: Int = 0)

interface AssistantChatRepository {
    fun messages(documentKey: String): Flow<List<AssistantChatMessage>>
    suspend fun append(
        documentKey: String,
        message: AssistantChatMessage
    ): AssistantAppendResult

    /**
     * Appends several messages in ONE store edit (e.g. a question and
     * its answer together), so observers never see a half-saved pair
     * and a process death cannot persist a dangling question.
     */
    suspend fun appendAll(
        documentKey: String,
        messages: List<AssistantChatMessage>
    ): AssistantAppendResult
    suspend fun clear(documentKey: String)
}

/** Bound total stored conversations; oldest documents are pruned. */
internal const val MAX_ASSISTANT_DOCUMENTS = 50

/** Bound total stored chat size across all documents (characters). */
internal const val MAX_ASSISTANT_TOTAL_CHARS = 6_000_000

/**
 * A blank document key is a programming error, never a silent no-op:
 * silently dropping a conversation is how history "mysteriously"
 * disappears. Callers without an identity must say so in the UI and
 * keep the chat session-only instead of calling the repository.
 */
internal fun requireAssistantDocumentKey(documentKey: String): String {
    require(documentKey.isNotBlank()) {
        "Assistant chat requires a non-blank document key"
    }
    return documentKey
}

/**
 * Pure prune planner: which stored documents to drop so both the
 * document-count and total-size caps hold. Oldest first; [keepKey]
 * (the just-written document) is never pruned.
 */
internal fun assistantPrunePlan(
    entries: List<Triple<String, Long, Int>>,
    keepKey: String,
    maxDocuments: Int = MAX_ASSISTANT_DOCUMENTS,
    maxTotalChars: Int = MAX_ASSISTANT_TOTAL_CHARS
): List<String> {
    var remainingDocs = entries.size
    var remainingChars = entries.sumOf { it.third }
    if (remainingDocs <= maxDocuments && remainingChars <= maxTotalChars) {
        return emptyList()
    }
    val drop = ArrayList<String>()
    for ((key, _, size) in entries
        .filter { it.first != keepKey }
        .sortedBy { it.second }
    ) {
        if (remainingDocs <= maxDocuments &&
            remainingChars <= maxTotalChars
        ) {
            break
        }
        drop += key
        remainingDocs--
        remainingChars -= size
    }
    return drop
}

internal const val MAX_ASSISTANT_MESSAGES_PER_DOCUMENT = 200
internal const val MAX_ASSISTANT_MESSAGE_CHARS = 12_000
internal const val MAX_ASSISTANT_CITATIONS = 24

private val Context.wathiqAssistantDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "wathiq_ai_chats")

@Singleton
class DefaultAssistantChatRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : AssistantChatRepository {

    override fun messages(documentKey: String): Flow<List<AssistantChatMessage>> {
        val key = stringPreferencesKey(
            assistantPreferenceKeyName(requireAssistantDocumentKey(documentKey))
        )
        return context.wathiqAssistantDataStore.data
            .map { prefs -> decodeAssistantMessages(prefs[key]) }
            .distinctUntilChanged()
    }

    override suspend fun append(
        documentKey: String,
        message: AssistantChatMessage
    ) = appendAll(documentKey, listOf(message))

    override suspend fun appendAll(
        documentKey: String,
        messages: List<AssistantChatMessage>
    ): AssistantAppendResult {
        requireAssistantDocumentKey(documentKey)
        val usable = messages.filter { it.text.isNotBlank() }
        if (usable.isEmpty()) return AssistantAppendResult()
        val key = stringPreferencesKey(assistantPreferenceKeyName(documentKey))
        var pruned = 0
        context.wathiqAssistantDataStore.edit { prefs ->
            val current = decodeAssistantMessages(prefs[key])
            prefs[key] = encodeAssistantMessages(current + usable)
            pruned = pruneOldDocuments(prefs, keepKey = key.name)
        }
        return AssistantAppendResult(prunedDocuments = pruned)
    }

    /**
     * Caps stored chats by document count AND total size so the store
     * cannot grow without bound across many documents. Oldest (by last
     * message time) are removed first, inside the same atomic edit as
     * the append; the just-written document is always kept.
     */
    /** Returns how many documents' chats were deleted. */
    private fun pruneOldDocuments(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        keepKey: String
    ): Int {
        val docKeys = prefs.asMap().keys
            .filter { it.name.startsWith("doc_") }
        val totalChars = docKeys.sumOf { key ->
            @Suppress("UNCHECKED_CAST")
            (prefs[key as Preferences.Key<String>] ?: "").length
        }
        if (docKeys.size <= MAX_ASSISTANT_DOCUMENTS &&
            totalChars <= MAX_ASSISTANT_TOTAL_CHARS
        ) {
            return 0
        }
        val entries = docKeys.map { key ->
            @Suppress("UNCHECKED_CAST")
            val raw = prefs[key as Preferences.Key<String>] ?: ""
            Triple(
                key.name,
                decodeAssistantMessages(raw).lastOrNull()
                    ?.createdAtEpochMs ?: 0L,
                raw.length
            )
        }
        val byName = docKeys.associateBy { it.name }
        var removed = 0
        for (name in assistantPrunePlan(entries, keepKey)) {
            val key = byName[name] ?: continue
            @Suppress("UNCHECKED_CAST")
            prefs.remove(key as Preferences.Key<String>)
            removed++
        }
        return removed
    }

    override suspend fun clear(documentKey: String) {
        val key = stringPreferencesKey(
            assistantPreferenceKeyName(requireAssistantDocumentKey(documentKey))
        )
        context.wathiqAssistantDataStore.edit { prefs -> prefs.remove(key) }
    }
}

/** Same safe-key policy as bookmarks: hex as-is, anything else hashed. */
internal fun assistantPreferenceKeyName(documentKey: String): String {
    val trimmed = documentKey.trim()
    val isSafeHex = trimmed.length in 8..128 &&
        trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    if (isSafeHex) return "doc_" + trimmed.lowercase()
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(trimmed.toByteArray(Charsets.UTF_8))
    return "doc_h_" + digest.joinToString("") { byte -> "%02x".format(byte) }
}

/*
 * Stored format v1, one message per line:
 *   v1
 *   <U|A>\t<createdAtEpochMs>\t<page,page,...>\t<base64url-no-padding text>
 * Pure-Kotlin codec (no android.util.Base64 / java.util.Base64) so it is
 * unit-testable on the JVM and safe on minSdk 24.
 */

internal fun normalizeAssistantMessages(
    messages: List<AssistantChatMessage>
): List<AssistantChatMessage> = messages
    .filter { it.text.isNotBlank() }
    .map { message ->
        message.copy(
            text = truncateAssistantText(message.text),
            citationPages = message.citationPages
                .filter { it >= 0 }.distinct()
                .take(MAX_ASSISTANT_CITATIONS),
            createdAtEpochMs = message.createdAtEpochMs.coerceAtLeast(0L)
        )
    }
    .takeLast(MAX_ASSISTANT_MESSAGES_PER_DOCUMENT)

private fun truncateAssistantText(text: String): String {
    if (text.length <= MAX_ASSISTANT_MESSAGE_CHARS) return text
    var end = MAX_ASSISTANT_MESSAGE_CHARS
    if (text[end - 1].isHighSurrogate()) end--
    return text.substring(0, end)
}

internal fun encodeAssistantMessages(
    messages: List<AssistantChatMessage>
): String {
    val normalized = normalizeAssistantMessages(messages)
    if (normalized.isEmpty()) return ASSISTANT_FORMAT_VERSION
    return buildString {
        append(ASSISTANT_FORMAT_VERSION)
        for (message in normalized) {
            append('\n')
            append(if (message.role == AssistantRole.USER) 'U' else 'A')
            append('\t')
            append(message.createdAtEpochMs)
            append('\t')
            append(message.citationPages.joinToString(","))
            append('\t')
            append(assistantBase64UrlEncode(message.text.toByteArray(Charsets.UTF_8)))
        }
    }
}

/** Tolerant parse: corrupt lines are skipped, never thrown. */
internal fun decodeAssistantMessages(raw: String?): List<AssistantChatMessage> {
    if (raw.isNullOrBlank()) return emptyList()
    val lines = raw.lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != ASSISTANT_FORMAT_VERSION) {
        return emptyList()
    }
    val parsed = ArrayList<AssistantChatMessage>()
    var examined = 0
    while (lines.hasNext() && examined < MAX_ASSISTANT_MESSAGES_PER_DOCUMENT * 4) {
        examined++
        val line = lines.next()
        if (line.isBlank()) continue
        val parts = line.split('\t')
        if (parts.size != 4) continue
        val role = when (parts[0]) {
            "U" -> AssistantRole.USER
            "A" -> AssistantRole.ASSISTANT
            else -> continue
        }
        val createdAt = parts[1].trim().toLongOrNull() ?: continue
        val pages = if (parts[2].isBlank()) emptyList() else {
            parts[2].split(',').mapNotNull { it.trim().toIntOrNull() }
        }
        val bytes = assistantBase64UrlDecode(parts[3].trim()) ?: continue
        val text = String(bytes, Charsets.UTF_8)
        if (text.isBlank()) continue
        parsed += AssistantChatMessage(role, text, pages, createdAt)
    }
    return normalizeAssistantMessages(parsed)
}

private const val ASSISTANT_FORMAT_VERSION = "v1"

private const val B64_ALPHABET =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

internal fun assistantBase64UrlEncode(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val out = StringBuilder((bytes.size + 2) / 3 * 4)
    var i = 0
    while (i + 3 <= bytes.size) {
        val v = ((bytes[i].toInt() and 0xFF) shl 16) or
            ((bytes[i + 1].toInt() and 0xFF) shl 8) or
            (bytes[i + 2].toInt() and 0xFF)
        out.append(B64_ALPHABET[(v shr 18) and 0x3F])
        out.append(B64_ALPHABET[(v shr 12) and 0x3F])
        out.append(B64_ALPHABET[(v shr 6) and 0x3F])
        out.append(B64_ALPHABET[v and 0x3F])
        i += 3
    }
    when (bytes.size - i) {
        1 -> {
            val v = (bytes[i].toInt() and 0xFF) shl 16
            out.append(B64_ALPHABET[(v shr 18) and 0x3F])
            out.append(B64_ALPHABET[(v shr 12) and 0x3F])
        }
        2 -> {
            val v = ((bytes[i].toInt() and 0xFF) shl 16) or
                ((bytes[i + 1].toInt() and 0xFF) shl 8)
            out.append(B64_ALPHABET[(v shr 18) and 0x3F])
            out.append(B64_ALPHABET[(v shr 12) and 0x3F])
            out.append(B64_ALPHABET[(v shr 6) and 0x3F])
        }
    }
    return out.toString()
}

internal fun assistantBase64UrlDecode(text: String): ByteArray? {
    if (text.isEmpty()) return ByteArray(0)
    val values = IntArray(text.length)
    for (i in text.indices) {
        val v = B64_ALPHABET.indexOf(text[i])
        if (v < 0) return null
        values[i] = v
    }
    val out = ArrayList<Byte>(text.length * 3 / 4 + 3)
    var i = 0
    while (i + 4 <= values.size) {
        val v = (values[i] shl 18) or (values[i + 1] shl 12) or
            (values[i + 2] shl 6) or values[i + 3]
        out += ((v shr 16) and 0xFF).toByte()
        out += ((v shr 8) and 0xFF).toByte()
        out += (v and 0xFF).toByte()
        i += 4
    }
    when (values.size - i) {
        0 -> Unit
        2 -> {
            val v = (values[i] shl 18) or (values[i + 1] shl 12)
            out += ((v shr 16) and 0xFF).toByte()
        }
        3 -> {
            val v = (values[i] shl 18) or (values[i + 1] shl 12) or
                (values[i + 2] shl 6)
            out += ((v shr 16) and 0xFF).toByte()
            out += ((v shr 8) and 0xFF).toByte()
        }
        else -> return null
    }
    return ByteArray(out.size) { out[it] }
}
