plugins { id("plain.android.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:signposts"))
}
