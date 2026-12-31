import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Runs `licenseCheck` in a small build of its own, against a Maven repository made here. No network. */
class LicenseCheckTest {
    @TempDir lateinit var root: File

    private val apache = "<license><name>Apache-2.0</name></license>"
    private val gpl = "<license><name>GPL-3.0-only</name></license>"

    private val closed = "<license><name>Android Software Development Kit License</name><url>https://developer.android.com/studio/terms.html</url></license>"
    private val modules = listOf(
        ":app", ":core:http", ":core:storage", ":engine:messages-android", ":google:cast", ":google:referrer",
        ":ui:feature:messages", ":ui:widget",
    )

    private fun folder(module: String) = root.resolve(module.removePrefix(":").replace(':', '/'))

    @BeforeEach fun setUp() {
        gradleDir.listFiles { file -> file.extension != "toml" && file.isFile }!!.forEach { it.copyTo(root.resolve("gradle/${it.name}")) }
        root.resolve("gradle/isolation.tsv").writeText("") // it names files of the real build
        root.resolve("gradle/verification-metadata.xml").delete()
        // No file watching: a test changes a file right before the next build, and the watcher can report it too late.
        root.resolve("gradle.properties").writeText(
            "org.gradle.daemon.idletimeout=5000\norg.gradle.configuration-cache=true\norg.gradle.vfs.watch=false\n",
        )
        root.resolve("settings.gradle.kts").writeText(
            """
            dependencyResolutionManagement { repositories { maven(url = uri("repo")) } }
            include(${modules.joinToString { "\"$it\"" }})
            """.trimIndent(),
        )
        modules.forEach { folder(it).mkdirs() }
    }

    private fun artifact(coordinate: String, licenses: String, brings: String? = null, parent: String? = null) {
        val (group, name, version) = coordinate.split(':')
        fun gav(value: String) = value.split(':').let { (g, a, v) -> "<groupId>$g</groupId><artifactId>$a</artifactId><version>$v</version>" }
        val folder = root.resolve("repo/${group.replace('.', '/')}/$name/$version").apply { mkdirs() }
        folder.resolve("$name-$version.pom").writeText(
            "<project>" + parent?.let { "<parent>${gav(it)}</parent>" }.orEmpty() + gav(coordinate) + "<licenses>$licenses</licenses>" +
                brings?.let { "<dependencies><dependency>${gav(it)}</dependency></dependencies>" }.orEmpty() + "</project>",
        )
        folder.resolve("$name-$version.jar").writeBytes(byteArrayOf())
    }

    private fun module(path: String, dependencies: String) {
        folder(path).resolve("build.gradle.kts").writeText("plugins { `java-library`; id(\"plain.module\") }\ndependencies { $dependencies }\n")
    }

    private fun runner(vararg arguments: String) =
        GradleRunner.create().withProjectDir(root).withPluginClasspath().withArguments("licenseCheck", *arguments)

    private fun assertHas(text: String, output: String) = assertTrue(text in output) { "expected \"$text\" in:\n$output" }

    private fun assertFails(text: String, vararg arguments: String) = assertHas(text, runner(*arguments).buildAndFail().output)

    @Test fun aDependencyOfTheTablePassesAndIsLocked() {
        artifact("org.example:parent:1", apache)
        artifact("com.squareup.okio:okio:1", "", parent = "org.example:parent:1")
        artifact("com.squareup.okhttp3:okhttp:1", apache, brings = "com.squareup.okio:okio:1")
        artifact("com.squareup.okhttp3:okhttp:2", apache)
        module(":core:http", "implementation(\"com.squareup.okhttp3:okhttp:1\")")
        assertFails("lock state")
        runner("--write-locks").build()
        assertEquals(
            "com.squareup.okhttp3:okhttp:1\tApache-2.0\ncom.squareup.okio:okio:1\tApache-2.0\n",
            root.resolve("core/http/build/reports/licenses.tsv").readText(),
        )
        runner().build()
        assertHas("Configuration cache entry reused", runner().build().output)
        module(":core:http", "implementation(\"com.squareup.okhttp3:okhttp:2\")")
        assertFails("lock state")
    }

