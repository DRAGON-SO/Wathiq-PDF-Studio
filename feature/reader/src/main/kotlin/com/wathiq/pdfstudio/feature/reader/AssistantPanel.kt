package com.wathiq.pdfstudio.feature.reader

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.storage.assistant.AssistantChatMessage
import com.wathiq.pdfstudio.core.storage.assistant.AssistantRole
import com.wathiq.pdfstudio.core.storage.assistant.DefaultAssistantChatRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Wathiq AI panel — deliberately a panel *inside* the reader, not a
 * separate navigation destination, so opening it never closes the
 * PDFium session or loses a password-unlocked document.
 *
 * Indexing is chunked with current-page priority and is cancellable:
 * pages are extracted one at a time through the single PDFium Actor
 * with a yield between pages, so rendering/search stay responsive.
 * Scanned pages without a text layer are reported honestly: the OCR
 * tool (which embeds a searchable text layer) must run first; this
 * panel then answers from that layer. Local by default; Gemini only
 * with the user's own key and explicit per-send consent, sending
 * retrieved passages only. Voice uses the device speech engines.
 */

/**
 * Label appended to EVERY locally-produced answer when the user
 * chose a non-local engine — summary/extract/quiz/compare and
 * non-generative questions stay local even in Nano/Gemini mode,
 * and that must never pass silently as the chosen engine.
 */
internal fun localAnswerLabel(
    mode: AssistantMode,
    arabic: Boolean
): String = when (mode) {
    AssistantMode.LOCAL -> ""
    AssistantMode.NANO -> if (arabic) {
        "\n\n(وسم: هذه إجابة محلية استرجاعية، ليست Gemini Nano، " +
            "رغم اختيارك Nano محركاً.)"
    } else {
        "\n\n(Label: this is a local retrieval answer, not " +
            "Gemini Nano, although Nano is your chosen engine.)"
    }
    AssistantMode.GEMINI_API -> if (arabic) {
        "\n\n(وسم: هذه إجابة محلية استرجاعية، ليست Gemini، " +
            "رغم اختيارك Gemini بمفتاحك محركاً.)"
    } else {
        "\n\n(Label: this is a local retrieval answer, not " +
            "Gemini, although Gemini with your key is your chosen engine.)"
    }
}

/**
 * Voice transcript appended to the draft that existed when
 * listening started — recognition never replaces typed text.
 */
internal fun mergeVoiceDraft(base: String, transcript: String): String {
    val spoken = transcript.trim()
    if (spoken.isEmpty()) return base
    if (base.isBlank()) return spoken
    return if (base.endsWith(" ") || base.endsWith("\n")) {
        base + spoken
    } else {
        "$base $spoken"
    }
}

/**
 * Builds a displayable model answer: Markdown stripped (display,
 * saved chat and speech all use this same text), citation chips
 * only for pages actually referenced within the support passages
 * (Arabic-Indic digits understood), and an explicit warning when
 * the model cited nothing or cited pages it was never sent.
 */
private fun modelAnswer(
    headerAr: String,
    headerEn: String,
    rawText: String,
    passages: List<Passage>,
    arabic: Boolean
): AssistantAnswer {
    val cleaned = cleanModelMarkdown(rawText)
    val check = checkModelCitations(cleaned, passages)
    val warning = when {
        check.mentionedNone -> if (arabic) {
            "\n\n(تنبيه: لم يذكر النموذج أي مرجع صفحة، لذا لا توجد " +
                "روابط صفحات موثوقة لهذه الإجابة — تحقق منها في المستند.)"
        } else {
            "\n\n(Warning: the model cited no page, so this answer " +
                "has no trustworthy page links — verify it in the document.)"
        }
        check.unsupportedPages.isNotEmpty() -> if (arabic) {
            "\n\n(تنبيه: ذكر النموذج صفحة/صفحات " +
                check.unsupportedPages.joinToString("، ") +
                " وهي ليست ضمن المقاطع المرسلة إليه، فتجاهلت روابطها " +
                "ولا تُعد مرجعاً موثوقاً.)"
        } else {
            "\n\n(Warning: the model cited page(s) " +
                check.unsupportedPages.joinToString(", ") +
                " which were not among the passages sent to it; " +
                "those links were ignored and are not trustworthy.)"
        }
        else -> ""
    }
    return AssistantAnswer(
        text = (if (arabic) headerAr else headerEn) + cleaned + warning,
        citations = check.citations
    )
}

private data class PendingGeminiSend(
    val question: String,
    val passages: List<Passage>
)

private const val ASSISTANT_INDEX_BATCH = 8

/**
 * A page is "empty" (scanned, no text layer) only when extraction
 * succeeded and found no letter or digit at all. Short pages —
 * titles, dividers, one line — are real text. An extraction error is
 * FAILED, never misreported as a scanned page.
 */
internal fun classifyAssistantPage(
    pageIndex: Int,
    text: String,
    extractionFailed: Boolean = false
): AssistantPageText {
    if (extractionFailed) {
        return AssistantPageText(pageIndex, "", AssistantPageSource.FAILED)
    }
    if (text.none { it.isLetterOrDigit() }) {
        return AssistantPageText(pageIndex, "", AssistantPageSource.EMPTY)
    }
    // Broken encoding (symbols/fragmented letters) is not usable
    // text: try repair, and if it still fails the quality gate the
    // page is GARBLED and only OCR may replace it — never summarised.
    val repaired = repairAssistantArabicText(text)
    return if (assessAssistantTextQuality(repaired).garbled ||
        assessAssistantTextQuality(text).garbled &&
        assessAssistantTextQuality(repaired).score < 0.55
    ) {
        AssistantPageText(pageIndex, "", AssistantPageSource.GARBLED)
    } else {
        AssistantPageText(
            pageIndex, repaired, AssistantPageSource.TEXT_LAYER
        )
    }
}

/**
 * Last document's extracted pages + index, reused on reopen instead
 * of re-extracting every page. One document only, keyed by document
 * fingerprint + page count. Without a fingerprint there is NO shared
 * cache (identityHashCode keys collide and are reused after GC, which
 * could serve another document's text). Password-protected documents
 * are never cached and their chat is never persisted: protected text
 * must not outlive the unlocked session in a static holder or store.
 *
 * All access is synchronised and writes carry the generation from
 * [begin]: a cancelled indexing job from a previous document/panel
 * can never overwrite the current document's cache entry.
 */
internal class AssistantIndexCacheStore {
    data class Entry(
        val key: String,
        val index: DocumentIndex?,
        val collected: Map<Int, AssistantPageText>,
        val emptyPages: Int
    )

    private var entry: Entry? = null
    private var generation: Long = 0L
    private var activeKey: String? = null

    @Synchronized
    fun begin(key: String?): Long {
        generation++
        activeKey = key
        return generation
    }

    @Synchronized
    fun get(key: String?): Entry? =
        if (key != null && entry?.key == key) entry else null

    @Synchronized
    fun put(
        generation: Long,
        key: String?,
        index: DocumentIndex?,
        collected: Map<Int, AssistantPageText>,
        emptyPages: Int
    ): Boolean {
        if (key == null || generation != this.generation ||
            activeKey != key
        ) {
            return false
        }
        // Failed pages are not cached: they are retried on reopen.
        val kept = collected.filterValues {
            it.source != AssistantPageSource.FAILED
        }
        entry = Entry(key, index, HashMap(kept), emptyPages)
        return true
    }

    @Synchronized
    fun clear(key: String?) {
        if (key == null || entry?.key == key) entry = null
    }
}

internal object AssistantIndexCache {
    val store = AssistantIndexCacheStore()
}

/** Null when there is no stable document identity: no shared cache. */
internal fun assistantCacheKey(
    documentKey: String?,
    pageCount: Int,
    isPasswordProtected: Boolean = false
): String? = if (!documentKey.isNullOrBlank() && !isPasswordProtected) {
    "doc|$documentKey|$pageCount"
} else {
    null
}

/**
 * Exact coverage note for the index snapshot an answer came from.
 * Empty when that snapshot was complete; never guesses from live
 * progress state that may have advanced since the question was asked.
 */
internal fun assistantCoverageNote(
    snapshotIndexedPages: Int,
    totalPages: Int,
    arabic: Boolean
): String = if (totalPages > 0 && snapshotIndexedPages < totalPages) {
    if (arabic) {
        "\n\n(ملحوظة: هذه الإجابة من $snapshotIndexedPages من " +
            "$totalPages صفحة فُهرست وقت السؤال؛ قد تتغير بعد اكتمال الفهرسة.)"
    } else {
        "\n\n(Note: this answer used $snapshotIndexedPages of " +
            "$totalPages pages indexed when asked; it may change once " +
            "indexing completes.)"
    }
} else {
    ""
}

/**
 * Waiting / no-text replies are transient UI states, not conversation:
 * persisting them leaves stale "still reading…" messages in history.
 */
internal fun shouldPersistAssistantAnswer(
    hasReadableText: Boolean,
    isPasswordProtected: Boolean
): Boolean = hasReadableText && !isPasswordProtected

/**
 * Stored history merged with anything already shown live (a question
 * asked before restore finished must not be overwritten by it).
 */
