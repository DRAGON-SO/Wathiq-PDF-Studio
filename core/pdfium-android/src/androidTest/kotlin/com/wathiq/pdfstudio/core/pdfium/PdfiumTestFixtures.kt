package com.wathiq.pdfstudio.core.pdfium

import android.os.Debug
import android.system.ErrnoException
import android.system.Os
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Shared fixtures for the Phase 4 PDFium device tests: generated PDFs,
 * the encrypted fixture, and resource measurements (open fds, native heap,
 * PSS) logged under one tag so a device run can be read from logcat.
 */
internal object PdfiumTestFixtures {

    const val LOG_TAG = "WathiqPdfiumSpikeTest"

    // User/owner passwords of [encryptedPdfBytes]. Test-only credentials for
    // a generated fixture; never a real document password.
    const val ENCRYPTED_USER_PASSWORD = "wathiq-test-123"
    const val ENCRYPTED_OWNER_PASSWORD = "wathiq-owner-456"

    fun open(file: File, password: ByteArray? = null): PdfiumOpenResult =
        PdfiumDocumentSession.open(
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
            password
        )

    fun writeTempPdf(cacheDir: File, name: String, bytes: ByteArray): File {
        val file = File(cacheDir, name)
        file.writeBytes(bytes)
        return file
    }

