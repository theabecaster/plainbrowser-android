import org.gradle.api.tasks.testing.logging.TestExceptionFormat

// The twin of iOS's PlainSQLite. Kotlin only, nothing of Android.
plugins { id("plain.jvm.library") }

kotlin { compilerOptions { allWarningsAsErrors = true } }

dependencies {
    implementation(project(":core:sqlite-native"))
    implementation(project(":core:browser-core"))
    // Whoever handles a DatabaseException sees the CodedError in it.
    api(project(":core:signposts"))
    implementation(libs.coroutines.core)
}

// What GRDB answered, as iOS recorded it: the tests read it on the phone too.
sourceSets.test { resources.srcDir(rootProject.layout.projectDirectory.dir("contract/vectors/sqlite")) }

/** One of the libraries that :core:sqlite-native builds. */
fun library(name: String) = configurations.create("${name}SQLite") {
    isCanBeConsumed = false
    dependencies.add(project.dependencies.project(":core:sqlite-native"))
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
        attribute(Attribute.of("plain.library", String::class.java), name)
    }
}

fun Test.runWith(name: String) {
    val folder: FileCollection = files(library(name))
    inputs.files(folder).withPathSensitivity(PathSensitivity.RELATIVE)
    val contract = rootProject.layout.projectDirectory.dir("contract/vectors")
    inputs.dir(contract.dir("storage")).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("plain.vectors", contract.asFile.path)
    // A lost wakeup would hang for good. On a thread of its own: a blocking wait of this layer cannot be interrupted.
    systemProperty("junit.jupiter.execution.timeout.default", "60 s")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
    doFirst { systemProperty("java.library.path", folder.singleFile.path) }
    jvmArgs("-Xcheck:jni")
    // FaultTests: lets plain_faults.c in.
    environment("PLAIN_SQLITE_FAULTS", "1")
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

tasks.test { runWith("host") }

/** The same tests over the library built with AddressSanitizer and UndefinedBehaviorSanitizer. Needs a Mac. */
tasks.register<Test>("sanitizedTest") {
    group = "verification"
    runWith("sanitized")
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    val runtime = providers.exec { commandLine("xcrun", "clang", "-print-file-name=libclang_rt.asan_osx_dynamic.dylib") }
        .standardOutput.asText.map { it.trim() }
    doFirst {
        // The sanitizer must be in the process before the JVM, which uses SIGSEGV itself.
        environment("DYLD_INSERT_LIBRARIES", runtime.get())
        environment("ASAN_OPTIONS", "handle_segv=0:handle_sigbus=0:allow_user_segv_handler=1:detect_leaks=0:abort_on_error=0:exitcode=99")
        environment("UBSAN_OPTIONS", "halt_on_error=1:print_stacktrace=1")
    }
}

// The same tests for the phone's library, inside the test app of :platform:android: their classes, and a list of them,
// because nothing can look through the classes of an app.
val deviceTestList = tasks.register("deviceTestList") {
    val classes: FileTree = sourceSets.test.get().output.classesDirs.asFileTree.matching { include("**/*Tests.class") }
    val list = layout.buildDirectory.file("device-tests/device-tests.txt")
    inputs.files(classes).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(list)
    doLast {
        val names = sortedSetOf<String>()
        classes.visit { if (!isDirectory) names += path.removeSuffix(".class").replace('/', '.') }
        list.get().asFile.writeText(names.joinToString("\n", postfix = "\n"))
    }
}
val deviceTestJar = tasks.register<Jar>("deviceTestJar") {
    archiveClassifier = "device-tests"
    from(sourceSets.test.get().output, deviceTestList)
}
configurations.consumable("deviceTests") {
    extendsFrom(configurations.testImplementation.get(), configurations.testRuntimeOnly.get())
    outgoing.artifact(deviceTestJar)
}

// The host's library for the tests of :core:storage, which has no business with :core:sqlite-native (gradle/modules.tsv).
val native = configurations.dependencyScope("native")
dependencies.add("native", project(":core:sqlite-native"))
configurations.consumable("hostLibrary") {
    extendsFrom(native.get())
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
        attribute(Attribute.of("plain.library", String::class.java), "host")
    }
}
