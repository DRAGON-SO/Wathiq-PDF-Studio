plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.wathiq.pdfstudio.feature.organizer"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:pdf-engine"))
    implementation(project(":core:security"))
    implementation(project(":core:storage"))
    implementation(project(":core:pdfium-android"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    // CameraX for the document scanner (preview, capture, live
    // boundary analysis). Apache License 2.0; see assets/licenses/.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // OCR engine (Tesseract 5 via Tesseract4Android, standard variant;
    // JitPack, restricted by the content filter in settings.gradle.kts)
    // and on-device translation (ML Kit, Google Maven). Language data
    // and the Arabic font ship as assets; see assets/licenses/.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("com.google.mlkit:translate:17.0.3")

    testImplementation(libs.junit)
}
