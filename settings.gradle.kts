pluginManagement {
    includeBuild("build-logic")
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
}

rootProject.name = "plain"

// Every module, from the one list that also holds the layer rules.
providers.fileContents(layout.settingsDirectory.file("gradle/modules.tsv")).asText.get().lines()
    .filter { it.startsWith(":") }.forEach { include(it.substringBefore('\t')) }
