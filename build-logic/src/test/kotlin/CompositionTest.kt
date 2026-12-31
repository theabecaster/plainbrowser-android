import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Small builds against `verifyComposition` (docs/plan/01, 2.4). The real `:app` differs only in where the graph comes from. */
class CompositionTest {
    @TempDir lateinit var root: File
    private val lists get() = root.resolve("build-logic/composition")
    private val modules = listOf(":app", ":core:shared", ":google:cast", ":google:referrer", ":google:mlkit", ":google:push", ":engine:messages")

    @BeforeEach fun setUp() {
        gradleDir.listFiles { file -> file.extension == "tsv" }!!.forEach { it.copyTo(root.resolve("gradle/${it.name}")) }
        gradleDir.resolveSibling("build-logic/composition").copyRecursively(lists)
        root.resolve("gradle.properties").writeText(
            "org.gradle.daemon.idletimeout=5000\norg.gradle.configuration-cache=true\norg.gradle.vfs.watch=false\n",
        )
        root.resolve("settings.gradle.kts").writeText(
            "dependencyResolutionManagement { repositories { maven(url = uri(\"repo\")) } }\ninclude(${modules.joinToString { "\"$it\"" }})\n",
        )
        modules.forEach { module(it) }
        listOf("com.google.mlkit:common", "com.google.mlkit:translate", "com.google.android.gms:play-services-cast", "com.google.android.gms:play-services-new",
            "androidx.credentials:credentials", "androidx.credentials:credentials-play-services-auth", "androidx.mediarouter:mediarouter",
            "com.android.installreferrer:installreferrer", "com.google.android.datatransport:transport-api", "org.example:open").forEach { library(it) }
    }

    private fun folder(path: String) = root.resolve(path.removePrefix(":").replace(':', '/')).apply { mkdirs() }

    private fun module(path: String, dependencies: String = "") = folder(path).resolve("build.gradle.kts")
        .writeText("plugins { `java-library`; id(\"plain.module\") }\ndependencies { $dependencies }\n")

    /** [says] is what a class of the library has among its words, or its [file]. */
    private fun library(name: String, says: String? = null, file: String = "A.class") {
        val (group, artifact) = name.split(':')
        val folder = root.resolve("repo/${group.replace('.', '/')}/$artifact/1").apply { mkdirs() }
        folder.resolve("$artifact-1.pom").writeText("<project><groupId>$group</groupId><artifactId>$artifact</artifactId><version>1</version></project>")
        folder.resolve("$artifact-1.jar").writeBytes(if (says == null) byteArrayOf() else zipOf(file to if (file == "A.class") classOf(says) else says.toByteArray()))
    }

    private fun list(name: String, vararg entries: String) = lists.resolve(name).writeText(entries.joinToString("\n", postfix = "\n"))

    /** An app of [edition] that holds [holds], modules and libraries alike. */
    private fun app(edition: String, vararg holds: String, manifest: String = "") {
        module(":app", holds.joinToString("; ") { if (it.startsWith(":")) "implementation(project(\"$it\"))" else "implementation(\"$it:1\")" })
        folder(":app").resolve("AndroidManifest.xml").writeText(
            "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">$manifest</manifest>",
        )
        folder(":app").resolve("build.gradle.kts").appendText(
            "registerVerifyComposition(\"verifyComposition\", \"$edition\", true, configurations.runtimeClasspath.get(), " +
                "provider { layout.projectDirectory.file(\"AndroidManifest.xml\") }, provider { layout.projectDirectory.dir(\"native\") })\n",
        )
    }

    private fun runner(arguments: Array<out String>) =
        GradleRunner.create().withProjectDir(root).withPluginClasspath().withArguments(":app:verifyComposition", "--write-locks", *arguments)

    private fun passes(vararg arguments: String): String {
        assertDoesNotThrow(ThrowingSupplier { runner(arguments).build() })
        return root.resolve("app/build/generated/composition/verifyComposition/composition.json").readText()
    }

    private fun fails(text: String, vararg arguments: String) {
        val output = assertDoesNotThrow(ThrowingSupplier { runner(arguments).buildAndFail() }).output
        assertTrue(text in output) { "expected \"$text\" in:\n$output" }
    }

    private fun meta(name: String, value: String) = "<meta-data android:name=\"$name\" android:value=\"$value\"/>"
    private val castOptions = "<application>" +
        meta("com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME", "com.plainbrowser.google.cast.Options") + "</application>"
    private val push = "<application>" + meta("firebase_messaging_auto_init_enabled", "false") +
        meta("firebase_messaging_installation_id_enabled", "true") + "</application>"

    @Test fun theBrowserAlonePassesAndSaysWhatItIs() {
        app("browser", ":core:shared", "org.example:open")
        fun hash(name: String) = java.security.MessageDigest.getInstance("SHA-256").digest(lists.resolve(name).readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(
            "{\n  \"edition\": \"browser\",\n  \"plain.mlkit\": false,\n  \"plain.cast\": false,\n  \"allowlist\": {\"browser-mlkit-off.txt\": \"${hash("browser-mlkit-off.txt")}\", \"hosts.txt\": \"${hash("hosts.txt")}\"}\n}\n",
            passes(),
        )
    }

    @Test fun anMlKitLibraryInABrowserBuildFails() {
        app("browser", "com.google.mlkit:common")
        fails("it holds com.google.mlkit:common, which none of its lists names")
    }

    /** Their licences are open, but the dependency table marks them closed. */
    @Test fun aLibraryThatTheDependencyTableCallsClosedCounts() {
        for (library in listOf("androidx.credentials:credentials", "androidx.credentials:credentials-play-services-auth", "androidx.mediarouter:mediarouter")) {
            app("browser", library)
            fails("it holds $library, which none of its lists names")
        }
    }

    @Test fun aFileThatNoRepositoryKnowsCounts() {
        folder(":core:shared").resolve("thing.jar").writeBytes(byteArrayOf())
        module(":core:shared", "implementation(files(\"thing.jar\"))")
        app("browser", ":core:shared")
        fails("it holds file:thing.jar, which none of its lists names")
    }

    @Test fun aNativeLibraryCounts() {
        app("browser")
        folder(":app").resolve("native/lib/arm64-v8a").apply { mkdirs() }.resolve("libthing.so").writeBytes(byteArrayOf())
        fails("it holds native:libthing.so, which none of its lists names")
        list("browser-mlkit-off.txt", "native:libthing.so")
        passes()
    }

    @Test fun aLibraryBehindAModuleCounts() {
        module(":core:shared", "implementation(\"com.google.android.datatransport:transport-api:1\")")
        app("browser", ":core:shared")
        fails("it holds com.google.android.datatransport:transport-api")
    }

    /** Code folded into another library shows in no graph. */
    @Test fun aHostThatNobodyListedFails() {
        list("browser-mlkit-on.txt", ":google:mlkit", "com.google.mlkit:translate")
        library("com.google.mlkit:translate", says = "https://firebaseinstallations.googleapis.com/v1/")
        library("org.example:open", says = "new.googleapis.com")
        list("hosts.txt", "com.google.mlkit:common firebaseinstallations.googleapis.com")
        app("browser", ":google:mlkit", "com.google.mlkit:translate", "org.example:open")
        fails("com.google.mlkit:translate names the host firebaseinstallations.googleapis.com, which build-logic/composition/hosts.txt does not know of it", "-Pplain.mlkit=true")
        list("hosts.txt", "com.google.mlkit:translate firebaseinstallations.googleapis.com")
        passes("-Pplain.mlkit=true")
        library("com.google.mlkit:translate", says = "new.googleapis.com")
        fails("com.google.mlkit:translate names the host new.googleapis.com", "-Pplain.mlkit=true")
        library("com.google.mlkit:translate", says = "https://collect.example.org/", file = "jni/arm64-v8a/libtranslate_jni.so")
        fails("com.google.mlkit:translate names the host collect.example.org", "-Pplain.mlkit=true")
    }

    @Test fun aNewLibraryNobodyListedFails() {
        list("browser-mlkit-on.txt", ":google:mlkit", "com.google.mlkit:common")
        app("browser", ":google:mlkit", "com.google.mlkit:common")
        passes("-Pplain.mlkit=true")
        app("browser", ":google:mlkit", "com.google.mlkit:common", "com.google.mlkit:translate")
        fails("it holds com.google.mlkit:translate, which none of its lists names", "-Pplain.mlkit=true")
    }

    @Test fun castNeedsItsSwitchAndItsListIsExact() {
        list("cast.txt", ":google:cast", "com.google.android.gms:play-services-cast")
        app("browser", ":google:cast", "com.google.android.gms:play-services-cast", manifest = castOptions)
        passes("-Pplain.cast=true")
        fails("it holds :google:cast, which none of its lists names")
        app("browser", ":google:cast", "com.google.android.gms:play-services-cast", "com.google.android.gms:play-services-new", manifest = castOptions)
        fails("it holds com.google.android.gms:play-services-new", "-Pplain.cast=true")
    }

    @Test fun theReferrerSpikeNeedsItsSwitchAndTheBrowserEdition() {
        list("referrer-spike.txt", ":google:referrer", "com.android.installreferrer:installreferrer")
        val store = "<queries><package android:name=\"com.android.vending\"/></queries>"
        app("browser", ":google:referrer", "com.android.installreferrer:installreferrer", manifest = store)
        assertTrue("\"plain.referrerSpike\": true" in passes("-Pplain.referrerSpike=true"))
        fails("it holds :google:referrer, which none of its lists names")
        app("browser", ":google:referrer", "androidx.credentials:credentials", "androidx.credentials:credentials-play-services-auth", "androidx.mediarouter:mediarouter",
            "com.android.installreferrer:installreferrer", "com.google.mlkit:common", manifest = store)
        fails("it holds com.google.mlkit:common", "-Pplain.referrerSpike=true")
        app("browser", manifest = store)
        fails("only the full edition and the referrer spike may ask about the Play Store")
        list("full-mlkit-off.txt")
        app("full", manifest = push)
        fails("plain.referrerSpike works with the browser edition alone", "-Pplain.referrerSpike=true")
    }

    @Test fun fullWithMlKitHoldsWhatTheOtherTwoHold() {
        fun of(name: String) = DependencyRules.lines(lists.resolve(name).readText()).toSet()
        assertEquals(of("browser-mlkit-on.txt") + of("full-mlkit-off.txt"), of("full-mlkit-on.txt"))
    }

    @Test fun messagesCodeInABrowserBuildFails() {
        app("browser", ":engine:messages")
        fails("it holds :engine:messages, which none of its lists names")
    }

    @Test fun theFullEditionHasNoReferrerUntilItIsListed() {
        list("full-mlkit-on.txt", ":google:push", ":engine:messages")
        app("full", ":google:push", ":engine:messages", manifest = push)
        passes("-Pplain.mlkit=true")
        app("full", ":google:push", ":engine:messages", ":google:referrer", manifest = push)
        fails("it holds :google:referrer, which none of its lists names", "-Pplain.mlkit=true")
        list("full-mlkit-on.txt", ":google:push", ":engine:messages", ":google:referrer")
        passes("-Pplain.mlkit=true")
    }

    @Test fun aCompositionWithoutItsListFails() {
        assertTrue(lists.resolve("full-mlkit-off.txt").delete())
        app("full", manifest = push)
        fails("build-logic/composition/full-mlkit-off.txt does not exist, so this build cannot be checked or uploaded")
        assertTrue(lists.resolve("cast.txt").delete())
        app("browser", manifest = castOptions)
        fails("build-logic/composition/cast.txt does not exist", "-Pplain.cast=true")
    }

    @Test fun theMergedManifestCounts() {
        fun application(inside: String) = "<application>$inside</application>"
        app("browser", manifest = application("<provider android:name=\"com.google.firebase.provider.FirebaseInitProvider\"/>"))
        fails("FirebaseInitProvider would run at launch")
        app("browser", manifest = application("<provider android:name=\"com.google.mlkit.common.internal.MlKitInitProvider\"/>"))
        fails("MlKitInitProvider would run at launch")
        app("browser", manifest = application("<provider android:name=\"androidx.startup.InitializationProvider\">" + meta("okhttp3.internal.platform.PlatformInitializer", "androidx.startup") + "</provider>"))
        fails("okhttp3.internal.platform.PlatformInitializer would run at launch")
        app("browser", manifest = application("<service android:name=\"x.Push\"><intent-filter><action android:name=\"com.google.firebase.MESSAGING_EVENT\"/></intent-filter></service>"))
        fails("the browser edition has no FirebaseMessagingService")
        app("browser", manifest = application("<service android:name=\"com.google.firebase.messaging.FirebaseMessagingService\"/>"))
        fails("the browser edition has no com.google.firebase.messaging.FirebaseMessagingService")
        app("browser", manifest = push)
        fails("the browser edition has no firebase_messaging_auto_init_enabled")
        app("browser", manifest = application("<service android:name=\"com.example.Worker\">" + meta("firebase_messaging_auto_init_enabled", "true") + "</service>"))
        fails("the browser edition has no firebase_messaging_auto_init_enabled")
        app("full", manifest = application("<activity android:name=\"com.plainbrowser.app.TokensActivity\"/>"))
        fails("TokensActivity is for Plain Dev's debug build alone")
        app("browser", manifest = application("<provider android:name=\"com.plainbrowser.app.TestDoor\"/>"))
        fails("TestDoor is for Plain Dev's debug build alone")
        app("browser", manifest = application("<receiver android:name=\"com.plainbrowser.engine.messagesandroid.Reply\"/>"))
        fails("com.plainbrowser.engine.messagesandroid.Reply belongs to :engine:messages-android, which is not in this build")
        app("browser", manifest = castOptions)
        fails("a build without Cast has no Cast options provider")
        app("browser", manifest = application("<receiver android:name=\"androidx.mediarouter.media.MediaTransferReceiver\"/>"))
        fails("a build without Cast has no androidx.mediarouter.media.MediaTransferReceiver")
        list("cast.txt")
        app("browser")
        fails("the Cast options provider must be :google:cast's", "-Pplain.cast=true")
        list("full-mlkit-off.txt")
        app("full")
        fails("firebase_messaging_auto_init_enabled must be false")
        app("full", manifest = application("<service android:name=\"x\">" + push.removeSurrounding("<application>", "</application>") + "</service>"))
        fails("firebase_messaging_auto_init_enabled must be false")
        app("full", manifest = application(meta("firebase_messaging_auto_init_enabled", "false")))
        fails("firebase_messaging_installation_id_enabled must be true")
    }

    /** The choice of the engine went with gate G1: a script that still passes it hears so. */
    @Test fun aSwitchIsKnownAndTrueOrFalse() {
        app("browser")
        fails("plain.engine is not a switch of this build", "-Pplain.engine=webview")
        fails("plain.mlkit is true or false, not \"yes\"", "-Pplain.mlkit=yes")
        assertFalse(root.resolve("app/build/generated/composition/verifyComposition/composition.json").exists())
    }
}
