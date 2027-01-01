buildscript {
    dependencyLocking.lockMode = LockMode.STRICT
    configurations.classpath { resolutionStrategy.activateDependencyLocking() }
}

plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.android.gradlePlugin)
    implementation(libs.kotlin.gradlePlugin)
    implementation(libs.kotlin.composeCompilerGradlePlugin)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}

dependencyLocking {
    lockAllConfigurations()
    lockMode = LockMode.STRICT
}

// Real builds of a small app: slow, and in need of the Android SDK. scripts/check.sh --lint runs them beside the others.
tasks.register<Test>("appTest") {
    group = "verification"
    description = "Builds a small app for real: packaging, signing, R8 and Kotlin's opt-in."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    inputs.dir("../core/http/src").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files("../app/src", "../core/browser-core/src/main", "../core/signposts/src/main").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("plain.gradleHome", gradle.gradleUserHomeDir.path)
}

tasks.withType<Test>().configureEach {
    val real = name == "appTest"
    useJUnitPlatform { if (real) includeTags("app") else excludeTags("app") }
    // As in every module (plain.jvm.library): a test that JUnit leaves out fails the task.
    systemProperty("junit.platform.discovery.issue.severity.critical", "warning")
    // The time goes into small Gradle builds that wait for each other: a few at once, whatever their class.
    systemProperty("junit.jupiter.execution.parallel.enabled", true)
    systemProperty("junit.jupiter.execution.parallel.mode.default", "concurrent")
    systemProperty("junit.jupiter.execution.parallel.config.strategy", "fixed")
    systemProperty("junit.jupiter.execution.parallel.config.fixed.parallelism", if (real) 2 else 3)
    systemProperty("junit.jupiter.execution.parallel.config.fixed.max-pool-size", if (real) 2 else 3)
    // The tests read the real tables, licences, catalog, composition lists, switches, servers and store links.
    inputs.dir("../gradle").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("composition").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files("../gradle.properties", "../docs/data-safety").withPathSensitivity(PathSensitivity.RELATIVE)
    for (name in listOf("FixedChoices", "FixedChoicesPassport")) {
        inputs.file("../core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/$name.kt").withPathSensitivity(PathSensitivity.RELATIVE)
    }
    systemProperty("plain.gradleDir", file("../gradle").path)
    // What this file names, for the test that holds it against the table: "scope group:artifact".
    // The configurations named kotlin… are the Kotlin plugin's own: it fills them with its compiler.
    systemProperty(
        "plain.buildLogic",
        configurations.filterNot { it.name.startsWith("kotlin") }.flatMap { configuration ->
            val scope = if (configuration.name.startsWith("test")) "test" else "build"
            configuration.dependencies.withType<ExternalDependency>().map { "$scope ${it.group}:${it.name}" }
        }.distinct().sorted().joinToString(","),
    )
}
