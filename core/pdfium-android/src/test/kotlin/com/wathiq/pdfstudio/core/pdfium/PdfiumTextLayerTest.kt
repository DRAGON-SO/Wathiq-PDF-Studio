package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Text-layer contract tests with fake bridge/native functions: model
 * validation, wire encoding, actor validation/defensive copies and
 * bridge-port result handling. The real insertion (font embedding,
 * render modes, rollback, Arabic search after save/reopen) is
 * native behavior and is not claimed by these JVM tests.
 */
class PdfiumTextLayerTest {

    private fun item(
        pageIndex: Int = 0,
        text: String = "مرحبا",
        argb: Int = 0,
        coverArgb: Int = 0
    ) = PdfiumTextLayerItem(
        pageIndex = pageIndex,
        text = text,
        left = 100f,
        top = 724f,
        right = 300f,
        bottom = 700f,
        fontSizePoints = 24f,
        argb = argb,
        coverArgb = coverArgb
    )

    private val fontBytes = ByteArray(64) { it.toByte() }

    @Test
    fun modelRejectsInvalidItems() {
        val invalid: List<() -> PdfiumTextLayerItem> = listOf(
            { item(pageIndex = -1) },
            { item(text = "") },
            { item(text = "a\u0000b") },
            { item(text = "\uD800") },
            { item(text = "\uDC00") },
            { item(text = "x".repeat(PDFIUM_TEXT_LAYER_MAX_CHARS_PER_ITEM + 1)) },
            { item().copy(left = 300f, right = 300f) },
            { item().copy(bottom = 724f, top = 724f) },
            { item().copy(left = Float.NaN) },
            { item().copy(right = Float.POSITIVE_INFINITY) },
            { item().copy(fontSizePoints = 0f) },
            { item().copy(fontSizePoints = -1f) },
            {
                item().copy(
                    fontSizePoints =
                        PDFIUM_TEXT_LAYER_MAX_FONT_SIZE_POINTS + 1f
                )
            }
        )
        for (make in invalid) {
            try {
                make()
                fail("Expected invalid text layer item rejection")
            } catch (_: IllegalArgumentException) {
            }
        }
        // Defaults are the invisible OCR layer without a cover.
        assertEquals(0, item().argb)
        assertEquals(0, item().coverArgb)
        assertTrue(isValidPdfiumTextLayer(listOf(item()), fontBytes))
        assertTrue(isValidPdfiumTextLayer(emptyList(), ByteArray(0)))
        assertFalse(isValidPdfiumTextLayer(listOf(item()), ByteArray(4)))
    }

    @Test
    fun extremeBoxFontGeometryIsAcceptedForNativeScaleClamp() =
        runBlocking {
            // A box/font-size pair whose horizontal fit scale would
            // fall outside [0.01, 100] is not rejected here: the
            // native layer clamps that item's scale to the nearest
            // bound instead of failing the whole batch. These JVM
            // tests only pin that such items stay valid and reach
            // the bridge unchanged; the clamp itself is native.
            val items = listOf(
                // Hairline box at a huge font size: scale << 0.01.
                item().copy(
                    right = 100.01f,
                    fontSizePoints =
                        PDFIUM_TEXT_LAYER_MAX_FONT_SIZE_POINTS
                ),
                // Widest box at a tiny font size: scale >> 100.
                item().copy(
                    left = -PDFIUM_TEXT_LAYER_MAX_COORDINATE_POINTS,
                    right = PDFIUM_TEXT_LAYER_MAX_COORDINATE_POINTS,
                    fontSizePoints = 0.01f
                )
            )
            assertTrue(isValidPdfiumTextLayer(items, fontBytes))
            withTimeout(10_000) {
                val bridge = FakeBridge()
                val actor = PdfiumActor(bridge)
                try {
                    val session = actor.open(FakeResource())
                    assertEquals(2, session.addTextLayer(items, fontBytes))
                    assertEquals(items, bridge.addedItems)
                    session.closeAndAwait()
                } finally {
                    actor.shutdownAndAwait()
                }
            }
        }

    @Test
    fun wireEncodingIsExact() {
        val items = listOf(
            item(text = "اب", argb = 0, coverArgb = 0xFFFFFFFF.toInt()),
            item(pageIndex = 2, text = "Hi", argb = 0xFF112233.toInt())
                .copy(left = 1f, top = 9f, right = 5f, bottom = 2f,
                    fontSizePoints = 7f)
        )
        val (ints, floats, chars) = encodePdfiumTextLayer(items)
        assertArrayEquals(
            intArrayOf(
                2,
                0, 0, 0xFFFFFFFF.toInt(), 2,
                2, 0xFF112233.toInt(), 0, 2
            ),
            ints
        )
        assertArrayEquals(
            floatArrayOf(100f, 724f, 300f, 700f, 24f, 1f, 9f, 5f, 2f, 7f),
            floats,
            0f
        )
        assertArrayEquals("ابHi".toCharArray(), chars)
    }

