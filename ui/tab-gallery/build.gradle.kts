plugins { id("plain.android.library") }

dependencies {
    implementation(project(":engine:web"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:signposts"))
    implementation(project(":ui:design-system"))
    implementation(project(":platform:strings"))
}
