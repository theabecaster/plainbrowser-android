package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesQueuePage
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.MessagesRefusal
import com.plainbrowser.core.messagescore.QueuePage
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.RetiredPrekey
import com.plainbrowser.core.messagescore.StreamEvent
import com.plainbrowser.core.signposts.QueueFailures
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The transaction that several rows of the queue share. */
internal class QueueBatch(val db: Database, val nowMs: Long) {
    /** A row took a text away: nothing of it may stay in the files ([Write.WIPING]). */
    var wipes = false
    /** Who holds how much of what waits was counted anew in this transaction. */
    var isCounted = false
    private val later = ArrayList<suspend () -> Unit>()

    /** [work] runs when the batch is on the disk. The process may end before it does, so it only tells of what is stored. */
    fun afterwards(work: suspend () -> Unit) { later += work }

    internal val next = ArrayList<RowWork>()

    /**
     * What this row lets go on. It has no place: it runs by itself when the batch is on the disk, before the next row, and may leave more behind. One that cannot be done now holds nothing
     * up. It has to be found again by [RowWorks.atHead], for the process may end first, or whoever drains may leave.
     */
    fun then(work: RowWork) { next += work }

    internal suspend fun tell() = later.forEach { work -> val _ = runCatching { work() } }
}

/** What must be asked of the server before a row can be stored. A [ServerError] that it throws leaves the row in the queue. */
internal fun interface Errand { suspend fun run(calls: AccountCalls) }

/** One row, opened and read: what takes time and needs no store is done. */
internal fun interface RowWork {
    /**
     * Decides and stores, with all that the rows before it did in the store already. Null: the row is done, and never comes again. Otherwise nothing of this call stays, the errand
     * runs outside of any transaction, and this is called again. Whatever it throws leaves the row in the queue.
     */
    fun store(batch: QueueBatch): Errand?

    /** What stays of a row that is refused for good. Without anything it is only passed. */
    fun refused(batch: QueueBatch) {}

    /** The store refuses that too. What waited has to go all the same. */
    fun dropped(batch: QueueBatch) {}

    /** It went on by itself ([QueueBatch.then]) and is not run again. Said once, after [QueueBatch.afterwards] of all that it stored. Never said when whoever drains leaves. */
    fun ended(how: WorkEnd) {}
}

internal fun interface RowWorks {
    suspend fun of(row: QueueRow): RowWork

    /** What this phone does by itself when Plain starts, before the server is asked and whether it answers or not. It asks for nothing. Null: it is done. */
    fun atStart(): RowWork? = null

    /**
     * What to look at again when the queue was read whole. It has no place, and it holds no row up. [isAll]: something that goes on by itself may not have run, as at a start, so all that
     * waits is looked at. Else only what waits for an answer of the server, which is asked for again each time.
     */
    fun atHead(isAll: Boolean): RowWork? = null
}

/** Who hears what the queue and the stream say beside their rows. None of it may wait for the network. */
internal interface QueueListener {
    /** Rows of this phone were deleted at the server before it had them. Blocks that another phone made may have been among them, so that list is read again. Nobody is told, as on the iPhone. */
    suspend fun missed()
    suspend fun told(event: StreamEvent)
    suspend fun connected(isAgain: Boolean)
}

/**
 * The queue of one session's device (docs/plan/05, MS-051, 052 and 202). Everything that a batch of rows does is in one transaction with their place, `queue_committed`, and only then
 * the server hears of them: it deletes what was acknowledged. A row that cannot be stored now stops all that come after it.
 */
internal class QueueDrain(store: AccountStore, private val works: RowWorks, private val listener: QueueListener, private val nowMs: () -> Long) : QueueReceiver {
    /** Pages and rows of the stream never come between each other. */
    private val gate = Mutex()

    /** The beginning of the queue ([QueueBeginning]) that all this phone does here is about. */
    private var since = 0

    /** All rows of that queue were read, and nothing was left lying since. A row of the stream counts only then, or it would step over the one that is missing. */
    private var isAtHead = false

    /** A question of this drain found nobody who answers, so the rest of what goes on by itself ([follow]) asks nothing. */
    private var isAnswering = true
    private val stored = Channel<Unit>(Channel.CONFLATED)

