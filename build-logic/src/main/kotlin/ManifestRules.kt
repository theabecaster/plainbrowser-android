import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

private val components = mapOf("activity" to "activity", "activity-alias" to "alias", "service" to "service", "receiver" to "receiver", "provider" to "provider")
private val kinds = components.values.toSet() + setOf("application", "meta-data", "property", "library", "profileable", "permission", "declared", "feature", "query", "startup", "before-unlock")
private const val APP_STARTUP = "androidx.startup.InitializationProvider"
/** What the application looks like, or what a build tool writes. Everything else about it decides something. */
private val looks = setOf("label", "icon", "roundIcon", "theme", "supportsRtl", "localeConfig", "appComponentFactory", "extractNativeLibs", "debuggable", "testOnly", "hasCode")

/** One line of `gradle/manifest.tsv`. */
private class ManifestRow(val kind: String, val name: String, builds: String, val door: String, val step: String) {
    private val builds = builds.split(',').map { it.split('+') }
    val what get() = "$kind $name"

    /** [build] is a build's name: devFullDebug. */
    fun isFor(build: String): Boolean {
        val words = Regex("[A-Z]?[a-z]+").findAll(build).map { it.value.lowercase() }.toSet() + "every"
        return builds.any { words.containsAll(it) }
    }
}

private class ManifestEntry(val kind: String, val name: String, val door: String = "-") { val what get() = "$kind $name" }

/**
 * Holds a merged manifest against `gradle/manifest.tsv` and the steps that plan 06 calls done (docs/plan/01, step A1.1).
 * Without the plan ([roadmap] is null) each entry still needs its row and its door. Whether its step is done, and what is missing, is not asked then.
 */
class ManifestRules(table: String, roadmap: String?) {
    private val faulty = mutableListOf<String>()
    private val rows = DependencyRules.lines(table).mapNotNull { line ->
        val cells = line.split('\t')
        val fault = when {
            cells.size != 6 -> "6 cells expected in: $line"
            cells[0] !in kinds -> "a kind it does not know in: ${cells[0]} ${cells[1]}"
            cells[0] in components.values && cells[3] == "-" -> "${cells[0]} ${cells[1]} needs a door: closed, open or a permission"
            cells[0] !in components.values && cells[3] != "-" -> "only a component has a door: ${cells[0]} ${cells[1]}"
            else -> null
        }
        if (fault != null) faulty += "gradle/manifest.tsv: $fault"
        if (fault == null) ManifestRow(cells[0], cells[1], cells[2], cells[3], cells[4]) else null
    }
    private val asksSteps = roadmap != null
    private val done = Regex("""^\*\*Steps done:\*\* (.*)$""", RegexOption.MULTILINE).findAll(roadmap.orEmpty()).flatMap { it.groupValues[1].trimEnd('.').split(',') }.map { it.trim() }.toSet()

    /** [build] is the build's name, [manifest] its merged manifest. */
    fun faults(build: String, manifest: String): List<String> {
        val here = rows.filter { it.isFor(build) }
        val found = entries(manifest)
        val wrong = found.mapNotNull { entry ->
            // Two steps may need the same entry: whichever is done first brings it.
            val rows = here.filter { it.what == entry.what }
            val row = rows.firstOrNull { if (asksSteps) it.step in done else it.door == entry.door } ?: rows.firstOrNull()
            when {
                row == null -> "${entry.what} stands in no row of gradle/manifest.tsv for this build"
                asksSteps && row.step !in done -> "${entry.what} comes with step ${row.step}, which is not done"
                row.door == entry.door -> null
                else -> "${entry.what}: its door must be ${row.door}, and is ${entry.door}"
            }
        }
        val names = found.map { it.what }.toSet()
        return faulty + wrong + here.filter { it.step in done && it.what !in names }.map { "${it.what} is missing (step ${it.step})" }
    }

