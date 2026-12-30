pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // JitPack serves only the Tesseract4Android OCR engine. The
        // content filter restricts it to the cz.adaptech group tree
        // (cz.adaptech and cz.adaptech.tesseract4android, where the
        // actual AAR lives) so no other dependency can resolve from
        // JitPack.
        maven {
            url = uri("https://jitpack.io")
            content {
                includeGroupByRegex("cz\\.adaptech(\\..*)?")
            }
        }
    }
}

rootProject.name = "WathiqPdfStudio"

include(":app")
include(":core:common")
include(":core:designsystem")
include(":core:database")
include(":core:storage")
include(":core:pdf-engine")
include(":core:pdfium-android")
include(":core:security")
include(":feature:home")
include(":feature:reader")
include(":feature:organizer")
include(":feature:settings")
include(":feature:history")
