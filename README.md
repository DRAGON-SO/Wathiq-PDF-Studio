# وَثيق | WATHIQ PDF STUDIO

تطبيق Android لقراءة مستندات PDF وتنظيمها ومعالجتها على الجهاز، مبني بلغة
**Kotlin** وواجهة **Jetpack Compose (Material 3)**، مع دعم العربية والإنجليزية
واتجاه **RTL** والوضعين الفاتح والداكن.

> **الحالة:** الإصدار `1.0.6` (`versionCode = 8`)، `minSdk = 24`،
> `targetSdk = 35`. التطبيق يعبّأ لمعماريتين 64-بت: `arm64-v8a` و`x86_64`.

---

## الخصوصية والإنترنت — بدقة

- **مستندات المستخدم تُعالج محلياً على الجهاز** ولا تُرفع إلى أي خادم:
  القراءة والتنظيم والضغط والتحويل وOCR كلها على الجهاز.
- **الإنترنت يُستخدم في حالتين فقط:**
  1. **فحص التحديثات وتنزيلها** من GitHub Releases في مستودع المشروع
     (فحص تلقائي محدود التكرار، ولا تنزيل ولا تثبيت إلا بضغطة المستخدم؛
     انظر [docs/UPDATE_RELEASE.md](docs/UPDATE_RELEASE.md)). لذلك يعلن التطبيق
     أذونات `INTERNET` و`ACCESS_NETWORK_STATE` و`REQUEST_INSTALL_PACKAGES`.
  2. **تنزيل نموذج ترجمة ML Kit** (عربي ⇄ إنجليزي) مرة واحدة عبر Wi-Fi عند
     أول استخدام للترجمة؛ بعدها تتم الترجمة على الجهاز دون إنترنت.
- بناء المشروع من المصدر يحتاج إنترنت في أول مرة لتنزيل الاعتماديات
  (Google Maven وMaven Central وJitPack — انظر أدناه).

---

## الميزات المنفَّذة في 1.0

- **القارئ:** تمرير مستمر، تكبير، بحث نصي داخل المستند، إشارات مرجعية
  (Bookmarks)، استعادة جلسة القراءة، مظهر الصفحة (Page Appearance)،
  تصدير/مشاركة، تعليقات (Annotations)، وتوقيع مرئي يُرسم باليد ويُصدَّر
  ضمن نسخة من المستند.
- **المنظّم:** إعادة ترتيب الصفحات وتدويرها وحذفها واستخراج نطاق منها
  وتقسيم المستند، مع دعم المستندات المحمية بكلمة مرور عند الفتح.
- **الضغط:** ضغط PDF بمستويات قابلة للاختيار.
- **التحويل:** صفحات PDF إلى صور، واستخراج النص إلى ملف TXT، واستخراج
  الصور المضمّنة.
- **OCR:** تعرّف ضوئي عربي وإنجليزي على الجهاز (Tesseract، بيانات لغة
  مدمجة في التطبيق).
- **الترجمة:** ترجمة نص PDF بين العربية والإنجليزية على الجهاز
  (ML Kit Translate بعد تنزيل النموذج مرة واحدة).
- **إدارة الملفات:** ملفات أخيرة ومفضلة وبحث، وسجل عمليات، وإعدادات
  (اللغة، السمة، مظهر الصفحة)، وشاشة إشعارات تراخيص الطرف الثالث.
- **التحديث داخل التطبيق:** اكتشاف إصدار GitHub الأحدث وتنزيله والتحقق
  من بصمته وتوقيعه قبل التثبيت بموافقة المستخدم.

### غير منفَّذ بعد (خطط مستقبلية، ليست ميزات حالية)

