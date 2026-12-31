import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationVariant
import com.android.build.api.variant.ScopedArtifacts
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Where a part of the traffic session stands: a row of `gradle/native-traffic.tsv`. [client]: whose call it is. */
data class TrafficPart(val name: String, val row: Int, val client: String, val builds: Set<String>, val on: Boolean, val step: String)

/** A call that reaches the network, or may: the file that holds it, by its class, and what it calls. [text]: the constant that stands right before it. */
data class NetworkCall(val module: String, val caller: String, val owner: String, val name: String, val descriptor: String = "", val text: String? = null) {
    val call get() = if (owner == HTTP_CLIENTS) "PlainHttp.$name" else "$owner.$name"
}

private const val HTTP_MODULE = ":core:http"
private const val HTTP_CLIENTS = "com.plainbrowser.core.http.PlainHttp"
private const val SERVER = "com.plainbrowser.core.http.PlainServer"
private const val CALLS = "docs/data-safety/native-calls.txt"
private const val PARTS = "gradle/native-traffic.tsv"

/** What a composition is, in the words of the column "builds". */
private fun Composition.words() = setOfNotNull(
    "all", "full".takeIf { edition == "full" }, "mlkit".takeIf { switches.mlkit }, "cast".takeIf { switches.cast }, "referrerSpike".takeIf { switches.referrerSpike },
)

/** The static half of `nativeTrafficCheck` (docs/plan/01, 2.4; 06, 5.3.2), without Gradle. */
class NativeTrafficRules(parts: String, calls: String) {
    private class Listed(val module: String, val caller: String, val call: String, val part: String, val row: Int?, val builds: Set<String>, val text: String)
    private enum class Kind { FREE, NEVER, LISTED }
    private class Verdict(val kind: Kind, val client: String = "", val why: String = "")

    private val rows = DependencyRules.lines(parts).map { line ->
        val cells = line.split('\t')
        require(cells.size == 6 && cells[1].toIntOrNull() != null && cells[4] in setOf("on", "waits")) { "$PARTS: part, row, client, builds, on or waits, and step expected in: $line" }
        TrafficPart(cells[0], cells[1].toInt(), cells[2], cells[3].split(',').toSet(), cells[4] == "on", cells[5])
    }.also { all -> require(all.map { it.name }.toSet().size == all.size) { "$PARTS: a part is there twice" } }.associateBy { it.name }

    private val listed = DependencyRules.lines(calls).map { line ->
        val cells = line.split('\t')
        require(cells.size == 6) { "$CALLS: module, class, call, part, row and builds expected in: $line" }
        Listed(cells[0], cells[1], cells[2], cells[3], cells[4].toIntOrNull(), cells[5].split(',').toSet(), line.replace('\t', ' '))
    }

