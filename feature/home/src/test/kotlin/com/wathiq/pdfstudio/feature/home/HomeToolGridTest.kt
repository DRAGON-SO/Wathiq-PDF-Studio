package com.wathiq.pdfstudio.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeToolGridTest {
    @Test
    fun `phone uses two columns and wide screens use three`() {
        assertEquals(1, homeToolColumns(widthDp = 319f, fontScale = 1f))
        assertEquals(2, homeToolColumns(widthDp = 320f, fontScale = 1f))
        assertEquals(2, homeToolColumns(widthDp = 390f, fontScale = 1f))
        assertEquals(3, homeToolColumns(widthDp = 560f, fontScale = 1f))
        assertEquals(3, homeToolColumns(widthDp = 700f, fontScale = 1f))
    }

    @Test
    fun `large fonts reduce columns consistently`() {
        assertEquals(1, homeToolColumns(widthDp = 390f, fontScale = 1.3f))
        assertEquals(2, homeToolColumns(widthDp = 440f, fontScale = 1.3f))
        assertEquals(2, homeToolColumns(widthDp = 700f, fontScale = 2f))
        assertEquals(3, homeToolColumns(widthDp = 720f, fontScale = 2f))
    }
}
