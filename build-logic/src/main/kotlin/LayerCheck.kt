import com.android.build.api.dsl.CommonExtension
import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.Component
import com.android.build.api.variant.HasDeviceTests
import com.android.build.api.variant.HasHostTests
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskAction

/** One row of `gradle/modules.tsv`. */
data class ModuleRow(val path: String, val kind: String, val uses: List<String>, val usedBy: List<String>, val listed: Boolean)

/** A project that a build file names. [scope]: main, test (any test configuration) or androidTest. */
data class Edge(val to: String, val scope: String)

/** The layer rules of docs/plan/01, 2.5, without Gradle. */
class LayerRules(modules: String, httpClients: String) {
    val rows = DependencyRules.lines(modules).map { line ->
        val cells = line.split('\t')
        require(cells.size == 5 && cells[1] in KINDS && cells[4] in setOf("every", "listed")) { "modules.tsv: bad row: $line" }
        ModuleRow(cells[0], cells[1], cells[2].split(','), cells[3].split(','), cells[4] == "listed")
    }.associateBy { it.path }
    private val clients = DependencyRules.lines(httpClients).associate { line -> line.split('\t').let { it[0] to it[1].split(',') } }

    fun kindFault(module: String, kind: String): String? {
        val row = rows[module] ?: return "$module is not in gradle/modules.tsv"
        return "$module is built as $kind; gradle/modules.tsv says ${row.kind}".takeIf { kind != row.kind }
    }

    fun edgeFault(module: String, edge: Edge): String? {
        if (module !in rows) return null // kindFault says so
        if (edge.to !in rows) return "${edge.to} is not in gradle/modules.tsv"
        if (refusals(module, edge).isEmpty()) return null
        return "$module may not use ${edge.to}" + if (edge.scope == "main") "" else " in ${edge.scope}"
    }

    /** Every half of the rule that refuses this edge: the module's row, the other one's, and a JVM module's plain Java. */
    fun refusals(module: String, edge: Edge): List<String> {
        val from = rows.getValue(module)
        val to = rows.getValue(edge.to)
        val wanted = from.uses.any { DependencyRules.fits(it, edge.to) } || (edge.to.startsWith(":testing:") && edge.scope != "main")
        val granted = to.usedBy.any { rule ->
            when {
                rule.startsWith("test:") -> edge.scope != "main" && DependencyRules.fits(rule.removePrefix("test:"), module)
                rule.startsWith("androidTest:") -> edge.scope == "androidTest" && DependencyRules.fits(rule.removePrefix("androidTest:"), module)
                else -> DependencyRules.fits(rule, module)
            }
        }
        return listOfNotNull("uses".takeIf { !wanted }, "used by".takeIf { !granted }, "kind".takeIf { from.kind == "jvm" && to.kind != "jvm" })
    }

    /** [libraries]: "group:artifact" of everything on the module's class paths, its tests' included. */
    fun composeFaults(module: String, libraries: Collection<String>) =
        if (NO_COMPOSE.none { DependencyRules.fits(it, module) }) emptyList()
        else libraries.filter { it.startsWith("androidx.compose.") && it !in ANNOTATIONS }.map { "$module has Compose on a class path: $it" }

    /** The markers of `:core:http` that the build opts [module] in to. */
    fun optIns(module: String, all: Boolean = false) = clients.filterValues { all || module in it }.keys.map { "com.plainbrowser.core.http.${marker(it)}" }

    fun sourceFaults(module: String, path: String, text: String): List<String> {
        val code = tokens(path, text)
        fun find(names: Regex, message: (MatchResult) -> String) =
            names.findAll(code).map { "$path:${code.take(it.range.first).count { c -> c == '\n' } + 1}: ${message(it)}" }.toList()

        // The phone tests of :app look into the real page, which no other module has on its class path.
        val engine = if (module == ENGINE || module == ":app" && path.startsWith("app/src/androidTest/")) emptyList() else find(WEBVIEW) { "only $ENGINE may name android.webkit" }
        val android = if (rows[module]?.kind != "jvm") emptyList()
        else find(ANDROID) { "a JVM module may not name ${it.groupValues[1]}.${it.groupValues[2]}" }
        val java = if (!path.endsWith(".java")) emptyList()
        else find(Regex("""\bPlainHttp\b""")) { "Java may not name PlainHttp: only Kotlin's compiler checks who uses a client" }
        val extensions = find(EXTENSION) { "PlainHttp takes no extension: it would hand a client on without its marker" }
        return engine + android + java + extensions + if (module == ":core:http") plainHttpFaults(path, code) else find(markers) {
            "only gradle/http-clients.tsv lets a module use a client, not ${it.value} in its code"
        }
    }

