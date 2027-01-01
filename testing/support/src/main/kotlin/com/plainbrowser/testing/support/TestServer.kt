package com.plainbrowser.testing.support

import com.plainbrowser.core.browsercore.JsonText
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The iPhone's answers to every route (`contract/test-pages/`), packed into this module. */
internal object SavedPages {
    class Answer(val status: String, val headers: List<Pair<String, String>>, val file: String?, val zeros: Int?)

    fun bytes(name: String): ByteArray = checkNotNull(SavedPages::class.java.getResourceAsStream("/test-pages/$name")) { "no saved page $name" }.use { it.readBytes() }

    private val texts = HashMap<String, String>()
    fun text(name: String): String = synchronized(texts) { texts.getOrPut(name) { bytes(name).decodeToString() } }

    @Suppress("UNCHECKED_CAST")
    val index = JsonText(text("index.json")).read() as Map<String, Any?>

    /** The answer to a first request, by its route as it was asked. */
    val first: Map<String, Answer> = list(index["routes"]).associate { it["request"] as String to answer(list(it["answers"]).first()) }

    @Suppress("UNCHECKED_CAST")
    fun list(value: Any?) = value as List<Map<String, Any?>>

    fun number(value: Any?) = value.toString().toInt()

    @Suppress("UNCHECKED_CAST")
    fun answer(saved: Map<String, Any?>): Answer {
        val body = saved["body"] as Map<String, Any?>?
        return Answer(
            saved["status"] as String, list(saved["headers"]).map { it["name"] as String to it["value"] as String },
            body?.get("file") as String?, body?.get("count")?.takeIf { "byte" in body }?.let(::number),
        )
    }
}

/**
 * The iPhone UI tests' `TestServer`: a small HTTP server on this device's loopback, so that no test depends on the network. A page is the
 * iPhone's saved answer. What counts, repeats its address or waits is written here, over the same saved text, and `TestServerTests` holds every
 * answer against the saved one.
 *
 * @param lateBodies pages whose head goes out at once and whose body so much later
 */
class TestServer(private val lateBodies: Map<String, Duration> = emptyMap()) : AutoCloseable {
    private val socket = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
    private val later = ScheduledThreadPoolExecutor(1, ::daemon).apply { executeExistingDelayedTasksAfterShutdownPolicy = false }
    private val lock = Any()
    val port: Int = socket.localPort

    // Counters of the whole server, as on the iPhone: pages share them. All under `lock`.
    private var loads = 0
    private var slowReloads = 0
    private var slowLaunches = 0
    private var freshLoads = 0
    private var freshPictureLoads = 0
    private var flakyLoads = 0
    private var cacheHeaders = ""
    private val placeNotes = mutableListOf<String>()
    private val held = LinkedHashMap<Int, () -> Unit>()
    private var heldCount = 0
    private var dropsHeld = true
    private var answersNextHeld = true
    private val heavyLoads = HashMap<Long, Int>()

    init {
        daemon {
            while (!socket.isClosed) {
                val connection = try { socket.accept() } catch (_: java.io.IOException) { break }
                daemon { serve(connection) }.start()
            }
        }.start()
    }

    /** What `/place/<kind>` pages have reported so far (JSON). */
    val places: List<String> get() = synchronized(lock) { placeNotes.toList() }

    /** The address as typed into the address bar. */
    fun address(path: String) = "localhost:$port$path"

    /** `/held-dropped` has no answer until this; then it waits as `/held` does. */
    fun stopDroppingHeld() = synchronized(lock) { dropsHeld = false }

    /** Sends every `/held` answer waiting so far. */
    fun releaseHeld() = synchronized(lock) { held.values.toList().also { held.clear() } }.forEach { it() }

    /** The same some time from now, while the test is busy. A request that is not in yet is looked for until [HELD_LATE] is over. */
    fun releaseHeld(after: Duration) = later(after) { releaseWhenIn((HELD_LATE / HELD_LOOK).toInt()) }

    private fun releaseWhenIn(tries: Int) {
        if (synchronized(lock) { held.isNotEmpty() }) releaseHeld() else if (tries > 0) later(HELD_LOOK) { releaseWhenIn(tries - 1) }
    }

    override fun close() {
        socket.close()
        later.shutdownNow()
    }

    private fun later(after: Duration, act: () -> Unit) { later.schedule(act, after.inWholeMilliseconds, TimeUnit.MILLISECONDS) }

