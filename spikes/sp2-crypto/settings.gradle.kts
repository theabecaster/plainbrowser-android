// The spike SP-2 (docs/research/sp2-crypto-2026-12-27.md): a build of its own, not a module of the app.
// Run it with the repository's wrapper: ./gradlew -p spikes/sp2-crypto check
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories { mavenCentral() }
    versionCatalogs {
        create("libs") {
            from(files("../../gradle/libs.versions.toml"))
            // The versions are the catalog's. It has no alias for these two, because the app does not use them this way.
            plugin("kotlin-jvm", "org.jetbrains.kotlin.jvm").versionRef("kotlin")
            library("conscrypt-openjdk", "org.conscrypt", "conscrypt-openjdk-uber").versionRef("conscrypt")
        }
    }
}

rootProject.name = "sp2-crypto"
