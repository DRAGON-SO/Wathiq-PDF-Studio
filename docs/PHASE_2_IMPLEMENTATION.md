# توثيق تنفيذ المرحلة الثانية — WATHIQ PDF STUDIO

## 1. ملخص ما تم بناؤه
في المرحلة الثانية تم تأسيس مشروع Android متعدد الوحدات (Multi-Module) يعمل بلغة **Kotlin** و**Jetpack Compose (Material 3)** مع فصل تام بين الواجهات وعقود محركات معالجة PDF، دون إضافة أي وظائف وهمية.

---

## 2. الوحدات المؤسسة (11 وحدة)

| الوحدة | النوع | الدور الهندسي |
| :--- | :--- | :--- |
| `:app` | Android Application | نقطة الدخول (`WathiqApplication`, `MainActivity`), التنقل (`WathiqNavHost`)، ربط Hilt |
| `:core:common` | Pure Kotlin JVM | النماذج المشتركة (`DocumentUri`, `OperationRequest`, `OperationProgress`, `OperationResult`, `EngineError`, `UserPreferences`) |
| `:core:designsystem` | Android Library (Compose) | نظام التصميم Material 3، الوضع الفاتح/الداكن، ودعم العربية RTL عبر `LocalLayoutDirection` |
| `:core:storage` | Android Library | إدارة تفضيلات المستخدم عبر `DataStore` وأدوات `SafeStorageManager` المتوافقة مع SAF |
| `:core:database` | Android Library | قاعدة بيانات `Room` (`WathiqDatabase`) للملفات الأخيرة والمفضلة وسجل العمليات |
| `:core:pdf-engine` | Pure Kotlin JVM | عقود المحركات (`PdfRenderingEngine`, `PdfProcessingEngine`, `OcrEngine`, `PdfConversionEngine`, `PdfEngineRegistry`) |
| `:core:security` | Pure Kotlin JVM | عقد محرك الأمان (`PdfSecurityEngine`) ونماذج التشفير و`True Redaction` والتوقيع الرقمي |
| `:feature:home` | Android Library (Compose) | الشاشة الرئيسية الأولية، استعراض الملفات الأخيرة، والانتقال السريع |
| `:feature:reader` | Android Library (Compose) | واجهة قارئ PDF الأولية (توضح انتظار ربط `PdfRenderingEngine` الفعلي) |
| `:feature:organizer` | Android Library (Compose) | واجهة أدوات التنظيم الأولية (توضح انتظار ربط المحركات الفعلية) |
| `:feature:settings` | Android Library (Compose) | شاشة الإعدادات الفعلية لتبديل اللغة (عربي/إنجليزي/النظام) والمظهر (فاتح/داكن/النظام) |

> **ملاحظة هندسية:** تم جعل وحدات `:core:common` و`:core:pdf-engine` و`:core:security` وحدات **Pure Kotlin JVM** باستخدام `@JvmInline value class DocumentUri` بدلاً من ربطها مباشرة بـ `android.net.Uri`؛ مما يتيح تشغيل اختبارات العقود على JVM بسرعة فائقة دون الحاجة لمحاكي Android، مع توفير دوال التحويل `toDocumentUri()` / `toAndroidUri()` في `:core:storage`.

---

## 3. عقود المحركات وضمانات الأمان
- **عدم تعديل الملف الأصلي:** كل طلب يطبق `OperationRequest.validateImmutability()` لمنع مساواة `outputUri` بـ `sourceUri`.
- **الإلغاء والتقدم:** جميع العمليات الطويلة ترجع `Flow<OperationProgress<T>>` متوافق مع إلغاء `Kotlin Coroutines`.
- **القابلية للتوسع:** يمكن حقن أي تنفيذ جديد للمحركات عبر `PdfEngineRegistry` دون تعديل طبقات الواجهة.
