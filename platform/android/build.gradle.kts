import javax.inject.Inject

plugins { id("plain.android.library") }

android {
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    // Several of the test libraries bring the same texts along.
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
}

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:signposts"))
    implementation(project(":core:shared"))
    implementation(libs.coroutines.core)
    implementation(libs.androidx.lifecycle.process)

    testImplementation(libs.junit4)
    androidTestImplementation(project(":testing:phone"))
    androidTestImplementation(project(":core:sqlite"))
    androidTestImplementation(project(mapOf("path" to ":core:sqlite", "configuration" to "deviceTests")))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
    androidTestImplementation(libs.junit.platformLauncher)
}

/** Puts native libraries where the Android plugin looks for them: one folder for each kind of processor. */
abstract class PackLibraries @Inject constructor(private val files: FileSystemOperations) : DefaultTask() {
    @get:Internal abstract val libraries: MapProperty<String, FileCollection>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) val found get() = libraries.get().values
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun pack() {
        val all = libraries.get()
        files.sync {
            into(output)
            all.forEach { (abi, folder) -> from(folder) { include("*.so"); into(abi) } }
        }
    }
}

val sqlite = listOf("arm64-v8a", "x86_64").associateWith { abi ->
    configurations.create("$abi-SQLite") {
        isCanBeConsumed = false
        dependencies.add(project.dependencies.project(":core:sqlite-native"))
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
            attribute(Attribute.of("plain.library", String::class.java), abi)
        }
    }
}

// SQLite's library goes into every app that has this module, and into this module's own tests.
androidComponents.onVariants { variant ->
    // Phones are arm64. The emulators of a Linux machine are not, and only a debug build runs there.
    val abis = if (variant.buildType == "debug") listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a")
    val pack = tasks.register<PackLibraries>("pack${variant.name.replaceFirstChar { it.uppercase() }}Libraries") {
        libraries = abis.associateWith { files(sqlite.getValue(it)) }
    }
    variant.sources.jniLibs!!.addGeneratedSourceDirectory(pack, PackLibraries::output)
}
