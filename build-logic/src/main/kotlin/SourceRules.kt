import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** The source rules of docs/plan/01 that Android's own lint does not know. */
abstract class SourceRules : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val plugins: RegularFileProperty
    /** The folders of the modules with a convention plugin, seen from [root]. */
    @get:Input abstract val modules: ListProperty<String>
    /** The folders of the modules without one that have a build file or sources, or could get them. */
    @get:Input abstract val strangers: ListProperty<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val isolation: RegularFileProperty
    @get:Internal abstract val root: DirectoryProperty

    @TaskAction fun check() {
        val approved = DependencyRules.lines(plugins.get().asFile.readText()).toSet()
        val isolated = IsolationRules(isolation.get().asFile.readText())
        val faults = isolated.unused(sources.files.map { it.relativeTo(root.get().asFile).invariantSeparatorsPath }) + sources.files.sorted().flatMap { file ->
            val path = file.relativeTo(root.get().asFile).invariantSeparatorsPath
            when {
                file.name == "local.properties" -> listOf("$path: the SDK is found through ANDROID_HOME; delete this file")
                file.name == "gradle.lockfile" -> versionFaults(path, file.readText())
                // The rules and their tests name what they forbid.
                path.startsWith("build-logic/src/") -> pluginFaults(path, file.readText(), approved)
                else -> sourceFaults(path, file.readText()) + pluginFaults(path, file.readText(), approved) + isolated.faults(path, file.readText()) +
                    listOfNotNull(moduleFault(path, modules.get(), strangers.get()))
            }
        }
        if (faults.isNotEmpty()) throw GradleException("sourceRules:\n" + faults.joinToString("\n") { "  - $it" })
    }
}

private val writtenVersion = Regex("""["'][\w.-]+:[\w.-]+:\d[^"']*["']|\bversion\s*\(?\s*["']\d""")

fun sourceFaults(path: String, text: String): List<String> = signpostFaults(path, text) + httpFaults(path, text) + realServerFaults(path, text) + privateColorFaults(path, text) +
    motionFaults(path, text) + receiverFaults(path, text) + windowFaults(path, text) + warmUpFaults(path, text) + engineFaults(path, text) + profileFaults(path, text) + phoneFaults(path, text) + constantFaults(path, text) + broughtFaults(path, text) + lineFaults(path, text)

private fun lineFaults(path: String, text: String) = text.lines().flatMapIndexed { index, line ->
    val at = "$path:${index + 1}"
    listOfNotNull(
        "$at: only PlatformLevel reads SDK_INT_FULL; it does not exist on Android 15 (2.1)"
            .takeIf { path.endsWith(".kt") && !path.endsWith("/PlatformLevel.kt") && "SDK_INT_FULL" in line },
        "$at: load libraries from the APK with System.loadLibrary (2.1)"
            .takeIf { path.endsWith(".kt") && "System.load(" in line },
        "$at: versions are written in gradle/libs.versions.toml only (2.4)"
            .takeIf { path.endsWith(".gradle.kts") && writtenVersion.containsMatchIn(line) },
        "$at: an opt-in is given by build-logic alone (gradle/http-clients.tsv, 2.5)"
            .takeIf { path.endsWith(".gradle.kts") && !path.startsWith("build-logic/") && optIn.containsMatchIn(line) },
        "$at: WorldChannel alone runs a script in a page: without a receiver WebView ends the app (docs/decisions.md, \"Page scripts\")"
            .takeIf { (path.endsWith(".kt") || path.endsWith(".java")) && !path.endsWith("/WorldChannel.kt") && runsScript.findAll(line).any { it.value != ASKS_THE_PAGE || "/src/androidTest/" !in path } },
        "$at: nobody goes on past a bad certificate: `SslErrorHandler.proceed()` is never called (docs/plan/02, WE-021)"
            .takeIf { (path.endsWith(".kt") || path.endsWith(".java")) && !path.startsWith("core/") && goesOn.containsMatchIn(line) },
        "$at: `executeShellCommand` keeps to itself that Android refused; PhoneShell says it (docs/testing.md)"
            .takeIf { path.endsWith(".kt") && !path.startsWith("spikes/") && !path.startsWith("build-logic/") && drops.containsMatchIn(line) },
    )
}

