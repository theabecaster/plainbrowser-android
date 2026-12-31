package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Bodies
import com.plainbrowser.core.messagescore.Body
import com.plainbrowser.core.messagescore.BodyEncoder
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.CardData
import com.plainbrowser.core.messagescore.CardMention
import com.plainbrowser.core.messagescore.ConversationLedger.Answer
import com.plainbrowser.core.messagescore.ConversationLedger.IngestOutcome
import com.plainbrowser.core.messagescore.ConversationLedger.OutboxKind
import com.plainbrowser.core.messagescore.ConversationLedger.OutboxState
import com.plainbrowser.core.messagescore.Crypto
import com.plainbrowser.core.messagescore.Envelope
import com.plainbrowser.core.messagescore.EnvelopeClass
import com.plainbrowser.core.messagescore.EnvelopeHeader
import com.plainbrowser.core.messagescore.EnvelopePlaintext
import com.plainbrowser.core.messagescore.FileRef
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.IPhoneEmoji
import com.plainbrowser.core.messagescore.Identifiers
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.JvmCharacters
import com.plainbrowser.core.messagescore.MentionRange
import com.plainbrowser.core.messagescore.MessagesRules
import com.plainbrowser.core.messagescore.Notify
import com.plainbrowser.core.messagescore.OwnIdentity
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.longOrNull
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The same steps for [StoreLedger] and for [ShippedLedger], which says in memory what the shipped iPhone does, compared after each: the scripts recorded
 * from the iPhone's own ledger in memory, but for what the shipped one does otherwise ([shippedOtherwise]), and walks of many more. The rules that decide
 * most stand here a third time, each as a case with its end written out.
 */
class StoreLedgerTests {
    private val bodies = Bodies(IPhoneEmoji, JvmCharacters)
    private val group = account(100)
    private val two = account(101)

    private val zeros = checkNotNull(Bytes32.of(ByteArray(32)))

    private fun envelope(from: ID16, device: ID16, client: ID16, body: ByteArray, chat: ID16 = group, kind: EnvelopeClass = EnvelopeClass.Message): EnvelopePlaintext {
        val header = EnvelopeHeader(
            kind, Notify.Normal, chat, 1u, zeros, from, device, account(1), account(11), account(90), client,
            checkNotNull(Identifiers.clientIDTimestamp(client)), null, body.size.toUInt(), Crypto.sha256(body),
        )
        val whole = header.encoded() + body + ByteArray(Crypto.SIGNATURE_SIZE) { it.toByte() }
        return Envelope.parse(whole.copyOf(checkNotNull(Envelope.bucket(whole.size, resend = true))))
    }

