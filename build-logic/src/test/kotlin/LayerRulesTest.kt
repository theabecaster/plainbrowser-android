import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The layer rules of docs/plan/01, 2.5 on the real tables, without Gradle. Each case breaks one rule and expects that
 * rule's words and no others. How a build collects what is judged here: [LayerCheckTest].
 */
class LayerRulesTest {
    private val rules = LayerRules(gradleDir.resolve("modules.tsv").readText(), gradleDir.resolve("http-clients.tsv").readText())

    private fun allowed(from: String, to: String, scope: String = "main") = assertNull(rules.edgeFault(from, Edge(to, scope)))

    /** [side] is the half of the rule that must refuse alone: "uses" (the module's row) or "used by" (the other one's). */
    private fun refused(from: String, to: String, side: String, scope: String = "main") {
        assertEquals("$from may not use $to" + if (scope == "main") "" else " in $scope", rules.edgeFault(from, Edge(to, scope)))
        assertEquals(side, rules.refusals(from, Edge(to, scope)).joinToString(), "$from to $to")
    }

    @Test fun downward() {
        allowed(":engine:reader", ":core:storage")
        allowed(":core:storage", ":core:sqlite")
        allowed(":ui:shell", ":engine:web")
        allowed(":app", ":engine:web-webview")
    }

    @Test fun nothingLooksUpward() {
        refused(":core:storage", ":engine:reader", "uses, kind")
        refused(":platform:android", ":engine:reader", "uses")
        refused(":engine:web", ":ui:design-system", "uses, used by")
    }

    @Test fun storageMakesNoRequests() = refused(":core:storage", ":core:http", "uses, used by")

    @Test fun nobodyButTheAppUsesAnEdgeModule() {
        refused(":ui:shell", ":engine:listen-android", "used by")
        refused(":ui:shell", ":engine:web-webview", "used by")
        refused(":ui:feature:messages", ":engine:messages-android", "used by")
    }

    @Test fun aJvmModuleHoldsNoAndroidModule() = refused(":engine:listen", ":platform:strings", "uses, kind")

    @Test fun theMessagesEdgeKnowsMessagesAlone() {
        allowed(":engine:messages-android", ":engine:messages")
        refused(":engine:messages-android", ":engine:reader", "uses")
    }

    @Test fun theSeamDoesNotNameItsEngine() = refused(":engine:web", ":engine:web-webview", "uses, used by")

    @Test fun onlyTheAppUsesGoogleModules() = refused(":ui:shell", ":google:cast", "uses, used by")

    @Test fun aGoogleModuleSeesItsSeamAlone() {
        allowed(":google:cast", ":engine:web")
        refused(":google:cast", ":engine:reader", "uses")
        refused(":google:mlkit", ":engine:reader", "uses")
    }

    @Test fun shippedCodeUsesNoTestingModule() {
        allowed(":app", ":testing:support", "test")
        refused(":app", ":testing:support", "used by")
    }

    @Test fun theContractSuiteIsForTheInstrumentedTestsOfTheEngine() {
        allowed(":engine:web-webview", ":testing:web-contract", "androidTest")
        refused(":engine:web-webview", ":testing:web-contract", "used by", "test")
        refused(":engine:reader", ":testing:web-contract", "used by", "androidTest")
    }

    /** A test on a phone brings a page's file with Plain's own client, to see what its server gets. The engine itself asks the network through WebView alone. */
    @Test fun theEngineHasPlainsClientInItsInstrumentedTestsAlone() {
        allowed(":engine:web-webview", ":core:http", "androidTest")
        refused(":engine:web-webview", ":core:http", "used by")
        refused(":engine:web-webview", ":core:http", "used by", "test")
        refused(":platform:android", ":core:http", "used by", "androidTest")
    }

    @Test fun theContractSuiteDoesNotNameTheEngine() = refused(":testing:web-contract", ":engine:web-webview", "uses, used by")

    @Test fun messagesStaysOutOfTheShell() {
        refused(":ui:shell", ":engine:messages", "used by")
        refused(":ui:shell", ":engine:handoff", "used by")
    }

    @Test fun aModuleNobodyPlanned() {
        assertEquals(":engine:surprise is not in gradle/modules.tsv", rules.kindFault(":engine:surprise", "jvm"))
        assertEquals(":core:storage is built as android; gradle/modules.tsv says jvm", rules.kindFault(":core:storage", "android"))
        assertNull(rules.kindFault(":core:storage", "jvm"))
    }

