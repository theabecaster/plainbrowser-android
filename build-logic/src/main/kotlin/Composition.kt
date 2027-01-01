import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.w3c.dom.Element
import java.security.MessageDigest
import javax.xml.parsers.DocumentBuilderFactory

/** The Gradle properties that decide, beside the edition, what closed code a build holds (docs/plan/01, 2.4). */
data class Switches(val mlkit: Boolean, val cast: Boolean, val referrerSpike: Boolean, val phone: Boolean = false, val trafficFixture: Boolean = false, val profile: Boolean = false) {
    companion object {
        private val NAMES = setOf(
            "plain.mlkit", "plain.cast", "plain.referrerSpike", "plain.phone", "plain.versionName", "plain.versionCode",
            "plain.releaseTests",
            "plain.uitests",
            "plain.withoutTiming",
            "plain.walkFrom", "plain.walkSeeds", "plain.fuzz", "plain.eventOrders", "plain.tabOrders", "plain.loadOrders",
            "plain.pages",
            "plain.blocker", "plain.blockerMadeOn",
            "plain.trafficFixture",
            "plain.profile",
            "plain.playEdition",
        )

        fun of(project: Project): Switches {
            // A misspelt switch would leave its default in force and say nothing.
            project.providers.gradlePropertiesPrefixedBy("plain.").get().keys.firstOrNull { it !in NAMES }
                ?.let { throw GradleException("$it is not a switch of this build; it knows ${NAMES.joinToString()}") }
            fun on(name: String) = when (val value = project.providers.gradleProperty(name).orNull) {
                null, "false" -> false
                "true" -> true
                else -> throw GradleException("$name is true or false, not \"$value\"")
            }
            return Switches(on("plain.mlkit"), on("plain.cast"), on("plain.referrerSpike"), on("plain.phone"), on("plain.trafficFixture"), on("plain.profile"))
        }
    }
}

data class Composition(val edition: String, val switches: Switches) {
    /** The lists that add up to what this build may hold, in `build-logic/composition/`. */
    val lists = listOfNotNull(
        "$edition-mlkit-${if (switches.mlkit) "on" else "off"}.txt",
        "cast.txt".takeIf { switches.cast },
        "referrer-spike.txt".takeIf { switches.referrerSpike },
    )
    val name = "$edition, ML Kit ${onOff(switches.mlkit)}, Cast ${onOff(switches.cast)}" + if (switches.referrerSpike) ", referrer spike" else ""

    private fun onOff(on: Boolean) = if (on) "on" else "off"
}

/** What is in a build: "group:artifact", ":module", "file:<name>" of files that no repository knows, "native:<name>.so". */
data class Contents(val libraries: Set<String>, val projects: Set<String>, val files: Set<String>, val natives: Set<String>)

/** The rules of docs/plan/01, 2.4 "What the composition check asserts", without Gradle. */
class CompositionRules(modules: String, table: String, licenses: String) {
    private val listed = LayerRules(modules, "").rows.values.filter { it.listed }.map { it.path }
    private val dependencies = DependencyRules(table, "", licenses)

    fun isClosed(library: String) = dependencies.isClosed(library)

    /** [named] is what each closed library says ("group:artifact" to its hosts), [known] the lines of hosts.txt. */
    fun hostFaults(named: List<Pair<String, Set<String>>>, known: Set<String>) = named.flatMap { (library, hosts) ->
        hosts.filter { "$library $it" !in known }.map { "$library names the host $it, which build-logic/composition/hosts.txt does not know of it" }
    }.distinct().sorted()

    fun faults(build: Composition, holds: Contents, manifest: String, allowed: Set<String>): List<String> {
        val spike = "plain.referrerSpike works with the browser edition alone".takeIf { build.switches.referrerSpike && build.edition != "browser" }
        val named = holds.libraries.filter(dependencies::isClosed) + holds.projects.filter { it in listed } + holds.files + holds.natives
        return listOfNotNull(spike) + (named - allowed).sorted().map { "it holds $it, which none of its lists names (${build.lists.joinToString()})" } +
            manifestFaults(build, holds.projects, manifest)
    }