private const val PHONE_SETTINGS = "testing/phone/src/main/kotlin/com/plainbrowser/testing/phone/PhoneSettings.kt"
private val testCode = Regex("""/src/(test|androidTest)\w*/|^(testing|uitests|benchmark|baselineprofile)/""")
/**
 * To ask is free: `settings get`, `cmd locale get-app-locales`, `cmd uimode night` and `wm size` with nothing behind them. A View has a `setRotation` too, so that one
 * counts only on an automation.
 */
private val changesThePhone = Regex(
    """\bsettings\s+(?:put|delete|reset)\b|\bdevice_config\s+(?:put|delete|reset|override)\b|\bcmd\s+uimode\b(?!\s+night")|\bcmd\s+locale\b(?!\s+get-)|\bcmd\s+(?:overlay|battery|power|thermalservice|notification|statusbar|wifi|connectivity|sensor_privacy)\b|""" +
        """\bwm\s+(?:(?:size|density)\b(?!")|user-rotation|fixed-to-user-rotation|dismiss-keyguard|reset|scaling)|\blocksettings\b|\bsvc\s+\w+\s+\w|\bsetprop\b|\bime\s+(?:set|enable|disable|reset)\b|""" +
        """\bdumpsys\s+battery\s+\w|\bKEYCODE_(?:SLEEP|WAKEUP|POWER)\b|\bsetAlwaysFinish\b|\bSettings\s*\.\s*(?:Global|System|Secure)\s*\.\s*put\w*|""" +
        """\bROTATION_(?:FREEZE_\w+|UNFREEZE)\b|(?i:automation)\s*(?:\(\s*\))?\s*\.\s*setRotation\b|\b(?:un)?freezeRotation\b|\bsetOrientation(?:Natural|Left|Right|Portrait|Landscape)\b""",
)

/** Tests run on a person's phone too. There a change of the phone skips the test, so one file alone makes such changes. */
private fun phoneFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") && !path.endsWith(".java") || !testCode.containsMatchIn(path) || path == PHONE_SETTINGS) return emptyList()
    val code = withoutComments(text)
    return changesThePhone.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: '${it.value}' changes the phone; PhoneSettings does that, on an emulator alone (docs/testing.md)" }.toList()
}

/** Also `x == true && y`, which asks for something, so what stands behind a comparison does not count. */
private val constant = Regex("""\bif\s*\(\s*(?:true|false)\s*\)|(?:&&|\|\|)\s*(?:true|false)\b(?!\s*[=!]=)|(?<![=!]=)(?<![=!]=\s)\b(?:true|false)\s*(?:&&|\|\|)""")

/** What a test breaks on purpose looks like this, and left behind it turns a check off without a word. */
private fun constantFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") && !path.endsWith(".java") || testCode.containsMatchIn(path)) return emptyList()
    val code = withoutComments(text)
    return constant.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: '${it.value}' decides nothing: a check that somebody turned off?" }.toList()
}

private val broughtOnly = Regex("""\bandroidx\.(?:appcompat|fragment|datastore)\.\w|\bTheme\.AppCompat\b""")

/** Google's libraries bring these three along (2.8); a class of ours that used one would keep it. */
private fun broughtFaults(path: String, text: String): List<String> {
    if (!Regex("""\.(?:kt|java|xml)$""").containsMatchIn(path)) return emptyList()
    val code = if (path.endsWith(".xml")) text else withoutComments(text)
    return broughtOnly.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: no code of Plain's uses ${it.value}…; it is here for Google's libraries alone (2.8)" }.toList()
}

