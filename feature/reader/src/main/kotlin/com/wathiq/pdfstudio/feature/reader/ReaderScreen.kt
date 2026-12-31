package com.wathiq.pdfstudio.feature.reader

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.PAGE_BRIGHTNESS_DEFAULT
import com.wathiq.pdfstudio.core.common.preferences.PAGE_BRIGHTNESS_MAX
import com.wathiq.pdfstudio.core.common.preferences.PAGE_BRIGHTNESS_MIN
import com.wathiq.pdfstudio.core.common.preferences.PageAppearanceMode
import com.wathiq.pdfstudio.core.common.preferences.UserPreferencesState
import com.wathiq.pdfstudio.core.common.preferences.pageAppearanceColorMatrixValues
import com.wathiq.pdfstudio.core.common.preferences.sanitizePageBrightness
import com.wathiq.pdfstudio.core.pdfium.PdfiumActorException
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import com.wathiq.pdfstudio.core.pdfium.PdfiumOpenResult
import com.wathiq.pdfstudio.core.pdfium.PdfiumPageSize
import com.wathiq.pdfstudio.core.pdfium.PdfiumSearchRect
import com.wathiq.pdfstudio.core.storage.annotations.AnnotationRepository
import com.wathiq.pdfstudio.core.storage.annotations.DefaultAnnotationRepository
import com.wathiq.pdfstudio.core.storage.bookmarks.BookmarkRepository
import com.wathiq.pdfstudio.core.storage.preferences.DefaultUserPreferencesRepository
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import com.wathiq.pdfstudio.core.storage.bookmarks.DefaultBookmarkRepository
import com.wathiq.pdfstudio.core.storage.bookmarks.PdfBookmark
import com.wathiq.pdfstudio.core.storage.readingsession.DefaultReadingSessionRepository
import com.wathiq.pdfstudio.core.storage.readingsession.ReadingSession
import com.wathiq.pdfstudio.core.storage.readingsession.ReadingSessionRepository
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedRect
import com.wathiq.pdfstudio.core.storage.signatures.DefaultSignatureRepository
import com.wathiq.pdfstudio.core.storage.signatures.SavedSignature
import com.wathiq.pdfstudio.core.storage.signatures.SignatureRepository
import com.wathiq.pdfstudio.core.storage.uri.DocumentFingerprint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One-shot guard for auto-launching the document picker from the
 * Home "Wathiq AI" card, keyed by a saveable per-entry token.
 *
 * The launched-set lives only in process memory on purpose:
 * rotation/config change keeps the process, so the token stays
 * marked and the picker is not relaunched over itself; process
 * death clears the set while the token and the pending assistant
 * intent are restored from saved state, so the picker launches
 * again instead of leaving a dead blank reader. A plain
 * rememberSaveable boolean cannot tell those two apart.
 */
internal class AssistantPickerLaunchGuard {
    private val launchedTokens = mutableSetOf<String>()

    /** True the first time per process for [token]. */
    @Synchronized
    fun tryMarkLaunched(token: String): Boolean =
        launchedTokens.add(token)

    @Synchronized
    fun clear(token: String) {
        launchedTokens.remove(token)
    }
}

/** Process-lifetime guard; empty again after process death. */
internal val assistantPickerLaunchGuard = AssistantPickerLaunchGuard()

private const val MAX_RENDER_WIDTH_PX = 2048
private const val MAX_RENDER_HEIGHT_PX = 4096
private val ZOOM_STEPS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f, 4f)
private const val DEFAULT_ASPECT_RATIO = 0.707f
private const val PREFETCH_RADIUS = 2
private const val READING_SESSION_SAVE_DEBOUNCE_MS = 700L
private const val MAX_SEARCH_HITS = 5_000
private const val MAX_BOOKMARK_NAME_LENGTH = 80

/**
 * Longest search query accepted by the UI, in UTF-16 code units. Must
 * match Kotlin's PDFIUM_SEARCH_MAX_QUERY_LENGTH and the JNI cap
 * (kMaxSearchQueryChars), all 1024.
 */
private const val MAX_SEARCH_QUERY_LENGTH = 1024

/**
 * Caps this query at [MAX_SEARCH_QUERY_LENGTH] without splitting a
 * surrogate pair: if the cap would leave a trailing high surrogate
 * whose low half was cut off, that half character is dropped too, so
 * the query sent to PDFium never contains a lone surrogate created by
 * truncation.
 */
private fun String.takeSearchQueryLimit(): String {
    if (length <= MAX_SEARCH_QUERY_LENGTH) return this
    val capped = take(MAX_SEARCH_QUERY_LENGTH)
    return if (capped.last().isHighSurrogate()) capped.dropLast(1) else capped
}

/** Caps a bookmark name without splitting a surrogate pair. */
private fun String.takeBookmarkNameLimit(): String {
    if (length <= MAX_BOOKMARK_NAME_LENGTH) return this
    val capped = take(MAX_BOOKMARK_NAME_LENGTH)
    return if (capped.last().isHighSurrogate()) capped.dropLast(1) else capped
}

private data class ReaderSearchHit(
    val pageIndex: Int,
    val rects: List<PdfiumSearchRect>
)

/** One rendered page kept in the bounded in-memory cache. */
private class CachedPage(
    val bitmap: Bitmap,
    /** Width requested before height-cap clamping; comparing against the
     * actual bitmap width would re-render tall pages forever. */
    val satisfiedWidthPx: Int
)

/**
 * Per-document page cache. Bitmaps are bounded by bytes (not page count),
 * aspect ratios are cheap and kept for stable placeholders, and a page
 * error is remembered so a damaged page is not retried on every scroll.
 * A new holder is created per session, so nothing leaks across documents.
 */
private class ReaderPageCache {
    val pages = mutableStateMapOf<Int, CachedPage>()
    val aspectRatios = mutableStateMapOf<Int, Float>()
    val pageSizes = mutableStateMapOf<Int, PdfiumPageSize>()
    val pageErrors = mutableStateMapOf<Int, PdfiumError>()
    val loadingPages = mutableStateMapOf<Int, Boolean>()
    var defaultAspectRatio by mutableStateOf(DEFAULT_ASPECT_RATIO)
    var renderScale = 1f
    var cachedBytes = 0L
        private set
    private val lastAccess = mutableMapOf<Int, Long>()
    private var accessCounter = 0L
    val byteBudget: Long =
        (Runtime.getRuntime().maxMemory() / 6).coerceIn(32L * 1024 * 1024, 96L * 1024 * 1024)

    fun aspectRatio(page: Int): Float = aspectRatios[page] ?: defaultAspectRatio

    fun put(page: Int, cached: CachedPage, visibleCenter: Int, pinned: Set<Int>): Boolean {
        pages.remove(page)?.let { cachedBytes -= it.bitmap.allocationByteCount }
        pages[page] = cached
        cachedBytes += cached.bitmap.allocationByteCount
        lastAccess[page] = ++accessCounter
        // Evict farthest-from-visible first; visible neighbours are pinned.
        // References are dropped only — never recycle() a bitmap that may
        // still be drawn; GC reclaims it.
        while (cachedBytes > byteBudget) {
            val victim = pages.keys
                .filter { it !in pinned }
                .maxWithOrNull(
                    compareBy<Int> { abs(it - visibleCenter) }
                        .thenBy { -(lastAccess[it] ?: 0L) }
                ) ?: break
            pages.remove(victim)?.let { cachedBytes -= it.bitmap.allocationByteCount }
            lastAccess.remove(victim)
        }
        return pages.containsKey(page)
    }

    fun trimTo(keep: Set<Int>) {
        pages.keys.filter { it !in keep }.forEach { page ->
            pages.remove(page)?.let { cachedBytes -= it.bitmap.allocationByteCount }
            lastAccess.remove(page)
        }
    }

    fun clearBitmapsExcept(keep: Set<Int>) = trimTo(keep)
}

private class ReaderStrings(private val isArabic: Boolean) {
    val title = if (isArabic) "قارئ PDF" else "PDF Reader"
    val back = if (isArabic) "رجوع" else "Back"
    val openFile = if (isArabic) "فتح ملف" else "Open file"
    val emptyTitle = if (isArabic) "لم يتم فتح أي مستند" else "No document open"
    val emptyBody = if (isArabic) {
        "اختر ملف PDF من جهازك لعرضه هنا."
    } else {
        "Choose a PDF file from your device to view it here."
    }
    val opening = if (isArabic) "جارٍ فتح المستند…" else "Opening document…"
    val rendering = if (isArabic) "جارٍ عرض الصفحة…" else "Rendering page…"
    val previousPage = if (isArabic) "الصفحة السابقة" else "Previous page"
    val nextPage = if (isArabic) "الصفحة التالية" else "Next page"
    val zoomIn = if (isArabic) "تكبير" else "Zoom in"
    val zoomOut = if (isArabic) "تصغير" else "Zoom out"
    val goToPage = if (isArabic) "الانتقال إلى صفحة" else "Go to page"
    val pageNumber = if (isArabic) "رقم الصفحة" else "Page number"
    val go = if (isArabic) "انتقال" else "Go"
    val cancel = if (isArabic) "إلغاء" else "Cancel"
    val ok = if (isArabic) "حسنًا" else "OK"
    val errorTitle = if (isArabic) "تعذّر فتح المستند" else "Couldn't open document"
    val passwordTitle = if (isArabic) "المستند محمي بكلمة مرور" else "Password-protected document"
    val passwordBody = if (isArabic) {
        "أدخل كلمة مرور المستند لفتحه."
    } else {
        "Enter the document password to open it."
    }
    val password = if (isArabic) "كلمة المرور" else "Password"
    val wrongPassword = if (isArabic) {
        "كلمة المرور غير صحيحة، حاول مرة أخرى."
    } else {
        "Incorrect password, please try again."
    }
    val open = if (isArabic) "فتح" else "Open"
    val pageOutOfRange = if (isArabic) "رقم صفحة خارج النطاق" else "Page number out of range"
    val retry = if (isArabic) "إعادة المحاولة" else "Retry"
    val search = if (isArabic) "بحث" else "Search"
    val moreActions = if (isArabic) "المزيد من الإجراءات" else "More actions"
    fun moreActionsState(expanded: Boolean): String = if (isArabic) {
        if (expanded) "القائمة مفتوحة" else "القائمة مغلقة"
    } else {
        if (expanded) "Menu expanded" else "Menu collapsed"
    }
    fun zoomLevelLabel(percent: Int): String =
        if (isArabic) "مستوى التكبير $percent٪" else "Zoom level $percent%"
    fun searchResultsLabel(current: Int, total: Int): String = when {
        total <= 0 -> if (isArabic) "لا نتائج بحث" else "No search results"
        isArabic -> "النتيجة $current من $total"
        else -> "Result $current of $total"
    }
    val searchHint = if (isArabic) "ابحث في المستند" else "Search in document"
    val closeSearch = if (isArabic) "إغلاق البحث" else "Close search"
    val clearSearch = if (isArabic) "مسح البحث" else "Clear search"
    val previousResult = if (isArabic) "النتيجة السابقة" else "Previous result"
    val nextResult = if (isArabic) "النتيجة التالية" else "Next result"
    val searching = if (isArabic) "جارٍ البحث…" else "Searching…"
    val noResults = if (isArabic) "لا نتائج" else "No results"
    val searchFailed = if (isArabic) "تعذّر إكمال البحث" else "Search couldn't be completed"
    // Shown for every truncation source (reader hit cap, native
    // per-page match/rect caps, skipped rect-less matches), so it must
    // not claim a specific number of results was shown.
    val resultsTruncated = if (isArabic) {
        "قد تكون نتائج البحث غير مكتملة"
    } else {
        "Search results may be incomplete"
    }
    fun pageLabel(page: Int) = if (isArabic) "صفحة ${page + 1}" else "Page ${page + 1}"
    val appearance = if (isArabic) "مظهر الصفحات" else "Page appearance"
    val appearanceOriginal = if (isArabic) "الأصلي" else "Original"
    val appearanceNight = if (isArabic) "ليلي" else "Night"
    val appearanceSepia = if (isArabic) "سيبيا" else "Sepia"
    val pageBrightness = if (isArabic) "سطوع الصفحات" else "Page brightness"
    val appearanceSaveFailed = if (isArabic) {
        "تعذّر حفظ مظهر الصفحات. حاول مرة أخرى."
    } else {
        "Page appearance couldn't be saved. Please try again."
    }
    fun appearanceModeName(mode: PageAppearanceMode): String = when (mode) {
        PageAppearanceMode.ORIGINAL -> appearanceOriginal
        PageAppearanceMode.NIGHT -> appearanceNight
        PageAppearanceMode.SEPIA -> appearanceSepia
    }
    fun switchAppearanceLabel(mode: PageAppearanceMode): String = if (isArabic) {
        "تبديل مظهر الصفحات، الحالي: ${appearanceModeName(mode)}"
    } else {
        "Switch page appearance, current: ${appearanceModeName(mode)}"
    }
    val bookmarks = if (isArabic) "العلامات المرجعية" else "Bookmarks"
    val addBookmark = if (isArabic) "إضافة علامة مرجعية" else "Add bookmark"
    val removeBookmark = if (isArabic) "حذف العلامة المرجعية" else "Remove bookmark"
    val bookmarkName = if (isArabic) "اسم العلامة" else "Bookmark name"
    val save = if (isArabic) "حفظ" else "Save"
    val close = if (isArabic) "إغلاق" else "Close"
    val delete = if (isArabic) "حذف" else "Delete"
    val currentPageMark = if (isArabic) "الصفحة الحالية" else "Current page"
    val noBookmarks = if (isArabic) {
        "لا توجد علامات مرجعية في هذا المستند بعد."
    } else {
        "No bookmarks in this document yet."
    }
    val bookmarkNameEmpty = if (isArabic) {
        "أدخل اسمًا للعلامة."
    } else {
        "Enter a name for the bookmark."
    }
    val bookmarkAlreadyExists = if (isArabic) {
        "توجد علامة مرجعية لهذه الصفحة بالفعل."
    } else {
        "This page already has a bookmark."
    }
    val bookmarkSaveFailed = if (isArabic) {
        "تعذّر حفظ العلامة المرجعية. حاول مرة أخرى."
    } else {
        "The bookmark couldn't be saved. Please try again."
    }
    val bookmarkSaveRefused = if (isArabic) {
        "لم تُحفظ العلامة؛ قد توجد علامة مرجعية لهذه الصفحة بالفعل."
    } else {
        "The bookmark wasn't saved; this page may already have one."
    }
    val bookmarkDeleteFailed = if (isArabic) {
        "تعذّر حذف العلامة المرجعية. حاول مرة أخرى."
    } else {
        "The bookmark couldn't be deleted. Please try again."
    }
    val bookmarkLoadFailed = if (isArabic) {
        "تعذّر تحميل العلامات المرجعية لهذا المستند."
    } else {
        "Bookmarks for this document couldn't be loaded."
    }
    val bookmarkUnavailable = if (isArabic) {
        "تعذّر تحديد هوية هذا المستند، فالعلامات المرجعية غير متاحة له."
    } else {
        "This document couldn't be identified, so bookmarks are unavailable for it."
    }
    val bookmarkPageOutOfRange = if (isArabic) {
        "هذه الصفحة خارج نطاق المستند، فلا يمكن حفظ علامة لها."
    } else {
        "This page is outside the document, so it can't be bookmarked."
    }
    val exportShare = if (isArabic) "تصدير ومشاركة الصفحات" else "Export and share pages"
    val exportCurrentPage = if (isArabic) "الصفحة الحالية" else "Current page"
    val exportRange = if (isArabic) "نطاق صفحات" else "Page range"
    val exportFrom = if (isArabic) "من صفحة" else "From page"
    val exportTo = if (isArabic) "إلى صفحة" else "To page"
    val exportQuality = if (isArabic) "الجودة والدقة" else "Quality and resolution"
    fun exportQualityName(quality: PageExportQuality): String = when (quality) {
        PageExportQuality.STANDARD ->
            if (isArabic) "قياسية (${quality.dpi} DPI)" else "Standard (${quality.dpi} DPI)"
        PageExportQuality.HIGH ->
            if (isArabic) "عالية (${quality.dpi} DPI)" else "High (${quality.dpi} DPI)"
        PageExportQuality.PRINT ->
            if (isArabic) "طباعة (${quality.dpi} DPI)" else "Print (${quality.dpi} DPI)"
    }
    val exportShareAction = if (isArabic) "مشاركة" else "Share"
    val exportSaveAction = if (isArabic) "حفظ" else "Save"
    val exportRangeInvalid = if (isArabic) {
        "أدخل نطاق صفحات صحيحًا داخل المستند."
    } else {
        "Enter a valid page range inside the document."
    }
    val exporting = if (isArabic) "جارٍ تصدير الصفحات…" else "Exporting pages…"
    fun exportProgress(completed: Int, total: Int) =
        if (isArabic) "اكتمل $completed من $total" else "$completed of $total done"
    val exportSaved = if (isArabic) {
        "حُفظت الصفحات المصدرة بنجاح."
    } else {
        "Exported pages were saved successfully."
    }
    val exportFailed = if (isArabic) {
        "تعذّر تصدير الصفحات. تحقق من صلاحية الوجهة وحاول مرة أخرى."
    } else {
        "Pages couldn't be exported. Check destination permission and try again."
    }
    val exportCancelled = if (isArabic) "أُلغي التصدير." else "Export was cancelled."
    val exportFallbackBase = if (isArabic) "صفحة" else "page"
    val shareChooserTitle = if (isArabic) "مشاركة الصفحات" else "Share pages"

