plugins { id("plain.android.library") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
}

dependencies {
    implementation(project(":engine:web"))
    implementation(project(":engine:content-blocking"))
    implementation(project(":engine:reader"))
    implementation(project(":engine:intelligence"))
    implementation(project(":engine:import"))
    implementation(project(":engine:listen"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:shared"))
    implementation(project(":core:signposts"))
    implementation(project(":ui:design-system"))
    implementation(project(":ui:tab-gallery"))
    implementation(project(":platform:android"))
    implementation(project(":platform:strings"))
    implementation(libs.androidx.window)
    implementation(libs.coroutines.core)

    testImplementation(libs.junit4)

    // The bar in a window of its own, on a phone.
    androidTestImplementation(project(":testing:phone"))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.activity)
    androidTestImplementation(libs.androidx.window.testing)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}
