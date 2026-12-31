plugins { alias(libs.plugins.android.library) }

android { namespace = "com.plainbrowser.spike.engine.seam" }

dependencies {
    api(project(":blocker"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}