/** WebView's own call, which needs no receiver. A test on a phone plays the page with it. */
private const val ASKS_THE_PAGE = "evaluateJavascript"
/** A call, not a stand-in that has a function of that name. */
private val runsScript = Regex("""(?<!\bfun )\b(executeJavaScript|evaluateJavascript)\b(?!`)""")

/** Alone of all that are called so it takes nothing: a sign-in brings a name, a request of our own brings itself. In `core/` Android cannot be named (`checkLayers`), and storage has a `proceed()` of its own. */
private val goesOn = Regex("""\bproceed\s*\(\s*\)|::\s*proceed\b""")

/** Its two sisters give the error stream or take what is said to the command. */
private val drops = Regex("""\.\s*executeShellCommand\s*\(""")

private val receiver = Regex("""(?<!\bobject\s{0,3}:\s{0,3})\bBroadcastReceiver\s*\(\s*\)""")
/** The class that holds the process. */
private const val RECEIVER_HOME = "platform/android/src/main/kotlin/com/plainbrowser/platform/android/HoldProcess.kt"

private val madeByUs = Regex("""\binner\s+class\b""")
private val anyClass = Regex("""\b(?:inner\s+)?class\s+\w""")

/**
 * A receiver that touches the disk in `onReceive` ends a debug build and slows a start (step A1.2). Meant are those that Android makes. An `object :` and an
 * `inner class` need something of ours around them, such as a window, so only we can make one.
 */
private fun receiverFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") || path == RECEIVER_HOME) return emptyList()
    val code = withoutComments(text)
    fun isMadeByUs(at: Int) = anyClass.findAll(code.substring(0, at)).lastOrNull()?.let { madeByUs.containsMatchIn(it.value) } == true
    return receiver.findAll(code).filterNot { isMadeByUs(it.range.first) }.map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: extend HeldReceiver, which works off the main thread (A1.2)" }.toList()
}

private val warmsUpItself = Regex("""\bwarmupIterations\b|\bBaselineProfileMode\s*\.\s*Disable\b|\bPartial\s*\([^)]*,""")

/** Once for each place: one mode may break it in three ways. */
private fun warmUpFaults(path: String, text: String): List<String> {
    if (!path.startsWith("benchmark/")) return emptyList()
    val code = withoutComments(text)
    return warmsUpItself.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: Plain is measured with its Baseline Profile (`Journeys`), never warmed up: Macrobenchmark's warm-up fails at the renderer of a WebView, which saves no profile (2.13)" }.distinct().toList()
}

private const val WEBVIEW = "engine/web-webview/src/main/kotlin/com/plainbrowser/engine/webwebview"
/** Calls that need no view, and so none that has started. `getCurrentWebViewPackage` only asks the system. */
private val withoutAView = Regex(
    """\bisFeatureSupported\b|\bgetDefaultUserAgent\b|\bWebView\s*\.\s*(?!findAddress\b)[a-z]\w*|""" +
        """\b(?:WebViewDatabase|TracingController|ProxyController|ProfileStore)\s*\.\s*getInstance\b|""" +
        """\bWebViewCompat\s*\.\s*(?:startUpWebView|isMultiProcessEnabled|getVariationsHeader|setSafeBrowsing\w*|getSafeBrowsing\w*|setDefaultTrafficStatsTag)\b""",
)

/** Whoever reaches the engine first loads it, on the thread where he stands (docs/plan/02, 2.14). */
private fun engineFaults(path: String, text: String): List<String> {
    if (!path.startsWith("engine/web-webview/src/main/") || path == "$WEBVIEW/EngineAccess.kt") return emptyList()
    val code = withoutComments(text)
    return withoutAView.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: ${it.value} reaches the engine without a view; EngineAccess does that alone (docs/plan/02, 2.14)" }.toList()
}

