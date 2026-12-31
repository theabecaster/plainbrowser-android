import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URI
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

/** The static half of `nativeTrafficCheck`: small classes with one caller each, compiled here and read as the task reads them. */
class NativeTrafficTest {
    @TempDir lateinit var root: File
    private val parts = gradleDir.resolve("native-traffic.tsv").readText()
    private val host = "api.plainbrowser.com"

    private val browser = Composition("browser", Switches(mlkit = false, cast = false, referrerSpike = false))
    private val full = browser.copy(edition = "full")
    private val fullWithAll = Composition("full", Switches(mlkit = true, cast = true, referrerSpike = false))
    private val spike = Composition("browser", Switches(mlkit = false, cast = false, referrerSpike = true))

    /** What the callers are compiled against: the shapes of Plain's, Android's and Google's classes. */
    private val stubs = listOf(
        "package com.plainbrowser.core.http; public class PlainHttp { public static final PlainHttp INSTANCE = new PlainHttp(); " +
            NativeTrafficRules.CLIENTS.joinToString(" ") { "public Object $it() { return null; }" } + " }",
        "package com.plainbrowser.core.http; public class PlainServer { public static final Companion Companion = new Companion(); public static class Companion { public PlainServer of(String host) { return null; } } public String name() { return null; } }",
        "package android.net.nsd; public class NsdManager { public void registerService(Object a) {} public void discoverServices(Object a) {} public void resolveService(Object a) {} public void stopServiceDiscovery(Object a) {} }",
        "package android.net; public class Network { public javax.net.SocketFactory getSocketFactory() { return null; } public java.net.URLConnection openConnection(Object a) { return null; } public void bindSocket(java.net.Socket a) {} }",
        "package android.net; public class ConnectivityManager { public Object getActiveNetwork() { return null; } public void requestNetwork(Object a) {} public static class NetworkCallback { } }",
        "package android.media; public class MediaPlayer { public void setDataSource(String a) {} public void start() {} }",
        "package kotlin.io; public class TextStreamsKt { public static byte[] readBytes(java.net.URL a) { return null; } }",
        "package android.webkit; public class WebView { public void loadUrl(String a) {} }",
        "package android.net.http; public class SslError { public int getPrimaryError() { return 0; } }",
        "package android.net.http; public class HttpEngine { public static void open() {} }",
        "package android.system; public class Os { public static void socket() {} public static void fsync() {} }",
        "package okhttp3; public class OkHttpClient { }",
        "package com.google.android.gms.cast.framework.media; public class RemoteMediaClient { public void load(Object a) {} public void pause() {} }",
        "package com.android.installreferrer.api; public class InstallReferrerClient { public void startConnection(Object a) {} }",
    )

    private fun compile(vararg sources: String, into: File): File {
        val files = sources.map { text ->
            val name = Regex("""package ([\w.]+);""").find(text)!!.groupValues[1] + "." + Regex("""class (\w+)""").find(text)!!.groupValues[1]
            object : SimpleJavaFileObject(URI("string:///${name.replace('.', '/')}.java"), JavaFileObject.Kind.SOURCE) {
                override fun getCharContent(ignoreEncodingErrors: Boolean) = text
            }
        }
        into.mkdirs()
        val said = java.io.StringWriter()
        val done = ToolProvider.getSystemJavaCompiler().getTask(said, null, null, listOf("-d", into.path, "-cp", root.resolve("stubs").path, "-Xlint:none", "--release", "17"), null, files).call()
        assertTrue(done) { said.toString() }
        return into
    }

    /** The calls of a class `com.a.Caller` in [module] whose method does [code]. */
    private fun calls(module: String, code: String): List<NetworkCall> {
        if (!root.resolve("stubs").exists()) compile(*stubs.toTypedArray(), into = root.resolve("stubs"))
        val folder = File.createTempFile("caller", "", root).apply { delete() }
        val source = "package com.a; class Caller { void act(Object a, javax.net.SocketFactory f, java.net.ServerSocket l, java.net.Socket s, android.net.Network w) throws Exception { $code } }"
        return CallReader(module).apply { readAll(compile(source, into = folder)) }.calls
    }

