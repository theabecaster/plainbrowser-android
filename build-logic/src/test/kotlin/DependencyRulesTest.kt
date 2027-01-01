import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

val gradleDir = File(System.getProperty("plain.gradleDir"))

class DependencyRulesTest {
    private val rules = DependencyRules(
        gradleDir.resolve("dependency-table.tsv").readText(),
        gradleDir.resolve("brought-along.tsv").readText(),
        gradleDir.resolve("licenses.tsv").readText(),
    )

    private fun declared(module: String, coordinate: String, scope: String = "main") =
        rules.checkDeclared(module, Declared(coordinate, scope))

    @Test fun theModuleDecidesInTestsToo() {
        assertNull(declared(":core:http", "com.squareup.okhttp3:okhttp"))
        assertEquals("com.squareup.okhttp3:okhttp may be declared only in :core:http", declared(":app", "com.squareup.okhttp3:okhttp"))
        assertNotNull(declared(":core:http", "com.google.firebase:firebase-messaging", "test"))
        assertNull(declared(":ui:feature:messages", "androidx.compose.ui:ui"))
        assertNotNull(declared(":ui:shell", "androidx.compose.ui:ui"))
        assertNotNull(declared(":ui:design-system", "androidx.compose.ui:ui"))
        assertNotNull(declared(":ui:shell", "androidx.compose.ui:ui-test-junit4", "test"))
    }

    @Test fun anUnknownOrRejectedLibraryFailsInTestsToo() {
        assertEquals("com.example:thing is not in the dependency table", declared(":app", "com.example:thing", "test"))
        assertNotNull(declared(":core:http", "io.mockk:mockk", "test"))
        assertNotNull(declared(":core:http", "com.squareup.okhttp3:okhttp-sse"))
        assertNotNull(declared(":app", "file:thing.jar"))
    }

    @Test fun scopes() {
        assertNull(declared(":core:http", "org.junit.jupiter:junit-jupiter", "test"))
        assertNotNull(declared(":core:http", "org.junit.jupiter:junit-jupiter"))
        assertNull(declared(":app", "androidx.metrics:metrics-performance", "debug"))
        assertNotNull(declared(":app", "androidx.metrics:metrics-performance"))
        assertNotNull(declared(":core:http", "com.squareup.okhttp3:okhttp", "processor"))
        assertNotNull(declared(":core:http", "com.android.tools.build:gradle"))
    }

    @Test fun licences() {
        fun license(vararg found: String) = rules.checkResolved(":core:http", Resolved("a:b", "main", setOf("c:d"), found.toList()))
        assertNull(license("Whatever|HTTPS://www.apache.org/licenses/LICENSE-2.0.txt"))
        assertNotNull(license())
        assertNotNull(license("GPL-3.0|"))
        assertNotNull(license("MIT|", "GPL-3.0|"))
    }

