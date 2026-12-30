package com.wathiq.pdfstudio.core.pdfium

import android.os.ParcelFileDescriptor
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Batch 2C real-PDFium concurrency stress scenarios, shared verbatim by
 * the instrumentation test ([PdfiumConcurrencyStressTest]) and the
 * standalone device harness (button 7), so the phone run and the
 * androidTest run execute identical code.
 *
 * Every scenario logs one PASS/FAIL line with its measurements and records
 * failures instead of throwing at the first one, so a single phone run
 * reports the whole matrix. Acceptance: zero crashes, zero double
 * release, zero use-after-close reaching native code (any such bug would
 * crash or corrupt results under this pressure), zero deadlock (each
 * scenario is watchdog-bounded), classified failures only, fd count back
 * to baseline, and no monotonic native/PSS growth across churn rounds.
 */
internal object PdfiumStressRunner {

    data class Summary(val failures: List<String>, val lines: List<String>)

    // Session-closure diagnostics, independent of the total FD count:
    // sessions actually delivered to runner code vs distinct sessions
    // whose closeAndAwait() returned successfully. Diagnostic only; it
    // does not change any scenario or fdBackToBaseline condition.
    private val deliveredSessions: MutableSet<PdfiumDocumentSession> =
        Collections.newSetFromMap(IdentityHashMap())
    private val closeAwaitedSessions: MutableSet<PdfiumDocumentSession> =
        Collections.newSetFromMap(IdentityHashMap())
    private val closeAwaitCalls = AtomicInteger(0)
    private val closeAwaitFailures = AtomicInteger(0)

    private fun resetSessionDiagnostics() {
        synchronized(deliveredSessions) { deliveredSessions.clear() }
        synchronized(closeAwaitedSessions) { closeAwaitedSessions.clear() }
        closeAwaitCalls.set(0)
        closeAwaitFailures.set(0)
    }

    private fun registerDelivered(result: PdfiumOpenResult): PdfiumOpenResult {
        if (result is PdfiumOpenResult.Success) {
            synchronized(deliveredSessions) { deliveredSessions += result.session }
        }
        return result
    }

    /** closeAndAwait with accounting; failures are counted and rethrown. */
    private suspend fun closeTracked(session: PdfiumDocumentSession) {
        closeAwaitCalls.incrementAndGet()
        try {
            session.closeAndAwait()
        } catch (e: Throwable) {
            // Caller cancellation is not a release failure: after close
            // acceptance the release completes NonCancellable, and a
            // later closeAndAwait records the distinct closure.
            if (e !is CancellationException) closeAwaitFailures.incrementAndGet()
            throw e
        }
        synchronized(closeAwaitedSessions) { closeAwaitedSessions += session }
    }

    private fun sessionClosureDiagnostic(): String {
        val delivered = synchronized(deliveredSessions) { deliveredSessions.toList() }
        val awaited = synchronized(closeAwaitedSessions) { closeAwaitedSessions.size }
        val unclosed = delivered.count { !it.isClosed }
        val notAwaited = delivered.size - awaited
        return "delivered=${delivered.size} closeAwaitDistinct=$awaited " +
            "closeAwaitCalls=${closeAwaitCalls.get()} " +
            "closeAwaitFailures=${closeAwaitFailures.get()} " +
            "notCloseAwaited=$notAwaited unclosedDelivered=$unclosed"
    }

    /** Message is constructed only from error/cause class names: safe to log. */
    private class StressOpenException(message: String) : Exception(message)