    /** The conversations of a store, a group and a chat of two, and the ledger in memory that says what is right. */
    private inner class Both(private val db: Database, private val me: ID16, private val phone: ID16, private val chat: ID16 = group) {
        private val names = mapOf(me to ("Me" to "me"), account(2) to ("Ben" to "ben"), account(3) to ("Eva" to "eva"))
        val judge = ShippedLedger(me, phone, bodies, names.mapValues { it.value.second })
        private val rows = HashMap<ID16, Long>()
        private var deletions = 0uL

        init {
            for (table in listOf("replay", "receive_failure", "conversation", "message_deleted", "chat_delete", "contact")) db.execute("DELETE FROM $table")
            for ((id, kind) in listOf(chat to 1, two to 0)) {
                db.execute("INSERT INTO conversation (server_id, kind, state, last_activity_at, created_at) VALUES (?, ?, 0, 0, 0)", arguments(id.uuidString, kind.toLong()))
                rows[id] = db.lastInsertedRowID
                val _ = judge.chat(id, kind == 1)
            }
            for ((account, name) in names) db.execute("INSERT INTO contact (account_id, display_name, handle, updated_at) VALUES (?, ?, ?, 0)", arguments(account.uuidString, name.first, name.second))
        }

        private fun row(chat: ID16) = rows.getValue(chat)

        private fun words() = db.texts("SELECT body FROM message UNION SELECT card_title FROM message UNION SELECT body FROM message_edit UNION SELECT hex(effect) FROM pending_effect")
            .filterNotNull().toSet()

        fun <T> store(chat: ID16 = this.chat, work: StoreLedger.() -> T): T {
            val before = words()
            val ledger = StoreLedger(db, row(chat), OwnIdentity(me, phone, "me", "Me"), bodies, 0)
            val said = try { ledger.work() } catch (error: DatabaseException) { throw AssertionError("the store refuses it: ${error.message}", error) }
            if (!words().containsAll(before)) assertTrue(ledger.hasRemoved, "words were deleted, and nobody knows")
            return said
        }

        fun arrival(from: ID16, device: ID16, client: ID16, seq: ULong, body: ByteArray, chat: ID16 = this.chat) =
            Arrival(envelope(from, device, client, body, chat), bodies.read(body), seq, seq + 7u, bodies.mentions.ranges(StrictJSON.parse(body)))

        fun take(from: ID16, device: ID16, client: ID16, seq: ULong, body: ByteArray, chat: ID16 = this.chat): String {
            val e = arrival(from, device, client, seq, body, chat)
            var said = store(chat) { take(e) }.name
            // The ledger in memory knows no receipts. Here one waits for a message that is not there ([EnvelopeRowsTests]).
            if (e.body is Body.Receipt && said == IngestOutcome.Parked.name) {
                db.execute("DELETE FROM pending_effect WHERE seq = ?", arguments(seq.toLong()))
                said = IngestOutcome.Applied.name
            }
            assertEquals(judge.take(chat, ShippedLedger.Incoming(from, device, client, seq.toLong(), e.header.senderTs.toLong(), e.body, e.mentions, isMet(body))), said)
            return said
        }

        /** Its code is any 22 bytes of text. */
        private fun isMet(body: ByteArray) = Regex("""\{"n":"([^"]*)","t":"met"}""").matchEntire(body.decodeToString())?.groupValues?.get(1)?.toByteArray()?.size == 22

        fun takeUndecryptable(from: ID16, device: ID16, client: ID16, seq: ULong, isMessage: Boolean = true, chat: ID16 = this.chat): Boolean {
            val said = store(chat) { takeUndecryptable(from, device, client, seq, start, 1, isMessage) }
            assertEquals(judge.close(chat, from, device, client, seq.toLong(), start.toLong(), isMessage), said)
            return said
        }

        fun delete(author: ID16, client: ID16, chat: ID16 = this.chat) {
            judge.delete(chat, ShippedLedger.Key(author, client))
            store(chat) { delete(author, client) }
        }

        fun deleteConversation(chat: ID16 = this.chat): ULong {
            val id = ID16(++deletions, 8uL)
            val through = judge.deleteChat(chat, id)
            assertEquals(through, store(chat) { deleteConversation(id) })
            return through.toULong()
        }

        /** It came from a snapshot in which its edits up to [seq] were already. */
        fun setSnapshot(author: ID16, client: ID16, seq: Long, chat: ID16 = this.chat) {
            val there = judge.chats.getValue(chat).messages[ShippedLedger.Key(author, client)] ?: return
            there.snapshot = seq
            db.execute("UPDATE message SET snapshot_seq = ? WHERE id = ?", arguments(seq, checkNotNull(row(author, client, row(chat))).first))
        }

        // What this phone sends, in the few statements that the ledger has to live with. The real ones come with the outbox (docs/plan/06, M5.4).

        private fun row(author: ID16, client: ID16, conversation: Long) = db.fetchOne(
            "SELECT m.id, m.state, m.kind FROM message m JOIN contact c ON c.id = m.author_id WHERE c.account_id = ? AND m.client_id = ? AND m.conversation_id = ?",
            arguments(author.uuidString, client.bytes, conversation),
        ) { Triple(it.long(0), it.long(1), it.long(2)) }
        private fun hasKey(client: ID16) = db.fetchOne(
            "SELECT 1 FROM replay WHERE sender_account = ? AND sender_device = ? AND client_id = ?", arguments(me.uuidString, phone.uuidString, client.bytes),
        ) { true } == true
        private fun line(client: ID16, message: Long, kind: Long, conversation: Long) = db.execute(
            "INSERT OR REPLACE INTO outbox (client_id, conversation_id, message_id, kind, content, state, next_attempt_at, created_at) VALUES (?, ?, ?, ?, x'01', 1, 0, 0)",
            arguments(client.bytes, conversation, message, kind),
        )

        fun send(client: ID16, body: ByteArray, sentAt: ULong, chat: ID16 = this.chat) {
            judge.send(chat, client, bodies.read(body), sentAt.toLong())
            val conversation = row(chat)
            if (row(me, client, conversation) != null || hasKey(client) || db.fetchOne("SELECT 1 FROM outbox WHERE client_id = ?", arguments(client.bytes)) { true } == true) return
            db.execute("INSERT OR IGNORE INTO contact (account_id, updated_at) VALUES (?, 0)", arguments(me.uuidString))
            val author = checkNotNull(db.fetchOne("SELECT id FROM contact WHERE account_id = ?", arguments(me.uuidString)) { it.long(0) })
            store(chat) { write(Arrival(envelope(me, phone, client, body, chat), bodies.read(body), 0u, 0u), author) }
            val id = checkNotNull(row(me, client, conversation)).first
            db.execute("UPDATE message SET seq = NULL, server_at = NULL, state = 0, sent_at = ?, sort_key = (1 << 62) + id WHERE id = ?", arguments(sentAt.toLong(), id))
            line(client, id, 0, conversation)
        }

        fun sendEffect(client: ID16, kind: OutboxKind, author: ID16, target: ID16, chat: ID16 = this.chat) {
            judge.sendEffect(chat, client, kind, ShippedLedger.Key(author, target))
            val row = row(author, target, row(chat)) ?: return
            if (row.second != MessageState.UNSENT && row.third != MessageKind.UNDECRYPTABLE.stored) line(client, row.first, kinds.getValue(kind), row(chat))
        }

        fun unsend(client: ID16, target: ID16, chat: ID16 = this.chat) {
            judge.unsend(chat, client, target)
            if (!store(chat) { unsend(target) }) return
            db.execute("DELETE FROM outbox WHERE client_id = ? AND kind = 0 AND state = 1", arguments(target.bytes))
            if (db.changesCount == 0) line(client, checkNotNull(row(me, target, row(chat))).first, OutboxRow.UNSEND, row(chat))
        }

        fun seal(client: ID16) {
            judge.seal(client)
            db.execute("UPDATE outbox SET state = 2 WHERE client_id = ? AND state = 1", arguments(client.bytes))
        }

        fun answer(client: ID16, answer: Answer) {
            judge.answer(client, answer)
            val (kind, hasContent, conversation) = db.fetchOne("SELECT kind, length(content), conversation_id FROM outbox WHERE client_id = ?", arguments(client.bytes)) {
                Triple(it.long(0), it.long(1) > 0, it.long(2))
            } ?: return
            fun gone() = db.execute("DELETE FROM outbox WHERE client_id = ?", arguments(client.bytes))
            fun state(state: Long) = db.execute("UPDATE outbox SET state = ? WHERE client_id = ?", arguments(state, client.bytes))
            fun placed(seq: Long) {
                gone()
                db.execute("UPDATE conversation SET last_seq = max(last_seq, ?) WHERE id = ?", arguments(seq, conversation))
                if (seq <= checkNotNull(db.fetchOne("SELECT cleared_seq FROM conversation WHERE id = ?", arguments(conversation)) { it.long(0) })) {
                    return store(rows.entries.first { it.value == conversation }.key) { delete(me, client) }
                }
                val id = row(me, client, conversation)?.first ?: return
                db.execute("UPDATE message SET seq = coalesce(seq, ?1), sort_key = coalesce(seq, ?1), state = CASE state WHEN 4 THEN 4 ELSE 1 END WHERE id = ?2", arguments(seq, id))
            }
            when (answer) {
                is Answer.Accepted -> if (kind == 0L) placed(answer.seq.toLong()) else if (kind == 1L || kind == 3L) state(OutboxRow.ACCEPTED) else gone()
                is Answer.IdReused -> if (kind == 0L) placed(answer.seq.toLong()) else gone()
                Answer.Reseal -> if (hasContent) state(1) else gone()
                Answer.Refused, Answer.Expired -> {
                    val row = row(me, client, conversation)
                    if (kind != 0L || row == null || row.second == MessageState.UNSENT) return gone()
                    state(if (answer == Answer.Refused) 3 else 4)
                    db.execute("UPDATE message SET state = 2 WHERE id = ?", arguments(row.first))
                }
            }
        }

        fun retry(client: ID16, new: ID16) {
            judge.retry(client, new)
            val conversation = db.fetchOne("SELECT conversation_id FROM outbox WHERE client_id = ?", arguments(client.bytes)) { it.long(0) } ?: return
            val row = row(me, client, conversation) ?: return
            if (row.second != MessageState.FAILED || row(me, new, conversation) != null) return
            db.execute("INSERT OR IGNORE INTO replay VALUES (?, ?, ?, 0)", arguments(me.uuidString, phone.uuidString, client.bytes))
            db.execute("DELETE FROM outbox WHERE client_id = ?", arguments(client.bytes))
            db.execute("UPDATE message SET client_id = ?, state = 0, seq = NULL WHERE id = ?", arguments(new.bytes, row.first))
            line(new, row.first, 0, conversation)
            db.execute(
                "UPDATE pending_effect SET target_client_id = ? WHERE target_client_id = ? AND target_author_id = (SELECT id FROM contact WHERE account_id = ?) AND conversation_id = ?",
                arguments(new.bytes, client.bytes, me.uuidString, conversation),
            )
        }

        // What both hold, line by line.

        private fun judged(): List<String> = buildList {
            for ((id, chat) in judge.chats) {
                val where = id.uuidString
                add("chat $where ${chat.isDeleted} ${chat.cleared} ${chat.worked} ${chat.last}")
                for ((key, m) in chat.messages) add(
                    "message $where ${key.author.uuidString} ${key.client.uuidString} ${m.seq} ${m.sentAt} ${m.mark} ${m.isClosed} ${m.edits} ${m.lastEffect} ${m.snapshot} " +
                        "${if (m.mark == ShippedLedger.Mark.Unsent) null else said(m.body)} ${m.before} ${m.reactions.map { (who, r) -> "${who.uuidString} ${r.emoji} ${r.seq}" }.sorted()} " +
                        "${m.names.map { "${it.account.uuidString} ${it.start} ${it.length}" }}",
                )
                for ((k, e) in chat.waiting) add("parked $where ${k.author.uuidString} ${k.client.uuidString} ${e.client.uuidString} ${e.seq}")
                for ((k, seq) in chat.gone) add("gone $where ${k.author.uuidString} ${k.client.uuidString} $seq")
                for (delete in chat.deletes) add("delete $where ${delete.key?.uuidString.orEmpty()} ${delete.value}")
            }
            for (k in judge.replay) add("replay ${k.senderAccount.uuidString} ${k.senderDevice.uuidString} ${k.clientID.uuidString}")
            for ((k, shown) in judge.failures) add("failure ${k.first.uuidString} ${k.second.sender.uuidString} ${k.second.device.uuidString} ${k.second.client.uuidString} ${shown != null}")
            for ((id, item) in judge.outbox) add("outbox ${item.chat.uuidString} ${id.uuidString} ${item.kind} ${item.state} ${item.target?.client?.uuidString} ${item.hasContent}")
        }.sorted()

        private fun said(body: Body?): String? = when (body) {
            is Body.Text -> "text ${body.text}"
            is Body.Card -> "card ${body.card.url} ${body.card.title} ${body.card.caption} ${body.card.author} ${body.text}"
            is Body.Media -> "media ${body.text}"
            is Body.File -> "file ${body.file.name} ${body.text}"
            is Body.Unknown -> "unknown"
            else -> null
        }

        private fun said(kind: Long, text: (Int) -> String?): String? = when (kind) {
            0L -> "text ${text(0)}"
            1L -> "media ${text(0)}"
            2L -> "card ${text(1)} ${text(2)} ${text(3)} ${text(4)} ${text(0)}"
            6L -> "file ${text(2)} ${text(0)}"
            5L -> "unknown"
            else -> null
        }

        private fun id(bytes: ByteArray?) = checkNotNull(ID16.of(checkNotNull(bytes))).uuidString

        /** `[account, start, length, named]`, as `mentions` holds them. */
        private fun names(json: String?): List<String> = json?.let { text ->
            val ranges = StrictJSON.parse(text.toByteArray()).member("r") as JSONValue.Array
            ranges.items.map { range -> (range as JSONValue.Array).items.take(3).joinToString(" ") { (it as JSONValue.Text).text } }
        }.orEmpty()

        private fun stored(): List<String> = buildList {
            addAll(db.fetchAll("SELECT server_id, state, cleared_seq, ingest_seq, last_seq FROM conversation") { "chat ${it.text(0)} ${it.long(1) == 3L} ${it.long(2)} ${it.long(3)} ${it.long(4)}" })
            val rows = db.fetchAll(
                """
                SELECT m.body, m.card_url, m.card_title, m.card_caption, m.card_author, m.id, m.kind, m.state, c.account_id, m.client_id, m.seq, m.sent_at, m.edit_count, m.last_effect_seq,
                  m.snapshot_seq, m.sort_key, v.server_id, m.mentions FROM message m JOIN contact c ON c.id = m.author_id JOIN conversation v ON v.id = m.conversation_id
                """,
            ) { r ->
                val seq = r.longOrNull(10)
                assertEquals(seq ?: ((1L shl 62) + r.long(5)), r.long(15), "sort_key")
                val state = when (r.long(7)) { 0L -> "Queued"; 1L, 3L -> "Sent"; 2L -> "Failed"; else -> "Unsent" }
                if (r.long(7) == MessageState.RECEIVED) assertTrue(r.text(8) != me.uuidString || r.long(6) == MessageKind.UNDECRYPTABLE.stored)
                val content = if (state == "Unsent") null else said(r.long(6), r::text)
                if (state == "Unsent") assertEquals(List(5) { null }, List(5, r::text))
                Triple(
                    r.long(5),
                    "message ${r.text(16)} ${r.text(8)} ${id(r.blob(9))} $seq ${r.long(11)} $state ${r.long(6) == 4L} ${r.long(12)} ${r.long(13)} ${r.long(14)} $content",
                    names(r.text(17)),
                )
            }
            for ((message, line, names) in rows) {
                val before = db.fetchAll("SELECT body FROM message_edit WHERE message_id = ? ORDER BY edit_index", arguments(message)) { it.text(0) }
                val reactions = db.fetchAll("SELECT c.account_id, r.emoji, r.seq FROM reaction r JOIN contact c ON c.id = r.reactor_id WHERE r.message_id = ?", arguments(message)) {
                    "${it.text(0)} ${it.text(1)} ${it.long(2)}"
                }
                add("$line $before ${reactions.sorted()} $names")
            }
            addAll(db.fetchAll("SELECT sender_account, sender_device, client_id FROM replay") { "replay ${it.text(0)} ${it.text(1)} ${id(it.blob(2))}" })
            addAll(db.fetchAll("SELECT sender_account, sender_device, client_id, message_id, conversation_server_id FROM receive_failure") {
                "failure ${it.text(4)} ${it.text(0)} ${it.text(1)} ${id(it.blob(2))} ${!it.isNull(3)}"
            })
            addAll(db.fetchAll("SELECT target, seq FROM message_deleted") {
                val target = checkNotNull(it.blob(0))
                assertEquals(48, target.size)
                "gone ${id(target.copyOfRange(0, 16))} ${id(target.copyOfRange(16, 32))} ${id(target.copyOfRange(32, 48))} ${it.long(1)}"
            })
            // Android notes one also of a chat that is not here (docs/decisions.md).
            addAll(db.fetchAll("SELECT conversation, delete_id, through FROM chat_delete WHERE conversation IN (SELECT server_id FROM conversation)") { "delete ${it.text(0)} ${it.text(1)} ${it.long(2)}" })
            addAll(db.fetchAll(
                "SELECT c.account_id, p.target_client_id, p.effect, p.seq, v.server_id FROM pending_effect p JOIN contact c ON c.id = p.target_author_id JOIN conversation v ON v.id = p.conversation_id",
            ) {
                val signed = checkNotNull(it.blob(2))
                val header = Envelope.parse(signed.copyOf(checkNotNull(Envelope.bucket(signed.size, resend = true)))).header
                "parked ${it.text(4)} ${it.text(0)} ${id(it.blob(1))} ${header.clientID.uuidString} ${it.long(3)}"
            })
            addAll(db.fetchAll(
                "SELECT o.client_id, o.kind, o.state, m.client_id, length(o.content), v.server_id FROM outbox o LEFT JOIN message m ON m.id = o.message_id JOIN conversation v ON v.id = o.conversation_id",
            ) {
                val kind = kinds.entries.first { (_, number) -> number == it.long(1) }.key
                "outbox ${it.text(5)} ${id(it.blob(0))} $kind ${states.getValue(it.long(2))} ${if (it.long(1) == 0L) null else id(it.blob(3))} ${it.long(4) > 0}"
            })
        }.sorted()

        /** The judge against the end of a recorded script, but for its replay keys and failures. */
        fun isAsRecorded(script: Recorded, people: Map<String, ID16>, ids: Map<String, ID16>) {
            val end = script.row("end")
            val said = judge.chats.getValue(chat)
            fun name(key: ShippedLedger.Key) = people.entries.single { it.value == key.author }.key + " " + ids.entries.single { it.value == key.client }.key
            assertEquals(end.number("cleared_seq"), said.cleared, script.text("name"))
            assertEquals(
                end.some("messages").map { m ->
                    "${m.text("message")} ${m.numberOrNull("seq")} ${m.text("state")} ${m.on("placeholder")} ${m.number("edits")} ${m.number("last_effect_seq")} ${m.texts("before").size} ${m.texts("reactions").size}"
                }.sorted(),
                said.messages.map { (key, m) -> "${name(key)} ${m.seq} ${m.mark.name.lowercase()} ${m.isClosed} ${m.edits} ${m.lastEffect} ${m.before.size} ${m.reactions.size}" }.sorted(),
                script.text("name"),
            )
            assertEquals(end.texts("parked").sumOf { it.split(',').size }, said.waiting.size, script.text("name"))
            assertEquals(end.texts("outbox").size, judge.outbox.size, script.text("name"))
        }

        fun compare(where: String) = assertEquals(judged().joinToString("\n"), stored().joinToString("\n"), where)
    }