التشفير بكلمة مرور وإدارة الأذونات، الحذف الآمن الحقيقي (True Redaction)،
التوقيع الرقمي بشهادات (PKCS#7/CMS)، التحويل إلى Word/Excel، مقارنة
المستندات، وإصلاح الملفات التالفة. عقود المحركات لهذه القدرات موجودة في
`core:pdf-engine` و`core:security` كواجهات فقط دون تنفيذ بعد.

---

## التقنيات والاعتماديات الفعلية

- **اللغة والواجهة:** Kotlin 2.0.21، Jetpack Compose + Material 3
  (Compose BOM 2024.12.01)، Navigation Compose.
- **البنية:** Multi-Module، Coroutines & Flow، Dagger Hilt 2.52،
  Room 2.6.1 (مخطط قاعدة البيانات v2)، DataStore Preferences،
  Storage Access Framework (SAF) عبر DocumentFile.
- **محرك PDF:** PDFium 162.0.8244.0 مثبّت الإصدار (pinned) داخل وحدة
  المشروع الخاصة `core:pdfium-android` مع جسر JNI مكتوب لهذا المشروع —
  **ليس** مكتبة PdfiumAndroid. التفاصيل والبصمات في
  [core/pdfium-android/PDFIUM_VERSION.md](core/pdfium-android/PDFIUM_VERSION.md).
- **OCR:** Tesseract4Android 4.9.0 (عبر JitPack) مع بيانات `ara`/`eng`
  مدمجة كأصول.
- **الترجمة:** ML Kit Translate 17.0.3 (Google Maven).
- **الخطوط:** Noto Sans Arabic وRoboto وNoto Naskh Arabic (SIL OFL 1.1).

القائمة الكاملة بالإصدارات والتراخيص:
[docs/DEPENDENCIES_AND_LICENSES.md](docs/DEPENDENCIES_AND_LICENSES.md).
مكتبات ذُكرت في خطط قديمة (PdfBox-Android، ICU4J، Bouncy Castle،
Apache POI، FastExcel، java-diff-utils، WorkManager، Coil) **ليست**
اعتماديات في المشروع حالياً.

---

## بنية الوحدات

```
app                  نقطة الدخول، التنقّل، منطق التحديث داخل التطبيق
core:common          نماذج وعقود مشتركة وتفضيلات
core:designsystem    السمة والمكوّنات والخطوط
core:database        Room (المخطط v2)
core:storage         SAF، المستودعات، الإشارات/التعليقات/التوقيعات
core:pdf-engine      عقود محركات PDF/OCR/التحويل (واجهات)
core:pdfium-android  PDFium المثبّت + جسر JNI
core:security        عقد محرك الأمان (واجهة فقط حالياً)
feature:home         الشاشة الرئيسية وإدارة الملفات
feature:reader       القارئ والتعليقات والتوقيع المرئي
feature:organizer    المنظّم والضغط والتحويل وOCR والترجمة
feature:settings     الإعدادات وإشعارات التراخيص
feature:history      سجل العمليات
```

---

## البناء والاختبار

المتطلبات باختصار: **JDK 17**، **Android SDK 35**،
**NDK 27.3.13750724** و**CMake 3.22.1** (لوحدة PDFium الأصلية).
الدليل الكامل — بما فيه JitPack والتوقيع — في
[docs/BUILD_AND_TEST_GUIDE.md](docs/BUILD_AND_TEST_GUIDE.md).

```bash
./gradlew assembleDebug --no-daemon      # بناء Debug
./gradlew testDebugUnitTest --no-daemon  # اختبارات الوحدة
./gradlew lintDebug --no-daemon          # Lint
```

مفتاح توقيع الإصدار يعيش **خارج المستودع دائماً**؛ غيابه لا يكسر البناء
(Release يخرج غير موقّع). إجراءات الإصدار والتحديث في
[docs/UPDATE_RELEASE.md](docs/UPDATE_RELEASE.md).

---

## الترخيص

لا يوجد ملف `LICENSE` في جذر المستودع حالياً؛ اختيار ترخيص المشروع قرار
صاحبه ولم يُتخذ بعد. تراخيص مكوّنات الطرف الثالث المدمجة موثّقة في
[docs/DEPENDENCIES_AND_LICENSES.md](docs/DEPENDENCIES_AND_LICENSES.md)
وتظهر داخل التطبيق في شاشة إشعارات التراخيص.
