package com.wathiq.pdfstudio.feature.organizer

import com.wathiq.pdfstudio.core.pdfium.PdfiumPagePlanItem

/**
 * Pure page-plan logic for the organizer, kept free of Android/Compose
 * so it is unit-testable on the JVM. A plan is the exact ordered list
 * of pages the output document will contain: merging, splitting,
 * extracting, reordering, deleting and rotating are all expressed by
 * editing this list, and the native build imports exactly these pages
 * in this order. Source documents are never modified.
 */
data class OrganizerPage(
    val key: Long,
    val sourceId: Long,
    val pageIndex: Int,
    val rotationDeltaQuarterTurns: Int = 0,
    val selected: Boolean = false
) {
    init {
        require(pageIndex >= 0)
        require(rotationDeltaQuarterTurns in 0..3)
    }

    fun toPlanItem(): PdfiumPagePlanItem =
        PdfiumPagePlanItem(pageIndex, rotationDeltaQuarterTurns)
}

/** One consecutive run of pages from the same source, order preserved. */
data class PageRun(val sourceId: Long, val items: List<PdfiumPagePlanItem>)

/**
 * Groups [pages] into consecutive same-source runs so the build can
 * import efficiently while preserving the exact plan order even when
 * pages from different sources interleave after reordering.
 */
fun groupPageRuns(pages: List<OrganizerPage>): List<PageRun> {
    if (pages.isEmpty()) return emptyList()
    val runs = ArrayList<PageRun>()
    var currentSource = pages[0].sourceId
    var current = ArrayList<PdfiumPagePlanItem>()
    for (page in pages) {
        if (page.sourceId != currentSource) {
            runs.add(PageRun(currentSource, current))
            currentSource = page.sourceId
            current = ArrayList()
        }
        current.add(page.toPlanItem())
    }
    runs.add(PageRun(currentSource, current))
    return runs
}

/** Moves the item at [from] to [to], returning a new list. */
fun <T> moveItem(list: List<T>, from: Int, to: Int): List<T> {
    if (from !in list.indices || to !in list.indices || from == to) return list
    val result = list.toMutableList()
    val item = result.removeAt(from)
    result.add(to, item)
    return result
}

/**
 * Parses a 1-based page range like "3", "2-5" or "5-2" (reversed
 * bounds are normalized) against [pageCount]. Returns the 0-based
 * page indices, or null when the text is not a valid in-range range.
 * Arabic-Indic digits (٠١٢٣٤٥٦٧٨٩) are accepted.
 */
fun parsePageRange(text: String, pageCount: Int): IntRange? {
    if (pageCount <= 0) return null
    val normalized = text.trim().map { ch ->
        when (ch) {
            in '٠'..'٩' -> '0' + (ch - '٠')
            in '۰'..'۹' -> '0' + (ch - '۰')
            else -> ch
        }
    }.joinToString("")
    if (normalized.isEmpty()) return null
    val parts = normalized.split('-', '–', '—').map { it.trim() }
    if (parts.size > 2 || parts.any { it.isEmpty() }) return null
    val numbers = parts.map { part ->
        if (!part.all { it.isDigit() }) return null
        part.toIntOrNull() ?: return null
    }
    val first = numbers.min()
    val last = numbers.max()
    if (first < 1 || last > pageCount) return null
    return (first - 1)..(last - 1)
}

/** Suggested output file name; Arabic names are kept, unsafe chars cut. */
fun suggestedOutputName(baseName: String?, suffix: String): String {
    val base = baseName
        ?.substringBeforeLast('.', baseName)
        ?.trim()
        ?.filter { it !in "\\/:*?\"<>|" }
        ?.take(80)
        ?.trim()
        .orEmpty()
    val stem = if (base.isEmpty()) "وثيق" else base
    return "$stem-$suffix.pdf"
}
