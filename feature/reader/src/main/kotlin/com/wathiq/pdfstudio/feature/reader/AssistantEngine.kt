package com.wathiq.pdfstudio.feature.reader

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.max

/**
 * Wathiq AI — on-device document assistant core (pure Kotlin, unit-tested).
 *
 * HONESTY CONTRACT: this is a *retrieval / extractive* assistant, not a
 * generative language model. Every answer is composed only from passages
 * retrieved from the open document (PDFium text layer, or OCR for scanned
 * pages) and carries page citations. When retrieval finds nothing above
 * the relevance threshold the assistant says so explicitly instead of
 * inventing an answer. Nothing here touches the network, keys, or Room.
 *
 * A generative model can be plugged in later behind [AssistantProvider]:
 * either an optional on-device model download or an optional external
 * provider. Both are disabled by default; an external provider may only
 * ever receive text after explicit per-send user consent (see
 * docs/WATHIQ_AI.md for the size/RAM/battery evaluation that led here).
 */

/** FAILED = extraction error (never report it as a scanned page). */
enum class AssistantPageSource { TEXT_LAYER, OCR, EMPTY, FAILED, GARBLED }

data class AssistantPageText(
    val pageIndex: Int,
    val text: String,
    val source: AssistantPageSource
)

data class AssistantCitation(val pageIndex: Int, val passage: String)

data class AssistantAnswer(
    val text: String,
    val citations: List<AssistantCitation> = emptyList(),
    /** True when the document contains no answer we can ground. */
    val noAnswer: Boolean = false
)

/** Pluggable answering backend. The shipped one is fully on-device. */
interface AssistantProvider {
    val id: String
    /** True only if this provider would send document text off-device. */
    val sendsDataOffDevice: Boolean
    fun answer(index: DocumentIndex, request: String, arabic: Boolean): AssistantAnswer
}

/**
 * Future optional external provider slot. Deliberately inert: no endpoint,
 * no key storage, no network code. Enabling it in a later release must
 * require explicit user consent before any text leaves the device.
 */
data class ExternalProviderConfig(
    val enabled: Boolean = false,
    val requiresExplicitConsentPerSend: Boolean = true
)

class LocalRetrievalProvider : AssistantProvider {
    override val id: String = "local-retrieval"
    override val sendsDataOffDevice: Boolean = false
    override fun answer(
        index: DocumentIndex,
        request: String,
        arabic: Boolean
    ): AssistantAnswer = AssistantEngine.respond(index, request, arabic)
}

// ---------------------------------------------------------------------
// Text normalisation / tokenisation (Arabic + English)
// ---------------------------------------------------------------------

/**
 * Bidi controls, isolates and invisible format characters that
 * PDF producers sprinkle through Arabic text. They carry no
 * meaning here and must never split words, reach the display, or
 * break extraction patterns: LRM/RLM/ALM, embeddings/overrides,
 * isolates (LRI/RLI/FSI/PDI), deprecated format chars, word
 * joiner and invisible operators, BOM/ZWNBSP, soft hyphen,
 * combining grapheme joiner, Mongolian vowel separator and
 * Hangul/Khmer filler format chars.
 */
internal fun isBidiOrInvisibleFormat(codePoint: Int): Boolean =
    codePoint in 0x200B..0x200F ||
        codePoint in 0x202A..0x202E ||
        codePoint in 0x2060..0x2064 ||
        codePoint in 0x2066..0x206F ||
        codePoint == 0x061C ||
        codePoint == 0xFEFF ||
        codePoint == 0x00AD ||
        codePoint == 0x034F ||
        codePoint == 0x180E ||
        codePoint == 0x115F || codePoint == 0x1160 ||
        codePoint == 0x17B4 || codePoint == 0x17B5

internal fun normalizeForSearch(raw: String): String {
    var s = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
    val out = StringBuilder(s.length)
    for (ch in s) {
        when {
            isBidiOrInvisibleFormat(ch.code) -> Unit
            // Arabic diacritics + tatweel
            ch in 'ً'..'ٟ' || ch == 'ٰ' || ch == 'ـ' -> Unit
            ch == 'إ' || ch == 'أ' || ch == 'آ' || ch == 'ٱ' -> out.append('ا')
            ch == 'ى' -> out.append('ي')
            ch == 'ؤ' -> out.append('و')
            ch == 'ئ' -> out.append('ي')
            ch == 'ة' -> out.append('ه')
            ch in '٠'..'٩' -> out.append('0' + (ch - '٠'))
            ch in '۰'..'۹' -> out.append('0' + (ch - '۰'))
            else -> out.append(ch)
        }
    }
    s = out.toString()
    return s
}

private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}]+(?:[.,][\\p{N}]+)?")

internal fun tokenize(raw: String): List<String> =
    TOKEN_REGEX.findAll(normalizeForSearch(raw)).map { it.value }.toList()

private val STOP_WORDS = setOf(
    // Arabic (normalised forms)
    // Normalised forms only: إلى folds to الي, لدى to لدي, حتى to
    // حتي — listing the un-normalised spelling would never match.
    // على is NOT here: it folds onto the name علي, so it is
    // filtered pre-normalisation in contentTokens instead.
    "في", "من", "الي", "عن", "ان", "ما", "لا", "لم", "لن", "هو", "هي",
    "كان", "كانت", "يكون", "هذا", "هذه", "ذلك", "تلك", "التي", "الذي", "مع",
    "بعد", "قبل", "عند", "لدى", "بين", "غير", "كل", "اي", "قد", "لقد",
    "تم", "يتم", "كون", "ذو", "ذات", "نحو", "لدى", "لدي", "عليه", "عليها",
    "فيه", "فيها", "منه", "منها", "به", "بها", "له", "لها", "كما", "اذا",
    "لو", "كي", "حتي", "ثم", "او", "ام", "بل", "لكن", "لاكن", "هل",
    "ماذا", "متي", "اين", "كيف", "لماذا", "منذ", "خلال", "ضمن", "وفق",
    "حول", "ضد", "دون", "لدى", "عبر", "لدى", "لدى",
    // English
    "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with",
    "is", "are", "was", "were", "be", "been", "being", "what", "when",
    "where", "which", "who", "whom", "how", "why", "this", "that", "these",
    "those", "it", "its", "as", "at", "by", "from", "into", "about",
    "between", "through", "during", "before", "after", "above", "below",
    "do", "does", "did", "can", "could", "should", "would", "will",
    "please", "explain", "summarize", "summary", "tell", "me", "give"
)

/**
 * Light Arabic/English stemming so "النباتات" matches "نبات" and
 * "النباتات" matches "نبات": strip the definite
 * article and common clitics/suffixes only when a real stem remains.
 * Deliberately conservative — over-stemming merges unrelated words
 * and would weaken the grounding gate.
 */
fun stemToken(token: String): String {
    var t = token
    if (t.any { it in '\u0600'..'\u06FF' }) {
        for (prefix in listOf("وال", "فال", "بال", "كال", "لل", "ال")) {
            if (t.startsWith(prefix) && t.length - prefix.length >= 3) {
                t = t.substring(prefix.length)
                break
            }
        }
        if (t.length > 4 && (t[0] == 'و' || t[0] == 'ف')) t = t.substring(1)
        for (suffix in listOf(
            "هما", "كما", "ات", "ون", "ين", "ان", "ها", "هم", "هن",
            "كم", "كن", "نا", "ني", "تي", "ته", "ه", "ي"
        )) {
            if (t.endsWith(suffix) && t.length - suffix.length >= 3) {
                t = t.substring(0, t.length - suffix.length)
                break
            }
        }
        return t
    }
    if (t.length > 4 && t.endsWith("ies")) return t.dropLast(3) + "y"
    for (suffix in listOf("ing", "edly", "ed", "es", "s")) {
        if (t.endsWith(suffix) && t.length - suffix.length >= 3) {
            return t.dropLast(suffix.length)
        }
    }
    return t
}

/**
 * Stopwords whose normalised form collides with a real word —
 * above all على (preposition) vs علي (a name). Checked on the
 * raw token, diacritics stripped, before ى folds to ي.
 */
private val RAW_STOP_WORDS = setOf(
    "على", "حتى", "متى", "إلى", "لدى", "أي", "أو", "إذا", "إن", "أن"
)

internal fun contentTokens(raw: String): List<String> =
    TOKEN_REGEX.findAll(
        Normalizer.normalize(
            // Strip diacritics/tatweel/bidi first (they would split
            // words at the regex), but keep ى distinct from ي for
            // the raw stopword check below.
            raw.filter {
                it !in 'ً'..'ٟ' && it != 'ٰ' && it != 'ـ' &&
                    !isBidiOrInvisibleFormat(it.code)
            },
            Normalizer.Form.NFKC
        ).lowercase()
    ).map { it.value }
        .filter { it !in RAW_STOP_WORDS }
        .map { normalizeForSearch(it) }
        .filter { it.length > 1 && it !in STOP_WORDS }
        .map(::stemToken).filter { it.length > 1 }.toList()

// ---------------------------------------------------------------------
// Document index: sentence passages + BM25
// ---------------------------------------------------------------------

data class Passage(val pageIndex: Int, val text: String, val order: Int)

