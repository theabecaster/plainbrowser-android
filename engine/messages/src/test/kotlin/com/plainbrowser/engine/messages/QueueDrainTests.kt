package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.AnswerHead
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.EventStreamParser
import com.plainbrowser.core.messagescore.JSONObjectReader
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.StreamEvent
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** How the queue gets into the store and what the server hears of it (docs/messages-api.md §6; docs/plan/05, MS-051, 052 and 202). What a row means is not in here. */
class QueueDrainTests {
    private fun void(q: Int) = """{"kind":"void","q":$q,"at":5}"""
    private fun row(q: Int) = QueueRow.read(StrictJSON.parseWire(void(q).toByteArray()))
    private fun refusal(status: Int, code: String, wait: Int? = null) =
        ServerError.of(ApiAnswer(AnswerHead(status) { null }, """{"error":"$code","message":"m"${wait?.let { ""","retry_after_s":$it""" }.orEmpty()}}""".toByteArray()))

    /** The device's queue as the server keeps it: what was acknowledged is gone. */
    private inner class Server(rows: List<Int> = emptyList()) : AccountCalls {
        val asked = CopyOnWriteArrayList<String>()
        /** The highest place that was ever given. What is acknowledged goes, and this stays. */
        var head = rows.lastOrNull() ?: 0
        var rows = rows
            set(value) { field = value; head = value.lastOrNull() ?: 0 }
        var expired = 0
        var retired = ""
        /** Instead of the answer. */
        var says: (suspend (ApiCall) -> String?) = { null }
        var acked: ((Long) -> Unit) = { }

        /** Runs before the question is made, as long as a session waits before it sends, and again when the answer is here. */
        var waits: suspend () -> Unit = {}

        override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = answered(call).also { waits() }

        private suspend fun answered(call: (token: String) -> ApiCall): ApiAnswer {
            waits()
            val question = call("token")
            asked += "${question.method} ${question.path}" + question.body?.let { " ${it.decodeToString()}" }.orEmpty()
            val said = says(question) ?: if (question.method == "POST") {
                val through = JSONObjectReader(StrictJSON.parse(question.body!!)).int("through").toInt()
                acked(through.toLong())
                val top = head
                rows = rows.filter { it > through }
                head = top
                """{"acked_through":$through}"""
            } else {
                val after = question.path.substringAfter("after=").substringBefore('&').toInt()
                answer(after, question.path.substringAfter("limit=").toInt())
            }
            return ApiAnswer(AnswerHead(200) { null }, said.toByteArray())
        }

        /** A place that it never gave is no error here: the page is empty, and its head says it. */
        fun answer(after: Int, limit: Int = 200) = page(rows.filter { it > after }.take(limit))
        fun page(some: List<Int>) =
            """{"rows":[${some.joinToString(",", transform = ::void)}],"head":$head,"expired_through":$expired,"retired_prekeys":[$retired]}"""
        fun pages() = asked.filter { it.startsWith("GET") }.map { it.substringAfter("after=").substringBefore('&').toInt() }
    }

    /** Each row leaves its number in the store, unless [does] says otherwise. */
    private class Desk(val store: AccountStore) : RowWorks, QueueListener {
        val told = CopyOnWriteArrayList<String>()
        var does: (Int, QueueBatch) -> Errand? = { _, _ -> null }
        val tried = CopyOnWriteArrayList<Int>()
        /** What stands for it in the store. */
        var name: (QueueRow) -> ULong = QueueRow::q
        override suspend fun of(row: QueueRow) = RowWork { batch ->
            val q = row.q.toInt()
            tried += q
            batch.db.execute("INSERT INTO friend VALUES (?, 'h')", arguments("${name(row)}"))
            batch.afterwards { told += "stored $q" }
            does(q, batch)
        }
        override suspend fun missed() { told += "missed" }
        override suspend fun told(event: StreamEvent) { told += event.javaClass.simpleName }
        override suspend fun connected(isAgain: Boolean) { told += "connected $isAgain" }
        suspend fun stored() = store.read { db -> db.texts("SELECT account_id FROM friend").map { it!!.toInt() }.sorted() }
        suspend fun places() = store.read { db -> db.fetchOne("SELECT queue_committed, queue_acked FROM account") { it.long(0) to it.long(1) }!! }
    }

    private fun withDrain(body: suspend CoroutineScope.(QueueDrain, Desk) -> Unit) = withStore { messages ->
        messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
        val store = AccountStore(messages)
        val desk = Desk(store)
        coroutineScope { body(QueueDrain(store, desk, desk) { 1_000 }, desk) }
    }

    /** The acknowledgements of [server] while [body] runs. */
    private suspend fun QueueDrain.acking(server: AccountCalls, body: suspend () -> Unit) = coroutineScope {
        val acks = launch { val _ = failure { acknowledge(server) } }
        try { body() } finally { acks.cancelAndJoin() }
    }

    private suspend fun failure(body: suspend () -> Unit): Throwable? = try { body(); null } catch (error: Throwable) { error }

    @Test fun theQueueIsReadToItsHeadInPages() = withDrain { drain, desk ->
        val server = Server((1..450).toList())
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals(listOf(0, 200, 400), server.pages())
        assertEquals("GET /v1/queue?after=0&limit=200", server.asked.first())
        assertEquals((1..450).toList(), desk.stored())
        assertEquals((1..450).map { "stored $it" }, desk.told.toList())
        assertEquals(450uL, drain.cursor())
        // The next time begins where this one ended, and an empty page is the end too.
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals(450, server.pages().last())
        // One that ends exactly with a page needs no other.
        server.rows = (451..650).toList()
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals(listOf(0, 200, 400, 450, 450), server.pages())
    }

    /** The server says that a page ascends. One that does not is put in order: what stands behind a later row would be acknowledged with it, unread. */
    @Test fun aRowCountsOnceAndNeverAfterALaterOne() = withDrain { drain, desk ->
        val server = Server((1..6).toList())
        server.says = { if (it.method == "GET") server.page(listOf(2, 2, 6, 5, 3, 6)) else null }
        assertNull(failure { assertEquals(Drained.Whole, drain.drain(server)) })
        assertEquals(listOf(2, 3, 5, 6), desk.stored())
        assertEquals(listOf(2, 3, 5, 6), desk.tried.toList())
        assertEquals(1, server.asked.size, "the head is where its highest place is")
        assertTrue(drain.take(server, row(6)))
        assertTrue(drain.take(server, row(4)))
        assertTrue(drain.take(server, row(9)))
        assertEquals(listOf(2, 3, 5, 6, 9), desk.stored())
        assertEquals(9uL, drain.cursor())
    }

    /** What a row does and its place are one: a batch that breaks leaves the rows before it, and of the one that broke nothing, its line of a notification included. */
    @Test fun aRowThatCannotBeStoredStopsAllAfterIt() = withDrain { drain, desk ->
        val server = Server((1..9).toList())
        var isBroken = true
        desk.does = { q, batch ->
            val _ = RowLedger(batch.db, 1).intend("chat", RowPlace(q.toLong(), RowStage.WORDS), null, false, 0)
            check(q != 5 || !isBroken) { "broken" }
            null
        }
        val seen = suspend { desk.store.read { RowLedger(it, 1).line("chat")?.wanted?.seq } }
        repeat(2) {
            assertEquals("broken", failure { val _ = drain.drain(server) }?.message)
            assertEquals(listOf(1, 2, 3, 4), desk.stored())
            assertEquals(4L, seen())
            assertEquals(4uL, drain.cursor())
        }
        assertEquals((1..4).map { "stored $it" }, desk.told.toList())
        assertFalse(5 < desk.tried.max(), "none is looked at after it")
        isBroken = false
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals((1..9).toList(), desk.stored())
        assertEquals(9L, seen())
    }

    /** Reading a row may fail too: its turn is after those before it. */
    @Test fun aRowThatCannotBeReadStopsOnlyThoseAfterIt() = withDrain { _, desk ->
        val drain = QueueDrain(desk.store, { row -> if (row.q == 3uL) error("unread") else desk.of(row) }, desk) { 0 }
        assertEquals("unread", failure { val _ = drain.drain(Server((1..5).toList())) }?.message)
        assertEquals(listOf(1, 2), desk.stored())
    }

    /** A row whose own content is refused is passed, alone. Any other failure may pass, and the row waits with those after it. */
    @Test fun onlyWhatIsAboutTheRowFilesIt() {
        fun disk(code: Int) = DatabaseException(code)
        val final = listOf(refusal(404, "not_found"), disk(ResultCode.CONSTRAINT), disk(ResultCode.CONSTRAINT or (8 shl 8)), disk(ResultCode.MISMATCH), disk(ResultCode.TOOBIG))
        val passing = listOf(
            refusal(404, "http_404"), refusal(400, "not_found"), refusal(401, "session_invalid"), refusal(403, "account_banned"), refusal(426, "upgrade_required"), refusal(429, "rate_limited"),
            refusal(503, "unavailable"), ServerError.Unreadable(), IllegalStateException("content"),
            disk(ResultCode.FULL), disk(ResultCode.BUSY), disk(ResultCode.LOCKED), disk(ResultCode.IOERR), disk(ResultCode.ERROR), disk(ResultCode.NOMEM), disk(ResultCode.READONLY),
        )
        for ((error, isFinal) in final.map { it to true } + passing.map { it to false }) for (asks in listOf(false, true)) withDrain { drain, desk ->
            desk.does = { q, _ -> if (q != 3) null else if (asks) Errand { throw error } else throw error }
            val said = try { drain.drain(Server((1..5).toList())) } catch (_: Exception) { null }
            assertEquals(if (isFinal) listOf(1, 2, 4, 5) else listOf(1, 2), desk.stored(), "$error $asks")
            assertEquals(isFinal, said == Drained.Whole, "$error $asks")
            assertEquals(if (isFinal) 5uL else 2uL, drain.cursor(), "$error $asks")
        }
    }