    /** What is wrong with the calls of a build that is [build] and holds [modules]. [host]: Plain's server, as this build must name it. */
    fun faults(build: Composition, modules: Set<String>, found: Collection<NetworkCall>, host: String): List<String> {
        val words = build.words()
        val faults = listed.mapNotNull(::listFault).toMutableList()
        for (it in found) if (it.owner == SERVER && it.text != host) {
            faults += "${it.module} ${it.caller} makes a PlainServer from ${it.text?.let { text -> "\"$text\"" } ?: "what no constant says"}: this build knows $host alone, written out as BuildConfig.SERVER_HOST"
        }
        // Judged before the doubles go: of two constructors with one name, one may look a host up and the other not.
        val calls = found.filter { it.owner != SERVER }.map { it to judge(it) }.filter { (_, verdict) -> verdict.kind != Kind.FREE }.distinctBy { (it, verdict) -> listOf(it.module, it.caller, it.call, verdict.kind) }
        for ((it, verdict) in calls) {
            val who = "${it.module} ${it.caller} calls ${it.call}"
            if (verdict.kind == Kind.NEVER) {
                faults += "$who: ${verdict.why}"
                continue
            }
            val lines = linesOf(it)
            if (lines.isEmpty()) {
                val part = rows.values.filter { row -> row.client == verdict.client }
                faults += "$who, and no line of $CALLS says for which row of docs/plan/06, 5.3.2. Its parts are ${part.joinToString { row -> "${row.name} (row ${row.row})" }}: " +
                    "add \"${it.module} ${it.caller} ${it.call} <part> <row> <builds>\" with tabs, or take the call away"
            } else if (lines.none { line -> line.builds.any(words::contains) && rows[line.part].declared(words) }) {
                faults += "$who for row ${lines.joinToString { line -> "${line.row}" }}, which this build does not declare (${build.name}): the row is for ${lines.flatMap { line -> line.builds }.distinct().joinToString()}. " +
                    "Take the call out of this build, or declare the row for it in docs/plan/06, 5.3.2"
            }
        }
        // A line that is left behind would excuse a new caller of that name.
        val there = calls.map { (it, _) -> Triple(it.module, it.caller, it.call) }.toSet()
        faults += listed.filter { it.module in modules && it.builds.any(words::contains) && Triple(it.module, it.caller, it.call) !in there }
            .map { "$CALLS has a line for a call that is not there any more, delete it: ${it.text}" }
        return faults
    }

    /**
     * What keeps a finished build from an upload: each caller whose part waits, unless [fate] proves that R8 removed it. [makers]: for each client the
     * classes that `PlainHttp` makes it of: when one of them is in the app and none of its callers, the look has missed who asks.
     */
    fun waiting(build: Composition, found: Collection<NetworkCall>, makers: Map<String, Set<String>>, fate: (String) -> Fate): List<String> {
        val words = build.words()
        val calls = found.filter { isListed(it) }.distinctBy { Triple(it.module, it.caller, it.call) }
        val held = calls.filter { fate(it.caller) != Fate.REMOVED }
        val faults = held.flatMap { call ->
            linesOf(call).filter { it.builds.any(words::contains) }.mapNotNull { rows[it.part] }.filter { !it.on && it.declared(words) }.map {
                val holds = if (fate(call.caller) == Fate.HELD) "it holds ${call.module} ${call.caller}" else "neither usage.txt nor mapping.txt names ${call.module} ${call.caller}, so nothing proves that R8 removed it"
                "$holds, which calls ${call.call} for the part ${it.name}, and that part waits for step ${it.step}. " +
                    "Turn the part on in $PARTS together with its piece of scripts/traffic-session.py, or take the caller out of the app"
            }
        }
        val seen = held.filter { it.owner == HTTP_CLIENTS }.map { it.name }.toSet()
        return faults + makers.filter { (client, classes) -> client !in seen && classes.any { fate(it) != Fate.REMOVED } }.keys.sorted()
            .map { "it holds the client PlainHttp.$it and no class that calls it: the map does not see who asks, so this build cannot be uploaded" }
    }

    /** The callers among [found] whose part waits: R8 has to say of each that it is gone. */
    fun waitingCallers(build: Composition, found: Collection<NetworkCall>) = found.filter { isListed(it) }
        .filter { call -> linesOf(call).any { it.builds.any(build.words()::contains) && rows[it.part]?.on == false } }.map { it.caller }.distinct().sorted()

    /** The parts that the session has to play for [build], for its record. */
    fun parts(build: Composition) = rows.values.filter { it.declared(build.words()) }

    /** Whether [call] is one that has to stand in the list. */
    fun isListed(call: NetworkCall) = call.owner != SERVER && judge(call).kind == Kind.LISTED

    private fun TrafficPart?.declared(words: Set<String>) = this != null && builds.any(words::contains)
    private fun linesOf(call: NetworkCall) = listed.filter { it.module == call.module && it.caller == call.caller && it.call == call.call }

    private fun listFault(line: Listed): String? {
        val part = rows[line.part] ?: return "$CALLS: $PARTS has no part ${line.part}: ${line.text}"
        val client = judge(NetworkCall(line.module, line.caller, line.call.substringBeforeLast('.').let { if (it == "PlainHttp") HTTP_CLIENTS else it }, line.call.substringAfterLast('.')), listed = true).client
        return when {
            client != part.client -> "$CALLS: the part ${part.name} is for ${part.client}, not for ${line.call}: ${line.text}"
            line.row != part.row -> "$CALLS: the part ${part.name} belongs to row ${part.row}: ${line.text}"
            "all" !in part.builds && !part.builds.containsAll(line.builds) -> "$CALLS: row ${part.row} is declared for ${part.builds.joinToString()} alone: ${line.text}"
            else -> null
        }
    }

    /** [listed]: the call comes from the list, which gives no descriptor. */
    private fun judge(it: NetworkCall, listed: Boolean = false): Verdict {
        fun needs(client: String) = Verdict(Kind.LISTED, client)
        fun never(why: String) = Verdict(Kind.NEVER, why = why)
        val free = Verdict(Kind.FREE)
        val owner = it.owner
        if (it.name in ENGINE_LOADS[owner].orEmpty()) return needs("engine")
        if (owner == HTTP_CLIENTS) return if (it.name in CLIENTS && it.module != HTTP_MODULE) needs(it.name) else free
        if (owner in LOOKUPS && it.name in LOOKUPS.getValue(owner) && (listed || owner != "java.net.InetSocketAddress" || it.name != "<init>" || it.descriptor.startsWith("(Ljava/lang/String;"))) return needs("lookup")
        if (it.module == HTTP_MODULE) return free
        OWNED[owner]?.let { (module, client, starts) ->
            // Outside its module even a harmless method of it is a step towards a connection.
            if (it.module != module) return never("that belongs to $module alone")
            return if (starts.any { start -> it.name == start }) needs(client) else free
        }
        if (owner == "android.net.Network" && it.name in setOf("openConnection", "bindSocket", "getSocketFactory")) return when {
            it.name != "getSocketFactory" -> never(GO)
            it.module != NEARBY -> never("sockets belong to $NEARBY alone")
            else -> needs("nearby")
        }
        // The socket of a probe comes from the Wi-Fi network's factory, never from `Socket()`.
        if (it.module == NEARBY) {
            if (owner == "java.net.ServerSocket") return if (it.name == "<init>") needs("nearby") else free
            if (owner == "java.net.Socket" && it.name != "<init>") return free
            if (owner == "javax.net.SocketFactory" && it.name == "createSocket") return needs("nearby")
        }
        if (owner == "android.system.Os") return if (it.name in setOf("socket", "socketpair", "connect", "bind", "sendto")) never(GO) else free
        // A URL opens a connection by itself, and Kotlin reads one in a word: `URI(...).toURL().readText()`. So whoever hands one on is asked about.
        val url = URLS.any(it.descriptor::contains)
        if (!url && (it.name in HARMLESS[owner].orEmpty() || "*" in HARMLESS[owner].orEmpty() || owner.endsWith("Exception"))) return free
        if (owner in FORBIDDEN || PREFIXES.any(owner::startsWith)) return never(GO)
        if (url || NETWORKING.any(owner::startsWith) || it.name in LOADERS[owner].orEmpty()) return never(ASK)
        return free
    }

    companion object {
        private const val NEARBY = ":engine:nearby"
        private const val GO = "network code goes through a PlainHttp client (docs/plan/01, 2.5)"
        private const val ASK = "the map does not know whether that asks the network. Look it up, and say so in NativeTraffic.kt: in HARMLESS, or as a call that needs a row"
        val CLIENTS = setOf("api", "transfer", "linkPreview", "embedCheck", "webContent", "favicon", "commentsRead", "suggestions", "reports")
        private val NAMES = setOf("getByName", "getAllByName", "getLocalHost", "getHostName", "getCanonicalHostName", "isReachable")
        /** What asks the phone's DNS. */
        private val LOOKUPS = mapOf(
            "java.net.InetAddress" to NAMES, "java.net.Inet4Address" to NAMES, "java.net.Inet6Address" to NAMES,
            "java.net.InetSocketAddress" to setOf("<init>", "getHostName"), "android.net.Network" to setOf("getByName", "getAllByName"),
            "android.net.DnsResolver" to setOf("query", "rawQuery"),
        )
        /** Types that one module alone may use, and those of their methods that send something. */
        private val OWNED = mapOf(
            "android.net.nsd.NsdManager" to Triple(NEARBY, "nearby", setOf("registerService", "discoverServices", "resolveService", "registerServiceInfoCallback")),
            "com.google.android.gms.cast.framework.media.RemoteMediaClient" to
                Triple(":google:cast", "cast", setOf("load", "queueLoad", "queueInsertItems", "queueInsertAndPlayItem", "queueAppendItem")),
            "com.android.installreferrer.api.InstallReferrerClient" to Triple(":google:referrer", "referrer", setOf("startConnection")),
        )
        private val FORBIDDEN = setOf(
            "java.net.URL", "java.net.URLConnection", "java.net.HttpURLConnection", "java.net.JarURLConnection", "java.net.URLClassLoader",
            "java.net.Socket", "java.net.ServerSocket", "java.net.DatagramSocket", "java.net.MulticastSocket",
            "javax.net.SocketFactory", "javax.net.ServerSocketFactory", "javax.net.ssl.HttpsURLConnection", "javax.net.ssl.SSLSocketFactory",
            "javax.net.ssl.SSLServerSocketFactory", "javax.net.ssl.SSLSocket", "javax.net.ssl.SSLServerSocket", "android.net.SSLCertificateSocketFactory",
            "java.nio.channels.SocketChannel", "java.nio.channels.ServerSocketChannel", "java.nio.channels.DatagramChannel",
            "java.nio.channels.AsynchronousSocketChannel", "java.nio.channels.AsynchronousServerSocketChannel", "android.app.DownloadManager",
        )
        private val PREFIXES = listOf(
            "java.net.http.", "android.net.http.", "okhttp3.", "org.apache.http.", "io.ktor.", "retrofit2.", "com.android.volley.", "org.chromium.net.", "java.rmi.",
            "android.net.rtp.", "android.net.sip.",
        )
        /**
         * The engine loads a page for Plain: "the page the person asked for", or a page that nobody sees. A class built on a web view could be told to load by its own
         * name, which nothing here would see: so it needs a line by itself, and whoever writes that line has looked at how it is called.
         */
        private val ENGINE_LOADS = mapOf(
            "android.webkit.WebView" to setOf("loadUrl", "postUrl", "loadDataWithBaseURL", "loadData", "<extends>"),
        )
        private val URLS = listOf("Ljava/net/URL;", "Ljava/net/URLConnection;", "Ljava/net/HttpURLConnection;")
        /** Where networking lives, and libraries that load what an address names. A call into these that nothing here knows is a question, so that a gap in this list is loud. */
        private val NETWORKING = listOf(
            "java.net.", "javax.net.", "java.nio.channels.", "android.net.",
            "androidx.media3.", "com.google.android.exoplayer2.", "coil.", "coil3.", "com.bumptech.glide.", "com.squareup.picasso.",
        )
        /** What Android loads from an address that it is given. A class of ours built on one of them would call it by its own name, so that is a question too. */
        private val LOADERS = mapOf(
            "android.media.MediaPlayer" to setOf("setDataSource", "create", "<extends>"), "android.widget.VideoView" to setOf("setVideoURI", "setVideoPath", "<extends>"),
            "android.media.MediaMetadataRetriever" to setOf("setDataSource", "<extends>"), "android.media.MediaExtractor" to setOf("setDataSource"),
        )
        private val NUMBERS = setOf("getByAddress", "getAddress", "getHostAddress")
        /** What of it asks nobody, by its methods, or "*" for the whole type. */
        private val HARMLESS = mapOf(
            // A web view tells of a certificate with these.
            "android.net.http.SslError" to setOf("*"), "android.net.http.SslCertificate" to setOf("*"), "android.net.http.SslCertificate\$DName" to setOf("*"),
            "android.net.http.X509TrustManagerExtensions" to setOf("*"),
            // Texts, files, and numbers that are no names.
            "android.net.Uri" to setOf("*"), "android.net.Uri\$Builder" to setOf("*"), "java.net.URI" to setOf("*"), "java.net.URLEncoder" to setOf("*"), "java.net.URLDecoder" to setOf("*"),
            "java.nio.channels.FileChannel" to setOf("*"), "java.net.InetSocketAddress" to setOf("<init>"),
            "java.net.InetAddress" to NUMBERS, "java.net.Inet4Address" to NUMBERS, "java.net.Inet6Address" to NUMBERS,
            // Whether the phone is online: Android says it, nobody is asked.
            "android.net.ConnectivityManager" to setOf("getActiveNetwork", "getNetworkCapabilities", "registerDefaultNetworkCallback"),
            "android.net.ConnectivityManager\$NetworkCallback" to setOf("*"), "android.net.NetworkCapabilities" to setOf("*"),
        )
    }
}

