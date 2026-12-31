import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.ExternalDependency
import org.gradle.api.artifacts.FileCollectionDependency
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Fails on a dependency or a library behind it that breaks a rule of docs/plan/01 section 2.8 ([DependencyRules]).
 * Test classpaths are not linked, so their licences are not checked; everything else is.
 */
@CacheableTask
abstract class LicenseCheck : DefaultTask() {
    @get:Input abstract val module: Property<String>
    /** "scope group:artifact" */
    @get:Input abstract val declared: ListProperty<String>
    /** "scope group:artifact:version by,by" */
    @get:Input abstract val resolved: ListProperty<String>
    @get:Input abstract val unresolved: ListProperty<String>
    /** "group:artifact:version" to its POM's licences, "name|address" each. */
    @get:Input abstract val licenses: MapProperty<String, List<String>>
    /** Every file of the checked classpaths, so that Gradle fetches it and compares its checksum. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val files: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val table: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val broughtAlong: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val allowedLicenses: RegularFileProperty
    @get:OutputFile abstract val report: RegularFileProperty

    @TaskAction fun check() {
        val rules = DependencyRules(table.text(), broughtAlong.text(), allowedLicenses.text())
        val faults = unresolved.get().map { "could not be resolved: $it" } +
            declared.get().mapNotNull { entry ->
                val (scope, coordinate) = entry.split(' ', limit = 2)
                rules.checkDeclared(module.get(), Declared(coordinate, scope))
            } +
            resolved.get().mapNotNull { entry ->
                val (scope, id, by) = entry.split(' ')
                val found = Resolved(id.substringBeforeLast(':'), scope, by.split(',').toSet(), licenses.get()[id].takeIf { scope != "test" })
                rules.checkResolved(module.get(), found)
            }
        if (faults.isNotEmpty()) {
            throw GradleException("licenseCheck: ${module.get()}\n" + faults.distinct().joinToString("\n") { "  - $it" })
        }
        report.get().asFile.writeText(
            licenses.get().toSortedMap().entries.joinToString("") { (id, found) -> "$id\t${rules.licenseIds(found)!!.joinToString()}\n" },
        )
    }

    private fun RegularFileProperty.text() = get().asFile.readText()
}

private val testNames = Regex("^test.*|.*(UnitTest|AndroidTest|androidTestUtil|TestFixtures|ScreenshotTest).*")
private val processorNames = Regex("(?i).*(annotationProcessor|ksp|kapt).*")

/** The configurations whose content ends in the app, in a test or in the compiler. These are locked and checked. */
internal fun isChecked(name: String) = name.endsWith("CompileClasspath", true) || name.endsWith("RuntimeClasspath", true) ||
    processorNames.matches(name) || name == "coreLibraryDesugaring" || name == "androidTestUtil"

/** Registers `licenseCheck`. A module that only holds tests passes [testOnly]. */
internal fun Project.registerLicenseCheck(testOnly: Boolean) {
    fun scope(name: String) = when {
        processorNames.matches(name) -> "processor"
        testOnly || path.startsWith(":testing:") || testNames.matches(name) -> "test"
        name.contains("debug", true) || name.contains("benchmark", true) || name.contains("traffic", true) -> "debug"
        else -> "main"
    }
    // Lazy: Android makes its classpaths after the build file has been read.
    fun checked() = configurations.filter { it.isCanBeResolved && isChecked(it.name) }
    val poms = Poms.of(this)
    val found = provider { checked().flatMap { it.found(scope(it.name)) }.toSortedSet().toList() }

    tasks.register("licenseCheck", LicenseCheck::class.java) {
        group = "verification"
        description = "Checks dependencies and what they bring along against the tables in gradle/."
        val gradleDir = rootProject.layout.projectDirectory.dir("gradle")
        module.set(path.substringBeforeLast(':'))
        table.set(gradleDir.file("dependency-table.tsv"))
        broughtAlong.set(gradleDir.file("brought-along.tsv"))
        allowedLicenses.set(gradleDir.file("licenses.tsv"))
        report.set(layout.buildDirectory.file("reports/licenses.tsv"))
        declared.set(provider {
            configurations.filter { isChecked(it.name) }.flatMap { classpath ->
                classpath.allDependencies.mapNotNull {
                    when (it) {
                        is ExternalDependency -> "${scope(classpath.name)} ${it.group}:${it.name}"
                        is FileCollectionDependency -> "${scope(classpath.name)} file:${it.files.joinToString { f -> f.name }}"
                        else -> null
                    }
                }
            }.distinct().sorted()
        })
        unresolved.set(provider {
            checked().flatMap { it.incoming.resolutionResult.allDependencies }
                .filterIsInstance<UnresolvedDependencyResult>().map { "${it.requested}: ${it.failure.message}" }.distinct().sorted()
        })
        resolved.set(found)
        licenses.set(provider {
            val ids = found.get().map { it.split(' ') }.filter { it[0] != "test" }.map { it[1] }.toSet()
            poms.get().licenses(this@registerLicenseCheck, ids)
        })
        files.from(provider {
            checked().map { it.incoming.artifactView { componentFilter { id -> id is ModuleComponentIdentifier } }.files }
        })
    }
}

/** "scope group:artifact:version by,by" for every library of this classpath. */
private fun Configuration.found(scope: String): List<String> {
    fun ResolvedComponentResult.next() = dependencies.filterIsInstance<ResolvedDependencyResult>().filterNot { it.isConstraint }.map { it.selected }
    fun reach(from: Collection<ResolvedComponentResult>, into: (ResolvedComponentResult) -> Boolean): Set<ResolvedComponentResult> {
        val seen = linkedSetOf<ResolvedComponentResult>()
        val open = ArrayDeque(from)
        while (open.isNotEmpty()) open.removeLast().let { if (seen.add(it) && into(it)) open += it.next() }
        return seen
    }
    val ours = { component: ResolvedComponentResult -> component.id !is ModuleComponentIdentifier }
    val named = reach(listOf(incoming.resolutionResult.rootComponent.get()), ours).filterNot(ours)
    val by = mutableMapOf<ModuleComponentIdentifier, MutableSet<String>>()
    for (library in named) {
        for (component in reach(listOf(library)) { true }) {
            val id = component.id as? ModuleComponentIdentifier ?: continue
            by.getOrPut(id) { sortedSetOf() } += (library.id as ModuleComponentIdentifier).run { "$group:$module" }
        }
    }
    return by.map { (id, names) -> "$scope ${id.group}:${id.module}:${id.version} ${names.joinToString(",")}" }
}
