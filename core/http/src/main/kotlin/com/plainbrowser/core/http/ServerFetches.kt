package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.aiReportSendTimeout
import com.plainbrowser.core.browsercore.commentsReadTimeout
import com.plainbrowser.core.browsercore.messagesAnswerMaxBytes
import com.plainbrowser.core.browsercore.messagesDownloadProgressMaxSilence
import com.plainbrowser.core.browsercore.messagesDownloadProgressMinDelta
import com.plainbrowser.core.browsercore.messagesDownloadProgressMinInterval
import com.plainbrowser.core.browsercore.messagesRequestTimeout
import com.plainbrowser.core.browsercore.messagesTransferTimeout
import com.plainbrowser.core.http.HttpFailure.Kind
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/** A file that is open to be sent, and how long it is. */
internal class UploadSource(val input: InputStream, val length: Long) {
    companion object {
        fun of(file: File) = FileInputStream(file).let { UploadSource(it, it.channel.size()) }
    }
}

/** `URLSessionTransport.upload` and `download`. */
internal class TransferFetches(
    server: PlainServer, limits: Limits = LIMITS, trust: Trust? = null, private val open: (File) -> UploadSource = UploadSource::of,
    /** Returns when an upload's progress is to be told again. */
    private val tick: suspend () -> Unit = { delay(FixedChoices.messagesDownloadProgressMaxSilence) },
) : PlainTransfer {
    private val client = PlainClient(ClientRules.TRANSFER, server, limits, trust)

    private fun url(address: String): HttpUrl = address.toHttpUrlOrNull() ?: client.refuse(null)

    override suspend fun upload(address: String, method: String, headers: List<Pair<String, String>>, file: File, progress: (Double) -> Unit): AnswerHead {
        MainThreadGuard.check()
        val url = url(address)
        if (method !in CARRY_A_FILE) client.refuse(url)
        val source = open(file)
        return source.input.use { input ->
            val body = FileBody(input, source.length)
            coroutineScope {
                // This scope ends when the callback has returned, so no progress comes later.
                val teller = launch(Dispatchers.Default) { while (body.length > 0) { tick(); progress(body.sent.toDouble() / body.length) } }
                try {
                    // Closing reads a short answer to its end, and the next file goes over the same connection.
                    client.ask(Outgoing(method, url, headers, content = body, writer = body.turn)) { answer -> answer.head().also { answer.close() } }
                } catch (error: HttpFailure) {
                    throw error.orOwn(body.trouble)
                } finally {
                    teller.cancel()
                }
            }
        }
    }

    override suspend fun download(address: String, limit: Int, file: File, progress: (Double) -> Unit): AnswerHead {
        MainThreadGuard.check()
        require(limit >= 0) { "a limit is no negative number" }
        var whole = false
        try {
            val head = client.ask(Outgoing("GET", url(address), AS_IT_IS, limit = limit)) { answer ->
                if (answer.code == 200) answer.write(limit, file, progress)
                answer.head()
            }
            whole = head.status == 200
            return head
        } finally {
            // The reader is over by now, also after a cancel, so nothing writes the file anew.
            if (!whole) file.delete()
        }
    }

    /** Nothing unpacks the object, so the limit on the wire is the file's. */
    private fun Response.write(limit: Int, file: File, progress: (Double) -> Unit) {
        val named = body.contentLength()
        val steps = Steps(if (named > 0) named else limit.toLong(), progress)
        val input = body.byteStream()
        FileOutputStream(file).use { out ->
            val piece = ByteArray(PIECE)
            var written = 0L
            while (true) {
                val count = input.read(piece)
                if (count < 0) break
                out.write(piece, 0, count)
                written += count
                steps.at(written)
            }
            out.fd.sync()
        }
        steps.end()
    }

    override fun close() = client.close()

    companion object {
        /** 20 s without a byte, an hour in all, as on the iPhone. */
        val LIMITS = Limits(FixedChoices.messagesRequestTimeout, FixedChoices.messagesTransferTimeout)
        private const val PIECE = 64 shl 10
        /** What is sealed cannot be packed. The address's signature names the host alone, so the store takes this header. */
        private val AS_IT_IS = listOf("Accept-Encoding" to "identity")
        private val CARRY_A_FILE = setOf("PUT", "POST")
        private fun Response.head() = AnswerHead(code, headers::get)
    }

    /** A file that goes out once, with the length it had when it was opened. */
    private class FileBody(private val input: InputStream, val length: Long) : RequestBody() {
        val turn = Turn()
        @Volatile var sent = 0L
            private set
        /** Why the file could not be read. The library would tell of a broken connection. */
        @Volatile var trouble: IOException? = null
            private set

        override fun contentType() = null
        override fun contentLength() = length
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            if (!turn.begin()) throw IOException("nobody waits any more")
            try { write(sink) } finally { turn.end() }
        }

        private fun write(sink: BufferedSink) {
            val piece = ByteArray(PIECE)
            while (sent < length) {
                val count = try {
                    input.read(piece, 0, minOf(piece.size.toLong(), length - sent).toInt()).also { if (it < 0) throw EOFException("the file became shorter") }
                } catch (error: IOException) {
                    trouble = error
                    throw error
                }
                sink.write(piece, 0, count)
                sent += count
            }
        }
    }

    /**
     * A download's progress: tells of the first step, the last one, and those between that are worth it: 1 % more after an eighth of a second, or anything after a quarter.
     * The numbers are the iPhone's (`BoundedWriter`).
     */
    private class Steps(private val whole: Long, private val hear: (Double) -> Unit) {
        private var last = -1.0
        private var told = TimeSource.Monotonic.markNow()

        fun at(bytes: Long) {
            val now = minOf(1.0, bytes.toDouble() / whole)
            if (now <= last) return
            val since = told.elapsedNow()
            val worth = since >= FixedChoices.messagesDownloadProgressMinInterval && now - last >= FixedChoices.messagesDownloadProgressMinDelta || since >= FixedChoices.messagesDownloadProgressMaxSilence
            if (last < 0 || now >= 1 || worth) tell(now)
        }

        fun end() { if (last < 1) tell(1.0) }

        private fun tell(now: Double) {
            last = now
            told = TimeSource.Monotonic.markNow()
            hear(now)
        }
    }
}

