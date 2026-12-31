plugins { id("plain.android.library") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    // The rules the pinned iPhone code wrote down, for the tests on a phone.
    sourceSets.getByName("androidTest").assets.directories += rootDir.resolve("contract/vectors/messages").path
}

dependencies {
    implementation(project(":engine:messages"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:messages-core"))
    implementation(project(":core:http"))
    implementation(project(":core:storage"))
    implementation(project(":platform:android"))
    implementation(project(":platform:strings"))
    implementation(libs.coroutines.core)
    implementation(libs.androidx.work)

    androidTestImplementation(project(mapOf("path" to ":core:messages-core", "configuration" to "phoneTables")))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}