    /**
     * What goes on by itself and has not run to its end. Each is in here from the moment when the row that lets it go on is on the disk, and goes when all of it has run, or when all that
     * waits was looked at after it. The first one stands for whatever the process before this one left.
     */
    private val unfinished: MutableSet<Any> = ConcurrentHashMap.newKeySet<Any>().also { it += Any() }
    private fun begun() = Any().also { unfinished += it }

    private val places = QueuePlaces(store)

    override suspend fun drain(calls: AccountCalls): Drained = gate.withLock {
        isAtHead = false
        isAnswering = true
        try {
            places.forget()
            // Another may hear the word while anything is waited for. All that this drain stores is of this beginning, or it is not stored.
            since = places.written
            val _ = follow(calls, listOfNotNull(works.atStart()))
            var at = cursor()
            while (true) {
                val page = calls.ask(PAGE) { ApiCall("GET", "/v1/queue?after=$at&limit=${FixedChoices.messagesQueuePage}", it) }.read(QueuePage::read)
                // The queue ends before this phone's place, as after a restore. The server takes the question for a good one and answers with an empty page.
                if (page.head < at) {
                    places.hear()
                    places.forget()
                    return Drained.Failed(null)
                }
                // That is no answer to what was asked: what stands before the place, or was deleted by its age, would be passed, and acknowledged with the rest. The same page for ever would
                // be asked for without an end.
                if (page.rows.any { it.q <= at || it.q <= page.expiredThrough }) return Drained.Failed(null)
                pass(page.expiredThrough, page.retiredPrekeys)
                // In the order of their places, whatever order they came in: one behind a later row would be acknowledged with it, unread.
                val rows = page.rows.sortedBy { it.q }
                storeRows(calls, rows)
                if (rows.isEmpty() || rows.last().q >= page.head) break
                at = cursor()
            }
            val before = unfinished.toSet()
            val open = begun()
            if (follow(calls, listOfNotNull(works.atHead(isAll = before.isNotEmpty())))) { unfinished.removeAll(before); unfinished.remove(open) }
            // For its end nothing is stored.
            places.look(since)
            isAtHead = true
            Drained.Whole
        } catch (_: QueuePlaces.OfBefore) {
            Drained.Failed(null)
        } catch (error: ServerError) {
            val refusal = error as? ServerError.Refused
            if (refusal?.code == ACK_AHEAD) {
                places.hear()
                places.forget()
            }
            Drained.Failed(refusal?.wait)
        }
    }

    /** [work] in line with the queue, for whoever has changed what its rows wait for. It is not about a place, so a queue that began anew only makes it begin again. */
    suspend fun goOn(calls: AccountCalls, work: RowWork) {
        val open = begun()
        gate.withLock { if (goesOn(calls, work)) unfinished.remove(open) }
    }

    private suspend fun goesOn(calls: AccountCalls, work: RowWork): Boolean {
        isAnswering = true
        while (true) try {
            places.forget()
            // What was read whole is not the queue of now.
            if (since != places.written) isAtHead = false
            since = places.written
            return follow(calls, listOf(work))
        } catch (_: QueuePlaces.OfBefore) {}
    }

    override suspend fun cursor(): ULong = places.committed().toULong()

    override suspend fun restart() {
        places.hear()
        places.forget()
    }

    override suspend fun take(calls: AccountCalls, row: QueueRow): Boolean = gate.withLock {
        if (!isAtHead) return false
        isAtHead = false
        isAnswering = true
        try {
            storeRows(calls, listOf(row))
            places.look(since)
        } catch (_: QueuePlaces.OfBefore) {
            return false
        } catch (_: ServerError) {
            return false
        }
        isAtHead = true
        true
    }

    override suspend fun told(event: StreamEvent) {
        if (event is StreamEvent.Meta) gate.withLock {
            if (isAtHead) try { pass(event.expiredThrough, event.retiredPrekeys) } catch (_: QueuePlaces.OfBefore) {}
        }
        listener.told(event)
    }

    override suspend fun connected(isAgain: Boolean) {
        // What the server did not hear the last time.
        stored.trySend(Unit)
        listener.connected(isAgain)
    }