private val ofTheDefaultProfile = Regex("""\b(?:CookieManager|WebStorage|GeolocationPermissions|ServiceWorkerController(?:Compat)?)\s*(?:\.|::)\s*getInstance\b""")

/** The engine's list of answers about the place: Plain keeps its own, for each site, and whoever reads this one waits for the disk on the main thread (docs/decisions.md). */
private val placesOfTheEngine = Regex("""\b(?:geolocationPermissions|getGeolocationPermissions)\b""")

/** One file asks the engine for a profile, and `ProfileGate` alone asks that file; the factory hands it on. Whoever makes one by a name of his own may get somebody's sign-ins, or lose them. */
private val aProfile = Regex("""\b(?:getOrCreateProfile|allProfileNames|getAllProfileNames)\b|\bWebViewCompat\s*(?:\.|::)\s*setProfile\b|\bEngineProfiles\b|\bprofiles\s*\.\s*make\b""")
private const val ENGINE = "engine/web/src/main/kotlin/com/plainbrowser/engine/web"
/** Beside the engine alone: Plain's own list of profiles has some of these names. `WebViewCompat.getProfile(view)` says which one a view has, and makes none. */
private val besideTheEngine = Regex("""\b(?:deleteProfile|setProfile)\b|(?<!\bWebViewCompat\s{0,99})(?:\.|::)\s*getProfile\b""")
private val profileHomes = setOf("$WEBVIEW/WebViewProfiles.kt", "$WEBVIEW/WebViewFactory.kt", "$ENGINE/EngineProfiles.kt", "$ENGINE/ProfileGate.kt")

/** They know the default profile alone (probe 7 of docs/plan/02): a tab of another one would get the wrong cookies, or keep what was to be cleared. */
private fun profileFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") && !path.endsWith(".java") || path.startsWith("spikes/") || test.containsMatchIn(path)) return emptyList()
    val code = withoutComments(text)
    return ofTheDefaultProfile.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: ${it.value} is the default profile's alone; ask the tab's own `Profile` (docs/plan/02, 2.5)" }.toList() +
        placesOfTheEngine.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: ${it.value} is a list of the engine that stays empty (docs/plan/02, WE-025)" }.toList() +
        if (path in profileHomes) emptyList() else (aProfile.findAll(code) + if (path.startsWith("engine/web-webview/")) besideTheEngine.findAll(code) else emptySequence()).distinctBy { it.range.last }.map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: ${it.value} is another way to a profile than ProfileGate (docs/plan/02, 2.5)" }.toList()
}

private const val APP = "app/src/main/kotlin/com/plainbrowser/app"
private const val COMPOSE_HOST = "ui/design-system-compose/src/main/kotlin/com/plainbrowser/ui/designsystem/compose/PlainComposeHost.kt"
/** The two Activities that have something to keep. They hand it to `WindowState`, which writes it. */
private val savesByWindowState = setOf("$APP/BrowserActivity.kt", "$APP/ShareActivity.kt")
private val savesItself = Regex("""\bonSaveInstanceState\b|\bSavedStateHandle\b|\bsavedStateRegistry\b|\bSavedStateRegistryController\b""")
private val writesTheState = Regex("""\bout(?:Persistent)?State\s*\.\s*(?:put|setClassLoader)|\bout(?:Persistent)?State\s*\[""")
private val composeWindow = Regex(
    """\b(?:Abstract)?ComposeView\b|\bsetContent\s*\{|\bimport\s+androidx\.compose\.ui\.window\.(?:Dialog|Popup|\*)(?!\w)|""" +
        """\bandroidx\.compose\.material3\.(?:\w*AlertDialog|\w*Dialog|ModalBottomSheet|\w*DropdownMenu)(?!\w)""",
)
private val collects = Regex("""\.\s*(?:(?!collect\w*AsState)collect\w*|launchIn)\s*[({]""")

