# عقود وواجهات المحركات — WATHIQ PDF STUDIO

تُعرَّف جميع العقود البرمجية في وحدة `core:core-engine-api` باستخدام **Kotlin Interfaces** و**Flow** لضمان الفصل التام بين طبقة التطبيق (`app` / `feature`) وطبقة التنفيذ (`engines/*`).

---

## 1. النماذج المشتركة (`core-model`)

```kotlin
sealed interface OperationProgress {
    data class Running(
        val progress: Float, // 0.0f .. 1.0f
        val currentPage: Int = 0,
        val totalPages: Int = 0,
        val message: String = ""
    ) : OperationProgress

    data class Success(
        val outputUri: String,
        val bytesSaved: Long = 0L,
        val summary: String = ""
    ) : OperationProgress

    data class Failure(
        val error: EngineError,
        val cause: Throwable? = null
    ) : OperationProgress

    data object Cancelled : OperationProgress
}

enum class EngineError {
    FILE_NOT_FOUND,
    PASSWORD_REQUIRED,
    INVALID_PASSWORD,
    CORRUPTED_PDF,
    OUT_OF_MEMORY,
    UNSUPPORTED_FEATURE,
    INSUFFICIENT_STORAGE,
    OCR_DATA_MISSING,
    UNKNOWN
}
```

---

## 2. واجهات المحركات (`core-engine-api`)

### أ. `PdfViewerEngine` (`engine-viewer`)
- `suspend fun openDocument(uri: String, password: String? = null): Result<PdfDocumentHandle>`
- `suspend fun renderPage(handle: PdfDocumentHandle, pageIndex: Int, widthPx: Int, heightPx: Int, scale: Float = 1f): Result<Bitmap>`
- `suspend fun extractPageText(handle: PdfDocumentHandle, pageIndex: Int): Result<String>`
- `suspend fun search(handle: PdfDocumentHandle, query: String): Flow<SearchMatch>`
- `suspend fun closeDocument(handle: PdfDocumentHandle)`

### ب. `PdfManipulatorEngine` (`engine-manipulator`)
- `fun merge(inputUris: List<String>, outputUri: String): Flow<OperationProgress>`
- `fun split(inputUri: String, ranges: List<IntRange>, outputDirUri: String): Flow<OperationProgress>`
- `fun extractPages(inputUri: String, pageIndices: List<Int>, outputUri: String): Flow<OperationProgress>`
- `fun deletePages(inputUri: String, pageIndices: List<Int>, outputUri: String): Flow<OperationProgress>`
- `fun rotatePages(inputUri: String, rotations: Map<Int, Int>, outputUri: String): Flow<OperationProgress>`
- `fun reorderPages(inputUri: String, newOrder: List<Int>, outputUri: String): Flow<OperationProgress>`
- `fun addWatermark(inputUri: String, config: WatermarkConfig, outputUri: String): Flow<OperationProgress>`
- `fun addPageNumbers(inputUri: String, config: PageNumberConfig, outputUri: String): Flow<OperationProgress>`

### ج. `PdfSecurityEngine` (`engine-security`)
- `fun encrypt(inputUri: String, userPass: String, ownerPass: String, permissions: PdfPermissions, outputUri: String): Flow<OperationProgress>`
- `fun decrypt(inputUri: String, password: String, outputUri: String): Flow<OperationProgress>`
- `fun redact(inputUri: String, regions: List<RedactionRegion>, rasterizeFallback: Boolean, outputUri: String): Flow<OperationProgress>`
- `fun sign(inputUri: String, certConfig: SigningCertificateConfig, appearance: SignatureAppearance, outputUri: String): Flow<OperationProgress>`

### د. `PdfOcrEngine` (`engine-ocr`)
- `fun recognizeDocument(inputUri: String, languages: List<OcrLanguage>, pageIndices: List<Int>?, outputSearchablePdfUri: String?): Flow<OperationProgress>`
- `suspend fun isLanguageDataInstalled(language: OcrLanguage): Boolean`

### هـ. `PdfConverterEngine` (`engine-converter`)
- `fun imagesToPdf(imageUris: List<String>, pageConfig: PageSizeConfig, outputUri: String): Flow<OperationProgress>`
- `fun pdfToWord(inputUri: String, outputUri: String): Flow<OperationProgress>`
- `fun pdfToExcel(inputUri: String, outputUri: String): Flow<OperationProgress>`

### و. `PdfAnalyzerEngine` (`engine-analyzer`)
- `fun compress(inputUri: String, level: CompressionLevel, outputUri: String): Flow<OperationProgress>`
- `fun repair(inputUri: String, outputUri: String): Flow<OperationProgress>`
- `fun compare(firstUri: String, secondUri: String, mode: CompareMode): Flow<CompareProgress>`

---

## 3. قواعد الالتزام بالعقود
1. كل دالة ترجع `Flow` يجب أن تفحص `currentCoroutineContext().ensureActive()` بين كل صفحة وأخرى لضمان **الإلغاء الفوري**.
2. يجب ألا تكتب المحركات أبداً فوق `inputUri`؛ يُشترط وجود `outputUri` مستقل، ويُحذف الملف الجزئي تلقائياً عند الفشل أو الإلغاء.
3. جميع المسارات تُمرر عبر `Uri` متوافق مع Android Storage Access Framework (SAF).