    /** What is gone at the server, and prekeys that no new message uses. Said again with the next page if it is lost. */
    private suspend fun pass(expired: ULong, retired: List<RetiredPrekey>) {
        // Nearly every time there is nothing to write.
        if (retired.isEmpty() && expired <= cursor()) return
        val isMissing = places.write(since) { db ->
            val now = nowMs()
            for (each in retired) {
                // One that nobody can have made is passed.
                val id = try { each.prekey() } catch (_: MessagesRefusal) { continue }
                db.execute(
                    "UPDATE own_prekey SET state = max(state, 1), watermark = ?, retired_at = coalesce(retired_at, ?) WHERE prekey_id = ?",
                    arguments(each.watermark.toLong(), now, id.bytes),
                )
            }
            (places.committed(db) < expired.toLong()).also { if (it) places.commit(db, expired.toLong()) }
        }
        if (isMissing) withContext(NonCancellable) { listener.missed() }
    }

    /** Returns when all of [rows] are stored. Those before one that cannot be are stored also when this throws. */
    private suspend fun storeRows(calls: AccountCalls, rows: List<QueueRow>) {
        val all = rows.map { row ->
            row.q to try { works.of(row) } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                // Its turn is after those before it.
                RowWork { throw error }
            }
        }
        var from = 0
        var to = all.size
        var errands = 0
        while (from < all.size) {
            currentCoroutineContext().ensureActive()
            val row = rows[from]
            val said = try { batch(all.subList(from, to)) } catch (error: Exception) {
                note(row, error, isFiled = false)
                throw error
            }
            val end = when (said) {
                is Stored -> said
                is Stop -> {
                    // First those before it.
                    if (said.index > 0) { to = from + said.index; continue }
                    try {
                        // A row that is never content would ask the server without an end.
                        if (++errands > MOST_ERRANDS) throw ServerError.Unreadable()
                        said.errand.run(calls)
                        continue
                    } catch (error: Exception) {
                        val isFinal = error.isAboutTheRow
                        note(row, error, isFinal)
                        if (!isFinal) throw error
                        file(calls, all[from])
                    }
                }
            }
            for (each in rows.subList(from, from + end.count)) if (each is QueueRow.Unreadable) QueueFailures.note(each.q, each.kind, null, isFiled = true)
            from += end.count
            to = all.size
            errands = 0
            if (follow(calls, end.next)) end.open?.let(unfinished::remove)
        }
    }

    /**
     * It is about the row itself, and the next time ends the same: the server says that what the row needs is not there, or the store refuses its values. Anything else may pass (no network, a
     * full disk, a session to renew, a word that is not our server's), and the row waits.
     */
    private val Exception.isAboutTheRow get() = when (this) {
        is ServerError.Refused -> status == 404 && code == "not_found"
        is DatabaseException -> resultCode == ResultCode.CONSTRAINT || resultCode == ResultCode.MISMATCH || resultCode == ResultCode.TOOBIG
        else -> false
    }

    /** A row that is refused for good leaves what it can, and its place moves, so that those behind it go on. */
    private suspend fun file(calls: AccountCalls, row: Pair<ULong?, RowWork>): Stored {
        val said = batch(listOf(row.first to RowWork { row.second.refused(it); null }))
        if (said is Stop) try { said.errand.run(calls) } catch (error: Exception) { if (!error.isAboutTheRow) throw error }
        if (said is Stored) return said
        val last = batch(listOf(row.first to RowWork { row.second.dropped(it); null }))
        if (last is Stop) last.errand.run(calls)
        return last as Stored
    }

    private fun note(row: QueueRow, error: Exception, isFiled: Boolean) {
        if (error !is CancellationException && error !is StoreRetired) QueueFailures.note(row.q, if (row is QueueRow.Unknown) "unknown" else row.kind, error, isFiled)
    }

    /**
     * What rows left behind ([QueueBatch.then]), each in a transaction of its own, and refused for good as a row is ([file]). False: one of them has to be looked at again. One without an
     * answer has said in the store that it asks again.
     */
    private suspend fun follow(calls: AccountCalls, works: List<RowWork>): Boolean {
        var isWhole = true
        val open = ArrayDeque(works)
        while (open.isNotEmpty()) {
            val work = open.removeFirst()
            var how = WorkEnd.Cut
            try {
                var errands = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val end = batch(listOf(null to work))
                    if (end is Stored) { open.addAll(0, end.next); how = WorkEnd.Stored; break }
                    end as Stop
                    // Without the network a thousand of them would wait for a thousand answers. What failed here is no question.
                    if (!isAnswering && !end.isFailure) break
                    if (++errands > MOST_ERRANDS) { how = WorkEnd.Answered; break }
                    end.errand.run(calls)
                }
            } catch (error: Exception) {
                if (error.isTheEnd) throw error
                if (error.isAboutTheRow) try {
                    open.addAll(0, file(calls, null to work).next)
                    how = if (error is ServerError) WorkEnd.Answered else WorkEnd.Refused
                } catch (again: Exception) {
                    if (again.isTheEnd) throw again
                    isWhole = false
                } else if (error !is ServerError) isWhole = false else if (error.isOfAll) isAnswering = false else how = WorkEnd.Answered
            }
            work.ended(how)
        }
        return isWhole
    }

    /** Whoever drains has left, or the session or the queue is another one. */
    private val Exception.isTheEnd get() = this is CancellationException || this is StoreRetired || this is QueuePlaces.OfBefore

    private sealed interface End
    /** The first [count] rows are stored. [open]: the mark of [next] in [unfinished]. */
    private class Stored(val count: Int, val next: List<RowWork>, val open: Any?) : End
    /** At the row [index] the server must be asked. [isFailure]: or something failed there, and [errand] throws it. */
    private class Stop(val index: Int, val errand: Errand, val isFailure: Boolean = false) : End
    private class NotYet : Exception()

    /** One transaction, for all of [rows] or up to the first one that lets others go on. One without a place moves none. What is stored is also told, whoever has left meanwhile. When no place moves, nothing is written for it, and nobody has anything to acknowledge. */
    private suspend fun batch(rows: List<Pair<ULong?, RowWork>>): End = withContext(NonCancellable) {
        var at = NOWHERE
        var count = 0
        var errand: Errand? = null
        var hasMoved = false
        val batch = try {
            places.write(since, QueueBatch::wipes) { db ->
                val batch = QueueBatch(db, nowMs())
                val before = places.committed(db)
                var place = before
                count = 0
                for ((index, row) in rows.withIndex()) {
                    val (number, work) = row
                    val q = number?.toLong()
                    count = index + 1
                    // Here already.
                    if (q != null && q <= place) continue
                    at = index
                    errand = work.store(batch)
                    if (errand != null) throw NotYet()
                    if (q != null) place = q
                    // The next row may stand on what goes on now.
                    if (batch.next.isNotEmpty()) break
                }
                at = NOWHERE
                hasMoved = place > before
                if (hasMoved) places.commit(db, place)
                batch
            }
        } catch (error: QueuePlaces.OfBefore) {
            throw error
        } catch (error: Exception) {
            errand?.let { return@withContext Stop(at, it) }
            // It is about that row, and those before it are good. Without one it is the commit, for all of them.
            if (at != NOWHERE) return@withContext Stop(at, { throw error }, isFailure = true)
            throw error
        }
        // What a work that goes on by itself leaves is part of it.
        val open = if (batch.next.isEmpty() || rows.first().first == null) null else begun()
        if (hasMoved) { val _ = stored.trySend(Unit) }
        batch.tell()
        Stored(count, batch.next, open)
    }

    override suspend fun acknowledge(calls: AccountCalls): Boolean {
        for (signal in stored) {
            val isNew = try { places.acknowledge(calls) } catch (error: CancellationException) { throw error } catch (_: Exception) {
                // It comes again with the next batch and the next connect.
                false
            }
            if (!isNew) continue
            // It waits for no page and no row, and they not for it. They end when they look, or with whoever is told of this.
            try { places.forget() } catch (_: Exception) { currentCoroutineContext().ensureActive() }
            return true
        }
        return false
    }

    companion object {
        /** Bytes of one answer. The 200 largest rows are 4 MiB. */
        const val PAGE = 8 shl 20
        /**
         * How often one row may ask. All that it needs of the same kind it asks for at once, however many people it is about, so the kinds count: for the lists of some accounts one, and up
         * to four more for what the rule of keys needs to judge them. A chat that is new here needs most, 20: its commits, the lists of whoever signed them and the earlier ones, the chat itself,
         * what came after with the lists of whoever signed that and the earlier ones, and the lists of its members. So does a commit after a gap that puts this account back in.
         */
        const val MOST_ERRANDS = 25
        const val ACK_AHEAD = "ack_ahead"
        private const val NOWHERE = -1
    }
}