private val ofAndroid = Regex("""\bandroidx?\s*\.\s*\w""")
private val closes = Regex("""(?<!\bprivate )\bfun\s+close\s*\(\s*\)""")

/** What a screen shows, without a View: it follows its store from `load()` until its screen calls `close()`. */
private fun isAModel(code: String) = !ofAndroid.containsMatchIn(code) && closes.containsMatchIn(code)

private val snapshot = Regex("""\bsnapshotFlow\s*$""")
private val effect = Regex("""\bLaunchedEffect\s*\([^{}]*\)\s*$""")

/** `LaunchedEffect(a) { snapshotFlow { b }.collect(c) }`: Compose's own state, which ends with the composition. Nothing may stand between the two. */
private fun isOfAnEffect(code: String, at: Int): Boolean {
    val end = code.substring(0, at).trimEnd().length - 1
    if (end < 0 || code[end] != '}') return false
    val own = opens(code, end - 1)
    return own >= 0 && snapshot.containsMatchIn(code.substring(0, own)) && opens(code, own - 1).let { it >= 0 && effect.containsMatchIn(code.substring(0, it)) }
}

/** The brace around [from], or -1. */
private fun opens(code: String, from: Int): Int {
    var depth = 0
    for (at in from downTo 0) when (code[at]) { '}' -> depth++; '{' -> if (depth-- == 0) return at }
    return -1
}

/**
 * What a window hands to Android leaves Plain's reach, a private text too, so one place writes it; and Compose, whose values would go there by themselves and
 * which may not start before the first frame, stands in one host (docs/plan/01, 2.2 and 2.3). A flow that a View collects itself runs on in a stopped window.
 */
private fun windowFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") && !path.endsWith(".java") || path.startsWith("spikes/") || test.containsMatchIn(path)) return emptyList()
    val code = withoutComments(text)
    fun find(what: Regex, why: String) = what.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: $why" }.toList()
    return (if (path in savesByWindowState) emptyList() else find(savesItself, "WindowState alone writes what Android keeps of a window (2.3)")) +
        find(writesTheState, "WindowState alone writes what Android keeps of a window (2.3)") +
        (if (path == COMPOSE_HOST) emptyList() else find(composeWindow, "Compose stands in PlainComposeHost, and its windows are PlainDialog and PlainPopup (2.2, 2.3)")) +
        (if (!path.startsWith("ui/") || isAModel(code)) emptyList() else collects.findAll(code).filterNot { isOfAnEffect(code, it.range.first) }.map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: a View follows a flow with whileStarted (2.3)" }.toList())
}

private val tracing = Regex("""\bandroid\.os\.Trace\b|\bandroidx\.tracing\b""")
private val made = Regex("""\b(Signpost|WriteSite|ReadSite)\s*\(\s*("[\w. ]+"\s*\))?|::\s*(?:Signpost|WriteSite|ReadSite)\b(?!\s*::)""")
private const val SIGNPOSTS = "core/signposts/src/main/kotlin/com/plainbrowser/core/signposts"

/**
 * One file writes into the system trace (2.13). A signpost's name and the place of a failed write or read are closed types: the compiler lets only
 * `:core:signposts` make one, and in there only the three lists may, each from a plain text, so that none can hold an address or a title.
 */
private fun signpostFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") || "/src/test" in path || "/src/androidTest" in path) return emptyList()
    fun at(match: MatchResult) = "$path:${text.substring(0, match.range.first).count { it == '\n' } + 1}"
    return tracing.findAll(text).filter { !path.endsWith("/TraceSink.kt") }
        .map { "${at(it)}: mark it through Signposter; TraceSink alone writes into the trace (2.13)" }.toList() +
        made.findAll(text).filter { it.groupValues[2].isEmpty() || path != "$SIGNPOSTS/${it.groupValues[1]}s.kt" }
            .map { "${at(it)}: a signpost is made in Signposts.kt and a place in WriteSites.kt or ReadSites.kt, from a plain text (2.13)" }
}

