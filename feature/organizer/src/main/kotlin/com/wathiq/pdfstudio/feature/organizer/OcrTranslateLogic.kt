package com.wathiq.pdfstudio.feature.organizer

/**
 * Pure (Android-free) logic shared by the OCR and translate tools:
 * script detection, Arabic display shaping, text wrapping and grouping
 * OCR word boxes into reading-order lines.
 *
 * Nothing here touches storage, the network or the UI, so every function
 * is directly unit-testable on the JVM.
 */

/** One word recognised by OCR. Coordinates are image pixels, origin top-left. */
data class OcrWordBox(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float,
)

/** One assembled OCR line. Coordinates are image pixels, origin top-left. */
data class OcrLine(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * Returns (arabicRatio, latinRatio) over the letters in [text].
 * Digits, punctuation and whitespace are ignored; a text with no Arabic or
 * Latin letters returns (0.0, 0.0). The two ratios sum to 1.0 otherwise.
 */
fun detectScriptRatio(text: String): Pair<Double, Double> {
    var arabic = 0
    var latin = 0
    for (ch in text) {
        when {
            isArabicLetter(ch) -> arabic++
            isLatinLetter(ch) -> latin++
        }
    }
    val total = arabic + latin
    if (total == 0) return 0.0 to 0.0
    return arabic.toDouble() / total to latin.toDouble() / total
}

private fun isArabicLetter(ch: Char): Boolean {
    if (!ch.isLetter()) return false
    val c = ch.code
    return c in 0x0600..0x06FF || // Arabic
        c in 0x0750..0x077F || // Arabic Supplement
        c in 0x08A0..0x08FF || // Arabic Extended-A
        c in 0xFB50..0xFDFF || // Arabic Presentation Forms-A
        c in 0xFE70..0xFEFF // Arabic Presentation Forms-B
}

private fun isLatinLetter(ch: Char): Boolean {
    if (!ch.isLetter()) return false
    val c = ch.code
    return c in 0x0041..0x005A || c in 0x0061..0x007A || // A-Z a-z
        c in 0x00C0..0x024F // Latin-1 Supplement + Latin Extended-A/B
}

// ---------------------------------------------------------------------------
// Arabic shaping for display
// ---------------------------------------------------------------------------

private enum class Joining { DUAL, RIGHT, NON, TRANSPARENT }

/** Presentation Forms-B code points: isolated, final, initial, medial. */
private class Forms(val isolated: Int, val final: Int, val initial: Int, val medial: Int)

private fun dual(iso: Int) = Forms(iso, iso + 1, iso + 2, iso + 3)
private fun right(iso: Int) = Forms(iso, iso + 1, iso, iso + 1)

/**
 * Shaping table for the core Arabic letters (U+0621..U+064A plus U+0671).
 * Letters outside the table pass through unshaped but still take part in
 * joining/reordering as dual-joining letters.
 */
private val SHAPING_TABLE: Map<Char, Pair<Joining, Forms>> = mapOf(
    'ء' to (Joining.NON to Forms(0xFE80, 0xFE80, 0xFE80, 0xFE80)),
    'آ' to (Joining.RIGHT to right(0xFE81)),
    'أ' to (Joining.RIGHT to right(0xFE83)),
    'ؤ' to (Joining.RIGHT to right(0xFE85)),
    'إ' to (Joining.RIGHT to right(0xFE87)),
    'ئ' to (Joining.DUAL to dual(0xFE89)),
    'ا' to (Joining.RIGHT to right(0xFE8D)),
    'ب' to (Joining.DUAL to dual(0xFE8F)),
    'ة' to (Joining.RIGHT to right(0xFE93)),
    'ت' to (Joining.DUAL to dual(0xFE95)),
    'ث' to (Joining.DUAL to dual(0xFE99)),
    'ج' to (Joining.DUAL to dual(0xFE9D)),
    'ح' to (Joining.DUAL to dual(0xFEA1)),
    'خ' to (Joining.DUAL to dual(0xFEA5)),
    'د' to (Joining.RIGHT to right(0xFEA9)),
    'ذ' to (Joining.RIGHT to right(0xFEAB)),
    'ر' to (Joining.RIGHT to right(0xFEAD)),
    'ز' to (Joining.RIGHT to right(0xFEAF)),
    'س' to (Joining.DUAL to dual(0xFEB1)),
    'ش' to (Joining.DUAL to dual(0xFEB5)),
    'ص' to (Joining.DUAL to dual(0xFEB9)),
    'ض' to (Joining.DUAL to dual(0xFEBD)),
    'ط' to (Joining.DUAL to dual(0xFEC1)),
    'ظ' to (Joining.DUAL to dual(0xFEC5)),
    'ع' to (Joining.DUAL to dual(0xFEC9)),
    'غ' to (Joining.DUAL to dual(0xFECD)),
    'ف' to (Joining.DUAL to dual(0xFED1)),
    'ق' to (Joining.DUAL to dual(0xFED5)),
    'ك' to (Joining.DUAL to dual(0xFED9)),
    'ل' to (Joining.DUAL to dual(0xFEDD)),
    'م' to (Joining.DUAL to dual(0xFEE1)),
    'ن' to (Joining.DUAL to dual(0xFEE5)),
    'ه' to (Joining.DUAL to dual(0xFEE9)),
    'و' to (Joining.RIGHT to right(0xFEED)),
    'ى' to (Joining.RIGHT to right(0xFEEF)),
    'ي' to (Joining.DUAL to dual(0xFEF1)),
    'ٱ' to (Joining.RIGHT to right(0xFE8D)), // alef wasla shapes like alef
)

/** Lam-alef ligatures: isolated / final Presentation Forms-B code points. */
private val LAM_ALEF: Map<Char, Pair<Int, Int>> = mapOf(
    'آ' to (0xFEF5 to 0xFEF6),
    'أ' to (0xFEF7 to 0xFEF8),
    'إ' to (0xFEF9 to 0xFEFA),
    'ا' to (0xFEFB to 0xFEFC),
)

private const val TATWEEL = '\u0640'
private const val ZWJ = '\u200D'
private const val ZWNJ = '\u200C'

private fun joiningOf(ch: Char): Joining = when {
    ch == TATWEEL -> Joining.DUAL
    ch == ZWJ -> Joining.DUAL
    ch == ZWNJ -> Joining.NON
    // Harakat and other combining marks never break a join.
    ch.code in 0x064B..0x065F || ch.code == 0x0670 ||
        ch.code in 0x06D6..0x06ED -> Joining.TRANSPARENT
    else -> SHAPING_TABLE[ch]?.first
        ?: if (isArabicLetter(ch)) Joining.DUAL else Joining.NON
}

/**
 * Shapes one Arabic run (logical order) into Presentation Forms-B glyphs,
 * returned as units (glyph + its trailing combining marks) in logical order.
 */
private fun shapeArabicRun(run: String): List<String> {
    val units = mutableListOf<String>()
    var i = 0
    while (i < run.length) {
        val ch = run[i]
        if (joiningOf(ch) == Joining.TRANSPARENT) {
            // Stray mark with no base: keep it attached to the previous unit.
            if (units.isNotEmpty()) units[units.lastIndex] += ch else units += ch.toString()
            i++
            continue
        }
        if (ch == ZWJ || ch == ZWNJ) { // join controls are not drawn
            i++
            continue
        }

        // Nearest non-transparent neighbours decide the connections.
        var p = i - 1
        while (p >= 0 && joiningOf(run[p]) == Joining.TRANSPARENT) p--
        var n = i + 1
        while (n < run.length && joiningOf(run[n]) == Joining.TRANSPARENT) n++
        val prevJoining = if (p >= 0) joiningOf(run[p]) else Joining.NON
        val nextJoining = if (n < run.length) joiningOf(run[n]) else Joining.NON
        val self = joiningOf(ch)
        val connectsPrev = prevJoining == Joining.DUAL &&
            (self == Joining.DUAL || self == Joining.RIGHT)
        val connectsNext = self == Joining.DUAL &&
            (nextJoining == Joining.DUAL || nextJoining == Joining.RIGHT)

        // Lam-alef ligature (direct adjacency only).
        if (ch == 'ل' && i + 1 < run.length && LAM_ALEF.containsKey(run[i + 1])) {
            val (iso, fin) = LAM_ALEF.getValue(run[i + 1])
            units += (if (connectsPrev) fin else iso).toChar().toString()
            i += 2
            continue
        }

        val forms = SHAPING_TABLE[ch]?.second
        val glyph: Char = when {
            forms == null -> ch // tatweel, Arabic punctuation, unmapped letters
            connectsPrev && connectsNext -> forms.medial.toChar()
            connectsPrev -> forms.final.toChar()
            connectsNext -> forms.initial.toChar()
            else -> forms.isolated.toChar()
        }
        units += glyph.toString()
        i++
    }
    return units
}

private enum class RunKind { ARABIC, LTR, NEUTRAL }

private fun runKindOf(ch: Char): RunKind = when {
    isArabicLetter(ch) || ch == TATWEEL || ch == ZWJ || ch == ZWNJ ||
        joiningOf(ch) == Joining.TRANSPARENT -> RunKind.ARABIC
    // Latin letters and all digits (Western and Arabic-Indic) read LTR,
    // so numbers and Latin words stay readable inside Arabic text.
    isLatinLetter(ch) || ch.isDigit() -> RunKind.LTR
    else -> RunKind.NEUTRAL
}

private val MIRRORED: Map<Char, Char> = mapOf(
    '(' to ')', ')' to '(', '[' to ']', ']' to '[',
    '{' to '}', '}' to '{', '<' to '>', '>' to '<',
    '«' to '»', '»' to '«',
)

/**
 * Converts logical-order text into a visual-order string that a plain
 * left-to-right renderer (e.g. a PDF text draw without a shaping engine)
 * can draw correctly:
 *
 * - Arabic letters become Presentation Forms-B glyphs (initial/medial/
 *   final/isolated, with lam-alef ligatures) in right-to-left visual order.
 * - Latin words and numbers keep their internal left-to-right order and
 *   are placed at the correct visual position inside the Arabic text.
 * - Brackets are mirrored, as RTL rendering requires.
 *
 * Text without any Arabic letter is returned unchanged. This is a
 * single-paragraph conversion: split multi-line text on '\n' first.
 */
fun shapeArabicForDisplay(logical: String): String {
    if (logical.none { isArabicLetter(it) }) return logical

    // Split into runs; neutrals (spaces/punctuation) flanked by the same
    // kind join that run, so "Hello World" and "3.14" stay intact.
    val runs = mutableListOf<Pair<RunKind, StringBuilder>>()
    for (ch in logical) {
        val kind = runKindOf(ch)
        if (runs.isNotEmpty() && runs.last().first == kind) {
            runs.last().second.append(ch)
        } else {
            runs += kind to StringBuilder().append(ch)
        }
    }
    var i = 1
    while (i < runs.lastIndex) {
        if (runs[i].first == RunKind.NEUTRAL && runs[i - 1].first == runs[i + 1].first) {
            runs[i - 1].second.append(runs[i].second).append(runs[i + 1].second)
            runs.removeAt(i + 1)
            runs.removeAt(i)
        } else {
            i++
        }
    }

    // Visual order for an RTL paragraph: runs right-to-left, Arabic runs
    // internally reversed by shaped unit, LTR runs kept as they are.
    val out = StringBuilder()
    for ((kind, text) in runs.asReversed()) {
        when (kind) {
            RunKind.ARABIC -> shapeArabicRun(text.toString())
                .asReversed().forEach { out.append(it) }
            RunKind.LTR -> out.append(text)
            RunKind.NEUTRAL -> text.forEach { out.append(MIRRORED[it] ?: it) }
        }
    }
    return out.toString()
}

// ---------------------------------------------------------------------------
// Wrapping
// ---------------------------------------------------------------------------

/**
 * Greedy word wrap to lines of at most [maxChars] characters.
 * Existing line breaks are preserved as paragraph boundaries, runs of
 * whitespace collapse to single spaces, and a single word longer than
 * [maxChars] is hard-split. Blank text wraps to an empty list.
 */
fun wrapText(text: String, maxChars: Int): List<String> {
    val limit = maxChars.coerceAtLeast(1)
    val lines = mutableListOf<String>()
    for (paragraph in text.split('\n')) {
        val words = paragraph.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                lines += current.toString()
                current = StringBuilder()
            }
        }
        for (word in words) {
            var rest = word
            while (rest.length > limit) {
                flush()
                lines += rest.substring(0, limit)
                rest = rest.substring(limit)
            }
            when {
                current.isEmpty() -> current.append(rest)
                current.length + 1 + rest.length <= limit ->
                    current.append(' ').append(rest)
                else -> {
                    flush()
                    current.append(rest)
                }
            }
        }
        flush()
    }
    return lines
}

