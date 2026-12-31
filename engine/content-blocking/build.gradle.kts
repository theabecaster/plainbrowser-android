plugins { id("plain.android.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:signposts"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}

// The mutant runs hand plain.withoutTiming to every module; this one has no test of a time limit.
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    inputs.files(fileTree(rootDir.resolve("contract/blocklists")), rootDir.resolve("contract/vectors/browser/blocking-cases.json")).withPathSensitivity(PathSensitivity.RELATIVE)
}

/** What names the trackers for the Privacy Report, the iPhone's own files (TrackerJudge). */
abstract class TrackerFiles : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val files: ConfigurableFileCollection
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun copy() = files.forEach { it.copyTo(output.get().file(it.name).asFile, overwrite = true) }
}
val trackerFiles = tasks.register<TrackerFiles>("trackerFiles") {
    files.from(listOf("trackers.txt", "tracker-exceptions.json").map { rootDir.resolve("contract/blocklists/$it") })
}
androidComponents.onVariants { it.sources.assets!!.addGeneratedSourceDirectory(trackerFiles, TrackerFiles::output) }

// The Rust library and the engine files are made by rust/build.sh, and not by Gradle: not every machine that builds Plain has the Rust for it. They are
// found by tools/blocklists/store.py; -Pplain.blocker=<folder> names others, and -Pplain.blocker=none goes without. Without them this module has its Kotlin
// alone, BlockerNativeTests are reported as skipped, and no app is packaged (build-logic, BlockerFiles.kt).
val named = providers.gradleProperty("plain.blocker").orNull
val built = if (named == "none") null else {
    val tool = "tools/blocklists/" + if (named == null) "store.py" else "identity.py"
    val asked = providers.exec {
        commandLine(listOf("python3", "-B", rootProject.file(tool).path) + if (named == null) listOf("find") else listOf("check", rootProject.file(named).path))
        isIgnoreExitValue = true
    }
    val isFound = asked.result.get().exitValue == 0
    // A folder that somebody names has to be right. All of it is of this checkout, and no file is another than the index says.
    check(isFound || named == null) { asked.standardError.asText.get() }
    if (!isFound) logger.warn("The content blocker is not in this build: ${asked.standardError.asText.get().trim()}")
    if (isFound) named?.let { rootProject.file(it) } ?: file(asked.standardOutput.asText.get().trim()) else null
}
built?.let { folder ->
    android.sourceSets.getByName("main") {
        jniLibs.directories += "$folder/jniLibs"
        assets.directories += "$folder/assets"
    }
    // The library for this computer: a Mac's, unless somebody has built another.
    if (folder.resolve("host/${System.mapLibraryName("plainblocker")}").exists()) tasks.withType<Test>().configureEach {
        inputs.dir(folder).withPropertyName("blocker").withPathSensitivity(PathSensitivity.RELATIVE)
        systemProperty("java.library.path", "$folder/host")
        systemProperty("plain.blocker", "$folder/assets")
    }
}
