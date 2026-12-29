# البنية الهندسية للنظام — WATHIQ PDF STUDIO (وثيق)

## 1. الرؤية المعمارية
يعتمد **WATHIQ PDF STUDIO** على بنية **Clean Architecture + Modular Multi-Engine Architecture** مصممة خصيصاً لتطبيقات Android الحديثة باستخدام **Kotlin** و**Jetpack Compose**. الهدف الأساسي هو عزل منطق واجهة المستخدم عن محركات معالجة PDF الثقيلة، بحيث يمكن تطوير كل محرك واختباره وترقيته أو استبداله بشكل مستقل دون كسر بقية التطبيق.

---

## 2. المبادئ الهندسية الأساسية
1. **عدم تعديل الملفات الأصلية مطلقاً (Original File Immutability):**
   - جميع عمليات المعالجة تقرأ من الملف الأصلي (أو نسخة مؤقتة في `cacheDir/work/`) وتكتب الناتج إلى ملف جديد، ولا يُستبدل الملف الأصلي إلا إذا اختار المستخدم الحفظ فوقه صراحةً بعد نجاح العملية بالكامل.
2. **معالجة غير متزامنة قابلة للإلغاء (Cancellable Async Execution):**
   - كل عملية معالجة تمر عبر `CoroutineScope` أو `WorkManager` مع دعم `CancellationException` وتحديث مستمر لنسبة التقدم (`Flow<OperationProgress>`).
3. **العمل الكامل دون إنترنت (Offline-First & Privacy-First):**
   - جميع المحركات تعمل محلياً على الجهاز؛ لا يتم رفع أي مستند إلى خوادم خارجية.
4. **حماية الذاكرة مع الملفات الكبيرة (Memory-Safe Streaming):**
   - استخدام `MemoryUsageSetting.setupTempFileOnly()` في PDFBox، ومعالجة الصفحات صفحةً تلو الأخرى (Page-by-Page) لتجنب `OutOfMemoryError`.
5. **دعم العربية الكامل (Full Arabic & RTL Support):**
   - دعم واجهات RTL، واختبار تشكيل الحروف العربية (Arabic Shaping & BiDi) عند استخراج النصوص أو كتابة العلامات المائية وأرقام الصفحات.

---

## 3. هيكل الوحدات المقترح (Gradle Multi-Module Structure)

```text
wathiq-pdf-studio/
├── app/                          # نقطة الدخول، التنقل، ربط Hilt، والسمات
├── core/
│   ├── core-model/               # نماذج البيانات المشتركة (PdfDocumentInfo, OperationResult, Progress)
│   ├── core-common/              # أدوات مساعدة، Dispatchers، إدارة الملفات المؤقتة، SAF
│   ├── core-database/            # Room DB (المفضلة، الملفات الأخيرة، سجل العمليات، الفهرس)
│   ├── core-datastore/           # DataStore (الإعدادات، الوضع الليلي، اللغة)
│   ├── core-ui/                  # مكونات Compose المشتركة، دعم RTL، شاشات التقدم
│   └── core-engine-api/          # الواجهات المجردة (Contracts) لجميع محركات PDF
├── engines/
│   ├── engine-viewer/            # محرك العرض (PdfiumAndroid + PdfRenderer fallback)
│   ├── engine-manipulator/       # الدمج، التقسيم، الاستخراج، الحذف، التدوير، الترتيب، العلامات المائية
│   ├── engine-security/          # التشفير، فك التشفير، التوقيعات الرقمية، Redaction الحقيقي
│   ├── engine-ocr/               # التعرف الضوئي على النصوص (Tesseract4Android - عربي/إنجليزي)
│   ├── engine-converter/         # تحويل الصور إلى PDF، وPDF إلى Word/Excel (Best-Effort)
│   └── engine-analyzer/          # الضغط الذكي، مقارنة المستندات، إصلاح الملفات التالفة
└── feature/
    ├── feature-home/             # الشاشة الرئيسية، الملفات الأخيرة، المفضلة، البحث
    ├── feature-viewer/           # واجهة قارئ PDF وأدوات العرض
    ├── feature-tools/            # واجهات أدوات التحرير، الدمج، الضغط، OCR، الأمان
    └── feature-settings/         # الإعدادات، اللغة، الوضع الليلي، سجل العمليات
```

---

## 4. مخطط تدفق البيانات (Architecture Diagram)

```mermaid
flowchart TD
    UI["Jetpack Compose UI (feature/*)"] --> VM["ViewModel (StateFlow / Events)"]
    VM --> UC["Domain UseCases"]
    UC --> API["core-engine-api (Interfaces)"]
    UC --> DB["core-database (Room) & core-datastore"]
    API --> E1["engine-viewer (PDFium / PdfRenderer)"]
    API --> E2["engine-manipulator (PdfBox-Android)"]
    API --> E3["engine-security (PdfBox + BouncyCastle)"]
    API --> E4["engine-ocr (Tesseract4Android)"]
    API --> E5["engine-converter (PdfBox + FastExcel / POI)"]
    API --> E6["engine-analyzer (PdfBox + DiffUtils)"]
    E1 & E2 & E3 & E4 & E5 & E6 --> FS["Android Storage (SAF / WorkDir / Cache)"]
```

---

## 5. إدارة المهام الخلفية والملفات الكبيرة
- **العمليات السريعة (< 2 ثانية):** تنفذ عبر `viewModelScope` على `Dispatchers.IO` مع إمكانية الإلغاء الفوري.
- **العمليات الطويلة (OCR متعدد الصفحات، الضغط، الدمج الكبير، التحويل):** تنفذ عبر `WorkManager` (`CoroutineWorker`) مع إشعار تقدم حي في النظام (Foreground Service Notification عند الحاجة) وإمكانية الإلغاء من الواجهة أو الإشعار.
- **تنظيف الملفات المؤقتة:** تنظيف دوري لمجلد `cacheDir/wathiq_temp/` عند بدء التشغيل وبعد انتهاء أو إلغاء كل عملية.
