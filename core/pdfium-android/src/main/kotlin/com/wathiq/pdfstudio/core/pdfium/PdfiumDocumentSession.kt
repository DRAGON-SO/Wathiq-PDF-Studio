package com.wathiq.pdfstudio.core.pdfium

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking

sealed interface PdfiumOpenResult {
    data class Success(val session: PdfiumDocumentSession) : PdfiumOpenResult
    data class Failure(
        val error: PdfiumError,
        /** Simple class name of the underlying cause, for diagnostics only.
         *  Never carries a message, URI, or password. */
        val causeClass: String? = null
    ) : PdfiumOpenResult
}

/**
 * One open PDFium document backed by a seekable SAF descriptor.
 *
 * Since batch 2B this is only a logical handle: every PDFium operation is
 * serialized through the process-wide [PdfiumActor] on its single thread.
 * This class holds no native token and never calls JNI directly.
 *
 * Ownership: [open]/[openAsync] take ownership of the passed
 * [ParcelFileDescriptor] in all outcomes. The file is read in place with
 * pread64 and is never copied whole into memory or cache. [close] is
 * idempotent and waits until the actor has released native resources and
 * then the descriptor. The password array is wiped after the attempt and
 * is never stored or converted to String.
 */
class PdfiumDocumentSession private constructor(
    private val actorSession: PdfiumActorSession
) : Closeable {

    internal val actorSessionId: PdfiumSessionId get() = actorSession.id

    val pageCount: Int get() = actorSession.pageCount

    private val closed = AtomicBoolean(false)

    /**
     * True once close has been accepted (the flag flips before native
     * release completes) and reads reject from that moment. It means
     * "close requested/accepted", not "resources already released";
     * [closeAndAwait] returning is the release-completion signal.
     * Verified in batch 2C semantics tests.
     */
    val isClosed: Boolean get() = closed.get()

    /** Re-reads the page count through the actor; rejects after close. */
    suspend fun pageCount(): Int {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.pageCount()
    }

    /** Page size in PDF points through the actor; rejects after close. */
    suspend fun pageSize(pageIndex: Int): PdfiumPageSize {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.pageSize(pageIndex)
    }

    /**
     * Renders one page to packed ARGB pixels at exactly
     * [widthPx] x [heightPx] through the actor; rejects after close.
     */
    suspend fun renderPage(
        pageIndex: Int,
        widthPx: Int,
        heightPx: Int
    ): PdfiumRenderedPage {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.renderPage(pageIndex, widthPx, heightPx)
    }

    /**
     * Searches [pageIndex] for [query] through the actor FIFO queue;
     * rejects after close. Cancellable before and while waiting: a
     * cancelled search never reaches native code if it has not started,
     * and a result produced after cancellation is discarded (the native
     * call itself cannot be interrupted once running). An empty,
     * over-long (over 1024 chars) or NUL-containing query rejects
     * with [PdfiumError.INVALID_HANDLE].
     */
    suspend fun searchPage(pageIndex: Int, query: String): PdfiumSearchPageResult {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.searchPage(pageIndex, query)
    }

    /**
     * Exports a NEW PDF to [destination] with [annotations] embedded
     * as real vector annotations (/Ink with appearance stream,
     * /Square, /Highlight), through the actor FIFO queue. The source
     * file is never written and this session does not keep the
     * annotations afterwards, so repeated exports do not duplicate
     * them. An empty list exports a plain re-saved copy.
     *
     * Ownership of [destination] transfers in all outcomes: it is
     * closed before this returns or throws, and its previous contents
     * are replaced (truncated) once the annotations are ready to
     * save. It must be a writable regular file (e.g. from
     * `ContentResolver.openFileDescriptor(uri, "wt")` on a newly
     * created document) and must not be the source file itself; that
     * is rejected. On failure the destination may be empty or
     * partially written and the caller should delete it. Cancellation
     * while queued skips the export; once the native save is running
     * it cannot be interrupted and may still complete the file.
     *
     * Limits: coordinates are PDF points (bottom-left origin);
     * caps are 10,000 annotations / 1,000,000 ink points per export.
     * All three kinds carry a generated appearance stream, so they
     * display even in viewers that never generate appearances.
     * Encrypted
     * documents keep their security in the copy (no
     * FPDF_REMOVE_SECURITY); signed documents will have invalid
     * signatures in the copy, as with any re-save. Rejects after
     * close with [PdfiumError.INVALID_HANDLE] (destination still
     * closed).
     */
    suspend fun exportAnnotatedCopy(
        destination: ParcelFileDescriptor,
        annotations: List<PdfiumVectorAnnotation>
    ): PdfiumExportResult {
        if (closed.get()) {
            runCatching { destination.close() }
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return actorSession.exportAnnotatedCopy(
            DescriptorResource(destination), annotations
        )
    }

    /**
     * Lists the image XObjects on [pageIndex] through the actor FIFO
     * queue; rejects after close and for a page outside the document.
     * [PdfiumPageImageInfo.objectIndex] values are valid only while
     * this session's document is unmodified.
     */
    suspend fun pageImages(pageIndex: Int): List<PdfiumPageImageInfo> {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.pageImages(pageIndex)
    }

    /**
     * Decodes the image at [objectIndex] on [pageIndex] to packed
     * ARGB pixels through the actor; rejects after close.
     */
    suspend fun imagePixels(
        pageIndex: Int,
        objectIndex: Int
    ): PdfiumImagePixels {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.imagePixels(pageIndex, objectIndex)
    }

    /**
     * Returns the raw encoded stream bytes of the image at
     * [objectIndex] on [pageIndex] (e.g. the original JPEG for a DCT
     * image) through the actor; rejects after close.
     */
    suspend fun imageRawData(pageIndex: Int, objectIndex: Int): ByteArray {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.imageRawData(pageIndex, objectIndex)
    }

    /**
     * Replaces the image at [objectIndex] on [pageIndex] with
     * [jpeg]. This modifies only this session's in-memory document:
     * the source file is never written, and the change is lost when
     * the session closes unless persisted with [saveCopy]. Use a
     * dedicated session for editing — never a session other readers
     * are rendering/searching from — so nobody observes a
     * half-edited document. Returns false when the object is not a
     * replaceable image. Rejects after close; cancellation while
     * queued skips the replacement, but cancellation while it runs
     * cannot undo it.
     */
    suspend fun replaceImageWithJpeg(
        pageIndex: Int,
        objectIndex: Int,
        jpeg: ByteArray
    ): Boolean {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.replaceImageWithJpeg(pageIndex, objectIndex, jpeg)
    }

    /**
     * Extracts every text character of [pageIndex] with its bounding
     * box (PDF points, bottom-left origin) through the actor;
     * rejects after close.
     */
    suspend fun extractTextChars(pageIndex: Int): List<PdfiumTextChar> {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.extractTextChars(pageIndex)
    }

    /**
     * Saves a copy of this session's live document — including any
     * in-memory [replaceImageWithJpeg] edits — to [destination]
     * through the actor FIFO queue. Encryption is preserved (no
     * security removal); existing signatures are invalidated, as
     * with any re-save.
     *
     * Ownership of [destination] transfers in all outcomes: it is
     * closed before this returns or throws (also when this session
     * is already closed), its previous contents are replaced once
     * saving starts, and it must be a writable regular file that is
     * not the source file itself. On failure it may be empty or
     * partially written and the caller should delete it.
     * Cancellation while queued skips the save; once the native
     * save runs it cannot be interrupted and may still complete the
     * file. Returns bytes written.
     */
    suspend fun saveCopy(destination: ParcelFileDescriptor): Long {
        if (closed.get()) {
            runCatching { destination.close() }
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        return actorSession.saveCopy(DescriptorResource(destination))
    }

    /**
     * Adds [items] as a real text layer to this session's in-memory
     * document only, embedding the TrueType font in [fontBytes] as
     * a CID font: the source file is never written, and the change
     * is lost when the session closes unless persisted with
     * [saveCopy]. Use a dedicated session for editing — never a
     * session other readers are rendering/searching from. An item
     * with `argb = 0` becomes invisible searchable text (render
     * mode 3); a non-zero `coverArgb` first paints a filled
     * rectangle over the item's box. Returns the number of items
     * added (`items.size`, or 0 for an empty list); on failure
     * every object this call inserted is rolled back. Text is
     * inserted exactly as given with no bidi reordering — pass
     * Arabic lines in visual order so they extract/search in
     * logical order (see [PdfiumTextLayerItem]). Rejects after
     * close; cancellation while queued skips the insertion, but
     * cancellation while it runs cannot undo it.
     */
    suspend fun addTextLayer(
        items: List<PdfiumTextLayerItem>,
        fontBytes: ByteArray
    ): Int {
        if (closed.get()) throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        return actorSession.addTextLayer(items, fontBytes)
    }

    suspend fun closeAndAwait() {
        if (!closed.compareAndSet(false, true)) {
            // Join the already-requested release instead of releasing twice.
            actorSession.closeAndAwait()
            return
        }
        actorSession.closeAndAwait()
    }

    override fun close() {
        // Blocking facade for existing callers/tests: release still happens
        // on the actor thread, and close returns only after it completes.
        // Never call from the actor thread (would deadlock waiting for
        // itself) or the UI thread (waits behind queued FIFO work);
        // suspend callers must use closeAndAwait().
        check(Thread.currentThread().name != "wathiq-pdfium-actor") {
            "PdfiumDocumentSession.close() must not run on the actor thread"
        }
        runBlocking { closeAndAwait() }
    }

    companion object {
        /**
         * Blocking facade for existing callers/tests. Same deadlock/UI
         * restrictions as [close]; suspend callers must use [openAsync].
         * Password/descriptor ownership transfers as documented above.
         */
        fun open(
            descriptor: ParcelFileDescriptor,
            password: ByteArray? = null
        ): PdfiumOpenResult {
            check(Thread.currentThread().name != "wathiq-pdfium-actor") {
                "PdfiumDocumentSession.open() must not run on the actor thread"
            }
            return runBlocking { openAsync(descriptor, password) }
        }

        suspend fun openAsync(
            descriptor: ParcelFileDescriptor,
            password: ByteArray? = null
        ): PdfiumOpenResult {
            // No finally-wipe here: if this coroutine is cancelled while
            // the actor is inside JNI, wiping from the caller would race
            // the native password read. PdfiumActor owns the array from
            // submission and wipes it after the attempt truly finishes,
            // including cancellation and failure paths.
            return try {
                val session = PdfiumRuntime.actor.open(
                    DescriptorResource(descriptor),
                    password
                )
                PdfiumOpenResult.Success(PdfiumDocumentSession(session))
            } catch (e: PdfiumActorException) {
                PdfiumOpenResult.Failure(e.error, e.cause?.javaClass?.simpleName)
            }
        }

        /**
         * Creates a NEW PDF from JPEG [pages] (scanner output), one
         * page per image in order, through the actor FIFO queue.
         * Session-less: no document needs to be open, and no session
         * is created. Each JPEG is embedded exactly as given as a
         * DCTDecode stream — never decoded, re-encoded or
         * recompressed — so quality is the caller's; page size and
         * placement follow [pageSizeMode] (A4 fit by default, or
         * original points). Declared pixel dimensions are verified
         * against each JPEG header; a mismatch, a corrupt JPEG or
         * exceeding the caps (1,000 pages, 64 MiB per JPEG, 256 MiB
         * total, 50,000 px per side, 100 Mpx per page; original
         * points also at most 14,400 pt per side) rejects the call.
         *
         * Ownership of [destination] transfers in all outcomes: it
         * is closed before this returns or throws, and its previous
         * contents are replaced (truncated) only once the document
         * is ready to save. It must be a writable regular file
         * (e.g. from `ContentResolver.openFileDescriptor(uri, "wt")`
         * on a newly created document). On failure/cancellation it
         * may be empty or partially written and the caller should
         * delete it — the same contract as
         * [PdfiumPageOperations.buildDocument]. [onProgress] runs
         * on the actor thread after each page with (done, total) —
         * keep it cheap and thread-safe; returning false aborts.
         * Cancelling the calling coroutine aborts at the next page
         * boundary before saving. The pages' JPEG bytes are copied
         * on submission.
         */
        suspend fun createPdfFromJpegs(
            pages: List<PdfiumJpegPage>,
            destination: ParcelFileDescriptor,
            pageSizeMode: PdfiumJpegPageSizeMode =
                PdfiumJpegPageSizeMode.A4_FIT,
            onProgress: (done: Int, total: Int) -> Boolean = { _, _ -> true }
        ): PdfiumBuildResult = PdfiumRuntime.actor.createPdfFromJpegs(
            pages,
            pageSizeMode,
            DescriptorResource(destination),
            onProgress
        )
    }

    private class DescriptorResource(
        private val descriptor: ParcelFileDescriptor
    ) : PdfiumDescriptorResource {
        override val fd: Int get() = descriptor.fd
        override val fileSize: Long get() = descriptor.statSize

        override fun isSeekable(): Boolean =
            try {
                Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_CUR)
                true
            } catch (e: ErrnoException) {
                e.errno != OsConstants.ESPIPE
            }

        override fun close() = descriptor.close()
    }
}


/**
 * Page-management builds (merge / split / extract / reorder / delete /
 * rotate) over open sessions. Pages are imported with PDFium's
 * FPDF_ImportPagesByIndex into a brand-new document and saved to the
 * destination: real page import, never re-rendering, so text, links
 * and quality are preserved and sources are never modified. Deleting
 * or reordering is expressed by the plan itself (the output contains
 * exactly the planned pages in plan order); rotation deltas are added
 * to each page's existing rotation in the output only.
 *
 * Ownership of [destination] transfers in all outcomes (closed by the
 * actor after the build finishes or aborts; on cancellation the
 * caller may resume while native work is still winding down, so it
 * must not delete/reuse the file until the build job has fully
 * joined). Previous contents are replaced only once saving starts.
 * The output is a new, unencrypted document: source encryption,
 * signatures, bookmarks/outline and form fields do not carry over.
 * It
 * must be a writable regular file and must not be any source file
 * (rejected natively). On failure/cancellation it may be empty or
 * partial; the caller deletes it. [onProgress] runs on the actor
 * thread after each imported run — keep it cheap and thread-safe.
 * Cancelling the calling coroutine aborts at the next run boundary
 * before saving.
 */
object PdfiumPageOperations {
    suspend fun buildDocument(
        sources: List<Pair<PdfiumDocumentSession, List<PdfiumPagePlanItem>>>,
        destination: ParcelFileDescriptor,
        onProgress: (done: Int, total: Int) -> Boolean = { _, _ -> true }
    ): PdfiumBuildResult {
        if (sources.any { it.first.isClosed }) {
            runCatching { destination.close() }
            throw PdfiumActorException(PdfiumError.INVALID_HANDLE)
        }
        // DescriptorResource is private to the session file; reuse the
        // same wrapping via a local resource with identical semantics.
        return PdfiumRuntime.actor.buildDocument(
            sources.map { (session, items) -> session.actorSessionId to items },
            BuildDescriptorResource(destination),
            onProgress
        )
    }

    private class BuildDescriptorResource(
        private val descriptor: ParcelFileDescriptor
    ) : PdfiumDescriptorResource {
        override val fd: Int get() = descriptor.fd
        override val fileSize: Long get() = descriptor.statSize
        override fun isSeekable(): Boolean =
            try {
                Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_CUR)
                true
            } catch (e: ErrnoException) {
                e.errno != OsConstants.ESPIPE
            }
        override fun close() = descriptor.close()
    }
}
