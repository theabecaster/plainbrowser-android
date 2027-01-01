plugins { id("plain.android.library") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
    // What the pinned iPhone paints, read by tests on the JVM and on a phone.
    sourceSets.named("test") { kotlin.directories += "src/test/shared/kotlin" }
    sourceSets.named("androidTest") {
        kotlin.directories += "src/test/shared/kotlin"
        assets.directories += rootDir.resolve("contract/vectors/browser").path
        assets.directories += rootDir.resolve("contract-android/paper").path
        assets.directories += rootDir.resolve("parity/held").path
    }
}

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:signposts"))
    implementation(libs.coroutines.core)

    testImplementation(libs.junit4)

    // The pictures that a canvas paints.
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}

// The iPhone's colours, motion and paper and the table of glyphs: a new one runs the tests again.
tasks.withType<Test>().configureEach {
    inputs.files(rootDir.resolve("contract/generated/palette.json"), rootDir.resolve("contract/generated/motion.json"), rootDir.resolve("contract/vectors/browser/paper-tile.json"), rootDir.resolve("contract/vectors/browser/system-colors.json"), rootDir.resolve("parity/held/vectors/browser/splash.json"), rootDir.resolve("parity/held/vectors/browser/splash-pictures.json"), rootDir.resolve("scripts/glyphs.tsv"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(fileTree("src/main/res"), fileTree("src/main/assets")).withPathSensitivity(PathSensitivity.RELATIVE)
}
