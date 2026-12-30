package com.wathiq.pdfstudio.core.pdfium

/** Classified open/session errors; raw PDFium codes never reach the UI. */
enum class PdfiumError {
    UNKNOWN,
    FILE_UNAVAILABLE,
    INVALID_OR_CORRUPTED,
    PASSWORD_REQUIRED_OR_INVALID,
    UNSUPPORTED_SECURITY,
    INVALID_HANDLE,
    FILE_TOO_LARGE_FOR_ABI,
    IO_READ_FAILED,
    NON_SEEKABLE_PROVIDER,
    EMPTY_FILE
}

internal fun mapNativeError(code: Int): PdfiumError = when (code) {
    2 -> PdfiumError.FILE_UNAVAILABLE
    3 -> PdfiumError.INVALID_OR_CORRUPTED
    4 -> PdfiumError.PASSWORD_REQUIRED_OR_INVALID
    5 -> PdfiumError.UNSUPPORTED_SECURITY
    100 -> PdfiumError.INVALID_HANDLE
    101 -> PdfiumError.FILE_TOO_LARGE_FOR_ABI
    102 -> PdfiumError.IO_READ_FAILED
    else -> PdfiumError.UNKNOWN
}
