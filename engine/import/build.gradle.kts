import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins { id("plain.jvm.library") }

kotlin { compilerOptions { allWarningsAsErrors = true } }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:sqlite"))
    implementation(project(":core:signposts"))
    implementation(libs.coroutines.core)
    // The judge of the module's own JSON reader (JsonFuzzTests). The app has none of it from here.
    testImplementation(libs.serialization.json)
}

/** SQLite's library for this host, by way of :core:sqlite. */
val hostSQLite = configurations.create("hostSQLite") {
    isCanBeConsumed = false
    dependencies.add(project.dependencies.project(":core:sqlite"))
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
        attribute(Attribute.of("plain.library", String::class.java), "host")
    }
}

tasks.test {
    val folder: FileCollection = files(hostSQLite)
    inputs.files(folder).withPathSensitivity(PathSensitivity.RELATIVE)
    val vector = rootProject.layout.projectDirectory.file("contract/vectors/storage/import.json")
    inputs.file(vector).withPathSensitivity(PathSensitivity.NONE)
    systemProperty("plain.importVector", vector.asFile.path)
    // The heap an app gets on most phones: what an import keeps in memory has to fit there.
    maxHeapSize = "256m"
    // More made files than those of every run: docs/testing.md.
    val fuzz = providers.gradleProperty("plain.fuzz").orNull
    if (fuzz != null) systemProperty("plain.fuzz", fuzz)
    systemProperty("junit.jupiter.execution.timeout.default", if (fuzz == null) "120 s" else "800 s")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
    doFirst { systemProperty("java.library.path", folder.singleFile.path) }
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}
