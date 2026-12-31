package com.plainbrowser.core.messagescore

import java.io.ByteArrayOutputStream

/** One event of the live stream, `GET /v1/events` (wire 6). */
sealed class StreamEvent {
    final override fun toString(): String = javaClass.simpleName

    /** The first one, and again when the server has caught up. [generation] is this stream's: a newer one ends it with [Replaced]. */
    class Meta internal constructor(o: JSONObjectReader) : StreamEvent() {
        val head = o.int("head")
        val expiredThrough = o.int("expired_through")
        val retiredPrekeys = RetiredPrekey.list(o)
        val generation = o.int("generation")
    }

    class Row internal constructor(val row: QueueRow) : StreamEvent()

    /** Somebody writes. It is never stored. */
    class Typing internal constructor(o: JSONObjectReader) : StreamEvent() {
        val conversationID = o.id("conversation_id")
        val senderAccount = o.id("sender_account")
        val senderDevice = o.id("sender_device")
        private val packed = Packed(o)

        fun prekey(): ID16 = packed.prekey()
        fun sealed(): SealedEnvelope = packed.sealed()
    }

    /** This account has read on another device. */
    class Read internal constructor(o: JSONObjectReader) : StreamEvent() {
        val conversationID = o.id("conversation_id")
        val seq = o.int("seq")
    }

    /** Another device of the account wrote its settings, its history, its profile. */
    class Settings internal constructor(val revision: ULong) : StreamEvent()
    class History internal constructor(val head: ULong) : StreamEvent()
    class Profile internal constructor(val revision: ULong) : StreamEvent()

    /** A new device of the account shows a code to scan. */
    class Join internal constructor(o: JSONObjectReader) : StreamEvent() {
        val joinID = joinID(o)
        val kind = o.int("kind")
        val expiresInS = o.int("expires_in_s")
    }

    class JoinEnded internal constructor(o: JSONObjectReader) : StreamEvent() {
        val joinID = joinID(o)
        val reason = o.string("reason")
    }

    /** The comment `: hb`, every 25 s in which nothing else came. */
    data object Heartbeat : StreamEvent()

    // The four with which the server ends a stream.
    data object Rollover : StreamEvent()
    class Resync internal constructor(val head: ULong) : StreamEvent()
    class Replaced internal constructor(val generation: ULong) : StreamEvent()
    data object Revoked : StreamEvent()

    /** Of a newer server. */
    class Unknown internal constructor(val name: String) : StreamEvent()

    /** A known one whose data cannot be read. "row" also stands for one that says nothing, and for an event that nobody knows with a place in the queue: the next row would step over it. */
    class Malformed internal constructor(val name: String) : StreamEvent()

    companion object {
        const val ROW = "row"

        private fun joinID(o: JSONObjectReader): ID16 = ID16.of(o.data("join_id")) ?: throw MemberException("join_id")

        internal fun read(name: String, data: ByteArray): StreamEvent {
            fun reader() = JSONObjectReader(StrictJSON.parseWire(data, allowRelevanceScore = true))
            return try {
                when (name) {
                    "meta" -> Meta(reader())
                    ROW -> Row(QueueRow.received(StrictJSON.parseWire(data, allowRelevanceScore = true)))
                    "typing" -> Typing(reader())
                    "read" -> Read(reader())
                    "settings" -> Settings(reader().int("revision"))
                    "history" -> History(reader().int("head"))
                    "profile" -> Profile(reader().int("revision"))
                    "join" -> Join(reader())
                    "join_ended" -> JoinEnded(reader())
                    "rollover" -> { reader(); Rollover }
                    "resync" -> Resync(reader().int("head"))
                    "replaced" -> Replaced(reader().int("generation"))
                    "revoked" -> { reader(); Revoked }
                    else -> Unknown(name)
                }
            } catch (_: MessagesRefusal) {
                Malformed(name)
            }
        }
    }
}

/**
 * Reads `text/event-stream` as it arrives, cut anywhere (`Wire.EventStreamParser` of the iPhone; wire 6 and the format of WHATWG). LF, CRLF and a
 * bare CR end a line. Of the comments only `: hb` counts, and a field that nobody knows is passed over.
 *
 * No line and no data of one event is longer than [MAX_HELD] bytes. A stream that goes over it is not ours: it has [failed], and no more is read.
 */
class EventStreamParser {
    private val line = ByteArrayOutputStream()
    private var name: String? = null
    private val data = ByteArrayOutputStream()
    private var hasData = false
    /** This event says a place in the queue. Only rows do. */
    private var hasPlace = false
    private var afterReturn = false

    var failed = false
        private set

    /** The last `id:`. A stream goes on from the last row that was stored, never from here. */
    var lastEventID: String? = null
        private set

    /** The events that end within [bytes]. */
    fun feed(bytes: ByteArray): List<StreamEvent> {
        val events = ArrayList<StreamEvent>()
        var start = 0
        while (start < bytes.size && !failed) {
            if (afterReturn) {
                afterReturn = false
                if (bytes[start] == LF) { start++; continue }
            }
            var end = start
            while (end < bytes.size && bytes[end] != LF && bytes[end] != CR) end++
            if (line.size() + (end - start) > MAX_HELD) { fail(events); break }
            line.write(bytes, start, end - start)
            if (end == bytes.size) break
            afterReturn = bytes[end] == CR
            val whole = line.toByteArray()
            line.reset()
            take(whole)?.let(events::add)
            if (data.size() > MAX_HELD) fail(events)
            start = end + 1
        }
        return events
    }

    private fun fail(events: MutableList<StreamEvent>) {
        failed = true
        events += StreamEvent.Malformed("stream")
    }

    private fun take(line: ByteArray): StreamEvent? {
        if (line.isEmpty()) return dispatch()
        val colon = line.indexOf(COLON).let { if (it < 0) line.size else it }
        var from = minOf(colon + 1, line.size)
        if (from < line.size && line[from] == SPACE) from++
        val value = line.copyOfRange(from, line.size)
        if (colon == 0) return if (value.contentEquals(HEARTBEAT)) StreamEvent.Heartbeat else null
        when (String(line, 0, colon, Charsets.UTF_8)) {
            "event" -> name = String(value, Charsets.UTF_8)
            "data" -> {
                if (hasData) data.write(LF.toInt())
                data.write(value)
                hasData = true
            }
            "id" -> if (value.none { it == 0.toByte() }) {
                lastEventID = String(value, Charsets.UTF_8)
                hasPlace = value.isNotEmpty()
            }
        }
        return null
    }

    private fun dispatch(): StreamEvent? {
        val read = if (hasData) StreamEvent.read(name ?: "message", data.toByteArray()) else null
        val isUnknown = read == null || read is StreamEvent.Unknown
        val isLost = isUnknown && (name == StreamEvent.ROW || hasPlace && (name != null || hasData))
        val event = if (isLost) StreamEvent.Malformed(StreamEvent.ROW) else read
        name = null
        data.reset()
        hasData = false
        hasPlace = false
        return event
    }

    override fun toString() = "EventStreamParser"

    companion object {
        const val MAX_HELD = 1 shl 20
        private const val LF = '\n'.code.toByte()
        private const val CR = '\r'.code.toByte()
        private const val COLON = ':'.code.toByte()
        private const val SPACE = ' '.code.toByte()
        private val HEARTBEAT = "hb".toByteArray()
    }
}
