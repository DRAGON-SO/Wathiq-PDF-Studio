package com.wathiq.pdfiumspiketest

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.wathiq.pdfstudio.core.pdfium.PdfiumDocumentSession
import com.wathiq.pdfstudio.core.pdfium.PdfiumError
import com.wathiq.pdfstudio.core.pdfium.PdfiumOpenResult
import com.wathiq.pdfstudio.core.pdfium.PdfiumStressRunner
import com.wathiq.pdfstudio.core.pdfium.PdfiumTestFixtures
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.concurrent.thread

/**
 * Standalone device-test harness for the Phase 4 PDFium spike (batches 0-1).
 * Not part of the app, not linked to the reader; it only exercises
 * [PdfiumDocumentSession] open/close through SAF and generated fixtures.
 */
class MainActivity : Activity() {

    private lateinit var output: TextView
    private lateinit var passwordField: EditText
    private var pickedUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pickedUri = getPreferences(MODE_PRIVATE).getString(KEY_URI, null)?.let(Uri::parse)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        fun button(label: String, action: () -> Unit) {
            layout.addView(Button(this).apply {
                text = label
                setOnClickListener { action() }
            })
        }
        layout.addView(TextView(this).apply {
            text = "Wathiq PDFium Spike Test\n" +
                "pageSize=${pageSize()} picked=${pickedUri ?: "none"}"
            textSize = 16f
        })
        passwordField = EditText(this).apply {
            hint = "كلمة مرور الملف المختار (اختياري)"
        }
        layout.addView(passwordField)
        button("1) اختر PDF عبر SAF (إذن دائم)") { pickPdf() }
        button("2) افتح المختار مرة + إغلاق مزدوج") { runAsync { openPickedOnce() } }
        button("3) 200 دورة فتح/إغلاق (المختار أو مولّد)") { runAsync { cycles200() } }
        button("4) اختبارات ذاتية: تالف/مبتور/مشفر/متداخلة/pipe") { runAsync { selfTests() } }
        button("5) ملف مولّد أكبر من 100MB + عدم النسخ") { runAsync { largeFile() } }
        button("6) اسحب الإذن الدائم ثم حاول الفتح") { runAsync { revokeAndOpen() } }
        button("7) ضغط تزامن 2C كامل (Actor + PDFium حقيقي)") { runAsync { stress2c() } }
        output = TextView(this).apply { textSize = 13f; setTextIsSelectable(true) }
        layout.addView(output)
        setContentView(ScrollView(this).apply { addView(layout) })
        log("ready pageSize=${pageSize()} abi=${android.os.Build.SUPPORTED_ABIS.joinToString()}")
    }

    private fun pageSize(): Long =
        try { Os.sysconf(OsConstants._SC_PAGESIZE) } catch (e: Exception) { -1L }

    private fun pickPdf() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            pickedUri = uri
            getPreferences(MODE_PRIVATE).edit().putString(KEY_URI, uri.toString()).apply()
            log("picked + persistable permission taken: $uri")
        } catch (e: SecurityException) {
            log("takePersistableUriPermission failed: ${e.message}")
        }
    }

    private fun openPicked(password: ByteArray?): PdfiumOpenResult {
        val uri = pickedUri ?: return PdfiumOpenResult.Failure(PdfiumError.FILE_UNAVAILABLE)
        val pfd = try {
            contentResolver.openFileDescriptor(uri, "r")
        } catch (e: SecurityException) {
            log("openFileDescriptor SecurityException (permission revoked?): ${e.message}")
            password?.fill(0)
            return PdfiumOpenResult.Failure(PdfiumError.FILE_UNAVAILABLE)
        } catch (e: Exception) {
            log("openFileDescriptor failed: ${e.javaClass.simpleName}: ${e.message}")
            password?.fill(0)
            return PdfiumOpenResult.Failure(PdfiumError.FILE_UNAVAILABLE)
        } ?: run {
            password?.fill(0)
            return PdfiumOpenResult.Failure(PdfiumError.FILE_UNAVAILABLE)
        }
        return PdfiumDocumentSession.open(pfd, password)
    }

    private fun passwordBytes(): ByteArray? =
        passwordField.text.toString().takeIf { it.isNotEmpty() }
            ?.toByteArray(Charsets.UTF_8)

    private fun openPickedOnce() {
        val before = PdfiumTestFixtures.resourceSnapshot()
        when (val r = openPicked(passwordBytes())) {
            is PdfiumOpenResult.Success -> {
                log("open OK pageCount=${r.session.pageCount}")
                r.session.close()
                r.session.close()
                log("closed twice OK isClosed=${r.session.isClosed}")
            }
            is PdfiumOpenResult.Failure -> log("open FAILED error=${r.error}")
        }
        logResources("openOnce", before)
    }

    private fun cycles200() {
        val usePicked = pickedUri != null
        val generated = if (usePicked) null else PdfiumTestFixtures.writeTempPdf(
            cacheDir, "cycles.pdf", PdfiumTestFixtures.minimalPdf(3)
        )
        // warm-up
        openOnceForCycles(usePicked, generated)
        val before = PdfiumTestFixtures.resourceSnapshot()
        var ok = 0
        var failed = 0
        val start = System.currentTimeMillis()
        repeat(200) {
            if (openOnceForCycles(usePicked, generated)) ok++ else failed++
        }
        val elapsed = System.currentTimeMillis() - start
        log("200 cycles source=${if (usePicked) "SAF picked" else "generated"} ok=$ok failed=$failed elapsedMs=$elapsed")
        logResources("cycles200", before)
    }

    private fun openOnceForCycles(usePicked: Boolean, generated: File?): Boolean {
        val result = if (usePicked) {
            openPicked(passwordBytes())
        } else {
            PdfiumTestFixtures.open(generated!!)
        }
        return when (result) {
            is PdfiumOpenResult.Success -> {
                result.session.close()
                result.session.close()
                true
            }
            is PdfiumOpenResult.Failure -> false
        }
    }

    private fun selfTests() {
        val before = PdfiumTestFixtures.resourceSnapshot()
        val valid = PdfiumTestFixtures.minimalPdf(2)
        val cases = linkedMapOf(
            "valid" to valid,
            "notPdf" to "hello world not a pdf".toByteArray(),
            "headerGarbage" to ("%PDF-1.4\n" + "x".repeat(500)).toByteArray(),
            "truncatedMid" to valid.copyOf(valid.size / 2),
            "truncatedEnd" to valid.copyOf(valid.size - 20),
            "empty" to ByteArray(0)
        )
        for ((name, bytes) in cases) {
            val file = PdfiumTestFixtures.writeTempPdf(cacheDir, "self-$name.pdf", bytes)
            when (val r = PdfiumTestFixtures.open(file)) {
                is PdfiumOpenResult.Success -> {
                    log("case $name: OPEN pageCount=${r.session.pageCount}")
                    r.session.close(); r.session.close()
                }
                is PdfiumOpenResult.Failure -> log("case $name: error=${r.error}")
            }
            file.delete()
        }
        // encrypted fixture
        val encFile = PdfiumTestFixtures.writeTempPdf(
            cacheDir, "self-encrypted.pdf", PdfiumTestFixtures.encryptedPdfBytes()
        )
        fun encAttempt(label: String, pw: String?) {
            val attempt = pw?.toByteArray(Charsets.US_ASCII)
            when (val r = PdfiumTestFixtures.open(encFile, attempt)) {
                is PdfiumOpenResult.Success -> {
                    log("encrypted $label: OPEN pageCount=${r.session.pageCount}")
                    r.session.close()
                }
                is PdfiumOpenResult.Failure -> log("encrypted $label: error=${r.error}")
            }
            log("encrypted $label: passwordArrayZeroed=${attempt?.all { it == 0.toByte() }}")
        }
        encAttempt("noPassword", null)
        encAttempt("wrong", "wrong-password")
        encAttempt("user", PdfiumTestFixtures.ENCRYPTED_USER_PASSWORD)
        encAttempt("owner", PdfiumTestFixtures.ENCRYPTED_OWNER_PASSWORD)
        var wrongFailures = 0
        repeat(50) {
            val attempt = "wrong-$it".toByteArray(Charsets.US_ASCII)
            val r = PdfiumTestFixtures.open(encFile, attempt)
            if (r is PdfiumOpenResult.Failure &&
                r.error == PdfiumError.PASSWORD_REQUIRED_OR_INVALID &&
                attempt.all { b -> b == 0.toByte() }
            ) wrongFailures++
        }
        log("encrypted 50 wrong attempts classified+zeroed: $wrongFailures/50")
        encFile.delete()

        // overlapping sessions
        val f1 = PdfiumTestFixtures.writeTempPdf(cacheDir, "overlap1.pdf", PdfiumTestFixtures.minimalPdf(1))
        val f2 = PdfiumTestFixtures.writeTempPdf(cacheDir, "overlap2.pdf", PdfiumTestFixtures.minimalPdf(2))
        val s1 = PdfiumTestFixtures.open(f1)
        val s2 = PdfiumTestFixtures.open(f2)
        log(
            "overlap s1=${describe(s1)} s2=${describe(s2)}"
        )
        if (s1 is PdfiumOpenResult.Success) s1.session.close()
        if (s2 is PdfiumOpenResult.Success) s2.session.close()
        f1.delete(); f2.delete()

        // non-seekable pipe
        try {
            val pipe = ParcelFileDescriptor.createPipe()
            val writer = thread {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use {
                        it.write(valid)
                    }
                } catch (_: Exception) {
                }
            }
            when (val r = PdfiumDocumentSession.open(pipe[0])) {
                is PdfiumOpenResult.Success -> {
                    log("pipe: OPEN pageCount=${r.session.pageCount}")
                    r.session.close()
                }
                is PdfiumOpenResult.Failure ->
                    log("pipe: error=${r.error} (documented: size check precedes seek check)")
            }
            writer.join(3000)
        } catch (e: Exception) {
            log("pipe: exception ${e.javaClass.simpleName}: ${e.message}")
        }
        logResources("selfTests", before)
    }

    private fun describe(r: PdfiumOpenResult): String = when (r) {
        is PdfiumOpenResult.Success -> "OPEN(${r.session.pageCount})"
        is PdfiumOpenResult.Failure -> "ERR(${r.error})"
    }

    private fun largeFile() {
        val dir = File(filesDir, "spike-test").apply { mkdirs() }
        val file = File(dir, "large.pdf")
        if (!file.exists() || file.length() <= 100L * 1024 * 1024) {
            log("generating >100MB pdf (streaming)...")
            val size = PdfiumTestFixtures.writeLargePdfStreaming(file, 101L * 1024 * 1024)
            log("generated size=$size")
        } else {
            log("large file exists size=${file.length()}")
        }
        val cacheBefore = PdfiumTestFixtures.directorySnapshot(cacheDir)
        val before = PdfiumTestFixtures.resourceSnapshot()
        val start = System.currentTimeMillis()
        when (val r = PdfiumTestFixtures.open(file)) {
            is PdfiumOpenResult.Success -> {
                val during = PdfiumTestFixtures.resourceSnapshot()
                log(
                    "large OPEN pageCount=${r.session.pageCount} " +
                        "elapsedMs=${System.currentTimeMillis() - start} " +
                        "nativeDeltaDuring=${during.nativeHeapBytes - before.nativeHeapBytes} " +
                        "pssDeltaKbDuring=${during.pssKb - before.pssKb}"
                )
                r.session.close(); r.session.close()
            }
            is PdfiumOpenResult.Failure -> log("large FAILED error=${r.error}")
        }
        val cacheAfter = PdfiumTestFixtures.directorySnapshot(cacheDir)
        log("cache unchanged (no copy): ${cacheBefore == cacheAfter}")
        logResources("largeFile", before)
    }

    private fun revokeAndOpen() {
        val uri = pickedUri
        if (uri == null) {
            log("no picked uri to revoke")
            return
        }
        try {
            contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            log("persistable permission released")
        } catch (e: SecurityException) {
            log("release failed: ${e.message}")
        }
        when (val r = openPicked(passwordBytes())) {
            is PdfiumOpenResult.Success -> {
                log("open after revoke: OPEN pageCount=${r.session.pageCount} (grant may persist this session)")
                r.session.close()
            }
            is PdfiumOpenResult.Failure ->
                log("open after revoke: error=${r.error} (expected classified failure)")
        }
    }

    private fun stress2c() {
        // Identical scenarios to PdfiumConcurrencyStressTest (androidTest),
        // shared through PdfiumStressRunner. Each line is PASS/FAIL with
        // measurements; the final line is the verdict to report back.
        runBlocking {
            PdfiumStressRunner.runAll(cacheDir) { line -> log(line) }
        }
    }

    private fun logResources(label: String, before: PdfiumTestFixtures.ResourceSnapshot) {
        val after = PdfiumTestFixtures.resourceSnapshot()
        PdfiumTestFixtures.logResources(label, before, after)
        log(
            "$label delta fd=${after.fdCount - before.fdCount} " +
                "nativeHeapBytes=${after.nativeHeapBytes - before.nativeHeapBytes} " +
                "pssKb=${after.pssKb - before.pssKb} " +
                "(fd=${after.fdCount} native=${after.nativeHeapBytes} pssKb=${after.pssKb})"
        )
    }

    private fun runAsync(block: () -> Unit) {
        thread {
            try {
                block()
            } catch (e: Exception) {
                log("EXCEPTION ${e.javaClass.simpleName}: ${e.message}")
                Log.e(PdfiumTestFixtures.LOG_TAG, "harness exception", e)
            }
        }
    }

    private fun log(message: String) {
        Log.i(PdfiumTestFixtures.LOG_TAG, message)
        runOnUiThread { output.append(message + "\n") }
    }

    companion object {
        private const val REQUEST_PICK = 1001
        private const val KEY_URI = "picked_uri"
    }
}
