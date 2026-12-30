import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.wathiq.pdfstudio.core.pdfium"
    compileSdk = 35
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-Wall", "-Wextra")
            }
        }
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // Keep .so files uncompressed and page-aligned in the APK/AAB so
            // 16KB page-size devices can map them directly.
            useLegacyPackaging = false
        }
    }
}

/**
 * Copies the pinned upstream `licenses/` directory (single source of truth,
 * see PDFIUM_VERSION.md) into generated assets as `licenses/pdfium/…`, so
 * the whole directory ships inside the APK/AAB and is shown by the in-app
 * third-party notices screen without duplicating any licence file in the
 * repository. A plain `assets.srcDir("licenses")` cannot do this: it would
 * place the files at the assets root instead of under `licenses/pdfium/`.
 */
abstract class CopyPdfiumLicensesTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copyLicenses() {
        val source = inputDir.get().asFile
        val target = outputDir.get().asFile.resolve("licenses/pdfium")
        target.deleteRecursively()
        target.mkdirs()
        source.walkTopDown()
            .filter { it.isFile }
            .forEach { file ->
                val destination = target.resolve(file.relativeTo(source).path)
                destination.parentFile?.mkdirs()
                file.copyTo(destination, overwrite = true)
            }
    }
}

extensions.configure<LibraryAndroidComponentsExtension> {
    onVariants { variant ->
        val copyTask = tasks.register<CopyPdfiumLicensesTask>(
            "copyPdfiumLicenses${variant.name.replaceFirstChar { it.uppercase() }}"
        ) {
            inputDir.set(layout.projectDirectory.dir("licenses"))
            outputDir.set(
                layout.buildDirectory.dir("generated/pdfiumLicensesAssets/${variant.name}")
            )
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            copyTask,
            CopyPdfiumLicensesTask::outputDir
        )
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:pdf-engine"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
}
