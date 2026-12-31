package com.plainbrowser.spike.server

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** One request, written down as soon as its headers are read: one that is broken off later is still there. Numbered in order of arrival. */
class Entry(val number: Int, val request: Request, val answer: Answer, val mark: String?) {
    @Volatile var received = 0

    /** On the server's own clock, in ms: when the request's headers had come, and when the answer's first byte left. */
    val arrived = System.nanoTime() / 1e6
    @Volatile var answered = 0.0

    /** The request's own body came to its end. */
    @Volatile var isReceived = false
    @Volatile var sent = 0

    /** Every byte that was promised went into the connection. */
    @Volatile var isComplete = false
}

/** What a page reported to /place-note. */
class Note(val number: Int, val page: String?, val text: String)

class Comparison(val number: Int, val served: ByteArray?, val received: ByteArray) {
    val isSame = served != null && served.contentEquals(received)
}

/** A port of its own for each run: an origin nobody has seen before, and no request of one run can count in another. */
class Run(val id: Int, private val pages: Pages, private val marked: Set<String>, private val marks: Marks) : Closeable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress()).apply { soTimeout = ACCEPT_MILLIS }
    private val workers = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()     // it is waited on
    private val entries = mutableListOf<Entry>()
    private val notes = mutableListOf<Note>()
    private val comparisons = mutableListOf<Comparison>()
    private var open = 0
    private var isAccepting = true
    @Volatile private var isEnding = false

    val port get() = socket.localPort

    /** A word that nothing else holds: spike pages with {{token}} write it, and the app looks for it on the disk. */
    val token = "keeper" + UUID.randomUUID().toString().replace("-", "")
    val log get() = synchronized(lock) { entries.toList() }
    val told get() = synchronized(lock) { notes.toList() }

    init {
        workers.execute {
            // Ends only when nobody has come for a while, so what already waits in the socket's line is still served.
            while (true) {
                val connection = try { socket.accept() } catch (_: SocketTimeoutException) { if (isEnding) break else continue } catch (_: SocketException) { break }
                synchronized(lock) { open++ }
                workers.execute {
                    try {
                        connection.use(::serve)
                    } catch (_: IOException) {
                        // The other side left; its entry says how far it came.
                    } catch (_: InterruptedException) {
                        // The run ended while an answer was still held back.
                    } finally {
                        synchronized(lock) { open--; lock.notifyAll() }
                    }
                }
            }
            synchronized(lock) { isAccepting = false; lock.notifyAll() }
        }
    }

    fun count(target: String, method: String = "GET") = log.count { it.request.target == target && it.request.method == method }

    /** Against the answer with this number, never against another one to the same address. */
    fun compare(number: Int, received: ByteArray): Comparison {
        val entry = log.getOrNull(number - 1)
        // The app can have the last byte before the handler has written down that it is sent.
        val end = System.nanoTime() + 1_000_000_000
        while (entry != null && !entry.isComplete && System.nanoTime() < end) Thread.sleep(5)
        val served = entry?.takeIf { it.isComplete && it.request.method != "HEAD" }?.answer?.body
        return Comparison(number, served, received).also { synchronized(lock) { comparisons += it } }
    }

    /** Takes no new connection and waits for every handler. True: the log is whole and will not change. */
    fun finish(limitMillis: Long = 15_000): Boolean {
        isEnding = true
        val end = System.nanoTime() + limitMillis * 1_000_000
        synchronized(lock) {
            while (isAccepting || open > 0) {
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) return false
                lock.wait(left)
            }
        }
        close()
        return true
    }

    override fun close() {
        socket.close()
        workers.shutdownNow()
    }

    private fun serve(connection: Socket) {
        val input = BufferedInputStream(connection.getInputStream())
        val request = readHead(input) ?: return
        val output = connection.getOutputStream()
        if (request.target.startsWith("/_spike/")) return control(request, input, output)

        val entry = synchronized(lock) {
            val time = entries.count { it.request.target == request.target && it.request.method == request.method } + 1
            var answer = pages.answer(request, time, port, token) ?: Answer("404 Not Found", listOf("Connection" to "close"), ByteArray(0))
            val mark = if (request.target in marked && answer.status.startsWith("200")) marks.next() else null
            if (mark != null) answer = answer.with(Marks.put(mark, answer.body))
            Entry(entries.size + 1, request, answer, mark).also {
                entries += it
                if (request.isNote) notes += Note(it.number, request.header("Referer"), URLDecoder.decode(request.target.substringAfter('?').replace("+", "%2B"), "UTF-8"))
            }
        }
        readBody(request, input) { entry.received += it }
        entry.isReceived = true

        val answer = entry.answer
        Thread.sleep(answer.delayMillis)
        entry.answered = System.nanoTime() / 1e6
        output.write(head(answer, "X-Spike-Request" to "${entry.number}"))
        val length = if (request.method == "HEAD") 0 else answer.cutAfter ?: answer.body.size
        val early = minOf(answer.headBytes, length)
        if (early > 0) {
            output.write(answer.body, 0, early)
            output.flush()
            entry.sent = early
            Thread.sleep(answer.headMillis)
        }
        var from = early
        while (from < length) {
            val size = minOf(CHUNK, length - from)
            output.write(answer.body, from, size)
            from += size
            entry.sent = from
        }
        output.flush()
        entry.isComplete = answer.cutAfter == null
    }

    /** /_spike/compare?<number> takes a received file. Not counted. */
    private fun control(request: Request, input: InputStream, output: OutputStream) {
        val body = readBody(request, input) { }
        val number = request.target.removePrefix("/_spike/compare?").toIntOrNull() ?: return output.write(head(Answer("404 Not Found", emptyList(), ByteArray(0))))
        output.writeJson(compare(number, body).json())
    }

    fun report(isWhole: Boolean) = synchronized(lock) {
        JsonObject(
            mapOf(
                "run" to JsonPrimitive(id), "whole" to JsonPrimitive(isWhole),
                "requests" to JsonArray(entries.map { it.json() }), "files" to JsonArray(comparisons.map { it.json() }),
                "notes" to JsonArray(notes.map { note ->
                    buildJsonObject {
                        put("number", JsonPrimitive(note.number))
                        put("page", JsonPrimitive(note.page))
                        put("text", JsonPrimitive(note.text))
                    }
                }),
            ),
        )
    }

    private fun Entry.json() = buildJsonObject {
        put("number", JsonPrimitive(number))
        put("method", JsonPrimitive(request.method))
        put("request", JsonPrimitive(request.target))
        put("status", JsonPrimitive(answer.status))
        put("mark", JsonPrimitive(mark))
        put("received", JsonPrimitive(received))
        put("body_whole", JsonPrimitive(isReceived))
        put("size", JsonPrimitive(answer.body.size))
        put("sent", JsonPrimitive(sent))
        put("complete", JsonPrimitive(isComplete))
        put("sha256", JsonPrimitive(answer.body.sha256()))
        put("arrived", JsonPrimitive(arrived))
        put("answered", JsonPrimitive(answered))
        put("headers", JsonArray(request.headers.map { (name, value) -> JsonPrimitive("$name: $value") }))
    }

    private fun Comparison.json() = buildJsonObject {
        put("number", JsonPrimitive(number))
        put("same", JsonPrimitive(isSame))
        put("received", JsonPrimitive(received.sha256()))
    }

    private companion object {
        const val CHUNK = 64 * 1024
        const val ACCEPT_MILLIS = 200
    }
}

