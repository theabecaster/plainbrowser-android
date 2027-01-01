package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.JsonText
import com.plainbrowser.core.http.LoopbackServer
import com.plainbrowser.core.http.PlainServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** One request as a test's server got it. */
internal class Asked(val method: String, val target: String, val headers: Map<String, String>, val body: ByteArray) {
    val path = target.substringBefore('?')
    val query = target.substringAfter('?', "")
    val token get() = headers["authorization"]?.removePrefix("Bearer ")
    fun query(name: String) = query.split('&').firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
}

/** Breaks the connection when so many bytes have gone over it, in either direction, and once. Accepting it is the first. */
internal class Fuse(private val at: Int) {
    private val spent = AtomicInteger()
    val isBlown = AtomicBoolean()
    val count get() = spent.get()

    /** False: the connection ends before this byte. */
    fun allows(): Boolean = spent.incrementAndGet() != at || isBlown.getAndSet(true)
}

private class Blown : IOException("the fuse")

/** Closes it when nothing travels any more. Without this the system would keep its port for half a minute, and a walk needs more ports than there are. */
private fun Socket.forget() {
    try { setSoLinger(true, 0) } catch (_: IOException) { }
    close()
}

/** How one answer goes out. */
internal class Reply(private val socket: Socket, private val fuse: Fuse?) {
    private val out = socket.getOutputStream()

    fun write(bytes: ByteArray) {
        val fuse = fuse ?: return out.write(bytes).also { out.flush() }
        for (byte in bytes) {
            if (!fuse.allows()) throw Blown()
            out.write(byte.toInt())
        }
        out.flush()
    }

    fun raw(text: String) = write(text.toByteArray())

    fun say(status: Int, body: String, vararg headers: Pair<String, String>) =
        raw("HTTP/1.1 $status S\r\n${headers.joinToString("") { "${it.first}: ${it.second}\r\n" }}Content-Length: ${body.toByteArray().size}\r\n\r\n$body")

    fun begin() = raw("HTTP/1.1 200 S\r\nTransfer-Encoding: chunked\r\n\r\n")
    fun piece(text: String) = raw("${text.toByteArray().size.toString(16)}\r\n$text\r\n")
    fun end() = raw("0\r\n\r\n")

    /** The connection breaks here. */
    fun cut() = socket.close()

    /** Until the client lets go. */
    fun hold() {
        val left = ByteArray(64)
        try { do { val more = socket.getInputStream().read(left) } while (more >= 0) } catch (_: IOException) { }
        socket.forget()
    }
}

/** An HTTP server on this machine's loopback, with nothing in it but what [answer] does. The only one that these tests can reach. */
internal class Loopback(var fuse: Fuse? = null, private val answer: Reply.(Asked) -> Unit) : AutoCloseable {
    private val listener = ServerSocket(0, 200, InetAddress.getByName("127.0.0.1"))
    private val sockets = CopyOnWriteArrayList<Socket>()
    val asked = CopyOnWriteArrayList<Asked>()
    /** Something in [answer] that the test did not think of. */
    val faults = CopyOnWriteArrayList<Throwable>()
    val address = "http://127.0.0.1:${listener.localPort}"
    val server: PlainServer = LoopbackServer.of(address)
    val connections get() = sockets.size
    val open get() = sockets.count { !it.isClosed }

    init {
        daemon {
            while (true) {
                val socket = listener.accept()
                sockets += socket
                daemon { socket.use { if (fuse?.allows() != false) serve(it) } }
            }
        }
    }

    private fun daemon(work: () -> Unit) = thread(isDaemon = true, name = "Loopback") {
        try { work() } catch (_: IOException) { } catch (fault: Throwable) { faults += fault }
    }

    private fun serve(socket: Socket) {
        val input = socket.getInputStream().buffered()
        fun byte(): Int = input.read().also { if (it >= 0 && fuse?.allows() == false) throw Blown() }
        fun line(): String? {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val byte = byte()
                if (byte < 0) return null
                if (byte == '\n'.code) return bytes.toString().removeSuffix("\r")
                bytes.write(byte)
            }
        }
        while (!socket.isClosed) {
            val (method, target) = (line() ?: return socket.forget()).split(' ')
            val headers = generateSequence { line()?.takeIf(String::isNotEmpty) }.associate { it.substringBefore(": ").lowercase() to it.substringAfter(": ") }
            val body = ByteArray(headers["content-length"]?.toInt() ?: 0) { byte().toByte() }
            val one = Asked(method, target, headers, body).also(asked::add)
            Reply(socket, fuse).answer(one)
        }
    }

    override fun close() {
        listener.close()
        sockets.forEach { it.forget() }
    }
}

/** An object of a recorded file (`contract/`). */
@Suppress("UNCHECKED_CAST")
internal class Recorded(private val members: Map<String, Any?>) {
    fun text(name: String) = members.getValue(name) as String
    fun textOrNull(name: String) = members.getValue(name) as String?
    fun on(name: String) = members.getValue(name) as Boolean
    fun number(name: String) = members.getValue(name).toString().toLong()
    fun numberOrNull(name: String) = members.getValue(name)?.toString()?.toLong()
    fun texts(name: String) = members.getValue(name) as List<String>
    fun textsByName(name: String) = members.getValue(name) as Map<String, String>
    fun lists(name: String) = members.getValue(name) as List<List<String?>>
    fun has(name: String) = name in members
    fun row(name: String) = Recorded(members.getValue(name) as Map<String, Any?>)
    fun rows(name: String) = (members.getValue(name) as List<Map<String, Any?>>).map(::Recorded).also { check(it.isNotEmpty()) { "$name is empty" } }
    fun some(name: String) = (members.getValue(name) as List<Map<String, Any?>>).map(::Recorded)
    /** The iPhone writes its numbers of seconds bit by bit. */
    fun seconds(name: String): Double = java.lang.Double.longBitsToDouble(java.lang.Long.parseUnsignedLong(row(name).text("bits"), 16))
    fun secondsOrNull(name: String): Double? = if (members.getValue(name) == null) null else seconds(name)

    companion object {
        fun file(name: String) = of(System.getenv("CONTRACT_FILES") ?: "../../contract", name)

        /** Of an earlier pin (`parity/held/held.tsv`): our code follows the newer one in a step of its own. */
        fun held(name: String) = of("../../parity/held", name)

        private fun of(folder: String, name: String) = Recorded(JsonText(File(folder, name).readText()).read() as Map<String, Any?>)
    }
}
