package com.wathiq.pdfstudio.feature.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wathiq.pdfstudio.core.pdfium.PdfiumAnnotationRect
import com.wathiq.pdfstudio.core.pdfium.PdfiumPageSize
import com.wathiq.pdfstudio.core.pdfium.PdfiumPoint
import com.wathiq.pdfstudio.core.pdfium.PdfiumVectorAnnotation
import com.wathiq.pdfstudio.core.storage.annotations.AnnotationKind
import com.wathiq.pdfstudio.core.storage.annotations.AnnotationRepository
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedPoint
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedRect
import com.wathiq.pdfstudio.core.storage.annotations.PdfAnnotation
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Tools of the annotation toolbar. [OFF] means plain reading. */
internal enum class AnnotationTool {
    OFF, SELECT, INK, HIGHLIGHT, NOTE, ARROW, RECT, ELLIPSE, LINE;

    /** Drag tools: while one is active the page must not scroll. */
    val isDrawing: Boolean
        get() = this == INK || this == HIGHLIGHT || this == ARROW ||
            this == RECT || this == ELLIPSE || this == LINE
}

internal enum class HighlightMode { RECT, FREEHAND }

internal data class PendingNote(
    val pageIndex: Int,
    val point: NormalizedPoint,
    /** Non-null when editing an existing note instead of creating one. */
    val editingId: String? = null,
    val initialText: String = ""
)

private const val DRAFT_ID = "draft"
private const val MAX_UNDO_STEPS = 50
private const val MIN_SHAPE_SIZE_NORM = 0.004f
private const val MIN_LINE_LENGTH_NORM = 0.008f
private const val MAX_DRAFT_POINTS = 950

internal val ANNOTATION_COLORS: List<Int> = listOf(
    0xFF212121.toInt(), // black
    0xFFD32F2F.toInt(), // red
    0xFF1565C0.toInt(), // blue
    0xFF2E7D32.toInt(), // green
    0xFFEF6C00.toInt(), // orange
    0xFF6A1B9A.toInt(), // purple
    0xFFF9A825.toInt(), // yellow
    0xFF00838F.toInt() // teal
)

internal val ANNOTATION_STROKE_WIDTHS: List<Float> = listOf(0.0025f, 0.005f, 0.01f)

/**
 * UI state + persistence for annotations of one opened document.
 *
 * [documentKey] is the content fingerprint (see DocumentFingerprint), so
 * annotations are stored/restored per document content, not per URI.
 * Coordinates are normalized 0..1 over the displayed page box (top-left
 * origin), so they stay glued to the page across zoom, scroll and the
 * page's own rotation (the rendered box already reflects rotation).
 *
 * Undo/redo are snapshot stacks persisted through
 * [AnnotationRepository.replaceAnnotations]; a single mutex serialises
 * every write so rapid strokes cannot reorder.
 */