/** What R8 did with a class: [UNKNOWN] when neither of its lists names it. */
enum class Fate { REMOVED, HELD, UNKNOWN }

/**
 * R8's two lists, `usage.txt` and `mapping.txt`. "Removed" in the first means that the class is gone, not its code, which may live on in another class; so a
 * class is removed only if the second names it nowhere either, no class inside it and no line of its code.
 */
class R8Lists(usage: String, mapping: String) {
    private val removed = usage.lineSequence().filter { it.isNotEmpty() && !it[0].isWhitespace() && !it.endsWith(":") }.toSet()
    private val held = mapping.lineSequence().filter { it.isNotBlank() && !it.trimStart().startsWith("#") }.mapNotNull { line ->
        if (!line[0].isWhitespace()) line.substringBefore(" -> ")
        // "1:3:void com.a.Inlined.method(int):12:14 -> b": code that came from another class has that class's name.
        else line.substringBefore(" -> ").substringBefore('(').substringAfterLast(' ').substringBeforeLast('.', "").ifEmpty { null }
    }.map { it.substringBefore('$') }.toSet()

    val holdsCode get() = held.isNotEmpty()

    /** A class counts as held with any class inside it, so a lambda, a coroutine and what R8 made of them hold their caller. */
    fun fate(name: String) = if (name.substringBefore('$') in held) Fate.HELD else if (name in removed) Fate.REMOVED else Fate.UNKNOWN
}