    private fun serve(connection: Socket) {
        try {
            val lines = head(connection)
            val path = lines.firstOrNull()?.split(' ')?.filter { it.isNotEmpty() }?.getOrNull(1) ?: return connection.close()
            fun header(name: String) = lines.drop(1).filter { it.startsWith("$name:", ignoreCase = true) }
            when {
                path.startsWith("/media-clip.mp4") -> clip(connection, header("range").firstOrNull())
                path.startsWith("/dl/") -> download(connection, path)
                redirect(path) != null -> connection.send("302 Found", listOf("Location" to redirect(path)!!, "Cache-Control" to "no-store"), ByteArray(0))
                else -> page(connection, path, header("user-agent").firstOrNull().orEmpty()) {
                    lines.drop(1).filter { it.startsWith("cache-control:", ignoreCase = true) || it.startsWith("pragma:", ignoreCase = true) }
                        .joinToString(" ") { it.substringAfter(':').trim() }
                }
            }
        } catch (_: java.io.IOException) {
            connection.close() // the browser went away
        }
    }

    /** The request's lines up to the empty one. */
    private fun head(connection: Socket): List<String> {
        val input = connection.getInputStream().buffered()
        val bytes = java.io.ByteArrayOutputStream()
        while (bytes.size() < HEAD_LIMIT) {
            val next = input.read()
            if (next < 0) break
            bytes.write(next)
            if (next == '\n'.code && bytes.size() >= 4 && bytes.toString(Charsets.ISO_8859_1.name()).endsWith("\r\n\r\n")) break
        }
        return bytes.toByteArray().decodeToString().split("\r\n").filter { it.isNotEmpty() }
    }

    private fun Socket.send(status: String, headers: List<Pair<String, String>>, body: ByteArray) = use {
        getOutputStream().apply { write(headOf(status, headers, body.size) + body) }.flush()
    }

    private fun Socket.sendInTwo(head: ByteArray, text: String, bytes: ByteArray, wait: Duration) {
        val cut = text.substringBefore("<body>").toByteArray().size + "<body>".length
        getOutputStream().apply { write(head + bytes.copyOf(cut)) }.flush()
        later(wait) { try { use { it.getOutputStream().apply { write(bytes, cut, bytes.size - cut) }.flush() } } catch (_: java.io.IOException) { close() } }
    }

    private fun headOf(status: String, headers: List<Pair<String, String>>, length: Int) =
        (headers + ("Content-Length" to "$length") + ("Connection" to "close")).joinToString("", "HTTP/1.1 $status\r\n", "\r\n") { "${it.first}: ${it.second}\r\n" }.toByteArray()

    /** Another site that sends on to one of its pages, in two hops, and links that end in an app. */
    private fun redirect(path: String): String? = when {
        path.startsWith("/frameless-hop?") -> "/frameless-hop-on?" + path.substringAfter('?')
        path.startsWith("/frameless-hop-on?") -> "http://127.0.0.1:$port/frameless-short?" + path.substringAfter('?')
        else -> SavedPages.first[path]?.takeIf { it.status.startsWith("302") }?.headers?.first { it.first == "Location" }?.second
    }

    // MARK: Pages

    private fun page(connection: Socket, path: String, agent: String, cache: () -> String) {
        val (saved, body, delay) = synchronized(lock) {
            cacheHeaders = cache()
            val (saved, body) = content(path, desktop = "Mobile" !in agent)
            var delay = if (path.startsWith("/slow")) SLOW else Duration.ZERO
            if (path.startsWith("/launch-slow") && slowLaunches > 1) delay = SLOW_LAUNCH
            if ("reload=slow" in path && ++slowReloads > 1) delay = SLOW_RELOAD
            Triple(saved, body, delay)
        }
        val isFile = path.startsWith("/file.txt")
        val type = when {
            path.endsWith(".js") -> "application/javascript"
            path.endsWith(".svg") -> "image/svg+xml"
            isFile -> "text/plain"
            else -> "text/html; charset=utf-8"
        }
        val headers = listOfNotNull(
            "Content-Type" to type, ("Content-Disposition" to "attachment; filename=\"plain-notes.txt\"").takeIf { isFile },
            "Cache-Control" to if (path == "/fresh.svg") "max-age=3600" else "no-store",
        )
        val bytes = body.replace("{{port}}", "$port").toByteArray()
        val lateBody = lateBodies[path.substringBefore('?')]
        val send = { try { if (lateBody == null) connection.send(saved, headers, bytes) else connection.sendInTwo(headOf(saved, headers, bytes.size), body, bytes, lateBody) } catch (_: java.io.IOException) { connection.close() } }
        when {
            path.startsWith("/held-dropped") && synchronized(lock) { dropsHeld } -> connection.close()
            path.startsWith("/held-later") && synchronized(lock) { answersNextHeld.also { answersNextHeld = false } } -> send()
            waits(path) -> {
                val id = synchronized(lock) { ++heldCount }
                synchronized(lock) { held[id] = send }
                later(HELD_LIMIT) { synchronized(lock) { held.remove(id) }?.invoke() }
            }
            delay > Duration.ZERO -> later(delay, send)
            else -> send()
        }
    }

