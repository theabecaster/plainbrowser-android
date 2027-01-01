plugins { id("plain.android.library") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
}

dependencies {
    implementation(project(":engine:web"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:signposts"))
    implementation(project(":ui:design-system"))
    implementation(project(":platform:strings"))
    implementation(libs.coroutines.core)

    testImplementation(libs.junit4)

    // The gallery in a window of its own, on a phone.
    androidTestImplementation(project(":testing:phone"))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.activity)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}
