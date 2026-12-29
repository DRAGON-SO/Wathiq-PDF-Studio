package com.wathiq.pdfstudio.feature.home

import com.wathiq.pdfstudio.core.common.model.ManagedDocument
import com.wathiq.pdfstudio.core.common.model.StorageError
import com.wathiq.pdfstudio.core.common.model.StorageErrorCode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun formatHomeMessage(message: HomeUiMessage, isArabic: Boolean): String = when (message) {
    is HomeUiMessage.Imported -> if (isArabic) {
        "تمت إضافة \"${message.displayName}\" إلى المكتبة"
    } else {
        "Added \"${message.displayName}\" to library"
    }
    is HomeUiMessage.FolderAuthorized -> if (isArabic) {
        "تمت إضافة المجلد \"${message.displayName}\" ومزامنة ${message.importedCount} ملف"
    } else {
        "Authorized \"${message.displayName}\" (${message.importedCount} PDFs synced)"
    }
    is HomeUiMessage.FolderRemoved -> if (isArabic) {
        if (message.removedLinkedDocuments) {
            "تمت إزالة المجلد \"${message.displayName}\" وفهارس ملفاته من المكتبة دون حذف الأصل"
        } else {
            "تمت إزالة المجلد \"${message.displayName}\" من قائمة المزامنة مع بقاء الملفات في المكتبة"
        }
    } else {
        if (message.removedLinkedDocuments) {
            "Removed folder \"${message.displayName}\" and its library entries (originals untouched)"
        } else {
            "Removed folder \"${message.displayName}\" from sync (entries kept in library)"
        }
    }
    is HomeUiMessage.Synced -> if (isArabic) {
        buildString {
            append("اكتملت المزامنة: ${message.availableCount} متاح")
            if (message.unavailableCount > 0) append("، ${message.unavailableCount} غير متاح")
            if (message.permissionRevokedCount > 0) append(" (${message.permissionRevokedCount} فقد الصلاحية)")
            if (message.transientErrorCount > 0) append("، ${message.transientErrorCount} تعذّر فحصه مؤقتاً")
        }
    } else {
        buildString {
            append("Sync complete: ${message.availableCount} available")
            if (message.unavailableCount > 0) append(", ${message.unavailableCount} unavailable")
            if (message.permissionRevokedCount > 0) append(" (${message.permissionRevokedCount} permission revoked)")
            if (message.transientErrorCount > 0) append(", ${message.transientErrorCount} temporary errors")
        }
    }
    is HomeUiMessage.Renamed -> if (isArabic) {
        "تمت إعادة التسمية إلى \"${message.newDisplayName}\""
    } else {
        "Renamed to \"${message.newDisplayName}\""
    }
    is HomeUiMessage.FavoriteUpdated -> if (isArabic) {
        if (message.isFavorite) "أُضيف \"${message.displayName}\" إلى المفضلة"
        else "أُزيل \"${message.displayName}\" من المفضلة"
    } else {
        if (message.isFavorite) "Added \"${message.displayName}\" to favorites"
        else "Removed \"${message.displayName}\" from favorites"
    }
    is HomeUiMessage.RemovedFromLibrary -> if (isArabic) {
        "تمت إزالة \"${message.displayName}\" من المكتبة (الملف الأصلي محفوظ)"
    } else {
        "Removed \"${message.displayName}\" from library (original file kept)"
    }
    is HomeUiMessage.DocumentAvailable -> if (isArabic) {
        "الملف \"${message.displayName}\" متاح للقراءة"
    } else {
        "\"${message.displayName}\" is available"
    }
    is HomeUiMessage.DocumentUnavailable -> if (isArabic) {
        "الملف \"${message.displayName}\" غير متاح حالياً أو تم فقدان صلاحيته"
    } else {
        "\"${message.displayName}\" is unavailable or permission was revoked"
    }
    is HomeUiMessage.BlankRenameName -> if (isArabic) {
        "لا يمكن ترك اسم الملف فارغاً"
    } else {
        "File name cannot be empty"
    }
    is HomeUiMessage.ShareFailed -> if (isArabic) {
        "تعذّر فتح نافذة المشاركة على هذا الجهاز"
    } else {
        "Unable to launch share sheet on this device"
    }
    is HomeUiMessage.Error -> formatStorageError(message.error, isArabic)
}