    private fun faults(build: Composition, module: String, code: String, vararg lines: String) =
        NativeTrafficRules(parts, lines.joinToString("\n") { it.replace(' ', '\t') }).faults(build, setOf(module), calls(module, code), host)

    private fun passes(build: Composition, module: String, code: String, vararg lines: String) = assertEquals(emptyList<String>(), faults(build, module, code, *lines))

    /** Exactly one fault, with each of [says] in it. */
    private fun fails(says: List<String>, build: Composition, module: String, code: String, vararg lines: String) {
        val faults = faults(build, module, code, *lines)
        assertEquals(1, faults.size) { "$faults" }
        for (text in says) assertTrue(text in faults.single()) { "expected \"$text\" in: ${faults.single()}" }
    }

    private val icon = "com.plainbrowser.core.http.PlainHttp.INSTANCE.favicon();"

    /** Kotlin makes the object `PlainHttp` as its class loads: that is no client. */
    @Test fun theMakersAreTheClientsAlone() {
        val folder = root.resolve("http")
        compile(
            "package com.plainbrowser.core.http; class IconFetches { }",
            "package com.plainbrowser.core.http; public class PlainHttp { public static final PlainHttp INSTANCE = new PlainHttp(); public Object favicon() { return new IconFetches(); } }",
            into = folder,
        )
        val reader = CallReader(":core:http").apply { readAll(folder) }
        assertEquals(mapOf("favicon" to setOf("com.plainbrowser.core.http.IconFetches")), reader.makers.mapValues { it.value.toSet() })
    }

    @Test fun aCallerNeedsItsRow() {
        fails(listOf(":engine:web com.a.Caller calls PlainHttp.favicon, and no line of docs/data-safety/native-calls.txt", "favicon (row 2), mediaPicture (row 16)", "add \""), browser, ":engine:web", icon)
        passes(browser, ":engine:web", icon, ":engine:web com.a.Caller PlainHttp.favicon favicon 2 all")
        // Another module's line is no line for this one, nor is another call's.
        fails(listOf("no line of"), browser, ":engine:web", icon, ":engine:reader com.a.Caller PlainHttp.favicon favicon 2 all")
        fails(listOf("no line of"), browser, ":engine:web", icon, ":engine:reader com.a.Caller PlainHttp.webContent webContent 3 all")
    }

    @Test fun everyClientCounts() {
        for (client in NativeTrafficRules.CLIENTS) fails(listOf("calls PlainHttp.$client, and no line"), fullWithAll, ":app", "com.plainbrowser.core.http.PlainHttp.INSTANCE.$client();")
    }

    /** A lambda, and a method that is handed on, are callers too. */
    @Test fun aHiddenCallCounts() {
        for (code in listOf("Runnable r = () -> { $icon };", "java.util.function.Supplier<Object> r = com.plainbrowser.core.http.PlainHttp.INSTANCE::favicon;", "new Object() { void b() { $icon } };"))
            fails(listOf("com.a.Caller calls PlainHttp.favicon"), browser, ":engine:web", code)
    }

    @Test fun aRowThatTheBuildDoesNotDeclareFails() {
        val chat = "com.plainbrowser.core.http.PlainHttp.INSTANCE.api();"
        passes(full, ":engine:messages", chat, ":engine:messages com.a.Caller PlainHttp.api api 5 full")
        fails(listOf("calls PlainHttp.api for row 5, which this build does not declare (browser, ML Kit off, Cast off)", "for full", "Take the call out"),
            browser, ":engine:messages", chat, ":engine:messages com.a.Caller PlainHttp.api api 5 full")
        // The part is for all builds, and this caller's line for one edition.
        passes(full, ":engine:web", icon, ":engine:web com.a.Caller PlainHttp.favicon favicon 2 full")
        fails(listOf("calls PlainHttp.favicon for row 2, which this build does not declare"), browser, ":engine:web", icon, ":engine:web com.a.Caller PlainHttp.favicon favicon 2 full")
        // Reports need ML Kit in both editions.
        val report = "com.plainbrowser.core.http.PlainHttp.INSTANCE.reports();"
        passes(fullWithAll, ":engine:intelligence-report", report, ":engine:intelligence-report com.a.Caller PlainHttp.reports reports 12 mlkit")
        fails(listOf("row 12, which this build does not declare"), full, ":engine:intelligence-report", report, ":engine:intelligence-report com.a.Caller PlainHttp.reports reports 12 mlkit")
    }

