package com.wathiq.pdfstudio.core.common.preferences

/**
 * Pure colour-matrix maths for the reader page-appearance feature.
 *
 * Returns a 4x5 row-major matrix (20 values, translation column in
 * 0..255 units) suitable for Compose/Android `ColorMatrix`. The matrix
 * is applied at display time to the rendered page bitmap only; the PDF
 * file, search highlights and bookmarks are never touched.
 *
 * - [PageAppearanceMode.ORIGINAL]: identity (document colours as-is).
 * - [PageAppearanceMode.NIGHT]: a real dark reading mode for the page
 *   itself — luminance is inverted while colour direction is kept, so
 *   text becomes light on a near-black page and coloured content keeps
 *   its hue instead of turning into its complement.
 * - [PageAppearanceMode.SEPIA]: a softened sepia tint so the page
 *   warms to a parchment tone while text stays dark and images and
 *   links stay recognisable.
 *
 * Brightness multiplies the mode matrix, so it dims/brightens the
 * already-treated page in every mode.
 */
fun pageAppearanceColorMatrixValues(
    mode: PageAppearanceMode,
    brightness: Float
): FloatArray {
    val modeMatrix = when (mode) {
        PageAppearanceMode.ORIGINAL -> identityMatrix()
        PageAppearanceMode.NIGHT -> nightMatrix()
        PageAppearanceMode.SEPIA -> sepiaMatrix()
    }
    val b = sanitizePageBrightness(brightness)
    if (b == PAGE_BRIGHTNESS_DEFAULT) return modeMatrix
    return multiplyMatrices(brightnessMatrix(b), modeMatrix)
}

private fun identityMatrix(): FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f, 0f,
    0f, 0f, 1f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f
)

private fun brightnessMatrix(b: Float): FloatArray = floatArrayOf(
    b, 0f, 0f, 0f, 0f,
    0f, b, 0f, 0f, 0f,
    0f, 0f, b, 0f, 0f,
    0f, 0f, 0f, 1f, 0f
)

/**
 * Luminance inversion that keeps colour direction: decompose each
 * pixel into Rec.709 luminance Y and chroma (c - Y), invert Y
 * compressed (white -> 24, black -> 228, so neither pure-black glare
 * nor pure-white text), and keep 75% of the chroma. Coloured content
 * therefore keeps its hue direction (green stays green, a blue link
 * stays blue) instead of flipping to its complement as a plain invert
 * would. A 4x5 matrix cannot truly separate text from photos, so
 * images are lightness-inverted too, with reduced clipping.
 */
private fun nightMatrix(): FloatArray = floatArrayOf(
    0.4205f, -1.1086f, -0.1119f, 0f, 228f,
    -0.3295f, -0.3586f, -0.1119f, 0f, 228f,
    -0.3295f, -1.1086f, 0.6381f, 0f, 228f,
    0f, 0f, 0f, 1f, 0f
)

/**
 * Sepia softened for documents: 65% of a normalised sepia (white ->
 * parchment about 247,240,221; black -> dark brown about 10,7,3)
 * blended with 35% identity, so dark text stays dark and a blue link
 * remains recognisably blue instead of collapsing to brown.
 */
private fun sepiaMatrix(): FloatArray = floatArrayOf(
    0.518f, 0.330f, 0.081f, 0f, 10.4f,
    0.163f, 0.671f, 0.079f, 0f, 7.2f,
    0.146f, 0.286f, 0.420f, 0f, 3.3f,
    0f, 0f, 0f, 1f, 0f
)

/** Returns `a ∘ b`: applies [b] first, then [a]. Both are 4x5 matrices. */
private fun multiplyMatrices(a: FloatArray, b: FloatArray): FloatArray {
    val result = FloatArray(20)
    for (row in 0 until 4) {
        for (col in 0 until 5) {
            var sum = 0f
            for (k in 0 until 4) {
                sum += a[row * 5 + k] * b[k * 5 + col]
            }
            if (col == 4) sum += a[row * 5 + 4]
            result[row * 5 + col] = sum
        }
    }
    return result
}