    fun deleteBookmarkLabel(name: String, page: Int) = if (isArabic) {
        "حذف علامة «$name» (${pageLabel(page)})"
    } else {
        "Delete bookmark \u201C$name\u201D (${pageLabel(page)})"
    }

    fun errorFor(error: PdfiumError): String = when (error) {
        PdfiumError.FILE_UNAVAILABLE -> if (isArabic) {
            "الملف غير متاح. قد يكون قد حُذف أو نُقل أو سُحبت صلاحية الوصول إليه."
        } else {
            "The file is unavailable. It may have been deleted, moved, or access was revoked."
        }
        PdfiumError.INVALID_OR_CORRUPTED -> if (isArabic) {
            "هذا الملف ليس مستند PDF صالحًا أو أنه تالف."
        } else {
            "This file is not a valid PDF document, or it is corrupted."
        }
        PdfiumError.PASSWORD_REQUIRED_OR_INVALID -> wrongPassword
        PdfiumError.UNSUPPORTED_SECURITY -> if (isArabic) {
            "حماية هذا المستند غير مدعومة."
        } else {
            "This document's security protection is not supported."
        }
        PdfiumError.INVALID_HANDLE -> if (isArabic) {
            "أُغلق المستند. افتحه مرة أخرى للمتابعة."
        } else {
            "The document was closed. Open it again to continue."
        }
        PdfiumError.FILE_TOO_LARGE_FOR_ABI -> if (isArabic) {
            "حجم الملف كبير جدًا بحيث لا يمكن فتحه على هذا الجهاز."
        } else {
            "The file is too large to open on this device."
        }
        PdfiumError.IO_READ_FAILED -> if (isArabic) {
            "حدث خطأ أثناء قراءة الملف."
        } else {
            "An error occurred while reading the file."
        }
        PdfiumError.NON_SEEKABLE_PROVIDER -> if (isArabic) {
            "لا يمكن قراءة هذا الملف من مصدره الحالي. جرّب نسخه إلى الجهاز أولًا."
        } else {
            "This file can't be read from its current source. Try copying it to the device first."
        }
        PdfiumError.EMPTY_FILE -> if (isArabic) {
            "الملف فارغ."
        } else {
            "The file is empty."
        }
        PdfiumError.UNKNOWN -> if (isArabic) {
            "حدث خطأ غير متوقع أثناء فتح المستند."
        } else {
            "An unexpected error occurred while opening the document."
        }
    }

