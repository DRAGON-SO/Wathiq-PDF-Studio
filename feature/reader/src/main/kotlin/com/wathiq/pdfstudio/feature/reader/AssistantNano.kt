package com.wathiq.pdfstudio.feature.reader

import android.os.Build
import kotlinx.coroutines.CancellationException
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest

/**
 * Gemini Nano on-device via ML Kit GenAI Prompt API / AICore.
 *
 * Availability is device-specific (Salman's Xiaomi 17T Pro is on
 * Google's Gemini Nano 4 list, but RAM/OS/AICore state decide at
 * runtime) and Arabic is not a validated Prompt API language, so
 * this path is labelled experimental for Arabic, always checked with
 * checkStatus() first, and falls back to the labelled local
 * assistant — never silently to the cloud. Nothing leaves the device.
 */
internal enum class NanoStatus { AVAILABLE, DOWNLOADABLE, UNAVAILABLE }

internal object AssistantNano {

    suspend fun status(): NanoStatus {
        if (Build.VERSION.SDK_INT < 26) return NanoStatus.UNAVAILABLE
        return try {
            val model = Generation.getClient()
            try {
                when (model.checkStatus()) {
                    FeatureStatus.AVAILABLE -> NanoStatus.AVAILABLE
                    FeatureStatus.DOWNLOADABLE,
                    FeatureStatus.DOWNLOADING -> NanoStatus.DOWNLOADABLE
                    else -> NanoStatus.UNAVAILABLE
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

    /** Downloads the AICore-managed model; returns final status. */
    suspend fun download(): NanoStatus {
        if (Build.VERSION.SDK_INT < 26) return NanoStatus.UNAVAILABLE
        return try {
            val model = Generation.getClient()
            try {
                model.download().collect { }
                when (model.checkStatus()) {
                    FeatureStatus.AVAILABLE -> NanoStatus.AVAILABLE
                    FeatureStatus.DOWNLOADABLE,
                    FeatureStatus.DOWNLOADING -> NanoStatus.DOWNLOADABLE
                    else -> NanoStatus.UNAVAILABLE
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
        val model = Generation.getClient()
        return try {
            if (model.checkStatus() != FeatureStatus.AVAILABLE) {
                null
            } else {
                val request = generateContentRequest(TextPart(prompt)) {
                    temperature = 0.2f
                }
                model.generateContent(request)
                    .candidates.firstOrNull()?.text
                    ?.trim()?.ifBlank { null }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            try {
                model.close()
            } catch (e: Exception) {
                // Already closed.
            }
        }
    }
}
