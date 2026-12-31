plugins { id("plain.android.compose") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:messages-core"))
    implementation(project(":core:signposts"))
    implementation(project(":engine:messages"))
    implementation(project(":engine:nearby"))
    implementation(project(":ui:scanner"))
    implementation(project(":ui:design-system-compose"))
    implementation(project(":ui:design-system"))
    implementation(project(":platform:strings"))
}
