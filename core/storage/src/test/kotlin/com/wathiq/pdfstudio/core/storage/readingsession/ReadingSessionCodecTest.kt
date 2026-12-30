package com.wathiq.pdfstudio.core.storage.readingsession

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingSessionCodecTest {

    @Test
    fun `round trip preserves page offset zoom and timestamp`() {
        val session = ReadingSession(42, 0.375f, 1.5f, 1_700_000_000_000L)
        assertEquals(session, decodeReadingSession(encodeReadingSession(session)))
    }

    @Test
    fun `out of range values are clamped not trusted`() {
        val decoded = decodeReadingSession("v1\t3\t1.7\t99.0\t-5")
        assertEquals(ReadingSession(3, 1f, MAX_READING_ZOOM, 0L), decoded)
        val low = decodeReadingSession("v1\t0\t-0.5\t0.01\t7")
        assertEquals(ReadingSession(0, 0f, MIN_READING_ZOOM, 7L), low)
    }

    @Test
    fun `corrupt values decode to null`() {
        assertNull(decodeReadingSession(null))
        assertNull(decodeReadingSession(""))
        assertNull(decodeReadingSession("v2\t1\t0.5\t1.0\t7"))
        assertNull(decodeReadingSession("v1\t-1\t0.5\t1.0\t7"))
        assertNull(decodeReadingSession("v1\t1\tNaN\t1.0\t7"))
        assertNull(decodeReadingSession("v1\t1\t0.5\tInfinity\t7"))
        assertNull(decodeReadingSession("v1\t1\t0.5"))
        assertNull(decodeReadingSession("garbage"))
    }

    @Test
    fun `invalid session normalizes to null`() {
        assertNull(normalizeReadingSession(ReadingSession(-1, 0f, 1f, 0L)))
        assertNull(normalizeReadingSession(ReadingSession(0, Float.NaN, 1f, 0L)))
        assertNull(normalizeReadingSession(ReadingSession(0, 0f, Float.POSITIVE_INFINITY, 0L)))
    }

    @Test
    fun `document key derivation matches bookmarks identity handling`() {
        // Safe hex fingerprint used as-is, lower-cased.
        assertEquals(
            "doc_abcdef0123456789",
            readingSessionPreferenceKeyName("ABCDEF0123456789")
        )
        // Non-hex identifiers are hashed, never stored raw.
        val hashed = readingSessionPreferenceKeyName("content://provider/doc/1")
        assertTrue(hashed.startsWith("doc_h_"))
        assertTrue(!hashed.contains("content"))
    }
}
