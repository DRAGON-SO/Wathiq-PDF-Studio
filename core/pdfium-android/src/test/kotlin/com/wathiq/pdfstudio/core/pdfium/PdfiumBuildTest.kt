package com.wathiq.pdfstudio.core.pdfium

import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PdfiumBuildTest {

    private class Resource : Closeable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class FakeBridge : PdfiumBridgePort {
        private val nextToken = AtomicLong(0)
        val builds = mutableListOf<List<PdfiumBridgePort.BridgePageSource>>()
        @Volatile var abortAtProgress = false

        override fun acquireLibrary() {}
        override fun openDocument(
            resource: Closeable,
            password: ByteArray?
        ): PdfiumBridgePort.BridgeDocument =
            PdfiumBridgePort.BridgeDocument(nextToken.incrementAndGet(), 5)

        override fun pageCount(token: Long): Int = 5

        override fun buildDocument(
            sources: List<PdfiumBridgePort.BridgePageSource>,
            destination: Closeable,
            onProgress: (done: Int, total: Int) -> Boolean
        ): PdfiumBuildResult {
            builds.add(sources)
            val total = sources.sumOf { it.items.size }
            var done = 0
            for (source in sources) {
                done += source.items.size
                if (!onProgress(done, total) || abortAtProgress) {
                    throw CancellationException("aborted")
                }
            }
            return PdfiumBuildResult(bytesWritten = 1234, pageCount = total)
        }

        override fun closeDocument(token: Long) {}
        override fun releaseLibrary() {}
    }

    @Test
    fun buildMergesTwoSourcesInPlanOrderAndClosesDestination() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val first = actor.open(Resource())
                val second = actor.open(Resource())
                val destination = Resource()
                val progress = mutableListOf<Pair<Int, Int>>()
                val result = actor.buildDocument(
                    listOf(
                        first.id to listOf(
                            PdfiumPagePlanItem(0),
                            PdfiumPagePlanItem(2, rotationDeltaQuarterTurns = 1)
                        ),
                        second.id to listOf(PdfiumPagePlanItem(4)),
                        first.id to listOf(PdfiumPagePlanItem(1))
                    ),
                    destination
                ) { done, total -> progress.add(done to total); true }
                assertEquals(4, result.pageCount)
                assertEquals(1, destination.closeCount.get())
                assertEquals(listOf(2 to 4, 3 to 4, 4 to 4), progress)
                assertEquals(3, bridge.builds.single().size)
                assertEquals(
                    1,
                    bridge.builds.single()[0].items[1].rotationDeltaQuarterTurns
                )
                first.closeAndAwait()
                second.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun buildRejectsOutOfRangePageAndClosesDestination() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge()
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(Resource())
                val destination = Resource()
                try {
                    actor.buildDocument(
                        listOf(session.id to listOf(PdfiumPagePlanItem(5))),
                        destination
                    )
                    fail("Expected INVALID_HANDLE")
                } catch (e: PdfiumActorException) {
                    assertEquals(PdfiumError.INVALID_HANDLE, e.error)
                }
                assertEquals(1, destination.closeCount.get())
                assertTrue(bridge.builds.isEmpty())
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun cancelledBuildAbortsAndQueueStaysAlive() = runBlocking {
        withTimeout(10_000) {
            val bridge = FakeBridge().apply { abortAtProgress = true }
            val actor = PdfiumActor(bridge)
            try {
                val session = actor.open(Resource())
                val destination = Resource()
                val building = async {
                    actor.buildDocument(
                        listOf(
                            session.id to listOf(
                                PdfiumPagePlanItem(0),
                                PdfiumPagePlanItem(1)
                            )
                        ),
                        destination
                    )
                }
                delay(100)
                building.cancel()
                try {
                    building.await()
                    fail("Expected cancellation")
                } catch (_: CancellationException) {
                }
                assertEquals(1, destination.closeCount.get())
                // Queue still serves later commands.
                assertEquals(5, session.pageCount())
                session.closeAndAwait()
            } finally {
                actor.shutdownAndAwait()
            }
        }
    }

    @Test
    fun buildPlanValidation() {
        assertTrue(isValidPdfiumBuildPlan(listOf(listOf(PdfiumPagePlanItem(0)))))
        assertTrue(!isValidPdfiumBuildPlan(emptyList()))
        assertTrue(!isValidPdfiumBuildPlan(listOf(emptyList())))
    }
}
