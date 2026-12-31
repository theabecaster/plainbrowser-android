plugins { id("plain.android.compose") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
}

dependencies {
    implementation(project(":ui:design-system"))
    implementation(project(":core:browser-core"))
    implementation(libs.compose.material3)

    // The window of the token samples (src/debug) and of the tests on a phone: Compose needs one that has a lifecycle.
    debugApi(libs.androidx.activity)

    testImplementation(libs.junit4)
    androidTestImplementation(project(":testing:phone"))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}