    /** Whether an answer is held until the test releases it. */
    private fun waits(path: String) = path.startsWith("/held") && !path.startsWith("/held-style") && !path.startsWith("/held-link") ||
        path.startsWith("/embed/") && ("WAIT123" in path || "7000000000000000000" in path)

    /** The status and the text of a page. Under [lock]. */
    private fun content(route: String, desktop: Boolean): Pair<String, String> {
        fun ok(text: String) = "200 OK" to text
        fun file(name: String) = SavedPages.text(name)
        if (route.startsWith("/echo")) return ok(file("echo.html").replace("query=<", "query=${route.substringAfter('?', "")}<"))
        if (route.startsWith("/place-note?")) {
            decoded(route.drop("/place-note?".length))?.let { placeNotes += it }
            return ok("")
        }
        // A query does not change the page (tests use long tracking addresses).
        val path = route.substringBefore('?')
        fun number(prefix: String) = if (path.startsWith(prefix)) path.drop(prefix.length).toLongOrNull() else null
        number("/tab")?.let { n -> return ok(file("tab1.html").replace("hsl(47,", "hsl(${n * 47 % 360},").replace("Tab 1<", "Tab $n<").replace("<h1>1<", "<h1>$n<")) }
        number("/titled")?.let { n -> return ok(file("titled1.html").replace("notes 1:", "notes $n:").replace("Titled 1<", "Titled $n<")) }
        number("/longtitle")?.let { n ->
            val like = Math.floorMod(n - 1, 4) + 1
            return ok(file("longtitle$like.html").replace("Long title $like<", "Long title $n<"))
        }
        if (path.startsWith("/heavy-tab")) path.drop("/heavy-tab".length).takeWhile { it.isDigit() }.toLongOrNull()?.let { n ->
            val load = (heavyLoads[n] ?: 0) + 1
            heavyLoads[n] = load
            val megabytes = path.substringAfterLast('-').toIntOrNull() ?: 100
            return ok(file("heavy-tab1-900.html").replace("Heavy 1<", "Heavy $n<").replace("Load 1<", "Load $load<").replace(">= 900 /", ">= $megabytes /").replace("900 MB", "$megabytes MB"))
        }
        if (path.startsWith("/carrier/")) return ok(file("carrier-www.ups.com-track.html"))
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (path.startsWith("/post/")) return ok(file("post-www.instagram.com-p-ABC123.html").replace("ABC123", parts.last()))
        if (path.startsWith("/embed/")) {
            val platform = parts.getOrElse(1) { "" }
            val id = parts.last()
            if (platform == "tiktok") return ok(file("embed-tiktok-$VIDEO.html").replace(VIDEO, id))
            // The saved dark post is number 20, which its style has too.
            if (platform == "x") return ok(file("embed-x-20.html").replace(Regex("(Embed |post |status/|line of )20(?=[<,\"])")) { it.groupValues[1] + id })
            val like = when { id == "GONE99" || id == "ABC123" -> id; id.startsWith("SHORT") -> "SHORT123"; else -> "LONG123" }
            return ok(file("embed-instagram-$like.html").replace(like, id).replace("www.instagram.com", "www.$platform.com"))
        }
        val onward = route.substringAfter('?', "")
        val framelessPage = path in setOf("/frameless-link", "/frameless-focus", "/frameless-short", "/frameless-inner", "/frameless-endless", "/frameless-menu")
        if (framelessPage && onward.isNotEmpty()) {
            val target = if (onward.startsWith("+")) " target=\"_blank\"" else ""
            return ok(file("${path.drop(1)}.html").replaceFirst("<nav>", "<nav><a href=\"${decoded(onward.removePrefix("+")).orEmpty()}\"$target>Onward</a>"))
        }
        return when (path) {
            "/launch-slow" -> ok(file(if (++slowLaunches > 1) "launch-slow-second.html" else "launch-slow.html"))
            "/fresh" -> ok(
                file("fresh.html").replace("Fresh 1<", "Fresh ${++freshLoads}<").replace("Cache none<", "Cache ${cacheHeaders.ifEmpty { "none" }}<")
                    .replace("Picture 0<", "Picture $freshPictureLoads<"),
            )
            "/fresh.svg" -> ok(file("fresh.svg")).also { freshPictureLoads++ }
            "/count" -> ok(file("count.html").replace("Load 1<", "Load ${++loads}<"))
            "/long-count" -> ok(file("long-count.html").replace("Load 1<", "Load ${++loads}<"))
            "/fold", "/ua", "/site-player" -> ok(file(path.drop(1) + (if (desktop) "-desktop" else "") + ".html"))
            else -> (SavedPages.first[path] ?: SavedPages.first.getValue("/nothing")).let { it.status to file(it.file!!) }
        }
    }

