plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17; allWarningsAsErrors = true } }

application { mainClass = "com.plainbrowser.spike.server.MainKt" }

dependencies {
    implementation(libs.serialization.json)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}

// The exported iOS pages: contract/test-pages/ once it is on dev, or another checkout's with -Pspike.pages=<folder>.
val pages = providers.gradleProperty("spike.pages").map { rootDir.resolve(it) }.getOrElse(rootDir.resolve("../../contract/test-pages"))

tasks.test {
    systemProperty("spike.own", rootDir.resolve("pages").path)
    systemProperty("spike.pages", pages.path)
    inputs.dir(rootDir.resolve("pages"))
    inputs.files(fileTree(pages))
    testLogging { events("failed", "skipped") }
}
