plugins { id("plain.android.library") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    // The library asks Android whether a text is empty.
    testOptions.unitTests.isReturnDefaultValues = true
}

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":engine:messages"))
    implementation(libs.blockstore)
    implementation(libs.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