    private val kinds = mapOf(OutboxKind.Message to 0L, OutboxKind.Edit to 1L, OutboxKind.Unsend to 2L, OutboxKind.Reaction to 3L, OutboxKind.Other to 5L)
    private val states = mapOf(1L to OutboxState.Ready, 2L to OutboxState.Sealed, 3L to OutboxState.Failed, 4L to OutboxState.Expired, 5L to OutboxState.Accepted)

    /** What the recorded ledger says and the shipped iPhone does not, by the script and the step's message. */
    private val shippedOtherwise = mapOf(
        // An edit of a message that was deleted for this account alone waits for nothing.
        "a message deleted here does not come back: e" to "gated",
        // The time in the name of a row that does not open decides nothing.
        "rows that do not open and show nothing: c" to "a placeholder",
        "rows that do not open and show nothing: d" to "a placeholder",
        // In a chat that was deleted no placeholder brings it back.
        "rows that do not open and show nothing: h" to "nothing shown",
    )
    /** Their ends are others: those above, and a placeholder stays when the row of that name turns out to be an edit. */
    private val otherEnds = shippedOtherwise.keys.map { it.substringBefore(": ") }.toSet() + "a placeholder that was an edit and opens later"

    /** Three of the scripts have a resend: it changes nothing here, and their recorded end is not asked for. */
    @Test fun everyRecordedScript() = withStore { store ->
        val file = Recorded.file("vectors/messages/ledger.json")
        fun ids(row: Recorded, name: String) = row.textsByName(name).mapValues { (_, text) -> checkNotNull(ID16.parse(text)) }
        val people = ids(file, "people")
        val devices = ids(file, "devices")
        val scripts = file.rows("scripts")
        assertEquals(40, scripts.size)
        var resends = 0
        val otherwise = HashSet<String>()
        for (script in scripts) store.write { db ->
            val ids = ids(script, "ids")
            val chat = checkNotNull(ID16.parse("3aff154c-4a5e-b539-9fb8-758e23c032a7"))
            val pair = Both(db, people.getValue(file.text("own_account")), devices.getValue(file.text("own_device")), chat)
            val steps = script.rows("steps")
            val isAsRecorded = steps.none { it.has("body") && "\"t\":\"resend\"" in it.text("body") }
            if (!isAsRecorded) resends++
            for (step in steps) {
                fun id(member: String) = ids.getValue(step.text(member))
                fun person(member: String) = people.getValue(step.text(member))
                val said: Any? = when (step.text("do")) {
                    "take" -> pair.take(person("from"), devices.getValue(step.text("device")), id("message"), step.number("seq").toULong(), step.text("body").toByteArray()).lowercase()
                    "take one that does not open" -> {
                        if (pair.takeUndecryptable(person("from"), devices.getValue(step.text("device")), id("message"), step.number("seq").toULong())) "a placeholder" else "nothing shown"
                    }
                    "send" -> pair.send(id("message"), step.text("body").toByteArray(), step.number("sent_at").toULong())
                    "send an effect" -> pair.sendEffect(id("message"), OutboxKind.valueOf(step.text("kind").replaceFirstChar(Char::uppercase)), person("author"), id("on"))
                    "unsend" -> pair.unsend(id("message"), id("on"))
                    "seal" -> pair.seal(id("message"))
                    "answer" -> pair.answer(id("message"), when (step.text("answer")) {
                        "accepted" -> Answer.Accepted(step.number("seq").toULong())
                        "id reused" -> Answer.IdReused(step.number("seq").toULong())
                        "refused" -> Answer.Refused
                        "expired" -> Answer.Expired
                        else -> Answer.Reseal.also { assertEquals("reseal", step.text("answer")) }
                    })
                    "retry" -> pair.retry(id("message"), id("as"))
                    "delete" -> pair.delete(person("author"), id("message"))
                    "delete the conversation" -> pair.deleteConversation().toString()
                    else -> error("no such step: ${step.text("do")}")
                }
                pair.compare("${script.text("name")}: after ${step.text("do")}")
                if (!isAsRecorded || !step.has("is")) continue
                val name = if (step.has("message")) "${script.text("name")}: ${step.text("message")}" else ""
                assertEquals(shippedOtherwise[name]?.also { otherwise += name } ?: step.text("is"), said, "${script.text("name")}: $name")
            }
            if (isAsRecorded && script.text("name") !in otherEnds) pair.isAsRecorded(script, people, ids)
        }
        assertEquals(3, resends)
        assertEquals(shippedOtherwise.keys, otherwise)
    }