class DocumentIndex(
    val pages: List<AssistantPageText>,
    /** Real document page count; > pages.size while indexing is partial. */
    val totalPageCount: Int =
        (pages.maxOfOrNull { it.pageIndex } ?: -1) + 1
) {
    /** Pages actually present in this (possibly partial) index. */
    val indexedPageIndices: Set<Int> = pages.map { it.pageIndex }.toSet()
    val indexedPageCount: Int get() = indexedPageIndices.size
    val isComplete: Boolean get() = indexedPageCount >= totalPageCount
    /**
     * Cleaned page text (bidi/presentation forms/visual order/
     * lam-alef repaired, running headers/footers removed) — the
     * only text extraction may read; raw page text breaks its
     * patterns and leaks format characters into results.
     */
    val cleanedPages: List<AssistantPageText>
    val passages: List<Passage>
    private val passageTokens: List<List<String>>
    private val passageTermFreq: List<Map<String, Int>>
    private val passageTermSets: List<Set<String>>
    /** Inverted index: term -> positions of passages containing it. */
    private val postings: Map<String, List<Int>>
    private val docFreq: Map<String, Int>
    private val avgLen: Double
    /** Normalised term -> most frequent surface form as written. */
    private val surfaceForms: Map<String, String>

    fun surfaceForm(normalizedTerm: String): String =
        surfaceForms[stemToken(normalizedTerm)]
            ?: surfaceForms[normalizedTerm] ?: normalizedTerm

    /** Precomputed content-term set of a passage (no re-tokenising). */
    fun termSetOf(passage: Passage): Set<String> =
        passageTermSets.getOrElse(passage.order) { emptySet() }

    fun tokensOf(passage: Passage): List<String> =
        passageTokens.getOrElse(passage.order) { emptyList() }

    val hasText: Boolean get() = passages.isNotEmpty()
    val ocrPageCount: Int get() = pages.count { it.source == AssistantPageSource.OCR }
    val textPageCount: Int get() = pages.count { it.source == AssistantPageSource.TEXT_LAYER }
    val failedPageCount: Int get() = pages.count { it.source == AssistantPageSource.FAILED }
    val garbledPageCount: Int get() = pages.count {
        it.source == AssistantPageSource.GARBLED ||
            ((it.source == AssistantPageSource.TEXT_LAYER ||
                it.source == AssistantPageSource.OCR) &&
                assessAssistantTextQuality(it.text).garbled)
    }
    /** Pages that must never be quoted: empty, failed or garbled. */
    val unusablePageIndices: Set<Int> get() = pages.filter {
        it.source == AssistantPageSource.EMPTY ||
            it.source == AssistantPageSource.FAILED ||
            it.source == AssistantPageSource.GARBLED ||
            ((it.source == AssistantPageSource.TEXT_LAYER ||
                it.source == AssistantPageSource.OCR) &&
                assessAssistantTextQuality(it.text).garbled)
    }.map { it.pageIndex }.toSet()

    init {
        // Running headers/footers: a short line repeated on many pages
        // is furniture, not content — it pollutes answers and summary.
        val sortedPages = pages.sortedBy { it.pageIndex }
        val linePageCounts = HashMap<String, Int>()
        if (sortedPages.size >= 3) {
            for (page in sortedPages) {
                val seen = HashSet<String>()
                for (line in cleanAssistantText(page.text).lines()) {
                    val key = normalizeForSearch(line.trim())
                    if (key.length in 3..90 && seen.add(key)) {
                        linePageCounts[key] = (linePageCounts[key] ?: 0) + 1
                    }
                }
            }
        }
        val furniture = linePageCounts.filterValues {
            it >= 3 && it > sortedPages.size * 0.4
        }.keys
        val built = ArrayList<Passage>()
        val cleanedBuilt = ArrayList<AssistantPageText>()
        var order = 0
        for (page in sortedPages) {
            // Quality gate: a broken text layer (replacement glyphs,
            // spaced single letters, reversed fragments) is never
            // indexed or quoted. OCR must replace it first.
            if (page.source == AssistantPageSource.GARBLED ||
                page.source == AssistantPageSource.EMPTY ||
                page.source == AssistantPageSource.FAILED ||
                ((page.source == AssistantPageSource.TEXT_LAYER ||
                    page.source == AssistantPageSource.OCR) &&
                    assessAssistantTextQuality(page.text).garbled)
            ) {
                cleanedBuilt += AssistantPageText(
                    page.pageIndex, "",
                    if (page.source == AssistantPageSource.TEXT_LAYER ||
                        page.source == AssistantPageSource.OCR
                    ) {
                        AssistantPageSource.GARBLED
                    } else {
                        page.source
                    }
                )
                continue
            }
            val repairedPage = page.copy(
                text = repairAssistantArabicText(page.text)
            )
            val pageText = if (furniture.isEmpty()) {
                repairedPage.text
            } else {
                cleanAssistantText(repairedPage.text).lines()
                    .filter { normalizeForSearch(it.trim()) !in furniture }
                    .joinToString("\n")
            }
            val cleanSentences = splitSentences(pageText)
                .filter { !isGarbledAssistantSentence(it) }
            cleanedBuilt += AssistantPageText(
                page.pageIndex,
                if (cleanSentences.isNotEmpty()) {
                    cleanSentences.joinToString("\n")
                } else {
                    cleanAssistantText(pageText)
                },
                page.source
            )
            for (sentence in splitSentences(pageText)) {
                if (sentence.length >= 3 && sentence.any { it.isLetter() } &&
                    !isGarbledAssistantSentence(sentence)
                ) {
                    built += Passage(page.pageIndex, sentence, order++)
                }
            }
        }
        cleanedPages = cleanedBuilt
        passages = built
        // Precompute once, linearly: frequencies, term sets and an
        // inverted index. Queries then score only passages containing a
        // query term instead of re-tokenising/re-normalising the whole
        // document on every question (the old O(n) scan per query, on
        // top of index rebuilds, made large documents quadratic).
        passageTokens = passages.map { contentTokens(it.text) }
        passageTermFreq = passageTokens.map { it.groupingBy { t -> t }.eachCount() }
        passageTermSets = passageTermFreq.map { it.keys }
        val df = HashMap<String, Int>()
        val postingLists = HashMap<String, MutableList<Int>>()
        for ((position, terms) in passageTermSets.withIndex()) {
            for (t in terms) {
                df[t] = (df[t] ?: 0) + 1
                postingLists.getOrPut(t) { ArrayList() } += position
            }
        }
        docFreq = df
        postings = postingLists
        avgLen = if (passageTokens.isEmpty()) 0.0
        else passageTokens.sumOf { it.size }.toDouble() / passageTokens.size
        // Surface forms so quiz options show words as written in the
        // document (hamzas, ta marbuta, capitals), not normalised keys.
        val surfaceCounts = HashMap<String, HashMap<String, Int>>()
        val wordRegex = Regex("[\\p{L}\\p{N}]+")
        for (passage in passages) {
            for (m in wordRegex.findAll(passage.text)) {
                val key = stemToken(normalizeForSearch(m.value))
                if (key.length < 2) continue
                val perSurface = surfaceCounts.getOrPut(key) { HashMap() }
                perSurface[m.value] = (perSurface[m.value] ?: 0) + 1
            }
        }
        surfaceForms = surfaceCounts.mapValues { (_, perSurface) ->
            perSurface.maxByOrNull { it.value }!!.key
        }
    }

    fun idf(term: String): Double {
        val df = docFreq[term] ?: return 0.0
        val n = passages.size.toDouble()
        return max(0.0, ln(1.0 + (n - df + 0.5) / (df + 0.5)))
    }

    /** BM25 retrieval. Returns passages with score, best first. */
    fun retrieve(
        query: String,
        limit: Int = 5,
        pageRange: IntRange? = null
    ): List<Pair<Passage, Double>> {
        val terms = contentTokens(query).distinct()
        if (terms.isEmpty() || passages.isEmpty()) return emptyList()
        val k1 = 1.5
        val b = 0.75
        val candidatePositions = sortedSetOf<Int>()
        for (term in terms) postings[term]?.let { candidatePositions += it }
        val scored = ArrayList<Pair<Passage, Double>>()
        for (i in candidatePositions) {
            val passage = passages[i]
            if (pageRange != null && passage.pageIndex !in pageRange) continue
            val tokens = passageTokens[i]
            if (tokens.isEmpty()) continue
            val freq = passageTermFreq[i]
            var score = 0.0
            for (term in terms) {
                val tf = freq[term] ?: continue
                val denom = tf + k1 * (1 - b + b * tokens.size / max(1.0, avgLen))
                score += idf(term) * (tf * (k1 + 1)) / denom
            }
            // Exact phrase bonus (adjacent content terms) helps names.
            if (terms.size > 1 && containsPhrase(tokens, terms)) score *= 1.5
            if (score > 0.0) scored += passage to score
        }
        return scored.sortedByDescending { it.second }.take(limit)
    }

    private fun containsPhrase(tokens: List<String>, phrase: List<String>): Boolean {
        if (phrase.size > tokens.size) return false
        outer@ for (start in 0..tokens.size - phrase.size) {
            for (j in phrase.indices) {
                if (tokens[start + j] != phrase[j]) continue@outer
            }
            return true
        }
        return false
    }

    /** Most informative terms of a passage set (for quiz/compare). */
    fun keyTerms(from: List<Passage>, limit: Int = 12): List<String> {
        val scores = HashMap<String, Double>()
        for (p in from) {
            for (t in termSetOf(p)) {
                if (t.length >= 3 && t.any { it.isLetter() }) {
                    scores[t] = (scores[t] ?: 0.0) + idf(t) + 0.1
                }
            }
        }
        return scores.entries.sortedByDescending { it.value }
            .take(limit).map { it.key }
    }
}

private val ARABIC_COMMON = setOf(
    "في", "من", "الى", "إلى", "على", "عن", "ان", "أن", "ما", "لا",
    "هو", "هي", "هذا", "هذه", "التي", "الذي", "مع", "بعد", "قبل",
    "عند", "بين", "كل", "اي", "أي", "كان", "يكون", "يتم", "تم",
    "لدى", "لدي", "غير", "ذو", "ذات", "نحو", "حتى", "ثم", "او", "أو",
    "اذا", "إذا", "كما", "لكن", "بل", "قد", "لقد", "لم", "لن", "هل"
)

/** Score how much a token list looks like logical-order Arabic. */
private fun arabicOrderScore(tokens: List<String>): Int {
    var score = 0
    for (t in tokens) {
        val w = t.trim('،', '.', '؛', ':', '؟', '?', '(', ')', '«', '»')
        if (w in ARABIC_COMMON) score += 3
        if (w.length > 3 && w.startsWith("ال")) score += 2
        if (w.endsWith("ة") || w.endsWith("ات")) score += 1
    }
    return score
}

/**
 * Some PDF producers store Arabic in visual order: each word's letters
 * reversed and the word sequence reversed. Detect that per line by
 * comparing common-word/article scores of the line as-is vs fully
 * reversed, and only then un-reverse it. Logical text scores higher
 * as-is and is left untouched.
 */
fun fixVisualOrderLine(line: String): String {
    val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.size < 3) return line
    val arabicCount = tokens.count { t -> t.any { it in '\u0600'..'\u06FF' } }
    if (arabicCount < tokens.size * 0.6) return line
    val reversed = tokens.reversed().map { t ->
        if (t.any { it in '\u0600'..'\u06FF' }) t.reversed() else t
    }
    return if (arabicOrderScore(reversed) > arabicOrderScore(tokens) + 2) {
        reversed.joinToString(" ")
    } else {
        line
    }
}

/**
 * Display cleaning for extracted PDF text: NFKC folds presentation
 * forms/ligatures, private-use/control/bidi marks and decorative
 * symbol runs are dropped, spaced punctuation is rejoined, and
 * visual-order Arabic lines are restored. Meaning-bearing symbols
 * (%, °, +, =, /, parentheses, quotes) are kept.
 */
