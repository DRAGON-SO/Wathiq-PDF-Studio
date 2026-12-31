package com.wathiq.pdfstudio.feature.reader

import android.os.Build
import kotlinx.coroutines.CancellationException
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest

/**
 * Gemini Nano on-device via ML Kit GenAI Prompt API / AICore.
 *
 * Availability is device-specific and Arabic is not a validated
 * Prompt API language, so this path is labelled experimental for
 * Arabic, is never the default (local retrieval is, until the user
 * explicitly chooses Nano in settings and saves), is always
 * checked with checkStatus() first, and falls back to the labelled
 * local assistant — never silently to the cloud. Nothing leaves
 * the device. The model download is AICore-managed: the API
 * reports total/downloaded bytes once it starts, but exposes no
 * size before starting and no guaranteed cancel — cancelling
 * collection may not stop AICore's own download, and the UI says
 * so instead of promising a stop.
 */
internal enum class NanoStatus {
    AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE
}

/** Byte progress reported by AICore during the model download. */
internal data class NanoDownloadProgress(
    val downloadedBytes: Long,
    /** Null until AICore announces the total. */
    val totalBytes: Long?
)

internal object AssistantNano {

    private fun mapStatus(status: Int): NanoStatus = when (status) {
        FeatureStatus.AVAILABLE -> NanoStatus.AVAILABLE
        FeatureStatus.DOWNLOADABLE -> NanoStatus.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> NanoStatus.DOWNLOADING
        else -> NanoStatus.UNAVAILABLE
    }

    suspend fun status(): NanoStatus {
        if (Build.VERSION.SDK_INT < 26) return NanoStatus.UNAVAILABLE
        return try {
            val model = Generation.getClient()
            try {
                mapStatus(model.checkStatus())
            } finally {
                model.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NanoStatus.UNAVAILABLE
        }
    }

    /**
     * Downloads the AICore-managed model, reporting byte progress.
     * Returns the final status. Cancelling the calling coroutine
     * stops listening for progress; AICore may still finish its
     * own download in the background (no cancel API exists).
     */
    suspend fun download(
        onProgress: (NanoDownloadProgress) -> Unit = {}
    ): NanoStatus {
        if (Build.VERSION.SDK_INT < 26) return NanoStatus.UNAVAILABLE
        return try {
            val model = Generation.getClient()
            try {
                var totalBytes: Long? = null
                var failed = false
                model.download().collect { status ->
                    when (status) {
                        is DownloadStatus.DownloadStarted -> {
                            totalBytes = status.bytesToDownload
                                .takeIf { it > 0 }
                            onProgress(
                                NanoDownloadProgress(0L, totalBytes)
                            )
                        }
                        is DownloadStatus.DownloadProgress ->
                            onProgress(
                                NanoDownloadProgress(
                                    status.totalBytesDownloaded,
                                    totalBytes
                                )
                            )
                        is DownloadStatus.DownloadFailed ->
                            failed = true
                        is DownloadStatus.DownloadCompleted -> Unit
                    }
                }
                if (failed) {
                    mapStatus(model.checkStatus()).let {
                        if (it == NanoStatus.AVAILABLE) it
                        else NanoStatus.DOWNLOADABLE
                    }
                } else {
                    mapStatus(model.checkStatus())
                }
            } finally {
                model.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NanoStatus.UNAVAILABLE
        }
    }

    suspend fun generate(prompt: String): String? {
        if (Build.VERSION.SDK_INT < 26) return null
        // getClient() itself can throw on unsupported devices; it
        // must be inside the try like every other Nano call.
        var model: com.google.mlkit.genai.prompt.GenerativeModel? = null
        return try {
            model = Generation.getClient()
            val client = model
            if (client == null ||
                client.checkStatus() != FeatureStatus.AVAILABLE
            ) {
                null
            } else {
                val request = generateContentRequest(TextPart(prompt)) {
                    temperature = 0.2f
                }
                client.generateContent(request)
                    .candidates.firstOrNull()?.text
                    ?.trim()?.ifBlank { null }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            try {
                model?.close()
            } catch (e: Exception) {
                // Already closed.
            }
        }
    }
}