    // The rules of the shipped iPhone, each with its end written out.

    private val me = account(1)
    private val phone = account(11)
    private val tablet = account(12)
    private val ben = account(2)
    private val start = 1_796_342_400_000uL
    private fun client(n: Int, late: ULong = 0u) = Identifiers.clientID(start + late, n, 1u)
    private fun Both.ben(n: Int, seq: Int, body: ByteArray, chat: ID16 = group, late: ULong = 0u) =
        take(ben, account(21), client(n, late), seq.toULong(), body, chat).also { compare("$n") }
    private fun Database.bodies() = texts("SELECT body FROM message ORDER BY conversation_id, seq")
    private fun cases(test: (Database, Both) -> Unit) = withStore { store -> store.write { db -> test(db, Both(db, me, phone)) } }

    /** Delete Conversation travels in any chat of the account, and deletes the one that it names; the one it came in stays. */
    @Test fun aDeletionIsForTheChatItNames() = cases { db, pair ->
        val _ = pair.ben(1, 1, BodyEncoder.text("in the group"))
        val _ = pair.ben(2, 1, BodyEncoder.text("in the two"), two)
        val order = BodyEncoder.syncDelete(group, 1u, account(77))
        assertEquals("Dropped", pair.ben(3, 2, order, two), "another account says it")
        assertEquals("Dropped", pair.take(me, phone, client(4), 3u, order, two), "this phone's own copy")
        assertEquals("Dropped", pair.take(me, tablet, client(5), 4u, BodyEncoder.syncDelete(account(102), 9u, account(77)), two), "a chat that is not here")
        assertEquals(listOf("in the group", "in the two"), db.bodies())
        assertEquals("Applied", pair.take(me, tablet, client(6), 5u, order, two))
        assertEquals(listOf("in the two"), db.bodies())
        assertEquals(listOf(3L to 1L, 0L to 0L), db.fetchAll("SELECT state, cleared_seq FROM conversation ORDER BY id") { it.long(0) to it.long(1) })
        assertEquals(listOf(9L), db.fetchAll("SELECT through FROM chat_delete WHERE conversation = ?", arguments(account(102).uuidString)) { it.long(0) })
        pair.compare("deleted")
    }

    /** What stands later keeps the chat. The deletion told again changes nothing, and another one at the same place deletes what began since. */
    @Test fun aDeletionKeepsWhatCameLater() = cases { db, pair ->
        fun order(n: Int, through: Int, id: Int) = pair.take(me, tablet, client(n), (n + 100).toULong(), BodyEncoder.syncDelete(group, through.toULong(), account(id)), two)
        fun state() = db.long("SELECT state FROM conversation WHERE kind = 1")
        // The first that this phone hears of may be from before the chat began here.
        assertEquals("Applied", order(7, 0, 76))
        assertEquals(0L, state())
        val _ = pair.ben(1, 1, BodyEncoder.text("one"))
        val _ = pair.ben(2, 2, BodyEncoder.text("two"))
        assertEquals("Applied", order(3, 1, 77))
        assertEquals(listOf("two") to 0L, db.bodies() to state())
        assertEquals("Applied", order(4, 2, 78))
        assertEquals(emptyList<String>() to 3L, db.bodies() to state())
        // Somebody writes in it again: it is there, with nothing that has a place yet.
        db.execute("UPDATE conversation SET state = 0")
        pair.judge.chats.getValue(group).isDeleted = false
        assertEquals("Applied", order(5, 2, 78))
        assertEquals(0L, state())
        assertEquals("Applied", order(6, 2, 79))
        assertEquals(3L, state())
        pair.compare("again")
    }

