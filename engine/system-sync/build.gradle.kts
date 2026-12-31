import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins { id("plain.android.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:shared"))
    implementation(project(":core:signposts"))
    implementation(libs.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}

/** SQLite's library for this host, by way of :core:sqlite: the tests follow a real database. */
val hostSQLite = configurations.create("hostSQLite") {
    isCanBeConsumed = false
    dependencies.add(project.dependencies.project(":core:sqlite"))
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
        attribute(Attribute.of("plain.library", String::class.java), "host")
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    val folder: FileCollection = files(hostSQLite)
    inputs.files(folder).withPathSensitivity(PathSensitivity.RELATIVE)
    // A mutant run gives up sooner: a mutant that stops something would hold the test Mac for minutes.
    if (providers.gradleProperty("plain.withoutTiming").orNull == "true") systemProperty("plain.waitSeconds", "3")
    systemProperty("junit.jupiter.execution.timeout.default", "60 s")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
    doFirst { systemProperty("java.library.path", folder.singleFile.path) }
    testLogging { exceptionFormat = TestExceptionFormat.FULL }
}
