package com.wathiq.pdfstudio.core.storage.uri

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.wathiq.pdfstudio.core.common.model.DocumentUri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

fun Uri.toDocumentUri(): DocumentUri = DocumentUri(toString())

fun DocumentUri.toAndroidUri(): Uri = Uri.parse(value)

@Singleton
class SafeStorageManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun getDisplayName(uri: DocumentUri): String? =
        DocumentFile.fromSingleUri(context, uri.toAndroidUri())?.name

    fun getWorkTempDir(): File {
        val dir = File(context.cacheDir, "wathiq_work")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun clearWorkTempDir() {
        getWorkTempDir().listFiles()?.forEach { it.deleteRecursively() }
    }
}
