package com.wathiq.pdfstudio.core.storage.signatures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignatureCodecTest {

    private fun drawn(id: String = "sig-1") = SavedSignature(
        id = id,
        name = "توقيعي الرسمي",
        kind = SavedSignatureKind.DRAWN,
        text = null,
        style = null,
        strokes = listOf(
            SignatureStroke(
                points = listOf(
                    SignaturePoint(0.05f, 0.8f),
                    SignaturePoint(0.4f, 0.2f),
                    SignaturePoint(0.95f, 0.6f)
                ),
                widthNorm = 0.012f
            ),
            // A single-point stroke is a dot (for example over a letter).
            SignatureStroke(
                points = listOf(SignaturePoint(0.5f, 0.1f)),
                widthNorm = 0.02f
            )
        ),
        colorArgb = 0xFF112233.toInt(),
        aspectRatio = 3.2f,
        createdAtEpochMs = 1_700_000_000_000L
    )

    private fun text(id: String = "sig-2") = SavedSignature(
        id = id,
        name = "توقيع نصي",
        kind = SavedSignatureKind.TEXT,
        text = "سلمان سليم",
        style = "script-1",
        strokes = emptyList(),
        colorArgb = 0xFF000080.toInt(),
        aspectRatio = 2.5f,
        createdAtEpochMs = 1_700_000_100_000L
    )

    @Test
    fun `round trip preserves drawn strokes and arabic text signatures`() {
        val signatures = listOf(
            drawn(),
            text(),
            // Internal newlines/tabs survive verbatim through the encoding.
            text(id = "sig-3").copy(
                name = "اسم\nبأسطر\tوجدولة",
                text = "Salman | Saleem,;:= \"quoted\""
            ),
            drawn(id = "sig-4").copy(
                colorArgb = 0x801976D2.toInt(),
                aspectRatio = 0.5f,
                createdAtEpochMs = 0L
            )
        )
        val encoded = encodeSignatures(signatures)
        assertEquals(signatures.size + 1, encoded.lines().size)
        assertEquals(signatures, decodeSignatures(encoded))
    }

    @Test
    fun `order is preserved and duplicate ids keep the first entry`() {
        val first = drawn(id = "dup")
        val second = text(id = "dup")
        val other = text(id = "other")
        assertEquals(
            listOf(other, first),
            decodeSignatures(encodeSignatures(listOf(other, first, second)))
        )
        // Same rule for corrupt stored data holding duplicate ids.
        val raw = encodeSignatures(listOf(first)) + "\n" +
            encodeSignatures(listOf(second)).lines().last()
        assertEquals(listOf(first), decodeSignatures(raw))
    }

    @Test
    fun `empty and corrupt values decode to empty, unknown version too`() {
        assertEquals(
            emptyList<SavedSignature>(),
            decodeSignatures(encodeSignatures(emptyList()))
        )
        assertEquals(emptyList<SavedSignature>(), decodeSignatures(null))
        assertEquals(emptyList<SavedSignature>(), decodeSignatures(""))
        assertEquals(emptyList<SavedSignature>(), decodeSignatures("   \n\n"))
        assertEquals(emptyList<SavedSignature>(), decodeSignatures("garbage"))
        val entry = encodeSignatures(listOf(drawn())).lines().last()
        for (version in listOf("v0", "v2", "v999", "")) {
            assertEquals(emptyList<SavedSignature>(), decodeSignatures("$version\n$entry"))
        }
    }

    @Test
    fun `decode skips malformed lines and keeps valid entries`() {
        val valid = drawn()
        // Fields: id, name, kind, text, style, color, aspect, created, strokes.
        // "aWQ" = "id", "bmFtZQ" = "name" in unpadded Base64url.
        val malformed = listOf(
            "",
            "بدون فواصل",
            "aWQ\tbmFtZQ\tdrawn", // missing fields
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t0.01:0.1,0.2\textra",
            "aWQ\tbmFtZQ\tscribble\t-\t-\tff112233\t3.0\t1\t0.01:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tzzzzzzzz\t3.0\t1\t0.01:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\tNaN\t1\t0.01:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t0\t1\t0.01:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t-2.0\t1\t0.01:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\tليس\t0.01:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t-", // drawn, no strokes
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\tNaN:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t0:0.1,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t0.01:NaN,0.2",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t0.01:0.1",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t0.01:",
            "aWQ\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t0.1,0.2",
            "aWQ\tbmFtZQ\ttext\t-\t-\tff112233\t3.0\t1\t-", // text without text
            "aWQ\tbmFtZQ\ttext\t!!!\t-\tff112233\t3.0\t1\t-", // bad base64 text
            "!!!\tbmFtZQ\tdrawn\t-\t-\tff112233\t3.0\t1\t0.01:0.1,0.2",
            "aWQ\t!!!\tdrawn\t-\t-\tff112233\t3.0\t1\t0.01:0.1,0.2"
        )
        val raw = encodeSignatures(listOf(valid)) + "\n" +
            malformed.joinToString("\n")
        assertEquals(listOf(valid), decodeSignatures(raw))
    }

    @Test
    fun `out of range values are clamped into the signature box`() {
        val raw = "v1\naWQ\tbmFtZQ\tdrawn\t-\t-\t80ff0000\t99.0\t-5\t" +
            "9.0:-0.5,1.7;2.0,-1.0|0.000001:0.5,0.5"
        val decoded = decodeSignatures(raw).single()
        assertEquals("id", decoded.id)
        assertEquals("name", decoded.name)
        assertEquals(0x80FF0000.toInt(), decoded.colorArgb)
        assertEquals(MAX_SIGNATURE_ASPECT_RATIO, decoded.aspectRatio)
        assertEquals(0L, decoded.createdAtEpochMs)
        assertEquals(
            listOf(SignaturePoint(0f, 1f), SignaturePoint(1f, 0f)),
            decoded.strokes[0].points
        )
        assertEquals(MAX_SIGNATURE_STROKE_WIDTH_NORM, decoded.strokes[0].widthNorm)
        assertEquals(MIN_SIGNATURE_STROKE_WIDTH_NORM, decoded.strokes[1].widthNorm)

        val narrow = normalizeSavedSignature(drawn().copy(aspectRatio = 0.001f))
        assertEquals(MIN_SIGNATURE_ASPECT_RATIO, narrow?.aspectRatio)
        // -0.0 folds to 0.0 so stored equality is stable.
        val negativeZero = normalizeSavedSignature(
            drawn().copy(
                strokes = listOf(
                    SignatureStroke(listOf(SignaturePoint(-0f, -0f)), 0.01f)
                )
            )
        )
        assertEquals(
            listOf(SignaturePoint(0f, 0f)),
            negativeZero?.strokes?.single()?.points
        )
    }

    @Test
    fun `normalize rejects invalid signatures and enforces kind payloads`() {
        assertNull(normalizeSavedSignature(drawn().copy(id = "  ")))
        assertNull(
            normalizeSavedSignature(
                drawn().copy(id = "x".repeat(MAX_SIGNATURE_ID_LENGTH + 1))
            )
        )
        assertNull(normalizeSavedSignature(drawn().copy(name = "   ")))
        assertNull(normalizeSavedSignature(drawn().copy(aspectRatio = Float.NaN)))
        assertNull(
            normalizeSavedSignature(
                drawn().copy(aspectRatio = Float.POSITIVE_INFINITY)
            )
        )
        assertNull(normalizeSavedSignature(drawn().copy(aspectRatio = 0f)))
        assertNull(normalizeSavedSignature(drawn().copy(strokes = emptyList())))
        assertNull(
            normalizeSavedSignature(
                drawn().copy(strokes = listOf(SignatureStroke(emptyList(), 0.01f)))
            )
        )
        assertNull(
            normalizeSavedSignature(
                drawn().copy(
                    strokes = listOf(
                        SignatureStroke(
                            listOf(SignaturePoint(Float.NaN, 0.5f)), 0.01f
                        )
                    )
                )
            )
        )
        assertNull(
            normalizeSavedSignature(
                drawn().copy(
                    strokes = listOf(
                        SignatureStroke(
                            listOf(SignaturePoint(0.5f, Float.NEGATIVE_INFINITY)),
                            0.01f
                        )
                    )
                )
            )
        )
        assertNull(
            normalizeSavedSignature(
                drawn().copy(
                    strokes = listOf(
                        SignatureStroke(
                            listOf(SignaturePoint(0.5f, 0.5f)), Float.NaN
                        )
                    )
                )
            )
        )
        assertNull(normalizeSavedSignature(text().copy(text = null)))
        assertNull(normalizeSavedSignature(text().copy(text = "   ")))

        // Cross-kind payload is dropped, not an error.
        assertNull(normalizeSavedSignature(drawn().copy(text = "ليس نصاً"))?.text)
        assertEquals(
            emptyList<SignatureStroke>(),
            normalizeSavedSignature(text().copy(strokes = drawn().strokes))?.strokes
        )
        // Name/text/style are trimmed; a blank style becomes null.
        val trimmed = normalizeSavedSignature(
            text().copy(name = "  اسمي  ", text = "  سلمان  ", style = "   ")
        )
        assertEquals("اسمي", trimmed?.name)
        assertEquals("سلمان", trimmed?.text)
        assertNull(trimmed?.style)
        // Encode drops invalid entries, keeps valid ones.
        assertEquals(
            listOf(drawn()),
            decodeSignatures(
                encodeSignatures(listOf(drawn().copy(name = ""), drawn()))
            )
        )
    }

    @Test
    fun `limits cap library size strokes points and field lengths`() {
        val many = List(MAX_SAVED_SIGNATURES + 10) { drawn(id = "s-$it") }
        val decoded = decodeSignatures(encodeSignatures(many))
        assertEquals(MAX_SAVED_SIGNATURES, decoded.size)
        assertEquals("s-0", decoded.first().id)
        assertEquals("s-${MAX_SAVED_SIGNATURES - 1}", decoded.last().id)

        val dot = SignatureStroke(listOf(SignaturePoint(0.5f, 0.5f)), 0.01f)
        assertNull(
            normalizeSavedSignature(
                drawn().copy(strokes = List(MAX_STROKES_PER_SIGNATURE + 1) { dot })
            )
        )
        assertNotNull(
            normalizeSavedSignature(
                drawn().copy(strokes = List(MAX_STROKES_PER_SIGNATURE) { dot })
            )
        )
        val longStroke = SignatureStroke(
            List(MAX_POINTS_PER_STROKE + 1) { SignaturePoint(0.5f, 0.5f) },
            0.01f
        )
        assertNull(normalizeSavedSignature(drawn().copy(strokes = listOf(longStroke))))
        // Total points across strokes is capped even when each stroke is legal.
        val fullStroke = SignatureStroke(
            List(MAX_POINTS_PER_STROKE) { SignaturePoint(0.5f, 0.5f) },
            0.01f
        )
        val strokesAtTotalCap =
            MAX_TOTAL_POINTS_PER_SIGNATURE / MAX_POINTS_PER_STROKE
        assertNotNull(
            normalizeSavedSignature(
                drawn().copy(strokes = List(strokesAtTotalCap) { fullStroke })
            )
        )
        assertNull(
            normalizeSavedSignature(
                drawn().copy(strokes = List(strokesAtTotalCap + 1) { fullStroke })
            )
        )

        val longFields = normalizeSavedSignature(
            text().copy(
                name = "أ".repeat(MAX_SIGNATURE_NAME_LENGTH + 50),
                text = "ب".repeat(MAX_SIGNATURE_TEXT_LENGTH + 50),
                style = "s".repeat(MAX_SIGNATURE_STYLE_LENGTH + 50)
            )
        )
        assertEquals(MAX_SIGNATURE_NAME_LENGTH, longFields?.name?.length)
        assertEquals(MAX_SIGNATURE_TEXT_LENGTH, longFields?.text?.length)
        assertEquals(MAX_SIGNATURE_STYLE_LENGTH, longFields?.style?.length)
        // A surrogate pair straddling the cap is not split.
        val emojiName = normalizeSavedSignature(
            drawn().copy(
                name = "أ".repeat(MAX_SIGNATURE_NAME_LENGTH - 1) + "😀" +
                    "أ".repeat(10)
            )
        )?.name.orEmpty()
        assertEquals(MAX_SIGNATURE_NAME_LENGTH - 1, emojiName.length)
        assertTrue(!emojiName.last().isHighSurrogate())
    }

    @Test
    fun `encoded form does not contain raw id name or text`() {
        val signature = text(id = "secret-id-123").copy(
            name = "اسم سري",
            text = "نص سري لا يظهر خاماً"
        )
        val encoded = encodeSignatures(listOf(signature))
        assertTrue(!encoded.contains("secret-id-123"))
        assertTrue(!encoded.contains("اسم سري"))
        assertTrue(!encoded.contains("نص سري"))
        assertEquals(signature, decodeSignatures(encoded).single())
    }
}
