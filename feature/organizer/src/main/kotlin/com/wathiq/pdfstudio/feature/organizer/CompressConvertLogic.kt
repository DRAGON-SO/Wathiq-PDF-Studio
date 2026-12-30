package com.wathiq.pdfstudio.feature.organizer

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure logic for PDF compression decisions and PDF-to-text reading
 * order, kept free of Android/Compose/PDFium so it is unit-testable
 * on the JVM. Nothing here reads or writes files: callers supply
 * measured values (image size, placement bounds, glyph boxes) and
 * act on the returned decisions.
 */

// ---------------------------------------------------------------------
// Compression
// ---------------------------------------------------------------------

/** Compression strength: images denser than [maxDpi] are downscaled. */
enum class CompressionLevel(val maxDpi: Int, val jpegQuality: Int) {
    LIGHT(maxDpi = 300, jpegQuality = 88),
    MEDIUM(maxDpi = 200, jpegQuality = 80),
    STRONG(maxDpi = 150, jpegQuality = 70)
}

/** Why an image is, or is not, going to be replaced. */
enum class ImageDecisionReason {
    /** Downscale/re-encode and replace the original image. */
    DOWNSCALED,

    /** Transparent images are never flattened to JPEG. */
    HAS_TRANSPARENCY,

    /** Too few raw bytes for recompression to be worth the risk. */
    TOO_SMALL,

    /** Effective DPI is already at or below the level's cap. */
    ALREADY_WITHIN_DPI,

    /** Rounding left the pixel size unchanged; nothing to gain. */
    NO_SIZE_REDUCTION,

    /** Estimated JPEG is not smaller than the stored original. */
    JPEG_NOT_SMALLER,

    /** Non-positive dimensions or placement bounds. */
    INVALID_INPUT
}

/**
 * Outcome of [decideImage]. When [shouldReplace] is false,
 * [targetWidth]/[targetHeight] equal the original pixel size, so a
 * caller that ignores the flag still keeps the original image.
 */
data class ImageDecision(
    val targetWidth: Int,
    val targetHeight: Int,
    val shouldReplace: Boolean,
    val reason: ImageDecisionReason
)

/** Images stored in fewer raw bytes than this are left alone. */
const val MIN_RAW_BYTES_TO_COMPRESS: Long = 32L * 1024L

/**
 * Decides whether one embedded image should be downscaled and
 * re-encoded as JPEG at [level].
 *
 * Effective DPI is computed from the width only:
 * `widthPx / (boundsWidthPoints / 72)`. A non-uniformly stretched
 * image is therefore judged by its horizontal density alone; the
 * height bounds are only sanity-checked. Downscaling uses one
 * uniform factor for both axes, preserving the aspect ratio, with
 * each target dimension at least 1 px.
 *
 * Skipped, in order: invalid input, transparent images, images
 * smaller than [MIN_RAW_BYTES_TO_COMPRESS] raw bytes, images already
 * at or below the DPI cap, and images whose estimated JPEG size
 * ([estimatedJpegBytes], when known and positive) is not strictly
 * smaller than [rawBytes] — replacing those would grow the file.
 */
fun decideImage(
    widthPx: Int,
    heightPx: Int,
    boundsWidthPoints: Double,
    boundsHeightPoints: Double,
    rawBytes: Long,
    hasTransparency: Boolean,
    level: CompressionLevel,
    estimatedJpegBytes: Long?
): ImageDecision {
    fun keep(reason: ImageDecisionReason) =
        ImageDecision(widthPx, heightPx, shouldReplace = false, reason = reason)

    if (widthPx <= 0 || heightPx <= 0 ||
        boundsWidthPoints <= 0.0 || boundsHeightPoints <= 0.0 ||
        boundsWidthPoints.isNaN() || boundsHeightPoints.isNaN()
    ) {
        return keep(ImageDecisionReason.INVALID_INPUT)
    }
    if (hasTransparency) return keep(ImageDecisionReason.HAS_TRANSPARENCY)
    if (rawBytes < MIN_RAW_BYTES_TO_COMPRESS) return keep(ImageDecisionReason.TOO_SMALL)

    val effectiveDpi = widthPx / (boundsWidthPoints / 72.0)
    if (effectiveDpi <= level.maxDpi) return keep(ImageDecisionReason.ALREADY_WITHIN_DPI)

    val scale = level.maxDpi / effectiveDpi
    val targetWidth = max(1, (widthPx * scale).roundToInt())
    val targetHeight = max(1, (heightPx * scale).roundToInt())
    if (targetWidth >= widthPx && targetHeight >= heightPx) {
        return keep(ImageDecisionReason.NO_SIZE_REDUCTION)
    }
    if (estimatedJpegBytes != null && estimatedJpegBytes > 0 &&
        estimatedJpegBytes >= rawBytes
    ) {
        return keep(ImageDecisionReason.JPEG_NOT_SMALLER)
    }
    return ImageDecision(
        targetWidth = targetWidth,
        targetHeight = targetHeight,
        shouldReplace = true,
        reason = ImageDecisionReason.DOWNSCALED
    )
}

