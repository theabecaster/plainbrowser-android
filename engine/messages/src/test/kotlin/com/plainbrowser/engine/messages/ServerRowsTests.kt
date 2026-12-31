package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.CommitOp
import com.plainbrowser.core.messagescore.CurrentKeys
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.KeyState
import com.plainbrowser.core.messagescore.Member
import com.plainbrowser.core.messagescore.MemberRole
import com.plainbrowser.core.messagescore.MembershipChain
import com.plainbrowser.core.messagescore.MembershipVerdict
import com.plainbrowser.core.messagescore.Place
import com.plainbrowser.core.messagescore.SignedAccept
import com.plainbrowser.core.messagescore.SignedCommit
import com.plainbrowser.core.messagescore.TrustChoice
import com.plainbrowser.core.messagescore.TrustEvent
import com.plainbrowser.core.messagescore.TrustMark
import java.io.File
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the server says of accounts and chats, and the commits of their members (docs/plan/05, MS-048 and 203), against the sequences of the iPhone's tests at the pin. */
internal class ServerRowsTests : RowsCase() {
    // Answers

    /** One question of the table: the answer to it that [key] names, and what stands in the store when the row has done what it is for. */
    private class Asked(val key: String, val isArray: Boolean = true, val done: suspend World.() -> String)

