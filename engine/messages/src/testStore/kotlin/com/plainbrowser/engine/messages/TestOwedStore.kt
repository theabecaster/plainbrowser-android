package com.plainbrowser.engine.messages

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabasePool
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

/**
 * The three records and what surrounds them, in a file of their own. For the tests of A1.2 alone: 05's M7.2 replaces it with the real store, and the tests go on
 * with that one. [step] hears of each commit, before and after it, and may end the process there.
 */
class TestOwedStore private constructor(private val writer: DatabaseWriter, private val step: (String) -> Unit) : OwedStore {
    override suspend fun <T> transaction(body: (OwedRows) -> T): T {
        var hasWritten = false
        val result = writer.write { db ->
            val rows = Rows(db)
            body(rows).also { hasWritten = rows.hasWritten; if (hasWritten) step("before the commit") }
        }
        if (hasWritten) step("after the commit")
        return result
    }

    /** What a test puts there: who is signed in, the chats, the countdowns and their reminders. */
    suspend fun signIn(account: OwedAccount?) = writer.write { db ->
        db.execute("DELETE FROM fact WHERE name IN ('tag', 'generation')")
        if (account != null) { db.set("tag", account.tag); db.set("generation", account.generation.toString()) }
    }
    suspend fun addChat(ref: String, chat: KnownChat) = writer.write { it.execute("INSERT OR REPLACE INTO chat VALUES (?, ?, ?)", arguments(ref, chat.id, chat.isPlainTeam.toLong())) }
    suspend fun addCountdown(key: String, countdown: KnownCountdown) = writer.write {
        it.execute("INSERT OR REPLACE INTO countdown VALUES (?, ?, ?, ?)", arguments(key, countdown.chat, countdown.isOver.toLong(), countdown.isOwn.toLong()))
    }
    suspend fun addDeadline(countdown: String) = writer.write { it.execute("INSERT OR REPLACE INTO deadline VALUES (?)", arguments(countdown)) }
    suspend fun deadlines(): List<String> = writer.read { db -> db.fetchAll("SELECT countdown FROM deadline") { it.text(0)!! } }
    /** What stands in each chat's field. */
    suspend fun drafts(): Map<String, String> = writer.read { db -> db.fetchAll("SELECT chat, text FROM draft") { it.text(0)!! to it.text(1)!! }.toMap() }

    suspend fun close() = writer.close()

    private class Rows(private val db: Database) : OwedRows {
        var hasWritten = false
            private set

        private fun write(sql: String, vararg values: Any?) { hasWritten = true; db.execute(sql, arguments(*values)) }

        override val account get() = db.fact("tag")?.let { OwedAccount(it, db.fact("generation")!!.toInt()) }
        override fun chat(ref: String) = db.fetchOne("SELECT id, isPlainTeam FROM chat WHERE ref = ?", arguments(ref)) { KnownChat(it.text(0)!!, it.long(1) == 1L) }
        override fun countdown(key: String) =
            db.fetchOne("SELECT chat, isOver, isOwn FROM countdown WHERE key = ?", arguments(key)) { KnownCountdown(it.text(0)!!, it.long(1) == 1L, it.long(2) == 1L) }
        override fun nextOrder(): Long = ((db.fact("order")?.toLong() ?: 0) + 1).also { db.set("order", it.toString()) }
        override var lastWholeRead: Long
            get() = db.fact("lastWholeRead")?.toLong() ?: 0
            set(value) { hasWritten = true; db.set("lastWholeRead", value.toString()) }
        override var readsBegun: Int
            get() = db.fact("readsBegun")?.toInt() ?: 0
            set(value) { hasWritten = true; db.set("readsBegun", value.toString()) }

        override fun replies() = db.fetchAll("SELECT id, tag, generation, place, ref, text, state, elapsed, boot, keptAt, isNoticeOwed, noticesBegun FROM reply ORDER BY place") {
            WaitingReply(
                it.text(0)!!, it.account(1), it.long(3), it.text(4)!!, it.text(5)!!, ReplyState.valueOf(it.text(6)!!),
                it.time(7), Instant.fromEpochMilliseconds(it.long(9)), it.long(10) == 1L, it.long(11).toInt(),
            )
        }
        override fun put(reply: WaitingReply) = write(
            "INSERT OR REPLACE INTO reply VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", reply.id, reply.account.tag, reply.account.generation.toLong(), reply.order, reply.ref, reply.text,
            reply.state.name, reply.kept.elapsed.inWholeNanoseconds, reply.kept.boot?.toLong(), reply.keptAt.toEpochMilliseconds(), reply.isNoticeOwed.toLong(), reply.noticesBegun.toLong(),
        )
        override fun removeReply(id: String) = write("DELETE FROM reply WHERE id = ?", id)