    @Test fun aNameThatIsLookedUpCounts() {
        for ((code, call) in listOf(
            "java.net.InetAddress.getAllByName(\"a\");" to "java.net.InetAddress.getAllByName",
            "java.net.Inet6Address.getByName(\"a\");" to "java.net.Inet6Address.getByName",
            "new java.net.InetSocketAddress(\"a\", 1);" to "java.net.InetSocketAddress.<init>",
        )) {
            fails(listOf("calls $call, and no line", "lookup (row 4)"), browser, ":core:http", code)
            passes(browser, ":engine:web", code, ":engine:web com.a.Caller $call lookup 4 all")
        }
        // Numbers are no names.
        passes(browser, ":engine:web", "java.net.InetAddress.getByAddress(new byte[4]); new java.net.InetSocketAddress(1);")
    }

    private val listener = "new java.net.ServerSocket(0); l.accept().getInputStream(); ((android.net.nsd.NsdManager) a).registerService(a); ((android.net.nsd.NsdManager) a).stopServiceDiscovery(a);"
    private val probe = "w.getSocketFactory().createSocket().getOutputStream();"
    private val nearby = listOf("java.net.ServerSocket.<init>", "android.net.nsd.NsdManager.registerService", "android.net.Network.getSocketFactory", "javax.net.SocketFactory.createSocket")
        .map { ":engine:nearby com.a.Caller $it nearby 9 full" }.toTypedArray()

    @Test fun peopleNearbyPassesOnFullAlone() {
        passes(full, ":engine:nearby", listener + probe, *nearby)
        val faults = faults(browser, ":engine:nearby", listener + probe, *nearby)
        assertEquals(4, faults.size) { "$faults" }
        assertTrue(faults.all { "for row 9, which this build does not declare" in it }) { "$faults" }
    }

    @Test fun socketsBelongToPeopleNearby() {
        for (module in listOf(":engine:web", ":engine:messages", ":app")) {
            fails(listOf("$module com.a.Caller calls java.net.Socket.<init>: network code goes through a PlainHttp client"), full, module, "new java.net.Socket();")
            fails(listOf("java.net.ServerSocket.<init>"), full, module, "new java.net.ServerSocket(1);")
            fails(listOf("calls android.net.nsd.NsdManager.discoverServices: that belongs to :engine:nearby alone"), full, module, "((android.net.nsd.NsdManager) a).discoverServices(a);")
            fails(listOf("sockets belong to :engine:nearby alone"), full, module, "w.getSocketFactory();")
        }
    }

    /** What a probe does not need stays closed to People Nearby as well. */
    @Test fun peopleNearbyMayDoNothingElse() {
        for (code in listOf(
            "((java.net.HttpURLConnection) a).connect();", "new java.net.URL(\"http://a\");", "new java.net.Socket(\"a\", 1);", "javax.net.SocketFactory.getDefault();",
            "javax.net.ssl.SSLSocketFactory.getDefault();", "new java.net.DatagramSocket();", "w.openConnection(a);", "w.bindSocket(s);", "java.nio.channels.SocketChannel.open();",
        )) {
            val faults = faults(full, ":engine:nearby", code)
            assertTrue(faults.isNotEmpty() && faults.all { "network code goes through a PlainHttp client" in it }) { "$code: $faults" }
        }
    }

