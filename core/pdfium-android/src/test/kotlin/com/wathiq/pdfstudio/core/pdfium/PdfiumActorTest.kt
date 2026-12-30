package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PdfiumActorTest {

    @Test
    fun fifoOrderIsPreservedForQueuedOpens() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge().apply { blockOpen = CountDownLatch(1) }
            val actor = PdfiumActor(bridge)
            try {
                val first = async(Dispatchers.Default) { actor.open(FakeResource("first")) }
                bridge.openStarted.awaitOrFail()
                val second = async { actor.open(FakeResource("second")) }
                delay(50)
                val third = async { actor.open(FakeResource("third")) }
                delay(50)
                bridge.blockOpen!!.countDown()
                val sessions = listOf(first.await(), second.await(), third.await())
                assertEquals(
                    listOf("open:first", "open:second", "open:third"),
                    bridge.events.filter { it.startsWith("open:") }
                )
                sessions.forEach { it.closeAndAwait() }
            } finally {
                bridge.blockOpen?.countDown()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun repeatedConcurrentCloseReleasesExactlyOnce() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val resource = FakeResource("doc")
                val session = actor.open(resource)
                (1..24).map { async { session.closeAndAwait() } }.awaitAll()
                session.close()
                delay(50)
                assertEquals(1, bridge.closeCount.get())
                assertEquals(1, resource.closeCount.get())
                assertEquals(1, bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun cancelOpenBeforeExecutionCleansResourceAndPassword() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge().apply { blockOpen = CountDownLatch(1) }
            val actor = PdfiumActor(bridge)
            try {
                val first = async(Dispatchers.Default) { actor.open(FakeResource("first")) }
                bridge.openStarted.awaitOrFail()
                val queuedResource = FakeResource("queued")
                val password = byteArrayOf(1, 2, 3)
                val queued = async { actor.open(queuedResource, password) }
                delay(50)
                queued.cancel()
                try {
                    queued.await()
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }
                bridge.blockOpen!!.countDown()
                first.await().closeAndAwait()
                delay(50)
                assertEquals(listOf("open:first"), bridge.events.filter { it.startsWith("open:") })
                assertEquals(1, queuedResource.closeCount.get())
                assertTrue(password.all { it == 0.toByte() })
            } finally {
                bridge.blockOpen?.countDown()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun cancelOpenWhileRunningReleasesCreatedSession() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge().apply { blockOpen = CountDownLatch(1) }
            val actor = PdfiumActor(bridge)
            try {
                val resource = FakeResource("running")
                val password = byteArrayOf(4, 5, 6)
                val opening = async(Dispatchers.Default) { actor.open(resource, password) }
                bridge.openStarted.awaitOrFail()
                opening.cancel()
                delay(50)
                bridge.blockOpen!!.countDown()
                try {
                    opening.await()
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }
                delay(100)
                assertEquals(1, bridge.closeCount.get())
                assertEquals(1, resource.closeCount.get())
                assertEquals(1, bridge.releaseCount.get())
                assertTrue(password.all { it == 0.toByte() })
            } finally {
                bridge.blockOpen?.countDown()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun cancelPageCountWhileWaitingSkipsBridgeCall() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(FakeResource("doc"))
                bridge.blockPageCount = CountDownLatch(1)
                val first = async(Dispatchers.Default) { session.pageCount() }
                bridge.pageCountStarted.awaitOrFail()
                val queued = async { session.pageCount() }
                delay(50)
                queued.cancel()
                try {
                    queued.await()
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }
                bridge.blockPageCount!!.countDown()
                assertEquals(3, first.await())
                delay(50)
                assertEquals(1, bridge.pageCountCalls.get())
                session.closeAndAwait()
            } finally {
                bridge.blockPageCount?.countDown()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun closedAndOldSessionsAreRejectedAndIdsAreIndependent() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val first = actor.open(FakeResource("first"))
                val second = actor.open(FakeResource("second"))
                assertNotEquals(first.id.value, second.id.value)
                assertNotEquals(first.id.generation, second.id.generation)
                first.closeAndAwait()
                val callsBefore = bridge.pageCountCalls.get()
                try {
                    first.pageCount()
                    fail("Expected closed session rejection")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                }
                assertEquals(callsBefore, bridge.pageCountCalls.get())
                assertEquals(3, second.pageCount())
                second.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun openFailureDoesNotLeakResourcePasswordOrLibraryLease() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge().apply { failNextOpen = true }
            val actor = PdfiumActor(bridge)
            try {
                val resource = FakeResource("bad")
                val password = byteArrayOf(7, 8, 9)
                try {
                    actor.open(resource, password)
                    fail("Expected open failure")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_OR_CORRUPTED, e.error)
                }
                assertEquals(1, resource.closeCount.get())
                assertTrue(password.all { it == 0.toByte() })
                assertEquals(1, bridge.acquireCount.get())
                assertEquals(1, bridge.releaseCount.get())

                val recovered = actor.open(FakeResource("good"))
                assertEquals(3, recovered.pageCount())
                recovered.closeAndAwait()
                assertEquals(2, bridge.acquireCount.get())
                assertEquals(2, bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun operationAcceptedBeforeCloseRunsAndAfterCloseIsRejected() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(FakeResource("doc"))
                bridge.blockPageCount = CountDownLatch(1)
                val reading = async(Dispatchers.Default) { session.pageCount() }
                bridge.pageCountStarted.awaitOrFail()
                val closing = async { session.closeAndAwait() }
                delay(50)
                assertEquals(0, bridge.closeCount.get())
                bridge.blockPageCount!!.countDown()
                assertEquals(3, reading.await())
                closing.await()
                assertEquals(1, bridge.closeCount.get())
                try {
                    session.pageCount()
                    fail("Expected rejection after close")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                }
            } finally {
                bridge.blockPageCount?.countDown()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun closeFailureDoesNotKillActorOrDoubleRelease() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge().apply { failClose = true }
            val actor = PdfiumActor(bridge)
            try {
                val resource = FakeResource("doc")
                val session = actor.open(resource)
                // Batch 2B safety correction: a failed native close is
                // surfaced and resource/lease are retained for retry, not
                // swallowed while releasing the library underneath it.
                try {
                    session.closeAndAwait()
                    fail("Expected close failure")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.UNKNOWN, e.error)
                }
                assertEquals(1, bridge.closeCount.get())
                assertEquals(0, resource.closeCount.get())
                assertEquals(0, bridge.releaseCount.get())
                bridge.failClose = false
                session.closeAndAwait()
                session.closeAndAwait()
                assertEquals(2, bridge.closeCount.get())
                assertEquals(1, resource.closeCount.get())
                assertEquals(1, bridge.releaseCount.get())
                val next = actor.open(FakeResource("next"))
                assertEquals(3, next.pageCount())
                next.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun sessionIdsDifferAcrossActorEpochs() = runBlocking {
        withTimeout(10_000) {
            val firstActor = PdfiumActor(FakeBridge())
            val secondActor = PdfiumActor(FakeBridge())
            try {
                val first = firstActor.open(FakeResource("first"))
                val second = secondActor.open(FakeResource("second"))
                assertNotEquals(first.id.actorEpoch, second.id.actorEpoch)
                assertNotEquals(first.id, second.id)
                first.closeAndAwait()
                second.closeAndAwait()
            } finally {
                firstActor.shutdownAndAwait()
                secondActor.shutdownAndAwait()
            }
        }
    }

    private class FakeResource(val name: String) : Closeable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class FakeBridge : PdfiumBridgePort {
        val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val acquireCount = AtomicInteger(0)
        val releaseCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        val pageCountCalls = AtomicInteger(0)
        val openStarted = CountDownLatch(1)
        val pageCountStarted = CountDownLatch(1)
        @Volatile var blockOpen: CountDownLatch? = null
        @Volatile var blockPageCount: CountDownLatch? = null
        @Volatile var failNextOpen: Boolean = false
        @Volatile var failClose: Boolean = false
        private val nextToken = AtomicLongToken()

        override fun acquireLibrary() {
            acquireCount.incrementAndGet()
            events += "acquire"
        }

        override fun openDocument(
            resource: Closeable,
            password: ByteArray?
        ): PdfiumBridgePort.BridgeDocument {
            val name = (resource as FakeResource).name
            events += "open:$name"
            openStarted.countDown()
            blockOpen?.awaitOrFail()
            if (failNextOpen) {
                failNextOpen = false
                throw PdfiumActorException(PdfiumError.INVALID_OR_CORRUPTED)
            }
            return PdfiumBridgePort.BridgeDocument(nextToken.next(), 3)
        }

        override fun pageCount(token: Long): Int {
            pageCountCalls.incrementAndGet()
            events += "pageCount:$token"
            pageCountStarted.countDown()
            blockPageCount?.awaitOrFail()
            return 3
        }

        override fun closeDocument(token: Long) {
            closeCount.incrementAndGet()
            events += "close:$token"
            if (failClose) throw IllegalStateException("close failed")
        }

        override fun releaseLibrary() {
            releaseCount.incrementAndGet()
            events += "release"
        }
    }

    private class AtomicLongToken {
        private val value = java.util.concurrent.atomic.AtomicLong(0)
        fun next(): Long = value.incrementAndGet()
    }
}

private fun CountDownLatch.awaitOrFail() {
    if (!await(5, TimeUnit.SECONDS)) fail("Latch timed out")
}
