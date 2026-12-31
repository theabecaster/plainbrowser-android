plugins { id("plain.jvm.library") }

dependencies {
    implementation(project(":engine:messages"))
    testImplementation(project(":testing:support"))
}
