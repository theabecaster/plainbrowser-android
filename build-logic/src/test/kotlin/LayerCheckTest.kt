import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** What `checkLayers` and `checkModules` see of a build: small builds, no network. The rules themselves: [LayerRulesTest]. */
class LayerCheckTest {
    @TempDir lateinit var root: File
    private val modules = mutableSetOf<String>()

    @BeforeEach fun setUp() {
        gradleDir.listFiles { file -> file.extension in setOf("tsv", "txt") }!!.forEach { it.copyTo(root.resolve("gradle/${it.name}")) }
        root.resolve("gradle/isolation.tsv").writeText("") // it names files of the real build
        root.resolve("gradle/libs.versions.toml").writeText("[versions]\n")
        root.resolve("gradle.properties").writeText(
            "org.gradle.daemon.idletimeout=5000\norg.gradle.configuration-cache=true\norg.gradle.vfs.watch=false\n",
        )
        // The small modules here are plain Java ones. aKindComesFromThePlugins has the real table back.
        kinds("jvm")
    }

    private fun kinds(all: String?) = root.resolve("gradle/modules.tsv").writeText(
        gradleDir.resolve("modules.tsv").readLines().joinToString("\n") { line ->
            if (all == null || !line.startsWith(":")) line else line.split('\t').let { (listOf(it[0], all) + it.drop(2)).joinToString("\t") }
        },
    )

    private fun folder(path: String) = root.resolve(path.removePrefix(":").replace(':', '/')).apply { mkdirs() }

    private fun module(path: String, dependencies: String = "", plugins: String = "`java-library`; id(\"plain.module\")", more: String = "") {
        modules += path
        folder(path).resolve("build.gradle.kts").writeText("plugins { $plugins }\n$more\ndependencies { $dependencies }\n")
    }

    private fun runner(task: String): GradleRunner {
        root.resolve("settings.gradle.kts").writeText(
            "dependencyResolutionManagement { repositories { maven(url = uri(\"repo\")) } }\ninclude(${modules.joinToString { "\"$it\"" }})\n",
        )
        return GradleRunner.create().withProjectDir(root).withPluginClasspath().withArguments(task, "--write-locks", "--continue")
    }

    private fun passes(task: String = "checkLayers") { runner(task).build() }

    /** The build finds exactly [faults]. */
    private fun finds(vararg faults: String, task: String = "checkLayers") {
        val output = runner(task).buildAndFail().output
        assertEquals(faults.toSortedSet(), output.lines().filter { it.trim().startsWith("- ") }.map { it.trim().removePrefix("- ") }.toSortedSet()) { output }
    }

    @Test fun anApiEdgeCountsForTheModuleBehindIt() {
        module(":engine:reader")
        module(":engine:intelligence", "implementation(project(\":engine:reader\"))")
        module(":google:mlkit", "implementation(project(\":engine:intelligence\"))")
        passes()
        module(":engine:intelligence", "api(project(\":engine:reader\"))")
        finds(":google:mlkit may not use :engine:reader")
    }

    @Test fun noConfigurationNameHidesAnEdge() {
        module(":testing:support")
        module(":engine:reader", "testImplementation(project(\":testing:support\"))")
        passes()
        for (name in listOf("testBridge", "debugTestedApksBridge", "androidTestBridge")) {
            module(
                ":engine:reader", "\"$name\"(project(\":testing:support\"))",
                more = "configurations { create(\"$name\"); named(\"implementation\") { extendsFrom(named(\"$name\").get()) } }",
            )
            finds(":engine:reader may not use :testing:support")
        }
        module(":engine:reader", "\"nowhere\"(project(\":testing:support\"))", more = "configurations { create(\"nowhere\") }")
        finds(":engine:reader may not use :testing:support")
        module(":engine:reader", "runtimeOnly(project(\":testing:support\"))")
        finds(":engine:reader may not use :testing:support")
    }

    @Test fun composeCountsOnTestClassPathsToo() {
        library("androidx.compose.runtime:runtime:1")
        library("org.example:widget:1", brings = "androidx.compose.runtime:runtime:1")
        for (configuration in listOf("implementation", "testImplementation")) {
            module(":ui:shell", "$configuration(\"org.example:widget:1\")")
            finds(":ui:shell has Compose on a class path: androidx.compose.runtime:runtime")
        }
    }

    /** Google's plugin and ours without the convention: allowed plugins, so the check must see through them. */
    @Test fun kindAndFlavorsComeFromThePlugins() {
        kinds(null)
        val bare = "id(\"com.android.library\"); id(\"plain.module\")"
        val android = "android { namespace = \"x\"; compileSdk = 37"
        module(":core:storage", plugins = bare, more = "$android }")
        finds(":core:storage is built as android; gradle/modules.tsv says jvm")
        modules.clear()
        module(
            ":engine:reader", plugins = bare,
            more = "$android; flavorDimensions += \"env\"; productFlavors { create(\"dev\") { dimension = \"env\" } } }",
        )
        finds(":engine:reader has the flavor dev; only :app and its test modules have flavors")
    }

    @Test fun sourcesAreRead() {
        module(":ui:shell")
        folder(":ui:shell").resolve("src/main/java").apply { mkdirs() }.resolve("A.java").writeText("import android .webkit.WebView;\n")
        kinds("android")
        finds(
            ":ui:shell is built as jvm; gradle/modules.tsv says android",
            "ui/shell/src/main/java/A.java:1: only :engine:web-webview may name android.webkit",
        )
    }

    /** An app-wide list of modules, so that one without our plugins, and so without checkLayers, is seen. */
    @Test fun everyModuleIsPlannedAndChecked() {
        root.resolve("gradle/modules.tsv").writeText(":core:shared\tjvm\t-\t*\tevery\n:core:http\tjvm\t-\t*\tevery\n")
        root.resolve("build.gradle.kts").writeText("plugins { id(\"plain.root\") }\n")
        module(":core:shared")
        module(":core:http")
        passes("checkModules")
        module(":core:http", plugins = "`java-library`")
        module(":engine:surprise", plugins = "`java-library`")
        finds(
            ":core:http has no checkLayers: its build file applies no plain.* plugin", ":engine:surprise is not in gradle/modules.tsv",
            task = "checkModules",
        )
        modules.clear()
        module(":core:shared")
        finds(":core:http is in gradle/modules.tsv, but not in the build", task = "checkModules")
    }

    private fun library(coordinate: String, brings: String? = null) {
        val (group, name, version) = coordinate.split(':')
        fun gav(value: String) = value.split(':').let { (g, a, v) -> "<groupId>$g</groupId><artifactId>$a</artifactId><version>$v</version>" }
        val folder = root.resolve("repo/${group.replace('.', '/')}/$name/$version").apply { mkdirs() }
        folder.resolve("$name-$version.pom").writeText(
            "<project>${gav(coordinate)}" + brings?.let { "<dependencies><dependency>${gav(it)}</dependency></dependencies>" }.orEmpty() + "</project>",
        )
        folder.resolve("$name-$version.jar").writeBytes(byteArrayOf())
    }
}
