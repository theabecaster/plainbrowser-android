import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationVariant
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

private const val MODULE = ":engine:content-blocking"
private const val LIBRARY = "libplainblocker.so"
private const val MADE_ON = "made-on.txt"
private val engines = listOf("network.engine", "pages.engine", "cookies.engine")

/** All that the app opens by name. `tools/blocklists/identity.py` has looked into them before Gradle takes them. */
private val rules = engines + listOf("index.tsv", "easylist.txt", "easyprivacy.txt", "fanboy-cookiemonster.txt")

/** What ships takes the files of the computer that builds it: a Mac, or for Google Play the runner, whose workflow says `-Pplain.blockerMadeOn=linux`. */
private fun Project.blockerMadeOn() = providers.gradleProperty("plain.blockerMadeOn").getOrElse("mac").also {
    if (it !in setOf("mac", "linux")) throw GradleException("plain.blockerMadeOn is mac or linux, not \"$it\"")
}

/** `-Pplain.blocker=none`: the person who builds says that this app blocks nothing. */
internal fun Project.isWithoutBlocker() = providers.gradleProperty("plain.blocker").orNull == "none"

/**
 * What is wrong with the blocker's files in a build. Without them an app would start and block nothing, and nobody would be told.
 * @param libraries "<abi>/<name>" of every native library
 * @param madeOn the kind of computer that built them, `mac` or `linux`, as build.sh wrote it down
 * @param wanted the kind whose files every build but debug takes
 */
internal fun blockerFaults(isDebug: Boolean, isWithout: Boolean, libraries: Set<String>, assets: Set<String>, madeOn: String?, wanted: String = "mac"): List<String> {
    if (isWithout) return if (isDebug) emptyList() else listOf("only a debug build may be without the blocker: take -Pplain.blocker=none away")
    val processors = if (isDebug) listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a")
    return processors.map { "$it/$LIBRARY" }.filter { it !in libraries }.map { "it has no $it" } + rules.filter { it !in assets }.map { "it has no assets/$it" } +
        listOfNotNull("its files were made on ${madeOn ?: "a computer they do not name"}, and this build takes those of ${if (wanted == "mac") "a Mac" else wanted}: run engine/content-blocking/rust/build.sh on this ${if (wanted == "mac") "Mac" else "computer"}".takeIf { !isDebug && madeOn != wanted })
}

/** The app maps its engines out of the APK, which it can do with an entry that is stored as it is (docs/plan/02, 2.4). */
internal fun packingFaults(apk: File): List<String> = ZipFile(apk).use { zip ->
    engines.filter { zip.getEntry("assets/$it")?.method != ZipEntry.STORED }.map { "${apk.name}: assets/$it is not there as it is, without compression" }
}

/** Nothing is packaged without the blocker, and the finished APK is looked at. An app without the module, as the small ones of the tests, has none to look for. */
internal fun Project.holdsBlocker(variant: ApplicationVariant, name: String) {
    if (rootProject.findProject(MODULE) == null) return
    val isWithout = isWithoutBlocker()
    val required = tasks.register("requireBlocker$name", RequireBlocker::class.java) {
        build.set(variant.name)
        debug.set(variant.buildType == "debug")
        without.set(isWithout)
        wanted.set(blockerMadeOn())
        libraries.set(variant.artifacts.get(SingleArtifact.MERGED_NATIVE_LIBS))
        assets.set(variant.artifacts.get(SingleArtifact.ASSETS))
    }
    val packed = tasks.register("verifyBlocker$name", VerifyBlocker::class.java) { apks.from(variant.artifacts.get(SingleArtifact.APK)) }
    // Said before anything is built, and with --dry-run too.
    val app = path
    if (isWithout && variant.buildType != "debug") gradle.taskGraph.whenReady {
        if (hasTask("$app:requireBlocker$name")) throw GradleException("${variant.name}: ${blockerFaults(isDebug = false, isWithout = true, emptySet(), emptySet(), madeOn = null).single()}")
    }
    tasks.configureEach {
        when (this.name) {
            "package$name" -> {
                dependsOn(required)
                if (!isWithout) finalizedBy(packed)
            }
            "build${name}PreBundle", "package${name}Bundle" -> dependsOn(required)
        }
    }
}

abstract class RequireBlocker : DefaultTask() {
    @get:Input abstract val build: Property<String>
    @get:Input abstract val debug: Property<Boolean>
    @get:Input abstract val without: Property<Boolean>
    @get:Input abstract val wanted: Property<String>
    // Files, not a directory: an app without any library or asset has no such folder, and that is what is to be said.
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val libraries: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val assets: DirectoryProperty

    @TaskAction fun check() {
        val natives = libraries.get().asFileTree.files.map { "${it.parentFile.name}/${it.name}" }.toSet()
        val faults = blockerFaults(debug.get(), without.get(), natives, assets.get().asFile.list().orEmpty().toSet(), assets.get().file(MADE_ON).asFile.takeIf { it.isFile }?.readText()?.trim(), wanted.get())
        if (faults.isNotEmpty()) throw GradleException(
            "${build.get()} and the content blocker:\n" + faults.joinToString("\n") { "  - $it" } +
                "\n`python3 tools/blocklists/store.py find` says where its files should come from (docs/development.md, \"The content blocker's Rust\").",
        )
    }
}

abstract class VerifyBlocker : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val apks: ConfigurableFileCollection

    @TaskAction fun check() {
        val faults = apks.asFileTree.files.filter { it.extension == "apk" }.flatMap(::packingFaults)
        if (faults.isNotEmpty()) throw GradleException(faults.joinToString("\n"))
    }
}
