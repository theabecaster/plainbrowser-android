plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
}

plainModule()
plainKotlin()

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(catalog.findLibrary("junit-jupiter").get())
    testRuntimeOnly(catalog.findLibrary("junit-platformLauncher").get())
}

// A test of a time limit says something about the machine too: the mutant runs leave those out (docs/testing.md).
val withoutTiming = providers.gradleProperty("plain.withoutTiming").orNull == "true"
tasks.withType<Test>().configureEach {
    useJUnitPlatform { if (withoutTiming) excludeTags("timing") }
    // JUnit leaves out a test that returns a value, or is private, with no more than a warning. Here a warning of that kind fails the task.
    systemProperty("junit.platform.discovery.issue.severity.critical", "warning")
    // Without this the console names the exception alone, and not the method that was left out.
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