/**
 * Human-readable byte size, binary units (1 KB = 1024 B), one decimal
 * place with a trailing ".0" trimmed. Digits are Western in both
 * languages, matching common Saudi tech UI. Negative sizes keep
 * their sign.
 */
fun formatBytes(bytes: Long, arabic: Boolean = false): String {
    val units = if (arabic) {
        arrayOf("بايت", "كيلوبايت", "ميغابايت", "غيغابايت", "تيرابايت")
    } else {
        arrayOf("B", "KB", "MB", "GB", "TB")
    }
    val sign = if (bytes < 0) "-" else ""
    var value = abs(bytes).toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    // Rounding can push e.g. 1023.99 KB to "1024.0 KB"; promote it.
    var rounded = (value * 10).roundToInt() / 10.0
    if (rounded >= 1024.0 && unit < units.lastIndex) {
        rounded = 1.0
        unit++
    }
    val number = if (unit == 0 || rounded == rounded.toInt().toDouble()) {
        rounded.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", rounded)
    }
    return "$sign$number ${units[unit]}"
}

/**
 * Percentage of [before] saved by shrinking to [after]. Honestly
 * signed: if [after] is larger, the result is negative — it is
 * never clamped to zero. Returns 0.0 when [before] is not positive
 * (the percentage is undefined there).
 */
fun savingPercent(before: Long, after: Long): Double {
    if (before <= 0L) return 0.0
    return (before - after).toDouble() * 100.0 / before.toDouble()
}

// ---------------------------------------------------------------------
// Page selection
// ---------------------------------------------------------------------

/**
 * Parses a 1-based page selection such as "3", "2-5", "1,3,5-7",
 * "all" or "الكل" against [pageCount], returning the sorted,
 * de-duplicated 0-based page indices. Arabic-Indic digits and the
 * Arabic comma "،" are accepted (range tokens reuse
 * [parsePageRange], so reversed bounds like "5-2" are normalized).
 * Returns null for empty/garbage text or any page outside
 * 1..[pageCount] — one bad token rejects the whole selection.
 */
fun parsePageSelection(text: String, pageCount: Int): List<Int>? {
    if (pageCount <= 0) return null
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val pages = sortedSetOf<Int>()
    for (rawToken in trimmed.split(',', '،', ';')) {
        val token = rawToken.trim()
        if (token.isEmpty()) return null
        if (token.equals("all", ignoreCase = true) || token == "الكل") {
            pages.addAll(0 until pageCount)
        } else {
            val range = parsePageRange(token, pageCount) ?: return null
            pages.addAll(range)
        }
    }
    return pages.toList()
}

// ---------------------------------------------------------------------
// Text reading order
// ---------------------------------------------------------------------

/**
 * One extracted glyph: its Unicode code point and its box in PDF
 * points (origin bottom-left, so [top] > [bottom] for normal text).
 * Swapped edges are tolerated by normalizing each interval.
 */
data class TextGlyph(
    val unicode: Int,
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double
) {
    val minX: Double get() = minOf(left, right)
    val maxX: Double get() = maxOf(left, right)
    val minY: Double get() = minOf(top, bottom)
    val maxY: Double get() = maxOf(top, bottom)
    val width: Double get() = maxX - minX
    val height: Double get() = maxY - minY
    val centerX: Double get() = (minX + maxX) / 2.0
    val centerY: Double get() = (minY + maxY) / 2.0
}

