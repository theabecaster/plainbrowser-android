plugins { id("plain.android.library") }

dependencies {
    implementation(project(":engine:cloud-sync"))
    implementation(project(":platform:android"))
}
