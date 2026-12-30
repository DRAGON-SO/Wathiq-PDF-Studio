package com.wathiq.pdfstudio.core.common.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageAppearanceTest {

    /** Applies a 4x5 matrix to an RGB triple (0..255), clamped. */
    private fun apply(m: FloatArray, r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        fun channel(row: Int): Float =
            (m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4])
                .coerceIn(0f, 255f)
        return Triple(channel(0), channel(1), channel(2))
    }

    @Test
    fun `original at default brightness is identity`() {
        val m = pageAppearanceColorMatrixValues(PageAppearanceMode.ORIGINAL, 1f)
        assertEquals(Triple(10f, 120f, 250f), apply(m, 10f, 120f, 250f))
        assertEquals(Triple(255f, 255f, 255f), apply(m, 255f, 255f, 255f))
    }

    @Test
    fun `night turns white page near black and black text near white`() {
        val m = pageAppearanceColorMatrixValues(PageAppearanceMode.NIGHT, 1f)
        val (wr, wg, wb) = apply(m, 255f, 255f, 255f)
        assertTrue(wr < 32f && wg < 32f && wb < 40f)
        val (br, bg, bb) = apply(m, 0f, 0f, 0f)
        assertTrue(br > 220f && bg > 220f && bb > 220f)
        // Mid grey stays mid-ish (lightness inverted around the middle).
        val (gr, _, _) = apply(m, 128f, 128f, 128f)
        assertTrue(gr in 100f..160f)
        // Green stays green-dominant, not its complement.
        val (er, eg, eb) = apply(m, 0f, 150f, 0f)
        assertTrue(eg > er && eg > eb)
    }

    @Test
    fun `night keeps red dominant instead of complement cyan`() {
        val m = pageAppearanceColorMatrixValues(PageAppearanceMode.NIGHT, 1f)
        val (r, g, b) = apply(m, 200f, 30f, 30f)
        assertTrue(r > g && r > b)
    }

    @Test
    fun `sepia warms white to parchment and keeps black near black`() {
        val m = pageAppearanceColorMatrixValues(PageAppearanceMode.SEPIA, 1f)
        val (r, g, b) = apply(m, 255f, 255f, 255f)
        assertTrue(r > g && g > b && b > 180f)
        val (br, bg, bb) = apply(m, 0f, 0f, 0f)
        assertTrue(br < 20f && bg < 20f && bb < 20f)
        // A blue link stays blue-dominant under sepia.
        val (lr, lg, lb) = apply(m, 0f, 0f, 238f)
        assertTrue(lb > lr && lb > lg)
        // Dark text stays dark.
        val (tr, tg, tb) = apply(m, 20f, 20f, 20f)
        assertTrue(tr < 80f && tg < 80f && tb < 80f)
    }

    @Test
    fun `brightness scales every mode and is sanitized`() {
        val dim = pageAppearanceColorMatrixValues(PageAppearanceMode.ORIGINAL, 0.5f)
        val (r, _, _) = apply(dim, 200f, 200f, 200f)
        assertEquals(100f, r, 0.01f)

        val nightDim = pageAppearanceColorMatrixValues(PageAppearanceMode.NIGHT, 0.5f)
        val (nr, _, _) = apply(nightDim, 0f, 0f, 0f)
        assertTrue(nr in 100f..140f)

        // Out-of-range and non-finite values are clamped/fallen back.
        assertEquals(PAGE_BRIGHTNESS_MIN, sanitizePageBrightness(0f), 0f)
        assertEquals(PAGE_BRIGHTNESS_MAX, sanitizePageBrightness(9f), 0f)
        assertEquals(PAGE_BRIGHTNESS_DEFAULT, sanitizePageBrightness(Float.NaN), 0f)
        assertEquals(
            PAGE_BRIGHTNESS_DEFAULT,
            sanitizePageBrightness(Float.POSITIVE_INFINITY),
            0f
        )
    }

    @Test
    fun `alpha row is untouched in all modes`() {
        for (mode in PageAppearanceMode.entries) {
            val m = pageAppearanceColorMatrixValues(mode, 0.8f)
            assertEquals(20, m.size)
            assertEquals(0f, m[15], 0f)
            assertEquals(0f, m[16], 0f)
            assertEquals(0f, m[17], 0f)
            assertEquals(1f, m[18], 0f)
            assertEquals(0f, m[19], 0f)
        }
    }
}