/** Reads classes and finds every call, and every type that a class builds on. What Java's reflection calls, nobody sees here. */
internal class CallReader(private val module: String) {
    val calls = mutableListOf<NetworkCall>()
    /** The classes that `PlainHttp` makes each client of. */
    val makers = mutableMapOf<String, MutableSet<String>>()

    fun read(bytes: ByteArray) {
        val reader = ClassReader(bytes)
        // A lambda and a coroutine are classes with numbers for names; the class around them is the one that a person finds.
        val caller = reader.className.substringBefore('$').replace('/', '.')
        fun add(owner: String, name: String, descriptor: String, text: String? = null) {
            val called = if (owner.startsWith("[")) return else owner.replace('/', '.')
            if (called == "$SERVER\$Companion") { if (name == "of" && module != HTTP_MODULE) calls += NetworkCall(module, caller, SERVER, name, descriptor, text) }
            // Only making a server counts. Its own module makes them, by the rules that `sourceRules` holds, and others read what it is.
            else if (called == SERVER && (module == HTTP_MODULE || name != "<init>")) return
            else if (called != caller) calls += NetworkCall(module, caller, called, name, descriptor)
        }
        reader.accept(object : ClassVisitor(Opcodes.ASM9) {
            override fun visit(version: Int, access: Int, name: String, signature: String?, superName: String?, interfaces: Array<out String>?) {
                superName?.let { add(it, "<extends>", "") }
            }

            override fun visitMethod(access: Int, method: String, descriptor: String, signature: String?, exceptions: Array<out String>?) = object : MethodVisitor(Opcodes.ASM9) {
                private var constant: String? = null

                override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
                    add(owner, name, descriptor, constant)
                    constant = null
                }
                override fun visitInvokeDynamicInsn(name: String, descriptor: String, bootstrap: Handle, vararg arguments: Any?) {
                    for (argument in arguments) if (argument is Handle) add(argument.owner, argument.name, argument.desc)
                    constant = null
                }
                override fun visitTypeInsn(opcode: Int, type: String) {
                    // The object itself is made as the class loads. A client made there would be missing under its own name.
                    if (reader.className.replace('/', '.') == HTTP_CLIENTS && opcode == Opcodes.NEW && method != "<clinit>") makers.getOrPut(method) { mutableSetOf() } += type.replace('/', '.')
                    constant = null
                }
                override fun visitLdcInsn(value: Any?) { constant = value as? String }
                override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) { constant = null }
                override fun visitVarInsn(opcode: Int, index: Int) { constant = null }
                override fun visitInsn(opcode: Int) { constant = null }
                // Another way may lead here, with another text.
                override fun visitJumpInsn(opcode: Int, label: Label) { constant = null }
                override fun visitLabel(label: Label) { constant = null }
            }
        }, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
    }

    /** A folder of classes or a JAR. */
    fun readAll(place: File) {
        if (place.isDirectory) place.walk().filter { it.extension == "class" }.sorted().forEach { read(it.readBytes()) }
        else if (place.isFile) ZipFile(place).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".class") && !it.name.startsWith("META-INF/") }.forEach { read(zip.getInputStream(it).readBytes()) }
        }
    }
}