private const val HTTP = "core/http/src/main/kotlin/com/plainbrowser/core/http"
private val library = Regex("""\bOkHttpClient\b""")
private val system = Regex("""\bjava\.net\.(?:URL|http|\*|Http\w*)(?!\w)|\bjavax\.net\.ssl\.(?:HttpsURLConnection|\*)|\bandroid\.net\.http\.\w*(?:Engine|Client)\b|\bopenConnection\s*\(|\bopenStream\s*\(""")
private val testServer = Regex("""\bLoopbackServer\b""")
/** On the real servers are other people's accounts. Two tests may make one: of the clients' rules, with hosts that nobody has, and of which server a build has. */
private val realServer = Regex("""\bPlainServer\s*\.\s*of\b|\bPlainServer\s*::\s*of\b""")
private val networkLog = Regex("""\bNetworkLog\b""")
/** Both read the list of public suffixes, which no app of ours holds (AppVariants.kt). */
private val suffixes = Regex("""\btopPrivateDomain\b|\bokhttp3\.Cookie\b""")
private val test = Regex("""/src/(test|androidTest)\w*/|^(testing|uitests)/""")

/**
 * One file of `:core:http` makes HTTP clients, and nobody uses the system's own (2.5). The test server's exception to HTTPS is named by the source
 * set `testServer` of `:app` alone, which only `debug` and `traffic` have (AP-026).
 */
private fun httpFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") && !path.endsWith(".java") || test.containsMatchIn(path.replace("app/src/testServer/", "app/"))) return emptyList()
    val code = withoutComments(text)
    fun find(what: Regex, why: String) = what.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: $why" }.toList()
    return (if (path == "$HTTP/ClientFactory.kt") emptyList() else find(library, "ClientFactory alone makes an HTTP client; ask PlainHttp for one (2.5)")) +
        find(system, "HTTP goes through PlainHttp, never through the system's own client (2.5)") +
        (if (path == "$HTTP/LoopbackServer.kt" || path.startsWith("app/src/testServer/")) emptyList() else find(testServer, "the test server's exception belongs to app/src/testServer (AP-026)")) +
        (if (path == "$HTTP/NetworkLog.kt" || path.startsWith("app/src/traffic/")) emptyList() else find(networkLog, "the network log belongs to app/src/traffic (docs/plan/01, 2.4)")) +
        find(suffixes, "the app has no list of public suffixes, which this reads")
}

/** A test speaks with a server that it made itself (`LoopbackServer`), whatever it forgets. */
private fun realServerFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") || !test.containsMatchIn(path) || path.startsWith("app/src/testServer/") || path.startsWith("core/http/src/test/") || path == TEST_SERVER_TESTS) return emptyList()
    val code = withoutComments(text)
    return realServer.findAll(code).map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: a test makes its own server and names it with LoopbackServer (docs/plan/05, M5.1)" }.toList()
}

private const val TEST_SERVER_TESTS = "app/src/testDebug/kotlin/com/plainbrowser/app/TestServerTests.kt"
private val privateColor = Regex("""\bPalette\s*\.\s*(?:coal|private)\w*|\bimport\s+com\.plainbrowser\.ui\.designsystem\.Palette\.(?:coal\w*|private\w*|\*)|(?i:\b0x(?:[0-9a-f]{2})?(?:121212|212121|2c2c2c|0c0c0c|ececec|f4f4f4)\b)""")
private val colorHomes = listOf("ui/design-system/", "ui/design-system-compose/", "app/src/devFullDebug/")

/**
 * What is private looks private in one place: the theme overlay and its Compose twin give a surface its Look, and the roles follow it. A
 * screen that names a private colour, or writes one of Coal's, would stay behind when Coal changes (docs/plan/03, 2.2).
 */