private enum class GlyphClass { ARABIC, LATIN, NEUTRAL }

private fun classify(unicode: Int): GlyphClass {
    val inArabicBlock = unicode in 0x0600..0x06FF ||
        unicode in 0xFB50..0xFDFF ||
        unicode in 0xFE70..0xFEFF
    if (inArabicBlock) {
        // Letters and combining marks (tashkeel) are Arabic; digits
        // (٠١٢…) and punctuation (؟ ،) stay neutral so numbers keep
        // their left-to-right order inside an Arabic line.
        val type = Character.getType(unicode)
        return if (Character.isLetter(unicode) ||
            type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt()
        ) GlyphClass.ARABIC else GlyphClass.NEUTRAL
    }
    val inLatinBlock = unicode in 0x0041..0x005A ||
        unicode in 0x0061..0x007A ||
        unicode in 0x00C0..0x024F
    return if (inLatinBlock && Character.isLetter(unicode)) {
        GlyphClass.LATIN
    } else {
        GlyphClass.NEUTRAL
    }
}

/** True for glyphs that carry no printable text and must be dropped. */
private fun isDropped(unicode: Int): Boolean = when {
    unicode == 0 -> true
    unicode < 0 || unicode > 0x10FFFF -> true
    unicode in 0xD800..0xDFFF -> true // lone surrogate, not a code point
    unicode == '\n'.code -> false // kept: explicit line break
    unicode < 0x20 || unicode in 0x7F..0x9F -> true // control chars
    unicode in 0x202A..0x202E || unicode in 0x2066..0x2069 ||
        unicode == 0x200E || unicode == 0x200F -> true // bidi controls
    else -> false
}

/**
 * Reconstructs reading-order text from positioned glyphs of one page.
 *
 * Glyphs are grouped into lines by vertical overlap (a glyph joins a
 * line when the overlap is at least half the smaller of its height
 * and the line band's height, which keeps tashkeel with its base
 * letters), lines are ordered by top
 * descending because the PDF origin is bottom-left, and each line's
 * dominant direction is detected by counting Arabic vs Latin
 * letters. Within a line, same-class runs are ordered right-to-left
 * for Arabic-dominant lines and left-to-right otherwise; Arabic runs
 * are reversed into logical order while Latin/neutral runs (words,
 * numbers) keep their internal left-to-right order. A space is
 * inserted where the horizontal gap between neighbouring glyphs
 * exceeds 0.3 × the line's average glyph height; existing space
 * glyphs are respected and never doubled. Lines join with "\n".
 * Glyphs with unicode 0 or control characters are ignored, except
 * "\n" glyphs with a real box, which force a line break (two in a
 * row produce a blank line).
 *
 * Limits, honestly: this is a geometric heuristic, not the Unicode
 * bidi algorithm. It assumes a single text column (side-by-side
 * columns on one band merge into one line), mixed-direction lines
 * are ordered by run position only, and visual-order presentation
 * forms (U+FB50–FDFF, U+FE70–FEFF) are emitted as-is — they are
 * not reshaped back to standard Arabic code points, and ligature
 * glyphs stay single code points. Callers needing canonical text
 * should normalize (e.g. NFKC) afterwards.
 */
fun glyphsToReadingOrderText(glyphs: List<TextGlyph>): String {
    val usable = glyphs.filter { !isDropped(it.unicode) }
    if (usable.isEmpty()) return ""

    // Explicit newline glyphs split the page into segments by height:
    // a glyph at or above a marker belongs before it. Degenerate
    // markers (zero-size box) have no knowable position and are
    // dropped rather than guessed.
    val markers = usable
        .filter { it.unicode == '\n'.code && (it.height > 0.0 || it.width > 0.0) }
        .sortedByDescending { it.centerY }
    val content = usable.filter { it.unicode != '\n'.code }
    if (markers.isEmpty()) return segmentToText(content)

    val segments = List(markers.size + 1) { ArrayList<TextGlyph>() }
    for (glyph in content) {
        val index = markers.count { marker ->
            glyph.centerY < marker.centerY - 0.3 * marker.height
        }
        segments[index].add(glyph)
    }
    return segments.joinToString("\n") { segmentToText(it) }
}