    @Test fun composeOutsideTheComposeModules() {
        val runtime = listOf("androidx.compose.runtime:runtime")
        for (module in listOf(":core:storage", ":engine:web", ":ui:shell", ":ui:tab-gallery", ":ui:design-system")) {
            assertEquals(listOf("$module has Compose on a class path: androidx.compose.runtime:runtime"), rules.composeFaults(module, runtime))
        }
        assertEquals(emptyList<String>(), rules.composeFaults(":ui:feature:sheets", runtime))
        assertEquals(emptyList<String>(), rules.composeFaults(":ui:shell", listOf("androidx.compose.runtime:runtime-annotation")))
    }

    private fun source(module: String, text: String, path: String = "A.kt") = rules.sourceFaults(module, path, text)

    @Test fun onlyTheEngineModuleNamesTheEngine() {
        val webkit = "only :engine:web-webview may name android.webkit"
        assertEquals(emptyList<String>(), source(":engine:web-webview", "import android.webkit.WebView\n"))
        assertEquals(emptyList<String>(), source(":ui:shell", "// android.webkit.WebView\n/* android.webkit */ val x = 1\n"))
        assertEquals(listOf("A.kt:2: $webkit"), source(":ui:shell", "\nval view = android.webkit.WebView(context)\n"))
        assertEquals(listOf("A.java:1: $webkit"), source(":ui:shell", "import android .webkit.WebView;\n", "A.java"))
        assertEquals(listOf("A.java:1: $webkit"), source(":ui:shell", "import android/* x */.\n  webkit.WebView;\n", "A.java"))
        assertEquals(listOf("A.java:1: $webkit"), source(":ui:shell", "import \\u0061ndroid.webkit.WebView;\n", "A.java"))
        assertEquals(listOf("A.kt:1: $webkit"), source(":ui:shell", "import android.`webkit`.WebView\n"))
        assertEquals(listOf("A.kt:2: $webkit"), source(":ui:shell", "val a = \"\"\" \" /* \"\"\"\nimport android.webkit.WebView // */\n"))
        assertEquals(listOf("a.xml:1: $webkit"), source(":ui:shell", "<WebView android:id=\"@+id/x\"/>\n", "a.xml"))
        assertEquals(listOf("A.kt:1: $webkit"), source(":engine:web", "import android.webkit.WebView\n"))
        val test = "app/src/androidTest/kotlin/A.kt"
        assertEquals(emptyList<String>(), source(":app", "import android.webkit.WebView\n", test))
        for (path in listOf("app/src/main/kotlin/A.kt", "app/src/test/kotlin/A.kt", "app/src/debug/kotlin/A.kt")) assertEquals(listOf("$path:1: $webkit"), source(":app", "import android.webkit.WebView\n", path))
        assertEquals(listOf("ui/shell/src/androidTest/kotlin/A.kt:1: $webkit"), source(":ui:shell", "import android.webkit.WebView\n", "ui/shell/src/androidTest/kotlin/A.kt"))
        assertEquals(emptyList<String>(), source(":app", "import android.webkit.MimeTypeMap\n"))
        for (name in listOf("*", "MimeTypeMapper", "URLUtil", "CookieManager")) assertEquals(listOf("A.kt:1: $webkit"), source(":app", "import android.webkit.$name\n"), name)
    }

    @Test fun aLongTextIsReadToItsEnd() {
        val webkit = "only :engine:web-webview may name android.webkit"
        val long = "M709.23,498.46Q717.77 ".repeat(20_000)
        assertEquals(listOf("a.xml:2: $webkit"), source(":ui:design-system", "<path android:pathData=\"$long\"/>\n<WebView/>\n", "a.xml"))
        for (text in listOf("\"$long\"", "'$long'", "\"\"\"$long\"\"\"", "\"${"\\\\n".repeat(20_000)}\"")) {
            assertEquals(listOf("A.kt:2: $webkit"), source(":ui:shell", "val a = $text // android.webkit\nimport android.webkit.WebView\n"))
            assertEquals("val a = $text   \nb", withoutComments("val a = $text //\nb"))
        }
        assertEquals(1, source(":core:http", "object PlainHttp { val a = \"$long\" }\n", "core/http/src/main/kotlin/A.kt").size)
    }