    @Test fun aDependencyOutsideTheTableFails() {
        artifact("org.example:thing:1", apache)
        module(":core:http", "implementation(\"org.example:thing:1\")")
        assertFails("org.example:thing is not in the dependency table", "--write-locks")
        module(":core:http", "testImplementation(\"org.example:thing:1\")")
        assertFails("org.example:thing is not in the dependency table", "--write-locks")
    }

    @Test fun aLicenceThatIsNotAllowedFailsAlsoWhenBroughtAlong() {
        artifact("org.example:gpl:1", gpl)
        artifact("com.squareup.okhttp3:okhttp:1", apache, brings = "org.example:gpl:1")
        module(":core:http", "implementation(\"com.squareup.okhttp3:okhttp:1\")")
        assertFails("org.example:gpl has a licence that is not allowed: GPL-3.0-only", "--write-locks")
    }

    @Test fun closedCodeStaysInItsModule() {
        artifact("com.android.installreferrer:installreferrer:1", closed)
        val dependency = "implementation(\"com.android.installreferrer:installreferrer:1\")"
        module(":google:referrer", dependency)
        runner("--write-locks").build()
        module(":core:http", dependency)
        assertFails("may be declared only in :google:referrer", "--write-locks")
    }

    @Test fun aRejectedLibraryFailsAlsoWhenBroughtAlong() {
        artifact("com.google.code.gson:gson:1", apache)
        artifact("com.squareup.okhttp3:okhttp:1", apache, brings = "com.google.code.gson:gson:1")
        module(":core:http", "implementation(\"com.squareup.okhttp3:okhttp:1\")")
        assertFails("com.google.code.gson:gson is rejected by the dependency table", "--write-locks")
    }

    @Test fun anExceptionHoldsOnlyForTheLibraryItNames() {
        artifact("androidx.datastore:datastore:1", apache)
        artifact("androidx.glance:glance-appwidget:1", apache, brings = "androidx.datastore:datastore:1")
        artifact("androidx.work:work-runtime:1", apache, brings = "androidx.datastore:datastore:1")
        module(":ui:widget", "implementation(\"androidx.glance:glance-appwidget:1\")")
        runner("--write-locks").build()
        module(":engine:messages-android", "implementation(\"androidx.work:work-runtime:1\")")
        assertFails("androidx.datastore:datastore is rejected by the dependency table", "--write-locks")
    }

    /** The approval of what Macrobenchmark brings along is for the app that measures: in a build that ships, the library is a fault of its own. */
    @Test fun whatATestLibraryMayBringIsStillRejectedInTheApp() {
        artifact("com.squareup.moshi:moshi:1", apache)
        artifact("androidx.benchmark:benchmark-macro-junit4:1", apache, brings = "com.squareup.moshi:moshi:1")
        module(":app", "implementation(\"androidx.benchmark:benchmark-macro-junit4:1\")")
        assertFails("com.squareup.moshi:moshi is rejected by the dependency table", "--write-locks")
    }

    @Test fun closedCodeIsNamedOneByOneWithWhatBringsIt() {
        val base = "com.google.android.gms:play-services-base:1"
        artifact(base, closed)
        artifact("com.google.android.gms:play-services-cast-framework:1", closed, brings = base)
        module(":google:cast", "implementation(\"com.google.android.gms:play-services-cast-framework:1\")")
        runner("--write-locks").build()

        // The same library, brought by one that has no approval for it.
        artifact("com.android.installreferrer:installreferrer:1", closed, brings = base)
        module(":google:referrer", "implementation(\"com.android.installreferrer:installreferrer:1\")")
        assertFails("com.google.android.gms:play-services-base is closed code", "--write-locks")
    }

    @Test fun closedCodeNobodyNamedFails() {
        artifact("com.google.android.gms:play-services-surprise:1", closed)
        artifact("com.google.android.gms:play-services-cast-framework:1", closed, brings = "com.google.android.gms:play-services-surprise:1")
        module(":google:cast", "implementation(\"com.google.android.gms:play-services-cast-framework:1\")")
        assertFails("com.google.android.gms:play-services-surprise is closed code", "--write-locks")
    }

