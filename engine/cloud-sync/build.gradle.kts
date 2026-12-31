plugins { id("plain.jvm.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:http"))
    implementation(project(":core:signposts"))
}
