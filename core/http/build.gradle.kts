plugins { id("plain.jvm.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:signposts"))
    implementation(libs.coroutines.core)
    implementation(libs.okhttp)
}
