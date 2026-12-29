# الاعتماديات والمكتبات والتراخيص — WATHIQ PDF STUDIO

> [!IMPORTANT]
> تم اختيار جميع المكتبات بحيث تكون **مجانية ومفتوحة المصدر** وتعمل **دون إنترنت (Offline)** وبـ**تراخيص متوافقة تجارياً (Apache 2.0 / MIT / BSD)**، مع تجنب المكتبات ذات ترخيص **AGPL** (مثل iText 5/7+ وMuPDF وGhostscript) التي تفرض قيوداً صارمة على نشر الكود المصدري أو تتطلب تراخيص مدفوعة.

---

## 1. جدول المكتبات الأساسية لمعالجة PDF والمستندات

| الوظيفة / الفئة | المكتبة المختارة | الرابط الرسمي | الترخيص | القدرات الفعلية | القيود والمشكلات المحتملة | تعمل دون إنترنت؟ |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **عرض PDF (الفئة A)** | `PdfiumAndroid` | https://github.com/legere/PdfiumAndroid | Apache 2.0 / PDFium (BSD-3-Clause) | عرض سريع، تكبير وتبليط (Tiling)، استخراج نصوص وروابط، فتح ملفات محمية بكلمة مرور | تزيد حجم التطبيق (~10-15 MB لكل معمارية ABI)؛ يجب استخدام App Bundle / ABI Splits | نعم (100%) |
| **عرض PDF احتياطي (الفئة A)** | `android.graphics.pdf.PdfRenderer` | https://developer.android.com/reference/android/graphics/pdf/PdfRenderer | Apache 2.0 (Android SDK) | تحويل صفحات PDF إلى Bitmap من API 21+ دون مكتبات خارجية | لا يدعم استخراج النصوص أو البحث أو التعديل مباشرة | نعم (100%) |
| **معالجة PDF الشاملة (الفئات A, B)** | `PdfBox-Android` | https://github.com/TomRoush/PdfBox-Android | Apache 2.0 | دمج، تقسيم، استخراج، حذف، تدوير، ترتيب، علامات مائية، أرقام صفحات، تشفير، توقيع رقمي، ضغط، Redaction، إصلاح أولي | لا يشكل العربية تلقائياً؛ استهلاك ذاكرة عالٍ إذا لم يُفعل `setupTempFileOnly()`؛ لا يدعم Reflow لتحرير النصوص الأصلية | نعم (100%) |
| **تشكيل العربية وRTL (الفئات A, B)** | `ICU4J` (`com.ibm.icu:icu4j`) | https://icu.unicode.org/ | Unicode / ICU License (متساهل) | تشكيل الحروف العربية (`ArabicShaping`) وتطبيق خوارزمية `BiDi` قبل الرسم في PDF | حجم المكتبة كبير نسبياً (~12 MB)؛ يجب تفعيل R8/ProGuard لتقليص الفئات غير المستخدمة | نعم (100%) |
| **التشفير والتوقيع الرقمي (الفئة A)** | `Bouncy Castle` (`bcprov`, `bcpkix`) | https://www.bouncycastle.org/ | Bouncy Castle License (مشابه لـ MIT) | تشفير AES-128/256 وتوقيعات PKCS#7 / CMS الرقمية | التوقيع بشهادة ذاتية يظهر كـ "غير موثوق" في قارئات PDF ما لم يثبت المستخدم شهادة CA موثوقة | نعم (100%) |
| **OCR عربي وإنجليزي (الفئة A)** | `Tesseract4Android` | https://github.com/adaptech-cz/Tesseract4Android | Apache 2.0 | التعرف الضوئي على النصوص العربية (`ara`) والإنجليزية (`eng`) محلياً | يتطلب ملفات `traineddata` (~15-30 MB لكل لغة)؛ بطيء نسبياً على المعالج؛ يتأثر بجودة المسح | نعم (100% بعد توفر بيانات اللغة) |
| **PDF إلى Word (الفئة A)** | `Apache POI` (`poi-ooxml`) + `PdfBox-Android` | https://poi.apache.org/ | Apache 2.0 | إنشاء ملفات `.docx` تحتوي على النصوص والفقرات والصور المستخرجة | لا يحافظ على التنسيق المعقد 100%؛ مكتبة `poi-ooxml` ثقيلة على Android وتحتاج ضبط R8 | نعم (100%) |
| **PDF إلى Excel (الفئة A)** | `FastExcel` (`org.dhatim:fastexcel`) + `PdfBox-Android` | https://github.com/dhatim/fastexcel | Apache 2.0 | كتابة ملفات `.xlsx` خفيفة وسريعة جداً ومناسبة لـ Android | يستخرج الجداول النصية المهيكلة فقط؛ الجداول الممسوحة ضوئياً تحتاج OCR ودقتها محدودة | نعم (100%) |
| **مقارنة النصوص (الفئة A)** | `java-diff-utils` | https://github.com/java-diff-utils/java-diff-utils | Apache 2.0 | حساب الفروقات النصية بين مستندين سطراً بسطر أو كلمة بكلمة | يعتمد على دقة ترتيب استخراج النص من PDF | نعم (100%) |
| **الصور إلى PDF (الفئة B)** | `PdfBox-Android` أو `android.graphics.pdf.PdfDocument` | https://developer.android.com/reference/android/graphics/pdf/PdfDocument | Apache 2.0 | تحويل صور JPEG/PNG/WebP إلى صفحات PDF بأحجام قياسية (A4/Fit) | الصور عالية الدقة تحتاج تحجيماً قبل التضمين لتفادي تضخم الملف | نعم (100%) |