    /** Google's closed groups are known by name: what the POM says does not open them. */
    @Test fun anOpenLicenceDoesNotExcuseAClosedGroupFromItsChain() {
        artifact("com.google.android.gms:play-services-surprise:1", apache)
        artifact("com.google.android.gms:play-services-cast-framework:1", closed, brings = "com.google.android.gms:play-services-surprise:1")
        module(":google:cast", "implementation(\"com.google.android.gms:play-services-cast-framework:1\")")
        assertFails("com.google.android.gms:play-services-surprise is closed code without an approval", "--write-locks")
    }

    @Test fun anOpenLicenceDoesNotExcuseAClosedGroupFromItsModule() {
        artifact("com.google.android.gms:play-services-cast-framework:1", apache)
        module(":google:cast", "implementation(\"com.google.android.gms:play-services-cast-framework:1\")")
        module(":app", "implementation(project(\":google:cast\"))")
        runner("--write-locks").build()
        module(":core:http", "implementation(project(\":google:cast\"))")
        assertFails("com.google.android.gms:play-services-cast-framework is closed code, allowed only in :google:cast and :app", "--write-locks")
    }

    @Test fun aClosedLibraryStillNeedsALicenceWeKnow() {
        artifact("com.android.installreferrer:installreferrer:1", gpl)
        module(":google:referrer", "implementation(\"com.android.installreferrer:installreferrer:1\")")
        assertFails("com.android.installreferrer:installreferrer has a licence that is not allowed", "--write-locks")
        artifact("com.android.installreferrer:installreferrer:1", "")
        assertFails("com.android.installreferrer:installreferrer names no licence", "--write-locks")
    }

    @Test fun testsKeepTheModuleRestriction() {
        artifact("com.squareup.okhttp3:okhttp:1", apache)
        module(":app", "testImplementation(\"com.squareup.okhttp3:okhttp:1\")")
        assertFails("com.squareup.okhttp3:okhttp may be declared only in :core:http", "--write-locks")
    }

    @Test fun processorsAreLockedAndCheckedWithWhatTheyBring() {
        root.resolve("gradle/dependency-table.tsv").appendText("allow\torg.example:processor\t*\tprocessor\tOnly in this test\n")
        artifact("org.example:helper:1", apache)
        artifact("org.example:processor:1", apache, brings = "org.example:helper:1")
        module(":core:http", "annotationProcessor(\"org.example:processor:1\")")
        assertFails("lock state")
        runner("--write-locks").build()
        artifact("org.example:helper:1", gpl)
        assertFails("org.example:helper has a licence that is not allowed: GPL-3.0-only")
    }

    /** Every other classpath keeps its lock, so only the processor's can fail. */
    @Test fun aProcessorWithoutItsLockFails() {
        root.resolve("gradle/dependency-table.tsv").appendText("allow\torg.example:processor\t*\tprocessor\tOnly in this test\n")
        artifact("org.example:processor:1", apache)
        module(":core:http", "annotationProcessor(\"org.example:processor:1\")")
        runner("--write-locks").build()
        runner().build()
        val locks = folder(":core:http").resolve("gradle.lockfile")
        val processor = "org.example:processor:1=annotationProcessor\n"
        assertHas(processor, locks.readText())
        locks.writeText(locks.readText().replace(processor, ""))
        val output = runner().buildAndFail().output
        assertHas("Configuration ':core:http:annotationProcessor' is locked but does not have lock state", output)
    }

    @Test fun testLibrariesStayOutOfTheApp() {
        artifact("androidx.compose.ui:ui-test-junit4:1", apache)
        module(":ui:feature:messages", "implementation(\"androidx.compose.ui:ui-test-junit4:1\")")
        assertFails("androidx.compose.ui:ui-test-junit4 is in the dependency table for test only", "--write-locks")
    }

    @Test fun aDebugLibraryStaysOutOfTheApp() {
        artifact("androidx.metrics:metrics-performance:1", apache)
        module(":app", "implementation(\"androidx.metrics:metrics-performance:1\")")
        assertFails("androidx.metrics:metrics-performance is in the dependency table for debug only", "--write-locks")
    }

