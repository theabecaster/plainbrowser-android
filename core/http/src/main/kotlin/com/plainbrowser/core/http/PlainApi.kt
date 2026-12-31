package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesAnswerMaxBytes
import kotlin.time.Duration

/**
 * One request to Plain's server (05, MS-039). [path] begins with `/v1/` and may have a query. [token] is the session's, for a route that needs one.
 * [body] is JSON, ready to send. [idleLimit]: a shorter wait than the client's own, where someone watches the request.
 */
class ApiCall(
    val method: String, val path: String, val token: String? = null, val body: ByteArray? = null, val idempotencyKey: String? = null,
    val idleLimit: Duration? = null, internal val more: List<Pair<String, String>> = emptyList(),
) {
    /** The route's first word: no token, no body, and nothing of whom or what it asks for. */
    override fun toString() = "ApiCall($method ${path.split('/', '?', '#').take(3).joinToString("/")})"

    companion object {
        /**
         * The event stream after [cursor], the queue number that is stored (05, MS-053): in the query and as `Last-Event-ID`, always both.
         * [caps]: what this device takes beside the ordinary events (`Plain-Caps`), or null.
         */
        fun events(cursor: Long, token: String, caps: String? = null) = ApiCall(
            "GET", "/v1/events?after=$cursor", token,
            more = listOfNotNull("Accept" to "text/event-stream", "Last-Event-ID" to "$cursor", caps?.let { "Plain-Caps" to it }),
        )
    }
}

/** The beginning of an answer. Any status is an answer, a refusal too. */
class AnswerHead(val status: Int, private val find: (String) -> String?) {
    /** The header's last value, whatever the size of its letters. */
    fun header(name: String): String? = find(name)

    override fun toString() = "AnswerHead($status)"
}

class ApiAnswer(val head: AnswerHead, val body: ByteArray) {
    val status get() = head.status

    override fun toString() = "ApiAnswer($status, ${body.size} bytes)"
}

/** An answer that is read while it arrives. One reader at a time. */
interface ApiStream {
    val head: AnswerHead

    /**
     * The next line, as soon as it is there: with one line feed at its end, whichever end the server wrote. Null after the last one, when the server
     * ended the answer in order; a last line without an end comes without one. A connection that breaks throws, so the two are never the same.
     */
    suspend fun line(): ByteArray?

    /** All of an answer that is no stream (a refusal's JSON), byte by byte as it came. */
    suspend fun rest(): ByteArray
}

/**
 * Plain's server. Calls fail with [HttpFailure] when no usable answer came; every status is an answer. Nothing is tried a second time here: that is
 * the engine's to decide. Call it off the main thread. A caller that is cancelled frees the connection at once, and
 * gets the answer all the same if the whole of it was here already.
 *
 * It lives as long as one account is signed in. After [close] its calls end with [HttpFailure.Kind.CLOSED], new ones too, and its connections are gone.
 */
interface PlainApi : AutoCloseable {
    /** One request and its whole answer, of [limit] bytes at most. */
    suspend fun send(call: ApiCall, limit: Int = FixedChoices.messagesAnswerMaxBytes): ApiAnswer

    /** One request whose answer [use] reads line by line. The connection ends with [use]. */
    suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T

    companion object {
        /** No line of the event stream is longer, and no refusal of it (`Wire.EventStreamParser.maxBufferedBytes` on the iPhone). */
        const val LONGEST_LINE = 1 shl 20
    }
}