    fun renderErrorFor(error: PdfiumError): String = when (error) {
        PdfiumError.INVALID_HANDLE -> errorFor(error)
        else -> if (isArabic) {
            "تعذّر عرض هذه الصفحة."
        } else {
            "This page couldn't be rendered."
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit,
    initialDocumentUri: String? = null,
    initialDisplayName: String? = null,
    openAssistantInitially: Boolean = false
) {
    val isArabic = language != AppLanguage.ENGLISH
    val strings = remember(isArabic) { ReaderStrings(isArabic) }
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf<PdfiumDocumentSession?>(null) }
    var documentName by remember { mutableStateOf<String?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var currentPage by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var isOpening by remember { mutableStateOf(false) }
    // Stored reading position for the document being opened, set together
    // with the new session on successful open and cleared once applied.
    // While non-null, position saving is suppressed so the initial layout
    // cannot overwrite the stored position before it is restored.
    var pendingRestore by remember { mutableStateOf<ReadingSession?>(null) }
    // Continuous-scroll state, all reset per document session. The list
    // starts at the restored page so page 0 never flashes or drives the
    // prefetch window before restoration is applied.
    val listState = remember(session) {
        val restore = pendingRestore
        if (session != null && restore != null) {
            val availableWidthPx = (viewportWidthPx -
                with(density) { 32.dp.roundToPx() }).coerceAtLeast(1)
            val itemHeightPx = availableWidthPx * zoom / DEFAULT_ASPECT_RATIO
            LazyListState(
                firstVisibleItemIndex = restore.pageIndex,
                firstVisibleItemScrollOffset =
                    (restore.offsetFraction * itemHeightPx).roundToInt()
                        .coerceAtLeast(0)
            )
        } else {
            LazyListState()
        }
    }
    val horizontalScrollState = remember(session) { androidx.compose.foundation.ScrollState(0) }
    val pageCache = remember(session) { ReaderPageCache() }
    var desiredPages by remember(session) { mutableStateOf<Set<Int>>(emptySet()) }
    var visiblePages by remember(session) { mutableStateOf<Set<Int>>(emptySet()) }
    var pageIndicatorOverride by remember(session) { mutableStateOf<Int?>(null) }
    var schedulerRestart by remember { mutableIntStateOf(0) }
    val openGeneration = remember { intArrayOf(0) }
    val zoomJob = remember(session) { arrayOfNulls<Job>(1) }
    var pendingTargetPage by remember(session) { mutableStateOf<Int?>(null) }
    val navGeneration = remember(session) { intArrayOf(0) }
    val navJob = remember(session) { arrayOfNulls<Job>(1) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingPasswordUri by remember { mutableStateOf<Uri?>(null) }
    var passwordWasWrong by remember { mutableStateOf(false) }
    // True when the open document needed a password: Wathiq AI must
    // not cache its text or persist its chat beyond this session.
    var documentPasswordProtected by remember { mutableStateOf(false) }
    var showGoToPageDialog by remember(session) { mutableStateOf(false) }
    var searchOpen by remember(session) { mutableStateOf(false) }
    // Wathiq AI panel: an overlay inside the reader (never a separate
    // destination) so the PDFium session/password state survives it.
    var assistantOpen by remember(session) { mutableStateOf(false) }
    // One-shot Home-card intent, consumed when the first document in
    // this reader entry loads. Saveable + consumed (not the raw route
    // argument) so saved/restored reader state and later documents in
    // the same entry never reopen the assistant unasked.
    var assistantPending by rememberSaveable {
        mutableStateOf(openAssistantInitially)
    }
    var overflowMenuOpen by remember(session) { mutableStateOf(false) }
    var searchQuery by remember(session) { mutableStateOf("") }
    var searchHits by remember(session) { mutableStateOf<List<ReaderSearchHit>>(emptyList()) }
    var activeSearchHit by remember(session) { mutableIntStateOf(-1) }
    var isSearching by remember(session) { mutableStateOf(false) }
    var searchTruncated by remember(session) { mutableStateOf(false) }
    var searchFailed by remember(session) { mutableStateOf(false) }
    val searchGeneration = remember(session) { intArrayOf(0) }
    val searchFocusRequester = remember { FocusRequester() }
    val bookmarkRepository: BookmarkRepository =
        remember(context) { DefaultBookmarkRepository(context.applicationContext) }
    val readingSessionRepository: ReadingSessionRepository =
        remember(context) {
            DefaultReadingSessionRepository(context.applicationContext)
        }
    val annotationRepository: AnnotationRepository =
        remember(context) { DefaultAnnotationRepository(context.applicationContext) }
    var annotationsOpen by remember(session) { mutableStateOf(false) }
    // Visual signatures: saved library (separate DataStore) + one
    // in-progress placement. A fixed signature becomes ink annotations,
    // so it persists per document and embeds in the annotated-copy
    // export as real vector /Ink. This is a visible signature only,
    // never a certificate-backed cryptographic digital signature.
    val signatureRepository: SignatureRepository =
        remember(context) { DefaultSignatureRepository(context.applicationContext) }
    var savedSignatures by remember { mutableStateOf<List<SavedSignature>>(emptyList()) }
    var showSignatureDialog by remember(session) { mutableStateOf(false) }
    var signaturePlacement by remember(session) {
        mutableStateOf<SignaturePlacement?>(null)
    }
    var signatureFeedback by remember(session) { mutableStateOf<String?>(null) }
    val pendingAnnotationExport = remember(session) {
        arrayOfNulls<List<com.wathiq.pdfstudio.core.storage.annotations.PdfAnnotation>>(1)
    }
    LaunchedEffect(signatureRepository) {
        try {
            signatureRepository.signatures().collect { savedSignatures = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            signatureFeedback = if (isArabic) {
                "تعذّر تحميل التوقيعات المحفوظة."
            } else {
                "Saved signatures couldn't be loaded."
            }
        }
    }
    fun beginSignaturePlacement(signature: SavedSignature) {
        val page = (pendingTargetPage ?: currentPage)
            .coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        val pageAspect = pageCache.aspectRatio(page)
            .takeIf { it.isFinite() && it > 0f } ?: 0.707f
        val sigAspect = signature.aspectRatio
            .takeIf { it.isFinite() && it > 0f } ?: 3f
        var widthNorm = 0.38f
        var heightNorm = widthNorm * pageAspect / sigAspect
        if (heightNorm > 0.30f) {
            heightNorm = 0.30f
            widthNorm = heightNorm * sigAspect / pageAspect
        }
        widthNorm = widthNorm.coerceIn(0.08f, 0.9f)
        heightNorm = heightNorm.coerceIn(0.02f, 0.9f)
        val left = ((1f - widthNorm) / 2f).coerceIn(0f, 1f - widthNorm)
        val top = (0.72f).coerceIn(0f, 1f - heightNorm)
        signaturePlacement = SignaturePlacement(
            signature = signature,
            pageIndex = page,
            rect = NormalizedRect(left, top, left + widthNorm, top + heightNorm)
        )
        showSignatureDialog = false
    }
    // Page appearance (original / night / sepia + brightness) is a
    // display-time treatment of the rendered page bitmap only; it is
    // persisted in the shared preferences DataStore and restored on
    // launch, independent of any open document.
    val preferencesRepository: UserPreferencesRepository =
        remember(context) {
            DefaultUserPreferencesRepository(context.applicationContext)
        }
    var pageAppearanceMode by remember {
        mutableStateOf(PageAppearanceMode.ORIGINAL)
    }
    var pageBrightness by remember { mutableFloatStateOf(PAGE_BRIGHTNESS_DEFAULT) }
    var showAppearanceDialog by remember { mutableStateOf(false) }
    var appearanceFeedback by remember { mutableStateOf<String?>(null) }
    // True once the user changes appearance in this composition, so a
    // late initial DataStore emission cannot overwrite their choice;
    // emissions caused by our own saves carry the same values anyway.
    val appearanceTouched = remember { booleanArrayOf(false) }
    LaunchedEffect(preferencesRepository) {
        preferencesRepository.preferences.collect { state ->
            if (state is UserPreferencesState.Loaded &&
                !appearanceTouched[0]
            ) {
                pageAppearanceMode = state.preferences.pageAppearanceMode
                pageBrightness = state.preferences.pageBrightness
            }
        }
    }
    val pageColorFilter: ColorFilter? =
        remember(pageAppearanceMode, pageBrightness) {
            if (pageAppearanceMode == PageAppearanceMode.ORIGINAL &&
                pageBrightness == PAGE_BRIGHTNESS_DEFAULT
            ) {
                null
            } else {
                ColorFilter.colorMatrix(
                    ColorMatrix(
                        pageAppearanceColorMatrixValues(
                            pageAppearanceMode,
                            pageBrightness
                        )
                    )
                )
            }
        }
    fun applyAppearanceMode(mode: PageAppearanceMode) {
        appearanceTouched[0] = true
        val previousMode = pageAppearanceMode
        pageAppearanceMode = mode
        scope.launch {
            try {
                preferencesRepository.setPageAppearanceMode(mode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Roll back the optimistic change if it is still the
                // current one, so the UI never shows an unsaved mode
                // as if it were the stored preference.
                if (pageAppearanceMode == mode) {
                    pageAppearanceMode = previousMode
                }
                appearanceFeedback = strings.appearanceSaveFailed
            }
        }
    }
    fun cycleAppearanceMode() {
        applyAppearanceMode(
            when (pageAppearanceMode) {
                PageAppearanceMode.ORIGINAL -> PageAppearanceMode.NIGHT
                PageAppearanceMode.NIGHT -> PageAppearanceMode.SEPIA
                PageAppearanceMode.SEPIA -> PageAppearanceMode.ORIGINAL
            }
        )
    }
    fun savePageBrightness(value: Float) {
        appearanceTouched[0] = true
        scope.launch {
            try {
                preferencesRepository.setPageBrightness(value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appearanceFeedback = strings.appearanceSaveFailed
            }
        }
    }
    // Latest observed position for this session, flushed on dispose so a
    // quick exit inside the debounce window does not lose it.
    val latestReadingPosition = remember(session) {
        arrayOfNulls<ReadingSession>(1)
    }
    val lastSavedReadingPosition = remember(session) {
        arrayOfNulls<ReadingSession>(1)
    }
    // Identity of the successfully opened document; null until a session
    // opens (or if fingerprinting failed, in which case bookmarks stay
    // unavailable but reading is unaffected). Only ever assigned together
    // with a new successful session, after clearing the previous list.
    var documentKey by remember { mutableStateOf<String?>(null) }
    var bookmarks by remember { mutableStateOf<List<PdfBookmark>>(emptyList()) }
    var showBookmarksDialog by remember(session) { mutableStateOf(false) }
    // Annotation UI state for the opened document, keyed by its content
    // fingerprint so annotations save/restore per document. Recreated
    // when the document (or its identity) changes.
    val annotationController = remember(session, documentKey) {
        AnnotationUiController(
            repository = annotationRepository,
            documentKey = documentKey,
            scope = scope,
            isArabic = isArabic
        )
    }
    var bookmarkDialogPage by remember(session) { mutableStateOf<Int?>(null) }
    var bookmarkFeedback by remember(session) { mutableStateOf<String?>(null) }
    var bookmarkBusy by remember(session) { mutableStateOf(false) }
    // Page export/share state. The job only reads through the session via
    // the Actor FIFO; it never touches the page cache, search, bookmarks,
    // appearance or scroll position.
    var showExportDialog by remember(session) { mutableStateOf(false) }
    var exportFeedback by remember(session) { mutableStateOf<String?>(null) }
    var exportCompleted by remember(session) { mutableIntStateOf(0) }
    var exportTotal by remember(session) { mutableIntStateOf(0) }
    val exportJob = remember(session) { arrayOfNulls<Job>(1) }
    val pendingExportRequest = remember(session) {
        arrayOfNulls<PageExportRequest>(1)
    }
    val isExporting = exportTotal > 0

    // Independent scope so session close still runs after this composition
    // (and its rememberCoroutineScope) has been disposed.
    val closeScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    // Collect this document's annotations (restore on open; echoes of
    // our own writes are de-duplicated inside the controller).
    LaunchedEffect(annotationController, documentKey, session) {
        val key = documentKey
        val activeSession = session
        if (key == null || activeSession == null) return@LaunchedEffect
        try {
            annotationRepository.annotations(key).collect { stored ->
                if (documentKey == key && session === activeSession) {
                    annotationController.onStored(
                        stored.filter { it.pageIndex in 0 until activeSession.pageCount }
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (documentKey == key && session === activeSession) {
                annotationController.onLoadFailed()
            }
        }
    }

    // Collect this document's bookmarks. Keyed on documentKey + session, so
    // switching documents cancels the old collection before the new one
    // starts, and reopening the same document re-collects (restores) them.
    LaunchedEffect(documentKey, session) {
        val key = documentKey
        val activeSession = session
        bookmarks = emptyList()
        if (key == null || activeSession == null) return@LaunchedEffect
        try {
            bookmarkRepository.bookmarks(key).collect { stored ->
                if (documentKey == key && session === activeSession) {
                    bookmarks = stored
                        .filter { it.pageIndex in 0 until activeSession.pageCount }
                        .sortedBy { it.pageIndex }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (documentKey == key && session === activeSession) {
                bookmarks = emptyList()
                bookmarkFeedback = strings.bookmarkLoadFailed
            }
        }
    }

    // Apply the restored position once the page's real aspect ratio is
    // known (the list already starts at the restored page with a default
    // aspect estimate). Skipped if the user has already scrolled, so
    // restoration never fights manual reading. Saving stays suppressed
    // until this completes and clears pendingRestore.
    LaunchedEffect(session, documentKey) {
        val activeSession = session ?: return@LaunchedEffect
        val restore = pendingRestore ?: return@LaunchedEffect
        var waitedMs = 0
        while (pageCache.aspectRatios[restore.pageIndex] == null &&
            waitedMs < 1_500
        ) {
            delay(50)
            waitedMs += 50
        }
        if (session === activeSession && pendingRestore === restore &&
            !listState.isScrollInProgress &&
            listState.firstVisibleItemIndex == restore.pageIndex
        ) {
            try {
                val availableWidthPx = (viewportWidthPx -
                    with(density) { 32.dp.roundToPx() }).coerceAtLeast(1)
                val itemHeightPx = availableWidthPx * zoom /
                    pageCache.aspectRatio(restore.pageIndex)
                listState.scrollToItem(
                    restore.pageIndex,
                    (restore.offsetFraction * itemHeightPx).roundToInt()
                        .coerceAtLeast(0)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Restoration is best-effort; the list already starts at
                // the restored page and zoom.
            }
        }
        if (session === activeSession && pendingRestore === restore) {
            pendingRestore = null
        }
    }

    // Persist the reading position gradually: observe the page crossing
    // the viewport top, its scrolled fraction, and zoom; write only after
    // the position has been stable for the debounce window, and only when
    // it actually changed. Suppressed during restoration and without a
    // document identity (fingerprint failure), so bookmarks/search/scroll
    // behaviour is untouched. Save failures never interrupt reading.
    LaunchedEffect(session, documentKey) {
        val activeSession = session ?: return@LaunchedEffect
        val key = documentKey ?: return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            val anchor = visible.firstOrNull {
                it.offset <= info.viewportStartOffset &&
                    it.offset + it.size > info.viewportStartOffset
            } ?: visible.firstOrNull()
            if (anchor == null || anchor.size <= 0) {
                null
            } else {
                val fraction = ((info.viewportStartOffset - anchor.offset)
                    .toFloat() / anchor.size).coerceIn(0f, 1f)
                Triple(
                    anchor.index.coerceIn(0, activeSession.pageCount - 1),
                    (fraction * 1_000).roundToInt() / 1_000f,
                    zoom
                )
            }
        }.distinctUntilChanged().collectLatest { position ->
            if (position == null || pendingRestore != null) {
                return@collectLatest
            }
            val observed = ReadingSession(
                pageIndex = position.first,
                offsetFraction = position.second,
                zoom = position.third,
                updatedAtEpochMs = System.currentTimeMillis()
            )
            latestReadingPosition[0] = observed
            delay(READING_SESSION_SAVE_DEBOUNCE_MS)
            if (session !== activeSession || documentKey != key ||
                pendingRestore != null
            ) {
                return@collectLatest
            }
            val lastSaved = lastSavedReadingPosition[0]
            if (lastSaved != null &&
                lastSaved.pageIndex == observed.pageIndex &&
                lastSaved.offsetFraction == observed.offsetFraction &&
                lastSaved.zoom == observed.zoom
            ) {
                return@collectLatest
            }
            try {
                readingSessionRepository.saveSession(key, observed)
                lastSavedReadingPosition[0] = observed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Position saving is best-effort and must not disturb
                // reading; the next stable position retries naturally.
            }
        }
    }

    // Flush the latest observed position when this document's session is
    // replaced or the screen leaves, so exiting inside the debounce
    // window still saves. Key/position are captured before any new
    // document resets reader state.
    DisposableEffect(session, documentKey) {
        val key = documentKey
        val positionHolder = latestReadingPosition
        val savedHolder = lastSavedReadingPosition
        onDispose {
            // latest is only ever recorded after restoration completed,
            // so flushing it can never overwrite a stored position with
            // the pre-restore layout.
            val latest = positionHolder[0]
            val lastSaved = savedHolder[0]
            if (key != null && latest != null &&
                (lastSaved == null ||
                    lastSaved.pageIndex != latest.pageIndex ||
                    lastSaved.offsetFraction != latest.offsetFraction ||
                    lastSaved.zoom != latest.zoom)
            ) {
                closeScope.launch {
                    try {
                        withContext(NonCancellable) {
                            readingSessionRepository.saveSession(key, latest)
                        }
                    } catch (e: Exception) {
                        // Best-effort flush on exit; nothing to report to.
                    }
                }
            }
        }
    }

    // Closes the previous session when a new document replaces it, and the
    // current session when the screen leaves composition.
    DisposableEffect(session) {
        val toClose = session
        val cacheToClear = pageCache
        onDispose {
            // Drop bitmap references immediately so the previous document's
            // cache does not coexist with the next one's budget.
            cacheToClear.trimTo(emptySet())
            if (toClose != null) {
                closeScope.launch {
                    withContext(NonCancellable) { toClose.closeAndAwait() }
                }
            }
        }
    }

    fun openDocument(uri: Uri, password: String?) {
        if (isOpening) return
        isOpening = true
        val generation = ++openGeneration[0]
        scope.launch {
            errorMessage = null
            try {
                val name = withContext(Dispatchers.IO) { queryDisplayName(context, uri) }
                // Fingerprint on IO before opening; it is only assigned to
                // documentKey if this attempt succeeds, so a failed or
                // password-blocked open never disturbs the current
                // document's bookmarks. A fingerprint failure does not
                // block reading: bookmarks just stay unavailable.
                val computedDocumentKey = try {
                    withContext(Dispatchers.IO) {
                        DocumentFingerprint.compute(context, uri)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                val descriptor = withContext(Dispatchers.IO) {
                    context.contentResolver.openFileDescriptor(uri, "r")
                }
                if (descriptor == null) {
                    if (generation == openGeneration[0]) {
                        errorMessage = strings.errorFor(PdfiumError.FILE_UNAVAILABLE)
                        if (session == null) assistantPending = false
                    }
                    return@launch
                }
                // openAsync takes ownership of the descriptor in all outcomes
                // and wipes the password array after the attempt.
                when (val result = PdfiumDocumentSession.openAsync(
                    descriptor,
                    password?.toByteArray(Charsets.UTF_8)
                )) {
                    is PdfiumOpenResult.Success -> {
                        if (generation != openGeneration[0] ||
                            result.session.pageCount <= 0
                        ) {
                            closeScope.launch {
                                withContext(NonCancellable) {
                                    result.session.closeAndAwait()
                                }
                            }
                            if (generation == openGeneration[0]) {
                                errorMessage =
                                    strings.errorFor(PdfiumError.INVALID_OR_CORRUPTED)
                                if (session == null) {
                                    assistantPending = false
                                }
                            }
                            return@launch
                        }
                        // The document opened successfully, so it exists and
                        // is authorized: only now load its stored reading
                        // position. A deleted/unauthorized document fails
                        // above and never reaches this, leaving any stored
                        // position untouched. Load failure just starts at
                        // the beginning; reading is unaffected.
                        val storedSession = computedDocumentKey?.let { key ->
                            try {
                                readingSessionRepository.session(key)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                null
                            }
                        }?.let { stored ->
                            stored.copy(
                                pageIndex = stored.pageIndex
                                    .coerceIn(0, result.session.pageCount - 1),
                                zoom = ZOOM_STEPS.minByOrNull {
                                    abs(it - stored.zoom)
                                } ?: 1f
                            )
                        }
                        if (generation != openGeneration[0]) {
                            closeScope.launch {
                                withContext(NonCancellable) {
                                    result.session.closeAndAwait()
                                }
                            }
                            return@launch
                        }
                        // Set the restore target before the session so the
                        // new list state initializes at the restored page.
                        pendingRestore = storedSession
                        // Assigning the new session disposes the effect above,
                        // which closes the previous session.
                        session = result.session
                        // Clear the previous document's bookmarks at once,
                        // then bind the new identity; the collector above
                        // fills the list for this document only.
                        bookmarks = emptyList()
                        documentKey = computedDocumentKey
                        documentName = name ?: documentName
                        pageCount = result.session.pageCount
                        currentPage = storedSession?.pageIndex ?: 0
                        zoom = storedSession?.zoom ?: 1f
                        desiredPages = emptySet()
                        pendingPasswordUri = null
                        passwordWasWrong = false
                        documentPasswordProtected = password != null
                    }
                    is PdfiumOpenResult.Failure -> {
                        if (generation != openGeneration[0]) return@launch
                        if (result.error == PdfiumError.PASSWORD_REQUIRED_OR_INVALID) {
                            pendingPasswordUri = uri
                            passwordWasWrong = password != null
                        } else {
                            pendingPasswordUri = null
                            passwordWasWrong = false
                            errorMessage = strings.errorFor(result.error)
                            if (session == null) assistantPending = false
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                errorMessage = strings.errorFor(PdfiumError.FILE_UNAVAILABLE)
                if (session == null) assistantPending = false
            } catch (e: Exception) {
                errorMessage = strings.errorFor(PdfiumError.UNKNOWN)
                if (session == null) assistantPending = false
            } finally {
                if (generation == openGeneration[0]) isOpening = false
            }
        }
    }

    // A document tapped in the library arrives via navigation arguments and
    // opens immediately; the quick-action entry passes null and the user
    // picks a file with the SAF launcher below.
    LaunchedEffect(initialDocumentUri) {
        if (!initialDocumentUri.isNullOrBlank()) {
            if (!initialDisplayName.isNullOrBlank()) documentName = initialDisplayName
            openDocument(Uri.parse(initialDocumentUri), password = null)
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                // Provider does not offer a persistable grant; the temporary
                // grant is still enough to open the document now.
            }
            openDocument(uri, password = null)
        } else if (session == null) {
            // Cancelling the first pick disarms the one-shot assistant
            // intent: a later manual pick is a plain reader entry.
            assistantPending = false
        }
    }

    // Entry from the Home "Wathiq AI" card: choose the PDF first, then
    // the one-shot assistant intent opens the panel over the loaded
    // document and is consumed. The per-entry token is saveable but
    // the launched-mark is process-only (see AssistantPickerLaunch-
    // Guard): rotation while the picker is up cannot relaunch it,
    // yet after process death with the intent still pending the
    // picker launches again rather than stranding a blank reader.
    // isOpening/session checks keep a restored picker result (which
    // starts opening the chosen document) from racing a relaunch.
    val assistantPickerToken by rememberSaveable {
        mutableStateOf(java.util.UUID.randomUUID().toString())
    }
    LaunchedEffect(assistantPending, session, pageCount) {
        if (assistantPending && session != null && pageCount > 0) {
            assistantPending = false
            assistantOpen = true
        }
        if (!assistantPending) {
            assistantPickerLaunchGuard.clear(assistantPickerToken)
        }
    }
    LaunchedEffect(
        assistantPending, initialDocumentUri, session, isOpening
    ) {
        if (assistantPending &&
            initialDocumentUri.isNullOrBlank() &&
            session == null && !isOpening &&
            assistantPickerLaunchGuard
                .tryMarkLaunched(assistantPickerToken)
        ) {
            openDocumentLauncher.launch(arrayOf("application/pdf"))
        }
    }

    // Runs one export job with progress + cancellation. The write block
    // renders/writes pages sequentially; cancelling the job stops between
    // pages (a native render already running finishes in the actor but
    // its page is discarded). Reader state is never modified here.
    fun startExport(
        request: PageExportRequest,
        writeBlock: suspend (
            onProgress: (Int, Int, Int) -> Unit
        ) -> String?
    ) {
        val activeSession = session ?: return
        if (exportJob[0]?.isActive == true) return
        exportCompleted = 0
        exportTotal = request.pageCount
        exportJob[0] = scope.launch {
            try {
                val successMessage = writeBlock { completed, _, _ ->
                    if (session === activeSession) {
                        exportCompleted = completed
                    }
                }
                if (session === activeSession && successMessage != null) {
                    exportFeedback = successMessage
                }
            } catch (e: CancellationException) {
                if (session === activeSession) {
                    exportFeedback = strings.exportCancelled
                }
                throw e
            } catch (e: Exception) {
                if (session === activeSession) {
                    exportFeedback = strings.exportFailed
                }
            } finally {
                if (session === activeSession) {
                    exportCompleted = 0
                    exportTotal = 0
                }
                exportJob[0] = null
            }
        }
    }

    fun startShareExport(request: PageExportRequest) {
        val activeSession = session ?: return
        val nameSnapshot = documentName
        startExport(request) { onProgress ->
            val shared = exportPagesForShare(
                context = context,
                session = activeSession,
                request = request,
                documentName = nameSnapshot,
                fallbackBase = strings.exportFallbackBase,
                onProgress = onProgress
            )
            try {
                withContext(Dispatchers.Main) {
                    context.startActivity(
                        createPngShareChooserIntent(
                            shared, strings.shareChooserTitle
                        )
                    )
                }
            } catch (e: Exception) {
                // No receiver could be launched: the temporary files
                // have no reader, so remove them immediately. On success
                // they are kept for the asynchronous receiver and cleaned
                // by cleanupStaleExports before a later export.
                shared.delete()
                throw e
            }
            null
        }
    }

    // Single page: the user picks the exact destination file via SAF.
    val exportSaveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { destination ->
        val request = pendingExportRequest[0]
        pendingExportRequest[0] = null
        val activeSession = session
        if (destination == null || request == null || activeSession == null) {
            return@rememberLauncherForActivityResult
        }
        val nameSnapshot = documentName
        startExport(request) { onProgress ->
            var completedWrite = false
            try {
                exportPagesToStreams(
                    session = activeSession,
                    request = request,
                    documentName = nameSnapshot,
                    fallbackBase = strings.exportFallbackBase,
                    openOutput = {
                        withContext(Dispatchers.IO) {
                            context.contentResolver
                                .openOutputStream(destination, "wt")
                        }
                    },
                    onProgress = onProgress
                )
                completedWrite = true
                strings.exportSaved
            } finally {
                if (!completedWrite) {
                    // Best-effort removal of the partial destination the
                    // user just created for this export.
                    try {
                        withContext(NonCancellable + Dispatchers.IO) {
                            DocumentsContract.deleteDocument(
                                context.contentResolver, destination
                            )
                        }
                    } catch (e: Exception) {
                        // Provider may not support delete; nothing else
                        // can be done about the partial file.
                    }
                }
            }
        }
    }

    // Page range: the user picks a destination folder via SAF and one
    // PNG per page is created inside it, sequentially.
    val exportSaveTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val request = pendingExportRequest[0]
        pendingExportRequest[0] = null
        val activeSession = session
        if (treeUri == null || request == null || activeSession == null) {
            return@rememberLauncherForActivityResult
        }
        val nameSnapshot = documentName
        startExport(request) { onProgress ->
            val folder = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw java.io.IOException("Export folder unavailable")
            if (!folder.canWrite()) {
                throw SecurityException("Export folder is not writable")
            }
            val created = mutableListOf<DocumentFile>()
            var completedWrite = false
            try {
                exportPagesToStreams(
                    session = activeSession,
                    request = request,
                    documentName = nameSnapshot,
                    fallbackBase = strings.exportFallbackBase,
                    openOutput = { fileName ->
                        withContext(Dispatchers.IO) {
                            val file = folder.createFile("image/png", fileName)
                                ?: throw java.io.IOException(
                                    "Export file could not be created"
                                )
                            created += file
                            context.contentResolver
                                .openOutputStream(file.uri, "wt")
                        }
                    },
                    onProgress = onProgress
                )
                completedWrite = true
                strings.exportSaved
            } finally {
                if (!completedWrite) {
                    // Roll back only files this export created; existing
                    // files in the user's folder are never touched.
                    withContext(NonCancellable + Dispatchers.IO) {
                        created.forEach { file ->
                            try {
                                file.delete()
                            } catch (e: Exception) {
                                // Best effort per file.
                            }
                        }
                    }
                }
            }
        }
    }

    fun startSaveExport(request: PageExportRequest) {
        pendingExportRequest[0] = request
        if (request.pageCount == 1) {
            exportSaveFileLauncher.launch(
                exportFileName(
                    documentName,
                    request.firstPage,
                    pageCount,
                    strings.exportFallbackBase
                )
            )
        } else {
            exportSaveTreeLauncher.launch(null)
        }
    }

    // Annotated-copy export: the user picks a NEW destination PDF via
    // SAF CreateDocument; the source document is never written to.
    // PDFium embeds the annotations as vector annotations in the copy.
    val annotationExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destination ->
        val snapshot = pendingAnnotationExport[0]
        pendingAnnotationExport[0] = null
        val activeSession = session
        val controller = annotationController
        if (destination == null || snapshot == null || activeSession == null) {
            return@rememberLauncherForActivityResult
        }
        if (controller.exportBusy) return@rememberLauncherForActivityResult
        controller.exportBusy = true
        scope.launch {
            var completedWrite = false
            try {
                // Page sizes for annotated pages only: cache first,
                // otherwise ask the session (and fill the cache).
                val pageSizes = HashMap<Int, PdfiumPageSize>()
                for (page in snapshot.map { it.pageIndex }.distinct()) {
                    val cached = pageCache.pageSizes[page]
                    pageSizes[page] = cached ?: activeSession.pageSize(page)
                        .also { pageCache.pageSizes[page] = it }
                }
                val vectorAnnotations = toPdfiumAnnotations(snapshot, pageSizes)
                val descriptor = withContext(Dispatchers.IO) {
                    context.contentResolver
                        .openFileDescriptor(destination, "wt")
                } ?: throw java.io.IOException("Destination unavailable")
                // Ownership of the descriptor transfers to PDFium,
                // which closes it on success and failure alike.
                val result = activeSession.exportAnnotatedCopy(
                    descriptor, vectorAnnotations
                )
                completedWrite = true
                if (session === activeSession) {
                    val noteCount = snapshot.count {
                        it.kind ==
                            com.wathiq.pdfstudio.core.storage.annotations
                                .AnnotationKind.NOTE
                    }
                    controller.feedback = if (isArabic) {
                        buildString {
                            append(
                                "تم تصدير نسخة PDF فيها " +
                                    "${result.annotationCount} تعليق " +
                                    "(${(result.bytesWritten / 1024).coerceAtLeast(1)} ك.ب). " +
                                    "الملف الأصلي لم يتغير."
                            )
                            if (noteCount > 0) {
                                append(
                                    " تنبيه: ظهرت علامات الملاحظات " +
                                        "($noteCount) في النسخة، لكن نصها " +
                                        "يبقى داخل التطبيق فقط."
                                )
                            }
                        }
                    } else {
                        buildString {
                            append(
                                "Exported a PDF copy with " +
                                    "${result.annotationCount} annotations. " +
                                    "The original file is unchanged."
                            )
                            if (noteCount > 0) {
                                append(
                                    " Note markers ($noteCount) are in " +
                                        "the copy, but their text stays " +
                                        "in the app."
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (session === activeSession) {
                    controller.feedback = if (isArabic) {
                        "تعذّر تصدير نسخة PDF المعلّقة. " +
                            "الملف الأصلي لم يتغير، وتعليقاتك محفوظة."
                    } else {
                        "The annotated PDF copy couldn't be exported. " +
                            "The original is unchanged and your " +
                            "annotations are saved."
                    }
                }
            } finally {
                if (!completedWrite) {
                    // Remove the partial destination this export created.
                    try {
                        withContext(NonCancellable + Dispatchers.IO) {
                            DocumentsContract.deleteDocument(
                                context.contentResolver, destination
                            )
                        }
                    } catch (e: Exception) {
                        // Provider may not support delete.
                    }
                }
                controller.exportBusy = false
            }
        }
    }

    fun startAnnotationExport() {
        val snapshot = annotationController.annotations
        if (snapshot.isEmpty() || annotationController.exportBusy) return
        pendingAnnotationExport[0] = snapshot
        val base = (documentName ?: strings.exportFallbackBase)
            .removeSuffix(".pdf").removeSuffix(".PDF")
        annotationExportLauncher.launch(
            if (isArabic) "$base-معلّق.pdf" else "$base-annotated.pdf"
        )
    }

    fun fixSignaturePlacement(exportAfter: Boolean) {
        val placement = signaturePlacement ?: return
        val batch = signatureToAnnotations(placement)
        if (batch.isEmpty()) {
            signatureFeedback = if (isArabic) {
                "هذا التوقيع فارغ ولا يمكن إدراجه."
            } else {
                "This signature is empty and can't be placed."
            }
            return
        }
        annotationController.addAnnotations(batch)
        signaturePlacement = null
        if (exportAfter) {
            startAnnotationExport()
        } else {
            signatureFeedback = if (isArabic) {
                "ثُبّت التوقيع المرئي على الصفحة. صدّر نسخة PDF المعلّقة لدمجه في ملف جديد."
            } else {
                "Visual signature fixed on the page. Export the annotated PDF copy to embed it in a new file."
            }
        }
    }

    // Derive the visible page (largest overlap) and the prefetch window
    // from the list layout. currentPage is observed only; it never drives
    // scrolling, so there is no feedback loop while the user scrolls.
    LaunchedEffect(listState, session, pageCount) {
        if (session == null || pageCount <= 0) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            val derived = when {
                visible.isEmpty() -> null
                !listState.canScrollForward && listState.canScrollBackward ->
                    visible.last().index
                else -> visible.firstOrNull {
                    it.offset + it.size > info.viewportStartOffset + 1
                }?.index ?: visible.first().index
            }?.coerceIn(0, pageCount - 1)
            val radius = if (zoom > 1.5f) 1 else PREFETCH_RADIUS
            val window = if (visible.isEmpty()) {
                (0..minOf(radius, pageCount - 1)).toSet()
            } else {
                val first = (visible.first().index - radius).coerceAtLeast(0)
                val last = (visible.last().index + radius).coerceAtMost(pageCount - 1)
                (first..last).toSet()
            }
            Triple(derived, window, visible.map { it.index }.toSet()) to listState.isScrollInProgress
        }.distinctUntilChanged().collect { (triple, scrolling) ->
            val (derived, window, visibleSet) = triple
            // A manual scroll cancels any navigation indicator override;
            // animated navigation keeps it via pendingTargetPage.
            if (scrolling && pendingTargetPage == null) {
                pageIndicatorOverride = null
            }
            val override = pageIndicatorOverride
            if (override != null) {
                currentPage = override
            } else if (derived != null) {
                currentPage = derived
            }
            desiredPages = window
            visiblePages = visibleSet
        }
    }

    fun navigateToPage(target: Int, offsetFraction: Float = 0f) {
        if (pageCount <= 0) return
        val clamped = target.coerceIn(0, pageCount - 1)
        val from = pendingTargetPage ?: currentPage
        pendingTargetPage = clamped
        pageIndicatorOverride = clamped
        val generation = ++navGeneration[0]
        navJob[0]?.cancel()
        navJob[0] = scope.launch {
            try {
                val availableWidthPx = (viewportWidthPx -
                    with(density) { 32.dp.roundToPx() }).coerceAtLeast(1)
                val itemHeightPx = availableWidthPx * zoom /
                    pageCache.aspectRatio(clamped)
                val offsetPx = (offsetFraction.coerceIn(0f, 1f) * itemHeightPx -
                    viewportHeightPx / 3f).roundToInt().coerceAtLeast(0)
                if (abs(clamped - from) <= 2) {
                    listState.animateScrollToItem(clamped, offsetPx)
                } else {
                    // Far jump: instant, so intermediate pages are not
                    // composed/rendered on the way.
                    listState.scrollToItem(clamped, offsetPx)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (generation == navGeneration[0]) pendingTargetPage = null
            }
        }
    }

    fun changeZoom(newZoom: Float) {
        if (newZoom == zoom) return
        // Anchor on the page crossing the viewport centre and the fraction
        // of it at the centre, so zooming does not lose the reading spot.
        val info = listState.layoutInfo
        val centreY = (info.viewportStartOffset + info.viewportEndOffset) / 2
        val anchor = info.visibleItemsInfo.firstOrNull {
            centreY in it.offset until (it.offset + it.size)
        } ?: info.visibleItemsInfo.firstOrNull()
        val anchorPage = anchor?.index ?: currentPage
        val fractionY = if (anchor != null && anchor.size > 0) {
            ((centreY - anchor.offset).toFloat() / anchor.size).coerceIn(0f, 1f)
        } else {
            0f
        }
        val oldContentWidthPx = maxOf(
            viewportWidthPx,
            ((viewportWidthPx - with(density) { 32.dp.roundToPx() }).coerceAtLeast(1) * zoom)
                .roundToInt() + with(density) { 32.dp.roundToPx() }
        )
        val fractionX = if (oldContentWidthPx > 0) {
            (horizontalScrollState.value + viewportWidthPx / 2f) / oldContentWidthPx
        } else {
            0.5f
        }
        zoom = newZoom
        zoomJob[0]?.cancel()
        zoomJob[0] = scope.launch {
            // New item heights derive from the same aspect ratios, so the
            // anchored fraction maps directly onto the new height.
            val paddingPx = with(density) { 32.dp.roundToPx() }
            val availableWidthPx = (viewportWidthPx - paddingPx).coerceAtLeast(1)
            val displayWidthPx = availableWidthPx * newZoom
            val itemHeightPx = displayWidthPx / pageCache.aspectRatio(anchorPage)
            val offsetPx = (fractionY * itemHeightPx +
                with(density) { 16.dp.roundToPx() } - viewportHeightPx / 2f)
                .roundToInt().coerceAtLeast(0)
            try {
                listState.scrollToItem(anchorPage, offsetPx)
                val newContentWidthPx = maxOf(
                    viewportWidthPx,
                    displayWidthPx.roundToInt() + paddingPx
                )
                val targetX = (fractionX * newContentWidthPx - viewportWidthPx / 2f)
                    .roundToInt()
                    .coerceIn(0, (newContentWidthPx - viewportWidthPx).coerceAtLeast(0))
                horizontalScrollState.scrollTo(targetX)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Anchoring is best-effort; the derived page indicator
                // settles on whatever is visible.
            }
        }
    }

    fun navigateToSearchHit(index: Int) {
        if (searchHits.isEmpty()) return
        val wrapped = ((index % searchHits.size) + searchHits.size) % searchHits.size
        activeSearchHit = wrapped
        val hit = searchHits[wrapped]
        val pageSize = pageCache.pageSizes[hit.pageIndex]
        val firstRect = hit.rects.firstOrNull()
        val fraction = if (pageSize != null && firstRect != null &&
            pageSize.heightPoints > 0f
        ) {
            ((pageSize.heightPoints - firstRect.top) / pageSize.heightPoints)
                .coerceIn(0f, 1f)
        } else {
            0f
        }
        navigateToPage(hit.pageIndex, fraction)
    }

    fun closeSearch() {
        searchGeneration[0]++
        searchOpen = false
        searchQuery = ""
        searchHits = emptyList()
        activeSearchHit = -1
        isSearching = false
        searchTruncated = false
        searchFailed = false
    }

    fun deleteBookmark(page: Int) {
        val key = documentKey
        if (key == null) {
            bookmarkFeedback = strings.bookmarkUnavailable
            return
        }
        if (bookmarkBusy || page !in 0 until pageCount) return
        val previous = bookmarks
        if (previous.none { it.pageIndex == page }) return
        val opSession = session
        bookmarkBusy = true
        bookmarks = previous.filterNot { it.pageIndex == page }
        scope.launch {
            try {
                bookmarkRepository.removeBookmark(key, page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Roll back only if still showing the same document; the
                // stored bookmark was never removed.
                if (documentKey == key && session === opSession) {
                    bookmarks = previous
                    bookmarkFeedback = strings.bookmarkDeleteFailed
                }
            } finally {
                if (session === opSession) bookmarkBusy = false
            }
        }
    }

    fun toggleCurrentPageBookmark() {
        if (session == null || pageCount <= 0 || isOpening || bookmarkBusy) return
        if (documentKey == null) {
            bookmarkFeedback = strings.bookmarkUnavailable
            return
        }
        val page = (pendingTargetPage ?: currentPage)
        if (page !in 0 until pageCount) {
            bookmarkFeedback = strings.bookmarkPageOutOfRange
            return
        }
        if (bookmarks.any { it.pageIndex == page }) {
            deleteBookmark(page)
        } else {
            bookmarkDialogPage = page
        }
    }

    BackHandler(enabled = searchOpen) { closeSearch() }

    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    // Search runs one page at a time through the same Actor FIFO as
    // rendering. Changing the query, closing search, replacing the
    // document, or leaving the screen cancels this effect; a generation
    // check also prevents a stale page result from being published.
    LaunchedEffect(session, searchOpen, searchQuery) {
        val activeSession = session
        val query = searchQuery.trim()
        val generation = ++searchGeneration[0]
        searchHits = emptyList()
        activeSearchHit = -1
        searchTruncated = false
        searchFailed = false
        if (!searchOpen || activeSession == null || query.isEmpty()) {
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        try {
            delay(350)
            if (generation != searchGeneration[0]) return@LaunchedEffect
            val collected = ArrayList<ReaderSearchHit>()
            var truncated = false
            var navigatedToFirst = false
            for (page in 0 until activeSession.pageCount) {
                if (generation != searchGeneration[0]) return@LaunchedEffect
                val result = activeSession.searchPage(page, query)
                if (generation != searchGeneration[0]) return@LaunchedEffect
                if (result.truncated) truncated = true
                if (result.matches.isNotEmpty()) {
                    if (pageCache.pageSizes[page] == null) {
                        val size = activeSession.pageSize(page)
                        if (generation != searchGeneration[0]) {
                            return@LaunchedEffect
                        }
                        pageCache.pageSizes[page] = size
                        if (size.heightPoints > 0f) {
                            val aspect = size.widthPoints / size.heightPoints
                            if (aspect.isFinite()) {
                                pageCache.aspectRatios[page] =
                                    aspect.coerceIn(0.05f, 20f)
                            }
                        }
                    }
                    for (match in result.matches) {
                        if (collected.size >= MAX_SEARCH_HITS) {
                            truncated = true
                            break
                        }
                        collected.add(ReaderSearchHit(page, match))
                    }
                    searchHits = collected.toList()
                    searchTruncated = truncated
                    if (!navigatedToFirst && collected.isNotEmpty()) {
                        navigatedToFirst = true
                        activeSearchHit = 0
                        val first = collected.first()
                        val size = pageCache.pageSizes[first.pageIndex]
                        val rect = first.rects.firstOrNull()
                        val fraction = if (size != null && rect != null &&
                            size.heightPoints > 0f
                        ) {
                            ((size.heightPoints - rect.top) /
                                size.heightPoints).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        navigateToPage(first.pageIndex, fraction)
                    }
                    if (collected.size >= MAX_SEARCH_HITS) {
                        if (page < activeSession.pageCount - 1) {
                            truncated = true
                            searchTruncated = true
                        }
                        break
                    }
                }
                // Periodically yield so a queued render request can enter
                // the Actor FIFO between search pages.
                if (page % 8 == 7) delay(1)
            }
            if (generation == searchGeneration[0]) {
                searchHits = collected.toList()
                searchTruncated = truncated
                if (activeSearchHit < 0 && collected.isNotEmpty()) {
                    activeSearchHit = 0
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (generation == searchGeneration[0]) searchFailed = true
        } finally {
            if (generation == searchGeneration[0]) isSearching = false
        }
    }

    // Single sequential render scheduler. PDFium work is serialised by the
    // Actor FIFO anyway; sending one request at a time keeps the queue
    // free of stale pages, so cancellation is simply "do not send the
    // next one" and a visible page never waits behind abandoned work.
    LaunchedEffect(session, zoom, viewportWidthPx, isOpening, schedulerRestart) {
        val activeSession = session ?: return@LaunchedEffect
        if (viewportWidthPx <= 0 || isOpening) return@LaunchedEffect
        // A new size is a new attempt for pages that failed at the old one.
        pageCache.pageErrors.clear()
        // Let a burst of zoom taps settle before rendering at the new size;
        // cached pages stay on screen stretched meanwhile.
        delay(100)
        val paddingPx = with(density) { 32.dp.roundToPx() }
        val availableWidthPx = (viewportWidthPx - paddingPx).coerceAtLeast(1)
        while (true) {
            val window = desiredPages.ifEmpty { setOf(currentPage) }
                .filter { it in 0 until pageCount }
                .toSet()
            val centre = currentPage
            val neededWidth = neededRenderWidthPx(availableWidthPx, zoom, pageCache)
            val target = window
                .filter { page ->
                    if (page in pageCache.pageErrors) return@filter false
                    if ((pageCache.pages[page]?.satisfiedWidthPx ?: 0) >= neededWidth) {
                        return@filter false
                    }
                    if (page in visiblePages) return@filter true
                    // Prefetch only what the byte budget can actually hold;
                    // rendering a page that eviction would drop immediately
                    // would loop forever. It renders once it is visible.
                    val aspect = pageCache.aspectRatio(page)
                    val estHeight = minOf(neededWidth / aspect, MAX_RENDER_HEIGHT_PX.toFloat())
                    val estimate = (neededWidth * estHeight * 4).toLong()
                    val existing = pageCache.pages[page]?.bitmap?.allocationByteCount ?: 0
                    pageCache.cachedBytes - existing + estimate <= pageCache.byteBudget
                }
                .minWithOrNull(
                    compareBy<Int> { abs(it - centre) }.thenByDescending { it }
                )
            if (target == null) {
                delay(60)
                continue
            }
            pageCache.loadingPages[target] = true
            try {
                val (bitmap, aspect, renderWidth) = withContext(Dispatchers.Default) {
                    val pageSize = activeSession.pageSize(target)
                    pageCache.pageSizes[target] = pageSize
                    val rawAspect = if (pageSize.heightPoints > 0f) {
                        pageSize.widthPoints / pageSize.heightPoints
                    } else {
                        DEFAULT_ASPECT_RATIO
                    }
                    val aspectRatio = if (rawAspect.isFinite()) {
                        rawAspect.coerceIn(0.05f, 20f)
                    } else {
                        DEFAULT_ASPECT_RATIO
                    }
                    var renderWidthPx = neededRenderWidthPx(availableWidthPx, zoom, pageCache)
                    var renderHeightPx = (renderWidthPx / aspectRatio).roundToInt()
                        .coerceAtLeast(1)
                    if (renderHeightPx > MAX_RENDER_HEIGHT_PX) {
                        renderHeightPx = MAX_RENDER_HEIGHT_PX
                        renderWidthPx = (renderHeightPx * aspectRatio).roundToInt()
                            .coerceIn(1, MAX_RENDER_WIDTH_PX)
                    }
                    val rendered = activeSession.renderPage(
                        target, renderWidthPx, renderHeightPx
                    )
                    val renderedBitmap = Bitmap.createBitmap(
                        rendered.argbPixels,
                        rendered.widthPx,
                        rendered.heightPx,
                        Bitmap.Config.ARGB_8888
                    )
                    Triple(renderedBitmap, aspectRatio, neededWidth)
                }
                pageCache.aspectRatios[target] = aspect
                if (pageCache.aspectRatios.size == 1) {
                    pageCache.defaultAspectRatio = aspect
                }
                // Re-read the window at publish time: the user may have
                // moved far away during a long render.
                val freshCentre = currentPage
                if (abs(target - freshCentre) <= PREFETCH_RADIUS + 2 ||
                    target in visiblePages
                ) {
                    val pinned = visiblePages
                        .flatMap { listOf(it - 1, it, it + 1) }
                        .filter { it in 0 until pageCount }
                        .toSet()
                    val kept = pageCache.put(
                        target, CachedPage(bitmap, renderWidth), freshCentre, pinned
                    )
                    if (!kept) {
                        // Evicted immediately despite the budget gate (visible
                        // pages alone exceed it): do not re-render in a loop.
                        pageCache.pageErrors[target] = PdfiumError.UNKNOWN
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                // Shed everything except the visible neighbours and render
                // smaller from now on; the page shows a local error/retry.
                pageCache.clearBitmapsExcept(visiblePages)
                pageCache.renderScale = (pageCache.renderScale * 0.75f).coerceAtLeast(0.25f)
                pageCache.pageErrors[target] = PdfiumError.UNKNOWN
            } catch (e: PdfiumActorException) {
                if (e.error == PdfiumError.INVALID_HANDLE) {
                    // Session lost unexpectedly: one document-level dialog,
                    // and stop scheduling instead of failing every page.
                    if (!activeSession.isClosed) {
                        errorMessage = strings.renderErrorFor(e.error)
                    }
                    return@LaunchedEffect
                }
                pageCache.pageErrors[target] = e.error
            } catch (e: Exception) {
                pageCache.pageErrors[target] = PdfiumError.UNKNOWN
            } finally {
                pageCache.loadingPages.remove(target)
            }
        }
    }

    val searchHighlightsByPage = remember(searchHits, activeSearchHit) {
        searchHits.withIndex().groupBy(
            keySelector = { it.value.pageIndex },
            valueTransform = { it.value.rects to (it.index == activeSearchHit) }
        )
    }

    Scaffold(
        topBar = {
            if (searchOpen) {
                Surface(
                    color = ReaderPalette.Navy,
                    shadowElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .readerBarBackground()
                            .statusBarsPadding()
                            .height(68.dp)
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ReaderChromeButton(
                            icon = Icons.Filled.Close,
                            description = strings.closeSearch,
                            onClick = { closeSearch() }
                        )
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it.takeSearchQueryLimit()
                            },
                            placeholder = { Text(strings.searchHint) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = ReaderPalette.OnNavy,
                                unfocusedTextColor = ReaderPalette.OnNavy,
                                focusedBorderColor = ReaderPalette.Teal,
                                unfocusedBorderColor = ReaderPalette.StrokeOnNavy,
                                focusedContainerColor = ReaderPalette.ChipOnNavy,
                                unfocusedContainerColor = ReaderPalette.ChipOnNavy,
                                cursorColor = ReaderPalette.Teal,
                                focusedPlaceholderColor = ReaderPalette.MutedOnNavy,
                                unfocusedPlaceholderColor = ReaderPalette.MutedOnNavy
                            ),
                            trailingIcon = if (searchQuery.isNotEmpty()) {
                                {
                                    ReaderChromeButton(
                                        icon = Icons.Filled.Close,
                                        description = strings.clearSearch,
                                        onClick = { searchQuery = "" }
                                    )
                                }
                            } else {
                                null
                            },
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Search
                            ),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    if (searchHits.isNotEmpty()) {
                                        navigateToSearchHit(
                                            if (activeSearchHit < 0) 0
                                            else activeSearchHit + 1
                                        )
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(searchFocusRequester)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        if (isSearching) {
                            CircularProgressIndicator(
                                color = ReaderPalette.Teal,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .size(20.dp)
                            )
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = ReaderPalette.ChipOnNavy
                            ) {
                                Text(
                                    text = if (searchHits.isEmpty()) "0 / 0"
                                    else "${activeSearchHit + 1} / ${searchHits.size}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ReaderPalette.OnNavy,
                                    modifier = Modifier
                                        .semantics {
                                            contentDescription =
                                                strings.searchResultsLabel(
                                                    if (searchHits.isEmpty()) 0
                                                    else activeSearchHit + 1,
                                                    searchHits.size
                                                )
                                        }
                                        .padding(
                                            horizontal = 8.dp, vertical = 5.dp
                                        )
                                )
                            }
                        }
                        ReaderChromeButton(
                            icon = Icons.Filled.KeyboardArrowUp,
                            description = strings.previousResult,
                            onClick = { navigateToSearchHit(activeSearchHit - 1) },
                            enabled = searchHits.isNotEmpty()
                        )
                        ReaderChromeButton(
                            icon = Icons.Filled.KeyboardArrowDown,
                            description = strings.nextResult,
                            onClick = { navigateToSearchHit(activeSearchHit + 1) },
                            enabled = searchHits.isNotEmpty()
                        )
                    }
                }
            } else {
                val effectivePage = pendingTargetPage ?: currentPage
                val currentPageBookmarked =
                    bookmarks.any { it.pageIndex == effectivePage }
                Surface(color = ReaderPalette.Navy, shadowElevation = 8.dp) {
                    Column(
                        modifier = Modifier
                            .readerBarBackground()
                            .statusBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ReaderChromeButton(
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                description = strings.back,
                                onClick = onNavigateBack
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = documentName ?: strings.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ReaderPalette.OnNavy,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                ReaderPageSubtitle(
                                    text = if (session != null && pageCount > 0) {
                                        "${strings.pageLabel(effectivePage)} / $pageCount"
                                    } else {
                                        strings.title
                                    }
                                )
                            }
                            // Only the most-used actions stay on the bar
                            // (bookmark toggle + search, each >=48dp) so
                            // the title keeps its width on narrow
                            // screens; every secondary action lives in
                            // the overflow menu below, unchanged.
                            ReaderChromeButton(
                                icon = if (currentPageBookmarked) {
                                    Icons.Filled.Bookmark
                                } else {
                                    Icons.Outlined.BookmarkBorder
                                },
                                description = if (currentPageBookmarked) {
                                    strings.removeBookmark
                                } else {
                                    strings.addBookmark
                                },
                                onClick = { toggleCurrentPageBookmark() },
                                enabled = session != null && pageCount > 0 &&
                                    !isOpening && !bookmarkBusy,
                                active = currentPageBookmarked,
                                selected = currentPageBookmarked
                            )
                            ReaderChromeButton(
                                icon = Icons.Filled.AutoAwesome,
                                description = if (isArabic) {
                                    "وثيق AI — مساعد المستند"
                                } else {
                                    "Wathiq AI — document assistant"
                                },
                                onClick = { assistantOpen = true },
                                enabled = session != null && pageCount > 0 && !isOpening,
                                active = assistantOpen,
                                selected = assistantOpen
                            )
                            ReaderChromeButton(
                                icon = Icons.Filled.Search,
                                description = strings.search,
                                onClick = { searchOpen = true },
                                enabled = session != null && pageCount > 0 && !isOpening
                            )
                            Box {
                                ReaderChromeButton(
                                    icon = Icons.Filled.MoreVert,
                                    description = strings.moreActions,
                                    onClick = { overflowMenuOpen = true },
                                    active = overflowMenuOpen,
                                    stateLabel = strings.moreActionsState(
                                        overflowMenuOpen
                                    )
                                )
                                ReaderOverflowMenu(
                                    expanded = overflowMenuOpen,
                                    onDismiss = { overflowMenuOpen = false }
                                ) {
                                    ReaderOverflowMenuItem(
                                        icon = Icons.Filled.Bookmarks,
                                        label = strings.bookmarks,
                                        description = if (bookmarks.isEmpty()) {
                                            strings.bookmarks
                                        } else {
                                            "${strings.bookmarks} " +
                                                "(${bookmarks.size})"
                                        },
                                        trailingText = if (bookmarks.isEmpty()) {
                                            null
                                        } else {
                                            "${bookmarks.size}"
                                        },
                                        onClick = {
                                            overflowMenuOpen = false
                                            if (documentKey == null) {
                                                bookmarkFeedback =
                                                    strings.bookmarkUnavailable
                                            } else {
                                                showBookmarksDialog = true
                                            }
                                        },
                                        enabled = session != null &&
                                            pageCount > 0 && !isOpening
                                    )
                                    ReaderOverflowMenuItem(
                                        icon = when (pageAppearanceMode) {
                                            PageAppearanceMode.ORIGINAL ->
                                                Icons.Filled.LightMode
                                            PageAppearanceMode.NIGHT ->
                                                Icons.Filled.DarkMode
                                            PageAppearanceMode.SEPIA ->
                                                Icons.Filled.WbSunny
                                        },
                                        label = strings.appearance,
                                        description = strings
                                            .switchAppearanceLabel(
                                                pageAppearanceMode
                                            ),
                                        trailingText = strings
                                            .appearanceModeName(
                                                pageAppearanceMode
                                            ),
                                        onClick = {
                                            overflowMenuOpen = false
                                            cycleAppearanceMode()
                                        }
                                    )
                                    ReaderOverflowDivider()
                                    ReaderOverflowMenuItem(
                                        icon = Icons.Filled.Share,
                                        label = strings.exportShare,
                                        onClick = {
                                            overflowMenuOpen = false
                                            showExportDialog = true
                                        },
                                        enabled = session != null &&
                                            pageCount > 0 && !isOpening &&
                                            !isExporting
                                    )
                                    ReaderOverflowMenuItem(
                                        icon = Icons.Filled.FolderOpen,
                                        label = strings.openFile,
                                        onClick = {
                                            overflowMenuOpen = false
                                            openDocumentLauncher.launch(
                                                arrayOf("application/pdf")
                                            )
                                        },
                                        enabled = !isOpening && !isExporting
                                    )
                                }
                            }
                        }
                        if (session != null && pageCount > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    (effectivePage + 1).toFloat() / pageCount
                                },
                                color = ReaderPalette.Teal,
                                trackColor = ReaderPalette.ChipOnNavy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (session != null && pageCount > 0) {
              Column {
                if (signaturePlacement != null) {
                    Surface(color = ReaderPalette.NavyTeal, shadowElevation = 6.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isArabic) {
                                    "اسحب التوقيع لتحريكه، واسحب المقبض لتغيير حجمه"
                                } else {
                                    "Drag to move, drag the handle to resize"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = ReaderPalette.OnNavy,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { signaturePlacement = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(
                                    if (isArabic) "إلغاء" else "Cancel",
                                    color = ReaderPalette.MutedOnNavy
                                )
                            }
                            TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { fixSignaturePlacement(false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(
                                    if (isArabic) "تثبيت" else "Fix",
                                    color = ReaderPalette.Teal
                                )
                            }
                            Button(
                                onClick = { fixSignaturePlacement(true) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ReaderPalette.Teal,
                                    contentColor = ReaderPalette.NavyDeep
                                ),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(if (isArabic) "تثبيت وتصدير PDF" else "Fix & export PDF")
                            }
                        }
                    }
                }
                if (annotationsOpen) {
                    AnnotationToolbar(
                        controller = annotationController,
                        isArabic = isArabic,
                        onExportPdf = { startAnnotationExport() },
                        onClose = {
                            annotationsOpen = false
                            annotationController.selectTool(AnnotationTool.OFF)
                        }
                    )
                }
                Surface(color = ReaderPalette.Navy, shadowElevation = 10.dp) {
                    Column(
                        modifier = Modifier
                            .readerBarBackground()
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            ReaderPill {
                                ReaderChromeButton(
                                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    description = strings.previousPage,
                                    onClick = {
                                        navigateToPage(
                                            (pendingTargetPage ?: currentPage) - 1
                                        )
                                    },
                                    enabled = (pendingTargetPage ?: currentPage) > 0
                                )
                                TextButton(
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = readerAccent()
                                    ),
                                    onClick = { showGoToPageDialog = true },
                                    contentPadding = PaddingValues(
                                        horizontal = 8.dp, vertical = 0.dp
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .semantics(mergeDescendants = true) {
                                            contentDescription =
                                                "${strings.goToPage}, " +
                                                    "${strings.pageLabel(currentPage)}" +
                                                    " / $pageCount"
                                        }
                                ) {
                                    Text(
                                        text = "${currentPage + 1} / $pageCount",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = ReaderPalette.OnNavy
                                    )
                                }
                                ReaderChromeButton(
                                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    description = strings.nextPage,
                                    onClick = {
                                        navigateToPage(
                                            (pendingTargetPage ?: currentPage) + 1
                                        )
                                    },
                                    enabled = (pendingTargetPage ?: currentPage) <
                                        pageCount - 1
                                )
                            }
                            ReaderPill {
                                ReaderChromeButton(
                                    icon = Icons.Filled.ZoomOut,
                                    description = strings.zoomOut,
                                    onClick = {
                                        changeZoom(
                                            ZOOM_STEPS.lastOrNull {
                                                it < zoom - 0.001f
                                            } ?: zoom
                                        )
                                    },
                                    enabled = zoom > ZOOM_STEPS.first()
                                )
                                Text(
                                    text = "${(zoom * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = ReaderPalette.OnNavy,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .width(44.dp)
                                        .semantics {
                                            contentDescription =
                                                strings.zoomLevelLabel(
                                                    (zoom * 100).roundToInt()
                                                )
                                        }
                                )
                                ReaderChromeButton(
                                    icon = Icons.Filled.ZoomIn,
                                    description = strings.zoomIn,
                                    onClick = {
                                        changeZoom(
                                            ZOOM_STEPS.firstOrNull {
                                                it > zoom + 0.001f
                                            } ?: zoom
                                        )
                                    },
                                    enabled = zoom < ZOOM_STEPS.last()
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReaderLabeledAction(
                                icon = Icons.Filled.Gesture,
                                label = if (isArabic) "التوقيع" else "Sign",
                                description = if (isArabic) {
                                    "التوقيع المرئي"
                                } else {
                                    "Visual signature"
                                },
                                onClick = {
                                    if (!annotationController.available) {
                                        signatureFeedback = if (isArabic) {
                                            "التوقيع غير متاح لهذا المستند بعد."
                                        } else {
                                            "Signing isn't available for this document yet."
                                        }
                                    } else {
                                        showSignatureDialog = true
                                    }
                                },
                                enabled = session != null && pageCount > 0 && !isOpening,
                                active = signaturePlacement != null,
                                modifier = Modifier.weight(1f)
                            )
                            ReaderLabeledAction(
                                icon = Icons.Filled.Draw,
                                label = if (isArabic) "التعليقات" else "Annotate",
                                description = if (isArabic) {
                                    "التعليقات والرسم"
                                } else {
                                    "Annotations"
                                },
                                onClick = {
                                    annotationsOpen = !annotationsOpen
                                    if (!annotationsOpen) {
                                        annotationController
                                            .selectTool(AnnotationTool.OFF)
                                    }
                                },
                                active = annotationsOpen,
                                selected = annotationsOpen,
                                modifier = Modifier.weight(1f)
                            )
                            ReaderLabeledAction(
                                icon = Icons.Filled.Tune,
                                label = if (isArabic) "المظهر" else "Appearance",
                                description = "${strings.appearance}: " +
                                    strings.appearanceModeName(
                                        pageAppearanceMode
                                    ),
                                onClick = { showAppearanceDialog = true },
                                active = pageAppearanceMode !=
                                    PageAppearanceMode.ORIGINAL,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
              }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .onSizeChanged { viewportWidthPx = it.width; viewportHeightPx = it.height }
        ) {
            when {
                session == null && !isOpening -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (readerIsDarkTheme()) {
                                    ReaderPalette.BackdropDark
                                } else {
                                    ReaderPalette.BackdropLight
                                }
                            )
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = ReaderPalette.Navy,
                            shadowElevation = 8.dp,
                            modifier = Modifier.size(104.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.PictureAsPdf,
                                    contentDescription = null,
                                    modifier = Modifier.size(52.dp),
                                    tint = ReaderPalette.Teal
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Text(
                            text = strings.emptyTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = readerDialogTitle(),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = strings.emptyBody,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(
                            onClick = { openDocumentLauncher.launch(arrayOf("application/pdf")) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ReaderPalette.TealStrong,
                                contentColor = ReaderPalette.OnNavy
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.height(52.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FolderOpen,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(strings.openFile)
                        }
                    }
                }
                else -> {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = when (pageAppearanceMode) {
                            PageAppearanceMode.ORIGINAL ->
                                if (readerIsDarkTheme()) {
                                    ReaderPalette.BackdropDark
                                } else {
                                    ReaderPalette.BackdropLight
                                }
                            PageAppearanceMode.NIGHT -> ReaderPalette.BackdropNight
                            PageAppearanceMode.SEPIA -> ReaderPalette.BackdropSepia
                        }
                    ) {
                        // One shared horizontal scroll for the whole column
                        // (zoom > 100% pans all pages together); vertical
                        // scrolling stays lazy, composing only near pages.
                        val contentWidthDp = with(density) {
                            val availableWidthPx =
                                (viewportWidthPx - 32.dp.roundToPx()).coerceAtLeast(1)
                            maxOf(
                                viewportWidthPx,
                                (availableWidthPx * zoom).roundToInt() +
                                    32.dp.roundToPx()
                            ).toDp()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(
                                    horizontalScrollState,
                                    enabled = !annotationController.scrollLocked && signaturePlacement == null
                                )
                        ) {
                            LazyColumn(
                                state = listState,
                                userScrollEnabled =
                                    !annotationController.scrollLocked &&
                                        signaturePlacement == null,
                                modifier = Modifier
                                    .width(contentWidthDp)
                                    .fillMaxSize(),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                items(count = pageCount, key = { it }) { pageIndex ->
                                    ReaderPageItem(
                                        pageIndex = pageIndex,
                                        cache = pageCache,
                                        zoom = zoom,
                                        viewportWidthPx = viewportWidthPx,
                                        strings = strings,
                                        appearanceMode = pageAppearanceMode,
                                        colorFilter = pageColorFilter,
                                        highlights = searchHighlightsByPage[pageIndex]
                                            .orEmpty(),
                                        annotationController = annotationController,
                                        signaturePlacement = signaturePlacement,
                                        onSignatureRectChange = { rect ->
                                            signaturePlacement =
                                                signaturePlacement?.copy(rect = rect)
                                        },
                                        onRetry = {
                                            pageCache.pageErrors.remove(pageIndex)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (searchOpen && searchQuery.isNotBlank() &&
                (searchFailed || searchTruncated ||
                    (!isSearching && searchHits.isEmpty()))
            ) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(12.dp),
                    shape = CircleShape,
                    color = ReaderPalette.Navy,
                    contentColor = ReaderPalette.OnNavy,
                    border = BorderStroke(1.dp, ReaderPalette.Teal),
                    shadowElevation = 8.dp
                ) {
                    Text(
                        text = when {
                            searchFailed -> strings.searchFailed
                            searchTruncated -> strings.resultsTruncated
                            else -> strings.noResults
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = ReaderPalette.OnNavy,
                        modifier = Modifier.padding(
                            horizontal = 16.dp, vertical = 10.dp
                        )
                    )
                }
            }

            if (isOpening) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = ReaderPalette.Navy,
                    contentColor = ReaderPalette.OnNavy,
                    border = BorderStroke(1.dp, ReaderPalette.StrokeOnNavy),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            color = ReaderPalette.Teal,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = strings.opening,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ReaderPalette.OnNavy
                        )
                    }
                }
            }
        }
    }

    AnnotationDialogs(controller = annotationController, isArabic = isArabic)

    if (showSignatureDialog) {
        SignatureLibraryDialog(
            isArabic = isArabic,
            saved = savedSignatures,
            onDismiss = { showSignatureDialog = false },
            onSelect = { annotationController.selectTool(AnnotationTool.OFF); beginSignaturePlacement(it) },
            onSave = { signature ->
                scope.launch {
                    try {
                        if (!signatureRepository.save(signature)) {
                            signatureFeedback = if (isArabic) {
                                "تعذّر حفظ التوقيع (ربما بلغت الحد الأقصى)."
                            } else {
                                "The signature couldn't be saved (limit reached?)."
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        signatureFeedback = if (isArabic) {
                            "تعذّر حفظ التوقيع."
                        } else {
                            "The signature couldn't be saved."
                        }
                    }
                }
            },
            onDelete = { id ->
                scope.launch {
                    try {
                        signatureRepository.delete(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        signatureFeedback = if (isArabic) {
                            "تعذّر حذف التوقيع."
                        } else {
                            "The signature couldn't be deleted."
                        }
                    }
                }
            }
        )
    }

    signatureFeedback?.let { message ->
        AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
            onDismissRequest = { signatureFeedback = null },
            title = {
                Text(if (isArabic) "التوقيع المرئي" else "Visual signature")
            },
            text = { Text(message) },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { signatureFeedback = null }) {
                    Text(if (isArabic) "حسناً" else "OK")
                }
            }
        )
    }

    if (annotationController.exportBusy) {
        AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
            onDismissRequest = { },
            title = {
                Text(
                    if (isArabic) "تصدير نسخة PDF" else "Exporting PDF copy"
                )
            },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = ReaderPalette.TealStrong, modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        if (isArabic) {
                            "جارٍ إنشاء نسخة فيها تعليقاتك…"
                        } else {
                            "Creating a copy with your annotations…"
                        }
                    )
                }
            },
            confirmButton = { }
        )
    }

    if (showGoToPageDialog && pageCount > 0) {
        var pageInput by remember(session) {
            mutableStateOf(((pendingTargetPage ?: currentPage) + 1).toString())
        }
        val targetPage = pageInput.toIntOrNull()
        val isValid = targetPage != null && targetPage in 1..pageCount
        AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
            onDismissRequest = { showGoToPageDialog = false },
            title = { Text(strings.goToPage) },
            text = {
                OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
                    value = pageInput,
                    onValueChange = { input ->
                        pageInput = input.filter { it.isDigit() }.take(6)
                    },
                    label = { Text(strings.pageNumber) },
                    suffix = { Text("/ $pageCount") },
                    singleLine = true,
                    isError = pageInput.isNotEmpty() && !isValid,
                    supportingText = {
                        if (pageInput.isNotEmpty() && !isValid) {
                            Text(strings.pageOutOfRange)
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                    onClick = {
                        val page = targetPage
                        if (page != null && page in 1..pageCount) {
                            navigateToPage(page - 1)
                            showGoToPageDialog = false
                        }
                    },
                    enabled = isValid
                ) {
                    Text(strings.go)
                }
            },
            dismissButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { showGoToPageDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    val passwordUri = pendingPasswordUri
    if (passwordUri != null) {
        var passwordInput by remember(passwordUri, passwordWasWrong) { mutableStateOf("") }
        AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
            onDismissRequest = {
                if (!isOpening) {
                    pendingPasswordUri = null
                    passwordWasWrong = false
                    if (session == null) assistantPending = false
                }
            },
            icon = {
                Icon(imageVector = Icons.Filled.Lock, contentDescription = null)
            },
            title = { Text(strings.passwordTitle) },
            text = {
                Column {
                    Text(
                        text = strings.passwordBody,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text(strings.password) },
                        singleLine = true,
                        isError = passwordWasWrong,
                        supportingText = {
                            if (passwordWasWrong) {
                                Text(strings.wrongPassword)
                            }
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                    onClick = {
                        val entered = passwordInput
                        passwordInput = ""
                        // Retry with a fresh descriptor; openAsync wipes the
                        // password byte array after the attempt.
                        openDocument(passwordUri, entered)
                    },
                    enabled = passwordInput.isNotEmpty() && !isOpening
                ) {
                    Text(strings.open)
                }
            },
            dismissButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                    onClick = {
                        passwordInput = ""
                        pendingPasswordUri = null
                        passwordWasWrong = false
                        if (session == null) assistantPending = false
                    },
                    enabled = !isOpening
                ) {
                    Text(strings.cancel)
                }
            }
        )
    }

    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    val namingPage = bookmarkDialogPage
    if (namingPage != null) {
        var bookmarkNameInput by remember(session, namingPage) {
            mutableStateOf(strings.pageLabel(namingPage))
        }
        var bookmarkNameError by remember(session, namingPage) {
            mutableStateOf<String?>(null)
        }
        var isSavingBookmark by remember(session, namingPage) { mutableStateOf(false) }
        fun saveBookmark() {
            if (isSavingBookmark || bookmarkBusy) return
            val key = documentKey
            if (key == null) {
                bookmarkNameError = strings.bookmarkUnavailable
                return
            }
            if (namingPage !in 0 until pageCount) {
                bookmarkNameError = strings.bookmarkPageOutOfRange
                return
            }
            val name = bookmarkNameInput.trim().takeBookmarkNameLimit()
            if (name.isEmpty()) {
                bookmarkNameError = strings.bookmarkNameEmpty
                return
            }
            if (bookmarks.any { it.pageIndex == namingPage }) {
                bookmarkNameError = strings.bookmarkAlreadyExists
                return
            }
            val bookmark = PdfBookmark(
                pageIndex = namingPage,
                name = name,
                createdAtEpochMs = System.currentTimeMillis()
            )
            val previous = bookmarks
            val opSession = session
            isSavingBookmark = true
            bookmarkBusy = true
            bookmarkNameError = null
            bookmarks = (previous + bookmark).sortedBy { it.pageIndex }
            scope.launch {
                try {
                    val added = bookmarkRepository.addBookmark(key, bookmark)
                    if (documentKey != key || session !== opSession) {
                        return@launch
                    }
                    if (added) {
                        bookmarkDialogPage = null
                    } else {
                        // Repository refused (e.g. duplicate): undo the
                        // optimistic insert and say so in the dialog.
                        bookmarks = previous
                        bookmarkNameError = strings.bookmarkSaveRefused
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (documentKey == key && session === opSession) {
                        bookmarks = previous
                        bookmarkNameError = strings.bookmarkSaveFailed
                    }
                } finally {
                    if (session === opSession) {
                        isSavingBookmark = false
                        bookmarkBusy = false
                    }
                }
            }
        }
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = {
                    if (!isSavingBookmark) bookmarkDialogPage = null
                },
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.BookmarkBorder,
                        contentDescription = null
                    )
                },
                title = { Text(strings.addBookmark) },
                text = {
                    Column {
                        Text(
                            text = strings.pageLabel(namingPage),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
                            value = bookmarkNameInput,
                            onValueChange = { input ->
                                bookmarkNameInput = input.takeBookmarkNameLimit()
                                bookmarkNameError = null
                            },
                            label = { Text(strings.bookmarkName) },
                            singleLine = true,
                            isError = bookmarkNameError != null,
                            supportingText = {
                                val error = bookmarkNameError
                                if (error != null) {
                                    Text(error)
                                } else {
                                    Text(
                                        "${bookmarkNameInput.length} / " +
                                            "$MAX_BOOKMARK_NAME_LENGTH"
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { saveBookmark() }
                            ),
                            enabled = !isSavingBookmark,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                        onClick = { saveBookmark() },
                        enabled = !isSavingBookmark &&
                            bookmarkNameInput.isNotBlank()
                    ) {
                        if (isSavingBookmark) {
                            CircularProgressIndicator(color = ReaderPalette.TealStrong, 
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(strings.save)
                    }
                },
                dismissButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                        onClick = { bookmarkDialogPage = null },
                        enabled = !isSavingBookmark
                    ) {
                        Text(strings.cancel)
                    }
                }
            )
        }
    }

    if (showBookmarksDialog) {
        val sortedBookmarks = bookmarks.sortedBy { it.pageIndex }
        val effectivePage = pendingTargetPage ?: currentPage
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { showBookmarksDialog = false },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Bookmarks,
                        contentDescription = null
                    )
                },
                title = {
                    Text(
                        if (sortedBookmarks.isEmpty()) {
                            strings.bookmarks
                        } else {
                            "${strings.bookmarks} (${sortedBookmarks.size})"
                        }
                    )
                },
                text = {
                    if (sortedBookmarks.isEmpty()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BookmarkBorder,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = strings.noBookmarks,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(
                                items = sortedBookmarks,
                                key = { it.pageIndex }
                            ) { bookmark ->
                                val isCurrentPage =
                                    bookmark.pageIndex == effectivePage
                                Surface(
                                    color = if (isCurrentPage) {
                                        readerAccent().copy(alpha = 0.16f)
                                    } else {
                                        Color.Transparent
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (bookmark.pageIndex in
                                                0 until pageCount
                                            ) {
                                                showBookmarksDialog = false
                                                navigateToPage(bookmark.pageIndex)
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp,
                                            vertical = 8.dp
                                        ),
                                        verticalAlignment =
                                            Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (isCurrentPage) {
                                                Icons.Filled.Bookmark
                                            } else {
                                                Icons.Outlined.BookmarkBorder
                                            },
                                            contentDescription = null,
                                            tint = if (isCurrentPage) {
                                                readerAccent()
                                            } else {
                                                MaterialTheme.colorScheme
                                                    .onSurfaceVariant
                                            }
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = bookmark.name.ifBlank {
                                                    strings.pageLabel(
                                                        bookmark.pageIndex
                                                    )
                                                },
                                                style = MaterialTheme.typography
                                                    .bodyLarge,
                                                fontWeight = if (isCurrentPage) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (isCurrentPage) {
                                                    strings.pageLabel(
                                                        bookmark.pageIndex
                                                    ) + " \u00B7 " +
                                                        strings.currentPageMark
                                                } else {
                                                    strings.pageLabel(
                                                        bookmark.pageIndex
                                                    )
                                                },
                                                style = MaterialTheme.typography
                                                    .bodySmall,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                deleteBookmark(bookmark.pageIndex)
                                            },
                                            enabled = !bookmarkBusy
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Delete,
                                                contentDescription = strings
                                                    .deleteBookmarkLabel(
                                                        bookmark.name,
                                                        bookmark.pageIndex
                                                    ),
                                                tint = MaterialTheme.colorScheme
                                                    .error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { showBookmarksDialog = false }) {
                        Text(strings.close)
                    }
                }
            )
        }
    }

    bookmarkFeedback?.let { message ->
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { bookmarkFeedback = null },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Bookmarks,
                        contentDescription = null
                    )
                },
                title = { Text(strings.bookmarks) },
                text = { Text(message) },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { bookmarkFeedback = null }) {
                        Text(strings.ok)
                    }
                }
            )
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        if (showAppearanceDialog) {
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { showAppearanceDialog = false },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Brightness6,
                        contentDescription = null
                    )
                },
                title = { Text(strings.appearance) },
                text = {
                    Column {
                        for (mode in PageAppearanceMode.entries) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { applyAppearanceMode(mode) }
                                    .padding(vertical = 4.dp)
                            ) {
                                RadioButton(colors = RadioButtonDefaults.colors(selectedColor = readerAccent()), 
                                    selected = pageAppearanceMode == mode,
                                    onClick = { applyAppearanceMode(mode) }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = strings.appearanceModeName(mode),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = strings.pageBrightness,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${(pageBrightness * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        Slider(colors = SliderDefaults.colors(thumbColor = readerAccent(), activeTrackColor = readerAccent()), 
                            value = pageBrightness,
                            onValueChange = { value ->
                                appearanceTouched[0] = true
                                pageBrightness = sanitizePageBrightness(value)
                            },
                            onValueChangeFinished = {
                                savePageBrightness(pageBrightness)
                            },
                            valueRange = PAGE_BRIGHTNESS_MIN..PAGE_BRIGHTNESS_MAX
                        )
                    }
                },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { showAppearanceDialog = false }) {
                        Text(strings.close)
                    }
                }
            )
        }

        appearanceFeedback?.let { message ->
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { appearanceFeedback = null },
                title = { Text(strings.appearance) },
                text = { Text(message) },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { appearanceFeedback = null }) {
                        Text(strings.ok)
                    }
                }
            )
        }
    }

    if (showExportDialog && session != null && pageCount > 0) {
        val effectivePage = pendingTargetPage ?: currentPage
        var rangeSelected by remember(session, showExportDialog) {
            mutableStateOf(false)
        }
        var fromInput by remember(session, showExportDialog) {
            mutableStateOf((effectivePage + 1).toString())
        }
        var toInput by remember(session, showExportDialog) {
            mutableStateOf((effectivePage + 1).toString())
        }
        var quality by remember(session, showExportDialog) {
            mutableStateOf(PageExportQuality.HIGH)
        }
        val request = if (rangeSelected) {
            validPageRange(
                fromInput.toIntOrNull(), toInput.toIntOrNull(),
                pageCount, quality
            )
        } else {
            validPageRange(
                effectivePage + 1, effectivePage + 1, pageCount, quality
            )
        }
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { showExportDialog = false },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = null
                    )
                },
                title = { Text(strings.exportShare) },
                text = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { rangeSelected = false }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(colors = RadioButtonDefaults.colors(selectedColor = readerAccent()), 
                                selected = !rangeSelected,
                                onClick = { rangeSelected = false }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = strings.exportCurrentPage +
                                    " (${strings.pageLabel(effectivePage)})",
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { rangeSelected = true }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(colors = RadioButtonDefaults.colors(selectedColor = readerAccent()), 
                                selected = rangeSelected,
                                onClick = { rangeSelected = true }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = strings.exportRange,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                        if (rangeSelected) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
                                    value = fromInput,
                                    onValueChange = { input ->
                                        fromInput = input
                                            .filter { it.isDigit() }.take(6)
                                    },
                                    label = { Text(strings.exportFrom) },
                                    singleLine = true,
                                    isError = request == null,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
                                    value = toInput,
                                    onValueChange = { input ->
                                        toInput = input
                                            .filter { it.isDigit() }.take(6)
                                    },
                                    label = { Text(strings.exportTo) },
                                    suffix = { Text("/ $pageCount") },
                                    singleLine = true,
                                    isError = request == null,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (request == null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = strings.exportRangeInvalid,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = strings.exportQuality,
                            style = MaterialTheme.typography.titleSmall
                        )
                        for (option in PageExportQuality.entries) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { quality = option }
                                    .padding(vertical = 2.dp)
                            ) {
                                RadioButton(colors = RadioButtonDefaults.colors(selectedColor = readerAccent()), 
                                    selected = quality == option,
                                    onClick = { quality = option }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = strings.exportQualityName(option),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Row {
                        TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                            onClick = {
                                val valid = request ?: return@TextButton
                                showExportDialog = false
                                startSaveExport(valid)
                            },
                            enabled = request != null && !isExporting
                        ) {
                            Text(strings.exportSaveAction)
                        }
                        TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                            onClick = {
                                val valid = request ?: return@TextButton
                                showExportDialog = false
                                startShareExport(valid)
                            },
                            enabled = request != null && !isExporting
                        ) {
                            Text(strings.exportShareAction)
                        }
                    }
                },
                dismissButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { showExportDialog = false }) {
                        Text(strings.cancel)
                    }
                }
            )
        }
    }

    if (isExporting) {
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { /* Cancel via the button only. */ },
                title = { Text(strings.exporting) },
                text = {
                    Column {
                        LinearProgressIndicator(
                            color = ReaderPalette.TealStrong,
                            trackColor = ReaderPalette.BackdropLight,
                            progress = {
                                if (exportTotal <= 0) 0f
                                else exportCompleted.toFloat() / exportTotal
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = strings.exportProgress(
                                exportCompleted, exportTotal
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                        onClick = { exportJob[0]?.cancel() }
                    ) {
                        Text(strings.cancel)
                    }
                }
            )
        }
    }

    exportFeedback?.let { message ->
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { exportFeedback = null },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = null
                    )
                },
                title = { Text(strings.exportShare) },
                text = { Text(message) },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { exportFeedback = null }) {
                        Text(strings.ok)
                    }
                }
            )
        }
    }

    errorMessage?.let { message ->
        AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
            onDismissRequest = { errorMessage = null },
            title = { Text(strings.errorTitle) },
            text = { Text(message) },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = {
                    errorMessage = null
                    schedulerRestart++
                }) {
                    Text(strings.ok)
                }
            }
        )
    }

    // Wathiq AI panel overlays the reader; closing it returns to the
    // exact reading position, and citation chips jump to their page.
    val assistantSession = session
    if (assistantOpen && assistantSession != null && pageCount > 0) {
        AssistantPanel(
            session = assistantSession,
            documentKey = documentKey,
            documentName = documentName,
            pageCount = pageCount,
            currentPage = pendingTargetPage ?: currentPage,
            isArabic = isArabic,
            isPasswordProtected = documentPasswordProtected,
            onClose = { assistantOpen = false },
            onJumpToPage = { page ->
                assistantOpen = false
                navigateToPage(page)
            }
        )
    }
}


private fun neededRenderWidthPx(
    availableWidthPx: Int,
    zoom: Float,
    cache: ReaderPageCache
): Int = (availableWidthPx * zoom * cache.renderScale).roundToInt()
    .coerceIn(1, MAX_RENDER_WIDTH_PX)

@Composable
private fun ReaderPageItem(
    pageIndex: Int,
    cache: ReaderPageCache,
    zoom: Float,
    viewportWidthPx: Int,
    strings: ReaderStrings,
    appearanceMode: PageAppearanceMode,
    colorFilter: ColorFilter?,
    highlights: List<Pair<List<PdfiumSearchRect>, Boolean>>,
    annotationController: AnnotationUiController,
    signaturePlacement: SignaturePlacement? = null,
    onSignatureRectChange: (NormalizedRect) -> Unit = {},
    onRetry: () -> Unit
) {
    val density = LocalDensity.current
    val aspectRatio = cache.aspectRatio(pageIndex)
    val cached = cache.pages[pageIndex]
    val error = cache.pageErrors[pageIndex]
    val isLoading = cache.loadingPages[pageIndex] == true
    val displayWidthDp = with(density) {
        val availableWidthPx = (viewportWidthPx - 32.dp.roundToPx()).coerceAtLeast(1)
        (availableWidthPx * zoom).toDp()
    }
    val pageBackground = when (appearanceMode) {
        PageAppearanceMode.ORIGINAL -> Color.White
        PageAppearanceMode.NIGHT -> Color(0xFF181818)
        PageAppearanceMode.SEPIA -> Color(0xFFF7F0DD)
    }
    val placeholderContentColor = when (appearanceMode) {
        PageAppearanceMode.ORIGINAL ->
            MaterialTheme.colorScheme.onSurfaceVariant
        PageAppearanceMode.NIGHT -> Color(0xFFC9CED6)
        PageAppearanceMode.SEPIA -> Color(0xFF5D4A2F)
    }
    Surface(
        color = pageBackground,
        shadowElevation = 10.dp,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(
            1.dp,
            when (appearanceMode) {
                PageAppearanceMode.ORIGINAL -> Color(0xFFB9CBD8)
                PageAppearanceMode.NIGHT -> Color(0xFF2A3B4D)
                PageAppearanceMode.SEPIA -> Color(0xFFC9B78F)
            }
        ),
        modifier = Modifier
            .width(displayWidthDp)
            .aspectRatio(aspectRatio)
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (cached != null) {
                // Display-time colour treatment of the page bitmap
                // only. Search highlights are a sibling Canvas drawn
                // afterwards, so they keep their exact colours, and
                // the cached bitmap/document are never modified.
                Image(
                    bitmap = cached.bitmap.asImageBitmap(),
                    contentDescription = strings.pageLabel(pageIndex),
                    contentScale = ContentScale.FillBounds,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize()
                )
            }
            val pageSize = cache.pageSizes[pageIndex]
            if (highlights.isNotEmpty() && pageSize != null &&
                pageSize.widthPoints > 0f && pageSize.heightPoints > 0f
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    for ((rects, isActive) in highlights) {
                        for (rect in rects) {
                            val left = (rect.left / pageSize.widthPoints)
                                .coerceIn(0f, 1f) * size.width
                            val right = (rect.right / pageSize.widthPoints)
                                .coerceIn(0f, 1f) * size.width
                            val top = (1f - rect.top / pageSize.heightPoints)
                                .coerceIn(0f, 1f) * size.height
                            val bottom =
                                (1f - rect.bottom / pageSize.heightPoints)
                                    .coerceIn(0f, 1f) * size.height
                            val rectSize = Size(
                                (right - left).coerceAtLeast(1f),
                                (bottom - top).coerceAtLeast(1f)
                            )
                            drawRect(
                                color = if (isActive) {
                                    Color(0xFFFF9800).copy(alpha = 0.55f)
                                } else {
                                    Color(0xFFFFEB3B).copy(alpha = 0.40f)
                                },
                                topLeft = Offset(left, top),
                                size = rectSize
                            )
                            if (isActive) {
                                drawRect(
                                    color = Color(0xFFE65100),
                                    topLeft = Offset(left, top),
                                    size = rectSize,
                                    style = Stroke(width = 2f)
                                )
                            }
                        }
                    }
                }
            }
            // Annotations sit over the page bitmap (normalized coords,
            // so zoom/scroll/rotation keep them glued to the page) and
            // under the loading/error overlays.
            AnnotationLayer(
                pageIndex = pageIndex,
                aspectRatio = aspectRatio,
                controller = annotationController
            )
            SignaturePlacementLayer(
                pageIndex = pageIndex,
                placement = signaturePlacement,
                onRectChange = onSignatureRectChange
            )
            when {
                error != null && cached == null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = strings.pageLabel(pageIndex),
                            style = MaterialTheme.typography.titleSmall,
                            color = placeholderContentColor
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = strings.renderErrorFor(error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = placeholderContentColor,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(colors = ButtonDefaults.buttonColors(containerColor = ReaderPalette.TealStrong, contentColor = ReaderPalette.OnNavy), shape = RoundedCornerShape(14.dp), onClick = onRetry) { Text(strings.retry) }
                    }
                }
                cached == null -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (isLoading) {
                            CircularProgressIndicator(color = ReaderPalette.TealStrong, modifier = Modifier.size(28.dp))
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                        Text(
                            text = strings.pageLabel(pageIndex),
                            style = MaterialTheme.typography.bodyMedium,
                            color = placeholderContentColor
                        )
                    }
                }
                error != null -> {
                    Button(colors = ButtonDefaults.buttonColors(containerColor = ReaderPalette.TealStrong, contentColor = ReaderPalette.OnNavy), shape = RoundedCornerShape(14.dp), 
                        onClick = onRetry,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(12.dp)
                    ) { Text(strings.retry) }
                }
                isLoading -> {
                    CircularProgressIndicator(color = ReaderPalette.TealStrong, 
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .size(20.dp)
                    )
                }
            }
        }
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? =
    try {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) {
                cursor.getString(nameIndex)
            } else {
                null
            }
        }
    } catch (e: Exception) {
        null
    }
