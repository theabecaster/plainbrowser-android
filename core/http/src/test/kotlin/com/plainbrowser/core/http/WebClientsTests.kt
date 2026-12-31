package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FaviconRules
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.http.HttpFailure.Kind
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a request says about the person or the phone, beside what every request has. */
internal val Seen.said get() = headers.filterNot { it.first.lowercase() in setOf("host", "connection", "accept-encoding", ":method", ":path", ":scheme", ":authority") }.associate { it.first.lowercase() to it.second }

/** linkPreview, embedCheck, webContent and favicon (plan 01, 2.5): what each sends, and where it does not go. */
class WebClientsTests {
    private val tls = TestTls.shared
    private val home = ClientGroup.Profile("home")
    private val session = ClientGroup.Private("1")
    private val any: (String) -> Boolean = { true }
    private val safari = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
    private fun source(page: String? = null, cookies: (String) -> String? = { null }) = WebSource(page, "Tab/1", cookies = cookies)
    private suspend fun WebContent.text(address: String, source: WebSource = source(), group: ClientGroup = home) = fetch(group, address, source, 20.seconds) { "${it.status} ${it.bytes(1000).decodeToString()}" }

    // linkPreview: `CardBuilder.fetch`.

    @Test fun aCardIsReadAsAnIPhoneInEnglish() = CountingServer(tls) { if (seen.path == "/a") say(302, "", "Location" to "/b", "Set-Cookie" to "a=1") else say(200, "<head></head>") }.use { server ->
        val asked = mutableListOf<String>()
        val previews = LinkPreviewFetches(trust = tls.trust)
        val page = gives { previews.fetch("${server.address}/a", { asked += it; true }) { "${it.status} ${it.address} ${it.length} ${it.bytes(100).decodeToString()}" } }
        assertEquals("200 ${server.address}/b null <head></head>", page)
        assertEquals(listOf("${server.address}/a", "${server.address}/b"), asked)
        for (seen in server.requests) assertEquals(mapOf("user-agent" to safari, "accept-language" to "en", "accept" to "*/*"), seen.said)
        assertEquals(listOf("GET", "GET"), server.requests.map { it.method })
        previews.close()
        assertEquals(Kind.CLOSED, failure { previews.fetch("${server.address}/a", any) { } })
    }

    @Test fun aCardGoesNowhereElse() = CountingServer { say() }.use { open ->
        CountingServer(tls) {
            val left = seen.path.drop(1).toIntOrNull()
            say(302, "", "Location" to if (left == null) "${open.address}/x" else if (left == 0) "/end" else "/${left - 1}")
        }.use { server ->
            val previews = LinkPreviewFetches(trust = tls.trust)
            assertEquals(Kind.REFUSED, failure { previews.fetch("${open.address}/x", any) { } }, "plain HTTP")
            assertEquals(Kind.REFUSED, failure { previews.fetch("${server.address}/plain", any) { } }, "a hop to plain HTTP")
            assertEquals(0, open.connections.get())
            assertEquals(1, server.requests.size)
            assertEquals(Kind.REFUSED, failure { previews.fetch("${server.address}/3", { !it.endsWith("/2") }) { } })
            assertEquals(2, server.requests.size)
            assertEquals(Kind.TOO_MANY_REDIRECTS, failure { previews.fetch("${server.address}/9", any) { } })
            assertEquals(2 + 6, server.requests.size, "five redirects")
            for (address in listOf("file:///etc/hosts", "data:text/html,x", "", "no address", "https://u:p@localhost:${server.port}/")) assertEquals(Kind.REFUSED, failure { previews.fetch(address, any) { } }, address)
        }
    }

    /** The head of a page is enough: nobody waits for the rest, and the connection does not stay for it. */
    @Test fun aReaderMayStopEarly() {
        val left = Signal()
        CountingServer(tls) { begin(); piece("<head></head>"); if (isLeft()) left.fire() }.use { server ->
            assertEquals("<head></head>", gives { LinkPreviewFetches(trust = tls.trust).fetch("${server.address}/", any) { it.stream().readNBytes(13).decodeToString() } })
            left.await("the server sees that nobody reads on")
        }
    }

    // embedCheck: `EmbedDocumentFetch`, and where a post's link leads.

