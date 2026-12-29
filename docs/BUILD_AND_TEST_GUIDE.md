# دليل البناء والاختبار — WATHIQ PDF STUDIO

## 1. إصدارات الأدوات المعتمدة (Version Catalog)
- **Gradle Wrapper:** `8.9`
- **Android Gradle Plugin (AGP):** `8.7.3`
- **Kotlin:** `2.0.21` (مع `kotlin-compose` plugin)
- **KSP:** `2.0.21-1.0.28`
- **JDK:** `17` (الهدف البرمجي) على بيئة `OpenJDK 21`
- **Android SDK:** `compileSdk = 35`, `targetSdk = 35`, `minSdk = 24`
- **Compose BOM:** `2024.12.01`
- **Hilt:** `2.52` | **Room:** `2.6.1` | **DataStore:** `1.1.1` | **Coroutines:** `1.9.0`

---

## 2. أوامر البناء والتحقق

### التحقق من إعداد Gradle وبناء نسخة Debug
```bash
./gradlew assembleDebug --no-daemon
```

### تشغيل اختبارات الوحدة (JVM + Android)
```bash
./gradlew testDebugUnitTest :core:common:test :core:pdf-engine:test :core:security:test --no-daemon
```

### فحص Lint
```bash
./gradlew lintDebug --no-daemon
```
