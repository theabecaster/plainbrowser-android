plugins {
    id("com.android.library")
}

plainModule()
plainAndroid(android)

// Tests on a phone run against the debug build. With this switch they run against the release build: what a call costs there, and that the
// debug-only guards are gone (docs/testing.md).
if (providers.gradleProperty("plain.releaseTests").orNull == "true") {
    android.testBuildType = "release"
    android.buildTypes.getByName("release").signingConfig = android.signingConfigs.getByName("debug")
}

tasks.named("plainLint") { dependsOn("lint") }