    private fun manifestFaults(build: Composition, projects: Set<String>, text: String): List<String> {
        val manifest = Manifest(text)
        fun namespace(module: String) = plainNamespace(module) + "."
        val faults = mutableListOf<String>()
        for (provider in listOf("com.google.firebase.provider.FirebaseInitProvider", "com.google.mlkit.common.internal.MlKitInitProvider")) {
            if (provider in manifest.components) faults += "$provider would run at launch"
        }
        // It loads OkHttp's list of public suffixes for a cookie jar that Plain never gives it (2.5).
        "okhttp3.internal.platform.PlatformInitializer".let { if (it in manifest.metaDataNames) faults += "$it would run at launch" }
        // A component of a module that is not in the build can only be a leftover in a manifest of ours.
        for (module in listed - projects) {
            manifest.components.filter { it.startsWith(namespace(module)) }.forEach { faults += "$it belongs to $module, which is not in this build" }
        }
        if (build.edition == "browser") {
            manifest.components.filter { it.startsWith("com.google.firebase.") }.forEach { faults += "the browser edition has no $it" }
        }
        val firebase = manifest.metaData.filterKeys { it.startsWith("firebase_messaging_") }
        if (build.edition == "browser") {
            faults += manifest.metaDataNames.filter { it.startsWith("firebase_messaging_") }.map { "the browser edition has no $it" }
            if ("com.google.firebase.MESSAGING_EVENT" in manifest.actions) faults += "the browser edition has no FirebaseMessagingService"
        } else {
            if (firebase["firebase_messaging_auto_init_enabled"] != "false") faults += "firebase_messaging_auto_init_enabled must be false"
            if (firebase["firebase_messaging_installation_id_enabled"] != "true") faults += "firebase_messaging_installation_id_enabled must be true"
        }
        manifest.components.filter { it in devDebugOnly }.forEach { faults += "$it is for Plain Dev's debug build alone (app/src/devFullDebug)" }
        val options = manifest.metaData["com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME"]
        if (build.switches.cast) {
            if (options?.startsWith(namespace(":google:cast")) != true) faults += "the Cast options provider must be :google:cast's, not $options"
        } else {
            if (options != null) faults += "a build without Cast has no Cast options provider"
            manifest.components.filter { it.startsWith("com.google.android.gms.cast.") || it == "androidx.mediarouter.media.MediaTransferReceiver" }
                .forEach { faults += "a build without Cast has no $it" }
        }
        if (build.edition == "browser" && !build.switches.referrerSpike && "com.android.vending" in manifest.queries) {
            faults += "only the full edition and the referrer spike may ask about the Play Store (<queries>)"
        }
        return faults
    }
}

/** Shows the design tokens until there is a browser, and the door of the UI tests. */
private val devDebugOnly = setOf("com.plainbrowser.app.TokensActivity", "com.plainbrowser.app.TestDoor")

/** What the rules need of a merged manifest. */
private class Manifest(text: String) {
    private val elements = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream()).getElementsByTagName("*")
        .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
    private fun names(vararg tags: String) = elements.filter { it.tagName in tags }.map { it.getAttribute("android:name") }.toSet()

    val components = names("provider", "service", "receiver", "activity", "activity-alias")
    val actions = names("action")
    /** Every meta-data, a component's too. */
    val metaDataNames = names("meta-data")
    /** The application's own settings. A component's meta-data is that component's. */
    val metaData = elements.filter { it.tagName == "meta-data" && (it.parentNode as? Element)?.tagName == "application" }.associate { it.getAttribute("android:name") to it.getAttribute("android:value") }
    val queries = elements.filter { it.tagName == "package" }.map { it.getAttribute("android:name") }.toSet()
}

