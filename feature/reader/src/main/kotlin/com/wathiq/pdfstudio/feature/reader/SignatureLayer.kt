package com.wathiq.pdfstudio.feature.reader

import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wathiq.pdfstudio.core.storage.annotations.AnnotationKind
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedPoint
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedRect
import com.wathiq.pdfstudio.core.storage.annotations.PdfAnnotation
import com.wathiq.pdfstudio.core.storage.signatures.SavedSignature
import com.wathiq.pdfstudio.core.storage.signatures.SavedSignatureKind
import com.wathiq.pdfstudio.core.storage.signatures.SignaturePoint
import com.wathiq.pdfstudio.core.storage.signatures.SignatureStroke
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Visual (handwritten-style) signatures for the reader.
 *
 * A signature here is ink drawn on the page — a set of normalized strokes
 * placed inside a [NormalizedRect] — NOT a cryptographic, certificate-based
 * digital signature. It proves nothing about identity; the library dialog
 * says so explicitly to the user.
 *
 * Coordinate conventions (shared with the storage layer):
 * - [SignaturePoint] coordinates are normalized 0..1 inside the signature's
 *   own bounding box (left/top origin).
 * - [SignatureStroke.widthNorm] is the stroke thickness as a fraction of the
 *   signature box *width*, so ink scales proportionally with the placed box.
 * - [SavedSignature.aspectRatio] is box width / box height in real units.
 *   Turning it into a normalized page rect needs the page aspect:
 *   rectHeightNorm = rectWidthNorm * pageAspect / aspectRatio.
 */

/** A saved signature positioned on one page, awaiting confirmation. */
data class SignaturePlacement(
    val signature: SavedSignature,
    val pageIndex: Int,
    val rect: NormalizedRect
)

/** Style keys understood by [textSignatureStrokes] and stored in `style`. */
object SignatureTextStyles {
    const val CURSIVE = "cursive"
    const val ITALIC = "italic"
    const val BOLD = "bold"
    const val SERIF = "serif"
    val ALL: List<String> = listOf(CURSIVE, ITALIC, BOLD, SERIF)
}

private const val MIN_ANNOTATION_STROKE_NORM = 0.0001f
private const val MAX_ANNOTATION_STROKE_NORM = 0.25f
private const val DEFAULT_STROKE_WIDTH_NORM = 0.0075f
private const val MIN_PLACEMENT_WIDTH_NORM = 0.04f

private val SIGNATURE_INK_COLORS: List<Int> = listOf(
    0xFF212121.toInt(), // black
    0xFF1A237E.toInt(), // navy
    0xFF1565C0.toInt(), // blue
    0xFFC62828.toInt(), // red
    0xFF2E7D32.toInt(), // green
    0xFF6A1B9A.toInt() // purple
)

private val SIGNATURE_STROKE_WIDTHS: List<Float> = listOf(0.0045f, 0.0075f, 0.011f)

private val PAPER_COLOR = Color(0xFFFAFAF7)

/**
 * Converts a confirmed [placement] into INK annotations (one per stroke)
 * in normalized page coordinates, ready for the annotation repository /
 * annotated-copy export. Stroke thickness scales with the placed width.
 * Ids share one `sig-<uuid>-<index>` prefix so a placed signature can be
 * recognised (and removed) as a group. A TEXT signature stored without
 * strokes is re-rendered from its text/style via [textSignatureStrokes].
 */
fun signatureToAnnotations(placement: SignaturePlacement): List<PdfAnnotation> {
    val signature = placement.signature
    val rect = placement.rect.orderedClamped()
    val rectWidth = rect.right - rect.left
    val rectHeight = rect.bottom - rect.top
    if (rectWidth <= 0f || rectHeight <= 0f) return emptyList()

    val strokes = signature.strokes.filter { it.points.isNotEmpty() }
        .ifEmpty {
            val text = signature.text?.trim().orEmpty()
            if (text.isEmpty()) {
                emptyList()
            } else {
                textSignatureStrokes(text, signature.style.orEmpty()).first
            }
        }
    if (strokes.isEmpty()) return emptyList()

    val groupId = "sig-${UUID.randomUUID()}"
    val now = System.currentTimeMillis()
    return strokes.mapIndexed { index, stroke ->
        PdfAnnotation(
            id = "$groupId-$index",
            pageIndex = placement.pageIndex,
            kind = AnnotationKind.INK,
            colorArgb = signature.colorArgb,
            strokeWidthNorm = (
                (if (stroke.widthNorm > 0f) stroke.widthNorm else DEFAULT_STROKE_WIDTH_NORM) *
                    rectWidth
                ).coerceIn(MIN_ANNOTATION_STROKE_NORM, MAX_ANNOTATION_STROKE_NORM),
            points = thinPoints(stroke.points, MAX_POINTS_PER_STROKE).map { point ->
                NormalizedPoint(
                    x = (rect.left + point.x.coerceIn(0f, 1f) * rectWidth)
                        .coerceIn(0f, 1f),
                    y = (rect.top + point.y.coerceIn(0f, 1f) * rectHeight)
                        .coerceIn(0f, 1f)
                )
            },
            rect = null,
            text = null,
            createdAtEpochMs = now
        )
    }
}

private const val MAX_POINTS_PER_STROKE = 950
private const val MAX_TOTAL_SIGNATURE_POINTS = 9000
private const val MAX_SIGNATURE_STROKES = 200

