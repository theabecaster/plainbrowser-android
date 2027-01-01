package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** `stream.json`, the rows of `wire-more.json` and the server's own `events.sse`. */
class EventStreamTests {
    // What was read, written again by hand: nothing here asks the code under test for its JSON.
    private fun text(value: Any?): String = when (value) {
        null -> "null"
        is ULong, is Boolean -> "$value"
        is ID16 -> "\"${value.uuidString}\""
        is ByteArray -> "\"${Base64URL.encode(value)}\""
        is String -> "\"$value\""
        is List<*> -> value.joinToString(",", "[", "]", transform = ::text)
        is Map<*, *> -> value.entries.sortedBy { it.key as String }.joinToString(",", "{", "}") { "\"${it.key}\":${text(it.value)}" }
        else -> error("$value")
    }
    private fun known(vararg members: Pair<String, Any?>) = members.filter { it.second != null }.toMap()

    private fun sealed(prekey: ID16?, sealed: SealedEnvelope?) = mapOf("prekey_id" to prekey?.bytes, "enc" to sealed?.enc?.raw, "ct" to sealed?.ct)

    private fun json(row: QueueRow): String = text(mapOf("q" to row.q, "kind" to row.kind) + when (row) {
        is QueueRow.Envelope -> row.fields.let {
            mapOf("seq" to it.seq, "at" to row.at, "conversation_id" to it.conversationID, "sender_account" to it.senderAccount, "sender_device" to it.senderDevice,
                "client_id" to it.clientID, "class" to it.envelopeClass.wireName, "notify" to it.notify.wireName, "retract_seq" to it.retractSeq) + sealed(row.prekey(), row.sealed())
        }
        is QueueRow.Commit -> mapOf("seq" to row.seq, "at" to row.at, "conversation_id" to row.conversationID, "commit" to row.signed().c, "sig" to row.signed().sig)
        is QueueRow.DeviceList -> mapOf("at" to row.at, "account_id" to row.accountID, "list" to mapOf("dl" to row.signed().dl, "sig" to row.signed().sig))
        is QueueRow.AccountDeleted -> mapOf("at" to row.at, "account_id" to row.accountID)
        is QueueRow.State -> mapOf("at" to row.at, "conversation_id" to row.conversationID, "state" to row.state.wireName, "generation" to row.generation, "muted_until" to row.mutedUntil)
        is QueueRow.RequestAccepted -> mapOf("at" to row.at, "conversation_id" to row.conversationID, "account_id" to row.accountID) + known("proof" to when (val p = row.proof) {
            null -> null
            is SignedAccept -> mapOf("ap" to p.ap, "sig" to p.sig)
            AcceptProof.Unreadable -> emptyMap<String, Any?>()
        })
        is QueueRow.Block -> mapOf("at" to row.at, "account_id" to row.accountID, "blocked" to row.blocked)
        is QueueRow.Void -> mapOf("at" to row.at)
        is QueueRow.Unknown, is QueueRow.Unreadable -> emptyMap()
    })

    private fun retired(all: List<RetiredPrekey>) = all.map { mapOf("prekey_id" to it.prekey().bytes, "watermark" to it.watermark) }