    /** What was deleted stays so: nothing from there is applied to what came later, and nothing waits. */
    @Test fun nothingUpToAClearedPlaceDoesAnything() = cases { db, pair ->
        assertEquals("Applied", pair.take(me, tablet, client(1), 1u, BodyEncoder.syncDelete(group, 10u, account(77)), two))
        val _ = pair.ben(2, 12, BodyEncoder.text("later"))
        assertEquals("Gated", pair.ben(3, 10, BodyEncoder.editText(client(2), "old")))
        assertEquals("Gated", pair.ben(4, 9, BodyEncoder.reaction(client(2), ben, "\uD83D\uDC4D", false)))
        assertEquals("Gated", pair.ben(5, 8, BodyEncoder.unsend(client(2), 12u)))
        assertEquals("Gated", pair.ben(6, 7, BodyEncoder.editText(client(9), "waits")))
        assertEquals("Gated", pair.take(me, tablet, client(7), 6u, BodyEncoder.syncDelete(two, 5u, account(77))))
        assertEquals(listOf("later"), db.bodies())
        assertEquals(listOf(0L, 0L, 0L), listOf("pending_effect", "reaction", "message_edit").map { db.long("SELECT count(*) FROM $it") })
        assertEquals(0L, db.long("SELECT cleared_seq FROM conversation WHERE kind = 0"))
        assertEquals("Applied", pair.ben(8, 11, BodyEncoder.editText(client(2), "new")))
        assertEquals(listOf("new"), db.bodies())
    }

    /** Deleted for this account alone. It may be deleted elsewhere before it comes here; then neither it nor a placeholder nor what belongs to it comes. */
    @Test fun aMessageDeletedForMeNeverComesBack() = cases { db, pair ->
        assertEquals("Parked", pair.ben(1, 5, BodyEncoder.editText(client(2), "waits")))
        pair.delete(ben, client(2))
        assertEquals("Gated", pair.ben(2, 4, BodyEncoder.text("one")))
        assertEquals("Gated", pair.ben(3, 6, BodyEncoder.editText(client(2), "two")))
        assertEquals("Gated", pair.ben(4, 7, BodyEncoder.reaction(client(2), ben, "\uD83D\uDC4D", false)))
        pair.delete(ben, client(5))
        assertFalse(pair.takeUndecryptable(ben, account(21), client(5), 8u))
        assertEquals("Applied", pair.ben(6, 9, BodyEncoder.text("here")))
        pair.delete(ben, client(6))
        assertFalse(pair.takeUndecryptable(ben, account(22), client(6), 9u))
        assertEquals("Gated", pair.take(ben, account(22), client(6), 9u, BodyEncoder.text("here")))
        assertEquals(listOf(0L, 0L), listOf("message", "pending_effect").map { db.long("SELECT count(*) FROM $it") })
        assertEquals(listOf(0L, 0L, 9L), db.fetchAll("SELECT seq FROM message_deleted ORDER BY target") { it.long(0) })
        // The deleted chat covers the one whose place is known.
        assertEquals("Applied", pair.take(me, tablet, client(7), 1u, BodyEncoder.syncDelete(group, 9u, account(77)), two))
        assertEquals(listOf(0L, 0L), db.fetchAll("SELECT seq FROM message_deleted") { it.long(0) })
        // In the other chat the same names are others.
        assertEquals("Applied", pair.take(ben, account(22), client(2), 1u, BodyEncoder.text("elsewhere"), two))
        pair.compare("covered")
    }

    /** A message from a snapshot has its edits already. */
    @Test fun aSnapshotCoversItsEdits() = cases { db, pair ->
        val _ = pair.ben(1, 1, BodyEncoder.text("as it was at 5"))
        pair.setSnapshot(ben, client(1), 5)
        assertEquals("Dropped", pair.ben(2, 5, BodyEncoder.editText(client(1), "older")))
        assertEquals(listOf<Any?>("as it was at 5", 0L), listOf(db.bodies().single(), db.long("SELECT edit_count FROM message")))
        // The snapshot brought a line of the first edit, and no count.
        db.execute("INSERT INTO message_edit (message_id, edit_index, body, edited_at, seq) SELECT id, 0, 'the first words', 0, 2 FROM message")
        assertEquals("Applied", pair.ben(3, 6, BodyEncoder.editText(client(1), "newer")))
        assertEquals("newer" to "as it was at 5", db.bodies().single() to db.texts("SELECT body FROM message_edit").single())
    }

    /** The names that a message is stored with are those of the words that show, in the iPhone's own form. */
    @Test fun theNamesAreThoseOfTheWords() = cases { db, pair ->
        val eva = account(3)
        fun says(n: Int, seq: Int, body: ByteArray, chat: ID16 = group) = pair.take(eva, account(31), client(n), seq.toULong(), body, chat)
        fun names(n: Int) = db.fetchOne("SELECT mentions FROM message WHERE client_id = ?", arguments(client(n).bytes)) { it.text(0) }
        val whom = MentionRange(ben, 0, 3)
        val _ = says(1, 1, BodyEncoder.text("Ben look", ranges = listOf(whom)))
        val first = """{"h":"f4e49cf4346fbdd9","r":[["${ben.uuidString}","0","3","1"]]}"""
        assertEquals(first, names(1))
        val _ = says(2, 5, BodyEncoder.editText(client(1), "Ben again", listOf(whom)))
        val second = """{"h":"192ae43cc77c1513","r":[["${ben.uuidString}","0","3","1"]],"v":1}"""
        assertEquals(second, names(1))
        val _ = says(3, 4, BodyEncoder.editText(client(1), "older"))
        assertEquals(second, names(1), "an edit that does not win names nobody")
        val _ = says(4, 6, BodyEncoder.editText(client(1), "nobody"))
        assertNull(names(1))
        // Whoever only lists somebody means the handle, and words that are not the name are said to be none.
        val _ = says(5, 7, BodyEncoder.text("me @ben", listOf(ben)))
        assertEquals("""{"h":"2594d96d8898be54","r":[["${ben.uuidString}","3","4","1"]]}""", names(5))
        val _ = says(6, 8, BodyEncoder.text("Ben look", ranges = listOf(MentionRange(me, 0, 3))))
        assertEquals("""{"h":"f4e49cf4346fbdd9","r":[["${me.uuidString}","0","3","0"]]}""", names(6))
        // Nobody names themselves, and in a chat of two there is nobody to name.
        val _ = says(7, 9, BodyEncoder.text("Ben look", ranges = listOf(MentionRange(eva, 0, 3))))
        assertNull(names(7))
        val _ = says(8, 10, BodyEncoder.text("Ben look", ranges = listOf(whom)), two)
        assertNull(names(8))
        // One that did not open before is named when it does.
        assertTrue(pair.takeUndecryptable(eva, account(31), client(9), 11u))
        val _ = says(9, 11, BodyEncoder.text("Ben look", ranges = listOf(whom)))
        assertEquals(first, names(9))
        // This phone's own person has a name of their own.
        val _ = says(10, 12, BodyEncoder.text("Me look", ranges = listOf(MentionRange(me, 0, 2))))
        assertEquals("""{"h":"8e95fb32d0a41d67","r":[["${me.uuidString}","0","2","1"]]}""", names(10))
        pair.compare("named")
    }