abstract class NativeTrafficTask : DefaultTask() {
    @get:Input abstract val edition: Property<String>
    @get:Input abstract val mlkit: Property<Boolean>
    @get:Input abstract val cast: Property<Boolean>
    @get:Input abstract val referrerSpike: Property<Boolean>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val parts: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val listed: RegularFileProperty

    protected fun composition() = Composition(edition.get(), Switches(mlkit.get(), cast.get(), referrerSpike.get()))
    protected fun rules() = NativeTrafficRules(parts.get().asFile.readText(), listed.get().asFile.readText())
    protected fun fail(faults: List<String>) {
        if (faults.isNotEmpty()) throw GradleException("nativeTrafficCheck: ${composition().name}\n" + faults.joinToString("\n") { "  - $it" })
    }
}

/** The map: which code of Plain's in this build can reach the network, held against the list. It reads what the compilers made, before R8. */
abstract class NativeTrafficMap : NativeTrafficTask() {
    @get:Input abstract val host: Property<String>
    /** ":module" and the place of its classes, with a tab between. */
    @get:Input abstract val modules: ListProperty<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val moduleClasses: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val appJars: ListProperty<RegularFile>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val appFolders: ListProperty<Directory>
    @get:OutputFile abstract val map: RegularFileProperty
    /** For R8: a caller whose part waits may be removed, but neither inlined nor merged, so that its lists tell what became of it. */
    @get:OutputFile abstract val keep: RegularFileProperty

