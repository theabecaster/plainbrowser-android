import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins { id("plain.jvm.library") }

kotlin { compilerOptions { allWarningsAsErrors = true } }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:sqlite"))
    implementation(project(":core:signposts"))
    implementation(libs.coroutines.core)
}

// The stand-in for the Keystore, which the tests of :engine:messages use too.
sourceSets.test { kotlin.srcDir("src/testKeys/kotlin") }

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
    val schema = rootProject.layout.projectDirectory.file("contract/storage/schema.json")
    inputs.file(schema).withPathSensitivity(PathSensitivity.NONE)
    systemProperty("plain.schema", schema.asFile.path)
    val vectors = rootProject.layout.projectDirectory.dir("contract/vectors/storage")
    inputs.dir(vectors).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("plain.vectors", vectors.asFile.path)
    // How many pages the count of what a search reads is made with: -Pplain.pages=100000 prints it.
    providers.gradleProperty("plain.pages").orNull?.let { systemProperty("plain.pages", it) }
    // A mutant run gives up sooner, or a mutant that stops something holds the test Mac for minutes. The unchanged code takes milliseconds to
    // answer a wait, and must pass with these limits first.
    val isMutantRun = providers.gradleProperty("plain.withoutTiming").orNull == "true"
    // More walks than those of every run: -Pplain.walkSeeds=200000 on a test Mac.
    val walks = providers.gradleProperty("plain.walkSeeds").orNull
    if (walks != null) systemProperty("plain.walkSeeds", walks)
    // From this seed on, to see one of them again.
    val first = providers.gradleProperty("plain.walkFrom").orNull
    if (first != null) systemProperty("plain.walkFrom", first)
    systemProperty("junit.jupiter.execution.timeout.default", if (walks != null) "600 s" else if (isMutantRun) "20 s" else "60 s")
    if (isMutantRun) systemProperty("plain.waitSeconds", "3")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
    doFirst { systemProperty("java.library.path", folder.singleFile.path) }
    testLogging {
        showStandardStreams = providers.gradleProperty("plain.pages").isPresent
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}
