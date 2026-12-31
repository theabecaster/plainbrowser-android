package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.AttachmentRef
import com.plainbrowser.core.messagescore.Body
import com.plainbrowser.core.messagescore.Body.ReceiptState
import com.plainbrowser.core.messagescore.BodyEncoder
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.CardData
import com.plainbrowser.core.messagescore.CommitOp
import com.plainbrowser.core.messagescore.Envelope
import com.plainbrowser.core.messagescore.EnvelopeClass.Control
import com.plainbrowser.core.messagescore.EnvelopeClass.Message
import com.plainbrowser.core.messagescore.EnvelopeClass.SelfCopy
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.KeyState
import com.plainbrowser.core.messagescore.Member
import com.plainbrowser.core.messagescore.MemberRole
import com.plainbrowser.core.messagescore.MentionRange
import com.plainbrowser.core.messagescore.Notify
import com.plainbrowser.core.messagescore.PrekeyPrivate
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.ReplyTarget
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.messagescore.TrustEvent
import com.plainbrowser.core.signposts.QueueFailures
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.core.storage.StandInKeys
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What people send, from the row of the queue to the store (docs/plan/05, MS-205 to 221), against the shipped engine of the iPhone at the pin. */
internal class EnvelopeRowsTests : RowsCase() {
    private fun text(words: String) = BodyEncoder.text(words)
    private val thumb = "\uD83D\uDC4D"

    private suspend fun World.rows(sql: String, columns: Int = 1): List<List<Any?>> = db.read { db ->
        db.fetchAll(sql) { row -> List(columns) { i -> if (row.isNull(i)) null else row.text(i) } }
    }
    private suspend fun World.one(sql: String): Any? = rows(sql).single().single()
    private suspend fun World.words() = rows("SELECT body FROM message ORDER BY sort_key").map { it.single() }
    private suspend fun World.failures() = rows("SELECT result FROM receive_failure ORDER BY client_id").map { "${it.single()}".toInt() }

    private suspend fun refuses(body: suspend () -> Unit) = try { body(); false } catch (_: IllegalStateException) { true }

    /** A group of this account, [ana] and [ben], in which both lists are known. */
    private suspend fun World.start(): Chat {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        news.clear()
        return chat
    }

    @Test fun aMessageStandsAtItsPlace() = world {
        val chat = start()
        val range = listOf(MentionRange(me.id, 0, 3))
        val first = says(chat, ana, text("one"), 4)
        val ping = says(chat, ben, BodyEncoder.text("@me look", listOf(me.id), range), 6, notify = Notify.Ping)
        // A ping that names nobody is none.
        val _ = says(chat, ben, text("nobody"), 7, notify = Notify.Ping)
        reads()
        assertEquals(
            listOf(listOf("one", "4", "4", "3", "1", "0", "1"), listOf("@me look", "6", "6", "3", "3", "1", "1"), listOf("nobody", "7", "7", "3", "1", "0", "1")),
            rows("SELECT body, seq, sort_key, state, notify, mentions_me, counted FROM message ORDER BY seq", 7),
        )
        assertEquals(listOf(7L, 7L, 3L, clock + 9), listOf("ingest_seq", "last_seq", "unread_count", "last_activity_at").map { number(it, chat) })
        assertEquals(listOf(RowNews.Landed(chat.id, ana.id, first, 4u), RowNews.Changed(chat.id), RowNews.Landed(chat.id, ben.id, ping, 6u)), news.take(3))
        // The same place again is passed. Another place is the same message.
        sent += sent[3].replace("\"q\":4", "\"q\":${++last}")
        reads()
        val _ = says(chat, ana, text("another"), 8, client = first)
        reads()
        assertEquals(3L to 8L, count("message") to number("ingest_seq", chat))
        assertEquals(emptyList<Int>(), failures())
    }

    /** What a report shows a moderator: the envelope as its sender signed it, for 30 days, and nothing of this account's own. */
    @Test fun whatOthersSayIsKeptForAReport() = world {
        val chat = start()
        val said = says(chat, ana, text("one"), 4)
        val card = says(chat, ana, BodyEncoder.card(CardData("https://example.com/a"), null), 5)
        val mine = says(chat, me, text("mine"), 6, kind = SelfCopy, notify = Notify.None)
        val _ = says(chat, ana, BodyEncoder.editText(said, "two"), 7, kind = Control, notify = Notify.None)
        val _ = says(chat, ana, """{"t":"edit","target":"${card.uuidString}","mode":"card_data","url":"https://example.com/a","title":"T"}""".toByteArray(), 8, kind = Control, notify = Notify.None)
        val _ = says(chat, ben, BodyEncoder.reaction(said, ana.id, thumb, false), 9, notify = Notify.None)
        val _ = says(chat, ana, BodyEncoder.reaction(said, ana.id, "$thumb and words", false), 10, notify = Notify.None)
        val _ = says(chat, me, BodyEncoder.reaction(said, ana.id, thumb, false), 11, kind = SelfCopy, notify = Notify.None)
        val _ = says(chat, ben, BodyEncoder.groupMeta(chat.commits.last().second.commitHash, Body.GroupChange.Name("Name", null)), 12, kind = Control, notify = Notify.None)
        // A change that did not count is no evidence.
        val _ = says(chat, ben, BodyEncoder.unsend(said, 4u), 13, kind = Control, notify = Notify.None, retracts = 4)
        reads()
        assertEquals(0, failures().size)
        val until = "${clock + 30.days.inWholeMilliseconds}"
        assertEquals(listOf(4, 5, 7, 8, 12).map { listOf("$it", until) }, rows("SELECT seq, keep_until FROM message_evidence ORDER BY seq", 2))
        assertEquals(listOf(listOf("9", "1", until), listOf("10", "0", null), listOf("11", "0", null)), rows("SELECT seq, evidence IS NOT NULL, keep_until FROM reaction ORDER BY seq", 3))
        val kept = db.read { db -> db.fetchOne("SELECT evidence, author_device FROM message_evidence WHERE seq = 7") { it.blob(0)!! to it.text(1) } }!!
        val p = Envelope.parse(kept.first.copyOf(checkNotNull(Envelope.bucket(kept.first.size, resend = true))))
        assertTrue(p.isSigned(ana.devices.getValue(ana.newest).publicKey))
        assertEquals("two" to ana.newest.uuidString, (bodies.read(StrictJSON.parse(p.body)) as Body.EditText).text to kept.second)
        // It goes with the message.
        val _ = says(chat, ana, BodyEncoder.unsend(said, 4u), 14, kind = Control, notify = Notify.None, retracts = 4)
        reads()
        assertEquals(listOf(5, 8, 12).map { listOf("$it") }, rows("SELECT seq FROM message_evidence ORDER BY seq"))
        assertEquals(0L, count("reaction"))
        assertTrue(mine != said)
        // Nor is an edit that came too late.
        val old = says(chat, ana, text("three"), 15)
        clock += 16.minutes.inWholeMilliseconds
        val _ = says(chat, ana, BodyEncoder.editText(old, "four"), 16, kind = Control, notify = Notify.None); reads()
        assertEquals("three", words().last())
        assertEquals(listOf(5, 8, 12, 15).map { listOf("$it") }, rows("SELECT seq FROM message_evidence ORDER BY seq"))
    }

    /** Protocol 11: each reason has its number. Only a message of somebody else that did not open leaves a bubble. */
    @Test fun whatIsRefusedLeavesItsReason() = world {
        val chat = start()
        val other = PrekeyPrivate()
        val lost = says(chat, ana, text("lost"), 4, key = other)
        val _ = says(chat, ana, BodyEncoder.profile("A"), 5, kind = Control, notify = Notify.None, key = other)
        val _ = says(chat, me, text("own"), 6, kind = SelfCopy, notify = Notify.None, key = other)
        assertEquals(Drained.Whole, read())
        assertEquals(listOf(0, 0, 0), failures())
        assertEquals(listOf(listOf("4", null, "4")), rows("SELECT kind, body, seq FROM message", 3))
        assertEquals(1L, number("unread_count", chat))
        assertEquals(RowNews.Changed(chat.id), news.single())
        write("DELETE FROM receive_failure")
        suspend fun refused(why: Int, does: () -> Unit) {
            does(); reads()
            assertEquals(listOf(why), failures())
            write("DELETE FROM receive_failure")
        }
        refused(1) { val _ = says(chat, ana, text("x"), 7, says = { it.replace("\"notify\":\"normal\"", "\"notify\":\"ping\"") }) }
        refused(1) { val _ = says(chat, ana, """{"t":"text"}""".toByteArray(), 8) }
        refused(2) { val key = ana.devices.getValue(ana.newest); ana.devices[ana.newest] = ben.devices.getValue(ben.newest); val _ = says(chat, ana, text("x"), 9); ana.devices[ana.newest] = key }
        refused(3) { clock -= 62.days.inWholeMilliseconds; val _ = says(chat, ana, text("x"), 10); clock += 62.days.inWholeMilliseconds }
        refused(5) { val _ = says(chat, ana, text("x"), 11, at = group(77).create(1, ana, me)) }
        put(chat, chat.remove(12, ana, ben))
        refused(4) { val _ = says(chat, ben, text("x"), 13) }
        // Before that place he was one.
        assertEquals(1L to 13L, count("message") to number("ingest_seq", chat))
        // Of a chat that is not here nobody knows yet who may speak there.
        val _ = says(group(78).also { val _ = it.create(1, ana, me) }, ana, text("x"), 2); reads()
        assertEquals(emptyList<Int>() to 1L, failures() to count("held_envelope"))
        // The words come after all, from the same person under the same name.
        val _ = says(chat, ana, text("found"), 14, client = lost)
        reads()
        assertEquals(listOf(listOf("0", "found", "4")), rows("SELECT kind, body, seq FROM message", 3))
        // A key that cannot be read now: the row waits, and all behind it.
        isLocked = true
        val _ = says(chat, ana, text("later"), 15)
        val _ = assertThrows(KeyNotReadable::class.java) { runBlocking { drain.drain(this@world) } }
        assertEquals(last - 1, drain.cursor().toInt())
        isLocked = false
        reads()
        assertEquals(listOf("found", "later"), words())
    }

    /** Protocol 8, step 5: the list of whoever sent it is fetched first. Then it waits for the list, at its own place in the queue. */
    @Test fun anUnknownDeviceWaitsForItsList() = world {
        val chat = start()
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        val new = list.list.devices.last().deviceID
        val _ = says(chat, ana, text("from the new one"), 4, device = new)
        fails["devices"] = noNetwork
        assertEquals(Drained.Failed(null), read())
        assertEquals(3uL, drain.cursor())
        fails.clear()
        val _ = says(chat, ben, text("behind it"), 5)
        reads()
        assertEquals(listOf(listOf("0", "4", "${clock + 9}")), rows("SELECT reason, seq, server_at FROM held_envelope", 3))
        assertEquals(listOf("behind it"), words())
        // The same one at another place waits once.
        sent += sent[3].replace("\"q\":4", "\"q\":${++last}").replace("\"seq\":4", "\"seq\":6"); reads()
        assertEquals(1L, count("held_envelope"))
        clock += 5
        ana.lists += list
        put(list); hears()
        assertEquals(listOf("from the new one", "behind it"), words())
        assertEquals(listOf(0L, 2L), listOf(count("held_envelope"), number("unread_count", chat)))
        assertEquals("${clock + 4}", one("SELECT server_at FROM message WHERE seq = 4"))
        // A device that was removed before this place says nothing more, whenever its envelope comes. It waits for ever, as on the iPhone.
        put(ana.publish(removing = setOf(new)))
        val _ = says(chat, ana, text("too late"), 7, device = new)
        reads()
        assertEquals(2L to 1L, count("message") to count("held_envelope"))
    }

    /** A place of an earlier queue is before all of a later one: whoever was removed there says nothing here, whatever the number. */
    @Test fun aRemovalHoldsInEveryLaterQueue() {
        for (way in listOf("begins anew", "signs in again", "twice")) world {
            val chat = start()
            val old = ana.newest
            val _ = ana.publish(adding = 1)
            put(ana.publish(removing = setOf(old))); reads()
            if (way == "signs in again") signsInAgain() else queueBeginsAnew()
            if (way == "twice") { put(ana.head); reads(); queueBeginsAnew() }
            val _ = says(chat, ana, text("stolen"), 4, device = old)
            val _ = says(chat, ana, text("mine"), 5); reads()
            assertEquals(listOf("mine") to 1L, words() to count("held_envelope"), way)
            starts(); reads()
            assertEquals(listOf("mine") to 1L, words() to count("held_envelope"), way)
        }
    }