    /** Minimal valid PDF with [pageCount] blank pages, built in memory. */
    fun minimalPdf(pageCount: Int = 1): ByteArray {
        require(pageCount >= 1)
        val objects = mutableListOf<String>()
        objects += "<< /Type /Catalog /Pages 2 0 R >>"
        val kids = (0 until pageCount).joinToString(" ") { "${3 + it} 0 R" }
        objects += "<< /Type /Pages /Kids [$kids] /Count $pageCount >>"
        repeat(pageCount) {
            objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] >>"
        }
        val builder = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        objects.forEachIndexed { index, body ->
            offsets += builder.length
            builder.append("${index + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = builder.length
        builder.append("xref\n0 ${objects.size + 1}\n")
        builder.append("0000000000 65535 f \n")
        offsets.forEach { builder.append("%010d 00000 n \n".format(it)) }
        builder.append(
            "trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n" +
                "startxref\n$xref\n%%EOF\n"
        )
        return builder.toString().toByteArray(Charsets.US_ASCII)
    }

    /**
     * Password-encrypted one-page PDF (Standard security handler V2/R3,
     * RC4-128, encrypted content stream and /Title string).
     *
     * Generated on the host with a hand-written ISO 32000 algorithm 2.A-2.E
     * generator (no binary fixture committed) and verified there with
     * poppler: `pdfinfo -upw <user>` opens it and shows the decrypted
     * title, while no/wrong password fails. Embedded as small base64
     * (992 bytes decoded) so the device test needs no generator of its own.
     */
    fun encryptedPdfBytes(): ByteArray = Base64.decode(ENCRYPTED_PDF_BASE64, Base64.DEFAULT)

    private const val ENCRYPTED_PDF_BASE64 =
        "JVBERi0xLjQKJeLjz9MKMSAwIG9iago8PCAvVHlwZSAvQ2F0YWxvZyAvUGFnZXMgMiAwIFIgPj4K" +
            "ZW5kb2JqCjIgMCBvYmoKPDwgL1R5cGUgL1BhZ2VzIC9LaWRzIFszIDAgUl0gL0NvdW50IDEgPj4K" +
            "ZW5kb2JqCjMgMCBvYmoKPDwgL1R5cGUgL1BhZ2UgL1BhcmVudCAyIDAgUiAvTWVkaWFCb3ggWzAg" +
            "MCA1OTUgODQyXSAvQ29udGVudHMgNCAwIFIgL1Jlc291cmNlcyA8PCAvRm9udCA8PCAvRjEgPDwg" +
            "L1R5cGUgL0ZvbnQgL1N1YnR5cGUgL1R5cGUxIC9CYXNlRm9udCAvSGVsdmV0aWNhID4+ID4+ID4+" +
            "ID4+CmVuZG9iago0IDAgb2JqCjw8IC9MZW5ndGggNTUgPj4Kc3RyZWFtCgpM0xiDUS7g/Klb7t2+" +
            "oF/pOyrfZzr563pf+QgycHHXu9uxp3cIJNCcDCgN6qBbyfEzn0B44OIKZW5kc3RyZWFtCmVuZG9i" +
            "ago1IDAgb2JqCjw8IC9UaXRsZSA8NGFkY2QxNTMzMzE2NGU3OGIzOGIwNzQxYzZjM2ZkYzZjZjY5" +
            "ZDg3YTQyYzMyNTA4PiA+PgplbmRvYmoKNiAwIG9iago8PCAvRmlsdGVyIC9TdGFuZGFyZCAvViAy" +
            "IC9SIDMgL0xlbmd0aCAxMjggL1AgLTQgL08gPDRiMzViODc3ZDQxN2U5ZGM3MGNmNGMzYzJjNGMy" +
            "ZTQ2ZTY4NzhkNDg4Mzc0YTEwOWY2MTk2MDc5ODI3NWYwZDY+IC9VIDw1YWJhN2M0NWM0ZTczNzhi" +
            "N2VkZWNiOWExZjYwZmU2YzI4YmY0ZTVlNGU3NThhNDE2NDAwNGU1NmZmZmEwMTA4PiA+PgplbmRv" +
            "YmoKeHJlZgowIDcKMDAwMDAwMDAwMCA2NTUzNSBmIAowMDAwMDAwMDE1IDAwMDAwIG4gCjAwMDAw" +
            "MDAwNjQgMDAwMDAgbiAKMDAwMDAwMDEyMSAwMDAwMCBuIAowMDAwMDAwMjk2IDAwMDAwIG4gCjAw" +
            "MDAwMDA0MDEgMDAwMDAgbiAKMDAwMDAwMDQ4MCAwMDAwMCBuIAp0cmFpbGVyCjw8IC9TaXplIDcg" +
            "L1Jvb3QgMSAwIFIgL0luZm8gNSAwIFIgL0VuY3J5cHQgNiAwIFIgL0lEIFs8MzQ1NWFiZDU0NmIz" +
            "ZTdmMzUxZGE5NjYwYzIxOGNmZjk+PDM0NTVhYmQ1NDZiM2U3ZjM1MWRhOTY2MGMyMThjZmY5Pl0g" +
            "Pj4Kc3RhcnR4cmVmCjY4NwolJUVPRgo="

    /**
     * Streams a valid one-page PDF larger than [payloadBytes] to [file]
     * without ever holding it in memory: a large unreferenced stream object
     * is written in 64 KiB zero chunks, then a correct xref. Opening it must
     * therefore not need memory proportional to its size, and must not copy
     * it anywhere. Returns the total file size.
     */
    fun writeLargePdfStreaming(file: File, payloadBytes: Long): Long {
        val counting = CountingOutputStream(
            BufferedOutputStream(FileOutputStream(file), 64 * 1024)
        )
        counting.use { out ->
            val offsets = mutableListOf<Long>()
            fun writeAscii(text: String) = out.write(text.toByteArray(Charsets.US_ASCII))
            fun beginObject(number: Int) {
                offsets += out.count
                writeAscii("$number 0 obj\n")
            }

            writeAscii("%PDF-1.4\n")
            beginObject(1)
            writeAscii("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            beginObject(2)
            writeAscii("<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
            beginObject(3)
            writeAscii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] >>\nendobj\n")
            beginObject(4)
            writeAscii("<< /Length $payloadBytes >>\nstream\n")
            val chunk = ByteArray(64 * 1024)
            var remaining = payloadBytes
            while (remaining > 0) {
                val n = minOf(remaining, chunk.size.toLong()).toInt()
                out.write(chunk, 0, n)
                remaining -= n
            }
            writeAscii("\nendstream\nendobj\n")

            val xref = out.count
            writeAscii("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
            offsets.forEach { writeAscii("%010d 00000 n \n".format(it)) }
            writeAscii(
                "trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\n" +
                    "startxref\n$xref\n%%EOF\n"
            )
        }
        return file.length()
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var count: Long = 0
            private set

        override fun write(b: Int) {
            delegate.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            count += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }

    /** Recursive relative-path -> size map of a directory, for copy checks. */
    fun directorySnapshot(dir: File): Map<String, Long> =
        if (!dir.exists()) {
            emptyMap()
        } else {
            dir.walkTopDown()
                .filter { it.isFile }
                .associate { it.relativeTo(dir).path to it.length() }
        }

    data class ResourceSnapshot(
        val fdCount: Int,
        val nativeHeapBytes: Long,
        val pssKb: Int
    )

    fun resourceSnapshot(): ResourceSnapshot {
        val memoryInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memoryInfo)
        return ResourceSnapshot(
            fdCount = File("/proc/self/fd").list()?.size ?: -1,
            nativeHeapBytes = Debug.getNativeHeapAllocatedSize(),
            pssKb = memoryInfo.totalPss
        )
    }


    /**
     * Identity of one open descriptor, for leak diagnosis. [label] is a
     * sanitised basename or subtype only — never a full path or URI — and
     * [dev]/[ino] come from stat() on the descriptor, so two snapshots can
     * be compared as multisets even though descriptor numbers are reused.
     */
    data class FdIdentity(
        val fd: Int,
        val category: String,
        val label: String,
        val dev: Long,
        val ino: Long
    ) {
        val key: String get() = "$category|$label|$dev|$ino"
        fun describe(): String =
            "$category:${label.ifEmpty { "-" }} fd=$fd dev=$dev ino=$ino"
    }

    data class FdIdentitySnapshot(
        val entries: List<FdIdentity>,
        val transientCount: Int,
        val errorCount: Int
    ) {
        fun categoryCounts(): String =
            entries.groupingBy { it.category }.eachCount()
                .entries.sortedBy { it.key }
                .joinToString(",") { "${it.key}=${it.value}" }
                .ifEmpty { "none" }
    }

    /**
     * Snapshot of every descriptor identity in this process. The
     * descriptor used to list /proc/self/fd itself (its readlink target is
     * the directory) is excluded so it never pollutes a diff. Descriptors
     * closed mid-enumeration are counted as transient, not failures.
     */
    fun fdIdentitySnapshot(): FdIdentitySnapshot {
        val names = File("/proc/self/fd").list() ?: return FdIdentitySnapshot(emptyList(), 0, 1)
        val entries = mutableListOf<FdIdentity>()
        var transient = 0
        var errors = 0
        for (name in names) {
            val fd = name.toIntOrNull() ?: continue
            val path = "/proc/self/fd/$fd"
            val target = try {
                Os.readlink(path)
            } catch (e: ErrnoException) {
                // ENOENT (2): closed between listing and readlink.
                if (e.errno == 2) transient++ else errors++
                continue
            }
            if (target == "/proc/self/fd") continue // the listing descriptor
            val stat = try {
                Os.stat(path)
            } catch (_: ErrnoException) {
                null
            }
            val (category, label) = classifyFdTarget(target)
            entries += FdIdentity(
                fd = fd,
                category = category,
                label = label,
                dev = stat?.st_dev ?: -1L,
                ino = stat?.st_ino ?: -1L
            )
        }
        return FdIdentitySnapshot(entries.sortedBy { it.fd }, transient, errors)
    }

    /** Category + safe label for a readlink target; no full paths escape. */
    private fun classifyFdTarget(target: String): Pair<String, String> {
        val deleted = target.endsWith(" (deleted)")
        val clean = if (deleted) target.removeSuffix(" (deleted)") else target
        val base = clean.substringAfterLast('/')
        val safeBase = if (base.matches(Regex("[A-Za-z0-9._+\\-]{1,80}"))) base else "redacted"
        val suffix = if (deleted) "(deleted)" else ""
        return when {
            clean.startsWith("socket:[") -> "socket" to ""
            clean.startsWith("pipe:[") -> "pipe" to ""
            clean.startsWith("anon_inode:[") ->
                "anon_inode" to clean.removePrefix("anon_inode:[").removeSuffix("]")
                    .takeIf { it.matches(Regex("[A-Za-z0-9._\\-]{1,40}")) }.orEmpty()
            clean == "/dev/binder" || clean == "/dev/hwbinder" ||
                clean == "/dev/vndbinder" -> "binder" to safeBase
            clean == "/dev/ashmem" || clean.startsWith("/memfd:") ||
                clean.startsWith("memfd:") -> "shared-memory" to safeBase
            base.startsWith("stress-") && base.endsWith(".pdf") ->
                "pdfium-test" to safeBase + suffix
            clean.startsWith("/system/") || clean.startsWith("/apex/") ||
                clean.startsWith("/vendor/") || clean.startsWith("/product/") ||
                base.endsWith(".so") || base.endsWith(".dex") ||
                base.endsWith(".oat") || base.endsWith(".odex") ||
                base.endsWith(".ttf") || base.endsWith(".apk") ||
                base.endsWith(".jar") -> "runtime-system" to safeBase + suffix
            clean.startsWith("/") -> "app-or-other-file" to safeBase + suffix
            else -> "unknown" to ""
        }
    }

    /**
     * Multiset diff of two identity snapshots: descriptors present after
     * but not before (new and still open) and vice versa. Matching is by
     * identity key, not descriptor number. Output is bounded; totals are
     * always exact even when the listing is truncated.
     */
    fun fdIdentityDiff(before: FdIdentitySnapshot, after: FdIdentitySnapshot): String {
        fun surplus(
            from: List<FdIdentity>,
            against: List<FdIdentity>
        ): List<FdIdentity> {
            val remaining = against.groupingBy { it.key }.eachCount().toMutableMap()
            val out = mutableListOf<FdIdentity>()
            for (entry in from) {
                val left = remaining[entry.key] ?: 0
                if (left > 0) remaining[entry.key] = left - 1 else out += entry
            }
            return out
        }
        fun describeAll(entries: List<FdIdentity>): String {
            if (entries.isEmpty()) return "none"
            val grouped = entries.groupBy { it.key }.values
                .sortedBy { it.first().describe() }
            val shown = grouped.take(24).joinToString(";") { group ->
                group.first().describe() + if (group.size > 1) " x${group.size}" else ""
            }
            val hidden = grouped.size - minOf(grouped.size, 24)
            return if (hidden > 0) "$shown;...+$hidden kinds" else shown
        }
        val added = surplus(after.entries, before.entries)
        val removed = surplus(before.entries, after.entries)
        return "added=${added.size} [${describeAll(added)}] " +
            "removed=${removed.size} [${describeAll(removed)}] " +
            "transientBefore=${before.transientCount} transientAfter=${after.transientCount} " +
            "errorsBefore=${before.errorCount} errorsAfter=${after.errorCount}"
    }

    fun logResources(label: String, snapshot: ResourceSnapshot) {
        Log.i(
            LOG_TAG,
            "$label fd=${snapshot.fdCount} " +
                "nativeHeapBytes=${snapshot.nativeHeapBytes} pssKb=${snapshot.pssKb}"
        )
    }

    fun logResources(label: String, before: ResourceSnapshot, after: ResourceSnapshot) {
        logResources("$label before", before)
        logResources("$label after", after)
        Log.i(
            LOG_TAG,
            "$label delta fd=${after.fdCount - before.fdCount} " +
                "nativeHeapBytes=${after.nativeHeapBytes - before.nativeHeapBytes} " +
                "pssKb=${after.pssKb - before.pssKb}"
        )
    }
}