    @Test fun anotherHttpLibraryFails() {
        for (code in listOf("new okhttp3.OkHttpClient();", "android.net.http.HttpEngine.open();", "java.net.http.HttpClient.newHttpClient();", "android.system.Os.socket();"))
            fails(listOf("com.a.Caller calls ", "network code goes through"), full, ":engine:web", code)
        assertTrue(faults(full, ":engine:web", "class Own extends java.net.Socket {}").any { "calls java.net.Socket.<extends>: network code" in it })
        passes(full, ":engine:web", "((android.net.http.SslError) a).getPrimaryError(); android.system.Os.fsync(); new java.net.URI(\"a\"); java.net.URLEncoder.encode(\"a\", \"b\");")
        // The one module that may.
        passes(full, ":core:http", "new okhttp3.OkHttpClient();")
    }

    /** The list of what asks the network has gaps. Where networking lives, a name that nobody has looked up is a question and no pass. */
    @Test fun aNameThatNobodyLookedUpIsAQuestion() {
        for ((code, call) in listOf(
            "javax.net.ssl.SSLContext.getDefault();" to "javax.net.ssl.SSLContext.getDefault", "new java.net.CookieManager();" to "java.net.CookieManager.<init>",
            "java.net.NetworkInterface.getByName(\"a\");" to "java.net.NetworkInterface.getByName", "java.nio.channels.Selector.open();" to "java.nio.channels.Selector.open",
            "((android.net.ConnectivityManager) a).requestNetwork(a);" to "android.net.ConnectivityManager.requestNetwork",
            "java.net.InetAddress.getLoopbackAddress();" to "java.net.InetAddress.getLoopbackAddress",
            // A type that is harmless by itself hands a URL on, and one of no network at all takes it.
            "new java.net.URI(\"http://a\").toURL();" to "java.net.URI.toURL", "kotlin.io.TextStreamsKt.readBytes(null);" to "kotlin.io.TextStreamsKt.readBytes",
            "((android.media.MediaPlayer) a).setDataSource(\"http://a\");" to "android.media.MediaPlayer.setDataSource",
        )) fails(listOf(":engine:web com.a.Caller calls $call: the map does not know whether that asks the network", "HARMLESS"), full, ":engine:web", code)
        passes(full, ":engine:web", "((android.net.ConnectivityManager) a).getActiveNetwork(); new android.net.ConnectivityManager.NetworkCallback(); ((android.media.MediaPlayer) a).start(); " +
            "((java.nio.channels.FileChannel) a).size(); java.net.InetAddress.getByAddress(new byte[4]).getHostAddress(); new java.net.SocketTimeoutException();")
    }

    @Test fun castAndTheReferrerHaveTheirModules() {
        val load = "((com.google.android.gms.cast.framework.media.RemoteMediaClient) a).load(a); ((com.google.android.gms.cast.framework.media.RemoteMediaClient) a).pause();"
        val castLine = ":google:cast com.a.Caller com.google.android.gms.cast.framework.media.RemoteMediaClient.load cast 11 cast"
        passes(fullWithAll, ":google:cast", load, castLine)
        fails(listOf("for row 11, which this build does not declare"), full, ":google:cast", load, castLine)
        fails(listOf("belongs to :google:cast alone"), fullWithAll, ":engine:web", "((com.google.android.gms.cast.framework.media.RemoteMediaClient) a).load(a);")
        val read = "((com.android.installreferrer.api.InstallReferrerClient) a).startConnection(a);"
        val line = ":google:referrer com.a.Caller com.android.installreferrer.api.InstallReferrerClient.startConnection"
        passes(spike, ":google:referrer", read, "$line referrerSpike 10 referrerSpike")
        fails(listOf("for row 10, which this build does not declare"), full, ":google:referrer", read, "$line referrerSpike 10 referrerSpike")
        passes(full, ":google:referrer", read, "$line referrer 10 full")
    }

