package com.wathiq.pdfstudio.core.storage.annotations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationCodecTest {

    private fun ink(id: String = "ink-1", page: Int = 0) = PdfAnnotation(
        id = id, pageIndex = page, kind = AnnotationKind.INK,
        colorArgb = 0xFF112233.toInt(), strokeWidthNorm = 0.004f,
        points = listOf(NormalizedPoint(0.1f, 0.2f), NormalizedPoint(0.3f, 0.45f)),
        createdAtEpochMs = 1_700_000_000_000L
    )

    @Test
    fun `round trip preserves every kind geometry color and arabic note text`() {
        val annotations = listOf(
            ink(),
            PdfAnnotation(
                "hl-1", 2, AnnotationKind.HIGHLIGHT, 0x66FFEB3B, 0.03f,
                rect = NormalizedRect(0.1f, 0.2f, 0.9f, 0.26f),
                createdAtEpochMs = 10L
            ),
            PdfAnnotation(
                "note-1", 2, AnnotationKind.NOTE, 0xFFFFC107.toInt(), 0.002f,
                points = listOf(NormalizedPoint(0.85f, 0.15f)),
                text = "ملاحظة مهمة\nسطر ثانٍ\tمع جدولة | وفواصل,;:= \"اقتباس\"",
                createdAtEpochMs = 11L
            ),
            PdfAnnotation(
                "arrow-1", 3, AnnotationKind.ARROW, 0xFFD32F2F.toInt(), 0.005f,
                points = listOf(NormalizedPoint(0f, 1f), NormalizedPoint(1f, 0f)),
                createdAtEpochMs = 12L
            ),
            PdfAnnotation(
                "rect-1", 3, AnnotationKind.RECT, 0xFF1976D2.toInt(), 0.003f,
                rect = NormalizedRect(0.2f, 0.2f, 0.6f, 0.5f),
                createdAtEpochMs = 13L
            ),
            PdfAnnotation(
                "ellipse-1", 4, AnnotationKind.ELLIPSE, 0xFF388E3C.toInt(), 0.003f,
                rect = NormalizedRect(0.25f, 0.3f, 0.75f, 0.7f),
                createdAtEpochMs = 14L
            ),
            PdfAnnotation(
                "line-1", 4, AnnotationKind.LINE, 0xFF000000.toInt(), 0.0025f,
                points = listOf(NormalizedPoint(0.05f, 0.5f), NormalizedPoint(0.95f, 0.5f)),
                createdAtEpochMs = 15L
            ),
            // Freehand highlight (points, no rect) and rect-anchored note.
            PdfAnnotation(
                "hl-2", 5, AnnotationKind.HIGHLIGHT, 0x6600BCD4, 0.04f,
                points = listOf(NormalizedPoint(0.1f, 0.1f), NormalizedPoint(0.8f, 0.12f)),
                createdAtEpochMs = 16L
            ),
            PdfAnnotation(
                "note-2", 5, AnnotationKind.NOTE, 0xFFFF9800.toInt(), 0.002f,
                rect = NormalizedRect(0.7f, 0.05f, 0.78f, 0.11f),
                text = "تنبيه",
                createdAtEpochMs = 17L
            )
        )
        val encoded = encodeAnnotations(annotations)
        assertEquals(annotations.size + 1, encoded.lines().size)
        assertEquals(annotations, decodeAnnotations(encoded))
    }

    @Test
    fun `order and duplicate ids are preserved - no dedupe in this layer`() {
        val later = ink(id = "dup", page = 9)
        val earlier = ink(id = "dup", page = 1)
        val other = ink(id = "other", page = 5)
        assertEquals(
            listOf(later, earlier, other),
            decodeAnnotations(encodeAnnotations(listOf(later, earlier, other)))
        )
    }

    @Test
    fun `empty and corrupt values decode to empty, unknown version too`() {
        assertEquals(emptyList<PdfAnnotation>(), decodeAnnotations(encodeAnnotations(emptyList())))
        assertEquals(emptyList<PdfAnnotation>(), decodeAnnotations(null))
        assertEquals(emptyList<PdfAnnotation>(), decodeAnnotations(""))
        assertEquals(emptyList<PdfAnnotation>(), decodeAnnotations("   \n\n"))
        assertEquals(emptyList<PdfAnnotation>(), decodeAnnotations("garbage"))
        val entry = encodeAnnotations(listOf(ink())).lines().last()
        for (version in listOf("v0", "v2", "v999", "")) {
            assertEquals(emptyList<PdfAnnotation>(), decodeAnnotations("$version\n$entry"))
        }
    }

    @Test
    fun `decode skips malformed lines and keeps valid entries`() {
        val valid = ink()
        val malformed = listOf(
            "",
            "بدون فواصل",
            "aWQ\t0\tink", // missing fields
            "aWQ\t0\tink\tff112233\t0.004\t1\t0.1,0.2\t-\t-\textra", // extra field
            "aWQ\t-1\tink\tff112233\t0.004\t1\t0.1,0.2\t-\t-", // negative page
            "aWQ\tليس\tink\tff112233\t0.004\t1\t0.1,0.2\t-\t-", // non-numeric page
            "aWQ\t0\tscribble\tff112233\t0.004\t1\t0.1,0.2\t-\t-", // unknown kind
            "aWQ\t0\tink\tzzzzzzzz\t0.004\t1\t0.1,0.2\t-\t-", // bad color
            "aWQ\t0\tink\tff112233\tNaN\t1\t0.1,0.2\t-\t-", // NaN stroke
            "aWQ\t0\tink\tff112233\t0\t1\t0.1,0.2\t-\t-", // zero stroke
            "aWQ\t0\tink\tff112233\t0.004\tليس\t0.1,0.2\t-\t-", // bad timestamp
            "aWQ\t0\tink\tff112233\t0.004\t1\tNaN,0.2\t-\t-", // NaN coordinate
            "aWQ\t0\tink\tff112233\t0.004\t1\t0.1\t-\t-", // malformed point
            "aWQ\t0\tink\tff112233\t0.004\t1\t-\t-\t-", // ink without points
            "aWQ\t0\tarrow\tff112233\t0.004\t1\t0.1,0.2\t-\t-", // arrow needs 2 points
            "aWQ\t0\trect\tff112233\t0.004\t1\t-\t0.5,0.5,0.5,0.9\t-", // degenerate rect
            "aWQ\t0\tnote\tff112233\t0.004\t1\t0.1,0.2\t-\t-", // note without text
            "aWQ\t0\tnote\tff112233\t0.004\t1\t0.1,0.2\t-\t!!!", // bad base64 text
            "!!!\t0\tink\tff112233\t0.004\t1\t0.1,0.2\t-\t-" // bad base64 id
        )
        val raw = encodeAnnotations(listOf(valid)) + "\n" + malformed.joinToString("\n")
        assertEquals(listOf(valid), decodeAnnotations(raw))
    }

    @Test
    fun `out of range values are clamped and rect corners ordered`() {
        val raw = "v1\naWQ\t3\tink\t80ff0000\t9.0\t-5\t-0.5,1.7;2.0,-1.0\t0.9,0.8,0.1,0.2\t-"
        val decoded = decodeAnnotations(raw).single()
        assertEquals("id", decoded.id)
        assertEquals(0x80FF0000.toInt(), decoded.colorArgb)
        assertEquals(MAX_STROKE_WIDTH_NORM, decoded.strokeWidthNorm)
        assertEquals(0L, decoded.createdAtEpochMs)
        assertEquals(
            listOf(NormalizedPoint(0f, 1f), NormalizedPoint(1f, 0f)),
            decoded.points
        )
        assertEquals(NormalizedRect(0.1f, 0.2f, 0.9f, 0.8f), decoded.rect)

        val tinyStroke = normalizeAnnotation(ink().copy(strokeWidthNorm = 0.000001f))
        assertEquals(MIN_STROKE_WIDTH_NORM, tinyStroke?.strokeWidthNorm)
    }

    @Test
    fun `normalize rejects invalid annotations and drops text for non-notes`() {
        assertNull(normalizeAnnotation(ink().copy(id = "  ")))
        assertNull(normalizeAnnotation(ink().copy(id = "x".repeat(MAX_ANNOTATION_ID_LENGTH + 1))))
        assertNull(normalizeAnnotation(ink().copy(pageIndex = -1)))
        assertNull(normalizeAnnotation(ink().copy(strokeWidthNorm = Float.NaN)))
        assertNull(normalizeAnnotation(ink().copy(strokeWidthNorm = -0.1f)))
        assertNull(normalizeAnnotation(ink().copy(points = emptyList())))
        assertNull(
            normalizeAnnotation(
                ink().copy(points = listOf(NormalizedPoint(Float.POSITIVE_INFINITY, 0f)))
            )
        )
        assertNull(
            normalizeAnnotation(
                ink().copy(
                    points = List(MAX_POINTS_PER_ANNOTATION + 1) {
                        NormalizedPoint(0.5f, 0.5f)
                    }
                )
            )
        )
        assertNull(
            normalizeAnnotation(
                ink().copy(kind = AnnotationKind.LINE, points = ink().points + ink().points)
            )
        )
        assertNull(
            normalizeAnnotation(
                PdfAnnotation(
                    "n", 0, AnnotationKind.NOTE, 0, 0.002f,
                    points = listOf(NormalizedPoint(0.5f, 0.5f)),
                    text = "   ", createdAtEpochMs = 0L
                )
            )
        )
        // Text on a non-note is dropped, not an error.
        assertNull(normalizeAnnotation(ink().copy(text = "ليست ملاحظة"))?.text)
        // Encode drops invalid entries, keeps valid ones.
        assertEquals(
            listOf(ink()),
            decodeAnnotations(encodeAnnotations(listOf(ink().copy(pageIndex = -2), ink())))
        )
    }

    @Test
    fun `limits cap annotations per document and note text length`() {
        val many = List(MAX_ANNOTATIONS_PER_DOCUMENT + 50) { ink(id = "a-$it") }
        val decoded = decodeAnnotations(encodeAnnotations(many))
        assertEquals(MAX_ANNOTATIONS_PER_DOCUMENT, decoded.size)
        assertEquals("a-0", decoded.first().id)
        assertEquals("a-${MAX_ANNOTATIONS_PER_DOCUMENT - 1}", decoded.last().id)

        val longNote = PdfAnnotation(
            "n", 0, AnnotationKind.NOTE, 0, 0.002f,
            points = listOf(NormalizedPoint(0.5f, 0.5f)),
            text = "أ".repeat(MAX_NOTE_TEXT_LENGTH + 500),
            createdAtEpochMs = 0L
        )
        assertEquals(
            MAX_NOTE_TEXT_LENGTH,
            decodeAnnotations(encodeAnnotations(listOf(longNote))).single().text?.length
        )
        // A surrogate pair straddling the cap is not split.
        val emojiNote = longNote.copy(
            text = "أ".repeat(MAX_NOTE_TEXT_LENGTH - 1) + "😀" + "أ".repeat(10)
        )
        val truncated = normalizeAnnotation(emojiNote)?.text.orEmpty()
        assertEquals(MAX_NOTE_TEXT_LENGTH - 1, truncated.length)
        assertTrue(!truncated.last().isHighSurrogate())
    }

    @Test
    fun `document key derivation matches bookmarks identity handling`() {
        assertEquals(
            "doc_abcdef0123456789",
            annotationPreferenceKeyName("ABCDEF0123456789")
        )
        val hashed = annotationPreferenceKeyName("content://provider/doc/1")
        assertTrue(hashed.startsWith("doc_h_"))
        assertTrue(!hashed.contains("content"))
    }

    @Test
    fun `encoded form does not contain raw note text or id`() {
        val note = PdfAnnotation(
            "secret-id-123", 0, AnnotationKind.NOTE, 0, 0.002f,
            points = listOf(NormalizedPoint(0.5f, 0.5f)),
            text = "نص سري لا يظهر خاماً",
            createdAtEpochMs = 1L
        )
        val encoded = encodeAnnotations(listOf(note))
        assertTrue(!encoded.contains("secret-id-123"))
        assertTrue(!encoded.contains("نص سري"))
        assertEquals(note, decodeAnnotations(encoded).single())
    }
}
