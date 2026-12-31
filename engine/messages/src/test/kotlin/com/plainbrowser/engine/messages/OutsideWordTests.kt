package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.BodyEncoder
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.StrictJSON
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * While one reading of the queue lets waiting things go on, something comes from outside: at every question, with every answer and in every transaction of it. In the end the same is there as if
 * it had come after the reading.
 */
internal class OutsideWordTests : RowsCase() {
    /** How often a word came before the reading was over. */
    private var inside = 0

    private enum class Word { List, Accept, Block, Delete, NewQueue, NoNetwork }

    /** All that waits, and all messages. */
    private suspend fun World.rowsOfAll() = listOf("held_commit", "held_envelope", "android_held_commit_for", "android_held_envelope_for").map { "$it ${count(it)}" } +
        db.read { it.texts("SELECT seq || ' ' || coalesce(body, '-') FROM message ORDER BY conversation_id, seq") }

    /** What is there at the end, and how many points the reading had. [at]: the one where [word] comes; -1: after it. */
    private fun ends(word: Word, at: Int): Pair<String, Int> {
        var end = ""
        var count = 0
        world {
            val cid = Friend(account(4)).also { people += it }
            for (who in listOf(ana, ben, cid)) put(who.head)
            val chat = group()
            put(chat, chat.create(1, ana, me, ben, cid)); reads()
            checks(cid); put(cid.replaceKey())
            val list = ana.publish(adding = 1).also { ana.lists.removeLast() }
            val _ = says(chat, ana, BodyEncoder.text("earlyword"), 2, device = list.list.devices.last().deviceID)
            val other = group(51)
            val _ = other.create(1, ana, ben)
            cuts["commits"] = { it.unread(0) }
            put(other, other.invite(2, ana, me))
            val _ = says(other, ana, BodyEncoder.text("elsewhere"), 3); reads()
            assertEquals(1L to 2L, count("held_commit") to count("held_envelope"))
            // The other group can begin now, it has its turn, and more comes.
            cuts.clear(); clock += pause.inWholeMilliseconds
            val _ = says(chat, cid, BodyEncoder.text("of a new key"), 3)
            val _ = says(chat, ben, BodyEncoder.text("plainword"), 4)

            suspend fun hears(place: Int) = drain.take(this, QueueRow.read(StrictJSON.parseWire(sent[place - 1].toByteArray())))
            suspend fun lists() { ana.lists += list; val _ = hears(put(list)) }
            suspend fun accept() { accepts(cid); drain.goOn(this, works.afterAccept(cid.id)) }
            var isReading = false
            suspend fun comes() {
                if (isReading) inside++
                when (word) {
                    Word.List -> lists()
                    Word.Accept -> accept()
                    Word.Block -> { val _ = hears(put(""""kind":"block","account_id":"${ben.id.uuidString}","blocked":true""")) }
                    Word.Delete -> {
                        val id = checkNotNull(number("id", chat))
                        db.write(Write.WIPING) { val _ = StoreLedger(it, id, own, bodies, clock).deleteConversation(account(77)) }
                    }
                    Word.NewQueue -> {
                        val rows = sent.toList()
                        sent.clear(); last = 0
                        for (row in rows) sent += row.replaceFirst(Regex("\"q\":\\d+"), "\"q\":${++last}")
                        drain.restart()
                    }
                    Word.NoNetwork -> for (path in listOf("queue", "conversations", "accounts")) fails[path] = noNetwork
                }
            }
            coroutineScope {
                point = { if (count++ == at) { val _ = launch { comes() } } }
                isReading = true
                val _ = read()
                isReading = false
                point = {}
            }
            if (at < 0) comes()
            fails.clear()
            reads()
            if (word != Word.List) lists()
            if (word != Word.Accept) accept()
            // Now, and not only after another look at everything.
            val now = rowsOfAll()
            reads(); starts(); reads()
            assertEquals(now, rowsOfAll(), "$word at $at")
            val through = db.read { it.long("SELECT coalesce(max(through), 0) FROM chat_delete") }!!
            val words = db.read { it.texts("SELECT seq || ' ' || coalesce(body, '-') FROM message ORDER BY conversation_id, seq") }
            // A person deletes what is here at that moment, and nothing of it may be left. The rest is as without it.
            val all = listOf("2 earlyword", "3 of a new key", "4 plainword", "3 elsewhere")
            assertEquals(all.filterIndexed { n, text -> n == 3 || text.substringBefore(' ').toLong() > through }, words, "$word at $at, deleted up to $through")
            for ((n, text) in all.withIndex()) assertEquals(text in words, isInAFile(text.substringAfter(' ')), "$word at $at: $n")
            if (word == Word.Delete) assertTrue(through > 0)
            end = listOf("held_commit", "held_envelope", "android_held_commit_for", "android_held_envelope_for", "android_held_by", "android_unopened", "receive_failure", "block").map { "$it ${count(it)}" }.toString() +
                listOf(chat, other).map { one -> if (word == Word.Delete && one === chat) "" else "${number("state", one)} ${number("unread_count", one)} ${number("ingest_seq", one)}" }
        }
        return end to count
    }

    /** A person accepts a key for which something has waited for forty days, in the middle of a reading. It is not too old then, whatever the reading does next. */
    @Test fun whatIsAcceptedInTheMiddleIsNotTooOld() {
        fun ends(at: Int): Int {
            var count = 0
            world {
                put(ana.head); put(ben.head)
                val chat = group()
                put(chat, chat.create(1, ben, me, ana)); reads()
                checks(ana); put(ana.replaceKey())
                val _ = says(chat, ana, BodyEncoder.text("oldword"), 2); reads()
                clock += 40.days.inWholeMilliseconds
                val _ = says(chat, ben, BodyEncoder.text("new"), 3)
                coroutineScope {
                    point = { if (count++ == at) { val _ = launch { accepts(ana) } } }
                    val _ = read()
                    point = {}
                }
                assertEquals(1L, count("held_envelope"), "$at")
                if (at < 0) accepts(ana)
                drain.goOn(this, works.afterAccept(ana.id))
                assertEquals(0L to 2L, count("held_envelope") to count("message"), "$at")
            }
            return count
        }
        for (at in 0 until ends(-1)) { val _ = ends(at) }
    }

    @Test fun whateverComesInTheMiddleEndsAsIfItCameAfter() {
        for (word in Word.entries) {
            val (after, points) = ends(word, -1)
            assertTrue(points > 12, "$word: $points points")
            inside = 0
            for (at in 0 until points) assertEquals(after, ends(word, at).first, "$word at $at of $points")
            // One that comes in the last transactions may be heard only when the reading has ended.
            assertTrue(inside >= points - 3, "$word: $inside of $points came in between")
        }
    }
}
