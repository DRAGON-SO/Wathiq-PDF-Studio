package com.wathiq.pdfstudio.feature.reader

import com.wathiq.pdfstudio.core.storage.annotations.AnnotationKind
import com.wathiq.pdfstudio.core.storage.annotations.NormalizedRect
import com.wathiq.pdfstudio.core.storage.signatures.SavedSignature
import com.wathiq.pdfstudio.core.storage.signatures.SavedSignatureKind
import com.wathiq.pdfstudio.core.storage.signatures.SignaturePoint
import com.wathiq.pdfstudio.core.storage.signatures.SignatureStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignatureLayerTest {

    private fun signature(
        strokes: List<SignatureStroke>,
        text: String? = null,
        style: String? = null
    ) = SavedSignature(
        id = "sig-1",
        name = "Test",
        kind = SavedSignatureKind.DRAWN,
        text = text,
        style = style,
        strokes = strokes,
        colorArgb = 0xFF1A237E.toInt(),
        aspectRatio = 3f,
        createdAtEpochMs = 123L
    )

    private val rect = NormalizedRect(left = 0.5f, top = 0.8f, right = 0.8f, bottom = 0.9f)

    @Test
    fun `each stroke becomes an ink annotation mapped into the rect`() {
        val placement = SignaturePlacement(
            signature = signature(
                listOf(
                    SignatureStroke(
                        points = listOf(
                            SignaturePoint(0f, 0f),
                            SignaturePoint(0.5f, 1f),
                            SignaturePoint(1f, 0.5f)
                        ),
                        widthNorm = 0.01f
                    ),
                    SignatureStroke(
                        points = listOf(SignaturePoint(0.25f, 0.25f)),
                        widthNorm = 0.02f
                    )
                )
            ),
            pageIndex = 4,
            rect = rect
        )

        val annotations = signatureToAnnotations(placement)

        assertEquals(2, annotations.size)
        val first = annotations[0]
        assertEquals(AnnotationKind.INK, first.kind)
        assertEquals(4, first.pageIndex)
        assertEquals(0xFF1A237E.toInt(), first.colorArgb)
        assertEquals(0.5f, first.points[0].x, 0.0001f)
        assertEquals(0.8f, first.points[0].y, 0.0001f)
        assertEquals(0.65f, first.points[1].x, 0.0001f)
        assertEquals(0.9f, first.points[1].y, 0.0001f)
        assertEquals(0.8f, first.points[2].x, 0.0001f)
        assertEquals(0.85f, first.points[2].y, 0.0001f)
        // Thickness scales with the placed width (0.3 of the page).
        assertEquals(0.003f, first.strokeWidthNorm, 0.0001f)
        assertEquals(0.006f, annotations[1].strokeWidthNorm, 0.0001f)
        // Single-point strokes (dots) are kept.
        assertEquals(1, annotations[1].points.size)
    }

    @Test
    fun `ids are unique and share the sig prefix`() {
        val placement = SignaturePlacement(
            signature = signature(
                List(3) {
                    SignatureStroke(
                        points = listOf(SignaturePoint(0f, 0f), SignaturePoint(1f, 1f)),
                        widthNorm = 0.01f
                    )
                }
            ),
            pageIndex = 0,
            rect = rect
        )

        val ids = signatureToAnnotations(placement).map { it.id }

        assertEquals(3, ids.toSet().size)
        assertTrue(ids.all { it.startsWith("sig-") })
        // Same group prefix, differing only by stroke index.
        assertEquals(1, ids.map { it.substringBeforeLast('-') }.toSet().size)
    }

    @Test
    fun `out of range points and widths are clamped`() {
        val placement = SignaturePlacement(
            signature = signature(
                listOf(
                    SignatureStroke(
                        points = listOf(
                            SignaturePoint(-0.5f, 1.5f),
                            SignaturePoint(2f, -1f)
                        ),
                        widthNorm = 10f
                    )
                )
            ),
            pageIndex = 0,
            rect = NormalizedRect(left = 0.9f, top = 0.9f, right = 1.4f, bottom = 1.2f)
        )

        val annotation = signatureToAnnotations(placement).single()

        assertTrue(annotation.points.all { it.x in 0f..1f && it.y in 0f..1f })
        assertTrue(annotation.strokeWidthNorm <= 0.25f)
    }

    @Test
    fun `empty strokes and degenerate rect produce nothing`() {
        assertTrue(
            signatureToAnnotations(
                SignaturePlacement(signature(emptyList()), 0, rect)
            ).isEmpty()
        )
        assertTrue(
            signatureToAnnotations(
                SignaturePlacement(
                    signature(
                        listOf(
                            SignatureStroke(
                                points = listOf(SignaturePoint(0f, 0f)),
                                widthNorm = 0.01f
                            )
                        )
                    ),
                    0,
                    NormalizedRect(0.5f, 0.5f, 0.5f, 0.6f)
                )
            ).isEmpty()
        )
    }
}
