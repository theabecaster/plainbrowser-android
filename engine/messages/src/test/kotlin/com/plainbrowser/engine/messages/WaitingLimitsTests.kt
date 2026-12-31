package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesDeletionsNotHere
import com.plainbrowser.core.browsercore.messagesFailuresPerAccount
import com.plainbrowser.core.browsercore.messagesHeldEnvelopesPerConversation
import com.plainbrowser.core.browsercore.messagesWaitingBytesOfFriends
import com.plainbrowser.core.browsercore.messagesWaitingBytesOfStrangers
import com.plainbrowser.core.browsercore.messagesWaitingBytesPerAccount
import com.plainbrowser.core.browsercore.messagesWaitingGroupsOfFriends
import com.plainbrowser.core.browsercore.messagesWaitingGroupsOfStrangers
import com.plainbrowser.core.browsercore.messagesWaitingGroupsPerAccount
import com.plainbrowser.core.browsercore.messagesWaitingPause
import com.plainbrowser.core.browsercore.messagesWaitingRowBytes
import com.plainbrowser.core.browsercore.messagesWaitingTries
import com.plainbrowser.core.messagescore.BodyEncoder
import com.plainbrowser.core.messagescore.CommitOp
import com.plainbrowser.core.messagescore.EnvelopeClass
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.KeyState
import com.plainbrowser.core.messagescore.Member
import com.plainbrowser.core.messagescore.MemberRole
import com.plainbrowser.core.messagescore.Notify
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/** What waits asks the server seldom, and nobody can fill the store with it, or push out what another person sent. */
internal class WaitingLimitsTests : RowsCase() {
    /** All accounts for whose keys something waits. */
    private val waitsFor = "(SELECT account FROM android_held_commit_for UNION ALL SELECT account FROM android_held_envelope_for)"

    private val hour = FixedChoices.messagesWaitingPause.inWholeMilliseconds
    private fun text(words: String) = BodyEncoder.text(words)
    private fun World.friend(n: Int) = Friend(account(n)).also { people += it }

    /** A group whose first commit nobody can read as long as `cuts` says so, and in which [by] puts this account. */
    private fun World.waits(n: Int, by: Friend, device: ID16 = by.newest): Chat = group(n).also { chat ->
        val _ = chat.create(1, by, if (by === ben) ana else ben)
        put(chat, chat.invite(2, by, me, device))
    }
    /** The first commit, with which [others] may change the group too, and this account not. */
    private fun World.group(by: Friend, vararg others: Friend) = group().also { chat ->
        put(chat, chat.add(1, by, CommitOp.Create, emptyList(), (listOf(me, by) + others).map { Member(it.id, if (it === me) MemberRole.Member else MemberRole.Admin) }))
    }
    private fun World.nothingReads() { cuts["commits"] = { it.unread(0) } }
    private suspend fun World.waiting() = db.read { db -> db.texts("SELECT DISTINCT conversation_server_id FROM held_commit").map { name -> chats.first { it.id.uuidString == name } }.toSet() }
    private suspend fun World.isAFriend(who: Friend) = write("UPDATE contact SET state = 1 WHERE account_id = ?", who.id.uuidString)
    /** The chats that the last reading asked about. */
    private fun World.tried() = asked.filter { it.startsWith("conversations/") }.map { it.split('/', '?')[1] }.toSet()
    /** An envelope of [by] that waits in a chat that is not here, [bytes] long. */
    private suspend fun World.holds(by: Friend, bytes: Long, n: Int = 1) = write(
        "INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (0, 0, ?, ?, 'd', ?, 2, zeroblob(?), ?)",
        account(999).uuidString, by.id.uuidString, byteArrayOf(n.toByte()), bytes, clock,
    )
    private suspend fun World.rows(sql: String, columns: Int = 1): List<List<Any?>> = db.read { db -> db.fetchAll(sql) { row -> List(columns) { i -> if (row.isNull(i)) null else row.text(i) } } }
    private suspend fun World.held(by: Friend) = db.read { it.long("SELECT count(*) FROM held_envelope WHERE sender_account = '${by.id.uuidString}'") }
    /** How many did not open: beside a message of each chat, and in chats that are not here. */
    private suspend fun World.unopened() = db.read { db -> db.fetchAll("SELECT count, message_id IS NOT NULL FROM android_unopened ORDER BY chat") { it.long(0) to (it.long(1) == 1L) } }

    /** What waits is a question to the server at each try, so a hundred groups that nobody can begin ask once an hour, twenty at one end of the queue, and each has its turn. */
    @Test fun aHundredGroupsAskOnceAnHour() = world {
        val six = List(6) { friend(10 + it).also { who -> put(who.head) } }
        reads()
        for (who in six.take(4)) isAFriend(who)
        nothingReads()
        // 70 of friends and 30 of strangers.
        val all = (0 until 100).map { waits(100 + it, six[if (it < 70) it / 20 else 4 + (it - 70) / 20]) }
        reads()
        assertEquals(all.toSet(), waiting())
        suspend fun round() = List(7) { reads(); tried() }.also { tries ->
            assertEquals(List(5) { FixedChoices.messagesWaitingTries } + listOf(0, 0), tries.map { it.size })
            assertEquals(all.map { it.id.uuidString }.toSet(), tries.flatten().toSet())
        }
        repeat(2) { reads(); assertEquals(emptySet<String>(), tried()) }
        clock += hour - 1; reads()
        assertEquals(emptySet<String>(), tried())
        clock += 1; val _ = round()
        // A clock that was set back stops nothing, and neither does a new process.
        clock -= 10 * hour; val _ = round()
        starts(); val _ = round()
        // No answer from anybody is no try.
        clock += hour
        fails["conversations"] = noNetwork
        reads()
        fails.clear(); val _ = round()
        // What a row or a person lets go on was cut off, so each has a turn again.
        cuts["commits"] = { throw CancellationException("gone") }
        val _ = assertThrows(CancellationException::class.java) { runBlocking { drain.goOn(this@world, works.afterAccept(people.last().id)) } }
        nothingReads(); val _ = round()
        // With an hour between two readings all are due each time, and still each has its turn.
        val tries = List(5) { clock += hour; reads(); tried() }
        assertEquals(all.map { it.id.uuidString }.toSet(), tries.flatten().toSet())
    }

