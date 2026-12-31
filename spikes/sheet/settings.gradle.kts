// The sheet spike SP-11 (docs/plan/06, 7.2; docs/plan/03, 6.6 risk 4): a build of its own, not a module of the app. Thrown away after the decision.
// Run it with the repository's wrapper: ./gradlew -p spikes/sheet assembleMeasure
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
            plugin("kotlin-jvm", "org.jetbrains.kotlin.jvm").versionRef("kotlin")
            plugin("kotlin-compose", "org.jetbrains.kotlin.plugin.compose").versionRef("kotlin")
            plugin("android-application", "com.android.application").versionRef("agp")
        }
    }
}

rootProject.name = "sheet-spike"
