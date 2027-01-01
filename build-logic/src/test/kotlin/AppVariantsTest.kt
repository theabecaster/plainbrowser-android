import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** What the build makes of `:app` (docs/plan/01, 2.4). Only configures it: no SDK, no network. */
class AppVariantsTest {
    @TempDir lateinit var root: File

    @BeforeEach fun setUp() {
        gradleDir.listFiles { file -> file.extension == "tsv" }!!.forEach { it.copyTo(root.resolve("gradle/${it.name}")) }
        gradleDir.resolveSibling("build-logic/composition").copyRecursively(root.resolve("build-logic/composition"))
        gradleDir.resolveSibling("gradle.properties").readLines().filter { it.startsWith("plain.") }
            .let { root.resolve("gradle.properties").writeText((it + "org.gradle.daemon.idletimeout=5000" + "org.gradle.vfs.watch=false").joinToString("\n")) }
        root.resolve("settings.gradle.kts").writeText("include(\":app\")\n")
        root.resolve("app").mkdirs()
        root.resolve("app/build.gradle.kts").writeText(
            """
            plugins { id("plain.android.application") }
            val builds = tasks.register("builds")
            androidComponents.onVariants { variant ->
                val type = android.buildTypes.getByName(variant.buildType!!)
                val fields = variant.buildConfigFields!!
                builds.configure {
                    doLast {
                        println(listOf("build", variant.name, variant.applicationId.get(), fields.get()["LINK_SCHEME"]!!.value,
                            fields.get()["SERVER_HOST"]!!.value, "r8=" + type.optimization.enable, "debuggable=" + type.isDebuggable,
                            "profileable=" + type.isProfileable, "key=" + type.signingConfig?.name,
                            variant.outputs.single().versionName.get()).joinToString(" "))
                    }
                }
            }
            """.trimIndent(),
        )
    }

    private fun runner(vararg arguments: String) = GradleRunner.create().withProjectDir(root).withPluginClasspath()
        .withEnvironment(System.getenv().filterKeys { !it.startsWith("PLAIN_DEV_KEY") }).withArguments(*arguments)

    @Test fun theBuildsAndWhatTheyAre() {
        val dev = "com.plainbrowser.app.dev \"plainbrowser.dev\" \"api.dev.plainbrowser.com\""
        val prod = "com.plainbrowser.android \"plainbrowser\""
        val expected = listOf("Full", "Browser").flatMap { edition ->
            listOf(
                "dev${edition}Debug $dev r8=false debuggable=true profileable=false key=debug 1.0.0",
                "dev${edition}Traffic $dev r8=true debuggable=false profileable=true key=debug 1.0.0",
                "dev${edition}Benchmark $dev r8=true debuggable=false profileable=true key=debug 1.0.0",
                "dev${edition}Release $dev r8=true debuggable=false profileable=false key=null 1.0.0",
                "prod${edition}Debug $prod \"api.dev.plainbrowser.com\" r8=false debuggable=true profileable=false key=debug 1.0.0",
                "prod${edition}Release $prod \"api.plainbrowser.com\" r8=true debuggable=false profileable=false key=null 1.0.0",
            )
        } + "devBrowserPreview ${dev.replace("app.dev", "app.dev.preview")} r8=true debuggable=false profileable=false key=debug 1.0.0-preview-not-for-release"
        val found = runner(":app:builds").build().output.lines().filter { it.startsWith("build ") }.map { it.removePrefix("build ") }
        assertEquals(expected.sorted().joinToString("\n"), found.sorted().joinToString("\n"))
    }