    @Test
    fun actorAddsTextLayerAndCopiesInputs() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(FakeResource())
                val items = mutableListOf(item())
                val font = fontBytes.copyOf()
                assertEquals(1, session.addTextLayer(items, font))
                // Mutating the caller's inputs afterwards must not
                // reach what the bridge received.
                items.clear()
                font.fill(0)
                assertEquals(1, bridge.addedItems.size)
                assertEquals(item(), bridge.addedItems[0])
                assertArrayEquals(fontBytes, bridge.addedFont)
                assertEquals(0, session.addTextLayer(emptyList(), ByteArray(0)))
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun actorRejectsOutOfRangePageAndBadFontWithoutBridgeCall() =
        runBlocking {
            withTimeout(10_000) {
                val bridge = FakeBridge()
                val actor = PdfiumActor(bridge)
                try {
                    val session = actor.open(FakeResource())
                    // Fake document has 3 pages: page 3 is outside.
                    for ((items, font) in listOf(
                        listOf(item(pageIndex = 3)) to fontBytes,
                        listOf(item()) to ByteArray(4)
                    )) {
                        try {
                            session.addTextLayer(items, font)
                            fail("Expected invalid text layer rejection")
                        } catch (e: PdfiumActorException) {
                            assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                        }
                    }
                    assertEquals(0, bridge.addCalls.get())
                    session.closeAndAwait()
                    try {
                        session.addTextLayer(listOf(item()), fontBytes)
                        fail("Expected closed-session rejection")
                    } catch (e: PdfiumActorException) {
                        assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                    }
                } finally {
                    actor.shutdownAndAwait()
                }
            }
        }

    @Test
    fun defaultBridgePortThrowsInsteadOfFaking() = runBlocking {
        withTimeout(10_000) {
            val actor = PdfiumActor(object : PdfiumBridgePort {
                override fun acquireLibrary() = Unit
                override fun openDocument(
                    resource: Closeable,
                    password: ByteArray?
                ) = PdfiumBridgePort.BridgeDocument(token = 1L, pageCount = 1)
                override fun pageCount(token: Long): Int = 1
                override fun closeDocument(token: Long) = Unit
                override fun releaseLibrary() = Unit
            })
            try {
                val session = actor.open(FakeResource())
                try {
                    session.addTextLayer(listOf(item()), fontBytes)
                    fail("Expected default-port rejection")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                }
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun nativePortEncodesValidatesAndMapsResults() {
        val native = FakeNativeFunctions()
        val port = PdfiumNativeBridgePort(native)
        // Empty layer: no native call at all.
        assertEquals(0, port.addTextLayer(7L, emptyList(), ByteArray(0)))
        assertEquals(0, native.addCalls.get())
        // Invalid font size: rejected before native.
        try {
            port.addTextLayer(7L, listOf(item()), ByteArray(4))
            fail("Expected invalid font rejection")
        } catch (e: PdfiumActorException) {
            assertEquals(PdfiumError.INVALID_HANDLE, e.error)
        }
        assertEquals(0, native.addCalls.get())

        native.addResult = 1
        assertEquals(1, port.addTextLayer(7L, listOf(item()), fontBytes))
        assertEquals(1, native.addCalls.get())
        assertArrayEquals(
            intArrayOf(1, 0, 0, 0, 5), native.lastWireInts
        )
        assertArrayEquals(
            floatArrayOf(100f, 724f, 300f, 700f, 24f),
            native.lastWireFloats,
            0f
        )
        assertArrayEquals("مرحبا".toCharArray(), native.lastTextUtf16)
        assertArrayEquals(fontBytes, native.lastFont)

        // Native failure maps through lastError (3 = corrupted/font).
        native.addResult = -1
        native.lastErrorCode = 3
        try {
            port.addTextLayer(7L, listOf(item()), fontBytes)
            fail("Expected native failure mapping")
        } catch (e: PdfiumActorException) {
            assertEquals(PdfiumError.INVALID_OR_CORRUPTED, e.error)
        }
        // A partial count violates the all-or-nothing contract.
        native.addResult = 0
        try {
            port.addTextLayer(7L, listOf(item()), fontBytes)
            fail("Expected partial-count rejection")
        } catch (e: PdfiumActorException) {
            assertEquals(PdfiumError.UNKNOWN, e.error)
        }
    }

    private class FakeResource : Closeable {
        override fun close() = Unit
    }

    private class FakeBridge : PdfiumBridgePort {
        val addCalls = AtomicInteger(0)
        @Volatile var addedItems: List<PdfiumTextLayerItem> = emptyList()
        @Volatile var addedFont: ByteArray = ByteArray(0)

        override fun acquireLibrary() = Unit
        override fun openDocument(
            resource: Closeable,
            password: ByteArray?
        ) = PdfiumBridgePort.BridgeDocument(token = 1L, pageCount = 3)
        override fun pageCount(token: Long): Int = 3
        override fun addTextLayer(
            token: Long,
            items: List<PdfiumTextLayerItem>,
            fontBytes: ByteArray
        ): Int {
            addCalls.incrementAndGet()
            addedItems = items
            addedFont = fontBytes
            return items.size
        }
        override fun closeDocument(token: Long) = Unit
        override fun releaseLibrary() = Unit
    }

    private class FakeNativeFunctions : PdfiumNativeFunctions {
        val addCalls = AtomicInteger(0)
        @Volatile var addResult: Int = -1
        @Volatile var lastErrorCode: Int = 0
        @Volatile var lastWireInts: IntArray = IntArray(0)
        @Volatile var lastWireFloats: FloatArray = FloatArray(0)
        @Volatile var lastTextUtf16: CharArray = CharArray(0)
        @Volatile var lastFont: ByteArray = ByteArray(0)

        override fun initLibrary(): Int = 0
        override fun releaseLibrary() = Unit
        override fun lastError(): Int = lastErrorCode
        override fun openDocument(
            fd: Int,
            fileSize: Long,
            password: ByteArray?
        ): Long = 1L
        override fun pageCount(token: Long): Int = 3
        override fun addTextLayer(
            token: Long,
            wireInts: IntArray,
            wireFloats: FloatArray,
            textUtf16: CharArray,
            fontBytes: ByteArray
        ): Int {
            addCalls.incrementAndGet()
            lastWireInts = wireInts
            lastWireFloats = wireFloats
            lastTextUtf16 = textUtf16
            lastFont = fontBytes
            return addResult
        }
        override fun closeDocument(token: Long): Int = 0
    }
}
