package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesDownloadProgressMinInterval
import com.plainbrowser.core.http.HttpFailure.Kind
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** transfer, commentsRead and reports (plan 01, 2.5): Plain's own server and its file store, without the account. */
class ServerClientsTests {
    @TempDir lateinit var folder: Path
    private val sealed = ByteArray(300_000) { (it * 7).toByte() }
    private val target get() = folder.resolve("object").toFile()
    private val token = "s".repeat(43)

    /** The session is used first, so that something could be left of it. */
    private fun signedIn(server: CountingServer) = gives { server.api().send(ApiCall("GET", "/v1/first", token)) }

    // transfer: `URLSessionTransport.upload` and `download`.

    /** An upload's clock that runs fast: an interval, and no check waits for it. */
    private val often: suspend () -> Unit = { delay(1.milliseconds) }

    @Test fun anUploadCarriesWhatTheServerGave() = CountingServer { say(if (seen.path == "/no") 403 else 200, "") }.use { server ->
        signedIn(server)
        val file = folder.resolve("sealed").toFile().apply { writeBytes(sealed) }
        val transfer = TransferFetches(server.server)
        val told = CopyOnWriteArrayList<Double>()
        val headers = listOf("Content-Type" to "application/octet-stream", "x-amz-checksum-sha256" to "abc=")
        assertEquals(200, gives { transfer.upload("${server.address}/bucket/key?X-Sig=1", "PUT", headers, file, told::add) }.status)
        val seen = server.requests.last()
        assertEquals("PUT /bucket/key?X-Sig=1", "${seen.method} ${seen.path}")
        assertEquals(mapOf("user-agent" to "Plain", "content-type" to "application/octet-stream", "x-amz-checksum-sha256" to "abc=", "content-length" to "300000"), seen.said)
        assertArrayEquals(sealed, seen.body)
        assertEquals(told.sorted(), told)
        assertTrue(told.all { it in 0.0..1.0 }, "$told")
        assertEquals(403, gives { transfer.upload("${server.address}/no", "PUT", emptyList(), file) }.status)
        for (own in listOf("Authorization", "Plain-Client", "Cookie", "Idempotency-Key")) assertEquals(Kind.REFUSED, failure { transfer.upload("${server.address}/x", "PUT", listOf(own to "x"), file) }, own)
        assertEquals(3, server.requests.size)
        assertThrows(FileNotFoundException::class.java) { runBlocking { transfer.upload("${server.address}/x", "PUT", emptyList(), folder.resolve("none").toFile()) } }
        assertEquals(3, server.requests.size)
    }

    /** The server may have the file already, and says so when it is asked. */
    @Test fun anUploadGoesOutOnce() = CountingServer { if (seen.path == "/first") say() else cut() }.use { server ->
        val file = folder.resolve("sealed").toFile().apply { writeBytes(sealed) }
        val transfer = TransferFetches(server.server)
        gives { transfer.upload("${server.address}/first", "PUT", emptyList(), file) }
        assertEquals(Kind.CONNECTION_LOST, failure { transfer.upload("${server.address}/x", "PUT", emptyList(), file) })
        assertEquals(1, server.requests.count { it.path == "/x" })
        assertEquals(1, server.connections.get(), "not even its head goes out again")
    }

    @Test fun aDownloadIsAWholeFileOrNone() = CountingServer {
        when (seen.path) {
            "/sized" -> say(200, sealed)
            "/unsized" -> { begin(); sealed.toList().chunked(50_000).forEach { piece(it.toByteArray()) }; end() }
            "/cut" -> { say(200, sealed, "Content-Length" to "300001"); cut() }
            "/open" -> { begin(); piece(sealed); piece("x"); isLeft() }
            "/moved" -> say(302, "", "Location" to "/sized")
            else -> say(404, ByteArray(sealed.size + 1)) // longer than any limit here, and no matter
        }
    }.use { server ->
        signedIn(server)
        val transfer = TransferFetches(server.server)
        fun load(path: String, limit: Int = sealed.size, told: MutableList<Double> = mutableListOf()) = failure { assertEquals(200, transfer.download(server.address + path, limit, target, told::add).status) }
        for (path in listOf("/sized", "/unsized")) {
            val told = CopyOnWriteArrayList<Double>()
            assertEquals(null, load(path, told = told), path)
            assertArrayEquals(sealed, target.readBytes(), path)
            assertEquals(1.0, told.last(), path)
            assertEquals(told.distinct().sorted(), told, path)
        }
        assertEquals(mapOf("user-agent" to "Plain"), server.requests.last().said)
        for ((path, kind) in listOf("/cut" to Kind.CONNECTION_LOST, "/open" to Kind.TOO_LONG, "/refused" to Kind.TOO_LONG)) {
            target.writeText("old")
            assertEquals(kind, load(if (path == "/refused") "/sized" else path, if (path == "/refused") sealed.size - 1 else if (path == "/cut") sealed.size + 1 else sealed.size), path)
            assertFalse(target.exists(), path)
        }
        for ((path, status) in listOf("/none" to 404, "/moved" to 302)) {
            target.writeText("old")
            assertEquals(status, gives { transfer.download(server.address + path, sealed.size, target) }.status)
            assertFalse(target.exists(), path)
        }
        transfer.close()
        assertEquals(Kind.CLOSED, failure { transfer.download("${server.address}/sized", sealed.size, target) })
    }

