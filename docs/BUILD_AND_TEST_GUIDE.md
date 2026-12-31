# دليل البناء والاختبار — WATHIQ PDF STUDIO

## 1. المتطلبات

| الأداة | الإصدار المطلوب | ملاحظة |
|---|---|---|
| JDK | **17** | هدف الترجمة `JavaVersion.VERSION_17` و`jvmTarget = "17"` في كل الوحدات |
| Gradle | 8.9 عبر الـWrapper | لا تثبّت Gradle يدوياً؛ استخدم `./gradlew` |
| Android Gradle Plugin | 8.7.3 | من كتالوج الإصدارات |
| Kotlin / KSP | 2.0.21 / 2.0.21-1.0.28 | — |
| Android SDK Platform | **API 35** | `compileSdk = 35`، `targetSdk = 35`، `minSdk = 24` |
| Android SDK Build-Tools | 35.0.0 | — |
| **NDK** | **27.3.13750724** بالضبط | مثبّت في `core/pdfium-android/build.gradle.kts` (`ndkVersion`) لبناء جسر JNI |
| **CMake** | **3.22.1** بالضبط | مثبّت في `externalNativeBuild.cmake.version` للوحدة نفسها |

تثبيت مكوّنات SDK بسطر الأوامر (أو عبر Android Studio SDK Manager):

```bash
sdkmanager "platforms;android-35" "build-tools;35.0.0" \
           "ndk;27.3.13750724" "cmake;3.22.1" "platform-tools"
```

ثم أنشئ `local.properties` في جذر المشروع (ملف محلي مستبعد من Git):

```properties
sdk.dir=/path/to/android-sdk
```

> البناء الأول يحتاج إنترنت لتنزيل الاعتماديات من Google Maven
> وMaven Central و**JitPack**. JitPack يخدم Tesseract4Android فقط،
> ومقيّد في `settings.gradle.kts` بمرشّح محتوى
> `includeGroupByRegex("cz\\.adaptech(\\..*)?")` فلا يمكن لأي اعتماد
> آخر أن يُحلّ منه. إن فشل حلّ `cz.adaptech...` فالمشكلة غالباً شبكة أو
> حجب JitPack، لا كود المشروع.

---

## 2. أوامر البناء والتحقق

```bash
# بناء Debug (APK في app/build/outputs/apk/debug/)
./gradlew assembleDebug --no-daemon

# اختبارات الوحدة لكل الوحدات
./gradlew testDebugUnitTest --no-daemon

# فحص Lint
./gradlew lintDebug --no-daemon

# بناء Release (R8 + تقليص موارد؛ التوقيع في القسم 3)
./gradlew assembleRelease --no-daemon

# اختبارات الأجهزة (تحتاج جهازاً أو محاكياً متصلاً)
./gradlew connectedDebugAndroidTest --no-daemon
```

- التطبيق يعبّأ معماريتين فقط: `arm64-v8a` و`x86_64` (`abiFilters` في
  `app/build.gradle.kts`)، بينما وحدة `core:pdfium-android` تبني
  المعماريات الأربع. اختبارات PDFium على الجهاز في
  `core/pdfium-android/src/androidTest/` وتحتاج جهازاً فعلياً لنتائج
  ذاكرة/أداء موثوقة.
- بناء نظيف كامل: `./gradlew clean assembleDebug testDebugUnitTest --no-daemon`.
- `--no-daemon` اختياري؛ مفيد في بيئات CI والمقارنات القابلة للتكرار.

---

## 3. التوقيع (خارج المستودع دائماً)

مفتاح توقيع الإصدار وملف خصائصه **لا يعيشان داخل المستودع أبداً**.
يقرأ `app/build.gradle.kts` ملف الخصائص من:

1. متغير البيئة `WATHIQ_SIGNING_PROPERTIES` إن ضُبط على مسار الملف، أو
2. المسار الافتراضي `../../signing/signing.properties` نسبةً لجذر
   المشروع (أي بجانب مجلد الاستنساخ لا داخله).

المفاتيح المتوقعة: `storeFile` (مطلق أو نسبي لمجلد ملف الخصائص)،
`storePassword`، `keyAlias`، `keyPassword`. القيم سرية ولا تُكتب في أي
وثيقة أو محادثة.

- **غياب ملف الخصائص لا يكسر البناء:** يخرج Release غير موقّع ويستخدم
  Debug مفتاح Debug الافتراضي، مع تحذير في سجل البناء. لا تنشر APK
  ظهر معه هذا التحذير.
- **وجود الملف ناقصاً يكسر البناء** برسالة تسمّي المفتاح الناقص دون
  طباعة أي قيمة.
- عند توفر المفتاح تُوقَّع نسختا Release وDebug بالمفتاح نفسه، فيمكن
  تثبيت أي منهما فوق الأخرى دون حذف.
- التحقق قبل النشر:
  `apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`
  ومطابقة بصمة SHA-256 مع البصمة الموثّقة في
  [UPDATE_RELEASE.md](UPDATE_RELEASE.md).

إجراءات الإصدار كاملة (رفع `versionCode`، توليد `wathiq-update.json`
بأداة `tools/make-update-json.sh`، النشر على GitHub Releases، واختبار
التحديث فوق النسخة السابقة) في [UPDATE_RELEASE.md](UPDATE_RELEASE.md).
ملف `wathiq-update.json` المولّد أصل إصدار يُرفع مع الـAPK، وليس ملف
مصدر: وهو مستبعد من Git في `.gitignore`.

---

## 4. ملاحظات بيئة شائعة

- خطأ `SDK location not found`: أنشئ `local.properties` كما في القسم 1
  أو اضبط `ANDROID_HOME`.
- خطأ NDK/CMake غير موجود أو إصدار مختلف: ثبّت الإصدارين المثبّتين
  حرفياً في القسم 1؛ لا تغيّر `ndkVersion` أو إصدار CMake في الكود
  لتجاوز المشكلة دون مراجعة أثره على جسر PDFium ومحاذاة صفحات 16KB.
- أول بناء بطيء بسبب تنزيل الاعتماديات وبناء الكود الأصلي؛ البناءات
  اللاحقة تستفيد من ذاكرة Gradle (`org.gradle.caching=true`).
