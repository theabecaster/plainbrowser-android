plugins { id("plain.android.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":engine:web"))
    implementation(project(":testing:support"))
    implementation(libs.coroutines.android)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