    /** As shipped: it counts what the card shows of itself, title, caption and author, and not how often it was filled. Mention, page and address stay. */
    @Test fun aCardWithoutWordsIsFilled() = cases { db, pair ->
        fun card(n: Int, seq: Int, more: String) = pair.ben(n, seq, """{"t":"card","url":"https://example.com/a"$more}""".toByteArray())
        fun fill(n: Int, seq: Int, of: Int, more: String) =
            pair.ben(n, seq, """{"t":"edit","target":"${client(of).uuidString}","mode":"card_data","url":"https://example.com/a"$more}""".toByteArray())
        val _ = card(1, 1, ",\"handle\":\"@ben\",\"mention\":{\"page\":\"https://example.com/a\"},\"text\":\"look\"")
        assertEquals("Applied", fill(2, 2, 1, ""))
        assertEquals("Applied", fill(3, 3, 1, ",\"title\":\"Late\",\"mention\":{\"page\":\"https://example.com/b\"}"))
        assertEquals("Dropped", fill(4, 4, 1, ",\"title\":\"Later\""))
        val (title, words, json) = checkNotNull(db.fetchOne("SELECT card_title, body, card_data FROM message") { Triple(it.text(0), it.text(1), checkNotNull(it.blob(2))) })
        assertEquals("Late" to "look", title to words)
        assertEquals(CardMention("https://example.com/a"), (bodies.read(StrictJSON.parse(json)) as Body.Card).card.mention)
        for ((n, more) in listOf(5 to ",\"caption\":\"c\"", 7 to ",\"author\":\"a\"")) {
            val _ = card(n, n, more)
            assertEquals("Dropped", fill(n + 1, n + 1, n, ",\"title\":\"Late\""), more)
        }
    }

    /** What waited had words, whether they came to be shown or not: after the transaction none of the store's files holds those that were thrown away. */
    @Test fun whatWaitedIsWipedFromTheFiles() = withStoreFolder { folder ->
        val store = MessagesStore.open(folder)
        fun isThere(word: String) = checkNotNull(folder.listFiles()).any { word in it.readBytes().toString(Charsets.ISO_8859_1) }
        val pair = store.write { db -> Both(db, me, phone) }
        val late = MessagesRules.editWindowMs + 1000u
        store.write { db ->
            val _ = db
            val _ = pair.ben(1, 5, BodyEncoder.editText(client(2), "quinceorchard"), late = late)
            val _ = pair.ben(3, 6, BodyEncoder.editText(client(4), "walnutlantern"))
        }
        assertTrue(isThere("quinceorchard") && isThere("walnutlantern"))
        suspend fun wiping(work: StoreLedger.() -> Unit) = store.write({ ledger: StoreLedger -> ledger.hasRemoved }) { db ->
            val chat = checkNotNull(db.long("SELECT id FROM conversation WHERE kind = 1"))
            StoreLedger(db, chat, OwnIdentity(me, phone, "me", "Me"), bodies, 0).also(work)
        }
        val _ = wiping { val _ = take(pair.arrival(ben, account(21), client(2), 1u, BodyEncoder.text("one"))) }
        assertFalse(isThere("quinceorchard"), "it came too late")
        val _ = wiping { delete(ben, client(4)) }
        assertFalse(isThere("walnutlantern"), "its message was deleted")
        store.close()
    }

    /** Only a message that did not open leaves a bubble, and none in a chat that was deleted. The row of the failure stays all the same. */
    @Test fun notEveryRowThatDoesNotOpenIsShown() = cases { db, pair ->
        assertFalse(pair.takeUndecryptable(ben, account(21), client(1), 1u, isMessage = false))
        assertTrue(pair.takeUndecryptable(ben, account(21), client(2), 2u))
        // Its own effect does not take the bubble away.
        assertEquals("Parked", pair.ben(2, 2, BodyEncoder.editText(client(9), "x")))
        assertEquals(4L, db.long("SELECT kind FROM message"))
        // What acts on it finds it: words that nobody can read cannot be edited, and it can be taken back, for good.
        assertEquals("Dropped", pair.ben(3, 3, BodyEncoder.editText(client(2), "x")))
        assertEquals("Applied", pair.ben(4, 4, BodyEncoder.unsend(client(2), 2u)))
        val _ = pair.deleteConversation()
        assertFalse(pair.takeUndecryptable(ben, account(21), client(5), 9u))
        assertTrue(pair.takeUndecryptable(ben, account(21), client(5), 1u, chat = two), "the same row in another chat is another loss")
        assertEquals(4L, db.long("SELECT count(*) FROM receive_failure"))
        val plan = db.fetchAll("EXPLAIN QUERY PLAN SELECT 1 FROM receive_failure WHERE sender_account = 'a' AND sender_device = 'b' AND client_id = x'01'") { it.text(3)!! }.single()
        assertTrue("android_receive_failure_on_sender" in plan, plan)
        pair.compare("closed")
    }

    /** A message brings a deleted chat back, without what was cleared, and a resend leaves nothing but that it was here. */
    @Test fun aMessageBringsAChatBack() = cases { db, pair ->
        val _ = pair.ben(1, 1, BodyEncoder.text("one"))
        assertEquals(1uL, pair.deleteConversation())
        val resend = """{"t":"resend_request","targets":["${client(1).uuidString}"]}""".toByteArray()
        assertEquals("Applied", pair.ben(2, 2, resend))
        assertEquals(3L, db.long("SELECT state FROM conversation WHERE kind = 1"))
        assertEquals("Applied", pair.ben(3, 3, BodyEncoder.text("again")))
        assertEquals(listOf("again") to 0L, db.bodies() to db.long("SELECT state FROM conversation WHERE kind = 1"))
        pair.compare("back")
    }

    /** As the shipped iPhone does it, and not its ledger in memory. An unsend and a reaction count whatever they say of their time. */
    @Test fun anEditOlderThanItsMessageIsRefused() = cases { db, pair ->
        val _ = pair.ben(1, 1, BodyEncoder.text("one"), late = 1u)
        val message = client(1, 1u)
        assertEquals("Dropped", pair.ben(2, 2, BodyEncoder.editText(message, "two")))
        assertEquals(listOf("one"), db.texts("SELECT body FROM message WHERE edit_count = 0"))
        assertEquals("Applied", pair.ben(3, 3, BodyEncoder.reaction(message, ben, "\uD83D\uDC4D", false)))
        assertEquals("Dropped", pair.ben(4, 3, BodyEncoder.reaction(message, ben, "\uD83D\uDE02", false)), "of two at one place the first stands")
        assertEquals("Applied", pair.ben(5, 4, BodyEncoder.unsend(message, 1u)))
    }

    /** What is on its way to a message that is unsent: only what the server may have already stays, and without its words. */
    @Test fun anUnsendTakesTheWordsOfWhatIsOnItsWay() = cases { db, pair ->
        pair.send(client(1), BodyEncoder.text("one"), start)
        pair.seal(client(1))
        for (n in 2..4) pair.sendEffect(client(n), OutboxKind.Edit, me, client(1))
        pair.seal(client(3))
        pair.seal(client(4))
        pair.answer(client(4), Answer.Accepted(1u))
        pair.unsend(client(5), client(1))
        pair.compare("unsent")
        assertEquals(listOf(1L to 1L, 3L to 0L, 4L to 0L, 5L to 1L), db.fetchAll("SELECT client_id, length(content) FROM outbox ORDER BY client_id") {
            val id = checkNotNull(ID16.of(checkNotNull(it.blob(0))))
            (1L..5L).single { n -> client(n.toInt()) == id } to it.long(1)
        })
        // Its own copy says where it stood, and it stays unsent.
        assertEquals("Applied", pair.take(me, phone, client(1), 1u, BodyEncoder.text("one")))
        assertEquals(listOf(1L, 4L), db.fetchOne("SELECT seq, state FROM message") { listOf(it.long(0), it.long(1)) })
        pair.compare("copied")
    }

