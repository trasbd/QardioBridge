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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

// CHANGED: was "QardioBLE". The project name Gradle and Android Studio show.
rootProject.name = "QardioBridge"
include(":app")
// NEW: code shared with RingBridge, in the trasbd-lib folder. It is a Git submodule, meaning a
// separate repository kept at one exact version. If the folder is empty, run
// "git submodule update --init".
// CHANGED: this said no app code used it yet. Now the logging, permissions and screen do.
include(":trasbd-lib")
 