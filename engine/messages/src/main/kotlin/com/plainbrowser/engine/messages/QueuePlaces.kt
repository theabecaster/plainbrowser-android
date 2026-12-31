package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.sqlite.ColumnType
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The two places of the queue: up to where its rows are stored, and up to where the server has heard so. [QueueDrain] has the store only through this, so nothing of the queue is stored and
 * nothing acknowledged without a look at [QueueBeginning].
 *
 * The gate is that one number. Whoever hears that the queue began anew raises it and waits for nothing. A transaction compares it first and last, an acknowledgement right before it is sent.
 * A word that comes after the last look is like one that comes after the commit: the reset is a transaction too, and one runs at a time. That holds for every write to the store, also when a
 * person accepts, deletes or leaves, since [MessagesStore] has the only connection that writes and gives it to one after the other.
 */
internal class QueuePlaces(private val store: AccountStore) {
    /**
     * The server has said that this phone's place is not in its queue. Until the disk knows it, nothing is read and nothing acknowledged: once the new queue has grown past the old place,
     * the server no longer says so, and the rows before that place would be lost.
     */
    private val beginning = store.beginning

    /** An acknowledgement on its way. It names a place of the queue as it was, so a new beginning is not read before it has come back. Whoever has this waits for the network and the store, and for no drain. */
    private val hearing = Mutex()

    /** What was asked for before the queue began anew. */
    class OfBefore : Exception()

    /** The beginning whose places are on the disk. */
    val written get() = beginning.written

    /** The queue began anew. Whoever says so calls [forget] next. */
    fun hear() = beginning.hear()

    /** Throws when the queue began anew after the beginning [of]. */
    fun look(of: Int) { if (beginning.heard != of) throw OfBefore() }

    /** One transaction about the queue of the beginning [of]: whole, or nothing of it when the queue began anew before its end. */
    suspend fun <T> write(of: Int, wipes: (T) -> Boolean = { false }, body: (Database) -> T): T = store.write(wipes) { db -> looked(of) { body(db) } }

    private inline fun <T> looked(of: Int, body: () -> T): T {
        look(of)
        return body().also { look(of) }
    }

    suspend fun committed(): Long = store.read(::committed)

    fun committed(db: Database): Long = single(db, "SELECT queue_committed FROM account") { it.place(0) }

    /** In a transaction of [write]. */
    fun commit(db: Database, place: Long) = db.execute("UPDATE account SET queue_committed = max(queue_committed, ?) WHERE id = 1", arguments(place))

    /**
     * Writes down at once that the queue began anew, if that is owed: beside whatever a page or a row is asking the server, and whoever leaves meanwhile does not stop it. What is lost then is
     * lost with the process, in the moment between the word and this write. When the disk refuses, it stays owed, and the next drain begins with this.
     */
    suspend fun forget() = withContext(NonCancellable) {
        val word = beginning.heard
        if (beginning.written == word) return@withContext
        // Another may have written it meanwhile, and the new queue may be stored in part already.
        store.write { if (beginning.written < word) beginAnew(it) }
        hearing.withLock { beginning.written = maxOf(beginning.written, word) }
    }

    /**
     * Tells the server what is stored, if it does not know. True: it says that the queue began anew, and nobody knew. The look stands in what makes the request, which runs right before each
     * sending and after all waits.
     */
    suspend fun acknowledge(calls: AccountCalls): Boolean = hearing.withLock {
        val of = beginning.heard
        if (beginning.written != of) return false
        val (committed, acked) = store.read { db -> single(db, "SELECT queue_committed, queue_acked FROM account") { it.place(0) to it.place(1) } }
        if (committed <= acked) return false
        val answer = try {
            calls.ask {
                look(of)
                ApiCall("POST", "/v1/queue/ack", it, """{"through":$committed}""".toByteArray())
            }
        } catch (error: ServerError.Refused) {
            // One that was asked before the queue began anew says only what is known already.
            if (error.code == QueueDrain.ACK_AHEAD && beginning.heard == of) { hear(); return true }
            throw error
        }
        val through = answer.read { it.int("acked_through") }.toLong()
        store.write(Write.LIGHT) { looked(of) { it.execute("UPDATE account SET queue_acked = max(queue_acked, min(?, queue_committed)) WHERE id = 1", arguments(through)) } }
        false
    }

    companion object {
        /** Which queue of this store it is: the numbers of two are never compared alone ([com.plainbrowser.core.messagescore.Place.Row]). */
        fun beginning(db: Database): ULong = single(db, "SELECT beginning FROM android_queue") { it.place(0) }.toULong()

        /** The numbers are those of another queue from now on. Up to where a retired prekey is needed was said in those of the old one, so its time alone counts until the server says it again. */
        fun beginAnew(db: Database) {
            val next = beginning(db) + 1uL
            db.execute("UPDATE account SET queue_committed = 0, queue_acked = 0 WHERE id = 1")
            db.execute("UPDATE own_prekey SET watermark = NULL WHERE watermark IS NOT NULL")
            db.execute("UPDATE android_queue SET beginning = ?", arguments(next.toLong()))
        }

        /** A place or a count that is not known is never 0: rows that are here already would count as new ones. So it is a whole number in its range, in the one row there is, or it is an error. */
        fun <T> single(db: Database, sql: String, read: (Row) -> T): T = db.fetchAll(sql, arguments(), read).let { all -> check(all.size == 1) { "${all.size} rows" }; all[0] }

        fun Row.place(column: Int): Long {
            check(type(column) == ColumnType.INTEGER && long(column) in 0..StrictJSON.MAX_WHOLE.toLong()) { "no place" }
            return long(column)
        }
    }
}
