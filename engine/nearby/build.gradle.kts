plugins { id("plain.android.library") }

dependencies {
    implementation(project(":engine:messages"))
    implementation(project(":core:messages-core"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:http"))
    implementation(project(":core:signposts"))
}