        override fun taps() = db.fetchAll("SELECT id, tag, generation, place, countdown, answer, elapsed, boot FROM tap ORDER BY place") {
            WaitingTap(it.text(0)!!, it.account(1), it.long(3), it.text(4)!!, CountdownAnswer.valueOf(it.text(5)!!), it.time(6))
        }
        override fun put(tap: WaitingTap) = write(
            "INSERT OR REPLACE INTO tap VALUES (?, ?, ?, ?, ?, ?, ?, ?)", tap.id, tap.account.tag, tap.account.generation.toLong(), tap.order, tap.countdown, tap.answer.name,
            tap.kept.elapsed.inWholeNanoseconds, tap.kept.boot?.toLong(),
        )
        override fun removeTap(id: String) = write("DELETE FROM tap WHERE id = ?", id)

        override fun outbox() = db.fetchAll("SELECT id, tag, generation, place, chat, text, countdown, answer, begun, isRefused FROM outbox ORDER BY place") {
            val content = if (it.isNull(6)) OutboxMessage.Content.Text(it.text(5)!!) else OutboxMessage.Content.Answer(it.text(6)!!, CountdownAnswer.valueOf(it.text(7)!!))
            OutboxMessage(it.text(0)!!, it.account(1), it.long(3), it.text(4)!!, content, it.long(8).toInt(), it.long(9) == 1L)
        }
        override fun put(message: OutboxMessage) {
            val text = message.content as? OutboxMessage.Content.Text
            val answer = message.content as? OutboxMessage.Content.Answer
            write(
                "INSERT OR REPLACE INTO outbox VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", message.id, message.account.tag, message.account.generation.toLong(), message.order, message.chat, text?.text,
                answer?.countdown, answer?.answer?.name, message.begun.toLong(), message.isRefused.toLong(),
            )
        }
        override fun removeMessage(id: String) = write("DELETE FROM outbox WHERE id = ?", id)

        override fun addToDraft(chat: String, text: String) =
            write("INSERT INTO draft VALUES (?1, ?2) ON CONFLICT (chat) DO UPDATE SET text = text || char(10) || excluded.text", chat, text)
        override fun removeDeadline(countdown: String) = write("DELETE FROM deadline WHERE countdown = ?", countdown)

        private fun Row.time(column: Int) = BootTime(long(column).nanoseconds, if (isNull(column + 1)) null else long(column + 1).toInt())
        private fun Row.account(column: Int) = OwedAccount(text(column)!!, long(column + 1).toInt())
    }

    companion object {
        suspend fun open(file: File, step: (String) -> Unit = {}): TestOwedStore {
            file.absoluteFile.parentFile?.mkdirs()
            val writer = DatabasePool.open(file.path)
            writer.write { db ->
                for (table in listOf(
                    "fact (name TEXT PRIMARY KEY, value TEXT NOT NULL)", "chat (ref TEXT PRIMARY KEY, id TEXT NOT NULL, isPlainTeam INTEGER NOT NULL)",
                    "countdown (key TEXT PRIMARY KEY, chat TEXT NOT NULL, isOver INTEGER NOT NULL, isOwn INTEGER NOT NULL)", "deadline (countdown TEXT PRIMARY KEY)",
                    "draft (chat TEXT PRIMARY KEY, text TEXT NOT NULL)",
                    "reply (id TEXT PRIMARY KEY, tag TEXT, generation INTEGER, place INTEGER, ref TEXT, text TEXT, state TEXT, elapsed INTEGER, boot INTEGER, keptAt INTEGER, isNoticeOwed INTEGER, noticesBegun INTEGER)",
                    "tap (id TEXT PRIMARY KEY, tag TEXT, generation INTEGER, place INTEGER, countdown TEXT, answer TEXT, elapsed INTEGER, boot INTEGER)",
                    "outbox (id TEXT PRIMARY KEY, tag TEXT, generation INTEGER, place INTEGER, chat TEXT, text TEXT, countdown TEXT, answer TEXT, begun INTEGER, isRefused INTEGER)",
                )) db.execute("CREATE TABLE IF NOT EXISTS $table")
            }
            return TestOwedStore(writer, step)
        }

        private fun Database.fact(name: String) = fetchOne("SELECT value FROM fact WHERE name = ?", arguments(name)) { it.text(0) }
        private fun Database.set(name: String, value: String) = execute("INSERT OR REPLACE INTO fact VALUES (?, ?)", arguments(name, value))
        private fun Boolean.toLong() = if (this) 1L else 0L
    }
}
