plugins { id("plain.android.compose") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:signposts"))
    implementation(project(":ui:soundtrack"))
    implementation(project(":ui:design-system-compose"))
    implementation(project(":ui:design-system"))
    implementation(project(":platform:strings"))
}