    /** Swift's `removingPercentEncoding`: null for an escape that is none. A plus sign stays. */
    private fun decoded(text: String): String? = try { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { null }

    // MARK: Files

    /** The test clip. A media player asks for ranges and plays nothing from a server that ignores them. */
    private fun clip(connection: Socket, asked: String?) {
        val clip = SavedPages.bytes("media-clip.mp4")
        var range = 0..clip.lastIndex
        var status = "200 OK"
        // One range: `a-b`, `a-` or the last N bytes (`-N`). Several get the whole file.
        val spec = asked?.lowercase()?.takeIf { it.startsWith("range: bytes=") && ',' !in it }?.removePrefix("range: bytes=")?.split('-')
        if (spec?.size == 2) {
            val start = if (spec[0].isEmpty()) spec[1].toIntOrNull()?.let { max(0, clip.size - it) } else spec[0].toIntOrNull()
            val end = if (spec[0].isEmpty() || spec[1].isEmpty()) clip.lastIndex else spec[1].toIntOrNull()?.let { min(it, clip.lastIndex) }
            if (start != null && end != null && start <= end) {
                range = start..end
                status = "206 Partial Content"
            }
        }
        val part = ("Content-Range" to "bytes ${range.first}-${range.last}/${clip.size}").takeIf { status.startsWith("206") }
        connection.send(status, listOfNotNull("Content-Type" to "video/mp4", "Accept-Ranges" to "bytes", part, "Cache-Control" to "no-store"), clip.copyOfRange(range.first, range.last + 1))
    }

    /** The files of the downloads page. A large one comes in parts with pauses, so that it shows progress; `flaky.zip` ends its first answer early. */
    private fun download(connection: Socket, path: String) {
        val route = path.substringBefore('?')
        val saved = SavedPages.first[if (route == "/dl/report.pdf" && "attachment" in path.substringAfter('?', "")) "/dl/report.pdf?attachment" else route]
            ?.takeIf { it.status.startsWith("200") } ?: return connection.send("404 Not Found", emptyList(), ByteArray(0))
        val (parts, pause) = paced[route] ?: (1 to Duration.ZERO)
        val stopAfter = if (route == "/dl/flaky.zip" && synchronized(lock) { ++flakyLoads } == 1) FLAKY_PARTS else parts
        val body = saved.file?.let(SavedPages::bytes) ?: ByteArray(saved.zeros ?: FLAKY_BYTES)
        connection.use {
            val output: OutputStream = connection.getOutputStream()
            output.write(headOf(saved.status, saved.headers.filter { it.first != "Connection" }, body.size))
            val size = (body.size + parts - 1) / parts
            for (part in 0 until stopAfter) {
                if (part > 0) Thread.sleep(pause.inWholeMilliseconds)
                output.write(body, part * size, min(body.size, (part + 1) * size) - part * size)
                output.flush()
            }
        }
    }

    private companion object {
        const val BACKLOG = 50
        const val HEAD_LIMIT = 64 * 1024
        // The iPhone server's times, as contract/test-pages/index.json tells them under "by_hand".
        val SLOW = 8.seconds
        val SLOW_LAUNCH = 5.seconds
        val SLOW_RELOAD = 3.seconds
        val HELD_LIMIT = 600.seconds
        val HELD_LATE = 2.seconds
        val HELD_LOOK = 50.milliseconds
        val paced = mapOf("/dl/big.zip" to (60 to 100.milliseconds), "/dl/slow.zip" to (120 to 250.milliseconds), "/dl/flaky.zip" to (20 to 100.milliseconds))
        const val FLAKY_PARTS = 6
        const val FLAKY_BYTES = 2_000_000
        const val VIDEO = "7255379108241198378"

        fun daemon(work: Runnable) = Thread(work, "TestServer").apply { isDaemon = true }
    }
}
