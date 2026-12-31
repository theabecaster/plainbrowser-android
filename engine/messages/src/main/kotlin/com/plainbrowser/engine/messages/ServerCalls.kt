package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.messagescore.JSONObjectReader
import com.plainbrowser.core.messagescore.MessagesRefusal
import com.plainbrowser.core.messagescore.StrictJSON

/** A line for the log of a failure: a kind, a status, and the first word of a route. Never more (docs/plan/05, MS-039). */
fun interface MessagesLog { fun write(line: String) }

/**
 * Whether the server still takes this version of Plain. One for the process, and for all that asks in it: after the first `upgrade_required` nothing is
 * sent any more, whoever is signed in.
 */
class ThisVersion {
    @Volatile var isTooOld = false
        internal set

    override fun toString() = "ThisVersion"
}

/** One question and its answer. It sends once: whether it is asked again, and with what, is for whoever asks to decide ([Operations]). */
internal class ServerCalls(private val api: PlainApi, private val log: MessagesLog, private val version: ThisVersion) : AutoCloseable {
    /** An answer of 200 to 299, of [limit] bytes at most. Everything else throws a [ServerError]. */
    suspend fun send(call: ApiCall, limit: Int = SMALL): ApiAnswer {
        open()
        val answer = try {
            api.send(call, limit)
        } catch (failure: HttpFailure) {
            throw told(call, failure)
        }
        if (answer.status !in 200..299) throw refused(call, answer)
        return answer
    }

    /** The stream's own failures, a cut above all, come out as [HttpFailure]: they are its daily life and no error. */
    suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T {
        open()
        return api.stream(call, use)
    }

    /** What the server said no to, before a stream began. A refusal that breaks off still has its status. */
    suspend fun refusal(call: ApiCall, stream: ApiStream): ServerError.Refused {
        val body = try { stream.rest() } catch (_: HttpFailure) { ByteArray(0) }
        return refused(call, ApiAnswer(stream.head, body))
    }

    /** The one door to the server. */
    private fun open() { if (version.isTooOld) throw ServerError.tooOld() }

    private fun refused(call: ApiCall, answer: ApiAnswer): ServerError.Refused = ServerError.of(answer).also {
        if (it.code == ServerError.UPGRADE_REQUIRED) version.isTooOld = true
        log.write("$call refused ${it.status}")
    }

    fun note(call: ApiCall, failure: HttpFailure) = log.write("$call ${failure.kind}")

    private fun told(call: ApiCall, failure: HttpFailure): ServerError {
        note(call, failure)
        return when (failure.kind) {
            // A mistake of ours: nothing was sent, and the next try would be the same.
            HttpFailure.Kind.REFUSED -> ServerError.Refused(0, "encode", null, null, ByteArray(0))
            HttpFailure.Kind.TOO_LONG -> ServerError.Unreadable()
            else -> ServerError.NoAnswer()
        }
    }

    override fun close() = api.close()

    companion object {
        /** What an answer without a list in it may hold. Whoever reads pages says how large they are. */
        const val SMALL = 1 shl 20
    }
}

/** The object in an answer, read by the rules of the wire (wire 3). */
fun ApiAnswer.json(): JSONObjectReader = try {
    JSONObjectReader(StrictJSON.parseWire(body))
} catch (_: MessagesRefusal) {
    throw ServerError.Unreadable()
}

/** Reads a member, or all of them, of an answer: one that is missing or wrong is [ServerError.Unreadable], as a text that is no JSON is. */
inline fun <T> ApiAnswer.read(use: (JSONObjectReader) -> T): T = try {
    use(json())
} catch (_: MessagesRefusal) {
    throw ServerError.Unreadable()
}