    suspend fun runAll(cacheDir: File, log: (String) -> Unit): Summary {
        resetSessionDiagnostics()
        val failures = mutableListOf<String>()
        val lines = mutableListOf<String>()
        fun emit(line: String) {
            lines += line
            log(line)
        }
        fun check(name: String, condition: Boolean, detail: String) {
            emit("${if (condition) "PASS" else "FAIL"} $name $detail")
            if (!condition) failures += "$name $detail"
        }

        emit("2C stress start pageSizeFdBaseline=${snapshot().fdCount}")
        val overallStart = System.currentTimeMillis()
        // Warm up runtime/actor/library and Dispatchers.Default before the
        // FD baseline, so one-time runtime descriptors are not charged as
        // a leak. Warm-up failures are reported, never hidden.
        val warmFile = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-warmup.pdf", PdfiumTestFixtures.minimalPdf(1)
        )
        var warmOk = 0
        // Parallel warm-up also creates Dispatchers.Default pool threads
        // before the baseline, so their descriptors are not charged later.
        val warmResults = coroutineScope {
            (1..5).map { async(Dispatchers.Default) { openAsync(warmFile) } }.awaitAll()
        }
        for (r in warmResults) {
            if (r is PdfiumOpenResult.Success) {
                warmOk++
                runCatching { closeTracked(r.session) }
            }
        }
        if (warmOk != 5) failures += "warmup ok=$warmOk/5 errors=${errorDistribution(warmResults)}"
        warmFile.delete()
        delay(300)
        System.gc()
        delay(100)
        val baseline = snapshot()
        val baselineFdIdentity = PdfiumTestFixtures.fdIdentitySnapshot()
        emit(
            "2C warmup ok=$warmOk/5 errors=${errorDistribution(warmResults)} " +
                "fdBaseline=${baseline.fdCount} " +
                "fdIdentityBaseline=${baselineFdIdentity.entries.size} " +
                "categories=[${baselineFdIdentity.categoryCounts()}]"
        )

        scenario("parallelOpen64", failures, ::emit) {
            parallelOpen64(cacheDir, ::check)
        }
        scenario("mixedParallel96", failures, ::emit) {
            mixedParallel96(cacheDir, ::check)
        }
        scenario("readCloseRace", failures, ::emit) {
            readCloseRace(cacheDir, ::check)
        }
        scenario("repeatedCloseAndReopen", failures, ::emit) {
            repeatedCloseAndReopen(cacheDir, ::check)
        }
        scenario("cancellationSaturation", failures, ::emit) {
            cancellationSaturation(cacheDir, ::check)
        }
        scenario("cancelCloseCaller", failures, ::emit) {
            cancelCloseCaller(cacheDir, ::check)
        }
        scenario("semanticsNulIsClosedPipe", failures, ::emit) {
            semantics(cacheDir, ::check)
        }
        scenario("scatteredGetBlock", failures, ::emit) {
            scatteredGetBlock(cacheDir, ::check)
        }
        scenario("churn1000", failures, ::emit) {
            churn(cacheDir, ::check)
        }

