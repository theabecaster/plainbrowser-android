package com.plainbrowser.core.http

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import okhttp3.internal.concurrent.TaskRunner
import okhttp3.internal.connection.asBufferedSocket
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.Header
import okhttp3.internal.http2.Http2Connection
import okhttp3.internal.http2.Http2Stream
import okio.BufferedSink
import okio.buffer
import org.junit.jupiter.api.Assertions.assertTrue

/** How long a test waits for something that must happen. */
private const val PATIENCE = 10L

class Signal {
    private val latch = CountDownLatch(1)
    val isFired get() = latch.count == 0L
    fun fire() = latch.countDown()
    fun await(what: String) = assertTrue(latch.await(PATIENCE, TimeUnit.SECONDS), what)
}

/** One request as the server got it. [connection] counts from 1. */
class Seen(val connection: Int, val method: String, val path: String, val headers: List<Pair<String, String>>, val body: ByteArray) {
    fun header(name: String) = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
}

/** What an answer does with its request. */
abstract class Exchange(val seen: Seen) {
    /** A whole answer with its length. */
    abstract fun say(status: Int, body: ByteArray, vararg headers: Pair<String, String>)
    fun say(status: Int = 200, body: String = "{}", vararg headers: Pair<String, String>) = say(status, body.toByteArray(), *headers)

    /** The head of an answer without a length, then its [piece]s and its [end]. */
    abstract fun begin(status: Int = 200, vararg headers: Pair<String, String>)
    abstract fun piece(bytes: ByteArray)
    fun piece(text: String) = piece(text.toByteArray())
    abstract fun end()

    /** The answer breaks off here. */
    abstract fun cut()

    /** Returns when the client has let go of this answer; false when it has not in time. */
    abstract fun isLeft(): Boolean
}

/** A server on 127.0.0.1 that counts connections and writes requests down. With [tls] it speaks HTTPS and HTTP/2. */
class CountingServer(private val tls: TestTls? = null, private val answer: Exchange.() -> Unit) : AutoCloseable {
    private val listener: ServerSocket = ServerSocket(0, 200, InetAddress.getByName("127.0.0.1"))
    private val sockets = CopyOnWriteArrayList<Socket>()
    val connections = AtomicInteger()
    val requests = CopyOnWriteArrayList<Seen>()

    /** The connections that the client has not closed, as far as this side has read. */
    val open get() = sockets.count { !it.isClosed }
    val port = listener.localPort
    val server = PlainServer(if (tls == null) Origin("http", "127.0.0.1", port) else Origin("https", "localhost", port))
    val address = server.origin.text()

    init {
        daemon {
            while (true) {
                val socket = listener.accept()
                sockets += socket
                val number = connections.incrementAndGet()
                daemon { if (tls == null) plain(socket, number) else secure(tls, socket, number) }
            }
        }
    }

    private fun daemon(work: () -> Unit) = thread(isDaemon = true) { try { work() } catch (_: IOException) { } }

    private fun plain(socket: Socket, number: Int): Unit = socket.use {
        val input = BufferedInputStream(socket.getInputStream())
        while (true) {
            val (method, path) = (line(input) ?: return).split(' ')
            val headers = generateSequence { line(input)?.takeIf(String::isNotEmpty) }.map { it.substringBefore(": ") to it.substringAfter(": ") }.toList()
            val length = headers.firstOrNull { it.first.equals("Content-Length", true) }?.second?.toInt() ?: 0
            val exchange = PlainExchange(Seen(number, method, path, headers, input.readNBytes(length)), socket, input)
            requests += exchange.seen
            exchange.answer()
            if (socket.isClosed) return
        }
    }