    @Test fun anEmbedsDocumentIsAskedForAsOnTheIPhone() = CountingServer(tls) {
        when (seen.path) { "/v" -> say(301, "", "Location" to "/m"); "/m" -> say(200, "videoID"); "/long" -> say(200, ByteArray(2_000_001)); "/full" -> say(200, ByteArray(2_000_000)); else -> say(404, "gone") }
    }.use { server ->
        val checks = EmbedFetches(trust = tls.trust)
        assertEquals("videoID", gives { checks.document(home, "${server.address}/v", any) }?.decodeToString())
        val agent = "Mozilla/5.0 (iPhone; CPU iPhone OS 27_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/27.2 Mobile/15E148 Safari/604.1"
        for (seen in server.requests) assertEquals(mapOf("user-agent" to agent, "referer" to "https://plainbrowser.com/", "accept" to "*/*"), seen.said)
        assertNull(gives { checks.document(home, "${server.address}/none", any) })
        assertEquals(2_000_000, gives { checks.document(home, "${server.address}/full", any) }?.size)
        assertEquals(Kind.TOO_LONG, failure { checks.document(home, "${server.address}/long", any) })
        val before = server.requests.size
        assertEquals(Kind.REFUSED, failure { checks.document(home, "${server.address}/v", { !it.endsWith("/m") }) })
        assertEquals(before + 1, server.requests.size)
    }

    @Test fun whereAPostLeads() = CountingServer { say() }.use { open ->
        CountingServer(tls) { when (seen.path) { "/s" -> say(302, "", "Location" to "/t"); "/t" -> say(307, "", "Location" to "/post?id=1"); "/open" -> say(302, "", "Location" to "${open.address}/x"); else -> { begin(); piece("a body that never ends"); isLeft() } } }.use { server ->
            val checks = EmbedFetches(trust = tls.trust)
            assertEquals("${server.address}/post?id=1", gives { checks.destination(home, "${server.address}/s", "Tab/1", any) })
            for (seen in server.requests) assertEquals(mapOf("user-agent" to "Tab/1", "accept" to "*/*"), seen.said)
            assertEquals(Kind.REFUSED, failure { checks.destination(home, "${server.address}/open", "Tab/1", any) })
            assertEquals(0, open.connections.get())
        }
    }

    // webContent: `WKDownload`, `LinkMenu.fetchImage`.

    /** Each address sees its own cookies and what the page's policy lets it know, and none of the first one's. */
    @Test fun aFileIsAskedForWithThePagesOwn() = CountingServer { say(200, "end") }.use { open ->
        CountingServer(tls) { if (seen.path == "/a") say(302, "", "Location" to "/b", "Set-Cookie" to "new=1") else say(302, "", "Location" to "${open.address}/c") }.use { server ->
            val asked = mutableListOf<String>()
            val cookies = { address: String -> asked += address; "for=${address.substringAfterLast('/')}" }
            assertEquals("200 end", gives { WebContentFetches(tls.trust).text("${server.address}/a", source("${server.address}/page?q=1#part", cookies)) })
            assertEquals(listOf("${server.address}/a", "${server.address}/b", "${open.address}/c"), asked)
            assertEquals(listOf("a", "b").map { mapOf("user-agent" to "Tab/1", "accept" to "*/*", "cookie" to "for=$it", "referer" to "${server.address}/page?q=1") }, server.requests.map { it.said })
            assertEquals(mapOf("user-agent" to "Tab/1", "accept" to "*/*", "cookie" to "for=c"), open.requests.single().said, "nothing of a secure page goes to plain HTTP")
        }
        assertEquals("200 end", gives { WebContentFetches().text("${open.address}/d", source("http://user:word@example.test:81/page?q=1")) })
        assertEquals("http://example.test:81/", open.requests.last().header("Referer"))
        assertNull(open.requests.last().header("Cookie"))
    }

    /** A site may set such a cookie, and the engine sends it back as it is. */
    @Test fun aCookieMayHoldAnyLetter() = CountingServer { say() }.use { server ->
        gives { WebContentFetches().text("${server.address}/a", source { "name=Z\u00fcrich" }) }
        assertEquals("name=Z\u00fcrich", server.requests.single().header("Cookie"))
        for (bad in listOf("a=1\r\nX: y", "a=\u0000", "a=\u007f")) assertEquals(Kind.REFUSED, failure { WebContentFetches().text("${server.address}/a", source { bad }) })
        assertEquals(1, server.requests.size)
    }

