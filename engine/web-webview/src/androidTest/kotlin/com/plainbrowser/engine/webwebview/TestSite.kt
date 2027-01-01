package com.plainbrowser.engine.webwebview

import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * A site on this device that counts what it is asked for. Its pages may be kept for an hour.
 *
 * @param onward where a path sends on to, and with which status
 * @param answersLate the path whose answer takes as long as one of a busy server, or [lateness] in milliseconds
 * @param certificate of a secure site, for its first connection (0) and each later one: `page`, `stranger` or `expired` (PageTestCertificate.kt), or `none`: no handshake. It may wait
 * @param asksWhoYouAre whether a secure site wants a certificate of the person too: true, it must be there; null, it may be left out
 * @param at its port, for a site that has to be the same one in the next process; 0: any that is free
 * @param answer the whole answer to a path, where it is no page: null for one
 */
internal class TestSite(private val isSecure: Boolean = false, isOnTheNetwork: Boolean = false, private val answersLate: String? = null, private val lateness: Long = 400, private val onward: (path: String) -> Pair<Int, String>? = { null }, private val certificate: (connection: Int) -> String = { "page" }, private val asksWhoYouAre: Boolean? = false, at: Int = 0, private val answer: (path: String) -> String? = { null }, private val pages: (path: String) -> String?) : AutoCloseable {
    private val socket = ServerSocket(at, 50, if (isOnTheNetwork) null else InetAddress.getByName("127.0.0.1"))
    private val asked = ConcurrentHashMap<String, AtomicInteger>()
    val port get() = socket.localPort

    private val wishes = ConcurrentHashMap<String, String>()

    /** The `Cache-Control` of the last request: `no-cache` when nothing on the way may answer from what it kept, `max-age=0` when it has only to be compared. */
    fun lastWish(path: String) = wishes[path].orEmpty()

    private val heads = ConcurrentHashMap<String, Map<String, String>>()

    /** What the last request for it said in this header. */
    fun header(path: String, name: String) = heads[path]?.get(name.lowercase()).orEmpty()

    private val all = ConcurrentHashMap<String, String>()

    /** The last request for it: its method, its cookies and what a form sent, as they came. */
    fun last(path: String) = all[path].orEmpty()

    fun count(path: String) = asked[path]?.get() ?: 0

    private val method = ThreadLocal<String>()

    /** For [pages]: how the page is asked for that it makes now. */
    val isForm get() = method.get() == "POST"

    init {
        thread {
            var number = 0
            while (!socket.isClosed) {
                val connection = try { socket.accept() } catch (_: IOException) { break }
                val mine = number++
                thread { try { connection.use { serve(if (isSecure) secured(it, certificate(mine)) ?: return@use else it) } } catch (_: IOException) { /* it went away, or did not trust the certificate */ } }
            }
        }
    }

    private fun thread(work: () -> Unit) = Thread(work, "TestSite").apply { isDaemon = true }.start()

    private fun secured(connection: Socket, name: String): Socket? {
        if (name == "none") return null.also { connection.getOutputStream().run { write("Not here.".toByteArray()); flush() } }
        return (contexts.getOrPut(name) { secure(name) }.socketFactory.createSocket(connection, null, connection.port, true) as SSLSocket).apply {
            useClientMode = false
            when (asksWhoYouAre) {
                true -> needClientAuth = true
                null -> wantClientAuth = true
                false -> Unit
            }
        }
    }

    private fun serve(connection: Socket) {
        val lines = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val asks = lines.readLine()?.split(' ') ?: return
        val path = asks.getOrNull(1) ?: return
        var cookies = ""
        var length = 0
        var wish = ""
        val said = HashMap<String, String>()
        while (true) {
            val line = lines.readLine()
            if (line.isNullOrEmpty()) break
            val value = line.substringAfter(':').trim()
            said[line.substringBefore(':').lowercase()] = value
            if (line.startsWith("Content-Length:", ignoreCase = true)) length = value.toInt()
            if (line.startsWith("Cache-Control:", ignoreCase = true)) wish = value
            if (line.startsWith("Cookie:", ignoreCase = true)) cookies = value
        }
        val sent = String(CharArray(length) { lines.read().toChar() })
        all[path] = "${asks[0]} [$cookies] [$sent]"
        wishes[path] = wish
        method.set(asks[0])
        heads[path] = said
        if (path.startsWith(HOLD)) {
            holding.incrementAndGet()
            gate.acquire()
        }
        // Not a wait for something: this is the slow server itself.
        if (path == answersLate) Thread.sleep(lateness)
        asked.getOrPut(path) { AtomicInteger() }.incrementAndGet()
        onward(path)?.let { (status, address) ->
            connection.getOutputStream().apply { write("HTTP/1.1 $status On\r\nLocation: $address\r\nContent-Length: 0\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray()) }.flush()
            return
        }
        answer(path)?.let { return connection.getOutputStream().run { write(it.toByteArray()); flush() } }
        val page = pages(path)
        val (type, body) = when {
            path.endsWith(".svg") -> "image/svg+xml" to "<svg xmlns='http://www.w3.org/2000/svg' width='9' height='9'/>"
            path.endsWith(".js") -> "text/javascript" to "document.title += '!'"
            else -> "text/html; charset=utf-8" to page.orEmpty()
        }
        val status = if (page == null && type.startsWith("text/html")) "404 Not Found" else "200 OK"
        val head = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.toByteArray().size + if (path == breaksOff) 9 else 0}\r\nCache-Control: ${if (isStored) "max-age=3600" else "no-store"}\r\nConnection: close\r\n\r\n"
        connection.getOutputStream().apply {
            write(head.toByteArray())
            if (path == holdsBodyOf) {
                flush()
                bodies.acquire()
            }
            write(body.toByteArray())
        }.flush()
        if (path == breaksOff) bodies.acquire()
    }

    override fun close() = socket.close()

    /** False: the engine asks for a page each time. */
    @Volatile var isStored = true

    /** The answer of this path begins and has no body until [letBodyGo]: the engine is on the page, and there is no document yet. */
    @Volatile var holdsBodyOf: String? = null

    /** The page of this path has all its words and is not whole: at [letBodyGo] the connection ends. */
    @Volatile var breaksOff: String? = null
    private val bodies = Semaphore(0)
    fun letBodyGo() = bodies.release()

    private val holding = AtomicInteger()
    private val gate = Semaphore(0)

    /** How many pages have been held so far by [holdScript]: each has its thread in that script until [letGo]. */
    val held get() = holding.get()

    /** The page asks for this and does nothing else until it is answered: no length of time says that a page is busy. */
    fun holdScript() = "{ const hold = new XMLHttpRequest(); hold.open('GET', '$HOLD' + Math.random(), false); hold.send(); }"
    fun letGo() = gate.release()

    companion object {
        /** What begins with it is answered once the test lets it go. */
        const val HOLD = "/hold"
        private val contexts = ConcurrentHashMap<String, SSLContext>()

        /** The build made it (PageTestCertificate.kt), and it names `localhost` alone. */
        private fun secure(name: String): SSLContext {
            val word = "page-tests".toCharArray()
            val store = KeyStore.getInstance("PKCS12")
            InstrumentationRegistry.getInstrumentation().context.assets.open("page-tests.p12").use { store.load(it, word) }
            for (other in store.aliases().toList()) if (other != name) store.deleteEntry(other)
            val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, word) }
            return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
        }
    }
}