/** Lines of one segment (no explicit newline markers), top first. */
private fun segmentToText(glyphs: List<TextGlyph>): String {
    if (glyphs.isEmpty()) return ""
    val lines = ArrayList<MutableList<TextGlyph>>()
    val bands = ArrayList<DoubleArray>() // [minY, maxY] per line
    for (glyph in glyphs.sortedByDescending { it.centerY }) {
        var placed = false
        for (i in lines.indices) {
            val overlap = minOf(glyph.maxY, bands[i][1]) -
                maxOf(glyph.minY, bands[i][0])
            val bandHeight = bands[i][1] - bands[i][0]
            // Half of the smaller height: a tashkeel mark may seed
            // the line before its taller base letter arrives.
            val joins = if (glyph.height > 0.0 && bandHeight > 0.0) {
                overlap >= 0.5 * minOf(glyph.height, bandHeight)
            } else {
                glyph.centerY in bands[i][0]..bands[i][1]
            }
            if (joins) {
                lines[i].add(glyph)
                bands[i][0] = minOf(bands[i][0], glyph.minY)
                bands[i][1] = maxOf(bands[i][1], glyph.maxY)
                placed = true
                break
            }
        }
        if (!placed) {
            lines.add(arrayListOf(glyph))
            bands.add(doubleArrayOf(glyph.minY, glyph.maxY))
        }
    }
    return lines.indices
        .sortedByDescending { bands[it][1] } // top descending
        .joinToString("\n") { lineToText(lines[it]) }
}

/** One line's glyphs in logical (reading) order. */
private fun lineToText(line: List<TextGlyph>): String {
    val arabicCount = line.count { classify(it.unicode) == GlyphClass.ARABIC }
    val latinCount = line.count { classify(it.unicode) == GlyphClass.LATIN }
    val rtl = arabicCount > latinCount

    // Visual left-to-right runs of one class, then order the runs by
    // line direction and reverse Arabic runs into logical order.
    val visual = line.sortedBy { it.centerX }
    val runs = ArrayList<MutableList<TextGlyph>>()
    for (glyph in visual) {
        val last = runs.lastOrNull()
        if (last != null &&
            classify(last.first().unicode) == classify(glyph.unicode)
        ) {
            last.add(glyph)
        } else {
            runs.add(arrayListOf(glyph))
        }
    }
    val orderedRuns = if (rtl) runs.reversed() else runs
    val ordered = orderedRuns.flatMap { run ->
        if (classify(run.first().unicode) == GlyphClass.ARABIC) {
            run.reversed()
        } else {
            run
        }
    }.toMutableList()
    // A tashkeel mark shares its base letter's x, so reversing the
    // run puts the mark before the letter; swap it back behind the
    // letter it belongs to (repeat for stacked marks).
    fun isArabicMark(glyph: TextGlyph): Boolean {
        if (classify(glyph.unicode) != GlyphClass.ARABIC) return false
        val type = Character.getType(glyph.unicode)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt()
    }
    var swapped = true
    while (swapped) {
        swapped = false
        for (i in 0 until ordered.lastIndex) {
            val mark = ordered[i]
            val next = ordered[i + 1]
            if (isArabicMark(mark) &&
                classify(next.unicode) == GlyphClass.ARABIC &&
                !isArabicMark(next) &&
                abs(mark.centerX - next.centerX) <= max(mark.height, next.height)
            ) {
                ordered[i] = next
                ordered[i + 1] = mark
                swapped = true
            }
        }
    }

    val heights = line.filter { it.unicode != ' '.code && it.height > 0.0 }
        .map { it.height }
    val avgHeight = if (heights.isEmpty()) 0.0 else heights.average()

    val out = StringBuilder()
    var previous: TextGlyph? = null
    for (glyph in ordered) {
        if (glyph.unicode == ' '.code) {
            if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
            previous = glyph
            continue
        }
        val prev = previous
        if (prev != null && prev.unicode != ' '.code &&
            out.isNotEmpty() && out.last() != ' ' && avgHeight > 0.0
        ) {
            val gap = maxOf(glyph.minX - prev.maxX, prev.minX - glyph.maxX)
            if (gap > 0.3 * avgHeight) out.append(' ')
        }
        out.appendCodePoint(glyph.unicode)
        previous = glyph
    }
    return out.toString().trim()
}