    /** What the engine says for the page, the file is asked for with. A page without an address of the web, or with none, is not named. */
    @Test fun aFileComesInThePagesLanguage() = CountingServer { say() }.use { server ->
        gives { WebContentFetches().text("${server.address}/a", WebSource("about:blank", "Tab/1", languages = "es-ES,es;q=0.9") { "" }) }
        assertEquals(mapOf("user-agent" to "Tab/1", "accept" to "*/*", "accept-language" to "es-ES,es;q=0.9"), server.requests.single().said)
    }

    @Test fun onlyTheWebHasFiles() {
        for (address in listOf("file:///etc/hosts", "content://x/y", "ftp://127.0.0.1/x", "blob:http://127.0.0.1/x", "data:,x", "")) assertEquals(Kind.REFUSED, failure { WebContentFetches().text(address) }, address)
    }

    /** A private download goes on when its tabs are gone, over its redirects too, and leaves no connection behind. */
    @Test fun aRunningDownloadOutlivesItsGroup() {
        val under = Signal()
        val go = Signal()
        CountingServer { if (seen.path == "/a") { under.fire(); go.await("the group is closed"); say(302, "", "Location" to "/b") } else say(200, "file") }.use { server ->
            val content = WebContentFetches()
            runBlocking(Dispatchers.Default) {
                val file = async { try { content.text("${server.address}/a", group = session) } catch (failed: HttpFailure) { "$failed" } }
                under.await("the download runs")
                val old = content.clients.of(session)
                content.close(session)
                go.fire()
                assertEquals("200 file", file.await())
                assertTrue(until { old.connections() == 0 })
                assertEquals(Kind.CLOSED, failure { old.ask(Outgoing("GET", "${server.address}/b".toHttpUrl(), emptyList())) { } })
            }
        }
    }

    /** Whoever cancels may use the file again at once: no reader still writes into it. */
    @Test fun whenAFetchIsOverSoIsItsReader() {
        val reading = CompletableDeferred<Unit>()
        CountingServer { begin(); piece("some"); isLeft() }.use { server ->
            val order = CopyOnWriteArrayList<String>()
            runBlocking(Dispatchers.Default) {
                val fetch = launch {
                    WebContentFetches().fetch(home, "${server.address}/a", source(), 20.seconds) {
                        try { it.stream().readNBytes(4); reading.complete(Unit); it.stream().read() } finally { pause(50); order += "reader" }
                    }
                }
                reading.await()
                fetch.cancelAndJoin()
                order += "caller"
            }
            assertEquals(listOf("reader", "caller"), order)
        }
    }

    /** A full disk is not the network's trouble, and a cut is not the disk's. */
    @Test fun aReadersOwnErrorComesOutAsItIs() = CountingServer { if (seen.path == "/cut") { begin(); piece("some"); cut() } else say(200, "file") }.use { server ->
        assertThrows(FileNotFoundException::class.java) { runBlocking { WebContentFetches().fetch(home, "${server.address}/a", source(), 20.seconds) { throw FileNotFoundException("full") } } }
        assertEquals(Kind.CONNECTION_LOST, failure { WebContentFetches().fetch(home, "${server.address}/cut", source(), 20.seconds) { it.stream().readAllBytes() } })
        assertEquals(Kind.TOO_LONG, failure { WebContentFetches().fetch(home, "${server.address}/a", source(), 20.seconds) { it.bytes(2) } })
    }

    // favicon: `FaviconService.fetch` and its `BoundedIconReader`.

    @Test fun anIconSaysNothingOfThePerson() = CountingServer { when (seen.path) { "/i" -> say(302, "", "Location" to "/j", "Set-Cookie" to "a=1"); "/j" -> say(200, "picture"); "/created" -> say(201, "too"); else -> say(404, "none") } }.use { server ->
        val icons = FaviconFetches()
        val page = "${server.address}/page?q=words"
        assertEquals("picture", gives { icons.icon(home, "${server.address}/i", page) }?.decodeToString())
        for (seen in server.requests) assertEquals(mapOf("user-agent" to "Plain", "accept" to "image/png,image/*;q=0.9,*/*;q=0.5"), seen.said)
        assertEquals("too", gives { icons.icon(home, "${server.address}/created", page) }?.decodeToString())
        assertNull(gives { icons.icon(home, "${server.address}/none", page) })
    }

