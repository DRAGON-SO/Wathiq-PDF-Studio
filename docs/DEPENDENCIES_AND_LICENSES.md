# الاعتماديات والتراخيص — WATHIQ PDF STUDIO

> هذه الوثيقة تصف الاعتماديات **الفعلية** كما هي في
> `gradle/libs.versions.toml` وملفات `build.gradle.kts` للوحدات
> و`settings.gradle.kts`، لا قائمة أمنيات. أي مكتبة غير مذكورة هنا ليست
> اعتماداً في المشروع.
>
> لا يوجد ملف `LICENSE` في جذر المستودع؛ اختيار ترخيص المشروع نفسه قرار
> صاحبه ولم يُتخذ بعد. هذه الوثيقة تخص تراخيص الطرف الثالث فقط.

---

## 1. مستودعات الاعتماديات (Repositories)

| المستودع | الاستخدام | ملاحظة |
|---|---|---|
| Google Maven (`google()`) | AndroidX، Compose، ML Kit، أدوات البناء | في `pluginManagement` مقيّد بمجموعات `com.android.*` و`com.google.*` و`androidx.*` |
| Maven Central | Kotlin، Coroutines، Hilt، مكتبات الاختبار | — |
| Gradle Plugin Portal | إضافات Gradle | في `pluginManagement` فقط |
| JitPack (`https://jitpack.io`) | Tesseract4Android فقط | مقيّد بمرشّح محتوى `includeGroupByRegex("cz\\.adaptech(\\..*)?")` فلا يمكن لأي اعتماد آخر أن يُحلّ منه |

البناء الأول يحتاج إنترنت لتنزيل الاعتماديات؛ بعدها يعمل البناء من
ذاكرة Gradle المحلية.

---

## 2. محركات PDF وOCR والترجمة