fun cleanAssistantText(raw: String): String {
    // Protect science notation NFKC would mangle (x² -> x2).
    var protectedText = raw
    val superscripts = mapOf(
        '⁰' to "^0", '¹' to "^1", '²' to "^2", '³' to "^3", '⁴' to "^4",
        '⁵' to "^5", '⁶' to "^6", '⁷' to "^7", '⁸' to "^8", '⁹' to "^9",
        '⁻' to "^-", '₀' to "_0", '₁' to "_1", '₂' to "_2", '₃' to "_3",
        '₄' to "_4", '₅' to "_5", '₆' to "_6", '₇' to "_7", '₈' to "_8",
        '₉' to "_9"
    )
    for ((from, to) in superscripts) {
        protectedText = protectedText.replace(from.toString(), to)
    }
    protectedText = protectedText.replace(Regex("ـ{3,}"), " ____ ")
    val nfkc = Normalizer.normalize(protectedText, Normalizer.Form.NFKC)
    val out = StringBuilder(nfkc.length)
    for (ch in nfkc) {
        when {
            ch == '\n' || ch == '\t' -> out.append(ch)
            ch.code < 0x20 || ch.code in 0x7F..0x9F -> Unit
            ch.code in 0xE000..0xF8FF -> Unit // private use (font glyphs)
            isBidiOrInvisibleFormat(ch.code) -> Unit
            ch in "•▪▫◆◇■□●○★☆✦✧➤➢►◄▲▼�" -> out.append(' ')
            ch == 'ـ' -> Unit // tatweel stretching
            else -> out.append(ch)
        }
    }
    var s = out.toString()
    s = s.replace(Regex("([،؛؟!:])\\1+"), "$1")
    s = s.replace(Regex("\\s+([،؛؟.!:%°)\\]])"), "$1")
    s = s.replace(Regex("([(\\[«])\\s+"), "$1")
    s = s.replace(Regex("[ \\t]+"), " ")
    return s.lines().joinToString("\n") {
        fixLamAlefFragments(fixVisualOrderLine(it.trim()))
    }
        .replace(Regex("\n{3,}"), "\n\n").trim()
}


/** Quality verdict for one page's extracted text layer. */
data class AssistantTextQuality(
    val score: Double,
    val garbled: Boolean,
    val singleLetterRatio: Double,
    val replacementRatio: Double,
    val arabicRatio: Double
)

/**
 * Detects a broken PDF text layer: replacement/private-use glyphs,
 * Arabic letters spaced one-by-one, and fragment tokens with no
 * recognisable words. Such text must never be summarised or quoted;
 * OCR of the rendered page is the honest replacement. Short real
 * pages (a title, one line) stay usable: garbling needs several
 * independent signals, so tables/math with symbols are not rejected
 * on one metric alone.
 */
fun assessAssistantTextQuality(raw: String): AssistantTextQuality {
    val nonSpace = raw.count { !it.isWhitespace() }
    if (nonSpace == 0) {
        return AssistantTextQuality(0.0, false, 0.0, 0.0, 0.0)
    }
    val badGlyphs = raw.count {
        it == '�' || it.code in 0xE000..0xF8FF ||
            (it.code < 0x20 && it != '\n' && it != '\t')
    }
    val replacementRatio = badGlyphs.toDouble() / nonSpace
    val tokens = Regex("[\\p{L}\\p{N}]+").findAll(raw)
        .map { it.value }.toList()
    if (tokens.isEmpty()) {
        return AssistantTextQuality(
            0.0, replacementRatio > 0.02, 0.0, replacementRatio, 0.0
        )
    }
    val single = tokens.count { it.length == 1 && it[0].isLetter() }
    val singleRatio = single.toDouble() / tokens.size
    val avgLen = tokens.sumOf { it.length }.toDouble() / tokens.size
    val arabicTokens = tokens.count { t ->
        t.any { it in '\u0600'..'\u06FF' }
    }
    val arabicRatio = arabicTokens.toDouble() / tokens.size
    val commonHits = tokens.count {
        normalizeForSearch(it) in ARABIC_COMMON ||
            normalizeForSearch(it).let { n ->
                n.length > 3 && n.startsWith("ال")
            }
    }
    val commonRatio = commonHits.toDouble() / tokens.size
    var score = 1.0
    score -= replacementRatio * 6.0
    if (tokens.size >= 8) score -= max(0.0, singleRatio - 0.18) * 1.6
    if (tokens.size >= 8 && avgLen < 2.6) score -= (2.6 - avgLen) * 0.35
    // Joining spaced letters across word boundaries collapses a page
    // into giant pseudo-words; that is still garbled, not a repair.
    if (avgLen > 10.0) score -= minOf(0.7, (avgLen - 10.0) * 0.08)
    if (arabicRatio > 0.5 && tokens.size >= 12 && commonRatio < 0.03) {
        score -= 0.25
    }
    score = score.coerceIn(0.0, 1.0)
    val garbled = when {
        replacementRatio > 0.025 && tokens.size >= 5 -> true
        tokens.size >= 10 && singleRatio > 0.45 && avgLen < 2.5 -> true
        tokens.size >= 16 && singleRatio > 0.34 &&
            arabicRatio > 0.5 && commonRatio < 0.03 -> true
        avgLen > 24.0 -> true
        tokens.size >= 20 && score < 0.35 -> true
        else -> false
    }
    return AssistantTextQuality(
        score, garbled, singleRatio, replacementRatio, arabicRatio
    )
}

/** One sentence that is itself fragment garbage inside a mixed page. */
fun isGarbledAssistantSentence(sentence: String): Boolean {
    if (sentence.contains('�')) return true
    val tokens = Regex("[\\p{L}\\p{N}]+").findAll(sentence)
        .map { it.value }.toList()
    if (tokens.size < 4) return false
    val single = tokens.count { it.length == 1 && it[0].isLetter() }
    return single.toDouble() / tokens.size > 0.55
}

private fun joinSpacedArabicLetters(line: String): String {
    val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val out = ArrayList<String>()
    var run = StringBuilder()
    fun flush() {
        if (run.isNotEmpty()) {
            out += run.toString()
            run = StringBuilder()
        }
    }
    for (token in tokens) {
        val bare = token.trim('،', '.', '؛', ':', '؟', '(', ')')
        if (bare.length == 1 && bare[0] in '\u0600'..'\u06FF') {
            run.append(bare)
        } else {
            flush()
            out += token
        }
    }
    flush()
    return out.joinToString(" ")
}

private fun reverseArabicTokens(line: String): String =
    line.split(Regex("\\s+")).filter { it.isNotEmpty() }
        .joinToString(" ") { token ->
            if (token.any { it in '\u0600'..'\u06FF' }) {
                token.reversed()
            } else {
                token
            }
        }

/**
 * Best-effort Arabic encoding repair, accepted only when a candidate
 * is measurably more word-like than the original: joining spaced
 * single letters, un-reversing visual-order tokens/lines. If no
 * candidate passes the quality gate the cleaned original is returned
 * and the caller must treat the page as garbled (OCR), never quote it.
 */
fun repairAssistantArabicText(raw: String): String {
    val cleaned = cleanAssistantText(raw)
    val base = assessAssistantTextQuality(raw)
    if (!base.garbled && base.score > 0.72) return cleaned
    val candidates = listOf(
        cleaned,
        cleaned.lines().joinToString("\n") { joinSpacedArabicLetters(it) },
        cleaned.lines().joinToString("\n") { reverseArabicTokens(it) },
        cleaned.lines().joinToString("\n") {
            reverseArabicTokens(joinSpacedArabicLetters(it))
        },
        cleaned.lines().joinToString("\n") { line ->
            line.split(Regex("\\s+")).filter { it.isNotEmpty() }
                .reversed().joinToString(" ") { token ->
                    if (token.any { it in '\u0600'..'\u06FF' }) {
                        token.reversed()
                    } else {
                        token
                    }
                }
        }
    ).distinct()
    val best = candidates.maxByOrNull {
        assessAssistantTextQuality(it).score
    } ?: cleaned
    return if (assessAssistantTextQuality(best).score >
        assessAssistantTextQuality(cleaned).score + 0.05
    ) {
        best
    } else {
        cleaned
    }
}

/**
 * Repairs lam-alef/shadda fragmentation seen in real Arabic PDFs:
 * standalone "ال" is extracted "لا" (the article never stands alone),
 * "إىل/عىل" is "إلى/على", "األول" is "الأول", and a word split after
 * a misplaced shadda ("كّم ات") is rejoined.
 *
 * Deliberately narrow — a false repair corrupts correct text:
 * - a shadda word is joined to the next token ONLY for the
 *   misplaced-shadda fragment shape (letter+shadda+letter, e.g.
 *   "كّم") followed by a suffix fragment, or a long word ending in
 *   shadda followed by a single-letter fragment ("الشدّ ة").
 *   Complete words keep their space: "كلّ ما", "إنّ ما", "أيّ شيء",
 *   "مرّ بنا" are never merged.
 * - "ىل" is repaired only in the known prepositions إىل/عىل/لدىل,
 *   never in names like "إسماعىل".
 * - standalone "ال" becomes "لا" only before a verb-like word that
 *   is not a grammar noun ("ال تنوين" in a grammar lesson stays).
 */
fun fixLamAlefFragments(line: String): String {
    val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return line
    // Standalone function words / suffix fragments, diacritic-free.
    fun bare(token: String): String =
        token.filter { it.code !in 0x064B..0x0652 && it.code != 0x0670 }
            .trim('،', '.', '؛', ':', '؟', '!', '(', ')', '«', '»')
    val functionWords = setOf(
        "ما", "من", "في", "لا", "لم", "لن", "أن", "إن", "أو", "ثم",
        "قد", "هو", "هي", "ذا", "كل", "أي", "عند", "بعد", "قبل",
        "بين", "غير", "نحو", "لدى", "ذو", "ذات", "أم", "بل", "لكن"
    )
    val suffixFragments = setOf(
        "ات", "ون", "ين", "ان", "ة", "ها", "هم", "هن", "كم", "كن",
        "نا", "ني", "ي", "ا", "ت", "وا", "تم", "تن"
    )
    val grammarNouns = setOf(
        "تنوين", "تعريف", "تأنيث", "تذكير", "نفي", "نهي", "جزم",
        "نصب", "رفع", "جر", "نداء", "استفهام", "توكيد", "بدل"
    )
    fun isShaddaSplit(token: String, next: String): Boolean {
        if (bare(next) in functionWords) return false
        val misplacedShadda = token.length == 3 &&
            token[1].code == 0x0651 &&
            bare(next) in suffixFragments
        val longWordSingleFragment = token.last().code == 0x0651 &&
            bare(token).length >= 3 &&
            bare(next).length == 1 &&
            next.any { it in '\u0600'..'\u06FF' }
        return misplacedShadda || longWordSingleFragment
    }
    val out = ArrayList<String>()
    var i = 0
    while (i < tokens.size) {
        var token = tokens[i]
        while (i + 1 < tokens.size &&
            isShaddaSplit(token, tokens[i + 1])
        ) {
            // Extraction often puts the shadda before its letter
            // ("كّم"); restore letter+shadda order when joining.
            if (token.length == 3 && token[1].code == 0x0651) {
                token = "" + token[0] + token[2] + token[1]
            }
            token += tokens[i + 1]
            i++
        }
        val nextToken = tokens.getOrNull(i + 1)
        token = when {
            // Standalone extracted "ال" is "لا" only before a
            // verb-like word; "ال التعريف"/"ال تنوين" in a grammar
            // lesson stays untouched.
            token == "ال" && nextToken != null &&
                !nextToken.startsWith("ال") &&
                nextToken.length >= 3 &&
                nextToken.first() in "يتنأ" &&
                bare(nextToken) !in grammarNouns -> "لا"
            token.startsWith("األ") -> "الأ" + token.substring(3)
            token.startsWith("اإل") -> "الإ" + token.substring(3)
            token.startsWith("اال") && token.length > 3 ->
                "الا" + token.substring(3)
            token == "إىل" -> "إلى"
            token == "عىل" -> "على"
            token == "لدىل" -> "لدى"
            else -> token
        }
        out += token
        i++
    }
    return out.joinToString(" ")
}