internal fun mergeAssistantMessages(
    stored: List<AssistantChatMessage>,
    live: List<AssistantChatMessage>
): List<AssistantChatMessage> {
    if (live.isEmpty()) return stored
    val storedKeys = stored.map {
        Triple(it.role, it.text, it.createdAtEpochMs)
    }.toSet()
    return stored + live.filter {
        Triple(it.role, it.text, it.createdAtEpochMs) !in storedKeys
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantPanel(
    session: PdfiumDocumentSession,
    documentKey: String?,
    documentName: String?,
    pageCount: Int,
    currentPage: Int,
    isArabic: Boolean,
    isPasswordProtected: Boolean = false,
    onClose: () -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember(context) {
        DefaultAssistantChatRepository(context.applicationContext)
    }
    val provider = remember { LocalRetrievalProvider() }
    fun t(ar: String, en: String): String = if (isArabic) ar else en

    var messages by remember(session, documentKey) {
        mutableStateOf<List<AssistantChatMessage>>(emptyList())
    }
    var index by remember(session) { mutableStateOf<DocumentIndex?>(null) }
    var indexedPages by remember(session) { mutableIntStateOf(0) }
    var emptyPages by remember(session) { mutableIntStateOf(0) }
    var garbledPages by remember(session) { mutableIntStateOf(0) }
    var failedPages by remember(session) { mutableIntStateOf(0) }
    var collectedPages by remember(session) {
        mutableStateOf<Map<Int, AssistantPageText>>(emptyMap())
    }
    var showOcrDialog by remember(session) { mutableStateOf(false) }
    var ocrRunning by remember(session) { mutableStateOf(false) }
    var ocrProgress by remember(session) { mutableStateOf("") }
    var ocrNote by remember(session) { mutableStateOf<String?>(null) }
    val ocrJob = remember(session) { arrayOfNulls<Job>(1) }
    val ocrEngineRef = remember(session) {
        arrayOfNulls<AssistantOcrEngine>(1)
    }
    val ocrStore = remember(context) {
        AssistantOcrIndexStore(context.applicationContext)
    }
    var prunedDocuments by remember(session) { mutableIntStateOf(0) }
    var indexing by remember(session) { mutableStateOf(true) }
    var indexCancelled by remember(session) { mutableStateOf(false) }
    var indexFailed by remember(session) { mutableStateOf(false) }
    var answering by remember(session) { mutableStateOf(false) }
    var input by remember(session) { mutableStateOf("") }
    var saveFailed by remember(session) { mutableStateOf(false) }
    var showInfo by remember(session) { mutableStateOf(false) }
    var showSettings by remember(session) { mutableStateOf(false) }
    var pendingGemini by remember(session) {
        mutableStateOf<PendingGeminiSend?>(null)
    }
    val geminiStore = remember(context) {
        GeminiKeyStore(context.applicationContext)
    }
    var geminiSettings by remember(session) {
        mutableStateOf(geminiStore.settings())
    }
    var nanoStatus by remember(session) {
        mutableStateOf<NanoStatus?>(null)
    }
    var nanoDownloading by remember(session) { mutableStateOf(false) }
    var nanoProgress by remember(session) {
        mutableStateOf<NanoDownloadProgress?>(null)
    }
    var nanoNote by remember(session) { mutableStateOf<String?>(null) }
    var showNanoDownloadConfirm by remember(session) {
        mutableStateOf(false)
    }
    val nanoDownloadJob = remember(session) { arrayOfNulls<Job>(1) }
    LaunchedEffect(session) {
        nanoStatus = AssistantNano.status()
    }
    val voicePrefs = remember(context) {
        AssistantVoicePrefs(context.applicationContext)
    }
    var voiceLanguage by remember(session) {
        mutableStateOf(voicePrefs.language)
    }
    var speechRate by remember(session) {
        mutableFloatStateOf(voicePrefs.speechRate)
    }
    var autoRead by remember(session) { mutableStateOf(voicePrefs.autoRead) }
    var listening by remember(session) { mutableStateOf(false) }
    var voiceError by remember(session) { mutableStateOf<String?>(null) }
    var ttsTick by remember(session) { mutableIntStateOf(0) }
    val speechOutput = remember(session) {
        AssistantSpeechOutput(context) { ttsTick++ }
    }
    // Draft protection for voice input: recognition appends to the
    // draft present when listening started, and if the user edits
    // the field mid-session their correction wins — partials stop
    // applying and the final transcript is shown as a note instead
    // of trampling the edit.
    val voiceDraft = remember(session) {
        object {
            var base: String = ""
            var applied: String = ""
            var userEdited: Boolean = false
        }
    }
    val speechInput = remember(session) {
        AssistantSpeechInput(
            context = context,
            onPartial = { text ->
                if (!voiceDraft.userEdited) {
                    val merged = mergeVoiceDraft(voiceDraft.base, text)
                        .take(1000)
                    voiceDraft.applied = merged
                    input = merged
                }
            },
            onFinal = { text ->
                if (voiceDraft.userEdited) {
                    voiceError = t(
                        "وصل نص صوتي ولم أغيّر مسودتك لأنك عدّلتها أثناء الاستماع: «$text»",
                        "Voice text arrived but I did not change your draft because you edited it while listening: \u201C$text\u201D"
                    )
                } else {
                    val merged = mergeVoiceDraft(voiceDraft.base, text)
                        .take(1000)
                    voiceDraft.applied = merged
                    input = merged
                }
                voiceDraft.userEdited = false
            },
            onError = {
                voiceDraft.userEdited = false
                voiceError = it
            },
            onListeningChanged = { listening = it },
            onNote = { voiceError = it }
        )
    }
    fun beginSpeech() {
        voiceDraft.base = input
        voiceDraft.applied = input
        voiceDraft.userEdited = false
        speechInput.start(voiceLanguage, isArabic)
    }
    DisposableEffect(session) {
        onDispose {
            speechInput.stop()
            speechOutput.shutdown()
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceError = null
            beginSpeech()
        } else {
            voiceError = t(
                "لم يُمنح إذن الميكروفون، لذا لا يمكن التعرف على الكلام. يمكنك الكتابة، أو منح الإذن من إعدادات التطبيق.",
                "Microphone permission was not granted, so speech recognition cannot run. You can type, or grant it in app settings."
            )
        }
    }
    fun startListening() {
        voiceError = null
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            beginSpeech()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    fun speakAnswer(text: String) {
        voiceError = null
        val started = speechOutput.speak(text, voiceLanguage, speechRate)
        if (!started) {
            voiceError = t(
                "محرك النطق غير جاهز، أو لا يوجد صوت للغة المطلوبة على هذا الجهاز. نزّل صوت العربية من إعدادات النطق في الجهاز.",
                "The text-to-speech engine is not ready, or no voice for the requested language exists on this device. Download the Arabic voice in device TTS settings."
            )
        } else if (speechOutput.localeFallback) {
            voiceError = t(
                "تنبيه: لم يؤكّد محرك جهازك صوت ${voiceLanguage.tag} بالضبط (قد يملك عربية بلهجة أخرى فقط)، فاستُخدم صوت عربي عام ولا ندّعي أنه ${voiceLanguage.tag}. نزّل صوت ${voiceLanguage.tag} من إعدادات النطق إن أردته.",
                "Note: your device engine did not confirm an exact ${voiceLanguage.tag} voice (it may only have another Arabic variant), so a general Arabic voice is used and is not claimed to be ${voiceLanguage.tag}. Download the ${voiceLanguage.tag} voice in TTS settings if you want it."
            )
        }
    }
    var showClearConfirm by remember(session) { mutableStateOf(false) }
    val indexJob = remember(session) { arrayOfNulls<Job>(1) }
    val listState = rememberLazyListState()

    // Restore this document's saved conversation ONCE. This panel is
    // the only writer, so collecting the store would only risk the
    // stored value overwriting/flickering live messages mid-chat.
    LaunchedEffect(documentKey) {
        if (isPasswordProtected) return@LaunchedEffect
        val key = documentKey?.takeIf { it.isNotBlank() }
            ?: return@LaunchedEffect
        try {
            messages = mergeAssistantMessages(
                repository.messages(key).first(), messages
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // History unavailable: chat still works for this session.
        }
    }

    // Chunked indexing: current page first, then outward, cancellable.
    // A completed index for this same document/session is reused.
    val cacheKey = assistantCacheKey(
        documentKey, pageCount, isPasswordProtected
    )
    LaunchedEffect(session) {
        if (isPasswordProtected) {
            // Drop any earlier cached copy of this document's text.
            AssistantIndexCache.store.clear(
                assistantCacheKey(documentKey, pageCount)
            )
        }
        val generation = AssistantIndexCache.store.begin(cacheKey)
        val cached = AssistantIndexCache.store.get(cacheKey)
        // Saved OCR index (never for protected documents) replaces
        // missing/garbled layers without re-recognising pages.
        val savedOcr: Map<Int, String> = if (isPasswordProtected) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) { ocrStore.load(documentKey) }
        }
        // Saved OCR never overrides a valid text layer: it only
        // replaces cached pages already known empty/garbled, and is
        // applied during extraction below when a fresh page turns
        // out empty/garbled/failed.
        val resumed: Map<Int, AssistantPageText> =
            (cached?.collected ?: emptyMap()).mapValues { (page, value) ->
                val ocrText = savedOcr[page]
                if (ocrText != null &&
                    value.source != AssistantPageSource.TEXT_LAYER &&
                    value.source != AssistantPageSource.OCR &&
                    !assessAssistantTextQuality(ocrText).garbled
                ) {
                    AssistantPageText(page, ocrText, AssistantPageSource.OCR)
                } else {
                    value
                }
            }
        if (resumed.size >= pageCount && cached?.index != null &&
            savedOcr.isEmpty()
        ) {
            index = cached.index
            indexedPages = resumed.size
            emptyPages = cached.emptyPages
            garbledPages = resumed.values.count {
                it.source == AssistantPageSource.GARBLED
            }
            collectedPages = resumed
            indexing = false
            return@LaunchedEffect
        }
        indexJob[0]?.cancel()
        indexJob[0] = scope.launch {
            val collected = HashMap(resumed)
            var emptyCount = collected.values.count {
                it.source == AssistantPageSource.EMPTY
            }
            var garbledCount = collected.values.count {
                it.source == AssistantPageSource.GARBLED
            }
            var failedCount = 0
            if (collected.isNotEmpty()) {
                indexedPages = collected.size
                emptyPages = emptyCount
                garbledPages = garbledCount
                collectedPages = HashMap(collected)
                index = withContext(Dispatchers.Default) {
                    DocumentIndex(collected.values.toList(), pageCount)
                }
            }
            try {
                val order = pageIndexOrder(currentPage, pageCount)
                    .filter { it !in collected }
                var done = collected.size
                // Geometric rebuild thresholds (8, 16, 32, …) instead of
                // rebuilding the whole index every few pages: total
                // rebuild work stays O(n), not O(n^2), on big documents.
                var nextRebuildAt = maxOf(ASSISTANT_INDEX_BATCH, done * 2)
                for (page in order) {
                    currentCoroutineContext().ensureActive()
                    var extractionFailed = false
                    val text = try {
                        val chars = session.extractTextChars(page)
                        withContext(Dispatchers.Default) {
                            glyphsToAssistantText(
                                chars.map {
                                    AssistantGlyph(
                                        it.unicode, it.left, it.top,
                                        it.right, it.bottom
                                    )
                                }
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        extractionFailed = true
                        ""
                    }
                    val rawClassified = classifyAssistantPage(
                        page, text, extractionFailed
                    )
                    val savedText = savedOcr[page]
                    val classified = if (savedText != null &&
                        rawClassified.source !=
                        AssistantPageSource.TEXT_LAYER &&
                        !assessAssistantTextQuality(savedText).garbled
                    ) {
                        AssistantPageText(
                            page, savedText, AssistantPageSource.OCR
                        )
                    } else {
                        rawClassified
                    }
                    collected[page] = classified
                    when (classified.source) {
                        AssistantPageSource.EMPTY -> emptyCount++
                        AssistantPageSource.GARBLED -> garbledCount++
                        AssistantPageSource.FAILED -> failedCount++
                        else -> Unit
                    }
                    done++
                    indexedPages = done
                    emptyPages = emptyCount
                    garbledPages = garbledCount
                    failedPages = failedCount
                    if (done >= nextRebuildAt || done == pageCount) {
                        nextRebuildAt = maxOf(nextRebuildAt * 2, done + 1)
                        val snapshot = collected.values.toList()
                        collectedPages = HashMap(collected)
                        index = withContext(Dispatchers.Default) {
                            DocumentIndex(snapshot, pageCount)
                        }
                    }
                    // Never monopolise the single PDFium Actor: yield so
                    // rendering/search requests interleave between pages.
                    yield()
                }
            } catch (e: CancellationException) {
                indexCancelled = true
                throw e
            } catch (e: Exception) {
                indexFailed = true
            } finally {
                indexing = false
                collectedPages = HashMap(collected)
                emptyPages = emptyCount
                garbledPages = garbledCount
                failedPages = failedCount
                // Cache progress (complete or partial, failed pages
                // excluded for retry) — generation-guarded so a stale
                // job cannot overwrite a newer document's entry, and
                // never for password-protected documents (cacheKey
                // is null then).
                if (collected.isNotEmpty() && !indexFailed) {
                    AssistantIndexCache.store.put(
                        generation = generation,
                        key = cacheKey,
                        index = if (collected.size >= pageCount &&
                            failedCount == 0
                        ) {
                            index
                        } else {
                            null
                        },
                        collected = collected,
                        emptyPages = emptyCount
                    )
                }
            }
        }
    }

    LaunchedEffect(messages.size, answering) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    fun runAssistantOcr(pages: List<Int>) {
        val targets = pages.distinct().filter { it in 0 until pageCount }
            .sorted()
        if (targets.isEmpty() || ocrRunning) return
        ocrRunning = true
        ocrNote = null
        ocrProgress = t(
            "جارٍ تجهيز OCR المدمج…",
            "Preparing built-in OCR…"
        )
        ocrJob[0] = scope.launch {
            val engine = AssistantOcrEngine(context.applicationContext)
            ocrEngineRef[0] = engine
            var done = 0
            var replaced = 0
            var stillBad = 0
            val merged = HashMap(collectedPages)
            suspend fun publishMerged(rebuildIndex: Boolean) {
                collectedPages = HashMap(merged)
                emptyPages = merged.values.count {
                    it.source == AssistantPageSource.EMPTY
                }
                garbledPages = merged.values.count {
                    it.source == AssistantPageSource.GARBLED
                }
                failedPages = merged.values.count {
                    it.source == AssistantPageSource.FAILED
                }
                if (rebuildIndex) {
                    index = withContext(Dispatchers.Default) {
                        DocumentIndex(merged.values.toList(), pageCount)
                    }
                }
            }
            suspend fun saveMerged(): Int = if (isPasswordProtected) {
                -2
            } else {
                withContext(Dispatchers.IO) {
                    ocrStore.save(
                        documentKey,
                        merged.values
                            .filter {
                                it.source == AssistantPageSource.OCR
                            }
                            .associate { it.pageIndex to it.text }
                    )
                }
            }
            try {
                engine.ensureLanguageData()
                for (page in targets) {
                    currentCoroutineContext().ensureActive()
                    ocrProgress = t(
                        "OCR صفحة ${page + 1} (${done + 1} من ${targets.size})…",
                        "OCR page ${page + 1} (${done + 1} of ${targets.size})…"
                    )
                    val result = assistantOcrPage(
                        session, engine, page, isArabic
                    )
                    val quality = assessAssistantTextQuality(result.text)
                    if (result.text.isNotBlank() && !quality.garbled &&
                        result.confidence >= 30
                    ) {
                        merged[page] = AssistantPageText(
                            page,
                            repairAssistantArabicText(result.text),
                            AssistantPageSource.OCR
                        )
                        replaced++
                    } else {
                        stillBad++
                    }
                    done++
                    // Publish every completed page; rebuild the
                    // search index periodically on long ranges.
                    publishMerged(
                        rebuildIndex = done % 5 == 0 ||
                            done == targets.size
                    )
                    yield()
                }
                publishMerged(rebuildIndex = true)
                val ocrTotal = merged.values.count {
                    it.source == AssistantPageSource.OCR
                }
                val savedCount = saveMerged()
                val saved = savedCount >= 0
                val truncated = saved && savedCount < ocrTotal
                ocrNote = t(
                    "اكتمل OCR: استُبدلت $replaced صفحة بنص مقروء" +
                        (if (stillBad > 0) {
                            "، وبقيت $stillBad صفحة غير صالحة للقراءة"
                        } else {
                            ""
                        }) +
                        (if (truncated) {
                            "، وحُفظ $savedCount من $ocrTotal صفحة OCR على الجهاز (بلغ الفهرس حدّه)."
                        } else if (saved) {
                            "، وحُفظ فهرس OCR لهذا المستند على الجهاز."
                        } else if (isPasswordProtected) {
                            "، ولم يُحفظ الفهرس لأن المستند محمي بكلمة مرور."
                        } else {
                            "، لكن تعذّر حفظ فهرس OCR على الجهاز."
                        }),
                    "OCR complete: $replaced page(s) replaced with readable text" +
                        (if (stillBad > 0) {
                            ", $stillBad page(s) still unreadable"
                        } else {
                            ""
                        }) +
                        (if (truncated) {
                            ", and $savedCount of $ocrTotal OCR pages were saved on this device (index limit reached)."
                        } else if (saved) {
                            ", and the OCR index was saved on this device."
                        } else if (isPasswordProtected) {
                            ", and the index was not saved because the document is password-protected."
                        } else {
                            ", but the OCR index could not be saved on this device."
                        })
                )
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    publishMerged(rebuildIndex = true)
                    saveMerged()
                }
                ocrNote = t(
                    "أُلغي OCR بعد $done من ${targets.size} صفحة؛ الصفحات المكتملة ($replaced) بقيت في الفهرس وحُفظت على الجهاز إن أمكن.",
                    "OCR cancelled after $done of ${targets.size} page(s); completed pages ($replaced) stay in the index and were saved on-device where possible."
                )
                throw e
            } catch (e: Exception) {
                ocrNote = t(
                    "تعذّر تشغيل OCR المدمج على هذا الجهاز الآن. لم يُستخدم أي نص مشوّه بدلاً منه.",
                    "Built-in OCR could not run on this device now. No garbled text was used instead."
                )
            } finally {
                ocrRunning = false
                ocrProgress = ""
                ocrJob[0] = null
                ocrEngineRef[0] = null
                runCatching { engine.close() }
            }
        }
    }

    fun askInternal(
        question: String,
        geminiPassages: List<Passage>?,
        nano: Boolean = false
    ) {
        if (question.isEmpty() || answering) return
        val activeIndex = index
        val modeAtAsk = geminiSettings.mode
        input = ""
        answering = true
        scope.launch {
            try {
                val answer = when {
                    activeIndex == null || !activeIndex.hasText ->
                        AssistantAnswer(
                            text = if (indexing) {
                                t(
                                    "ما زلت أقرأ صفحات المستند… انتظر اكتمال الفهرسة أو اسأل بعد لحظات.",
                                    "Still reading the document's pages… wait for indexing or ask again shortly."
                                )
                            } else {
                                t(
                                    "لا يوجد نص قابل للقراءة في هذا المستند. إن كان ممسوحاً ضوئياً، شغّل أداة OCR من الشاشة الرئيسية أولاً لإضافة طبقة نص، ثم افتحه واسألني.",
                                    "No readable text in this document. If it is a scan, run the OCR tool from Home first to add a text layer, then reopen it and ask me."
                                )
                            },
                            noAnswer = true
                        )
                    nano && geminiPassages != null -> {
                        val prompt = buildGeminiPrompt(
                            question, geminiPassages, isArabic,
                            voiceLanguage ==
                                AssistantVoiceLanguage.EGYPTIAN
                        )
                        val nanoText = AssistantNano.generate(prompt)
                        if (nanoText != null) {
                            modelAnswer(
                                headerAr = "إجابة Gemini Nano على جهازك (تجريبية للعربية) من مقاطع المستند المرسلة إليه محلياً — تحقق من المراجع:\n",
                                headerEn = "Gemini Nano on-device answer (experimental for Arabic) from the document passages — verify against the references:\n",
                                rawText = nanoText,
                                passages = geminiPassages,
                                arabic = isArabic
                            )
                        } else {
                            val local = withContext(Dispatchers.Default) {
                                provider.answer(activeIndex, question, isArabic)
                            }
                            local.copy(
                                text = local.text + "\n\n" + t(
                                    "(Gemini Nano غير متاح أو لم يرد على هذا الجهاز الآن، فأجبت محلياً. تحقق من حالته في الإعدادات.)",
                                    "(Gemini Nano is unavailable or did not respond on this device, so I answered locally. Check its status in settings.)"
                                ) + localAnswerLabel(modeAtAsk, isArabic)
                            )
                        }
                    }
                    geminiPassages != null -> {
                        val apiKey = geminiStore.apiKey()
                        if (apiKey.isNullOrBlank()) {
                            val local = withContext(Dispatchers.Default) {
                                provider.answer(activeIndex, question, isArabic)
                            }
                            local.copy(
                                text = local.text + "\n\n" + t(
                                    "(تعذّر قراءة مفتاح Gemini المحفوظ، فأجبت محلياً.)",
                                    "(The saved Gemini key could not be read, so I answered locally.)"
                                ) + localAnswerLabel(modeAtAsk, isArabic)
                            )
                        } else {
                            val prompt = buildGeminiPrompt(
                                question, geminiPassages, isArabic,
                                voiceLanguage ==
                                    AssistantVoiceLanguage.EGYPTIAN
                            )
                            when (val result = withContext(Dispatchers.IO) {
                                callGemini(
                                    apiKey, geminiSettings.model,
                                    prompt, isArabic
                                )
                            }) {
                                is GeminiResult.Success -> modelAnswer(
                                    headerAr = "إجابة Gemini بمفتاحك من المقاطع المرسلة — تحقق من المراجع:\n",
                                    headerEn = "Gemini answer with your key from the sent passages — verify against the references:\n",
                                    rawText = result.text,
                                    passages = geminiPassages,
                                    arabic = isArabic
                                )
                                is GeminiResult.Failure -> {
                                    val local = withContext(
                                        Dispatchers.Default
                                    ) {
                                        provider.answer(
                                            activeIndex, question, isArabic
                                        )
                                    }
                                    local.copy(
                                        text = local.text + "\n\n(" +
                                            result.message + " " + t(
                                                "أجبت محلياً بدلاً من ذلك.)",
                                                "I answered locally instead.)"
                                            ) + localAnswerLabel(
                                                modeAtAsk, isArabic
                                            )
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        val local = withContext(Dispatchers.Default) {
                            provider.answer(activeIndex, question, isArabic)
                        }
                        local.copy(
                            text = local.text + localAnswerLabel(
                                modeAtAsk, isArabic
                            )
                        )
                    }
                }
                // Coverage of the exact snapshot that answered.
                val coverageNote = if (activeIndex?.hasText == true) {
                    assistantCoverageNote(
                        activeIndex.indexedPageCount, pageCount, isArabic
                    )
                } else {
                    ""
                }
                val userMessage = AssistantChatMessage(
                    role = AssistantRole.USER,
                    text = question,
                    createdAtEpochMs = System.currentTimeMillis()
                )
                val assistantMessage = AssistantChatMessage(
                    role = AssistantRole.ASSISTANT,
                    text = answer.text + coverageNote,
                    citationPages = answer.citations.map { it.pageIndex }
                        .distinct(),
                    createdAtEpochMs = System.currentTimeMillis()
                )
                // Show immediately; persist on completion (both messages)
                // so a killed process never stores a dangling question.
                messages = messages + userMessage + assistantMessage
                if (autoRead && !answer.noAnswer) speakAnswer(answer.text)
                val key = documentKey?.takeIf { it.isNotBlank() }
                val persist = key != null && shouldPersistAssistantAnswer(
                    hasReadableText = activeIndex?.hasText == true,
                    isPasswordProtected = isPasswordProtected
                )
                if (persist) {
                    try {
                        // One atomic edit for the pair: no flicker, no
                        // dangling question if the process dies between.
                        // The coverage note is transient: persist the
                        // answer itself, not the stale indexing note.
                        val result = repository.appendAll(
                            key,
                            listOf(
                                userMessage,
                                assistantMessage.copy(text = answer.text)
                            )
                        )
                        if (result.prunedDocuments > 0) {
                            prunedDocuments = result.prunedDocuments
                        }
                        saveFailed = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Saving failed: keep the conversation visible
                        // and say so instead of failing silently.
                        saveFailed = true
                    }
                }
            } finally {
                answering = false
            }
        }
    }

    fun ask(raw: String) {
        val question = raw.trim()
        if (question.isEmpty() || answering) return
        speechInput.stop()
        // Gemini path: only with the user's key enabled, only for
        // grounded questions, and only after per-send consent showing
        // exactly which pages' passages would be sent.
        val activeIndex = index
        if (geminiSettings.mode == AssistantMode.NANO &&
            nanoStatus == NanoStatus.AVAILABLE &&
            activeIndex?.hasText == true &&
            AssistantEngine.isGenerativeCandidate(question)
        ) {
            val passages = AssistantEngine.groundedContext(
                activeIndex, question
            )
            if (passages.isNotEmpty()) {
                askInternal(question, passages, nano = true)
                return
            }
        }
        if (geminiSettings.mode == AssistantMode.GEMINI_API &&
            geminiSettings.enabled && geminiSettings.hasKey &&
            activeIndex?.hasText == true &&
            AssistantEngine.isGenerativeCandidate(question)
        ) {
            val passages = AssistantEngine.groundedContext(
                activeIndex, question
            )
            if (passages.isNotEmpty()) {
                input = ""
                pendingGemini = PendingGeminiSend(question, passages)
                return
            }
        }
        askInternal(question, null)
    }

    fun closePanel() {
        if (isPasswordProtected) {
            AssistantIndexCache.store.clear(
                assistantCacheKey(documentKey, pageCount)
            )
        }
        onClose()
    }
    BackHandler { closePanel() }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Identity header
            Surface(color = ReaderPalette.Navy) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .readerBarBackground()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { closePanel() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = t("رجوع للقارئ", "Back to reader"),
                            tint = ReaderPalette.OnNavy
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(ReaderPalette.Teal),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = ReaderPalette.NavyDeep
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = t("وثيق AI", "Wathiq AI"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ReaderPalette.OnNavy
                        )
                        Text(
                            text = t(
                                when (geminiSettings.mode) {
                                    AssistantMode.NANO ->
                                        "Gemini Nano على الجهاز (اخترته أنت) إن توفر، وإلا محلي موسوم"
                                    AssistantMode.GEMINI_API ->
                                        "Gemini بمفتاحك — مقاطع مختارة فقط بعد موافقتك كل مرة"
                                    AssistantMode.LOCAL ->
                                        "محلي استرجاعي موسوم (الافتراضي)، ليس Gemini"
                                },
                                when (geminiSettings.mode) {
                                    AssistantMode.NANO ->
                                        "Gemini Nano on-device (your choice) if available, else labelled local"
                                    AssistantMode.GEMINI_API ->
                                        "Gemini with your key — selected passages only, after consent each time"
                                    AssistantMode.LOCAL ->
                                        "Labelled local retrieval (default), not Gemini"
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = ReaderPalette.MutedOnNavy
                        )
                        if (!documentName.isNullOrBlank()) {
                            Text(
                                text = documentName,
                                style = MaterialTheme.typography.bodySmall,
                                color = ReaderPalette.MutedOnNavy,
                                maxLines = 1
                            )
                        }
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = t(
                                "إعدادات الصوت وGemini",
                                "Voice and Gemini settings"
                            ),
                            tint = ReaderPalette.OnNavy
                        )
                    }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = t(
                                "عن المساعد وحدوده", "About this assistant"
                            ),
                            tint = ReaderPalette.OnNavy
                        )
                    }
                    IconButton(
                        onClick = { showClearConfirm = true },
                        enabled = messages.isNotEmpty()
                    ) {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = t(
                                "مسح محادثة هذا المستند", "Clear this document's chat"
                            ),
                            tint = ReaderPalette.OnNavy
                        )
                    }
                }
            }

            if (geminiSettings.mode == AssistantMode.LOCAL) {
                Button(
                    onClick = { showSettings = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        t(
                            "تفعيل ذكاء Gemini (Nano أو بمفتاحي) — خطوات قصيرة",
                            "Activate Gemini intelligence (Nano or my key) — short steps"
                        )
                    )
                }
            }

            // Indexing status
            if (indexing || indexCancelled || indexFailed || ocrRunning ||
                ocrNote != null ||
                ((emptyPages > 0 || garbledPages > 0 ||
                    failedPages > 0) && !indexing)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (indexing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = when {
                                indexFailed -> t(
                                    "تعذّرت فهرسة المستند.",
                                    "Document indexing failed."
                                )
                                indexCancelled -> t(
                                    "أُلغيت الفهرسة: $indexedPages من $pageCount صفحة.",
                                    "Indexing cancelled: $indexedPages of $pageCount pages."
                                )
                                indexing -> t(
                                    "جارٍ قراءة الصفحات… $indexedPages من $pageCount (الصفحة الحالية أولاً)",
                                    "Reading pages… $indexedPages of $pageCount (current page first)"
                                )
                                ocrRunning -> ocrProgress
                                ocrNote != null && emptyPages == 0 &&
                                    garbledPages == 0 && failedPages == 0 ->
                                    ocrNote!!
                                else -> t(
                                    "${emptyPages + garbledPages} صفحة بلا نص صالح" +
                                        (if (garbledPages > 0) {
                                            " (منها $garbledPages طبقة نص مشوّهة رموز وحروف مفككة استُبعدت ولن تُلخَّص)"
                                        } else {
                                            ""
                                        }) +
                                        (if (failedPages > 0) {
                                            "، وتعذّر استخراج $failedPages صفحة"
                                        } else {
                                            ""
                                        }) +
                                        " — شغّل OCR المدمج لتشملها الإجابات بمراجعها.",
                                    "${emptyPages + garbledPages} page(s) without valid text" +
                                        (if (garbledPages > 0) {
                                            " (including $garbledPages garbled text layer(s) excluded and never summarised)"
                                        } else {
                                            ""
                                        }) +
                                        (if (failedPages > 0) {
                                            ", and extraction failed on $failedPages page(s)"
                                        } else {
                                            ""
                                        }) +
                                        " — run built-in OCR to include them with references."
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        if (indexing) {
                            TextButton(onClick = { indexJob[0]?.cancel() }) {
                                Text(t("إلغاء", "Cancel"))
                            }
                        }
                    }
                    if (indexing && pageCount > 0) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = {
                                indexedPages.toFloat() / pageCount.toFloat()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (ocrRunning) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = {
                            ocrEngineRef[0]?.requestStop()
                            ocrJob[0]?.cancel()
                        }) {
                            Text(t("إلغاء OCR", "Cancel OCR"))
                        }
                    } else if (!indexing &&
                        (emptyPages > 0 || garbledPages > 0)
                    ) {
                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = { showOcrDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                t(
                                    "تشغيل OCR المدمج للصفحات غير الصالحة",
                                    "Run built-in OCR on invalid pages"
                                )
                            )
                        }
                    }
                    if (ocrNote != null && !ocrRunning &&
                        (emptyPages > 0 || garbledPages > 0)
                    ) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            ocrNote!!,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (documentKey.isNullOrBlank() || saveFailed ||
                isPasswordProtected || prunedDocuments > 0
            ) {
                // Never silently drop/delete history: say what happened.
                Text(
                    text = if (isPasswordProtected) {
                        t(
                            "تنبيه: هذا المستند محمي بكلمة مرور، لذا لا تُحفظ هذه المحادثة ولا يُحتفظ بنصه بعد إغلاق اللوحة.",
                            "Note: this document is password-protected, so this chat is not saved and its text is not retained after closing the panel."
                        )
                    } else if (prunedDocuments > 0) {
                        t(
                            "تنبيه: بلغ تخزين المحادثات حدّه (50 مستنداً)، فحُذفت محادثات $prunedDocuments من أقدم المستندات.",
                            "Note: chat storage reached its limit (50 documents), so chats of $prunedDocuments oldest document(s) were deleted."
                        )
                    } else if (documentKey.isNullOrBlank()) {
                        t(
                            "تنبيه: هوية هذا المستند غير متاحة، لذا لن تُحفظ هذه المحادثة بعد إغلاق اللوحة.",
                            "Note: this document's identity is unavailable, so this chat will not be saved after closing the panel."
                        )
                    } else {
                        t(
                            "تنبيه: تعذّر حفظ المحادثة على الجهاز؛ ستبقى ظاهرة الآن لكنها قد لا تبقى بعد الإغلاق.",
                            "Note: the chat could not be saved on this device; it stays visible now but may not survive closing."
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            // Chat
            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = ReaderPalette.TealStrong,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = t(
                            "اسأل عن هذا المستند كتابة أو صوتاً، أو اختر إجراءً سريعاً.\nالإجابات مؤسسة على مقاطع المستند مع أرقام الصفحات، والتلخيص والاستخراج والاختبار محلي دائماً، وإن لم توجد إجابة سأقول ذلك صراحة.",
                            "Ask about this document, or pick a quick action below.\nEvery answer quotes the text with its page number; if the document has no answer, I will say so plainly."
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = androidx.compose.foundation.layout
                        .PaddingValues(vertical = 12.dp)
                ) {
                    items(messages) { message ->
                        AssistantBubble(
                            message = message,
                            isArabic = isArabic,
                            onJumpToPage = onJumpToPage,
                            onSpeak = { speakAnswer(message.text) }
                        )
                    }
                    if (answering) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    t("جارٍ البحث في الصفحات…", "Searching the pages…"),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            // Quick actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val quick = listOf(
                    t("لخّص المستند", "Summarize document") to
                        t("لخص المستند", "Summarize the document"),
                    t("لخّص الصفحة الحالية", "Summarize this page") to
                        t(
                            "لخص صفحة ${currentPage + 1}",
                            "Summarize page ${currentPage + 1}"
                        ),
                    t("استخرج الأسماء", "Extract names") to
                        t("استخرج الأسماء", "Extract the names"),
                    t("استخرج التواريخ", "Extract dates") to
                        t("استخرج التواريخ", "Extract the dates"),
                    t("استخرج الأرقام", "Extract numbers") to
                        t("استخرج الأرقام", "Extract the numbers"),
                    t("أسئلة اختبار", "Quiz questions") to
                        t("أنشئ 5 أسئلة اختبار", "Create 5 quiz questions")
                )
                for ((label, prompt) in quick) {
                    AssistChip(
                        onClick = { ask(prompt) },
                        enabled = !answering,
                        label = { Text(label) }
                    )
                }
            }

            // Voice: dialect choice (saved), listening state, TTS controls.
            // ttsTick read so pause/resume buttons refresh with engine.
            @Suppress("UNUSED_EXPRESSION") ttsTick
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val voiceOptions = listOf(
                    AssistantVoiceLanguage.FUSHA to t("فصحى", "Fusha"),
                    AssistantVoiceLanguage.EGYPTIAN to t(
                        "ar-EG طلباً", "ar-EG request"
                    ),
                    AssistantVoiceLanguage.ENGLISH to "English"
                )
                for ((option, label) in voiceOptions) {
                    AssistChip(
                        onClick = {
                            voiceLanguage = option
                            voicePrefs.language = option
                        },
                        label = {
                            Text(
                                if (voiceLanguage == option) "✓ $label"
                                else label
                            )
                        }
                    )
                }
                if (listening) {
                    Text(
                        t("أستمع الآن… تحدث، ثم راجع النص وصحّحه قبل الإرسال", "Listening… speak, then review and correct the text before sending"),
                        style = MaterialTheme.typography.bodySmall,
                        color = ReaderPalette.TealStrong
                    )
                    TextButton(onClick = { speechInput.finish(isArabic) }) {
                        Text(t("إنهاء الاستماع", "Finish listening"))
                    }
                }
                if (speechOutput.isSpeaking) {
                    IconButton(onClick = { speechOutput.pause() }) {
                        Icon(
                            Icons.Filled.Pause,
                            contentDescription = t("إيقاف مؤقت للنطق", "Pause speech")
                        )
                    }
                    IconButton(onClick = { speechOutput.stop() }) {
                        Icon(
                            Icons.Filled.Stop,
                            contentDescription = t("إيقاف النطق", "Stop speech")
                        )
                    }
                } else if (speechOutput.isPaused) {
                    IconButton(onClick = { speechOutput.resume() }) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = t("استئناف النطق", "Resume speech")
                        )
                    }
                    IconButton(onClick = { speechOutput.stop() }) {
                        Icon(
                            Icons.Filled.Stop,
                            contentDescription = t("إيقاف النطق", "Stop speech")
                        )
                    }
                }
            }
            Text(
                text = t(
                    "الصوت: التعرف يطلب ar-SA/ar-EG من محرك جهازك دون أي ضمان أو إثبات للهجة؛ قد يستخدم المحرك عربية عامة. النطق بالمصرية فقط إن أكّد المحرك صوت ar-EG بالضبط، وإلا يُعلن البديل. قد تعالج خدمة التعرف الصوت عبر الإنترنت ما لم تتوفر حزمة على الجهاز. يظهر النص لتصحيحه قبل أي إرسال.",
                    "Voice: recognition requests ar-SA/ar-EG from your device engine with no guarantee or proof of dialect; the engine may use general Arabic. Speech is Egyptian only if the engine confirms an exact ar-EG voice, otherwise the fallback is announced. Recognition may process audio online unless an on-device pack exists. Text appears for correction before any sending."
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
            if (voiceError != null) {
                Text(
                    text = voiceError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }

            // Input
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { value ->
                        val next = value.take(1000)
                        if (listening && next != voiceDraft.applied) {
                            voiceDraft.userEdited = true
                        }
                        input = next
                    },
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = t(
                                "سؤالك عن المستند", "Your question about the document"
                            )
                        },
                    placeholder = {
                        Text(
                            t(
                                "اسأل… مثال: اشرح التمثيل الضوئي / قارن بين … و…",
                                "Ask… e.g. explain photosynthesis / compare … and …"
                            )
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = { ask(input) }
                    ),
                    maxLines = 4
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = {
                        if (listening) {
                            speechInput.finish(isArabic)
                        } else {
                            startListening()
                        }
                    },
                    enabled = !answering,
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(
                        if (listening) Icons.Filled.Stop else Icons.Filled.Mic,
                        contentDescription = if (listening) {
                            t("إيقاف الاستماع", "Stop listening")
                        } else {
                            t(
                                "سؤال صوتي — سيظهر النص لتصحيحه قبل الإرسال",
                                "Voice question — text appears for correction before sending"
                            )
                        },
                        tint = ReaderPalette.TealStrong,
                        modifier = Modifier.size(30.dp)
                    )
                }
                IconButton(
                    onClick = { ask(input) },
                    enabled = input.isNotBlank() && !answering,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(
                            if (input.isNotBlank() && !answering) {
                                ReaderPalette.TealStrong
                            } else {
                                Color.Gray
                            }
                        )
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = t("إرسال السؤال", "Send question"),
                        tint = Color.White
                    )
                }
            }
        }
    }

    if (showOcrDialog) {
        var rangeText by remember(showOcrDialog) {
            mutableStateOf("${currentPage + 1}-${minOf(pageCount, currentPage + 10)}")
        }
        val invalidPages = collectedPages.values
            .filter {
                it.source == AssistantPageSource.EMPTY ||
                    it.source == AssistantPageSource.GARBLED
            }
            .map { it.pageIndex }.sorted()
        fun parseRange(): List<Int> {
            val normalized = rangeText.map { ch ->
                when (ch) {
                    in '٠'..'٩' -> '0' + (ch - '٠')
                    in '۰'..'۹' -> '0' + (ch - '۰')
                    else -> ch
                }
            }.joinToString("")
            val nums = Regex("\\d+").findAll(normalized)
                .mapNotNull { it.value.toLongOrNull() }.toList()
            if (nums.isEmpty() || pageCount <= 0) return emptyList()
            val lo = minOf(nums[0], nums.getOrElse(1) { nums[0] })
                .coerceIn(1L, pageCount.toLong()).toInt()
            val hi = maxOf(nums[0], nums.getOrElse(1) { nums[0] })
                .coerceIn(1L, pageCount.toLong()).toInt()
            return (minOf(lo, hi)..maxOf(lo, hi)).map { it - 1 }
        }
        AlertDialog(
            onDismissRequest = { showOcrDialog = false },
            title = {
                Text(t("تشغيل OCR المدمج؟", "Run built-in OCR?"))
            },
            text = {
                Column {
                    Text(
                        t(
                            "سيُصيَّر كل صفحة مختارة ويُتعرف نصها على جهازك فقط بـTesseract المدمج، ويستبدل النص المقروء طبقة النص المفقودة/المشوّهة في فهرس المساعد ويُحفظ الفهرس على الجهاز (إلا لمستند محمي). لا يُرسل شيء خارج الجهاز. الصفحات الكثيرة تستغرق وقتاً وبطارية، ويمكن الإلغاء.",
                            "Each chosen page is rendered and recognised on your device only with bundled Tesseract; readable text replaces the missing/garbled layer in the assistant index and the index is saved on-device (except protected documents). Nothing leaves the device. Many pages take time and battery; you can cancel."
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            showOcrDialog = false
                            runAssistantOcr(listOf(currentPage))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            t(
                                "OCR للصفحة الحالية (${currentPage + 1})",
                                "OCR current page (${currentPage + 1})"
                            )
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = rangeText,
                        onValueChange = { rangeText = it.take(20) },
                        label = {
                            Text(t("نطاق الصفحات، مثال 1-10", "Page range, e.g. 1-10"))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val pages = parseRange()
                            if (pages.isNotEmpty()) {
                                showOcrDialog = false
                                runAssistantOcr(pages)
                            }
                        },
                        enabled = parseRange().isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(t("OCR للنطاق المحدد", "OCR selected range"))
                    }
                    if (invalidPages.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                showOcrDialog = false
                                runAssistantOcr(invalidPages)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                t(
                                    "OCR لكل الصفحات غير الصالحة (${invalidPages.size})",
                                    "OCR all invalid pages (${invalidPages.size})"
                                )
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showOcrDialog = false }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }

    if (showSettings) {
        // Draft settings: NOTHING here is persisted until Save.
        // Cancel (or dismiss) discards voice, mode, Gemini and a
        // pending key deletion alike.
        var draftVoiceLanguage by remember(showSettings) {
            mutableStateOf(voiceLanguage)
        }
        var draftSpeechRate by remember(showSettings) {
            mutableFloatStateOf(speechRate)
        }
        var draftAutoRead by remember(showSettings) {
            mutableStateOf(autoRead)
        }
        var draftMode by remember(showSettings) {
            mutableStateOf(geminiSettings.mode)
        }
        var geminiEnabled by remember(showSettings) {
            mutableStateOf(geminiSettings.enabled)
        }
        var geminiModel by remember(showSettings) {
            mutableStateOf(geminiSettings.model)
        }
        var geminiKeyInput by remember(showSettings) { mutableStateOf("") }
        var pendingKeyDelete by remember(showSettings) {
            mutableStateOf(false)
        }
        var showDeleteKeyConfirm by remember(showSettings) {
            mutableStateOf(false)
        }
        var settingsError by remember(showSettings) {
            mutableStateOf<String?>(null)
        }
        // A key counts only if it will exist after Save: newly typed,
        // or already saved and not pending deletion.
        val effectiveHasKey = geminiKeyInput.isNotBlank() ||
            (geminiSettings.hasKey && !pendingKeyDelete)
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = {
                Text(t("إعدادات الصوت وGemini", "Voice and Gemini settings"))
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            t(
                                "إعدادات الصوت والمحرك مسودة لا تُحفظ إلا بزر «حفظ». أما زرا «تفعيل Nano الآن» و«حفظ المفتاح مشفّراً وتفعيل Gemini الآن» فيفعّلان فوراً ولا يلغيهما «إلغاء».",
                                "Voice/engine settings are a draft saved only with Save. The Activate Nano and Save-key-and-activate-Gemini buttons act immediately and Cancel does not undo them."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        val uriHandler = LocalUriHandler.current
                        Text(
                            t(
                                "تفعيل ذكاء Gemini خطوة خطوة:\n" +
                                    "١) إن كان Nano متاحاً على جهازك اضغط «تفعيل Nano الآن» — بلا مفتاح وبلا إرسال.\n" +
                                    "٢) أو افتح Google AI Studio وأنشئ مفتاحك وانسخه.\n" +
                                    "٣) الصق المفتاح في حقل «مفتاح Gemini API» أسفل، ثم اضغط «حفظ المفتاح مشفّراً وتفعيل Gemini الآن».\n" +
                                    "لا مفتاح مضمّناً في التطبيق، ولا يُرسل أي مقطع إلا بموافقتك قبل كل سؤال.",
                                "Activate Gemini intelligence step by step:\n" +
                                    "1) If Nano is available on your device, press \"Activate Nano now\" — no key, nothing sent.\n" +
                                    "2) Or open Google AI Studio, create your key and copy it.\n" +
                                    "3) Paste the key in the \"Gemini API key\" field below, then press \"Save key encrypted and activate Gemini now\".\n" +
                                    "No key is embedded in the app, and no passage is sent except with your consent before each question."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        if (nanoStatus == NanoStatus.AVAILABLE) {
                            Button(
                                onClick = {
                                    geminiStore.saveMode(AssistantMode.NANO)
                                    draftMode = AssistantMode.NANO
                                    geminiSettings = geminiStore.settings()
                                    settingsError = t(
                                        "تم تفعيل Gemini Nano على الجهاز الآن.",
                                        "Gemini Nano on-device is now activated."
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    t(
                                        "تفعيل Gemini Nano الآن (على الجهاز)",
                                        "Activate Gemini Nano now (on-device)"
                                    )
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        Button(
                            onClick = {
                                runCatching {
                                    uriHandler.openUri(
                                        "https://aistudio.google.com/apikey"
                                    )
                                }.onFailure {
                                    settingsError = t(
                                        "تعذّر فتح Google AI Studio؛ افتح aistudio.google.com/apikey في متصفحك.",
                                        "Could not open Google AI Studio; open aistudio.google.com/apikey in your browser."
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                t(
                                    "١) فتح Google AI Studio لإنشاء مفتاحي",
                                    "1) Open Google AI Studio to create my key"
                                )
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val saved = geminiStore.save(
                                    true,
                                    geminiModel,
                                    geminiKeyInput.ifBlank { null }
                                )
                                if (saved) {
                                    geminiStore.saveMode(
                                        AssistantMode.GEMINI_API
                                    )
                                    draftMode = AssistantMode.GEMINI_API
                                    geminiEnabled = true
                                    pendingKeyDelete = false
                                    geminiKeyInput = ""
                                    geminiSettings = geminiStore.settings()
                                    settingsError = t(
                                        "تم حفظ مفتاحك مشفّراً وتفعيل Gemini. صلاحية المفتاح تثبت عند أول إجابة.",
                                        "Your key was saved encrypted and Gemini activated. Key validity is proven by the first answer."
                                    )
                                } else {
                                    settingsError = t(
                                        "تعذّر حفظ المفتاح مشفّراً؛ لم يُفعَّل Gemini.",
                                        "The key could not be saved encrypted; Gemini was not activated."
                                    )
                                }
                            },
                            enabled = effectiveHasKey,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                t(
                                    "٣) حفظ المفتاح مشفّراً وتفعيل Gemini الآن",
                                    "3) Save key encrypted and activate Gemini now"
                                )
                            )
                        }
                        if (!effectiveHasKey) {
                            Text(
                                t(
                                    "زر التفعيل يعمل بعد لصق مفتاحك في الحقل أسفل (الخطوة ٢).",
                                    "The activation button works after pasting your key in the field below (step 2)."
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            t(
                                "لغة الصوت: التعرف يطلب ar-SA (فصحى) أو ar-EG من محرك جهازك دون ضمان أو إثبات للهجة — قد يستخدم المحرك عربية عامة ولا ندّعي مصرية في التعرف. النطق بالمصرية فقط إن أكّد المحرك صوت ar-EG بالضبط، وإلا يُعلن البديل العام. دقة الفهم والنطق تعتمد على محرك جهازك وحزم لغته، ولا ندّعي دقة مقاسة على جهازك.",
                                "Voice language: recognition requests ar-SA (fusha) or ar-EG from your device engine with no guarantee or proof of dialect — the engine may use general Arabic, and we never claim Egyptian recognition. Speech is Egyptian only if the engine confirms an exact ar-EG voice, otherwise the general fallback is announced. Quality depends on your device engine and language packs; we do not claim measured accuracy on your device."
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val options = listOf(
                                AssistantVoiceLanguage.FUSHA to t("فصحى", "Fusha"),
                                AssistantVoiceLanguage.EGYPTIAN to t(
                                    "ar-EG طلباً", "ar-EG request"
                                ),
                                AssistantVoiceLanguage.ENGLISH to "English"
                            )
                            for ((option, label) in options) {
                                AssistChip(
                                    onClick = { draftVoiceLanguage = option },
                                    label = {
                                        Text(
                                            if (draftVoiceLanguage == option) {
                                                "✓ $label"
                                            } else {
                                                label
                                            }
                                        )
                                    }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t("سرعة النطق", "Speech rate") +
                                ": ${"%.1f".format(draftSpeechRate)}x",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = draftSpeechRate,
                            onValueChange = { draftSpeechRate = it },
                            valueRange = 0.6f..1.6f,
                            steps = 9
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                t("قراءة الإجابة صوتياً تلقائياً", "Read answers aloud automatically"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Switch(
                                checked = draftAutoRead,
                                onCheckedChange = { draftAutoRead = it }
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(
                            t("محرك الإجابة (الافتراضي: المحلي حتى تختار وتحفظ)", "Answer engine (default: local, until you choose and save)"),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(
                                rememberScrollState()
                            )
                        ) {
                            val modes = listOf(
                                AssistantMode.LOCAL to t("محلي فقط", "Local only"),
                                AssistantMode.NANO to t(
                                    "Gemini Nano على الجهاز", "Gemini Nano on-device"
                                ),
                                AssistantMode.GEMINI_API to t(
                                    "Gemini بمفتاحي", "Gemini with my key"
                                )
                            )
                            for ((mode, label) in modes) {
                                AssistChip(
                                    onClick = {
                                        draftMode = mode
                                        settingsError = null
                                    },
                                    label = {
                                        Text(
                                            if (draftMode == mode) {
                                                "✓ $label"
                                            } else {
                                                label
                                            }
                                        )
                                    }
                                )
                            }
                        }
                        Text(
                            text = when (nanoStatus) {
                                NanoStatus.AVAILABLE -> t(
                                    "حالة Gemini Nano: متاح على هذا الجهاز الآن. العربية تجريبية فيه، والإجابة مؤسسة على مقاطع المستند مع مراجعها.",
                                    "Gemini Nano status: available on this device now. Arabic is experimental in it; answers are grounded in document passages with references."
                                )
                                NanoStatus.DOWNLOADABLE -> t(
                                    "حالة Gemini Nano: جهازك يدعمه لكن النموذج يحتاج تنزيلاً عبر AICore. لن يُنزَّل ولن يُستخدم إلا باختيارك.",
                                    "Gemini Nano status: your device supports it but the model needs downloading via AICore. It is neither downloaded nor used unless you choose it."
                                )
                                NanoStatus.DOWNLOADING -> t(
                                    "حالة Gemini Nano: التنزيل جارٍ عبر AICore الآن.",
                                    "Gemini Nano status: downloading via AICore now."
                                )
                                NanoStatus.UNAVAILABLE -> t(
                                    "حالة Gemini Nano: غير متاح على هذا الجهاز/النظام الآن، فيعمل المحلي الموسوم أو Gemini بمفتاحك.",
                                    "Gemini Nano status: unavailable on this device/OS now; labelled local or Gemini with your key will be used."
                                )
                                null -> t(
                                    "جارٍ فحص توفر Gemini Nano على الجهاز…",
                                    "Checking Gemini Nano availability on this device…"
                                )
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (nanoDownloading) {
                            Spacer(Modifier.height(8.dp))
                            val progress = nanoProgress
                            val total = progress?.totalBytes
                            if (progress != null && total != null && total > 0) {
                                LinearProgressIndicator(
                                    progress = {
                                        (progress.downloadedBytes.toFloat() /
                                            total.toFloat())
                                            .coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    t(
                                        "جارٍ تنزيل نموذج Nano: ${progress.downloadedBytes / 1_000_000} من ${total / 1_000_000} MB تقريباً.",
                                        "Downloading the Nano model: about ${progress.downloadedBytes / 1_000_000} of ${total / 1_000_000} MB."
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    t(
                                        "جارٍ تنزيل نموذج Nano عبر AICore… لم يُعلن الحجم الكلي بعد.",
                                        "Downloading the Nano model via AICore… total size not announced yet."
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            TextButton(onClick = {
                                nanoDownloadJob[0]?.cancel()
                            }) {
                                Text(
                                    t(
                                        "إلغاء التنزيل (قد يكمله AICore في الخلفية)",
                                        "Cancel download (AICore may finish it in the background)"
                                    )
                                )
                            }
                        } else if (nanoStatus == NanoStatus.DOWNLOADABLE) {
                            TextButton(
                                onClick = { showNanoDownloadConfirm = true }
                            ) {
                                Text(
                                    t(
                                        "تنزيل نموذج Gemini Nano على الجهاز…",
                                        "Download Gemini Nano model on-device…"
                                    )
                                )
                            }
                        }
                        if (nanoNote != null) {
                            Text(
                                nanoNote!!,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t(
                                "Gemini الحقيقي اختياري بمفتاحك أنت من Google AI Studio. لا مفتاح مضمّناً في التطبيق. يُحفظ مفتاحك مشفّراً بمفتاح Android Keystore على جهازك فقط، ولا يُرسل شيء إلا بعد موافقتك قبل كل سؤال، وحينها تُرسل المقاطع المسترجعة فقط لا المستند كاملاً. قد تترتب رسوم/حصة على حسابك لدى Google. دون مفتاح يبقى المساعد المحلي الاسترجاعي موسوماً بوضوح، وهو ليس Gemini.",
                                "Real Gemini is optional with your own key from Google AI Studio. No key is embedded in the app. Your key is stored encrypted with an Android Keystore key on this device only, and nothing is sent except after your consent before each question — then only retrieved passages, never the whole document. Google charges/quota may apply to your account. Without a key, the clearly labelled local retrieval assistant remains; it is not Gemini."
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                t("تفعيل Gemini بمفتاحي", "Enable Gemini with my key"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Switch(
                                checked = geminiEnabled,
                                onCheckedChange = { want ->
                                    if (want && !effectiveHasKey) {
                                        settingsError = t(
                                            "لا يمكن تفعيل Gemini دون مفتاح: أدخل مفتاحك أولاً ثم فعّل واحفظ.",
                                            "Gemini cannot be enabled without a key: enter your key first, then enable and save."
                                        )
                                    } else {
                                        geminiEnabled = want
                                        settingsError = null
                                    }
                                }
                            )
                        }
                        OutlinedTextField(
                            value = geminiModel,
                            onValueChange = { geminiModel = it.take(80) },
                            label = { Text(t("النموذج", "Model")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = geminiKeyInput,
                            onValueChange = {
                                geminiKeyInput = it.take(200)
                                if (it.isNotBlank()) {
                                    pendingKeyDelete = false
                                    settingsError = null
                                }
                            },
                            label = {
                                Text(
                                    if (pendingKeyDelete) {
                                        t(
                                            "سيُحذف المفتاح المحفوظ عند الحفظ — أو أدخل مفتاحاً جديداً",
                                            "Saved key will be deleted on Save — or enter a new key"
                                        )
                                    } else if (geminiSettings.hasKey) {
                                        t(
                                            "مفتاح Gemini (محفوظ — اتركه فارغاً للإبقاء عليه)",
                                            "Gemini key (saved — leave blank to keep it)"
                                        )
                                    } else {
                                        t("مفتاح Gemini API", "Gemini API key")
                                    }
                                )
                            },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (geminiSettings.hasKey && !pendingKeyDelete) {
                            TextButton(onClick = {
                                showDeleteKeyConfirm = true
                            }) {
                                Text(t("حذف المفتاح المحفوظ…", "Delete saved key…"))
                            }
                        }
                        if (pendingKeyDelete) {
                            Text(
                                t(
                                    "سيُحذف المفتاح المحفوظ ويُعطَّل Gemini عند الضغط على «حفظ» فقط؛ «إلغاء» يبقيه.",
                                    "The saved key will be deleted and Gemini disabled only when you press Save; Cancel keeps it."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            TextButton(onClick = { pendingKeyDelete = false }) {
                                Text(t("التراجع عن الحذف", "Undo deletion"))
                            }
                        }
                        if (settingsError != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                settingsError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when {
                        (geminiEnabled ||
                            draftMode == AssistantMode.GEMINI_API) &&
                            !effectiveHasKey -> {
                            settingsError = t(
                                "لا يمكن تفعيل Gemini أو اختياره محركاً دون مفتاح. أدخل مفتاحك أو اختر المحلي/Nano.",
                                "Gemini cannot be enabled or chosen as the engine without a key. Enter your key or choose local/Nano."
                            )
                        }
                        draftMode == AssistantMode.GEMINI_API &&
                            !geminiEnabled -> {
                            settingsError = t(
                                "اخترت Gemini محركاً لكنه غير مفعّل: فعّل «Gemini بمفتاحي» أو اختر محركاً آخر.",
                                "You chose Gemini as the engine but it is not enabled: enable it or choose another engine."
                            )
                        }
                        else -> {
                            val saved = geminiStore.save(
                                geminiEnabled && effectiveHasKey,
                                geminiModel,
                                geminiKeyInput.ifBlank { null }
                            )
                            if (saved) {
                                // Key deletion lands only after the
                                // rest saved successfully.
                                if (pendingKeyDelete &&
                                    geminiKeyInput.isBlank()
                                ) {
                                    geminiStore.clearKey()
                                }
                                geminiStore.saveMode(draftMode)
                                // Voice draft applies only now.
                                voiceLanguage = draftVoiceLanguage
                                voicePrefs.language = draftVoiceLanguage
                                speechRate = draftSpeechRate
                                voicePrefs.speechRate = draftSpeechRate
                                autoRead = draftAutoRead
                                voicePrefs.autoRead = draftAutoRead
                                geminiSettings = geminiStore.settings()
                                showSettings = false
                            } else {
                                geminiSettings = geminiStore.settings()
                                settingsError = t(
                                    "تعذّر حفظ مفتاح Gemini مشفّراً على هذا الجهاز؛ لم تُحفظ الإعدادات. أعد المحاولة.",
                                    "The Gemini key could not be saved encrypted on this device; settings were not saved. Try again."
                                )
                            }
                        }
                    }
                }) { Text(t("حفظ", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { showSettings = false }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
        if (showDeleteKeyConfirm) {
            AlertDialog(
                onDismissRequest = { showDeleteKeyConfirm = false },
                title = {
                    Text(t("حذف مفتاح Gemini؟", "Delete the Gemini key?"))
                },
                text = {
                    Text(
                        t(
                            "سيُحذف مفتاحك المحفوظ مشفّراً من هذا الجهاز ويُعطَّل Gemini بمفتاحك، وذلك عند الضغط على «حفظ» في الإعدادات. لا يمكن استرجاع المفتاح بعد حذفه؛ ستحتاج إدخاله من جديد. «إلغاء» هنا أو في الإعدادات يبقيه كما هو.",
                            "Your encrypted saved key will be deleted from this device and Gemini-with-key disabled, when you press Save in settings. The key cannot be recovered after deletion; you would enter it again. Cancel here or in settings keeps it."
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showDeleteKeyConfirm = false
                        pendingKeyDelete = true
                        geminiEnabled = false
                        geminiKeyInput = ""
                        if (draftMode == AssistantMode.GEMINI_API) {
                            draftMode = AssistantMode.LOCAL
                        }
                    }) {
                        Text(t("نعم، احذفه عند الحفظ", "Yes, delete on Save"))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteKeyConfirm = false }) {
                        Text(t("إلغاء", "Cancel"))
                    }
                }
            )
        }
    }

    if (showNanoDownloadConfirm) {
        AlertDialog(
            onDismissRequest = { showNanoDownloadConfirm = false },
            title = {
                Text(
                    t(
                        "تنزيل نموذج Gemini Nano؟",
                        "Download the Gemini Nano model?"
                    )
                )
            },
            text = {
                Text(
                    t(
                        "سيُنزّل AICore (خدمة نظام Google) نموذج Gemini Nano إلى جهازك. الحجم الدقيق لا تعلنه الواجهة قبل البدء — سيظهر بالميغابايت فور بدء التنزيل مع التقدم — لكنه نموذج لغوي على الجهاز فتوقّع حجماً كبيراً وتخزيناً دائماً على الجهاز.\n\n" +
                            "الشبكة: يُفضَّل Wi-Fi غير محدود والشحن؛ على بيانات الهاتف قد يستهلك من باقتك. لا يُرسل مستندك في هذا التنزيل.\n\n" +
                            "يمكنك طلب الإلغاء أثناء التنزيل، لكن لا توجد واجهة إلغاء مضمونة: قد يكمل AICore التنزيل في الخلفية رغم الإلغاء.\n\n" +
                            "التنزيل وحده لا يغيّر محرك الإجابة: يبقى المحلي هو الافتراضي حتى تختار Nano في الإعدادات وتحفظ. العربية في Nano تجريبية.",
                        "AICore (Google's system service) will download the Gemini Nano model to your device. The API does not announce the exact size before starting — it will show in megabytes with progress once downloading begins — but it is an on-device language model, so expect a large download and permanent on-device storage.\n\n" +
                            "Network: unmetered Wi-Fi and charging are recommended; on mobile data it may consume your allowance. Your document is not sent in this download.\n\n" +
                            "You can request cancellation during the download, but there is no guaranteed cancel API: AICore may finish it in the background despite cancellation.\n\n" +
                            "Downloading alone does not change the answer engine: local stays the default until you choose Nano in settings and save. Arabic in Nano is experimental."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showNanoDownloadConfirm = false
                    nanoNote = null
                    nanoProgress = null
                    nanoDownloading = true
                    nanoStatus = NanoStatus.DOWNLOADING
                    nanoDownloadJob[0] = scope.launch {
                        try {
                            val result = AssistantNano.download { progress ->
                                nanoProgress = progress
                            }
                            nanoStatus = result
                            nanoNote = when (result) {
                                NanoStatus.AVAILABLE -> t(
                                    "اكتمل تنزيل نموذج Nano. اختره محركاً في الإعدادات واحفظ إن أردت استخدامه؛ الافتراضي يبقى المحلي.",
                                    "Nano model download complete. Choose it as the engine in settings and save to use it; local remains the default."
                                )
                                NanoStatus.DOWNLOADING -> t(
                                    "ما زال AICore ينزّل النموذج في الخلفية.",
                                    "AICore is still downloading the model in the background."
                                )
                                else -> t(
                                    "لم يكتمل تنزيل نموذج Nano. تحقق من الشبكة والمساحة ثم أعد المحاولة، أو ابقَ على المحلي.",
                                    "The Nano model download did not complete. Check network and storage and retry, or stay on local."
                                )
                            }
                        } catch (e: CancellationException) {
                            nanoStatus = withContext(NonCancellable) {
                                AssistantNano.status()
                            }
                            nanoNote = t(
                                "طلبت إلغاء التنزيل وتوقفنا عن متابعته؛ قد يكمله AICore في الخلفية رغم ذلك. تحقق من حالته هنا لاحقاً.",
                                "You requested cancellation and we stopped tracking it; AICore may still finish it in the background. Check its status here later."
                            )
                            throw e
                        } finally {
                            nanoDownloading = false
                            nanoProgress = null
                            nanoDownloadJob[0] = null
                        }
                    }
                }) {
                    Text(t("ابدأ التنزيل", "Start download"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showNanoDownloadConfirm = false }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }

    val pending = pendingGemini
    if (pending != null) {
        val pages = pending.passages.map { it.pageIndex + 1 }.distinct()
        AlertDialog(
            onDismissRequest = {
                pendingGemini = null
                input = pending.question
            },
            title = {
                Text(t("إرسال إلى Gemini؟", "Send to Gemini?"))
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        t(
                            "سيُرسل سؤالك والمقاطع التالية فقط إلى Gemini بمفتاحك، لا المستند كاملاً. راجع نصها قبل الموافقة، أو أجب محلياً دون إرسال أي شيء.",
                            "Your question and only the passages below will be sent to Gemini with your key — not the whole document. Review their text before approving, or answer locally sending nothing."
                        )
                    )
                    if (isPasswordProtected) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t(
                                "تحذير: هذا المستند محمي بكلمة مرور؛ الإرسال سيخرج هذه المقاطع منه إلى Google.",
                                "Warning: this document is password-protected; sending will take these passages out of it to Google."
                            ),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    for (passage in pending.passages) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "[${AssistantEngine.pageLabel(passage.pageIndex, isArabic)}] ${passage.text}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingGemini = null
                    askInternal(pending.question, pending.passages)
                }) { Text(t("موافق، أرسل", "Approve and send")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingGemini = null
                    askInternal(pending.question, null)
                }) { Text(t("أجب محلياً", "Answer locally")) }
            }
        )
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(t("وثيق AI — ما هو؟", "Wathiq AI — what is it?")) },
            text = {
                Text(
                    t(
                        "ثلاثة محركات موسومة: مساعد استرجاعي محلي ليس Gemini (هو الافتراضي حتى تختار غيره وتحفظ)، أو Gemini Nano على الجهاز إن اخترته وتوفر (عربيته تجريبية)، أو Gemini بمفتاحك بموافقتك: ينظّف نص PDF العربي ويرتّبه، ويبحث (BM25 مع تجذيع عربي خفيف)، ويجيب بجمل كاملة متماسكة مع أرقام الصفحات، ويقول صراحة إن لم توجد إجابة.\n\n" +
                            "لذكاء توليدي حقيقي مثل Gemini: فعّله من الإعدادات بمفتاحك أنت؛ يُحفظ مشفّراً على جهازك، ولا تُرسل إلا المقاطع المسترجعة بعد موافقتك قبل كل سؤال. نموذج محلي مضمّن غير موجود: أصغر نموذج عربي مقبول يقارب 1.2GB ويحتاج ذاكرة 6GB+، وGemini Nano على الجهاز متاح لأجهزة مدعومة محددة فقط. الصوت عبر محرك جهازك، ودقته تعتمد على المحرك وحزم اللغة.\n\n" +
                            "الصوت: التعرف يطلب اللهجة من محرك الجهاز دون ضمان لها، والنطق بالمصرية فقط بصوت ar-EG مؤكد وإلا يُعلن البديل العام.\n\n" +
                            "المحادثة تُحفظ على الجهاز لكل مستند على حدة (حتى 200 رسالة للمستند، و50 مستنداً إجمالاً؛ عند بلوغ الحد تُحذف محادثات الأقدم ويُعلن ذلك)، ويمكن مسحها من زر المسح بالأعلى. محادثة المستند المحمي بكلمة مرور لا تُحفظ أصلاً.",
                        "Three labelled engines: a local retrieval assistant that is not Gemini (the default until you choose and save another), Gemini Nano on-device if you choose it and it is available (Arabic experimental), or Gemini with your key and consent: it cleans and reorders Arabic PDF text, searches (BM25 with light Arabic stemming), answers in coherent full sentences with page numbers, and says plainly when there is no answer.\n\n" +
                            "For real generative intelligence like Gemini: enable it in settings with your own key; it is stored encrypted on your device, and only retrieved passages are sent after your consent before each question. No embedded local model: the smallest acceptable Arabic model is ~1.2GB and needs 6GB+ RAM, and on-device Gemini Nano exists only on specific supported devices. Voice runs via your device engine; its accuracy depends on that engine and its language packs.\n\n" +
                            "Voice: recognition requests the dialect from the device engine without guaranteeing it; speech is Egyptian only with a confirmed ar-EG voice, otherwise the general fallback is announced.\n\n" +
                            "The chat is stored on-device per document (up to 200 messages per document, 50 documents total; at the limit the oldest chats are deleted and that is announced) and can be cleared with the clear button above. A password-protected document\u0027s chat is never saved."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text(t("حسناً", "OK"))
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = {
                Text(t("مسح المحادثة؟", "Clear the chat?"))
            },
            text = {
                Text(
                    t(
                        "ستُحذف محادثة هذا المستند من الجهاز نهائياً.",
                        "This document's chat will be permanently deleted from the device."
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        messages = emptyList()
                        saveFailed = false
                        val key = documentKey?.takeIf { it.isNotBlank() }
                        if (key != null) {
                            scope.launch {
                                runCatching { repository.clear(key) }
                            }
                        }
                    }
                ) { Text(t("مسح", "Clear")) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(t("إلغاء", "Cancel"))
                }
            }
        )
    }
}

@Composable
private fun AssistantBubble(
    message: AssistantChatMessage,
    isArabic: Boolean,
    onJumpToPage: (Int) -> Unit,
    onSpeak: () -> Unit = {}
) {
    val isUser = message.role == AssistantRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) {
            Arrangement.End
        } else {
            Arrangement.Start
        }
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (isUser) {
                ReaderPalette.TealStrong
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            modifier = Modifier.fillMaxWidth(0.92f)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (!isUser) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = ReaderPalette.TealStrong,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isArabic) "وثيق AI" else "Wathiq AI",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) {
                        Color.White
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (!isUser) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onSpeak,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Filled.VolumeUp,
                                contentDescription = if (isArabic) {
                                    "قراءة الإجابة صوتياً"
                                } else {
                                    "Read answer aloud"
                                },
                                tint = ReaderPalette.TealStrong
                            )
                        }
                        Text(
                            text = if (isArabic) "استمع" else "Listen",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                if (!isUser && message.citationPages.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (page in message.citationPages) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = ReaderPalette.Navy,
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clickable { onJumpToPage(page) }
                                    .semantics {
                                        contentDescription = if (isArabic) {
                                            "الانتقال إلى صفحة ${page + 1}"
                                        } else {
                                            "Go to page ${page + 1}"
                                        }
                                    }
                            ) {
                                Text(
                                    text = if (isArabic) {
                                        "صفحة ${page + 1} ↗"
                                    } else {
                                        "p. ${page + 1} ↗"
                                    },
                                    color = ReaderPalette.OnNavy,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(
                                        horizontal = 12.dp, vertical = 8.dp
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Current page first, then nearest neighbours outward. */
internal fun pageIndexOrder(currentPage: Int, pageCount: Int): List<Int> {
    if (pageCount <= 0) return emptyList()
    val start = currentPage.coerceIn(0, pageCount - 1)
    val order = ArrayList<Int>(pageCount)
    order += start
    var distance = 1
    while (order.size < pageCount) {
        if (start + distance < pageCount) order += start + distance
        if (order.size < pageCount && start - distance >= 0) {
            order += start - distance
        }
        distance++
    }
    return order
}