    @Test fun aJvmModuleNamesNoAndroid() {
        assertEquals(listOf("A.kt:1: a JVM module may not name android.content"), source(":core:storage", "import android.content.Context\n"))
        assertEquals(listOf("A.java:1: a JVM module may not name android.content"), source(":core:storage", "import android .content.Context;\n", "A.java"))
        assertEquals(emptyList<String>(), source(":core:storage", "val host = \"android.example.com\"\n"))
        assertEquals(emptyList<String>(), source(":engine:reader", "import android.content.Context\n"))
    }

    /** The compiler refuses a call without the marker (AppBuildTest); these rules keep the marker itself out of reach. */
    @Test fun anHttpClientBelongsToItsOwners() {
        assertEquals(listOf("com.plainbrowser.core.http.SuggestionsClient"), rules.optIns(":app"))
        assertEquals(emptyList<String>(), rules.optIns(":ui:shell"))
        assertEquals(9, gradleDir.resolve("http-clients.tsv").readLines().filterNot { it.startsWith("#") }.size)
        val marker = "only gradle/http-clients.tsv lets a module use a client, not ApiClient in its code"
        assertEquals(listOf("A.kt:1: $marker"), source(":app", "@OptIn(ApiClient::class) val client = PlainHttp.api\n"))
        assertEquals(listOf("A.kt:1: $marker"), source(":app", "@OptIn(`ApiClient`::class) val client = PlainHttp.`api`\n"))
        assertEquals(listOf("A.java:1: Java may not name PlainHttp: only Kotlin's compiler checks who uses a client"), source(":app", "PlainHttp.INSTANCE.getApi();\n", "A.java"))
    }

    private fun http(text: String, path: String = "core/http/src/main/kotlin/A.kt") =
        source(":core:http", text, path).map { it.removePrefix("$path:") }

    @Test fun plainHttpHoldsTheNineClientsAndNothingElse() {
        val form = "PlainHttp holds the nine clients of gradle/http-clients.tsv, each as \"@ApiClient val api\" or \"@ApiClient fun api\", and nothing else"
        fun member(line: String) = http("object PlainHttp {\n    @TransferClient val transfer = make { val inner = 1 }\n    $line\n}\n")
        for (good in listOf("@ApiClient val api = 1", "@ApiClient public fun api(debug: Boolean): Int {\n        val inner = 1\n        return inner\n    }", "@ApiClient\n    val api by lazy { 1 }")) {
            assertEquals(emptyList<String>(), member(good), good)
        }
        for (bad in listOf(
            "val api = 1", "val another = 1", "@ApiClient val another = 1", "@TransferClient val api = 1", "var api = 1", "@ApiClient var api = 1",
            "@ApiClient lateinit var api: Any", "private val helper = 1", "fun make() = 1", "class Inner", "object Inner", "init { }", "val `api` = 1",
            "/* @ApiClient */ val api = 1", "val (api, another) = pair",
        )) assertEquals(listOf("3: $form"), member(bad), bad)
        assertEquals(listOf("1: $form"), http("object PlainHttp : Clients by all\n"))
        assertEquals(listOf("1: $form"), http("class PlainHttp\n"))
    }

    @Test fun nothingInItsModuleOpensPlainHttpToOthers() {
        val extension = "PlainHttp takes no extension: it would hand a client on without its marker"
        for (text in listOf("val PlainHttp.open get() = 1\n", "fun <T> PlainHttp.open(x: T) = x\n", "fun (PlainHttp).open() = 1\n", "fun com.plainbrowser.core.http.PlainHttp?.open() = 1\n")) {
            assertEquals(listOf("1: $extension"), http(text), text)
            assertEquals(listOf("A.kt:1: $extension"), source(":engine:messages", text), text)
        }
        val leak = "@OptIn(ApiClient::class) fun leak() = PlainHttp.api\n"
        assertEquals(listOf("1: ApiClient stands before its client in PlainHttp and nowhere else"), http(leak))
        assertEquals(emptyList<String>(), http(leak, "core/http/src/test/kotlin/A.kt"))
        assertEquals(emptyList<String>(), http(gradleDir.resolveSibling("core/http/src/main/kotlin/com/plainbrowser/core/http/ClientMarkers.kt").readText()))
    }
}