/** True for lines that are only a page number / folio decoration. */
fun isFolioLine(line: String): Boolean {
    val t = line.trim().trim('-', '–', '—', '|', ' ')
    if (t.isEmpty()) return true
    if (t.all { it.isDigit() || it in '٠'..'٩' }) return true
    return Regex("^(صفحه|صفحة|page)\\s*\\d+$", RegexOption.IGNORE_CASE)
        .matches(normalizeForSearch(t))
}

internal fun splitSentences(text: String): List<String> {
    val cleaned = cleanAssistantText(text)
    if (cleaned.isEmpty()) return emptyList()
    // Join wrapped lines into paragraphs first: a line that does not
    // end a sentence continues on the next line, so answers quote
    // whole sentences instead of chopped line fragments.
    val paragraphs = ArrayList<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotBlank()) paragraphs += current.toString().trim()
        current.clear()
    }
    for (rawLine in cleaned.lines()) {
        val line = rawLine.trim()
            .removePrefix("- ").removePrefix("* ").trim()
        if (line.isEmpty() || isFolioLine(line)) {
            flush()
            continue
        }
        if (current.isEmpty()) {
            current.append(line)
        } else if (current.last() == '-') {
            current.deleteCharAt(current.length - 1).append(line)
        } else {
            current.append(' ').append(line)
        }
        if (line.last() in ".!؟?؛:") flush()
    }
    flush()
    val out = ArrayList<String>()
    for (paragraph in paragraphs) {
        val parts = paragraph.split(Regex("(?<=[.!؟?؛])\\s+"))
        for (part in parts) {
            val s = part.trim().removePrefix("- ").removePrefix("* ")
                .trim()
            if (s.isEmpty()) continue
            // Drop symbol-dominated fragments (table borders, rulers).
            val letters = s.count { it.isLetter() }
            val meaningful = s.count { it.isLetterOrDigit() }
            if (meaningful < 3 ||
                meaningful.toDouble() / s.length < 0.45
            ) continue
            if (s.length <= 600) {
                out += s
            } else {
                var rest = s
                while (rest.length > 600) {
                    var cut = rest.lastIndexOf('،', 600)
                    if (cut < 200) cut = rest.lastIndexOf(',', 600)
                    if (cut < 200) cut = 600
                    out += rest.substring(0, cut + 1).trim()
                    rest = rest.substring(cut + 1).trim()
                }
                if (rest.isNotEmpty()) out += rest
            }
        }
    }
    return out
}

// ---------------------------------------------------------------------
// Engine: intent routing + grounded composition
// ---------------------------------------------------------------------

object AssistantEngine {

    private fun noAnswer(arabic: Boolean, detail: String = ""): AssistantAnswer {
        val base = if (arabic) {
            "لا توجد إجابة عن هذا في نص المستند الحالي. " +
                "أجيب فقط مما ورد في الصفحات، ولا أختلق معلومات من خارجها."
        } else {
            "There is no answer to this in the current document's text. " +
                "I only answer from what the pages contain and do not invent information."
        }
        return AssistantAnswer(
            text = if (detail.isBlank()) base else "$base\n$detail",
            noAnswer = true
        )
    }

    private fun noText(arabic: Boolean): AssistantAnswer = AssistantAnswer(
        text = if (arabic) {
            "لم أجد نصاً صالحاً للقراءة في هذا المستند: طبقة النص مفقودة أو مشوّهة. " +
                "شغّل OCR المدمج من زرّه في هذا المساعد للصفحة أو النطاق، ثم أعد الطلب؛ لن ألخّص نصاً مشوّهاً."
        } else {
            "I found no valid readable text in this document: the text layer is missing or garbled. " +
                "Run the built-in OCR from its button in this assistant for the page or range, then retry; I will not summarise garbled text."
        },
        noAnswer = true
    )

    /**
     * Whole-token intent matching. Substring matching misrouted real
     * questions ("متى اختبار الكيمياء؟" became a quiz, "المشرحة"
     * contained "شرح"), so intents now match complete tokens after
     * stripping Arabic clitics (و/ف/ال/بال/لل) and normalisation.
     */
    private fun intentTokens(request: String): Set<String> {
        val out = HashSet<String>()
        for (token in tokenize(request)) {
            out += token
            var stem = token
            if (stem.length > 3 && (stem[0] == 'و' || stem[0] == 'ف')) {
                stem = stem.substring(1); out += stem
            }
            if (stem.startsWith("بال") && stem.length > 4) out += stem.substring(3)
            if (stem.startsWith("لل") && stem.length > 3) out += stem.substring(2)
            if (stem.startsWith("ال") && stem.length > 3) out += stem.substring(2)
        }
        return out
    }

    private fun Set<String>.hasAny(vararg words: String): Boolean =
        words.any { normalizeForSearch(it) in this }

    private fun Set<String>.hasStem(vararg stems: String): Boolean =
        stems.any { stem ->
            val n = normalizeForSearch(stem)
            any { it == n || it.startsWith(n) }
        }

    fun respond(index: DocumentIndex, request: String, arabic: Boolean): AssistantAnswer {
        val req = request.trim()
        if (req.isEmpty()) return noAnswer(arabic)
        if (!index.hasText) return noText(arabic)
        val tokens = intentTokens(req)
        val tokenCount = tokenize(req).size

        // Compare first: "اشرح الفرق بين X وY" is a comparison.
        if (tokens.hasAny("قارن", "مقارنة", "compare") ||
            (tokens.hasAny("الفرق", "فرق") && tokens.hasAny("بين"))
        ) {
            return compare(index, req, arabic)
        }
        // Page-range summary: "لخص صفحة 3" / "summarize pages 2-4"
        if (tokens.hasStem("لخص", "تلخيص", "ملخص", "اختصر", "summar")) {
            return summarizeRequest(index, req, arabic)
        }
        val extractVerb = tokens.hasAny(
            "استخرج", "اذكر", "اعرض", "اكتب", "هات", "extract", "list"
        ) || (tokens.hasAny("ما") && tokens.hasAny("هي", "هو"))
        when {
            extractVerb && tokens.hasAny(
                "أسماء", "اسماء", "أشخاص", "اشخاص", "names", "people"
            ) -> return extractNames(index, arabic)
            extractVerb && tokens.hasAny("تواريخ", "تاريخ", "مواعيد", "dates") ->
                return extractDates(index, arabic)
            extractVerb && tokens.hasAny(
                "أرقام", "ارقام", "قيم", "مبالغ", "numbers"
            ) -> return extractNumbers(index, arabic)
        }
        // Quiz only when generation is actually requested: a creation
        // verb, an explicit count, or a bare short request. A question
        // *about* an exam ("متى اختبار الكيمياء؟") is answered, not
        // turned into a quiz.
        val quizNoun = tokens.hasStem("أسئلة", "اختبار", "امتحان", "quiz", "question")
        val createVerb = tokens.hasAny(
            "أنشئ", "انشئ", "اصنع", "اعمل", "كوّن", "كون", "ضع", "اكتب",
            "create", "make", "generate", "give"
        )
        val questionWord = tokens.hasAny(
            "متى", "ما", "هل", "أين", "اين", "كيف", "لماذا", "من", "كم",
            "when", "what", "where", "how", "why", "who"
        )
        if (quizNoun && (createVerb || parseCount(req) != null ||
                (tokenCount <= 3 && !questionWord))
        ) {
            return quiz(index, parseCount(req) ?: 5, arabic)
        }
        if (tokens.hasAny(
                "اشرح", "شرح", "وضح", "فسّر", "فسر", "المقصود", "مقصود",
                "معنى", "explain"
            )
        ) {
            return explain(index, req, arabic)
        }
        return answerQuestion(index, req, arabic)
    }

    /** What page scope a summary request actually asked for. */
    internal sealed interface PageRequest {
        data object Whole : PageRequest
        data class Range(
            val range: IntRange,
            /** Requested end beyond the document, clamped to its end. */
            val clampedFrom: Int? = null
        ) : PageRequest
        /** Explicit page(s) that do not exist in this document. */
        data class Invalid(val requested: String) : PageRequest
    }

    internal fun parsePageRange(request: String, pageCount: Int): IntRange? =
        (parsePageRequest(request, pageCount) as? PageRequest.Range)?.range

    internal fun parsePageRequest(
        request: String,
        pageCount: Int
    ): PageRequest {
        if (pageCount <= 0) return PageRequest.Whole
        val norm = normalizeForSearch(request)
        // Explicit "pages A-B" (keyword adjacent to the numbers).
        val explicit = Regex(
            "(?:صفحات|صفحه|صفحة|pages?)\\s*(\\d+)\\s*(?:-|–|الى|to)\\s*(\\d+)"
        ).find(norm)
        if (explicit != null) {
            val a = explicit.groupValues[1].toIntOrNull()
                ?: return PageRequest.Whole
            val b = explicit.groupValues[2].toIntOrNull()
                ?: return PageRequest.Whole
            // Year-like numbers are never pages, keyword or not.
            if (a > 999 || b > 999) return PageRequest.Whole
            val lo = minOf(a, b)
            val hi = maxOf(a, b)
            if (lo !in 1..pageCount) {
                return PageRequest.Invalid("$lo–$hi")
            }
            return PageRequest.Range(
                (lo - 1)..(minOf(hi, pageCount) - 1),
                clampedFrom = if (hi > pageCount) hi else null
            )
        }
        // Bare "A-B" is a page range only if it fits the document
        // (so "لخص 2020-2024" summarises the document, not its last
        // page); a half-fitting range is an explicit error, never a
        // silent whole-document summary.
        val range = Regex("(\\d+)\\s*(?:-|–|الى|to)\\s*(\\d+)").find(norm)
        if (range != null) {
            val a = range.groupValues[1].toIntOrNull()
                ?: return PageRequest.Whole
            val b = range.groupValues[2].toIntOrNull()
                ?: return PageRequest.Whole
            if (a > 999 || b > 999) return PageRequest.Whole
            val lo = minOf(a, b)
            val hi = maxOf(a, b)
            return when {
                lo in 1..pageCount && hi <= pageCount ->
                    PageRequest.Range((lo - 1)..(hi - 1))
                lo in 1..pageCount ->
                    PageRequest.Range(
                        (lo - 1)..(pageCount - 1), clampedFrom = hi
                    )
                else -> PageRequest.Invalid("$lo–$hi")
            }
        }
        val single = Regex("(?:صفحه|صفحة|page)\\s*(\\d+)").find(norm)
            ?: return PageRequest.Whole
        val page = single.groupValues[1].toIntOrNull()
            ?: return PageRequest.Whole
        if (page > 999) return PageRequest.Whole
        if (page !in 1..pageCount) return PageRequest.Invalid("$page")
        return PageRequest.Range((page - 1)..(page - 1))
    }