    /** Puts the last row of [question] into the queue. All before it is read. */
    private suspend fun World.asks(question: String): Asked {
        val chat = group()
        val new = List(3) { n -> Friend(account(4 + n)).also { people += it } }
        val members = "conversations/${chat.id.uuidString}"
        suspend fun World.version(expected: Long) = if (number("membership_version", chat) == expected) "done" else "without"
        suspend fun World.state() = when (number("state", chat)) { ChatState.ACTIVE -> "done"; ChatState.REQUEST -> "request"; else -> "without" }
        when (question) {
            "the next page of the queue" -> {
                for (friend in new) put(friend.head)
                return Asked("queue") { new.map { pins(it) != null }.let { has -> if (has.all { it }) "done" else if (has.any { it }) "passed" else "without" } }
            }
            "an acknowledgement" -> {
                put(ana.head)
                return Asked("queue/ack", isArray = false) { if (pins(ana) == null) "lost" else if (acked == last && db.read { it.long("SELECT queue_acked FROM account") } == last.toLong()) "done" else "without" }
            }
            "the lists before a new one" -> {
                put(ana.head); reads()
                repeat(4) { val _ = ana.publish(adding = 1) }
                put(ana.head)
                return Asked("history") { if (pins(ana)?.head == ana.head) "done" else "without" }
            }
            "all lists, for one that does not fit" -> {
                val _ = ana.publish(adding = 1)
                val other = ana.publish(adding = 1)
                put(ana.head); reads()
                val _ = ana.lists.removeLast()
                put(ana.publish(adding = 1))
                return Asked("history?after=0") { check(ana.head != other); if (pins(ana)?.head == ana.head) "done" else "without" }
            }
            "all lists, for the account's record" -> {
                val before = ana.key.publicKey
                val _ = ana.publish(adding = 1)
                val _ = ana.replaceKey()
                write("INSERT INTO engine_value (key, value) VALUES ('settings.record', ?)", """{"trust":{"${ana.id.uuidString}":{"key":${data(before.raw)}}}}""".toByteArray())
                put(chat, chat.create(1, ben, me, ana))
                fails["${ana.id.uuidString}/devices"] = isNone
                reads()
                fails.clear()
                put(ana.head)
                return Asked("history?after=0") { if (db.read { StorePins(it, this@asks.me.id, clock).entry(ana.id) }?.names(ana.key.publicKey) == true) "done" else "without" }
            }
            "the list of who signed in a gap" -> {
                put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(me.id, MemberRole.Member), Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Admin))))
                fails["${ben.id.uuidString}/devices"] = isNone
                reads()
                fails.clear()
                val _ = chat.invite(2, ben, new[0])
                put(chat, chat.invite(3, ana, new[1]))
                return Asked("${ben.id.uuidString}/devices", isArray = false) { version(3) }
            }
            "the earlier lists of who made a chat" -> {
                val old = ana.newest
                val _ = ana.publish(adding = 1); val _ = ana.publish(adding = 1); val _ = ana.publish(removing = setOf(old))
                put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(ana.id, MemberRole.Admin), Member(me.id, MemberRole.Member)), old))
                return Asked("history") { state() }
            }
            "the list of who accepted" -> {
                val two = two(ana)
                two.states[ana.id] = "request"
                fails["${ana.id.uuidString}/devices"] = isNone
                put(two, two.create(1, me, ana)); reads()
                fails.clear()
                accepted(two, ana, accept(two, ana))
                return Asked("${ana.id.uuidString}/devices", isArray = false) { if (number("accept_proven", two) == 1L) "done" else "without" }
            }
            "the lists of a new chat's members" -> {
                put(chat, chat.create(1, ana, me, new[0]))
                return Asked("${new[0].id.uuidString}/devices", isArray = false) { state() }
            }
            "the commits of a new chat" -> {
                val _ = chat.create(1, ana, ben)
                for (n in 0..1) { val _ = chat.invite(2 + n, ana, new[n]) }
                put(chat, chat.invite(4, ana, me))
                return Asked("commits?after=0") { state() }
            }
            "the commits in a gap" -> {
                put(chat, chat.create(1, ana, me)); reads()
                for (n in 0..2) { val _ = chat.invite(2 + n, ana, new[n]) }
                put(chat, chat.invite(5, ana, ben))
                return Asked("commits") { version(5) }
            }
            "the commits after the row", "the same, and somebody else is named" -> {
                showsToFormer = true
                if (question.startsWith("the same")) alsoNames = ana
                put(chat, chat.create(1, ana, me, ben))
                for (n in 0..1) { val _ = chat.invite(2 + n, ana, new[n]) }
                val _ = chat.remove(4, ana, me)
                return Asked("commits?after=0") { if (number("state", chat) == ChatState.LEFT) "done" else "without" }
            }
            "all commits, for ones that are broken" -> {
                put(chat, chat.create(1, ana, me)); reads()
                put(chat, chat.invite(2, ana, ben)); reads()
                write("UPDATE membership_change SET change = x'00' WHERE version = 2")
                val _ = chat.remove(3, ana, me)
                put(chat, chat.invite(4, ana, me))
                return Asked("commits?after=0") { version(4) }
            }
            "a new chat" -> {
                put(chat, chat.create(1, ana, me, ben))
                return Asked("=$members", isArray = false) { state() }
            }
            "a chat that this account is back in" -> {
                put(chat, chat.create(1, ana, me, ben)); reads()
                put(chat, chat.remove(2, ana, me)); reads()
                put(chat, chat.invite(3, ana, me))
                return Asked("=$members", isArray = false) { state() }
            }
            else -> error(question)
        }
    }

    /** The ways in which an answer can be of [kind]. */
    private fun World.answers(question: String, asked: Asked, kind: String): List<() -> Unit> {
        fun cut(does: (List<String>) -> List<String>) = listOf({ cuts[asked.key] = does })
        fun turn(does: (String) -> String) = listOf({ turns[asked.key] = does })
        fun fail(vararg errors: () -> ServerError) = errors.map { { fails[asked.key] = it } }
        val isChat = asked.key.startsWith("=")
        return when (kind) {
            "whole" -> listOf { }
            "short" -> if (isChat) listOf({ chats.last().unnamed += me.id }) else cut { it.take(1) }
            "hole" -> cut { all -> all.filterIndexed { n, _ -> n != 1 } }
            "empty" -> if (isChat) turn { it.replace(Regex("\"members\":\\[.*]"), "\"members\":[]") } else if (asked.isArray) cut { emptyList() } else turn { it.replace(Regex("\"list\":\\{[^}]*}"), "\"list\":null") }
            "unreadable" -> when {
                isChat || "ack" in asked.key || asked.key == "queue" -> turn { "{}" }
                "commits" in asked.key -> cut { it.unread(1) }
                asked.isArray -> cut { listOf(it[0], """{"dl":"AAAA","sig":"AAAA"}""") + it.drop(2) }
                else -> turn { it.replace(Regex("\"list\":\\{[^}]*}"), """"list":{"dl":"AAAA","sig":"AAAA"}""") }
            }
            "refused" -> fail(isNone)
            "between" -> fail(page(404), page(403), refusal(403, "device_required"), refusal(404, "of tomorrow"))
            "none" -> fail(noNetwork, { ServerError.Unreadable() }, refusal(503), page(502), refusal(429, "rate_limited"), refusal(401, "session_invalid"))
            else -> error("$question: $kind")
        }
    }

    /** [ANSWERS], cell by cell. */
    @Test fun everyAnswerDoesWhatTheTableSays() {
        val table = ANSWERS.trim().lines().map { line -> line.split('|').map(String::trim) }
        val kinds = table.first().drop(1)
        val wrong = ArrayList<String>()
        for ((question, cells) in table.drop(1).map { it.first() to it.drop(1) }) for ((kind, cell) in kinds.zip(cells)) {
            if (cell == "-") continue
            var ways = 1
            var way = 0
            while (way < ways) {
                world {
                    val asked = asks(question)
                    news.clear()
                    val all = answers(question, asked, kind).also { ways = it.size }
                    all[way]()
                    suspend fun drains(isAnswered: Boolean): Drained {
                        if (asked.key != "queue/ack") return read()
                        return coroutineScope {
                            val acks = launch { val _ = drain.acknowledge(this@world) }
                            val drained = read()
                            // An acknowledgement that failed is reported by nothing, so it gets a moment. One that is answered is waited for.
                            val _ = withTimeoutOrNull(if (isAnswered) 20_000 else 50) { while (asked.done(this@world) != "done") delay(2) }
                            acks.cancelAndJoin()
                            drained
                        }
                    }
                    val stored = suspend { db.read { it.texts("SELECT server_id || state || membership_version FROM conversation ORDER BY id") } to count("membership_change") }
                    val before = stored() to drain.cursor()
                    val drained = drains(kind == "whole")
                    val does = when {
                        drained is Drained.Failed -> if (stored() to drain.cursor() == before && news.isEmpty()) "waits" else "waits, and something is stored"
                        count("held_commit") != 0L -> if (stored() == before.first && news.isEmpty()) "held" else "held, and something is changed"
                        news.any { it is RowNews.Dropped && !it.isComplete } -> "dropped"
                        else -> asked.done(this)
                    }
                    val place = "$question, $kind, ${way + 1} of $ways"
                    if (does != cell) wrong += "$place: $does and not $cell"
                    if (does != "waits" && does != "held" && asked.key != "queue/ack") return@world
                    fails.clear(); cuts.clear(); turns.clear()
                    readsLater()
                    drain.connected(true)
                    val _ = drains(true)
                    if (asked.done(this) != "done") wrong += "$place: it is ${asked.done(this)} when the server answers"
                }
                way++
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // Lists

    /** `offerList`: the first list is pinned, a longer one goes on from it, those between are fetched, and what it dropped left at this place of the queue. */
    @Test fun aListIsTakenAtItsPlace() = world {
        put(ana.head)
        reads()
        assertEquals(listOf("queue?after=0&limit=200"), asked.toList())
        val first = ana.newest
        val _ = ana.publish(adding = 1)
        val _ = put(ana.publish(removing = setOf(first)))
        reads()
        assertEquals(listOf("queue?after=1&limit=200", "accounts/${ana.id.uuidString}/devices/history?after=1&limit=100"), asked.toList())
        val pin = checkNotNull(pins(ana))
        assertEquals(ana.head, pin.head)
        assertEquals(Place.Row(2u, db.read(QueuePlaces::beginning)), pin.removed[first])
        assertEquals(listOf(RowNews.NewDevices(ana.id)), news.toList())
        assertEquals(listOf(2L, 3L), db.read { listOf(it.long("SELECT max(removed) FROM contact_device"), it.long("SELECT device_list_version FROM contact WHERE account_id = '${ana.id.uuidString}'")) })
    }

    /** The lists between do not come: the row waits, and everything behind it. A refusal is an answer. */
    @Test fun aListWaitsForThoseBetween() = world {
        put(ana.head)
        reads()
        val _ = ana.publish(adding = 1)
        put(ana.publish(adding = 1))
        put(""""kind":"block","account_id":"${ben.id.uuidString}","blocked":true""")
        fails["history"] = noNetwork
        assertEquals(Drained.Failed(null), read())
        assertEquals(1uL to 0L, drain.cursor() to count("block"))
        for (word in listOf(refusal(403), refusal(403, "device_required"), page(404))) {
            fails["history"] = word
            assertEquals(Drained.Failed(null), read())
        }
        fails["history"] = isNone
        reads()
        assertEquals(1uL to 1L, checkNotNull(pins(ana)).head.list.version to count("block"))
    }

    /** The row brings the list itself. An answer that has all before it is whole. */
    @Test fun aListThatIsHereIsNotOwed() = world {
        put(ana.head)
        reads()
        val _ = ana.publish(adding = 1)
        put(ana.publish(adding = 1))
        cuts["history"] = { it.dropLast(1) }
        reads()
        assertEquals(3uL, checkNotNull(pins(ana)).head.list.version)
    }

    /** What the server says of somebody else, or of another chat, is no answer to what was asked. */
    @Test fun anAnswerAboutAnotherIsNone() {
        for (isAccount in listOf(true, false)) world {
            val chat = group()
            put(chat, chat.create(1, ana, me, ben))
            val (key, asked) = if (isAccount) "${ana.id.uuidString}/devices" to ana.id else "=conversations/${chat.id.uuidString}" to chat.id
            turns[key] = { it.replace(asked.uuidString, account(99).uuidString) }
            assertEquals(Drained.Failed(null), read(), "$isAccount")
            assertEquals(0L to 0uL, count("conversation") to drain.cursor())
            turns.clear()
            reads()
            assertEquals(ChatState.ACTIVE, number("state", chat))
        }
    }

    /** A friend whom nobody checked changes the key: it is taken, a quiet line says so, and the choice is kept for the account's record. One who was checked waits for a person. */
    @Test fun anotherKeyIsALineInTheChat() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(3, ana, me, ben))
        reads()
        val benWas = ben.key.publicKey
        db.write { val _ = StorePins(it, me.id, clock).decide(ben.id, TrustEvent.Code(benWas, null, null)) }
        put(ana.replaceKey()); put(ben.replaceKey())
        reads()
        assertEquals(listOf(ana.key.publicKey, benWas), listOf(ana, ben).map { checkNotNull(pins(it)).pinnedKey })
        assertEquals(listOf(true to 1L, false to 0L), db.read { db -> db.fetchAll("SELECT accepted_at IS NOT NULL, quiet FROM key_notice ORDER BY id") { (it.long(0) == 1L) to it.long(1) } })
        val entries = db.read { db -> listOf(ana, ben).map { StorePins(db, me.id, clock).entry(it.id) } }
        assertEquals(listOf("Auto", "Checked"), entries.map { "${it?.mark}" })
        assertTrue(checkNotNull(entries[0]).names(ana.key.publicKey))
    }

    /** `R9n` of the rule: the account's record has the key from before, which nobody checked. It goes on, the chat says so, and the choice is kept. */
    @Test fun aFirstListIsComparedWithTheRecord() = world {
        val before = ana.key.publicKey
        val _ = ana.replaceKey()
        write("INSERT INTO engine_value (key, value) VALUES ('settings.record', ?)", """{"trust":{"${ana.id.uuidString}":{"key":${data(before.raw)}}}}""".toByteArray())
        val chat = group()
        put(chat, chat.create(1, ben, me, ana))
        fails["${ana.id.uuidString}/devices"] = noNetwork
        reads()
        assertEquals(setOf(me, ana, ben) to null, members(chat) to pins(ana))
        fails.clear()
        put(ana.head); reads()
        assertEquals(ana.key.publicKey, checkNotNull(pins(ana)).pinnedKey)
        assertEquals(listOf(1L), db.read { db -> db.fetchAll("SELECT quiet FROM key_notice") { it.long(0) } })
        assertTrue(checkNotNull(db.read { StorePins(it, me.id, clock).entry(ana.id) }).names(ana.key.publicKey))
    }

    @Test fun aListThatIsNoneIsPassed() = world {
        put(""""kind":"device_list","account_id":"${ana.id.uuidString}","list":${wire(ben.head)}""")
        put(""""kind":"device_list","account_id":"${ana.id.uuidString}","list":{"dl":"AAAA","sig":"AAAA"}""")
        reads()
        assertEquals(null, pins(ana))
        assertEquals(1L, count("contact"))
    }

    @Test fun anAccountThatIsGoneStaysGone() = world {
        put(ana.head)
        for (who in listOf(ana, ben)) put(""""kind":"account_deleted","account_id":"${who.id.uuidString}"""")
        put(ben.head)
        reads()
        assertEquals(listOf(true, true), listOf(ana, ben).map { checkNotNull(pins(it)).deleted })
        assertEquals(2L, db.read { it.long("SELECT count(*) FROM contact WHERE state = 3") })
    }

    // Chats

    /** `TrustDeliveryTests.anUnsignedServerRowNeverErasesHistory`. */
    @Test fun anUnsignedRowNeverErasesHistory() = world {
        put(ana.head)
        val chat = two(ana)
        put(chat, chat.create(1, ana, me))
        reads()
        message(chat, ana, 2)
        for (state in listOf("deleted", "request", "deleted")) { state(chat, state); reads() }
        assertEquals(ChatState.ACTIVE to 1L, number("state", chat) to count("message"))
        // A request that another phone of the account deleted is another matter.
        write("UPDATE conversation SET state = 1, accept_owed = 7, accepted_contact_id = 1")
        write("UPDATE message SET body = 'secretword'")
        fun isThere() = folder.walk().filter(File::isFile).any { "secretword" in it.readText(Charsets.ISO_8859_1) }
        assertTrue(isThere())
        state(chat, "deleted", generation = 4, muted = 99)
        reads()
        assertFalse(isThere())
        assertEquals(listOf(3L, 0L, 0L, 0L, 1L, 4L, 99L, 2L), listOf("state", "(SELECT count(*) FROM message)", "accept_owed", "accepted_contact_id", "accept_refused", "request_generation", "muted_until", "cleared_seq").map { number(it, chat) })
        assertEquals(RowNews.Chat(chat.id, isCleared = true), news.last())
        // It is asked again, and accepted elsewhere.
        write("UPDATE conversation SET accept_owed = 7")
        state(chat, "request", generation = 5); reads()
        assertEquals(ChatState.REQUEST to 0L, number("state", chat) to number("accept_owed", chat))
        state(chat, "accepted"); reads()
        assertEquals(listOf<Long?>(0, 5, null), listOf(number("state", chat), number("request_generation", chat), db.read { db -> db.fetchOne("SELECT muted_until FROM conversation") { if (it.isNull(0)) null else it.long(0) } }))
    }

    /** What the list shows of a chat goes with it: the number of unread ones, and the name that its members gave a group. So does the name of a group that this account is taken out of. */
    @Test fun theNameGoesWithTheChat() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val named = suspend { write("UPDATE conversation SET title = 'words', title_seq = 3, unread_count = 2") }
        val shown = suspend { db.read { it.texts("SELECT quote(title) || title_seq || unread_count FROM conversation").single() } }
        named()
        write("UPDATE conversation SET state = 1")
        state(chat, "deleted"); reads()
        assertEquals("NULL00", shown())
        write("UPDATE conversation SET state = 0")
        named()
        put(chat, chat.remove(2, ana, me)); reads()
        assertEquals("NULL02", shown())
    }

    /** `clearKeyNotices`: the line of a changed key goes with the words around it, and one that waits for an answer stays where the chat now begins. */
    @Test fun aLineThatWaitsOutlivesTheWords() = world {
        val chat = two(ana)
        put(chat, chat.create(1, ana, me)); reads()
        message(chat, ana, 8)
        for ((at, accepted) in listOf(3L to 5L, 4L to null)) write(
            "INSERT INTO key_notice (conversation_id, contact_id, sort_key, at, accepted_at) SELECT id, peer_contact_id, ?, 5, ? FROM conversation", at, accepted,
        )
        write("UPDATE conversation SET state = 1")
        state(chat, "deleted"); reads()
        assertEquals(listOf(8L to true), db.read { db -> db.fetchAll("SELECT sort_key, accepted_at IS NULL FROM key_notice") { it.long(0) to (it.long(1) == 1L) } })
    }

    /** `TrustDeliveryTests.aDMReadBeforeItsFirstMessageIsARequest`: until then the server says "accepted" of it. */
    @Test fun aChatReadBeforeItsFirstMessageIsARequest() = world {
        val chat = two(ana)
        put(chat, chat.create(1, ana, me))
        reads()
        assertEquals(ChatState.ACTIVE, number("state", chat))
        state(chat, "request", generation = 1); reads()
        assertEquals(ChatState.REQUEST, number("state", chat))
        // Not one with a friend, and not a group.
        write("UPDATE conversation SET state = 0")
        write("UPDATE contact SET state = 1")
        state(chat, "request", generation = 2); reads()
        assertEquals(ChatState.ACTIVE, number("state", chat))
        val group = group()
        put(group, group.create(1, ben, me))
        state(group, "request"); reads()
        assertEquals(ChatState.ACTIVE, number("state", group))
    }

    @Test fun blocksFollowTheServer() = world {
        val chat = two(ana)
        put(chat, chat.create(1, ana, me))
        reads()
        write("UPDATE conversation SET accept_owed = 7")
        fun block(on: Boolean) = put(""""kind":"block","account_id":"${ana.id.uuidString}","blocked":$on""")
        block(true); block(true); reads()
        assertEquals(1L to 0L, count("block") to number("accept_owed", chat))
        block(false); reads()
        assertEquals(0L, count("block"))
    }

    // Accepts

    /** The account asked, and a device of the other one signed the answer. What waited goes. */
    @Test fun anAcceptIsProvenOrTheServersWord() {
        for (case in listOf("proven", "old device", "bare", "bare too late", "forged", "of another", "device from before", "nobody asked")) world {
            val chat = two(ana)
            val old = ana.newest
            if (case == "old device") { val _ = ana.publish(adding = 1) }
            val create = chat.create(1, me, ana)
            if (case == "bare too late") proofFrom = 0
            if (case != "nobody asked") chat.states[ana.id] = "request"
            if (case == "device from before") {
                val _ = ana.publish(adding = 1)
                val _ = ana.publish(removing = setOf(old))
            }
            put(chat, create); reads()
            assertEquals(if (case == "nobody asked") 0L else 1L, number("outgoing_request", chat), case)
            write("INSERT INTO outbox (conversation_id, client_id, kind, state, content, created_at, next_attempt_at) SELECT id, x'01', 0, 0, x'00', 0, 0 FROM conversation")
            val proof = when (case) {
                "bare", "bare too late", "nobody asked" -> null
                "forged" -> accept(chat, ana).let { SignedAccept(it.ap, ByteArray(64)) }
                "of another" -> accept(chat, ben)
                "proven" -> accept(chat, ana)
                else -> accept(chat, ana, old)
            }
            accepted(chat, ana, proof); reads()
            val isProven = case in listOf("proven", "old device", "device from before")
            val ends = isProven || case == "bare"
            val isFriend = db.read { it.long("SELECT state FROM contact WHERE account_id = '${ana.id.uuidString}'") }
            assertEquals(
                listOf(if (ends || case == "nobody asked") 0L else 1L, if (isProven) 1L else 0L, if (ends) 1L else 0L, if (ends) 1L else 0L),
                listOf(number("outgoing_request", chat), number("accept_proven", chat), db.read { it.long("SELECT state FROM outbox") }, isFriend), case,
            )
            assertEquals(ends, RowNews.Accepted(chat.id) in news, case)
            // A second time it changes nothing.
            news.clear()
            accepted(chat, ana, proof); reads()
            assertFalse(RowNews.Accepted(chat.id) in news, case)
        }
    }

    /** After the date on which the server's word alone is no accept any more, a chat waits also when the server never said that it does. */
    @Test fun aChatWithoutAProofWaitsForOne() {
        for (what in listOf("nothing yet", "they wrote", "they made it", "they are gone")) world {
            proofFrom = 0
            val chat = two(ana)
            put(chat, if (what == "they made it") chat.create(1, ana, me) else chat.create(1, me, ana)); reads()
            assertEquals(0L, number("outgoing_request", chat), what)
            if (what == "they wrote") message(chat, ana, 2)
            if (what == "they are gone") write("UPDATE contact SET state = 3 WHERE account_id = ?", ana.id.uuidString)
            write("INSERT INTO outbox (conversation_id, client_id, kind, state, content, created_at, next_attempt_at, last_error) SELECT id, x'01', 0, 6, x'00', 0, 0, 'upload_request_pending' FROM conversation")
            // Nobody can prove that they accepted what they made themselves, so no row gets this far.
            if (what == "they made it") assertFalse(db.write { StoredAccepts(it, 10).note(it.long("SELECT id FROM conversation")!!, isProven = true, mark) })
            accepted(chat, ana, accept(chat, ana)); reads()
            val ends = what == "nothing yet"
            assertEquals(ends, RowNews.Accepted(chat.id) in news, what)
            assertEquals(if (ends) "request_pending" else "upload_request_pending", db.read { it.texts("SELECT last_error FROM outbox").single() }, what)
            assertEquals(if (what == "they are gone") 0L else 1L, number("accept_proven", chat), what)
        }
    }

    /** This account asked, on another phone. What the other one signed counts for and against the server's word. */
    @Test fun aChatOfOnesOwnIsReadWithItsProof() {
        for ((what, waits) in listOf("proven" to false, "forged" to true, "accepted" to false, "asked" to true, "not named" to true)) world {
            val chat = two(ana)
            val create = chat.create(1, me, ana)
            if (what == "asked" || what == "proven") chat.states[ana.id] = "request"
            if (what == "proven") chat.proofs[ana.id] = accept(chat, ana)
            if (what == "forged") chat.proofs[ana.id] = SignedAccept(accept(chat, ana).ap, ByteArray(64))
            if (what == "not named") chat.unnamed += ana.id
            put(chat, create); reads()
            assertEquals(listOf(if (waits) 1L else 0L, if (what == "proven") 1L else 0L), listOf("outgoing_request", "accept_proven").map { number(it, chat) }, what)
        }
    }

    /** The first commit is of a device that no list here names any more: it is looked for, and the accept is not lost. */
    @Test fun anAcceptOfAChatFromLongAgo() = world {
        val chat = two(ana)
        val old = me.newest
        chat.states[ana.id] = "request"
        put(chat, chat.create(1, me, ana)); reads()
        val _ = me.publish(adding = 1)
        val _ = me.publish(removing = setOf(old))
        forgets(me)
        put(me.head)
        accepted(chat, ana, accept(chat, ana)); reads()
        assertEquals(0L to 1L, number("outgoing_request", chat) to number("accept_proven", chat))
    }

    // Commits

    @Test fun aNewChatIsBuiltFromItsCommits() = world {
        val chat = group()
        val create = chat.create(1, ana, ben)
        val _ = create
        val added = chat.invite(4, ana, me)
        chat.states[me.id] = "request"
        chat.muted = 77
        put(chat, added); reads()
        assertEquals(setOf(me, ana, ben), members(chat))
        assertEquals(listOf(1L, 2L, 4L, 77L), listOf("state", "membership_version", "ingest_seq", "muted_until").map { number(it, chat) })
        assertEquals(listOf(ana.id.uuidString), db.read { it.texts("SELECT p.account_id FROM conversation c JOIN contact p ON p.id = c.added_by_contact_id") })
        assertEquals(listOf(RowNews.NewChat(chat.id)), news.toList())
        assertEquals(1, asked.count { it == "accounts/${ana.id.uuidString}/devices" })
        // It goes on from there, and out again and in again.
        put(chat, chat.remove(6, ana, me)); reads()
        assertEquals(ChatState.LEFT to setOf(ana, ben), number("state", chat) to members(chat))
        put(chat, chat.invite(7, ana, me)); reads()
        assertEquals(ChatState.REQUEST to setOf(me, ana, ben), number("state", chat) to members(chat))
        assertEquals(listOf(2L, 3L, 4L), db.read { db -> db.fetchAll("SELECT joined_version, left_version FROM member m JOIN contact p ON p.id = m.contact_id WHERE p.account_id = '${me.id.uuidString}' ORDER BY joined_version") { listOfNotNull(it.long(0), if (it.isNull(1)) null else it.long(1)) } }.flatten())
        // The same commit again is nothing new, and another at a place that is taken is refused.
        put(chat, added); put(chat, chat.invite(3, ana, Friend(account(9)).also { people += it }, keep = false), seq = 3); reads()
        assertEquals(ChatState.REQUEST to 4L, number("state", chat) to number("membership_version", chat))
    }

    /** `TrustDeliveryTests.aNewChatSurvivesANetworkBlip`: whatever is asked for it, the row waits for the answer. */
    @Test fun aNewChatSurvivesANetworkBlip() {
        for (broken in listOf("commits", "/devices", "history", "=conversations/${account(50).uuidString}")) world {
            val old = ana.newest
            val _ = ana.publish(adding = 1)
            val chat = group()
            val commit = chat.add(2, ana, CommitOp.Create, emptyList(), listOf(Member(ana.id, MemberRole.Admin), Member(me.id, MemberRole.Member)), old)
            val _ = ana.publish(removing = setOf(old))
            put(chat, commit)
            fails[broken] = noNetwork
            assertEquals(Drained.Failed(null), read(), broken)
            assertTrue(broken.trimStart('=') in asked.last().substringBefore('?').let { if (broken == "/devices") "/$it" else it }, "$broken: ${asked.last()}")
            assertEquals(0uL to 0L, drain.cursor() to count("conversation"), broken)
            fails.clear()
            reads()
            assertEquals(setOf(me, ana), members(chat), broken)
            // It is built again from the store, with the lists from before the first one.
            put(chat, chat.invite(3, ana, ben)); reads()
            assertEquals(setOf(me, ana, ben), members(chat), broken)
        }
    }

    @Test fun aChatThatDoesNotHoldIsNotMade() = world {
        val chat = group()
        val _ = chat.create(1, ana, ben)
        // Ben is no admin.
        put(chat, chat.invite(2, ben, me)); reads()
        assertEquals(0L, count("conversation"))
        assertEquals(listOf(RowNews.Dropped(chat.id, isComplete = true)), news.toList())
    }

    /** Something that the chat needs cannot be had now, and asking at once would not bring it: the queue goes on, there is no chat, and it comes when all is there. Only that the server knows no such chat ends it. */
    @Test fun aChatOfWhichSomethingIsMissingWaits() {
        for (what in listOf("a commit that nobody can read", "the lists", "the newer list", "the lists before", "the commits")) world {
            if (what == "the newer list") { put(ana.head); val _ = ana.publish(adding = 1) }
            val old = ana.newest
            if (what == "the lists before") { val _ = ana.publish(adding = 1); val _ = ana.publish(removing = setOf(old)) }
            val chat = group()
            val _ = chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Member)), old)
            put(chat, chat.invite(2, ana, me, old))
            when (what) {
                "a commit that nobody can read" -> cuts["commits"] = { it.unread(0) }
                "the lists" -> fails["${ana.id.uuidString}/devices"] = refusal(404, "not_found")
                "the newer list" -> fails["=accounts/${ana.id.uuidString}/devices"] = refusal(404, "not_found")
                "the lists before" -> fails["history"] = refusal(404, "not_found")
                else -> fails["commits"] = refusal(404, "not_found")
            }
            reads()
            assertEquals(0L, count("conversation"), what)
            val isOver = what == "the commits"
            assertEquals(if (isOver) listOf(RowNews.Dropped(chat.id, isComplete = false)) else emptyList(), news.toList(), what)
            assertEquals(if (isOver) 0L else 1L, count("held_commit"), what)
            cuts.clear(); fails.clear()
            readsLater()
            assertEquals(if (isOver) 0L to 0L else 1L to 0L, count("conversation") to count("held_commit"), what)
        }
    }

    /** Whoever made it is known here by a list from before the device that made it, and no row brings the newer one: there is no chat with them. */
    @Test fun aNewChatOfANewDeviceOfSomebodyKnown() = world {
        put(ana.head); reads()
        val _ = ana.publish(adding = 1)
        val chat = group()
        put(chat, chat.create(2, ana, me)); reads()
        assertEquals(setOf(me, ana), members(chat))
        assertEquals(1, asked.count { it == "accounts/${ana.id.uuidString}/devices" })
        assertEquals(0, asked.count { "history?after=0" in it })
    }

    /** Added and taken out again while this phone was away: the server says nothing of the chat to somebody who is no member, and it says so for good. */
    @Test fun aChatThatWasLeftMeanwhileHoldsNothingUp() = world {
        val chat = group()
        val _ = chat.create(1, ana, ben)
        put(chat, chat.invite(2, ana, me))
        put(chat, chat.remove(3, ana, me))
        put(""""kind":"block","account_id":"${ben.id.uuidString}","blocked":true""")
        fails["=conversations/${chat.id.uuidString}"] = page(404)
        assertEquals(Drained.Failed(null), read(), "only the server's own word for it ends the row")
        assertEquals(0uL, drain.cursor())
        fails.clear()
        reads()
        assertEquals(listOf(0L, 1L), listOf("conversation", "block").map { count(it) })
        assertEquals(emptyList<RowNews>(), news.filter { it !is RowNews.Block })
        // The row that took this account out is the first one here, and the server shows the group: the chain itself says that this account is out.
        showsToFormer = true
        put(chat, chat.commits.last().second); reads()
        assertEquals(0L, count("conversation"))
        val _ = chat.remove(4, ana, ben)
        // Back in, it is a chat like any other.
        put(chat, chat.invite(5, ana, me)); reads()
        assertEquals(ChatState.ACTIVE to setOf(me, ana), number("state", chat) to members(chat))
        // What was stored of it is lost, and it is made again from the server's commits: one that is here is left, and not forgotten.
        write("DELETE FROM membership_change")
        put(chat, chat.remove(6, ana, me)); reads()
        assertEquals(listOf(ChatState.LEFT, 6L, 6L), listOf("state", "membership_version", "ingest_seq").map { number(it, chat) })
        assertEquals("Members", "${news.last()}")
        // One that a person deleted does not come back for that.
        write("DELETE FROM membership_change")
        write("UPDATE conversation SET state = ${ChatState.DELETED}")
        put(chat, chat.invite(7, ana, ben)); reads()
        assertEquals(ChatState.DELETED, number("state", chat))
    }

    /** The same, and the server shows the group as of the commit that took this account out. It is one that was left from its first row on: the process may end before the next, and nobody may accept it meanwhile. */
    @Test fun aGroupThatWasLeftMeanwhileIsNeverOpen() = world {
        showsToFormer = true
        val chat = group()
        val _ = chat.create(1, ana, ben)
        put(chat, chat.invite(2, ana, me))
        val between = chat.invite(3, ana, Friend(account(4)).also { people += it })
        val removed = chat.remove(4, ana, me)
        val seen = suspend { listOf("state", "unread_count", "outgoing_request", "(SELECT count(*) FROM message)", "title IS NOT NULL").map { number(it, chat) } }
        val left = listOf(ChatState.LEFT, 0L, 0L, 0L, 0L)
        for (row in listOf(null, between, removed)) {
            if (row != null) put(chat, row)
            reads()
            assertEquals(left, seen())
            state(chat, "accepted"); state(chat, "request"); reads()
            assertEquals(left, seen())
            assertEquals(emptyList<RowNews>(), news.filter { it !is RowNews.Chat })
        }
        assertEquals(setOf(ana, ben, people.last()), members(chat))
        assertEquals(4L, number("membership_version", chat))
    }

    /** The commits after the row are the only ones that know whether this account is still in the group. As long as some of them are missing, or are not of this chat, nothing is decided, and only an answer that is none keeps the row in the queue. */
    @Test fun aHalfContinuationDecidesNothing() {
        val halves = linkedMapOf<String, (List<String>) -> List<String>>(
            "the first" to { it.drop(1) }, "the last" to { it.dropLast(1) }, "one between" to { it.filterIndexed { n, _ -> n != 1 } }, "all" to { emptyList() },
        )
        for (isOut in listOf(true, false)) for ((what, cut) in halves + ("another chat's" to null)) world {
            showsToFormer = true
            val chat = group()
            val made = if (isOut) { val _ = chat.create(1, ana, ben); chat.invite(2, ana, me) } else chat.create(2, ana, me)
            val _ = chat.invite(3, ana, Friend(account(4)).also { people += it })
            val _ = chat.remove(4, ana, people.last())
            val last = if (isOut) chat.remove(5, ana, me) else chat.add(5, ana, CommitOp.Leave, listOf(ana.id), listOf(Member(me.id, MemberRole.Admin)))
            chat.states[me.id] = "request"
            val other = group(51)
            for (n in 1..5) { val _ = if (n == 1) other.create(1, ana, ben) else if (n % 2 == 0) other.invite(n, ana, me) else other.remove(n, ana, me) }
            val from = made.commit.newVersion
            val upTo = from.toInt()
            val theirs = other.commits.filter { it.second.commit.newVersion > from }.map { (seq, c) -> """{"seq":$seq,"commit":${data(c.c)},"sig":${data(c.sig)}}""" }
            // One question is for all commits, so the answer has the one of the row too.
            cuts["commits?after=0"] = { it.take(upTo) + (cut?.invoke(it.drop(upTo)) ?: theirs.take(3)) }
            put(chat, made)
            val case = "$what, out: $isOut"
            // One that ends too early came as it is, and the row had its turn with it. Any other is no answer.
            val isShort = what == "the last" || what == "all"
            assertEquals(if (isShort) Drained.Whole else Drained.Failed(null), read(), case)
            assertEquals(listOf(if (isShort) 1L else 0L, if (isShort) 1L else 0L, 0L, 0L), listOf(drain.cursor().toLong(), count("held_commit"), count("conversation"), news.size.toLong()), case)
            cuts.clear()
            if (isShort) readsLater() else reads()
            assertEquals(if (isOut) ChatState.LEFT else ChatState.REQUEST, number("state", chat), case)
            assertEquals(if (isOut) emptyList() else listOf(RowNews.NewChat(chat.id)), news.toList(), case)
            beginsAgain()
            for ((_, c) in chat.commits.filter { it.second.commit.newVersion > from }) put(chat, c)
            reads()
            assertEquals(last.commit.newVersion.toLong(), number("membership_version", chat), case)
            assertEquals(if (isOut) ChatState.LEFT else ChatState.REQUEST, number("state", chat), case)
        }
    }

    /** All the later commits are there, and one of them does not hold: no chat begins with that, and the queue goes on. */
    @Test fun aContinuationThatDoesNotHoldMakesNoChat() = world {
        showsToFormer = true
        val chat = group()
        val _ = chat.create(1, ana, ben)
        put(chat, chat.invite(2, ana, me))
        // Ben is no admin.
        val _ = chat.remove(3, ben, me)
        reads()
        assertEquals(0L, count("conversation"))
        assertEquals(listOf(RowNews.Dropped(chat.id, isComplete = true)), news.toList())
    }

    /** `FormerMemberTests` of the iPhone: whoever puts the account back in decides, as at a first add. The server knows whether that is somebody it accepted; found nothing, it is a request. */
    @Test fun whoIsPutBackInIsAskedAsAtFirst() {
        for (was in listOf("taken out", "left here", "never told")) for ((says, expected) in listOf("accepted" to ChatState.ACTIVE, "request" to ChatState.REQUEST, "deleted" to ChatState.REQUEST, "nothing" to ChatState.REQUEST)) world {
            val case = "$was, $says"
            val chat = group()
            put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(me.id, MemberRole.Member), Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Admin)))); reads()
            assertEquals(ChatState.ACTIVE, number("state", chat), case)
            val removed = chat.remove(2, ana, me)
            if (was != "never told") { put(chat, removed); reads() }
            if (was == "left here") write("UPDATE conversation SET state = ${ChatState.DELETED}")
            chat.states[me.id] = says
            if (says == "nothing") fails["=conversations/${chat.id.uuidString}"] = isNone
            put(chat, chat.invite(3, ben, me)); reads()
            assertEquals(listOf(expected, 3L), listOf(number("state", chat), number("membership_version", chat)), case)
            assertEquals(ben.id.uuidString, db.read { it.texts("SELECT p.account_id FROM conversation c JOIN contact p ON p.id = c.added_by_contact_id").single() }, case)
            // It is asked once for that, and not again for what comes after.
            put(chat, chat.invite(4, ana, Friend(account(4)).also { people += it })); reads()
            assertEquals(expected to 0, number("state", chat) to asked.count { it == "conversations/${chat.id.uuidString}" }, case)
        }
    }

    /** The server gave the commit that puts the account back in, and then an answer from before it: what that says of the account is over. */
    @Test fun anAnswerFromBeforeIsNone() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        put(chat, chat.remove(2, ana, me)); reads()
        put(chat, chat.invite(3, ana, me))
        turns["=conversations/${chat.id.uuidString}"] = { was -> was.replace("\"membership_version\":3", "\"membership_version\":1").also { assertNotEquals(was, it) } }
        assertEquals(Drained.Failed(null), read())
        assertEquals(ChatState.LEFT to 0, number("state", chat) to asked.count { "commits" in it }, "nothing lies between it and an earlier one")
        turns.clear()
        reads()
        assertEquals(ChatState.ACTIVE, number("state", chat))
    }

    /** Put back in and taken out again while this phone was away: it is never open between the two rows, and without an answer the row waits. */
    @Test fun aGroupIsNotOpenBetweenTwoRows() {
        for (way in listOf("a row", "a gap", "a commit that waited")) world {
            showsToFormer = true
            val chat = group()
            put(chat, chat.create(1, ana, me, ben)); reads()
            put(chat, chat.remove(2, ana, me)); reads()
            news.clear()
            val list = if (way == "a commit that waited") ana.publish(adding = 1).also { ana.lists.removeLast() } else null
            val device = list?.list?.devices?.last()?.deviceID ?: ana.newest
            val back = chat.invite(3, ana, me, device)
            if (way == "a gap") put(chat, chat.invite(4, ana, Friend(account(4)).also { people += it })) else put(chat, back)
            val out = chat.remove(5, ana, me)
            if (list != null) {
                reads()
                assertEquals(ChatState.LEFT to 1L, number("state", chat) to count("held_commit"))
                ana.lists += list
                clock += pause.inWholeMilliseconds
            }
            fails["=conversations/${chat.id.uuidString}"] = noNetwork
            if (list == null) assertEquals(Drained.Failed(null), read(), way) else reads()
            assertEquals(listOf(ChatState.LEFT, 2L), listOf(number("state", chat), number("membership_version", chat)), way)
            fails.clear()
            cuts["commits"] = { it.dropLast(1) }
            reads()
            assertEquals(listOf(ChatState.LEFT, 2L, 1L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")), way)
            cuts.clear()
            // A short answer was an answer, and the next turn is after the pause.
            readsLater()
            assertEquals(listOf(ChatState.LEFT, if (way == "a gap") 4L else 3L), listOf(number("state", chat), number("membership_version", chat)), way)
            beginsAgain()
            put(chat, out); reads()
            assertEquals(listOf(ChatState.LEFT, 0L), listOf(number("state", chat), count("held_commit")), way)
            assertEquals(emptyList<RowNews>(), news.toList(), way)
        }
    }

    /** Whoever else the answer names, a later version is looked at: a former member is never let in, neither at first nor again. */
    @Test fun whoElseIsNamedProvesNothing() {
        for (way in listOf("at first", "a row", "a gap", "a commit that waited")) world {
            showsToFormer = true
            alsoNames = ana
            val chat = group()
            if (way == "at first") { val _ = chat.create(1, ana, ben) } else {
                put(chat, chat.create(1, ana, me, ben)); reads()
                put(chat, chat.remove(2, ana, me)); reads()
            }
            val list = if (way == "a commit that waited") ana.publish(adding = 1).also { ana.lists.removeLast() } else null
            val back = chat.invite(3, ana, me, list?.list?.devices?.last()?.deviceID ?: ana.newest)
            if (way == "a gap") put(chat, chat.invite(4, ana, Friend(account(4)).also { people += it })) else put(chat, back)
            if (list != null) reads()
            val _ = chat.remove(5, ana, me)
            if (list != null) ana.lists += list
            readsLater()
            assertEquals(ChatState.LEFT to 0L, number("state", chat) to count("held_commit"), way)
        }
    }

    /** The server sends an old commit once more while the stored ones cannot be read. The person has left since: it lets nobody back in, and nothing of what is stored goes. */
    @Test fun anOldAddIsNoWayBackIn() {
        for (state in listOf(ChatState.DELETED, ChatState.LEFT)) for (seq in listOf(2, 9)) world {
            val chat = group()
            val _ = chat.create(1, ana, ben)
            put(chat, chat.invite(2, ana, me)); reads()
            write("UPDATE conversation SET state = $state")
            write("UPDATE membership_change SET change = x'00' WHERE version = 1")
            news.clear()
            // The answer names the same place as the row.
            cuts["commits"] = { all -> all.map { it.replace("\"seq\":2,", "\"seq\":$seq,") } }
            put(chat, chat.commits[1].second, seq = seq); reads()
            assertEquals(listOf(state, 2L, 1L), listOf(number("state", chat), number("membership_version", chat), db.read { it.long("SELECT count(*) FROM membership_change WHERE change = x'00'") }), "$state $seq")
            assertEquals(emptyList<RowNews>(), news.toList())
        }
    }

    /** The commit that puts the account back in came while the server did not say the others. It tries again with each end of the queue, and what waited before it is over with it. */
    @Test fun aHeldAddReplacesABrokenChain() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        put(chat, chat.invite(2, ana, ben)); reads()
        write("UPDATE membership_change SET change = x'00' WHERE version = 2")
        put(chat, chat.remove(3, ana, me))
        put(chat, chat.invite(4, ana, me))
        chat.states[me.id] = "request"
        fails["commits"] = isNone
        reads(); reads()
        assertEquals(listOf(ChatState.ACTIVE, 2L, 2L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
        fails.clear()
        readsLater()
        assertEquals(listOf(ChatState.REQUEST, 4L, 0L, 4L), listOf(number("state", chat), number("membership_version", chat), count("held_commit"), count("membership_change")))
    }

    /** A commit of a later Plain stands in the chat that this account is added to. There is no chat yet and nothing shows, and the queue goes on. When it can be read, the chat comes. */
    @Test fun aNewChatWaitsForACommitThatCannotBeRead() {
        for (end in listOf("it is read", "the time is over", "another row brings it", "the account is out", "it does not hold")) for (isBefore in listOf(true, false)) world {
            val case = "$end, $isBefore"
            val chat = group()
            val _ = chat.create(1, ana, ben)
            val _ = chat.invite(2, ana, Friend(account(4)).also { people += it })
            val add = chat.invite(3, ana, me)
            val _ = chat.invite(4, ana, Friend(account(5)).also { people += it })
            cuts["commits"] = { all -> all.withIndex().map { (n, one) -> if (n == if (isBefore) 0 else 3) noCommitAt(n + 1) else one } }
            put(chat, add)
            put(""""kind":"block","account_id":"${ben.id.uuidString}","blocked":true"""); reads(); reads()
            assertEquals(listOf(0L, 1L, 1L), listOf(count("conversation"), count("held_commit"), count("block")), case)
            assertEquals(emptyList<RowNews>(), news.filter { it is RowNews.NewChat || it is RowNews.Dropped }, case)
            // The same row again fills nothing.
            put(chat, add, seq = 9)
            val before = asked.size
            hears()
            assertEquals(1L to before, count("held_commit") to asked.size, case)
            news.clear()
            when (end) {
                "it is read" -> cuts.clear()
                "the time is over" -> clock += 31.days.inWholeMilliseconds
                "another row brings it" -> { cuts.clear(); put(chat, chat.invite(5, ana, Friend(account(6)).also { people += it })) }
                "the account is out" -> { cuts.clear(); val _ = chat.remove(5, ana, me) }
                else -> { cuts.clear(); cuts["commits"] = { it.dropLast(1) + it.last().replace(Regex("\"sig\":\"...."), "\"sig\":\"AAAA") } }
            }
            readsLater()
            val isHere = end == "it is read" || end == "another row brings it"
            assertEquals(listOf(if (isHere) 1L else 0L, 0L), listOf(count("conversation"), count("held_commit")), case)
            val expected = when (end) {
                "the time is over" -> listOf(RowNews.Dropped(chat.id, isComplete = false))
                "the account is out" -> emptyList()
                "it does not hold" -> listOf(RowNews.Dropped(chat.id, isComplete = true))
                else -> listOf(RowNews.NewChat(chat.id))
            }
            assertEquals(expected, news.toList(), case)
            if (isHere) assertEquals(ChatState.ACTIVE, number("state", chat), case)
        }
    }

    /** Ana has a new key that a person has to say something about, and a commit of a new group is signed with it. It is no reason to drop the group, which waits for the person where a chat asks them, and else as long as others. */
    @Test fun aNewGroupOfSomebodyWithANewKeyWaits() {
        for (what in listOf("the add", "one before it", "a later one")) for (isAsked in listOf(true, false)) for (says in listOf(true, false)) world {
            val case = "$what, $isAsked, $says"
            put(ana.head); reads()
            checks(ana)
            val known = group(51)
            // Else there is only a chat with somebody else.
            put(known, known.create(1, if (isAsked) ana else ben, me)); reads()
            val old = ana.newest
            put(ana.replaceKey()); reads()
            val chat = group()
            val _ = chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Member)), if (what == "one before it") ana.newest else old)
            val add = chat.invite(2, ana, me, if (what == "the add") ana.newest else old)
            if (what == "a later one") { val _ = chat.invite(3, ana, Friend(account(4)).also { people += it }) }
            news.clear()
            put(chat, add); reads()
            suspend fun here() = db.read { it.long("SELECT count(*) FROM conversation WHERE server_id = '${chat.id.uuidString}'") }
            assertEquals(listOf(0L, 1L), listOf(here(), count("held_commit")), case)
            assertEquals(emptyList<RowNews>(), news.toList(), case)
            if (says) {
                acceptsAll(ana)
                assertEquals(listOf(1L, 0L), listOf(here(), count("held_commit")), case)
                assertEquals(listOf(RowNews.NewChat(chat.id)), news.toList(), case)
                return@world
            }
            clock += 31.days.inWholeMilliseconds
            reads()
            // The signer of the add is the one whose key is looked at. The commits that the server says are not kept here.
            assertEquals(listOf(0L, if (isAsked) 1L else 0L), listOf(here(), count("held_commit")), case)
            assertEquals(if (isAsked) emptyList() else listOf(RowNews.Dropped(chat.id, isComplete = false)), news.toList(), case)
            // The chat that asked them is gone, so nothing does any more.
            // It goes with its next turn.
            write("UPDATE conversation SET state = ${ChatState.DELETED}"); readsLater()
            assertEquals(0L, count("held_commit"), case)
        }
    }

    /** Its place is older than what the chat has let in. When the stored commits can be read it is refused, so it is when they cannot. */
    @Test fun anOldPlaceBeginsNothing() {
        for (isBroken in listOf(false, true)) world {
            val chat = group()
            put(chat, chat.create(1, ana, me))
            put(chat, chat.invite(2, ana, ben)); reads()
            write("UPDATE conversation SET state = ${ChatState.DELETED}, ingest_seq = 10")
            if (isBroken) write("UPDATE membership_change SET change = x'00' WHERE version = 1")
            val _ = chat.remove(3, ana, me)
            put(chat, chat.invite(4, ana, me)); reads()
            assertEquals(listOf(ChatState.DELETED, 2L, 0L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")), "$isBroken")
        }
    }

    /** No server gives the place 0, which stands here for a commit whose row has not come: the answer is none. */
    @Test fun aCommitWithoutAPlaceIsNoAnswer() {
        // Also beside a commit that nobody can read.
        for (more in listOf(emptyList(), listOf(noCommit))) world {
            val chat = group()
            val _ = chat.create(1, ana, ben)
            put(chat, chat.invite(2, ana, me))
            cuts["commits"] = { all -> all.map { it.replace("\"seq\":1,", "\"seq\":0,") } + more }
            assertEquals(Drained.Failed(null), read())
            assertEquals(listOf(0L, 0L), listOf(count("conversation"), count("held_commit")))
            cuts.clear()
            reads(); reads()
            assertEquals(listOf(ChatState.ACTIVE, 0L, 2L), listOf(number("state", chat), count("held_commit"), count("membership_change")))
        }
    }

    /** More commits wait for a new group than one row may ask questions. The server knows no such group any more, or has others in their place: each is over for good when it is decided, and the queue goes on. */
    @Test fun manyThatWaitEndInOneGo() {
        for (isGone in listOf(true, false)) world {
            val chat = group()
            val other = List(2) { n -> Friend(account(4 + n)).also { people += it } }
            val _ = chat.create(1, ana, ben)
            put(chat, chat.invite(2, ana, me))
            fun goesOn(who: Friend) = (3..30).map { seq -> if (seq % 2 == 1) chat.invite(seq, ana, who) else chat.remove(seq, ana, who) }
            cuts["commits"] = { it.unread(0) }
            for (commit in goesOn(other[0])) put(chat, commit)
            reads()
            assertEquals(listOf(0L, 29L), listOf(count("conversation"), count("held_commit")))
            cuts.clear(); news.clear()
            while (chat.commits.size > 2) { val _ = chat.commits.removeLast() }
            val _ = goesOn(other[1])
            if (isGone) fails["commits"] = isNone
            put(ben.head); readsLater()
            if (isGone) {
                assertEquals(listOf(0L, 0L), listOf(count("conversation"), count("held_commit")))
                assertEquals(listOf<RowNews>(RowNews.Dropped(chat.id, isComplete = false)), news.toList())
                assertEquals(1, asked.count { "commits" in it })
            } else assertEquals(listOf(ChatState.ACTIVE, 2L, 0L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
        }
    }

    /** The stored commits cannot be read, and the newest one that waits is not the server's. It goes, and the add behind it brings the group back. When the server lacks what is stored, that says nothing of the one that waits. */
    @Test fun aWrongWayOutHidesNoOther() {
        for (isStored in listOf(true, false)) world {
            val chat = group()
            put(chat, chat.create(1, ana, me, ben)); reads()
            put(chat, chat.remove(2, ana, me)); reads()
            write("UPDATE membership_change SET change = x'00' WHERE version = 1")
            if (!isStored) write("UPDATE membership_change SET commit_hash = x'07' WHERE version = 1")
            cuts["commits"] = { it.unread(0) }
            put(chat, chat.invite(3, ana, me)); reads()
            // Nor does a later commit that does not hold.
            if (isStored) {
                val _ = chat.invite(4, ana, Friend(account(5)).also { people += it })
                cuts.remove("commits")
                cuts["commits?after=3"] = { all -> all.map { it.replace(Regex("\"sig\":\"...."), "\"sig\":\"AAAA") } }
                reads(); reads()
                assertEquals(listOf(ChatState.LEFT, 2L, 1L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
                val _ = chat.commits.removeLast()
            }
            val wrong = chat.add(4, ana, CommitOp.Remove, listOf(me.id), chat.now.filter { it.account != me.id }, keep = false)
            val _ = chat.invite(4, ana, Friend(account(4)).also { people += it })
            cuts.clear()
            put(chat, wrong, seq = 4); reads()
            val expected = if (isStored) listOf(ChatState.ACTIVE, 3L, 0L) else listOf(ChatState.LEFT, 2L, 2L)
            assertEquals(expected, listOf(number("state", chat), number("membership_version", chat), count("held_commit")), "$isStored")
        }
    }

    /**
     * A server that sends the removal first and then the add, and keeps the removal back from its answer, opens the group once more: a limit. What the person writes there is sealed for the members of
     * that version, and each of them who has the removal refuses it at any place.
     */
    @Test fun whatIsWrittenAfterARemovalIsRefused() = world {
        val chat = group()
        val all = listOf(chat.create(1, ana, ben), chat.invite(2, ana, me), chat.remove(3, ana, me))
        var theirs = checkNotNull(MembershipChain.created(all[0], ana.devices.getValue(ana.newest).publicKey))
        for ((n, commit) in all.withIndex()) theirs = theirs.applyCommitRow(commit, (n + 1).toULong(), ana.devices.getValue(ana.newest).publicKey).chain
        assertEquals(3uL, theirs.receiveState.version)
        for (seq in listOf(4uL, 99uL)) assertEquals(MembershipVerdict.NotMember, theirs.check(2u, all[1].commitHash, me.id, seq))
        // An earlier place is behind the last row that they let in.
        assertNull(theirs.admit(3u))
    }

    /** One that waits does not fit what the server has. The others that wait there do not go with it. */
    @Test fun aWrongCommitTakesNoOtherWithIt() = world {
        val chat = group()
        val _ = chat.create(1, ana, ben)
        cuts["commits"] = { it.unread(0) }
        put(chat, chat.invite(2, ana, me))
        put(chat, chat.invite(3, ana, Friend(account(4)).also { people += it }, keep = false), seq = 3)
        reads()
        val _ = chat.invite(3, ana, Friend(account(5)).also { people += it })
        assertEquals(listOf(0L, 2L), listOf(count("conversation"), count("held_commit")))
        cuts.clear()
        readsLater()
        assertEquals(listOf(ChatState.ACTIVE, 2L, 0L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
        assertEquals(listOf<RowNews>(RowNews.NewChat(chat.id)), news.toList())
        // The server's own third one is no fork.
        put(chat, chat.commits.last().second); reads()
        assertEquals(ChatState.ACTIVE to 3L, number("state", chat) to number("membership_version", chat))
    }

    /** Two first commits of a chat of two at the same place, which no server gives: the later row is refused, as it is in a chat that is here. */
    @Test fun twoAtOnePlaceAreOne() = world {
        val chat = two(ana)
        fails["${ana.id.uuidString}/devices"] = isNone
        put(chat, chat.create(1, ana, me)); put(chat, chat.create(1, me, ana))
        val _ = chat.commits.removeLast()
        reads()
        assertEquals(1L, count("held_commit"))
        fails.clear()
        readsLater()
        assertEquals(listOf(ChatState.ACTIVE, 0L), listOf(number("state", chat), count("held_commit")))
    }

    /** What waited is over with the row that begins the chat, also in the stream: the next row is not kept back, and an add from before a removal lets nobody in later. */
    @Test fun whatWaitedIsOverWithTheRowThatBegins() {
        for (isOut in listOf(false, true)) world {
            val chat = group()
            val _ = chat.create(1, ana, ben)
            cuts["commits"] = { it.unread(0) }
            put(chat, chat.invite(2, ana, me)); reads()
            assertEquals(1L, count("held_commit"))
            cuts.clear()
            if (!isOut) {
                put(chat, chat.invite(3, ana, Friend(account(4)).also { people += it })); hears()
                assertEquals(listOf(ChatState.ACTIVE, 3L, 0L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
                put(chat, chat.remove(4, ana, me)); hears()
                assertEquals(ChatState.LEFT, number("state", chat))
                return@world
            }
            put(chat, chat.remove(3, ana, me)); hears()
            assertEquals(listOf(0L, 0L), listOf(count("conversation"), count("held_commit")))
            // Now the server says nothing of the removal.
            val _ = chat.commits.removeLast()
            reads()
            assertEquals(0L, count("conversation"))
        }
    }

    /**
     * The rows of a chat come in every order, and from each of them on the commits, or the lists of who signed them, can be had. It ends as when all came in their order and could be read, and on the
     * way nobody hears of a chat that is lost.
     */
    @Test fun theOrderOfTheRowsChangesNothing() {
        fun <T> orders(all: List<T>): List<List<T>> = if (all.isEmpty()) listOf(emptyList()) else all.flatMap { one -> orders(all - one).map { listOf(one) + it } }
        val wrong = LinkedHashSet<String>()
        var walked = 0
        for (kind in listOf("stays", "is out", "is back", "a broken one is out", "a broken one is back", "a chat of two")) {
            val isBroken = kind.startsWith("a broken")
            val count = when (kind) { "stays", "a broken one is out" -> 2; "is out", "a broken one is back", "a chat of two" -> 3; else -> 4 }
            var expected: String? = null
            for (order in orders((0 until count).toList())) for (missing in listOf("commits", "devices")) for (from in 0..count) world {
                val new = List(2) { n -> Friend(account(4 + n)).also { people += it } }
                val chat = if (kind == "a chat of two") two(ana) else group()
                val rows = ArrayList<Pair<Int, SignedCommit>>()
                when (kind) {
                    "a chat of two" -> {
                        rows += 1 to chat.create(1, ana, me)
                        rows += 5 to chat.create(5, me, ana)
                        val _ = ana.publish(adding = 1)
                        rows += 8 to chat.create(8, ana, me)
                    }
                    else -> {
                        val _ = if (isBroken) chat.create(1, ana, me) else chat.create(1, ana, ben)
                        if (isBroken) {
                            put(chat, chat.commits[0].second); reads()
                            write("UPDATE membership_change SET change = x'00'")
                        } else rows += 2 to chat.invite(2, ana, me)
                        rows += 3 to chat.invite(3, ana, new[0])
                        if (kind != "stays") rows += 4 to chat.remove(4, ana, me)
                        if (kind.endsWith("back")) rows += 5 to chat.invite(5, ana, me)
                    }
                }
                check(rows.size == count)
                news.clear()
                // Nobody here knows Ana, unless there was a chat with her.
                fun breaks() {
                    if (missing == "devices" && !isBroken) fails["${ana.id.uuidString}/devices"] = isNone else cuts["commits"] = { all -> List(all.size) { it }.fold(all) { some, n -> some.unread(n) } }
                }
                breaks()
                var isEnough = false
                for ((n, row) in order.withIndex()) {
                    if (n == from) { fails.clear(); cuts.clear() }
                    // A chat that is here takes no row from before its last one.
                    if (n >= from && rows[row].first > (number("ingest_seq", chat) ?: 0)) isEnough = true
                    put(chat, rows[row].second, seq = rows[row].first); reads()
                }
                fails.clear(); cuts.clear()
                // A row that came after all could be had is enough. Without one only the pause is left.
                if (!isEnough) clock += pause.inWholeMilliseconds
                reads(); reads()
                val state = if (count("conversation") == 0L) null else number("state", chat)
                val end = if (state == null || state == ChatState.LEFT) "out" else "$state ${number("membership_version", chat)} ${members(chat).map { it.id }.sortedBy { it.uuidString }}"
                // The server has only the last commit of a chat of two, so an earlier one begins none. The chat is there with the last.
                val lost = if (kind == "a chat of two" && state != null) emptyList() else news.filter { it is RowNews.Dropped || it is RowNews.Members && it.commit == null }
                val all = "$end, ${count("held_commit")} wait, $lost, ${news.count { it is RowNews.NewChat } <= 1}"
                // The first walk is the one in order, with everything at hand.
                val good = expected ?: all.also { expected = it }
                walked++
                if (all != good || lost.isNotEmpty()) wrong += "$kind, $order, $missing from $from: $all, not $good"
            }
        }
        // The orders of 2, 2, 3, 3, 3 and 4 rows, with two things that may be missing, up to each row or to the end.
        assertEquals(2 * (2 * 2 * 3 + 3 * 6 * 4 + 24 * 5) to "", walked to wrong.joinToString("\n"))
    }

    /** The process ends between the row that adds the account and the one that takes it out, and a person accepts in between: the chat ends closed, what they wrote stays unsent, and no row is lost. */
    @Test fun anAcceptBetweenTwoRowsDoesNotKeepTheGroup() {
        for (taps in listOf(false, true)) world {
            val chat = group()
            chat.states[me.id] = "request"
            val _ = chat.create(1, ana, ben)
            put(chat, chat.invite(2, ana, me)); reads()
            assertEquals(ChatState.REQUEST, number("state", chat))
            beginsAgain()
            if (taps) {
                write("UPDATE conversation SET state = ${ChatState.ACTIVE}, accepted_contact_id = added_by_contact_id")
                write("INSERT INTO outbox (conversation_id, client_id, kind, state, content, created_at, next_attempt_at) SELECT id, x'01', 0, 0, x'00', 0, 0 FROM conversation")
            }
            put(chat, chat.remove(3, ana, me))
            put(""""kind":"block","account_id":"${ben.id.uuidString}","blocked":true"""); reads()
            assertEquals(listOf(ChatState.LEFT, 3L, 1L), listOf(number("state", chat), number("membership_version", chat), count("block")))
            assertEquals(if (taps) listOf<String?>("0") else emptyList(), db.read { it.texts("SELECT state FROM outbox") })
        }
    }

    /** Everybody else has gone since, so the server names nobody but this account. That is a request like any other. */
    @Test fun aGroupThatAllOthersLeftIsNotLeft() = world {
        val chat = group()
        val _ = chat.create(1, ana, me)
        val made = chat.commits.last().second
        val _ = chat.add(2, ana, CommitOp.Leave, listOf(ana.id), listOf(Member(me.id, MemberRole.Admin)))
        chat.states[me.id] = "request"
        put(chat, made); reads()
        assertEquals(ChatState.REQUEST, number("state", chat))
        assertEquals(listOf(RowNews.NewChat(chat.id)), news.toList())
        put(chat, chat.commits.last().second); reads()
        assertEquals(ChatState.REQUEST to setOf(me), number("state", chat) to members(chat))
    }

    /** What the server does not say of this account is not said, and no accept. */
    @Test fun aChatWithoutThisAccountsWordIsARequest() = world {
        for ((n, maker) in listOf(ana, me).withIndex()) {
            val chat = group(50 + n)
            chat.unnamed += me.id
            put(chat, chat.create(1, maker, if (maker === me) ana else me)); reads()
            assertEquals(if (maker === me) ChatState.ACTIVE else ChatState.REQUEST, number("state", chat))
        }
    }

    /** The most that one row can need: every place of the group taken, each of them signed with a device that is gone since, and each one's key is another than the account's record has. */
    @Test fun theLargestGroupIsMadeInOneGo() = world {
        val all = (0 until 30).map { Friend(account(100 + it)).also { friend -> people += friend } }
        val chat = group()
        val _ = chat.add(1, ana, CommitOp.Create, emptyList(), (listOf(me, ana) + all).map { Member(it.id, if (it === me) MemberRole.Member else MemberRole.Admin) })
        for ((n, friend) in all.withIndex()) {
            val isMember = chat.now.first { it.account == me.id }.role == MemberRole.Member
            val _ = chat.add(2 + n, friend, if (isMember) CommitOp.Promote else CommitOp.Demote, listOf(me.id), chat.now.map { if (it.account == me.id) it.copy(role = if (isMember) MemberRole.Admin else MemberRole.Member) else it })
        }
        write("INSERT INTO engine_value (key, value) VALUES ('settings.record', ?)", """{"trust":{${all.joinToString(",") { """"${it.id.uuidString}":{"key":${data(it.key.publicKey.raw)}}""" }}}}""".toByteArray())
        for (friend in all) { val _ = friend.publish(adding = 1); val _ = friend.replaceKey() }
        put(chat, chat.commits.last().second); reads()
        assertEquals((all + me + ana).toSet(), members(chat))
        assertEquals(31L, number("membership_version", chat))
    }

    /** Commits that did not come are fetched. A device that was removed since signs none of them. */
    @Test fun aGapIsFilledFromTheServer() {
        for (isStolen in listOf(false, true)) world {
            val chat = group()
            put(chat, chat.create(1, ana, me)); reads()
            val old = ana.newest
            val _ = ana.publish(adding = 1)
            val _ = chat.invite(2, ana, ben, device = if (isStolen) old else ana.newest)
            val new = Friend(account(4)).also { people += it }
            val last = chat.invite(3, ana, new, device = ana.newest)
            if (isStolen) put(ana.publish(removing = setOf(old)))
            val row = put(chat, last)
            fails["commits"] = noNetwork
            assertEquals(Drained.Failed(null), read())
            assertEquals((row - 1).toULong(), drain.cursor())
            fails.clear()
            reads()
            if (isStolen) assertEquals(ChatState.UNVERIFIABLE, number("state", chat))
            else assertEquals(listOf(0L, 3L, 3L), listOf("state", "membership_version", "ingest_seq").map { number(it, chat) })
        }
    }

    /** A signer in the gap whom nobody here knows, and the server does not answer about them: the chat is not lost for that. */
    @Test fun aGapWithoutItsSignersWaits() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val _ = chat.invite(2, ana, ben)
        val _ = chat.add(3, ana, CommitOp.Promote, listOf(ben.id), chat.now.map { if (it.account == ben.id) it.copy(role = MemberRole.Admin) else it })
        val new = Friend(account(4)).also { people += it }
        val was = ben.head
        val _ = ben.publish(adding = 1)
        val _ = chat.invite(4, ben, new)
        put(chat, chat.invite(5, ana, Friend(account(5)).also { people += it }))
        fails["${ben.id.uuidString}/devices"] = noNetwork
        assertEquals(Drained.Failed(null), read())
        assertEquals(ChatState.ACTIVE, number("state", chat))
        fails.clear()
        // The server has no list of them, or the one that it has is without the device: unknown is not removed.
        val signed = ben.head
        for (way in listOf("none", "an older one")) {
            if (way == "none") fails["${ben.id.uuidString}/devices"] = isNone else {
                fails.clear()
                turns["${ben.id.uuidString}/devices"] = { it.replace(wire(signed), wire(was)) }
            }
            reads()
            assertEquals(listOf(ChatState.ACTIVE, 1L, 1L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")), way)
        }
        turns.clear()
        readsLater()
        assertEquals(ChatState.ACTIVE to 5L, number("state", chat) to number("membership_version", chat))
    }

    /** An answer that lacks what it owes is none. It blames nobody who signed, and it holds nothing up either: the commit waits like one whose signer is unknown, and not for ever. */
    @Test fun aShortAnswerInAGapIsNone() {
        for (what in listOf("the first", "the last", "both", "one that nobody can read", "a refusal")) world {
            val chat = group()
            put(chat, chat.create(1, ana, me)); reads()
            val _ = chat.invite(2, ana, ben)
            val _ = chat.invite(3, ana, Friend(account(4)).also { people += it })
            put(chat, chat.invite(4, ana, Friend(account(5)).also { people += it }))
            when (what) {
                "the first" -> hidden += 2uL
                "the last" -> hidden += 3uL
                "both" -> hidden += listOf(2uL, 3uL)
                "one that nobody can read" -> cuts["commits"] = { it.unread(0) }
                else -> fails["commits"] = isNone
            }
            reads(); reads()
            assertEquals(listOf(ChatState.ACTIVE, 1L, 1L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")), what)
            if (what == "the last") {
                news.clear()
                clock += 31.days.inWholeMilliseconds
                reads()
                assertEquals(ChatState.UNVERIFIABLE to 0L, number("state", chat) to count("held_commit"))
                assertEquals(listOf(RowNews.Members(chat.id, null)), news.toList())
                return@world
            }
            hidden.clear(); fails.clear(); cuts.clear()
            readsLater()
            assertEquals(listOf(ChatState.ACTIVE, 4L, 0L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")), what)
        }
    }

    /** The commits before it are fetched, and only then it shows that nobody here knows the device of the row itself. */
    @Test fun whoSignedAfterAGapIsAskedFor() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val _ = chat.invite(2, ana, ben)
        val _ = ana.publish(adding = 1)
        put(chat, chat.invite(3, ana, Friend(account(4)).also { people += it })); reads()
        assertEquals(listOf(ChatState.ACTIVE, 3L, 0L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
    }

    /** One who signed in the gap has a change that waits for a person: the row waits with it. */
    @Test fun aGapWaitsForAPerson() = world {
        val chat = group()
        put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(me, ana, ben).map { Member(it.id, MemberRole.Admin) })); reads()
        checks(ana)
        put(ana.replaceKey())
        val _ = chat.invite(2, ana, Friend(account(4)).also { people += it })
        put(chat, chat.invite(3, ben, Friend(account(5)).also { people += it })); reads()
        assertEquals(listOf(ChatState.ACTIVE, 1L, 1L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
        acceptsAll(ana)
        assertEquals(listOf(ChatState.ACTIVE, 3L, 0L), listOf(number("state", chat), number("membership_version", chat), count("held_commit")))
    }

    /** Commits that this phone knows before their rows come (409 `membership_stale`) stay known: each row takes its own, and another one in its place is a fork. */
    @Test fun whatIsAheadStaysKnown() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val second = chat.invite(2, ana, ben)
        val third = chat.invite(3, ana, Friend(account(4)).also { people += it })
        db.write { db ->
            val pins = StorePins(db, me.id, clock)
            val chains = StoreChains(db, pins, me.id, clock) {}
            val here = checkNotNull(chains.conversation(chat.id))
            chains.save(here, (chains.chain(here) as StoreChains.Stored.Here).chain.handleStale(3u, listOf(second, third), CurrentKeys.of(pins::pin)).chain)
        }
        assertEquals(listOf(1L, 3L), listOf("membership_version", "send_version").map { number(it, chat) })
        put(chat, second); reads()
        assertEquals(listOf(2L, 3L, 1L), listOf("membership_version", "send_version", "(SELECT count(*) FROM membership_change WHERE received = 0)").map { number(it, chat) })
        val _ = chat.commits.removeLast()
        put(chat, chat.invite(3, ana, Friend(account(5)).also { people += it })); reads()
        assertEquals(ChatState.UNVERIFIABLE, number("state", chat))
    }

    /** A chat of two that was made more than once: one of its commits is of a device that no list here names any more. The list is asked for, and none is lost. */
    @Test fun aChatOfTwoKeepsAllItsCommits() = world {
        val chat = two(ana)
        val old = ana.newest
        put(chat, chat.create(1, me, ana)); reads()
        put(chat, chat.create(2, ana, me)); reads()
        val _ = ana.publish(adding = 1)
        val _ = ana.publish(removing = setOf(old))
        forgets(ana)
        put(ana.head)
        val signed = suspend { db.read { db -> db.fetchAll("SELECT hex(change) FROM membership_change ORDER BY seq") { it.text(0) } } }
        val before = signed()
        // The server does not say the earlier lists. What is stored stays, the chat goes on as it was, and the commit waits.
        fails["history"] = isNone
        put(chat, chat.create(5, ana, me)); reads(); reads()
        assertEquals(before, signed())
        assertEquals(listOf(ChatState.ACTIVE, 1L, 5L), listOf(number("state", chat), count("held_commit"), number("ingest_seq", chat)))
        fails.clear()
        readsLater()
        assertEquals(listOf(3L, 0L, 5L), listOf(count("membership_change"), count("held_commit"), number("ingest_seq", chat)))
        assertEquals(before, signed().take(2))
    }

    /** A stored commit is damaged. The chain is there and cannot be read: nothing of it is replaced, but for the commit that puts this account back in, when the server has all that is here. */
    @Test fun aDamagedChainIsKept() {
        for (how in listOf("another commit", "back in", "back in elsewhere")) world {
            val chat = group()
            put(chat, chat.create(1, ana, me)); reads()
            put(chat, chat.invite(2, ana, ben)); reads()
            write("UPDATE membership_change SET change = x'00' WHERE version = 2")
            if (how == "another commit") {
                put(chat, chat.invite(3, ana, Friend(account(4)).also { people += it })); reads()
                assertEquals(listOf(ChatState.ACTIVE, 2L, 1L, 2L), listOf(number("state", chat), count("membership_change"), count("held_commit"), number("membership_version", chat)), how)
                return@world
            }
            val _ = chat.remove(3, ana, me)
            if (how == "back in elsewhere") write("UPDATE membership_change SET commit_hash = x'07' WHERE version = 1")
            chat.states[me.id] = "request"
            put(chat, chat.invite(4, ana, me)); reads()
            if (how == "back in") assertEquals(listOf(ChatState.REQUEST, 4L, 0L, 4L), listOf(number("state", chat), count("membership_change"), count("held_commit"), number("membership_version", chat)), how)
            else assertEquals(listOf(ChatState.ACTIVE, 2L, 1L, 2L), listOf(number("state", chat), count("membership_change"), count("held_commit"), number("membership_version", chat)), how)
        }
    }

    /** `TrustDeliveryTests.aCommitFromAnUnknownDeviceWaitsForItsList`, and what comes behind it waits with it. */
    @Test fun aCommitFromAnUnknownDeviceWaitsForItsList() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val was = ana.head
        val list = ana.publish(adding = 1)
        // The server does not show the list yet.
        ana.lists.removeLast()
        val device = list.list.devices.map { it.deviceID }.first { d -> was.list.device(d) == null }
        put(chat, chat.invite(2, ana, ben, device)); put(chat, chat.invite(3, ana, Friend(account(4)).also { people += it }, was.list.devices.single().deviceID)); reads()
        assertEquals(listOf(2L, 1L, 3L), listOf(count("held_commit"), number("membership_version", chat), number("ingest_seq", chat)))
        // The same again fills nothing.
        put(chat, chat.commits[1].second, seq = 4); reads()
        assertEquals(2L, count("held_commit"))
        ana.lists += list
        // The queue is not read again for it.
        put(list); hears()
        assertEquals(listOf(0L, 3L, 0L), listOf(count("held_commit"), number("membership_version", chat), number("state", chat)))
        assertEquals(4, members(chat).size)
    }

    /** One list lets many chats go on, and each asks for itself. The list is taken all the same, and without the network they do not all try. */
    @Test fun manyChatsWaitForOneList() = world {
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        val new = list.list.devices.last().deviceID
        val chats = (0 until 40).map { group(100 + it) }
        for (chat in chats) put(chat, chat.create(1, ana, me))
        reads()
        for (chat in chats) {
            val _ = chat.invite(2, ana, ben)
            put(chat, chat.remove(3, ana, ben, new))
        }
        reads()
        assertEquals(40L, count("held_commit"))
        ana.lists += list
        fails["commits"] = noNetwork
        asked.clear()
        put(list); hears()
        assertEquals(ana.head to 40L, checkNotNull(pins(ana)).head to count("held_commit"))
        assertEquals(1, asked.count { "commits" in it })
        // One chat that the server says nothing of keeps no other back.
        // A server that is not well says so of every question.
        fails["commits"] = refusal(503)
        reads()
        assertEquals(1, asked.count { "commits" in it })
        fails.clear()
        fails["${chats[0].id.uuidString}/commits"] = refusal(403)
        // Twenty have a turn at each end of the queue. The one that was asked about when nobody answered comes behind those that nobody was asked about.
        reads()
        assertEquals(20L, count("held_commit"))
        reads()
        assertEquals(1L, count("held_commit"))
        assertEquals(listOf(1L, 3L, 3L), listOf(0, 1, 39).map { number("membership_version", chats[it]) })
        fails.clear()
        reads()
        assertEquals(1L, count("held_commit"))
        readsLater()
        assertEquals(0L to 3L, count("held_commit") to number("membership_version", chats[0]))
    }

    /** `TrustPolicyTests`: this account was taken out by a commit that had to wait. */
    @Test fun whoIsTakenOutByACommitThatWaitedIsOut() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        put(chat, chat.remove(2, ana, me, list.list.devices.last().deviceID)); reads()
        assertEquals(ChatState.ACTIVE to 1L, number("state", chat) to count("held_commit"))
        ana.lists += list
        // No row says that the list is there. The next time that the queue is read to its end is enough.
        fails["devices"] = noNetwork
        readsLater()
        assertEquals(ChatState.ACTIVE to 1L, number("state", chat) to count("held_commit"))
        fails.clear()
        reads()
        assertEquals(listOf<Any?>(ChatState.LEFT, 0L, setOf(ana, ben)), listOf(number("state", chat), count("held_commit"), members(chat)))
    }

    /** What cannot be read, or is about nothing here, takes its place and does nothing else. */
    @Test fun rowsAboutNothingArePassed() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val other = group(51)
        val theirs = other.create(2, ana, me)
        put(chat, theirs, seq = 2)
        // Nor does it make a chat that this phone has not.
        put(group(52).also { it.commits += other.commits }, theirs, seq = 2)
        put(""""kind":"commit","seq":3,"conversation_id":"${chat.id.uuidString}","commit":"AAAA","sig":"AAAA"""")
        put(""""kind":"void"""")
        put(""""kind":"of tomorrow"""")
        state(Chat(account(77)), "deleted")
        accepted(chat, ana); accepted(Chat(account(78)), ben)
        reads()
        assertEquals(listOf(1L, 0L, 1L, 0L), listOf(count("conversation"), number("state", chat), number("membership_version", chat), count("held_commit")))
    }

    /** `TrustDeliveryTests.aCommitFromARemovedDeviceIsRefused`. */
    @Test fun aCommitFromARemovedDeviceIsRefused() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val old = ana.newest
        val _ = ana.publish(adding = 1)
        put(ana.publish(removing = setOf(old)))
        put(chat, chat.invite(2, ana, ben, old)); reads()
        assertEquals(ChatState.UNVERIFIABLE to setOf(me, ana), number("state", chat) to members(chat))
        assertEquals(RowNews.Members(chat.id, null), news.last())
        // For good.
        put(chat, chat.invite(3, ana, Friend(account(4)).also { people += it })); reads()
        assertEquals(ChatState.UNVERIFIABLE to 0L, number("state", chat) to count("held_commit"))
        assertEquals(setOf(me, ana), members(chat))
    }

    /** A removal holds in every later queue for the commits of a group too, whatever their number. */
    @Test fun aRemovedDeviceChangesNoGroupInALaterQueue() {
        for (way in listOf("begins anew", "signs in again")) world {
            val chat = group()
            put(chat, chat.create(1, ana, me)); reads()
            val old = ana.newest
            val _ = ana.publish(adding = 1)
            put(ana.publish(removing = setOf(old))); reads()
            if (way == "signs in again") signsInAgain() else queueBeginsAnew()
            put(chat, chat.invite(2, ana, ben, old)); reads()
            assertEquals(ChatState.UNVERIFIABLE to setOf(me, ana), number("state", chat) to members(chat), way)
        }
    }

    /** A commit that waited keeps the place that it had in its own queue: one from before the removal counts, one from after it does not. */
    @Test fun aCommitThatWaitedKeepsItsQueue() {
        for (isAfter in listOf(false, true)) world {
            put(ana.head); put(ben.head)
            val chat = group()
            put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(me.id, MemberRole.Member), Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Admin)))); reads()
            val list = ben.publish(adding = 1)
            ben.lists.removeLast()
            put(chat, chat.invite(2, ben, Friend(account(4)).also { people += it }, list.list.devices.last().deviceID))
            val old = ana.newest
            val _ = ana.publish(adding = 1)
            val gone = ana.publish(removing = setOf(old))
            if (isAfter) put(gone)
            put(chat, chat.invite(3, ana, Friend(account(5)).also { people += it }, old))
            if (!isAfter) put(gone)
            reads()
            assertEquals(2L, count("held_commit"))
            queueBeginsAnew()
            ben.lists += list
            put(list); reads()
            assertEquals(if (isAfter) ChatState.UNVERIFIABLE to 2L else ChatState.ACTIVE to 3L, number("state", chat) to number("membership_version", chat), "$isAfter")
            assertEquals(0L, count("held_commit"))
        }
    }

    /** No key of the device made the signature, that of a change which waits included: that does not get better with time. */
    @Test fun aForgedCommitIsRefused() {
        for (whose in listOf("a device that was removed", "a device of a change")) world {
            val chat = group()
            put(chat, chat.create(1, ana, me)); reads()
            val old = ana.newest
            if (whose == "a device of a change") { checks(ana); put(ana.replaceKey()) } else { val _ = ana.publish(adding = 1); put(ana.publish(removing = setOf(old))) }
            val device = if (whose == "a device of a change") ana.newest else old
            ana.devices[device] = DeviceKey()
            put(chat, chat.invite(2, ana, ben, device)); reads()
            assertEquals(ChatState.UNVERIFIABLE to 0L, number("state", chat) to count("held_commit"), whose)
        }
    }

    /** What stood behind another one is looked at only now, and what it needs is asked for then. No answer is no reason to give the chat up. */
    @Test fun aCommitThatWaitedMayNeedOthers() {
        for (broken in listOf("devices", "devices/history")) world {
            val chat = group()
            // Ben is known here as he was before his last two lists, or not at all.
            if (broken != "devices") put(ben.head)
            put(chat, chat.create(1, ana, me)); reads()
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            put(chat, chat.invite(2, ana, ben, list.list.devices.last().deviceID))
            val _ = chat.add(3, ana, CommitOp.Promote, listOf(ben.id), chat.now.map { if (it.account == ben.id) it.copy(role = MemberRole.Admin) else it })
            repeat(2) { val _ = ben.publish(adding = 1) }
            val _ = chat.invite(4, ben, Friend(account(4)).also { people += it })
            put(chat, chat.invite(5, ana, Friend(account(5)).also { people += it })); reads()
            assertEquals(2L, count("held_commit"), broken)
            ana.lists += list
            fails["${ben.id.uuidString}/$broken"] = noNetwork
            put(list); reads()
            assertEquals(listOf(ChatState.ACTIVE, 1L, 2L), listOf(number("state", chat), count("held_commit"), number("membership_version", chat)), broken)
            // It is a question without an answer, and not one that is decided without: the end of the queue does not ask it again.
            assertEquals(1, asked.count { it.substringBefore('?').endsWith("${ben.id.uuidString}/$broken") }, broken)
            fails.clear()
            reads()
            assertEquals(listOf(ChatState.ACTIVE, 0L, 5L), listOf(number("state", chat), count("held_commit"), number("membership_version", chat)), broken)
        }
    }

    /** What a row lets go on is done before the next one, which finds the chat as it would be had nothing waited. */
    @Test fun theNextRowComesAfterWhatWaited() = world {
        val chat = group()
        chat.states[me.id] = "request"
        put(chat, chat.create(1, ana, me)); reads()
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        put(chat, chat.invite(2, ana, ben, list.list.devices.last().deviceID)); reads()
        ana.lists += list
        put(list)
        state(chat, "deleted")
        news.clear(); reads()
        assertEquals(listOf("NewDevices", "Members", "Chat"), news.map { it.toString() })
        assertEquals(listOf(ChatState.DELETED, 0L, 2L), listOf(number("state", chat), count("held_commit"), number("membership_version", chat)))
    }

    /** One that waits for a person's answer about a key never grows old. Every other one does. */
    @Test fun aHeldCommitWaitsForAPersonAndNotForTheServer() {
        // Whose key waits for a person: nobody's, that of whoever signed it (who may be no member here yet), that of another member.
        for (whose in listOf("nobody", "the signer", "a member")) world {
            val chat = group()
            put(chat, chat.create(1, ana, me, ben)); reads()
            val asked = if (whose == "a member") ben else ana
            if (whose != "nobody") {
                db.write { val _ = StorePins(it, me.id, clock).decide(asked.id, TrustEvent.Code(asked.key.publicKey, null, null)) }
                put(asked.replaceKey())
            }
            val new = Friend(account(4)).also { people += it }
            if (whose != "the signer") { val _ = ana.publish(adding = 1) }
            put(chat, chat.invite(2, ana, new))
            if (whose != "the signer") ana.lists.removeLast()
            reads()
            assertEquals(1L, count("held_commit"), whose)
            if (whose == "the signer") write("UPDATE member SET left_version = 1 WHERE contact_id = (SELECT id FROM contact WHERE account_id = ?)", ana.id.uuidString)
            clock += 31.days.inWholeMilliseconds
            reads()
            assertEquals(if (whose == "nobody") ChatState.UNVERIFIABLE to 0L else ChatState.ACTIVE to 1L, number("state", chat) to count("held_commit"), whose)
            if (whose != "the signer") return@world
            db.write { val _ = StorePins(it, me.id, clock).decide(ana.id, TrustEvent.Accept(ana.head.listHash)) }
            drain.goOn(this, works.afterAccept(ana.id))
            assertEquals(listOf(0L, 0L, 2L), listOf(number("state", chat), count("held_commit"), number("membership_version", chat)))
        }
    }

    /** The person answers, and the commit still waits for a device: from then on it has as long as any other. */
    @Test fun afterTheAnswerItsAgeCounts() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        checks(ana)
        put(ana.replaceKey())
        val _ = ana.publish(adding = 1)
        put(chat, chat.invite(2, ana, ben))
        ana.lists.removeLast()
        reads()
        clock += 31.days.inWholeMilliseconds
        reads()
        assertEquals(ChatState.ACTIVE to 1L, number("state", chat) to count("held_commit"))
        accepts(ana)
        assertEquals(listOf(ana.id.uuidString to false), lines(chat))
        clock += 29.days.inWholeMilliseconds
        reads()
        assertEquals(ChatState.ACTIVE to 1L, number("state", chat) to count("held_commit"))
        clock += 2.days.inWholeMilliseconds
        reads()
        assertEquals(ChatState.UNVERIFIABLE to 0L, number("state", chat) to count("held_commit"))
        assertEquals(RowNews.Members(chat.id, null), news.last())
    }

    /** Two people signed what waits, and the one whose change is accepted is no member here: all that waits in the chat begins anew, the other's commit too. */
    @Test fun afterTheAnswerAllThatWaitsThereBeginsAnew() = world {
        put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        checks(ben)
        put(ben.replaceKey())
        val _ = ben.publish(adding = 1)
        val _ = chat.invite(2, ana, ben)
        val _ = chat.add(3, ana, CommitOp.Promote, listOf(ben.id), chat.now.map { if (it.account == ben.id) it.copy(role = MemberRole.Admin) else it })
        put(chat, chat.invite(4, ben, Friend(account(4)).also { people += it }))
        put(chat, chat.invite(5, ana, Friend(account(5)).also { people += it }))
        ben.lists.removeLast()
        reads()
        assertEquals(2L to setOf(me, ana), count("held_commit") to members(chat))
        clock += 31.days.inWholeMilliseconds
        accepts(ben)
        clock += 29.days.inWholeMilliseconds
        reads()
        assertEquals(ChatState.ACTIVE to 2L, number("state", chat) to count("held_commit"))
        clock += 2.days.inWholeMilliseconds
        reads()
        assertEquals(ChatState.UNVERIFIABLE to 0L, number("state", chat) to count("held_commit"))
    }

    /** The one whose change is accepted is a member, and signed nothing of what waits. */
    @Test fun afterAMembersAnswerWhatWaitsThereBeginsAnew() = world {
        put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        checks(ben)
        put(ben.replaceKey())
        val _ = ana.publish(adding = 1)
        put(chat, chat.invite(2, ana, Friend(account(4)).also { people += it }))
        ana.lists.removeLast()
        reads()
        clock += 29.days.inWholeMilliseconds
        accepts(ben)
        clock += 29.days.inWholeMilliseconds
        reads()
        assertEquals(ChatState.ACTIVE to 1L, number("state", chat) to count("held_commit"))
    }

    /** A change waits, and the chat with them comes later: a request that is accepted, somebody who comes in, a chat that is new here. Its line comes with it, once. */
    @Test fun theLineOfAChangeComesWithTheChat() {
        for (how in listOf("accepted", "comes in", "comes in after a wait", "is new")) world {
            val chat = group()
            if (how != "is new") {
                chat.states[me.id] = "request"
                put(chat, if (how == "accepted") chat.create(1, ana, me, ben) else chat.create(1, ana, me))
            }
            put(ben.head); reads()
            if (how.startsWith("comes in")) write("UPDATE conversation SET state = 0")
            // This account's own change is no line in a chat.
            write("UPDATE contact SET key_state = 2 WHERE account_id = ?", me.id.uuidString)
            checks(ben)
            put(ben.replaceKey()); reads()
            assertEquals(emptyList<Any>(), lines(chat), how)
            repeat(2) {
                when (how) {
                    "accepted" -> state(chat, "accepted")
                    "comes in after a wait" -> if (it == 0) {
                        val list = ana.publish(adding = 1)
                        ana.lists.removeLast()
                        put(chat, chat.invite(2, ana, ben, list.list.devices.last().deviceID)); reads()
                        assertEquals(1L to emptyList<Any>(), count("held_commit") to lines(chat))
                        ana.lists += list
                        put(list)
                    }
                    "comes in" -> put(chat, chat.invite(2 + it, ana, if (it == 0) ben else Friend(account(4)).also { friend -> people += friend }))
                    else -> put(chat, if (it == 0) chat.create(1, ana, me, ben) else chat.invite(2, ana, Friend(account(4)).also { friend -> people += friend }))
                }
                reads()
                assertEquals(listOf(ben.id.uuidString to true), lines(chat), how)
            }
        }
    }

    /** The stored pin of somebody is damaged: it is made again of the signed lists beside it. A change that waited goes on waiting, and until a person answers nothing new begins with that key. */
    @Test fun aDamagedPinIsMadeAgain() = world {
        put(ana.head); put(ben.head)
        val gone = ben.newest
        val _ = ben.publish(adding = 1)
        put(ben.publish(removing = setOf(gone))); reads()
        checks(ana); checks(ben)
        put(ana.replaceKey()); reads()
        write("UPDATE contact SET trust_record = x'00'")
        assertEquals(listOf(KeyState.Changed, KeyState.Verified), listOf(ana, ben).map { pins(it)?.state })
        assertEquals(ana.head, checkNotNull(pins(ana)).candidate?.head)
        assertEquals(ben.head to setOf(gone), checkNotNull(pins(ben)).let { it.head to it.removed.keys.toSet() })
        // The table of devices may know of a removal that the lists do not show.
        write("UPDATE contact_device SET removed = 1 WHERE device_id = ?", ben.newest.uuidString)
        assertEquals(setOf(gone, ben.newest), checkNotNull(pins(ben)).removed.keys.toSet())
        write("UPDATE contact SET candidate_list = NULL")
        assertEquals(KeyState.Changed to null, checkNotNull(pins(ana)).let { it.state to it.candidate })
        val chat = group()
        put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(ana.id, MemberRole.Admin), Member(me.id, MemberRole.Member)), ana.lists.first().list.devices.single().deviceID)); reads()
        assertEquals(0L, count("conversation"))
        write("UPDATE contact SET state = 3")
        assertTrue(checkNotNull(pins(ben)).deleted)
    }

    /** What a person decides here does not wait for a settings record that cannot be read, and is kept. A list does wait: what the account checked is not known. */
    @Test fun aPersonsAnswerDoesNotWaitForTheRecord() = world {
        put(ana.head); put(ben.head); reads()
        checks(ben)
        put(ben.replaceKey()); reads()
        write("INSERT INTO engine_value (key, value) VALUES ('settings.record', x'00')")
        assertNull(runCatching { checks(ana); accepts(ben) }.exceptionOrNull())
        assertEquals(listOf(KeyState.Verified, KeyState.Tofu), listOf(ana, ben).map { checkNotNull(pins(it)).state })
        assertEquals(listOf(clock, 1L), db.read { listOf(it.long("SELECT verified_at FROM contact WHERE account_id = '${ana.id.uuidString}'"), it.long("SELECT verified_method FROM contact WHERE account_id = '${ana.id.uuidString}'")) })
        put(ana.replaceKey())
        assertTrue(runCatching { read() }.isFailure)
        assertEquals((last - 1).toULong(), drain.cursor())
        // Choices that cannot be read are put aside: nobody can say what they were, and the next ones are kept.
        write("DELETE FROM engine_value WHERE key = 'settings.record'")
        write("UPDATE engine_value SET value = x'00' WHERE key = 'settings.trust'")
        assertNull(runCatching { reads() }.exceptionOrNull())
        assertEquals(KeyState.Changed, checkNotNull(pins(ana)).state)
        assertNull(runCatching { accepts(ana) }.exceptionOrNull())
        assertTrue(checkNotNull(db.read { StorePins(it, me.id, clock).entry(ana.id) }).names(ana.key.publicKey))
    }

    /** Another phone's person accepted the key that this phone had taken by itself: that stays the stronger word. */
    @Test fun whatWasTakenByItselfReplacesNoAnswer() = world {
        val key = ana.key.publicKey
        for ((record, mark) in listOf("\"verified\":true" to "Checked", "\"verified\":false" to "Accepted", "\"auto\":true" to "Auto")) {
            write("DELETE FROM engine_value")
            write("INSERT INTO engine_value (key, value) VALUES ('settings.record', ?)", """{"trust":{"${ana.id.uuidString}":{"key":${data(key.raw)},$record}}}""".toByteArray())
            db.write { TrustChoices.keep(it, ana.id, TrustChoice(key, TrustMark.Auto, null)) }
            assertEquals(mark, "${db.read { StorePins(it, me.id, clock).entry(ana.id) }?.mark}")
            val other = ben.key.publicKey
            db.write { TrustChoices.keep(it, ana.id, TrustChoice(other, TrustMark.Auto, null)) }
            assertEquals(mark != "Checked", checkNotNull(db.read { StorePins(it, me.id, clock).entry(ana.id) }).names(other))
        }
    }

    /** A server that sends what cannot be applied, on and on. */
    @Test fun whatWaitsHasALimit() = world {
        val chat = group()
        put(chat, chat.create(1, ana, me)); reads()
        val stranger = DeviceKey()
        val device = ID16(77u, 77u)
        ana.devices[device] = stranger
        for (seq in 2..66) put(chat, chat.invite(seq, ana, Friend(account(100 + seq)), device, keep = false), seq)
        reads()
        assertEquals(ChatState.UNVERIFIABLE to 0L, number("state", chat) to count("held_commit"))
        assertEquals(RowNews.Members(chat.id, null), news.last())
    }
}