    @TaskAction fun check() {
        val readers = modules.get().map { it.split('\t') }.groupBy({ it[0] }, { File(it[1]) }).mapValues { (module, places) -> CallReader(module).apply { places.forEach(::readAll) } } +
            (":app" to CallReader(":app").apply { (appJars.get().map { it.asFile } + appFolders.get().map { it.asFile }).forEach(::readAll) })
        if (HTTP_MODULE in readers && readers.getValue(HTTP_MODULE).makers.keys != NativeTrafficRules.CLIENTS) {
            throw GradleException("nativeTrafficCheck: PlainHttp makes ${readers.getValue(HTTP_MODULE).makers.keys.sorted()}, and the map knows ${NativeTrafficRules.CLIENTS.sorted()}")
        }
        val calls = readers.values.flatMap { it.calls }
        val rules = rules()
        fail(rules.faults(composition(), readers.keys, calls, host.get()))
        keep.get().asFile.writeText(rules.waitingCallers(composition(), calls).joinToString("") { "-keep,allowshrinking,allowobfuscation class $it,$it$* { *; }\n" })
        val listedCalls = calls.filter { rules.isListed(it) }.map { listOf("call", it.module, it.caller, it.owner, it.name, it.descriptor) }
        val makers = readers[HTTP_MODULE]?.makers.orEmpty().map { (client, classes) -> listOf("maker", client, classes.sorted().joinToString(",")) }
        map.get().asFile.writeText((listedCalls + makers).map { it.joinToString("\t") }.distinct().sorted().joinToString("") { "$it\n" })
        logger.lifecycle("nativeTrafficCheck: ${composition().name}: ${listedCalls.distinct().size} calls of ${readers.size} modules have their row")
    }
}

