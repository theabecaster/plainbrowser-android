import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins { id("plain.jvm.library") }

kotlin { compilerOptions { allWarningsAsErrors = true } }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:messages-core"))
    implementation(project(":core:sqlite"))
    implementation(project(":core:storage"))
    implementation(project(":core:shared"))
    implementation(project(":core:http"))
    implementation(project(":core:signposts"))
    implementation(libs.coroutines.core)
    testImplementation(project(mapOf("path" to ":core:messages-core", "configuration" to "phoneTables")))
    testImplementation(project(mapOf("path" to ":core:browser-core", "configuration" to "noFolderFlush")))
}

// A store of the three records in a file, until 05's M7.2 brings the real one. Plain Dev's debug build has it too (app/build.gradle.kts).
sourceSets.test {
    kotlin.srcDir("src/testStore/kotlin")
    // The stand-in for the Keystore.
    kotlin.srcDir(rootDir.resolve("core/storage/src/testKeys/kotlin"))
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
    // The long walks wait for the disk and one another. Never more processes than the job may have workers.
    maxParallelForks = minOf(4, gradle.startParameter.maxWorkerCount)
    val folder: FileCollection = files(hostSQLite)
    inputs.files(folder).withPathSensitivity(PathSensitivity.RELATIVE)
    // What the pinned iPhone code wrote down: a new file there runs the tests again.
    val contract = listOf("contract/vectors/messages", "contract/messages-fixtures", "parity/held/vectors/messages").map { fileTree(rootDir.resolve(it)) }
    inputs.files(contract).withPathSensitivity(PathSensitivity.RELATIVE)
    // More walks than those of every run, and from which seed on: -Pplain.walkSeeds=20000 on a test Mac.
    for (name in listOf("plain.walkSeeds", "plain.walkFrom")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
    // A break is tried on every seventh case of the walks through all orders. The run of every change has all of them.
    if (providers.gradleProperty("plain.withoutTiming").orNull == "true") systemProperty("plain.walkShare", "7")
    systemProperty("junit.jupiter.execution.timeout.default", "60 s")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
    doFirst { systemProperty("java.library.path", folder.singleFile.path) }
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}