    /** `FaviconRules.allows` for the first address and for each hop; the page's own host is the only local one. */
    @Test fun anIconStaysWhereThePageMayLead() = CountingServer { say(200, "inside") }.use { local ->
        CountingServer {
            say(302, "", "Location" to when (seen.path) {
                "/local" -> "http://localhost:${local.port}/x"
                "/private" -> "http://10.0.0.1/x"
                // Reads as the public "a.%6cocal" where nobody unpacks it.
                "/packed" -> "http://%6cocalhost:${local.port}/x"
                "/slashes" -> "//localhost:${local.port}/x"
                "/back" -> "\\\\localhost:${local.port}/x"
                "/mixed" -> "/\\localhost:${local.port}/x"
                "/turned" -> "http:\\\\localhost:${local.port}/x"
                "/named" -> "http://u:p@127.0.0.1:${local.port}/x"
                "/file" -> "file:///etc/hosts"
                else -> "http://127.0.0.1:${local.port}/x"
            })
        }.use { server ->
            val icons = FaviconFetches()
            val page = "${server.address}/"
            for ((at, path) in listOf("/local", "/private", "/packed", "/slashes", "/back", "/mixed", "/turned", "/named", "/file").withIndex()) {
                assertEquals(Kind.REFUSED, failure { icons.icon(home, server.address + path, page) }, path)
                assertEquals(at + 1, server.requests.size, path)
            }
            for (address in listOf("http://localhost:${local.port}/x", "http://%6cocalhost:${local.port}/x", "http://localhos\u24e3:${local.port}/x", "ftp://127.0.0.1/", "")) assertEquals(Kind.REFUSED, failure { icons.icon(home, address, page) }, address)
            assertEquals(Kind.REFUSED, failure { icons.icon(home, "${local.address}/x", "https://127.0.0.1/") }, "plain HTTP for a secure page")
            assertEquals(Kind.REFUSED, failure { icons.icon(home, "${local.address}/x", "http://example.test/") }, "a public page")
            assertEquals(0, local.connections.get())
            assertEquals("inside", gives { icons.icon(home, "${server.address}/own", page) }?.decodeToString())
        }
    }

    /**
     * A name in letters outside ASCII is public only when it is so as it is written and as it is reached. Else Plain asks
     * for no such icon, the first time or at a hop.
     */
    @Test fun anAddressIsReadBothWays() = CountingServer { say(302, "", "Location" to "http://b\u00fccher.test:${seen.header("Host")!!.substringAfter(':')}/x") }.use { server ->
        val asked = mutableListOf<String>()
        assertEquals(Kind.REFUSED, failure { RedirectRunner(PlainClient(ClientRules.WEB_CONTENT, null, ServerApi.CALLS)).run("${server.address}/a".toHttpUrl(), { asked += it; "xn--" in it || "127" in it }) { } })
        assertEquals(listOf("${server.address}/a", "http://xn--bcher-kva.test:${server.port}/x", "http://b\u00fccher.test:${server.port}/x"), asked)
        assertEquals(Kind.REFUSED, failure { FaviconFetches().icon(home, "http://b\u00fccher.test:${server.port}/x", "http://example.test/") })
        assertEquals(1, server.requests.size)
    }

    /** Two slashes of either kind begin a host, to the library as to a browser. */
    @Test fun aHostBehindAnySlashesIsReadBothWays() {
        for (slashes in listOf("//", "\\\\", "/\\", "\\/")) CountingServer { say(302, "", "Location" to "${slashes}b\u00fccher.test/x") }.use { server ->
            val asked = mutableListOf<String>()
            assertEquals(Kind.REFUSED, failure { RedirectRunner(PlainClient(ClientRules.WEB_CONTENT, null, ServerApi.CALLS)).run("${server.address}/a".toHttpUrl(), { asked += it; '\u00fc' !in it }) { } }, slashes)
            assertEquals(listOf("${server.address}/a", "http://xn--bcher-kva.test/x", "http://b\u00fccher.test/x"), asked, slashes)
        }
    }