    /** What the phone's storage says is not taken for the network's trouble: the engine tries that again, and here it need not. */
    @Test fun theStoragesOwnTrouble(): Unit = CountingServer { say(200, sealed) }.use { server ->
        val transfer = TransferFetches(server.server)
        assertThrows(FileNotFoundException::class.java) { runBlocking { transfer.download("${server.address}/x", sealed.size, folder.resolve("none/object").toFile()) } }
        val file = folder.resolve("sealed").toFile().apply { writeBytes(sealed) }
        val shorter = TransferFetches(server.server, open = { UploadSource(ByteArrayInputStream(sealed, 0, 10), 20) })
        val trouble = assertThrows(IOException::class.java) { runBlocking { shorter.upload("${server.address}/x", "PUT", emptyList(), file) } }
        assertEquals(EOFException::class, trouble::class)
    }

    @Test fun progressIsToldInSteps() = CountingServer { begin(); repeat(4) { piece(ByteArray(1000)); pause(150) }; end() }.use { server ->
        val transfer = TransferFetches(server.server)
        val told = CopyOnWriteArrayList<Double>()
        gives { transfer.download("${server.address}/down", 5000, target, told::add) }
        assertTrue(told.size in 4..5, "each piece came more than an eighth of a second after the one before: $told")
        assertEquals(1.0, told.last(), "the end is told, however long the object might have been")
    }

    @Test fun progressIsNotToldForEveryPiece() = CountingServer { begin(); repeat(100) { piece("x"); pause(2) }; end() }.use { server ->
        val told = CopyOnWriteArrayList<Double>()
        val began = TimeSource.Monotonic.markNow()
        gives { TransferFetches(server.server).download("${server.address}/down", 1000, target, told::add) }
        val most = 3 + began.elapsedNow() / FixedChoices.messagesDownloadProgressMinInterval
        assertTrue(told.size <= most, "${told.size} times, at most $most")
    }

    /** As the iPhone's timer: nothing before its first tick, what is sent by then at each one, and nothing of its own at the end. */
    @Test fun anUploadTellsAtEachTick() {
        val arrived = Signal()
        val go = Signal()
        CountingServer { arrived.fire(); go.await("the ticks are over"); say() }.use { server ->
            val ticks = Channel<Unit>()
            val told = CopyOnWriteArrayList<Double>()
            val file = folder.resolve("sealed").toFile().apply { writeBytes(sealed) }
            runBlocking(Dispatchers.Default) {
                val upload = async { TransferFetches(server.server, tick = { ticks.receive() }).upload("${server.address}/x", "PUT", emptyList(), file, told::add) }
                arrived.await("the whole file is at the server")
                assertEquals(emptyList<Double>(), told)
                for (count in 1..2) {
                    assertTrue(withTimeoutOrNull(5.seconds) { ticks.send(Unit); true } == true, "somebody waits for tick $count")
                    assertTrue(until { told.size == count }, "$told")
                }
                go.fire()
                upload.await()
            }
            assertEquals(listOf(1.0, 1.0), told)
        }
    }

