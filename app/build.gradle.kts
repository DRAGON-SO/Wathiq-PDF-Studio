import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
}

// Release signing lives OUTSIDE the repository. The properties file is
// located via the WATHIQ_SIGNING_PROPERTIES environment variable, or by
// default at ../../signing/signing.properties relative to the project root
// (i.e. beside the checkout's parent, never inside it). Expected keys:
// storeFile (absolute, or relative to the properties file), storePassword,
// keyAlias, keyPassword. If the file is absent the build still works:
// release is left unsigned and debug keeps the default debug key. See
// docs/UPDATE_RELEASE.md.
val signingPropertiesFile: File =
    System.getenv("WATHIQ_SIGNING_PROPERTIES")
        ?.takeIf { it.isNotBlank() }
        ?.let { rootProject.file(it) }
        ?: rootProject.file("../../signing/signing.properties")
val hasReleaseSigning: Boolean = signingPropertiesFile.isFile
val signingProperties = Properties().apply {
    if (hasReleaseSigning) {
        signingPropertiesFile.inputStream().use { load(it) }
    } else {
        logger.warn(
            "Wathiq: no signing properties at ${signingPropertiesFile.path}; " +
                "release will be unsigned and debug will use the default debug key."
        )
    }
}
fun signingProperty(name: String): String =
    signingProperties.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: throw GradleException(
            "Wathiq: signing properties file ${signingPropertiesFile.path} is missing '$name'."
        )

android {
    namespace = "com.wathiq.pdfstudio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.wathiq.pdfstudio"
        minSdk = 24
        targetSdk = 35
        versionCode = 8
        versionName = "1.0.6"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // 64-bit only: every shipped native engine (PDFium,
            // Tesseract, ML Kit Translate) carries a 16KB-page-aligned
            // (ELF LOAD align 0x4000) arm64-v8a/x86_64 build, while the
            // 32-bit armeabi-v7a/x86 copies add ~51.5 MiB of uncompressed
            // .so to a universal APK for devices/emulators this app no
            // longer targets. x86_64 is kept for emulators/Chromebooks.
            // Library modules still build all four ABIs; this filter
            // only limits what the app packages.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                val storeFilePath = signingProperty("storeFile")
                val storeFileCandidate = File(storeFilePath)
                storeFile = if (storeFileCandidate.isAbsolute) {
                    storeFileCandidate
                } else {
                    File(signingPropertiesFile.parentFile, storeFilePath)
                }
                storePassword = signingProperty("storePassword")
                keyAlias = signingProperty("keyAlias")
                keyPassword = signingProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Sign debug builds with the release key when it is available,
            // so a debug build can update an installed release build (and
            // vice versa) without an uninstall. Without the key, the
            // default debug key is used as before.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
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
    implementation(project(":core:database"))
    implementation(project(":core:storage"))
    implementation(project(":core:pdf-engine"))
    implementation(project(":core:security"))
    implementation(project(":feature:home"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:organizer"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:history"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
