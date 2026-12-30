package com.wathiq.pdfstudio.core.pdfium

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Search wire-format parsing through the real bridge port with injected
 * native functions: a rect-less match is skipped instead of failing the
 * page, inverted rect pairs are normalized, and a query at the shared
 * 1024-code-unit cap (Kotlin/UI/JNI) is accepted.
 */
class PdfiumSearchResultTest {

    @Test
    fun rectLessMatchIsSkippedAndMarksTruncated() = runBlocking {
        withTimeout(10_000) {
            // Two matches: first has rectCount 0, second one rect.
            val native = FakeSearchNative(
                floatArrayOf(
                    2f, 0f,
                    0f,
                    1f, 10f, 50f, 30f, 20f
                )
            )
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val session = actor.open(FakeDescriptor())
                val result = session.searchPage(0, "query")
                assertEquals(1, result.matches.size)
                assertEquals(
                    PdfiumSearchRect(left = 10f, top = 50f, right = 30f, bottom = 20f),
                    result.matches.single().single()
                )
                // A real match was omitted: results are incomplete.
                assertTrue(result.truncated)
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun invertedRectPairsAreNormalized() = runBlocking {
        withTimeout(10_000) {
            // One match, one rect with left > right and bottom > top.
            val native = FakeSearchNative(
                floatArrayOf(
                    1f, 0f,
                    1f, 30f, 20f, 10f, 50f
                )
            )
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val session = actor.open(FakeDescriptor())
                val result = session.searchPage(0, "query")
                assertEquals(
                    PdfiumSearchRect(left = 10f, top = 50f, right = 30f, bottom = 20f),
                    result.matches.single().single()
                )
                assertEquals(false, result.truncated)
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun queryAtSharedCapIsAccepted() = runBlocking {
        withTimeout(10_000) {
            val native = FakeSearchNative(floatArrayOf(0f, 0f))
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val session = actor.open(FakeDescriptor())
                val query = "a".repeat(PDFIUM_SEARCH_MAX_QUERY_LENGTH)
                val result = session.searchPage(0, query)
                assertTrue(result.matches.isEmpty())
                assertEquals(PDFIUM_SEARCH_MAX_QUERY_LENGTH, native.lastQueryLength)
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    private class FakeDescriptor : PdfiumDescriptorResource {
        override val fd: Int = 42
        override val fileSize: Long = 1024L
        override fun isSeekable(): Boolean = true
        override fun close() = Unit
    }

    private class FakeSearchNative(
        private val searchResult: FloatArray
    ) : PdfiumNativeFunctions {
        private val nextToken = AtomicInteger(0)
        @Volatile var lastQueryLength: Int = -1

        override fun initLibrary(): Int = 0
        override fun releaseLibrary() = Unit
        override fun lastError(): Int = 0
        override fun openDocument(
            fd: Int,
            fileSize: Long,
            password: ByteArray?
        ): Long = nextToken.incrementAndGet().toLong()
        override fun pageCount(token: Long): Int = 1
        override fun searchPage(
            token: Long,
            pageIndex: Int,
            queryUtf16: CharArray,
            flags: Int
        ): FloatArray {
            lastQueryLength = queryUtf16.size
            return searchResult
        }
        override fun closeDocument(token: Long): Int = 0
    }
}
