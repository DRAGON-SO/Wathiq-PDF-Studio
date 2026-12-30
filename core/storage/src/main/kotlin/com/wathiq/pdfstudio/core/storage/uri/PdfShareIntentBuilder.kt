package com.wathiq.pdfstudio.core.storage.uri

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.wathiq.pdfstudio.core.common.model.ShareDocumentPayload

object PdfShareIntentBuilder {

    fun createShareChooserIntent(
        payload: ShareDocumentPayload,
        chooserTitle: String
    ): Intent? {
        val androidUri = runCatching { Uri.parse(payload.uri.value) }.getOrNull() ?: return null
        if (!androidUri.scheme.equals("content", ignoreCase = true)) {
            return null
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = payload.mimeType
            putExtra(Intent.EXTRA_STREAM, androidUri)
            putExtra(Intent.EXTRA_SUBJECT, payload.displayName)
            putExtra(Intent.EXTRA_TITLE, payload.displayName)
            clipData = ClipData.newRawUri(payload.displayName, androidUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