private fun privateColorFaults(path: String, text: String): List<String> {
    if (!path.endsWith(".kt") && !path.endsWith(".java") || colorHomes.any(path::startsWith) || "/src/test" in path || "/src/androidTest" in path) return emptyList()
    return privateColor.findAll(text).map {
        "$path:${text.substring(0, it.range.first).count { c -> c == '\n' } + 1}: ${it.value} is the design system's own; ask for the role with the surface's Look (docs/plan/03, P3-01)"
    }.toList()
}

private const val MOTION = "ui/design-system/src/main/kotlin/com/plainbrowser/ui/designsystem"
private val numberInside = Regex("""(?<![\w.])\.?\d""")
/** What takes the numbers of a motion: ours, Compose's and Android's. */
private const val TAKES_NUMBERS = """[sS]pring|\w*SpringSpec|SpringForce|tween|TweenSpec|keyframes|Curve|Fade|CubicBezierEasing|PathInterpolator"""
/** Compose's own motion, which takes Material's numbers when it is given none. */
private const val TAKES_A_SPEC = """animate\w*AsState|animateContentSize|animateTo|animateItem|Crossfade|(?<!fun )(?:fade|scale|slide|expand|shrink)(?:In|Out)\w*"""
private const val OTHER_MOTION = """ObjectAnimator|(?:FastOut|LinearOut)\w*(?:Easing|Interpolator)|LinearEasing|(?<!\bCurve\.)Ease(?:In|Out)\w*|""" +
    """(?:Linear|Accelerate|Decelerate|AccelerateDecelerate|Overshoot|Anticipate|AnticipateOvershoot|Bounce)Interpolator"""
private const val TYPES = """\s*(?:<[^<>()]*>)?\s*"""
private val takesNumbers = Regex("""(?<!\bclass )\b(?:$TAKES_NUMBERS|setDuration|setStartDelay|setStiffness|setDampingRatio|setDurationMillis)$TYPES\(""")
private val takesASpec = Regex("""(?<!\bclass )\b(?:$TAKES_A_SPEC)$TYPES\(""")
private val otherMotion = Regex("""\b(?:$OTHER_MOTION)\b|\bSpring\.(?:DampingRatio|Stiffness)\w+""")
private val numberSet = Regex("""\b(?:stiffness|dampingRatio|durationMillis|delayMillis|startDelay)\s*=\s*\.?\d|\.duration\s*=\s*\.?\d""")
/** Under another name none of these would be seen. */
private val otherName = Regex("""(?m)^\s*import\s+[\w.]*\.(?:$TAKES_NUMBERS|$TAKES_A_SPEC|$OTHER_MOTION)\s+as\s+\w+""")
/** An argument that is a spec: named so, made by `spec(...)`, or a value that is called one. Not a word that happens to hold "spec". */
private val aSpec = Regex("""\b(?:\w+S|s)pec\b""")
private val lengthWritten = Regex("""\b\d[\d_]*(?:\.\d+)?\.(?:milliseconds|seconds)\b""")

/** What stands in the brackets that open at the end of [match]. */
private fun inBrackets(text: String, match: MatchResult): String {
    var depth = 1
    var at = match.range.last + 1
    while (at < text.length && depth > 0) when (text[at++]) { '(' -> depth++; ')' -> depth-- }
    return text.substring(match.range.last + 1, maxOf(match.range.last + 1, at - 1))
}