    private fun line(input: BufferedInputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) return null
            if (byte == '\n'.code) return bytes.toString().removeSuffix("\r")
            bytes.write(byte)
        }
    }

    private class PlainExchange(seen: Seen, val socket: Socket, val input: BufferedInputStream) : Exchange(seen) {
        private val out = socket.getOutputStream()
        private var pieces = false
        private fun head(status: Int, headers: List<Pair<String, String>>) =
            out.write(("HTTP/1.1 $status Said\r\n" + headers.joinToString("") { "${it.first}: ${it.second}\r\n" } + "\r\n").toByteArray())

        override fun say(status: Int, body: ByteArray, vararg headers: Pair<String, String>) {
            val length = if (headers.any { it.first == "Content-Length" }) emptyList() else listOf("Content-Length" to "${body.size}")
            head(status, headers.toList() + length)
            if (seen.method != "HEAD") out.write(body)
        }
        override fun begin(status: Int, vararg headers: Pair<String, String>) = head(status, headers.toList() + ("Transfer-Encoding" to "chunked"))
        override fun piece(bytes: ByteArray) { out.write("%x\r\n".format(bytes.size).toByteArray() + bytes + "\r\n".toByteArray()) }
        override fun end() = out.write("0\r\n\r\n".toByteArray())
        override fun cut() = socket.close()
        override fun isLeft(): Boolean {
            socket.soTimeout = PATIENCE.toInt() * 1000
            return try { input.read() < 0 } catch (_: java.net.SocketTimeoutException) { false } catch (_: IOException) { true }
        }
    }

    private fun secure(tls: TestTls, raw: Socket, number: Int) {
        val socket = tls.context.socketFactory.createSocket(raw, "localhost", port, true) as SSLSocket
        socket.useClientMode = false
        socket.sslParameters = socket.sslParameters.apply { applicationProtocols = arrayOf("h2") }
        socket.startHandshake()
        val connection = Http2Connection.Builder(false, TaskRunner.INSTANCE).socket((socket as Socket).asBufferedSocket(), "test").listener(object : Http2Connection.Listener() {
            override fun onStream(stream: Http2Stream) {
                val all = stream.takeHeaders().map { it.first to it.second }
                val body = stream.source.buffer().readByteArray()
                val exchange = StreamExchange(Seen(number, all.first { it.first == ":method" }.second, all.first { it.first == ":path" }.second, all, body), stream)
                requests += exchange.seen
                // Each stream has a thread of its own, or a held answer would hold the others.
                daemon { exchange.answer() }
            }
        }).build()
        connection.start()
    }

    private class StreamExchange(seen: Seen, val stream: Http2Stream) : Exchange(seen) {
        private val out: BufferedSink = stream.sink.buffer()
        override fun say(status: Int, body: ByteArray, vararg headers: Pair<String, String>) { begin(status, *headers); if (seen.method != "HEAD") out.write(body); out.close() }
        override fun begin(status: Int, vararg headers: Pair<String, String>) =
            stream.writeHeaders(listOf(Header(Header.RESPONSE_STATUS, "$status")) + headers.map { Header(it.first.lowercase(), it.second) }, false, true)
        override fun piece(bytes: ByteArray) { out.write(bytes); out.flush() }
        override fun end() = out.close()
        override fun cut() = stream.closeLater(ErrorCode.INTERNAL_ERROR)
        override fun isLeft(): Boolean = until { !stream.isOpen }
    }

    override fun close() {
        listener.close()
        sockets.forEach(Socket::close)
    }
}

/** Looks again until [condition] holds; false when it does not in time. For what nothing reports. */
fun until(condition: () -> Boolean): Boolean {
    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE)
    while (!condition()) {
        if (System.nanoTime() > end) return false
        pause(5)
    }
    return true
}

fun pause(milliseconds: Long) = java.util.concurrent.locks.LockSupport.parkNanos(milliseconds * 1_000_000)

/** A certificate for `localhost` made for this run by the JDK's own tool, and the client's trust in it. No key is in the repository. */
class TestTls private constructor(folder: Path) {
    val context: SSLContext
    internal val trust: Trust

    init {
        val file = folder.resolve("keys.p12")
        val made = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "test", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=localhost", "-ext", "san=dns:localhost", "-validity", "2", "-storetype", "PKCS12", "-keystore", file.toString(), "-storepass", PASSWORD,
        ).redirectErrorStream(true).start()
        val said = made.inputStream.bufferedReader().readText()
        check(made.waitFor() == 0) { said }
        val keys = KeyStore.getInstance(file.toFile(), PASSWORD.toCharArray())
        Files.delete(file)
        Files.delete(folder)
        val trusted = KeyStore.getInstance("PKCS12").apply { load(null); setCertificateEntry("test", keys.getCertificate("test")) }
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trusted) }.trustManagers.first() as X509TrustManager
        context = SSLContext.getInstance("TLS").apply {
            init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, PASSWORD.toCharArray()) }.keyManagers, null, null)
        }
        trust = Trust(SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }.socketFactory, manager)
    }

    companion object {
        private const val PASSWORD = "of-this-run"
        val shared by lazy { TestTls(Files.createTempDirectory("plain-http")) }
    }
}