/** A `POST` of JSON to Plain's own server, with the client's name and without an account. */
private fun PlainClient.asks(server: PlainServer, path: String, name: ClientName, body: ByteArray, limit: Int? = null) = Outgoing(
    "POST", (server.origin.text() + path).toHttpUrlOrNull() ?: refuse(null), listOf("Plain-Client" to name.toString(), "Content-Type" to "application/json"), body, limit,
)

/** `CommentsClient`'s reads. */
internal class CommentsFetches(private val server: PlainServer, private val name: ClientName, limits: Limits = LIMITS, trust: Trust? = null) : CommentsReads {
    private val client = PlainClient(ClientRules.COMMENTS_READ, server, limits, trust)

    override suspend fun read(route: CommentsRoute, body: ByteArray): ApiAnswer {
        val limit = FixedChoices.messagesAnswerMaxBytes
        return client.ask(client.asks(server, route.path, name, body, limit)) { ApiAnswer(AnswerHead(it.code, it.headers::get), it.wholeBody(limit)) }
    }

    override fun close() = client.close()

    companion object { val LIMITS = Limits(FixedChoices.commentsReadTimeout, FixedChoices.commentsReadTimeout * 3) }
}

/** `AIReportClient`. */
internal class ReportFetches(private val server: PlainServer, private val name: ClientName, limits: Limits = LIMITS, trust: Trust? = null) : Reports {
    private val client = PlainClient(ClientRules.REPORTS, server, limits, trust)

    override suspend fun send(body: ByteArray): Int = client.ask(client.asks(server, "/v1/ai-reports", name, body)) { it.code }

    override fun close() = client.close()

    companion object { val LIMITS = Limits(FixedChoices.aiReportSendTimeout, FixedChoices.aiReportSendTimeout * 3) }
}
