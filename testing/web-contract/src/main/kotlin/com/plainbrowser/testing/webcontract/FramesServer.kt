package com.plainbrowser.testing.webcontract

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * The pages of the frame case set, on this device. Two names of it are two origins: `localhost` and `127.0.0.1`. Every page begins with
 * `seen.js`, so the first thing it does is to look for Plain.
 */
class FramesServer(private val read: (String) -> String) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val origin = "http://localhost:${socket.localPort}"
    val otherOrigin = "http://127.0.0.1:${socket.localPort}"

    /** How often it answered with nothing. */
    val nothings get() = nothing.get()
    private val nothing = AtomicInteger()
    private val first = "<script>${read("seen.js")}</script>"

    init {
        thread {
            while (!socket.isClosed) {
                val connection = try { socket.accept() } catch (_: IOException) { break }
                thread { try { connection.use(::serve) } catch (_: IOException) { /* the browser went away */ } }
            }
        }
    }

    private fun thread(work: () -> Unit) = Thread(work, "FramesServer").apply { isDaemon = true }.start()

    private fun serve(connection: Socket) {
        val lines = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val path = lines.readLine()?.split(' ')?.getOrNull(1) ?: return
        while (!lines.readLine().isNullOrEmpty()) Unit
        val name = path.substringBefore('?').removePrefix("/")
        // A load that ends with nothing: the page before it stays.
        if (name == "nothing") return connection.getOutputStream().run { write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray()); flush() }.also { nothing.incrementAndGet() }
        // No answer at all: this ends when the browser gives up, and not with what a form sent.
        if (name == "held") { while (lines.read() != -1) Unit; return }
        if (name == "file") return connection.getOutputStream().run { write("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment\r\nContent-Length: 1\r\nConnection: close\r\n\r\n0".toByteArray()); flush() }
        if (name == "tone.wav") return connection.getOutputStream().run { write(head("audio/wav", silence.size) + silence); flush() }
        // A slow server, and no wait before a check: the page before it is on the screen by then, and has not ended. A page with `slow` in its address takes its time too:
        // so what Plain asks the page before it is answered. How often that comes in time is a measure (`RaceCases.kt`).
        if (name == "held.js" || "slow" in path) Thread.sleep(400)
        if (name == "held.js") return connection.getOutputStream().run { write(head("text/javascript", 0)); flush() }
        val page = if (name.endsWith(".html")) page(name, path.substringAfter('?', "")) else null
        val body = page.orEmpty().toByteArray()
        // With `kept` in its address the browser asks for a page once: the fastest next page there is.
        val age = if ("kept" in path) 600 else 0
        // Without no-store: that alone would keep a page out of the cache for Back.
        val head = "HTTP/1.1 ${if (page != null) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: max-age=$age\r\nConnection: close\r\n\r\n"
        connection.getOutputStream().apply { write(head.toByteArray() + body) }.flush()
    }

    private fun head(type: String, size: Int) = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: $size\r\nConnection: close\r\n\r\n".toByteArray()

    /** A minute without a sound: 8,000 samples a second of one byte each. */
    private val silence by lazy {
        val size = 8_000 * 60
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(8_000).putShort(1).putShort(8)
        head.put("data".toByteArray()).putInt(size).array() + ByteArray(size) { 128.toByte() }
    }

    private fun page(name: String, query: String): String {
        val frames = query.substringBefore('&').toIntOrNull() ?: 0
        return read(name).replace("{{paragraphs}}", "<p>${"This is a sentence of an article that somebody wants to read in peace. ".repeat(8)}</p>".repeat(6))
            .replace("{{frames}}", (1..frames).joinToString("") { "<iframe src=\"/child.html?$it\"></iframe>" }).replaceFirst("<head>", "<head>$first")
    }

    override fun close() = socket.close()
}