    private fun check(event: StreamEvent, case: Row) {
        fun wrote(vararg members: Pair<String, Any?>) = assertEquals(case.text("json"), text(mapOf(*members)))
        val name = when (event) {
            is StreamEvent.Meta -> "meta".also { wrote("head" to event.head, "expired_through" to event.expiredThrough, "generation" to event.generation, "retired_prekeys" to retired(event.retiredPrekeys)) }
            is StreamEvent.Row -> "row".also {
                assertEquals(case.text("kind"), event.row.kind)
                assertEquals(case.number("q"), event.row.q)
                assertEquals(case.text("json"), json(event.row))
            }
            // The recorded one has a key where an id of 16 bytes belongs: iOS reads the event and refuses it when it is opened.
            is StreamEvent.Typing -> "typing".also {
                val written = Row.of(case.text("json"), "typing")
                assertEquals(written.text("conversation_id"), event.conversationID.uuidString)
                assertEquals(written.text("sender_account"), event.senderAccount.uuidString)
                assertEquals(written.text("sender_device"), event.senderDevice.uuidString)
                assertEquals(written.text("enc"), Base64URL.encode(event.sealed().enc.raw))
                assertEquals(written.text("ct"), Base64URL.encode(event.sealed().ct))
                assertEquals(32, Base64URL.decode(written.text("prekey_id"))?.size)
                refuses(CanonicalError.BadLength) { event.prekey() }
                written.done()
            }
            is StreamEvent.Read -> "read".also { wrote("conversation_id" to event.conversationID, "seq" to event.seq) }
            is StreamEvent.Settings -> "settings".also { assertEquals(case.number("revision"), event.revision) }
            is StreamEvent.History -> "history".also { assertEquals(case.number("head"), event.head) }
            is StreamEvent.Profile -> "profile".also { assertEquals(case.number("revision"), event.revision) }
            is StreamEvent.Join -> "join".also {
                assertEquals(case.text("join_id"), event.joinID.hex)
                assertEquals(case.number("kind"), event.kind)
                assertEquals(case.number("expires_in_s"), event.expiresInS)
            }
            is StreamEvent.JoinEnded -> "join_ended".also {
                assertEquals(case.text("join_id"), event.joinID.hex)
                assertEquals(case.text("reason"), event.reason)
            }
            StreamEvent.Heartbeat -> "heartbeat"
            StreamEvent.Rollover -> "rollover"
            is StreamEvent.Resync -> "resync".also { assertEquals(case.number("head"), event.head) }
            is StreamEvent.Replaced -> "replaced".also { assertEquals(case.number("generation"), event.generation) }
            StreamEvent.Revoked -> "revoked"
            is StreamEvent.Unknown -> "unknown".also { assertEquals(case.text("name"), event.name) }
            is StreamEvent.Malformed -> "malformed".also { assertEquals(case.text("name"), event.name) }
        }
        assertEquals(case.text("event"), name)
        case.done()
    }

    private fun bytes(feed: Row): ByteArray = feed.rows("bytes").joinToString("") { part -> part.text("text").repeat(part.int("times")).also { part.done() } }.toByteArray()

    @Test fun theStreamIsReadAsTheIPhoneReadsIt() = vectors("stream.json") { file ->
        assertEquals(file.int("max_buffered_bytes"), EventStreamParser.MAX_HELD)
        file.each("cases") { case ->
            val parser = EventStreamParser()
            val name = case.text("name")
            for (feed in case.rows("feeds")) {
                val events = parser.feed(bytes(feed))
                val expected = feed.rows("events")
                assertEquals(expected.size, events.size, name)
                events.zip(expected).forEach { (event, row) -> check(event, row) }
                assertEquals(feed.textOrNull("last_id"), parser.lastEventID, name)
                assertEquals(feed.on("failed"), parser.failed, name)
                feed.done()
            }
        }
    }

    /**
     * Only a row has an id, and it is its place in the queue (docs/messages-api.md 6, "Event stream"). So an event with an id that nobody knows is a row that
     * cannot be read, and so is one that is called so and says nothing: whoever passes it steps over a place. What `stream.json` has of ids stays as it is there.
     */
    @Test fun noRowVanishes() {
        fun read(text: String) = EventStreamParser().feed(text.toByteArray()).map { if (it is StreamEvent.Malformed) "bad ${it.name}" else it.toString() }
        val row = """{"kind":"void","q":41,"at":5}"""
        assertEquals(listOf("Row"), read("event: row\nid: 41\ndata: $row\n\n"))
        assertEquals(listOf("Row"), read("event: row\ndata: $row\n\n"), "its place is in what it says too")
        for (lost in listOf(
            "event: row\nid: 41\n\n", "event: row\n\n", "event: typing\nid: 41\n\n", "event: row\nid: 41\ndata\n\n", "event: Row\nid: 41\ndata: $row\n\n", "event:  row\nid: 41\ndata: $row\n\n",
            "id: 41\ndata: $row\n\n", "event: rows\nid: 41\ndata: $row\n\n",
        )) assertEquals(listOf("bad row"), read(lost), lost)
        assertEquals(listOf("bad row", "Row"), read("event: row\nid: 41\n\nevent: row\ndata: $row\n\n"), "each for itself")
        assertEquals(emptyList<String>(), read("event: later\n\n\n\nevent: later\nid: \n\nevent: row\nid: 41\ndata: $row\n"), "what has no place, and what has not ended yet")
        assertEquals(listOf("Unknown"), read("event: later\ndata: {}\n\n"))
        assertEquals(listOf("Revoked"), read("event: revoked\nid: 41\ndata: {}\n\n"), "a known one is no row, whatever its id")
        assertEquals(listOf("bad row", "Unknown"), read("event: later\nid: 41\ndata: {}\n\nevent: later\ndata: {}\n\n"))
    }