    /**
     * Summary with an explicit page scope, checked against the real
     * document (not the partial index): a nonexistent page is an
     * error, a not-yet-indexed page says so, and neither silently
     * degrades into a whole-document summary.
     */
    fun summarizeRequest(
        index: DocumentIndex,
        request: String,
        arabic: Boolean
    ): AssistantAnswer {
        return when (val scope = parsePageRequest(request, index.totalPageCount)) {
            is PageRequest.Whole -> summarize(index, null, arabic)
            is PageRequest.Invalid -> AssistantAnswer(
                text = if (arabic) {
                    "لا توجد صفحة ${scope.requested} في هذا المستند؛ " +
                        "عدد صفحاته ${index.totalPageCount}."
                } else {
                    "There is no page ${scope.requested} in this document; " +
                        "it has ${index.totalPageCount} pages."
                },
                noAnswer = true
            )
            is PageRequest.Range -> {
                val failed = index.pages
                    .filter {
                        it.pageIndex in scope.range &&
                            it.source == AssistantPageSource.FAILED
                    }
                    .map { it.pageIndex }
                val missing = scope.range.filter {
                    it !in index.indexedPageIndices
                }
                val unusable = scope.range.filter {
                    it in index.unusablePageIndices &&
                        index.pages.any { page ->
                            page.pageIndex == it &&
                                page.source != AssistantPageSource.FAILED
                        }
                }
                if (missing.size + failed.size + unusable.size >=
                    scope.range.count()
                ) {
                    val pagesLabel = if (scope.range.first == scope.range.last) {
                        pageLabel(scope.range.first, arabic)
                    } else if (arabic) {
                        "الصفحات ${scope.range.first + 1}–${scope.range.last + 1}"
                    } else {
                        "pages ${scope.range.first + 1}–${scope.range.last + 1}"
                    }
                    AssistantAnswer(
                        text = if (unusable.isNotEmpty() &&
                            failed.isEmpty() && missing.isEmpty()
                        ) {
                            if (arabic) {
                                "طبقة نص $pagesLabel مفقودة أو مشوّهة " +
                                    "(رموز وحروف مفككة)، فلن ألخّصها. " +
                                    "شغّل OCR المدمج لهذه الصفحة/النطاق من زر OCR في المساعد، ثم أعد الطلب."
                            } else {
                                "The text layer of $pagesLabel is missing or garbled " +
                                    "(symbols and fragmented letters), so I will not summarise it. " +
                                    "Run the built-in OCR for this page/range from the OCR button in the assistant, then retry."
                            }
                        } else if (failed.isNotEmpty() && missing.isEmpty()) {
                            if (arabic) {
                                "تعذّر استخراج نص $pagesLabel " +
                                    "(خطأ استخراج، وليست بالضرورة ممسوحة). " +
                                    "أعد فتح المساعد للمحاولة مجدداً."
                            } else {
                                "Text extraction failed for $pagesLabel " +
                                    "(an extraction error, not necessarily " +
                                    "a scan). Reopen the assistant to retry."
                            }
                        } else if (arabic) {
                            "لم تُفهرس $pagesLabel بعد " +
                                "(فُهرست ${index.indexedPageCount} من " +
                                "${index.totalPageCount} صفحة). " +
                                "انتظر اكتمال الفهرسة ثم أعد الطلب."
                        } else {
                            "$pagesLabel not indexed yet " +
                                "(${index.indexedPageCount} of " +
                                "${index.totalPageCount} pages indexed). " +
                                "Wait for indexing to finish, then retry."
                        },
                        noAnswer = true
                    )
                } else {
                    val notes = ArrayList<String>()
                    if (scope.clampedFrom != null) {
                        notes += if (arabic) {
                            "تنبيه: طلبت حتى صفحة ${scope.clampedFrom} " +
                                "والمستند ${index.totalPageCount} صفحة، " +
                                "فلخّصت حتى نهايته."
                        } else {
                            "Note: you asked up to page ${scope.clampedFrom} " +
                                "but the document has ${index.totalPageCount} " +
                                "pages, so I summarised to its end."
                        }
                    }
                    if (failed.isNotEmpty()) {
                        notes += if (arabic) {
                            "تنبيه: تعذّر استخراج الصفحات " +
                                failed.joinToString("، ") { "${it + 1}" } +
                                " فهي غير مشمولة في هذا الملخص."
                        } else {
                            "Note: extraction failed for pages " +
                                failed.joinToString(", ") { "${it + 1}" } +
                                "; they are not included in this summary."
                        }
                    }
                    if (unusable.isNotEmpty()) {
                        notes += if (arabic) {
                            "تنبيه: طبقة نص الصفحات " +
                                unusable.joinToString("، ") { "${it + 1}" } +
                                " مفقودة أو مشوّهة فاستُبعدت من الملخص؛ شغّل OCR لها لتشملها."
                        } else {
                            "Note: pages " +
                                unusable.joinToString(", ") { "${it + 1}" } +
                                " have a missing/garbled text layer and were excluded; run OCR on them to include them."
                        }
                    }
                    if (missing.isNotEmpty()) {
                        notes += if (arabic) {
                            "تنبيه: لم تُفهرس بعد الصفحات " +
                                missing.joinToString("، ") { "${it + 1}" } +
                                " فهي غير مشمولة في هذا الملخص."
                        } else {
                            "Note: pages " +
                                missing.joinToString(", ") { "${it + 1}" } +
                                " are not indexed yet and are not included."
                        }
                    }
                    val answer = summarize(index, scope.range, arabic)
                    if (notes.isEmpty() || answer.noAnswer) {
                        answer
                    } else {
                        answer.copy(
                            text = answer.text + "\n\n" +
                                notes.joinToString("\n")
                        )
                    }
                }
            }
        }
    }

    /**
     * Requested quiz count: a number next to the quiz noun or creation
     * verb only, so a year in the topic ("أسئلة عن عام 2026") is not
     * read as "20 questions".
     */
    internal fun parseCount(request: String): Int? {
        val norm = normalizeForSearch(request)
        val patterns = listOf(
            Regex("(\\d+)\\s*(?:اسيله|سوال|questions?)"),
            Regex(
                "(?:انشي|انشئ|اصنع|اعمل|كون|ضع|create|make|generate)\\s*(\\d+)"
            )
        )
        for (pattern in patterns) {
            val value = pattern.find(norm)?.groupValues?.get(1)
                ?.toIntOrNull() ?: continue
            if (value in 1..50) return value.coerceIn(1, 20)
        }
        // Normalised "سؤالين" (dual) is an explicit count of two.
        if (Regex("(?:^|\\s)سوالين(?:\\s|$)").containsMatchIn(norm)) return 2
        return null
    }

    /**
     * Grounding gate. A fixed BM25 score threshold rejects valid hits in
     * small documents (idf is tiny when there are few passages), so the
     * gate is query-term coverage in the top hit. One of two terms
     * matching is NOT enough ("عاصمة اليابان" must not quote a passage
     * about "عاصمة فرنسا"): a two-term query needs both terms, a
     * longer query needs at least two terms covering at least half.
     */
    internal fun isGrounded(
        hits: List<Pair<Passage, Double>>,
        query: String
    ): Boolean {
        if (hits.isEmpty()) return false
        val terms = contentTokens(query).distinct()
        if (terms.isEmpty()) return false
        val topTokens = contentTokens(hits.first().first.text).toSet()
        val covered = terms.count { it in topTokens }
        if (covered == 0) return false
        if (terms.size == 1) return covered == 1
        if (terms.size == 2) return covered == 2
        val coverage = covered.toDouble() / terms.size
        return covered >= 2 && coverage >= 0.5
    }

    /**
     * Passages worth quoting for [query]: each quoted passage must
     * itself cover the query (same bar as [isGrounded] per passage),
     * so weak one-word hits never ride along as misleading quotes.
     */
    internal fun groundedHits(
        index: DocumentIndex,
        hits: List<Pair<Passage, Double>>,
        query: String
    ): List<Pair<Passage, Double>> {
        val terms = contentTokens(query).distinct()
        if (terms.isEmpty()) return emptyList()
        return hits.filter { (passage, _) ->
            val topTokens = index.termSetOf(passage)
            val covered = terms.count { it in topTokens }
            when {
                terms.size == 1 -> covered == 1
                terms.size == 2 -> covered == 2
                else -> covered >= 2 &&
                    covered.toDouble() / terms.size >= 0.5
            }
        }
    }

    /**
     * Passages that may be sent to an optional generative provider:
     * only grounded retrieval hits, capped, never the whole document.
     * Empty means the local no-answer path must be used instead.
     */
    fun groundedContext(
        index: DocumentIndex,
        question: String,
        limit: Int = 6
    ): List<Passage> {
        val hits = index.retrieve(question, limit = 10)
        if (!isGrounded(hits, question)) return emptyList()
        // Generative routing is stricter: the rarest query term (the
        // key entity) must appear in the top passage, so a model is
        // never handed passages about a different entity to complete.
        val terms = contentTokens(question).distinct()
        val rarest = terms.maxByOrNull { index.idf(it) }
        if (rarest != null &&
            rarest !in index.termSetOf(hits.first().first)
        ) {
            return emptyList()
        }
        return groundedHits(index, hits, question)
            .take(limit).map { it.first }
    }

    /** Summary/quiz/extraction/compare stay local and deterministic. */
    fun isGenerativeCandidate(request: String): Boolean {
        val tokens = intentTokens(request)
        return !(
            tokens.hasStem("لخص", "تلخيص", "ملخص", "اختصر", "summar") ||
                tokens.hasAny("قارن", "مقارنة", "compare", "استخرج", "extract") ||
                tokens.hasStem("أسئلة", "اختبار", "امتحان", "quiz")
            )
    }

    // ---------------- Ask / explain ----------------

    /**
     * Coherent grounded composition: the strongest full sentence leads
     * as the direct answer, then distinct supporting sentences follow
     * in document order — never a pile of chopped, overlapping quotes.
     * Near-duplicates (token overlap > 0.8) are dropped.
     */
    internal fun composeGrounded(
        index: DocumentIndex,
        hits: List<Pair<Passage, Double>>,
        arabic: Boolean,
        leadAr: String,
        leadEn: String
    ): AssistantAnswer {
        val chosen = ArrayList<Pair<Passage, Double>>()
        for (hit in hits) {
            if (chosen.size >= 4) break
            val terms = index.termSetOf(hit.first)
            val duplicate = chosen.any { (other, _) ->
                val otherTerms = index.termSetOf(other)
                val union = (terms union otherTerms).size
                union > 0 &&
                    (terms intersect otherTerms).size.toDouble() / union > 0.8
            }
            if (!duplicate) chosen += hit
        }
        val lead = chosen.first().first
        val support = chosen.drop(1).map { it.first }.sortedBy { it.order }
        fun sentence(text: String): String {
            val t = text.trim()
            return if (t.isEmpty() || t.last() in ".!؟?") t else "$t."
        }
        val text = buildString {
            append(if (arabic) leadAr else leadEn)
            append("\n")
            append(sentence(lead.text))
            append(" [").append(pageLabel(lead.pageIndex, arabic)).append("]")
            if (support.isNotEmpty()) {
                append("\n\n")
                append(
                    if (arabic) "تفاصيل داعمة من المستند:"
                    else "Supporting detail from the document:"
                )
                for (p in support) {
                    append("\n• ").append(sentence(p.text))
                    append(" [").append(pageLabel(p.pageIndex, arabic))
                    append("]")
                }
            }
        }
        return AssistantAnswer(
            text = text,
            citations = chosen.map {
                AssistantCitation(it.first.pageIndex, it.first.text)
            }
        )
    }