    private val markers = Regex("""\b(${clients.keys.joinToString("|") { marker(it) }})\b""")

    /**
     * The compiler refuses a caller only because of the marker. So `PlainHttp` holds the nine clients in one known form,
     * and in its module no other shipped code names a marker, which would open the client to that code and its callers.
     */
    private fun plainHttpFaults(path: String, code: String): List<String> {
        fun at(offset: Int) = "$path:${code.take(offset).count { it == '\n' } + 1}"
        val faults = mutableListOf<String>()
        val placed = Regex("""\bannotation\s+class\s+(\w+)""").findAll(code).map { it.groups[1]!!.range.first }.toMutableSet()
        for (declared in Regex("""\b(?:object|class|interface|typealias)\s+PlainHttp\b""").findAll(code)) {
            val open = code.indexOf('{', declared.range.last)
            if (!declared.value.startsWith("object") || open < 0 || code.substring(declared.range.last + 1, open).isNotBlank()) {
                faults += "${at(declared.range.first)}: $FORM"
                continue
            }
            val body = outermost(code, open)
            val members = MEMBER.findAll(body).filter { it.groupValues[3] in clients && it.groupValues[1] == marker(it.groupValues[3]) }
                .associateBy { it.groups[2]!!.range.first }
            members.values.forEach { placed += it.groups[1]!!.range.first }
            Regex("""\b(?:val|var|fun|class|interface|object|typealias|constructor|init)\b""").findAll(body)
                .filter { it.range.first !in members }.forEach { faults += "${at(it.range.first)}: $FORM" }
        }
        if ("/src/test/" !in path) markers.findAll(code).filter { it.range.first !in placed }.forEach {
            // Inside PlainHttp a marker that is out of place has its fault already.
            val fault = "${at(it.range.first)}: $FORM"
            if (fault !in faults) faults += "${at(it.range.first)}: ${it.value} stands before its client in PlainHttp and nowhere else"
        }
        return faults.distinct()
    }

    /** [code] with everything blank but the first level inside the brace at [open], so that places stay the same. */
    private fun outermost(code: String, open: Int): String {
        val text = Regex("""("{3}[\s\S]*?"{3,}|"(?:\\.|[^"\\\n])*+"|'(?:\\.|[^'\\\n])++')""").replace(code) { found -> found.value.map { if (it == '\n') it else ' ' }.joinToString("") }
        var depth = 0
        var closed = false
        return text.mapIndexed { index, char ->
            if (index >= open && char in "{([") depth++
            val seen = !closed && index > open && depth == 1 && char !in "})]"
            if (index >= open && char in "})]") depth--
            if (index > open && depth == 0) closed = true
            if (seen || char == '\n') char else ' '
        }.joinToString("")
    }

    private companion object {
        const val FORM = "PlainHttp holds the nine clients of gradle/http-clients.tsv, each as \"@ApiClient val api\" or \"@ApiClient fun api\", and nothing else"
        val MEMBER = Regex("""@(\w+)\s+(?:public\s+)?\b(val|fun)\s+(\w+)""")
        val EXTENSION = Regex("""\b(?:val|var|fun)\s*(?:<[^>]*>)?[\s(]*(?:\w+\s*\.\s*)*PlainHttp[\s)?]*\.""")
        val KINDS = setOf("jvm", "android", "compose", "app", "test")
        val NO_COMPOSE = listOf(":core:*", ":engine:*", ":ui:shell", ":ui:tab-gallery", ":ui:design-system")
        /** Annotations and no code: lifecycle, activity and other View libraries bring them along. */
        val ANNOTATIONS = setOf("androidx.compose.runtime:runtime-annotation", "androidx.compose.runtime:runtime-annotation-android")
        /** The one module that sees a WebView. */
        const val ENGINE = ":engine:web-webview"
        /** `MimeTypeMap` only says which kind of file an ending means; it loads no engine. */
        val WEBVIEW = Regex("""\bandroid\s*\.\s*webkit\b(?!\s*\.\s*MimeTypeMap\b)|<\s*WebView\b""")
        val ANDROID = Regex("""(?<![\w.\-"])(androidx?)\s*\.\s*([a-z]\w*)""")
        /** `*+` and `++`: see `comments` in IsolationRules.kt. */
        val PARTS = Regex(
            """("{3}[\s\S]*?"{3,}|"(?:\\.|[^"\\\n])*+"|'(?:\\.|[^'\\\n])++')|//[^\n]*|/\*[\s\S]*?\*/|<!--[\s\S]*?-->""",
        )

        fun marker(client: String) = client.replaceFirstChar { it.uppercase() } + "Client"

        /** The code without comments, `escapes` and Java's \uXXXX. Lines keep their numbers, and texts in quotes stay. */
        fun tokens(path: String, text: String): String {
            val plain = if (!path.endsWith(".java")) text
            else Regex("""\\u+([0-9a-fA-F]{4})""").replace(text) { it.groupValues[1].toInt(16).toChar().toString() }
            return PARTS.replace(plain) { match -> match.groupValues[1].ifEmpty { match.value.filter { it == '\n' } } }.replace("`", "")
        }
    }
}

