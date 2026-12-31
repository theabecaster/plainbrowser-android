// The engine spike SP-1 (docs/plan/02, step 7.0 and section 6.1): a build of its own, not a module of the app.
// Run it with the repository's wrapper: ./gradlew -p spikes/engine checkSpike
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../../gradle/libs.versions.toml"))
            // The versions are the catalog's; the app names these plugins in build-logic instead.
            plugin("kotlin-jvm", "org.jetbrains.kotlin.jvm").versionRef("kotlin")
            plugin("android-application", "com.android.application").versionRef("agp")
            plugin("android-library", "com.android.library").versionRef("agp")
        }
    }
}

rootProject.name = "engine-spike"
include(":blocker", ":seam", ":webview", ":server", ":app", ":eye", ":feel")