    /** A store from before the queues were counted, with removals, a change that waits, and rows that wait. All of it is of the queue before the first that is counted. */
    @Test fun aStoreFromBeforeIsOfTheFirstQueue() = world {
        write("UPDATE android_queue SET beginning = 0")
        val chat = start()
        val cid = Friend(account(4)).also { people += it }
        val old = ana.newest
        put(cid.head)
        put(ana.publish(adding = 1))
        val group = group(51)
        put(group, group.create(1, ben, me, cid)); reads()
        val _ = chat.invite(4, ana, cid)
        cuts["commits"] = { it.unread(0) }
        val _ = says(chat, ana, text("before"), 5, device = old)
        val list = ben.publish(adding = 1)
        ben.lists.removeLast()
        put(group, group.invite(2, ben, ana, list.list.devices.last().deviceID))
        put(ana.publish(removing = setOf(old)))
        checks(cid)
        val gone = cid.newest
        val _ = cid.publish(adding = 1)
        put(cid.replaceKey()); reads()
        assertEquals(1L to 1L, count("held_envelope") to count("held_commit"))
        val place = pins(ana)!!.removed[old]
        // As the version before left it.
        for (table in listOf("android_held_commit", "android_held_envelope", "android_queue")) write("DROP TABLE $table")
        write("DELETE FROM grdb_migrations WHERE identifier = 'android.3.queue'")
        beginsAgain()
        assertEquals(place, pins(ana)!!.removed[old])
        assertEquals(KeyState.Changed, pins(cid)!!.state)
        queueBeginsAnew()
        cuts.clear()
        ben.lists += list
        put(list)
        val _ = says(chat, ana, text("stolen"), 6, device = old)
        accepts(cid)
        val _ = says(chat, cid, text("gone"), 7, device = gone)
        val _ = says(chat, cid, text("here"), 8); reads()
        assertEquals(listOf("before", "here") to 2L, words() to count("held_envelope"))
        assertEquals(2L to 0L, number("membership_version", group) to count("held_commit"))
    }

    /** Its queue may have begun anew before that was counted. What comes now comes after every removal that is known, whatever the numbers say. */
    @Test fun aRemovalOfAStoreFromBeforeHoldsAtOnce() = world {
        write("UPDATE android_queue SET beginning = 0")
        val chat = start()
        val old = ana.newest
        put(ana.publish(adding = 1))
        put(ana.publish(removing = setOf(old))); reads()
        for (table in listOf("android_held_commit", "android_held_envelope", "android_queue")) write("DROP TABLE $table")
        write("DELETE FROM grdb_migrations WHERE identifier = 'android.3.queue'")
        write("UPDATE account SET queue_committed = 0, queue_acked = 0")
        sent.clear(); last = 0
        beginsAgain()
        val _ = says(chat, ana, text("stolen"), 4, device = old)
        val _ = says(chat, ana, text("hers"), 5); reads()
        assertEquals(listOf("hers") to 1L, words() to count("held_envelope"))
    }

    /** What waited keeps the place that it had in its own queue: before the removal it counts, after it it does not. */
    @Test fun whatWaitedKeepsItsQueue() = world {
        val chat = start()
        val old = ana.newest
        put(ana.publish(adding = 1))
        val _ = chat.invite(4, ana, Friend(account(4)).also { people += it })
        cuts["commits"] = { it.unread(0) }
        val _ = says(chat, ana, text("before"), 5, device = old)
        put(ana.publish(removing = setOf(old)))
        val _ = says(chat, ana, text("after"), 6, device = old); reads()
        assertEquals(emptyList<Any?>() to 2L, words() to count("held_envelope"))
        queueBeginsAnew()
        cuts.clear()
        val _ = says(chat, ben, text("new"), 7); reads()
        assertEquals(listOf("before", "new") to 1L, words() to count("held_envelope"))
    }

    /** One that waited since the queue before is looked at before those of now, though its number is higher. A device that the new queue removes was there before all of it. */
    @Test fun aRemovalInALaterQueueComesAfterWhatWaited() = world {
        val chat = start()
        val lists = listOf(ana.publish(adding = 1), ana.publish(adding = 1))
        val new = lists[0].list.devices.last().deviceID
        repeat(2) { ana.lists.removeLast() }
        put(ben.head)
        val _ = says(chat, ana, text("first"), 4, device = new); reads()
        assertEquals(1L, count("held_envelope"))
        queueBeginsAnew()
        val _ = says(chat, ana, text("second"), 5, device = new); reads()
        assertEquals(2L, count("held_envelope"))
        ana.lists += lists
        news.clear()
        put(ana.publish(removing = setOf(new))); reads()
        assertEquals(listOf("first", "second"), rows("SELECT body FROM message ORDER BY id").map { it.single() })
        assertEquals(0L, count("held_envelope"))
    }

    /** A removal of which only the time is known has no place in any queue: it is final 30 days after this phone heard of it, in whatever queue the envelope stands. */
    @Test fun aRemovalKnownByItsTimeWaitsForTheClock() = world {
        val chat = start()
        val old = ana.newest
        val _ = ana.publish(adding = 1)
        val _ = ana.publish(removing = setOf(old))
        // The device that signed is asked for, and the list that comes with it has the other one no more.
        val _ = says(chat, ana, text("one"), 4); reads()
        queueBeginsAnew()
        val _ = says(chat, ana, text("two"), 5, device = old); reads()
        assertEquals(listOf("one", "two"), words())
        clock += 30.days.inWholeMilliseconds
        val _ = says(chat, ana, text("three"), 6, device = old); reads()
        assertEquals(listOf("one", "two") to 1L, words() to count("held_envelope"))
        // Its row gives it a place, and the one that stood before it counts. That place holds later too.
        put(ana.head); reads()
        assertEquals(listOf("one", "two", "three") to 0L, words() to count("held_envelope"))
        clock -= 30.days.inWholeMilliseconds
        queueBeginsAnew()
        val _ = says(chat, ana, text("four"), 7, device = old); reads()
        assertEquals(listOf("one", "two", "three") to 1L, words() to count("held_envelope"))
    }

    /** What a retired prekey waits for is a place of its queue. In a new one it says nothing until the server says it again. */
    @Test fun aPrekeysPlaceIsOfItsQueue() = world {
        val _ = start()
        for ((n, state) in listOf(1, 3).withIndex()) write("INSERT INTO own_prekey (prekey_id, public_key, not_before, not_after, state, watermark, retired_at, delete_by) VALUES (x'0$n', x'00', 0, 1, $state, 3, 7, 9)")
        queueBeginsAnew()
        assertEquals(listOf(listOf("1", null, "7"), listOf("3", null, "7")), rows("SELECT state, watermark, retired_at FROM own_prekey ORDER BY state", 3))
    }

    /** One that waited is judged by the devices and the members of its own place, whatever came between. */
    @Test fun whatWaitedIsJudgedAtItsPlace() = world {
        val chat = start()
        val lists = listOf(ana.publish(adding = 1), ana.publish(removing = setOf(ana.newest)))
        val gone = lists[0].list.devices.last().deviceID
        val new = ben.publish(adding = 1)
        ana.lists -= lists.toSet(); ben.lists.removeLast()
        val before = chat.commits.last().second
        val _ = says(chat, ana, text("before the removal"), 4, device = gone)
        val _ = says(chat, ben, text("still a member"), 5, device = new.list.devices.last().deviceID); reads()
        assertEquals(2L, count("held_envelope"))
        ana.lists += lists
        put(chat, chat.remove(6, ana, ben, device = ana.lists.first().list.devices.last().deviceID)); reads()
        val _ = says(chat, ben, text("a member no more"), 7, at = before, device = new.list.devices.last().deviceID); reads()
        assertEquals(3L, count("held_envelope"))
        ben.lists += new
        put(new)
        put(ana.head)
        val _ = says(chat, ana, text("after the removal"), 8, device = gone); reads()
        starts(); reads()
        assertEquals(listOf("before the removal", "still a member") to 1L, words() to count("held_envelope"))
    }

    /** What a row, a person or a start lets go on is not forgotten when whoever drains leaves in the middle: the next end of the queue looks at all that waits. */
    @Test fun whatIsCutShortGoesOnWithTheNextReading() {
        for (way in listOf("a start", "an accept", "a list")) world {
            val chat = start()
            val said = name()
            val _ = says(chat, ben, BodyEncoder.reaction(said, ben.id, thumb, false), 4, notify = Notify.None)
            val _ = says(chat, ben, text("x"), 5, client = said, key = PrekeyPrivate())
            val list = if (way == "a list") ana.publish(adding = 1).also { ana.lists.removeLast() } else null
            if (list == null) { checks(ana); put(ana.replaceKey()) }
            val _ = says(chat, ana, text("waits"), 6, device = (list ?: ana.head).list.devices.last().deviceID)
            cuts["commits"] = { listOf(noCommit) }
            // It is tried before the other one, and with a word about Ana.
            val group = group(49)
            val by = if (way == "a start") ben else ana
            val _ = group.create(1, by, if (by === ben) ana else ben)
            if (way == "a list") fails["=accounts/${ana.id.uuidString}/devices"] = isNone
            put(group, group.invite(2, by, me, if (way == "a list") list!!.list.devices.last().deviceID else by.newest)); reads(); reads()
            fails.clear()
            assertEquals(listOf(1L, 1L, 1L), listOf(count("held_envelope"), count("held_commit"), count("pending_effect")), way)
            cuts["commits"] = { throw CancellationException("gone") }
            if (list == null) accepts(ana) else { ana.lists += list; put(list) }
            if (way == "a start") starts()
            val _ = assertThrows(CancellationException::class.java) { runBlocking { if (way == "an accept") drain.goOn(this@world, works.afterAccept(ana.id)) else drain.drain(this@world) } }
            assertEquals(1L, count("held_envelope"), way)
            cuts["commits"] = { listOf(noCommit) }; reads()
            assertEquals(listOf(null, "waits") to 0L, words() to count("held_envelope"), way)
            if (way == "a start") assertEquals(0L to 1L, count("pending_effect") to count("reaction"))
        }
    }

    /** The commits of the chat cannot be read before the network is back. What the person accepted meanwhile is looked at with the next reading, not only at the next start. */
    @Test fun whatIsAcceptedInAChatThatCannotBeReadGoesOn() = world {
        val _ = start()
        val chat = group(51)
        put(chat, chat.create(1, ben, me, ana)); reads()
        checks(ana)
        put(ana.replaceKey())
        val _ = says(chat, ana, text("waits"), 2); reads()
        forgets(ben)
        accepts(ana)
        fails["devices"] = noNetwork
        drain.goOn(this, works.afterAccept(ana.id))
        assertEquals(listOf(listOf("2")), rows("SELECT reason FROM held_envelope"))
        fails.clear(); reads()
        assertEquals(listOf("waits") to 0L, words() to count("held_envelope"))
        // One whose key waits for a person is not asked for each time, also when it was behind something before.
        checks(ana)
        put(ana.replaceKey())
        val _ = says(chat, ana, text("again"), 3); reads()
        write("UPDATE held_envelope SET reason = 2"); reads()
        assertEquals(listOf(listOf("1")), rows("SELECT reason FROM held_envelope"))
    }

    /** The key of somebody who was checked has changed: their words wait for this person's answer. */
    @Test fun aChangedKeyWaitsForAPerson() = world {
        val chat = start()
        db.write { val _ = StorePins(it, me.id, clock).decide(ana.id, TrustEvent.Code(ana.key.publicKey, null, null)) }
        put(ana.replaceKey())
        val _ = says(chat, ana, text("with the new key"), 4)
        reads(); starts(); reads()
        assertEquals(listOf(listOf("1")), rows("SELECT reason FROM held_envelope"))
        db.write { val _ = StorePins(it, me.id, clock).decide(ana.id, TrustEvent.Accept(ana.head.listHash)) }
        // The queue is not read again for it.
        reads()
        assertEquals(1L, count("held_envelope"))
        drain.goOn(this, works.afterAccept(ana.id))
        assertEquals(listOf("with the new key") to 0L, words() to count("held_envelope"))
        // One that has become too old meanwhile is dropped.
        db.write { val _ = StorePins(it, me.id, clock).decide(ana.id, TrustEvent.Code(ana.key.publicKey, null, null)) }
        put(ana.replaceKey())
        val _ = says(chat, ana, text("waits too long"), 5); reads()
        clock += 62.days.inWholeMilliseconds
        db.write { val _ = StorePins(it, me.id, clock).decide(ana.id, TrustEvent.Accept(ana.head.listHash)) }
        starts(); reads()
        assertEquals(1L to 0L, count("message") to count("held_envelope"))
    }