    @Test fun theListIsKeptClean() {
        val line = ":engine:web com.a.Caller PlainHttp.favicon"
        fails(listOf("a line for a call that is not there any more, delete it"), browser, ":engine:web", "", "$line favicon 2 all")
        // A module that is not in this build is not asked for.
        passes(browser, ":engine:web", "", ":engine:messages com.a.Caller PlainHttp.api api 5 full")
        fails(listOf("has no part icons"), browser, ":engine:reader", "", "$line icons 2 all")
        fails(listOf("the part favicon belongs to row 2"), browser, ":engine:reader", "", "$line favicon 3 all")
        fails(listOf("the part webContent is for webContent, not for PlainHttp.favicon"), browser, ":engine:reader", "", "$line webContent 3 all")
        fails(listOf("row 5 is declared for full alone"), browser, ":engine:reader", "", ":engine:messages com.a.Caller PlainHttp.api api 5 all")
    }

    @Test fun aShippedBuildKnowsOneServer() {
        fun server(value: String) = "com.plainbrowser.core.http.PlainServer.Companion.of($value);"
        passes(browser, ":app", server("\"api.plainbrowser.com\""))
        fails(listOf(":app com.a.Caller makes a PlainServer from \"api.dev.plainbrowser.com\": this build knows api.plainbrowser.com alone"), browser, ":app", server("\"api.dev.plainbrowser.com\""))
        fails(listOf("from what no constant says"), browser, ":app", server("a.toString()"))
        fails(listOf("from what no constant says"), browser, ":app", server("a == null ? \"evil.example\" : \"api.plainbrowser.com\""))
    }

    /** `:core:http` makes servers by its own rules, and to read what a server is makes none. Anywhere else it is made from a name alone. */
    @Test fun onlyMakingAServerCounts() {
        val server = "com.plainbrowser.core.http.PlainServer"
        passes(browser, ":core:http", "new $server().name(); $server.Companion.of(a.toString());")
        passes(browser, ":app", "(($server) a).name();")
        fails(listOf(":app com.a.Caller makes a PlainServer from what no constant says"), browser, ":app", "new $server();")
    }

    private val line = ":engine:web com.a.Caller PlainHttp.favicon favicon 2 all"
    private fun waiting(table: String, vararg held: String) =
        NativeTrafficRules(table, line.replace(' ', '\t')).waiting(browser, calls(":engine:web", icon), mapOf("favicon" to setOf("com.x.Icons"))) { if (it in held) Fate.HELD else Fate.REMOVED }

    private fun only(faults: List<String>): String {
        assertEquals(1, faults.size) { "$faults" }
        return faults[0]
    }

    @Test fun anUploadWaitsForItsPart() {
        val refused = only(waiting(parts, "com.a.Caller", "com.x.Icons"))
        for (text in listOf("it holds :engine:web com.a.Caller, which calls PlainHttp.favicon for the part favicon, and that part waits for step 7.9", "Turn the part on in gradle/native-traffic.tsv"))
            assertTrue(text in refused) { refused }
        // R8 took the caller out.
        assertEquals(emptyList<String>(), waiting(parts))
        assertEquals(emptyList<String>(), waiting(parts.replace("\tall\twaits\t7.9", "\tall\ton\t7.9"), "com.a.Caller", "com.x.Icons"))
    }

    /** "Removed" has to be proved: a wrong name, or a list that says nothing, is refused with the caller's name. */
    @Test fun aCallerThatNoListNamesIsNoPass() {
        val refused = only(NativeTrafficRules(parts, line.replace(' ', '\t')).waiting(browser, calls(":engine:web", icon), emptyMap()) { Fate.UNKNOWN })
        assertTrue("neither usage.txt nor mapping.txt names :engine:web com.a.Caller, so nothing proves that R8 removed it, which calls PlainHttp.favicon" in refused) { refused }
    }