/** Fails when a module breaks a layer rule. */
abstract class LayerCheck : DefaultTask() {
    @get:Input abstract val module: Property<String>
    /** What the applied plugins make of the module, ours or not. */
    @get:Input abstract val kind: Property<String>
    /** "scope :module" */
    @get:Input abstract val edges: ListProperty<String>
    @get:Input abstract val libraries: ListProperty<String>
    @get:Input abstract val flavors: ListProperty<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val modules: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val httpClients: RegularFileProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val root: DirectoryProperty

    init {
        // Nothing to write down: up to date as long as nothing it read has changed.
        outputs.upToDateWhen { true }
    }

    @TaskAction fun check() {
        val rules = LayerRules(modules.get().asFile.readText(), httpClients.get().asFile.readText())
        val me = module.get()
        val faults = listOfNotNull(rules.kindFault(me, kind.get())) +
            edges.get().mapNotNull { rules.edgeFault(me, Edge(it.substringAfter(' '), it.substringBefore(' '))) } +
            rules.composeFaults(me, libraries.get()) +
            flavors.get().map { "$me has the flavor $it; only :app and its test modules have flavors" } +
            sources.files.sorted().flatMap { rules.sourceFaults(me, it.relativeTo(root.get().asFile).invariantSeparatorsPath, it.readText()) }
        if (faults.isNotEmpty()) throw GradleException("checkLayers:\n" + faults.distinct().joinToString("\n") { "  - $it" })
    }
}

