plugins { id("plain.android.library") }

webScripts()
pageTestCertificate()

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    // Several of the test libraries bring the same texts along.
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
}

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":engine:web"))
    implementation(project(":engine:content-blocking"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.webkit)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
    androidTestImplementation(project(":core:http"))
    androidTestImplementation(project(":platform:android"))
    androidTestImplementation(project(":testing:phone"))
    androidTestImplementation(project(":testing:web-contract"))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