/** One vocabulary of motion (docs/plan/03, TD-047): a spring, a length of time or an easing with numbers of its own stands in `Motion.kt` alone. */
private fun motionFaults(path: String, text: String): List<String> {
    fun fault(match: MatchResult) = "$path:${text.substring(0, match.range.first).count { it == '\n' } + 1}: ${match.value.trim()} brings its own motion; take one of Motion.kt's, or add one there with its reason (docs/plan/03, TD-047)"
    if ("/src/test" in path || "/src/androidTest" in path) return emptyList()
    if (Regex("""/res/(?:anim|animator|interpolator)[\w-]*/[^/]*\.xml$""").containsMatchIn(path)) return listOf("$path: a motion in the resources has numbers of its own; run it from Motion.kt (docs/plan/03, TD-047)")
    if (!path.endsWith(".kt") && !path.endsWith(".java") || path == "$MOTION/Motion.kt" || path == "$MOTION/Curve.kt") return emptyList()
    val numbers = takesNumbers.findAll(text).filter { call ->
        val inside = inBrackets(text, call)
        // Left empty, Compose's two take numbers of their own.
        numberInside.containsMatchIn(inside) || inside.isBlank() && (call.value.startsWith("spring") || call.value.startsWith("tween"))
    }
    val specs = takesASpec.findAll(text).filter { !aSpec.containsMatchIn(inBrackets(text, it)) }
    val lengths = if (path.startsWith("ui/")) lengthWritten.findAll(text) else emptySequence()
    return (numbers + specs + otherMotion.findAll(text) + numberSet.findAll(text) + otherName.findAll(text) + lengths).sortedBy { it.range.first }.map(::fault).toList()
}

private val shipped = Regex("""(\w*?)(debug|release|preview|benchmark|traffic)RuntimeClasspath""", RegexOption.IGNORE_CASE)

/**
 * A library that has one version in a debug build and another in the release: then the tests run on something people do not get. Only the build
 * types of the same app are compared; Plain with Messages may well bring a newer library than the browser alone.
 */
fun versionFaults(path: String, lock: String): List<String> {
    val versions = sortedMapOf<String, MutableSet<String>>()
    for (line in lock.lines().filter { '=' in it && !it.startsWith("#") && !it.startsWith("empty=") }) {
        val (library, version) = line.substringBefore('=').let { it.substringBeforeLast(':') to it.substringAfterLast(':') }
        for (name in line.substringAfter('=').split(',')) {
            val app = shipped.matchEntire(name)?.groupValues?.get(1) ?: continue
            versions.getOrPut("$library in ${app.ifEmpty { "every variant" }}") { sortedSetOf() } += version
        }
    }
    return versions.filterValues { it.size > 1 }.map { (library, found) ->
        "$path: $library is ${found.joinToString(" and ")}, by the build type. Give it one version (a constraint, as in plain.android.compose), then write the locks without plainLint"
    }
}

private val optIn = Regex("""(?i)opt-?in\b""")

private val plugin = Regex("""\bid\s*\(\s*"([^"]+)"|\bkotlin\s*\(\s*"([^"]+)"\s*\)|^\s*`([\w-]+)`|[;{]\s*`([\w-]+)`|\bapply\s*\(\s*(?:plugin\s*=\s*)?"([^"]+)"|\b(alias\s*\(|apply\s*<)""")

/** Plugins that a build file applies and nobody approved. */
fun pluginFaults(path: String, text: String, approved: Set<String>): List<String> {
    if (!path.endsWith(".gradle.kts")) return emptyList()
    return text.lines().flatMapIndexed { index, line ->
        plugin.findAll(line).mapNotNull { match ->
            val found = match.groupValues.drop(1)
            val name = if (found[1].isNotEmpty()) "org.jetbrains.kotlin.${found[1]}" else found.first { it.isNotEmpty() }
            "$path:${index + 1}: the plugin $name is not in gradle/plugins.txt".takeIf { name !in approved }
        }
    }
}

/** A build file or a source file that no convention plugin watches over. */
fun moduleFault(path: String, modules: List<String>, strangers: List<String>): String? {
    if (path == "build.gradle.kts" || path == "settings.gradle.kts" || path.startsWith("build-logic/")) return null
    val nearest = (modules + strangers).filter { path.startsWith("$it/") }.maxByOrNull { it.length }
    return "$path: no module with a plain.* convention plugin holds this file".takeIf { nearest == null || nearest in strangers }
}
