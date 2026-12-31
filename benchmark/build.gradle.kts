plugins { id("plain.android.test") }

dependencies {
    implementation(project(":testing:support"))
    implementation(project(":testing:phone"))
    implementation(project(":core:browser-core"))
    implementation(libs.androidx.benchmark.macro)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.extJunit)
    implementation(libs.androidx.test.uiautomator)
}

// The sections and the names of the numbers, for Budgets.
android.sourceSets.named("main") { assets.directories.add(rootDir.resolve("perf").path) }