    /** A kind of a later version is shown when it says that it is a message, and otherwise it is only noted. */
    @Test fun onlyAMessageOfALaterVersionIsShown() = cases { db, pair ->
        val body = """{"t":"later","x":1}""".toByteArray()
        fun take(n: Int, kind: EnvelopeClass) = pair.store { take(Arrival(envelope(ben, account(21), client(n), body, kind = kind), bodies.read(body), n.toULong(), 0u)) }
        assertEquals(IngestOutcome.Applied, take(1, EnvelopeClass.Control))
        assertEquals(0L to 1L, db.long("SELECT count(*) FROM message") to db.long("SELECT count(*) FROM replay"))
        assertEquals(IngestOutcome.Applied, take(2, EnvelopeClass.Message))
        assertEquals(1L, db.long("SELECT count(*) FROM message WHERE kind = 5"))
    }

    /** "Your code was scanned" is no message: nothing of it shows, and a chat that was deleted stays so (`MessagesEngine+Apply.swift` 122 and 297 to 302). The nonces are those of `met.json`. */
    @Test fun aScannedCodeLeavesNoMessage() = cases { db, pair ->
        fun met(nonce: String) = """{"n":"$nonce","t":"met"}""".toByteArray()
        fun chat() = db.fetchOne("SELECT state, ingest_seq, last_seq, cleared_seq FROM conversation WHERE kind = 1") { r -> List(4) { r.long(it) } }
        val _ = pair.ben(1, 1, BodyEncoder.text("one"))
        assertEquals("Applied", pair.ben(2, 2, met("BckpETAyx2-Wc5IwrYNCdg")))
        assertEquals(listOf(0L, 2L, 1L, 0L) to listOf("one"), chat() to db.bodies())
        assertEquals(2uL, pair.deleteConversation())
        assertEquals("Applied", pair.ben(3, 3, met("BckpETAyx2-Wc5IwrYNCdg")))
        assertEquals("Duplicate", pair.ben(3, 3, met("BckpETAyx2-Wc5IwrYNCdg")))
        assertEquals(listOf(3L, 3L, 1L, 2L) to emptyList<String?>(), chat() to db.bodies())
        assertEquals(3L, db.long("SELECT count(*) FROM replay"))
        // With no code in it, it is a message of a later version like any other.
        for ((n, bad) in listOf(4 to "BckpETAyx2-Wc5IwrYNCd", 5 to "BckpETAyx2-Wc5IwrYNCdgA")) assertEquals("Applied", pair.ben(n, n, met(bad)))
        assertEquals(listOf(0L, 5L, 5L, 2L), chat())
        assertEquals(listOf(5L, 5L), db.fetchAll("SELECT kind FROM message") { it.long(0) })
    }

    /**
     * `recordFailure` (`+Receive.swift` 1647 to 1691) makes the placeholder and touches nothing that waits: an edit that came first is still there when the message opens after all.
     * It is applied as the message opens.
     */
    @Test fun whatWaitedOutlivesAPlaceholder() = cases { db, pair ->
        fun waits() = db.long("SELECT count(*) FROM pending_effect")
        assertEquals("Parked", pair.ben(1, 1, BodyEncoder.editText(client(2), "new words")))
        assertEquals("Parked", pair.ben(3, 2, BodyEncoder.reaction(client(2), ben, "\uD83D\uDC4D", false)))
        assertTrue(pair.takeUndecryptable(ben, account(21), client(2), 3u))
        assertEquals(listOf(2L, 0L, 4L), listOf(waits(), db.long("SELECT count(*) FROM reaction"), db.long("SELECT kind FROM message")))
        assertEquals("Applied", pair.ben(2, 3, BodyEncoder.text("old words")))
        assertEquals(listOf("new words") to listOf("old words"), db.bodies() to db.texts("SELECT body FROM message_edit"))
        assertEquals(listOf(0L, 1L, 1L, 1L), listOf(waits(), db.long("SELECT count(*) FROM reaction"), db.long("SELECT edit_count FROM message"), db.long("SELECT last_effect_seq FROM message")))
        // One that takes it back waits too.
        assertEquals("Parked", pair.ben(4, 4, BodyEncoder.unsend(client(5), 5u)))
        assertTrue(pair.takeUndecryptable(ben, account(21), client(5), 5u))
        assertEquals(1L to 3L, waits() to db.long("SELECT state FROM message WHERE seq = 5"))
        assertEquals("Applied", pair.ben(5, 5, BodyEncoder.text("never read")))
        assertEquals(listOf("new words", null) to 0L, db.bodies() to waits())
        // Taken back before it opens: the words that waited for it go with it.
        assertEquals("Parked", pair.ben(6, 6, BodyEncoder.editText(client(7), "never shown")))
        assertTrue(pair.takeUndecryptable(ben, account(21), client(7), 7u))
        assertEquals("Applied", pair.ben(8, 8, BodyEncoder.unsend(client(7), 7u)))
        assertEquals(0L, waits())
        assertEquals("Dropped", pair.ben(7, 7, BodyEncoder.text("nor this")))
        assertEquals(listOf("new words", null, null), db.bodies())
    }

    /** The copy of a message that this phone sent for somebody whom the message had left out is no message of its own. */
    @Test fun aCopyForSomebodyLeftOutIsNoMessage() = cases { db, pair ->
        pair.send(client(1), BodyEncoder.text("one"), start)
        db.execute("INSERT INTO message_exclusion (message_id, contact_id, copy_client_id) SELECT m.id, c.id, ? FROM message m, contact c WHERE c.handle = 'ben'", arguments(client(2).bytes))
        assertEquals(IngestOutcome.Dropped, pair.store { take(pair.arrival(me, phone, client(2), 1u, BodyEncoder.text("one"))) })
        assertEquals(1L, db.long("SELECT count(*) FROM message"))
    }

    /** Up to the last place that this phone knows of, an answer's too, and never back to before what is deleted already. */
    @Test fun aChatIsDeletedUpToItsLastPlace() = cases { db, pair ->
        pair.send(client(1), BodyEncoder.text("one"), start)
        pair.answer(client(1), Answer.Accepted(5u))
        pair.delete(me, client(1))
        assertEquals(5uL, pair.deleteConversation())
        val _ = pair.take(me, tablet, client(2), 1u, BodyEncoder.syncDelete(group, 9u, account(77)), two)
        // As shipped (`+Actions.swift`, `deleteConversation`): what it says and writes down is the last place known here, also when more is cleared already.
        assertEquals(5uL, pair.deleteConversation())
        assertEquals(9L, db.long("SELECT cleared_seq FROM conversation WHERE kind = 1"))
        assertEquals(listOf(5L, 5L, 9L), db.fetchAll("SELECT through FROM chat_delete ORDER BY through") { it.long(0) })
        pair.compare("deleted")
    }

    /** A group that this person left stays one that was left, whoever of the account deletes it; a request that is deleted is refused. */
    @Test fun aDeletedChatIsLeftOrRefused() = cases { db, pair ->
        fun state() = db.fetchOne("SELECT state, accept_refused, accept_owed FROM conversation WHERE kind = 1") { listOf(it.long(0), it.long(1), it.long(2)) }
        for ((n, state) in listOf(2L, 1L, 2L, 1L).withIndex()) {
            db.execute("UPDATE conversation SET state = ?, accept_refused = 0, accept_owed = 1", arguments(state))
            if (n < 2) { val _ = pair.store { deleteConversation(account(90 + n)) } } else pair.store { clearThrough(50L + n, account(90 + n)) }
            assertEquals(if (state == 2L) listOf(2L, 0L, 1L) else listOf(3L, 1L, 0L), state(), "$n")
        }
    }