internal fun formatStorageError(error: StorageError, isArabic: Boolean): String = when (error.code) {
    StorageErrorCode.INVALID_URI -> if (isArabic) {
        "رابط الملف غير صالح أو غير مدعوم"
    } else {
        "Invalid or unsupported file URI"
    }
    StorageErrorCode.FILE_NOT_FOUND -> if (isArabic) {
        "لم يتم العثور على الملف أو تم حذفه خارجياً"
    } else {
        "File not found or deleted externally"
    }
    StorageErrorCode.PERMISSION_REVOKED -> if (isArabic) {
        "تم فقدان صلاحية الوصول للملف أو المجلد، أعد اختياره لمنح الصلاحية"
    } else {
        "Access permission was revoked. Re-select the item to restore access"
    }
    StorageErrorCode.UNSUPPORTED_MIME_TYPE -> if (isArabic) {
        "الملف المختار ليس ملف PDF صالحاً"
    } else {
        "Selected file is not a valid PDF"
    }
    StorageErrorCode.RENAME_UNSUPPORTED -> if (isArabic) {
        "مزود التخزين لا يدعم إعادة تسمية هذا الملف"
    } else {
        "Storage provider does not support renaming this file"
    }
    StorageErrorCode.RENAME_FAILED -> if (isArabic) {
        "تعذّرت إعادة التسمية؛ تم الاحتفاظ بالملف الأصلي كما هو"
    } else {
        "Rename failed; original file was preserved"
    }
    StorageErrorCode.IO_ERROR -> if (isArabic) {
        "حدث خطأ وصول مؤقت، يرجى المحاولة مجدداً"
    } else {
        "Temporary storage error occurred. Please try again"
    }
}

internal fun formatFileSize(bytes: Long, isArabic: Boolean): String {
    if (bytes <= 0L) return if (isArabic) "0 ب" else "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    val locale = Locale.US
    return when {
        gb >= 1.0 -> String.format(locale, "%.2f %s", gb, if (isArabic) "ج.ب" else "GB")
        mb >= 1.0 -> String.format(locale, "%.1f %s", mb, if (isArabic) "م.ب" else "MB")
        kb >= 1.0 -> String.format(locale, "%.0f %s", kb, if (isArabic) "ك.ب" else "KB")
        else -> "$bytes ${if (isArabic) "ب" else "B"}"
    }
}

internal fun displayDocumentDateEpoch(document: ManagedDocument): Long =
    document.lastOpenedAtEpochMs ?: document.lastModifiedEpochMs.takeIf { it > 0L } ?: document.addedAtEpochMs

internal fun formatTimestamp(epochMs: Long, isArabic: Boolean): String {
    if (epochMs <= 0L) return if (isArabic) "غير محدد" else "Unknown"
    val locale = if (isArabic) Locale("ar") else Locale.ENGLISH
    return SimpleDateFormat("dd MMM yyyy", locale).format(Date(epochMs))
}

internal fun HomeFilter.label(isArabic: Boolean): String = when (this) {
    HomeFilter.ALL -> if (isArabic) "الكل" else "All"
    HomeFilter.RECENT -> if (isArabic) "الأخيرة" else "Recent"
    HomeFilter.FAVORITES -> if (isArabic) "المفضلة" else "Favorites"
    HomeFilter.UNAVAILABLE -> if (isArabic) "غير متاحة" else "Unavailable"
}

internal fun DocumentSortOption.label(isArabic: Boolean): String = when (this) {
    DocumentSortOption.DATE_DESC -> if (isArabic) "الأحدث" else "Most recent"
    DocumentSortOption.NAME_ASC -> if (isArabic) "الاسم (أ–ي)" else "Name (A–Z)"
    DocumentSortOption.NAME_DESC -> if (isArabic) "الاسم (ي–أ)" else "Name (Z–A)"
    DocumentSortOption.SIZE_DESC -> if (isArabic) "الحجم (الأكبر)" else "Largest first"
    DocumentSortOption.SIZE_ASC -> if (isArabic) "الحجم (الأصغر)" else "Smallest first"
}