    /** A site on the web that points an icon at this phone or the network around it, in every way to write such an address. */
    @Test fun aPublicPageLeadsNowhereLocal() = CountingServer { say(200, "inside") }.use { local ->
        val hosts = listOf(
            "127.0.0.1", "127.1", "2130706433", "0x7f.0.0.1", "0177.0.0.1", "0.0.0.0", "10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.1.1", "[::1]", "[::]", "[::ffff:127.0.0.1]",
            "[::ffff:7f00:1]", "[fe80::1]", "[fd00::1]", "localhost", "LOCALHOST", "localhost.", "a.localhost", "router.local", "router.local.", "%6cocalhost", "a.%6cocal", "127%2e0.0.1",
            "\uff11\uff12\uff17.0.0.1", "\u24db\u24de\u24d2\u24d0\u24db\u24d7\u24de\u24e2\u24e3", "example.test@127.0.0.1", "router",
        )
        for (host in hosts) for (front in listOf("http://", "//", "\\\\")) CountingServer { say(302, "", "Location" to "$front$host:${local.port}/x") }.use { server ->
            val first = "${server.address}/a"
            val runner = RedirectRunner(PlainClient(ClientRules.FAVICON, null, FaviconFetches.LIMITS))
            assertEquals(Kind.REFUSED, failure { runner.run(first.toHttpUrl(), { it == first || FaviconRules.allows(it, "http://example.test/") }) { } }, front + host)
        }
        assertEquals(0, local.connections.get())
    }

    @Test fun anIconHasALimit() {
        val most = FixedChoices.faviconMaxBytes.toInt()
        CountingServer { when (seen.path) { "/full" -> say(200, ByteArray(most)); "/long" -> say(200, ByteArray(most + 1)); else -> { begin(); piece(ByteArray(most + 1)); isLeft() } } }.use { server ->
            val icons = FaviconFetches()
            assertEquals(most, gives { icons.icon(home, "${server.address}/full", server.address) }?.size)
            for (path in listOf("/long", "/endless")) assertEquals(Kind.TOO_LONG, failure { icons.icon(home, server.address + path, server.address) }, path)
        }
    }

    /** `httpMaximumConnectionsPerHost`: a page with many icons does not crowd its site. */
    @Test fun aSiteIsAskedForTwoIconsAtATime() {
        val now = AtomicInteger()
        val most = AtomicInteger()
        CountingServer { most.accumulateAndGet(now.incrementAndGet(), ::maxOf); pause(20); now.decrementAndGet(); say(200, "i") }.use { server ->
            val icons = FaviconFetches()
            runBlocking(Dispatchers.Default) { List(8) { async { icons.icon(home, "${server.address}/$it", server.address) } }.forEach { it.await() } }
            assertEquals(2, most.get())
            assertEquals(2, server.connections.get())
        }
    }

    /** Empty blocks around five bytes: valid gzip, small in memory and as long over the wire as somebody likes. */
    private fun bloated(size: Int): ByteArray {
        val text = "small".toByteArray()
        val check = CRC32().apply { update(text) }.value
        val out = Buffer().write("1f8b0800000000000003".decodeHex())
        repeat(size / 5) { out.write("000000ffff".decodeHex()) }
        return out.write("010500faff".decodeHex()).write(text).writeIntLe(check.toInt()).writeIntLe(5).readByteArray()
    }

    @Test fun aPackedAnswerIsCountedOnTheWireToo() {
        val sizes = listOf(FixedChoices.faviconMaxBytes.toInt(), EmbedFetches.DOCUMENT_BYTES, LinkPreviewFetches.WIRE_BYTES)
        for ((at, limit) in sizes.withIndex()) for (over in listOf(false, true)) {
            val body = bloated(if (over) limit + 5 else limit - 100)
            CountingServer(tls) { begin(200, "Content-Encoding" to "gzip"); for (from in body.indices step 60_000) piece(body.copyOfRange(from, minOf(from + 60_000, body.size))); end() }.use { server ->
                val fetch: suspend () -> ByteArray? = {
                    when (at) {
                        0 -> FaviconFetches(trust = tls.trust).icon(home, server.address, server.address)
                        1 -> EmbedFetches(trust = tls.trust).document(home, server.address, any)
                        else -> LinkPreviewFetches(trust = tls.trust).fetch(server.address, any) { it.bytes(100) }
                    }
                }
                if (over) assertEquals(Kind.TOO_LONG, failure { fetch() }, "$limit") else assertEquals("small", gives { fetch() }?.decodeToString(), "$limit")
            }
        }
    }

