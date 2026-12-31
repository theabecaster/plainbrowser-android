plugins { id("plain.android.test") }

dependencies {
    implementation(project(":testing:phone"))
    implementation(project(":testing:support"))
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.extJunit)
    implementation(libs.androidx.test.uiautomator)
}
