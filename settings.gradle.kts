pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // libsu is only published on JitPack.
        maven("https://jitpack.io") {
            content { includeGroupByRegex("com\\.github\\.topjohnwu.*") }
        }
    }
}

rootProject.name = "note8vr"
include(":app")
// Google Cardboard SDK built from source (fetched by scripts/fetch_deps.sh).
include(":cardboard")
