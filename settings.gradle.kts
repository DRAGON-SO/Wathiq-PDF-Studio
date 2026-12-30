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
    }
}

rootProject.name = "WathiqPdfStudio"

include(":app")
include(":core:common")
include(":core:designsystem")
include(":core:database")
include(":core:storage")
include(":core:pdf-engine")
include(":core:security")
include(":feature:home")
include(":feature:reader")
include(":feature:organizer")
include(":feature:settings")
include(":feature:history")