        // Let queued closes/releases settle before the final snapshot.
        delay(300)
        System.gc()
        delay(100)
        val after = snapshot()
        val afterFdIdentity = PdfiumTestFixtures.fdIdentitySnapshot()
        emit(
            "2C fdIdentityDiff " +
                PdfiumTestFixtures.fdIdentityDiff(baselineFdIdentity, afterFdIdentity)
        )
        emit("2C sessionClosure ${sessionClosureDiagnostic()}")
        // Release retained session references; counters already reported.
        resetSessionDiagnostics()
        emit(
            "2C resources fdDelta=${after.fdCount - baseline.fdCount} " +
                "nativeDeltaBytes=${after.nativeHeapBytes - baseline.nativeHeapBytes} " +
                "pssDeltaKb=${after.pssKb - baseline.pssKb} " +
                "elapsedMs=${System.currentTimeMillis() - overallStart}"
        )
        check(
            "fdBackToBaseline",
            baseline.fdCount >= 0 && after.fdCount >= 0 &&
                after.fdCount - baseline.fdCount <= 2,
            "fdDelta=${after.fdCount - baseline.fdCount}"
        )
        emit(
            "2C stress done failures=${failures.size}" +
                if (failures.isEmpty()) " ALL PASS" else " FAILED: $failures"
        )
        return Summary(failures, lines)
    }

    private suspend fun scenario(
        name: String,
        failures: MutableList<String>,
        emit: (String) -> Unit,
        block: suspend () -> Unit
    ) {
        try {
            withTimeout(120_000) { block() }
        } catch (e: Throwable) {
            // A scenario exception (including watchdog timeout = possible
            // deadlock) is a failure, never a silent skip; later scenarios
            // still run so one phone pass reports everything.
            val detail = if (e is StressOpenException) {
                e.message ?: e.javaClass.simpleName
            } else if (e is PdfiumActorException) {
                e.error.name + (e.cause?.javaClass?.simpleName?.let { "/$it" } ?: "")
            } else {
                // Message intentionally omitted: it may contain a URI/path.
                e.javaClass.simpleName
            }
            emit("FAIL $name exception=$detail")
            failures += "$name exception $detail"
        }
    }

    private fun snapshot() = PdfiumTestFixtures.resourceSnapshot()

    private suspend fun openAsync(file: File, password: ByteArray? = null): PdfiumOpenResult =
        registerDelivered(
            PdfiumDocumentSession.openAsync(
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
                password
            )
        )

    /** Safe diagnostic: error name + cause class only; never URI/password/message. */
    private fun describe(result: PdfiumOpenResult): String = when (result) {
        is PdfiumOpenResult.Success -> "SUCCESS"
        is PdfiumOpenResult.Failure ->
            result.error.name + (result.causeClass?.let { "/$it" } ?: "")
    }

    private fun errorDistribution(results: List<PdfiumOpenResult>): String =
        results.filterIsInstance<PdfiumOpenResult.Failure>()
            .groupingBy { describe(it) }.eachCount()
            .entries.sortedBy { it.key }
            .joinToString(",") { "${it.key}=${it.value}" }
            .ifEmpty { "none" }

    private fun requireSession(
        result: PdfiumOpenResult,
        label: String
    ): PdfiumDocumentSession = when (result) {
        is PdfiumOpenResult.Success -> result.session
        is PdfiumOpenResult.Failure -> throw StressOpenException("$label open failed error=${describe(result)}")
    }

    private suspend fun parallelOpen64(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        val files = (1..32).map { pages ->
            PdfiumTestFixtures.writeTempPdf(
                cacheDir, "stress-pages-$pages.pdf", PdfiumTestFixtures.minimalPdf(pages)
            )
        }
        val start = System.currentTimeMillis()
        val distinct = files.map { file ->
            async(Dispatchers.Default) { openAsync(file) }
        }.awaitAll()
        var correct = 0
        distinct.forEachIndexed { index, result ->
            if (result is PdfiumOpenResult.Success &&
                result.session.pageCount == index + 1 &&
                result.session.pageCount() == index + 1
            ) correct++
        }
        // 32 concurrent opens of the same file: independent sessions.
        val same = (1..32).map {
            async(Dispatchers.Default) { openAsync(files[4]) }
        }.awaitAll()
        val sameCorrect = same.count {
            it is PdfiumOpenResult.Success && it.session.pageCount == 5
        }
        (distinct + same).filterIsInstance<PdfiumOpenResult.Success>()
            .map { async(Dispatchers.Default) { closeTracked(it.session) } }.awaitAll()
        files.forEach { it.delete() }
        check(
            "parallelOpen64",
            correct == 32 && sameCorrect == 32,
            "distinctCorrect=$correct/32 sameCorrect=$sameCorrect/32 " +
                "errors=${errorDistribution(distinct + same)} " +
                "elapsedMs=${System.currentTimeMillis() - start}"
        )
    }

    private suspend fun mixedParallel96(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        val valid = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-mixed-valid.pdf", PdfiumTestFixtures.minimalPdf(3)
        )
        val corrupt = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-mixed-corrupt.pdf", "not a pdf at all".toByteArray()
        )
        val empty = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-mixed-empty.pdf", ByteArray(0)
        )
        val encrypted = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-mixed-enc.pdf", PdfiumTestFixtures.encryptedPdfBytes()
        )
        // 24 of each kind, interleaved so failures sit between successes
        // in the FIFO queue: one failure must not stall or poison others.
        val jobs = (0 until 96).map { i ->
            async(Dispatchers.Default) {
                when (i % 4) {
                    0 -> "valid" to openAsync(valid)
                    1 -> "corrupt" to openAsync(corrupt)
                    2 -> "empty" to openAsync(empty)
                    else -> "encWrong" to openAsync(
                        encrypted, "wrong-$i".toByteArray(Charsets.US_ASCII)
                    )
                }
            }
        }.awaitAll()
        var validOk = 0
        var classified = 0
        for ((kind, result) in jobs) {
            when {
                kind == "valid" && result is PdfiumOpenResult.Success &&
                    result.session.pageCount == 3 -> validOk++
                kind != "valid" && result is PdfiumOpenResult.Failure &&
                    result.error != PdfiumError.UNKNOWN -> classified++
            }
            if (result is PdfiumOpenResult.Success) closeTracked(result.session)
        }
        listOf(valid, corrupt, empty, encrypted).forEach { it.delete() }
        check(
            "mixedParallel96",
            validOk == 24 && classified == 72,
            "validOk=$validOk/24 classifiedFailures=$classified/72 " +
                "errors=${errorDistribution(jobs.map { it.second })}"
        )
    }

    private suspend fun readCloseRace(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        val file = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-race.pdf", PdfiumTestFixtures.minimalPdf(6)
        )
        var okReads = 0
        var rejectedReads = 0
        var unexpected = 0
        repeat(20) {
            val session = requireSession(openAsync(file), "readCloseRace")
            val readers = (1..16).map {
                async(Dispatchers.Default) {
                    repeat(10) {
                        try {
                            if (session.pageCount() == 6) {
                                synchronized(this@PdfiumStressRunner) { okReads++ }
                            } else {
                                synchronized(this@PdfiumStressRunner) { unexpected++ }
                            }
                        } catch (e: PdfiumActorException) {
                            if (e.error == PdfiumError.INVALID_HANDLE) {
                                synchronized(this@PdfiumStressRunner) { rejectedReads++ }
                            } else {
                                synchronized(this@PdfiumStressRunner) { unexpected++ }
                            }
                        }
                    }
                }
            }
            val closers = (1..16).map {
                async(Dispatchers.Default) { closeTracked(session) }
            }
            (readers + closers).awaitAll()
        }
        file.delete()
        check(
            "readCloseRace",
            unexpected == 0 && okReads + rejectedReads == 20 * 16 * 10,
            "okReads=$okReads rejectedAfterClose=$rejectedReads unexpected=$unexpected"
        )
    }

    private suspend fun repeatedCloseAndReopen(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        val file = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-reopen.pdf", PdfiumTestFixtures.minimalPdf(2)
        )
        var roundsOk = 0
        val allResults = mutableListOf<PdfiumOpenResult>()
        // Each round drains to zero sessions (library release/re-init
        // boundary) then reopens in parallel.
        repeat(20) {
            val results = (1..16).map {
                async(Dispatchers.Default) { openAsync(file) }
            }.awaitAll()
            allResults += results
            val sessions = results.filterIsInstance<PdfiumOpenResult.Success>()
            val closers = sessions.flatMap { success ->
                (1..4).map {
                    async(Dispatchers.Default) { closeTracked(success.session) }
                }
            }
            closers.awaitAll()
            if (sessions.size == 16) roundsOk++
        }
        file.delete()
        check(
            "repeatedCloseAndReopen", roundsOk == 20,
            "roundsOk=$roundsOk/20 errors=${errorDistribution(allResults)}"
        )
    }

    private suspend fun cancellationSaturation(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        val file = writeScatteredPdf(cacheDir, "stress-cancel.pdf", 8, 64)
        val before = snapshot()
        val beforeFdIdentity = PdfiumTestFixtures.fdIdentitySnapshot()
        val passwords = (1..100).map { byteArrayOf(1, 2, 3) }
        val jobs = (1..100).map { i ->
            async(Dispatchers.Default) {
                try {
                    when (val r = openAsync(file, passwords[i - 1])) {
                        is PdfiumOpenResult.Success -> {
                            closeTracked(r.session); "opened"
                        }
                        is PdfiumOpenResult.Failure -> "classified:${describe(r)}"
                    }
                } catch (_: CancellationException) {
                    "cancelled"
                }
            }
        }
        // Cancel half immediately: some are queued, some may be inside
        // JNI, some may already have completed. Exact path distribution
        // is timing-dependent on device; deterministic path proof is in
        // the JVM stress tests. Here: no crash, no leak, queue survives.
        jobs.filterIndexed { index, _ -> index % 2 == 0 }.forEach { it.cancel() }
        // A cancelled async throws JobCancellationException from await()
        // even though the body catches CancellationException; collect each
        // outcome explicitly instead of awaitAll() aborting the scenario.
        val outcomes = jobs.map { job ->
            try {
                job.await()
            } catch (_: CancellationException) {
                "cancelled"
            }
        }
        val sentinel = openAsync(file)
        val sentinelOk = sentinel is PdfiumOpenResult.Success &&
            sentinel.session.pageCount == 64
        if (sentinel is PdfiumOpenResult.Success) closeTracked(sentinel.session)
        // Sentinel is behind queued cancelled opens in FIFO, so its
        // completion proves the queue drained; measure FD only after it.
        delay(300)
        val after = snapshot()
        val afterFdIdentity = PdfiumTestFixtures.fdIdentitySnapshot()
        file.delete()
        check(
            "cancellationSaturation",
            sentinelOk && before.fdCount >= 0 && after.fdCount >= 0 &&
                after.fdCount - before.fdCount <= 2 &&
                outcomes.none { it.contains("UNKNOWN") },
            "sentinel=${describe(sentinel)} opened=${outcomes.count { it == "opened" }} " +
                "cancelled=${outcomes.count { it == "cancelled" }} " +
                "classified=${outcomes.count { it.startsWith("classified") }} " +
                "outcomes=${outcomes.groupingBy { it }.eachCount()} " +
                "fdDelta=${after.fdCount - before.fdCount} sentinelOk=$sentinelOk " +
                "fdIdentityDiff=${PdfiumTestFixtures.fdIdentityDiff(beforeFdIdentity, afterFdIdentity)}"
        )
    }

    private suspend fun cancelCloseCaller(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        val file = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-cancel-close.pdf", PdfiumTestFixtures.minimalPdf(4)
        )
        var ok = 0
        repeat(20) {
            val session = requireSession(openAsync(file), "cancelCloseCaller")
            val closing = launch(Dispatchers.Default) { closeTracked(session) }
            closing.cancel()
            closing.join()
            // Release is NonCancellable once accepted: joining the close
            // again must complete and the session must reject reads.
            closeTracked(session)
            val rejected = try {
                session.pageCount(); false
            } catch (e: PdfiumActorException) {
                e.error == PdfiumError.INVALID_HANDLE
            }
            if (session.isClosed && rejected) ok++
        }
        file.delete()
        check("cancelCloseCaller", ok == 20, "ok=$ok/20")
    }

    private suspend fun semantics(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) {
        // isClosed: false while open; true once close is accepted (the
        // flag flips before native release completes), and reads reject
        // from that moment. It means "close requested/accepted", not
        // "resources already released"; closeAndAwait() is the release
        // completion signal.
        val valid = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-semantics.pdf", PdfiumTestFixtures.minimalPdf(2)
        )
        val session = requireSession(openAsync(valid), "semantics")
        val openState = !session.isClosed && session.pageCount() == 2
        closeTracked(session)
        val closedState = session.isClosed
        val readAfterCloseRejected = try {
            session.pageCount(); false
        } catch (e: PdfiumActorException) {
            e.error == PdfiumError.INVALID_HANDLE
        }
        check(
            "isClosedSemantics",
            openState && closedState && readAfterCloseRejected,
            "openState=$openState closedState=$closedState rejected=$readAfterCloseRejected"
        )
        valid.delete()

        // NUL in password: PDFium takes a NUL-terminated const char*, so
        // bytes after an embedded NUL are truncated at the JNI boundary
        // (documented API limit). Correct password + NUL + junk opens;
        // wrong prefix + NUL + correct suffix fails classified.
        val encrypted = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-nul.pdf", PdfiumTestFixtures.encryptedPdfBytes()
        )
        val user = PdfiumTestFixtures.ENCRYPTED_USER_PASSWORD
        val nulSuffix = user.toByteArray(Charsets.US_ASCII) + byteArrayOf(0) +
            "junk".toByteArray(Charsets.US_ASCII)
        val nulResult = openAsync(encrypted, nulSuffix)
        val nulOpens = nulResult is PdfiumOpenResult.Success
        if (nulResult is PdfiumOpenResult.Success) closeTracked(nulResult.session)
        val nulPrefix = "wrong".toByteArray(Charsets.US_ASCII) + byteArrayOf(0) +
            user.toByteArray(Charsets.US_ASCII)
        val prefixResult = openAsync(encrypted, nulPrefix)
        val prefixRejected = prefixResult is PdfiumOpenResult.Failure &&
            prefixResult.error == PdfiumError.PASSWORD_REQUIRED_OR_INVALID
        if (prefixResult is PdfiumOpenResult.Success) closeTracked(prefixResult.session)
        check(
            "nulPasswordTruncation",
            nulOpens && prefixRejected &&
                nulSuffix.all { it == 0.toByte() } &&
                nulPrefix.all { it == 0.toByte() },
            "correctPlusNulJunkOpens=$nulOpens wrongPrefixRejected=$prefixRejected " +
                "nulResult=${describe(nulResult)} prefixResult=${describe(prefixResult)}"
        )
        encrypted.delete()

        // Non-seekable pipe: classified failure, no crash. Current
        // documented classification is EMPTY_FILE because the size check
        // precedes the seek check (pipe reports size 0); unknown size
        // (statSize=-1) takes the same path, proven at port level in JVM
        // tests. Reclassification is the separate size/seek نقص.
        val pipe = ParcelFileDescriptor.createPipe()
        val writer = Thread {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use {
                    it.write(PdfiumTestFixtures.minimalPdf(1))
                }
            } catch (_: Exception) {
            }
        }
        writer.start()
        val pipeResult = registerDelivered(PdfiumDocumentSession.openAsync(pipe[0]))
        if (pipeResult is PdfiumOpenResult.Success) closeTracked(pipeResult.session)
        writer.join(3_000)
        check(
            "pipeClassified",
            pipeResult is PdfiumOpenResult.Failure &&
                pipeResult.error != PdfiumError.UNKNOWN,
            "result=${describe(pipeResult)}"
        )
    }

    private suspend fun scatteredGetBlock(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        // ~24MB of comment padding before the objects: xref and page
        // objects sit at far offsets, forcing GetBlock/pread64 reads at
        // scattered large positions on the real descriptor.
        val file = writeScatteredPdf(cacheDir, "stress-scattered.pdf", 24, 200)
        val start = System.currentTimeMillis()
        val results = (1..8).map {
            async(Dispatchers.Default) { openAsync(file) }
        }.awaitAll()
        var correct = 0
        for (result in results) {
            if (result is PdfiumOpenResult.Success &&
                result.session.pageCount == 200 &&
                result.session.pageCount() == 200
            ) correct++
            if (result is PdfiumOpenResult.Success) closeTracked(result.session)
        }
        val sizeMb = file.length() / (1024 * 1024)
        file.delete()
        check(
            "scatteredGetBlock",
            correct == 8,
            "correct=$correct/8 errors=${errorDistribution(results)} fileSizeMb=$sizeMb " +
                "elapsedMs=${System.currentTimeMillis() - start}"
        )
    }

    private suspend fun churn(
        cacheDir: File,
        check: (String, Boolean, String) -> Unit
    ) = coroutineScope {
        val valid = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-churn.pdf", PdfiumTestFixtures.minimalPdf(5)
        )
        val corrupt = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "stress-churn-corrupt.pdf", "garbage".toByteArray()
        )
        // Warm-up so library init / JIT are not charged to round 1.
        val churnWarm = (1..20).map { openAsync(valid) }
        var churnWarmOk = 0
        for (r in churnWarm) {
            if (r is PdfiumOpenResult.Success) {
                churnWarmOk++
                closeTracked(r.session)
            }
        }
        val roundDeltas = mutableListOf<String>()
        var totalOk = 0
        var totalClassified = 0
        val churnErrors = mutableListOf<PdfiumOpenResult>()
        var fdOk = true
        // 3 rounds x 8 workers x 42 cycles ~= 1000 opens, 10% corrupt.
        // Per-round deltas expose monotonic growth (leak slope), which a
        // single end-point snapshot cannot.
        repeat(3) { round ->
            val before = snapshot()
            val start = System.currentTimeMillis()
            val workers = (1..8).map { worker ->
                async(Dispatchers.Default) {
                    var ok = 0
                    var classified = 0
                    val errors = mutableListOf<PdfiumOpenResult>()
                    repeat(42) { cycle ->
                        val useCorrupt = (worker * 42 + cycle) % 10 == 0
                        when (val r = openAsync(if (useCorrupt) corrupt else valid)) {
                            is PdfiumOpenResult.Success -> {
                                if (r.session.pageCount() == 5) ok++
                                closeTracked(r.session)
                            }
                            is PdfiumOpenResult.Failure -> {
                                errors += r
                                if (r.error != PdfiumError.UNKNOWN) classified++
                            }
                        }
                    }
                    Triple(ok, classified, errors)
                }
            }.awaitAll()
            delay(200)
            val after = snapshot()
            totalOk += workers.sumOf { it.first }
            totalClassified += workers.sumOf { it.second }
            workers.forEach { churnErrors += it.third }
            if (after.fdCount - before.fdCount > 2) fdOk = false
            roundDeltas += "round$round fdDelta=${after.fdCount - before.fdCount} " +
                "nativeDelta=${after.nativeHeapBytes - before.nativeHeapBytes} " +
                "pssDeltaKb=${after.pssKb - before.pssKb} " +
                "elapsedMs=${System.currentTimeMillis() - start}"
        }
        valid.delete(); corrupt.delete()
        check(
            "churn1000",
            fdOk && totalOk > 850 && churnWarmOk == 20,
            "warmOk=$churnWarmOk/20 warmErrors=${errorDistribution(churnWarm)} " +
                "ok=$totalOk classified=$totalClassified " +
                "errors=${errorDistribution(churnErrors)} " +
                roundDeltas.joinToString(" | ")
        )
    }

    /**
     * Valid PDF whose objects sit after [paddingMb] MB of comment padding,
     * so opening it forces scattered far-offset pread64 reads.
     */
    private fun writeScatteredPdf(
        cacheDir: File,
        name: String,
        paddingMb: Int,
        pageCount: Int
    ): File {
        val file = File(cacheDir, name)
        file.outputStream().buffered().use { out ->
            var count = 0L
            fun write(text: String) {
                val bytes = text.toByteArray(Charsets.US_ASCII)
                out.write(bytes)
                count += bytes.size
            }
            write("%PDF-1.4\n")
            val padding = ByteArray(64 * 1024) { '%'.code.toByte() }
            var remaining = paddingMb.toLong() * 1024 * 1024
            while (remaining > 0) {
                val n = minOf(remaining, padding.size.toLong()).toInt()
                out.write(padding, 0, n)
                count += n
                remaining -= n
            }
            write("\n")
            val objects = mutableListOf<String>()
            objects += "<< /Type /Catalog /Pages 2 0 R >>"
            val kids = (0 until pageCount).joinToString(" ") { "${3 + it} 0 R" }
            objects += "<< /Type /Pages /Kids [$kids] /Count $pageCount >>"
            repeat(pageCount) {
                objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] >>"
            }
            val offsets = mutableListOf<Long>()
            objects.forEachIndexed { index, body ->
                offsets += count
                write("${index + 1} 0 obj\n$body\nendobj\n")
            }
            val xref = count
            write("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
            offsets.forEach { write("%010d 00000 n \n".format(it)) }
            write(
                "trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n" +
                    "startxref\n$xref\n%%EOF\n"
            )
        }
        return file
    }
}
