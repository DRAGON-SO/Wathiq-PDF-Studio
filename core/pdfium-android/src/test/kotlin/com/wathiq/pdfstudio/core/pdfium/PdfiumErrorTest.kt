package com.wathiq.pdfstudio.core.pdfium

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfiumErrorTest {

    @Test
    fun nativeCodesMapToClassifiedErrors() {
        assertEquals(PdfiumError.FILE_UNAVAILABLE, mapNativeError(2))
        assertEquals(PdfiumError.INVALID_OR_CORRUPTED, mapNativeError(3))
        assertEquals(PdfiumError.PASSWORD_REQUIRED_OR_INVALID, mapNativeError(4))
        assertEquals(PdfiumError.UNSUPPORTED_SECURITY, mapNativeError(5))
        assertEquals(PdfiumError.INVALID_HANDLE, mapNativeError(100))
        assertEquals(PdfiumError.FILE_TOO_LARGE_FOR_ABI, mapNativeError(101))
        assertEquals(PdfiumError.IO_READ_FAILED, mapNativeError(102))
        assertEquals(PdfiumError.UNKNOWN, mapNativeError(999))
    }
}
