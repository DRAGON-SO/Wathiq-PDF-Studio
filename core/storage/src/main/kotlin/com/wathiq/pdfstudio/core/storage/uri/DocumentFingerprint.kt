package com.wathiq.pdfstudio.core.storage.uri

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import android.system.Os
import java.security.MessageDigest

/**
 * Computes a stable identity for a document so that per-document data (such
 * as bookmarks) follows the document itself rather than the [Uri] it was
 * opened through or the page that happens to be shown.
 *
 * The fingerprint is a SHA-256 over the file size plus up to three bounded
 * samples of the content: the start, the middle and the end of the file.
 * Each sample contributes its offset and length to the hash before its
 * bytes, so samples cannot be confused with one another or with a different
 * layout. A large file is never read in full: at most
 * `3 * SAMPLE_SIZE_BYTES` bytes are read, via positional
 * [Os.pread] reads on a [ParcelFileDescriptor] opened from the
 * [android.content.ContentResolver].
 *
 * For small files the samples overlap or touch; overlapping and adjacent
 * samples are merged into single ranges before reading, so a file of at
 * most `3 * SAMPLE_SIZE_BYTES` is hashed in full exactly once, and no byte
 * is ever read or hashed twice.
 *
 * If the size cannot be determined, the descriptor is not seekable, or any
 * sample cannot be read completely (for example the provider revoked
 * access, the file shrank while reading, or the source is a pipe), this
 * falls back to a domain-separated SHA-256 of the [Uri] string. [compute]
 * therefore never throws for I/O or permission problems and must never
 * block opening the document; the fallback is weaker, though: it ties the
 * identity to the [Uri] instead of the content, so the same document
 * reached through a different [Uri] gets a different fingerprint, and
 * changed content behind the same [Uri] keeps the old one.
 *
 * Limits of the content fingerprint: it is a sampling identity, not a
 * proof of integrity. Two different files with the same size whose sampled
 * ranges are byte-identical share a fingerprint, and an edit outside the
 * sampled ranges does not change it. Identical content reached through
 * different [Uri]s intentionally yields the same fingerprint. If the file
 * is modified concurrently while sampling, the result may mix old and new
 * bytes (or fall back if a sample can no longer be read in full).
 *
 * The [Uri] is never logged.
 */
object DocumentFingerprint {

    /** Bytes read from each of the start, middle and end of the file. */
    private const val SAMPLE_SIZE_BYTES: Long = 64L * 1024L

    /** Scratch buffer size for positional reads; does not affect the hash. */
    private const val READ_BUFFER_BYTES: Int = 16 * 1024

    private const val CONTENT_DOMAIN = "wathiq-document-fingerprint-v1"
    private const val URI_FALLBACK_DOMAIN = "wathiq-document-fingerprint-uri-fallback-v1"

    private const val HEX_DIGITS = "0123456789abcdef"

    /**
     * Returns the document fingerprint as 64 lowercase hex characters.
     *
     * This performs blocking I/O (opening a descriptor and reading the
     * samples), so call it from an I/O dispatcher, never from the main
     * thread.
     */
    fun compute(context: Context, uri: Uri): String =
        contentFingerprintOrNull(context, uri) ?: uriFallbackFingerprint(uri)

