import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest

/**
 * Real builds of a small `:app` with the real plugins: APKs, a bundle, R8, signatures, Kotlin's compiler. They need the
 * Android SDK and the libraries of the real build, so they use its Gradle home and its checksums. `:build-logic:appTest`.
 */
@Tag("app")
class AppBuildTest {
    @TempDir lateinit var root: File
    private val repo = gradleDir.parentFile

    @BeforeEach fun setUp() {
        gradleDir.listFiles { file -> file.extension in setOf("tsv", "txt", "toml", "xml") }!!.forEach { it.copyTo(root.resolve("gradle/${it.name}")) }
        root.resolve("gradle/isolation.tsv").writeText("") // it names files of the real build
        repo.resolve("build-logic/composition").copyRecursively(root.resolve("build-logic/composition"))
        write("gradle.properties", repo.resolve("gradle.properties").readText() + "\norg.gradle.vfs.watch=false\norg.gradle.daemon.idletimeout=10000\n")
        write("app/build.gradle.kts", "plugins { id(\"plain.android.application\") }\n")
        // Without what names a resource, and without our own first class: those are in files and modules that this small app does not have.
        val manifest = repo.resolve("app/src/main/AndroidManifest.xml").readText()
        write("app/src/main/AndroidManifest.xml", manifest.replace(Regex(" android:(icon|theme|dataExtractionRules|networkSecurityConfig)=\"[^\"]*\""), "")
            .replace("android:name=\"com.plainbrowser.app.PlainApplication\"", "android:hasCode=\"false\""))
        settings(":app")
        write("docs/data-safety/native-calls.txt", "# none\n")
    }

    private fun write(path: String, text: String) = root.resolve(path).apply { parentFile.mkdirs() }.writeText(text)

