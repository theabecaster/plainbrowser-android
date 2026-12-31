// The measurements of the spike SP-3 (docs/research/sp3-sqlite-2026-12-27.md): a build of its own, not a module of the app, and
// gone once the Pixel has run them. What they measure are the app's own modules, :core:sqlite and :core:sqlite-native.
// Run it with the repository's wrapper: ./gradlew -p spikes/sp3-sqlite :bench:run
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        google { mavenContent { includeGroupByRegex("androidx\\..*") } }
    }
    versionCatalogs {
        create("libs") {
            from(files("../../gradle/libs.versions.toml"))
            plugin("kotlin-jvm", "org.jetbrains.kotlin.jvm").versionRef("kotlin")
            // The runner-up of plan 01, 2.8. Not in the repository's catalog, and only bench may use it.
            library("androidx-sqlite-bundled", "androidx.sqlite:sqlite-bundled-jvm:2.7.1")
        }
    }
}

rootProject.name = "sp3-sqlite"
include("bench")
includeBuild("../..") {
    dependencySubstitution {
        substitute(module("plain:sqlite")).using(project(":core:sqlite"))
        substitute(module("plain:sqlite-native")).using(project(":core:sqlite-native"))
    }
}