    /** What stays of a row that is refused for good needs the disk too. When that is full for now, the row waits as any other does. */
    @Test fun whatIsLeftOfARowWaitsForTheDisk() = withDrain { _, desk ->
        var left: () -> Unit = { throw DatabaseException(ResultCode.FULL) }
        val works = RowWorks { row ->
            val work = desk.of(row)
            object : RowWork by work {
                override fun store(batch: QueueBatch) = if (row.q == 3uL) throw DatabaseException(ResultCode.CONSTRAINT) else work.store(batch)
                override fun refused(batch: QueueBatch) = left()
            }
        }
        val drain = QueueDrain(desk.store, works, desk) { 1_000 }
        val server = Server((1..5).toList())
        assertTrue(failure { val _ = drain.drain(server) } is DatabaseException)
        assertEquals(listOf(1, 2) to 2uL, desk.stored() to drain.cursor())
        left = { throw DatabaseException(ResultCode.CONSTRAINT) }
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals(listOf(1, 2, 4, 5) to 5uL, desk.stored() to drain.cursor())
    }

    /** All that waits is looked at when the queue is read for the first time, and after something that goes on by itself did not run to its end. Else only what is asked for again. */
    @Test fun whatDidNotRunToItsEndIsLookedAtAgain() = withDrain { _, desk ->
        val looks = ArrayList<Boolean>()
        var head: () -> Errand? = { null }
        val works = object : RowWorks by desk { override fun atHead(isAll: Boolean) = RowWork { looks += isAll; head() } }
        val drain = QueueDrain(desk.store, works, desk) { 1_000 }
        val server = Server(listOf(1))
        suspend fun looked(): List<Boolean> {
            looks.clear()
            repeat(2) { assertEquals(Drained.Whole, drain.drain(server)) }
            return looks.toList()
        }
        assertEquals(listOf(true, false), looked())
        val ends = listOf<Pair<Exception, Boolean>>(
            ServerError.NoAnswer() to false, refusal(404, "not_found") to false, DatabaseException(ResultCode.CONSTRAINT) to false,
            DatabaseException(ResultCode.FULL) to true, IllegalStateException() to true, CancellationException("gone") to true,
        )
        var q = 1
        for ((error, isLeft) in ends) for (asks in listOf(false, true)) for (depth in 1..2) {
            val fails = RowWork { if (asks) Errand { throw error } else throw error }
            desk.does = { _, batch -> batch.then(if (depth == 1) fails else RowWork { it.then(fails); null }); null }
            server.rows += ++q
            looks.clear()
            val _ = failure { val _ = drain.drain(server) }
            desk.does = { _, _ -> null }
            assertEquals(if (error is CancellationException) emptyList() else listOf(isLeft), looks, "$error $asks $depth")
            assertEquals(q.toULong(), drain.cursor(), "$error $asks $depth: the row stands")
            // Whoever left did not come to the end of the queue. All others did, and that look was one of all.
            assertEquals(listOf(error is CancellationException, false), looked(), "$error $asks $depth")
            // The same for a work that no row brought.
            val _ = failure { drain.goOn(server, if (depth == 1) fails else RowWork { it.then(fails); null }) }
            assertEquals(listOf(isLeft, false), looked(), "$error $asks $depth")
            // And for the look itself.
            head = { if (asks) Errand { throw error } else throw error }
            val _ = failure { val _ = drain.drain(server) }
            head = { null }
            assertEquals(listOf(isLeft, false), looked(), "$error $asks $depth")
        }
    }

    /** A place that cannot be read is no place 0: nothing is asked for from there, and nothing stored. */
    @Test fun aPlaceThatCannotBeReadIsNotTheBeginning() {
        val values = listOf("'bad'", "'7'", "''", "1.5", "-1", "9007199254740992", "x'03'")
        for (way in listOf("DELETE FROM account", "ALTER TABLE account RENAME TO elsewhere") + values.map { "UPDATE account SET queue_committed = $it" }) withDrain { drain, desk ->
            assertEquals(Drained.Whole, drain.drain(Server(listOf(1, 2, 3))))
            desk.store.write { it.execute(way) }
            // A number that is written as text is one for this column.
            if ("'7'" in way) return@withDrain assertEquals(7uL, drain.cursor())
            val server = Server(listOf(1, 2, 3))
            desk.told.clear()
            // Before the reading: that ends where a row of the stream would count.
            assertTrue(failure { val _ = drain.take(server, row(4)) } != null, way)
            assertTrue(failure { val _ = drain.drain(server) } != null, way)
            assertTrue(failure { val _ = QueuePlaces(desk.store).acknowledge(server) } != null, way)
            assertEquals(emptyList<String>() to listOf(1, 2, 3), server.asked.toList() to desk.stored(), way)
            assertEquals(emptyList<String>(), desk.told.toList(), way)
        }
        for (value in values - "'7'") withDrain { drain, desk ->
            assertEquals(Drained.Whole, drain.drain(Server(listOf(1))))
            desk.store.write { it.execute("UPDATE account SET queue_acked = $value") }
            val server = Server(listOf(1))
            assertTrue(failure { val _ = QueuePlaces(desk.store).acknowledge(server) } != null, value)
            assertEquals(emptyList<String>(), server.asked.toList(), value)
        }
    }

    /** One that goes on by itself and is refused for good ends as a row does. While what is left of it cannot be written, it is looked at again. */
    @Test fun whatGoesOnAndIsRefusedLeavesWhatItCan() = withDrain { _, desk ->
        val looks = ArrayList<Boolean>()
        val works = object : RowWorks by desk { override fun atHead(isAll: Boolean) = RowWork { looks += isAll; null } }
        val drain = QueueDrain(desk.store, works, desk) { 1_000 }
        val server = Server(listOf(1))
        assertEquals(Drained.Whole, drain.drain(server))
        for (error in listOf(refusal(404, "not_found"), DatabaseException(ResultCode.CONSTRAINT))) for (full in listOf(false, true)) for (asks in listOf(false, true)) {
            var refused = 0
            val work = object : RowWork {
                override fun store(batch: QueueBatch): Errand? = if (asks) Errand { throw error } else throw error
                override fun refused(batch: QueueBatch) { refused++; if (full) throw DatabaseException(ResultCode.FULL) }
            }
            drain.goOn(server, work)
            looks.clear()
            assertEquals(Drained.Whole, drain.drain(server))
            assertEquals(1 to listOf(full), refused to looks.toList(), "$error, $full, $asks")
        }
    }

    /** A person says yes, and whoever wanted to go on with it leaves while the queue is read: it is not forgotten. */
    @Test fun whatNeverBeganIsLookedAt() = withDrain { _, desk ->
        val looks = ArrayList<Boolean>()
        val works = object : RowWorks by desk { override fun atHead(isAll: Boolean) = RowWork { looks += isAll; null } }
        val drain = QueueDrain(desk.store, works, desk) { 1_000 }
        val server = Server(listOf(1))
        assertEquals(Drained.Whole, drain.drain(server))
        val go = CompletableDeferred<Unit>()
        server.waits = { go.await() }
        val reads = async(start = CoroutineStart.UNDISPATCHED) { drain.drain(server) }
        val goes = launch(start = CoroutineStart.UNDISPATCHED) { drain.goOn(server, RowWork { error("it does not begin") }) }
        goes.cancelAndJoin()
        go.complete(Unit)
        assertEquals(Drained.Whole, reads.await())
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals(listOf(true, true, false), looks)
    }

    /** The disk refuses the commit itself. */
    @Test fun aBatchThatDoesNotCommitLeavesNothing() = withDrain { drain, desk ->
        desk.store.write { it.execute("CREATE TRIGGER no BEFORE UPDATE OF queue_committed ON account BEGIN SELECT RAISE(ABORT, 'full'); END") }
        assertTrue(failure { val _ = drain.drain(Server((1..200).toList())) } != null)
        assertEquals(emptyList<Int>(), desk.stored())
        assertEquals(200, desk.tried.size, "and it is not tried in ever smaller parts")
        assertEquals(emptyList<String>(), desk.told.toList())
        desk.store.write { it.execute("DROP TRIGGER no") }
        assertEquals(Drained.Whole, drain.drain(Server((1..200).toList())))
        assertEquals((1..200).toList(), desk.stored())
    }

    /** The network is asked between two transactions, never in one. What the row had written by then is gone, and it begins again. */
    @Test fun aRowMayAskTheServerFirst() = withDrain { drain, desk ->
        val server = Server((1..6).toList())
        val known = mutableSetOf<Int>()
        desk.does = { q, _ ->
            if (q !in listOf(1, 4, 5) || q in known) null else Errand { calls ->
                assertEquals((1 until q).toList(), desk.stored(), "those before it are stored, and it is not")
                // Would wait for itself inside a transaction.
                withTimeout(5.seconds) { desk.store.write { it.execute("INSERT INTO engine_value VALUES (?, x'00')", arguments("asked $q")) } }
                val _ = calls.ask { ApiCall("GET", "/v1/queue?after=0&limit=0", it) }
                known += q
            }
        }
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals((1..6).toList(), desk.stored())
        assertEquals((1..6).map { "stored $it" }, desk.told.toList(), "each is told once")
    }