/** Evenly thins [points] to at most [maxPoints], keeping first and last. */
private fun <T> thinPoints(points: List<T>, maxPoints: Int): List<T> {
    if (points.size <= maxPoints) return points
    val result = ArrayList<T>(maxPoints)
    val step = (points.size - 1).toFloat() / (maxPoints - 1)
    var index = 0f
    while (result.size < maxPoints - 1) {
        result += points[index.toInt().coerceAtMost(points.lastIndex)]
        index += step
    }
    result += points.last()
    return result
}

private fun NormalizedRect.orderedClamped(): NormalizedRect = NormalizedRect(
    left = min(left, right).coerceIn(0f, 1f),
    top = min(top, bottom).coerceIn(0f, 1f),
    right = max(left, right).coerceIn(0f, 1f),
    bottom = max(top, bottom).coerceIn(0f, 1f)
)

/**
 * Renders [text] as signature strokes by sampling the glyph outlines from
 * [Paint.getTextPath] with [PathMeasure] (one stroke per contour, closed).
 * Points are normalized 0..1 over the tight text bounds; the returned
 * aspect ratio is bounds width / height. Arabic (and other complex scripts)
 * are shaped/bidi-ordered by the platform text engine inside getTextPath,
 * so connected Arabic letters come out as joined outlines in visual order;
 * the cursive/serif families may fall back to the system Arabic font, with
 * the skew still giving a handwritten slant.
 *
 * Returns an empty list and aspect 1 for blank/unrenderable text.
 * Must be called on Android (uses android.graphics); not JVM-unit-testable.
 */
fun textSignatureStrokes(
    text: String,
    style: String
): Pair<List<SignatureStroke>, Float> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return emptyList<SignatureStroke>() to 1f

    val normalizedStyle = style.trim().lowercase(Locale.ROOT)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 240f
        textAlign = Paint.Align.LEFT
        when (normalizedStyle) {
            SignatureTextStyles.ITALIC -> {
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                textSkewX = -0.18f
            }
            SignatureTextStyles.BOLD -> {
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textSkewX = -0.12f
            }
            SignatureTextStyles.SERIF -> {
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                textSkewX = -0.08f
            }
            else -> { // cursive (default)
                typeface = Typeface.create("cursive", Typeface.NORMAL)
                textSkewX = -0.28f
            }
        }
        if (trimmed.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }) {
            textLocale = Locale("ar")
        }
    }

    val path = Path()
    paint.getTextPath(trimmed, 0, trimmed.length, 0f, 0f, path)
    val bounds = RectF()
    path.computeBounds(bounds, true)
    val boundsWidth = bounds.width()
    val boundsHeight = bounds.height()
    if (boundsWidth <= 0f || boundsHeight <= 0f) {
        return emptyList<SignatureStroke>() to 1f
    }

    // First pass: total contour length, to pick a sampling step that keeps
    // the point count bounded for long names while keeping dots (i, Arabic
    // letter dots) recognisable.
    var totalLength = 0f
    val measure = PathMeasure(path, false)
    do {
        totalLength += measure.length
    } while (measure.nextContour())
    if (totalLength <= 0f) return emptyList<SignatureStroke>() to 1f
    val step = (totalLength / 6000f).coerceIn(1.2f, 4f)

    val thicknessFactor =
        if (normalizedStyle == SignatureTextStyles.BOLD) 0.05f else 0.038f
    val widthNorm = (boundsHeight * thicknessFactor / boundsWidth)
        .coerceIn(0.0015f, 0.06f)

    val strokes = mutableListOf<SignatureStroke>()
    val sampler = PathMeasure(path, false)
    val position = FloatArray(2)
    do {
        val length = sampler.length
        if (length <= 0f) continue
        val points = mutableListOf<SignaturePoint>()
        val contourStep = max(step, length / MAX_POINTS_PER_STROKE)
        var distance = 0f
        while (distance <= length) {
            if (sampler.getPosTan(distance, position, null)) {
                val point = SignaturePoint(
                    x = ((position[0] - bounds.left) / boundsWidth).coerceIn(0f, 1f),
                    y = ((position[1] - bounds.top) / boundsHeight).coerceIn(0f, 1f)
                )
                val last = points.lastOrNull()
                if (last == null ||
                    hypot(point.x - last.x, point.y - last.y) >= 0.0015f
                ) {
                    points += point
                }
            }
            distance += contourStep
        }
        // Close the glyph outline loop.
        if (points.size >= 3) {
            val first = points.first()
            val last = points.last()
            if (hypot(first.x - last.x, first.y - last.y) >= 0.0015f) {
                points += first
            }
        }
        if (points.size >= 2) {
            strokes += SignatureStroke(points = points, widthNorm = widthNorm)
        }
    } while (sampler.nextContour())

    if (strokes.isEmpty()) return emptyList<SignatureStroke>() to 1f
    val aspectRatio = (boundsWidth / boundsHeight).coerceIn(0.2f, 10f)
    return strokes to aspectRatio
}

/**
 * Interactive placement layer over one page box (same normalized coordinate
 * space as [AnnotationLayer]; place it as a sibling over the page bitmap).
 *
 * Draws the signature strokes, a dashed frame and a bottom-end resize
 * handle. Dragging inside the frame moves it; dragging the handle resizes
 * it keeping the rect's width/height ratio (which the caller derived from
 * [SavedSignature.aspectRatio] and the page aspect). The rect is always
 * clamped inside the page. Touches starting outside the frame are not
 * consumed, so page scroll/zoom keep working; when [placement] is null or
 * belongs to another page nothing is drawn and no touch is captured.
 */