    /** The page that the server, the iPhone and Android share. A row without its place, or a member that is missing, and it is none. */
    @Test fun aPageOfTheQueue() {
        val text = fixtureText("queue-page.json")
        fun read(from: String) = QueuePage.read(JSONObjectReader(StrictJSON.parseWire(from.toByteArray())))
        val page = read(text)
        assertEquals(listOf(18uL to "envelope", 19uL to "commit", 20uL to "device_list"), page.rows.map { it.q to it.kind })
        assertEquals(20uL to 0uL, page.head to page.expiredThrough)
        assertEquals(listOf(17uL), page.retiredPrekeys.map { it.watermark })
        for (member in listOf("rows", "head", "expired_through", "retired_prekeys", "q", "watermark")) assertThrows<MessagesRefusal>(member) { read(text.replace("\"$member\"", "\"other\"")) }
    }

    /** A row that does not read keeps its place, and an envelope what names its message. The others are read. */
    @Test fun aRowThatDoesNotReadLeavesThePage() {
        val id = ID16(1u, 2u).uuidString
        val envelope = """"at":7,"seq":3,"conversation_id":"$id","sender_account":"$id","sender_device":"$id","client_id":"$id","class":"message","retract_seq":null,"prekey_id":"","enc":"","ct":"""""
        fun page(vararg rows: String) = QueuePage.read(JSONObjectReader(StrictJSON.parseWire("""{"rows":[${rows.joinToString(",")}],"head":9,"expired_through":0,"retired_prekeys":[]}""".toByteArray()))).rows
        val good = """{"q":9,"kind":"void","at":1}"""
        val later = page("""{"q":4,"kind":"envelope","notify":"later",$envelope}""", good)
        val message = checkNotNull((later[0] as QueueRow.Unreadable).message)
        assertEquals(listOf(4uL, 3uL, 7uL), listOf(later[0].q, message.seq, (later[0] as QueueRow.Unreadable).at))
        assertTrue(later[1] is QueueRow.Void)
        for (bad in listOf("""{"q":4,"kind":"envelope","notify":"normal",${envelope.replace("\"message\"", "\"later\"")}}""", """{"q":4,"kind":"envelope"}""", """{"q":4,"kind":"block","at":1,"account_id":"x","blocked":true}""", """{"q":4,"kind":"commit"}""")) {
            val rows = page(bad, good)
            assertEquals(4uL to null, rows[0].q to (rows[0] as QueueRow.Unreadable).message, bad)
            assertTrue(rows[1] is QueueRow.Void, bad)
        }
        // On the stream too: one that came whole does not end it. A cut one does, for the queue has it.
        fun event(data: String) = EventStreamParser().feed("event: row\nid: 4\ndata: $data\n\n".toByteArray()).single()
        val told = """{"q":4,"kind":"envelope","notify":"later",$envelope}"""
        assertTrue((event(told) as StreamEvent.Row).row is QueueRow.Unreadable)
        for (cut in listOf(told.dropLast(1), told.dropLast(30), told.replace("\"q\":4,", ""))) assertTrue(event(cut) is StreamEvent.Malformed, cut)
        for (none in listOf("""{"kind":"void","at":1}""", """{"q":4,"at":1}""", """{"q":-4,"kind":"void","at":1}""", "4", "null")) assertThrows<MessagesRefusal>(none) { page(none, good) }
    }

    /** Wherever the network cuts, the same events come out. */
    @Test fun aCutAnywhereChangesNothing() = vectors("stream.json") { file ->
        file.unused("max_buffered_bytes")
        file.each("cases") { case ->
            case.unused("name")
            val feeds = case.rows("feeds")
            val whole = feeds.map(::bytes).reduce { a, b -> a + b }
            feeds.forEach { it.unused("events", "last_id", "failed") }
            if (whole.size > 5000) return@each
            val expected = EventStreamParser().feed(whole).map { it.toString() }
            for (at in 0..whole.size) {
                val parser = EventStreamParser()
                assertEquals(expected, (parser.feed(whole.copyOfRange(0, at)) + parser.feed(whole.copyOfRange(at, whole.size))).map { it.toString() })
            }
            val parser = EventStreamParser()
            assertEquals(expected, whole.flatMap { parser.feed(byteArrayOf(it)) }.map { it.toString() })
        }
    }