// ---------------------------------------------------------------------------
// OCR line grouping
// ---------------------------------------------------------------------------

/**
 * Groups OCR word boxes into lines in reading order.
 *
 * Words whose vertical spans overlap by at least half of the shorter span
 * belong to the same line. Lines are ordered top-to-bottom; inside a line,
 * words are ordered right-to-left when the line's text is mostly Arabic
 * and left-to-right otherwise. Blank words are dropped.
 */
fun groupOcrWords(words: List<OcrWordBox>): List<OcrLine> {
    val usable = words.filter { it.text.isNotBlank() }
    if (usable.isEmpty()) return emptyList()

    val sorted = usable.sortedWith(
        compareBy<OcrWordBox> { (it.top + it.bottom) / 2f }.thenBy { it.left }
    )

    val lines = mutableListOf<MutableList<OcrWordBox>>()
    for (word in sorted) {
        val wordHeight = (word.bottom - word.top).coerceAtLeast(1f)
        val target = lines.maxByOrNull { line ->
            val top = line.minOf { it.top }
            val bottom = line.maxOf { it.bottom }
            val overlap = minOf(word.bottom, bottom) - maxOf(word.top, top)
            val lineHeight = (bottom - top).coerceAtLeast(1f)
            overlap / minOf(wordHeight, lineHeight)
        }
        val bestRatio = if (target == null) 0f else {
            val top = target.minOf { it.top }
            val bottom = target.maxOf { it.bottom }
            val overlap = minOf(word.bottom, bottom) - maxOf(word.top, top)
            val lineHeight = (bottom - top).coerceAtLeast(1f)
            overlap / minOf(wordHeight, lineHeight)
        }
        if (target != null && bestRatio >= 0.5f) target += word
        else lines += mutableListOf(word)
    }

    return lines
        .map { lineWords ->
            val joined = lineWords.joinToString(" ") { it.text.trim() }
            val (arabicRatio, latinRatio) = detectScriptRatio(joined)
            val ordered = if (arabicRatio > latinRatio) {
                lineWords.sortedByDescending { it.left } // RTL reading order
            } else {
                lineWords.sortedBy { it.left }
            }
            OcrLine(
                text = ordered.joinToString(" ") { it.text.trim() },
                left = lineWords.minOf { it.left },
                top = lineWords.minOf { it.top },
                right = lineWords.maxOf { it.right },
                bottom = lineWords.maxOf { it.bottom },
            )
        }
        .sortedWith(compareBy<OcrLine> { it.top }.thenBy { it.left })
}