@Composable
fun SignaturePlacementLayer(
    pageIndex: Int,
    placement: SignaturePlacement?,
    onRectChange: (NormalizedRect) -> Unit
) {
    if (placement == null || placement.pageIndex != pageIndex) return

    val rectState = rememberUpdatedState(placement.rect)
    val onRectChangeState = rememberUpdatedState(onRectChange)
    val isArabic = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun tr(ar: String, en: String): String = if (isArabic) ar else en
    val accent = MaterialTheme.colorScheme.primary
    val signature = placement.signature
    val rect = placement.rect
    // TEXT signatures are stored as text+style only; regenerate their ink.
    val displayStrokes = remember(
        signature.id, signature.strokes, signature.text, signature.style
    ) {
        signature.strokes.filter { it.points.isNotEmpty() }.ifEmpty {
            val text = signature.text?.trim().orEmpty()
            if (text.isEmpty()) {
                emptyList()
            } else {
                textSignatureStrokes(text, signature.style.orEmpty()).first
            }
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .semantics {
                contentDescription = tr(
                    "موضع التوقيع على الصفحة",
                    "Signature placement on the page"
                )
                val current = rectState.value.orderedClamped()
                val widthNorm = current.right - current.left
                stateDescription = tr(
                    "العرض ${(widthNorm * 100).toInt()}٪ من الصفحة",
                    "Width ${(widthNorm * 100).toInt()}% of the page"
                )
                // TalkBack alternative to dragging: discrete move/resize
                // steps through the same clamped rect the drag produces.
                fun moveBy(dx: Float, dy: Float): Boolean {
                    val r = rectState.value.orderedClamped()
                    val w = r.right - r.left
                    val h = r.bottom - r.top
                    val left = (r.left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                    val top = (r.top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                    onRectChangeState.value(
                        NormalizedRect(left, top, left + w, top + h)
                    )
                    return true
                }
                fun resizeBy(factor: Float): Boolean {
                    val r = rectState.value.orderedClamped()
                    val w = r.right - r.left
                    val h = r.bottom - r.top
                    if (w <= 0f || h <= 0f) return false
                    val ratio = w / h
                    val maxWidth = min(1f - r.left, (1f - r.top) * ratio)
                    val newWidth = (w * factor).coerceIn(
                        min(MIN_PLACEMENT_WIDTH_NORM, maxWidth), maxWidth
                    )
                    onRectChangeState.value(
                        NormalizedRect(
                            r.left, r.top,
                            r.left + newWidth, r.top + newWidth / ratio
                        )
                    )
                    return true
                }
                customActions = listOf(
                    CustomAccessibilityAction(
                        tr("تحريك التوقيع لليسار", "Move signature left")
                    ) { moveBy(-0.02f, 0f) },
                    CustomAccessibilityAction(
                        tr("تحريك التوقيع لليمين", "Move signature right")
                    ) { moveBy(0.02f, 0f) },
                    CustomAccessibilityAction(
                        tr("تحريك التوقيع لأعلى", "Move signature up")
                    ) { moveBy(0f, -0.02f) },
                    CustomAccessibilityAction(
                        tr("تحريك التوقيع لأسفل", "Move signature down")
                    ) { moveBy(0f, 0.02f) },
                    CustomAccessibilityAction(
                        tr("تكبير التوقيع", "Enlarge signature")
                    ) { resizeBy(1.1f) },
                    CustomAccessibilityAction(
                        tr("تصغير التوقيع", "Shrink signature")
                    ) { resizeBy(1f / 1.1f) }
                )
            }
            .pointerInput(pageIndex, signature.id) {
                val handleTouchRadiusPx = 28.dp.toPx()
                val frameSlopPx = 10.dp.toPx()
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Press) continue
                        val down = event.changes.firstOrNull { it.changedToDown() }
                            ?: continue
                        if (down.isConsumed) continue

                        val startRect = rectState.value.orderedClamped()
                        val rectWidth = startRect.right - startRect.left
                        val rectHeight = startRect.bottom - startRect.top
                        if (rectWidth <= 0f || rectHeight <= 0f) continue
                        val handleCenter = Offset(
                            startRect.right * size.width,
                            startRect.bottom * size.height
                        )
                        val resizing = hypot(
                            down.position.x - handleCenter.x,
                            down.position.y - handleCenter.y
                        ) <= handleTouchRadiusPx
                        val insideFrame =
                            down.position.x >= startRect.left * size.width - frameSlopPx &&
                                down.position.x <= startRect.right * size.width + frameSlopPx &&
                                down.position.y >= startRect.top * size.height - frameSlopPx &&
                                down.position.y <= startRect.bottom * size.height + frameSlopPx
                        if (!resizing && !insideFrame) continue // let the page have it

                        down.consume()
                        val startPosition = down.position
                        val ratio = rectWidth / rectHeight
                        var tracking = true
                        while (tracking) {
                            val moveEvent = awaitPointerEvent()
                            val change = moveEvent.changes
                                .firstOrNull { it.id == down.id }
                            if (change == null) break
                            // A second finger means pinch-zoom: hand over.
                            if (moveEvent.changes.any { it.id != down.id && it.pressed }) {
                                break
                            }
                            when (moveEvent.type) {
                                PointerEventType.Move -> {
                                    change.consume()
                                    val dxNorm =
                                        (change.position.x - startPosition.x) / size.width
                                    val dyNorm =
                                        (change.position.y - startPosition.y) / size.height
                                    val newRect = if (resizing) {
                                        val byWidth = rectWidth + dxNorm
                                        val byHeight = (rectHeight + dyNorm) * ratio
                                        val candidate =
                                            if (kotlin.math.abs(byWidth - rectWidth) >=
                                                kotlin.math.abs(byHeight - rectWidth)
                                            ) {
                                                byWidth
                                            } else {
                                                byHeight
                                            }
                                        val maxWidth = min(
                                            1f - startRect.left,
                                            (1f - startRect.top) * ratio
                                        )
                                        val newWidth = candidate.coerceIn(
                                            min(MIN_PLACEMENT_WIDTH_NORM, maxWidth),
                                            maxWidth
                                        )
                                        NormalizedRect(
                                            left = startRect.left,
                                            top = startRect.top,
                                            right = startRect.left + newWidth,
                                            bottom = startRect.top + newWidth / ratio
                                        )
                                    } else {
                                        val newLeft = (startRect.left + dxNorm)
                                            .coerceIn(0f, 1f - rectWidth)
                                        val newTop = (startRect.top + dyNorm)
                                            .coerceIn(0f, 1f - rectHeight)
                                        NormalizedRect(
                                            left = newLeft,
                                            top = newTop,
                                            right = newLeft + rectWidth,
                                            bottom = newTop + rectHeight
                                        )
                                    }
                                    if (newRect != rectState.value) {
                                        onRectChangeState.value(newRect)
                                    }
                                }
                                PointerEventType.Release -> {
                                    change.consume()
                                    tracking = false
                                }
                                else -> {
                                    if (!change.pressed) tracking = false
                                }
                            }
                        }
                    }
                }
            }
    ) {
        val leftPx = rect.left * size.width
        val topPx = rect.top * size.height
        val widthPx = (rect.right - rect.left) * size.width
        val heightPx = (rect.bottom - rect.top) * size.height
        if (widthPx <= 0f || heightPx <= 0f) return@Canvas

        drawRect(
            color = accent.copy(alpha = 0.08f),
            topLeft = Offset(leftPx, topPx),
            size = Size(widthPx, heightPx)
        )
        drawSignatureStrokes(
            strokes = displayStrokes,
            colorArgb = signature.colorArgb,
            leftPx = leftPx,
            topPx = topPx,
            widthPx = widthPx,
            heightPx = heightPx
        )
        drawRect(
            color = accent,
            topLeft = Offset(leftPx, topPx),
            size = Size(widthPx, heightPx),
            style = Stroke(
                width = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(8.dp.toPx(), 6.dp.toPx())
                )
            )
        )
        // Corner dots; the bottom-end one is the resize handle.
        val dotRadius = 4.dp.toPx()
        listOf(
            Offset(leftPx, topPx),
            Offset(leftPx + widthPx, topPx),
            Offset(leftPx, topPx + heightPx)
        ).forEach { center ->
            drawCircle(Color.White, dotRadius, center)
            drawCircle(accent, dotRadius, center, style = Stroke(1.5.dp.toPx()))
        }
        val handleCenter = Offset(leftPx + widthPx, topPx + heightPx)
        val handleRadius = 11.dp.toPx()
        drawCircle(Color.White, handleRadius, handleCenter)
        drawCircle(accent, handleRadius, handleCenter, style = Stroke(2.dp.toPx()))
        val arm = 4.5.dp.toPx()
        drawLine(
            accent,
            Offset(handleCenter.x - arm, handleCenter.y + arm),
            Offset(handleCenter.x + arm, handleCenter.y - arm),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            accent,
            Offset(handleCenter.x + arm * 0.2f, handleCenter.y - arm),
            Offset(handleCenter.x + arm, handleCenter.y - arm),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            accent,
            Offset(handleCenter.x + arm, handleCenter.y + arm * 0.2f),
            Offset(handleCenter.x + arm, handleCenter.y - arm),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawSignatureStrokes(
    strokes: List<SignatureStroke>,
    colorArgb: Int,
    leftPx: Float,
    topPx: Float,
    widthPx: Float,
    heightPx: Float
) {
    val color = Color(colorArgb)
    for (stroke in strokes) {
        if (stroke.points.isEmpty()) continue
        val strokePx = (
            (if (stroke.widthNorm > 0f) stroke.widthNorm else DEFAULT_STROKE_WIDTH_NORM) *
                widthPx
            ).coerceAtLeast(1f)
        if (stroke.points.size == 1) {
            val point = stroke.points[0]
            drawCircle(
                color = color,
                radius = strokePx / 2f,
                center = Offset(
                    leftPx + point.x * widthPx,
                    topPx + point.y * heightPx
                )
            )
        } else {
            val path = androidx.compose.ui.graphics.Path()
            stroke.points.forEachIndexed { index, point ->
                val x = leftPx + point.x * widthPx
                val y = topPx + point.y * heightPx
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = color,
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}

/** Fitted (aspect-preserving, centred) signature preview on paper. */
@Composable
private fun SignaturePreview(
    signature: SavedSignature,
    modifier: Modifier = Modifier
) {
    val strokes = remember(signature.id, signature.strokes, signature.text, signature.style) {
        signature.strokes.filter { it.points.isNotEmpty() }.ifEmpty {
            val text = signature.text?.trim().orEmpty()
            if (text.isEmpty()) {
                emptyList()
            } else {
                textSignatureStrokes(text, signature.style.orEmpty()).first
            }
        }
    }
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(PAPER_COLOR)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
    ) {
        val aspect = signature.aspectRatio.takeIf { it > 0f } ?: 2f
        val paddingPx = 10.dp.toPx()
        val availableWidth = (size.width - paddingPx * 2).coerceAtLeast(1f)
        val availableHeight = (size.height - paddingPx * 2).coerceAtLeast(1f)
        val fittedWidth = min(availableWidth, availableHeight * aspect)
        val fittedHeight = fittedWidth / aspect
        drawSignatureStrokes(
            strokes = strokes,
            colorArgb = signature.colorArgb,
            leftPx = (size.width - fittedWidth) / 2f,
            topPx = (size.height - fittedHeight) / 2f,
            widthPx = fittedWidth,
            heightPx = fittedHeight
        )
    }
}

private enum class SignatureTab { SAVED, DRAW, TEXT }

/**
 * Signature library: pick a saved signature, draw one with a finger, or
 * generate one from typed text in a handwriting style. Saving is reported
 * through [onSave] (the caller persists and refreshes [saved]); picking —
 * including "save & use" for a fresh signature — through [onSelect]; the
 * caller dismisses. Deletion asks for confirmation first, then [onDelete].
 */
@Composable
fun SignatureLibraryDialog(
    isArabic: Boolean,
    saved: List<SavedSignature>,
    onDismiss: () -> Unit,
    onSelect: (SavedSignature) -> Unit,
    onSave: (SavedSignature) -> Unit,
    onDelete: (String) -> Unit
) {
    var tab by remember { mutableStateOf(SignatureTab.SAVED) }
    var inkColorArgb by remember { mutableStateOf(SIGNATURE_INK_COLORS[1]) }
    var pendingDelete by remember { mutableStateOf<SavedSignature?>(null) }

    fun tr(ar: String, en: String): String = if (isArabic) ar else en

    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = readerDialogContainer(),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 10.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .heightIn(max = 700.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = CircleShape,
                            color = ReaderPalette.Navy,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.Draw,
                                    contentDescription = null,
                                    tint = ReaderPalette.Teal,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                tr("التوقيع", "Signature"),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = readerDialogTitle()
                            )
                            Text(
                                tr(
                                    "اختر توقيعاً محفوظاً أو أنشئ واحداً جديداً",
                                    "Pick a saved signature or create a new one"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = tr("إغلاق", "Close"))
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    TabRow(
                        selectedTabIndex = tab.ordinal,
                        containerColor = Color.Transparent,
                        contentColor = readerAccent()
                    ) {
                        Tab(
                            selected = tab == SignatureTab.SAVED,
                            onClick = { tab = SignatureTab.SAVED },
                            text = { Text(tr("المحفوظة", "Saved")) }
                        )
                        Tab(
                            selected = tab == SignatureTab.DRAW,
                            onClick = { tab = SignatureTab.DRAW },
                            text = { Text(tr("رسم بالإصبع", "Draw")) }
                        )
                        Tab(
                            selected = tab == SignatureTab.TEXT,
                            onClick = { tab = SignatureTab.TEXT },
                            text = { Text(tr("اسم نصي", "Type name")) }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 320.dp, max = 440.dp)
                            .padding(top = 14.dp)
                    ) {
                        when (tab) {
                            SignatureTab.SAVED -> SavedSignaturesTab(
                                isArabic = isArabic,
                                saved = saved,
                                onSelect = onSelect,
                                onDeleteRequest = { pendingDelete = it },
                                onCreateNew = { tab = SignatureTab.DRAW }
                            )
                            SignatureTab.DRAW -> DrawSignatureTab(
                                isArabic = isArabic,
                                inkColorArgb = inkColorArgb,
                                onInkColorChange = { inkColorArgb = it },
                                onSave = { signature, useNow ->
                                    onSave(signature)
                                    if (useNow) onSelect(signature)
                                    else tab = SignatureTab.SAVED
                                }
                            )
                            SignatureTab.TEXT -> TextSignatureTab(
                                isArabic = isArabic,
                                inkColorArgb = inkColorArgb,
                                onInkColorChange = { inkColorArgb = it },
                                onSave = { signature, useNow ->
                                    onSave(signature)
                                    if (useNow) onSelect(signature)
                                    else tab = SignatureTab.SAVED
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(readerAccent().copy(alpha = 0.12f))
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = readerAccent(),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tr(
                                "تنبيه: هذا توقيع مرئي (رسم أو نص يُوضع على الصفحة) وليس " +
                                    "توقيعاً رقمياً تشفيرياً معتمداً بشهادة، ولا يثبت هوية " +
                                    "الموقّع ولا سلامة المستند قانونياً بحد ذاته.",
                                "Note: this is a visual signature (ink placed on the " +
                                    "page), not a certificate-based cryptographic " +
                                    "digital signature. By itself it does not prove " +
                                    "the signer's identity or the document's integrity."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        pendingDelete?.let { signature ->
            AlertDialog(
            shape = RoundedCornerShape(24.dp),
            containerColor = readerDialogContainer(),
            iconContentColor = readerAccent(),
            titleContentColor = readerDialogTitle(),
            textContentColor = MaterialTheme.colorScheme.onSurface,
                onDismissRequest = { pendingDelete = null },
                title = { Text(tr("حذف التوقيع؟", "Delete signature?")) },
                text = {
                    Text(
                        tr(
                            "سيُحذف «${signature.name}» نهائياً من مكتبة التوقيعات.",
                            "\"${signature.name}\" will be permanently removed " +
                                "from your signature library."
                        )
                    )
                },
                confirmButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                        onClick = {
                            pendingDelete = null
                            onDelete(signature.id)
                        }
                    ) {
                        Text(
                            tr("حذف", "Delete"),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
                dismissButton = {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), onClick = { pendingDelete = null }) {
                        Text(tr("إلغاء", "Cancel"))
                    }
                }
            )
        }
    }
}

@Composable
private fun SavedSignaturesTab(
    isArabic: Boolean,
    saved: List<SavedSignature>,
    onSelect: (SavedSignature) -> Unit,
    onDeleteRequest: (SavedSignature) -> Unit,
    onCreateNew: () -> Unit
) {
    fun tr(ar: String, en: String): String = if (isArabic) ar else en
    if (saved.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                Icons.Filled.Draw,
                contentDescription = null,
                tint = readerAccent(),
                modifier = Modifier.size(44.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                tr("لا توجد توقيعات محفوظة بعد", "No saved signatures yet"),
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(Modifier.height(6.dp))
            Text(
                tr(
                    "ارسم توقيعك بإصبعك أو أنشئه من اسمك، وسيُحفظ هنا لاستخدامه لاحقاً.",
                    "Draw your signature or generate it from your name and it " +
                        "will be kept here for reuse."
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            Button(colors = ButtonDefaults.buttonColors(containerColor = ReaderPalette.TealStrong, contentColor = ReaderPalette.OnNavy), shape = RoundedCornerShape(14.dp), onClick = onCreateNew) {
                Text(tr("إنشاء توقيع", "Create signature"))
            }
        }
        return
    }

    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(saved, key = { it.id }) { signature ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = readerDialogContainer(),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, readerAccent().copy(alpha = 0.35f)
                ),
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    SignaturePreview(
                        signature = signature,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                signature.name,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                (if (signature.kind == SavedSignatureKind.DRAWN) {
                                    tr("مرسوم بالإصبع", "Hand-drawn")
                                } else {
                                    tr("من اسم نصي", "Typed name")
                                }) + " • " + dateFormat.format(
                                    Date(signature.createdAtEpochMs)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onDeleteRequest(signature) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = tr("حذف", "Delete"),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Button(colors = ButtonDefaults.buttonColors(containerColor = ReaderPalette.TealStrong, contentColor = ReaderPalette.OnNavy), shape = RoundedCornerShape(14.dp), onClick = { onSelect(signature) }) {
                            Text(tr("استخدام", "Use"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InkColorRow(
    isArabic: Boolean,
    selectedArgb: Int,
    onSelect: (Int) -> Unit
) {
    val colourNames = if (isArabic) {
        listOf("أسود", "كحلي", "أزرق", "أحمر", "أخضر", "بنفسجي")
    } else {
        listOf("black", "navy", "blue", "red", "green", "purple")
    }
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            if (isArabic) "لون الحبر" else "Ink colour",
            style = MaterialTheme.typography.labelLarge
        )
        SIGNATURE_INK_COLORS.forEachIndexed { index, argb ->
            val selected = argb == selectedArgb
            // 48dp touch target around the unchanged 28/34dp swatch.
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        contentDescription = if (isArabic) {
                            "لون حبر ${colourNames[index]}"
                        } else {
                            "Ink colour ${colourNames[index]}"
                        }
                        role = Role.RadioButton
                        this.selected = selected
                    }
                    .clickable { onSelect(argb) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (selected) 34.dp else 28.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = CircleShape
                        )
                )
            }
        }
    }
}

@Composable
private fun DrawSignatureTab(
    isArabic: Boolean,
    inkColorArgb: Int,
    onInkColorChange: (Int) -> Unit,
    onSave: (SavedSignature, useNow: Boolean) -> Unit
) {
    fun tr(ar: String, en: String): String = if (isArabic) ar else en
    var strokes by remember { mutableStateOf<List<SignatureStroke>>(emptyList()) }
    var strokeWidthNorm by remember { mutableStateOf(DEFAULT_STROKE_WIDTH_NORM) }
    var name by remember { mutableStateOf("") }
    var padSize by remember { mutableStateOf(IntSize.Zero) }

    fun buildSignature(): SavedSignature? {
        if (strokes.isEmpty() || padSize.width <= 0 || padSize.height <= 0) return null
        val padAspect = padSize.width.toFloat() / padSize.height.toFloat()
        val (trimmed, aspect) = trimmedStrokes(strokes, padAspect)
        if (trimmed.isEmpty()) return null
        return SavedSignature(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { tr("توقيعي", "My signature") },
            kind = SavedSignatureKind.DRAWN,
            text = null,
            style = null,
            strokes = trimmed,
            colorArgb = inkColorArgb,
            aspectRatio = aspect,
            createdAtEpochMs = System.currentTimeMillis()
        )
    }

    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(PAPER_COLOR)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(12.dp)
                )
                .onSizeChanged { padSize = it }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription =
                            tr("لوحة رسم التوقيع", "Signature drawing pad")
                    }
                    .pointerInput(strokeWidthNorm) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type != PointerEventType.Press) continue
                                val down = event.changes
                                    .firstOrNull { it.changedToDown() } ?: continue
                                down.consume()
                                fun normalized(offset: Offset) = SignaturePoint(
                                    x = (offset.x / size.width).coerceIn(0f, 1f),
                                    y = (offset.y / size.height).coerceIn(0f, 1f)
                                )
                                var points = listOf(normalized(down.position))
                                var lastPx = down.position
                                strokes = strokes + SignatureStroke(
                                    points = points,
                                    widthNorm = strokeWidthNorm
                                )
                                var tracking = true
                                while (tracking) {
                                    val moveEvent = awaitPointerEvent()
                                    val change = moveEvent.changes
                                        .firstOrNull { it.id == down.id }
                                    if (change == null) break
                                    when (moveEvent.type) {
                                        PointerEventType.Move -> {
                                            change.consume()
                                            if (hypot(
                                                    change.position.x - lastPx.x,
                                                    change.position.y - lastPx.y
                                                ) >= 2f
                                            ) {
                                                points = points +
                                                    normalized(change.position)
                                                lastPx = change.position
                                                strokes = strokes.dropLast(1) +
                                                    SignatureStroke(
                                                        points = points,
                                                        widthNorm = strokeWidthNorm
                                                    )
                                            }
                                        }
                                        PointerEventType.Release -> {
                                            change.consume()
                                            tracking = false
                                        }
                                        else -> if (!change.pressed) tracking = false
                                    }
                                }
                            }
                        }
                    }
            ) {
                // Baseline guide, like signing on a dotted line.
                val baselineY = size.height * 0.78f
                drawLine(
                    color = Color(0xFF9FB3C2),
                    start = Offset(24.dp.toPx(), baselineY),
                    end = Offset(size.width - 24.dp.toPx(), baselineY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(6.dp.toPx(), 5.dp.toPx())
                    )
                )
                drawSignatureStrokes(
                    strokes = strokes,
                    colorArgb = inkColorArgb,
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = size.width,
                    heightPx = size.height
                )
            }
            if (strokes.isEmpty()) {
                Text(
                    tr("وقّع هنا بإصبعك", "Sign here with your finger"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF5F7285),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            InkColorRow(isArabic, inkColorArgb, onInkColorChange)
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = { strokes = strokes.dropLast(1) },
                enabled = strokes.isNotEmpty()
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Undo,
                    contentDescription = tr("تراجع عن آخر خط", "Undo last stroke")
                )
            }
            TextButton(colors = ButtonDefaults.textButtonColors(contentColor = readerAccent()), 
                onClick = { strokes = emptyList() },
                enabled = strokes.isNotEmpty()
            ) {
                Text(tr("مسح", "Clear"))
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                tr("سماكة الخط", "Stroke"),
                style = MaterialTheme.typography.labelLarge
            )
            val labels = listOf(
                tr("رفيع", "Thin"),
                tr("متوسط", "Medium"),
                tr("سميك", "Thick")
            )
            SIGNATURE_STROKE_WIDTHS.forEachIndexed { index, width ->
                FilterChip(
                    selected = strokeWidthNorm == width,
                    onClick = { strokeWidthNorm = width },
                    label = { Text(labels[index]) }
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
            value = name,
            onValueChange = { name = it.take(60) },
            label = { Text(tr("اسم التوقيع (اختياري)", "Signature name (optional)")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = readerAccent()), border = androidx.compose.foundation.BorderStroke(1.dp, readerAccent()), shape = RoundedCornerShape(14.dp), 
                onClick = {
                    buildSignature()?.let { signature ->
                        strokes = emptyList()
                        name = ""
                        onSave(signature, false)
                    }
                },
                enabled = strokes.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text(tr("حفظ", "Save"))
            }
            Button(colors = ButtonDefaults.buttonColors(containerColor = ReaderPalette.TealStrong, contentColor = ReaderPalette.OnNavy), shape = RoundedCornerShape(14.dp), 
                onClick = {
                    buildSignature()?.let { signature ->
                        strokes = emptyList()
                        name = ""
                        onSave(signature, true)
                    }
                },
                enabled = strokes.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text(tr("حفظ واستخدام", "Save & use"))
            }
        }
    }
}

/**
 * Trims drawn strokes to their bounding box (plus a small margin) and
 * renormalizes to 0..1, returning the strokes and the box aspect ratio.
 * Stroke widths are rescaled to stay relative to the trimmed box width.
 */
private fun trimmedStrokes(
    strokes: List<SignatureStroke>,
    padAspect: Float
): Pair<List<SignatureStroke>, Float> {
    val points = strokes.flatMap { it.points }
    if (points.isEmpty() || padAspect <= 0f) return emptyList<SignatureStroke>() to 1f
    var minX = points.minOf { it.x }
    var maxX = points.maxOf { it.x }
    var minY = points.minOf { it.y }
    var maxY = points.maxOf { it.y }
    // Keep a minimum box so a dot/short stroke still places sensibly.
    if (maxX - minX < 0.04f) {
        val center = (minX + maxX) / 2f
        minX = (center - 0.02f).coerceAtLeast(0f)
        maxX = (center + 0.02f).coerceAtMost(1f)
    }
    if (maxY - minY < 0.08f) {
        val center = (minY + maxY) / 2f
        minY = (center - 0.04f).coerceAtLeast(0f)
        maxY = (center + 0.04f).coerceAtMost(1f)
    }
    val marginX = (maxX - minX) * 0.04f
    val marginY = (maxY - minY) * 0.10f
    minX = (minX - marginX).coerceIn(0f, 1f)
    maxX = (maxX + marginX).coerceIn(0f, 1f)
    minY = (minY - marginY).coerceIn(0f, 1f)
    maxY = (maxY + marginY).coerceIn(0f, 1f)
    val fractionWidth = (maxX - minX).coerceAtLeast(0.001f)
    val fractionHeight = (maxY - minY).coerceAtLeast(0.001f)
    val aspect = (fractionWidth * padAspect / fractionHeight).coerceIn(0.2f, 10f)
    var budget = MAX_TOTAL_SIGNATURE_POINTS
    val trimmed = strokes.take(MAX_SIGNATURE_STROKES).map { stroke ->
        val allowed = min(MAX_POINTS_PER_STROKE, max(budget, 1))
        val kept = thinPoints(stroke.points, allowed)
        budget -= kept.size
        SignatureStroke(
            points = kept.map { point ->
                SignaturePoint(
                    x = ((point.x - minX) / fractionWidth).coerceIn(0f, 1f),
                    y = ((point.y - minY) / fractionHeight).coerceIn(0f, 1f)
                )
            },
            widthNorm = (stroke.widthNorm / fractionWidth).coerceIn(0.001f, 0.08f)
        )
    }
    return trimmed to aspect
}

@Composable
private fun TextSignatureTab(
    isArabic: Boolean,
    inkColorArgb: Int,
    onInkColorChange: (Int) -> Unit,
    onSave: (SavedSignature, useNow: Boolean) -> Unit
) {
    fun tr(ar: String, en: String): String = if (isArabic) ar else en
    var text by remember { mutableStateOf("") }
    var style by remember { mutableStateOf(SignatureTextStyles.CURSIVE) }

    val generated = remember(text, style) {
        if (text.isBlank()) {
            emptyList<SignatureStroke>() to 1f
        } else {
            textSignatureStrokes(text, style)
        }
    }

    fun buildSignature(): SavedSignature? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || generated.first.isEmpty()) return null
        return SavedSignature(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            kind = SavedSignatureKind.TEXT,
            text = trimmed,
            style = style,
            strokes = generated.first,
            colorArgb = inkColorArgb,
            aspectRatio = generated.second,
            createdAtEpochMs = System.currentTimeMillis()
        )
    }

    Column {
        OutlinedTextField(shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = readerAccent(), focusedLabelColor = readerAccent(), cursorColor = readerAccent()), 
            value = text,
            onValueChange = { text = it.take(60) },
            label = { Text(tr("الاسم كما سيظهر في التوقيع", "Name as it will appear")) },
            placeholder = { Text(tr("مثال: سلمان سليم", "e.g. Salman Saleem")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))
        Text(
            tr("تنسيق الخط", "Handwriting style"),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val styleLabels = listOf(
                SignatureTextStyles.CURSIVE to tr("انسيابي", "Cursive"),
                SignatureTextStyles.ITALIC to tr("مائل", "Italic"),
                SignatureTextStyles.BOLD to tr("عريض", "Bold"),
                SignatureTextStyles.SERIF to tr("كلاسيكي", "Serif")
            )
            styleLabels.forEach { (key, label) ->
                FilterChip(
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ReaderPalette.Teal,
                        selectedLabelColor = ReaderPalette.NavyDeep
                    ),
                    selected = style == key,
                    onClick = { style = key },
                    label = {
                        Text(
                            label,
                            fontFamily = when (key) {
                                SignatureTextStyles.CURSIVE -> FontFamily.Cursive
                                SignatureTextStyles.SERIF,
                                SignatureTextStyles.ITALIC -> FontFamily.Serif
                                else -> FontFamily.Default
                            },
                            fontStyle = if (key == SignatureTextStyles.ITALIC ||
                                key == SignatureTextStyles.CURSIVE
                            ) {
                                FontStyle.Italic
                            } else {
                                FontStyle.Normal
                            },
                            fontWeight = if (key == SignatureTextStyles.BOLD) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            }
                        )
                    }
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(PAPER_COLOR)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(12.dp)
                )
        ) {
            if (generated.first.isEmpty()) {
                Text(
                    tr("ستظهر المعاينة هنا", "Preview will appear here"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF5F7285),
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val paddingPx = 16.dp.toPx()
                    val availableWidth = (size.width - paddingPx * 2).coerceAtLeast(1f)
                    val availableHeight = (size.height - paddingPx * 2).coerceAtLeast(1f)
                    val fittedWidth = min(
                        availableWidth,
                        availableHeight * generated.second
                    )
                    val fittedHeight = fittedWidth / generated.second
                    drawSignatureStrokes(
                        strokes = generated.first,
                        colorArgb = inkColorArgb,
                        leftPx = (size.width - fittedWidth) / 2f,
                        topPx = (size.height - fittedHeight) / 2f,
                        widthPx = fittedWidth,
                        heightPx = fittedHeight
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        InkColorRow(isArabic, inkColorArgb, onInkColorChange)

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = readerAccent()), border = androidx.compose.foundation.BorderStroke(1.dp, readerAccent()), shape = RoundedCornerShape(14.dp), 
                onClick = { buildSignature()?.let { onSave(it, false) } },
                enabled = generated.first.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text(tr("حفظ", "Save"))
            }
            Button(colors = ButtonDefaults.buttonColors(containerColor = ReaderPalette.TealStrong, contentColor = ReaderPalette.OnNavy), shape = RoundedCornerShape(14.dp), 
                onClick = { buildSignature()?.let { onSave(it, true) } },
                enabled = generated.first.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text(tr("حفظ واستخدام", "Save & use"))
            }
        }
    }
}