    @Test fun anErrandThatFailsLeavesTheRow() = withDrain { drain, desk ->
        val server = Server((1..5).toList())
        var error: ServerError = refusal(429, "rate_limited", 7)
        desk.does = { q, _ -> if (q == 3) Errand { throw error } else null }
        assertEquals(Drained.Failed(7.seconds), drain.drain(server))
        assertEquals(listOf(1, 2), desk.stored())
        error = ServerError.NoAnswer()
        assertEquals(Drained.Failed(null), drain.drain(server))
        assertEquals(2uL, drain.cursor())
        desk.does = { q, _ -> if (q == 6) Errand { throw error } else null }
        assertEquals(Drained.Whole, drain.drain(server))
        assertFalse(drain.take(server, row(6)))
        assertEquals(5uL, drain.cursor())
    }

    /** A row that is content with no answer must not keep the radio awake. The count is each row's own. */
    @Test fun aRowThatAsksWithoutAnEndIsLeft() = withDrain { drain, desk ->
        var errands = 0
        desk.does = { q, _ -> if (q == 2) Errand { errands++ } else null }
        assertEquals(Drained.Failed(null), drain.drain(Server(listOf(1, 2, 3))))
        assertEquals(QueueDrain.MOST_ERRANDS, errands)
        assertEquals(listOf(1), desk.stored())
        val asked = mutableMapOf<Int, Int>()
        desk.does = { q, _ -> if (asked.getOrDefault(q, 0) == QueueDrain.MOST_ERRANDS) null else Errand { val _ = asked.merge(q, 1, Int::plus) } }
        assertEquals(Drained.Whole, drain.drain(Server(listOf(1, 2, 3))))
        assertEquals(listOf(1, 2, 3), desk.stored())
    }

    /** The server deletes what is acknowledged. */
    @Test fun onlyWhatIsStoredIsAcknowledged() = withDrain { drain, desk ->
        val server = Server((1..450).toList())
        val heard = CopyOnWriteArrayList<Pair<Long, Long>>()
        server.acked = { through -> heard += through to runBlocking { desk.places().first } }
        drain.acking(server) {
            assertEquals(Drained.Whole, drain.drain(server))
            until("the head is acknowledged") { heard.lastOrNull()?.first == 450L }
            desk.does = { q, _ -> if (q == 453) error("broken") else null }
            for (q in 451..453) assertEquals(q < 453, failure { check(drain.take(server, row(q))) } == null)
            until("the last good row") { heard.last().first == 452L }
        }
        assertTrue(heard.all { (through, committed) -> through <= committed }, "$heard")
        assertEquals(heard.map { it.first }.distinct(), heard.map { it.first }, "and once")
        assertEquals("""POST /v1/queue/ack {"through":452}""", server.asked.last { it.startsWith("POST") })
        assertEquals(452L to 452L, desk.places())
        assertEquals(emptyList<Int>(), server.rows)
    }

    /** It is silent when it fails, and comes again with the next batch and the next connection. */
    @Test fun anAcknowledgementThatFailsComesAgain() = withDrain { drain, desk ->
        val server = Server((1..3).toList())
        val answers = ArrayDeque(listOf<() -> String?>(
            { throw ServerError.NoAnswer() }, { throw refusal(500, "x") }, { "{}" }, { throw refusal(403, "x") }, { null },
        ))
        var acks = 0
        server.says = { if (it.method == "POST") { acks++; answers.removeFirst()() } else null }
        drain.acking(server) {
            assertEquals(Drained.Whole, drain.drain(server))
            until("the first") { acks == 1 }
            assertEquals(3L to 0L, desk.places())
            for (count in 2..5) { drain.connected(true); until("$count") { acks == count } }
            until("it is written down") { runBlocking { desk.places() } == 3L to 3L }
            // Nothing is owed now.
            drain.connected(true)
            assertEquals(Drained.Whole, drain.drain(server))
            assertTrue(drain.take(server, row(4)))
            answers += { null }
            until("the next row") { runBlocking { desk.places() } == 4L to 4L }
        }
        assertEquals(6, acks)
    }

    /** A slow server holds up no row, and what came meanwhile is acknowledged at once. */
    @Test fun rowsDoNotWaitForAnAcknowledgement() = withDrain { drain, desk ->
        val server = Server(listOf(1))
        val go = CompletableDeferred<Unit>()
        server.says = { if (it.method == "POST") go.await(); null }
        drain.acking(server) {
            assertEquals(Drained.Whole, drain.drain(server))
            until("it asks") { server.asked.size == 2 }
            for (q in 2..9) assertTrue(drain.take(server, row(q)))
            assertEquals((1..9).toList(), desk.stored())
            go.complete(Unit)
            until("all") { runBlocking { desk.places().second } == 9L }
        }
        assertEquals(listOf(1, 9).map { """POST /v1/queue/ack {"through":$it}""" }, server.asked.filter { it.startsWith("POST") })
    }

    /**
     * One that is on its way when the queue begins anew would delete rows of the next one, which nobody has: nothing of that queue is read before it has come back. The rows
     * that the server deletes are looked at in that moment, and the answer to the old one moves nothing in the new queue.
     */
    @Test fun anAcknowledgementNeverReachesTheNextQueue() = withDrain { drain, desk ->
        for (isRefused in listOf(false, true)) {
            desk.store.write { it.execute("DELETE FROM friend"); it.execute("UPDATE account SET queue_committed = 0, queue_acked = 0") }
            val server = Server(listOf(1, 2))
            val go = CompletableDeferred<Unit>()
            val lost = mutableListOf<Int>()
            server.acked = { through -> val there = runBlocking { desk.stored() }; lost += server.rows.filter { it <= through && it !in there } }
            server.says = { if (it.method == "POST" && !go.isCompleted) { go.await(); if (isRefused) throw refusal(400, "ack_ahead") else null } else null }
            drain.acking(server) {
                assertEquals(Drained.Whole, drain.drain(server))
                until("it asks") { server.asked.size == 2 }
                val anew = launch(start = CoroutineStart.UNDISPATCHED) { drain.restart() }
                val next = launch { anew.join(); desk.store.write { it.execute("DELETE FROM friend") }; server.rows = (1..3).toList(); assertEquals(Drained.Whole, drain.drain(server)) }
                // It would be done by now if it did not wait.
                val early = withTimeoutOrNull(200) { next.join() }
                assertNull(early, "the next queue came before the end of the old one")
                assertEquals(0L to 0L, desk.places(), "that it begins anew is written at once")
                assertTrue(go.complete(Unit))
                next.join()
                until("the new one is acknowledged") { runBlocking { desk.places() } == 3L to 3L }
            }
            assertEquals(emptyList<Int>(), lost)
            assertEquals(listOf(2, 3).map { """POST /v1/queue/ack {"through":$it}""" }, server.asked.filter { it.startsWith("POST") })
        }
    }

    /** The queue begins anew, and the answer to the acknowledgement is the first to say so: all of it is read again, though the stream is up and brings nothing. */
    @Test fun anAcknowledgementAheadBeginsAnew() = withDrain { drain, desk ->
        val acks = CopyOnWriteArrayList<String>()
        val server = Loopback { asked ->
            when (asked.path) {
                "/v1/queue" -> say(200, Server(if (acks.isEmpty()) listOf(1, 2, 7) else listOf(1, 2, 3)).answer(asked.query("after")!!.toInt()))
                "/v1/events" -> { begin(); piece(": hb\n"); hold() }
                "/v1/queue/ack" -> {
                    acks += asked.body.decodeToString()
                    if (acks.size == 1) { runBlocking { desk.store.write { it.execute("DELETE FROM friend") } }; say(400, """{"error":"ack_ahead","message":"m"}""") }
                    else say(200, """{"acked_through":3}""")
                }
                else -> say(200, """{"state":"active"}""")
            }
        }
        server.use {
            Phone(server.server, Vault(saved()), drain).use { phone ->
                phone.messages.start()
                phone.messages.setActive(true)
                until({ "the new queue: ${runBlocking { desk.stored() to desk.places() }}" }) { runBlocking { desk.places() } == 3L to 3L }
                assertEquals(listOf(1, 2, 3), desk.stored())
                assertEquals(listOf("""{"through":7}""", """{"through":3}"""), acks.toList())
                until("the stream again") { phone.connection == ConnectionState.CONNECTED && server.asked.last { it.path == "/v1/events" }.query("after") == "3" }
            }
        }
        assertEquals(emptyList<Throwable>(), server.faults)
    }

    /** The new queue has grown past the old place, so the server would answer a question from there without a word of it. */
    private suspend fun Server.growsAnew(desk: Desk) {
        desk.store.write { it.execute("DELETE FROM friend") }
        rows = (1..5).toList()
        says = { null }
        asked.clear()
    }

