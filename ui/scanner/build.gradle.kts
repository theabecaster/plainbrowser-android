plugins { id("plain.android.library") }

dependencies {
    implementation(project(":platform:android"))
    implementation(project(":ui:design-system"))
    implementation(project(":platform:strings"))
}