    /** Small over the wire and too long when it is unpacked. */
    @Test fun anUnpackedAnswerIsCountedToo() {
        fun packed(size: Int) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(ByteArray(size)) } }.toByteArray()
        CountingServer(tls) { say(200, packed(seen.path.drop(1).toInt()), "Content-Encoding" to "gzip") }.use { server ->
            val icon: suspend (Int) -> ByteArray? = { FaviconFetches(trust = tls.trust).icon(home, "${server.address}/$it", server.address) }
            val document: suspend (Int) -> ByteArray? = { EmbedFetches(trust = tls.trust).document(home, "${server.address}/$it", any) }
            for ((fetch, limit) in listOf(icon to FixedChoices.faviconMaxBytes.toInt(), document to EmbedFetches.DOCUMENT_BYTES)) {
                assertEquals(limit, gives { fetch(limit) }?.size)
                assertEquals(Kind.TOO_LONG, failure { fetch(limit + 1) }, "$limit")
            }
        }
    }

    /** A page may be longer than a card needs, and a refusal as long as it likes: only what is read counts. */
    @Test fun aLongPromiseAloneIsNoReason() = CountingServer(tls) { begin(if (seen.path == "/none") 404 else 200, "Content-Length" to "${100 shl 20}"); piece("<head></head>"); isLeft() }.use { server ->
        assertEquals("<head></head>", gives { LinkPreviewFetches(trust = tls.trust).fetch("${server.address}/", any) { it.stream().readNBytes(13).decodeToString() } })
        assertNull(gives { FaviconFetches(trust = tls.trust).icon(home, "${server.address}/none", server.address) })
        assertNull(gives { EmbedFetches(trust = tls.trust).document(home, "${server.address}/none", any) })
    }

    /** A server that always sends a little ends with the whole time. */
    @Test fun aSlowDripEnds() = CountingServer(tls) { begin(); repeat(200) { piece("x"); pause(20) }; end() }.use { server ->
        val short = Limits(20.seconds, 300.milliseconds)
        assertEquals(Kind.TIMED_OUT, failure { LinkPreviewFetches(short, tls.trust).fetch(server.address, any) { it.bytes(1000) } })
        assertEquals(Kind.TIMED_OUT, failure { EmbedFetches(short, tls.trust).document(home, server.address, any) })
        assertEquals(Kind.TIMED_OUT, failure { FaviconFetches(short, tls.trust).icon(home, server.address, server.address) })
    }

    /** No wait at all would be a wait without an end to the library. */
    @Test fun aWaitIsLongerThanNothing() = CountingServer { pause(100); say(200, "x") }.use { server ->
        for (idle in listOf(Duration.ZERO, (-1).seconds)) assertThrows(IllegalArgumentException::class.java, { runBlocking { WebContentFetches().fetch(home, server.address, source(), idle) { } } }, "$idle")
        assertEquals(0, server.connections.get())
        assertEquals(Kind.TIMED_OUT, failure { WebContentFetches().fetch(home, server.address, source(), 10.microseconds) { } })
    }

    // Groups.

    @Test fun privateTabsAndProfilesShareNoConnection() = CountingServer(tls) { say(200, "x") }.use { server ->
        for ((client, fetch) in grouped(server)) {
            val groups = mutableListOf(home, ClientGroup.Profile("work"), session)
            val before = server.connections.get()
            fun connections() = groups.map { gives { fetch(it) }; server.requests.last().connection - before }
            repeat(2) { assertEquals(listOf(1, 2, 3), connections()) }
            client.close(session)
            groups[2] = ClientGroup.Private("2")
            assertEquals(listOf(1, 2, 4), connections())
            client.close(ClientGroup.Profile("work"))
            groups[1] = ClientGroup.Profile("work, made again")
            assertEquals(listOf(1, 5, 4), connections())
        }
    }

    private fun grouped(server: CountingServer): List<Pair<GroupedFetches, suspend (ClientGroup) -> Any?>> {
        val address = "${server.address}/x"
        val icons = FaviconFetches(trust = tls.trust)
        val content = WebContentFetches(tls.trust)
        val checks = EmbedFetches(trust = tls.trust)
        return listOf(icons to { icons.icon(it, address, server.address) }, content to { content.text(address, group = it) }, checks to { checks.document(it, address, any) })
    }

    /** What a private session left behind and asks late reaches no server: neither over a connection of its own nor over the next session's. */
    @Test fun aGroupThatIsOverStaysOver() = CountingServer(tls) { say(200, "x") }.use { server ->
        for ((client, fetch) in grouped(server)) for (over in listOf(session, ClientGroup.Profile("work"))) {
            for (used in listOf(true, false)) {
                val group = if (over is ClientGroup.Private) ClientGroup.Private("$used") else ClientGroup.Profile("$used")
                if (used) gives { fetch(group) }
                client.close(group)
                val (requests, connections) = server.requests.size to server.connections.get()
                assertEquals(Kind.CLOSED, failure { fetch(group) }, "$group, used before: $used")
                assertEquals(requests to connections, server.requests.size to server.connections.get())
            }
        }
    }

    // The referrer of a page's policy.

    @Test fun whatAPageLetsOthersKnow() {
        val page = "https://u:p@a.test/dir/page?q=1#part".toHttpUrl()
        val same = "https://a.test/x".toHttpUrl()
        val other = "https://b.test/x".toHttpUrl()
        val open = "http://a.test/x".toHttpUrl()
        val whole = "https://a.test/dir/page?q=1"
        val origin = "https://a.test/"
        val table = mapOf(
            ReferrerPolicy.NO_REFERRER to listOf(null, null, null), ReferrerPolicy.NO_REFERRER_WHEN_DOWNGRADE to listOf(whole, whole, null), ReferrerPolicy.SAME_ORIGIN to listOf(whole, null, null),
            ReferrerPolicy.ORIGIN to listOf(origin, origin, origin), ReferrerPolicy.STRICT_ORIGIN to listOf(origin, origin, null), ReferrerPolicy.ORIGIN_WHEN_CROSS_ORIGIN to listOf(whole, origin, origin),
            ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN to listOf(whole, origin, null), ReferrerPolicy.UNSAFE_URL to listOf(whole, whole, whole),
        )
        assertEquals(ReferrerPolicy.entries.toSet(), table.keys)
        for ((policy, said) in table) assertEquals(said, listOf(same, other, open).map { policy.referrer(page, it) }, "$policy")
        assertEquals(origin, ReferrerPolicy.UNSAFE_URL.referrer("https://a.test/${"x".repeat(4096)}".toHttpUrl(), same))
        for (near in listOf("https://a.test:444/x", "http://a.test:443/x")) assertNull(ReferrerPolicy.SAME_ORIGIN.referrer(page, near.toHttpUrl()), near)
        assertEquals("http://a.test:81/", ReferrerPolicy.STRICT_ORIGIN.referrer("http://a.test:81/x".toHttpUrl(), other))
        assertEquals(ReferrerPolicy.ORIGIN, ReferrerPolicy.of("no-referrer, Origin , future-word"))
        assertEquals(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN, ReferrerPolicy.of("strict-origin-when-cross-origin"))
        for (text in listOf("", "future-word", "strict_origin")) assertNull(ReferrerPolicy.of(text), text)
    }

    @Test fun nothingPrintsWhatWasAskedFor() = CountingServer { say(200, "x") }.use { server ->
        val texts = gives { WebContentFetches().fetch(home, "${server.address}/secret", source("http://secret.test/"), 20.seconds) { "$it" } } + source("http://secret.test/")
        assertEquals("WebAnswer(200)WebSource", texts)
        assertFalse("secret" in texts)
    }

    @Test fun eachEndsInItsTime() {
        assertEquals(listOf(Limits(8.seconds, 8.seconds), Limits(6.seconds, 6.seconds), Limits(8.seconds, 16.seconds)), listOf(LinkPreviewFetches.LIMITS, EmbedFetches.LIMITS, FaviconFetches.LIMITS))
        CountingServer(tls) { isLeft() }.use { server ->
            val short = Limits(20.seconds, 200.milliseconds)
            assertEquals(Kind.TIMED_OUT, failure { LinkPreviewFetches(short, tls.trust).fetch(server.address, any) { } })
            assertEquals(Kind.TIMED_OUT, failure { EmbedFetches(short, tls.trust).document(home, server.address, any) })
            assertEquals(Kind.TIMED_OUT, failure { FaviconFetches(short, tls.trust).icon(home, server.address, server.address) })
            val began = TimeSource.Monotonic.markNow()
            assertEquals(Kind.TIMED_OUT, failure { WebContentFetches(tls.trust).fetch(home, server.address, source(), 200.milliseconds) { } })
            assertTrue(began.elapsedNow() < 5.seconds, "the caller's own wait, not the client's 20 s")
        }
    }
}
