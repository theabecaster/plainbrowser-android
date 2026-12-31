import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction

/** The modules with their folder, kind and the modules they name, as JSON: scripts/check.sh reads it where no Gradle may run. */
internal fun graphJson(modules: List<String>): String = modules.sorted().joinToString(",\n", "{\n", "\n}\n") { line ->
    val (path, folder, kind, uses) = line.split('\t')
    val named = uses.split(',').filter { it.isNotEmpty() && it != path }.toSortedSet().joinToString(", ") { "\"$it\"" }
    """ "$path": {"dir": "$folder", "kind": "$kind", "uses": [$named]}"""
}

/** Writes `gradle/module-graph.json`, or with [compare] fails when the file is not what the build is. */
abstract class ModuleGraph : DefaultTask() {
    /** path, folder, kind, modules it names; tabs between. */
    @get:Input abstract val modules: ListProperty<String>
    @get:Input abstract val compare: Property<Boolean>
    @get:Internal abstract val file: RegularFileProperty

    @TaskAction fun run() {
        val text = graphJson(modules.get())
        val out = file.get().asFile
        if (!compare.get()) out.writeText(text)
        else if (!out.isFile || out.readText() != text) throw GradleException("gradle/module-graph.json is not what the build is: run ./gradlew moduleGraph")
    }
}