/**
 * The last task of a store build. It takes the finished bundle and hands it out, byte for byte, when both looks are content: nothing of the tests is in it, and
 * none of its callers belongs to a part of the session that waits. R8 has decided what the app's screens can reach. Android's plugin puts what the last task
 * hands out into `outputs/bundle` and all before it into `intermediates`, so a refused bundle never lies where a release script looks.
 */
abstract class NativeTrafficCheck : NativeTrafficTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val map: RegularFileProperty
    @get:Input abstract val build: Property<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val bundle: RegularFileProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val mapping: ConfigurableFileCollection
    /** R8 writes it beside the mapping. AGP gives it no name of its own (docs/decisions.md). */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val usage: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val testSources: ConfigurableFileCollection
    @get:OutputFile abstract val checked: RegularFileProperty
    @get:OutputFile abstract val record: RegularFileProperty

    @TaskAction fun check() {
        // What an earlier build handed out is not this build's.
        listOf(checked, record).forEach { Files.deleteIfExists(it.get().asFile.toPath()) }
        val file = bundle.get().asFile
        val lines = map.get().asFile.readLines().map { it.split('\t') }
        val calls = lines.filter { it[0] == "call" }.map { NetworkCall(it[1], it[2], it[3], it[4], it[5]) }
        val makers = lines.filter { it[0] == "maker" }.associate { it[1] to it[2].split(',').toSet() }
        fun list(files: Set<File>, what: String) = files.singleOrNull { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
            ?: throw GradleException("nativeTrafficCheck: ${files.singleOrNull() ?: "R8's $what"} is not there, or empty, so nothing tells whose code is in the app. An upload needs R8, and its two lists")
        val r8 = R8Lists(list(usage.files, "usage.txt"), list(mapping.files, "mapping.txt"))
        val tests = lookForTestCode(build.get(), false, listOf(file), mapping.files, testSources.files)
        val code = ZipFile(file).use { zip -> zip.entries().asSequence().filter { it.name.endsWith(".dex") }.associate { it.name to zip.getInputStream(it).readBytes() } }
        if (code.isEmpty() && r8.holdsCode) throw GradleException("nativeTrafficCheck: mapping.txt names classes, and there is no code in ${file.name}")
        val rules = rules()
        fail(rules.waiting(composition(), calls, makers, r8::fate))
        val held = calls.filter { r8.fate(it.caller) != Fate.REMOVED }.map { "${it.module} ${it.caller} ${it.call}" }.distinct().sorted()
        fun list(texts: List<String>) = texts.joinToString(", ", "[", "]") { "\"$it\"" }
        val sum = MessageDigest.getInstance("SHA-256").digest(file.copyTo(checked.get().asFile).readBytes()).joinToString("") { "%02x".format(it) }
        record.get().asFile.writeText(
            "{\n  \"bundle_sha256\": \"$sum\",\n  \"composition\": \"${composition().name}\",\n  \"parts_on\": ${list(rules.parts(composition()).filter { it.on }.map { it.name })},\n" +
                "  \"parts_waiting\": ${list(rules.parts(composition()).filter { !it.on }.map { it.name })},\n  \"callers\": ${list(held)}\n}\n",
        )
        logger.lifecycle(tests)
        logger.lifecycle("nativeTrafficCheck: ${composition().name}: ${held.size} callers in the app, none of a part that waits")
    }
}

/** `nativeTrafficMap<Build>` and `nativeTrafficCheck<Build>` for the builds that ship. */
internal fun Project.nativeTraffic(variant: ApplicationVariant, edition: String, switches: Switches, host: String) {
    val name = variant.name.replaceFirstChar { it.uppercase() }
    val root = rootProject.layout.projectDirectory
    fun NativeTrafficTask.common(what: String) {
        group = "verification"
        description = what
        this.edition.set(edition)
        mlkit.set(switches.mlkit)
        cast.set(switches.cast)
        referrerSpike.set(switches.referrerSpike && edition == "browser")
        parts.set(root.file(PARTS))
        listed.set(root.file(CALLS))
    }
    val classes = variant.runtimeConfiguration.incoming.artifactView {
        componentFilter { it is ProjectComponentIdentifier }
        attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "android-classes-jar") }
    }.artifacts
    val map = tasks.register("nativeTrafficMap$name", NativeTrafficMap::class.java) {
        common("Holds the network calls of this build against $CALLS (docs/plan/01, 2.4).")
        this.host.set(host)
        modules.set(classes.resolvedArtifacts.map { found -> found.map { "${(it.id.componentIdentifier as ProjectComponentIdentifier).projectPath}\t${it.file.path}" }.sorted() })
        moduleClasses.from(classes.artifactFiles)
        map.set(layout.buildDirectory.file("native-traffic/$name/calls.tsv"))
        keep.set(layout.buildDirectory.file("native-traffic/$name/keep.pro"))
    }
    variant.proguardFiles.add(map.flatMap { it.keep })
    variant.artifacts.forScope(ScopedArtifacts.Scope.PROJECT).use(map).toGet(ScopedArtifact.CLASSES, NativeTrafficMap::appJars, NativeTrafficMap::appFolders)
    val tests = testSources()
    val check = tasks.register("nativeTrafficCheck$name", NativeTrafficCheck::class.java) {
        common("Refuses this build while it holds a network call whose part of the traffic session waits (docs/plan/01, 2.4).")
        this.map.set(map.flatMap { it.map })
        build.set(variant.name)
        testSources.from(tests)
        // Without R8 there is no such file, and the check says so.
        val names = variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE)
        mapping.from(names.map { listOf(it) }.orElse(emptyList()))
        usage.from(names.map { listOf(it.asFile.resolveSibling("usage.txt")) }.orElse(emptyList()))
        record.set(layout.buildDirectory.file("native-traffic/$name/record.json"))
    }
    variant.artifacts.use(check).wiredWithFiles(NativeTrafficCheck::bundle, NativeTrafficCheck::checked).toTransform(SingleArtifact.BUNDLE)
    tasks.named("nativeTrafficCheck") { dependsOn(check) }
    tasks.named("plainLint") { dependsOn(map) }
}
