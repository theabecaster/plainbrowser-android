import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject

// SQLite's source, the JNI binding, and the library they make: for this host, for the sanitizer, for the phone and for an
// x86_64 emulator. Another module asks for one of them by the attribute plain.library (:core:sqlite, :platform:android).
plugins { id("plain.jvm.library") }

kotlin { compilerOptions { allWarningsAsErrors = true } }

// Our own stand-in for an annotation of Android: known to the compiler, no dependency of the module, and not shipped.
val annotations = sourceSets.create("annotations")
tasks.compileKotlin { libraries.from(annotations.output) }

/** Configures and builds the CMake project of src/main/c. */
abstract class NativeBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val cmakeProject: DirectoryProperty
    /** Null for a library of this host. */
    @get:Input @get:Optional abstract val abi: Property<String>
    @get:Input abstract val options: ListProperty<String>
    @get:Input abstract val cmakeVersion: Property<String>
    @get:Input abstract val ndkVersion: Property<String>
    @get:Internal abstract val sdk: Property<String>
    @get:Input abstract val javaHome: Property<String>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun build() {
        val bin = File(sdk.get(), "cmake/${cmakeVersion.get()}/bin")
        val ndk = File(sdk.get(), "ndk/${ndkVersion.get()}")
        for (folder in listOfNotNull(bin, ndk.takeIf { abi.isPresent })) {
            if (!folder.isDirectory) throw GradleException("SQLite's library needs $folder, and this machine has none (docs/development.md, \"Native code\")")
        }
        val phone = if (!abi.isPresent) emptyList()
        else listOf("-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake", "-DANDROID_ABI=${abi.get()}")
        val made = output.get().asFile
        exec.exec {
            commandLine(
                listOf(
                    "$bin/cmake", "-S", cmakeProject.get().asFile.path, "-B", made.path, "-G", "Ninja",
                    "-DCMAKE_MAKE_PROGRAM=$bin/ninja", "-DJAVA_HOME=${javaHome.get()}",
                ) + phone + options.get(),
            )
        }
        exec.exec { commandLine("$bin/cmake", "--build", made.path) }
        if (abi.isPresent) checkAlignment(File(made, "libplainsqlite.so"))
    }

    /** A phone with 16 KB pages does not load a library whose segments are aligned to less. */
    private fun checkAlignment(library: File) {
        val elf = ByteBuffer.wrap(library.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val headers = elf.getLong(32).toInt()
        val size = elf.getShort(54).toInt()
        val loaded = (0 until elf.getShort(56)).map { headers + it * size }.filter { elf.getInt(it) == 1 }.map { elf.getLong(it + 48) }
        if (loaded.isEmpty() || loaded.any { it < 0x4000 }) throw GradleException("$library is not made for 16 KB pages: its segments are aligned to $loaded")
    }
}

fun library(name: String, abi: String?, vararg options: String) {
    val build = tasks.register<NativeBuild>("build${name.replaceFirstChar { it.uppercase() }.replace("-", "")}Library") {
        group = "build"
        description = "Builds SQLite's library: $name."
        sources.from("src/main/c", "src/faults/c")
        cmakeProject = layout.projectDirectory.dir("src/main/c")
        this.abi = abi
        this.options = options.toList()
        cmakeVersion = libs.versions.cmake
        ndkVersion = libs.versions.ndk
        sdk = providers.environmentVariable("ANDROID_HOME")
        javaHome = providers.environmentVariable("JAVA_HOME")
        output = layout.buildDirectory.dir("native/$name")
    }
    configurations.consumable("${name}Library") {
        attributes {
            // Never a match for a class path.
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
            attribute(Attribute.of("plain.library", String::class.java), name)
        }
        outgoing.artifact(build.flatMap { it.output })
    }
}

val android = arrayOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_PLATFORM=android-${PlainSdk.MIN}")
library("host", null, "-DCMAKE_BUILD_TYPE=Release")
library("sanitized", null, "-DCMAKE_BUILD_TYPE=Debug", "-DPLAIN_SANITIZE=address,undefined")
library("arm64-v8a", "arm64-v8a", *android)
library("x86_64", "x86_64", *android)