    @Test fun rowsAreReadAsTheIPhoneReadsThem() {
        val file = fixtureOfVectors("wire-more.json")
        file.each("rows") { case ->
            val name = case.text("name")
            val row = try { QueueRow.received(StrictJSON.parseWire(case.text("text").toByteArray())) } catch (_: MessagesRefusal) { null }
            assertEquals(case.on("reads"), row != null, name)
            if (row == null) return@each
            assertEquals(case.text("kind"), row.kind, name)
            assertEquals(case.number("q"), row.q, name)
            // The place of a kind that nobody knows is all that iOS keeps of it.
            assertEquals(case.text("json"), json(row), name)
            if (row is QueueRow.RequestAccepted) {
                assertEquals(case.text("proof"), when (row.proof) { null -> "absent"; AcceptProof.Unreadable -> "unreadable"; else -> "signed" }, name)
            }
        }
    }

    /** The server's own example: rows with real lengths, so what is sealed and signed in them can be asked for. */
    @Test fun theServersExampleIsRead() {
        val parser = EventStreamParser()
        val events = parser.feed(fixtureText("events.sse").toByteArray())
        assertFalse(parser.failed)
        assertTrue(events.none { it is StreamEvent.Malformed }, "$events")
        assertTrue(events.any { it is StreamEvent.Meta } && events.any { it is StreamEvent.Row }, "$events")
        for (event in events) if (event is StreamEvent.Row) assertTrue(json(event.row).contains("\"q\":${event.row.q}"))
    }

    private fun assertFalse(value: Boolean) = assertEquals(false, value)

    @Test fun aRowThatCannotBeUsedStillHasItsPlace() {
        val row = QueueRow.read(StrictJSON.parseWire("""{"kind":"commit","q":4,"at":5,"seq":6,"conversation_id":"${id(1)}","commit":"eA","sig":"eA"}""".toByteArray()))
        assertEquals(4uL, row.q)
        assertThrows<MessagesRefusal> { (row as QueueRow.Commit).signed() }
    }

    /** What a stream without an end may hold: one line, or one event's data, and nothing after that. */
    @Test fun aStreamWithoutAnEndIsNotHeld() {
        val piece = ByteArray(1 shl 16) { 'x'.code.toByte() }
        val line = EventStreamParser()
        repeat(1 shl 12) { line.feed(piece) }
        assertTrue(line.failed)
        val data = EventStreamParser()
        val one = "data: ${"x".repeat(1000)}\n".toByteArray()
        repeat(3000) { data.feed(one) }
        assertTrue(data.failed)
        assertTrue(data.feed("\nevent: revoked\ndata: {}\n\n".toByteArray()).isEmpty())
        assertNull(data.lastEventID)
    }

    private fun names(text: String) = EventStreamParser().feed(text.toByteArray()).map { it.toString() }

    /** What the recording leaves open, as the pinned parser is written. */
    @Test fun whatOneEventLeavesForTheNext() {
        assertEquals(listOf("Rollover"), names("event: rollover\r\ndata: {}\r\n\r\n"))
        // Without data it is no event, and its name is gone with it.
        assertEquals(listOf("Unknown"), names("event: revoked\n\ndata: {}\n\n"))
        assertEquals(listOf("Malformed", "Malformed", "Rollover"), names("event: rollover\ndata: x\n\nevent: revoked\ndata: []\n\nevent: rollover\ndata: {}\n\n"))
    }

    @Test fun aStateThatNobodyKnowsIsNoRow() {
        fun row(state: String) = StrictJSON.parseWire("""{"kind":"conversation_state","q":4,"at":5,"conversation_id":"${id(1)}","state":"$state","generation":null,"muted_until":null}""".toByteArray())
        assertEquals(ConversationState.Request, (QueueRow.read(row("request")) as QueueRow.State).state)
        assertThrows<MessagesRefusal> { QueueRow.read(row("party")) }
    }

    @Test fun nothingPrintsWhatItHolds() {
        val secret = "zzsecretzz"
        val parser = EventStreamParser()
        val events = parser.feed("event: $secret\ndata: $secret\n\nid: $secret\nevent: join\ndata: {\"join_id\":\"$secret\"}\n\n".toByteArray())
        assertEquals(2, events.size)
        assertFalse((events.map { it.toString() } + parser.toString()).any { secret in it })
        assertArrayEquals(arrayOf("Unknown", "Malformed"), events.map { it.toString() }.toTypedArray())
    }
}