    /** Every way in which the phone hears that the queue began anew, while the disk refuses to write that down: until it is written nothing is read and nothing acknowledged. */
    @Test fun aNewBeginningThatTheDiskRefusesIsNotForgotten() = withDrain { _, desk ->
        val ways = mapOf<String, suspend (QueueDrain, Server) -> Unit>(
            "an acknowledgement" to { drain, server -> assertEquals(true, withTimeoutOrNull(10.seconds) { drain.acknowledge(server) }) },
            "a page" to { drain, server -> assertTrue(failure { val _ = drain.drain(server) } != null) },
            "an empty page" to { drain, server -> server.says = { null }; server.rows = listOf(1); assertTrue(failure { val _ = drain.drain(server) } != null) },
            "the stream" to { drain, _ -> assertTrue(failure { drain.restart() } != null) },
        )
        for ((way, hears) in ways) {
            desk.store.write { it.execute("DELETE FROM friend"); it.execute("UPDATE account SET queue_committed = 0, queue_acked = 0") }
            val drain = QueueDrain(desk.store, desk, desk) { 1_000 }
            val server = Server(listOf(1, 2))
            assertEquals(Drained.Whole, drain.drain(server))
            desk.store.write { it.execute("CREATE TRIGGER no BEFORE UPDATE ON account WHEN NEW.queue_committed = 0 BEGIN SELECT RAISE(ABORT, 'full'); END") }
            server.says = { throw refusal(400, "ack_ahead") }
            hears(drain, server)
            server.growsAnew(desk)
            server.expired = 4
            drain.acking(server) {
                drain.connected(true)
                assertTrue(failure { val _ = drain.drain(server) } != null, way)
                assertFalse(drain.take(server, row(6)), way)
                val meta = EventStreamParser().feed("event: meta\ndata: {\"head\":5,\"expired_through\":4,\"retired_prekeys\":[],\"generation\":1}\n\n".toByteArray()).single()
                drain.told(meta)
                assertNull(withTimeoutOrNull(100) { until("nothing") { server.asked.isNotEmpty() } }, "$way: ${server.asked}")
                assertEquals(2L to 0L, desk.places(), way)
                desk.store.write { it.execute("DROP TRIGGER no") }
                server.expired = 0
                assertEquals(Drained.Whole, drain.drain(server), way)
                assertEquals((1..5).toList(), desk.stored(), way)
                assertEquals(0, server.pages().first(), way)
                until("$way: all are acknowledged") { runBlocking { desk.places() } == 5L to 5L }
            }
        }
    }

    /** After a restore the queue ends before this phone's place. The page is empty, and only its head says so: nothing of it counts, and nothing is acknowledged before all is read again. */
    @Test fun aHeadBeforeThePlaceIsANewQueue() = withDrain { drain, desk ->
        val server = Server((1..9).toList())
        assertEquals(Drained.Whole, drain.drain(server))
        desk.store.write { it.execute("DELETE FROM friend") }
        server.rows = (1..7).toList()
        server.expired = 20
        desk.told.clear()
        assertEquals(Drained.Failed(null), drain.drain(server))
        assertEquals(0L to 0L, desk.places())
        assertEquals(emptyList<String>(), desk.told.toList())
        // It has caught up before anybody asks again.
        server.expired = 0
        server.rows = (1..11).toList()
        drain.acking(server) {
            assertEquals(Drained.Whole, drain.drain(server))
            until("all are acknowledged") { runBlocking { desk.places() } == 11L to 11L }
        }
        assertEquals((1..11).toList(), desk.stored())
    }

    /** Whoever asks for what is behind a place gets nothing that is before it: such a page is no answer, and nothing of it counts. */
    @Test fun aPageWithARowFromBeforeIsNoAnswer() = withDrain { drain, desk ->
        val server = Server((1..3).toList())
        assertEquals(Drained.Whole, drain.drain(server))
        server.rows = (1..6).toList()
        for (wrong in listOf(listOf(3, 4, 5, 6), listOf(4, 2, 6))) {
            server.says = { server.page(wrong) }
            assertEquals(Drained.Failed(null), drain.drain(server))
            assertEquals(3L to 0L, desk.places())
        }
        server.says = { null }
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals((1..6).toList(), desk.stored())
    }

    /** The word is about the queue and not about who is signed in: the next session of the account knows it too. */
    @Test fun theNextSessionKnowsThatTheQueueBeganAnew() = withStore { messages ->
        messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
        fun session() = Desk(AccountStore(messages)).let { it to QueueDrain(it.store, it, it) { 1_000 } }
        val (before, drain) = session()
        val server = Server(listOf(1, 2))
        assertEquals(Drained.Whole, drain.drain(server))
        messages.write { it.execute("CREATE TRIGGER no BEFORE UPDATE ON account WHEN NEW.queue_committed = 0 BEGIN SELECT RAISE(ABORT, 'full'); END") }
        assertTrue(failure { drain.restart() } != null)
        before.store.retire()
        messages.write { it.execute("DROP TRIGGER no") }
        val (desk, next) = session()
        server.growsAnew(desk)
        assertEquals(Drained.Whole, next.drain(server))
        assertEquals((1..5).toList(), desk.stored())
    }

    /** An acknowledgement hears it while something else is asked: neither the end of the queue nor a row of the stream counts then. */
    @Test fun theWordCountsAfterEachWait() {
        for (whose in listOf("the head", "a row", "what goes on after a row", "a page", "an empty page", "a page after rows that are gone")) withStore { messages ->
            messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
            val desk = Desk(AccountStore(messages))
            val server = Server(listOf(1, 2))
            var asks: Errand? = null
            // Behind an empty page there may be nothing to do that would look at it.
            val works = object : RowWorks by desk { override fun atHead(isAll: Boolean) = if (whose == "an empty page") null else RowWork { asks.also { asks = null } } }
            val drain = QueueDrain(desk.store, works, desk) { 1_000 }
            assertEquals(Drained.Whole, drain.drain(server))
            val word = suspend {
                server.says = { if (it.method == "POST") throw refusal(400, "ack_ahead") else null }
                val acks = CoroutineScope(currentCoroutineContext()).launch(start = CoroutineStart.UNDISPATCHED) { val _ = drain.acknowledge(server) }
                until("the word") { server.asked.any { it.startsWith("POST") } }
                val _ = withTimeoutOrNull(100) { acks.join() }
                acks.cancel()
            }
            when (whose) {
                "the head" -> {
                    asks = Errand { word() }
                    assertEquals(Drained.Failed(null), drain.drain(server))
                }
                "a row" -> {
                    var isFirst = true
                    desk.does = { _, _ -> if (isFirst) Errand { isFirst = false; word() } else null }
                    desk.told.clear()
                    assertFalse(drain.take(server, row(3)))
                    assertEquals(listOf(1, 2), desk.stored(), "no row of the old queue is stored after the word")
                    assertEquals(emptyList<String>(), desk.told.toList())
                    assertEquals(0L to 0L, desk.places())
                }
                "what goes on after a row" -> {
                    desk.does = { _, batch -> batch.then { Errand { word(); throw ServerError.NoAnswer() } }; null }
                    assertFalse(drain.take(server, row(3)))
                    assertEquals(0L to 0L, desk.places())
                    desk.does = { _, _ -> null }
                }
                else -> {
                    if (whose == "a page") server.rows = (1..300).toList()
                    if (whose == "a page after rows that are gone") { server.rows = (6..9).toList(); server.expired = 5 }
                    var isFirst = true
                    server.says = { if (isFirst) { isFirst = false; word() }; null }
                    desk.told.clear()
                    assertEquals(Drained.Failed(null), drain.drain(server), whose)
                    assertEquals(listOf(1, 2), desk.stored(), "nothing of the page counts")
                    assertEquals(emptyList<String>(), desk.told.toList())
                    assertEquals(0L to 0L, desk.places(), whose)
                    server.expired = 0
                }
            }
            server.growsAnew(desk)
            assertEquals(Drained.Whole, drain.drain(server), whose)
            assertEquals((1..5).toList(), desk.stored(), whose)
        }
    }

