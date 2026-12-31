plugins { id("plain.android.library") }

dependencies {
    // For Hands alone, whose users have it: every module with a test on a phone would get it else.
    compileOnly(libs.androidx.test.uiautomator)
    implementation(libs.androidx.test.runner)
    // Its assumptions skip a test.
    implementation(libs.junit4)
    testImplementation(libs.junit4)
}
