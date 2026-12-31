plugins {
    id("plain.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

dependencies {
    val bom = platform(catalog.findLibrary("compose-bom").get())
    implementation(bom)
    androidTestImplementation(bom)
    // Material alone asks for an old one, which only the release would then get: back gestures and restored state are its work.
    constraints { implementation(catalog.findLibrary("androidx-activity").get()) }
}