    /**
     * The word comes at each moment there is: before and after each question, while a row is opened, and inside each transaction. What was stored before it stays, and nothing of that queue is
     * stored, told or acknowledged after it. Then the new queue is read from its first row.
     */
    @Test fun theWordCountsAtEveryMoment() {
        var moments = 0
        var moment = 0
        val wrong = ArrayList<String>()
        do withStore { messages ->
            messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
            messages.write { it.execute("INSERT INTO own_prekey (prekey_id, public_key, not_before, not_after, state, delete_by) VALUES (x'${"01".repeat(16)}', x'00', 0, 1, 0, 9)") }
            coroutineScope {
                val desk = Desk(AccountStore(messages))
                class There(val rows: List<Int>, val prekey: Long?, val places: Pair<Long, Long>)
                // On a thread of its own: some of these moments are inside a transaction, which may not wait for the store.
                fun there() = CompletableFuture.supplyAsync { runBlocking { There(desk.stored(), desk.store.read { it.long("SELECT state FROM own_prekey") }, desk.places()) } }.get()
                var was: There? = null
                var drain: QueueDrain? = null
                val server = Server((3..6).toList())
                var asked = 0
                var tried = 0
                var name = ""
                val words = CopyOnWriteArrayList<Thread>()
                moments = 0
                val passes = { at: String ->
                    if (moments++ == moment) {
                        name = at
                        was = there()
                        asked = server.asked.size
                        tried = desk.tried.size
                        val before = desk.store.beginning.heard
                        words += thread { runBlocking { checkNotNull(drain).restart() } }
                        while (desk.store.beginning.heard == before) Thread.onSpinWait()
                    }
                }
                server.waits = { passes("a question") }
                server.expired = 2
                server.retired = """{"prekey_id":"${Base64URL.encode(ByteArray(16) { 1 })}","watermark":2}"""
                desk.does = { _, _ -> passes("a row's transaction"); null }
                val works = object : RowWorks by desk { override suspend fun of(row: QueueRow) = desk.of(row).also { passes("a row that is opened") } }
                drain = QueueDrain(desk.store, works, desk) { passes("the clock in a transaction"); 1_000 }
                val _ = drain.drain(server)
                val _ = drain.take(server, row(7))
                drain.told(EventStreamParser().feed("event: meta\ndata: {\"head\":9,\"expired_through\":9,\"retired_prekeys\":[],\"generation\":1}\n\n".toByteArray()).single())
                val acks = launch(start = CoroutineStart.UNDISPATCHED) { val _ = drain.acknowledge(server) }
                val _ = withTimeoutOrNull(if (was == null) 5_000 else 50) { until("the acknowledgement") { was != null || runBlocking { desk.places() } == 9L to 9L } }
                acks.cancelAndJoin()
                val before = was
                if (before != null) {
                    words.forEach { it.join(10_000) }
                    val now = there()
                    fun same(what: String, expected: Any?, actual: Any?) { if (expected != actual) wrong += "$moment, $name: $what: $actual and not $expected" }
                    same("places", 0L to 0L, now.places)
                    same("stored", before.rows, now.rows)
                    same("prekey", before.prekey, now.prekey)
                    same("told", before.rows.map { "stored $it" }, desk.told.filter { it.startsWith("stored") })
                    if ("transaction" !in name) same("tried after it", tried, desk.tried.size)
                    if (before.places.first < 2) same("missed", false, "missed" in desk.told)
                    same("acknowledged after it", emptyList<String>(), server.asked.drop(asked).filter { it.startsWith("POST") })
                    server.waits = {}
                    server.expired = 0
                    server.retired = ""
                    server.growsAnew(desk)
                    assertEquals(Drained.Whole, drain.drain(server))
                    assertEquals((1..5).toList(), desk.stored(), "$moment")
                }
            }
        } while (moment++ < moments)
        assertEquals("", wrong.joinToString("\n"))
        assertTrue(moments > 15, "$moments")
    }