    @Test fun everyLibraryOfTheCatalogIsInTheTable() {
        val catalog = Regex("module = \"([^\"]+)\"").findAll(gradleDir.resolve("libs.versions.toml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(emptySet<String>(), catalog - rules.rows.filter { it.verdict != "reject" }.map { it.coordinate }.toSet())
    }

    /** The declarations come from build-logic's own build file ("scope group:artifact"). */
    @Test fun buildLogicDeclaresOnlyApprovedBuildTools() {
        fun faults(declared: List<String>) = declared.mapNotNull { it.split(' ').let { (scope, name) -> declared("build-logic", name, scope) } }
        // The kotlin-dsl plugin adds these three itself.
        val ofThePlugin = setOf("kotlin-reflect", "kotlin-scripting-compiler-embeddable", "kotlin-stdlib").map { "org.jetbrains.kotlin:$it" }
        val real = System.getProperty("plain.buildLogic").split(',').filter { it.substringAfter(' ') !in ofThePlugin }
        assertTrue("build com.android.tools.build:gradle" in real) { "$real" }
        assertEquals(emptyList<String>(), faults(real))
        assertEquals(
            listOf("com.squareup.okhttp3:okhttp is in the dependency table for main only"),
            faults(real + "build com.squareup.okhttp3:okhttp"),
        )
    }

    @Test fun everyApprovalNamesALibraryOfTheTable() {
        val named = rules.rows.filter { it.verdict != "reject" }.map { it.coordinate }.toSet()
        assertEquals(emptyList<String>(), rules.brought.flatMap { it.by }.filter { it !in named })
    }

    /** Macrobenchmark brings Moshi into the app that measures. No build of Plain itself may carry it, whoever brings it. */
    @Test fun moshiStaysInTheAppThatMeasures() {
        val moshi = "com.squareup.moshi:moshi"
        val macro = "androidx.benchmark:benchmark-macro-junit4"
        fun carried(module: String, scope: String, vararg by: String) = rules.checkResolved(module, Resolved(moshi, scope, by.toSet(), null))
        assertNull(carried(":benchmark", "test", macro))
        for (scope in listOf("main", "debug")) {
            assertNotNull(declared(":app", moshi, scope))
            assertNotNull(declared(":app", macro, scope))
            for (by in listOf(moshi, macro, "androidx.work:work-runtime")) assertNotNull(carried(":app", scope, by), "$scope by $by")
        }
        assertNotNull(declared(":app", macro, "test"))
        assertNotNull(carried(":benchmark", "test", macro, "androidx.work:work-runtime"))
    }

    @Test fun processorsCountAsClasspaths() {
        listOf("kspDebugKotlinProcessorClasspath", "ksp", "debugAnnotationProcessorClasspath", "kaptClasspath_kaptDebugKotlin")
            .forEach { assertTrue(isChecked(it), it) }
        assertFalse(isChecked("kotlinCompilerPluginClasspathMain"))
    }

    @Test fun plugins() {
        fun faults(line: String) = pluginFaults("a/build.gradle.kts", line, setOf("plain.module", "java-library", "org.jetbrains.kotlin.jvm")).size
        assertEquals(0, faults("plugins { `java-library`; id(\"plain.module\"); kotlin(\"jvm\") }"))
        assertEquals(1, faults("    id(\"com.example.thing\")"))
        assertEquals(1, faults("    kotlin(\"android\")"))
        assertEquals(1, faults("    `maven-publish`"))
        assertEquals(1, faults("apply(plugin = \"com.example.thing\")"))
        assertEquals(1, faults("    alias(libs.plugins.thing)"))
        assertEquals(0, faults("    dependsOn(\"lint\")"))
    }

    @Test fun everyFileBelongsToAModuleOfOurs() {
        fun fault(path: String) = moduleFault(path, modules = listOf("core/http"), strangers = listOf("core", "core/storage", "core/http/inner"))
        assertNull(fault("core/http/src/main/kotlin/A.kt"))
        assertNotNull(fault("core/storage/build.gradle.kts"))
        assertNotNull(fault("core/http/inner/A.kt"))
        assertNotNull(fault("not/included/build.gradle.kts"))
        assertNull(fault("build.gradle.kts"))
    }

    @Test fun sourceRules() {
        assertEquals(1, sourceFaults("app/src/A.kt", "if (Build.VERSION.SDK_INT_FULL > 1) x()").size)
        assertEquals(0, sourceFaults("platform/android/src/PlatformLevel.kt", "Build.VERSION.SDK_INT_FULL").size)
        assertEquals(1, sourceFaults("app/src/A.kt", "class A : BroadcastReceiver() {").size)
        assertEquals(1, sourceFaults("app/src/A.kt", "class A(\n  private val b: () -> B = { B() },\n) : Marker, android.content.BroadcastReceiver() {").size)
        assertEquals(0, sourceFaults("app/src/A.kt", "class A : HeldReceiver() {\n  val b = object : BroadcastReceiver() {}\n}").size)
        assertEquals(0, sourceFaults("app/src/A.kt", "class A {\n  private inner class B(first: View) : BroadcastReceiver(), C {}\n}").size)
        assertEquals(1, sourceFaults("app/src/A.kt", "class A {\n  inner class B\n  class C : BroadcastReceiver() {}\n}").size)
        assertEquals(0, sourceFaults("platform/android/src/main/kotlin/com/plainbrowser/platform/android/HoldProcess.kt", "abstract class HeldReceiver : BroadcastReceiver() {").size)
        assertEquals(1, sourceFaults("app/src/A.kt", "System.load(\"/data/x.so\")").size)
        assertEquals(0, sourceFaults("app/src/A.kt", "System.loadLibrary(\"x\")").size)
        for (call in listOf("proxy.executeJavaScript(text, null)", "webView.evaluateJavascript(text, null)", "channel::executeJavaScript")) {
            assertEquals(1, sourceFaults("engine/web-webview/src/main/A.kt", call).size, call)
            assertEquals(0, sourceFaults("engine/web-webview/src/main/WorldChannel.kt", call).size, call)
        }
        for (phone in listOf("engine/web-webview/src/androidTest/kotlin/A.kt", "app/src/androidTest/kotlin/A.kt")) {
            assertEquals(0, sourceFaults(phone, "web.evaluateJavascript(text, null)").size, phone)
            assertEquals(1, sourceFaults(phone, "proxy.executeJavaScript(text, null)").size, phone)
        }
        assertEquals(1, sourceFaults("app/src/main/kotlin/A.kt", "web.evaluateJavascript(text, null)").size)
        for (call in listOf("handler.proceed()", "handler?.proceed( )", "run { proceed() }", "ask(handler::proceed)")) assertEquals(1, sourceFaults("engine/web-webview/src/main/A.kt", call).size, call)
        for (path in listOf("app/src/main/kotlin/A.kt", "ui/shell/src/main/kotlin/A.kt", "platform/android/src/main/kotlin/A.kt", "google/push/src/main/kotlin/A.kt", "uitests/src/main/kotlin/A.kt", "engine/listen/src/main/kotlin/core/A.kt"))
            assertEquals(1, sourceFaults(path, "handler.proceed()").size, path)
        assertEquals(0, sourceFaults("core/storage/src/main/kotlin/A.kt", "proceed()").size)
        for (call in listOf("handler.proceed(name, password)", "chain.proceed(chain.request())", "handler.cancel()")) assertEquals(0, sourceFaults("engine/web-webview/src/main/A.kt", call).size, call)
        val standIn = "override fun executeJavaScript(script: String, receiver: Receiver?) = "
        assertEquals(0, sourceFaults("engine/web-webview/src/test/A.kt", standIn + "answer(receiver!!)").size)
        assertEquals(1, sourceFaults("engine/web-webview/src/test/A.kt", standIn + "real.executeJavaScript(script, receiver)").size)
        assertEquals(1, sourceFaults("app/build.gradle.kts", "implementation(\"a.b:c:1.0\")").size)
        assertEquals(1, sourceFaults("app/build.gradle.kts", "id(\"x\") version \"1.0\"").size)
        assertEquals(0, sourceFaults("app/build.gradle.kts", "implementation(libs.okhttp)").size)
    }

    /** Macrobenchmark's own warm-up asks a WebView's renderer for a profile and stops when it gets none. */
    @Test fun aMeasurementIsNeverWarmedUp() {
        val journeys = "benchmark/src/main/kotlin/com/plainbrowser/benchmark/Journeys.kt"
        for (mode in listOf("CompilationMode.Partial(BaselineProfileMode.Disable, warmupIterations = 3)", "CompilationMode.Partial(\n  BaselineProfileMode.Require,\n  3)", "Partial(warmupIterations = 1)", "val a = BaselineProfileMode.Disable")) {
            assertEquals(1, sourceFaults(journeys, mode).size, mode)
            assertEquals(0, sourceFaults(journeys, "/** Not `${mode.replace("\n", " ")}`. */").size, mode)
        }
        for (mode in listOf("CompilationMode.Ignore()", "CompilationMode.Partial(BaselineProfileMode.Require)", "CompilationMode.Partial()")) assertEquals(0, sourceFaults(journeys, mode).size, mode)
    }

    /** What Android keeps of a window has one writer, and Compose one host (docs/plan/01, 2.2 and 2.3). */
    @Test fun aWindowHasOneMemoryAndOneHost() {
        val app = "app/src/main/kotlin/com/plainbrowser/app"
        val shell = "ui/shell/src/main/kotlin/A.kt"
        val host = "ui/design-system-compose/src/main/kotlin/com/plainbrowser/ui/designsystem/compose/PlainComposeHost.kt"
        for (line in listOf("override fun onSaveInstanceState(): Parcelable? {", "class A(state: SavedStateHandle)", "activity.savedStateRegistry.registerSavedStateProvider(name, a)")) {
            for (path in listOf(shell, "$app/WindowState.kt", "ui/feature/sheets/src/main/kotlin/A.kt")) assertEquals(1, sourceFaults(path, line).size, "$path $line")
            assertEquals(0, sourceFaults("ui/shell/src/androidTest/kotlin/A.kt", line).size, line)
        }
        for (activity in listOf("BrowserActivity", "ShareActivity")) {
            assertEquals(0, sourceFaults("$app/$activity.kt", "override fun onSaveInstanceState(outState: Bundle) { WindowState.write(a, outState) }").size, activity)
            for (line in listOf("outState.putString(A, b)", "outPersistentState.putInt(A, 1)")) assertEquals(1, sourceFaults("$app/$activity.kt", line).size, "$activity $line")
        }

        for (line in listOf("ComposeView(context)", "class A : AbstractComposeView(context)", "setContent { A() }", "import androidx.compose.ui.window.Dialog", "import androidx.compose.ui.window.*",
            "import androidx.compose.material3.AlertDialog", "import androidx.compose.material3.ModalBottomSheet", "androidx.compose.material3.DropdownMenu(a)")) {
            for (path in listOf(shell, "$app/BrowserActivity.kt", "ui/design-system-compose/src/debug/kotlin/A.kt")) assertEquals(1, sourceFaults(path, line).size, "$path $line")
            assertEquals(0, sourceFaults(host, line).size, line)
            assertEquals(0, sourceFaults("ui/design-system-compose/src/androidTest/kotlin/A.kt", line).size, line)
        }
        for (line in listOf("import androidx.compose.ui.window.DialogProperties", "setContentView(screen)", "// ComposeView", "PlainDialog(close) { }")) assertEquals(0, sourceFaults(shell, line).size, line)

        for (line in listOf("flow.collect { show(it) }", "flow\n  .collectLatest { }", "flow.launchIn(scope)")) {
            assertEquals(1, sourceFaults(shell, line).size, line)
            assertEquals(0, sourceFaults("app/src/main/kotlin/A.kt", line).size, line)
        }
        assertEquals(0, sourceFaults(shell, "owner.whileStarted(flow) { }\nval a by flow.collectAsStateWithLifecycle()").size)

        for (line in listOf("LaunchedEffect(model) { snapshotFlow { typed.text.toString() }.collect(model::search) }", "LaunchedEffect(a, b) {\n  snapshotFlow { if (a) { b } else { c } }\n    .collectLatest { show(it) }\n}"))
            assertEquals(0, sourceFaults(shell, line).size, line)
        for (line in listOf("LaunchedEffect(a) { snapshotFlow { b }.combine(flow) { c, d -> c }.collect { } }", "LaunchedEffect(a) { snapshotFlow { b }.map { it }.collect { } }", "LaunchedEffect(a) { flow.collect { } }",
            "scope.launch { snapshotFlow { a }.collect { } }", "LaunchedEffect(a) { scope.launch { snapshotFlow { b }.collect { } } }", "snapshotFlow { a }.collect { }", "LaunchedEffect(a) { flow.onEach { b }.collect { } }"))
            assertEquals(1, sourceFaults(shell, line).size, line)

        val model = "class A {\n  fun load() { scope.launch { store.changes().collect { read() } } }\n  fun close() { }\n}"
        assertEquals(0, sourceFaults(shell, model).size)
        for (other in listOf("import android.view.View\n$model", "import androidx.compose.runtime.State\n$model", "$model\nval a: android.view.View", model.replace("fun close()", "private fun close()"), model.replace("  fun close() { }\n", "")))
            assertEquals(1, sourceFaults(shell, other).size, other)
    }

    /** Nobody makes an HTTP client but one file, and no code that ships uses the system's (docs/plan/01, 2.5). */
    @Test fun httpHasOneWayOut() {
        val http = "core/http/src/main/kotlin/com/plainbrowser/core/http"
        val shell = "ui/shell/src/main/kotlin/A.kt"
        for (line in listOf("OkHttpClient()", "import okhttp3.OkHttpClient", "OkHttpClient.Builder().build()")) {
            for (path in listOf(shell, "$http/ServerApi.kt", "app/src/measure/kotlin/A.kt", "app/src/testServer/kotlin/A.kt")) assertEquals(1, sourceFaults(path, line).size, "$path $line")
            assertEquals(0, sourceFaults("$http/ClientFactory.kt", line).size)
            assertEquals(0, sourceFaults("core/http/src/test/kotlin/A.kt", line).size)
        }
        for (line in listOf(
            "import java.net.URL", "java.net.URL(text).readText()", "import java.net.*", "import java.net.HttpURLConnection", "import java.net.http.HttpClient", "import javax.net.ssl.HttpsURLConnection",
            "address.openConnection()", "address.openStream()", "import android.net.http.HttpEngine",
        )) for (path in listOf(shell, "$http/ClientFactory.kt", "engine/web/src/main/java/A.java")) assertEquals(1, sourceFaults(path, line).size, "$path $line")
        for (line in listOf("import java.net.URI", "import java.net.URLDecoder", "// OkHttpClient", "/** [LoopbackServer] */", "import java.net.SocketException", "val myOkHttpClients = 1"))
            assertEquals(0, sourceFaults(shell, line).size, line)
        // The tests' own windows make none either.
        assertEquals(1, sourceFaults("app/src/measure/kotlin/com/plainbrowser/app/Probes.kt", "import java.net.URL").size)
        assertEquals(listOf("$shell:3"), sourceFaults(shell, "/*\n*/\nOkHttpClient()").map { it.substringBefore(": ") })
    }

    /** Only the traffic build writes down what goes to the network, and nobody asks for the list that the app leaves out. */
    @Test fun theNetworkLogAndTheSuffixList() {
        val http = "core/http/src/main/kotlin/com/plainbrowser/core/http"
        for (path in listOf("app/src/debug/kotlin/A.kt", "app/src/main/kotlin/A.kt", "$http/ClientFactory.kt")) {
            assertEquals(1, sourceFaults(path, "NetworkLog.open(part)").size, path)
            assertEquals(1, sourceFaults(path, "url.topPrivateDomain()").size, path)
            assertEquals(1, sourceFaults(path, "import okhttp3.Cookie").size, path)
            assertEquals(0, sourceFaults(path, "import okhttp3.CookieJar").size, path)
        }
        for (path in listOf("app/src/traffic/kotlin/A.kt", "$http/NetworkLog.kt", "core/http/src/test/kotlin/A.kt")) assertEquals(0, sourceFaults(path, "NetworkLog.open(part)").size, path)
    }

    /** The exception to HTTPS for tests has one place that names it, and `testServer` is in no release (`AppBuildTest`). */
    @Test fun theTestServerHasOneDoor() {
        val line = "LoopbackServer.of(address)"
        for (path in listOf("app/src/main/kotlin/A.kt", "app/src/ownServer/kotlin/A.kt", "app/src/measure/kotlin/A.kt", "core/http/src/main/kotlin/com/plainbrowser/core/http/PlainHttp.kt", "engine/messages/src/main/kotlin/A.kt"))
            assertEquals(1, sourceFaults(path, line).size, path)
        for (path in listOf("app/src/testServer/kotlin/A.kt", "app/src/testDebug/kotlin/A.kt", "core/http/src/test/kotlin/A.kt", "core/http/src/main/kotlin/com/plainbrowser/core/http/LoopbackServer.kt"))
            assertEquals(0, sourceFaults(path, line).size, path)
    }

    /** Whatever a test forgets, it asks nobody but a server of its own. */
    @Test fun aTestNamesNoRealServer() {
        for (line in listOf("PlainServer.of(host)", "listOf(host).map(PlainServer::of)", "PlainServer . of(host)")) {
            for (path in listOf("engine/messages/src/test/kotlin/A.kt", "engine/messages-android/src/androidTest/kotlin/A.kt", "app/src/testDebug/kotlin/A.kt", "uitests/src/main/kotlin/A.kt"))
                assertEquals(1, sourceFaults(path, line).size, "$path $line")
            for (path in listOf("app/src/ownServer/kotlin/A.kt", "app/src/testServer/kotlin/A.kt", "core/http/src/test/kotlin/A.kt", "app/src/testDebug/kotlin/com/plainbrowser/app/TestServerTests.kt"))
                assertEquals(0, sourceFaults(path, line).size, "$path $line")
        }
        assertEquals(0, sourceFaults("engine/messages/src/test/kotlin/A.kt", "// PlainServer.of(host)\nLoopbackServer.of(address)").size)
    }

    @Test fun signpostsHaveOneWayIntoTheTrace() {
        val sink = "platform/android/src/main/kotlin/com/plainbrowser/platform/android/TraceSink.kt"
        for (line in listOf("import android.os.Trace", "android.os.Trace.beginSection(name)", "import androidx.tracing.trace")) {
            assertEquals(1, sourceFaults("ui/shell/src/main/kotlin/A.kt", line).size, line)
            assertEquals(0, sourceFaults(sink, line).size, line)
        }
        assertEquals(0, sourceFaults("ui/shell/src/main/kotlin/A.kt", "import android.os.TraceProbe").size)
    }

    /** Names and places are closed types: their constructors are the module's own, and inside it only the three lists use them, with plain texts. */
    @Test fun aSignpostIsMadeOnlyInTheList() {
        val folder = "core/signposts/src/main/kotlin/com/plainbrowser/core/signposts"
        for ((list, type) in listOf("Signposts" to "Signpost", "WriteSites" to "WriteSite", "ReadSites" to "ReadSite")) {
            val good = "    val launch get() = $type(\"launch.first\")"
            assertEquals(0, sourceFaults("$folder/$list.kt", good).size)
            assertEquals(1, sourceFaults("$folder/Signposter.kt", good).size)
            assertEquals(1, sourceFaults("ui/shell/src/main/kotlin/$list.kt", good).size)
            for (made in listOf("$type(text)", "$type(\"a\" + text)", "$type(\"a \$text\")", "$type(\n    \"\"\"a\"\"\")", "::$type"))
                assertEquals(1, sourceFaults("$folder/$list.kt", made).size, made)
        }
        assertEquals(0, sourceFaults("$folder/Signposter.kt", "@JvmInline value class Signpost internal constructor(internal val text: String)").size)
        assertEquals(0, sourceFaults("ui/shell/src/main/kotlin/A.kt", "Signposter.event(Signposts.haptic)").size)
        assertEquals(listOf("$folder/A.kt:3"), sourceFaults("$folder/A.kt", "\n\nSignpost(text)").map { it.substringBefore(": ") })
    }

    @Test fun motionStandsInOneFile() {
        val screen = "ui/shell/src/main/kotlin/A.kt"
        val home = "ui/design-system/src/main/kotlin/com/plainbrowser/ui/designsystem/Motion.kt"
        for (line in listOf("Spring(0.3.seconds)", "spring<Dp>(stiffness = 400f)", "spring()", "tween(300)", "tween(\n    durationMillis = 300,\n)", "tween(time.toInt(), 40)", "Curve(0.4, 0.0, 0.2, 1.0)",
            "Fade(Motion.stepFadeOut * 2, Curve.Linear)", "PathInterpolator(.4f, 0f, x, y)", "view.animate().setDuration(200)", "animator.duration = 200", "force.setStiffness(300f)", "ObjectAnimator",
            "Spring.StiffnessLow", "FastOutSlowInEasing", "EaseInOut", "LinearInterpolator", "DecelerateInterpolator",
            "animateFloatAsState(if (on) 1f else 0f)", "Modifier.animateContentSize()", "offset.animateTo(0f)", "fadeIn()",
            "SpringSpec<Float>(dampingRatio = 0.6f, stiffness = 300f)", "SpringForce().apply { stiffness = 300f }", "force.dampingRatio = .5f", "TweenSpec<Float>(300)", "keyframes { durationMillis = 300 }",
            "animateFloatAsState(targetValue = aspectRatio)", "animateFloatAsState(if (inspected) 1f else 0f)", "import androidx.compose.animation.core.spring as soft",
            "import androidx.compose.animation.core.animateFloatAsState as follow", "import androidx.dynamicanimation.animation.SpringForce as Force", "import android.view.animation.PathInterpolator as Path", "val wait = 300.milliseconds", "delay(0.3.seconds)")) {
            assertTrue(sourceFaults(screen, line).isNotEmpty(), line)
            assertEquals(0, sourceFaults("ui/shell/src/test/kotlin/A.kt", line).size, line)
        }
        for (line in listOf("Spring(0.3.seconds)", "Curve(0.4, 0.0, 0.2, 1.0)")) assertEquals(0, sourceFaults(home, line).size, line)
        for (line in listOf("Spring(FixedChoices.framelessFoldIn)", "Motion.content.spec(0.5.dp)", "tween(duration.inWholeMilliseconds.toInt(), delay, easing)", "SpringDriver(Motion.zoom, restDistance = 0.5)",
            "animateFloatAsState(if (on) 1f else 0f, animationSpec = Motion.quick.spec())", "fadeIn(Curve.Linear.spec(Motion.suggestionFade))", "fade.run(Motion.modeChange.duration, Curve.EaseInOut, stage)",
            "animator.duration = Motion.quick.duration.inWholeMilliseconds", "private fun fadeOut(view: View)", "seconds",
            "animateFloatAsState(targetValue = aspectRatio, animationSpec = Motion.quick.spec())", "animateFloatAsState(aspectRatio, spec)", "import androidx.compose.ui.Modifier as M", "val stiffness = spring.stiffness")) {
            assertEquals(emptyList<String>(), sourceFaults(screen, line), line)
        }
        assertEquals(0, sourceFaults("core/http/src/main/kotlin/A.kt", "30.seconds").size, "the timeouts of other modules are not motion")
        assertEquals(1, sourceFaults("ui/shell/src/main/res/anim/rise.xml", "<alpha/>").size)
        assertEquals(listOf("$screen:3"), sourceFaults(screen, "\n\ntween(300)").map { it.substringBefore(": ") })
    }

    @Test fun theEngineIsReachedWithoutAViewInOneFile() {
        val folder = "engine/web-webview/src/main/kotlin/com/plainbrowser/engine/webwebview"
        for (line in listOf("WebViewFeature.isFeatureSupported(name)", "FLOOR.all(WebViewFeature::isFeatureSupported)", "ProfileStore\n    .getInstance()",
            "WebSettings.getDefaultUserAgent(app)", "WebView.setWebContentsDebuggingEnabled(true)", "WebView.clearClientCertPreferences(null)", "WebViewCompat.startUpWebView(app, config, on)")) {
            assertEquals(1, sourceFaults("$folder/WebViewCookies.kt", line).size, line)
            assertEquals(0, sourceFaults("$folder/EngineAccess.kt", line).size, line)
            assertEquals(0, sourceFaults("engine/web-webview/src/androidTest/kotlin/A.kt", line).size, line)
        }
        for (line in listOf("WebView(context)", "WebView.HitTestResult.IMAGE_TYPE", "WebViewCompat.addNavigationListener(web, it)", "WebViewCompat.getCurrentWebViewPackage(app)", "// CookieManager.getInstance()", "WebViewFeature.MULTI_PROFILE",
            "import android.webkit.WebView", "web.settings.userAgentString"))
            assertEquals(emptyList<String>(), sourceFaults("$folder/WebViewCookies.kt", line), line)
    }

    @Test fun nothingAsksForTheStoresOfTheDefaultProfile() {
        val folder = "engine/web-webview/src/main/kotlin/com/plainbrowser/engine/webwebview"
        for (line in listOf("CookieManager.getInstance()", "WebStorage\n    .getInstance()", "GeolocationPermissions.getInstance()", "ServiceWorkerController.getInstance()", "ServiceWorkerControllerCompat.getInstance()", "lazy(CookieManager::getInstance)")) {
            for (path in listOf("$folder/WebViewCookies.kt", "$folder/EngineAccess.kt", "app/src/main/kotlin/A.kt")) assertEquals(1, sourceFaults(path, line).size, "$path: $line")
            assertEquals(0, sourceFaults("engine/web-webview/src/androidTest/kotlin/A.kt", line).size, line)
        }
        for (line in listOf("profile.cookieManager.flush()", "ProfileStore.getInstance()", "// CookieManager.getInstance()", "import android.webkit.CookieManager"))
            assertEquals(emptyList<String>(), sourceFaults("$folder/EngineAccess.kt", line), line)
    }

    @Test fun nothingAsksForTheEnginesAnswersAboutThePlace() {
        val folder = "engine/web-webview/src/main/kotlin/com/plainbrowser/engine/webwebview"
        for (line in listOf("profile.geolocationPermissions.clearAll()", "profile.getGeolocationPermissions()")) {
            for (path in listOf("$folder/WebViewProfiles.kt", "app/src/main/kotlin/A.kt")) assertEquals(1, sourceFaults(path, line).size, "$path: $line")
            assertEquals(0, sourceFaults("engine/web-webview/src/androidTest/kotlin/A.kt", line).size, line)
        }
        for (line in listOf("override fun onGeolocationPermissionsShowPrompt(origin: String, answer: GeolocationPermissions.Callback)", "// geolocationPermissions"))
            assertEquals(emptyList<String>(), sourceFaults("$folder/WebViewPage.kt", line), line)
    }

    @Test fun oneWayLeadsToAProfile() {
        val folder = "engine/web-webview/src/main/kotlin/com/plainbrowser/engine/webwebview"
        for (line in listOf("store.getOrCreateProfile(name)", "WebViewCompat\n    .setProfile(web, name)", "store.allProfileNames", "engine.profiles.make(name)", "import com.plainbrowser.engine.web.EngineProfiles")) {
            for (path in listOf("$folder/WebViewPage.kt", "$folder/EngineAccess.kt", "app/src/main/kotlin/A.kt")) assertEquals(1, sourceFaults(path, line).size, "$path: $line")
            for (path in listOf("$folder/WebViewProfiles.kt", "engine/web-webview/src/androidTest/kotlin/A.kt")) assertEquals(0, sourceFaults(path, line).size, "$path: $line")
        }
        for (line in listOf("store.deleteProfile(name)", "store.getProfile(name)", "access.profiles()\n    .getProfile(name)", "import androidx.webkit.WebViewCompat as W\nW.setProfile(web, name)"))
            assertEquals(1, sourceFaults("$folder/WebViewPage.kt", line).size, line)
        assertEquals(0, sourceFaults("core/browser-core/src/main/kotlin/A.kt", "fun deleteProfile(id: ProfileID)").size, "Plain's own")
        for (line in listOf("WebViewCompat.getProfile(web).cookieManager", "WebViewCompat\n    .getProfile(web)", "// getOrCreateProfile")) assertEquals(emptyList<String>(), sourceFaults("$folder/WebViewPage.kt", line), line)
    }

    @Test fun privateColorsStayInTheDesignSystem() {
        val screen = "ui/shell/src/main/kotlin/A.kt"
        for (line in listOf("Palette.coalInk[look]", "Palette.privateAccent[look]", "Palette\n    .privateGlow", "Color(0xFF121212)", "0xff2c2c2c.toInt()", "0xECECEC",
            "import com.plainbrowser.ui.designsystem.Palette.privateGlow", "import com.plainbrowser.ui.designsystem.Palette.*")) {
            assertEquals(1, sourceFaults(screen, line).size, line)
            for (home in listOf("ui/design-system/src/main/kotlin/Palette.kt", "ui/design-system-compose/src/main/kotlin/A.kt", "app/src/devFullDebug/kotlin/A.kt"))
                assertEquals(0, sourceFaults(home, line).size, "$home: $line")
        }
        assertEquals(1, sourceFaults("app/src/main/kotlin/A.kt", "Palette.coal").size)
        for (line in listOf("Palette.accent[look]", "MyPalette.privateGlow", "0x12121234", "import com.plainbrowser.ui.designsystem.Palette"))
            assertEquals(0, sourceFaults(screen, line).size, line)
        assertEquals(listOf("$screen:2"), sourceFaults(screen, "\nPalette.coal").map { it.substringBefore(": ") })
    }

    /** What is tested is what people get. */
    @Test fun aLibraryHasOneVersionInEveryBuildType() {
        fun faults(vararg lines: String) = versionFaults("app/gradle.lockfile", (listOf("# made by Gradle") + lines + "empty=lintChecks").joinToString("\n"))
        assertEquals(0, faults("a:b:1=devFullDebugRuntimeClasspath,devFullReleaseRuntimeClasspath", "a:c:2=debugRuntimeClasspath").size)
        for ((debug, release) in listOf("debug" to "release", "devFullDebug" to "devFullRelease", "devFullRelease" to "devFullBenchmark", "prodBrowserTraffic" to "prodBrowserRelease")) {
            val found = faults("a:b:2=${debug}RuntimeClasspath,x", "a:b:1=${release}CompileClasspath,${release}RuntimeClasspath")
            assertEquals(1, found.size, debug)
            assertTrue("a:b" in found.single() && "1 and 2" in found.single(), found.single())
        }
        // Another app, a compile path and a test's own tools.
        assertEquals(0, faults("a:b:2=devFullDebugRuntimeClasspath,devBrowserDebugUnitTestRuntimeClasspath", "a:b:1=devBrowserReleaseRuntimeClasspath,devFullReleaseCompileClasspath").size)
    }

    @Test fun oneFileOfTheTestsChangesThePhone() {
        val tests = listOf("ui/shell/src/androidTest/kotlin/A.kt", "uitests/src/main/kotlin/A.kt", "benchmark/src/main/kotlin/A.kt", "baselineprofile/src/main/kotlin/A.kt", "testing/web-contract/src/main/kotlin/A.kt")
        for (line in listOf(
            "shell(\"settings put global animator_duration_scale 0\")", "shell(\"settings delete secure contrast_level\")", "shell(\"cmd uimode night yes\")", "shell(\"cmd uimode night \$mode\")",
            "shell(\"cmd overlay enable a\")", "shell(\"cmd locale set-app-locales a\")", "shell(\"cmd battery unplug\")", "shell(\"cmd power set-mode 1\")", "shell(\"wm size 1x1\")", "shell(\"wm density reset\")",
            "shell(\"locksettings set-pin 1\")", "shell(\"svc wifi disable\")", "shell(\"input keyevent KEYCODE_SLEEP\")", "getMethod(\"setAlwaysFinish\", a)", "Settings.Global.putInt(a, b, 0)",
            "instrumentation.uiAutomation.setRotation(0)", "getUiAutomation().setRotation(a)", "turn(UiAutomation.ROTATION_FREEZE_90)", "turn(ROTATION_UNFREEZE)", "device.freezeRotation()", "device.unfreezeRotation()",
            "device.setOrientationLeft()", "device.setOrientationNatural()", "device.setOrientationLandscape()",
        )) {
            for (test in tests) assertEquals(listOf("$test:2"), sourceFaults(test, "\n$line").map { it.substringBefore(": ") }, line)
            assertEquals(emptyList<String>(), sourceFaults("testing/phone/src/main/kotlin/com/plainbrowser/testing/phone/PhoneSettings.kt", line), line)
        }
        for (line in listOf(
            "shell(\"settings get global animator_duration_scale\")", "shell(\"cmd uimode night\")", "shell(\"wm size\")", "// settings put global a 1", "PhoneSettings.setNight(\"yes\")", "shell(\"input keyevent KEYCODE_HOME\")",
            "shell(\"cmd locale get-app-locales a\")", "PhoneSettings.setRotation(isTurned = true)", "view.setRotation(90f)", "glyph.rotation = 90f", "row.setOrientation(LinearLayout.VERTICAL)", "display.rotation == Surface.ROTATION_90",
        )) assertEquals(emptyList<String>(), sourceFaults(tests[0], line), line)
    }

    @Test fun aRefusedCommandIsHeard() {
        val test = "ui/shell/src/androidTest/kotlin/A.kt"
        for (line in listOf("device.executeShellCommand(\"pm grant a b\")", "automation.executeShellCommand (a)")) assertEquals("$test:1", sourceFaults(test, line).single().substringBefore(": "), line)
        for (line in listOf("PhoneShell.ask(automation, a)", "automation.executeShellCommandRwe(a)", "automation.executeShellCommandRw(a)")) assertEquals(emptyList<String>(), sourceFaults(test, line), line)
    }

    /** A rule that a test broke on purpose was once committed. */
    @Test fun noCheckIsTurnedOff() {
        val app = "platform/android/src/main/kotlin/A.kt"
        for (line in listOf("if (false) {", "if(true) return", "} else if ( false ) {", "if (a && false) b()", "val a = b || true", "if (true && a) b()", "return false || a", "a &&\n    false"))
            assertEquals(1, sourceFaults(app, "\n$line").size, line)
        assertEquals("$app:2: ", sourceFaults(app, "\nif (false) {").single().take(app.length + 4))
        for (line in listOf(
            "while (true) {", "if (a == true && b) c()", "if (a != false || b) c()", "if (a && b == false) c()", "if (a && true == b) c()", "// if (false) {", "/* a && false */", "f(true)", "val isTrue = a && trueName", "if (isFalse) b()",
        )) assertEquals(emptyList<String>(), sourceFaults(app, line), line)
        for (path in listOf("platform/android/src/test/kotlin/A.kt", "platform/android/src/androidTest/kotlin/A.kt", "uitests/src/main/kotlin/A.kt"))
            assertEquals(emptyList<String>(), sourceFaults(path, "if (false) {"), path)
    }

    @Test fun whatGooglesLibrariesBringIsNotForUs() {
        for ((path, line) in listOf(
            "ui/shell/src/main/kotlin/A.kt" to "import androidx.appcompat.app.AppCompatActivity", "app/src/androidTest/kotlin/A.kt" to "class A : androidx.fragment.app.FragmentActivity()",
            "platform/android/src/main/java/A.java" to "import androidx.datastore.core.DataStore;", "app/src/main/res/values/themes.xml" to "<style name=\"A\" parent=\"Theme.AppCompat\"/>",
            "app/src/main/res/layout/a.xml" to "<androidx.fragment.app.FragmentContainerView/>",
        )) assertEquals(listOf("$path:2"), sourceFaults(path, "\n$line").map { it.substringBefore(": ") }, line)
        for (line in listOf("// androidx.appcompat.app", "import androidx.core.app.A", "val a = \"androidx.fragmented.x\""))
            assertEquals(emptyList<String>(), sourceFaults("ui/shell/src/main/kotlin/A.kt", line), line)
    }
}
