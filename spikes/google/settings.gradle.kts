// What Google's closed libraries bring (docs/plan/01, F3.1; SP-6, second half): a build of its own, not a module of the app. Thrown away after the decision.
// Run it with the repository's wrapper, in the job queue: ./gradlew -p spikes/google graphs && python3 spikes/google/driver/graphs.py
pluginManagement {
    includeBuild("../../build-logic")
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
            plugin("kotlin-jvm", "org.jetbrains.kotlin.jvm").versionRef("kotlin")
            plugin("android-application", "com.android.application").versionRef("agp")
        }
    }
}

rootProject.name = "google-spike"