    /** One writer for all: while a person's tap is being stored, no transaction of the queue is under way, and the places are written nowhere but in [QueuePlaces] and with a new device. */
    @Test fun theQueueHasOneWayIntoTheStore() = withDrain { drain, desk ->
        assertEquals(Drained.Whole, drain.drain(Server(listOf(1, 2))))
        var isTapped = false
        val began = CompletableDeferred<Unit>()
        val end = CountDownLatch(1)
        val order = CopyOnWriteArrayList<String>()
        desk.does = { q, _ -> order += "row $q, $isTapped"; null }
        coroutineScope {
            val tap = launch(Dispatchers.IO) { desk.store.write { began.complete(Unit); val _ = end.await(10, TimeUnit.SECONDS); isTapped = true; order += "tap" } }
            began.await()
            val row = launch(Dispatchers.IO) { val _ = drain.take(Server(), row(3)) }
            assertNull(withTimeoutOrNull(100) { row.join() })
            assertEquals(emptyList<String>(), order.toList())
            end.countDown()
            tap.join(); row.join()
        }
        assertEquals(listOf("tap", "row 3, true"), order.toList())
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.size > 20)
        fun having(text: Regex) = sources.filter { text.containsMatchIn(it.readText()) }.map { it.name }.toSet()
        assertEquals(setOf("QueuePlaces.kt"), having(Regex("queue_(committed|acked) *= *(max|0)|queue_(committed|acked) = excluded")))
        // It goes back in one place, and there the queue is counted.
        val back = sources.associate { it.name to Regex("queue_(committed|acked) *= *0").findAll(it.readText()).count() }.filterValues { it > 0 }
        assertEquals(mapOf("QueuePlaces.kt" to 2), back)
        assertEquals(emptySet<String>(), having(Regex("(DELETE FROM|REPLACE INTO|DROP TABLE) account\\b")))
        assertEquals(setOf("MessagesStore.kt"), having(Regex("""DatabaseFile\(""")))
        // The drain has no store of its own.
        assertFalse(Regex("va[lr] store\\b").containsMatchIn(sources.single { it.name == "QueueDrain.kt" }.readText()))
    }

    /** Nearly every time that Plain comes to the front there is nothing new: then nothing is written and nobody is woken. */
    @Test fun aDrainThatBringsNothingWritesNothing() = withStoreFolder { folder ->
        val messages = MessagesStore.open(folder)
        try {
            messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
            messages.write { it.execute("INSERT INTO own_prekey (prekey_id, public_key, not_before, not_after, state, delete_by) VALUES (x'${"01".repeat(16)}', x'00', 0, 1, 0, 9)") }
            val desk = Desk(AccountStore(messages))
            val works = object : RowWorks by desk { override fun atHead(isAll: Boolean) = RowWork { null } }
            var isFull = false
            val drain = QueueDrain(desk.store, works, desk) { 1_000 }
            val server = Server(listOf(1, 2))
            server.retired = """{"prekey_id":"${Base64URL.encode(ByteArray(16) { 1 })}","watermark":2}"""
            server.says = { if (it.method == "POST" && isFull) error("nobody is woken") else null }
            drain.acking(server) {
                assertEquals(Drained.Whole, drain.drain(server))
                until("all are acknowledged") { runBlocking { desk.places() } == 2L to 2L }
                isFull = true
                // Whoever is woken now finds something to say.
                desk.store.write { it.execute("UPDATE account SET queue_acked = 1") }
                fun files() = folder.walk().filter { it.isFile && !it.name.endsWith("-shm") }.associate { it.name to it.readBytes().toList() }
                val before = files()
                repeat(3) { assertEquals(Drained.Whole, drain.drain(server)) }
                val _ = withTimeoutOrNull(100) { until("nobody is woken") { server.asked.count { it.startsWith("POST") } > 1 } }
                assertEquals(1, server.asked.count { it.startsWith("POST") })
                assertEquals(before.mapValues { it.value.size }, files().mapValues { it.value.size })
                assertTrue(before == files())
            }
            assertEquals(1, server.asked.count { it.startsWith("POST") })
        } finally { messages.close() }
    }

    /** The word comes while a page is on its way that was asked for from the old place: that is not the head of the new queue. */
    @Test fun aPageFromTheOldPlaceIsNotTheHead() = withDrain { drain, desk ->
        val server = Server(listOf(1, 2))
        assertEquals(Drained.Whole, drain.drain(server))
        server.growsAnew(desk)
        val go = CompletableDeferred<Unit>()
        server.says = { if (it.method == "GET") { go.await(); null } else throw refusal(400, "ack_ahead") }
        val page = async(start = CoroutineStart.UNDISPATCHED) { drain.drain(server) }
        val acks = async(start = CoroutineStart.UNDISPATCHED) { drain.acknowledge(server) }
        until("the word") { server.asked.any { it.startsWith("POST") } }
        val _ = withTimeoutOrNull(100) { acks.join() }
        go.complete(Unit)
        assertEquals(Drained.Failed(null), page.await())
        assertEquals(true, withTimeoutOrNull(10.seconds) { acks.await() })
        assertEquals(0L to 0L, desk.places())
        server.growsAnew(desk)
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals((1..5).toList(), desk.stored())
    }

    /** The word is on the disk at once: it waits neither for what the queue is asking the server, nor for whoever leaves Plain in that moment. The process may end right after. */
    @Test fun aNewBeginningIsNotForgottenByWhoeverLeaves() = withStoreFolder { folder ->
        var messages = MessagesStore.open(folder)
        try {
            messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
            val server = Server(listOf(1, 2))
            coroutineScope {
                val desk = Desk(AccountStore(messages))
                val drain = QueueDrain(desk.store, desk, desk) { 1_000 }
                assertEquals(Drained.Whole, drain.drain(server))
                val acks = launch(start = CoroutineStart.LAZY) { val _ = drain.acknowledge(server) }
                // Plain is left in the moment in which the answer comes.
                server.says = { if (it.method == "GET") awaitCancellation() else { acks.cancel(); throw refusal(400, "ack_ahead") } }
                val page = launch(start = CoroutineStart.UNDISPATCHED) { val _ = drain.drain(server) }
                acks.join()
                assertEquals(0L to 0L, desk.places(), "the page is still on its way")
                page.cancelAndJoin()
            }
            messages.close()
            messages = MessagesStore.open(folder)
            val desk = Desk(AccountStore(messages))
            server.growsAnew(desk)
            assertEquals(Drained.Whole, QueueDrain(desk.store, desk, desk) { 1_000 }.drain(server))
            assertEquals(0, server.pages().first())
            assertEquals((1..5).toList(), desk.stored())
        } finally { messages.close() }
    }

    /** What the server counts as deleted by its age is not in the same page. Both cannot hold, so nothing of it does: the rows would be passed as ones that are here, and acknowledged. */
    @Test fun aPageWithRowsThatAreGoneIsNoAnswer() = withDrain { drain, desk ->
        val server = Server((1..9).toList())
        server.expired = 4
        assertEquals(Drained.Failed(null), drain.drain(server))
        assertEquals(0L to 0L, desk.places())
        assertEquals(emptyList<String>(), desk.told.toList())
        server.expired = 0
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals((1..9).toList(), desk.stored())
    }

    /** Each row lets something go on that needs the server, which does not answer. One question is enough to know it, for all the rows of a drain. */
    @Test fun withoutTheNetworkADrainAsksOnceForWhatGoesOn() = withDrain { drain, desk ->
        val server = Server((1..5).toList())
        var asks = 0
        var error: ServerError = ServerError.NoAnswer()
        desk.does = { _, batch -> batch.then { Errand { asks++; throw error } }; null }
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals((1..5).toList(), desk.stored())
        assertEquals(1, asks)
        // Something in between that knows nothing of it answers every question so.
        for ((n, word) in listOf(ServerError.of(ApiAnswer(AnswerHead(403) { null }, "<html>".toByteArray())), refusal(403, "device_required")).withIndex()) {
            error = word
            asks = 0
            server.rows = (10 * n + 6..10 * n + 9).toList()
            assertEquals(Drained.Whole, drain.drain(server))
            assertEquals(1, asks)
        }
        // A refusal of one thing says nothing of the next.
        error = refusal(404, "not_found")
        asks = 0
        server.rows = (30..33).toList()
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals(4, asks)
    }

    /** The same, and the answer is already here when Plain is left, but nobody waits for it any more. */
    @Test fun anAnswerThatNobodyWaitsForStillCounts() = withDrain { drain, desk ->
        val isGrown = AtomicBoolean()
        val isRefused = AtomicBoolean()
        val (arrived, go) = List(2) { CompletableDeferred<Unit>() }
        val server = Loopback { asked ->
            when (asked.path) {
                "/v1/queue" -> say(200, Server((if (isGrown.get()) 1..5 else 1..2).toList()).answer(asked.query("after")!!.toInt()))
                "/v1/events" -> { begin(); piece(": hb\n"); hold() }
                "/v1/queue/ack" -> if (isRefused.compareAndSet(false, true)) say(400, """{"error":"ack_ahead","message":"m"}""") else say(200, """{"acked_through":5}""")
                else -> say(200, """{"state":"active"}""")
            }
        }
        server.use {
            Phone(server.server, Vault(saved()), drain).use { phone ->
                phone.answered = { if (isRefused.get() && !arrived.isCompleted) withContext(NonCancellable) { arrived.complete(Unit); go.await() } }
                phone.messages.start()
                phone.messages.setActive(true)
                arrived.await()
                phone.messages.setActive(false)
                until("it is left") { phone.connection == ConnectionState.OFFLINE }
                desk.store.write { it.execute("DELETE FROM friend") }
                isGrown.set(true)
                go.complete(Unit)
                phone.messages.setActive(true)
                until({ "all are read again, not ${runBlocking { desk.stored() }}" }) { runBlocking { desk.places() } == 5L to 5L }
                assertEquals((1..5).toList(), desk.stored())
            }
        }
        assertEquals(emptyList<Throwable>(), server.faults)
    }

    /** The next row would step over it, and the server would delete it unread. The queue brings it again, there it can be read or it stops all. Other events that cannot be read stop nothing. */
    @Test fun aRowOfTheStreamThatCannotBeReadIsNotPassed() = withDrain { _, desk ->
        for (bad in listOf(
            "event: row\nid: 4\ndata: {\"kind\":\"void\",\"q\":\"4\",\"at\":5}\n\n", "event: row\nid: 4\n\n", "event: Row\nid: 4\ndata: ${void(4)}\n\n", "id: 4\ndata: ${void(4)}\n\n",
            "event: row\nid: 4\ndata: ${" ".repeat(EventStreamParser.MAX_HELD)}${void(4)}\n\n", null,
        )) {
            val what = bad?.take(40) ?: "an end in the middle"
            desk.store.write { it.execute("DELETE FROM friend"); it.execute("UPDATE account SET queue_committed = 0, queue_acked = 0") }
            val drain = QueueDrain(desk.store, desk, desk) { 1_000 }
            val lost = CopyOnWriteArrayList<Int>()
            val streams = AtomicInteger()
            val server = Loopback { asked ->
                when (asked.path) {
                    "/v1/queue" -> say(200, Server((if (streams.get() == 0) 1..2 else 1..5).toList()).answer(asked.query("after")!!.toInt()))
                    "/v1/events" -> {
                        begin()
                        if (streams.incrementAndGet() == 1) {
                            piece("event: typing\ndata: {}\n\nevent: row\nid: 3\ndata: ${void(3)}\n\n")
                            if (bad == null) { piece("event: row\nid: 4\ndata: ${void(4).dropLast(3)}"); return@Loopback cut() }
                            piece("${bad}event: row\nid: 5\ndata: ${void(5)}\n\n")
                        } else piece(": hb\n")
                        hold()
                    }
                    "/v1/queue/ack" -> {
                        val through = JSONObjectReader(StrictJSON.parse(asked.body)).int("through").toInt()
                        lost += (1..through) - runBlocking { desk.stored() }.toSet()
                        say(200, """{"acked_through":$through}""")
                    }
                    else -> say(200, """{"state":"active"}""")
                }
            }
            server.use {
                Phone(server.server, Vault(saved()), drain).use { phone ->
                    phone.messages.start()
                    phone.messages.setActive(true)
                    until({ "$what: all five, not ${runBlocking { desk.stored() }}" }) { runBlocking { desk.places() } == 5L to 5L }
                    assertEquals((1..5).toList(), desk.stored(), what)
                }
            }
            assertEquals(listOf("0", "3"), server.asked.filter { it.path == "/v1/queue" }.map { it.query("after") }, "$what: the row before the bad one was taken from the stream")
            assertEquals(emptyList<Int>(), lost.toList(), what)
            assertEquals(emptyList<Throwable>(), server.faults, what)
        }
    }

    /** What the server says it has counts no further than what is stored, and never less than before. */
    @Test fun aWrongAcknowledgementIsNotBelieved() = withDrain { drain, desk ->
        val server = Server(listOf(1, 2))
        var said = """{"acked_through":9007199254740991}"""
        server.says = { if (it.method == "POST") said else null }
        drain.acking(server) {
            assertEquals(Drained.Whole, drain.drain(server))
            until("no more than two") { runBlocking { desk.places() } == 2L to 2L }
            said = """{"acked_through":1}"""
            assertTrue(drain.take(server, row(3)))
            until("it asks for the third") { server.asked.last() == """POST /v1/queue/ack {"through":3}""" }
        }
        assertEquals(3L to 2L, desk.places())
    }

    /** Rows that the server has deleted by their age: the place moves on, and it is said once. */
    @Test fun whatIsGoneAtTheServerIsPassed() = withDrain { drain, desk ->
        val server = Server((41..43).toList())
        server.expired = 40
        repeat(2) { assertEquals(Drained.Whole, drain.drain(server)) }
        assertEquals(listOf("missed", "stored 41", "stored 42", "stored 43"), desk.told.toList())
        // Also with nothing behind it.
        server.expired = 50
        server.head = 50
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals(50uL, drain.cursor())
        assertEquals("missed", desk.told.last())
        // The stream says it as well.
        fun meta(expired: Int) = EventStreamParser().run {
            listOf("event: meta", """data: {"head":60,"expired_through":$expired,"retired_prekeys":[],"generation":1}""", "").flatMap { feed("$it\n".toByteArray()) }.single()
        }
        for (expired in listOf(50, 55, 55, 12)) drain.told(meta(expired))
        assertEquals(listOf("missed", "Meta", "missed", "Meta", "Meta", "Meta"), desk.told.takeLast(6))
        assertEquals(55uL, drain.cursor())
    }

    @Test fun retiredPrekeysAreNoted() = withDrain { drain, desk ->
        val ids = List(3) { n -> ByteArray(16) { n.toByte() } }
        desk.store.write { db -> for ((n, id) in ids.withIndex()) db.execute("INSERT INTO own_prekey (prekey_id, public_key, not_before, not_after, state, delete_by) VALUES (?, x'00', 0, 0, ?, 0)", arguments(id, n)) }
        val server = Server()
        fun retired(id: ByteArray, mark: Int) = """{"prekey_id":"${Base64URL.encode(id)}","watermark":$mark}"""
        // One of a length that none has is passed.
        server.retired = listOf(retired(ByteArray(3), 1), retired(ids[0], 17), retired(ids[2], 18)).joinToString(",")
        assertNull(failure { assertEquals(Drained.Whole, drain.drain(server)) })
        assertEquals(emptyList<String>(), desk.told.toList(), "nothing is missing")
        val read = suspend { desk.store.read { db -> db.fetchAll("SELECT state, watermark, retired_at FROM own_prekey ORDER BY prekey_id") { r -> List(3) { if (r.isNull(it)) null else r.long(it) } } } }
        assertEquals(listOf(listOf(1L, 17L, 1_000L), listOf(1L, null, null), listOf(2L, 18L, 1_000L)), read())
        // Said again later: the first time stands.
        server.retired = retired(ids[0], 19)
        assertEquals(Drained.Whole, QueueDrain(desk.store, desk, desk) { 2_000 }.drain(server))
        assertEquals(listOf(1L, 19L, 1_000L), read().first())
    }

    /** The server was put back to an older day: its numbers begin again. */
    @Test fun aPlaceThatTheServerNeverGaveBeginsAnew() = withDrain { drain, desk ->
        val server = Server((1..5).toList())
        assertEquals(Drained.Whole, drain.drain(server))
        desk.store.write { it.execute("UPDATE account SET queue_acked = 4") }
        server.says = { throw refusal(400, "ack_ahead") }
        assertEquals(Drained.Failed(null), drain.drain(server))
        assertEquals(0L to 0L, desk.places())
        desk.store.write { it.execute("UPDATE account SET queue_committed = 5, queue_acked = 5") }
        drain.restart()
        assertEquals(0L to 0L, desk.places())
        // Any other refusal leaves it.
        desk.store.write { it.execute("UPDATE account SET queue_committed = 5") }
        server.says = { throw refusal(503, "busy", 3) }
        assertEquals(Drained.Failed(3.seconds), drain.drain(server))
        assertEquals(5uL, drain.cursor())
    }

    /** A server that says the same page for ever is not asked for ever. */
    @Test fun aPageThatBringsNothingNewEndsIt() = withDrain { drain, _ ->
        val server = Server(listOf(1, 2))
        server.head = 9
        server.says = { server.page(listOf(1, 2)) }
        assertEquals(Drained.Failed(null), drain.drain(server))
        assertEquals(listOf(0, 2), server.pages())
    }

    @Test fun aPageThatIsNoneIsLeft() = withDrain { drain, desk ->
        val server = Server(listOf(1))
        for (page in listOf("", "{}", "[]", """{"rows":[{"kind":"void"}],"head":1,"expired_through":0,"retired_prekeys":[]}""", """{"rows":[],"head":-1,"expired_through":0,"retired_prekeys":[]}""")) {
            server.says = { page }
            assertEquals(Drained.Failed(null), drain.drain(server), page)
        }
        assertEquals(emptyList<Int>(), desk.stored())
    }

    /** A row of the stream that steps over a missing one would lose it: the place is after both. */
    @Test fun theStreamCountsOnlyBehindAQueueThatWasReadWhole() = withDrain { drain, desk ->
        val server = Server((1..3).toList())
        assertFalse(drain.take(server, row(4)))
        assertEquals(Drained.Whole, drain.drain(server))
        assertTrue(drain.take(server, row(4)))
        desk.does = { q, _ -> check(q != 5) { "broken" }; null }
        assertEquals("broken", failure { val _ = drain.take(server, row(5)) }?.message)
        assertFalse(drain.take(server, row(6)))
        server.rows = listOf(5, 6, 7)
        assertTrue(failure { val _ = drain.drain(server) } != null)
        assertFalse(drain.take(server, row(8)))
        desk.does = { _, _ -> null }
        assertEquals(Drained.Whole, drain.drain(server))
        assertTrue(drain.take(server, row(8)))
        server.head = 8
        // A look that failed may have missed one.
        server.says = { throw ServerError.NoAnswer() }
        assertEquals(Drained.Failed(null), drain.drain(server))
        assertFalse(drain.take(server, row(9)))
        server.says = { null }
        assertEquals(Drained.Whole, drain.drain(server))
        drain.restart()
        assertFalse(drain.take(server, row(9)))
        assertEquals((1..8).toList(), desk.stored())
    }

    /** A page and a row of the stream at once: one after the other. */
    @Test fun aPageAndTheStreamNeverMix() = withDrain { drain, desk ->
        val server = Server(listOf(1))
        assertEquals(Drained.Whole, drain.drain(server))
        server.rows = (2..5).toList()
        val go = CompletableDeferred<Unit>()
        server.says = { go.await(); null }
        val page = async(start = CoroutineStart.UNDISPATCHED) { drain.drain(server) }
        val row = async(start = CoroutineStart.UNDISPATCHED) { drain.take(server, row(6)) }
        val meta = async(start = CoroutineStart.UNDISPATCHED) { drain.told(EventStreamParser().feed("event: meta\ndata: {\"head\":6,\"expired_through\":0,\"retired_prekeys\":[],\"generation\":1}\n\n".toByteArray()).single()) }
        assertFalse(row.isCompleted || meta.isCompleted)
        go.complete(Unit)
        assertEquals(Drained.Whole, page.await())
        assertTrue(row.await())
        meta.await()
        assertEquals((1..6).toList(), desk.stored())
    }

    /** Whoever signs out in the middle of a page: nothing of it is written, and nothing is acknowledged. */
    @Test fun aSessionThatIsOverWritesNothing() = withDrain { drain, desk ->
        val server = Server((1..3).toList())
        server.says = { desk.store.retire(); null }
        assertTrue(failure { val _ = drain.drain(server) } is StoreRetired)
        drain.acking(server) { drain.connected(true) }
        assertEquals(1, server.asked.size)
        assertEquals(emptyList<String>(), desk.told.filter { it.startsWith("stored") })
    }

    /** It ends between the page and its rows. */
    @Test fun aBatchOfASessionThatIsOverIsNotWritten() = withStore { messages ->
        messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
        val desk = Desk(AccountStore(messages))
        val drain = QueueDrain(desk.store, { row -> desk.store.retire(); desk.of(row) }, desk) { 0 }
        val end = failure { val _ = drain.drain(Server(listOf(1))) }
        assertEquals(0L to 0L, messages.read { db -> db.long("SELECT count(*) FROM friend") to db.long("SELECT queue_committed FROM account") })
        assertTrue(end is StoreRetired)
        assertEquals(emptyList<String>(), desk.told.toList())
    }

    @Test fun oneWhoHearsBadlyStopsNothing() = withDrain { drain, desk ->
        desk.does = { q, batch -> if (q == 1) batch.afterwards { error("deaf") }; null }
        assertNull(failure { assertEquals(Drained.Whole, drain.drain(Server(listOf(1, 2)))) })
        assertEquals(listOf("stored 1", "stored 2"), desk.told.toList())
    }

    @Test fun whatARowRemovesLeavesTheFiles() = withStoreFolder { folder ->
        val messages = MessagesStore.open(folder)
        messages.write { enroll(it, newDevice(account(1), ByteArray(32)), 0) {} }
        val desk = Desk(AccountStore(messages))
        val drain = QueueDrain(desk.store, desk, desk) { 0 }
        desk.does = { q, batch ->
            if (q == 1) batch.db.execute("INSERT INTO engine_value VALUES ('word', ?)", arguments("secretword".toByteArray()))
            if (q == 3) { batch.db.execute("DELETE FROM engine_value WHERE key = 'word'"); batch.wipes = true }
            null
        }
        fun isThere() = folder.walk().filter(File::isFile).any { "secretword" in it.readText(Charsets.ISO_8859_1) }
        assertEquals(Drained.Whole, drain.drain(Server(listOf(1, 2))))
        assertTrue(isThere())
        assertEquals(Drained.Whole, drain.drain(Server(listOf(3, 4))))
        assertFalse(isThere())
        messages.close()
    }

    /** What is stored is told, though whoever asked has left. Then nothing more begins. */
    @Test fun whoeverLeavesHearsOfWhatWasStored() = withDrain { drain, desk ->
        val server = Server((1..400).toList())
        val here = CompletableDeferred<Unit>()
        val running = async { drain.drain(server) }
        desk.does = { q, batch ->
            if (q == 1) batch.afterwards { error("one that fails") }
            if (q == 200) { running.cancel(); val _ = here.complete(Unit) }
            null
        }
        here.await()
        running.join()
        assertTrue(running.isCancelled)
        assertEquals((1..200).toList(), desk.stored())
        assertEquals((1..200).map { "stored $it" }, desk.told.toList())
        assertTrue(server.pages().size <= 1)
        // It is not in anybody's way.
        desk.does = { _, _ -> null }
        assertEquals(Drained.Whole, drain.drain(server))
        assertEquals((1..400).toList(), desk.stored())
    }

    /** The one that acknowledges ends with whoever let it run, also in the middle of a question. */
    @Test fun acknowledgingEnds() = withDrain { drain, _ ->
        val server = Server(listOf(1))
        server.says = { if (it.method == "POST") awaitCancellation() else null }
        val acks = launch { drain.acknowledge(server) }
        assertEquals(Drained.Whole, drain.drain(server))
        until("it asks") { server.asked.size == 2 }
        withTimeout(5.seconds) { acks.cancelAndJoin() }
        assertNull(failure { drain.connected(false) })
    }

    /** With the real client and a real stream: rows go on while the server thinks about an acknowledgement, and it ends with the stream. */
    @Test fun aStreamGoesOnBesideItsAcknowledgement() = withDrain { drain, desk ->
        val more = CountDownLatch(1)
        val go = CountDownLatch(1)
        val heard = CountDownLatch(1)
        val acks = CopyOnWriteArrayList<String>()
        val early = CopyOnWriteArrayList<Int>()
        val server = Loopback { asked ->
            when (asked.path) {
                "/v1/queue" -> asked.query("after")!!.toInt().let { say(200, Server(listOf(1, 2)).apply { head = maxOf(head, it) }.answer(it)) }
                "/v1/events" -> {
                    begin()
                    // The first one is on its way with what the page brought, before the stream brings more.
                    if (asked.query("after") == "2") heard.await(10, TimeUnit.SECONDS)
                    if (asked.query("after") == "2") for (q in 3..5) piece("event: row\nid: $q\ndata: ${void(q)}\n\n") else piece(": hb\n")
                    more.await(10, TimeUnit.SECONDS)
                    if (asked.query("after") == "2") piece("event: row\nid: 6\ndata: ${void(6)}\n\n")
                    hold()
                }
                "/v1/queue/ack" -> {
                    val through = JSONObjectReader(StrictJSON.parse(asked.body)).int("through").toInt()
                    if (!runBlocking { desk.stored() }.containsAll((1..through).toList())) early += through
                    acks += asked.body.decodeToString()
                    heard.countDown()
                    if (acks.size == 1) { go.await(10, TimeUnit.SECONDS); say(200, """{"acked_through":2}""") }
                    else if (acks.size == 2) hold() else say(200, """{"acked_through":6}""")
                }
                else -> say(200, """{"state":"active"}""")
            }
        }
        server.use {
            Phone(server.server, Vault(saved()), drain, waits = ReconnectWait { _, _ -> }, rests = { awaitCancellation() }).use { phone ->
                phone.messages.start()
                phone.messages.setActive(true)
                until("three rows of the stream") { runBlocking { desk.stored() } == (1..5).toList() }
                assertEquals(listOf("""{"through":2}"""), acks.toList())
                go.countDown()
                until("all that came meanwhile in one") { acks.lastOrNull() == """{"through":5}""" }
                more.countDown()
                until("the last row") { runBlocking { desk.stored() } == (1..6).toList() }
                assertEquals(6L to 2L, desk.places())
                // The second one never hears an answer. The next stream asks again.
                phone.messages.setActive(false)
                until("it is over") { phone.streams.get() == 0 }
                phone.messages.setActive(true)
                until("again") { runBlocking { desk.places() } == 6L to 6L }
                assertEquals(3, acks.size)
            }
            assertEquals(emptyList<Throwable>(), server.faults)
            assertEquals(emptyList<Int>(), early.toList(), "each place is acknowledged after its row is stored")
        }
    }

    /** Whatever breaks, wherever: each row is stored once, in order, none is skipped, and none is acknowledged that is not stored. */
    @Test fun whateverBreaksEachRowIsStoredOnce() = withDrain { drain, desk ->
        repeat(150) { seed ->
            val chance = Random(seed)
            desk.store.write { it.execute("DELETE FROM friend"); it.execute("UPDATE account SET queue_committed = 0, queue_acked = 0") }
            val last = chance.nextInt(1, 260)
            val all = (1..last).filter { chance.nextInt(10) > 0 } + (last + 1)
            val server = Server(all)
            val gone = mutableListOf<Int>()
            server.acked = { through ->
                val there = runBlocking { desk.stored() }
                hold(server.rows.all { it > through || it in there }, "$seed: $through of $there")
                gone += server.rows.filter { it <= through }
            }
            fun breaks() = chance.nextInt(40) == 0
            server.says = {
                if (chance.nextInt(6) == 0) throw ServerError.NoAnswer() else null
            }
            desk.does = { _, _ -> if (breaks()) error("row") else if (breaks()) Errand { if (chance.nextBoolean()) throw ServerError.NoAnswer() } else null }
            drain.acking(server) {
                var tries = 0
                while (drain.cursor() < all.last().toULong()) {
                    check(++tries < 2_000)
                    val _ = failure { val _ = drain.drain(server) }
                    val stored = desk.stored()
                    assertEquals(all.take(stored.size), stored, "seed $seed")
                    assertEquals((stored.lastOrNull() ?: 0).toULong(), drain.cursor(), "seed $seed")
                    if (chance.nextBoolean()) drain.connected(true)
                }
            }
            assertEquals(all, desk.stored(), "seed $seed")
            assertEquals(gone.distinct(), gone, "seed $seed")
        }
    }

    /**
     * A server that behaves badly to a whole phone: answers that fail or get lost, streams that break, rows of the stream that cannot be read, and queues
     * that begin anew with lower numbers, while a stream is up or in the answer to an acknowledgement. Row [q] of queue [age] is `age * 1000 + q`.
     */
    private inner class Bad(seed: Int, private val desk: Desk) {
        private val chance = Random(seed)
        private var age = 0
        private var rows = listOf<Int>()
        private var head = 0
        private var left = 40
        /** The phone has not noticed the new queue yet. One that grew past its old place would hide its rows, and no phone could know. */
        private var isNew = false
        val lost = CopyOnWriteArrayList<Int>()
        var resets = 0
        var unread = 0

        @Synchronized fun wanted(): List<Int>? = if (left > 0 || isNew) null else (1..head).map { age * 1000 + it }
        private fun rarely(one: Int) = chance.nextInt(one) == 0
        private fun json(q: Int) = """{"kind":"void","q":$q,"at":${age * 1000 + q}}"""

        /** What is on its way has a place above the last one that the phone knows to be acknowledged, so it is ahead of the new queue. */
        private fun mayReset(): Boolean {
            val acked = runBlocking { desk.places() }.second.toInt()
            if (isNew || acked < 2) return false
            head = chance.nextInt(1, acked)
            rows = (1..head).toList()
            age++
            resets++
            isNew = true
            return true
        }

        @Synchronized private fun page(after: Int): Pair<Int, String> {
            if (rarely(8)) return 500 to """{"error":"x","message":"m"}"""
            if (after == 0) isNew = false
            return 200 to """{"rows":[${rows.filter { it > after }.take(7).joinToString(",", transform = ::json)}],"head":$head,"expired_through":0,"retired_prekeys":[]}"""
        }

        /** Null: the answer does not arrive. */
        @Synchronized private fun ack(through: Int): Pair<Int, String>? {
            if (rarely(8)) return 500 to """{"error":"x","message":"m"}"""
            if (rarely(12)) { val _ = mayReset() }
            if (through > head) return 400 to """{"error":"ack_ahead","message":"m"}"""
            val stored = runBlocking { desk.stored() }
            lost += rows.filter { it <= through && age * 1000 + it !in stored }.map { age * 1000 + it }
            rows = rows.filter { it > through }
            return if (rarely(8)) null else 200 to """{"acked_through":$through}"""
        }

        /** What the stream says next after [at], and the place after it. Null: it breaks. */
        @Synchronized private fun next(at: Int, of: Int): Pair<Int, String>? {
            if (of != age || isNew) return at to ""
            if (rarely(15) || rarely(12) && mayReset()) return null
            if (rows.none { it > at }) {
                if (left == 0) return at to ""
                left--
                head++
                rows += head
            }
            val q = rows.first { it > at }
            val isRead = !rarely(8)
            if (!isRead) unread++
            return q to "event: row\nid: $q\ndata: ${if (isRead) json(q) else "{\"kind\":\"void\",\"q\":\"$q\"}"}\n\n"
        }

        fun answer(reply: Reply, asked: Asked) {
            with(reply) {
                when (asked.path) {
                    "/v1/queue" -> page(asked.query("after")!!.toInt()).let { (status, text) -> say(status, text) }
                    "/v1/queue/ack" -> ack(JSONObjectReader(StrictJSON.parse(asked.body)).int("through").toInt()).let { if (it == null) cut() else say(it.first, it.second) }
                    "/v1/events" -> {
                        var at = asked.query("after")!!.toInt()
                        val (isAhead, of) = synchronized(this@Bad) { (at > head) to age }
                        if (isAhead) return say(400, """{"error":"ack_ahead","message":"m"}""")
                        begin()
                        while (true) {
                            val (place, text) = next(at, of) ?: return cut()
                            if (text.isEmpty()) { piece(": hb\n"); return hold() }
                            at = place
                            piece(text)
                        }
                    }
                    else -> say(200, """{"state":"active"}""")
                }
            }
        }
    }

    /** At the moment in which the server deletes a row, the phone has it, whatever went wrong before; and in the end it has all of the last queue. */
    @Test fun aBadServerDeletesNothingThatIsNotStored() = withDrain { _, desk ->
        desk.name = { (it as QueueRow.Void).at }
        var resets = 0
        var unread = 0
        repeat(40) { seed ->
            desk.store.write { it.execute("DELETE FROM friend"); it.execute("UPDATE account SET queue_committed = 0, queue_acked = 0") }
            val bad = Bad(seed, desk)
            Loopback { bad.answer(this, it) }.use { server ->
                Phone(server.server, Vault(saved()), QueueDrain(desk.store, desk, desk) { 1_000 }).use { phone ->
                    phone.messages.start()
                    phone.messages.setActive(true)
                    until({ "seed $seed: ${bad.wanted()} of ${runBlocking { desk.stored() }}, lost ${bad.lost}" }) { bad.lost.isNotEmpty() || bad.wanted()?.let { runBlocking { desk.stored() }.containsAll(it) } == true }
                    assertEquals(emptyList<Int>(), bad.lost.toList(), "seed $seed")
                    phone.messages.setActive(false)
                }
                assertEquals(emptyList<Throwable>(), server.faults, "seed $seed")
            }
            resets += bad.resets
            unread += bad.unread
        }
        assertTrue(resets > 20 && unread > 40, "$resets resets, $unread unread")
    }

    private fun hold(isSo: Boolean, what: String) = assertTrue(isSo, what)
}