/** Holds a build against its composition, and writes `composition.json`, which goes into the build's assets. */
@CacheableTask
abstract class VerifyComposition : DefaultTask() {
    @get:Input abstract val edition: Property<String>
    @get:Input abstract val mlkit: Property<Boolean>
    @get:Input abstract val cast: Property<Boolean>
    @get:Input abstract val referrerSpike: Property<Boolean>
    /** False for debug builds, which never leave our machines: they only write down what they are. */
    @get:Input abstract val enforced: Property<Boolean>
    /** "group:artifact" and ":module" of the runtime class path. */
    @get:Input abstract val libraries: ListProperty<String>
    @get:Input abstract val projects: ListProperty<String>
    /** Names of JARs and AARs that come from a folder instead of a repository. */
    @get:Input abstract val files: ListProperty<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val artifacts: ConfigurableFileCollection
    /** "group:artifact" of each file in [artifacts], by its path. */
    @get:Internal abstract val owners: MapProperty<String, String>
    /** The same by file name: a path would tie the cache to this Mac. */
    @get:Input val ownersByName get() = owners.get().map { (path, owner) -> "${path.substringAfterLast('/')} $owner" }.sorted()
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val natives: ConfigurableFileCollection
    @get:InputFile @get:Optional @get:PathSensitive(PathSensitivity.NONE) abstract val manifest: RegularFileProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val lists: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val modules: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val table: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val licenses: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun check() {
        val build = Composition(edition.get(), Switches(mlkit.get(), cast.get(), referrerSpike.get()))
        val sources = build.lists.map { lists.get().file(it).asFile }
        val hosts = lists.get().file("hosts.txt").asFile
        val missing = sources.filterNot { it.exists() }
        val allowed = sources.filter { it.exists() }.flatMap { DependencyRules.lines(it.readText()) }.toSortedSet()
        if (enforced.get()) {
            val rules = CompositionRules(modules.get().asFile.readText(), table.get().asFile.readText(), licenses.get().asFile.readText())
            val holds = Contents(
                libraries.get().toSet(), projects.get().toSet(), files.get().map { "file:$it" }.toSet(),
                natives.asFileTree.files.filter { it.extension == "so" }.map { "native:${it.name}" }.toSet(),
            )
            val faults = missing.map { "build-logic/composition/${it.name} does not exist, so this build cannot be checked or uploaded" } +
                rules.faults(build, holds, manifest.get().asFile.readText(), allowed) +
                rules.hostFaults(
                    artifacts.files.mapNotNull { file -> owners.get()[file.path]?.takeIf(rules::isClosed)?.let { it to hostsIn(file) } },
                    DependencyRules.lines(hosts.readText()).toSet(),
                )
            if (faults.isNotEmpty()) throw GradleException("verifyComposition: ${build.name}\n" + faults.joinToString("\n") { "  - $it" })
        }
        // The files themselves, so that anybody can compare them with shasum.
        val hashes = (sources + hosts).joinToString { list ->
            val hash = list.takeIf { it.exists() }?.let { MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) } }
            "\"${list.name}\": " + (hash?.let { "\"$it\"" } ?: "null")
        }
        val entries = listOfNotNull(
            "\"edition\": \"${build.edition}\"",
            "\"plain.mlkit\": ${mlkit.get()}",
            "\"plain.cast\": ${cast.get()}",
            "\"plain.referrerSpike\": true".takeIf { referrerSpike.get() },
            "\"allowlist\": {$hashes}",
        )
        output.get().file("composition.json").asFile.writeText("{\n" + entries.joinToString(",\n") { "  $it" } + "\n}\n")
    }
}

/** Registers the check of one build of the app. */
fun Project.registerVerifyComposition(
    name: String, edition: String, enforced: Boolean, runtime: Configuration, manifest: Provider<RegularFile>,
    natives: Provider<Directory>,
): TaskProvider<VerifyComposition> {
    val switches = Switches.of(this)
    val root = rootProject.layout.projectDirectory
    return tasks.register(name, VerifyComposition::class.java) {
        group = "verification"
        description = "Holds this build against its composition (docs/plan/01, 2.4) and writes composition.json."
        this.edition.set(edition)
        mlkit.set(switches.mlkit)
        cast.set(switches.cast)
        referrerSpike.set(switches.referrerSpike)
        this.enforced.set(enforced)
        lists.set(root.dir("build-logic/composition"))
        modules.set(root.file("gradle/modules.tsv"))
        licenses.set(root.file("gradle/licenses.tsv"))
        table.set(root.file("gradle/dependency-table.tsv"))
        if (enforced) {
            this.manifest.set(manifest)
            this.natives.from(natives)
        }
        if (enforced) {
            val repository = runtime.incoming.artifactView { componentFilter { it is ModuleComponentIdentifier } }.artifacts
            artifacts.from(repository.artifactFiles)
            owners.set(repository.resolvedArtifacts.map { found ->
                found.associate { artifact -> artifact.file.path to (artifact.id.componentIdentifier as ModuleComponentIdentifier).let { "${it.group}:${it.module}" } }
            })
        }
        files.set(runtime.incoming.artifactView {
            componentFilter { it !is ModuleComponentIdentifier && it !is ProjectComponentIdentifier }
        }.artifacts.resolvedArtifacts.map { found -> found.map { it.file.name }.distinct().sorted() })
        val components = provider { runtime.incoming.resolutionResult.allComponents.map { it.id } }
        libraries.set(components.map { ids -> ids.filterIsInstance<ModuleComponentIdentifier>().map { "${it.group}:${it.module}" }.distinct().sorted() })
        projects.set(components.map { ids -> ids.filterIsInstance<ProjectComponentIdentifier>().map { it.projectPath }.distinct().sorted() })
        output.convention(layout.buildDirectory.dir("generated/composition/$name"))
    }
}