    fun answerQuestion(
        index: DocumentIndex,
        question: String,
        arabic: Boolean
    ): AssistantAnswer {
        val hits = index.retrieve(question, limit = 8)
        if (!isGrounded(hits, question)) return noAnswer(arabic)
        val top = groundedHits(index, hits, question)
        if (top.isEmpty()) return noAnswer(arabic)
        return composeGrounded(
            index, top, arabic,
            "الإجابة من نص المستند:",
            "Answer from the document text:"
        )
    }

    fun explain(index: DocumentIndex, request: String, arabic: Boolean): AssistantAnswer {
        val topic = request
            .replace(Regex("(?i)اشرح|شرح|explain|وضح|ما المقصود ب?|ما معنى|معنى"), " ")
            .trim(' ', '؟', '?', ':', '：')
        val query = topic.ifBlank { request }
        val hits = index.retrieve(query, limit = 6)
        if (!isGrounded(hits, query)) return noAnswer(arabic)
        // Prefer definition-like sentences, then strongest passages.
        val definitionHints = listOf(
            "هو", "هي", "يعني", "يقصد", "تعريف", "عبارة عن", "is defined",
            "refers to", "means", "is a", "is an"
        )
        val ranked = groundedHits(index, hits, query)
            .sortedByDescending { (p, score) ->
            score + if (definitionHints.any {
                    normalizeForSearch(p.text).contains(normalizeForSearch(it))
                }
            ) 0.8 else 0.0
        }
        return composeGrounded(
            index, ranked, arabic,
            "شرح «$query» كما ورد في المستند:",
            "Explaining \"$query\" as stated in the document:"
        )
    }

    // ---------------- Summarise (extractive) ----------------

    fun summarize(
        index: DocumentIndex,
        pageRange: IntRange?,
        arabic: Boolean
    ): AssistantAnswer {
        val pool = index.passages.filter {
            pageRange == null || it.pageIndex in pageRange
        }
        if (pool.isEmpty()) {
            return noAnswer(
                arabic,
                if (arabic) "لا نص في الصفحات المطلوبة." else "No text in the requested pages."
            )
        }
        val target = when {
            pool.size <= 6 -> pool.size
            pageRange != null && pageRange.first == pageRange.last -> 5
            else -> 8
        }
        // Score: sum of idf of distinct terms, length-normalised, with a
        // small lead bias (introductions usually carry the thesis).
        val scored = pool.map { p ->
            val terms = index.termSetOf(p)
            val base = terms.sumOf { index.idf(it) } /
                max(1.0, ln(2.0 + terms.size))
            val lead = if (p.order < 5) 0.35 else 0.0
            p to (base + lead)
        }.sortedByDescending { it.second }
        // Diversify across pages, then present in document order.
        val chosen = ArrayList<Passage>()
        val perPage = HashMap<Int, Int>()
        for ((p, _) in scored) {
            if (chosen.size >= target) break
            val used = perPage[p.pageIndex] ?: 0
            if (used >= 2 && scored.size > target) continue
            chosen += p
            perPage[p.pageIndex] = used + 1
        }
        if (chosen.size < target) {
            for ((p, _) in scored) {
                if (chosen.size >= target) break
                if (p !in chosen) chosen += p
            }
        }
        val ordered = chosen.sortedBy { it.order }
        val scope = when {
            pageRange == null -> if (arabic) "المستند كاملاً" else "the whole document"
            pageRange.first == pageRange.last ->
                pageLabel(pageRange.first, arabic)
            else -> if (arabic) {
                "الصفحات ${pageRange.first + 1}–${pageRange.last + 1}"
            } else {
                "pages ${pageRange.first + 1}–${pageRange.last + 1}"
            }
        }
        val intro = if (arabic) {
            "ملخص استخلاصي من $scope (أهم الجمل كما وردت، بمراجعها):"
        } else {
            "Extractive summary of $scope (key sentences as written, with references):"
        }
        val body = ordered.joinToString("\n\n") { p ->
            "• ${p.text} [${pageLabel(p.pageIndex, arabic)}]"
        }
        return AssistantAnswer(
            text = "$intro\n$body",
            citations = ordered.map { AssistantCitation(it.pageIndex, it.text) }
        )
    }

    // ---------------- Extraction ----------------

    private data class Found(val value: String, val pages: MutableSet<Int>)

    private fun renderFound(
        titleAr: String,
        titleEn: String,
        found: List<Found>,
        arabic: Boolean,
        emptyAr: String,
        emptyEn: String
    ): AssistantAnswer {
        if (found.isEmpty()) {
            return AssistantAnswer(
                text = if (arabic) emptyAr else emptyEn, noAnswer = true
            )
        }
        val title = if (arabic) titleAr else titleEn
        val body = found.take(60).joinToString("\n") { f ->
            "• ${f.value} — " + f.pages.sorted()
                .joinToString("، ") { pageLabel(it, arabic) }
        }
        val more = if (found.size > 60) {
            if (arabic) "\n…و${found.size - 60} أخرى." else "\n…and ${found.size - 60} more."
        } else ""
        return AssistantAnswer(
            text = "$title (${found.size}):\n$body$more",
            citations = found.take(60).flatMap { f ->
                f.pages.sorted().map { AssistantCitation(it, f.value) }
            }.distinctBy { it.pageIndex }
        )
    }

