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

/** Citation chips only for pages the model actually referenced. */
private fun referencedCitations(
    answerText: String,
    passages: List<Passage>
): List<AssistantCitation> {
    val referenced = Regex("(?:صفحة|p\\.)\\s*(\\d+)")
        .findAll(answerText)
        .mapNotNull { it.groupValues[1].toIntOrNull()?.minus(1) }
        .toSet()
    val chosen = passages.filter { it.pageIndex in referenced }
        .ifEmpty { passages }
    return chosen.map { AssistantCitation(it.pageIndex, it.text) }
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
    val usable = text.any { it.isLetterOrDigit() }
    return AssistantPageText(
        pageIndex = pageIndex,
        text = if (usable) text else "",
        source = if (usable) {
            AssistantPageSource.TEXT_LAYER
        } else {
            AssistantPageSource.EMPTY
        }
    )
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
    var failedPages by remember(session) { mutableIntStateOf(0) }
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
    val speechOutput = remember(context) {
        AssistantSpeechOutput(context) { ttsTick++ }
    }
    val speechInput = remember(context) {
        AssistantSpeechInput(
            context = context,
            onPartial = { input = it.take(1000) },
            onFinal = { input = it.take(1000) },
            onError = { voiceError = it },
            onListeningChanged = { listening = it },
            onNote = { voiceError = it }
        )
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
            speechInput.start(voiceLanguage, isArabic)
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
            speechInput.start(voiceLanguage, isArabic)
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
                "تنبيه: صوت اللهجة المطلوبة (${voiceLanguage.tag}) غير متاح في محرك جهازك، فاستُخدم صوت عربي عام. نزّل صوت ${voiceLanguage.tag} من إعدادات النطق.",
                "Note: the requested dialect voice (${voiceLanguage.tag}) is unavailable in your device engine, so a general Arabic voice is used. Download the ${voiceLanguage.tag} voice in TTS settings."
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
        val resumed: Map<Int, AssistantPageText> =
            cached?.collected ?: emptyMap()
        if (resumed.size >= pageCount && cached?.index != null) {
            index = cached.index
            indexedPages = resumed.size
            emptyPages = cached.emptyPages
            indexing = false
            return@LaunchedEffect
        }
        indexJob[0]?.cancel()
        indexJob[0] = scope.launch {
            val collected = HashMap(resumed)
            var emptyCount = collected.values.count {
                it.source == AssistantPageSource.EMPTY
            }
            var failedCount = 0
            if (collected.isNotEmpty()) {
                indexedPages = collected.size
                emptyPages = emptyCount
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
                    val classified = classifyAssistantPage(
                        page, text, extractionFailed
                    )
                    collected[page] = classified
                    when (classified.source) {
                        AssistantPageSource.EMPTY -> emptyCount++
                        AssistantPageSource.FAILED -> failedCount++
                        else -> Unit
                    }
                    done++
                    indexedPages = done
                    emptyPages = emptyCount
                    failedPages = failedCount
                    if (done >= nextRebuildAt || done == pageCount) {
                        nextRebuildAt = maxOf(nextRebuildAt * 2, done + 1)
                        val snapshot = collected.values.toList()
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

    fun askInternal(
        question: String,
        geminiPassages: List<Passage>?,
        nano: Boolean = false
    ) {
        if (question.isEmpty() || answering) return
        val activeIndex = index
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
                            AssistantAnswer(
                                text = t(
                                    "إجابة Gemini Nano على جهازك (تجريبية للعربية) من مقاطع المستند المرسلة إليه محلياً — تحقق من المراجع:\n",
                                    "Gemini Nano on-device answer (experimental for Arabic) from the document passages — verify against the references:\n"
                                ) + nanoText,
                                citations = referencedCitations(
                                    nanoText, geminiPassages
                                )
                            )
                        } else {
                            val local = withContext(Dispatchers.Default) {
                                provider.answer(activeIndex, question, isArabic)
                            }
                            local.copy(
                                text = local.text + "\n\n" + t(
                                    "(Gemini Nano غير متاح أو لم يرد على هذا الجهاز الآن، فأجبت محلياً. تحقق من حالته في الإعدادات.)",
                                    "(Gemini Nano is unavailable or did not respond on this device, so I answered locally. Check its status in settings.)"
                                )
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
                                )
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
                                is GeminiResult.Success -> AssistantAnswer(
                                    text = t(
                                        "إجابة Gemini بمفتاحك من المقاطع المرسلة — تحقق من المراجع:\n",
                                        "Gemini answer with your key from the sent passages — verify against the references:\n"
                                    ) + result.text,
                                    citations = referencedCitations(
                                        result.text, geminiPassages
                                    )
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
                                            )
                                    )
                                }
                            }
                        }
                    }
                    else -> withContext(Dispatchers.Default) {
                        provider.answer(activeIndex, question, isArabic)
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
            nanoStatus != NanoStatus.UNAVAILABLE &&
            nanoStatus != NanoStatus.DOWNLOADABLE &&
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
                                        "Gemini Nano على الجهاز إن توفر، وإلا محلي موسوم — صوت فصحى/مصرية"
                                    AssistantMode.GEMINI_API ->
                                        "Gemini بمفتاحك — مقاطع مختارة فقط بعد موافقتك كل مرة"
                                    AssistantMode.LOCAL ->
                                        "محلي استرجاعي موسوم، ليس Gemini — صوت فصحى/مصرية"
                                },
                                when (geminiSettings.mode) {
                                    AssistantMode.NANO ->
                                        "Gemini Nano on-device if available, else labelled local — fusha/Egyptian voice"
                                    AssistantMode.GEMINI_API ->
                                        "Gemini with your key — selected passages only, after consent each time"
                                    AssistantMode.LOCAL ->
                                        "Labelled local retrieval, not Gemini — fusha/Egyptian voice"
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

            // Indexing status
            if (indexing || indexCancelled || indexFailed ||
                ((emptyPages > 0 || failedPages > 0) && !indexing)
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
                                failedPages > 0 && emptyPages > 0 -> t(
                                    "تعذّر استخراج $failedPages صفحة (خطأ استخراج، ليست بالضرورة ممسوحة؛ أعد فتح المساعد للمحاولة)، و$emptyPages صفحة بلا طبقة نص (ممسوحة؟) — شغّل OCR أولاً لتشملها الإجابات.",
                                    "Extraction failed on $failedPages page(s) (an error, not necessarily scanned; reopen the assistant to retry), and $emptyPages page(s) have no text layer (scanned?) — run OCR first to include them."
                                )
                                failedPages > 0 -> t(
                                    "تعذّر استخراج $failedPages صفحة (خطأ استخراج، ليست بالضرورة ممسوحة) — أعد فتح المساعد للمحاولة مجدداً.",
                                    "Extraction failed on $failedPages page(s) (an error, not necessarily scanned) — reopen the assistant to retry."
                                )
                                else -> t(
                                    "$emptyPages صفحة بلا طبقة نص (ممسوحة؟) — شغّل OCR أولاً لتشملها الإجابات.",
                                    "$emptyPages page(s) without a text layer (scanned?) — run OCR first to include them."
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
                            "اسأل عن هذا المستند كتابة أو صوتاً (فصحى/مصرية)، أو اختر إجراءً سريعاً.\nالإجابات مؤسسة على مقاطع المستند مع أرقام الصفحات، والتلخيص والاستخراج والاختبار محلي دائماً، وإن لم توجد إجابة سأقول ذلك صراحة.",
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
                    AssistantVoiceLanguage.EGYPTIAN to t("مصرية", "Egyptian"),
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
                    TextButton(onClick = { speechInput.stop() }) {
                        Text(t("إيقاف الاستماع", "Stop listening"))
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
                    "الصوت: قد تعالج خدمة التعرف في جهازك الصوت عبر الإنترنت ما لم تتوفر حزمة تعرف على الجهاز. يظهر النص لتصحيحه قبل أي إرسال.",
                    "Voice: your device recognition service may process audio online unless an on-device pack is available. Text appears for correction before any sending."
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
                    onValueChange = { input = it.take(1000) },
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
                        if (listening) speechInput.stop() else startListening()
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

    if (showSettings) {
        var geminiEnabled by remember(showSettings) {
            mutableStateOf(geminiSettings.enabled)
        }
        var geminiModel by remember(showSettings) {
            mutableStateOf(geminiSettings.model)
        }
        var geminiKeyInput by remember(showSettings) { mutableStateOf("") }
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
                                "لغة الصوت (تُحفظ): الفصحى ar-SA أو المصرية ar-EG إن وفّرها محرك جهازك، وإلا يُعلن البديل العام. دقة الفهم والنطق تعتمد على محرك جهازك وحزم لغته، ولا ندّعي دقة مقاسة على جهازك.",
                                "Voice language (saved): fusha ar-SA or Egyptian ar-EG if your device engine provides it, otherwise the general fallback is announced. Recognition/TTS quality depends on your device engine and language packs; we do not claim measured accuracy on your device."
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val options = listOf(
                                AssistantVoiceLanguage.FUSHA to t("فصحى", "Fusha"),
                                AssistantVoiceLanguage.EGYPTIAN to t("مصرية", "Egyptian"),
                                AssistantVoiceLanguage.ENGLISH to "English"
                            )
                            for ((option, label) in options) {
                                AssistChip(
                                    onClick = {
                                        voiceLanguage = option
                                        voicePrefs.language = option
                                    },
                                    label = {
                                        Text(
                                            if (voiceLanguage == option) {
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
                                ": ${"%.1f".format(speechRate)}x",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = speechRate,
                            onValueChange = {
                                speechRate = it
                                voicePrefs.speechRate = it
                            },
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
                                checked = autoRead,
                                onCheckedChange = {
                                    autoRead = it
                                    voicePrefs.autoRead = it
                                }
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(
                            t("محرك الإجابة", "Answer engine"),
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
                                AssistantMode.NANO to t(
                                    "Gemini Nano على الجهاز", "Gemini Nano on-device"
                                ),
                                AssistantMode.GEMINI_API to t(
                                    "Gemini بمفتاحي", "Gemini with my key"
                                ),
                                AssistantMode.LOCAL to t("محلي فقط", "Local only")
                            )
                            for ((mode, label) in modes) {
                                AssistChip(
                                    onClick = {
                                        geminiStore.saveMode(mode)
                                        geminiSettings = geminiStore.settings()
                                    },
                                    label = {
                                        Text(
                                            if (geminiSettings.mode == mode) {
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
                                    "حالة Gemini Nano: جهازك يدعمه لكن النموذج يحتاج تنزيلاً عبر AICore.",
                                    "Gemini Nano status: your device supports it but the model needs downloading via AICore."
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
                        if (nanoStatus == NanoStatus.DOWNLOADABLE) {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        nanoDownloading = true
                                        nanoStatus = AssistantNano.download()
                                        nanoDownloading = false
                                    }
                                },
                                enabled = !nanoDownloading
                            ) {
                                Text(
                                    if (nanoDownloading) {
                                        t(
                                            "جارٍ تنزيل النموذج عبر AICore…",
                                            "Downloading the model via AICore…"
                                        )
                                    } else {
                                        t(
                                            "تنزيل نموذج Gemini Nano على الجهاز",
                                            "Download Gemini Nano model on-device"
                                        )
                                    }
                                )
                            }
                        }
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
                                onCheckedChange = { geminiEnabled = it }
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
                            onValueChange = { geminiKeyInput = it.take(200) },
                            label = {
                                Text(
                                    if (geminiSettings.hasKey) {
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
                        if (geminiSettings.hasKey) {
                            TextButton(onClick = {
                                geminiStore.clearKey()
                                geminiSettings = geminiStore.settings()
                                geminiEnabled = false
                                geminiKeyInput = ""
                            }) {
                                Text(t("حذف المفتاح المحفوظ", "Delete saved key"))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val saved = geminiStore.save(
                        geminiEnabled, geminiModel,
                        geminiKeyInput.ifBlank { null }
                    )
                    if (saved && geminiEnabled) {
                        geminiStore.saveMode(AssistantMode.GEMINI_API)
                    }
                    geminiSettings = geminiStore.settings()
                    if (!saved) {
                        voiceError = t(
                            "تعذّر حفظ مفتاح Gemini مشفّراً على هذا الجهاز؛ لم يُحفظ شيء.",
                            "The Gemini key could not be saved encrypted on this device; nothing was stored."
                        )
                    }
                    showSettings = false
                }) { Text(t("حفظ", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { showSettings = false }) {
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
                        "ثلاثة محركات موسومة: Gemini Nano على الجهاز إن توفر (افتراضي، عربيته تجريبية)، أو Gemini بمفتاحك بموافقتك، أو مساعد استرجاعي محلي ليس Gemini: ينظّف نص PDF العربي ويرتّبه، ويبحث (BM25 مع تجذيع عربي خفيف)، ويجيب بجمل كاملة متماسكة مع أرقام الصفحات، ويقول صراحة إن لم توجد إجابة.\n\n" +
                            "لذكاء توليدي حقيقي مثل Gemini: فعّله من الإعدادات بمفتاحك أنت؛ يُحفظ مشفّراً على جهازك، ولا تُرسل إلا المقاطع المسترجعة بعد موافقتك قبل كل سؤال. نموذج محلي مضمّن غير موجود: أصغر نموذج عربي مقبول يقارب 1.2GB ويحتاج ذاكرة 6GB+، وGemini Nano على الجهاز متاح لأجهزة مدعومة محددة فقط. الصوت فصحى/مصرية عبر محرك جهازك، ودقته تعتمد على المحرك وحزم اللغة.\n\n" +
                            "المحادثة تُحفظ على الجهاز لكل مستند على حدة (حتى 200 رسالة للمستند، و50 مستنداً إجمالاً؛ عند بلوغ الحد تُحذف محادثات الأقدم ويُعلن ذلك)، ويمكن مسحها من زر المسح بالأعلى. محادثة المستند المحمي بكلمة مرور لا تُحفظ أصلاً.",
                        "Three labelled engines: Gemini Nano on-device if available (default, Arabic experimental), Gemini with your key and consent, or a local retrieval assistant that is not Gemini: it cleans and reorders Arabic PDF text, searches (BM25 with light Arabic stemming), answers in coherent full sentences with page numbers, and says plainly when there is no answer.\n\n" +
                            "For real generative intelligence like Gemini: enable it in settings with your own key; it is stored encrypted on your device, and only retrieved passages are sent after your consent before each question. No embedded local model: the smallest acceptable Arabic model is ~1.2GB and needs 6GB+ RAM, and on-device Gemini Nano exists only on specific supported devices. Voice is fusha/Egyptian via your device engine; its accuracy depends on that engine and its language packs.\n\n" +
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
