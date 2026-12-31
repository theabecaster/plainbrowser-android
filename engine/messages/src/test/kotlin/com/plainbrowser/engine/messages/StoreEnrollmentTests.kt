package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.MessagesRules
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** A device whose key is lost comes back as a new one and keeps the store of its account (MS-183; the iPhone's "a returning device keeps its history"). */
class StoreEnrollmentTests {
    private val ana = ID16(1u, 1u)
    private val old = ByteArray(32) { 1 }
    private val new = ByteArray(32) { 2 }
    private val now = 100.days.inWholeMilliseconds
    private fun device(hash: ByteArray = new, account: ID16 = ana, hasJoinedKey: Boolean = false) = NewDevice(
        account, ID16(9u, 9u), hash, "ana2", 7, 4, listOf(NewPrekey(byteArrayOf(5), byteArrayOf(6), 10, 20)), hasJoinedKey,
    )

    private fun Database.message(id: Long, seq: Long?, at: Long?, kind: Long = 0) = execute(
        """
        INSERT INTO message (id, conversation_id, author_id, client_id, seq, sort_key, membership_version, sent_at, server_at, kind, state, body)
        VALUES (?, 1, (SELECT self_contact_id FROM account), ?, ?, ?, 1, 0, ?, ?, 1, ?)
        """,
        arguments(id, byteArrayOf(id.toByte()), seq, id, at, kind, "text $id"),
    )

    /** What the device before left: messages, one that waits, one on its way, one that failed, a draft, and all that was its own. */
    private fun fill(db: Database) {
        enroll(db, NewDevice(ana, ID16(8u, 8u), old, "ana", 7, 3, listOf(NewPrekey(byteArrayOf(1), byteArrayOf(2), 0, 1)), false), 1) {}
        db.execute("UPDATE account SET queue_committed = 50, queue_acked = 49, read_receipts = 0")
        db.execute("INSERT INTO conversation (id, server_id, kind, state, last_activity_at, created_at) VALUES (1, 'c', 0, 1, 0, 0)")
        val edge = now - 35.days.inWholeMilliseconds
        for ((id, at) in listOf(1L to edge - 1, 2L to edge, 3L to now)) db.message(id, seq = id, at = at)
        for (kind in 1L..5L) db.message(10 + kind, seq = 10 + kind, at = now, kind = kind)
        for ((id, state) in listOf(20L to 1L, 21L to 2L, 22L to 3L)) {
            db.message(id, seq = null, at = if (id == 20L) now else null)
            db.execute("UPDATE message SET state = ? WHERE id = ?", arguments(if (state == 3L) 2L else 0L, id))
            db.execute(
                "INSERT INTO outbox (client_id, conversation_id, message_id, kind, content, bundle, state, next_attempt_at, created_at) VALUES (?, 1, ?, 0, ?, ?, ?, 0, 0)",
                arguments(byteArrayOf(id.toByte()), id, "text $id".toByteArray(), if (state == 1L) null else byteArrayOf(9), state),
            )
        }
        db.execute("INSERT INTO draft (conversation_id, body, updated_at) VALUES (1, 'a draft', 0)")
        db.execute("INSERT INTO history_out VALUES (?, ?, 0)", arguments(byteArrayOf(1), byteArrayOf(1)))
        db.execute("INSERT INTO replay VALUES ('b', 'd', ?, 0)", arguments(byteArrayOf(1)))
        db.execute(
            "INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (1, 1, 'c', 'b', 'd', ?, 0, ?, 0)",
            arguments(byteArrayOf(1), byteArrayOf(1)),
        )
        db.execute("INSERT INTO held_commit (queue_number, seq, conversation_server_id, actor_account, change, received_at) VALUES (1, 1, 'c', 'b', ?, 0)", arguments(byteArrayOf(1)))
        for (key in listOf("history.cursor", "history.floor", "other")) db.execute("INSERT INTO engine_value VALUES (?, ?)", arguments(key, byteArrayOf(3)))
        db.execute("INSERT OR REPLACE INTO engine_value VALUES ('history.resend-deletions', ?)", arguments(byteArrayOf(0)))
    }

    private fun Database.all(sql: String) = fetchAll(sql) { row -> (0 until row.columnCount).joinToString(" ") { if (row.isNull(it)) "-" else row.text(it)!! } }

    /** The unsent messages and the draft, as a person has them. */
    private fun mine(db: Database) = db.all("SELECT m.body, o.content FROM outbox o JOIN message m ON m.id = o.message_id ORDER BY m.id") + db.all("SELECT body FROM draft")
    private val kept = listOf("text 20 text 20", "text 21 text 21", "text 22 text 22", "a draft")

    /** Line by line, what the iPhone's `enroll` does with the store that it finds. */
    @Test fun aNewDeviceTakesTheStoreOver() = withStore { store ->
        store.write(body = ::fill)
        val before = checkNotNull(store.read { it.long("SELECT beginning FROM android_queue") })
        store.write { enroll(it, device(), now) {} }
        store.read { db ->
            assertEquals(listOf("${ana.uuidString} ${ID16(9u, 9u).uuidString} ana2 7 4 0 0 1"), db.all("SELECT account_id, device_id, handle, member_number, device_list_version, queue_committed, queue_acked, created_at FROM account"))
            assertEquals(new.toList(), db.fetchOne("SELECT device_key_hash FROM account") { it.blob(0) }!!.toList())
            assertEquals(listOf("0"), db.all("SELECT read_receipts FROM account"), "a choice of the person's stays")
            assertEquals(listOf("ana2 1"), db.all("SELECT handle, state FROM contact"))
            assertEquals(kept, mine(db))
            // The one that waited goes, and no seal of the old device is left. The one on its way may have arrived: it waits for the person.
            assertEquals(listOf("1 - - 0", "3 - plain.may_have_arrived 2", "3 - - 2"), db.all("SELECT o.state, o.bundle, o.last_error, m.state FROM outbox o JOIN message m ON m.id = o.message_id ORDER BY o.id"))
            // The numbers of another queue: what was removed in the one before was removed before all of it.
            assertEquals(before + 1, db.long("SELECT beginning FROM android_queue"))
            assertEquals(listOf(0L, 0L, 1L, 1L, 11L), listOf("held_envelope", "held_commit", "history_out", "replay", "message").map { db.long("SELECT count(*) FROM $it") })
            assertEquals(listOf("history.resend-deletions 01", "other 03"), db.all("SELECT key, hex(value) FROM engine_value ORDER BY key"))
            // From 35 days before now, and only texts, files and cards that were sent.
            assertEquals(listOf("2", "3", "12", "15"), db.all("SELECT message_id FROM history_seed ORDER BY message_id"))
            assertEquals(listOf("05 06 10 20 0 ${20 + MessagesRules.prekeyHardDeleteMs.toLong()}"), db.all("SELECT hex(prekey_id), hex(public_key), not_before, not_after, state, delete_by FROM own_prekey"))
        }
    }

    /** The words that waited were the old device's to open. They go from the files too, and whoever writes is told so. */
    @Test fun whatWaitedGoesFromTheFiles() = withStoreFolder { folder ->
        val store = MessagesStore.open(folder)
        fun isThere() = folder.walk().filter(File::isFile).any { "secretword" in it.readText(Charsets.ISO_8859_1) }
        store.write { fill(it); it.execute("UPDATE held_envelope SET plaintext = ?", arguments("secretword".toByteArray())) }
        assertTrue(isThere())
        for (expected in listOf(true, false)) {
            var wipes = false
            store.write(Write.WIPING) { enroll(it, device(), now) { wipes = true } }
            assertEquals(expected, wipes)
        }
        assertTrue(!isThere())
        store.close()
    }

    /** What may have arrived, by kind, by the state of its row and by that of its message. Only a message waits for the person: whatever else goes again does nothing twice. */
    @Test fun aMessageThatMayHaveArrivedIsNotSentByItself() = withStore { store ->
        store.write { db ->
            fill(db)
            db.execute("DELETE FROM outbox")
            for ((id, row) in listOf("0 2 0 -", "0 3 2 no_answer", "0 3 2 refused", "0 1 0 -", "0 2 4 -", "0 5 1 -", "1 2 0 -", "1 2 1 -", "2 2 1 -", "3 2 1 -").withIndex()) {
                val (kind, state, message, error) = row.split(" ")
                db.message(100L + id, seq = null, at = null)
                db.execute("UPDATE message SET state = ? WHERE id = ?", arguments(message.toLong(), 100L + id))
                db.execute(
                    "INSERT INTO outbox (client_id, conversation_id, message_id, kind, content, bundle, state, last_error, next_attempt_at, created_at) VALUES (?, 1, ?, ?, ?, ?, ?, ?, 0, 0)",
                    arguments(byteArrayOf(9, id.toByte()), 100L + id, kind.toLong(), byteArrayOf(1), byteArrayOf(9), state.toLong(), error.takeIf { it != "-" }),
                )
            }
        }
        store.write { enroll(it, device(), now) {} }
        val may = MAY_HAVE_ARRIVED
        assertEquals(
            listOf("0 3 2 $may", "0 3 2 $may", "0 3 2 refused", "0 1 0 -", "0 1 4 -", "0 5 1 -", "1 1 0 -", "1 1 1 -", "2 1 1 -", "3 1 1 -"),
            store.read { it.all("SELECT o.kind, o.state, m.state, o.last_error FROM outbox o JOIN message m ON m.id = o.message_id ORDER BY o.id") },
        )
        assertEquals(0L, store.read { it.long("SELECT count(*) FROM outbox WHERE bundle IS NOT NULL") })
    }

    /**
     * The queue puts a message back "to be sealed" after a try without an answer, and the word of that try stays until the server has answered. The phone loses its device then: the message
     * still waits for the person. The same after Retry, and after a second new device. Without a word it was never sent, or the server has refused it, and it goes again.
     */
    @Test fun whatMayHaveArrivedIsKnownThroughAPuttingBack() = withStore { store ->
        store.write { db ->
            fill(db)
            db.execute("DELETE FROM outbox")
            for ((id, row) in listOf("0 no_answer", "0 $MAY_HAVE_ARRIVED", "0 -", "0 request_pending", "3 no_answer").withIndex()) {
                val (kind, error) = row.split(" ")
                db.message(100L + id, seq = null, at = null)
                db.execute("UPDATE message SET state = 0 WHERE id = ?", arguments(100L + id))
                db.execute(
                    "INSERT INTO outbox (client_id, conversation_id, message_id, kind, content, state, attempts, last_error, next_attempt_at, created_at) VALUES (?, 1, ?, ?, ?, 1, 1, ?, 0, 0)",
                    arguments(byteArrayOf(9, id.toByte()), 100L + id, kind.toLong(), byteArrayOf(1), error.takeIf { it != "-" }),
                )
            }
        }
        val may = MAY_HAVE_ARRIVED
        for (n in 1..2) {
            store.write { enroll(it, device(), now) {} }
            assertEquals(
                listOf("0 3 2 $may", "0 3 2 $may", "0 1 0 -", "0 1 0 request_pending", "3 1 0 no_answer"),
                store.read { it.all("SELECT o.kind, o.state, m.state, o.last_error FROM outbox o JOIN message m ON m.id = o.message_id ORDER BY o.id") },
                "device $n",
            )
        }
    }

    /** With a key that a scan brought, nothing of this phone's past goes up. */
    @Test fun aJoinedKeySeedsNothing() = withStore { store ->
        store.write(body = ::fill)
        store.write { it.execute("INSERT INTO history_seed VALUES (1)") }
        store.write { enroll(it, device(hasJoinedKey = true), now) {} }
        assertEquals(0L, store.read { it.long("SELECT count(*) FROM history_seed") })
        assertEquals(kept, store.read(::mine))
    }

    @Test fun anotherAccountTakesNothingOver() = withStore { store ->
        store.write(body = ::fill)
        val before = store.read { it.all("SELECT * FROM account") }
        val _ = assertThrows<StoreOfAnotherAccount> { runBlocking { store.write { enroll(it, device(account = ID16(2u, 2u)), now) {} } } }
        assertEquals(before, store.read { it.all("SELECT * FROM account") })
        assertEquals(1L, store.read { it.long("SELECT count(*) FROM contact") })
    }

    /** A phone whose process has ended. Its key is the one that the session names, or an old one, or none. */
    private suspend fun enrolledBefore(root: File, phonesKey: String) {
        val folder = root.resolve("Messages")
        DeviceKey().use { first ->
            sessionFile(folder).write(StoredSession(ana, 7u, 0u, "email", handle = "ana", device = ID16(8u, 8u), deviceKeyHash = first.hash, isEnrolled = true))
            val store = MessagesStore.open(folder)
            store.write { fill(it); it.execute("UPDATE account SET device_key_hash = ?", arguments(first.hash.raw)) }
            store.close()
            if (phonesKey == "the named one") KeyFile(folder).save(first)
        }
        if (phonesKey == "an older one") DeviceKey().use { KeyFile(folder).save(it) }
    }

    /** What a start does (MS-183). [at] is told before each step, where the process may end. */
    private suspend fun start(root: File, at: (String) -> Unit): Bytes32 {
        val folder = root.resolve("Messages")
        val messages = phone(folder)
        messages.settle(now)
        val session = messages.signedIn()!!
        if (messages.stored(session).isEnrolled) try {
            messages.open(session).retire()
            return messages.stored(session).deviceKeyHash!!
        } catch (_: NotEnrolled) {
        }
        at("before it is said")
        val underWay = messages.enrollment(session) ?: run {
            messages.beginEnrollment(session, ID16(9u, 9u), "attempt")
            messages.enrollment(session)!!
        }
        // Here the server takes the device in, with this key.
        val published = underWay.deviceKeyHash!!
        assertEquals(published, KeyFile(folder).hash)
        val store = messages.openToEnroll(session, "attempt")
        store.write { db ->
            db.trace { at("in the store: ${it.sql}") }
            enroll(db, device(published.raw), now) {}
            at("before the commit")
        }
        store.write { it.trace(null) }
        at("before the end is said")
        messages.endEnrollment(session, "attempt")
        at("after all")
        store.retire()
        return published
    }

    private fun harm(root: File) {
        for (end in listOf("", "-wal")) root.resolve("Messages/messages.sqlite$end").writeText("no database, ".repeat(500))
        root.resolve("Messages/damaged-starts").writeText("2")
    }

    /**
     * On the way to a new key the process ends after each step: with the key lost, with an older one here, and with the very key of a store that is damaged. What was not sent
     * is there every time, but for the damaged store, and the key that the server gets is never the one of before.
     */
    @Test fun noKillOnTheWayToANewKeyCostsAMessage() {
        for ((phonesKey, isDamaged) in listOf("none" to false, "an older one" to false, "the named one" to true)) withStoreFolder { folder ->
            val root = folder.resolve("phone")
            enrolledBefore(root, phonesKey)
            if (isDamaged) harm(root)
            val before = KeyFile(root.resolve("Messages")).hash
            val copies = LinkedHashMap<String, File>()
            fun at(why: String) {
                val place = folder.resolve("kill-${copies.size}")
                assertTrue(root.copyRecursively(place))
                copies["$phonesKey, ${copies.size} $why"] = place
            }
            diskWatch = { step, file -> if (file.startsWith(root)) at("$step ${file.name}") }
            try { val _ = start(root, ::at) } finally { diskWatch = null }
            assertTrue(copies.size > 25, "${copies.keys}")
            for ((why, place) in copies) {
                val published = start(place) { }
                assertNotEquals(before, published, why)
                val messages = phone(place.resolve("Messages"))
                val store = messages.open(messages.signedIn()!!)
                assertEquals(if (isDamaged) emptyList() else kept, store.read(::mine), why)
                assertEquals(0L, store.read { it.long("SELECT count(*) FROM outbox WHERE bundle IS NOT NULL") }, why)
                store.retire()
            }
        }
    }

    /** The disk is full, or takes nothing, at any one step of the way. The error is said, and the next start gets there with everything. */
    @Test fun aDiskThatRefusesAtAnyStepCostsNoMessage() {
        for ((phonesKey, isDamaged) in listOf("none" to false, "an older one" to false, "the named one" to true)) {
            var at = 0
            var isThrough = false
            while (!isThrough) withStoreFolder { folder ->
                val root = folder.resolve("phone")
                enrolledBefore(root, phonesKey)
                if (isDamaged) harm(root)
                val before = KeyFile(root.resolve("Messages")).hash
                var count = 0
                var isThrown = false
                fun step(isOfTheDisk: Boolean = true) {
                    if (count++ == at) { isThrown = true; if (isOfTheDisk) throw IOException("no room") else throw DatabaseException(ResultCode.FULL) }
                }
                diskWatch = { step, file -> if (file.startsWith(root) && step != DiskStep.Delete && step != DiskStep.SyncFolder) step() }
                val end = try {
                    runCatching { start(root) { why -> if ("in the store" !in why) step(isOfTheDisk = why != "before the commit") } }
                } finally {
                    diskWatch = null
                }
                isThrough = !isThrown
                // The leave of a copy to stay is the one thing whose failure is not said.
                assertTrue(isThrown == end.isFailure || isDamaged, "$phonesKey, $at: $end")
                val published = start(root) { }
                assertNotEquals(before, published, "$phonesKey, $at")
                val messages = phone(root.resolve("Messages"))
                val session = messages.signedIn()!!
                val store = messages.open(session)
                assertEquals(if (isDamaged) emptyList() else kept, store.read(::mine), "$phonesKey, $at")
                assertEquals(ID16(9u, 9u), messages.stored(session).device, "$phonesKey, $at")
                store.retire()
                at++
            }
            assertTrue(at > 10, "$at")
        }
    }

    /** Each beginning brings another key, whatever is here, and the store ends the enrollment only for the device that the session names. */
    @Test fun theStoreHasTheDeviceThatTheSessionNames() = withStoreFolder { folder ->
        val messages = phone(folder)
        val session = messages.signIn(ana)
        messages.beginEnrollment(session, ID16(8u, 8u), "one")
        val first = messages.stored(session).deviceKeyHash!!
        messages.beginEnrollment(session, ID16(8u, 8u), "one")
        val named = messages.stored(session).deviceKeyHash!!
        assertNotEquals(first, named)
        assertEquals(named, KeyFile(folder).hash)
        val _ = assertThrows<NotEnrolled>("no store is open") { runBlocking { messages.endEnrollment(session, "one") } }
        val store = messages.openToEnroll(session, "one")
        val _ = assertThrows<NotEnrolled>("the store is nobody's") { runBlocking { messages.endEnrollment(session, "one") } }
        store.write { enroll(it, device(first.raw), now) {} }
        val _ = assertThrows<NotEnrolled>("the store is the earlier key's") { runBlocking { messages.endEnrollment(session, "one") } }
        store.write { enroll(it, device(named.raw), now) {} }
        messages.endEnrollment(session, "one")
    }

    /** An enrollment is named by its attempt: whoever works for one that was begun before another opens, enrolls and ends nothing. */
    @Test fun onlyTheEnrollmentThatIsUnderWayGoesOn() = withStoreFolder { folder ->
        val messages = phone(folder)
        val session = messages.signIn(ana)
        for (none in listOf<suspend () -> Unit>({ val _ = messages.openToEnroll(session, "one") }, { messages.endEnrollment(session, "one") })) {
            val _ = assertThrows<NotEnrolled> { runBlocking { none() } }
        }
        messages.beginEnrollment(session, ID16(8u, 8u), "one")
        val first = messages.openToEnroll(session, "one")
        messages.beginEnrollment(session, ID16(9u, 9u), "two")
        val _ = assertThrows<StoreRetired> { runBlocking { first.write { } } }
        for (late in listOf<suspend () -> Unit>({ val _ = messages.openToEnroll(session, "one") }, { messages.endEnrollment(session, "one") })) {
            val _ = assertThrows<NotEnrolled> { runBlocking { late() } }
        }
        messages.letIn(session, messages.openToEnroll(session, "two"))
        messages.endEnrollment(session, "two")
        for (over in listOf<suspend () -> Unit>({ val _ = messages.openToEnroll(session, "two") }, { messages.endEnrollment(session, "two") })) {
            val _ = assertThrows<NotEnrolled> { runBlocking { over() } }
        }
        val _ = messages.open(session)
    }
}