/**
 * Answers the saved pages on this machine alone. The driver speaks to [port]: `begin` with the pages to mark, a line each, opens a run and
 * tells its port and token; `end?<run>` closes it, waits for its handlers and gives its log.
 */
class CountingServer(private val pages: Pages) : Closeable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val runs = ConcurrentHashMap<Int, Run>()
    private val numbers = AtomicInteger()
    private val marks = Marks()
    val port get() = socket.localPort

    init {
        Thread {
            while (true) {
                val connection = try { socket.accept() } catch (_: SocketException) { break }
                try { connection.use(::serve) } catch (_: IOException) { /* the driver left */ }
            }
        }.apply { isDaemon = true }.start()
    }

    fun begin(marked: Set<String> = emptySet()) = Run(numbers.incrementAndGet(), pages, marked, marks).also { runs[it.id] = it }

    private fun serve(connection: Socket) {
        val input = BufferedInputStream(connection.getInputStream())
        val request = readHead(input) ?: return
        val body = readBody(request, input) { }
        val output = connection.getOutputStream()
        val run = request.target.substringAfter('?', "").toIntOrNull()?.let(runs::remove)
        when {
            request.target == "/begin" -> begin(body.decodeToString().lines().filter { it.isNotEmpty() }.toSet()).let {
                output.writeJson(buildJsonObject { put("run", JsonPrimitive(it.id)); put("port", JsonPrimitive(it.port)); put("token", JsonPrimitive(it.token)) })
            }
            request.target.startsWith("/end?") && run != null -> output.writeJson(run.report(run.finish()))
            else -> output.write(head(Answer("404 Not Found", emptyList(), ByteArray(0))))
        }
    }

    override fun close() {
        socket.close()
        runs.values.forEach(Run::close)
    }
}

