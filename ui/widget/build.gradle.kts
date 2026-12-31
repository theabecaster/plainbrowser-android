plugins { id("plain.android.library") }

dependencies {
    implementation(project(":core:shared"))
    implementation(project(":ui:design-system"))
    implementation(project(":platform:strings"))
}
