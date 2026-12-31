import com.android.build.api.variant.LibraryAndroidComponentsExtension
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations

/** Packs the page scripts as assets, under `page-scripts/`. The tool checks every one first, so no app holds an unchecked script (docs/plan/02, 3.7). */
fun Project.webScripts() {
    val root = rootDir
    val task = tasks.register<WebScripts>("webScripts") {
        group = "build"
        description = "Makes the page scripts from the iPhone's (tools/web-scripts/)."
        this.root.set(root)
        sources.from(
            fileTree(root.resolve("tools/web-scripts")) { exclude("**/__pycache__/**") }, fileTree(root.resolve("contract/web-scripts")), root.resolve("contract/blocklists/autoconsent.js"),
            // The numbers in our own scripts.
            root.resolve("contract/generated/fixed-choices.json"), root.resolve("core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/FixedChoicesAndroid.kt"),
            root.resolve("engine/web/src/main/kotlin/com/plainbrowser/engine/web/scripts/HeldPopup.kt"),
        )
    }
    extensions.getByType<LibraryAndroidComponentsExtension>().onVariants { it.sources.assets!!.addGeneratedSourceDirectory(task, WebScripts::output) }
}

abstract class WebScripts @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Internal abstract val root: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun make() {
        val out = output.get().asFile
        out.deleteRecursively()
        val folder = root.get().asFile
        exec.exec { commandLine("python3", "-B", "$folder/tools/web-scripts/web-scripts.py", "build", "--out", "$out/page-scripts", "$folder") }
    }
}
