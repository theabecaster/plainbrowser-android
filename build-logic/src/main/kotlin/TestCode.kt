import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationVariant
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.util.zip.ZipFile

/** The source sets of `:app` that no release build may hold (docs/plan/01, 2.11). */
private val testSets = listOf("measure", "debug", "traffic", "benchmark", "testServer", "fullDebug", "devFullDebug", "trafficFixture")

/** What the debug build has in place of Messages' store until 05's M7.2, seen from `:app`. */
private const val TEST_STORE = "../engine/messages/src/testStore/kotlin"

/** The builds that a test may send to a server of its own, by plain HTTP (AP-026). None of them is a release. */
private val withTestServer = setOf("debug", "traffic")

/** The exception itself. It stands in a module that ships, so a release must have lost it. */
internal const val TEST_SERVER = "com.plainbrowser.core.http.LoopbackServer"
/** The log of what goes to the network, for the traffic session alone. It stands in the same module. */
internal const val NETWORK_LOG = "com.plainbrowser.core.http.NetworkLog"
/** OkHttp brings it for a cookie jar and for a question that Plain never asks (`sourceRules`). */
internal const val SUFFIX_LIST = "PublicSuffixDatabase.list"

/** Joins the source set `measure` to every build but release, and looks at each finished shrunk app for what tests alone may use. */
internal fun Project.testCode(variant: ApplicationVariant, switches: Switches) {
    val release = variant.buildType == "release" || variant.buildType == PREVIEW
    val measure = file("src/measure")
    if (!release && measure.isDirectory) variant.sources.apply {
        kotlin!!.addStaticSourceDirectory("src/measure/kotlin")
        if (measure.resolve("res").isDirectory) res!!.addStaticSourceDirectory("src/measure/res")
        manifests.addStaticManifestFile("src/measure/AndroidManifest.xml")
    }
    if (variant.buildType == PREVIEW && file("src/release/kotlin").isDirectory) variant.sources.kotlin!!.addStaticSourceDirectory("src/release/kotlin")
    if (variant.buildType == "traffic" && switches.trafficFixture) variant.sources.apply {
        kotlin!!.addStaticSourceDirectory("src/trafficFixture/kotlin")
        manifests.addStaticManifestFile("src/trafficFixture/AndroidManifest.xml")
    }
    val server = "src/${if (variant.buildType in withTestServer) "testServer" else "ownServer"}/kotlin"
    if (file(server).isDirectory) variant.sources.kotlin!!.addStaticSourceDirectory(server)
    if (variant.productFlavors.any { it.second == "full" }) {
        val ours = if (variant.buildType == "debug") listOf("src/fullDebug/kotlin", TEST_STORE) else listOf("src/fullShipped/kotlin")
        ours.filter { file(it).isDirectory }.forEach { variant.sources.kotlin!!.addStaticSourceDirectory(it) }
        val manifest = file("src/fullDebug/AndroidManifest.xml")
        if (variant.buildType == "debug" && manifest.isFile) variant.sources.manifests.addStaticManifestFile("src/fullDebug/AndroidManifest.xml")
    }
    if (variant.buildType == "debug" || !measure.isDirectory) return
    val name = variant.name.replaceFirstChar { it.uppercase() }
    val verify = tasks.register("verifyTestCode$name", VerifyTestCode::class.java) {
        build.set(variant.name)
        expected.set(!release)
        apps.from(variant.artifacts.get(SingleArtifact.APK))
        if (release) mapping.from(variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE))
        sources.from(testSources())
    }
    tasks.configureEach { if (this.name == "package$name") finalizedBy(verify) }
}

/** The files that declare the classes of the tests. */
internal fun Project.testSources() = (testSets.map { "src/$it" } + TEST_STORE).map { set -> fileTree(set) { include("**/*.kt") } }

/** Looks at the finished APK. A bundle gets the same look before it is handed out (`NativeTrafficCheck`). */
abstract class VerifyTestCode : DefaultTask() {
    @get:Input abstract val build: Property<String>
    @get:Input abstract val expected: Property<Boolean>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val apps: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val mapping: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection

    @TaskAction fun check() {
        val found = apps.asFileTree.files.filter { it.extension == "apk" }
        if (found.isEmpty()) return // the packaging failed, and says why
        logger.lifecycle(lookForTestCode(build.get(), expected.get(), found, mapping.files, sources.files))
    }
}

/**
 * Reads the finished app, not the sources: a release build holds nothing of the tests, and the same look finds them in the measured builds. Fails, or
 * says what it saw.
 */
internal fun lookForTestCode(build: String, expected: Boolean, found: List<File>, mapping: Set<File>, sources: Set<File>): String {
    val classes = sources.flatMap { classesOf(it.name, it.readText()) }.toSet() + TEST_SERVER + NETWORK_LOG
    for (app in found) {
        val entries = entriesOf(app)
        entries.keys.firstOrNull { it.endsWith(SUFFIX_LIST) }?.let { throw GradleException("${app.name} holds $it, which nobody reads: ignoreAssetsPatterns should leave it out") }
        val traces = testTraces(entries, classes)
        if (expected) {
            val missing = TEST_WORDS.keys - traces.keys
            if (missing.isNotEmpty()) throw GradleException("${app.name} should hold the tests' ${missing.joinToString()}: the look at release builds would miss them too")
        } else if (traces.isNotEmpty()) {
            throw GradleException("${app.name} holds what only tests may use:\n" + traces.entries.joinToString("\n") { "  - ${it.key} in ${it.value}" })
        }
    }
    if (!expected) {
        // R8 renames, so a class shows in the app under another name; its list of names still has the old one.
        val map = mapping.filter { it.isFile }.associate { it.name to it.readBytes() }
        val kept = testTraces(map, classes)
        if (map.isEmpty()) throw GradleException("$build: R8 left no list of names, so nothing tells which classes it kept")
        if (kept.isNotEmpty()) throw GradleException("$build keeps ${kept.keys.joinToString()}")
    }
    return "$build: ${if (expected) "the tests' code is in and found" else "none of the ${classes.size} classes of the tests and none of their words"}"
}

private fun entriesOf(app: File): Map<String, ByteArray> = ZipFile(app).use { zip ->
    zip.entries().asSequence().filter { !it.isDirectory }.associate { it.name to zip.getInputStream(it).readBytes() }
}

/** The words of the tests' door and its probes. */
internal val TEST_WORDS = mapOf(
    "a launch argument" to Regex("(?<![A-Za-z0-9])-Plain[A-Z]"),
    "plain.args" to Regex("""plain\.args"""),
    "TestEntry" to Regex("TestEntry"),
    "plainTestIsolation" to Regex("plainTestIsolation"),
    "store:ready" to Regex("store:ready"),
)

/** The full names of the classes that a Kotlin file declares, the one of its loose functions too. */
internal fun classesOf(name: String, text: String): List<String> {
    val folder = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.plus(".").orEmpty()
    val declared = Regex("""^(?:[a-z]+ )*(?:class|object|interface) (\w+)""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] }
    return (declared + "${name.removeSuffix(".kt")}Kt").map { folder + it }.toList()
}

/** What of the tests stands in [files], each with the first file it was found in. Texts are looked for as Android writes them, in one or two bytes a letter. */
internal fun testTraces(files: Map<String, ByteArray>, classes: Set<String>): Map<String, String> {
    val words = TEST_WORDS + classes.associateWith { Regex(it.replace(".", "[./]") + """(?![\w])""") }
    val found = linkedMapOf<String, String>()
    for ((name, bytes) in files) {
        val narrow = String(bytes, Charsets.ISO_8859_1)
        val texts = listOf(narrow, narrow.replace("\u0000", ""))
        for ((word, look) in words) if (word !in found && texts.any(look::containsMatchIn)) found[word] = name
    }
    return found
}