    /** Whoever cancels may use the file again: nobody reads it any more, and no progress of it comes later. */
    @Test fun whenAnUploadIsOverSoAreItsWriterAndItsProgress() = CountingServer { isLeft() }.use { server ->
        for (held in listOf("writer", "progress")) {
            val order = CopyOnWriteArrayList<String>()
            val holds = Signal()
            val go = Signal()
            fun hold(what: String) { if (what == held) { holds.fire(); go.await("$held may go on"); order += "$held over" } }
            val source = object : ByteArrayInputStream(sealed) {
                override fun read(into: ByteArray, from: Int, count: Int): Int { hold("writer"); return super.read(into, from, count) }
                override fun close() { order += "closed" }
            }
            val file = folder.resolve("sealed").toFile().apply { writeBytes(sealed) }
            val transfer = TransferFetches(server.server, open = { UploadSource(source, sealed.size.toLong()) }, tick = often)
            runBlocking(Dispatchers.Default) {
                val upload = launch { transfer.upload("${server.address}/x", "PUT", emptyList(), file) { hold("progress") } }
                holds.await("the $held is at work")
                upload.cancel()
                val early = withTimeoutOrNull(200.milliseconds) { upload.join() } != null
                go.fire()
                upload.join()
                assertFalse(early, "$held: the upload ended before it")
            }
            assertEquals(listOf("$held over", "closed"), order.distinct(), held)
        }
    }

    @Test fun aCancelledDownloadLeavesNoFile() = CountingServer { begin(); piece(sealed); isLeft() }.use { server ->
        val begun = Signal()
        runBlocking(Dispatchers.Default) {
            val load = launch { TransferFetches(server.server).download("${server.address}/x", 1_000_000, target) { begun.fire() } }
            begun.await("the file is written to")
            load.cancelAndJoin()
            assertFalse(target.exists())
        }
    }