    /**
     * The content fingerprint, or `null` if the size, seeking or any sample
     * read fails for any reason. All resources are closed on every path.
     */
    private fun contentFingerprintOrNull(context: Context, uri: Uri): String? {
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return null
            // Positional pread on the descriptor itself: no stream or
            // channel wraps (and could double-close) the same fd number,
            // and the file position is never disturbed.
            descriptor.use { parcelFileDescriptor ->
                hashSamples(parcelFileDescriptor)
            }
        } catch (e: InterruptedIOException) {
            // A blocking read interrupted by coroutine cancellation clears
            // the thread's interrupt flag; restore it for the caller, then
            // still return the safe fallback instead of throwing.
            Thread.currentThread().interrupt()
            null
        } catch (e: Exception) {
            // IOException (unseekable, unreadable, shrank mid-read),
            // SecurityException (permission revoked), IllegalArgumentException
            // from the resolver, etc. Never propagate: opening the document
            // must not depend on fingerprinting it. The URI is not logged.
            null
        }
    }

    /**
     * Hashes the size and the sampled ranges of [descriptor], or returns
     * `null` if the size is unknown/empty or a range cannot be read in
     * full. A partially hashed digest is discarded, never returned.
     */
    private fun hashSamples(descriptor: ParcelFileDescriptor): String? {
        val sizeBytes = descriptor.statSize
        // Zero or negative means an empty file or a source whose size is
        // not known (e.g. a pipe); there is no content identity to derive.
        if (sizeBytes <= 0L) return null

        val ranges = sampleRanges(sizeBytes)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(CONTENT_DOMAIN.toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
        digest.updateLong(sizeBytes)
        digest.updateInt(ranges.size)

        val buffer = ByteBuffer.allocate(READ_BUFFER_BYTES)
        for (range in ranges) {
            digest.updateLong(range.offset)
            digest.updateLong(range.length)
            if (!hashRange(descriptor, range, buffer, digest)) return null
        }
        return digest.digest().toLowerHex()
    }

    /**
     * Reads exactly [range] from [descriptor] into [digest], tolerating short
     * positional reads. Returns `false` on end-of-file or a zero-length
     * read before the range is complete, so the caller falls back instead
     * of hashing a truncated sample. The digest result does not depend on
     * how the reads happen to be chunked.
     */
    private fun hashRange(
        descriptor: ParcelFileDescriptor,
        range: SampleRange,
        buffer: ByteBuffer,
        digest: MessageDigest
    ): Boolean {
        var position = range.offset
        var remaining = range.length
        while (remaining > 0L) {
            buffer.clear()
            if (remaining < buffer.capacity()) {
                buffer.limit(remaining.toInt())
            }
            val read = Os.pread(descriptor.fileDescriptor, buffer, position)
            if (read <= 0) return false
            buffer.flip()
            digest.update(buffer)
            position += read
            remaining -= read
        }
        return true
    }

    /**
     * The start/middle/end sample ranges for a file of [sizeBytes] (> 0),
     * with overlapping or adjacent ranges merged into one. Ranges are in
     * ascending offset order and never extend past the end of the file.
     */
    private fun sampleRanges(sizeBytes: Long): List<SampleRange> {
        if (sizeBytes <= SAMPLE_SIZE_BYTES) {
            return listOf(SampleRange(offset = 0L, length = sizeBytes))
        }
        // sizeBytes > SAMPLE_SIZE_BYTES, so every offset below is in
        // [0, sizeBytes - SAMPLE_SIZE_BYTES] and cannot overflow.
        val lastOffset = sizeBytes - SAMPLE_SIZE_BYTES
        val offsets = longArrayOf(0L, lastOffset / 2L, lastOffset)

        val merged = ArrayList<SampleRange>(offsets.size)
        for (offset in offsets) {
            val endExclusive = offset + SAMPLE_SIZE_BYTES
            val previous = merged.lastOrNull()
            if (previous != null && offset <= previous.endExclusive) {
                // Overlap or adjacency: extend the previous range instead
                // of reading and hashing the shared bytes twice.
                val mergedEnd = maxOf(previous.endExclusive, endExclusive)
                merged[merged.lastIndex] =
                    SampleRange(previous.offset, mergedEnd - previous.offset)
            } else {
                merged.add(SampleRange(offset, SAMPLE_SIZE_BYTES))
            }
        }
        return merged
    }

    /**
     * Domain-separated SHA-256 of the [Uri] string. SHA-256 is guaranteed
     * to be available on Android, so this does not throw in practice.
     */
    private fun uriFallbackFingerprint(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(URI_FALLBACK_DOMAIN.toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
        digest.update(uri.toString().toByteArray(Charsets.UTF_8))
        return digest.digest().toLowerHex()
    }

    /** A byte range to sample: [offset, offset + length) within the file. */
    private class SampleRange(val offset: Long, val length: Long) {
        val endExclusive: Long get() = offset + length
    }

    /** Feeds [value] into the digest as 8 big-endian bytes. */
    private fun MessageDigest.updateLong(value: Long) {
        val bytes = ByteArray(8)
        var remaining = value
        for (index in bytes.lastIndex downTo 0) {
            bytes[index] = (remaining and 0xFFL).toByte()
            remaining = remaining ushr 8
        }
        update(bytes)
    }

    /** Feeds [value] into the digest as 4 big-endian bytes. */
    private fun MessageDigest.updateInt(value: Int) {
        val bytes = ByteArray(4)
        var remaining = value
        for (index in bytes.lastIndex downTo 0) {
            bytes[index] = (remaining and 0xFF).toByte()
            remaining = remaining ushr 8
        }
        update(bytes)
    }

    /** Lowercase hex, two characters per byte. */
    private fun ByteArray.toLowerHex(): String {
        val result = StringBuilder(size * 2)
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            result.append(HEX_DIGITS[value ushr 4])
            result.append(HEX_DIGITS[value and 0x0F])
        }
        return result.toString()
    }
}