    /** Real-calendar check; Hijri months allow 1..30 (29/30 varies). */
    internal fun isValidCalendarDate(
        day: Int,
        month: Int,
        year: Int,
        hijri: Boolean = false
    ): Boolean {
        if (month !in 1..12 || day < 1) return false
        if (hijri) return day <= 30 && year in 1..2000
        if (year !in 1000..2999) return false
        val leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
        val daysInMonth = when (month) {
            2 -> if (leap) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return day <= daysInMonth
    }

    fun extractDates(index: DocumentIndex, arabic: Boolean): AssistantAnswer {
        val gregorianAr = listOf(
            "يناير", "فبراير", "مارس", "ابريل", "أبريل", "مايو", "يونيو",
            "يوليو", "اغسطس", "أغسطس", "سبتمبر", "اكتوبر", "أكتوبر",
            "نوفمبر", "ديسمبر"
        )
        val hijriAr = listOf(
            "محرم", "صفر", "ربيع الاول", "ربيع الأول", "ربيع الثاني",
            "جمادى الاولى", "جمادى الأولى", "جمادى الثانية", "رجب",
            "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة"
        )
        val monthsEn = listOf(
            "January", "February", "March", "April", "May", "June", "July",
            "August", "September", "October", "November", "December"
        )
        fun monthNumber(name: String): Pair<Int, Boolean>? {
            val n = normalizeForSearch(name)
            // Canonical spellings only; hamza variants normalise onto
            // these (أبريل -> ابريل, أكتوبر -> اكتوبر, ...).
            val gregorianCanonical = listOf(
                "يناير", "فبراير", "مارس", "ابريل", "مايو", "يونيو",
                "يوليو", "اغسطس", "سبتمبر", "اكتوبر", "نوفمبر", "ديسمبر"
            )
            gregorianCanonical.forEachIndexed { i, m ->
                if (normalizeForSearch(m) == n) return (i + 1) to false
            }
            val hijriCanonical = listOf(
                "محرم", "صفر", "ربيع الاول", "ربيع الثاني", "جمادى الاولى",
                "جمادى الثانية", "رجب", "شعبان", "رمضان", "شوال",
                "ذو القعدة", "ذو الحجة"
            )
            hijriCanonical.forEachIndexed { i, m ->
                if (normalizeForSearch(m) == n) return (i + 1) to true
            }
            monthsEn.forEachIndexed { i, m ->
                if (m.equals(name, ignoreCase = true)) return (i + 1) to false
            }
            return null
        }
        val monthsArPattern = (gregorianAr + hijriAr).joinToString("|")
        val monthsEnPattern = monthsEn.joinToString("|")
        // Each pattern validates its captured day/month/year, so
        // 31/02/2026 or "31 أبريل 2026" are never extracted as dates.
        val patterns: List<Pair<Regex, (MatchResult) -> Boolean>> = listOf(
            Regex("(?<!\\d)(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{2,4})\\b") to { m ->
                val year = m.groupValues[3].toInt()
                isValidCalendarDate(
                    m.groupValues[1].toInt(), m.groupValues[2].toInt(),
                    if (year < 100) 2000 + year else year
                )
            },
            Regex("(?<!\\d)(\\d{4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,2})\\b") to { m ->
                isValidCalendarDate(
                    m.groupValues[3].toInt(), m.groupValues[2].toInt(),
                    m.groupValues[1].toInt()
                )
            },
            Regex(
                "(?<!\\d)(\\d{1,2})\\s+($monthsArPattern)\\s+(\\d{4})" +
                    "\\s*(?:هـ|م|هجري|ميلادي)?"
            ) to { m ->
                val month = monthNumber(m.groupValues[2])
                month != null && isValidCalendarDate(
                    m.groupValues[1].toInt(), month.first,
                    m.groupValues[3].toInt(), hijri = month.second
                )
            },
            Regex(
                "(?i)(?<![A-Za-z])($monthsEnPattern)\\s+(\\d{1,2}),?\\s+(\\d{4})\\b"
            ) to { m ->
                val month = monthNumber(m.groupValues[1])
                month != null && isValidCalendarDate(
                    m.groupValues[2].toInt(), month.first,
                    m.groupValues[3].toInt()
                )
            },
            Regex(
                "(?i)(?<!\\d)(\\d{1,2})\\s+($monthsEnPattern)\\s+(\\d{4})\\b"
            ) to { m ->
                val month = monthNumber(m.groupValues[2])
                month != null && isValidCalendarDate(
                    m.groupValues[1].toInt(), month.first,
                    m.groupValues[3].toInt()
                )
            },
            Regex("(?<!\\d)(\\d{4})\\s*(?:هـ|هجرية|ميلادية)\\b") to { m ->
                m.groupValues[1].toInt() in 1000..2999
            }
        )
        val map = LinkedHashMap<String, Found>()
        for (page in index.cleanedPages) {
            val text = normalizeDigits(page.text)
            for ((pattern, valid) in patterns) {
                for (m in pattern.findAll(text)) {
                    if (!valid(m)) continue
                    val v = m.value.trim()
                    map.getOrPut(normalizeForSearch(v)) { Found(v, mutableSetOf()) }
                        .pages += page.pageIndex
                }
            }
        }
        return renderFound(
            "التواريخ المستخرجة من النص", "Dates extracted from the text",
            map.values.toList(), arabic,
            "لم أجد تواريخ بصيغة واضحة في نص المستند.",
            "No clearly formatted dates were found in the document text."
        )
    }

    fun extractNumbers(index: DocumentIndex, arabic: Boolean): AssistantAnswer {
        val pattern = Regex(
            "(?<![\\p{L}\\d])\\d{1,3}(?:[,٬]\\d{3})+(?:\\.\\d+)?\\s*(?:%|٪|ريال|دولار|SAR|USD)?" +
                "|(?<![\\p{L}\\d])\\d+(?:\\.\\d+)?\\s*(?:%|٪)" +
                "|(?<![\\p{L}\\d])\\d+(?:\\.\\d+)?\\s*(?:ريال|دولار|يورو|كيلو|كم|متر|سم|ملم|لتر|غرام|كغ|ساعة|دقيقة|يوم|شهر|سنة|طالب|طالبة|صفحة|SAR|USD|EUR|km|kg|cm|mm|ml)\\b" +
                "|(?<![\\p{L}\\d])\\d{4,}(?:\\.\\d+)?\\b"
        )
        val map = LinkedHashMap<String, Found>()
        for (page in index.cleanedPages) {
            val text = normalizeDigits(page.text)
            for (m in pattern.findAll(text)) {
                val v = m.value.trim()
                if (v.isBlank()) continue
                map.getOrPut(normalizeForSearch(v)) { Found(v, mutableSetOf()) }
                    .pages += page.pageIndex
            }
        }
        return renderFound(
            "الأرقام والقيم المستخرجة من النص", "Numbers and values extracted from the text",
            map.values.toList(), arabic,
            "لم أجد أرقاماً أو قيماً واضحة في نص المستند.",
            "No clear numbers or values were found in the document text."
        )
    }

    fun extractNames(index: DocumentIndex, arabic: Boolean): AssistantAnswer {
        val map = LinkedHashMap<String, Found>()
        fun add(value: String, page: Int) {
            val v = value.trim().trim('،', ',', '.', ':', '؛')
            if (v.length < 3) return
            map.getOrPut(normalizeForSearch(v)) { Found(v, mutableSetOf()) }
                .pages += page
        }
        val titlesAr = "الأستاذ|الاستاذ|الدكتور|الدكتورة|السيد|السيدة|الشيخ|المهندس|" +
            "المعلم|الطالب|الطالبة|الأمير|الملك|الوزير|المدير|البروفيسور"
        val arabicName = Regex(
            "(?:$titlesAr)\\s+([\\p{InArabic}]{2,}(?:\\s+[\\p{InArabic}]{2,}){0,5})"
        )
        // Capitalised Latin sequences (not sentence-initial single words).
        val latinName = Regex(
            "\\b([A-Z][a-z]+(?:\\s+(?:[A-Z][a-z]+|bin|ibn|al-\\w+)){1,3})\\b"
        )
        val stopStarts = setOf(
            "The", "This", "That", "Page", "Chapter", "Figure", "Table",
            "Section", "Introduction", "Conclusion"
        )
        // Words that end a name: verbs/particles a greedy capture would
        // otherwise swallow ("سلمان سليم حضر الاجتماع" -> "سلمان سليم").
        // Compared normalised, so hamza/ta-marbuta variants all match.
        val nameStopWords = setOf(
            "إن", "أن", "قال", "قالت", "في", "من", "إلى", "على", "عن",
            "مع", "بعد", "قبل", "عند", "لدى", "بين", "كان", "كانت",
            "يكون", "أصبح", "ليس", "ليست", "هو", "هي", "هذا", "هذه",
            "الذي", "التي", "ما", "لا", "لم", "لن", "قد", "تم", "ثم",
            "أو", "بل", "لكن", "حتي", "إذا", "لو", "عندما", "حيث",
            "كل", "أي", "غير", "نحو", "عبر", "ضمن", "خلال", "منذ",
            "حول", "ضد", "دون", "أمام", "خلف", "فوق", "تحت", "لديه",
            "عليه", "عليها", "إليه", "إليها", "فيه", "فيها", "منه",
            "منها", "به", "بها", "له", "لها", "أكد", "أوضح", "ذكر",
            "أشار", "وأضاف", "وقال", "وقالت", "حضر", "يعمل", "يدرس",
            "يسكن", "تولى", "عُيّن", "بدأ", "يبدأ", "زار", "استقبل",
            "التقى", "شارك", "حصل", "فاز", "نجح", "كتب", "ألف", "درّس"
        ).map { normalizeForSearch(it) }.toSet()
        val nameConnectors = setOf("بن", "ابن", "عبد", "آل", "أبو", "أم")
            .map { normalizeForSearch(it) }.toSet()
        for (page in index.cleanedPages) {
            for (m in arabicName.findAll(page.text)) {
                // Stop at stop-words, and at a definite-article noun
                // after at least two name words ("سلمان سليم الاجتماع"
                // -> "سلمان سليم") unless a connector precedes it
                // ("عبد الله", "آل سعود" stay whole).
                val captured = m.groupValues[1].split(Regex("\\s+"))
                val kept = ArrayList<String>()
                for (word in captured) {
                    val norm = normalizeForSearch(word)
                    if (norm in nameStopWords) break
                    if (kept.size >= 2 && norm.startsWith("ال") &&
                        normalizeForSearch(kept.last()) !in nameConnectors
                    ) break
                    kept += word
                    if (kept.size >= 5) break
                }
                var words: List<String> = kept
                // A trailing connector ("محمد بن") is not a name ending.
                while (words.isNotEmpty() &&
                    normalizeForSearch(words.last()) in nameConnectors
                ) {
                    words = words.dropLast(1)
                }
                if (words.isNotEmpty()) {
                    add(words.joinToString(" "), page.pageIndex)
                }
            }
            for (m in latinName.findAll(page.text)) {
                val v = m.groupValues[1]
                if (v.substringBefore(' ') in stopStarts) continue
                add(v, page.pageIndex)
            }
        }
        return renderFound(
            "أسماء مرشحة مستخرجة من النص (تحقق منها، الاستخراج آلي)",
            "Candidate names extracted from the text (automatic — please verify)",
            map.values.toList(), arabic,
            "لم أجد أسماء بصيغة واضحة (بعد لقب أو بحروف كبيرة) في نص المستند.",
            "No clearly formatted names (after a title or capitalised) were found."
        )
    }

    // ---------------- Quiz ----------------

    fun quiz(index: DocumentIndex, count: Int, arabic: Boolean): AssistantAnswer {
        val wanted = count.coerceIn(1, 20)
        // Relax the passage-length bar until enough material exists:
        // a short document must still yield its questions.
        var pool = index.passages.filter { index.tokensOf(it).size >= 6 }
        if (pool.size < wanted) {
            pool = index.passages.filter { index.tokensOf(it).size >= 4 }
        }
        if (pool.isEmpty()) {
            pool = index.passages.filter { index.termSetOf(it).isNotEmpty() }
        }
        if (pool.isEmpty()) return noAnswer(arabic)
        val allTerms = index.keyTerms(index.passages, limit = 80)
        val ranked = pool.sortedByDescending { passage ->
            index.termSetOf(passage).sumOf { index.idf(it) }
        }
        // Candidate (passage, answer term) pairs in rounds: every
        // passage's best term first (page-diverse), then second-best,
        // and so on — so few passages can still produce the requested
        // number of distinct questions instead of silently fewer.
        val termsByPassage = ranked.map { passage ->
            passage to index.termSetOf(passage)
                .filter { it.length >= 3 && it.any { c -> c.isLetter() } }
                .sortedByDescending { index.idf(it) }
        }.filter { it.second.isNotEmpty() }
        if (termsByPassage.isEmpty()) return noAnswer(arabic)
        val maxRounds = termsByPassage.maxOf { it.second.size }
        val candidates = ArrayList<Pair<Passage, String>>()
        val usedTerms = HashSet<String>()
        for (round in 0 until maxRounds) {
            // Within a round prefer passages on pages not used yet.
            val roundCandidates = termsByPassage
                .filter { round < it.second.size }
                .map { it.first to it.second[round] }
                .sortedBy { (passage, _) ->
                    candidates.count { it.first.pageIndex == passage.pageIndex }
                }
            for (candidate in roundCandidates) {
                if (usedTerms.add(candidate.second)) candidates += candidate
            }
        }
        val questions = StringBuilder()
        val answers = StringBuilder()
        val citations = ArrayList<AssistantCitation>()
        var produced = 0
        for ((passage, answerTerm) in candidates) {
            if (produced >= wanted) break
            val blanked = blankTerm(passage.text, answerTerm)
            if (!blanked.contains("＿＿＿＿")) continue
            val passageTerms = index.termSetOf(passage)
            var distractors = allTerms
                .filter { it != answerTerm && it !in passageTerms }
                .distinctBy { index.surfaceForm(it) }
                .take(3)
            if (distractors.isEmpty()) {
                // Tiny document: borrow other terms from the same
                // passage as distractors rather than producing no
                // question at all.
                distractors = allTerms
                    .filter { it != answerTerm }
                    .distinctBy { index.surfaceForm(it) }
                    .take(3)
            }
            // Options in surface form as written, not normalised keys
            // (which distort hamzas/ta-marbuta/capitalisation).
            val answerSurface = index.surfaceForm(answerTerm)
            val optionSurfaces = (distractors.map { index.surfaceForm(it) } +
                answerSurface).distinct()
            if (optionSurfaces.size < 2) continue
            val options = optionSurfaces
                .sortedBy { (it.hashCode() + produced * 31) % 97 }
            val letters = listOf("أ", "ب", "ج", "د")
            val lettersEn = listOf("A", "B", "C", "D")
            produced++
            questions.append(
                if (arabic) {
                    "\n$produced. أكمل: $blanked [${pageLabel(passage.pageIndex, true)}]\n"
                } else {
                    "\n$produced. Complete: $blanked [${pageLabel(passage.pageIndex, false)}]\n"
                }
            )
            options.forEachIndexed { j, option ->
                questions.append(
                    "   ${if (arabic) letters[j] else lettersEn[j]}) $option\n"
                )
            }
            val correctIdx = options.indexOf(answerSurface)
            answers.append(
                if (arabic) "$produced: ${letters[correctIdx]} ($answerSurface)  "
                else "$produced: ${lettersEn[correctIdx]} ($answerSurface)  "
            )
            citations += AssistantCitation(passage.pageIndex, passage.text)
        }
        if (produced == 0) return noAnswer(arabic)
        val intro = if (arabic) {
            "أسئلة اختيار من متعدد مولّدة آلياً من جمل المستند نفسه:"
        } else {
            "Multiple-choice questions generated automatically from the document's own sentences:"
        }
        // Honest shortfall: never silently deliver fewer than asked.
        val shortfall = if (produced < wanted) {
            if (arabic) {
                "\n(طلبت $wanted أسئلة، لكن نص المستند لا يكفي إلا لـ$produced سؤالاً مميزاً.)"
            } else {
                "\n(You asked for $wanted questions, but the document text only supports $produced distinct ones.)"
            }
        } else {
            ""
        }
        val keyLabel = if (arabic) "مفتاح الإجابات:" else "Answer key:"
        return AssistantAnswer(
            text = "$intro$shortfall\n$questions\n$keyLabel $answers",
            citations = citations
        )
    }

    private fun blankTerm(sentence: String, normalizedTerm: String): String {
        // Blank the first surface word whose normalised form matches.
        val wordRegex = Regex("[\\p{L}\\p{N}]+")
        val match = wordRegex.findAll(sentence)
            .firstOrNull {
                stemToken(normalizeForSearch(it.value)) == normalizedTerm
            }
            ?: return sentence
        return sentence.replaceRange(match.range, "＿＿＿＿")
    }

    // ---------------- Compare ----------------

    fun compare(index: DocumentIndex, request: String, arabic: Boolean): AssistantAnswer {
        val cleaned = request
            .replace(
                Regex("(?i)قارن بين|قارن|مقارنة بين|مقارنة|compare|الفرق بين"),
                " "
            ).trim(' ', '؟', '?', ':')
        val parts = bestCompareParts(index, cleaned)
        if (parts.size < 2) {
            return AssistantAnswer(
                text = if (arabic) {
                    "اكتب المقارنة بصيغة: قارن بين (الأول) و(الثاني)."
                } else {
                    "Write it as: compare (first) and (second)."
                },
                noAnswer = true
            )
        }
        val a = parts[0]
        val b = parts[1]
        val rawA = index.retrieve(a, limit = 3)
        val rawB = index.retrieve(b, limit = 3)
        val hitsA = groundedHits(index, rawA, a)
        val hitsB = groundedHits(index, rawB, b)
        if (!isGrounded(rawA, a) || !isGrounded(rawB, b) ||
            hitsA.isEmpty() || hitsB.isEmpty()
        ) {
            val missing = if (!isGrounded(rawA, a)) a else b
            return noAnswer(
                arabic,
                if (arabic) "لم أجد «$missing» في نص المستند للمقارنة."
                else "\"$missing\" was not found in the document text to compare."
            )
        }
        val termsA = index.keyTerms(hitsA.map { it.first }, 10).toSet()
        val termsB = index.keyTerms(hitsB.map { it.first }, 10).toSet()
        // Concept lists in original spelling, not normalised keys.
        val shared = (termsA intersect termsB).take(8)
            .map { index.surfaceForm(it) }
        val onlyA = (termsA - termsB).take(8).map { index.surfaceForm(it) }
        val onlyB = (termsB - termsA).take(8).map { index.surfaceForm(it) }
        fun block(title: String, hits: List<Pair<Passage, Double>>): String =
            title + "\n" + hits.joinToString("\n") { (p, _) ->
                "• ${p.text} [${pageLabel(p.pageIndex, arabic)}]"
            }
        val text = buildString {
            append(
                if (arabic) "مقارنة من نص المستند بين «$a» و«$b»:\n\n"
                else "Comparison from the document text between \"$a\" and \"$b\":\n\n"
            )
            append(block(if (arabic) "— $a:" else "— $a:", hitsA))
            append("\n\n")
            append(block(if (arabic) "— $b:" else "— $b:", hitsB))
            append("\n\n")
            append(
                if (arabic) {
                    "مفاهيم مشتركة في المقاطع: ${shared.joinToString("، ").ifBlank { "لا شيء واضح" }}\n" +
                        "يتميز به «$a»: ${onlyA.joinToString("، ").ifBlank { "—" }}\n" +
                        "يتميز به «$b»: ${onlyB.joinToString("، ").ifBlank { "—" }}"
                } else {
                    "Shared concepts in the passages: ${shared.joinToString(", ").ifBlank { "none clear" }}\n" +
                        "Distinct to \"$a\": ${onlyA.joinToString(", ").ifBlank { "—" }}\n" +
                        "Distinct to \"$b\": ${onlyB.joinToString(", ").ifBlank { "—" }}"
                }
            )
        }
        return AssistantAnswer(
            text = text,
            citations = (hitsA + hitsB).map {
                AssistantCitation(it.first.pageIndex, it.first.text)
            }
        )
    }

    /**
     * Candidate splits for "X و Y", "X والY" / "X وعلي" (attached waw,
     * the common Arabic form), "X and Y", "X vs Y". Attached waw is
     * ambiguous ("حب الوطن والمواطن"), so every candidate is scored by
     * how well both sides actually retrieve from the document and the
     * best-balanced split wins; separator strength breaks ties.
     */
    internal fun compareCandidates(cleaned: String): List<Pair<String, String>> {
        val separators = listOf(
            Regex("\\s+و\\s+") to 3,
            Regex("\\s+(?:and|vs\\.?|مقابل)\\s+", RegexOption.IGNORE_CASE) to 3,
            Regex("\\s+و(?=ال[\\p{L}])") to 2,
            Regex("\\s+و(?=[\\p{L}]{2,})") to 1
        )
        val found = LinkedHashMap<Pair<String, String>, Int>()
        for ((separator, strength) in separators) {
            for (match in separator.findAll(cleaned)) {
                val left = cleaned.substring(0, match.range.first)
                    .trim(' ', '،', ',', '؟', '?', ':')
                val right = cleaned.substring(match.range.last + 1)
                    .trim(' ', '،', ',', '؟', '?', ':')
                if (left.isBlank() || right.isBlank()) continue
                val pair = left to right
                if ((found[pair] ?: 0) < strength) found[pair] = strength
            }
        }
        return found.entries
            .sortedByDescending { it.value }
            .map { it.key }
    }

    internal fun splitCompareParts(cleaned: String): List<String> {
        val first = compareCandidates(cleaned).firstOrNull()
            ?: return listOf(cleaned).filter { it.isNotBlank() }
        return listOf(first.first, first.second)
    }

    private fun bestCompareParts(
        index: DocumentIndex,
        cleaned: String
    ): List<String> {
        val candidates = compareCandidates(cleaned)
        if (candidates.isEmpty()) {
            return listOf(cleaned).filter { it.isNotBlank() }
        }
        fun coverage(side: String): Double {
            val terms = contentTokens(side).distinct()
            if (terms.isEmpty()) return 0.0
            val hits = index.retrieve(side, limit = 1)
            if (hits.isEmpty()) return 0.0
            val top = index.termSetOf(hits.first().first)
            return terms.count { it in top }.toDouble() / terms.size
        }
        val best = candidates.withIndex().maxByOrNull { (order, pair) ->
            val a = coverage(pair.first)
            val b = coverage(pair.second)
            // Balanced grounding first; earlier (stronger) separator
            // wins ties via the small order penalty.
            minOf(a, b) * 2.0 + a + b - order * 0.01
        }!!.value
        return listOf(best.first, best.second)
    }

    internal fun pageLabel(pageIndex: Int, arabic: Boolean): String =
        if (arabic) "صفحة ${pageIndex + 1}" else "p. ${pageIndex + 1}"

    private fun normalizeDigits(text: String): String {
        val out = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch in '٠'..'٩' -> out.append('0' + (ch - '٠'))
                ch in '۰'..'۹' -> out.append('0' + (ch - '۰'))
                else -> out.append(ch)
            }
        }
        return out.toString()
    }
}