    /** What is sealed is no text to pack: asked for as it is, and written as it comes. */
    @Test fun anObjectIsNeverUnpacked() = CountingServer { say(200, sealed, "Content-Encoding" to "gzip") }.use { server ->
        assertEquals(200, gives { TransferFetches(server.server).download("${server.address}/x", sealed.size, target) }.status)
        assertArrayEquals(sealed, target.readBytes())
        assertEquals("identity", server.requests.single().header("Accept-Encoding"))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { TransferFetches(server.server).download("${server.address}/x", -1, target) } }
        assertEquals(1, server.requests.size)
    }

    /** The server names the method: only one that carries a file is taken, before the file is opened. */
    @Test fun anUploadHasAMethodOfItsKind() = CountingServer { say() }.use { server ->
        val opened = CopyOnWriteArrayList<String>()
        val transfer = TransferFetches(server.server, open = { opened += it.name; UploadSource(ByteArrayInputStream(sealed), sealed.size.toLong()) })
        for (method in listOf("GET", "HEAD", "DELETE", "put", "", "P T")) assertEquals(Kind.REFUSED, failure { transfer.upload("${server.address}/x", method, emptyList(), target) }, method)
        assertEquals(emptyList<String>(), opened)
        assertEquals(0, server.connections.get())
        for (method in listOf("PUT", "POST")) assertEquals(200, gives { transfer.upload("${server.address}/x", method, emptyList(), target) }.status)
        assertEquals(listOf("PUT 300000", "POST 300000"), server.requests.map { "${it.method} ${it.body.size}" })
    }

    /** The length is the opened file's, whatever stands under its name by then. An empty one has no fraction to tell, as on the iPhone. */
    @Test fun aFileThatIsReplacedKeepsItsLength() = CountingServer { pause(50); say() }.use { server ->
        val file = folder.resolve("sealed").toFile().apply { writeBytes(sealed) }
        val transfer = TransferFetches(server.server, open = { UploadSource.of(it).also { _ -> file.delete(); file.writeText("x") } }, tick = often)
        gives { transfer.upload("${server.address}/x", "PUT", emptyList(), file) }
        assertArrayEquals(sealed, server.requests.single().body)
        val told = CopyOnWriteArrayList<Double>()
        file.writeBytes(ByteArray(0))
        gives { TransferFetches(server.server, tick = often).upload("${server.address}/x", "PUT", emptyList(), file, told::add) }
        assertEquals("0", server.requests.last().header("Content-Length"))
        assertEquals(emptyList<Double>(), told)
    }

    @Test fun aSlowDripEnds() = CountingServer { begin(); repeat(200) { piece("x"); pause(20) }; end() }.use { server ->
        val short = Limits(20.seconds, 300.milliseconds)
        assertEquals(Kind.TIMED_OUT, failure { TransferFetches(server.server, short).download("${server.address}/x", 1000, target) })
        assertFalse(target.exists())
        assertEquals(Kind.TIMED_OUT, failure { CommentsFetches(server.server, NAME, short).read(CommentsRoute.READ, ByteArray(0)) })
    }

    @Test fun aFileStoreIsSecure() = CountingServer { say() }.use { other ->
        CountingServer { say() }.use { server ->
            assertEquals(Kind.REFUSED, failure { TransferFetches(server.server).download("${other.address}/x", 10, target) }, "only the test's own server speaks plain HTTP")
            assertEquals(Kind.REFUSED, failure { TransferFetches(PlainServer.of("api.example.test")).download("${other.address}/x", 10, target) })
            assertEquals(0, other.connections.get())
        }
    }

    // commentsRead and reports.

    @Test fun aReadOfCommentsHasNoAccount() = CountingServer { if (seen.path == "/v1/comments/one") say(404, """{"error":"x"}""") else say(200, """{"mode":"on"}""") }.use { server ->
        signedIn(server)
        val reads = CommentsFetches(server.server, NAME)
        val body = """{"host":"example.test"}""".toByteArray()
        val answers = CommentsRoute.entries.map { route -> gives { reads.read(route, body) } }
        assertEquals(listOf(200, 200, 200, 200, 404), answers.map { it.status })
        assertEquals("""{"error":"x"}""", answers.last().body.decodeToString())
        val sent = server.requests.drop(1)
        assertEquals(listOf("read", "hidden", "replies", "get", "one").map { "POST /v1/comments/$it" }, sent.map { "${it.method} ${it.path}" })
        for (seen in sent) {
            assertEquals(mapOf("user-agent" to "Plain", "plain-client" to "$NAME", "content-type" to "application/json", "content-length" to "${body.size}"), seen.said)
            assertArrayEquals(body, seen.body)
            assertEquals(2, seen.connection, "never the session's connection")
        }
    }

    @Test fun aReportHasNoAccount() = CountingServer { if (requestsOf(seen) == 1) say(200, "") else say(429, "") }.use { server ->
        signedIn(server)
        val reports = ReportFetches(server.server, NAME)
        assertEquals(listOf(200, 429), List(2) { gives { reports.send("{}".toByteArray()) } })
        for (seen in server.requests.drop(1)) {
            assertEquals("POST /v1/ai-reports 2", "${seen.method} ${seen.path} ${seen.connection}")
            assertEquals(mapOf("user-agent" to "Plain", "plain-client" to "$NAME", "content-type" to "application/json", "content-length" to "2"), seen.said)
        }
    }
    private val reported = java.util.concurrent.atomic.AtomicInteger()
    private fun requestsOf(seen: Seen) = if (seen.path == "/v1/ai-reports") reported.incrementAndGet() else 1

    @Test fun noneOfThemFollowsARedirect() = CountingServer { say() }.use { other ->
        CountingServer { say(302, "", "Location" to "${other.address}/v1/x") }.use { server ->
            assertEquals(302, gives { CommentsFetches(server.server, NAME).read(CommentsRoute.READ, ByteArray(0)) }.status)
            assertEquals(302, gives { ReportFetches(server.server, NAME).send(ByteArray(0)) })
            assertEquals(302, gives { TransferFetches(server.server).download("${server.address}/x", 10, target) }.status)
            assertEquals(0, other.connections.get())
            assertEquals(3, server.requests.size)
        }
    }

    @Test fun eachEndsInItsTime() {
        assertEquals(listOf(Limits(20.seconds, 1.hours), Limits(15.seconds, 45.seconds), Limits(15.seconds, 45.seconds)), listOf(TransferFetches.LIMITS, CommentsFetches.LIMITS, ReportFetches.LIMITS))
        CountingServer { isLeft() }.use { server ->
            val short = Limits(200.milliseconds, 20.seconds)
            assertEquals(Kind.TIMED_OUT, failure { TransferFetches(server.server, short).download("${server.address}/x", 10, target) })
            assertEquals(Kind.TIMED_OUT, failure { CommentsFetches(server.server, NAME, short).read(CommentsRoute.READ, ByteArray(0)) })
            assertEquals(Kind.TIMED_OUT, failure { ReportFetches(server.server, NAME, short).send(ByteArray(0)) })
        }
    }

    @Test fun closingThemEndsThem() = CountingServer { say() }.use { server ->
        val reads = CommentsFetches(server.server, NAME).apply { close() }
        val reports = ReportFetches(server.server, NAME).apply { close() }
        assertEquals(Kind.CLOSED, failure { reads.read(CommentsRoute.READ, ByteArray(0)) })
        assertEquals(Kind.CLOSED, failure { reports.send(ByteArray(0)) })
        assertEquals(0, server.connections.get())
    }
}
