plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.wathiq.pdfstudio.feature.reader"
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
    implementation(project(":core:pdfium-android"))
    implementation(project(":core:storage"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.coroutines.android)
    // Gemini Nano on-device (AICore). minSdk 26 library; the app
    // keeps minSdk 24 via manifest override and runtime SDK guards.
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    // Built-in OCR inside Wathiq AI for missing/garbled text layers;
    // same engine/data as the OCR tool (assets ship via organizer).
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")

    testImplementation(libs.junit)
}