// ---------------------------------------------------------------------
// Glyphs -> reading-order text (compact geometric reconstruction)
// ---------------------------------------------------------------------

data class AssistantGlyph(
    val unicode: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/**
 * Reconstructs page text from PDFium glyphs: group into lines by vertical
 * overlap, order lines top-first (PDF origin is bottom-left), detect the
 * dominant direction per line and reverse Arabic runs into logical order.
 * Geometric heuristic (single column), same approach as the converter.
 */
fun glyphsToAssistantText(glyphs: List<AssistantGlyph>): String {
    val usable = glyphs.filter {
        it.unicode in 1..0x10FFFF && it.unicode !in 0xD800..0xDFFF &&
            (it.unicode >= 0x20 || it.unicode == '\n'.code) &&
            !isBidiOrInvisibleFormat(it.unicode)
    }
    if (usable.isEmpty()) return ""
    fun isArabic(cp: Int): Boolean =
        (cp in 0x0600..0x06FF || cp in 0xFB50..0xFDFF || cp in 0xFE70..0xFEFF) &&
            Character.isLetter(cp)
    fun isLatin(cp: Int): Boolean =
        cp in 0x41..0x5A || cp in 0x61..0x7A || cp in 0xC0..0x24F

    val lines = ArrayList<MutableList<AssistantGlyph>>()
    val bands = ArrayList<FloatArray>() // minY, maxY
    for (g in usable.filter { it.unicode != '\n'.code }
        .sortedByDescending { (it.top + it.bottom) / 2f }) {
        val minY = minOf(g.top, g.bottom)
        val maxY = maxOf(g.top, g.bottom)
        var placed = false
        for (i in lines.indices) {
            val overlap = minOf(maxY, bands[i][1]) - maxOf(minY, bands[i][0])
            val bandH = bands[i][1] - bands[i][0]
            val h = maxY - minY
            val joins = if (h > 0f && bandH > 0f) {
                overlap >= 0.5f * minOf(h, bandH)
            } else {
                (minY + maxY) / 2f in bands[i][0]..bands[i][1]
            }
            if (joins) {
                lines[i] += g
                bands[i][0] = minOf(bands[i][0], minY)
                bands[i][1] = maxOf(bands[i][1], maxY)
                placed = true
                break
            }
        }
        if (!placed) {
            lines += arrayListOf(g)
            bands += floatArrayOf(minY, maxY)
        }
    }
    return lines.indices.sortedByDescending { bands[it][1] }
        .joinToString("\n") { li ->
            val line = lines[li]
            val rtl = line.count { isArabic(it.unicode) } >
                line.count { isLatin(it.unicode) }
            val visual = line.sortedBy { (it.left + it.right) / 2f }
            // Runs of Arabic / non-Arabic in visual order.
            val runs = ArrayList<MutableList<AssistantGlyph>>()
            for (g in visual) {
                val last = runs.lastOrNull()
                if (last != null &&
                    isArabic(last.first().unicode) == isArabic(g.unicode)
                ) last += g else runs += arrayListOf(g)
            }
            val ordered = (if (rtl) runs.reversed() else runs)
                .flatMap { run ->
                    if (isArabic(run.first().unicode)) run.reversed() else run
                }
            val avgH = line.filter { it.unicode != ' '.code }
                .map { maxOf(it.top, it.bottom) - minOf(it.top, it.bottom) }
                .filter { it > 0f }.average().takeIf { !it.isNaN() } ?: 0.0
            val out = StringBuilder()
            var prev: AssistantGlyph? = null
            for (g in ordered) {
                if (g.unicode == ' '.code) {
                    if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                    prev = g
                    continue
                }
                val p = prev
                if (p != null && p.unicode != ' '.code && avgH > 0.0) {
                    val gap = if (rtl) {
                        minOf(p.left, p.right) - maxOf(g.left, g.right)
                    } else {
                        minOf(g.left, g.right) - maxOf(p.left, p.right)
                    }
                    if (gap > 0.3 * avgH && out.isNotEmpty() && out.last() != ' ') {
                        out.append(' ')
                    }
                }
                out.appendCodePoint(g.unicode)
                prev = g
            }
            out.toString().trim()
        }.trim()
}