    /** The same for a commit of a chat that is here, and that nobody can read what stands before. */
    @Test fun aCommitThatWaitsAsksOnceAnHour() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.invite(2, ana, friend(4))
        nothingReads()
        put(chat, chat.invite(3, ana, friend(5))); reads()
        repeat(2) { reads(); assertEquals(emptySet<String>() to 1L, tried() to count("held_commit")) }
        // It has its turn, and that counts, also when the server refuses to answer of this chat.
        for (isRefused in listOf(false, true)) {
            if (isRefused) fails["${chat.id.uuidString}/commits"] = refusal(403)
            clock += hour; reads()
            assertEquals(setOf(chat.id.uuidString), tried())
            reads()
            assertEquals(emptySet<String>() to 1L, tried() to count("held_commit"), "$isRefused")
        }
        // The next commit may bring what was missing.
        cuts.clear(); fails.clear()
        put(chat, chat.invite(4, ana, friend(6))); reads()
        assertEquals(0L to 4L, count("held_commit") to number("membership_version", chat))
    }

    /** A list lets the first of two commits go on, and nobody answers what the second one needs. The chat has not had its turn: with the network it goes on at once. */
    @Test fun theFirstOfSeveralIsNoTurnForAll() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val list = ana.publish(adding = 1).also { ana.lists.removeLast() }
        put(chat, chat.invite(2, ana, friend(4), list.list.devices.last().deviceID))
        val _ = chat.invite(3, ana, friend(5))
        put(chat, chat.invite(4, ana, friend(6))); reads()
        assertEquals(2L, count("held_commit"))
        ana.lists += list; put(list)
        fails["commits"] = noNetwork; reads()
        assertEquals(1L to 2L, count("held_commit") to number("membership_version", chat))
        fails.clear(); reads()
        assertEquals(0L to 4L, count("held_commit") to number("membership_version", chat))
    }

    /** It waits for the list of whoever signed there, or for a person's word about them. With that it goes on at once, and no other is asked about. */
    @Test fun whatAGroupWaitsForLetsItGoOnAtOnce() {
        for (way in listOf("a list", "an accept", "an earlier signer", "any list of a signer")) world {
                put(ana.head); put(ben.head); reads()
            val cid = friend(4)
            for (n in 0 until 30) { cuts[account(100 + n).uuidString + "/commits"] = { it.unread(0) }; val _ = waits(100 + n, ben) }
            if (way == "an accept") { checks(ana); put(ana.replaceKey()); reads() }
            val list = if (way == "an accept") null else ana.publish(adding = 1).also { ana.lists.removeLast() }
            val known = ana.newest
            val chat = group(50)
            if (way == "an earlier signer") {
                val _ = chat.create(1, ana, cid, ben)
                val _ = chat.add(2, ana, CommitOp.Promote, listOf(cid.id), chat.now.map { if (it.account == cid.id) Member(it.account, MemberRole.Admin) else it }, list!!.list.devices.last().deviceID)
                put(chat, chat.invite(3, cid, me))
            } else {
                val _ = chat.create(1, ana, ben)
                put(chat, chat.invite(2, ana, me, list?.list?.devices?.last()?.deviceID?.takeIf { way == "a list" } ?: known))
            }
            if (way == "any list of a signer") cuts["${chat.id.uuidString}/commits"] = { it.unread(0) }
            else if (list != null) fails["=accounts/${ana.id.uuidString}/devices"] = isNone
            reads(); reads()
            fails.clear(); val _ = cuts.remove("${chat.id.uuidString}/commits")
            assertEquals(true, chat in waiting(), way)
            if (list != null) { ana.lists += list; put(list); reads() } else { accepts(ana); asked.clear(); drain.goOn(this, works.afterAccept(ana.id)) }
            assertEquals(false to 1L, (chat in waiting()) to count("conversation"), way)
            assertEquals(setOf(chat.id.uuidString), tried(), way)
        }
    }

    /** Commits that an envelope needs and that cannot be read are asked for once for all that need them, and once an hour. */
    @Test fun oneQuestionForAllThatWaitInAChat() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.invite(2, ana, friend(4))
        cuts["commits"] = { listOf(noCommit) }
        for (n in 0 until 30) { val _ = says(chat, ana, text("word $n"), 3 + n) }
        reads(); reads()
        assertEquals(30L, count("held_envelope"))
        for (fault in listOf(null, isNoAnswer)) {
            if (fault != null) fails["commits"] = fault
            clock += hour
            reads()
            assertEquals(1, asked.count { "/commits" in it }, "$fault")
            reads()
            assertEquals(0, asked.count { "/commits" in it }, "$fault")
        }
        cuts.clear(); fails.clear()
        clock += hour; reads()
        assertEquals(30L to 0L, count("message") to count("held_envelope"))
    }

    /** The stored commits of a chat cannot be read, since the list of whoever signed them is gone at the server too. It asks once an hour like any other, and what waits there has its age. */
    @Test fun aChatThatCannotBeReadAsksOnceAnHour() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ben, me, ana)); reads()
        forgets(ben)
        fails["=accounts/${ben.id.uuidString}/devices"] = isNone
        fails["history"] = isNone
        val _ = says(chat, ana, text("word"), 2)
        reads(); reads()
        assertEquals(1L, count("held_envelope"))
        repeat(2) { reads(); assertEquals(listOf<String>(), asked.filter { !it.startsWith("queue") }) }
        clock += hour; reads()
        assertEquals(1, asked.count { it.endsWith("/devices") })
        clock += 30.days.inWholeMilliseconds; reads()
        assertEquals(0L to listOf(1L to true), count("held_envelope") to unopened())
    }

    /** One that puts this account into more groups than anybody honest: the newest of them does not wait. The others stay, and a later commit of it brings it back whole. */
    @Test fun groupsOfOneAccountHaveALimit() = world {
        put(ana.head); put(ben.head)
        val here = group()
        put(here, here.create(1, ana, me)); reads()
        val _ = here.invite(2, ana, ben)
        nothingReads()
        // One that is here is no group that waits to begin.
        put(here, here.invite(3, ana, friend(5))); reads()
        news.clear()
        val some = List(3) { waits(300 + it, ben) }
        val first = List(FixedChoices.messagesWaitingGroupsPerAccount) { waits(100 + it, ana) }
        // What is said there comes before the invitation that finds no room.
        val last = group(100 + first.size).also { val _ = it.create(1, ana, ben) }
        val invitation = last.invite(2, ana, me)
        val _ = says(last, ana, text("firstword"), 3)
        put(last, invitation)
        val all = first + last
        reads()
        assertEquals(1L to emptyList<Any>(), count("held_envelope") to unopened())
        assertEquals((some + all.dropLast(1) + here).toSet(), waiting())
        assertEquals(listOf<RowNews>(RowNews.Dropped(all.last().id, isComplete = false)), news.toList())
        cuts.clear()
        val chat = all.last()
        put(chat, chat.invite(4, ana, friend(4))); reads()
        assertEquals(setOf(me, ana, ben, people.last()), members(chat))
        assertEquals(listOf<Any?>("firstword"), rows("SELECT body FROM message").map { it.single() })
    }

    /** An account that has used up its share loses what it sends then, with a trace, and takes nothing from anybody else. */
    @Test fun anAccountAtItsLimitTakesNothingFromAnother() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val lists = listOf(ana, ben).map { who -> who.publish(adding = 1).also { who.lists.removeLast() } }
        val _ = says(chat, ben, text("benword"), 2, device = lists[1].list.devices.last().deviceID); reads()
        holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes - 600)
        val _ = says(chat, ana, text("fits"), 3, device = lists[0].list.devices.last().deviceID); reads()
        assertEquals(2L to 1L, held(ana) to held(ben))
        for (n in 0 until 5) { val _ = says(chat, ana, text("lostword"), 4 + n, device = lists[0].list.devices.last().deviceID) }
        reads()
        assertEquals(2L to 1L, held(ana) to held(ben))
        // One line for all of them.
        assertEquals(listOf(listOf("4", "4")), rows("SELECT kind, seq FROM message", 2))
        assertEquals(listOf(5L to true), unopened())
        assertEquals(1L, number("unread_count", chat))
        assertEquals(false, isInAFile("lostword"))
        // Once somebody has deleted that line the next one makes a new one.
        write("DELETE FROM message")
        val _ = says(chat, ana, text("lostword"), 9, device = lists[0].list.devices.last().deviceID); reads()
        assertEquals(listOf(1L to true), unopened())
        // With the list the words that stayed are here, and with the share free again new ones wait.
        for ((who, list) in listOf(ana, ben).zip(lists)) { who.lists += list; put(list) }
        reads()
        assertEquals(listOf("benword", "fits"), rows("SELECT body FROM message WHERE body IS NOT NULL ORDER BY body").map { it.single() })
    }

    /** Thirty days, for each envelope and for each chat, whatever it waits for. Its words are wiped, and it leaves a trace. */
    @Test fun nothingWaitsForEver() {
        for (way in listOf("a list", "commits", "no group")) world {
            put(ana.head); put(ben.head)
            val chat = group()
            if (way != "no group") { put(chat, chat.create(1, ana, me, ben)); reads() } else { val _ = chat.create(1, ana, ben) }
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            if (way == "commits") { val _ = chat.invite(2, ana, friend(4)); cuts["commits"] = { listOf(noCommit) } }
            val device = if (way == "a list") list.list.devices.last().deviceID else ana.newest
            val _ = says(chat, ana, text("oldword"), 3, device = device); reads()
            clock += 10.days.inWholeMilliseconds
            val _ = says(chat, ana, text("youngword"), 4, device = device); reads()
            assertEquals(2L, count("held_envelope"), way)
            clock += 20.days.inWholeMilliseconds + 1; reads()
            assertEquals(1L, count("held_envelope"), way)
            assertEquals(false to true, isInAFile("oldword") to isInAFile("youngword"), way)
            assertEquals(listOf(1L to (way != "no group")), unopened(), way)
            clock += 10.days.inWholeMilliseconds; reads()
            assertEquals(0L to listOf(2L to (way != "no group")), count("held_envelope") to unopened(), way)
            assertEquals(false, isInAFile("youngword"), way)
        }
    }

    /** The same for a group whose signer nobody knows, and nothing of it is kept. */
    @Test fun aGroupIsNotAwaitedForEver() = world {
        val chat = waits(50, ana)
        fails["=accounts/${ana.id.uuidString}/devices"] = isNone
        fails["history"] = isNone
        val _ = says(chat, ana, text("oldword"), 3); reads()
        assertEquals(listOf(1L, 1L, 1L), listOf("held_commit", "held_envelope", waitsFor).map { count(it) })
        clock += 30.days.inWholeMilliseconds + 1; reads()
        assertEquals(listOf(0L, 0L, 0L), listOf("held_commit", "held_envelope", waitsFor).map { count(it) })
        assertEquals(listOf(1L to false) to false, unopened() to isInAFile("oldword"))
        assertEquals(listOf<RowNews>(RowNews.Dropped(chat.id, isComplete = false)), news.toList())
        // A message does not bring it back, and the next commit does.
        fails.clear()
        val _ = says(chat, ana, text("word"), 4); reads()
        assertEquals(0L to emptyList<Any?>(), count("conversation") to rows("SELECT body FROM message"))
        put(chat, chat.invite(5, ana, friend(4))); reads()
        assertEquals(listOf<Any?>("word"), rows("SELECT body FROM message").map { it.single() })
    }

    /** A person may take as long as they like to answer about a key, also when it is that of somebody who signed long before the last commit. */
    @Test fun aChatWaitsAsLongAsAPersonIsAsked() { for (isKnown in listOf(false, true)) world {
        put(ana.head); put(ben.head)
        val other = group(49)
        put(other, other.create(1, ana, me)); reads()
        val cid = friend(4)
        val chat = group()
        // From a device that is known since before her key changed, or from a new one.
        if (isKnown) { val _ = chat.create(1, ana, cid); nothingReads() }
        val before = ana.newest
        checks(ana); put(ana.replaceKey()); reads()
        if (!isKnown) { val _ = chat.create(1, ana, cid) }
        val _ = chat.add(2, ana, CommitOp.Promote, listOf(cid.id), chat.now.map { Member(it.account, MemberRole.Admin) }, if (isKnown) before else ana.newest)
        put(chat, chat.invite(3, cid, me))
        val _ = says(chat, cid, text("word"), 4); reads()
        clock += 40.days.inWholeMilliseconds
        reads(); starts(); reads()
        assertEquals(1L to 1L, count("held_commit") to count("held_envelope"))
        cuts.clear()
        accepts(ana); drain.goOn(this, works.afterAccept(ana.id)); reads()
        assertEquals(setOf(me, ana, cid) to listOf<Any?>("word"), members(chat) to rows("SELECT body FROM message").map { it.single() })
        assertEquals(0L, count(waitsFor))
    } }

    /** The person accepted the key after 40 days, and Plain ended before anything went on. Nothing goes for its age before its chat had a turn. */
    @Test fun whatWasAcceptedIsNotTooOld() { for (isNew in listOf(true, false)) world {
        put(ana.head)
        val all = (0 until FixedChoices.messagesWaitingTries + 5).map { group(100 + it) }
        for (chat in all) put(chat, chat.create(1, ana, me))
        reads()
        checks(ana); put(ana.replaceKey())
        for (chat in all) { val _ = says(chat, ana, text("word"), 2) }
        reads()
        clock += 40.days.inWholeMilliseconds; reads()
        assertEquals(all.size.toLong(), count("held_envelope"))
        accepts(ana)
        // Or the next reading comes before it goes on.
        if (isNew) starts()
        repeat(2) { reads() }
        // Without a start it goes on with the person's answer.
        if (!isNew) { assertEquals(all.size.toLong(), count("held_envelope")); drain.goOn(this, works.afterAccept(ana.id)) }
        assertEquals(0L to all.size.toLong(), count("held_envelope") to count("message WHERE body = 'word'"))
    } }

    /** Reasons of what shows nowhere are kept up to a number for each account, and then counted. */
    @Test fun reasonsHaveALimit() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        db.write { db -> repeat(FixedChoices.messagesFailuresPerAccount - 1) { n ->
            db.execute("INSERT INTO receive_failure (conversation_server_id, sender_account, sender_device, client_id, result, at) VALUES ('c', ?, 'd', ?, 1, 1)", arguments(ana.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte())))
        } }
        val before = count("receive_failure")
        val first = says(chat, ana, """{"t":"text"}""".toByteArray(), 2)
        for (seq in 3..4) { val _ = says(chat, ana, """{"t":"text"}""".toByteArray(), seq) }
        val _ = says(chat, ben, """{"t":"text"}""".toByteArray(), 5)
        reads()
        assertEquals(before!! + 2, count("receive_failure"))
        assertEquals(listOf(2L to false), unopened())
        // The same once more is no other one.
        val _ = says(chat, ana, """{"t":"text"}""".toByteArray(), 6, client = first); reads()
        assertEquals(listOf(2L to false), unopened())
    }

    /** The oldest deletion of a group that never began is forgotten first. One of a chat that is here stays. */
    @Test fun deletionsOfGroupsThatNeverBeganHaveALimit() = world {
        put(ana.head)
        val other = group()
        put(other, other.create(1, ana, me))
        put(me.publish(adding = 1)); reads()
        db.write { db ->
            db.execute("INSERT INTO chat_delete VALUES (?, '00', 0)", arguments(other.id.uuidString))
            repeat(FixedChoices.messagesDeletionsNotHere - 1) { n -> db.execute("INSERT INTO chat_delete VALUES (?, ?, 5)", arguments("chat $n", "%016d".format(n + 1))) }
            // From an app that gives none.
            db.execute("INSERT INTO chat_delete VALUES (?, '', 5)", arguments("without a name"))
        }
        val _ = says(other, me, BodyEncoder.syncDelete(account(70), 9u, ID16(ULong.MAX_VALUE, 1u)), 2, kind = EnvelopeClass.SelfCopy, notify = Notify.None, device = me.newest); reads()
        assertEquals(1L, count("chat_delete WHERE delete_id = ''"))
        assertEquals(FixedChoices.messagesDeletionsNotHere + 1L, count("chat_delete"))
        assertEquals(listOf(1L, 0L, 1L, 1L), listOf(other.id.uuidString, "chat 0", "chat 1", account(70).uuidString).map { name -> db.read { it.long("SELECT count(*) FROM chat_delete WHERE conversation = '$name'") } })
    }

    // What the first review found

    /** The person accepted the key of somebody who signed long before the invitation, and Plain ended before anything went on. That chat's age counts from the answer too, and so does what waits in it. */
    @Test fun aGroupOfAnEarlierSignerIsNotTooOldOnceTheyAreAccepted() { for (isHere in listOf(false, true)) world {
        put(ana.head); put(ben.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val cid = friend(4)
        val chat = group()
        if (isHere) put(chat, chat.create(1, ana, cid, me)) else { val _ = chat.create(1, ana, cid) }
        reads()
        checks(ana); put(ana.replaceKey()); reads()
        val _ = chat.add(2, ana, CommitOp.Promote, listOf(cid.id), chat.now.map { if (it.account == cid.id) Member(cid.id, MemberRole.Admin) else it })
        if (!isHere) put(chat, chat.invite(3, cid, me))
        val _ = says(chat, cid, text("word"), 4); reads()
        clock += 40.days.inWholeMilliseconds; reads()
        assertEquals((if (isHere) 0L else 1L) to 1L, count("held_commit") to count("held_envelope"))
        accepts(ana); starts()
        // The server is not well, and says so of this chat alone.
        fails["${chat.id.uuidString}/commits"] = refusal(403)
        reads()
        assertEquals((if (isHere) 0L else 1L) to 1L, count("held_commit") to count("held_envelope"), "$isHere")
        fails.clear(); clock += hour; reads()
        assertEquals(setOf(me, ana, cid) to listOf<Any?>("word"), members(chat) to rows("SELECT body FROM message").map { it.single() }, "$isHere")
    } }

    /** What a chat needs that cannot be read is asked for once at a time, however many envelopes wait there. A list lets all of them go on. */
    @Test fun aChatThatCannotBeReadAsksOnceForAll() { for (fault in listOf(isNone, refusal(403))) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ben, me, ana)); reads()
        forgets(ben)
        fails["=accounts/${ben.id.uuidString}/devices"] = isNone
        for (n in 0 until 30) { val _ = says(chat, ana, text("word $n"), 2 + n) }
        reads(); reads()
        assertEquals(30L, count("held_envelope"))
        fails["=accounts/${ben.id.uuidString}/devices"] = fault
        clock += hour; reads()
        assertEquals(1, asked.count { "/devices" in it })
        fails.clear()
        put(ben.head); reads()
        assertEquals(30L to 0L, count("message") to count("held_envelope"))
    } }

    /** The chat's commits have come, by a commit or with somebody's message. What waited there is a message at once, from the queue or from the stream, whenever it was tried last. */
    @Test fun aChainThatWentOnLetsTheRestGoOn() {
        for (way in listOf("a commit", "a message", "a commit behind one that waits")) for (isStream in listOf(false, true)) world {
            put(ana.head); put(ben.head)
            val chat = group()
            put(chat, chat.create(1, ana, me, ben)); reads()
            val _ = chat.invite(2, ana, friend(4))
            cuts["commits"] = { listOf(noCommit) }
            if (way == "a commit behind one that waits") put(chat, chat.invite(3, ana, friend(5)))
            val _ = says(chat, ana, text("word"), 4); reads(); reads()
            assertEquals(1L to 0L, count("held_envelope") to count("message"), way)
            cuts.clear()
            if (way == "a message") { val _ = says(chat, ben, text("word"), 5) } else put(chat, chat.invite(5, ana, friend(6)))
            if (isStream) hears() else reads()
            assertEquals(listOf(0L, 0L, if (way == "a message") 2L else 1L), listOf(count("held_commit"), count("held_envelope"), count("message")), "$way, $isStream")
        }
    }

    /** The message at which they are counted opens after all. The next one that does not has a message of its own, and those that were counted beside the first are in its number. */
    @Test fun aNumberStandsBesideAMessageThatDidNotOpen() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val list = ana.publish(adding = 1).also { ana.lists.removeLast() }
        val new = list.list.devices.last().deviceID
        holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes)
        val first = says(chat, ana, text("first"), 2, device = new)
        for (seq in 3..4) { val _ = says(chat, ana, text("lostword"), seq, device = new) }
        reads()
        assertEquals(listOf(3L to true), unopened())
        ana.lists += list; put(list)
        val _ = says(chat, ana, text("first"), 5, client = first, device = new); reads()
        assertEquals(listOf<Any?>("first"), rows("SELECT body FROM message").map { it.single() })
        assertEquals(listOf(2L to false), unopened())
        val later = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID
        for (seq in 6..7) { val _ = says(chat, ana, text("lostword"), seq, device = later) }
        reads()
        assertEquals(listOf(listOf("first", "2"), listOf(null, "6")), rows("SELECT body, seq FROM message ORDER BY seq", 2))
        assertEquals(listOf(4L to true), unopened())
    }

    /** Somebody deletes the message that says it, or the chat, again and again. The reasons that then belong to nothing have the same limit as the others, and what a person has deleted is counted no more. */
    @Test fun reasonsOfWhatWasDeletedHaveTheSameLimit() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val new = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID
        holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes)
        db.write { db -> repeat(FixedChoices.messagesFailuresPerAccount - 1) { n ->
            db.execute("INSERT INTO receive_failure (conversation_server_id, sender_account, sender_device, client_id, result, at) VALUES ('c', ?, 'd', ?, 1, 1)", arguments(ana.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte())))
        } }
        val id = number("id", chat)!!
        for (n in 0 until 4) {
            val one = says(chat, ana, text("lostword"), 2 + n, device = new); reads()
            // A chat that a person deleted does not come back for one that did not open.
            assertEquals(if (n < 3) 1L else 0L, count("message"))
            db.write(Write.WIPING) { StoreLedger(it, id, own, bodies, clock).run { if (n < 2) delete(ana.id, one) else { val _ = deleteConversation(account(77 + n)) } } }
            assertEquals(FixedChoices.messagesFailuresPerAccount.toLong() to (if (n < 3) 0L else 1L), count("receive_failure") to (rows("SELECT coalesce(sum(count), 0) FROM android_unopened").single().single() as String).toLong(), "$n")
        }
    }

    /** The same envelope at a later place is no other loss: its first one waits still, or did not open and has its reason. */
    @Test fun aRepeatIsCountedOnce() {
        world {
            val chat = group()
            val _ = chat.create(1, ana, ben)
            val one = says(chat, ana, text("word"), 2); reads()
            db.write { db -> repeat(FixedChoices.messagesHeldEnvelopesPerConversation - 1) { n ->
                db.execute(
                    "INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (0, 0, ?, ?, 'd', ?, 2, x'00', ?)",
                    arguments(chat.id.uuidString, ben.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte()), clock),
                )
            } }
            val _ = says(chat, ana, text("word"), 3, client = one); reads()
            assertEquals(emptyList<Any>(), unopened())
            val _ = says(chat, ana, text("another"), 4); reads()
            assertEquals(listOf(1L to false), unopened())
        }
        world {
            put(ana.head); put(ben.head)
            val chat = group()
            put(chat, chat.create(1, ana, me, ben)); reads()
            val new = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID
            holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes)
            val one = says(chat, ana, text("word"), 2, device = new)
            val _ = says(chat, ana, text("word"), 3, client = one, device = new); reads()
            assertEquals(listOf(1L to true), unopened())
            assertEquals(3L, number("ingest_seq", chat))
        }
    }

    /** One envelope waited for the answer about Ana's key and is gone. Another that waits there for something else has no more time than any. */
    @Test fun onlyWhatWaitsForAnAnswerHasItsTime() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ben, me, ana)); reads()
        checks(ana); put(ana.replaceKey()); reads()
        val new = ben.publish(adding = 1).also { ben.lists.removeLast() }.list.devices.last().deviceID
        // It stands before what Ana signed.
        val _ = says(chat, ben, text("of a new device"), 2, device = new); reads()
        val _ = chat.add(3, ben, CommitOp.Promote, listOf(ana.id), chat.now.map { if (it.account == ana.id) Member(it.account, MemberRole.Admin) else it })
        val _ = chat.invite(4, ana, friend(4))
        val _ = says(chat, ben, text("behind"), 5); reads()
        assertEquals(listOf(ana.id.uuidString), rows("SELECT account FROM $waitsFor").map { it.single() })
        // A look without an answer says nothing of whom it waits for, and neither does an answer that cannot be read.
        fails["commits"] = refusal(403)
        clock += hour; reads()
        assertEquals(1L, count(waitsFor))
        fails.clear(); cuts["commits"] = { listOf(noCommit) }
        clock += hour; reads()
        assertEquals(2L to 1L, count("held_envelope") to count(waitsFor))
        cuts.clear()
        clock += hour; reads()
        assertEquals(2L to 1L, count("held_envelope") to count(waitsFor))
        write("DELETE FROM held_envelope WHERE seq = 5")
        clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(0L, count("held_envelope"))
    }

    /** A group whose invitation waits is not one that never comes: that it was deleted is known when it begins. */
    @Test fun theDeletionOfAGroupThatWaitsStays() = world {
        put(ana.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        put(me.publish(adding = 1)); reads()
        nothingReads()
        val chat = waits(50, ana); reads()
        db.write { db ->
            db.execute("INSERT INTO chat_delete VALUES (?, '00', 9)", arguments(chat.id.uuidString))
            repeat(FixedChoices.messagesDeletionsNotHere) { n -> db.execute("INSERT INTO chat_delete VALUES (?, ?, 5)", arguments("chat $n", "%016d".format(n + 1))) }
        }
        val _ = says(other, me, BodyEncoder.syncDelete(account(70), 9u, ID16(ULong.MAX_VALUE, 1u)), 2, kind = EnvelopeClass.SelfCopy, notify = Notify.None, device = me.newest); reads()
        assertEquals(1L to 0L, count("chat_delete WHERE conversation = '${chat.id.uuidString}'") to count("chat_delete WHERE conversation = 'chat 0'"))
        cuts.clear()
        clock += hour; reads()
        assertEquals(9L to ChatState.DELETED, number("cleared_seq", chat) to number("state", chat))
    }

    /** Those who are no friends have a room of their own, and so have friends with the account's own phones. In a full one whoever holds the most loses the newest; the other one never loses any. */
    @Test fun groupsHaveTwoRooms() { for (isFriends in listOf(true, false)) world {
        val six = List(6) { friend(10 + it).also { who -> put(who.head) } }
        put(ben.head); reads()
        for (who in six.take(4)) isAFriend(who)
        if (isFriends) isAFriend(ben)
        nothingReads()
        val all = (0 until 100).map { waits(100 + it, six[if (it < 70) it / 20 else 4 + (it - 70) / 20]) }
        reads()
        assertEquals(all.toSet(), waiting())
        for (at in listOf(19, 39, 59, 89)) { val _ = says(all[at], all[at].commits[0].second.commit.actorAccount.let { id -> six.first { it.id == id } }, text("word $at"), 3) }
        reads()
        val new = waits(400, ben); reads()
        val gone = (all.toSet() - waiting()).single()
        // What was said in it is not the group's: it waits on.
        assertEquals(4L to emptyList<Any>(), count("held_envelope") to unopened())
        assertEquals(1, news.count { it == RowNews.Dropped(gone.id, isComplete = false) })
        assertEquals(true, new in waiting())
        val at = all.indexOf(gone)
        assertEquals(true, if (isFriends) at in listOf(19, 39, 59) else at == 89, "$at")
        // One who holds less than the most gets in as long as they would not hold as much.
        val little = if (isFriends) 3 else 5
        val more = List(10) { waits(500 + it, six[little]).also { reads() } }
        val room = (if (isFriends) FixedChoices.messagesWaitingGroupsOfFriends else FixedChoices.messagesWaitingGroupsOfStrangers)
        assertEquals(100 to true, waiting().size to (new in waiting()))
        val rest = if (isFriends) all.drop(70) else all.take(70)
        assertEquals(rest.toSet(), waiting().intersect(rest.toSet()))
        assertEquals(if (isFriends) more.take(7).toSet() else more.take(4).toSet(), waiting().intersect(more.toSet()), "$room")
    } }

    /** Somebody becomes a friend: they count in the other room from then on. Nothing goes for that alone, and the next one that comes there evens it out. */
    @Test fun whoBecomesAFriendChangesTheRoom() = world {
        val six = List(6) { friend(10 + it).also { who -> put(who.head) } }
        put(ben.head); reads()
        for (who in six.take(4)) isAFriend(who)
        isAFriend(ben)
        nothingReads()
        val all = (0 until 100).map { waits(100 + it, six[if (it < 70) it / 20 else 4 + (it - 70) / 20]) }
        reads()
        isAFriend(six[4])
        clock += hour; reads(); starts(); reads()
        assertEquals(all.toSet(), waiting())
        // Whoever would hold the most does not get in, and nobody loses anything for it.
        put(ana.head); reads()
        val new = waits(400, ben); reads()
        assertEquals(listOf(true, 80, 10), waiting().let { now -> listOf(new in now, now.size, all.drop(90).count { it in now }) })
        // There is room among the strangers.
        val strange = List(19) { waits(500 + it, ana) }; reads()
        assertEquals(99, waiting().size)
        assertEquals(strange.toSet(), waiting().intersect(strange.toSet()))
    }

    /** Room for one more would cost several people a group each, and then its own inviter holds as many as they. So it does not get in, and none of the others goes. */
    @Test fun whoDoesNotGetInCostsNobody() = world {
        val four = List(4) { friend(10 + it).also { who -> put(who.head) } }
        reads()
        for (who in four.take(3)) isAFriend(who)
        nothingReads()
        // The third has 18, and the others 20 each.
        val all = (0 until 78).map { waits(100 + it, four[if (it < 40) it / 20 else if (it < 58) 2 else 3]) }
        reads()
        assertEquals(78 to all.toSet(), all.size to waiting())
        // Now friends hold more than there is room for.
        isAFriend(four[3])
        val _ = waits(400, four[2]); reads()
        assertEquals(all.toSet(), waiting())
    }

    /** A process that begins anew counts the groups that wait already when others come. */
    @Test fun aStartIsNoWayAroundTheLimits() = world {
        put(ana.head); reads()
        nothingReads()
        val first = List(FixedChoices.messagesWaitingGroupsPerAccount) { waits(100 + it, ana) }
        reads()
        repeat(2) { starts(); val _ = waits(200 + it, ana); reads(); assertEquals(first.toSet(), waiting()) }
        for (round in 0 until 3) {
            val five = List(5) { friend(10 + 5 * round + it) }
            for (who in five) put(who.head)
            starts(); reads()
            for (who in five.take(3)) isAFriend(who)
            for ((k, who) in five.withIndex()) for (n in 0 until 12) { val _ = waits(300 + 100 * round + 20 * k + n, who) }
            reads(); starts(); reads()
            assertEquals(minOf(36 * (round + 1), FixedChoices.messagesWaitingGroupsOfFriends) + FixedChoices.messagesWaitingGroupsOfStrangers, waiting().size)
        }
    }

    /** Who loses follows from what all would hold. In whatever order they are named, and whoever comes last: only among equals it is the newcomer. */
    @Test fun whoLosesDoesNotDependOnWhoCameLast() {
        fun <T> orders(of: List<T>): List<List<T>> = if (of.isEmpty()) listOf(of) else of.flatMap { one -> orders(of - one).map { listOf(one) + it } }
        fun sets(n: Int): List<Map<String, Long>> = if (n == 0) listOf(emptyMap()) else sets(n - 1).flatMap { some -> listOf(1L, 2L, 3L).map { some + ("abcd"[n - 1].toString() to it) } }
        for (all in (1..4).flatMap(::sets)) for (newcomer in all.keys) {
            val losers = orders(all.toList()).map { StoreWaiting.loser(it.toMap(), newcomer) }.toSet()
            val most = all.filterValues { it == all.values.max() }.keys
            assertEquals(setOf(if (newcomer in most) newcomer else most.max()), losers, "$all, $newcomer")
        }
    }

    /** The same rooms for envelopes. One that comes may need the room of several: it gets in and whoever holds the most loses as many as that, or it does not and nobody loses anything. */
    @Test fun envelopesHaveTwoRooms() { for (way in listOf("a friend", "an own phone", "a stranger")) for (getsIn in listOf(true, false)) world {
        val who = if (way == "an own phone") me else ben
        val isFriends = way != "a stranger"
        put(ana.head); put(ben.head); put(me.publish(adding = 1))
        for (n in 0..20) put(friend(n + 20).head)
        fun other(n: Int) = people.first { it.id == account(n + 20) }
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        if (way == "a friend") isAFriend(ben)
        val new = who.publish(adding = 1).also { who.lists.removeLast() }.list.devices.last().deviceID
        suspend fun sends(seq: Int) {
            val _ = says(chat, who, text("lostword"), seq, kind = if (who === me) EnvelopeClass.SelfCopy else EnvelopeClass.Message, notify = if (who === me) Notify.None else Notify.Normal, device = new)
            reads()
        }
        sends(2)
        val row = FixedChoices.messagesWaitingRowBytes
        val one = db.read { it.long("SELECT bytes FROM android_held_by") }!!
        // Both rooms are full to the last byte. The other one by those who hold all that they may.
        for (n in 0 until if (isFriends) 2 else 6) other(n).let { if (!isFriends) isAFriend(it); holds(it, FixedChoices.messagesWaitingBytesPerAccount - row) }
        val most = if (isFriends) FixedChoices.messagesWaitingBytesOfFriends else FixedChoices.messagesWaitingBytesOfStrangers
        val others = if (isFriends) 5 else 1
        // The big one holds a little more than the newcomer would, or much more, and the others less than both. Its newest ones are small.
        val more = one + if (getsIn) 3000 else 10
        val mine = (most - more + 5000 * others) / (others + 2)
        for (n in 0 until others) other(10 + n).let { if (isFriends) isAFriend(it); holds(it, (if (n == 0) most - more - 2 * mine - (others - 1) * (mine - 5000) else mine - 5000) - row) }
        val big = other(20)
        if (isFriends) isAFriend(big)
        holds(big, mine + more - 6 * row - 5 * 100)
        for (n in 2..6) holds(big, 100, n)
        holds(who, mine - one - row, 9)
        assertEquals(FixedChoices.messagesWaitingBytesOfFriends + FixedChoices.messagesWaitingBytesOfStrangers, db.read { it.long("SELECT sum(bytes) FROM android_held_by") }, way)
        val all = count("held_envelope")!!
        sends(3)
        val gone = (one + row + 100 - 1) / (row + 100)
        assertTrue(gone in 2L..5L, "$gone")
        assertEquals(if (getsIn) listOf(3L, 6 - gone, all + 1 - gone) else listOf(2L, 6L, all), listOf(held(who), held(big), count("held_envelope")), "$way, $getsIn")
        assertEquals(if (getsIn) gone else 1L, unopened().sumOf { it.first })
        assertEquals(0L, db.read { it.long("SELECT count(*) FROM android_held_by b WHERE bytes != (SELECT sum(length(plaintext) + $row) FROM held_envelope WHERE sender_account = b.account)") })
    } }

    /** More is counted than is there. It is counted anew, and the queue goes on. */
    @Test fun aWrongCountIsMadeRight() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        write("INSERT INTO android_held_by VALUES (?, ?)", account(70).uuidString, FixedChoices.messagesWaitingBytesOfStrangers)
        val _ = says(chat, ben, text("word"), 2, device = ben.publish(adding = 1).also { ben.lists.removeLast() }.list.devices.last().deviceID); reads()
        assertEquals(1L to listOf<Any?>(ben.id.uuidString), held(ben) to rows("SELECT account FROM android_held_by").map { it.single() })
    }

    /** The question about the commits begins with the one that needs the fewest, and the first that leads nowhere is the last one: whatever version the others name. */
    @Test fun oneQuestionForAllVersions() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val all = (0 until 10).map { chat.invite(2 + it, ana, friend(4 + it)) }
        cuts["commits"] = { listOf(noCommit) }
        for ((n, at) in all.reversed().withIndex()) { val _ = says(chat, ana, text("word $n"), 20 + n, at = at) }
        reads(); reads()
        clock += hour; reads()
        assertEquals(1 to 10L, asked.count { "/commits" in it } to count("held_envelope"))
    }

    /** One that comes first names a commit behind its own place, and nobody can read that one. It is refused, since all before its place are here, and the one behind it opens. */
    @Test fun whoNeedsLessIsNotKeptBack() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val second = chat.invite(2, ana, friend(4))
        // Written before this commit has its place, which only a wrong app does.
        val third = chat.invite(30, ana, friend(5))
        cuts["commits"] = { listOf(noCommit) }
        val _ = says(chat, ben, text("wrong"), 20, at = third)
        val _ = says(chat, ana, text("word"), 21, at = second); reads()
        assertEquals(2L, count("held_envelope"))
        cuts.clear(); cuts["commits"] = { it.take(1) + noCommitAt(30) }
        clock += hour; reads()
        assertEquals(listOf<Any?>("word") to 0L, rows("SELECT body FROM message ORDER BY seq").map { it.single() } to count("held_envelope"))
        assertEquals(1, asked.count { "/commits" in it })
    }

    /** Who asks first says nothing of the order in which they count: that is the one of the queue, as if nothing had waited. [isMixed]: some name an earlier commit than those before them, and are refused either way. */
    @Test fun whatOpensCountsInTheOrderOfTheQueue() {
        fun ends(isMixed: Boolean, waits: Boolean): List<Any?> {
            var end = listOf<Any?>()
            world {
                put(ana.head); put(ben.head)
                val chat = group()
                put(chat, chat.create(1, ana, me, ben)); reads()
                val first = chat.invite(2, ana, friend(4))
                val second = chat.invite(5, ana, friend(5))
                if (!waits) put(chat, first)
                cuts["commits"] = { listOf(noCommit) }
                val one = says(chat, ana, text("one"), 3, at = first)
                val two = says(chat, ana, text("two"), 4, at = first)
                if (!waits) put(chat, second)
                val low = if (isMixed) first else second
                val _ = says(chat, ana, BodyEncoder.editText(one, "changed"), 6, kind = EnvelopeClass.Control, notify = Notify.None, at = second)
                val _ = says(chat, ana, BodyEncoder.editText(one, "changed again"), 7, kind = EnvelopeClass.Control, notify = Notify.None, at = low)
                val _ = says(chat, ben, BodyEncoder.reaction(one, ana.id, "\uD83D\uDC4D", false), 8, notify = Notify.None, at = second)
                val _ = says(chat, ana, BodyEncoder.unsend(two, 4u), 9, kind = EnvelopeClass.Control, notify = Notify.None, retracts = 4, at = low)
                val _ = says(chat, ben, text("three"), 10, at = second)
                reads()
                assertEquals(if (waits) 7L else 0L, count("held_envelope"))
                cuts.clear(); clock += hour; reads()
                assertEquals(0L, count("held_envelope"))
                end = rows("SELECT id, seq, body, state, edit_count FROM message ORDER BY id", 5) + rows("SELECT count(*), (SELECT count(*) FROM pending_effect), (SELECT unread_count FROM conversation) FROM reaction", 3) +
                    listOf(news.filterIsInstance<RowNews.Landed>().map { it.seq })
            }
            return end
        }
        for (isMixed in listOf(false, true)) {
            val expected = ends(isMixed, waits = false)
            assertEquals(if (isMixed) listOf("changed", "two", "three") else listOf("changed again", null, "three"), expected.take(3).map { (it as List<*>)[2] })
            assertEquals(expected, ends(isMixed, waits = true), "$isMixed")
        }
    }

    /** The network goes while a list lets a chat go on that was tried a moment ago. When it is back the chat has its turn at once. The same for an envelope that waited for its sender's list. */
    @Test fun noNetworkIsNoTry() { for (isEnvelope in listOf(false, true)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val list = ana.publish(adding = 1).also { ana.lists.removeLast() }
        val new = list.list.devices.last().deviceID
        val _ = chat.invite(2, ana, friend(4))
        // The envelope waits for what is behind its place and for who sent it.
        if (isEnvelope) { hidden += 2uL; val _ = says(chat, ana, text("word"), 4, device = new) } else put(chat, chat.invite(3, ana, friend(5), new))
        reads(); reads()
        val table = if (isEnvelope) "held_envelope" else "held_commit"
        assertEquals(1L, count(table))
        hidden.clear()
        ana.lists += list; put(list)
        fails["commits"] = noNetwork
        reads()
        assertEquals(1L, count(table))
        fails.clear(); reads()
        assertEquals(0L, count(table), "$isEnvelope")
    } }

    /** What lets it go on came while Plain was closed for more than thirty days. It is tried before its age counts. */
    @Test fun whatCanGoOnAfterAMonthDoes() { for (isGroup in listOf(true, false)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        if (isGroup) { val _ = chat.create(1, ana, ben) } else { put(chat, chat.create(1, ana, me, ben)); reads(); val _ = chat.invite(2, ana, friend(4)) }
        cuts["commits"] = { it.unread(0) }
        put(chat, if (isGroup) chat.invite(3, ana, me) else chat.invite(3, ana, friend(5)))
        val _ = says(chat, ana, text("word"), 4); reads()
        assertEquals(1L to 1L, count("held_commit") to count("held_envelope"))
        clock += 31.days.inWholeMilliseconds
        cuts.clear(); fails["commits"] = noNetwork; starts(); reads()
        assertEquals(1L to 1L, count("held_commit") to count("held_envelope"))
        fails.clear(); reads()
        assertEquals(listOf(0L, 0L, 1L, 0L), listOf(count("held_commit"), count("held_envelope"), count("message"), count("android_unopened")))
    } }

    /** The commits that are stored cannot be read before an earlier list of whoever signed them is here, and the one that waits begins nothing anew. Their next list lets it go on, whoever signed that one. */
    @Test fun aChatThatCannotBeReadKnowsWhomItWaitsFor() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.add(1, ana, CommitOp.Create, emptyList(), listOf(Member(me.id, MemberRole.Member), Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Admin)))); reads()
        val old = ana.newest
        val _ = ana.publish(adding = 1)
        val _ = ana.publish(removing = setOf(old))
        forgets(ana); put(ana.head)
        fails["history"] = isNone
        reads()
        // In the stream, which is not read to an end for hours.
        put(chat, chat.invite(2, ben, friend(4))); hears()
        assertEquals(1L to 1L, count("held_commit") to count("$waitsFor WHERE account = '${ana.id.uuidString}'"))
        fails.clear(); put(ana.publish(adding = 1)); hears()
        assertEquals(0L to 2L, count("held_commit") to number("membership_version", chat))
    }

    /** The clock was a year ahead when it came. Once that is put right it has its thirty days like any other. */
    @Test fun aClockThatWasAheadKeepsNothing() = world {
        put(ana.head); put(ben.head)
        val year = 365.days.inWholeMilliseconds
        clock += year
        val chat = waits(50, ben); nothingReads()
        val _ = says(chat, ana, text("word"), 3); reads()
        clock -= year; reads()
        clock += 30.days.inWholeMilliseconds; reads()
        assertEquals(1L to 1L, count("held_commit") to count("held_envelope"))
        clock += 1; reads(); clock += hour; reads()
        assertEquals(0L to 0L, count("held_commit") to count("held_envelope"))
    }

    /** A chat that is here is given up with all that waits in it: they are counted in that chat, at one message. */
    @Test fun whatIsGivenUpIsCountedInItsChat() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.invite(2, ana, friend(4))
        cuts["commits"] = { listOf(noCommit) }
        put(chat, chat.invite(3, ana, friend(5)))
        for (seq in 4..6) { val _ = says(chat, ana, text("lostword"), seq) }
        reads()
        clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(listOf(3L to true) to ChatState.UNVERIFIABLE, unopened() to number("state", chat))
        assertEquals(listOf(0L, 0L, 1L), listOf("held_commit", "held_envelope", "message").map { count(it) })
        assertEquals(false, isInAFile("lostword"))
    }

    /** Each chat has a message of its own, also when the server gives the same envelope in two of them, and also when somebody takes back the one at which they were counted. */
    @Test fun aNumberStandsInItsOwnChat() = world {
        put(ana.head); put(ben.head)
        val (one, two) = List(2) { group(50 + it) }
        for (chat in listOf(one, two)) put(chat, chat.create(1, ana, me, ben))
        reads()
        val new = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID
        holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes)
        val same = says(one, ana, text("word"), 2, device = new)
        val _ = says(two, ana, text("word"), 2, client = same, device = new); reads()
        assertEquals(listOf(1L to true, 1L to true), unopened())
        val _ = says(two, ana, text("word"), 3, device = new); reads()
        assertEquals(listOf(1L to true, 2L to true), unopened())
        assertEquals(2L, count("message"))
        assertEquals(listOf(one.id.uuidString, two.id.uuidString).sorted(), rows("SELECT c.server_id FROM android_unopened u JOIN message m ON m.id = u.message_id JOIN conversation c ON c.id = m.conversation_id WHERE u.chat = c.server_id ORDER BY 1").map { it.single() })
        val _ = says(one, ana, BodyEncoder.unsend(same, 2u), 3, kind = EnvelopeClass.Control, notify = Notify.None, retracts = 2)
        val _ = says(one, ana, text("word"), 4, device = new); reads()
        assertEquals(listOf("2 4", "4 3"), rows("SELECT m.seq || ' ' || m.state FROM message m JOIN conversation c ON c.id = m.conversation_id WHERE c.server_id = '${one.id.uuidString}' ORDER BY m.seq").map { "${it.single()}" }, "taken back, and a new one")
    }

    // What the second review found

    /**
     * One attempt, and each of its steps cut off in each way: by the store, before or when all of it is done, by a missing network, by an exception that nobody expects, by the end of the process. After each of them nothing
     * that could open has gone, though it is older than thirty days, and the next reading tries it. A refusal is an answer: the chat has had its turn, and goes on with the next one.
     */
    @Test fun noStepThatFailsIsATry() {
        for (shape in listOf("a group", "a commit", "an envelope", "a list", "an accept", "the stream", "two places", "a damaged one")) for (way in listOf("store", "commit", "network", "throws", "process", "refusal", "unreadable")) for (isTried in listOf(true, false)) {
            // Rows of the stream count only in a process that has read the queue whole.
            if (shape == "the stream" && !isTried) continue
            val isAnswer = way == "refusal" || way == "unreadable"
            var at = 0
            var isOver = false
            while (!isOver) { at += 1; check(at < 80) { "$shape, $way: it does not end" }; world {
                put(ana.head); put(ben.head)
                val chat = group()
                val list = ana.publish(adding = 1).also { ana.lists.removeLast() }
                if (shape == "a group") {
                    val _ = chat.create(1, ana, ben)
                    put(chat, chat.invite(3, ana, me))
                } else {
                    put(chat, chat.create(1, ana, me, ben)); reads()
                    if (shape == "an accept") { checks(ana); put(ana.replaceKey()); reads() }
                    if (shape != "a list" && shape != "an accept") { val _ = chat.invite(if (shape == "two places") 3 else 2, ana, friend(4)) }
                    if (shape == "a commit" || shape == "the stream") put(chat, chat.invite(3, ana, friend(5)))
                }
                // One names a commit that comes after it, and nobody can read what stands before both.
                cuts["commits"] = { listOf(if (shape == "two places") noCommitAt(1) else noCommit) }
                if (shape == "a list") fails["=accounts/${ana.id.uuidString}/devices"] = isNone
                // One names a commit that comes after it, and the other one the same commit behind it.
                if (shape == "two places") { val _ = says(chat, ana, text("early"), 2) }
                val word = says(chat, ana, text("word"), 4, device = if (shape == "a list") list.list.devices.last().deviceID else ana.newest)
                if (shape == "a damaged one") { val _ = says(chat, ana, text("damaged"), 5) }
                reads(); reads()
                val others = if (shape == "two places" || shape == "a damaged one") 1L else 0L
                assertEquals(1L + others to 0L, count("held_envelope") to count("message"), shape)
                if (shape == "a damaged one") write("UPDATE held_envelope SET plaintext = x'00' WHERE seq = 5")
                clock += 28.days.inWholeMilliseconds
                // An attempt that came to its end two days ago says nothing of now.
                if (isTried) reads()
                clock += if (isAnswer) hour else 3.days.inWholeMilliseconds
                fails.clear(); cuts.clear()
                if (shape == "a list") { ana.lists += list; put(list) }
                if (shape == "the stream") put(chat, chat.invite(5, ana, friend(6)))
                if (shape == "an accept") accepts(ana)
                if (!isTried) starts()
                var n = 0
                var hasFailed = false
                fun hit(): Boolean = (++n == at).also { if (it) hasFailed = true }
                when (way) {
                    "network", "refusal", "unreadable" -> {
                        fails["/"] = when (way) { "network" -> noNetwork; "refusal" -> refusal(403); else -> isNoAnswer }
                        cutAt = { !asked.last().startsWith("queue") && hit() }
                    }
                    "commit" -> undoes = { if (hit()) throw DatabaseException(ResultCode.BUSY, "busy") }
                    else -> breaks = { if (hit()) throw when (way) { "store" -> DatabaseException(ResultCode.BUSY, "busy"); "throws" -> IllegalStateException("nobody expects this"); else -> CancellationException("the process ends") } }
                }
                try {
                    if (shape == "the stream") { val _ = drain.take(this, QueueRow.read(StrictJSON.parseWire(sent.last().toByteArray()))) }
                    else if (shape == "an accept" && isTried) drain.goOn(this, works.afterAccept(ana.id).watched())
                    else { val _ = read() }
                } catch (_: CancellationException) {} catch (_: IllegalStateException) {} catch (_: DatabaseException) {}
                fails.clear(); cutAt = null; breaks = {}; undoes = {}
                isOver = !hasFailed
                val step = "$shape, $way, tried before: $isTried, step $at"
                assertEquals(1L, count("message WHERE body = 'word'")!! + count("held_envelope WHERE client_id = x'${word.hex}'")!!, step)
                // What is damaged is the only one that never opens.
                if (shape == "a damaged one") assertEquals(1L, count("held_envelope WHERE seq = 5")!! + count("android_unopened WHERE count = 1")!!, step)
                else assertEquals(0L, count("android_unopened"), step)
                if (shape == "an envelope" || shape == "two places") assertTrue(asked.count { "/commits" in it } <= 1) { "$step: $asked" }
                if (way == "process") starts()
                if (isAnswer) clock += hour
                reads()
                assertEquals(listOf(0L, 0L, 1L), listOf(count("held_commit"), count("held_envelope"), count("message WHERE body = 'word'")), step)
                assertEquals(if (shape == "a damaged one") listOf(1L to false) else emptyList(), unopened(), step)
                assertEquals(0, works.attempts.chats.size, step)
            } }
        }
    }

    /** It was tried two days ago, and now nobody answers. That is no try of now, so its age says nothing yet. */
    @Test fun anEarlierTryIsNoneOfNow() { for (fault in listOf(noNetwork, page(503))) world {
        put(ana.head); put(ben.head); reads()
        val chat = group()
        val _ = chat.create(1, ana, ben)
        nothingReads()
        put(chat, chat.invite(2, ana, me)); val _ = says(chat, ana, text("word"), 3); reads()
        clock += 29.days.inWholeMilliseconds; reads()
        clock += 2.days.inWholeMilliseconds
        fails["conversations"] = fault; reads()
        assertEquals(1L to 1L, count("held_commit") to count("held_envelope"))
        fails.clear(); cuts.clear(); reads()
        assertEquals(listOf(0L, 0L, 1L, 0L), listOf("held_commit", "held_envelope", "message", "android_unopened").map { count(it) })
    } }

    /** The server says fewer commits than it has, of 20 groups. That is an answer: each has had its turn, and the one behind them has its own. The same for what came after the commit that waits. */
    @Test fun aShortAnswerIsATurn() { for (isLater in listOf(false, true)) world {
        put(ana.head); put(ben.head); val cid = friend(4); put(cid.head); val dan = friend(5); put(dan.head); reads()
        nothingReads()
        val all = (0..FixedChoices.messagesWaitingTries).map { waits(100 + it, if (it < 11) ana else cid) }
        reads(); starts()
        cuts.clear()
        for (chat in all.dropLast(1)) if (isLater) { val _ = chat.invite(3, if (chat.commits[0].second.commit.actorAccount == ana.id) ana else cid, dan); cuts["${chat.id.uuidString}/commits"] = { it.dropLast(1) } }
            else cuts["${chat.id.uuidString}/commits"] = { it.take(1) }
        reads(); reads()
        assertEquals(all.dropLast(1).toSet(), waiting())
        reads()
        assertEquals(emptySet<String>(), tried())
        // And their age counts.
        clock += 31.days.inWholeMilliseconds; reads(); reads()
        assertEquals(emptySet<Chat>(), waiting())
    } }

    /** The server says that there are no such commits, or they do not follow. One question is enough for all that need them, and all of them are decided by it. */
    @Test fun aNoIsAnAnswerForAll() {
        val nos = listOf(refusal(404, "not_found"), refusal(403, "forbidden"), refusal(400, "malformed"), null)
        for (fault in nos) world {
            put(ana.head); put(ben.head)
            val chat = group()
            put(chat, chat.create(1, ana, me, ben)); reads()
            val second = chat.invite(2, ana, friend(4))
            cuts["commits"] = { listOf(noCommit) }
            for (n in 0 until 30) { val _ = says(chat, ana, text("word $n"), 3 + n, at = second) }
            reads(); reads()
            assertEquals(30L, count("held_envelope"))
            cuts.clear()
            if (fault != null) fails["commits"] = fault
            // Well made and signed, and by somebody who may not.
            else { chat.commits.removeLast(); val _ = chat.invite(2, ben, friend(5)) }
            clock += hour; reads()
            assertEquals(1 to 0L, asked.count { "/commits" in it } to count("held_envelope"), "${fault?.invoke()}")
            assertEquals(30L, count("receive_failure"))
        }
    }

    /** Two envelopes name one commit, which stands between them. The answer that has it is asked for once, and each is judged by it at its own place, whichever is looked at first. */
    @Test fun aCommitCountsAtThePlaceOfEach() { for (isTurned in listOf(false, true)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val second = chat.invite(20, ana, friend(4))
        cuts["commits"] = { listOf(noCommit) }
        val _ = says(chat, ana, text("first"), 10, at = second)
        val _ = says(chat, ana, text("second"), 21, at = second); reads()
        if (isTurned) write("UPDATE held_envelope SET seq = 31 - seq")
        cuts.clear(); clock += hour; reads()
        assertEquals(listOf<Any?>(if (isTurned) "first" else "second"), rows("SELECT body FROM message").map { it.single() })
        assertEquals(listOf<Any?>(0L, 1L, 1), listOf(count("held_envelope"), count("receive_failure"), asked.count { "/commits" in it }))
    } }

    /** What is stored of one that waits is damaged. It never opens, so it goes at the next look and is counted, and the others of the chat have their turn and their age. */
    @Test fun aDamagedOneKeepsNoOtherBack() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.invite(2, ana, friend(4))
        cuts["commits"] = { listOf(noCommit) }
        for (seq in 3..5) { val _ = says(chat, ana, text("word $seq"), seq) }
        reads()
        write("UPDATE held_envelope SET plaintext = x'00' WHERE seq = 3")
        write("UPDATE held_envelope SET plaintext = zeroblob(40000) WHERE seq = 4")
        clock += hour; reads()
        assertEquals(1L to listOf(2L to false), count("held_envelope") to unopened())
        reads()
        assertEquals(emptySet<String>(), tried())
        clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(0L, count("held_envelope"))
    }

    /** The commits lead on, and the transaction that takes them in fails when all of it is done. The answer is there for all the others, so nobody asks again. */
    @Test fun aTransactionThatIsUndoneAsksNoSecondTime() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.invite(2, ana, friend(4))
        cuts["commits"] = { listOf(noCommit) }
        for (n in 0 until 20) { val _ = says(chat, ana, text("word $n"), 3 + n) }
        reads()
        cuts.clear(); clock += hour
        undoes = { if (it.long("SELECT max(membership_version) FROM conversation") == 2L) throw DatabaseException(ResultCode.BUSY, "busy") }
        reads()
        assertEquals(1 to 20L, asked.count { "/commits" in it } to count("held_envelope"))
        undoes = {}; reads()
        assertEquals(20L to 0L, count("message") to count("held_envelope"))
    }

    /** All is read once, and it waits for the key of somebody who signed first. An answer that lacks their commits does not take that back: the person is still asked. */
    @Test fun whoWasFoundStaysUntilAllIsReadAgain() { for ((isHere, hasCommit) in listOf(false to true, true to false, true to true)) world {
        put(ana.head); put(ben.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val cid = friend(4)
        val chat = group()
        if (isHere) put(chat, chat.create(1, ana, cid, me)) else { val _ = chat.create(1, ana, cid) }
        reads()
        checks(ana); put(ana.replaceKey()); reads()
        val _ = chat.add(2, ana, CommitOp.Promote, listOf(cid.id), chat.now.map { if (it.account == cid.id) Member(cid.id, MemberRole.Admin) else it })
        if (hasCommit) put(chat, chat.invite(3, cid, if (isHere) friend(6) else me))
        val _ = says(chat, cid, text("word"), 4); reads()
        suspend fun signers() = rows("SELECT account FROM $waitsFor").map { it.single() }
        assertTrue(ana.id.uuidString in signers())
        cuts["commits"] = { it.unread(if (isHere) 0 else 1) }
        clock += hour; reads()
        assertTrue(ana.id.uuidString in signers()) { "$isHere $hasCommit" }
        clock += 40.days.inWholeMilliseconds; reads()
        assertEquals((if (hasCommit) 1L else 0L) to 1L, count("held_commit") to count("held_envelope"))
        // All is read again, and nobody is waited for any more.
        cuts.clear(); acceptsAll(ana); reads()
        assertEquals(emptyList<Any?>() to listOf<Any?>("word"), signers() to rows("SELECT body FROM message").map { it.single() })
    } }

    /** Two envelopes of one name from one device wait in two chats. Nobody has checked either, so the one in a group that is not here hides none in a chat that is. */
    @Test fun whatWaitsInOneChatHidesNoneInAnother() { for (hasRoom in listOf(true, false)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        val other = group(60).also { val _ = it.create(1, ana, ben) }
        put(chat, chat.create(1, ana, me, ben)); reads()
        val name = says(other, ana, text("elsewhere"), 2); reads()
        val _ = chat.invite(2, ana, friend(4))
        cuts["commits"] = { listOf(noCommit) }
        if (!hasRoom) holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes - 1L)
        val _ = says(chat, ana, text("word"), 3, client = name); reads()
        // Without room it is one that did not open, and shows.
        assertEquals(if (hasRoom) emptyList() else listOf(1L to true), unopened())
        if (!hasRoom) return@world
        assertEquals(2L, count("held_envelope"))
        cuts.clear(); clock += hour; reads()
        assertEquals(listOf<Any?>("word") to 1L, rows("SELECT body FROM message").map { it.single() } to count("held_envelope"))
    } }

    /** A chat where nothing waits any more is not remembered, however its attempt ended. */
    @Test fun nothingIsRememberedOfWhatIsOver() {
        var at = 0
        var most = 0
        do { at += 1; var hasFailed = false; world {
            put(ana.head); put(ben.head); reads()
            val chat = group(); val _ = chat.create(1, ana, ben); put(chat, chat.invite(2, ana, me))
            var n = 0
            undoes = { if (it.long("SELECT count(*) FROM held_commit") == 0L && ++n == at) { hasFailed = true; throw DatabaseException(ResultCode.BUSY, "busy") } }
            // A row of the stream has no look at the whole queue behind it.
            val _ = drain.take(this, QueueRow.read(StrictJSON.parseWire(sent.last().toByteArray())))
            undoes = {}
            if (!hasFailed) assertEquals(0, works.attempts.chats.size)
            most = maxOf(most, works.attempts.chats.size)
            reads()
            assertEquals(1L to 0, count("conversation") to works.attempts.chats.size, "$at")
        } } while (hasFailed)
        assertTrue(at > 2 && most > 0) { "$at, $most" }
    }

    /** A commit comes that has to wait, from the queue or from the stream. The look that follows has what the server said to its row, and when nobody answers a month later that is no try. */
    @Test fun theFirstCommitThatWaitsIsNoTryOfItsOwn() { for (isStream in listOf(false, true)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.invite(2, ana, friend(4))
        cuts["commits"] = { listOf(noCommit) }
        put(chat, chat.invite(3, ana, friend(5)))
        if (isStream) hears() else reads()
        // One look has asked, and not the row and the look beside it.
        assertEquals(1L, count("held_commit"))
        if (isStream) assertEquals(1, asked.count { it.endsWith("/commits?after=1&limit=100") }, "$asked")
        clock += 31.days.inWholeMilliseconds
        fails["commits"] = noNetwork; reads()
        assertEquals(1L, count("held_commit"))
        fails.clear(); cuts.clear(); reads()
        assertEquals(0L to 3L, count("held_commit") to number("membership_version", chat))
    } }

    /** What waited in a store from before these limits has its thirty days from the update on: nobody had noted for whom it waits. */
    @Test fun whatWaitedBeforeTheUpdateHasANewAge() = world {
        put(ana.head); put(ben.head); reads()
        val chat = waits(50, ana); nothingReads()
        val _ = says(chat, ana, text("word"), 3); reads()
        db.write { db ->
            for (table in listOf("held_commit", "held_envelope")) db.execute("UPDATE $table SET received_at = 1")
            for (name in db.texts("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name IN ('android_held_envelope_in', 'android_held_envelope_out', 'android_receive_failure_unseen')")) db.execute("DROP TRIGGER $name")
            for (table in listOf("android_held_commit_for", "android_held_envelope_for", "android_held_envelope_version", "android_held_by", "android_unopened")) db.execute("DROP TABLE $table")
            for (name in listOf("android_held_envelope_on_chat", "android_held_envelope_on_name", "android_receive_failure_on_unseen")) db.execute("DROP INDEX $name")
            db.execute("DELETE FROM grdb_migrations WHERE identifier = 'android.4.waiting'")
            // More reasons that nobody sees than are kept from now on, the oldest first. Ben has as many as he may.
            for ((who, most) in listOf(ana to FixedChoices.messagesFailuresPerAccount + 7, ben to FixedChoices.messagesFailuresPerAccount)) repeat(most) { n ->
                db.execute("INSERT INTO receive_failure (conversation_server_id, sender_account, sender_device, client_id, result, at) VALUES ('c', ?, 'd', ?, 1, ?)", arguments(who.id.uuidString, "$n".toByteArray(), n + 1L))
            }
        }
        beginsAgain()
        val most = FixedChoices.messagesFailuresPerAccount.toString()
        assertEquals(listOf(listOf(ana.id.uuidString, most, "8"), listOf(ben.id.uuidString, most, "1")), rows("SELECT sender_account, count(*), min(at) FROM receive_failure GROUP BY sender_account ORDER BY 1", 3))
        assertEquals(listOf(7L to false), unopened())
        // What it names is known as of any that comes now.
        assertEquals(listOf(listOf<Any?>("2")), rows("SELECT version FROM android_held_envelope_version"))
        reads()
        clock += 30.days.inWholeMilliseconds; reads()
        assertEquals(1L to 1L, count("held_commit") to count("held_envelope"))
        clock += hour; reads()
        assertEquals(0L to 0L, count("held_commit") to count("held_envelope"))
    }

    /** A group goes for want of room, or does not get in. What others said there stays under the limits of whoever said it, asks nothing, and opens when the group begins after all. */
    @Test fun aGroupThatGoesTakesNobodysWords() { for (way in listOf("evicted", "refused", "too old")) world {
        val three = List(3) { friend(10 + it).also { who -> put(who.head) } }
        put(ana.head); put(ben.head); reads()
        isAFriend(ben)
        nothingReads()
        val chat: Chat
        if (way == "refused") {
            chat = group(400).also { val _ = it.create(1, ana, ben) }
            val invitation = chat.invite(2, ana, me)
            val _ = says(chat, ben, text("word"), 3); reads()
            val _ = List(FixedChoices.messagesWaitingGroupsPerAccount) { waits(100 + it, ana) }; reads()
            put(chat, invitation)
        } else {
            val all = List(FixedChoices.messagesWaitingGroupsPerAccount) { waits(100 + it, ana) }
            chat = all.last()
            if (way == "evicted") for (n in 0 until FixedChoices.messagesWaitingGroupsOfStrangers - all.size) { val _ = waits(200 + n, three[0]) }
            reads()
            if (way == "too old") clock += 20.days.inWholeMilliseconds
            val _ = says(chat, ben, text("word"), 3); reads()
            if (way == "too old") clock += 11.days.inWholeMilliseconds else { val _ = waits(300, three[1]) }
        }
        reads()
        assertEquals(false to 1L, (chat in waiting()) to count("held_envelope"), way)
        assertEquals(emptyList<Any>(), unopened(), way)
        clock += hour; reads()
        assertEquals(false, chat.id.uuidString in tried(), way)
        cuts.clear()
        put(chat, chat.invite(9, ana, three[2])); reads()
        assertEquals(listOf<Any?>("word"), rows("SELECT body FROM message").map { it.single() }, way)
    } }

    /** Its own age ends it, also when nothing is left of the group. */
    @Test fun whatIsLeftOfAGroupHasItsAge() = world {
        put(ana.head); put(ben.head); reads()
        nothingReads()
        val chat = waits(50, ana); reads()
        clock += 20.days.inWholeMilliseconds
        val _ = says(chat, ben, text("oldword"), 3); reads()
        clock += 11.days.inWholeMilliseconds; reads()
        assertEquals(0L to 1L, count("held_commit") to count("held_envelope"))
        clock += 20.days.inWholeMilliseconds; reads()
        assertEquals(0L to listOf(1L to false), count("held_envelope") to unopened())
        assertEquals(false, isInAFile("oldword"))
    }

    /** The numbers of who holds how much are wrong, too high, too low or gone. A process counts them anew before it takes anything in, so nobody loses anything for them. */
    @Test fun wrongCountsAreMadeRightAtAStart() = world {
        put(ana.head); put(ben.head)
        reads()
        holds(ana, 1L shl 20); holds(ben, 3L shl 20)
        for (sql in listOf("UPDATE android_held_by SET bytes = ${FixedChoices.messagesWaitingBytesPerAccount} WHERE account = '${ana.id.uuidString}'", "UPDATE android_held_by SET bytes = 1", "DELETE FROM android_held_by")) {
            write(sql); starts(); reads()
            assertEquals(0L, count("held_envelope e WHERE NOT EXISTS (SELECT 1 FROM android_held_by b WHERE b.account = e.sender_account AND b.bytes = length(e.plaintext) + ${FixedChoices.messagesWaitingRowBytes})"), sql)
            assertEquals(2L, count("android_held_by"), sql)
        }
        write("DELETE FROM android_held_by")
        // Once for each process.
        reads()
        assertEquals(0L, count("android_held_by"))
    }

    /** The first envelope of a process that has to wait finds the right numbers: whoever sends it is counted too high, whoever would lose for it is, or whoever sends it is counted too low. */
    @Test fun nobodyLosesForAWrongCount() { for (isBusy in listOf(false, true)) for (way in listOf("the sender too high", "another too high", "the sender too low")) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val most = FixedChoices.messagesWaitingBytesPerAccount
        val row = FixedChoices.messagesWaitingRowBytes
        when (way) {
            "the sender too high" -> write("INSERT INTO android_held_by VALUES (?, ?)", ana.id.uuidString, most)
            "another too high" -> {
                for (n in 1..2) holds(ben, 500_000, n)
                write("UPDATE android_held_by SET bytes = ?", FixedChoices.messagesWaitingBytesOfStrangers)
            }
            else -> { holds(ana, most - row); write("DELETE FROM android_held_by") }
        }
        starts()
        // The first transaction of the process fails, and the count with it.
        if (isBusy) breaks = { breaks = {}; throw DatabaseException(ResultCode.BUSY, "busy") }
        val _ = says(chat, ana, text("word"), 2, device = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID); reads()
        assertEquals(if (way == "the sender too low") listOf(1L to true) else emptyList(), unopened(), way)
        assertEquals(listOf(1L, if (way == "another too high") 2L else 0L), listOf(held(ana), held(ben)), way)
    } }

    /** One that did not open in one chat says nothing of another: there it is counted too. */
    @Test fun aFailureInOneChatHidesNoneInAnother() = world {
        put(ana.head); put(ben.head)
        val (one, two) = List(2) { group(50 + it) }
        for (chat in listOf(one, two)) put(chat, chat.create(1, ana, me, ben))
        reads()
        val new = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID
        holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes)
        val same = name()
        write("INSERT INTO receive_failure (conversation_server_id, sender_account, sender_device, client_id, result, at) VALUES (?, ?, ?, ?, 1, 1)", one.id.uuidString, ana.id.uuidString, new.uuidString, same.bytes)
        val _ = says(two, ana, text("word"), 2, client = same, device = new); reads()
        assertEquals(listOf(1L to true), unopened())
    }

    // What the third look found

    /** A group waits, with something said there. A row lets it begin, and then nobody answers what the words need: it is asked again with the next reading. */
    @Test fun whatARowLetBeginIsTriedAgain() = world {
        put(ana.head); put(ben.head); reads()
        val list = ana.publish(adding = 1).also { ana.lists.removeLast() }
        nothingReads()
        val chat = waits(50, ana)
        val _ = says(chat, ana, text("word"), 3, device = list.list.devices.last().deviceID); reads(); reads()
        clock += 60_000
        cuts.clear()
        fails["=accounts/${ana.id.uuidString}/devices"] = noNetwork
        put(chat, chat.invite(4, ana, friend(4))); reads()
        assertEquals(listOf(1L, 0L, 1L), listOf("conversation", "held_commit", "held_envelope").map { count(it) })
        fails.clear(); ana.lists += list
        clock += 60_000; reads()
        assertEquals(1L to 0L, count("message") to count("held_envelope"))
    }

    /** The next commit is signed by somebody whose lists have a gap that cannot be filled. All that waits in the chat needs it, and one sequence of questions is enough. */
    @Test fun aSignerWhoseListsCannotBeReadIsAskedForOnce() { for (fault in listOf(isNoAnswer, refusal(403))) world {
        val cid = friend(4)
        put(ana.head); put(ben.head); put(cid.head)
        val chat = group()
        put(chat, chat.create(1, cid, me, ana)); reads()
        cuts["commits"] = { listOf(noCommit) }
        repeat(2) { val _ = cid.publish(adding = 1) }
        val _ = chat.invite(2, cid, ben)
        for (n in 0 until 100) { val _ = says(chat, ana, text("word $n"), 3 + n) }
        reads(); reads()
        assertEquals(100L, count("held_envelope"))
        cuts.clear()
        fails["history"] = fault
        clock += hour; reads()
        assertEquals(listOf(1, 1, 1), listOf("/commits", "/devices", "/history").map { word -> asked.count { it.substringBefore('?').endsWith(word) } }, "$asked")
        assertEquals(100L, count("held_envelope"))
        fails.clear()
        clock += hour; reads()
        assertEquals(100L to 0L, count("message") to count("held_envelope"))
    } }

    /** Two envelopes of one account, from devices that no list here names. The server's list has the first: that is an answer about the second too, if it is on the disk. */
    @Test fun anAnswerCountsForAllOfItsAccount() { for (isKept in listOf(true, false)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val second = ana.publish(adding = 1).list.devices.last().deviceID
        val third = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID
        // The first signer is known, the commit before is not.
        val old = ben.newest
        val _ = chat.add(2, ana, CommitOp.Promote, listOf(ben.id), chat.now.map { if (it.account == ben.id) Member(ben.id, MemberRole.Admin) else it }, device = ana.lists[0].list.devices.last().deviceID)
        cuts["commits"] = { listOf(noCommit) }
        put(chat, chat.invite(3, ben, friend(5), device = old))
        val _ = says(chat, ana, text("word"), 4, device = second)
        val _ = says(chat, ana, text("later"), 5, device = third); reads(); reads()
        assertEquals(2L, count("held_envelope WHERE reason = 2"))
        cuts.clear()
        if (!isKept) {
            // What the answer says cannot be stored now, and that shows only at the end of its transaction.
            val devices = count("contact_device")!!
            undoes = { if (it.long("SELECT count(*) FROM contact_device")!! > devices) throw DatabaseException(ResultCode.BUSY, "busy") }
        }
        clock += hour; reads()
        assertEquals(1, asked.count { it.endsWith("/devices") }, "$asked")
        assertEquals(if (isKept) listOf(1L, 1L, 0L) else listOf(0L, 0L, 2L), listOf(count("message"), count("held_envelope WHERE reason = 0"), count("held_envelope WHERE reason = 2")), "$isKept")
        undoes = {}
        reads()
        assertEquals(if (isKept) 0 else 1, asked.count { it.endsWith("/devices") }, "$asked")
        assertEquals(1L to 1L, count("message") to count("held_envelope WHERE reason = 0"))
    } }

    /** It has no message in a chat that was deleted, so it is counted among those that show nowhere, and once. */
    @Test fun whatIsLostInADeletedChatIsCounted() { for (isFull in listOf(false, true)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        if (isFull) db.write { db -> repeat(FixedChoices.messagesFailuresPerAccount) { n ->
            db.execute("INSERT INTO receive_failure (conversation_server_id, sender_account, sender_device, client_id, result, at) VALUES ('c', ?, 'd', ?, 1, 1)", arguments(ana.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte())))
        } }
        val new = ana.publish(adding = 1).also { ana.lists.removeLast() }.list.devices.last().deviceID
        holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes)
        val id = number("id", chat)!!
        db.write(Write.WIPING) { val _ = StoreLedger(it, id, own, bodies, clock).deleteConversation(account(77)) }
        val one = says(chat, ana, text("lostword"), 10, device = new); reads()
        assertEquals(listOf(1L to false) to 0L, unopened() to count("message"))
        if (!isFull) { val _ = says(chat, ana, text("lostword"), 11, client = one, device = new); reads() }
        assertEquals(listOf(1L to false), unopened())
        val _ = says(chat, ana, text("lostword"), 12, device = new); reads()
        assertEquals(listOf(2L to false), unopened())
    } }

    /** A chat was deleted, and what is stored of its commits is broken. Something is said there and waits, and then a commit takes this account out: no chat comes of it, and nothing opens there any more. */
    @Test fun whatWaitsInADeletedChatThatEndsIsCounted() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ben, me, ana)); reads()
        val id = number("id", chat)!!
        db.write(Write.WIPING) { val _ = StoreLedger(it, id, own, bodies, clock).deleteConversation(account(77)) }
        write("UPDATE membership_change SET change = x'00' WHERE version = 1")
        for (seq in 3..4) { val _ = says(chat, ana, text("lostword"), seq) }
        reads()
        assertEquals(ChatState.DELETED to 2L, number("state", chat) to count("held_envelope"))
        put(chat, chat.remove(5, ben, me)); reads(); readsLater()
        assertEquals(listOf(0L, 0L, 0L), listOf("held_commit", "held_envelope", "message").map { count(it) })
        assertEquals(listOf(2L to false), unopened())
        assertEquals(false, isInAFile("lostword"))
    }

    // One question for each look, and a dependency for each row

    /** For whom the rows that wait do so, by their places. */
    private suspend fun World.words(): List<Any?> = rows("SELECT body FROM message WHERE body IS NOT NULL ORDER BY seq").map { it.single() }
    private suspend fun World.allThatWait() = rows("SELECT id FROM held_commit UNION ALL SELECT id FROM held_envelope").size.toLong()
    private suspend fun World.dependencies() = rows("SELECT h.seq, f.account FROM held_envelope h JOIN android_held_envelope_for f ON f.held_id = h.id ORDER BY 1, 2", 2)
        .map { (seq, account) -> (seq as String).toInt() to people.first { it.id.uuidString == account } }

    /** One names a commit that comes after it. That one is lost, and the next, which stands where it should, is a message, a month later too. */
    @Test fun aWrongPlaceKeepsNoOtherBack() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val second = chat.invite(20, ana, friend(4))
        val third = chat.invite(22, ana, friend(5))
        cuts["commits"] = { listOf(noCommit) }
        val _ = says(chat, ana, text("early"), 10, at = second)
        val _ = says(chat, ana, text("word"), 25, at = third); reads()
        assertEquals(2L, count("held_envelope"))
        cuts.clear(); clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(listOf<Any?>("word") to 0L, rows("SELECT body FROM message WHERE body IS NOT NULL").map { it.single() } to count("held_envelope"))
        assertEquals(1, asked.count { "/commits" in it })
    }

    /** This account was taken out and put in again, and all that waits was said after it. The server is asked once how it stands there now, whatever it answers. */
    @Test fun aWayBackIsAskedForOnce() { for (fault in listOf(refusal(403), isNoAnswer)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.remove(2, ana, me)
        val _ = chat.invite(3, ana, me)
        cuts["commits"] = { listOf(noCommit) }
        for (n in 0 until 20) { val _ = says(chat, ana, text("word $n"), 4 + n) }
        reads()
        cuts.clear(); fails["=conversations/${chat.id.uuidString}"] = fault
        clock += hour; reads()
        assertEquals(listOf(1, 1), listOf("/commits", chat.id.uuidString).map { word -> asked.count { it.substringBefore('?').endsWith(word) } }, "$asked")
        assertEquals(20L, count("held_envelope"))
        fails.clear(); clock += hour; reads()
        assertEquals(20L to 0L, count("message") to count("held_envelope"))
    } }

    /** The same, and the server names an earlier commit than the last one it has. What was said after the last one opens in the same look, a month later too. */
    @Test fun aWayBackKeepsNoOtherBack() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.remove(2, ana, me)
        val third = chat.invite(3, ana, me)
        val _ = chat.invite(20, ana, friend(4))
        val fifth = chat.invite(22, ana, friend(5))
        cuts["commits"] = { listOf(noCommit) }
        val _ = says(chat, ana, text("one"), 10, at = third)
        val _ = says(chat, ana, text("two"), 30, at = fifth); reads()
        cuts.clear(); turns["=conversations/${chat.id.uuidString}"] = { it.replace("\"membership_version\":5", "\"membership_version\":4") }
        clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(listOf<Any?>("one", "two") to 0L, rows("SELECT body FROM message ORDER BY seq").map { it.single() } to count("held_envelope"))
        assertEquals(1, asked.count { "/commits" in it })
    }

    /** An envelope waits for Ana's key and a device of Ben's, and then a commit waits that Ben has signed with it. That says nothing of the envelope. */
    @Test fun oneRowTakesNothingFromAnother() = world {
        val cid = friend(4)
        put(ana.head); put(ben.head); put(cid.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val chat = group(ben, cid, ana); reads()
        checks(ana); put(ana.replaceKey()); reads()
        val new = ben.publish(adding = 1).also { ben.lists.removeLast() }.list.devices.last().deviceID
        val _ = chat.invite(11, ben, friend(5), device = new)
        val _ = chat.invite(12, ana, friend(6))
        val _ = says(chat, cid, text("word"), 13); reads()
        val before = dependencies()
        assertEquals(setOf(13 to ana, 13 to ben), before.toSet())
        put(chat, chat.invite(14, ben, friend(7), device = new)); reads()
        assertEquals(1L, count("held_commit"))
        assertEquals(before, dependencies())
    }

    /** What waits for Ana's key is deleted. Two others need commits that can be read and are not hers, so nobody is asked for them, and they have their age. */
    @Test fun aDependencyGoesWithItsRow() = world {
        val cid = friend(4)
        put(ana.head); put(ben.head); put(cid.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val chat = group(ben, cid, ana); reads()
        checks(ana); put(ana.replaceKey()); reads()
        val new = ben.publish(adding = 1).also { ben.lists.removeLast() }.list.devices.last().deviceID
        val second = chat.invite(2, ben, friend(5), device = new)
        val third = chat.invite(4, ben, friend(6))
        val fourth = chat.invite(6, ana, friend(7))
        val _ = says(chat, cid, text("one"), 3, at = second)
        val _ = says(chat, cid, text("two"), 5, at = third)
        val _ = says(chat, cid, text("hers"), 7, at = fourth); reads()
        assertEquals(3L, count("held_envelope"))
        write("DELETE FROM held_envelope WHERE seq = 7")
        clock += hour; reads()
        assertEquals(2L, count("held_envelope"))
        clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(0L, count("held_envelope"))
    }

    /** Groups come over the stream, and each takes the room of an earlier one. Only those that wait still are remembered. */
    @Test fun whoLostItsRoomIsNotRemembered() = world {
        put(ana.head); put(ben.head); reads()
        nothingReads()
        for (n in 0 until FixedChoices.messagesWaitingGroupsOfStrangers + 6) {
            val by = if (n % 10 == 0) friend(300 + n).also { put(it.head); hears() } else people.last()
            val _ = waits(100 + n, by); hears()
        }
        assertEquals(FixedChoices.messagesWaitingGroupsOfStrangers to waiting().size, waiting().size to works.attempts.chats.size)
    }

    /** The server refuses the commits of this chat. It is asked once, whatever version the next one names, and whichever of them have gone. */
    @Test fun aRefusalCountsForEachVersion() { for (refused in listOf(isNone, refusal(403, "forbidden"), refusal(400, "malformed"))) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val all = (0 until 3).map { chat.invite(2 + it, ana, friend(4 + it)) }
        cuts["commits"] = { listOf(noCommit) }
        for ((n, at) in all.reversed().withIndex()) { val _ = says(chat, ana, text("word $n"), 20 + n, at = at) }
        reads()
        assertEquals(3L, count("held_envelope"))
        fails["commits"] = refused
        clock += hour; reads()
        assertEquals(1 to 0L, asked.count { "/commits" in it } to count("held_envelope"))
    } }

    /** A commit waits for others, and the answer about them breaks off behind one that Ana signed with her new key. A person is asked about that key, so the commit has their time, and goes on with their word. */
    @Test fun aGapThatBreaksOffSaysWhomItWaitsFor() = world {
        put(ana.head); put(ben.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val chat = group(ben, ana); reads()
        checks(ana); put(ana.replaceKey()); reads()
        val _ = chat.invite(2, ana, friend(4))
        val _ = chat.invite(3, ben, friend(5))
        cuts["commits"] = { it.take(1) + noCommitAt(3) }
        put(chat, chat.invite(4, ben, friend(6))); reads()
        assertEquals(listOf<Any?>(ana.id.uuidString), rows("SELECT account FROM android_held_commit_for").map { it.single() })
        clock += 40.days.inWholeMilliseconds; reads()
        assertEquals(1L to ChatState.ACTIVE, count("held_commit") to number("state", chat))
        cuts.clear(); acceptsAll(ana)
        assertEquals(0L to 4L, count("held_commit") to number("membership_version", chat))
    }

    /** An envelope waits for Ana's key. Then what is stored of the chat cannot be read any more, since nobody says the list of whoever made it. Nothing was judged by that, so it waits for Ana still. */
    @Test fun aChatThatDoesNotReadTakesNobodyAway() = world {
        val cid = friend(4)
        put(ana.head); put(ben.head); put(cid.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val chat = group(cid, ben, ana); reads()
        checks(ana); put(ana.replaceKey()); reads()
        val _ = chat.invite(2, ana, friend(5))
        val _ = says(chat, ben, text("word"), 4); reads()
        assertEquals(setOf(4 to ana), dependencies().toSet())
        forgets(cid); fails["accounts/${cid.id.uuidString}"] = isNone
        clock += hour; reads()
        assertEquals(true, 4 to ana in dependencies())
        clock += 40.days.inWholeMilliseconds; reads()
        assertEquals(1L, count("held_envelope"))
    }

    /** Ben was taken out at 30. What he says after it names the commit before that, and nothing of it counts, in whatever order it is looked at with somebody's words who names the newest one. */
    @Test fun whoIsOutSaysNothingMore() { for (isTurned in listOf(false, true)) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val mine = says(chat, ben, text("mine"), 5)
        val hers = says(chat, ana, text("hers"), 6); reads()
        val second = chat.invite(20, ana, friend(4))
        val third = chat.remove(30, ana, ben)
        cuts["commits"] = { listOf(noCommit) }
        val all = listOf<suspend (Int) -> Unit>(
            { seq -> val _ = says(chat, ben, BodyEncoder.editText(mine, "changed"), seq, kind = EnvelopeClass.Control, notify = Notify.None, at = second) },
            { seq -> val _ = says(chat, ben, BodyEncoder.reaction(hers, ana.id, "\uD83D\uDC4D", false), seq, notify = Notify.None, at = second) },
            { seq -> val _ = says(chat, ben, BodyEncoder.unsend(mine, 5u), seq, kind = EnvelopeClass.Control, notify = Notify.None, retracts = 5, at = second) },
            { seq -> val _ = says(chat, ben, text("more"), seq, at = second) },
            { seq -> val _ = says(chat, ana, text("without him"), seq, at = third) },
        )
        // The places say which came first, the numbers in the store who is looked at first.
        val order = if (isTurned) all.reversed() else all
        // A lower place behind a higher one is refused at once, so they get their places afterwards.
        for ((n, one) in order.withIndex()) one(50 + n)
        reads()
        for ((n, one) in order.withIndex()) write("UPDATE held_envelope SET seq = ? WHERE seq = ?", 35L + all.indexOf(one), 50L + n)
        assertEquals(5L, count("held_envelope"))
        cuts.clear(); clock += hour; reads()
        assertEquals(listOf<Any?>("mine", "hers", "without him"), rows("SELECT body FROM message ORDER BY seq").map { it.single() })
        assertEquals(listOf(0L, 0L, 0L), listOf(count("reaction"), count("pending_effect"), count("held_envelope")))
    } }

    /** What is stored of the chat cannot be read at the first look, and in the next one it can. What the envelopes name counts against the chain as it is then: Ben's opens, and Dan's, who is out by then, does not. */
    @Test fun aChainThatReadsAgainLacksWhatIsNamed() { for (isTurned in listOf(false, true)) world {
        val cid = friend(4); val dan = friend(5)
        for (one in listOf(ana, ben, cid, dan)) put(one.head)
        val chat = group()
        put(chat, chat.create(1, cid, me, ana, dan)); reads()
        val first = chat.commits.first().second
        val second = chat.add(20, cid, CommitOp.Add, listOf(ben.id), (chat.now + Member(ben.id, MemberRole.Member)).sortedBy { it.account })
        val third = chat.remove(22, cid, dan)
        forgets(cid); fails["accounts/${cid.id.uuidString}"] = isNone
        val all = listOf<suspend (Int) -> Unit>({ val _ = says(chat, dan, text("out"), it, at = first) }, { val _ = says(chat, ben, text("in"), it, at = third) })
        for ((n, one) in (if (isTurned) all.reversed() else all).withIndex()) one(25 + n)
        val _ = second
        reads()
        assertEquals(2L, count("held_envelope"))
        fails.clear(); clock += hour; reads()
        assertEquals(listOf<Any?>("in") to 0L, words() to count("held_envelope"))
    } }

    /** One from a phone that nobody knows was judged by all commits that there are, whatever version it names. Nothing that comes later asks for these again. */
    @Test fun whatWaitsForAPhoneNamesNoCommits() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = says(chat, ana, text("far"), 5, device = ana.new().id, version = 9u); reads()
        assertEquals(1L, count("held_envelope"))
        fails["commits"] = noNetwork
        val _ = says(chat, ben, text("word"), 6); reads()
        assertEquals(listOf<Any?>("word") to 1L, words() to count("held_envelope"))
    }

    /** Ana's envelope waits and names the commit that takes Ben out. What Ben says behind it, by the commit that is here, is judged by hers as it comes from the queue. */
    @Test fun aRowIsJudgedByWhatAnotherOneNames() { for (kind in listOf("message", "edit", "reaction", "unsend")) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val mine = says(chat, ben, text("mine"), 5)
        val hers = says(chat, ana, text("hers"), 6); reads()
        val first = chat.commits.first().second
        val out = chat.remove(20, ana, ben)
        cuts["commits"] = { listOf(noCommitAt(20)) }
        val _ = says(chat, ana, text("without him"), 25, at = out); reads()
        assertEquals(1L, count("held_envelope"), kind)
        cuts.clear()
        val _ = when (kind) {
            "message" -> says(chat, ben, text("more"), 26, at = first)
            "edit" -> says(chat, ben, BodyEncoder.editText(mine, "changed"), 26, kind = EnvelopeClass.Control, notify = Notify.None, at = first)
            "reaction" -> says(chat, ben, BodyEncoder.reaction(hers, ana.id, "\uD83D\uDC4D", false), 26, notify = Notify.None, at = first)
            else -> says(chat, ben, BodyEncoder.unsend(mine, 5u), 26, kind = EnvelopeClass.Control, notify = Notify.None, retracts = 5, at = first)
        }
        reads()
        assertEquals(listOf<Any?>("mine", "hers", "without him"), rows("SELECT body FROM message WHERE body IS NOT NULL ORDER BY seq").map { it.single() }, kind)
        assertEquals(listOf(0L, 0L, 0L), listOf(count("reaction"), count("pending_effect"), count("held_envelope")), kind)
    } }

    /** The server's commits follow each other, in their versions and their places. A page in which they do not is none, and nothing is made of it. The next one counts. */
    @Test fun aPageOutOfOrderIsNoPage() { for (way in listOf("two change places", "one is left out", "the first is left out", "one is there twice", "a place falls", "two at one place", "one that cannot be read stands too low")) world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        val _ = chat.invite(20, ana, friend(4))
        val _ = chat.remove(30, ana, ben)
        val last = chat.invite(40, ana, friend(6))
        cuts["commits"] = { listOf(noCommitAt(20)) }
        val _ = says(chat, ben, text("out"), 35, at = chat.commits[1].second)
        val _ = says(chat, ana, text("in"), 45, at = last); reads()
        assertEquals(2L, count("held_envelope"), way)
        cuts["commits"] = { all -> when (way) {
            "two change places" -> listOf(all[0], all[2], all[1])
            "one is left out" -> listOf(all[0], all[2])
            "the first is left out" -> all.drop(1)
            "one is there twice" -> listOf(all[0], all[0], all[1], all[2])
            "a place falls" -> listOf(all[0], all[1], all[2].replace("\"seq\":40", "\"seq\":29"))
            "two at one place" -> listOf(all[0], all[1], all[2].replace("\"seq\":40", "\"seq\":30"))
            else -> listOf(all[0], noCommitAt(40), noCommitAt(30))
        } }
        clock += hour; reads()
        assertEquals(Triple(emptyList<Any?>(), 2L, 1L), Triple(words(), count("held_envelope"), number("membership_version", chat)), way)
        cuts.clear(); clock += hour; reads()
        assertEquals(listOf<Any?>("in") to 0L, words() to count("held_envelope"), way)
    } }

    /** The server says that it has a commit and does not send it. What needs it waits, each for its chat, and the rows of the others go on. */
    @Test fun aShortAnswerKeepsNoOtherChatBack() { for (way in listOf("an envelope", "a commit", "a new chat", "back in")) world {
        put(ana.head); put(ben.head)
        val chat = group(); val other = group(41)
        put(other, other.create(1, ana, me, ben))
        val first = chat.create(1, ana, me, ben)
        if (way != "a new chat") put(chat, first)
        if (way == "back in") put(chat, chat.remove(2, ana, me))
        reads()
        val _ = chat.invite(20, ana, friend(4))
        val last = if (way == "back in") chat.add(30, ana, CommitOp.Add, listOf(me.id), (chat.now + Member(me.id, MemberRole.Member)).sortedBy { it.account }) else chat.invite(30, ana, friend(5))
        cuts["${chat.id.uuidString}/commits"] = { it.take(if (way == "a new chat") 1 else 0) }
        if (way == "an envelope") { val _ = says(chat, ana, text("here"), 40, at = last) } else put(chat, last)
        val _ = says(other, ana, text("there"), 3); reads()
        assertEquals(listOf<Any?>("there") to 1L, words() to allThatWait(), way)
        cuts.clear(); clock += hour; reads()
        assertEquals(0L to 3L + (if (way == "back in") 1 else 0), allThatWait() to number("membership_version", chat), way)
        assertEquals(if (way == "an envelope") listOf<Any?>("there", "here") else listOf<Any?>("there"), rows("SELECT body FROM message WHERE body IS NOT NULL ORDER BY id").map { it.single() }, way)
    } }

    /** Three commits are missing, one signed with Ana's new key, one by a phone of Ben's that nobody here knows. The server refuses Ben's list. That Ana is asked about is known without it, so what waits stays with her question. */
    @Test fun aRefusedListForgetsNobodyElse() { for (way in listOf("an envelope", "a commit", "a new chat")) for (list in listOf("devices", "history")) world {
        val cid = friend(4)
        put(ana.head); put(ben.head); put(cid.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val chat = group(ben, ana, cid)
        reads()
        checks(ana); put(ana.replaceKey()); reads()
        val _ = chat.invite(20, ana, friend(5))
        val new = ben.publish(adding = 1).list.devices.last().deviceID
        val _ = chat.invite(30, ben, friend(6), new)
        val last = chat.invite(40, cid, friend(7))
        cuts["commits"] = { listOf(noCommitAt(20)) }
        when (way) {
            "an envelope" -> { val _ = says(chat, cid, text("word"), 45) }
            "a commit" -> put(chat, last)
            else -> { write("UPDATE membership_change SET change = x'00' WHERE version = 1 AND conversation_id = (SELECT id FROM conversation WHERE server_id = ?)", chat.id.uuidString); put(chat, last) }
        }
        reads()
        cuts.clear()
        fails["${ben.id.uuidString}/devices" + if (list == "history") "/history" else ""] = refusal(403, "forbidden")
        clock += 31.days.inWholeMilliseconds; reads()
        assertEquals(1L, allThatWait(), "$way, $list")
        // Too old for its age and not yet for what may open at all.
        clock += 3.days.inWholeMilliseconds; reads()
        assertEquals(1L, allThatWait(), "$way, $list")
    } }

    /** Ana says something with a new phone before anybody names it. The next one is of another new phone, behind a commit that waits, and brings the list with both: the first one opens with it. */
    @Test fun aListThatIsAskedForCountsForAllOfItsAccount() = world {
        put(ana.head); put(ben.head)
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); reads()
        cuts["commits"] = { listOf(noCommit) }
        val _ = chat.invite(3, ana, friend(4))
        val third = chat.invite(4, ana, friend(5))
        val first = ana.publish(adding = 1).list.devices.last().deviceID
        val second = ana.publish(adding = 1).list.devices.last().deviceID
        val lists = List(2) { ana.lists.removeLast() }.reversed()
        val _ = says(chat, ana, text("first"), 2, device = first, at = chat.commits.first().second); reads()
        assertEquals(1L, count("held_envelope WHERE reason = 0"))
        put(chat, third); reads()
        ana.lists += lists
        val _ = says(chat, ana, text("second"), 5, device = second); reads()
        assertEquals(1L to 1L, count("held_envelope WHERE reason = 0") to count("held_envelope WHERE reason = 2"))
        cuts.clear(); clock += hour; reads()
        assertEquals(listOf<Any?>("first", "second"), rows("SELECT body FROM message ORDER BY seq").map { it.single() })
        assertEquals(1, asked.count { it.endsWith("/devices") }, "$asked")
    }

    /** What is stored of a chat cannot be read, since nobody says Ana's old lists, and the server knows no such chat. The commit that takes this account out waits for a person's word about her key. */
    @Test fun aWayOutWaitsForWhoeverMadeTheChat() = world {
        put(ana.head); put(ben.head)
        val other = group(49)
        put(other, other.create(1, ana, me))
        val chat = group()
        put(chat, chat.create(1, ana, me, ben)); put(chat, chat.add(2, ana, CommitOp.Promote, listOf(ben.id), chat.now.map { if (it.account == ben.id) Member(ben.id, MemberRole.Admin) else it }))
        put(chat, chat.remove(3, ben, ana)); reads()
        checks(ana); put(ana.replaceKey()); reads()
        forgets(ana); write("UPDATE contact SET key_state = ${KeyState.Changed.ordinal} WHERE account_id = ?", ana.id.uuidString)
        fails["accounts/${ana.id.uuidString}"] = isNone
        fails["conversations/${chat.id.uuidString}"] = isNone
        put(chat, chat.remove(4, ben, me)); reads()
        assertEquals(1L, count("held_commit"))
        assertEquals(listOf<Any?>(ana.id.uuidString), rows("SELECT account FROM android_held_commit_for").map { it.single() })
        clock += 40.days.inWholeMilliseconds; reads()
        assertEquals(1L, count("held_commit"))
    }

    /** A stranger fills what may wait behind the commits of a chat. A friend's words take the place of the stranger's newest ones, and another stranger's do too as long as they are fewer. */
    @Test fun aStrangerKeepsNoFriendOutOfAChat() = world {
        val stranger = friend(4); val other = friend(5)
        for (one in listOf(ana, stranger, other)) put(one.head)
        reads(); isAFriend(ana)
        val chat = group()
        val _ = chat.create(1, ben, ana)
        db.write { db -> repeat(FixedChoices.messagesHeldEnvelopesPerConversation) { n ->
            db.execute(
                "INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (0, 0, ?, ?, 'd', ?, 2, x'00', ?)",
                arguments(chat.id.uuidString, stranger.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte()), clock),
            )
        } }
        val last = FixedChoices.messagesHeldEnvelopesPerConversation.toLong()
        val _ = says(chat, ana, text("word"), 2); reads()
        assertEquals(listOf(last - 1, 1L, last - 1), listOf(held(stranger), held(ana), rows("SELECT max(id) FROM held_envelope WHERE sender_account = '${stranger.id.uuidString}'").single().single().let { (it as String).toLong() }))
        val _ = says(chat, other, text("word"), 3); reads()
        assertEquals(listOf(last - 2, 1L, 1L), listOf(held(stranger), held(ana), held(other)))
        val _ = says(chat, stranger, text("word"), 4); reads()
        assertEquals(listOf(last - 2, 1L, 1L), listOf(held(stranger), held(ana), held(other)))
        assertEquals(listOf(3L to false), unopened())
        // Friends alone are there, and so no stranger comes in.
        write("UPDATE contact SET state = 1")
        write("UPDATE contact SET state = 0 WHERE account_id = ?", other.id.uuidString)
        write("DELETE FROM held_envelope WHERE sender_account = ?", other.id.uuidString)
        val _ = says(chat, ana, text("word"), 5); reads()
        val _ = says(chat, other, text("word"), 6); reads()
        assertEquals(listOf(last - 2, 2L, 0L), listOf(held(stranger), held(ana), held(other)))
    }

    /** The chat is full, and so is the room of all strangers. The one that goes for its bytes leaves its place too, so no second one goes. */
    @Test fun whatGoesForItsBytesLeavesItsPlace() = world {
        val most = friend(4); val second = friend(5); val third = friend(6)
        for (one in listOf(most, second, third)) put(one.head)
        reads()
        val chat = group()
        val _ = chat.create(1, ben, ana)
        val count = FixedChoices.messagesHeldEnvelopesPerConversation
        val row = FixedChoices.messagesWaitingRowBytes
        val bytes = FixedChoices.messagesWaitingBytesPerAccount / count - row
        db.write { db -> repeat(count) { n ->
            db.execute(
                "INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (0, 0, ?, ?, 'd', ?, 2, zeroblob(?), ?)",
                arguments(chat.id.uuidString, most.id.uuidString, byteArrayOf((n / 256).toByte(), n.toByte()), bytes, clock),
            )
        } }
        // 1,000 bytes are left, so one row of whoever holds the most has to go, and that is enough.
        holds(second, FixedChoices.messagesWaitingBytesOfStrangers - (bytes + row) * count - row - 1000)
        val _ = says(chat, third, text("word ".repeat(600)), 2); reads()
        assertEquals(listOf(count - 1L, 1L, 1L), listOf(held(most), held(second), held(third)))
    }

    /** What runs for each row finds it by an index, and does not read all that is there. */
    @Test fun whatRunsForEachRowReadsNoTable() = world {
        suspend fun plan(sql: String) = db.read { db -> db.fetchAll("EXPLAIN QUERY PLAN $sql") { it.text(3)!! } }
        for ((sql, index) in listOf(
            "SELECT 1 FROM held_envelope WHERE conversation_server_id = 'c' AND sender_account = 'a' AND sender_device = 'd' AND client_id = x'01'" to "android_held_envelope_on_name",
            "SELECT id FROM held_envelope WHERE conversation_server_id = 'c' ORDER BY id" to "android_held_envelope_on_chat",
            "SELECT count(*) FROM (SELECT 1 FROM receive_failure WHERE sender_account = 'a' AND message_id IS NULL LIMIT 1001)" to "android_receive_failure_on_unseen",
        )) plan(sql).let { plan -> assertTrue(plan.any { index in it } && plan.none { "TEMP B-TREE" in it }, "$plan") }
        // The plan of a deletion says nothing of what goes with it. Only an index of all rows counts for that.
        assertEquals(listOf<Any?>("0"), rows("SELECT partial FROM pragma_index_list('android_unopened') WHERE name = 'android_unopened_on_message'").map { it.single() })
    }

    private enum class Signer { Known, NewDevice, NewKey }
    /** What comes then: every answer and every list, a month in which only the lists are missing, or one in which the server says no more than at the first look. */
    private enum class After { AllIsWell, AMonth, NoMoreForAMonth }
    /** In the middle of the first look one of the envelopes goes, or the store cannot write once. */
    private enum class Middle(val gone: Int? = null) { Nothing, SecondGoes(1), FourthGoes(3), Busy }
    private enum class By { Cid, NewDevice, Dan, NewKey }
    /** What the server says at the first look. The commits can be read up to the one before [Unread2] and the like, or the second page has nothing, is no answer, or does not come. */
    private enum class Says(val unread: Int? = null) { All, Unread2(2), Unread3(3), Unread4(4), Short, NoAnswer, NoNetwork; val isLong get() = this == Short || this == NoAnswer || this == NoNetwork }
    /** [by] says something at the place [seq] that names the commit [version] of the four, or none that anybody made. A new device is one that nobody knows until the first look. */
    private class Said(val version: Int, val seq: Int, val by: By = By.Cid)
    private class Case(val by: List<Signer>, val says: Says, val order: Int, val middle: Middle, val after: After) { override fun toString() = "$by, $says, order $order, $middle, $after" }

    /**
     * What is right, said once for all orders and both ways: an envelope that opens when it is judged alone by all commits of its chat, each at its place, opens here or waits still, and one that does
     * not open alone never opens. One that has all that it needs does not wait. Nothing is older than its age unless a person is asked about a key that this very one needs. And a look asks for the
     * commits once.
     *
     * Commit 1 is here. Commits 2 to 4 stand at 220, 222 and 224, each signed by a known device, by a new one or with a new key. The second of them takes Dan out and the third puts him back in. The
     * envelopes name lower and higher ones at right and at wrong places. One of them goes before its own step.
     */
    @Test @Timeout(240) fun everyOneIsJudgedAsIfItWereAlone() = walk(Says.All, Says.Unread2)
    @Test @Timeout(240) fun everyOneIsJudgedAsIfItWereAloneWithoutTheLastCommits() = walk(Says.Unread3, Says.Unread4)
    @Test @Timeout(240) fun everyOneIsJudgedAsIfItWereAloneWithHalfAnAnswer() = walk(Says.Short)
    @Test @Timeout(240) fun everyOneIsJudgedAsIfItWereAloneWithNoAnswer() = walk(Says.NoAnswer)
    @Test @Timeout(240) fun everyOneIsJudgedAsIfItWereAloneWithoutTheNetwork() = walk(Says.NoNetwork)

    private fun walk(vararg says: Says) {
        val signers = Signer.entries.flatMap { a -> Signer.entries.flatMap { b -> Signer.entries.map { c -> listOf(a, b, c) } } }
        val all = signers.withIndex().flatMap { (n, by) -> says.flatMap { said -> (0..2).flatMap { order ->
            // Of a long chat each case takes a hundred commits, so every signer has one order there.
            After.entries.filter { !said.isLong || order == n % 3 }.map { Case(by, said, order, Middle.Nothing, it) } +
                // Where something comes in the middle, each has one order, and all three have their turn.
                Middle.entries.filter { it != Middle.Nothing && order == (n + it.ordinal) % 3 && (it.gone == null || !said.isLong) }.map { Case(by, said, order, it, After.AllIsWell) }
        } } }.filterIndexed { at, _ -> at % (System.getProperty("plain.walkShare")?.toInt() ?: 1) == 0 }
        val wrong = all.parallelStream().map { case -> try { judge(case) } catch (error: Throwable) { "$error" }?.let { "$case: $it" } }.toList().filterNotNull()
        assertEquals(0, wrong.size, "of ${all.size}: " + wrong.groupBy { it.substringAfter(": ").substringBefore(':').filter { c -> !c.isDigit() } }.map { (what, some) -> "${some.size} $what, such as ${some.first()}" }.joinToString("\n", "\n"))
    }

    private fun judge(case: Case): String? {
        var wrong: String? = null
        fun check(isRight: Boolean, what: () -> String) { if (!isRight && wrong == null) wrong = what() }
        world {
            val cid = friend(4); val dan = friend(5)
            for (one in listOf(ana, ben, cid, dan)) put(one.head)
            val other = group(49)
            put(other, other.create(1, ana, me))
            val chat = group()
            val admins = setOf(ana, ben, cid)
            put(chat, chat.add(1, cid, CommitOp.Create, emptyList(), listOf(me, ana, ben, cid, dan).map { Member(it.id, if (it in admins) MemberRole.Admin else MemberRole.Member) }.sortedBy { it.account }))
            reads()
            checks(ana); put(ana.replaceKey()); reads()
            // With so many in front of them the last of the three is alone on the second page.
            val before = if (case.says.isLong) 98 else 0
            for (n in 0 until before) if (n % 2 == 0) { val _ = chat.invite(2 + n, cid, friend(9)) } else { val _ = chat.remove(2 + n, cid, friend(9)) }
            val bens = ben.publish(adding = 1).also { ben.lists.removeLast() }
            val cids = cid.publish(adding = 1).also { cid.lists.removeLast() }
            for ((n, signer) in case.by.withIndex()) {
                val who = when (signer) { Signer.Known -> cid; Signer.NewDevice -> ben; Signer.NewKey -> ana }
                val device = if (signer == Signer.NewDevice) bens.list.devices.last().deviceID else who.newest
                val _ = if (n == 1) chat.remove(222, who, dan, device) else chat.invite(220 + 2 * n, who, if (n == 0) friend(10) else dan, device)
            }
            val said = listOf(
                Said(2, 210), Said(2, 221), Said(3, 221), Said(3, 223), Said(4, 225), Said(9, 226), Said(2, 225), Said(2, 221, By.Dan), Said(2, 223, By.Dan), Said(3, 223, By.Dan),
                Said(4, 225, By.Dan), Said(2, 225, By.Dan), Said(1, 210, By.NewDevice), Said(1, 221, By.NewDevice), Said(1, 210, By.NewKey), Said(1, 221, By.NewKey), Said(4, 225, By.NewKey),
            )
            val friends = mapOf(By.Cid to cid, By.NewDevice to cid, By.Dan to dan, By.NewKey to ana)
            /** So many of the three can be read at the first look. */
            val seen = case.says.unread?.let { it - 2 } ?: if (case.says.isLong) 2 else 3
            /** The first one is of the queue, the second the other way round, and the third has those at the end that come first in the others. */
            val order = when (case.order) { 0 -> said.indices.toList(); 1 -> said.indices.toList().reversed(); else -> said.indices.map { (it * 5 + 7) % said.size } }
            cuts["commits"] = { listOf(noCommit) }
            // At first the server says that it has all that is named.
            turns["commits"] = { it.replace(Regex("\"membership_version\":[0-9]+"), "\"membership_version\":999") }
            for ((at, n) in order.withIndex()) said[n].let { one ->
                val commit = chat.commits[before + minOf(one.version, 4) - 1].second
                val who = friends.getValue(one.by)
                val _ = says(
                    chat, who, text("word $n"), 300 + at, at = commit, version = if (one.version > 4) 900u else commit.commit.newVersion,
                    device = if (one.by == By.NewDevice) cids.list.devices.last().deviceID else who.newest,
                )
            }
            reads()
            check(count("held_envelope") == said.size.toLong()) { "not all wait" }
            for ((at, n) in order.withIndex()) write("UPDATE held_envelope SET seq = ? WHERE id = ?", said[n].seq.toLong(), at + 1L)
            suspend fun left() = rows("SELECT id FROM held_envelope").map { order[(it.single() as String).toInt() - 1] }.toSet()
            suspend fun open() = rows("SELECT body FROM message WHERE body IS NOT NULL").map { (it.single() as String).substringAfter(' ').toInt() }.toSet()

            // Alone, by all commits: the last one before its place is the one that it names, and whoever says it is in there.
            fun place(n: Int) = chat.commits.last { it.first < said[n].seq }.second.commit
            fun isRight(n: Int) = said[n].let { one -> one.version <= 4 && chat.commits[before + one.version - 1].second.commit === place(n) && place(n).members.any { it.account == friends.getValue(one.by).id } }
            fun signers(n: Int) = case.by.take((0..2).count { 220 + 2 * it < said[n].seq })
            /** Whose key it needs, as far as the answer of the first look says so. */
            fun needs(n: Int) = signers(n).take(seen) + if (said[n].by == By.NewKey) listOf(Signer.NewKey) else emptyList()
            /** The first look had each commit before its place and knows that there is no other. */
            fun hasAll(n: Int) = said[n].by != By.NewKey && signers(n).all { it == Signer.Known } && when {
                case.says == Says.All -> true
                case.says == Says.NoNetwork -> false
                case.says.isLong -> said[n].seq <= 222
                else -> said[n].seq <= 216 + 2 * case.says.unread!!
            }
            cuts.clear(); turns.clear()
            // Whatever is asked, now or later, no more than this can be read.
            val last = 220 + 2 * seen
            cuts["commits"] = { all -> all.filter { it.substringAfter("\"seq\":").substringBefore(',').toInt() < last } + if (case.says.unread != null) listOf(noCommitAt(last)) else emptyList() }
            when (case.says) {
                Says.NoAnswer -> turns["after=101"] = { "{}" }
                Says.NoNetwork -> fails["after=101"] = noNetwork
                else -> {}
            }
            cid.lists += cids; put(cids)
            var isDone = case.middle == Middle.Nothing
            // One that the commits on the disk do not decide, so it is still there when the answer comes.
            val gone = case.middle.gone?.let { which -> order.filter { said[it].version > 1 }[which] }
            undoes = { if (!isDone && asked.any { "/commits" in it }) {
                if (gone == null) { isDone = true; throw DatabaseException(ResultCode.BUSY, "busy") }
                it.execute("DELETE FROM held_envelope WHERE id = ${order.indexOf(gone) + 1}"); isDone = it.changesCount > 0
            } }
            clock += hour; reads()
            undoes = {}
            check(isDone) { "nothing came in the middle" }
            if (case.middle == Middle.Busy) reads()
            else check(asked.count { "/commits" in it } == if (case.says.isLong) 2 else 1) { "asked: $asked" }
            var opened = open(); var held = left()
            for (n in said.indices) {
                check(n !in opened || isRight(n)) { "opens and should not: $n of $opened" }
                if (n == gone) continue
                check(n in opened || n in held || !isRight(n)) { "is lost: $n, $opened open, $held wait" }
                // No commit counts for one that names what the server does not have.
                val isDecided = hasAll(n) || said[n].version > 4
                check(!isDecided || n !in held) { "has all and waits: $n, $opened open, $held wait" }
            }
            if (case.after != After.NoMoreForAMonth) { cuts.clear(); turns.clear(); fails.clear() }
            if (case.after == After.AllIsWell) {
                ben.lists += bens; put(bens); reads()
                acceptsAll(ana)
                // A list or a word lets the chat go on at once, if the first look could see that it needs it. What nobody could see is asked for in an hour.
                val isWoken = case.says == Says.NoNetwork || case.by.take(seen).any { it != Signer.Known } || said.any { it.by == By.NewKey }
                if (!isWoken) { clock += hour; reads() }
                opened = open(); held = left()
                for (n in said.indices) check(n in opened == isRight(n) || n == gone) { "in the end: $n, $opened open" }
                check(held.isEmpty()) { "wait in the end: $held" }
            } else {
                clock += hour; reads()
                clock += 31.days.inWholeMilliseconds; reads()
                opened = open(); held = left()
                for (n in said.indices) check(n !in opened || isRight(n)) { "opens and should not after a month: $n" }
                // Without an answer nothing is decided, however long that lasts.
                val isSilent = case.after == After.NoMoreForAMonth && case.says == Says.NoNetwork
                fun isAsked(n: Int) = Signer.NewKey in if (case.after == After.AMonth) signers(n) + needs(n) else needs(n)
                for (n in held) check(isSilent || isAsked(n)) { "waits for nobody: $n" }
                // By then every commit was there to be had, and whoever signed these is known. So nothing kept it back but the first answer.
                if (case.after == After.AMonth) for (n in said.indices) if (isRight(n) && said[n].by == By.Cid && signers(n).all { it == Signer.Known }) check(n in opened || n == gone) { "had all in the end and is lost: $n" }
                for (n in said.indices) if (isRight(n) && isAsked(n)) check(n in held) { "waits for a person and is gone: $n" }
            }
            // One that waits for a person alone asks nothing, so nothing has to be remembered of it.
            check(works.attempts.chats.size in (if (count("held_envelope WHERE reason = 2") == 0L) 0 else 1)..(if (left().isEmpty()) 0 else 1)) { "remembered: ${works.attempts.chats.size}" }
        }
        return wrong
    }

    private enum class Do { Lose, Open, Unsend, Speak, DeleteHere, DeleteElsewhere, DeleteUpToTheLast, DeleteTheMessage }

    /**
     * Whatever happens to a chat and in whatever order, the number beside its message and the number of those that show nowhere say together how many were lost since a person deleted it last. Only
     * where a deletion ends between two that were lost nobody knows how many stand behind it: then it is never too few.
     */
    @Test fun theNumbersSayWhatWasLost() {
        val orders = (1..4).fold(listOf(listOf(Do.Lose))) { all, _ -> all.flatMap { order -> Do.entries.map { order + it } } }
        val wrong = orders.parallelStream().map { order -> try { walk(order) } catch (error: Throwable) { "$order: $error" } }.toList().filterNotNull()
        assertEquals(0, wrong.size, "of ${orders.size}: " + wrong.sortedBy { it.length }.take(12).joinToString("\n", "\n"))
    }

    private fun walk(order: List<Do>): String? {
        var wrong: String? = null
        world {
            put(ana.head); put(ben.head)
            val other = group()
            put(other, other.create(1, ana, me, ben))
            put(me.publish(adding = 1))
            val chat = group(51)
            put(chat, chat.create(1, ana, me, ben)); reads()
            holds(ana, FixedChoices.messagesWaitingBytesPerAccount - FixedChoices.messagesWaitingRowBytes)
            val known = ana.newest
            var next = ana.publish(adding = 1).also { ana.lists.removeLast() }
            val id = number("id", chat)!!
            var seq = 1
            /** Those that were lost, by their places, and the one whose message says so. */
            val lost = ArrayList<Int>()
            var shown: Pair<Int, ID16>? = null
            var unseen = 0L
            var isUnsure = false
            fun ends() { lost.clear(); shown = null; isUnsure = false }
            suspend fun deletes(through: Int) {
                val _ = says(other, me, BodyEncoder.syncDelete(chat.id, through.toULong(), name()), 100 + last, kind = EnvelopeClass.SelfCopy, notify = Notify.None, device = me.newest); reads()
                if (lost.any { it <= through } && lost.any { it > through }) isUnsure = true
                lost.removeAll { it <= through }
                shown = shown?.takeIf { it.first > through }
                if (lost.isEmpty()) isUnsure = false
            }
            for ((n, step) in order.withIndex()) {
                val at = shown
                when (step) {
                    Do.Lose -> {
                        val isDeleted = number("state", chat) == ChatState.DELETED
                        val client = says(chat, ana, text("lostword"), ++seq, device = next.list.devices.last().deviceID); reads()
                        if (isDeleted) unseen += 1 else { lost += seq; if (shown == null) shown = seq to client }
                    }
                    Do.Open -> if (at != null) {
                        val device = next.list.devices.last().deviceID
                        ana.lists += next; put(next)
                        val _ = says(chat, ana, text("word"), ++seq, client = at.second, device = device); reads()
                        next = ana.publish(adding = 1).also { ana.lists.removeLast() }
                        lost -= at.first; shown = null
                    }
                    Do.Unsend -> if (at != null) {
                        val _ = says(chat, ana, BodyEncoder.unsend(at.second, at.first.toULong()), ++seq, kind = EnvelopeClass.Control, notify = Notify.None, retracts = at.first, device = known); reads()
                        lost -= at.first; shown = null
                    }
                    Do.Speak -> { val _ = says(chat, ben, text("good"), ++seq); reads() }
                    Do.DeleteHere -> { db.write(Write.WIPING) { val _ = StoreLedger(it, id, own, bodies, clock).deleteConversation(name()) }; ends() }
                    Do.DeleteElsewhere -> deletes(seq)
                    Do.DeleteUpToTheLast -> deletes(seq - 1)
                    // Whoever deletes it has seen the number beside it.
                    Do.DeleteTheMessage -> if (at != null) { db.write(Write.WIPING) { StoreLedger(it, id, own, bodies, clock).delete(ana.id, at.second, at.first.toLong()) }; ends() }
                }
                if (lost.isEmpty()) isUnsure = false
                val lines = rows("SELECT chat, count, message_id IS NOT NULL FROM android_unopened", 3).associate { (chat, count, has) -> chat to ((count as String).toLong() to (has == "1")) }
                val (here, has) = lines[chat.id.uuidString] ?: (0L to false)
                val isRight = (if (isUnsure) here >= lost.size else here == lost.size.toLong()) && (lines[""]?.first ?: 0L) == unseen && has == (shown != null)
                if (!isRight && wrong == null) wrong = "$order after ${n + 1}: $lines and not $lost, $shown, $unseen"
            }
        }
        return wrong
    }

    private companion object { val isNoAnswer = { ServerError.Unreadable() } }
}