    /** Only the jar is changed, and nothing but licenseCheck runs. */
    @Test fun aChangedBinaryFails() {
        artifact("com.squareup.okhttp3:okhttp:1", apache)
        module(":core:http", "implementation(\"com.squareup.okhttp3:okhttp:1\")")
        fun sha(file: String) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(root.resolve("repo/com/squareup/okhttp3/okhttp/1/$file").readBytes()).joinToString("") { "%02x".format(it) }
        root.resolve("gradle/verification-metadata.xml").writeText(
            """
            <verification-metadata xmlns="https://schema.gradle.org/dependency-verification">
              <configuration><verify-metadata>true</verify-metadata></configuration>
              <components><component group="com.squareup.okhttp3" name="okhttp" version="1">
                <artifact name="okhttp-1.jar"><sha256 value="${sha("okhttp-1.jar")}"/></artifact>
                <artifact name="okhttp-1.pom"><sha256 value="${sha("okhttp-1.pom")}"/></artifact>
              </component></components>
            </verification-metadata>
            """.trimIndent(),
        )
        runner("--write-locks").build()
        root.resolve("repo/com/squareup/okhttp3/okhttp/1/okhttp-1.jar").writeText("changed")
        assertFails("okhttp-1.jar", "--rerun-tasks")
    }

    @Test fun everyPomIsReadOnce() {
        artifact("org.jetbrains.kotlinx:kotlinx-coroutines-core:1", apache)
        listOf(":core:http", ":core:storage", ":app").forEach { module(it, "implementation(\"org.jetbrains.kotlinx:kotlinx-coroutines-core:1\")") }
        val output = runner("--write-locks", "--info").build().output
        assertEquals(1, Regex("licenseCheck reads the POM of org.jetbrains.kotlinx:kotlinx-coroutines-core:1").findAll(output).count())
    }

    private fun lint() = GradleRunner.create().withProjectDir(root).withPluginClasspath().withArguments("plainLint", "-x", "checkModules", "-x", "checkModuleGraph", "--write-locks")

    @Test fun aModuleWithoutOurPluginFails() {
        root.resolve("build.gradle.kts").writeText("plugins { id(\"plain.root\") }\n")
        module(":core:http", "")
        lint().build()
        folder(":core:storage").resolve("build.gradle.kts").writeText("plugins { `java-library` }\n")
        assertHas("core/storage/build.gradle.kts: no module with a plain.* convention plugin", lint().buildAndFail().output)
        folder(":core:storage").resolve("build.gradle.kts").delete()
        folder(":core:storage").resolve("src/main/kotlin").mkdirs()
        folder(":core:storage").resolve("src/main/kotlin/A.kt").writeText("object A\n")
        assertHas("core/storage/src/main/kotlin/A.kt: no module with a plain.* convention plugin", lint().buildAndFail().output)
    }

    /** The rule's own cases are in DependencyRulesTest; here it gets its files as the real build gives them. */
    @Test fun layoutsThemesAndManifestsAreRead() {
        root.resolve("build.gradle.kts").writeText("plugins { id(\"plain.root\") }\n")
        module(":core:http", "")
        val files = listOf("res/layout/a.xml", "res/values/themes.xml", "res/values-night/themes.xml", "AndroidManifest.xml").map { "core/http/src/main/$it" }
        files.forEach { root.resolve(it).apply { parentFile.mkdirs() }.writeText("<a>androidx.fragment.app.FragmentContainerView</a>") }
        val output = lint().buildAndFail().output
        files.forEach { assertHas("$it:1: no code of Plain's uses androidx.fragment.", output) }
    }

    @Test fun aPluginNobodyApprovedFails() {
        root.resolve("build.gradle.kts").writeText("plugins { id(\"plain.root\") }\n")
        folder(":core:http").resolve("build.gradle.kts").writeText("plugins { `java-library`; id(\"plain.module\"); id(\"maven-publish\") }\n")
        assertHas("core/http/build.gradle.kts:1: the plugin maven-publish is not in gradle/plugins.txt", lint().buildAndFail().output)
    }
}
