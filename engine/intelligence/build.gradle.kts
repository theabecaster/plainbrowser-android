plugins { id("plain.android.library") }

dependencies {
    implementation(project(":engine:reader"))
    implementation(project(":engine:web"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:signposts"))
}