internal class AnnotationUiController(
    private val repository: AnnotationRepository,
    private val documentKey: String?,
    private val scope: CoroutineScope,
    private val isArabic: Boolean
) {
    val available: Boolean get() = documentKey != null

    var tool by mutableStateOf(AnnotationTool.OFF)
        private set
    var annotations by mutableStateOf<List<PdfAnnotation>>(emptyList())
        private set
    var draft by mutableStateOf<PdfAnnotation?>(null)
    var selectedId by mutableStateOf<String?>(null)
        private set
    var visible by mutableStateOf(true)
        private set
    var colorArgb by mutableStateOf(ANNOTATION_COLORS[1])
        private set
    var highlightColorArgb by mutableStateOf(ANNOTATION_COLORS[6])
        private set
    var strokeWidthNorm by mutableStateOf(ANNOTATION_STROKE_WIDTHS[1])
        private set
    var highlightMode by mutableStateOf(HighlightMode.RECT)
        private set
    var pendingNote by mutableStateOf<PendingNote?>(null)
    var feedback by mutableStateOf<String?>(null)

    private var undoStack by mutableStateOf<List<List<PdfAnnotation>>>(emptyList())
    private var redoStack by mutableStateOf<List<List<PdfAnnotation>>>(emptyList())
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** True while a drag-drawing tool is active: lock page scrolling. */
    val scrollLocked: Boolean get() = tool.isDrawing

    /** True while an annotated-copy export is running. */
    var exportBusy by mutableStateOf(false)

    private val writeMutex = Mutex()

    fun selectTool(newTool: AnnotationTool) {
        tool = newTool
        draft = null
        if (newTool != AnnotationTool.OFF) visible = true
        if (newTool == AnnotationTool.OFF) selectedId = null
    }

    fun setColor(argb: Int) {
        if (tool == AnnotationTool.HIGHLIGHT) highlightColorArgb = argb
        else colorArgb = argb
    }

    fun setStrokeWidth(norm: Float) {
        strokeWidthNorm = norm
    }

    fun selectHighlightMode(mode: HighlightMode) {
        highlightMode = mode
    }

    fun toggleVisible() {
        visible = !visible
    }

    /** Stored list arrived from the repository flow (restore / echo). */
    fun onStored(stored: List<PdfAnnotation>) {
        if (stored != annotations) annotations = stored
        if (selectedId != null && stored.none { it.id == selectedId }) {
            selectedId = null
        }
    }

    fun onLoadFailed() {
        feedback = if (isArabic) {
            "تعذّر تحميل تعليقات هذا المستند."
        } else {
            "Annotations for this document couldn't be loaded."
        }
    }

    /** A finished drag: assign a real id/time and persist. */
    fun commitDraft(finished: PdfAnnotation) {
        draft = null
        val key = documentKey ?: return
        val annotation = finished.copy(
            id = UUID.randomUUID().toString(),
            createdAtEpochMs = System.currentTimeMillis()
        )
        val before = annotations
        annotations = before + annotation
        selectedId = annotation.id
        persist(
            before = before,
            optimistic = annotations,
            recordUndo = true
        ) { repository.addAnnotation(key, annotation) }
    }

    /**
     * Adds a batch (e.g. one placed visual signature made of several ink
     * strokes) as a single undoable, persisted mutation.
     */
    fun addAnnotations(batch: List<PdfAnnotation>) {
        if (batch.isEmpty() || documentKey == null) return
        visible = true
        mutate(annotations + batch)
    }

    fun onTap(pageIndex: Int, point: NormalizedPoint, aspectRatio: Float) {
        when (tool) {
            AnnotationTool.NOTE -> pendingNote = PendingNote(pageIndex, point)
            AnnotationTool.SELECT -> {
                val hit = hitTestAnnotation(annotations, pageIndex, point, aspectRatio)
                selectedId = hit?.id
                if (hit != null && hit.kind == AnnotationKind.NOTE) {
                    pendingNote = PendingNote(
                        pageIndex = hit.pageIndex,
                        point = hit.points.firstOrNull() ?: point,
                        editingId = hit.id,
                        initialText = hit.text.orEmpty()
                    )
                }
            }
            else -> Unit
        }
    }

    fun saveNote(text: String) {
        val pending = pendingNote ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        pendingNote = null
        val editingId = pending.editingId
        if (editingId != null) {
            mutate(annotations.map {
                if (it.id == editingId) it.copy(text = trimmed) else it
            })
        } else {
            commitDraft(
                PdfAnnotation(
                    id = DRAFT_ID,
                    pageIndex = pending.pageIndex,
                    kind = AnnotationKind.NOTE,
                    colorArgb = opaque(colorArgb),
                    strokeWidthNorm = strokeWidthNorm,
                    points = listOf(pending.point),
                    text = trimmed,
                    createdAtEpochMs = 0L
                )
            )
        }
    }

    fun deleteSelected() {
        val id = selectedId ?: return
        selectedId = null
        if (pendingNote?.editingId == id) pendingNote = null
        mutate(annotations.filterNot { it.id == id })
    }

    fun deleteLast() {
        val last = annotations.lastOrNull() ?: return
        if (selectedId == last.id) selectedId = null
        mutate(annotations.dropLast(1))
    }

    fun undo() {
        val target = undoStack.lastOrNull() ?: return
        val current = annotations
        undoStack = undoStack.dropLast(1)
        redoStack = (redoStack + listOf(current)).takeLast(MAX_UNDO_STEPS)
        selectedId = null
        replaceAll(target, recordUndo = false) {
            // Restore the stacks if the write failed.
            undoStack = undoStack + listOf(target)
            redoStack = redoStack.dropLast(1)
        }
    }

    fun redo() {
        val target = redoStack.lastOrNull() ?: return
        val current = annotations
        redoStack = redoStack.dropLast(1)
        undoStack = (undoStack + listOf(current)).takeLast(MAX_UNDO_STEPS)
        selectedId = null
        replaceAll(target, recordUndo = false) {
            redoStack = redoStack + listOf(target)
            undoStack = undoStack.dropLast(1)
        }
    }


    private fun mutate(newList: List<PdfAnnotation>) = replaceAll(newList, recordUndo = true)

    private fun replaceAll(
        newList: List<PdfAnnotation>,
        recordUndo: Boolean,
        onFailure: () -> Unit = {}
    ) {
        val key = documentKey ?: return
        val before = annotations
        annotations = newList
        persist(before, newList, recordUndo, onFailure) {
            repository.replaceAnnotations(key, newList)
        }
    }

    private fun persist(
        before: List<PdfAnnotation>,
        optimistic: List<PdfAnnotation>,
        recordUndo: Boolean,
        onFailure: () -> Unit = {},
        write: suspend () -> Boolean
    ) {
        scope.launch {
            writeMutex.withLock {
                try {
                    if (write()) {
                        if (recordUndo) {
                            undoStack = (undoStack + listOf(before))
                                .takeLast(MAX_UNDO_STEPS)
                            redoStack = emptyList()
                        }
                    } else {
                        revert(before, optimistic)
                        onFailure()
                        feedback = if (isArabic) {
                            "تعذّر حفظ التعليق (ربما بلغت الحد الأقصى)."
                        } else {
                            "The annotation couldn't be saved (limit reached?)."
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    revert(before, optimistic)
                    onFailure()
                    feedback = if (isArabic) {
                        "تعذّر حفظ التعليقات."
                    } else {
                        "Annotations couldn't be saved."
                    }
                }
            }
        }
    }

    /** Roll back the optimistic list only if nothing newer replaced it. */
    private fun revert(before: List<PdfAnnotation>, optimistic: List<PdfAnnotation>) {
        if (annotations == optimistic) annotations = before
    }
}

internal fun opaque(argb: Int): Int = argb or 0xFF000000.toInt()

/** Translucent version of a palette colour for highlight fills/strokes. */
internal fun highlightArgb(argb: Int, freehand: Boolean): Int =
    (argb and 0x00FFFFFF) or ((if (freehand) 0x40 else 0x59) shl 24)

/**
 * Builds the (draft or final) annotation for a drag, or null when the
 * drag is too small to be a real shape. Pure, so it is unit-testable.
 */
internal fun annotationFromDrag(
    tool: AnnotationTool,
    highlightMode: HighlightMode,
    pageIndex: Int,
    colorArgb: Int,
    highlightColorArgb: Int,
    strokeWidthNorm: Float,
    points: List<NormalizedPoint>
): PdfAnnotation? {
    if (points.isEmpty()) return null
    val start = points.first()
    val end = points.last()
    fun base(kind: AnnotationKind) = PdfAnnotation(
        id = DRAFT_ID,
        pageIndex = pageIndex,
        kind = kind,
        colorArgb = opaque(colorArgb),
        strokeWidthNorm = strokeWidthNorm,
        createdAtEpochMs = 0L
    )
    return when (tool) {
        AnnotationTool.INK ->
            base(AnnotationKind.INK).copy(points = points)
        AnnotationTool.HIGHLIGHT -> when (highlightMode) {
            HighlightMode.RECT -> {
                val rect = normalizedRectOf(start, end)
                if (rect.right - rect.left < MIN_SHAPE_SIZE_NORM ||
                    rect.bottom - rect.top < MIN_SHAPE_SIZE_NORM
                ) {
                    null
                } else {
                    base(AnnotationKind.HIGHLIGHT).copy(
                        colorArgb = highlightArgb(highlightColorArgb, freehand = false),
                        rect = rect
                    )
                }
            }
            HighlightMode.FREEHAND ->
                if (points.size < 2) {
                    null
                } else {
                    base(AnnotationKind.HIGHLIGHT).copy(
                        colorArgb = highlightArgb(highlightColorArgb, freehand = true),
                        strokeWidthNorm = maxOf(strokeWidthNorm * 8f, 0.025f),
                        points = points
                    )
                }
        }
        AnnotationTool.ARROW, AnnotationTool.LINE -> {
            if (hypot(end.x - start.x, end.y - start.y) < MIN_LINE_LENGTH_NORM) {
                null
            } else {
                base(
                    if (tool == AnnotationTool.ARROW) AnnotationKind.ARROW
                    else AnnotationKind.LINE
                ).copy(points = listOf(start, end))
            }
        }
        AnnotationTool.RECT, AnnotationTool.ELLIPSE -> {
            val rect = normalizedRectOf(start, end)
            if (rect.right - rect.left < MIN_SHAPE_SIZE_NORM ||
                rect.bottom - rect.top < MIN_SHAPE_SIZE_NORM
            ) {
                null
            } else {
                base(
                    if (tool == AnnotationTool.RECT) AnnotationKind.RECT
                    else AnnotationKind.ELLIPSE
                ).copy(rect = rect)
            }
        }
        else -> null
    }
}

internal fun normalizedRectOf(a: NormalizedPoint, b: NormalizedPoint): NormalizedRect =
    NormalizedRect(
        left = minOf(a.x, b.x).coerceIn(0f, 1f),
        top = minOf(a.y, b.y).coerceIn(0f, 1f),
        right = maxOf(a.x, b.x).coerceIn(0f, 1f),
        bottom = maxOf(a.y, b.y).coerceIn(0f, 1f)
    )

/** Bounds of an annotation in normalized coordinates (for selection). */
internal fun annotationBounds(annotation: PdfAnnotation): NormalizedRect? {
    annotation.rect?.let { return it }
    if (annotation.points.isEmpty()) return null
    var left = 1f; var top = 1f; var right = 0f; var bottom = 0f
    for (point in annotation.points) {
        left = minOf(left, point.x); right = maxOf(right, point.x)
        top = minOf(top, point.y); bottom = maxOf(bottom, point.y)
    }
    return NormalizedRect(left, top, right, bottom)
}

/**
 * Nearest annotation on [pageIndex] within a touch threshold of [point],
 * or null. Distances are aspect-corrected so the threshold is round on
 * screen regardless of page shape. Later (topmost) annotations win ties.
 */
internal fun hitTestAnnotation(
    annotations: List<PdfAnnotation>,
    pageIndex: Int,
    point: NormalizedPoint,
    aspectRatio: Float
): PdfAnnotation? {
    val aspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
    fun scaled(p: NormalizedPoint) = Offset(p.x, p.y / aspect)
    val target = scaled(point)
    val threshold = 0.035f
    var best: PdfAnnotation? = null
    var bestDistance = threshold
    for (annotation in annotations) {
        if (annotation.pageIndex != pageIndex) continue
        val distance = annotationDistance(annotation, target, ::scaled)
        if (distance <= bestDistance) {
            bestDistance = distance
            best = annotation
        }
    }
    return best
}

private fun annotationDistance(
    annotation: PdfAnnotation,
    target: Offset,
    scaled: (NormalizedPoint) -> Offset
): Float {
    annotation.rect?.let { rect ->
        val left = rect.left; val right = rect.right
        val top = scaled(NormalizedPoint(0f, rect.top)).y
        val bottom = scaled(NormalizedPoint(0f, rect.bottom)).y
        val inside = target.x in left..right && target.y in top..bottom
        if (inside && (annotation.kind == AnnotationKind.HIGHLIGHT ||
                annotation.kind == AnnotationKind.NOTE)
        ) {
            return 0f
        }
        // Distance to the rectangle outline (rect/ellipse selection).
        val dx = maxOf(left - target.x, 0f, target.x - right)
        val dy = maxOf(top - target.y, 0f, target.y - bottom)
        if (dx > 0f || dy > 0f) return hypot(dx, dy)
        return minOf(
            target.x - left, right - target.x,
            target.y - top, bottom - target.y
        )
    }
    val points = annotation.points.map(scaled)
    if (points.isEmpty()) return Float.MAX_VALUE
    if (points.size == 1) return hypot(target.x - points[0].x, target.y - points[0].y)
    var min = Float.MAX_VALUE
    for (i in 0 until points.size - 1) {
        min = minOf(min, pointSegmentDistance(target, points[i], points[i + 1]))
    }
    return min
}

private fun pointSegmentDistance(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lengthSquared = dx * dx + dy * dy
    val t = if (lengthSquared == 0f) {
        0f
    } else {
        (((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
    }
    return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
}

/**
 * Converts stored annotations to PDFium vector annotations in PDF page
 * points (origin bottom-left, y up): x = xNorm * widthPoints,
 * y = (1 - yNorm) * heightPoints, rect top/bottom flipped accordingly.
 * Kinds the export API has no primitive for become ink paths: ellipse
 * (sampled outline), line/arrow (polyline with arrow head), freehand
 * highlight (thick translucent ink) and note (pin marker only — the
 * note text itself is not embedded by this API and stays in the app).
 * Annotations whose page size is missing/invalid are skipped.
 */
internal fun toPdfiumAnnotations(
    annotations: List<PdfAnnotation>,
    pageSizes: Map<Int, PdfiumPageSize>
): List<PdfiumVectorAnnotation> {
    val result = ArrayList<PdfiumVectorAnnotation>(annotations.size)
    for (annotation in annotations) {
        val size = pageSizes[annotation.pageIndex] ?: continue
        val width = size.widthPoints
        val height = size.heightPoints
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
            continue
        }
        fun point(p: NormalizedPoint) =
            PdfiumPoint(p.x * width, (1f - p.y) * height)
        fun rect(r: NormalizedRect): PdfiumAnnotationRect? {
            val left = r.left * width
            val right = r.right * width
            val top = (1f - r.top) * height
            val bottom = (1f - r.bottom) * height
            return if (left < right && bottom < top) {
                PdfiumAnnotationRect(left, top, right, bottom)
            } else {
                null
            }
        }
        val strokePoints = (annotation.strokeWidthNorm * width)
            .coerceIn(0.1f, 144f)
        fun ink(points: List<PdfiumPoint>, argb: Int = annotation.colorArgb,
                stroke: Float = strokePoints) =
            PdfiumVectorAnnotation.Ink(annotation.pageIndex, points, argb, stroke)
        when (annotation.kind) {
            AnnotationKind.INK ->
                if (annotation.points.isNotEmpty()) {
                    result += ink(annotation.points.map(::point))
                }
            AnnotationKind.HIGHLIGHT -> {
                val r = annotation.rect?.let(::rect)
                if (r != null) {
                    result += PdfiumVectorAnnotation.Highlight(
                        annotation.pageIndex, r, annotation.colorArgb
                    )
                } else if (annotation.points.size >= 2) {
                    result += ink(annotation.points.map(::point))
                }
            }
            AnnotationKind.RECT ->
                annotation.rect?.let(::rect)?.let { r ->
                    result += PdfiumVectorAnnotation.Rectangle(
                        pageIndex = annotation.pageIndex,
                        rect = r,
                        strokeArgb = annotation.colorArgb,
                        strokeWidthPoints = strokePoints,
                        fillArgb = null
                    )
                }
            AnnotationKind.ELLIPSE ->
                annotation.rect?.let { r ->
                    val cx = (r.left + r.right) / 2f
                    val cy = (r.top + r.bottom) / 2f
                    val rx = (r.right - r.left) / 2f
                    val ry = (r.bottom - r.top) / 2f
                    val steps = 48
                    val outline = (0..steps).map { i ->
                        val angle = (i.toFloat() / steps) * 2f * Math.PI.toFloat()
                        point(
                            NormalizedPoint(
                                cx + rx * cos(angle),
                                cy + ry * sin(angle)
                            )
                        )
                    }
                    result += ink(outline)
                }
            AnnotationKind.LINE ->
                if (annotation.points.size == 2) {
                    result += ink(annotation.points.map(::point))
                }
            AnnotationKind.ARROW ->
                if (annotation.points.size == 2) {
                    val start = point(annotation.points[0])
                    val end = point(annotation.points[1])
                    val angle = atan2(end.y - start.y, end.x - start.x)
                    val head = maxOf(strokePoints * 4f, width * 0.022f)
                    fun headPoint(spread: Float) = PdfiumPoint(
                        end.x + head * cos(angle + spread),
                        end.y + head * sin(angle + spread)
                    )
                    result += ink(
                        listOf(
                            start, end,
                            headPoint(2.75f), end, headPoint(-2.75f)
                        )
                    )
                }
            AnnotationKind.NOTE -> {
                val anchor = annotation.points.firstOrNull()
                    ?: annotation.rect?.let { NormalizedPoint(it.left, it.top) }
                if (anchor != null) {
                    val center = point(anchor)
                    val radius = maxOf(8f, width * 0.017f)
                    val steps = 32
                    val circle = (0..steps).map { i ->
                        val angle = (i.toFloat() / steps) * 2f * Math.PI.toFloat()
                        PdfiumPoint(
                            center.x + radius * cos(angle),
                            center.y + radius * sin(angle)
                        )
                    }
                    // Pin outline + tail, then a centre dot. Note text
                    // is not embedded by the export API.
                    result += ink(
                        circle + listOf(
                            PdfiumPoint(center.x, center.y - radius * 1.7f),
                            PdfiumPoint(
                                center.x - radius * 0.55f,
                                center.y - radius * 0.75f
                            )
                        )
                    )
                    result += ink(
                        listOf(center),
                        stroke = (radius * 0.8f).coerceIn(0.1f, 144f)
                    )
                }
            }
        }
    }
    return result
}

/**
 * Draws this page's annotations (plus the live draft) over the page box
 * and, only while a tool is active, captures touches. With the tool
 * [AnnotationTool.OFF] there is no pointerInput at all, so reading,
 * scrolling and zoom behave exactly as before.
 */
@Composable
internal fun AnnotationLayer(
    pageIndex: Int,
    aspectRatio: Float,
    controller: AnnotationUiController
) {
    val tool = controller.tool
    val pageAnnotations = if (controller.visible) {
        controller.annotations.filter { it.pageIndex == pageIndex }
    } else {
        emptyList()
    }
    val draft = controller.draft?.takeIf { it.pageIndex == pageIndex }
    val selectedId = controller.selectedId

    val gestureModifier = when {
        tool == AnnotationTool.OFF -> Modifier
        tool == AnnotationTool.SELECT || tool == AnnotationTool.NOTE ->
            Modifier.pointerInput(tool, pageIndex) {
                detectTapGestures { offset ->
                    controller.onTap(
                        pageIndex,
                        NormalizedPoint(
                            (offset.x / size.width).coerceIn(0f, 1f),
                            (offset.y / size.height).coerceIn(0f, 1f)
                        ),
                        aspectRatio
                    )
                }
            }
        else -> Modifier.pointerInput(
            tool, pageIndex, controller.colorArgb,
            controller.highlightColorArgb, controller.strokeWidthNorm,
            controller.highlightMode
        ) {
            awaitPointerEventScope {
                while (true) {
                    val downEvent = awaitPointerEvent()
                    if (downEvent.type != PointerEventType.Press) continue
                    val down = downEvent.changes.firstOrNull() ?: continue
                    down.consume()
                    fun normalized(offset: Offset) = NormalizedPoint(
                        (offset.x / size.width).coerceIn(0f, 1f),
                        (offset.y / size.height).coerceIn(0f, 1f)
                    )
                    fun build(points: List<NormalizedPoint>) = annotationFromDrag(
                        tool = tool,
                        highlightMode = controller.highlightMode,
                        pageIndex = pageIndex,
                        colorArgb = controller.colorArgb,
                        highlightColorArgb = controller.highlightColorArgb,
                        strokeWidthNorm = controller.strokeWidthNorm,
                        points = points
                    )
                    val points = mutableListOf(normalized(down.position))
                    var lastPx = down.position
                    controller.draft = build(points)
                    var cancelled = false
                    var finished = false
                    while (!finished) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (change == null) {
                            cancelled = true
                            break
                        }
                        change.consume()
                        when (event.type) {
                            PointerEventType.Move -> {
                                val freehand = tool == AnnotationTool.INK ||
                                    (tool == AnnotationTool.HIGHLIGHT &&
                                        controller.highlightMode ==
                                        HighlightMode.FREEHAND)
                                if (freehand) {
                                    if (hypot(
                                            change.position.x - lastPx.x,
                                            change.position.y - lastPx.y
                                        ) >= 2f &&
                                        points.size < MAX_DRAFT_POINTS
                                    ) {
                                        points += normalized(change.position)
                                        lastPx = change.position
                                    }
                                } else if (points.size == 1) {
                                    points += normalized(change.position)
                                } else {
                                    points[points.lastIndex] =
                                        normalized(change.position)
                                }
                                controller.draft = build(points)
                            }
                            PointerEventType.Release -> finished = true
                            PointerEventType.Exit -> {
                                cancelled = true
                                finished = true
                            }
                            else -> Unit
                        }
                    }
                    val result = if (cancelled) null else build(points)
                    controller.draft = null
                    if (result != null) controller.commitDraft(result)
                }
            }
        }
    }

    Canvas(modifier = Modifier.fillMaxSize().then(gestureModifier)) {
        for (annotation in pageAnnotations) {
            drawAnnotation(annotation)
            if (annotation.id == selectedId) drawSelection(annotation)
        }
        draft?.let { drawAnnotation(it) }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.offsetOf(
    point: NormalizedPoint
): Offset = Offset(point.x * size.width, point.y * size.height)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAnnotation(
    annotation: PdfAnnotation
) {
    val color = Color(annotation.colorArgb)
    val strokePx = (annotation.strokeWidthNorm * size.width).coerceAtLeast(1f)
    val stroke = Stroke(
        width = strokePx,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round
    )
    when (annotation.kind) {
        AnnotationKind.INK, AnnotationKind.HIGHLIGHT -> {
            annotation.rect?.let { rect ->
                drawRect(
                    color = color,
                    topLeft = Offset(rect.left * size.width, rect.top * size.height),
                    size = Size(
                        (rect.right - rect.left) * size.width,
                        (rect.bottom - rect.top) * size.height
                    )
                )
            }
            if (annotation.points.isNotEmpty()) {
                if (annotation.points.size == 1) {
                    drawCircle(color, strokePx / 2f, offsetOf(annotation.points[0]))
                } else {
                    val path = Path()
                    annotation.points.forEachIndexed { index, point ->
                        val offset = offsetOf(point)
                        if (index == 0) path.moveTo(offset.x, offset.y)
                        else path.lineTo(offset.x, offset.y)
                    }
                    drawPath(path, color, style = stroke)
                }
            }
        }
        AnnotationKind.LINE, AnnotationKind.ARROW -> {
            if (annotation.points.size == 2) {
                val start = offsetOf(annotation.points[0])
                val end = offsetOf(annotation.points[1])
                drawLine(color, start, end, strokePx, StrokeCap.Round)
                if (annotation.kind == AnnotationKind.ARROW) {
                    val angle = atan2(end.y - start.y, end.x - start.x)
                    val head = maxOf(strokePx * 4f, size.width * 0.022f)
                    for (spread in listOf(2.75f, -2.75f)) {
                        drawLine(
                            color = color,
                            start = end,
                            end = Offset(
                                end.x + head * cos(angle + spread),
                                end.y + head * sin(angle + spread)
                            ),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }
        AnnotationKind.RECT, AnnotationKind.ELLIPSE -> {
            annotation.rect?.let { rect ->
                val topLeft = Offset(rect.left * size.width, rect.top * size.height)
                val rectSize = Size(
                    (rect.right - rect.left) * size.width,
                    (rect.bottom - rect.top) * size.height
                )
                if (annotation.kind == AnnotationKind.RECT) {
                    drawRect(color, topLeft, rectSize, style = stroke)
                } else {
                    drawOval(color, topLeft, rectSize, style = stroke)
                }
            }
        }
        AnnotationKind.NOTE -> {
            val anchor = annotation.points.firstOrNull()
                ?: annotation.rect?.let { NormalizedPoint(it.left, it.top) }
                ?: return
            val center = offsetOf(anchor)
            val radius = maxOf(11f, size.width * 0.017f)
            // Pin: circle with a small tail pointing at the anchor.
            val tail = Path().apply {
                moveTo(center.x - radius * 0.55f, center.y + radius * 0.75f)
                lineTo(center.x + radius * 0.55f, center.y + radius * 0.75f)
                lineTo(center.x, center.y + radius * 1.7f)
                close()
            }
            drawPath(tail, color)
            drawCircle(color, radius, center)
            drawCircle(Color.White, radius * 0.45f, center)
            drawCircle(color, radius * 0.2f, center)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelection(
    annotation: PdfAnnotation
) {
    val bounds = annotationBounds(annotation) ?: return
    val padX = size.width * 0.012f
    val padY = size.height * 0.012f
    drawRect(
        color = ReaderPalette.TealStrong,
        topLeft = Offset(
            bounds.left * size.width - padX,
            bounds.top * size.height - padY
        ),
        size = Size(
            (bounds.right - bounds.left) * size.width + padX * 2,
            (bounds.bottom - bounds.top) * size.height + padY * 2
        ),
        style = Stroke(
            width = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
        )
    )
}

/** Arabic-first (RTL) annotation toolbar shown above the bottom bar. */
@Composable
internal fun AnnotationToolbar(
    controller: AnnotationUiController,
    isArabic: Boolean,
    onExportPdf: () -> Unit,
    onClose: () -> Unit
) {
    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        Surface(
            color = ReaderPalette.Navy,
            contentColor = ReaderPalette.OnNavy,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (!controller.available) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isArabic) {
                            "التعليقات غير متاحة لهذا المستند."
                        } else {
                            "Annotations are unavailable for this document."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = ReaderPalette.OnNavy,
                        modifier = Modifier.weight(1f)
                    )
                    ReaderChromeButton(
                        icon = Icons.Filled.Close,
                        description = if (isArabic) "إغلاق" else "Close",
                        onClick = onClose
                    )
                }
                return@Surface
            }
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ToolButton(
                        Icons.Filled.TouchApp,
                        if (isArabic) "تحديد" else "Select",
                        controller.tool == AnnotationTool.SELECT
                    ) {
                        controller.selectTool(
                            if (controller.tool == AnnotationTool.SELECT) {
                                AnnotationTool.OFF
                            } else {
                                AnnotationTool.SELECT
                            }
                        )
                    }
                    ToolButton(
                        Icons.Filled.Gesture,
                        if (isArabic) "قلم" else "Pen",
                        controller.tool == AnnotationTool.INK
                    ) { controller.selectTool(AnnotationTool.INK) }
                    ToolButton(
                        Icons.Filled.Highlight,
                        if (isArabic) "تمييز" else "Highlight",
                        controller.tool == AnnotationTool.HIGHLIGHT
                    ) { controller.selectTool(AnnotationTool.HIGHLIGHT) }
                    ToolButton(
                        Icons.AutoMirrored.Filled.StickyNote2,
                        if (isArabic) "ملاحظة" else "Note",
                        controller.tool == AnnotationTool.NOTE
                    ) { controller.selectTool(AnnotationTool.NOTE) }
                    ToolButton(
                        Icons.Filled.NorthEast,
                        if (isArabic) "سهم" else "Arrow",
                        controller.tool == AnnotationTool.ARROW,
                        mirrorInRtl = true
                    ) { controller.selectTool(AnnotationTool.ARROW) }
                    ToolButton(
                        Icons.Filled.CropSquare,
                        if (isArabic) "مستطيل" else "Rect",
                        controller.tool == AnnotationTool.RECT
                    ) { controller.selectTool(AnnotationTool.RECT) }
                    ToolButton(
                        Icons.Filled.RadioButtonUnchecked,
                        if (isArabic) "بيضاوي" else "Ellipse",
                        controller.tool == AnnotationTool.ELLIPSE
                    ) { controller.selectTool(AnnotationTool.ELLIPSE) }
                    ToolButton(
                        Icons.Filled.HorizontalRule,
                        if (isArabic) "خط" else "Line",
                        controller.tool == AnnotationTool.LINE
                    ) { controller.selectTool(AnnotationTool.LINE) }
                    Spacer(modifier = Modifier.width(8.dp))
                    ActionButton(
                        Icons.AutoMirrored.Filled.Undo,
                        if (isArabic) "تراجع" else "Undo",
                        controller.canUndo
                    ) { controller.undo() }
                    ActionButton(
                        Icons.AutoMirrored.Filled.Redo,
                        if (isArabic) "إعادة" else "Redo",
                        controller.canRedo
                    ) { controller.redo() }
                    ActionButton(
                        if (controller.visible) {
                            Icons.Filled.Visibility
                        } else {
                            Icons.Filled.VisibilityOff
                        },
                        if (isArabic) {
                            if (controller.visible) "إخفاء" else "إظهار"
                        } else {
                            if (controller.visible) "Hide" else "Show"
                        },
                        enabled = true
                    ) { controller.toggleVisible() }
                    ActionButton(
                        Icons.Filled.Delete,
                        if (isArabic) "حذف المحدد" else "Delete selected",
                        controller.selectedId != null
                    ) { controller.deleteSelected() }
                    ActionButton(
                        Icons.Filled.Delete,
                        if (isArabic) "حذف الأخير" else "Delete last",
                        controller.annotations.isNotEmpty()
                    ) { controller.deleteLast() }
                    ActionButton(
                        Icons.Filled.PictureAsPdf,
                        if (isArabic) {
                            if (controller.exportBusy) "جارٍ التصدير…" else "تصدير PDF"
                        } else {
                            if (controller.exportBusy) "Exporting…" else "Export PDF"
                        },
                        enabled = controller.annotations.isNotEmpty() &&
                            !controller.exportBusy
                    ) { onExportPdf() }
                    ReaderChromeButton(
                        icon = Icons.Filled.Close,
                        description =
                            if (isArabic) "إغلاق التعليقات" else "Close annotations",
                        onClick = onClose
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val activeColor = if (
                        controller.tool == AnnotationTool.HIGHLIGHT
                    ) {
                        controller.highlightColorArgb
                    } else {
                        controller.colorArgb
                    }
                    val colourNames = if (isArabic) {
                        listOf(
                            "أسود", "أحمر", "أزرق", "أخضر",
                            "برتقالي", "بنفسجي", "أصفر", "فيروزي"
                        )
                    } else {
                        listOf(
                            "black", "red", "blue", "green",
                            "orange", "purple", "yellow", "teal"
                        )
                    }
                    for ((colorIndex, argb) in ANNOTATION_COLORS.withIndex()) {
                        // 48dp touch target around the unchanged 36dp swatch.
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .semantics {
                                    contentDescription = if (isArabic) {
                                        "لون التعليق ${colourNames[colorIndex]}"
                                    } else {
                                        "Annotation colour " +
                                            colourNames[colorIndex]
                                    }
                                    role = androidx.compose.ui.semantics.Role.RadioButton
                                    selected = argb == activeColor
                                }
                                .clickable { controller.setColor(argb) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(opaque(argb)))
                                    .border(
                                        width = if (argb == activeColor) {
                                            3.dp
                                        } else {
                                            1.dp
                                        },
                                        color = if (argb == activeColor) {
                                            ReaderPalette.Teal
                                        } else {
                                            ReaderPalette.StrokeOnNavy
                                        },
                                        shape = CircleShape
                                    )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    val widthLabels = if (isArabic) {
                        listOf("رفيع", "متوسط", "سميك")
                    } else {
                        listOf("Thin", "Medium", "Thick")
                    }
                    ANNOTATION_STROKE_WIDTHS.forEachIndexed { index, width ->
                        ChoiceChip(
                            label = widthLabels[index],
                            selected = controller.strokeWidthNorm == width
                        ) { controller.setStrokeWidth(width) }
                    }
                    if (controller.tool == AnnotationTool.HIGHLIGHT) {
                        Spacer(modifier = Modifier.width(8.dp))
                        ChoiceChip(
                            label = if (isArabic) "تمييز مستطيل" else "Box",
                            selected = controller.highlightMode == HighlightMode.RECT
                        ) { controller.selectHighlightMode(HighlightMode.RECT) }
                        ChoiceChip(
                            label = if (isArabic) "تمييز حر" else "Freehand",
                            selected =
                                controller.highlightMode == HighlightMode.FREEHAND
                        ) { controller.selectHighlightMode(HighlightMode.FREEHAND) }
                    }
                    if (controller.annotations.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isArabic) {
                                "${controller.annotations.size} تعليق"
                            } else {
                                "${controller.annotations.size} annotations"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = ReaderPalette.MutedOnNavy
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    mirrorInRtl: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) {
            ReaderPalette.Teal
        } else {
            ReaderPalette.ChipOnNavy
        },
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .semantics(mergeDescendants = true) {
                contentDescription = label
                role = androidx.compose.ui.semantics.Role.Button
                this.selected = selected
            }
            .clickable(onClick = onClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) {
                    ReaderPalette.NavyDeep
                } else {
                    ReaderPalette.OnNavy
                },
                modifier = Modifier
                    .size(22.dp)
                    .then(
                        if (mirrorInRtl &&
                            LocalLayoutDirection.current ==
                            LayoutDirection.Rtl
                        ) {
                            Modifier.scale(scaleX = -1f, scaleY = 1f)
                        } else {
                            Modifier
                        }
                    )
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    ReaderPalette.NavyDeep
                } else {
                    ReaderPalette.MutedOnNavy
                }
            )
        }
    }
}

@Composable
private fun ActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.alpha(if (enabled) 1f else 0.35f)
    ) {
        ReaderChromeButton(
            icon = icon,
            description = label,
            onClick = onClick,
            enabled = enabled
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = ReaderPalette.MutedOnNavy
        )
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) {
            ReaderPalette.Teal
        } else {
            ReaderPalette.ChipOnNavy
        },
        contentColor = if (selected) {
            ReaderPalette.NavyDeep
        } else {
            ReaderPalette.OnNavy
        },
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                role = androidx.compose.ui.semantics.Role.Button
                this.selected = selected
            }
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
        )
    }
}

/** Note editor + feedback dialogs; call once from the reader screen. */
@Composable
internal fun AnnotationDialogs(
    controller: AnnotationUiController,
    isArabic: Boolean
) {
    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        controller.pendingNote?.let { pending ->
            var text by androidx.compose.runtime.remember(pending) {
                mutableStateOf(pending.initialText)
            }
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { controller.pendingNote = null },
                icon = { Icon(Icons.AutoMirrored.Filled.StickyNote2, contentDescription = null) },
                title = {
                    Text(
                        if (pending.editingId != null) {
                            if (isArabic) "الملاحظة" else "Note"
                        } else {
                            if (isArabic) "ملاحظة جديدة" else "New note"
                        }
                    )
                },
                text = {
                    OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
                        value = text,
                        onValueChange = { text = it.take(2_000) },
                        placeholder = {
                            Text(if (isArabic) "اكتب الملاحظة…" else "Write the note…")
                        },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                        onClick = { controller.saveNote(text) },
                        enabled = text.isNotBlank()
                    ) {
                        Text(if (isArabic) "حفظ" else "Save")
                    }
                },
                dismissButton = {
                    Row {
                        if (pending.editingId != null) {
                            TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { controller.deleteSelected() }) {
                                Text(if (isArabic) "حذف" else "Delete")
                            }
                        }
                        TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { controller.pendingNote = null }) {
                            Text(if (isArabic) "إلغاء" else "Cancel")
                        }
                    }
                }
            )
        }
        controller.feedback?.let { message ->
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { controller.feedback = null },
                title = { Text(if (isArabic) "التعليقات" else "Annotations") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { controller.feedback = null }) {
                        Text(if (isArabic) "حسنًا" else "OK")
                    }
                }
            )
        }
    }
}