/**
 * The mark of an answer: four coloured cells across the page, in an order that no answer near it has. Whoever sees it on the screen
 * sees that answer drawn, and not an older one, a cached one or an engine's own page.
 */
class Marks {
    private val next = AtomicInteger()
    fun next() = ALL[(next.getAndIncrement() * 97) % ALL.size]

    companion object {
        private val COLORS = mapOf('R' to "#f00", 'G' to "#0f0", 'B' to "#00f", 'C' to "#0ff", 'M' to "#f0f", 'Y' to "#ff0")
        private val ALL = COLORS.keys.let { all ->
            all.flatMap { a -> all.flatMap { b -> all.flatMap { c -> all.map { d -> "$a$b$c$d" } } } }.filter { it.toSet().size == 4 }
        }

        /** As the first thing in the body, so it is drawn with the page's first content. It is as wide as the page and moves nothing. */
        fun put(mark: String, page: ByteArray): ByteArray {
            val text = page.decodeToString()
            val body = Regex("<body[^>]*>").find(text) ?: error("a page without a body cannot carry a mark")
            val cells = mark.map { "<b style=\"flex:1;height:48px;background:${COLORS.getValue(it)}\"></b>" }.joinToString("")
            val strip = "<div style=\"position:fixed;top:47%;left:0;right:0;height:48px;margin:0;padding:0;border:0;display:flex;" +
                "z-index:2147483647;pointer-events:none\" aria-hidden=\"true\">$cells</div>"
            return (text.substring(0, body.range.last + 1) + strip + text.substring(body.range.last + 1)).encodeToByteArray()
        }
    }
}

private fun head(answer: Answer, vararg more: Pair<String, String>) = buildString {
    append("HTTP/1.1 ${answer.status}\r\n")
    (answer.headers + more).forEach { (name, value) -> append("$name: $value\r\n") }
    append("Content-Length: ${answer.body.size}\r\n\r\n")
}.encodeToByteArray()

private fun OutputStream.writeJson(json: JsonObject) {
    val bytes = json.toString().encodeToByteArray()
    write(head(Answer("200 OK", listOf("Content-Type" to "application/json", "Connection" to "close"), bytes)) + bytes)
}

private fun readLine(input: InputStream): String? {
    val bytes = StringBuilder()
    while (true) {
        val next = input.read()
        if (next == -1) return null
        if (next == '\n'.code) return bytes.toString().removeSuffix("\r")
        bytes.append(next.toChar())
    }
}

private fun readHead(input: InputStream): Request? {
    val first = readLine(input)?.split(" ")?.takeIf { it.size == 3 } ?: return null
    val headers = generateSequence { readLine(input)?.takeIf { it.isNotEmpty() } }.map { it.substringBefore(':') to it.substringAfter(':').trim() }.toList()
    return Request(first[0], first[1], headers)
}

/** The request's body, by its length or in chunks. Fails when it breaks off; [came] has then heard of what was there. */
private fun readBody(request: Request, input: InputStream, came: (Int) -> Unit): ByteArray {
    val all = java.io.ByteArrayOutputStream()
    fun take(count: Int) {
        val part = ByteArray(8 * 1024)
        var left = count
        while (left > 0) {
            val size = input.read(part, 0, minOf(part.size, left))
            if (size == -1) throw IOException("the request broke off")
            all.write(part, 0, size)
            came(size)
            left -= size
        }
    }
    if (request.header("Transfer-Encoding")?.equals("chunked", ignoreCase = true) == true) {
        while (true) {
            val size = readLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: throw IOException("the request broke off")
            take(size)
            if (size == 0) break
            readLine(input)
        }
        do { val line = readLine(input) } while (!line.isNullOrEmpty())
    } else {
        take(request.header("Content-Length")?.toInt() ?: 0)
    }
    return all.toByteArray()
}

fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
