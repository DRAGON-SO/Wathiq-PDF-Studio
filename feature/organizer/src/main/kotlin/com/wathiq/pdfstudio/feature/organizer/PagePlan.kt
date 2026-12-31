package com.wathiq.pdfstudio.feature.organizer

import com.wathiq.pdfstudio.core.pdfium.PdfiumError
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

/**
 * User-facing explanation of a classified PDFium failure, in the UI
 * language. Raw enum names and exception class names never reach the
 * user; every [PdfiumError] value maps to a clear cause plus what to
 * do next where that helps.
 */
fun organizerPdfErrorMessage(error: PdfiumError, isArabic: Boolean): String =
    when (error) {
        PdfiumError.FILE_UNAVAILABLE -> if (isArabic) {
            "الملف غير متاح؛ ربما حُذف أو فقد التطبيق إذن الوصول إليه"
        } else {
            "File unavailable; it may have been deleted or access was revoked"
        }
        PdfiumError.INVALID_OR_CORRUPTED -> if (isArabic) {
            "الملف تالف أو ليس ملف PDF صالحاً"
        } else {
            "The file is corrupted or not a valid PDF"
        }
        PdfiumError.PASSWORD_REQUIRED_OR_INVALID -> if (isArabic) {
            "المستند محمي بكلمة مرور أو كلمة المرور غير صحيحة"
        } else {
            "The document is password-protected or the password is wrong"
        }
        PdfiumError.UNSUPPORTED_SECURITY -> if (isArabic) {
            "حماية هذا المستند غير مدعومة"
        } else {
            "This document's security is not supported"
        }
        PdfiumError.INVALID_HANDLE -> if (isArabic) {
            "تعذرت العملية لأن أحد الملفات أُغلق أو تغيّر؛ أعد إضافة الملفات وحاول مجدداً"
        } else {
            "A file was closed or changed; re-add the files and try again"
        }
        PdfiumError.FILE_TOO_LARGE_FOR_ABI -> if (isArabic) {
            "الملف أكبر مما يستطيع هذا الجهاز معالجته"
        } else {
            "The file is larger than this device can process"
        }
        PdfiumError.IO_READ_FAILED -> if (isArabic) {
            "تعذرت قراءة الملف؛ تحقق من التخزين وحاول مجدداً"
        } else {
            "Could not read the file; check storage and try again"
        }
        PdfiumError.NON_SEEKABLE_PROVIDER -> if (isArabic) {
            "مصدر الملف لا يدعم القراءة المباشرة؛ انسخ الملف إلى الجهاز أولاً"
        } else {
            "The file's source cannot be read directly; copy it to the device first"
        }
        PdfiumError.EMPTY_FILE -> if (isArabic) {
            "الملف فارغ ولا يحتوي أي صفحة"
        } else {
            "The file is empty and contains no pages"
        }
        PdfiumError.UNKNOWN -> if (isArabic) {
            "حدث خطأ غير متوقع؛ حاول مجدداً"
        } else {
            "An unexpected error occurred; please try again"
        }
    }

/**
 * Label of the primary build action: with more than one source file
 * it is explicitly a merge, so the merge entry point is unambiguous
 * once files are added.
 */
fun buildAllLabel(sourceCount: Int, isArabic: Boolean): String =
    if (sourceCount > 1) {
        if (isArabic) "دمج الكل وإنشاء الملف" else "Merge all & create"
    } else {
        if (isArabic) "إنشاء الملف الناتج" else "Create output"
    }

/**
 * Label of the selected-pages action: pages picked from several
 * files are merged into one output; from a single file they are
 * extracted.
 */
fun selectedPagesLabel(selectedSourceCount: Int, isArabic: Boolean): String =
    if (selectedSourceCount > 1) {
        if (isArabic) "دمج الصفحات المحددة" else "Merge selected pages"
    } else {
        if (isArabic) "استخراج المحدد" else "Extract selected"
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

/**
 * Size (width, height) a page bitmap occupies after rotating it by
 * [quarterTurns] and fitting the *rotated* bounds inside a container
 * of [containerWidth] x [containerHeight], without clipping. For odd
 * quarter turns (90/270) the bitmap's width/height swap before the
 * fit, which is exactly what a bare `rotationZ` fails to do.
 */
fun fittedRotatedSize(
    containerWidth: Float,
    containerHeight: Float,
    bitmapWidth: Int,
    bitmapHeight: Int,
    quarterTurns: Int
): Pair<Float, Float> {
    if (containerWidth <= 0f || containerHeight <= 0f ||
        bitmapWidth <= 0 || bitmapHeight <= 0
    ) {
        return 0f to 0f
    }
    val odd = ((quarterTurns % 4) + 4) % 4 % 2 == 1
    val rotatedWidth = if (odd) bitmapHeight else bitmapWidth
    val rotatedHeight = if (odd) bitmapWidth else bitmapHeight
    // Tiny shrink so float rounding can never push a bound past
    // the container edge.
    val scale = minOf(
        containerWidth / rotatedWidth,
        containerHeight / rotatedHeight
    ) * 0.999999f
    return rotatedWidth * scale to rotatedHeight * scale
}

/**
 * Clamps a pan [offsetX]/[offsetY] so a fitted page of
 * [fittedWidth] x [fittedHeight] shown at [scale] inside a container
 * can never be dragged past its own edges: when the scaled page is
 * no larger than the container on an axis, that axis stays centred.
 */
fun clampPanOffset(
    offsetX: Float,
    offsetY: Float,
    containerWidth: Float,
    containerHeight: Float,
    fittedWidth: Float,
    fittedHeight: Float,
    scale: Float
): Pair<Float, Float> {
    val maxX = maxOf(0f, (fittedWidth * scale - containerWidth) / 2f)
    val maxY = maxOf(0f, (fittedHeight * scale - containerHeight) / 2f)
    fun Float.noNegativeZero() = if (this == 0f) 0f else this
    return offsetX.coerceIn(-maxX, maxX).noNegativeZero() to
        offsetY.coerceIn(-maxY, maxY).noNegativeZero()
}