/** Registers `checkLayers`. It looks at what the build is, whichever plugins made it so. */
internal fun Project.registerLayerCheck() {
    val me = path
    // The classpaths of tests, as the plugins hand them out. Every other one counts as shipped, whatever its name.
    val tests = mutableMapOf<String, String>()
    pluginManager.withPlugin("java-base") {
        extensions.getByType(SourceSetContainer::class.java).matching { it.name == SourceSet.TEST_SOURCE_SET_NAME }.configureEach {
            tests[compileClasspathConfigurationName] = "test"
            tests[runtimeClasspathConfigurationName] = "test"
        }
    }
    fun remember(component: Component, scope: String) {
        tests[component.compileConfiguration.name] = scope
        tests[component.runtimeConfiguration.name] = scope
    }
    for (plugin in listOf("com.android.library", "com.android.application")) pluginManager.withPlugin(plugin) {
        extensions.getByType(AndroidComponentsExtension::class.java).onVariants { variant ->
            (variant as? HasHostTests)?.hostTests?.values?.forEach { remember(it, "test") }
            (variant as? HasDeviceTests)?.deviceTests?.values?.forEach { remember(it, "androidTest") }
        }
    }
    fun classpaths() = configurations.filter { it.isCanBeResolved && isChecked(it.name) }

    tasks.register("checkLayers", LayerCheck::class.java) {
        group = "verification"
        description = "Checks this module against the layer rules in gradle/modules.tsv."
        val gradleDir = rootProject.layout.projectDirectory.dir("gradle")
        module.set(me)
        kind.set(provider { builtAs() })
        modules.set(gradleDir.file("modules.tsv"))
        httpClients.set(gradleDir.file("http-clients.tsv"))
        root.set(rootProject.layout.projectDirectory)
        sources.from(fileTree("src") { include("**/*.kt", "**/*.java", "**/*.xml") })
        flavors.set(provider {
            if (builtAs() in setOf("app", "test")) emptyList()
            else this@registerLayerCheck.extensions.findByType(CommonExtension::class.java)?.productFlavors?.map { it.name }.orEmpty()
        })
        edges.set(provider {
            val seen = classpaths().flatMap { classpath ->
                val result = classpath.incoming.resolutionResult
                // What a module compiles against it can use, so all of it counts. A runtime classpath also holds what the
                // others keep to themselves: each of those edges is judged in the module that makes it.
                val modules = if (classpath.name.endsWith("RuntimeClasspath", true)) {
                    result.rootComponent.get().dependencies.filterIsInstance<ResolvedDependencyResult>().map { it.selected.id }
                } else {
                    result.allComponents.map { it.id }
                }
                modules.filterIsInstance<ProjectComponentIdentifier>().map { "${tests[classpath.name] ?: "main"} ${it.projectPath}" }
            }
            // An edge that no classpath shows is not allowed either: somebody may resolve it later.
            val shown = classpaths().flatMap { it.hierarchy }.toSet()
            val hidden = configurations.filterNot { it in shown }
                .flatMap { it.dependencies.withType(ProjectDependency::class.java) }.map { "main ${it.path}" }
            val all = (seen + hidden).filterNot { it.endsWith(" $me") }.toSortedSet()
            // Tests see what the module sees. That is judged once, as the module's.
            all.filter { it.startsWith("main ") || "main ${it.substringAfter(' ')}" !in all }
        })
        libraries.set(provider {
            classpaths().flatMap { it.incoming.resolutionResult.allComponents }
                .mapNotNull { (it.id as? ModuleComponentIdentifier)?.run { "$group:$module" } }.distinct().sorted()
        })
    }
}

/** The module's kind in the words of gradle/modules.tsv, from the plugins that are applied. */
private fun Project.builtAs() = when {
    pluginManager.hasPlugin("com.android.application") -> "app"
    pluginManager.hasPlugin("com.android.test") -> "test"
    pluginManager.hasPlugin("com.android.library") -> if (pluginManager.hasPlugin("org.jetbrains.kotlin.plugin.compose")) "compose" else "android"
    pluginManager.hasPlugin("java-base") -> "jvm"
    else -> "nothing"
}

/** The opt-ins to the HTTP clients that gradle/http-clients.tsv gives this module (docs/plan/01, 2.5), for its compilation [task]. */
internal fun Project.httpClientOptIns(task: String): Provider<List<String>> {
    val me = path
    // The one caller of every client, in a build of its own (docs/plan/01, 2.4). No other build of `:app` gets them, with the switch or without.
    val fixture = me == ":app" && Regex("compile\\w+TrafficKotlin").matches(task) && providers.gradleProperty("plain.trafficFixture").orNull == "true"
    val gradleDir = rootProject.layout.projectDirectory.dir("gradle")
    fun text(name: String) = providers.fileContents(gradleDir.file(name)).asText
    return text("modules.tsv").zip(text("http-clients.tsv")) { modules, clients -> LayerRules(modules, clients).optIns(me, all = fixture) }
}

/** Holds the list of modules against the build, so that a module without our plugins is seen too. */
abstract class ModulesCheck : DefaultTask() {
    /** The projects that are more than a folder of others, and those of them that have `checkLayers`. */
    @get:Input abstract val built: ListProperty<String>
    @get:Input abstract val checked: ListProperty<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val modules: RegularFileProperty

    init {
        outputs.upToDateWhen { true }
    }

    @TaskAction fun check() {
        val planned = LayerRules(modules.get().asFile.readText(), "").rows.keys
        val faults = built.get().filterNot { it in planned }.map { "$it is not in gradle/modules.tsv" } +
            (built.get().filter { it in planned } - checked.get().toSet()).map { "$it has no checkLayers: its build file applies no plain.* plugin" } +
            (planned - built.get().toSet()).map { "$it is in gradle/modules.tsv, but not in the build" }
        if (faults.isNotEmpty()) throw GradleException("checkModules:\n" + faults.joinToString("\n") { "  - $it" })
    }
}
