plugins { id("plain.android.compose") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
}

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:signposts"))
    implementation(project(":engine:import"))
    implementation(project(":ui:design-system-compose"))
    implementation(project(":ui:design-system"))
    implementation(project(":ui:scanner"))
    implementation(project(":platform:strings"))
    implementation(libs.compose.material3)
    implementation(libs.coroutines.core)

    testImplementation(libs.junit4)

    // The window of the tests on a phone.
    debugApi(libs.androidx.activity)
    androidTestImplementation(project(":testing:phone"))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}