    @Test fun r8SaysWhatBecameOfAClass() {
        val lists = R8Lists(
            usage = "com.a.Gone\ncom.a.Inlined\ncom.a.Merged\ncom.a.Outer\ncom.a.Información\ncom.a.Partly:\n    3:4:void left()\n",
            mapping = "# compiler: R8\ncom.a.Kept -> a.b:\n# {\"id\":\"sourceFile\",\"fileName\":\"Gone.kt\"}\n    int field -> a\n    1:3:void com.a.Inlined.begin(int):12:14 -> b\n    1:3:void onCreate():9:9 -> b\n" +
                "    int com.a.Merged.count -> c\ncom.a.Partly -> com.a.Partly:\ncom.a.Outer\$load\$1 -> a.c:\ncom.a.Refs\$\$ExternalSyntheticLambda0 -> a.d:\ncom.b.Información -> a.e:\n",
        )
        for (name in listOf("Kept", "Inlined", "Merged", "Outer", "Partly", "Refs")) assertEquals(Fate.HELD, lists.fate("com.a.$name"), name)
        for (name in listOf("Gone", "Información")) assertEquals(Fate.REMOVED, lists.fate("com.a.$name"), name)
        assertEquals(Fate.HELD, lists.fate("com.b.Información"))
        assertEquals(Fate.UNKNOWN, lists.fate("com.a.Nobody"))
    }

    /** R8 has to leave a trace of each caller whose part waits, and of no other. */
    @Test fun whoseFateMatters() {
        fun waits(table: String, build: Composition = browser) = NativeTrafficRules(table, line.replace(' ', '\t')).waitingCallers(build, calls(":engine:web", icon))
        assertEquals(listOf("com.a.Caller"), waits(parts))
        assertEquals(emptyList<String>(), waits(parts.replace("\tall\twaits\t7.9", "\tall\ton\t7.9")))
    }

    /** Of two constructors with one name, one looks a host up. Whichever comes first, it is seen. */
    @Test fun aHarmlessCallHidesNoOther() {
        val (port, name) = "new java.net.InetSocketAddress(8080);" to "new java.net.InetSocketAddress(\"example.com\", 443);"
        for (code in listOf(port + name, name + port)) fails(listOf("calls java.net.InetSocketAddress.<init>, and no line", "lookup (row 4)"), browser, ":engine:web", code)
        passes(browser, ":engine:web", port + name, ":engine:web com.a.Caller java.net.InetSocketAddress.<init> lookup 4 all")
        fails(listOf("a line for a call that is not there any more"), browser, ":engine:web", port, ":engine:web com.a.Caller java.net.InetSocketAddress.<init> lookup 4 all")
    }

    /** The engine asks for a page because Plain tells it to: that is a row like any other. */
    @Test fun aPageThatTheEngineLoadsHasItsRow() {
        val load = "((android.webkit.WebView) a).loadUrl(\"http://a\");"
        fails(listOf("calls android.webkit.WebView.loadUrl, and no line", "hiddenPages (row 6), page (row 17)"), browser, ":engine:web-webview", load)
        passes(browser, ":engine:web-webview", load, ":engine:web-webview com.a.Caller android.webkit.WebView.loadUrl page 17 all")
        // A view of our own would be told to load by its own name.
        val own = "class Own extends android.webkit.WebView {}"
        fails(listOf("calls android.webkit.WebView.<extends>, and no line"), browser, ":engine:web-webview", own)
        passes(browser, ":engine:web-webview", own, ":engine:web-webview com.a.Caller android.webkit.WebView.<extends> page 17 all")
    }

    @Test fun aClientWithoutACallerIsNoPass() = assertEquals(
        listOf("it holds the client PlainHttp.favicon and no class that calls it: the map does not see who asks, so this build cannot be uploaded"), waiting(parts, "com.x.Icons"),
    )

    /** The rows are the plan's (docs/plan/06, 5.3.2). That their builds are too is asked by tools/tests/test_traffic.py, where the plan is. */
    @Test fun theTableHasEveryRow() {
        val rows = DependencyRules.lines(parts).map { it.split('\t') }
        // Rows 7 and 8 are Google's own traffic.
        assertEquals(((1..17) - setOf(7, 8)).toSet(), rows.map { it[1].toInt() }.toSet())
        // A row may have more parts than one, so their names count too.
        assertEquals(
            "suggestions favicon webContent mediaPicture lookup reports hiddenPages linkPreviewComposer linkPreviewShare linkPreviewRedirect api transfer embedCheck commentsRead nearby referrerSpike referrer cast page"
                .split(' ').toSet(),
            rows.map { it[0] }.toSet(),
        )
    }
}
