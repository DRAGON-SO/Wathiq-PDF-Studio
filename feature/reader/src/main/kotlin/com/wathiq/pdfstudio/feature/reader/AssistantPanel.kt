package com.wathiq.pdfstudio.feature.reader

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
 * panel then answers from that layer. No network, no keys, ever.
 */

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
    var showClearConfirm by remember(session) { mutableStateOf(false) }
    val indexJob = remember(session) { arrayOfNulls<Job>(1) }
    val listState = rememberLazyListState()

    fun t(ar: String, en: String): String = if (isArabic) ar else en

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

    fun ask(raw: String) {
        val question = raw.trim()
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
                                "مساعد مستندات محلي استرجاعي — يجيب باقتباسات من صفحات هذا المستند فقط، دون إرسال أي شيء",
                                "Local retrieval document assistant — answers with quotes from this document only, sends nothing"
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
                            "اسأل عن هذا المستند، أو اختر إجراءً سريعاً بالأسفل.\nكل إجابة مقتبسة من النص مع رقم الصفحة، وإن لم توجد إجابة في المستند سأقول ذلك صراحة.",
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
                            onJumpToPage = onJumpToPage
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
                Spacer(Modifier.width(8.dp))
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

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(t("وثيق AI — ما هو؟", "Wathiq AI — what is it?")) },
            text = {
                Text(
                    t(
                        "مساعد استرجاعي/استخراجي يعمل بالكامل على جهازك: يقرأ طبقة نص PDF (أو طبقة OCR بعد تشغيل أداة OCR)، ويبحث فيها (BM25 مع تطبيع عربي)، ويجيب باقتباسات حرفية مع أرقام الصفحات. التلخيص اقتباسي منظّم لأهم الجمل، وليس توليداً لغوياً، ولا يدّعي ذكاءً توليدياً.\n\n" +
                            "لا يُرسل أي نص خارج الجهاز، ولا مفاتيح ولا حسابات. نموذج لغوي محلي مضمّن غير موجود الآن: أصغر نموذج عربي مقبول يقارب 1.2GB ويحتاج ذاكرة 6GB+ وبطارية/حرارة ملحوظة، لذا سيكون تنزيلاً اختيارياً مستقبلاً إن أُضيف، وأي مزود خارجي مستقبلي اختياري ولن يرسل شيئاً دون موافقتك الصريحة قبل كل إرسال.\n\n" +
                            "المحادثة تُحفظ على الجهاز لكل مستند على حدة (حتى 200 رسالة للمستند، و50 مستنداً إجمالاً؛ عند بلوغ الحد تُحذف محادثات الأقدم ويُعلن ذلك)، ويمكن مسحها من زر المسح بالأعلى. محادثة المستند المحمي بكلمة مرور لا تُحفظ أصلاً.",
                        "A retrieval/extractive assistant that runs entirely on your device: it reads the PDF text layer (or the OCR layer after you run the OCR tool), searches it (BM25 with Arabic normalisation), and answers with verbatim quotes and page numbers. Summaries are organised quotations of key sentences, not language generation, and it does not claim generative intelligence.\n\n" +
                            "No text leaves the device; no keys, no accounts. No embedded local language model for now: the smallest acceptable Arabic-capable model is ~1.2GB, needs 6GB+ RAM and noticeable battery/heat, so it would be an optional future download; any future external provider is optional and will send nothing without your explicit consent before each send.\n\n" +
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
    onJumpToPage: (Int) -> Unit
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