    /** What stands behind a commit that waits, waits with it, and is then judged by the members of its own place. */
    @Test fun whatStandsBehindACommitWaits() = world {
        val chat = start()
        val before = chat.commits.last().second
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        put(chat, chat.remove(4, ana, ben, list.list.devices.last().deviceID))
        val _ = says(chat, ben, text("no longer here"), 5, at = before)
        val _ = says(chat, ana, text("behind"), 6, device = ana.newest)
        // What its row says otherwise is found now: later there is no row.
        val _ = says(chat, ana, text("x"), 7, device = ana.newest, says = { it.replace("\"notify\":\"normal\"", "\"notify\":\"ping\"") })
        reads()
        assertEquals(listOf(listOf("2", "5"), listOf("2", "6")) to listOf(1), rows("SELECT reason, seq FROM held_envelope ORDER BY seq", 2) to failures())
        db.write { db -> repeat(998) { n -> db.execute("INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (0, 0, ?, ?, 'd', ?, 2, x'', $clock)", arguments(chat.id.uuidString, ana.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte()))) } }
        val _ = says(chat, ana, text("one too many"), 8, device = ana.newest); reads()
        assertEquals(1000L, count("held_envelope"))
        assertEquals(listOf(listOf("4", "8")), rows("SELECT kind, seq FROM message", 2))
        write("DELETE FROM held_envelope WHERE length(plaintext) = 0")
        ana.lists += list
        put(list); reads()
        assertEquals(listOf(null, "behind").sortedBy { it == null }, words())
        assertEquals(0L to 0L, count("held_envelope") to count("held_commit"))
    }

    /**
     * What is said in a group of which nothing is here waits, whoever says it, without a question to the server and without a sign to the person. A group that is closed or was
     * deleted up to there keeps nothing, and one that was left only what waits for a list, since that may be from before.
     */
    @Test fun whatIsSaidBeforeItsGroupIsHere() {
        for (way in listOf("not here", "closed", "left", "deleted", "deleted before it came")) world {
            val other = start()
            val chat = group(51)
            val _ = chat.create(1, ana, ben)
            val invitation = chat.invite(2, ana, me)
            val known = ana.newest
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            val new = list.list.devices.last().deviceID
            if (way == "closed" || way == "left" || way == "deleted") { put(chat, invitation); reads() }
            when (way) {
                "closed" -> write("UPDATE conversation SET state = ${ChatState.UNVERIFIABLE} WHERE server_id = ?", chat.id.uuidString)
                "left" -> { put(chat, chat.remove(3, ana, me, device = known)); reads() }
                "deleted", "deleted before it came" -> {
                    put(me.publish(adding = 1))
                    val _ = says(other, me, BodyEncoder.syncDelete(chat.id, 9u, account(77)), 4, kind = SelfCopy, notify = Notify.None, device = me.newest); reads()
                }
            }
            news.clear()
            val before = words()
            for ((n, device) in listOf(known, new, known).withIndex()) {
                val _ = says(chat, ana, text("word $n"), 5 + n, device = device)
                assertEquals(Drained.Whole, read())
                if (way == "not here") assertEquals(emptyList<String>(), asked.filterNot { it.startsWith("queue") })
            }
            if (way != "left") assertEquals(before, words(), way)
            if (way == "not here") assertEquals(emptyList<RowNews>(), news.toList())
            assertEquals(when (way) { "not here" -> listOf("2", "2", "2"); "left" -> listOf("0"); else -> emptyList() }, rows("SELECT reason FROM held_envelope").map { it.single() }, way)
            if (way != "not here") return@world
            assertEquals(emptyList<Int>(), failures())
            // The first 1,000 stay. The next one is counted, and the queue goes on.
            db.write { db -> repeat(997) { n -> db.execute("INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (0, 0, ?, ?, 'd', ?, 2, x'', $clock)", arguments(chat.id.uuidString, ana.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte()))) } }
            val _ = says(chat, ana, text("one too many"), 8, device = known)
            val _ = says(other, ben, text("elsewhere"), 5); reads()
            assertEquals(listOf(1000L to listOf("1"), listOf("elsewhere") to false), listOf(count("held_envelope") to rows("SELECT count FROM android_unopened").map { it.single() }, words() to isInAFile("one too many")))
            write("DELETE FROM held_envelope WHERE length(plaintext) = 0")
            ana.lists += list
            put(list); put(chat, invitation); reads()
            assertEquals(listOf("word 0", "word 1", "word 2"), rows("SELECT body FROM message WHERE body LIKE 'word%' ORDER BY id").map { it.single() })
        }
    }

    /** The deletion names a place that this phone has not reached. The group begins behind it, without news, and only what is said later is there. */
    @Test fun aGroupBeginsBehindItsDeletion() = world {
        val other = start()
        put(me.publish(adding = 1))
        val chat = group(51)
        val _ = chat.create(1, ana, ben)
        val _ = says(other, me, BodyEncoder.syncDelete(chat.id, 9u, account(77)), 4, kind = SelfCopy, notify = Notify.None, device = me.newest); reads()
        news.clear()
        put(chat, chat.invite(2, ana, me)); reads()
        val _ = says(chat, ana, text("deletedword"), 5); reads()
        assertEquals(ChatState.DELETED to emptyList<Any?>(), number("state", chat) to words())
        assertEquals(emptyList<RowNews>(), news.filter { it is RowNews.NewChat || it is RowNews.Landed })
        assertEquals(false, isInAFile("deletedword"))
        val _ = says(chat, ana, text("laterword"), 10); reads()
        assertEquals(listOf("laterword"), words())
        assertTrue(number("state", chat) != ChatState.DELETED)
    }

    /** What is said in a group that cannot begin yet waits with it. Nothing is told or shown of either, and then both are there, the group first and the messages in their order. */
    @Test fun aGroupThatWaitsKeepsItsMessages() = world {
        val other = start()
        val chat = group(51)
        val _ = chat.create(1, ana, ben)
        cuts["commits"] = { it.unread(0) }
        put(chat, chat.invite(2, ana, me))
        val one = says(chat, ana, text("one"), 3)
        val two = says(chat, ben, text("two"), 4)
        val _ = says(other, ben, text("elsewhere"), 4)
        repeat(3) {
            if (it == 2) starts()
            reads()
            assertEquals(listOf("elsewhere") to emptyList<Int>(), words() to failures())
            assertEquals(listOf(1L, 1L, 2L), listOf(count("conversation"), count("held_commit"), count("held_envelope")))
        }
        assertEquals(listOf(other.id), news.map { (it as? RowNews.Landed)?.chat ?: (it as RowNews.Changed).chat }.distinct())
        news.clear(); cuts.clear()
        val three = says(chat, ana, text("three"), 5); readsLater()
        assertEquals(listOf("one", "two", "three"), rows("SELECT body FROM message WHERE body != 'elsewhere' ORDER BY id").map { it.single() })
        assertEquals(listOf(3L, 5L, 5L), listOf("unread_count", "last_seq", "ingest_seq").map { number(it, chat) })
        assertEquals(0L to 0L, count("held_commit") to count("held_envelope"))
        assertEquals(RowNews.NewChat(chat.id), news.first())
        assertEquals(listOf(one, two, three), news.filterIsInstance<RowNews.Landed>().map { it.message })
    }

    /** The list of whoever speaks could not be had when the group began. It is asked for again, once for all that they said, and no row of it has to come. */
    @Test fun whoSpokeInANewGroupIsAskedForAgain() = world {
        val _ = start()
        val cid = Friend(account(4)).also { people += it }
        val chat = group(51)
        val _ = chat.create(1, ana, cid)
        cuts["commits"] = { it.unread(0) }
        put(chat, chat.invite(2, ana, me))
        for (n in 3..5) { val _ = says(chat, cid, text("$n"), n) }
        reads()
        cuts.clear()
        fails["${cid.id.uuidString}/devices"] = noNetwork; readsLater()
        assertEquals(listOf(2L, 0L, 3L), listOf(count("conversation"), count("message"), count("held_envelope")))
        fails.clear(); reads()
        assertEquals(listOf("3", "4", "5") to 0L, words() to count("held_envelope"))
        assertEquals(1, asked.count { "devices" in it })
    }

    /** The server has no list with that device. All that it said is asked for once in a drain at most, then its list or the next start is waited for. */
    @Test fun aDeviceThatNoListNamesIsAskedForAtAStart() = world {
        val chat = start()
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        for (n in 4..6) { val _ = says(chat, ana, text("$n"), n, device = list.list.devices.last().deviceID) }
        reads(); reads()
        assertEquals(0, asked.count { "devices" in it })
        // A list of theirs that still does not name it changes nothing.
        put(ana.head); reads()
        assertEquals(3L, count("held_envelope"))
        starts(); reads()
        assertEquals(1 to 3L, asked.count { "devices" in it } to count("held_envelope"))
        reads()
        assertEquals(0, asked.count { "devices" in it })
        // Its row was lost, or never sent. Without the network at the start it is asked again with the next end of the queue.
        ana.lists += list
        fails["devices"] = noNetwork
        starts(); reads()
        assertEquals(3L, count("held_envelope"))
        fails.clear(); reads()
        assertEquals(listOf("4", "5", "6") to 0L, words() to count("held_envelope"))
    }

    /** A group whose commits do not hold never was one. What people said there is not the group's, and has its own time. */
    @Test fun aGroupThatNeverBeginsKeepsOnlyWhatWasSaid() = world {
        val other = start()
        val chat = group(51)
        val _ = chat.create(1, ana, ben)
        cuts["commits"] = { it.unread(0) }
        // Whoever is no admin puts nobody in.
        put(chat, chat.invite(2, ben, me))
        val _ = says(chat, ben, text("in it"), 3); reads()
        assertEquals(1L to 1L, count("held_commit") to count("held_envelope"))
        cuts.clear()
        val _ = says(other, ana, text("elsewhere"), 4); readsLater()
        assertEquals(listOf("elsewhere"), words())
        assertEquals(listOf(1L, 0L, 1L), listOf(count("conversation"), count("held_commit"), count("held_envelope")))
        assertEquals(RowNews.Dropped(chat.id, isComplete = true), news.last())
        // Without its group it asks nothing.
        readsLater()
        assertEquals(emptyList<String>(), asked.filter { !it.startsWith("queue") })
        clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(listOf(0L, 1L), listOf(count("held_envelope"), count("android_unopened")))
    }

    /** Whatever ends the wait, the words that waited are in no file when it is over. */
    @Test fun whatIsDroppedIsInNoFile() {
        for (way in listOf("wrong", "no such chat", "too old", "too many", "left here", "another add", "stale", "comes too late")) world {
            val other = start()
            val word = "secretword"
            if (way == "comes too late") {
                val said = says(other, ana, text("one"), 4)
                val list = ana.publish(adding = 1)
                ana.lists.removeLast()
                clock += 16.minutes.inWholeMilliseconds
                val _ = says(other, ana, BodyEncoder.editText(said, word), 5, kind = Control, notify = Notify.None, device = list.list.devices.last().deviceID); reads()
                assertTrue(isInAFile(word), way)
                ana.lists += list
                put(list)
            } else if (way == "stale") {
                checks(ana)
                put(ana.replaceKey())
                val _ = says(other, ana, text(word), 4); reads()
                assertTrue(isInAFile(word), way)
                accepts(ana)
                clock += 62.days.inWholeMilliseconds
                starts()
            } else {
                val chat = group(51)
                val _ = chat.create(1, ana, ben)
                cuts["commits"] = { it.unread(0) }
                put(chat, chat.invite(2, if (way == "wrong") ben else ana, me))
                val _ = says(chat, ana, text(word), 3); reads()
                assertTrue(isInAFile(word), way)
                when (way) {
                    "wrong" -> cuts.clear()
                    "no such chat" -> fails["commits"] = isNone
                    "too old" -> clock += 31.days.inWholeMilliseconds
                    "too many" -> for (n in 4..67) put(chat, chat.add(n, ana, if (n % 2 == 0) CommitOp.Promote else CommitOp.Demote, listOf(ben.id), chat.now.map { if (it.account == ben.id) Member(ben.id, if (n % 2 == 0) MemberRole.Admin else MemberRole.Member) else it }))
                    "left here" -> { cuts.clear(); showsToFormer = false; val _ = chat.remove(4, ana, me); fails["=conversations/${chat.id.uuidString}"] = isNone }
                    else -> { cuts.clear(); fails["=conversations/${chat.id.uuidString}"] = isNone }
                }
            }
            readsLater()
            if (way in listOf("wrong", "no such chat", "too many", "left here", "another add")) {
                // The invitation has gone, and the words wait for as long as any others.
                assertEquals(0L to 1L, count("held_commit") to count("held_envelope"), way)
                clock += 31.days.inWholeMilliseconds; reads()
            }
            assertEquals(0L, count("held_envelope"), way)
            assertTrue(!isInAFile(word), way)
        }
    }

    /** What waits in a chat goes with it, up to the place that is deleted, whoever deletes it. */
    @Test fun whatWaitsGoesWithItsChat() {
        for (way in listOf("here", "on another phone", "one message", "a request")) world {
            val chat = start()
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            val new = list.list.devices.last().deviceID
            checks(ben)
            put(ben.replaceKey())
            val said = says(chat, ana, text("secretword"), 4, device = new)
            val _ = says(chat, ben, text("hiddenword"), 5)
            val _ = says(chat, ana, text("laterword"), 6, device = new); reads()
            assertEquals(3L, count("held_envelope"), way)
            val row = checkNotNull(number("id", chat))
            when (way) {
                "here" -> db.write(Write.WIPING) { val _ = StoreLedger(it, row, own, bodies, clock).deleteConversation(account(77)) }
                "one message" -> db.write(Write.WIPING) { StoreLedger(it, row, own, bodies, clock).delete(ana.id, said, 4) }
                "a request" -> { write("UPDATE conversation SET state = 1"); state(chat, "deleted"); reads() }
                else -> {
                    put(me.publish(adding = 1))
                    val _ = says(chat, me, BodyEncoder.syncDelete(chat.id, 5u, account(77)), 7, kind = SelfCopy, notify = Notify.None, device = me.newest); reads()
                }
            }
            val left = when (way) { "one message" -> listOf("hiddenword", "laterword"); "on another phone" -> listOf("laterword"); else -> emptyList() }
            assertEquals(left, listOf("secretword", "hiddenword", "laterword").filter(::isInAFile), way)
            assertEquals(left.size.toLong(), count("held_envelope"), way)
        }
    }

    /** Something was said before the group began here, and waits on for a list. Its place is behind all that the group has, and it goes with it. */
    @Test fun whatWaitedBeforeTheGroupBeganGoesWithIt() = world {
        val _ = start()
        val list = ana.publish(adding = 1).also { ana.lists.removeLast() }
        val chat = group(51)
        val _ = chat.create(1, ana, ben)
        val add = chat.invite(2, ana, me)
        val _ = says(chat, ana, text("secretword"), 5, device = list.list.devices.last().deviceID)
        put(chat, add); reads()
        assertEquals(1L, count("held_envelope"))
        db.write(Write.WIPING) { val _ = StoreLedger(it, checkNotNull(it.long("SELECT id FROM conversation WHERE server_id = '${chat.id.uuidString}'")), own, bodies, clock).deleteConversation(account(77)) }
        assertEquals(0L to false, count("held_envelope") to isInAFile("secretword"))
    }

    /** A chat that is closed for good keeps nothing that waits, whatever it waits for, and nothing begins to wait there. The other chats keep theirs. */
    @Test fun nothingWaitsInAClosedChat() {
        for (way in listOf("a commit that does not hold", "too many")) world {
            val other = start()
            val old = ben.newest
            val _ = ben.publish(adding = 1)
            put(ben.publish(removing = setOf(old)))
            checks(ana)
            put(ana.replaceKey())
            val cid = Friend(account(4)).also { people += it }
            put(cid.head)
            val list = cid.publish(adding = 1)
            cid.lists.removeLast()
            val new = list.list.devices.last().deviceID
            val _ = says(other, ana, text("elsewhere"), 4)
            val chat = group(51)
            put(chat, chat.create(1, cid, me, ben, ana)); reads()
            val _ = says(chat, cid, text("unknownword"), 3, device = new)
            val _ = says(chat, ana, text("changedword"), 4); reads()
            assertEquals(listOf("1", "0", "1"), rows("SELECT reason FROM held_envelope ORDER BY queue_number").map { it.single() }, way)
            val _ = chat.add(5, cid, CommitOp.Promote, listOf(ben.id), chat.now.map { if (it.account == ben.id) Member(ben.id, MemberRole.Admin) else it })
            cuts["commits"] = { listOf(noCommit) }
            val _ = says(chat, cid, text("behindword"), 6); reads()
            // What waited for a list or a person stands behind that commit too.
            assertEquals(listOf("1", "2", "2", "2"), rows("SELECT reason FROM held_envelope ORDER BY queue_number").map { it.single() }, way)
            if (way == "too many") for (n in 7..71) put(chat, chat.add(n, cid, if (n % 2 == 0) CommitOp.Promote else CommitOp.Demote, listOf(ben.id), chat.now.map { if (it.account == ben.id) Member(ben.id, if (n % 2 == 0) MemberRole.Admin else MemberRole.Member) else it }))
            else { val _ = chat.commits.removeLast(); put(chat, chat.add(7, ben, CommitOp.Promote, listOf(ana.id), chat.now.map { if (it.account == ana.id) Member(ana.id, MemberRole.Admin) else it }, device = old)) }
            reads()
            assertEquals(ChatState.UNVERIFIABLE, number("state", chat), way)
            suspend fun left() = listOf("elsewhere", "unknownword", "changedword", "behindword").filter(::isInAFile) to rows("SELECT conversation_server_id FROM held_envelope").map { it.single() }
            assertEquals(listOf("elsewhere") to listOf<Any?>(other.id.uuidString), left(), way)
            val _ = says(chat, cid, text("unknownword"), 80, device = new)
            val _ = says(chat, ana, text("changedword"), 81); reads()
            assertEquals(listOf("elsewhere") to listOf<Any?>(other.id.uuidString), left(), way)
        }
    }

    /** A group that this account is out of keeps no line of its name, no key of its picture and no proof of them, in no file. The same for a reaction that is taken back or changed. */
    @Test fun whatAGroupWasCalledIsInNoFile() { for (left in listOf("all", "a line", "the picture", "the name")) world {
        val chat = start()
        fun change(change: Body.GroupChange, seq: Int) = says(chat, ana, BodyEncoder.groupMeta(chat.commits.last().second.commitHash, change), seq, kind = Control, notify = Notify.None)
        val said = says(chat, ana, text("one"), 4)
        val reaction = BodyEncoder.reaction(said, ana.id, thumb, false).toString(Charsets.ISO_8859_1)
        for ((n, remove) in listOf(false, true, false, false).withIndex()) {
            val other = n == 3
            val _ = says(chat, ben, BodyEncoder.reaction(said, ana.id, if (other) "\u2764\uFE0F" else thumb, remove), 5 + n, notify = Notify.None); reads()
            assertEquals(!remove && !other, isInAFile(reaction), "$n")
        }
        val key = checkNotNull(Bytes32.of(ByteArray(32) { (it + 65).toByte() }))
        val _ = change(Body.GroupChange.Name("secretname", null), 9)
        val _ = change(Body.GroupChange.Photo(AttachmentRef(account(201), key, zeros, 9u, AttachmentRef.MediaType.Png, 4u, 4u, null, ULong.MAX_VALUE shr 12, null), zeros, null), 10); reads()
        val secrets = listOf("secretname", key.raw.decodeToString())
        assertEquals(secrets, secrets.filter(::isInAFile))
        // Each of them is reason enough, though the others went before.
        if (left != "all" && left != "a line") write("DELETE FROM message WHERE kind = 3")
        if (left != "all" && left != "the picture") { write("UPDATE conversation SET photo_pending_id = NULL"); write("DELETE FROM attachment") }
        if (left != "all" && left != "the name") write("UPDATE conversation SET title = NULL")
        put(chat, chat.remove(11, ana, me)); reads()
        assertEquals(emptyList<String>(), secrets.filter(::isInAFile), left)
    } }

    /** The commits of a chat that are stored here cannot be read now. Who may speak there is not known then, so what they say waits, and the other chats go on. */
    @Test fun aChainThatCannotBeReadKeepsWhatIsSaid() = world {
        val chat = start()
        val other = group(51)
        put(other, other.create(1, ana, me, ben)); reads()
        val change = db.read { db -> db.fetchOne("SELECT change FROM membership_change WHERE conversation_id = 1") { it.blob(0)!! } }!!
        write("UPDATE membership_change SET change = x'00' WHERE conversation_id = 1")
        val _ = says(chat, ana, text("one"), 4)
        // The same place again is passed here too.
        val _ = says(chat, ana, text("never"), 4)
        val _ = says(chat, ben, text("two"), 5)
        val _ = says(other, ana, text("elsewhere"), 2); reads(); reads()
        assertEquals(listOf("elsewhere") to emptyList<Int>(), words() to failures())
        assertEquals(listOf(listOf("2", "4"), listOf("2", "5")), rows("SELECT reason, seq FROM held_envelope ORDER BY seq", 2))
        write("UPDATE membership_change SET change = ? WHERE conversation_id = 1", change); readsLater()
        assertEquals(listOf("one", "two"), rows("SELECT body FROM message WHERE conversation_id = 1 ORDER BY id").map { it.single() })
        assertEquals(0L, count("held_envelope"))
    }

    /** The server has the version that an envelope names. When its answer ends before that, or a commit there cannot be read, the envelope waits and the queue goes on. */
    @Test fun anAnswerThatLacksSomethingRefusesNobody() = world {
        val chat = start()
        val new = Friend(account(4)).also { people += it }
        val _ = chat.invite(4, ana, new); val _ = chat.invite(5, ana, Friend(account(5)).also { people += it })
        val _ = says(chat, new, text("I am here"), 6)
        hidden += 2u
        reads(); reads()
        assertEquals(emptyList<Any?>() to emptyList<Int>(), words() to failures())
        assertEquals(listOf(listOf("2")), rows("SELECT reason FROM held_envelope"))
        hidden.clear()
        cuts["commits"] = { it.unread(0) }
        reads(); reads()
        assertEquals(emptyList<Any?>() to emptyList<Int>(), words() to failures())
        assertEquals(listOf(listOf("2")), rows("SELECT reason FROM held_envelope"))
        cuts.clear(); readsLater()
        assertEquals(listOf("I am here") to 0L, words() to count("held_envelope"))
    }

    /** What a person has accepted goes on, also when the last drain found no network, and when the queue has begun anew since. */
    @Test fun whatIsAcceptedGoesOnAtOnce() {
        for (anew in listOf("never", "before", "meanwhile")) world {
            val isAnew = anew != "never"
            val _ = start()
            val chat = group(51)
            put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(me.id, MemberRole.Member), Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Admin)))); reads()
            checks(ana)
            put(ana.replaceKey())
            val _ = chat.invite(2, ben, Friend(account(4)).also { people += it })
            val _ = says(chat, ana, text("with the new key"), 3); reads()
            assertEquals(1L, count("held_envelope"))
            val far = Friend(account(6)).also { people += it }
            fails["${far.id.uuidString}/devices"] = isNone
            group(52).let { put(it, it.create(1, far, me)) }; reads()
            fails["${far.id.uuidString}/devices"] = noNetwork; reads()
            fails.clear()
            accepts(ana)
            if (anew == "before") db.beginning.hear()
            var steps = 0
            if (anew == "meanwhile") point = { if (++steps == 2) db.beginning.hear() }
            drain.goOn(this, works.afterAccept(ana.id))
            assertEquals(listOf("with the new key") to 0L, words() to count("held_envelope"), anew)
            assertEquals(if (isAnew) 0uL else last.toULong(), drain.cursor(), anew)
            // A row of the stream has no place before the new queue was read.
            if (isAnew) assertEquals(false, drain.take(this, QueueRow.read(StrictJSON.parseWire(sent.last().toByteArray()))))
        }
    }

    /** The commits that an envelope needs are fetched, and counted only when those who signed them are known now. */
    @Test fun missingCommitsAreFetched() = world {
        val chat = start()
        val new = Friend(account(4)).also { people += it }
        val _ = chat.invite(4, ana, new)
        val _ = says(chat, new, text("I am here"), 5)
        fails["commits"] = refusal(403)
        assertEquals(Drained.Failed(null), read())
        assertEquals(1L, number("membership_version", chat))
        fails.clear()
        reads()
        assertEquals(listOf("I am here") to 2L, words() to number("membership_version", chat))
        assertEquals(4, members(chat).size)
        // The server says commits that do not lead there.
        val _ = chat.remove(6, ben, ana)
        val _ = says(chat, ana, text("x"), 7); reads()
        assertEquals(listOf(5), failures())
        assertEquals(2L, number("membership_version", chat))
    }

    /** The commit that puts this account back in never came as a row. The envelope that shows it does what the row would have done, also one that waited. */
    @Test fun aMissingCommitBringsTheAccountBack() {
        for (was in listOf("taken out", "never told")) for ((says, state) in listOf("accepted" to ChatState.ACTIVE, "request" to ChatState.REQUEST)) for (waits in listOf(false, true)) world {
            val case = "$was, $says, $waits"
            put(ana.head); put(ben.head)
            val chat = group()
            put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(me.id, MemberRole.Member), Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Admin)))); reads()
            val removed = chat.remove(2, ana, me)
            if (was == "taken out") { put(chat, removed); reads() }
            val add = chat.invite(3, ben, me)
            chat.states[me.id] = says
            news.clear()
            if (waits) cuts["commits"] = { it.unread(0) }
            val _ = says(chat, ana, text("welcome back"), 4); reads()
            if (waits) {
                assertEquals(if (was == "taken out") ChatState.LEFT else ChatState.ACTIVE, number("state", chat), case)
                assertEquals(listOf(emptyList<Any?>(), 1L), listOf(words(), count("held_envelope")), case)
                cuts.clear(); readsLater()
            }
            assertEquals(listOf(state, 3L), listOf(number("state", chat), number("membership_version", chat)), case)
            assertEquals(ben.id.uuidString, one("SELECT p.account_id FROM conversation c JOIN contact p ON p.id = c.added_by_contact_id"), case)
            assertEquals(listOf("welcome back") to 0L, words() to count("held_envelope"), case)
            assertEquals((if (was == "taken out") listOf(add) else listOf(removed, add)).map { RowNews.Members(chat.id, it) }, news.filterIsInstance<RowNews.Members>(), case)
            // Its row, late, changes nothing and tells nobody.
            news.clear()
            put(chat, add); reads()
            assertEquals(state, number("state", chat), case)
            assertEquals(emptyList<RowNews>(), news.toList(), case)
        }
    }

    /** Taken out and put back in, and perhaps out again: the same is left whether the rows of the commits come or one message shows them all. */
    @Test fun missingCommitsDoWhatTheirRowsWouldHaveDone() {
        for (isOver in listOf(false, true)) for (haveRows in listOf(true, false)) world {
            val case = "over $isOver, rows $haveRows"
            showsToFormer = true
            val chat = start()
            fun change(change: Body.GroupChange, seq: Int) = says(chat, ana, BodyEncoder.groupMeta(chat.commits.last().second.commitHash, change), seq, kind = Control, notify = Notify.None)
            val key = checkNotNull(Bytes32.of(ByteArray(32) { (it + 65).toByte() }))
            val _ = change(Body.GroupChange.Name("secretname", null), 4)
            val _ = change(Body.GroupChange.Photo(AttachmentRef(account(201), key, zeros, 9u, AttachmentRef.MediaType.Png, 4u, 4u, null, ULong.MAX_VALUE shr 12, null), zeros, null), 5)
            val _ = says(chat, ana, text("one"), 6); reads()
            val secrets = listOf("secretname", key.raw.decodeToString())
            assertEquals(secrets, secrets.filter(::isInAFile), case)
            chat.states[me.id] = "request"
            news.clear()
            val out = chat.remove(7, ana, me)
            if (haveRows) { put(chat, out); reads() }
            val back = chat.invite(8, ana, me)
            if (isOver) { val _ = chat.remove(10, ana, me) }
            if (haveRows) { put(chat, back); reads() }
            val _ = says(chat, ana, text("two"), 9, at = back); reads()
            assertEquals(listOf(if (isOver) ChatState.LEFT else ChatState.REQUEST, 3L), listOf(number("state", chat), number("membership_version", chat)), case)
            assertEquals(listOf("one", "two"), words(), case)
            assertEquals(emptyList<String>() to 0L, secrets.filter(::isInAFile) to count("attachment"), case)
            assertEquals(listOf<RowNews>(RowNews.Members(chat.id, out)) + if (isOver) emptyList() else listOf(RowNews.Members(chat.id, back)), news.filterIsInstance<RowNews.Members>(), case)
            assertEquals(listOf("1", "3"), rows("SELECT m.joined_version FROM member m JOIN contact p ON p.id = m.contact_id WHERE p.account_id = '${me.id.uuidString}' ORDER BY 1").map { it.single() }, case)
        }
    }

    /** What waited ends as a row does that did not wait: with its reason, and never without a trace. */
    @Test fun whatWaitedEndsAsItsRowWould() {
        for (waits in listOf(false, true)) world {
            val chat = start()
            val list = ana.publish(adding = 1)
            val new = list.list.devices.last().deviceID
            // Signed with another key than the list says.
            ana.devices[new] = DeviceKey()
            if (waits) ana.lists.removeLast()
            val _ = says(chat, ana, text("forgedword"), 4, device = new)
            val _ = says(chat, ben, text("one"), 5); reads()
            if (waits) { assertEquals(1L, count("held_envelope")); ana.lists += list; put(list); reads() }
            assertEquals(listOf("one") to listOf(2), words() to failures(), "$waits")
            assertEquals(false to 0L, isInAFile("forgedword") to count("held_envelope"), "$waits")
        }
    }

    /** The store refuses the values of one that waited. It leaves what a row leaves that is refused, goes, and is not tried for ever; the others go on. */
    @Test fun oneThatWaitedAndTheStoreRefusesLeavesTheOthers() {
        for (behind in listOf(false, true)) for (hasTrace in listOf(true, false)) world {
            val case = "behind $behind, trace $hasTrace"
            val chat = start()
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            val new = list.list.devices.last().deviceID
            if (behind) {
                val _ = chat.invite(4, ana, Friend(account(4)).also { people += it }, device = ana.newest)
                cuts["commits"] = { listOf(noCommit) }
            }
            val _ = says(chat, ana, text("badword"), 5, device = if (behind) ana.newest else new)
            val _ = says(chat, ana, text("goodword"), 6, device = if (behind) ana.newest else new); reads()
            assertEquals(2L, count("held_envelope"), case)
            write("CREATE TRIGGER refuse_message BEFORE INSERT ON message WHEN length(new.body) = 7 BEGIN SELECT RAISE(ABORT, 'refused'); END")
            if (!hasTrace) write("CREATE TRIGGER refuse_trace BEFORE INSERT ON receive_failure BEGIN SELECT RAISE(ABORT, 'refused'); END")
            val before = count("replay")!!
            cuts.clear()
            ana.lists += list
            put(list); reads()
            assertEquals(if (hasTrace) listOf(null, "goodword") else listOf("goodword"), words(), case)
            assertEquals(if (hasTrace) listOf(0) else emptyList(), failures(), case)
            assertEquals(listOf(0L, before + 1), listOf(count("held_envelope"), count("replay")), case)
            assertEquals(false, isInAFile("badword"), case)
        }
    }

    /** The same for a commit that waited. */
    @Test fun aCommitThatWaitedAndTheStoreRefusesLeavesTheOthers() = world {
        val chat = start()
        val other = group(51)
        put(other, other.create(1, ana, me, ben)); reads()
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        val new = list.list.devices.last().deviceID
        val cid = Friend(account(4)).also { people += it }
        put(chat, chat.invite(4, ana, cid, device = new))
        put(other, other.invite(4, ana, cid, device = new)); reads()
        assertEquals(2L, count("held_commit"))
        val id = number("id", chat)
        write("CREATE TRIGGER refuse_commit BEFORE INSERT ON membership_change WHEN new.version = 2 AND new.conversation_id = $id BEGIN SELECT RAISE(ABORT, 'refused'); END")
        ana.lists += list
        put(list); reads()
        assertEquals(listOf(0L, 1L, 2L), listOf(count("held_commit"), number("membership_version", chat), number("membership_version", other)))
        reads()
        assertEquals(1, asked.size)
    }

    /** Which queue this is cannot be read: nothing is kept without it, and nothing begins anew. */
    @Test fun aQueueThatCannotBeToldKeepsNothing() {
        for (way in listOf("DELETE FROM android_queue", "UPDATE android_queue SET beginning = 'bad'", "UPDATE android_queue SET beginning = -1", "UPDATE android_queue SET beginning = 1.5")) world {
            val chat = start()
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            write(way)
            val _ = says(chat, ana, text("x"), 4, device = list.list.devices.last().deviceID)
            assertTrue(refuses { val _ = read() }, way)
            assertEquals(0L to 3uL, count("held_envelope") to drain.cursor(), way)
            assertTrue(refuses { db.write { QueuePlaces.beginAnew(it) } }, way)
            assertTrue(refuses { val _ = db.read { QueuePlaces.single(it, "SELECT 1 UNION ALL SELECT 2") { row -> row.long(0) } } })
            assertEquals(3uL, drain.cursor(), way)
        }
    }

    /** A missing commit brings somebody whose new key nobody has accepted: the group asks, as with its row. */
    @Test fun aMissingCommitAsksAboutAChangedKey() = world {
        val chat = start()
        val cid = Friend(account(4)).also { people += it }
        put(cid.head); reads()
        checks(cid)
        put(cid.replaceKey())
        val _ = chat.invite(4, ana, cid)
        val _ = says(chat, ana, text("one"), 5); reads()
        assertEquals(listOf("one"), words())
        assertEquals(listOf<Any?>(cid.id.uuidString to true), lines(chat))
    }

    /** All commits that an envelope that waited could need are here, and they do not lead to it: it ends as one that did not wait. */
    @Test fun missingCommitsThatDoNotFitEndTheWait() = world {
        val chat = start()
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        // Its version came to the server after it.
        val _ = chat.invite(6, ben, Friend(account(4)).also { people += it })
        val _ = says(chat, ana, text("x"), 5, device = list.list.devices.last().deviceID); reads()
        assertEquals(1L to emptyList<Int>(), count("held_envelope") to failures())
        ana.lists += list
        put(list); reads()
        assertEquals(0L to listOf(5), count("held_envelope") to failures())
        assertEquals(1L, number("membership_version", chat))
        reads()
        assertEquals(0, asked.count { "commits" in it })
    }

    /** Put back in and taken out again since, as the server says: the missing commits open nothing. */
    @Test fun aMissingCommitOpensNoGroupThatIsOver() = world {
        showsToFormer = true
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        put(chat, chat.remove(2, ana, me)); reads()
        news.clear()
        val back = chat.invite(3, ana, me)
        val _ = chat.remove(5, ana, me)
        val _ = says(chat, ana, text("welcome back"), 4, at = back); reads()
        assertEquals(listOf(ChatState.LEFT, 3L), listOf(number("state", chat), number("membership_version", chat)))
        assertEquals(emptyList<RowNews>(), news.filterIsInstance<RowNews.Members>())
    }

    /** Whoever signed a commit that an envelope needs may have a device that is new here, or a key that a person has not accepted yet. */
    @Test fun whoSignedAMissingCommitIsLookedFor() = world {
        val chat = start()
        val _ = ana.publish(adding = 1)
        val _ = chat.invite(4, ana, Friend(account(4)).also { people += it })
        val _ = says(chat, ben, text("one"), 5); reads()
        assertEquals(listOf("one") to 2L, words() to number("membership_version", chat))
        checks(ana)
        val _ = ana.replaceKey()
        val _ = chat.invite(6, ana, Friend(account(5)).also { people += it })
        val _ = says(chat, ben, text("two"), 7); reads()
        assertEquals(listOf("one") to emptyList<Int>(), words() to failures())
        assertEquals(listOf(listOf("2")), rows("SELECT reason FROM held_envelope"))
        acceptsAll(ana)
        assertEquals(listOf("one", "two") to 3L, words() to number("membership_version", chat))
    }

    /** An envelope that waited for a device may need commits as well. Without an answer for those it is looked at with each reading, not only at the next start. */
    @Test fun aKnownDeviceMayStillNeedCommits() = world {
        val chat = start()
        val list = ana.publish(adding = 1)
        ana.lists.removeLast()
        val _ = chat.invite(4, ana, Friend(account(4)).also { people += it })
        hidden += 2u
        val _ = says(chat, ana, text("late"), 5, device = list.list.devices.last().deviceID); reads()
        assertEquals(1L, count("held_envelope"))
        hidden.clear()
        ana.lists += list
        put(list)
        fails["commits"] = noNetwork
        reads()
        assertEquals(listOf(listOf("2")), rows("SELECT reason FROM held_envelope"))
        fails.clear(); reads()
        assertEquals(listOf("late") to 0L, words() to count("held_envelope"))
    }

    /** A version that no server can have is refused without a question, and what stands behind it arrives. */
    @Test fun aVersionThatNoServerCanHaveIsRefused() {
        val most = (1uL shl 53) - 1u
        for (version in listOf(most, most + 1u, 1uL shl 63, ULong.MAX_VALUE)) world {
            val chat = start()
            val _ = says(chat, ana, text("x"), 4, version = version)
            val _ = says(chat, ben, text("good"), 5); reads()
            assertEquals(listOf("good") to listOf(5), words() to failures(), "$version")
            assertEquals(if (version == most) 1 else 0, asked.count { "commits" in it }, "$version")
            assertEquals(5L, number("ingest_seq", chat), "$version")
        }
    }

    private val noSuchCommits = listOf(400 to "malformed", 403 to "forbidden", 404 to "not_found")
    /** Null: no network. The second three are not the server's word about the commits. */
    private val answers = noSuchCommits + listOf(
        400 to "http_400", 403 to "account_banned", 404 to "http_404", 401 to "session_invalid", 426 to "upgrade_required", 429 to "rate_limited", 500 to "internal", 503 to "unavailable", null,
    )

    /** The commits that an envelope names do not exist: that is an answer, and the envelope is refused. No answer is none, and the row waits. */
    @Test fun commitsThatDoNotExistEndTheWait() {
        for (status in answers) world {
            val isFinal = status in noSuchCommits
            val chat = start()
            val _ = says(chat, ana, text("x"), 4, version = 7u)
            val _ = says(chat, ben, text("good"), 5)
            fails["commits"] = status?.let { (number, code) -> refusal(number, code) } ?: noNetwork
            val said = read()
            assertEquals(if (isFinal) listOf("good") to listOf(5) else emptyList<String>() to emptyList(), words() to failures(), "$status")
            assertEquals(isFinal, said == Drained.Whole, "$status")
            if (!isFinal) assertEquals(3uL, drain.cursor(), "$status")
            fails.clear()
            reads()
            assertEquals(listOf("good") to listOf(5), words() to failures(), "$status")
        }
    }

    /** The same for one that has waited for a device: its row is gone long ago, and now it goes too, or waits on. */
    @Test fun commitsThatDoNotExistEndTheWaitOfOneThatWaited() {
        for (status in answers) world {
            val isFinal = status in noSuchCommits
            val chat = start()
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            val _ = says(chat, ana, text("x"), 4, device = list.list.devices.last().deviceID, version = 7u); reads()
            assertEquals(1L, count("held_envelope"), "$status")
            ana.lists += list
            put(list)
            val _ = says(chat, ben, text("good"), 5)
            fails["commits"] = status?.let { (number, code) -> refusal(number, code) } ?: noNetwork
            // What it names counts for all of its chat, so without an answer the next row there waits too.
            assertEquals(isFinal, read() == Drained.Whole, "$status")
            assertEquals(if (isFinal) listOf("good") to listOf(5) else emptyList<String>() to emptyList(), words() to failures(), "$status")
            assertEquals(if (isFinal) 0L else 1L, count("held_envelope"), "$status")
            fails.clear()
            readsLater()
            assertEquals(Triple(listOf("good"), listOf(5), 0L), Triple(words(), failures(), count("held_envelope")), "$status")
        }
    }

    /** Wherever the network ends, the next reading goes on from there, and the end is the same. */
    @Test fun aCutAtEachQuestionChangesNothing() {
        fun run(cut: Int?): Pair<List<List<Any?>>, Int> {
            var end: Pair<List<List<Any?>>, Int>? = null
            world {
                val new = Friend(account(4)).also { people += it }
                val chat = group()
                put(chat, chat.create(1, ana, me, ben))
                val said = says(chat, ana, text("one"), 2)
                val list = ben.publish(adding = 1)
                val _ = chat.invite(3, ana, new)
                val _ = says(chat, new, BodyEncoder.reaction(said, ana.id, thumb, false), 4, notify = Notify.None)
                val _ = says(chat, ben, text("two"), 5, device = list.list.devices.last().deviceID)
                put(list)
                put(chat, chat.remove(6, ana, new))
                val _ = says(chat, ana, BodyEncoder.editText(said, "three"), 7, kind = Control, notify = Notify.None)
                var count = 0
                fails[""] = { ServerError.NoAnswer() }
                cutAt = { count++ == cut }
                var turns = 0
                while (read() != Drained.Whole) assertTrue(++turns < 5)
                end = rows(
                    "SELECT m.body, m.seq, m.edit_count, (SELECT count(*) FROM reaction), (SELECT count(*) FROM held_envelope) + (SELECT count(*) FROM held_commit), (SELECT count(*) FROM receive_failure), c.membership_version, c.ingest_seq, c.unread_count, (SELECT queue_committed FROM account) FROM message m JOIN conversation c ORDER BY m.seq", 10,
                ) to count
            }
            return checkNotNull(end)
        }
        val (whole, questions) = run(null)
        assertEquals(listOf(listOf("three", "2", "1", "1", "0", "0", "3", "7", "2", "7"), listOf("two", "5", "0", "1", "0", "0", "3", "7", "2", "7")), whole)
        assertTrue(questions >= 6)
        for (cut in 0 until questions) assertEquals(whole, run(cut).first, "cut at question $cut")
    }

    /** Whatever a member signs, the queue goes on behind it, and nobody's words are touched. */
    @Test fun nothingThatAMemberSignsHoldsTheQueueUp() = world {
        val chat = start()
        val most = (1uL shl 53) - 1u
        val mine = says(chat, me, text("mine"), 4, kind = SelfCopy, notify = Notify.None); reads()
        val self = mine.uuidString
        val names = List(100) { "\"$self\"" }.joinToString()
        val said = listOf(
            "x", "[]", "{}", "null", "[".repeat(5000), """{"t":"text","text":"a\u0000b"}""", """{"t":"text","text":"\ud800"}""", """{"t":"text","text":"x","mentions":["$self"],"mention_ranges":[[0,99999]]}""",
            """{"t":"card","url":"javascript:1"}""", """{"t":"media","items":[]}""", """{"t":"later","n":$most}""", """{"t":"edit","target":"$self","text":"theirs"}""", """{"t":"edit","target":"$self","mode":"card_data","url":"https://a"}""",
            """{"t":"unsend","target":"$self","target_seq":4}""", """{"t":"unsend","target":"$self","target_seq":$most}""", """{"t":"reaction","target":"$self","target_author":"${account(99).uuidString}","emoji":"$thumb"}""",
            """{"t":"sync","op":"delete_conversation","conversation_id":"${chat.id.uuidString}","through_seq":$most,"delete_id":"$self"}""", """{"t":"sync","op":"prefs","read_receipts":false}""",
            """{"t":"receipt","state":"read","targets":[$names],"seq":$most}""", """{"t":"receipt","state":"delivered","targets":[]}""", """{"t":"profile","name":"a\u0000"}""", """{"t":"profile","name":"${"n".repeat(9000)}"}""",
            """{"t":"group_meta","commit":"","name":"N","of":$most}""", """{"t":"group_meta","name":"","of":0}""", """{"t":"resend","target":"$self"}""", """{"t":"resend_request","targets":["$self"]}""", """{"t":"met","n":""}""",
        )
        var seq = 4
        for (body in said) for ((kind, notify) in listOf(Message to Notify.Normal, Message to Notify.None, Control to Notify.None, Control to Notify.Retract, SelfCopy to Notify.None)) {
            val _ = says(chat, ana, body.toByteArray(), ++seq, kind = kind, notify = notify, retracts = if (notify == Notify.Retract) 4 else null)
        }
        reads()
        // A membership of a version that nobody has, at places and times at the end of all numbers.
        val _ = says(chat, ana, text("x"), ++seq, version = most)
        val _ = says(chat, ana, text("x"), ++seq, version = 0u)
        val _ = says(chat, ana, text("far"), ++seq, says = { it.replace("\"seq\":$seq", "\"seq\":$most") }); reads()
        // Nothing comes after the last place of a chat, and the queue does not care.
        val _ = says(chat, ana, text("behind the end"), ++seq); reads()
        assertEquals(listOf("mine", "0"), rows("SELECT body, edit_count FROM message WHERE seq = 4", 2).single())
        assertEquals(0L to most.toLong(), number("cleared_seq", chat) to number("ingest_seq", chat))
        assertEquals(1L, count("message WHERE body = 'far'"))
        assertEquals(0L, count("message WHERE body = 'behind the end'"))
        starts(); reads()
    }

    // Rows that are refused.

    private fun traced(body: suspend World.(lines: List<String>) -> Unit) {
        val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
        QueueFailures.install { line, _ -> lines += line }
        try { world { body(lines) } } finally { QueueFailures.install { _, _ -> } }
    }

    /** One row of a page does not read, whole as it is: the others arrive in the same reading, and a message shows where it was. */
    @Test fun aRowThatDoesNotReadLeavesTheOthers() = traced { lines ->
        val chat = start()
        val _ = says(chat, ana, text("one"), 4)
        val _ = says(chat, ana, text("lost"), 5, says = { it.replace("\"notify\":\"normal\"", "\"notify\":\"later\"") })
        val _ = says(chat, me, text("own"), 6, kind = SelfCopy, notify = Notify.None, says = { it.replace("\"notify\":\"none\"", "\"notify\":\"later\"") })
        put(""""kind":"block","account_id":"nobody","blocked":true""")
        put(""""kind":"envelope"""")
        val _ = says(chat, ben, text("two"), 7)
        assertEquals(Drained.Whole, read())
        assertEquals(1, asked.count { "queue" in it })
        assertEquals(last.toULong(), drain.cursor())
        assertEquals(listOf(listOf("0", "one"), listOf("4", null), listOf("0", "two")), rows("SELECT kind, body FROM message ORDER BY seq", 2))
        assertEquals(listOf(0, 0), failures())
        assertEquals(listOf("5 (envelope)", "6 (envelope)", "7 (block)", "8 (envelope)").map { "queue row $it filed: does not read" }, lines)
    }

    /** What did not come whole says nothing about a row, and nothing is filed. */
    @Test fun aPageThatIsCutFilesNothing() = traced { lines ->
        val chat = start()
        val _ = says(chat, ana, text("one"), 4)
        val whole = sent.removeLast()
        for (cut in listOf(whole.dropLast(1), whole.dropLast(20), whole.replaceFirst("\"q\":4,", ""), whole.replaceFirst("\"kind\":\"envelope\",", ""))) {
            sent += cut
            assertEquals(Drained.Failed(null), read())
            assertEquals(listOf<Any?>(3uL, 0L, 0L), listOf(drain.cursor(), count("message"), count("receive_failure")))
            sent.removeLast()
        }
        assertEquals(emptyList<String>(), lines)
        sent += whole
        reads()
        assertEquals(listOf("one"), words())
    }

    /** The store refuses the values of one row, and only that one is filed. */
    @Test fun aRowThatTheStoreRefusesLeavesTheOthers() = traced { lines ->
        val chat = start()
        write("CREATE TRIGGER refuse_message BEFORE INSERT ON message WHEN new.body = 'bad' BEGIN SELECT RAISE(ABORT, 'refused'); END")
        write("CREATE TRIGGER refuse_block BEFORE INSERT ON block BEGIN SELECT RAISE(ABORT, 'refused'); END")
        val _ = says(chat, ana, text("one"), 4)
        val _ = says(chat, ana, text("bad"), 5)
        put(""""kind":"block","account_id":"${ben.id.uuidString}","blocked":true""")
        val _ = says(chat, ben, text("two"), 6); reads()
        assertEquals(listOf(listOf("0", "one"), listOf("4", null), listOf("0", "two")), rows("SELECT kind, body FROM message ORDER BY seq", 2))
        assertEquals(listOf(0) to 0L, failures() to count("block"))
        assertEquals(listOf("5 (envelope)", "6 (block)"), lines.map { it.removePrefix("queue row ").substringBefore(" filed: DatabaseException SQLite ") })
        assertTrue(lines.none { "refused" in it || "bad" in it })
        // Not even its trace can be kept: its place moves.
        write("CREATE TRIGGER refuse_all BEFORE INSERT ON receive_failure BEGIN SELECT RAISE(ABORT, 'refused'); END")
        val _ = says(chat, ana, text("bad"), 7)
        val _ = says(chat, ana, text("three"), 8); reads()
        assertEquals(listOf("one", null, "two", "three"), words())
    }

    /** The server knows nothing of what a commit needs, as of a group that this account was in no more before its row was read. In any other words it is no answer. */
    @Test fun aCommitWhoseChatIsNotThereLeavesTheOthers() {
        for ((asked, isNew) in listOf("/commits" to false, "/commits" to true, "conversations/${account(51).uuidString}" to true)) for (code in listOf("not_found", "http_404")) world {
            val chat = start()
            val group = group(51)
            val create = group.create(1, ana, me)
            if (!isNew) { put(group, create); reads() }
            val _ = group.invite(2, ana, ben)
            put(group, group.invite(3, ana, Friend(account(4)).also { people += it }))
            val _ = says(chat, ana, text("behind it"), 4)
            fails[asked] = refusal(404, code)
            val said = read()
            assertEquals(if (code == "not_found") Drained.Whole to listOf("behind it") else Drained.Failed(null) to emptyList<Any?>(), said to words(), "$asked $isNew $code")
            assertEquals(if (isNew) 1L else 2L, count("conversation"))
            // The commit that is behind others waits for them, whatever the server says of the chat.
            assertEquals(if (!isNew && code == "not_found") 1L else 0L, count("held_commit"), "$asked $isNew $code")
            fails.clear(); readsLater()
            assertEquals(listOf("behind it") to 0L, words() to count("held_commit"))
            if (isNew && code == "not_found") assertEquals(1L, count("conversation")) else assertEquals(3L, number("membership_version", group), "$asked $isNew")
        }
    }

    /** A row that waits can be found: its place, its kind, and the class of what went wrong. No words. */
    @Test fun aRowThatWaitsIsNamed() = traced { lines ->
        val chat = start()
        isLocked = true
        val _ = says(chat, ana, text("one"), 4)
        val _ = assertThrows(KeyNotReadable::class.java) { runBlocking { drain.drain(this@traced) } }
        assertEquals(listOf("queue row 4 (envelope) waits: KeyNotReadable other 0"), lines)
    }

    // The list of chats

    /** The time is that of the newest message that is there, and what is unread is counted again when one goes. */
    @Test fun theListFollowsTheMessages() = world {
        val chat = start()
        val made = clock
        assertEquals(made, number("last_activity_at", chat))
        clock += 1000
        val first = says(chat, ana, text("one"), 4)
        clock += 1000
        val second = says(chat, ben, text("two"), 5)
        val _ = says(chat, ana, BodyEncoder.groupMeta(chat.commits.last().second.commitHash, Body.GroupChange.Name("Name", null)), 6, kind = Control, notify = Notify.None, late = 500)
        reads()
        assertEquals(listOf(clock + 9, 2L, 5L), listOf("last_activity_at", "unread_count", "last_seq").map { number(it, chat) })
        val _ = says(chat, ben, BodyEncoder.unsend(second, 5u), 7, kind = Control, notify = Notify.None, retracts = 5); reads()
        assertEquals(listOf(clock + 9, 1L), listOf("last_activity_at", "unread_count").map { number(it, chat) })
        val row = checkNotNull(number("id", chat))
        db.write(Write.WIPING) { StoreLedger(it, row, own, bodies, clock).delete(ben.id, second) }
        assertEquals(clock - 1000 + 9, number("last_activity_at", chat))
        db.write(Write.WIPING) { StoreLedger(it, row, own, bodies, clock).delete(ana.id, first) }
        assertEquals(made to 0L, number("last_activity_at", chat) to number("unread_count", chat))
        // Read up to there on another device already.
        write("UPDATE conversation SET read_seq = 9")
        val _ = says(chat, ana, text("read"), 9)
        val _ = says(chat, ana, text("not read"), 10)
        val _ = says(chat, me, text("mine"), 11, kind = SelfCopy, notify = Notify.None)
        reads()
        assertEquals(1L, number("unread_count", chat))
        assertEquals("0", one("SELECT counted FROM message WHERE seq = 11"))
        put(me.publish(adding = 1))
        val other = me.newest
        val _ = says(chat, me, BodyEncoder.syncDelete(chat.id, 10u, account(77)), 12, kind = SelfCopy, notify = Notify.None, device = other); reads()
        assertEquals(listOf("mine") to 0L, words() to number("unread_count", chat))
        assertEquals(null, one("SELECT title FROM conversation"))
    }

    /** A bubble that did not open is unread like any other, and so are its words when they come. Counting again changes nothing. */
    @Test fun whatDidNotOpenIsUnread() = world {
        val chat = start()
        val lost = says(chat, ana, text("one"), 4, key = PrekeyPrivate())
        val second = says(chat, ben, text("two"), 5)
        val third = says(chat, ben, text("three"), 6); reads()
        suspend fun unread() = number("unread_count", chat)
        assertEquals(3L, unread())
        val _ = says(chat, ben, BodyEncoder.unsend(third, 6u), 7, kind = Control, notify = Notify.None, retracts = 6); reads()
        assertEquals(2L, unread())
        val _ = says(chat, ana, text("one"), 8, client = lost)
        val _ = says(chat, ben, BodyEncoder.unsend(second, 5u), 9, kind = Control, notify = Notify.None, retracts = 5); reads()
        assertEquals(listOf("one", null, null) to 1L, words() to unread())
    }

    @Test fun anAnswerFindsItsMessage() = world {
        val chat = start()
        val later = name()
        val answer = says(chat, ben, text("answer"), 4, reply = ReplyTarget(later, ana.id)); reads()
        assertEquals(listOf(listOf(ana.id.uuidString, null)), rows("SELECT c.account_id, m.reply_to_id FROM message m JOIN contact c ON c.id = m.reply_to_author_id", 2))
        // The same name of another person is another message.
        val _ = says(chat, ben, text("no"), 5, client = later)
        val _ = says(chat, ana, text("question"), 6, client = later)
        val _ = says(chat, ana, text("again"), 7, reply = ReplyTarget(answer, ben.id))
        val _ = says(chat, ben, text("late"), 8, reply = ReplyTarget(later, ana.id))
        reads()
        assertEquals(
            listOf(listOf("answer", "question"), listOf("no", null), listOf("question", null), listOf("again", "answer"), listOf("late", "question")),
            rows("SELECT m.body, t.body FROM message m LEFT JOIN message t ON t.id = m.reply_to_id ORDER BY m.seq", 2),
        )
    }

    // Receipts

    private suspend fun World.marks() = rows("SELECT seq, delivered, read FROM message ORDER BY seq", 3).map { it.joinToString("") }

    @Test fun receiptsMarkOnesOwnMessages() = world {
        val chat = two(ana)
        put(ana.head); put(chat, chat.create(1, ana, me)); reads()
        val (a, b, c) = List(3) { says(chat, me, text("$it"), 2 + it, kind = SelfCopy, notify = Notify.None) }
        val hers = says(chat, ana, text("hers"), 5)
        fun receipt(state: ReceiptState, of: List<ID16>, seq: Int, place: ULong? = null) = says(chat, ana, BodyEncoder.receipt(state, of, place), seq, kind = Control, notify = Notify.None)
        val _ = receipt(ReceiptState.Delivered, listOf(a, b, hers), 6)
        val _ = receipt(ReceiptState.Read, listOf(a), 7)
        val _ = receipt(ReceiptState.Delivered, listOf(a), 8)
        reads()
        assertEquals(listOf("211", "310", "400", "500"), marks())
        // "hers" is a message that never comes from this account.
        assertEquals(1L, count("pending_effect"))
        // One that comes before its message waits for it, each name for its own.
        val (d, e) = List(2) { name() }
        val _ = receipt(ReceiptState.Read, listOf(d, e), 9)
        reads()
        assertEquals(3L, count("pending_effect"))
        val _ = says(chat, me, text("d"), 10, client = d, kind = SelfCopy, notify = Notify.None); reads()
        assertEquals(2L to "1011", count("pending_effect") to marks().last())
        // An unsent message has none.
        write("UPDATE message SET state = 4 WHERE seq = 4")
        val _ = receipt(ReceiptState.Read, listOf(c), 11); reads()
        assertEquals("400", marks()[2])
        // This account's own receipts say nothing here.
        val _ = says(chat, me, BodyEncoder.receipt(ReceiptState.Read, listOf(b)), 12, kind = SelfCopy, notify = Notify.None); reads()
        assertEquals("310", marks()[1])
    }

    /** MS-705: how far somebody has read a group. */
    @Test fun readersHaveAPlaceInAGroup() = world {
        val chat = start()
        val (a, b) = List(2) { says(chat, me, text("$it"), 4 + it, kind = SelfCopy, notify = Notify.None) }
        fun receipt(by: Friend, of: List<ID16>, seq: Int, place: Int?) =
            says(chat, by, BodyEncoder.receipt(ReceiptState.Read, of, place?.toULong()), seq, kind = Control, notify = Notify.None)
        suspend fun place(of: Friend) = "${one("SELECT read_seq FROM member m JOIN contact c ON c.id = m.contact_id WHERE c.account_id = '${of.id.uuidString}'")}".toInt()
        // Of an older Plain: the newest one that it names.
        val _ = receipt(ben, listOf(a), 7, null); reads()
        assertEquals(4 to listOf("411", "500"), place(ben) to marks())
        // Up to a place, named or not. What is not here is somebody else's, and nothing waits for it.
        val _ = receipt(ana, listOf(name()), 8, 5); reads()
        assertEquals(Triple(5, 4, 0L), Triple(place(ana), place(ben), count("pending_effect")))
        assertEquals(listOf("411", "511"), marks())
        // Never back, and never past the receipt itself.
        val _ = receipt(ana, listOf(b), 9, 4)
        val _ = receipt(ana, listOf(b), 10, 10); reads()
        assertEquals(5, place(ana))
        // An own message that comes after the receipt that covers it.
        val _ = receipt(ana, listOf(b), 12, 11); reads()
        write("UPDATE conversation SET ingest_seq = 10")
        val _ = says(chat, me, text("late"), 11, kind = SelfCopy, notify = Notify.None); reads()
        assertEquals("1111", marks().last())
        // The newest of several, in whatever order they are named.
        val _ = receipt(ben, listOf(b, a), 13, null); reads()
        assertEquals(5, place(ben))
    }

    // Names

    @Test fun theNewestNameOfAPersonStands() = world {
        val chat = start()
        fun ref(n: Int, life: Long = 1000, size: Int = 100) = AttachmentRef(account(200 + n), zeros, zeros, size.toULong(), AttachmentRef.MediaType.Jpeg, 4u, 4u, null, (clock + life).toULong(), null)
        fun names(name: String, seq: Int, late: Int, photo: Body.ProfilePhoto = Body.ProfilePhoto.Unchanged, by: Friend = ana, device: ID16 = by.newest) =
            says(chat, by, BodyEncoder.profile(name, photo), seq, kind = if (by === me) SelfCopy else Control, notify = Notify.None, late = late, device = device)
        suspend fun shown() = rows("SELECT display_name, (SELECT server_id FROM attachment a WHERE a.id = photo_pending_id) FROM contact WHERE account_id = '${ana.id.uuidString}'", 2).single()
        val _ = names("Ana", 4, 50, Body.ProfilePhoto.Photo(ref(1)))
        val _ = names("Older", 5, 40, Body.ProfilePhoto.Photo(ref(2))); reads()
        assertEquals(listOf("Ana", account(201).uuidString), shown())
        val _ = names("", 6, 60, Body.ProfilePhoto.Photo(ref(3)))
        // One that the server has no more, and one that is no profile's size.
        val _ = names("", 7, 61, Body.ProfilePhoto.Photo(ref(4, life = 0)))
        val _ = names("", 8, 62, Body.ProfilePhoto.Photo(ref(5, size = 1 shl 20))); reads()
        assertEquals(listOf(null, account(203).uuidString) to 1L, shown() to count("attachment"))
        val _ = names("Ana", 9, 63, Body.ProfilePhoto.None); reads()
        assertEquals(listOf("Ana", null) to 0L, shown() to count("attachment"))
        // Another phone of the account has a new name.
        news.clear()
        val _ = names("Me", 10, 70, by = me); reads()
        assertEquals(0, news.count { it == RowNews.OwnName })
        put(me.publish(adding = 1))
        val _ = names("Me", 11, 70, by = me); reads()
        assertEquals(1, news.count { it == RowNews.OwnName })
    }

    /** MS-218 and 707: the place in the chat decides, and one said again counts as of the change that it repeats. */
    @Test fun aGroupIsCalledWhatWasSaidLast() = world {
        val chat = start()
        fun change(change: Body.GroupChange, seq: Int, by: Friend = ana, chat2: Chat = chat) =
            says(chat2, by, BodyEncoder.groupMeta(chat2.commits.last().second.commitHash, change), seq, kind = Control, notify = Notify.None)
        fun hash(n: Int) = checkNotNull(Bytes32.of(ByteArray(32) { n.toByte() }))
        fun photo(n: Int, of: Int? = null) = Body.GroupChange.Photo(AttachmentRef(account(200 + n), zeros, zeros, 9u, AttachmentRef.MediaType.Png, 4u, 4u, null, ULong.MAX_VALUE shr 12, null), hash(n), of?.toULong())
        suspend fun lines() = rows("SELECT CAST(card_data AS TEXT) FROM message WHERE kind = 3 ORDER BY seq").map { it.single() }
        val _ = change(Body.GroupChange.Name("A", null), 4)
        val _ = change(Body.GroupChange.Name("B", null), 5, ben)
        // Said again late, of the first one.
        val _ = change(Body.GroupChange.Name("A", 4u), 6)
        val _ = change(Body.GroupChange.Name("B", null), 7)
        reads()
        assertEquals(listOf("B", "7"), rows("SELECT title, title_seq FROM conversation", 2).single())
        assertEquals(listOf("""{"renamed":"A"}""", """{"renamed":"B"}""", """{"renamed":"B","repeated":true}"""), lines())
        // At one place the greater name stands, on every phone.
        val _ = change(Body.GroupChange.Name("C", 7u), 8)
        val _ = change(Body.GroupChange.Name("A", 7u), 9); reads()
        assertEquals("C", one("SELECT title FROM conversation"))
        assertEquals(0L to 0L, number("unread_count", chat) to number("last_seq", chat))

        val _ = change(photo(1), 10); reads()
        suspend fun held() = rows("SELECT photo_seq, hex(photo_hash), (SELECT server_id FROM attachment a WHERE a.id = c.photo_pending_id), (SELECT account_id FROM contact p WHERE p.id = photo_by) FROM conversation c", 4).single()
        assertEquals(listOf("10", hash(1).hex.uppercase(), account(201).uuidString, ana.id.uuidString), held())
        assertEquals("${clock + 31.days.inWholeMilliseconds}", one("SELECT expires_at FROM attachment"))
        val _ = change(photo(2), 11, ben)
        val _ = change(photo(1, of = 10), 12)
        reads()
        assertEquals(listOf("11", hash(2).hex.uppercase(), account(202).uuidString, ben.id.uuidString) to 1L, held() to count("attachment"))
        val _ = change(photo(3, of = 11), 13)
        val _ = change(photo(1, of = 11), 14); reads()
        assertEquals(listOf("11", hash(3).hex.uppercase(), account(203).uuidString, null), held())
        val _ = change(Body.GroupChange.NoPhoto(null), 15); reads()
        assertEquals(listOf("15", "", null, ana.id.uuidString) to 0L, held() to count("attachment"))
        assertEquals("""{"photo":""}""", lines().last())
        // This account leaves: name, photo and lines go, and nobody's word counts there any more.
        val _ = change(photo(4), 16); reads()
        put(chat, chat.remove(17, ana, me)); reads()
        assertEquals(listOf(listOf(null, "0", "0", null)), rows("SELECT title, title_seq, photo_seq, photo_pending_id FROM conversation", 4))
        assertEquals(0L to 0L, count("message") to count("attachment"))
        // The server says that a later commit took this account out of a new one: it is closed from its first row on.
        showsToFormer = true
        val gone = group(51)
        val create = gone.create(1, ana, me)
        put(gone, create)
        val _ = change(Body.GroupChange.Name("E", null), 2, chat2 = gone)
        val _ = gone.remove(3, ana, me); reads()
        assertEquals(listOf(ChatState.LEFT, 2L, null), listOf(number("state", gone), number("ingest_seq", gone), one("SELECT title FROM conversation WHERE server_id = '${gone.id.uuidString}'")))
        assertEquals(0L, count("message"))
        // A chat of two has no name.
        val two = two(ben)
        put(two, two.create(1, ben, me))
        val _ = change(Body.GroupChange.Name("D", null), 2, ben, two); reads()
        assertEquals(0L, count("message"))
    }

    // Accepts

    /** Protocol 10A: who writes in a chat of two has accepted it, whatever the server says. */
    @Test fun whoAnswersHasAccepted() = world {
        put(ana.head)
        val chat = two(ana)
        val create = chat.create(1, me, ana)
        chat.states[ana.id] = "request"
        put(chat, create); reads()
        assertEquals(1L, number("outgoing_request", chat))
        write("UPDATE conversation SET profile_sent = 2")
        news.clear()
        val _ = says(chat, ana, BodyEncoder.profile("Ana"), 2, kind = Control, notify = Notify.None); reads()
        assertEquals(1L, number("outgoing_request", chat))
        assertEquals(listOf(RowNews.PhotoOwed(chat.id), RowNews.Changed(chat.id)), news.toList())
        val _ = says(chat, ana, text("hello"), 3); reads()
        assertEquals(0L to 1L, number("outgoing_request", chat) to number("accept_proven", chat))
        assertEquals(1, news.count { it == RowNews.Accepted(chat.id) })
        assertEquals(1L, db.read { it.long("SELECT state FROM contact WHERE account_id = '${ana.id.uuidString}'") })
    }

    // What waits for its message

    /** `resumeParked`: beside a bubble that did not open a reaction counts at the next start. An edit goes on waiting for the words. */
    @Test fun atAStartWhatWaitsBesideABubbleCounts() = world {
        val chat = start()
        val lost = name()
        val _ = says(chat, ana, BodyEncoder.editText(lost, "edited"), 4, kind = Control, notify = Notify.None)
        val _ = says(chat, ben, BodyEncoder.reaction(lost, ana.id, thumb, false), 5, notify = Notify.None)
        val _ = says(chat, ana, text("words"), 6, client = lost, key = PrekeyPrivate())
        reads()
        assertEquals(2L to 0L, count("pending_effect") to count("reaction"))
        reads()
        assertEquals(2L, count("pending_effect"))
        starts(); reads()
        assertEquals(1L to 1L, count("pending_effect") to count("reaction"))
        val _ = says(chat, ana, text("words"), 7, client = lost); reads()
        assertEquals(listOf("edited") to 0L, words() to count("pending_effect"))
    }

    /** Evidence is kept for 30 days, and what waits for a message for 61. */
    @Test fun whatIsKeptTooLongGoesAtAStart() = world {
        val chat = start()
        val said = says(chat, ana, text("one"), 4)
        val _ = says(chat, ben, BodyEncoder.reaction(said, ana.id, thumb, false), 5, notify = Notify.None)
        val _ = says(chat, ben, BodyEncoder.reaction(name(), ana.id, thumb, false), 6, notify = Notify.None); reads()
        suspend fun kept() = listOf(count("message_evidence"), count("reaction"), count("reaction WHERE evidence IS NOT NULL"), count("pending_effect"))
        clock += 30.days.inWholeMilliseconds - 1
        starts(); reads()
        assertEquals(listOf(1L, 1L, 1L, 1L), kept())
        clock += 1
        starts(); reads()
        assertEquals(listOf(0L, 1L, 0L, 1L), kept())
        clock += 31.days.inWholeMilliseconds
        starts(); reads()
        assertEquals(1L, count("pending_effect"))
        clock += 1
        starts(); reads()
        assertEquals(0L, count("pending_effect"))
    }

    /** What is over goes when Plain starts, whether the server answers or not, and nothing of it stays in a file. */
    @Test fun whatIsOverGoesWithoutTheServer() = world {
        val chat = start()
        val said = says(chat, ana, text("one"), 4)
        val _ = says(chat, ben, BodyEncoder.reaction(said, ana.id, thumb, false), 5, notify = Notify.None)
        val _ = says(chat, ana, BodyEncoder.editText(name(), "secretword"), 6, kind = Control, notify = Notify.None); reads()
        suspend fun kept() = listOf(count("message_evidence"), count("reaction WHERE evidence IS NOT NULL"), count("pending_effect"))
        fails["queue"] = noNetwork
        clock += 30.days.inWholeMilliseconds
        beginsAgain()
        assertEquals(Drained.Failed(null), read())
        assertEquals(listOf(0L, 0L, 1L), kept())
        assertTrue(isInAFile("secretword"))
        clock += 32.days.inWholeMilliseconds
        // Once at each start, and again when the disk refused.
        assertEquals(Drained.Failed(null), read())
        assertEquals(1L, count("pending_effect"))
        write("CREATE TRIGGER no BEFORE DELETE ON pending_effect BEGIN SELECT RAISE(ABORT, 'full'); END")
        starts()
        assertEquals(Drained.Failed(null), read())
        write("DROP TRIGGER no")
        assertEquals(1L, count("pending_effect"))
        assertEquals(Drained.Failed(null), read())
        assertEquals(0L, count("pending_effect"))
        assertTrue(!isInAFile("secretword"))
    }

    /** With the keys as the phone keeps them: a new process opens what is there, waits while the phone was not unlocked since it started, and a key that is gone leaves a message that did not open. */
    @Test fun thePhonesOwnKeysOpenWhatComes() = world {
        val chat = start()
        val keys = StandInKeys()
        val secrets = folder.resolveSibling("secrets")
        fun custody() = KeyCustody(SealedSecrets("plain.messages", keys, KeyLosses { secrets }) { secrets.resolve("Keys") }, StandInBackup())
        suspend fun begins() {
            beginsAgain()
            opens = OwnPrekeys(own, custody()) { id -> db.read { it.long("SELECT count(*) FROM own_prekey WHERE hex(prekey_id) = '${id.bytes.joinToString("") { "%02X".format(it) }}'") != 0L } }
            starts()
        }
        write("INSERT INTO own_prekey (prekey_id, public_key, not_before, not_after, state, delete_by) VALUES (?, x'00', 0, 1, 0, 9)", prekey.prekeyID.bytes)
        custody().storePrekey(prekey, object : SessionLease { override fun check() {} })
        begins()
        val _ = says(chat, ana, text("one"), 4); reads()
        assertEquals(listOf("one"), words())
        begins()
        keys.wasPhoneUnlocked = false
        val _ = says(chat, ana, text("two"), 5)
        val _ = assertThrows(KeyNotReadable::class.java) { runBlocking { drain.drain(this@world) } }
        assertEquals(last - 1, drain.cursor().toInt())
        begins()
        keys.wasPhoneUnlocked = true
        reads()
        assertEquals(listOf("one", "two") to emptyList<Int>(), words() to failures())
        // One start alone does not say that a key is lost.
        assertTrue(secrets.resolve("Keys").deleteRecursively())
        begins()
        val _ = says(chat, ana, text("three"), 6)
        repeat(2) { val _ = assertThrows(KeyNotReadable::class.java) { runBlocking { drain.drain(this@world) } } }
        assertEquals(listOf("one", "two") to emptyList<Int>(), words() to failures())
        begins()
        assertEquals(Drained.Whole, try { read() } catch (_: KeyNotReadable) { null })
        assertEquals(listOf("one", "two", null) to listOf(0), words() to failures())
        // One that this phone never had is none.
        write("DELETE FROM own_prekey")
        val _ = says(chat, ana, text("four"), 7); reads()
        assertEquals(listOf(0, 0), failures())
    }

    /** The code that somebody scanned is told, and shows as nothing. */
    @Test fun whoScannedACodeIsTold() = world {
        val chat = start()
        val _ = says(chat, ana, BodyEncoder.met("a".repeat(22)), 4, notify = Notify.None); reads()
        assertEquals(listOf(RowNews.Scanned(chat.id, ana.id, "a".repeat(22)), RowNews.Changed(chat.id)), news.toList())
        assertEquals(0L, count("message"))
    }
}