    /**
     * The people's server and the store of its data belong to what ships and to nothing else. Every build that there is stands here with its id: a new
     * one fails until somebody has said which server it is of. The app reads the store from the host (`MessagesServer.of`), so this does too.
     */
    @Test fun onlyWhatShipsReachesThePeoplesServer() {
        val choices = gradleDir.resolveSibling("core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/FixedChoices.kt").readText().substringAfter("enum class MessagesServer(").substringBefore("companion object")
        fun choice(property: String) = Regex("""(Dev|Prod) -> "([^"]+)"""").findAll(choices.substringAfter("val $property:")).take(2).associate { it.groupValues[1] to it.groupValues[2] }
        val (addresses, stores) = listOf("apiBaseURL", "storeName").map(::choice)
        val dev = "false api.dev.plainbrowser.com Messages.dev"
        val shipped = "false api.plainbrowser.com Messages"
        for (fixture in listOf(false, true)) {
            val expected = listOf("Full", "Browser").flatMap { edition ->
                listOf(
                    "dev${edition}Debug com.plainbrowser.app.dev ${dev.replace("false", "true")}", "dev${edition}Traffic com.plainbrowser.app.dev${if (fixture) ".traffic" else ""} $dev",
                    "dev${edition}Benchmark com.plainbrowser.app.dev $dev", "dev${edition}Release com.plainbrowser.app.dev $dev",
                    "prod${edition}Debug com.plainbrowser.android ${dev.replace("false", "true")}", "prod${edition}Release com.plainbrowser.android $shipped",
                )
            } + "devBrowserPreview com.plainbrowser.app.dev.preview $dev"
            val found = runner(":app:builds", "-Pplain.trafficFixture=$fixture").build().output.lines().filter { it.startsWith("build ") }.map { line ->
                val words = line.split(' ')
                val host = words[4].trim('"')
                val server = addresses.entries.single { it.value == "https://$host" }.key
                "${words[1]} ${words[2]} ${words.single { it.startsWith("debuggable=") }.substringAfter('=')} $host ${stores.getValue(server)}"
            }
            assertEquals(expected.sorted().joinToString("\n"), found.sorted().joinToString("\n"))
        }
    }

    /** "Update Plain" opens the store's page of the app that ships: the links and the build name one id. */
    @Test fun theStoreLinksNameTheAppThatShips() {
        val links = gradleDir.resolveSibling("core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/FixedChoicesPassport.kt").readText().substringAfter("passportUpdateURLsValue = StoreLinks(").substringBefore("\n)")
        val named = Regex("""details\?id=([^"&]+)"""").findAll(links).map { it.groupValues[1] }.toList()
        val shipped = runner(":app:builds").build().output.lines().filter { it.startsWith("build prod") && "Release " in it }.map { it.split(' ')[2] }
        assertEquals(listOf(2, 2), listOf(named.size, shipped.size), "two links, two editions")
        assertEquals(shipped.toSet(), named.toSet())
    }

    @Test fun aBuildThatNeedsTheDevKeySaysSo() {
        val release = runner(":app:requireDevKeyDevFullRelease").buildAndFail().output
        assertTrue("devFullRelease is signed with the Dev key, and this machine has none. Set PLAIN_DEV_KEYSTORE" in release) { release }
        val phone = runner(":app:requireDevKeyDevFullBenchmark", "-Pplain.phone=true").buildAndFail().output
        assertTrue("devFullBenchmark is signed with the Dev key" in phone) { phone }
        val emulator = runner(":app:requireDevKeyDevFullBenchmark").buildAndFail().output
        assertTrue("not found in project ':app'" in emulator) { emulator }
    }

    @Test fun aSwitchThatNobodyReadsOrThatLoosensTheBuildFails() {
        fun fails(argument: String, text: String) = runner(":app:builds", argument).buildAndFail().output.let { assertTrue(text in it) { it } }
        fails("-Pplain.phone=True", "plain.phone is true or false, not \"True\"")
        fails("-Pplain.mlKit=true", "plain.mlKit is not a switch of this build")
        fails("-Pandroid.enableR8.fullMode=false", "R8 runs in full mode: take android.enableR8.fullMode=false away")
        fails("-Pandroid.injected.signing.store.file=x", "Signing comes from the build alone: take android.injected.signing.store.file away")
    }

    @Test fun nothingIsPackagedWithoutTheKey() {
        val output = runner(":app:packageDevFullRelease", "--dry-run").build().output
        assertTrue(":app:requireDevKeyDevFullRelease SKIPPED" in output) { output }
    }
}
