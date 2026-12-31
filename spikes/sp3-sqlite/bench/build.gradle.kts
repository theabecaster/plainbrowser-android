import java.util.zip.CRC32

// The measurements of SP-3. Thrown away with the spike.
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17; allWarningsAsErrors = true } }

dependencies {
    implementation("plain:sqlite")
    implementation("plain:sqlite-native")
    implementation(libs.coroutines.core)
    implementation(libs.androidx.sqlite.bundled)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}

tasks.test { useJUnitPlatform() }

application { mainClass = "com.plainbrowser.bench.sqlite.MainKt" }

/** One of the libraries that :core:sqlite-native builds. */
fun library(name: String) = configurations.create("${name}SQLite") {
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
        attribute(Attribute.of("plain.library", String::class.java), name)
    }
    dependencies.add(project.dependencies.create("plain:sqlite-native"))
}

val native: FileCollection = library("host")
val phoneNative: FileCollection = library("arm64-v8a")
val data = layout.buildDirectory.dir("data")

tasks.named<JavaExec>("run") {
    inputs.files(native)
    // Which measurements: -Pbench=search,rows. All of them without it.
    val what = providers.gradleProperty("bench").map { it.split(",") }.orElse(emptyList())
    doFirst {
        systemProperty("java.library.path", native.singleFile.path)
        // evict.c, built by hand: only the cold measurements ask for it.
        providers.gradleProperty("evict").orNull?.let { systemProperty("evict", it) }
        args = listOf(data.get().asFile.path) + what.get()
    }
}

// What pixel.sh turns into one dex file: this classpath, with Android's build of the androidx driver instead of the JVM's.
val phone = configurations.create("phone") { isTransitive = false }

dependencies {
    phone("androidx.sqlite:sqlite-bundled-android:2.7.1@aar")
    phone("androidx.sqlite:sqlite-android:2.7.1@aar")
}

tasks.register<Sync>("phoneFiles") {
    into(layout.buildDirectory.dir("phone"))
    from(tasks.jar)
    from(configurations.runtimeClasspath.map { files -> files.filter { !it.name.startsWith("sqlite-bundled-jvm") && !it.name.startsWith("sqlite-jvm") } })
    from(phone.elements.map { files -> files.map { zipTree(it) } }) {
        include("classes.jar", "jni/arm64-v8a/*.so")
        eachFile {
            path = if (name == "classes.jar") "androidx-${CRC32().apply { update(file.readBytes()) }.value}.jar" else name
        }
        includeEmptyDirs = false
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
    from(phoneNative) { include("libplainsqlite.so") }
}