| المكوّن | الإصدار | المصدر | الترخيص | ملاحظات |
|---|---|---|---|---|
| PDFium (ثنائيات `libpdfium.so` لأربع معماريات) | 162.0.8244.0، وسم `chromium/8244` | bblanchon/pdfium-binaries، مثبّت ومدمج في `core:pdfium-android` | PDFium: BSD-3-Clause؛ أدوات التجميع (bblanchon): MIT؛ المكوّنات المضمّنة: تراخيصها في `core/pdfium-android/licenses/` | جسر JNI مكتوب لهذا المشروع؛ **ليست** مكتبة PdfiumAndroid. البصمات وإجراء الترقية في `core/pdfium-android/PDFIUM_VERSION.md`. التطبيق يعبّأ `arm64-v8a` و`x86_64` فقط |
| Tesseract4Android (يشمل Tesseract وLeptonica الأصليتين) | 4.9.0 | JitPack: `cz.adaptech.tesseract4android:tesseract4android:4.9.0` | Apache License 2.0 | نص الترخيص مدمج في `feature/organizer/src/main/assets/licenses/` |
| بيانات لغة OCR العربية `ara.traineddata` | tessdata_best | tesseract-ocr/tessdata_best | Apache License 2.0 | مدمجة كأصل في التطبيق؛ OCR يعمل دون إنترنت |
| بيانات لغة OCR الإنجليزية `eng.traineddata` | tessdata_fast | tesseract-ocr/tessdata_fast | Apache License 2.0 | مدمجة كأصل في التطبيق |
| ML Kit Translate | 17.0.3 | Google Maven: `com.google.mlkit:translate:17.0.3` | شروط خدمة ML Kit (https://developers.google.com/ml-kit/terms) — مكتبة Google، **ليست مفتوحة المصدر** ولا يُعاد نشر نص ترخيصها هنا | نموذج الترجمة يُنزَّل مرة واحدة عبر Wi-Fi عند أول استخدام، ثم الترجمة على الجهاز |

---

## 3. مكتبات التطبيق (من كتالوج الإصدارات)

كلها Apache License 2.0 ما لم يُذكر غير ذلك.

| المكوّن | الإصدار | الاستخدام |
|---|---|---|
| Kotlin + إضافة Compose | 2.0.21 | اللغة |
| Android Gradle Plugin | 8.7.3 | البناء (Gradle Wrapper 8.9) |
| KSP | 2.0.21-1.0.28 | معالجة تعليقات Hilt وRoom |
| Jetpack Compose BOM | 2024.12.01 | UI وMaterial 3 وMaterial Icons Extended |
| AndroidX Core KTX | 1.15.0 | — |
| AndroidX AppCompat | 1.7.0 | — |
| AndroidX Lifecycle (runtime/viewmodel Compose) | 2.8.7 | — |
| AndroidX Activity Compose | 1.9.3 | — |
| AndroidX Navigation Compose | 2.8.5 | التنقّل |
| Dagger Hilt (+ Hilt Navigation Compose 1.2.0) | 2.52 | حقن التبعيات |
| AndroidX Room (runtime/ktx/compiler) | 2.6.1 | قاعدة البيانات المحلية، المخطط v2 |
| AndroidX DataStore Preferences | 1.1.1 | الإعدادات |
| AndroidX DocumentFile | 1.0.1 | SAF |
| Kotlinx Coroutines (core/android) | 1.9.0 | البرمجة غير المتزامنة وFlow |
| AndroidX CameraX (core/camera2/lifecycle/view) | 1.4.2 | ماسح المستندات: معاينة والتقاط وتحليل حدود حي؛ نص الترخيص مدمج في `feature/organizer/src/main/assets/licenses/CameraX-LICENSE.txt` |

---

## 4. الخطوط المدمجة

| الخط | الملفات | الترخيص |
|---|---|---|
| Roboto (Regular/Medium/SemiBold/Bold) | `core/designsystem/src/main/res/font/` | SIL Open Font License 1.1 |
| Noto Sans Arabic (Regular/Medium/SemiBold/Bold) | `core/designsystem/src/main/res/font/` | SIL Open Font License 1.1 |
| Noto Naskh Arabic Regular | `feature/organizer/src/main/assets/fonts/` | SIL Open Font License 1.1 |

نصوص الترخيص وفهارس الإشعارات مدمجة بجانب الخطوط في
`assets/licenses/` وتظهر في شاشة إشعارات التراخيص داخل التطبيق، التي
تكتشف ملفات `assets/licenses/` المدمجة تلقائياً (بما فيها مجلد
`licenses/pdfium/` المنسوخ وقت البناء من `core/pdfium-android/licenses/`).

---

## 5. اعتماديات الاختبار فقط (لا تُشحن في التطبيق)

| المكوّن | الإصدار | الترخيص |
|---|---|---|
| JUnit 4 | 4.13.2 | Eclipse Public License 1.0 |
| AndroidX Test JUnit / Espresso Core | 1.2.1 / 3.6.1 | Apache License 2.0 |
| Compose UI Test (JUnit4) | عبر Compose BOM | Apache License 2.0 |
| Kotlinx Coroutines Test | 1.9.0 | Apache License 2.0 |
| Turbine | 1.2.0 | Apache License 2.0 |
| SQLite JDBC (org.xerial) | 3.47.1.0 | Apache License 2.0 |

---

## 6. مكتبات ليست اعتماديات (تصحيح لخطط قديمة)

المكتبات التالية ذُكرت في وثائق تخطيط مبكرة و**لا توجد** في أي ملف بناء
حالي، فلا تُنسب للمشروع ولا تُشحن معه: PdfiumAndroid، PdfBox-Android،
ICU4J، Bouncy Castle، Apache POI، FastExcel، java-diff-utils،
AndroidX WorkManager، Coil. إضافة أي منها مستقبلاً تتطلب تحديث هذه
الوثيقة وشاشة إشعارات التراخيص في التغيير نفسه.

ملاحظة ترخيص عامة: تجنّب المشروع مكتبات AGPL (مثل iText وMuPDF
وGhostscript)؛ إن أُضيفت مكتبة جديدة فيجب التحقق من ترخيصها قبل إدخالها.