---

## 2. مكتبات البنية التحتية وواجهة التطبيق (الفئة C)

| الوظيفة | المكتبة | الرابط الرسمي | الترخيص | تعمل دون إنترنت؟ |
| :--- | :--- | :--- | :--- | :--- |
| **واجهة المستخدم** | `Jetpack Compose` + `Material 3` | https://developer.android.com/jetpack/compose | Apache 2.0 | نعم |
| **البرمجة غير المتزامنة** | `Kotlin Coroutines` & `Flow` | https://github.com/Kotlin/kotlinx.coroutines | Apache 2.0 | نعم |
| **المهام الخلفية الطويلة** | `AndroidX WorkManager` | https://developer.android.com/topic/libraries/architecture/workmanager | Apache 2.0 | نعم |
| **حقن التبعيات (DI)** | `Dagger Hilt` | https://dagger.dev/hilt/ | Apache 2.0 | نعم |
| **قاعدة البيانات المحلية** | `AndroidX Room` | https://developer.android.com/training/data-storage/room | Apache 2.0 | نعم |
| **تخزين الإعدادات** | `AndroidX DataStore` | https://developer.android.com/topic/libraries/architecture/datastore | Apache 2.0 | نعم |
| **تحميل المصغرات والصور** | `Coil` | https://coil-kt.github.io/coil/ | Apache 2.0 | نعم |
| **إدارة الملفات** | `AndroidX DocumentFile` (SAF) | https://developer.android.com/training/data-storage/shared/documents-files | Apache 2.0 | نعم |

---

## 3. الوظائف التي لا يمكن تنفيذها مجاناً أو بشكل كامل دون قيود
1. **تحرير النصوص الأصلية الكامل (Full WYSIWYG Native Text Reflow):** لا توجد مكتبة مجانية مفتوحة المصدر على Android تدعم إعادة تدفق الفقرات وتعديل الخطوط العربية المضمنة جزئياً داخل ملفات PDF عشوائية بدقة تامة. البديل المعتمد: إضافة نصوص وتعليقات وتعبئة نماذج، وتعديل محدود حيثما يسمح الخط.
2. **تحويل PDF إلى Word مع تطابق بصري 100%:** التحويل المجاني يحافظ على المحتوى النصي والصور وبنية الفقرات الأساسية، ولا يضمن تطابق التصميم المعقد بنسبة 100%.
3. **التوقيع الرقمي الموثوق من هيئة تصديق (CA-Trusted Digital Signature):** التوقيع برمجياً متاح مجاناً، لكن الحصول على شهادة رقمية موثوقة عالمياً (تظهر علامة صح خضراء في Adobe Acrobat) يتطلب شراء شهادة من مزود معتمد (CA) من قِبل المستخدم، أو استخدام شهادة ذاتية محلية.
4. **OCR سحابي فائق الدقة للجداول المعقدة:** يعتمد التطبيق على `Tesseract4Android` محلياً دون إنترنت؛ وهو مجاني تماماً، لكن دقته في الجداول المعقدة أو الخط اليدوي أقل من محركات الذكاء الاصطناعي السحابية المدفوعة.