    /** A receipt belongs to no message, and goes with its conversation all the same. */
    @Test fun aDeletedConversationSendsNothingMore() = cases { db, pair ->
        db.execute("INSERT INTO outbox (client_id, conversation_id, kind, content, state, next_attempt_at, created_at) SELECT x'01', id, 4, x'01', 1, 0, 0 FROM conversation WHERE kind = 1")
        assertEquals(0uL, pair.deleteConversation())
        assertEquals(0L, db.long("SELECT count(*) FROM outbox"))
    }

    private inner class Walk(private val seed: Int, db: Database) {
        private val dice = Random(seed)
        private val senders = listOf(me to phone, me to tablet, ben to account(21), ben to account(22), account(3) to account(31))
        private val pair = Both(db, me, phone)
        private var made = 0
        private val seqs = hashMapOf(group to 0uL, two to 0uL)
        private val done = ArrayList<String>()

        private fun id(at: ULong) = Identifiers.clientID(at, 0, (++made).toULong())
        /** Few, so that they meet, and in both chats. */
        private val messages = MutableList(8) { id(start - (it * 1000).toULong()) }
        private val used = ArrayList<ID16>()
        private val times = listOf(0uL, 1uL, MessagesRules.editWindowMs, MessagesRules.editWindowMs + 8000u, MessagesRules.unsendAcceptWindowMs, MessagesRules.unsendAcceptWindowMs + 8000u)
            .map { start + it } + (start - 3500u)

        private fun place(chat: ID16): ULong {
            val seq = seqs.getValue(chat)
            if (dice.nextInt(4) == 0) return dice.nextLong(1, seq.toLong() + 3).toULong()
            return (seq + dice.nextInt(1, 3).toUInt()).also { seqs[chat] = it }
        }

        /** Words that begin with a name, sometimes said to be one. */
        private fun words(what: String) = "Ben $what ${++made}"
        private fun ranges() = if (dice.nextInt(3) > 0) emptyList() else listOf(MentionRange(senders.random(dice).first, 0, 3))

        private fun message(): ByteArray = when (dice.nextInt(9)) {
            0, 1 -> BodyEncoder.text(words("says"), ranges = ranges())
            2 -> BodyEncoder.text("hello @ben ${++made}", listOf(ben))
            3, 4 -> BodyEncoder.card(CardData("https://example.com/a"), if (dice.nextBoolean()) words("look") else null)
            5 -> BodyEncoder.card(CardData("https://example.com/a", "Title ${++made}", "caption"), null)
            6 -> BodyEncoder.file(FileRef(account(5), zeros, zeros, 5u, "application/pdf", "a.pdf", 9u), words("mine"))
            7 -> """{"t":"later","x":1}""".toByteArray()
            else -> """{"n":"${"x".repeat(listOf(21, 22, 22).random(dice))}","t":"met"}""".toByteArray()
        }

        private fun effect(target: ID16): ByteArray = when (dice.nextInt(12)) {
            0, 1, 2 -> BodyEncoder.editText(target, words("edits"), ranges())
            3, 4 -> {
                val address = if (dice.nextInt(4) == 0) "https://example.com/b" else "https://example.com/a"
                val more = listOf("", ",\"title\":\"New ${++made}\"", ",\"author\":\"New ${++made}\"", ",\"handle\":\"new\"").random(dice)
                """{"t":"edit","target":"${target.uuidString}","mode":"card_data","url":"$address"$more}""".toByteArray()
            }
            5 -> BodyEncoder.unsend(target, 1u)
            6, 7, 8 -> BodyEncoder.reaction(target, senders.random(dice).first, listOf("\uD83D\uDC4D", "\uD83D\uDE02").random(dice), dice.nextInt(3) == 0)
            9 -> {
                val chat = listOf(group, two, account(102)).random(dice)
                val through = dice.nextLong(0, (seqs[chat] ?: 0uL).toLong() + 3).toULong()
                if (dice.nextInt(3) > 0) BodyEncoder.typing(true)
                else if (dice.nextInt(4) == 0) """{"t":"sync","op":"delete_conversation","conversation_id":"${chat.uuidString}","through_seq":$through}""".toByteArray()
                else BodyEncoder.syncDelete(chat, through, account(77 + dice.nextInt(4)))
            }
            10 -> BodyEncoder.profile("Ben")
            else -> """{"t":"resend_request","targets":["${target.uuidString}"]}""".toByteArray()
        }

        private fun step(): String {
            val chat = if (dice.nextInt(3) == 0) two else group
            val target = messages.random(dice)
            val (from, device) = senders.random(dice)
            when (dice.nextInt(21)) {
                in 0..5 -> return "message ${pair.take(from, device, target, place(chat), message(), chat)}"
                in 6..11 -> {
                    val client = if (used.isNotEmpty() && dice.nextInt(4) == 0) used.random(dice) else id(times.random(dice)).also { used += it }
                    val body = effect(target)
                    return "effect ${body.decodeToString()} ${pair.take(from, device, client, place(chat), body, chat)}"
                }
                12, 13 -> {
                    val client = if (dice.nextBoolean()) target else id(start).also { used += it }
                    return "no opening ${pair.takeUndecryptable(from, device, client, place(chat), dice.nextInt(6) > 0, chat)}"
                }
                14 -> { pair.send(target, message(), checkNotNull(Identifiers.clientIDTimestamp(target)), chat); return "send" }
                15 -> {
                    val client = id(start).also { used += it }
                    if (dice.nextInt(3) == 0) pair.unsend(client, target, chat)
                    else pair.sendEffect(client, listOf(OutboxKind.Edit, OutboxKind.Reaction, OutboxKind.Other).random(dice), from, target, chat)
                    return "own effect"
                }
                16 -> { pair.seal((messages + used).random(dice)); return "seal" }
                17, 18 -> {
                    val client = pair.judge.outbox.keys.sortedBy { it.uuidString }.randomOrNull(dice) ?: return "nothing"
                    val answer = when (dice.nextInt(6)) {
                        0, 1 -> Answer.Accepted(place(chat))
                        2 -> Answer.IdReused(place(chat))
                        3 -> Answer.Refused
                        4 -> Answer.Expired
                        else -> Answer.Reseal
                    }
                    pair.answer(client, answer)
                    // An effect that is on its way to it keeps the old name in the judge, and in the store it goes along: Retry is M5.4's.
                    if (dice.nextBoolean() && pair.judge.outbox.values.none { it.target?.client == client }) {
                        val new = id(start)
                        pair.retry(client, new)
                        if (new in pair.judge.outbox) messages += new
                    }
                    return "answer $answer"
                }
                19 -> { pair.setSnapshot(from, target, dice.nextLong(0, seqs.getValue(chat).toLong() + 1), chat); return "snapshot" }
                else -> {
                    if (dice.nextInt(6) == 0) pair.deleteConversation(chat) else pair.delete(from, target, chat)
                    return "delete"
                }
            }
        }

        fun go() = repeat(60) {
            done += try { step() } catch (error: AssertionError) { throw AssertionError("seed $seed after ${done.joinToString("; ")}: ${error.message}", error) }
            pair.compare("seed $seed: ${done.joinToString("; ")}")
        }
    }

    @Test fun anyOrderEndsAsShipped() = withStore { store ->
        val seeds = Integer.getInteger("plain.walkSeeds", 500)
        val first = Integer.getInteger("plain.walkFrom", 0)
        for (seed in first until first + seeds) store.write { db -> Walk(seed, db).go() }
    }
}
