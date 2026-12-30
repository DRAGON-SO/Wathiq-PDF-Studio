package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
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
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Batch 2C concurrency stress tests for [PdfiumActor] on the JVM.
 *
 * The fake bridge is an active violation detector, not a passive stub: it
 * records any concurrent bridge entry, use of a closed/unknown token,
 * double close, and library release while documents are still open. Every
 * test asserts the violation list is empty, so a pass is evidence for
 * "no use-after-free / no double release / no destroy-while-active" at the
 * actor boundary. Real PDFium/JNI behaviour is covered by the device
 * stress test (PdfiumConcurrencyStressTest) and the device harness.
 */
class PdfiumActorStressTest {

    @Test
    fun parallelOpensFromManyThreadsStayIndependentAcrossRounds() = runBlocking {
        withTimeout(60_000) {
            val bridge = StressBridge()
            val actor = PdfiumActor(bridge)
            try {
                repeat(3) { round ->
                    val resources = (1..32).map { StressResource("doc-${round * 100 + it}") }
                    val sessions = resources.map { resource ->
                        async(Dispatchers.Default) { actor.open(resource) }
                    }.awaitAll()
                    // Independence: distinct ids, each session reads its own
                    // page count (encoded from its resource name).
                    assertEquals(32, sessions.map { it.id }.toSet().size)
                    sessions.forEachIndexed { index, session ->
                        assertEquals(expectedPages(round * 100 + index + 1), session.pageCount())
                    }
                    // Closing half must not disturb the other half.
                    val (closing, staying) = sessions.chunked(16)
                    closing.map { async(Dispatchers.Default) { it.closeAndAwait() } }.awaitAll()
                    staying.forEach { assertTrue(it.pageCount() > 0) }
                    staying.map { async(Dispatchers.Default) { it.closeAndAwait() } }.awaitAll()
                    resources.forEach { assertEquals(1, it.closeCount.get()) }
                }
                assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
                assertEquals(1, bridge.maxConcurrentCalls.get())
                assertEquals(bridge.acquireCount.get(), bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun concurrentReadAndCloseNeverUsesFreedToken() = runBlocking {
        withTimeout(60_000) {
            val bridge = StressBridge()
            val actor = PdfiumActor(bridge)
            try {
                repeat(5) { round ->
                    val sessions = (1..16).map {
                        actor.open(StressResource("doc-${round * 100 + it}"))
                    }
                    val readers = sessions.flatMap { session ->
                        (1..8).map {
                            async(Dispatchers.Default) {
                                try {
                                    session.pageCount()
                                    "ok"
                                } catch (e: PdfiumActorException) {
                                    // Accepted after close: classified, and
                                    // must never reach the bridge.
                                    assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                                    "rejected"
                                }
                            }
                        }
                    }
                    val closers = sessions.map { session ->
                        async(Dispatchers.Default) { session.closeAndAwait() }
                    }
                    (readers + closers).awaitAll()
                }
                assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
                assertEquals(1, bridge.maxConcurrentCalls.get())
                assertEquals(80, bridge.closeCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun cancellationBeforeQueueDuringQueueAndDuringNativeCall() = runBlocking {
        withTimeout(60_000) {
            val bridge = StressBridge().apply { blockOpen = CountDownLatch(1) }
            val actor = PdfiumActor(bridge)
            try {
                // Running open (inside the bridge call) cancelled mid-flight.
                val runningResource = StressResource("doc-1")
                val runningPassword = byteArrayOf(1, 2, 3)
                val running = async(Dispatchers.Default) {
                    actor.open(runningResource, runningPassword)
                }
                assertTrue(bridge.openStarted.await(5, TimeUnit.SECONDS))

                // Queued opens cancelled while waiting their turn.
                val queuedResources = (2..9).map { StressResource("doc-$it") }
                val queuedPasswords = queuedResources.map { byteArrayOf(9, 9) }
                val queued = queuedResources.mapIndexed { index, resource ->
                    async(Dispatchers.Default) { actor.open(resource, queuedPasswords[index]) }
                }
                delay(100)
                queued.forEach { it.cancel() }
                running.cancel()
                delay(50)
                bridge.blockOpen!!.countDown()

                queued.forEach {
                    try {
                        it.await(); fail("Expected queued cancellation")
                    } catch (_: CancellationException) {
                    }
                }
                try {
                    running.await(); fail("Expected running cancellation")
                } catch (_: CancellationException) {
                }
                delay(100)
                // Queued opens never reached the bridge; running open was
                // released exactly once; everything cleaned and wiped.
                assertEquals(1, bridge.openCount.get())
                assertEquals(1, bridge.closeCount.get())
                assertEquals(1, runningResource.closeCount.get())
                queuedResources.forEach { assertEquals(1, it.closeCount.get()) }
                assertTrue(runningPassword.all { it == 0.toByte() })
                queuedPasswords.forEach { pw -> assertTrue(pw.all { it == 0.toByte() }) }
                assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())

                // Queue still alive after the cancellations.
                val recovered = actor.open(StressResource("doc-50"))
                assertEquals(expectedPages(50), recovered.pageCount())
                recovered.closeAndAwait()
            } finally {
                bridge.blockOpen?.countDown()
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun repeatedConcurrentCloseUnderPressureReleasesOnce() = runBlocking {
        withTimeout(60_000) {
            val bridge = StressBridge()
            val actor = PdfiumActor(bridge)
            try {
                repeat(4) { round ->
                    val resources = (1..16).map { StressResource("doc-${round * 100 + it}") }
                    val sessions = resources.map { actor.open(it) }
                    // 16 sessions x 16 closers each, plus non-blocking close().
                    val closers = sessions.flatMap { session ->
                        (1..16).map { async(Dispatchers.Default) { session.closeAndAwait() } }
                    }
                    sessions.forEach { it.close() }
                    closers.awaitAll()
                    delay(50)
                    resources.forEach { assertEquals(1, it.closeCount.get()) }
                }
                assertEquals(64, bridge.closeCount.get())
                assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
                assertEquals(bridge.acquireCount.get(), bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun singleFailuresDoNotStallTheQueue() = runBlocking {
        withTimeout(60_000) {
            val bridge = StressBridge().apply {
                failOpenNames = setOf("doc-3", "doc-7", "doc-11")
                failPageCountNames = setOf("doc-5")
            }
            val actor = PdfiumActor(bridge)
            try {
                val results = (1..20).map { n ->
                    async(Dispatchers.Default) {
                        try {
                            val session = actor.open(StressResource("doc-$n"))
                            try {
                                session.pageCount()
                                "ok-$n"
                            } catch (e: PdfiumActorException) {
                                "read-failed-$n"
                            } finally {
                                session.closeAndAwait()
                            }
                        } catch (e: PdfiumActorException) {
                            "open-failed-$n"
                        }
                    }
                }.awaitAll()
                assertEquals(3, results.count { it.startsWith("open-failed") })
                assertEquals(1, results.count { it.startsWith("read-failed") })
                assertEquals(16, results.count { it.startsWith("ok") })
                // Consumer alive and library balanced after the failures.
                val after = actor.open(StressResource("doc-99"))
                assertEquals(expectedPages(99), after.pageCount())
                after.closeAndAwait()
                assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
                assertEquals(bridge.acquireCount.get(), bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun queuePressureCompletesWithBoundedLatency() = runBlocking {
        withTimeout(120_000) {
            val bridge = StressBridge()
            val actor = PdfiumActor(bridge)
            try {
                // Warm up, then measure a 1000-operation mixed burst.
                actor.open(StressResource("doc-1")).closeAndAwait()
                System.gc()
                val heapBefore = Runtime.getRuntime().totalMemory() -
                    Runtime.getRuntime().freeMemory()
                val startNs = System.nanoTime()
                val jobs = (1..250).map { n ->
                    async(Dispatchers.Default) {
                        val session = actor.open(StressResource("doc-$n"))
                        repeat(2) { session.pageCount() }
                        session.closeAndAwait()
                    }
                }
                jobs.awaitAll()
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                System.gc()
                val heapAfter = Runtime.getRuntime().totalMemory() -
                    Runtime.getRuntime().freeMemory()
                println(
                    "2C queuePressure ops=1000 elapsedMs=$elapsedMs " +
                        "heapDeltaBytes=${heapAfter - heapBefore} " +
                        "maxConcurrentBridgeCalls=${bridge.maxConcurrentCalls.get()}"
                )
                assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
                assertEquals(1, bridge.maxConcurrentCalls.get())
                assertEquals(251, bridge.closeCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun runBlockingCloseFromManyThreadsDoesNotDeadlock() {
        val bridge = StressBridge()
        val actor = PdfiumActor(bridge)
        val pool = Executors.newFixedThreadPool(16)
        try {
            val sessions = runBlocking {
                (1..16).map { actor.open(StressResource("doc-$it")) }
            }
            // Blocking facade pattern used by PdfiumDocumentSession.close():
            // runBlocking { closeAndAwait() } from non-actor threads.
            val futures = sessions.flatMap { session ->
                (1..4).map {
                    pool.submit<Unit> { runBlocking { session.closeAndAwait() } }
                }
            }
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
            assertEquals(16, bridge.closeCount.get())
            assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
        } finally {
            pool.shutdownNow()
            runBlocking { actor.shutdownAndAwait() }
        }
    }

    @Test
    fun libraryReinitialisesAcrossIdleGapsUnderChurn() = runBlocking {
        withTimeout(60_000) {
            val bridge = StressBridge()
            val actor = PdfiumActor(bridge)
            try {
                // Each round fully drains to zero sessions, so the library
                // is released and re-acquired; the bridge flags any release
                // while a document is open or a call is active.
                repeat(10) { round ->
                    val sessions = (1..8).map {
                        async(Dispatchers.Default) {
                            actor.open(StressResource("doc-${round * 100 + it}"))
                        }
                    }.awaitAll()
                    sessions.map {
                        async(Dispatchers.Default) { it.closeAndAwait() }
                    }.awaitAll()
                }
                assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
                assertEquals(10, bridge.acquireCount.get())
                assertEquals(10, bridge.releaseCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun unknownFileSizeIsClassifiedWithoutNativeOpen() = runBlocking {
        withTimeout(30_000) {
            // Current documented semantics (batch 2C verification, not a
            // behaviour change): a provider reporting statSize = -1
            // (unknown) is classified EMPTY_FILE by the size check before
            // the seek check, and never reaches native open. Fixing the
            // classification (seek-derived size) is the separate approved
            // NON_SEEKABLE/size نقص, not part of 2C.
            val native = RecordingNative()
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val unknown = StressDescriptor(size = -1L, seekable = true)
                try {
                    actor.open(unknown)
                    fail("Expected unknown-size classification")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.EMPTY_FILE, e.error)
                }
                assertEquals(0, native.openCount.get())
                assertEquals(1, unknown.closeCount.get())

                val nonSeekable = StressDescriptor(size = 1024L, seekable = false)
                try {
                    actor.open(nonSeekable)
                    fail("Expected non-seekable classification")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.NON_SEEKABLE_PROVIDER, e.error)
                }
                assertEquals(0, native.openCount.get())
                assertEquals(1, nonSeekable.closeCount.get())
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun nulPasswordBytesPassThroughPortUnchanged() = runBlocking {
        withTimeout(30_000) {
            // The Kotlin/port layer must not truncate or convert the
            // password: bytes after an embedded NUL reach native intact.
            // Truncation happens only at the JNI c_str() boundary (PDFium
            // takes a NUL-terminated const char*), which the device test
            // verifies against the encrypted fixture.
            val native = RecordingNative()
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val password = byteArrayOf(97, 0, 98, 99)
                val session = actor.open(StressDescriptor(), password)
                assertTrue(
                    native.lastPassword!!.contentEquals(byteArrayOf(97, 0, 98, 99))
                )
                assertTrue(password.all { it == 0.toByte() })
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun closeAfterFailedShutdownRetriesInsteadOfFalseSuccess() = runBlocking {
        withTimeout(30_000) {
            val bridge = StressBridge().apply { failClose = true }
            val actor = PdfiumActor(bridge)
            val resource = StressResource("doc-1")
            val session = actor.open(resource)
            try {
                actor.shutdownAndAwait()
                fail("Expected shutdown failure")
            } catch (e: PdfiumActorException) {
                assertEquals(PdfiumError.UNKNOWN, e.error)
            }
            // Session still open native-side. closeAndAwait must retry
            // the failed shutdown, not silently report success (2C fix).
            bridge.failClose = false
            session.closeAndAwait()
            assertEquals(1, resource.closeCount.get())
            assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
        }
    }

    @Test
    fun libraryReleaseFailureIsNotShutdownSuccess() = runBlocking {
        withTimeout(30_000) {
            val bridge = StressBridge().apply { failRelease = true }
            val actor = PdfiumActor(bridge)
            val session = actor.open(StressResource("doc-1"))
            session.closeAndAwait()
            try {
                actor.shutdownAndAwait()
                fail("Expected shutdown failure on library release")
            } catch (e: PdfiumActorException) {
                assertEquals(PdfiumError.UNKNOWN, e.error)
            }
            bridge.failRelease = false
            actor.shutdownAndAwait()
            assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
        }
    }

    @Test
    fun cancelledOpenWithFailingCloseRecoversViaShutdownRetry() = runBlocking {
        withTimeout(30_000) {
            val bridge = StressBridge().apply {
                blockOpen = CountDownLatch(1)
                failClose = true
            }
            val actor = PdfiumActor(bridge)
            val resource = StressResource("doc-1")
            val opening = async(Dispatchers.Default) { actor.open(resource) }
            assertTrue(bridge.openStarted.await(5, TimeUnit.SECONDS))
            opening.cancel()
            delay(50)
            bridge.blockOpen!!.countDown()
            try {
                opening.await(); fail("Expected cancellation")
            } catch (_: CancellationException) {
            }
            delay(100)
            // Orphan CLOSING record retains lease by design (never release
            // the library under a possibly-open document); shutdown retry
            // is the documented recovery path.
            assertEquals(0, resource.closeCount.get())
            bridge.failClose = false
            actor.shutdownAndAwait()
            assertEquals(1, resource.closeCount.get())
            assertTrue("violations: ${bridge.violations}", bridge.violations.isEmpty())
        }
    }

    @Test
    fun descriptorSizeAndFdAreReadExactlyOnce() = runBlocking {
        withTimeout(30_000) {
            val native = RecordingNative()
            val actor = PdfiumActor(PdfiumNativeBridgePort(native))
            try {
                val descriptor = object : PdfiumDescriptorResource {
                    val sizeReads = AtomicInteger(0)
                    val fdReads = AtomicInteger(0)
                    override val fd: Int get() { fdReads.incrementAndGet(); return 42 }
                    override val fileSize: Long
                        get() = if (sizeReads.incrementAndGet() == 1) 1024L else 0L
                    override fun isSeekable(): Boolean = true
                    override fun close() = Unit
                }
                val session = actor.open(descriptor)
                assertEquals(1, descriptor.sizeReads.get())
                assertEquals(1, descriptor.fdReads.get())
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    private fun expectedPages(n: Int): Int = n % 7 + 1

    private class StressResource(val name: String) : Closeable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class StressDescriptor(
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

    private class RecordingNative : PdfiumNativeFunctions {
        val openCount = AtomicInteger(0)
        @Volatile var lastPassword: ByteArray? = null
        private val nextToken = AtomicInteger(0)
        override fun initLibrary(): Int = 0
        override fun releaseLibrary() = Unit
        override fun lastError(): Int = 0
        override fun openDocument(fd: Int, fileSize: Long, password: ByteArray?): Long {
            openCount.incrementAndGet()
            lastPassword = password?.copyOf()
            return nextToken.incrementAndGet().toLong()
        }
        override fun pageCount(token: Long): Int = 4
        override fun closeDocument(token: Long): Int = 0
    }

    /**
     * Violation-detecting fake bridge. All state is guarded so the fake
     * itself is safe even if the actor ever called it concurrently; such
     * concurrency is recorded as a violation instead of corrupting the fake.
     */
    private class StressBridge : PdfiumBridgePort {
        val violations: MutableList<String> =
            Collections.synchronizedList(mutableListOf())
        val acquireCount = AtomicInteger(0)
        val releaseCount = AtomicInteger(0)
        val openCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        val maxConcurrentCalls = AtomicInteger(0)
        val openStarted = CountDownLatch(1)
        @Volatile var blockOpen: CountDownLatch? = null
        @Volatile var failOpenNames: Set<String> = emptySet()
        @Volatile var failPageCountNames: Set<String> = emptySet()
        @Volatile var failClose: Boolean = false
        @Volatile var failRelease: Boolean = false

        private val activeCalls = AtomicInteger(0)
        private val nextToken = AtomicInteger(0)
        private val lock = Any()
        private val openTokens = HashMap<Long, String>()
        private val closedTokens = HashSet<Long>()

        private fun enter(name: String) {
            val active = activeCalls.incrementAndGet()
            maxConcurrentCalls.accumulateAndGet(active) { a, b -> maxOf(a, b) }
            if (active > 1) violations += "concurrent bridge entry in $name (active=$active)"
        }

        private fun exit() {
            activeCalls.decrementAndGet()
        }

        override fun acquireLibrary() {
            enter("acquire")
            try {
                acquireCount.incrementAndGet()
            } finally {
                exit()
            }
        }

        override fun openDocument(
            resource: Closeable,
            password: ByteArray?
        ): PdfiumBridgePort.BridgeDocument {
            enter("open")
            try {
                val name = (resource as StressResource).name
                openStarted.countDown()
                blockOpen?.await(10, TimeUnit.SECONDS)
                if (name in failOpenNames) {
                    throw PdfiumActorException(PdfiumError.INVALID_OR_CORRUPTED)
                }
                openCount.incrementAndGet()
                val token = nextToken.incrementAndGet().toLong()
                synchronized(lock) { openTokens[token] = name }
                val n = name.removePrefix("doc-").toInt()
                return PdfiumBridgePort.BridgeDocument(token, n % 7 + 1)
            } finally {
                exit()
            }
        }

        override fun pageCount(token: Long): Int {
            enter("pageCount")
            try {
                val name = synchronized(lock) { openTokens[token] }
                if (name == null) {
                    violations += "pageCount on closed/unknown token $token"
                    throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
                }
                if (name in failPageCountNames) {
                    throw PdfiumActorException(PdfiumError.INVALID_OR_CORRUPTED)
                }
                val n = name.removePrefix("doc-").toInt()
                return n % 7 + 1
            } finally {
                exit()
            }
        }

        override fun closeDocument(token: Long) {
            enter("close")
            try {
                closeCount.incrementAndGet()
                if (failClose) throw IllegalStateException("native close failed")
                synchronized(lock) {
                    if (openTokens.remove(token) == null) {
                        violations += "double/unknown close of token $token"
                    }
                    closedTokens += token
                }
            } finally {
                exit()
            }
        }

        override fun releaseLibrary() {
            enter("release")
            try {
                releaseCount.incrementAndGet()
                if (failRelease) throw IllegalStateException("library release failed")
                synchronized(lock) {
                    if (openTokens.isNotEmpty()) {
                        violations += "library released with ${openTokens.size} open documents"
                    }
                }
            } finally {
                exit()
            }
        }
    }
}