    private fun settings(vararg modules: String) = write(
        "settings.gradle.kts",
        "dependencyResolutionManagement { repositories { google(); mavenCentral() } }\ninclude(${modules.joinToString { "\"$it\"" }})\n",
    )

    private fun runner(vararg arguments: String, key: Map<String, String> = emptyMap()) =
        GradleRunner.create().withProjectDir(root).withPluginClasspath().withTestKitDir(File(System.getProperty("plain.gradleHome")))
            .withEnvironment(System.getenv().filterKeys { !it.startsWith("PLAIN_DEV_") } + key)
            .withArguments(*arguments, "--write-locks")

    private fun fails(text: String, vararg arguments: String, key: Map<String, String> = emptyMap()): String {
        val output = runner(*arguments, key = key).buildAndFail().output
        assertTrue(text in output) { "expected \"$text\" in:\n$output" }
        return output
    }

    private fun files(folder: String, extension: String) = root.resolve(folder).walk().filter { it.extension == extension }.toList()

    @Test fun nothingIsPackagedWithoutItsList() {
        root.resolve("build-logic/composition/browser-mlkit-off.txt").delete()
        for (task in listOf(":app:assembleProdBrowserRelease", ":app:bundleProdBrowserRelease")) {
            val output = fails("browser-mlkit-off.txt does not exist, so this build cannot be checked or uploaded", task)
            assertTrue("Execution failed for task ':app:verifyCompositionProdBrowserRelease'" in output) { output }
        }
        assertEquals(emptyList<File>(), files("app/build/outputs", "apk") + files("app/build/outputs", "aab"))
    }

    @Test fun aNativeLibraryIsNotPackagedUnlisted() {
        root.resolve("app/src/main/jniLibs/arm64-v8a").apply { mkdirs() }.resolve("libthing.so").writeBytes(ByteArray(64))
        fails("it holds native:libthing.so, which none of its lists names", ":app:assembleProdBrowserRelease")
        assertEquals(emptyList<File>(), files("app/build/outputs", "apk"))
    }

    /** Libraries come with folders for processors that Plain does not run on. An app with half its libraries in one of them would install and then stop. */
    @Test fun nativeLibrariesAreForOurProcessorsAlone() {
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) for (library in listOf("libone.so", "libtwo.so"))
            root.resolve("app/src/main/jniLibs/$abi").apply { mkdirs() }.resolve(library).writeBytes(ByteArray(64))
        write("build-logic/composition/browser-mlkit-off.txt", "native:libone.so\nnative:libtwo.so\n")
        runner(":app:assembleProdBrowserRelease", ":app:assembleDevBrowserTraffic", ":app:assembleDevBrowserBenchmark", ":app:bundleProdBrowserRelease", ":app:assembleDevBrowserDebug").build()
        fun libraries(file: File) = java.util.zip.ZipFile(file).use { zip ->
            zip.entries().asSequence().map { it.name }.filter { it.endsWith(".so") }.groupBy({ it.substringBeforeLast('/').substringAfterLast('/') }, { it.substringAfterLast('/') })
                .mapValues { it.value.sorted() }
        }
        val both = listOf("libone.so", "libtwo.so")
        val built = files("app/build/outputs", "apk") + files("app/build/outputs/bundle", "aab")
        assertEquals(5, built.size) { "$built" }
        for (file in built) {
            val wanted = if ("debug" in file.name) mapOf("arm64-v8a" to both, "x86_64" to both) else mapOf("arm64-v8a" to both)
            assertEquals(wanted, libraries(file).toSortedMap().toMap(), file.name)
        }
    }

    /** Without its files the app would start and block nothing. Compressed, its engines could not be mapped. */
    @Test fun noAppIsPackagedWithoutTheBlocker() {
        val module = "engine/content-blocking"
        write("$module/build.gradle.kts", "plugins { id(\"plain.android.library\") }\n")
        write("$module/src/main/AndroidManifest.xml", "<manifest />\n")
        fun app(rest: String) = write("app/build.gradle.kts", "plugins { id(\"plain.android.application\") }\ndependencies { implementation(project(\":engine:content-blocking\")) }\n$rest")
        val stored = "android.androidResources.noCompress += \"engine\"\n"
        app(stored)
        settings(":app", ":engine:content-blocking")

        for (build in listOf("assembleDevBrowserDebug", "assembleDevBrowserPreview", "bundleProdBrowserRelease")) fails("it has no arm64-v8a/libplainblocker.so", ":app:$build")
        for (build in listOf("assembleDevBrowserPreview", "assembleDevBrowserRelease", "assembleDevBrowserBenchmark", "assembleDevBrowserTraffic", "assembleProdBrowserRelease", "bundleProdBrowserRelease"))
            fails("only a debug build may be without the blocker", ":app:$build", "-Pplain.blocker=none", "--dry-run")
        assertEquals(emptyList<File>(), files("app/build/outputs", "apk") + files("app/build/outputs", "aab"))
        runner(":app:assembleDevBrowserDebug", "-Pplain.blocker=none").build()
        assertTrue("HAS_BLOCKER = false" in files("app/build/generated", "java").single { it.name == "BuildConfig.java" && "devBrowser" in it.path && "debug" in it.path }.readText())

        for (abi in listOf("arm64-v8a", "x86_64")) root.resolve("$module/src/main/jniLibs/$abi").apply { mkdirs() }.resolve("libplainblocker.so").writeBytes(ByteArray(64))
        for (name in listOf("network.engine", "pages.engine", "cookies.engine", "index.tsv", "easylist.txt", "easyprivacy.txt", "fanboy-cookiemonster.txt")) write("$module/src/main/assets/$name", name.repeat(100))
        write("$module/src/main/assets/made-on.txt", "linux\n")
        for (build in listOf("assembleDevBrowserPreview", "assembleDevBrowserBenchmark", "bundleProdBrowserRelease")) fails("run engine/content-blocking/rust/build.sh on this Mac", ":app:$build")
        assertEquals(emptyList<File>(), files("app/build/outputs", "apk").filter { "debug" !in it.name } + files("app/build/outputs", "aab"))
        runner(":app:assembleDevBrowserDebug").build()
        // As .github/workflows/play.yml builds it, with the property that gradle.properties holds for it.
        runner(":app:bundleProdBrowserRelease", "-Pplain.playEdition=Browser", "-Pplain.versionCode=701011200", "-Pplain.blockerMadeOn=linux").build()
        fails("plain.blockerMadeOn is mac or linux", ":app:bundleProdBrowserRelease", "-Pplain.blockerMadeOn=windows", "--dry-run")
        write("$module/src/main/assets/made-on.txt", "mac\n")
        val built = runner(":app:assembleDevBrowserDebug", ":app:assembleDevBrowserPreview", ":app:bundleProdBrowserRelease").build()
        for (name in listOf("DevBrowserDebug", "DevBrowserPreview")) assertEquals(TaskOutcome.SUCCESS, built.task(":app:verifyBlocker$name")?.outcome, name)
        // The store makes the APKs, and does it by this word.
        java.util.zip.ZipFile(files("app/build/outputs/bundle", "aab").single()).use { bundle ->
            val config = bundle.getInputStream(bundle.getEntry("BundleConfig.pb")).readBytes().decodeToString()
            // The word is written for small and capital letters: **[eE][nN]…
            assertTrue("**engine" in config.replace(Regex("\\[(.)(.)]")) { it.groupValues[1] }.lowercase()) { config }
        }
        app("")
        fails("assets/network.engine is not there as it is", ":app:assembleDevBrowserDebug")
    }

    /** A key for this test alone, in its own folder. */
    private fun key(name: String, subject: String): Map<String, String> {
        val store = root.resolve("$name.p12")
        val process = ProcessBuilder(
            "${System.getProperty("java.home")}/bin/keytool", "-genkeypair", "-keystore", store.path, "-storetype", "PKCS12", "-storepass", "only-a-test",
            "-alias", "key", "-dname", subject, "-keyalg", "EC", "-validity", "2",
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor()) { output }
        val certificate = java.security.KeyStore.getInstance(store, "only-a-test".toCharArray()).getCertificate("key").encoded
        val print = java.security.MessageDigest.getInstance("SHA-256").digest(certificate).joinToString(":") { "%02X".format(it) }
        return mapOf(
            "PLAIN_DEV_KEYSTORE" to store.path, "PLAIN_DEV_KEY_ALIAS" to "key", "PLAIN_DEV_KEY_PASSWORD" to "only-a-test", "PLAIN_DEV_CERT_SHA256" to print,
        )
    }

    @Test fun whatNeedsTheDevKeyIsSignedWithIt() {
        val dev = key("dev", "CN=Plain test")
        val print = dev.getValue("PLAIN_DEV_CERT_SHA256").replace(":", "").lowercase()
        val built = runner(":app:assembleDevBrowserRelease", ":app:assembleDevBrowserBenchmark", "-Pplain.phone=true", key = dev).build().output
        assertTrue("devBrowserRelease is signed with $print" in built) { built }
        assertTrue("devBrowserBenchmark is signed with $print" in built) { built }

        val other = key("other", "CN=Somebody")
        fails("not with the Dev key", ":app:assembleDevBrowserRelease", key = other + ("PLAIN_DEV_CERT_SHA256" to dev.getValue("PLAIN_DEV_CERT_SHA256")))
        fails("PLAIN_DEV_CERT_SHA256", ":app:assembleDevBrowserRelease", key = dev - "PLAIN_DEV_CERT_SHA256")
        fails("is a debug key", ":app:assembleDevBrowserRelease", key = key("debug", "C=US, O=Android, CN=Android Debug"))

        // The build file has the last word on signing, so the finished APK is looked at as well.
        write(
            "app/build.gradle.kts",
            "plugins { id(\"plain.android.application\") }\nandroid.buildTypes.getByName(\"release\").signingConfig = android.signingConfigs.getByName(\"debug\")\n",
        )
        fails("devBrowserRelease is signed with ", ":app:assembleDevBrowserRelease", key = dev).let { assertTrue("not with the Dev key" in it) { it } }
    }

    /**
     * What people look at until there is a Dev key: the code of a release, made without that key. It stands beside Plain Dev, so whatever Android keeps once for a
     * phone (its id, its providers' names, its permissions) is its own.
     */
    @Test fun aPreviewStandsBesidePlainDev() {
        val built = runner(":app:assembleDevBrowserPreview").build()
        assertEquals(null, built.task(":app:requireDevKeyDevBrowserPreview"))
        val folder = root.resolve("app/build/outputs/apk/devBrowser/preview")
        assertEquals(listOf("app-dev-browser-preview.apk"), folder.listFiles { file -> file.extension == "apk" }!!.map { it.name })
        folder.resolve("output-metadata.json").readText().let {
            assertTrue("\"applicationId\": \"com.plainbrowser.app.dev.preview\"" in it && "-preview-not-for-release\"" in it) { it }
        }
        val manifest = files("app/build/intermediates", "xml").first { it.name == "AndroidManifest.xml" && "/merged_manifest/devBrowserPreview/" in it.path }.readText()
        assertTrue("android:label=\"Plain Preview\"" in manifest) { manifest }
        assertFalse("android:debuggable" in manifest || "profileable" in manifest) { manifest }
        assertEquals(emptyList<String>(), Regex("com\\.plainbrowser\\.app\\.dev(?!\\.preview)[\\w.-]*").findAll(manifest).map { it.value }.toList())
    }

    /** The finished app is read: with a word or a class of the tests in it, a release build fails. */
    @Test fun noReleaseHoldsWhatTestsUse() {
        val dev = key("dev", "CN=Plain test")
        repo.resolve("app/src/measure").copyRecursively(root.resolve("app/src/measure"))
        for (set in listOf("benchmark", "debug")) repo.resolve("app/src/$set").copyRecursively(root.resolve("app/src/$set"))
        // It opens the store, whose modules are left out here.
        write("app/src/measure/kotlin/com/plainbrowser/app/StoredRow.kt", "package com.plainbrowser.app\n\ninternal fun storedRow(context: android.content.Context, text: String? = null): String? = text ?: context.packageName\n")
        // It draws rows, with the texts of the design system.
        write("app/src/measure/kotlin/com/plainbrowser/app/SearchStandIn.kt", "package com.plainbrowser.app\n\ninternal object SearchStandIn { fun begin(window: android.view.Window, start: android.content.Intent) = Unit }\n")
        // It stands in the shell.
        write("app/src/measure/kotlin/com/plainbrowser/app/FieldSheet.kt", "package com.plainbrowser.app\n\ninternal const val FIELD_SHEET = \"-PlainFieldSheet\"\n")
        // The same for the engine's and the network's.
        for (name in listOf("EngineOfBuild", "NetworkOfBuild", "AccessOfBuild")) write("app/src/benchmark/kotlin/com/plainbrowser/app/$name.kt", "package com.plainbrowser.app\n")
        for (module in listOf("core/browser-core", "core/signposts")) {
            repo.resolve("$module/src/main").copyRecursively(root.resolve("$module/src/main"))
            write("$module/build.gradle.kts", "plugins { id(\"plain.jvm.library\") }\n")
        }
        write("core/browser-core/build.gradle.kts", "plugins { id(\"plain.jvm.library\") }\ndependencies { implementation(libs.coroutines.core) }\n")
        write("core/signposts/src/main/kotlin/Stub.kt", "package com.plainbrowser.platform.android\n\nfun installSignposts() = Unit\n") // of a module left out here
        val app = "plugins { id(\"plain.android.application\") }\ndependencies { implementation(project(\":core:browser-core\")); implementation(project(\":core:signposts\")); implementation(libs.coroutines.core) }\n"
        write("app/build.gradle.kts", app)
        settings(":app", ":core:browser-core", ":core:signposts")

        val built = runner(":app:assembleDevBrowserRelease", ":app:assembleDevBrowserPreview", ":app:assembleDevBrowserBenchmark", ":app:bundleProdBrowserRelease", key = dev).build().output
        for (line in listOf("devBrowserRelease: none of the ", "devBrowserPreview: none of the ", "prodBrowserRelease: none of the ", "devBrowserBenchmark: the tests' code is in and found"))
            assertTrue(line in built) { "expected \"$line\" in:\n$built" }

        // A switch in code that ships, kept because the app uses it.
        write("app/src/main/kotlin/Leak.kt", "package com.plainbrowser.app\n\nclass Leak : android.app.Application() {\n    override fun onCreate() { if (packageName == \"-PlainOpen\") error(\"x\") }\n}\n")
        val manifest = root.resolve("app/src/main/AndroidManifest.xml")
        val clean = manifest.readText()
        manifest.writeText(clean.replace("android:hasCode=\"false\"", "android:name=\"com.plainbrowser.app.Leak\""))
        for (build in listOf("Release", "Preview")) fails("a launch argument in classes.dex", ":app:assembleDevBrowser$build", key = dev)

        // A class of the tests, kept by a rule: R8 gives it another name, and its list of names tells.
        write("app/src/main/kotlin/Leak.kt", "package com.plainbrowser.app\n\nclass Leak : android.app.Application() {\n    override fun onCreate() { Probes().show() }\n}\nclass Probes { fun show() { Thread { println(this) }.start() } }\n")
        for (build in listOf("Release", "Preview")) fails("com.plainbrowser.app.Probes", ":app:assembleDevBrowser$build", key = dev)

        // The test server's exception to HTTPS: its class is in a module that ships, and only an app that uses it keeps it.
        write("app/src/main/kotlin/Leak.kt", "package com.plainbrowser.app\n\nclass Leak : android.app.Application() {\n    override fun onCreate() { com.plainbrowser.core.http.LoopbackServer.show() }\n}\n")
        write("app/src/main/kotlin/Server.kt", "package com.plainbrowser.core.http\n\nobject LoopbackServer { fun show() { Thread { println(this) }.start() } }\n")
        fails("com.plainbrowser.core.http.LoopbackServer", ":app:assembleDevBrowserRelease", key = dev)

        // The network log, in the same way.
        write("app/src/main/kotlin/Leak.kt", "package com.plainbrowser.app\n\nclass Leak : android.app.Application() {\n    override fun onCreate() { com.plainbrowser.core.http.NetworkLog.show() }\n}\n")
        write("app/src/main/kotlin/Server.kt", "package com.plainbrowser.core.http\n\nobject NetworkLog { fun show() { Thread { println(this) }.start() } }\n")
        fails("com.plainbrowser.core.http.NetworkLog", ":app:assembleDevBrowserRelease", key = dev)

        // The library's list is left out by the rule for its name, so only another way in brings it.
        write("app/src/main/kotlin/Leak.kt", "package com.plainbrowser.app\n\nclass Leak : android.app.Application()\n")
        write("app/src/main/assets/PublicSuffixDatabase.list", "x")
        runner(":app:assembleDevBrowserRelease", key = dev).build()
        write("app/src/main/assets/z.PublicSuffixDatabase.list", "x")
        fails("holds assets/z.PublicSuffixDatabase.list, which nobody reads", ":app:assembleDevBrowserRelease", key = dev)
    }

    /** The real clients in a small app: `:engine:web` calls them, and [app] says what the app does with it. */
    private fun withClients(vararg web: Pair<String, String>) {
        for (module in listOf("core/browser-core", "core/signposts", "core/http")) {
            repo.resolve("$module/src/main").copyRecursively(root.resolve("$module/src/main"))
            repo.resolve("$module/build.gradle.kts").copyTo(root.resolve("$module/build.gradle.kts"))
        }
        write("engine/web/build.gradle.kts", "plugins { id(\"plain.android.library\") }\ndependencies { implementation(project(\":core:http\")) }\n")
        for ((name, text) in web) write("engine/web/src/main/kotlin/$name.kt", text)
        write("app/build.gradle.kts", "plugins { id(\"plain.android.application\") }\ndependencies { implementation(project(\":engine:web\")); implementation(project(\":core:http\")) }\n")
        settings(":app", ":engine:web", ":core:browser-core", ":core:signposts", ":core:http")
        val manifest = root.resolve("app/src/main/AndroidManifest.xml")
        manifest.writeText(manifest.readText().replace("android:hasCode=\"false\"", "android:name=\"com.plainbrowser.app.Small\""))
    }

    private fun app(does: String) = write("app/src/main/kotlin/Small.kt", "package com.plainbrowser.app\n\nclass Small : android.app.Application() {\n    override fun onCreate() { $does }\n}\n")

    /** What Kotlin makes of the ways to a network that go by no client of Plain. */
    @Test fun everyWayOutIsSeen() {
        val address = "\"https://example.com/a\""
        val ways = listOf(
            "android.media.MediaPlayer().setDataSource($address)" to "android.media.MediaPlayer.setDataSource",
            "android.widget.VideoView(context).setVideoURI(android.net.Uri.parse($address))" to "android.widget.VideoView.setVideoURI",
            "android.media.MediaMetadataRetriever().setDataSource($address, emptyMap())" to "android.media.MediaMetadataRetriever.setDataSource",
            "androidx.media3.exoplayer.ExoPlayer().prepare()" to "androidx.media3.exoplayer.ExoPlayer.prepare",
            "coil3.ImageLoader().enqueue($address)" to "coil3.ImageLoader.enqueue",
            "java.net.URI($address).toURL().readText()" to "kotlin.io.TextStreamsKt.readBytes",
            "java.net.URI($address).toURL()" to "java.net.URI.toURL",
            "android.webkit.WebView(context).loadUrl($address)" to "android.webkit.WebView.loadUrl, and no line of",
            "android.webkit.WebView(context).postUrl($address, ByteArray(0))" to "android.webkit.WebView.postUrl, and no line of",
            "android.webkit.WebView(context).loadDataWithBaseURL($address, \"\", null, null, null)" to "android.webkit.WebView.loadDataWithBaseURL, and no line of",
            "java.net.InetSocketAddress(8080); java.net.InetSocketAddress(\"example.com\", 443)" to "java.net.InetSocketAddress.<init>, and no line of",
        )
        withClients(
            "Ways" to "package com.plainbrowser.engine.web\n\nclass Ways(private val context: android.content.Context) {\n" +
                ways.withIndex().joinToString("") { (number, way) -> "    fun way$number() { ${way.first} }\n" } + "}\n",
            "Exo" to "package androidx.media3.exoplayer\n\nclass ExoPlayer { fun prepare() = Unit }\n", "Coil" to "package coil3\n\nclass ImageLoader { fun enqueue(address: String) = println(address) }\n",
        )
        app("")
        val output = fails("nativeTrafficCheck: browser", ":app:nativeTrafficMapProdBrowserRelease")
        for ((code, call) in ways) assertTrue(":engine:web com.plainbrowser.engine.web.Ways calls $call" in output) { "$code: no $call in:\n$output" }
    }

    /** `-Pplain.trafficFixture=true` opens the clients to the traffic build alone. */
    @Test fun theFixturesSwitchOpensNoOtherBuild() {
        withClients()
        app("println(com.plainbrowser.core.http.PlainHttp.favicon())")
        fails("Small.kt:4", ":app:compileProdBrowserReleaseKotlin", "-Pplain.trafficFixture=true").let { assertTrue("http-clients.tsv" in it) { it } }
    }

    /** The real clients, the real R8: a caller needs its line, and the store's build waits until its part of the traffic session is on. */
    @Test fun anUploadHoldsNoCallerWhosePartWaits() {
        fun web(name: String, body: String) = name to "package com.plainbrowser.engine.web\n\nimport com.plainbrowser.core.http.PlainHttp\nimport kotlin.coroutines.Continuation\nimport kotlin.coroutines.EmptyCoroutineContext\n" +
            "import kotlin.coroutines.startCoroutine\n\n$body\n"
        // Small enough to be inlined, a name past ASCII, and the call in a lambda, in a reference and in a coroutine: R8 writes a class of its own for each.
        val callers = listOf(
            web("Icons", "class Icons { fun begin() = listOf(1).forEach { _ -> println(PlainHttp.favicon()) } }"),
            web("Tiny", "object Tiny { fun begin() = PlainHttp.favicon() }"),
            web("Información", "class Información { fun begin() = println(PlainHttp.favicon()) }"),
            web("Later", "class Later { fun begin(): () -> Any = { PlainHttp.favicon() } }"),
            web("Refs", "class Refs { fun begin(): () -> Any = PlainHttp::favicon }"),
            web("Waits", "class Waits { suspend fun load() = println(PlainHttp.favicon()); fun begin() = suspend { load() }.startCoroutine(Continuation(EmptyCoroutineContext) { }) }"),
        )
        withClients(*callers.toTypedArray(), web("Dead", "class Dead { fun begin() = println(PlainHttp.favicon()) }"))
        val all = "com.plainbrowser.engine.web.Icons().begin(); println(com.plainbrowser.engine.web.Tiny.begin()); com.plainbrowser.engine.web.Información().begin(); " +
            "println(com.plainbrowser.engine.web.Later().begin()()); println(com.plainbrowser.engine.web.Refs().begin()()); com.plainbrowser.engine.web.Waits().begin()"

        app("")
        fails(":engine:web com.plainbrowser.engine.web.Icons calls PlainHttp.favicon, and no line of docs/data-safety/native-calls.txt", ":app:nativeTrafficMapProdBrowserRelease")
        write("docs/data-safety/native-calls.txt", (callers.map { it.first } + "Dead").joinToString("") { ":engine:web com.plainbrowser.engine.web.$it PlainHttp.favicon favicon 2 all\n" }.replace(' ', '\t'))
        val bundle = ":app:bundleProdBrowserRelease"
        assertTrue("0 callers in the app" in runner(bundle).build().output)
        val record = root.resolve("app/build/native-traffic/ProdBrowserRelease/record.json")
        fun sum(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        /** The one bundle that is handed out: byte for byte the signed one before the check, and the one that the record names. */
        fun handedOut() {
            val out = files("app/build/outputs", "aab").single()
            assertEquals(sum(files("app/build/intermediates", "aab").single { "signProdBrowserReleaseBundle" in it.path }), sum(out))
            assertTrue("\"bundle_sha256\": \"${sum(out)}\"" in record.readText()) { record.readText() }
        }
        handedOut()
        fun look() = runner(bundle).build().task(":app:nativeTrafficCheckProdBrowserRelease")!!.outcome
        assertEquals(TaskOutcome.UP_TO_DATE, look())

        app(all)
        val refused = fails("nativeTrafficCheck: browser", bundle)
        for ((name) in callers) assertTrue("it holds :engine:web com.plainbrowser.engine.web.$name, which calls PlainHttp.favicon for the part favicon, and that part waits for step 7.9" in refused) { "$name: $refused" }
        assertFalse("web.Dead" in refused) { refused }
        // The bundle of the build before lay there.
        assertEquals(emptyList<File>(), files("app/build/outputs", "aab"))
        assertFalse(record.exists())
        val table = root.resolve("gradle/native-traffic.tsv")
        table.writeText(table.readText().replace("favicon\t2\tfavicon\tall\twaits", "favicon\t2\tfavicon\tall\ton"))
        assertTrue("${callers.size} callers in the app, none of a part that waits" in runner(":app:nativeTrafficCheckProdBrowserRelease").build().output)
        handedOut()
        record.readText().let { assertTrue(Regex("\"parts_on\": \\[[^]]*\"favicon\"") in it && ":engine:web com.plainbrowser.engine.web.Icons PlainHttp.favicon" in it) { it } }

        // The list alone changes: the same bundle is looked at again.
        table.writeText(table.readText().replace("favicon\t2\tfavicon\tall\ton", "favicon\t2\tfavicon\tall\twaits"))
        fails("that part waits for step 7.9", bundle)
        assertEquals(emptyList<File>(), files("app/build/outputs", "aab"))
        table.writeText(table.readText().replace("favicon\t2\tfavicon\tall\twaits", "favicon\t2\tfavicon\tall\ton"))
        assertEquals(TaskOutcome.SUCCESS, look())
        handedOut()

        // Test code in it: the other look of the same task.
        write("app/src/measure/kotlin/Probe.kt", "package com.plainbrowser.app\n\nobject Probe\n")
        write("app/src/main/kotlin/Leak.kt", "package com.plainbrowser.app\n\nobject Leak { fun words() = \"-PlainLeak\" }\n")
        app("$all; println(Leak.words())")
        fails("holds what only tests may use:", bundle).let { assertTrue("a launch argument in base/dex/classes.dex" in it) { it } }
        assertEquals(emptyList<File>(), files("app/build/outputs", "aab"))
        app(all)

        // R8's lists are the proof. Without one of them, or without R8, there is none.
        val build = root.resolve("app/build.gradle.kts").readText()
        write("app/none/usage.txt", "")
        for (place in listOf("none/usage.txt", "nowhere/usage.txt")) {
            write("app/build.gradle.kts", "$build\nafterEvaluate { tasks.named(\"nativeTrafficCheckProdBrowserRelease\") { (property(\"usage\") as ConfigurableFileCollection).setFrom(\"$place\") } }\n")
            fails("app/$place is not there, or empty, so nothing tells whose code is in the app", bundle)
        }
        write("app/build.gradle.kts", "$build\nandroid { buildTypes { getByName(\"release\") { optimization.enable = false } } }\n")
        fails("R8's usage.txt is not there, or empty, so nothing tells whose code is in the app. An upload needs R8", bundle)
        assertEquals(emptyList<File>(), files("app/build/outputs", "aab"))
    }

    /** A bundle is for the store, and a Dev bundle's signature is not looked at. So there is none, with the key or without. */
    @Test fun onlyTheStoreGetsABundle() {
        for (build in listOf("DevBrowserRelease", "DevBrowserPreview", "DevBrowserBenchmark", "ProdBrowserDebug")) {
            val name = build.replaceFirstChar { it.lowercase() }
            fails("$name makes no bundle: bundles are for the store, which gets prodFullRelease or prodBrowserRelease", ":app:bundle$build", key = key(build, "CN=Plain test"))
        }
        assertEquals(emptyList<File>(), files("app/build/outputs", "aab"))
    }

    /** JUnit leaves a test out that returns a value or is private, and says so in a line that nobody reads. The build must end red, with the method's name. */
    @Test fun aTestThatJUnitLeavesOutFails() {
        write("core/thing/build.gradle.kts", "plugins { id(\"plain.jvm.library\") }\n")
        settings(":app", ":core:thing")
        fun tests(second: String) = write(
            "core/thing/src/test/kotlin/ThingTests.kt",
            "import org.junit.jupiter.api.Test\n\nclass ThingTests {\n    @Test fun runs() = Unit\n    @Test $second\n}\n",
        )
        tests("fun isLeftOut() = Unit")
        runner(":core:thing:test").build()
        tests("fun isLeftOut() = 1")
        fails("isLeftOut", ":core:thing:test").let { assertTrue("must not return a value" in it) { it } }
        tests("private fun isLeftOut() = Unit")
        fails("isLeftOut", ":core:thing:test").let { assertTrue("must not be private" in it) { it } }
    }

    @Test fun kotlinRefusesAClientToOthers() {
        val markers = "core/http/src/main/kotlin/com/plainbrowser/core/http/ClientMarkers.kt"
        repo.resolve(markers).copyTo(root.resolve(markers))
        write("core/http/build.gradle.kts", "plugins { id(\"plain.jvm.library\") }\n")
        write("core/http/src/main/kotlin/PlainHttp.kt", "package com.plainbrowser.core.http\n\nobject PlainHttp {\n    @ApiClient val api = 1\n}\n")
        val call = "import com.plainbrowser.core.http.PlainHttp as Http\n\nval client = (Http).`api`\n"
        for (module in listOf("messages", "listen")) {
            write("engine/$module/build.gradle.kts", "plugins { id(\"plain.jvm.library\") }\ndependencies { implementation(project(\":core:http\")) }\n")
            write("engine/$module/src/main/kotlin/A.kt", call)
        }
        write("engine/web-webview/build.gradle.kts", "plugins { id(\"plain.android.library\") }\ndependencies { implementation(project(\":core:http\")) }\n")
        settings(":app", ":engine:web-webview", ":core:http", ":engine:messages", ":engine:listen")
        val owner = runner(":engine:messages:compileKotlin").build().output
        assertFalse("w: " in owner) { owner }
        val refused = "Only the modules that gradle/http-clients.tsv names may use this client"
        fails(refused, ":engine:listen:compileKotlin")

        // The lint compiles every source set, so a wrong caller cannot pass it: tests too, and code of the release build alone.
        assertTrue(":engine:listen:compileAll SKIPPED" in runner(":engine:listen:plainLint", "--dry-run").build().output)
        root.resolve("engine/listen/src/main/kotlin/A.kt").delete()
        write("engine/listen/src/test/kotlin/A.kt", call)
        fails(refused, ":engine:listen:compileAll")
        for (set in listOf("release", "androidTest")) {
            write("engine/web-webview/src/$set/kotlin/A.kt", call)
            fails(refused, ":engine:web-webview:compileAll")
            root.resolve("engine/web-webview/src/$set/kotlin/A.kt").delete()
        }
    }
}
