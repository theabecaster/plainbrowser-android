plugins { alias(libs.plugins.android.library) }

android { namespace = "com.plainbrowser.spike.engine.webview" }

dependencies {
    api(project(":seam"))
    implementation(libs.androidx.webkit)
}
