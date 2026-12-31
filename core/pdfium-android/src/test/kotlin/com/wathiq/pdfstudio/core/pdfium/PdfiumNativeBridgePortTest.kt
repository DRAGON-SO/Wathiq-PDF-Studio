package com.wathiq.pdfstudio.core.pdfium

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Batch 2B adapter tests with injected native functions. These prove the
 * real bridge port is driven by the actor on one thread and cleans up
 * partial opens; final concurrency pressure tests remain batch 2C.
 */
class PdfiumNativeBridgePortTest {

    @Test
    fun allNativeCallsRunOnSingleActorThread() = runBlocking {
        withTimeout(10_000) {
            val native = FakeNativeFunctions()
            val port = PdfiumNativeBridgePort(native)
            val actor = PdfiumActor(port)
            try {
                val sessions = (1..8).map {
                    async { actor.open(FakeDescriptor()) }
                }.awaitAll()
                sessions.map { async { it.pageCount() } }.awaitAll()
                sessions.map { async { it.closeAndAwait() } }.awaitAll()

                assertEquals(1, native.threadIds.toSet().size)
                assertEquals(port.nativeThreadId, native.threadIds.first())
                // Coroutine debug mode (assertions on) appends
                // " @coroutine#N" to the thread name; the single-thread
                // guarantee itself is asserted by thread id above.
                assertTrue(
                    native.threadNames.all {
                        it == "wathiq-pdfium-actor" ||
                            it.startsWith("wathiq-pdfium-actor @coroutine")
                    }
                )
                assertEquals(1, native.initCount.get())
                assertEquals(1, native.releaseCount.get())
                assertEquals(8, native.openCount.get())
                assertEquals(8, native.closeCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun nativeCallFromAnotherThreadIsRejectedBeforeJni() = runBlocking {
        withTimeout(10_000) {
            val native = FakeNativeFunctions()
            val port = PdfiumNativeBridgePort(native)
            val actor = PdfiumActor(port)
            try {
                val session = actor.open(FakeDescriptor())
                val callsBefore = native.totalCalls.get()
                try {
                    port.pageCount(1L)
                    fail("Expected off-actor native call rejection")
                } catch (_: IllegalStateException) {
                }
                assertEquals(callsBefore, native.totalCalls.get())
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun pageCountFailureClosesPartialNativeDocumentAndCleansUp() = runBlocking {
        withTimeout(10_000) {
            val native = FakeNativeFunctions().apply { failPageCount = true }
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val resource = FakeDescriptor()
                val password = byteArrayOf(1, 2, 3)
                try {
                    actor.open(resource, password)
                    fail("Expected page-count failure")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_OR_CORRUPTED, e.error)
                }
                assertEquals(1, native.closeCount.get())
                assertEquals(1, resource.closeCount.get())
                assertEquals(1, native.releaseCount.get())
                assertTrue(password.all { it == 0.toByte() })

                native.failPageCount = false
                val recovered = actor.open(FakeDescriptor())
                assertEquals(4, recovered.pageCount())
                recovered.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun invalidDescriptorIsClassifiedWithoutNativeOpen() = runBlocking {
        withTimeout(10_000) {
            val native = FakeNativeFunctions()
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val empty = FakeDescriptor(size = 0L)
                try {
                    actor.open(empty)
                    fail("Expected empty-file failure")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.EMPTY_FILE, e.error)
                }
                assertEquals(0, native.openCount.get())
                assertEquals(1, empty.closeCount.get())
                assertEquals(1, native.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun cancelWhileNativeReadsPasswordDoesNotWipeUntilAttemptFinishes() = runBlocking {
        withTimeout(10_000) {
            val native = FakeNativeFunctions().apply {
                blockOpen = CountDownLatch(1)
            }
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val resource = FakeDescriptor()
                val password = byteArrayOf(9, 8, 7)
                val opening = async(Dispatchers.Default) {
                    actor.open(resource, password)
                }
                assertTrue(native.openStarted.await(5, TimeUnit.SECONDS))
                opening.cancel()
                delay(100)
                // Caller cancellation must not wipe the array while the
                // native call may still be reading it.
                assertTrue(password.contentEquals(byteArrayOf(9, 8, 7)))
                native.blockOpen!!.countDown()
                try {
                    opening.await()
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }
                delay(100)
                assertTrue(password.all { it == 0.toByte() })
                assertEquals(1, native.closeCount.get())
                assertEquals(1, resource.closeCount.get())
                assertEquals(1, native.releaseCount.get())
            } finally {
                native.blockOpen?.countDown()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun positiveTokenWithNegativePageCountIsClosedNotLeaked() = runBlocking {
        withTimeout(10_000) {
            val closeCount = AtomicInteger(0)
            val bridge = object : PdfiumBridgePort {
                override fun acquireLibrary() = Unit
                override fun openDocument(
                    resource: java.io.Closeable,
                    password: ByteArray?
                ) = PdfiumBridgePort.BridgeDocument(token = 77L, pageCount = -1)
                override fun pageCount(token: Long): Int = -1
                override fun closeDocument(token: Long) {
                    assertEquals(77L, token)
                    closeCount.incrementAndGet()
                }
                override fun releaseLibrary() = Unit
            }
            val actor = PdfiumActor(bridge)
            try {
                val resource = FakeDescriptor()
                try {
                    actor.open(resource)
                    fail("Expected invalid bridge document failure")
                } catch (_: PdfiumActorException) {
                }
                assertEquals(1, closeCount.get())
                assertEquals(1, resource.closeCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    private class FakeDescriptor(
        private val size: Long = 1024L,
        private val seekable: Boolean = true
    ) : PdfiumDescriptorResource {
        val closeCount = AtomicInteger(0)
        override val fd: Int = 42
        override val fileSize: Long get() = size
        override fun isSeekable(): Boolean = seekable
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class FakeNativeFunctions : PdfiumNativeFunctions {
        val threadIds: MutableList<Long> =
            Collections.synchronizedList(mutableListOf())
        val threadNames: MutableList<String> =
            Collections.synchronizedList(mutableListOf())
        val totalCalls = AtomicInteger(0)
        val initCount = AtomicInteger(0)
        val releaseCount = AtomicInteger(0)
        val openCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        @Volatile var failPageCount: Boolean = false
        @Volatile var blockOpen: CountDownLatch? = null
        val openStarted = CountDownLatch(1)
        private val nextToken = AtomicInteger(0)
        @Volatile private var lastError: Int = 0

        private fun record() {
            totalCalls.incrementAndGet()
            threadIds += Thread.currentThread().id
            threadNames += Thread.currentThread().name
        }

        override fun initLibrary(): Int {
            record(); initCount.incrementAndGet(); return 0
        }

        override fun releaseLibrary() {
            record(); releaseCount.incrementAndGet()
        }

        override fun lastError(): Int {
            record(); return lastError
        }

        override fun openDocument(fd: Int, fileSize: Long, password: ByteArray?): Long {
            record(); openCount.incrementAndGet()
            openStarted.countDown()
            blockOpen?.await(5, TimeUnit.SECONDS)
            return nextToken.incrementAndGet().toLong()
        }

        override fun pageCount(token: Long): Int {
            record()
            if (failPageCount) {
                lastError = 3
                return -1
            }
            return 4
        }

        override fun closeDocument(token: Long): Int {
            record(); closeCount.incrementAndGet(); return 0
        }
    }
}