    private fun entries(text: String): List<ManifestEntry> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream()).documentElement
        val id = root.getAttribute("package")
        // A library names its own permission after the app.
        fun Element.said(attribute: String) = getAttribute("android:$attribute").let { if (tagName.endsWith("permission")) it.replace(id, "\${applicationId}") else it }
        val list = mutableListOf<ManifestEntry>()
        for (element in root.inside()) when (element.tagName) {
            "uses-permission", "uses-permission-sdk-23" -> list += ManifestEntry("permission", element.said("name"))
            "permission" -> list += ManifestEntry("declared", element.said("name"))
            "uses-feature" -> list += ManifestEntry("feature", element.said("name"))
            "queries" -> for (query in element.inside()) {
                list += if (query.tagName == "intent") ManifestEntry("query", query.inside().first { it.tagName == "action" }.said("name"))
                else ManifestEntry("query", "${query.tagName}:${query.said("name").ifEmpty { query.said("authorities") }}")
            }
            "application" -> {
                val attributes = element.attributes
                for (at in 0 until attributes.length) attributes.item(at).let {
                    val name = it.nodeName.removePrefix("android:")
                    if (it.nodeName.startsWith("android:") && name !in looks) list += ManifestEntry("application", "$name=${it.nodeValue}")
                }
                for (part in element.inside()) list += partOf(part)
            }
            "uses-sdk" -> Unit
            else -> list += ManifestEntry(element.tagName, element.said("name"))
        }
        return list.distinctBy { it.what }
    }

    private fun partOf(part: Element): List<ManifestEntry> {
        fun said(attribute: String) = part.getAttribute("android:$attribute")
        if (part.tagName == "uses-library") return listOf(ManifestEntry("library", said("name")))
        if (part.tagName == "profileable") return listOf(ManifestEntry("profileable", "shell=" + said("shell")))
        val kind = components[part.tagName]
        if (kind == null) return listOf(ManifestEntry(part.tagName, said("name") + "=" + said("value").ifEmpty { said("resource") }))
        val door = when {
            said("exported") != "true" -> "closed"
            else -> said("permission").ifEmpty { "open" }
        }
        val initializers = if (said("name") == APP_STARTUP) part.inside().filter { it.tagName == "meta-data" }.map { ManifestEntry("startup", it.getAttribute("android:name")) } else emptyList()
        // Then no file of Plain can be read, and each looks as if it were not there.
        val early = if (said("directBootAware") == "true") listOf(ManifestEntry("before-unlock", said("name"))) else emptyList()
        return listOf(ManifestEntry(kind, said("name"), door)) + initializers + early
    }
}

private fun Element.inside(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

private val domains = listOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")

/** What the rules of `android:dataExtractionRules` let out. A way without a section "is fully enabled" (Android's page on Auto Backup). Until E13. */
fun leavingFaults(rules: String): List<String> {
    val sections = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(rules.byteInputStream()).documentElement.inside().associateBy { it.tagName }
    return listOf("cloud-backup", "device-transfer", "cross-platform-transfer").flatMap { way ->
        val section = sections[way] ?: return@flatMap listOf("no section $way: Android then hands over everything")
        val held = section.inside().filter { it.tagName == "exclude" && it.getAttribute("path") == "." }.map { it.getAttribute("domain") }
        listOfNotNull("$way includes something".takeIf { section.inside().any { it.tagName == "include" } }) + (domains - held.toSet()).map { "$way lets $it out" }
    }
}

/** Part of `plainLint` for every build of the app. */
abstract class VerifyManifest : DefaultTask() {
    @get:Input abstract val build: Property<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val manifest: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val table: RegularFileProperty
    /** Plan 06, where it is ([papersOf]). */
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val roadmap: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val leaving: RegularFileProperty

    @TaskAction fun check() {
        val steps = roadmap.orNull?.asFile?.readText()
        if (steps == null) logger.lifecycle("verifyManifest: whether each entry's step is done: $WITHOUT_PAPERS")
        val faults = ManifestRules(table.get().asFile.readText(), steps).faults(build.get(), manifest.get().asFile.readText()) +
            leavingFaults(leaving.get().asFile.readText()).map { "${leaving.get().asFile.name}: $it" }
        if (faults.isNotEmpty()) throw GradleException("verifyManifest: ${build.get()}\n" + faults.joinToString("\n") { "  - $it" })
    }
}
