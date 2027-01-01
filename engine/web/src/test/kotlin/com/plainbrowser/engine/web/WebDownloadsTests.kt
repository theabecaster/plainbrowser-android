package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.PageCookies
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.http.WebAnswer
import com.plainbrowser.core.http.WebContent
import com.plainbrowser.core.http.WebHold
import com.plainbrowser.core.http.WebSource
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Against a server of its own, with the client that the app has. */
class WebDownloadsTests {
    @TempDir lateinit var folder: File
    private val asked = CopyOnWriteArrayList<String>()
    private val whole = ByteArray(300_000) { (it * 31).toByte() }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { answer(it) }
        start()
    }
    private val site = "http://localhost:${server.address.port}"
    private val source = WebDownloads(PlainHttp.webContent()) { mapOf("application/zip" to "zip", "text/plain" to "txt")[it] }
    private val heads = CopyOnWriteArrayList<DownloadHead>()
    private val counts = CopyOnWriteArrayList<Long>()

    @AfterEach fun end() = server.stop(0)

    private fun answer(call: HttpExchange) = call.use {
        val seen = call.requestHeaders
        asked += "${call.requestMethod} ${call.requestURI} ${seen.getFirst("User-Agent")} ${seen.getFirst("Cookie")} ${seen.getFirst("Referer")}"
        fun say(status: Int, type: String?, body: ByteArray, disposition: String? = null, length: Long = body.size.toLong()) {
            type?.let { call.responseHeaders.add("Content-Type", it) }
            disposition?.let { call.responseHeaders.add("Content-Disposition", it) }
            call.sendResponseHeaders(status, length)
            call.responseBody.write(body)
        }
        when (call.requestURI.path) {
            "/file" -> say(200, "application/zip", whole, "attachment; filename=\"a b.zip\"")
            "/away" -> { call.responseHeaders.add("Location", "/file"); call.sendResponseHeaders(302, -1) }
            "/page" -> say(200, "text/html; charset=utf-8", "<p>Sign in".toByteArray())
            "/page.html" -> say(200, "text/html", "<p>Kept".toByteArray(), "attachment")
            "/gone" -> say(404, "application/zip", whole)
            "/part" -> say(206, "application/zip", whole)
            "/reset" -> call.sendResponseHeaders(205, -1)
            "/none" -> call.sendResponseHeaders(204, -1)
            // Ends before all of it is there.
            "/cut" -> try { say(200, "application/zip", whole, length = whole.size + 10L); call.responseBody.flush() } finally { call.close() }
            else -> say(200, null, ByteArray(0), length = -1)
        }
    }

    private fun bring(address: String, name: String? = null, seenType: String? = "application/zip", isDirect: Boolean = false, wasSeen: Boolean = seenType != null, inPage: PagePieces? = null): File = runBlocking {
        val wish = DownloadWish(address, ClientGroup.Profile("one"), WebSource("$site/from?a=1", "Tab/1", cookies = { to, _ -> "for=${to.substringAfterLast('/')}" }), name, seenType, wasSeen, isDirect, inPage)
        folder.resolve("staged").also { file -> withContext(Dispatchers.IO) { source.accept(wish).use { it.bring(file, heads::add, counts::add) } } }
    }

    @Test fun aFileIsAskedForAsThePageDoes() {
        assertArrayEquals(whole, bring("$site/away").readBytes())
        assertEquals(listOf("GET /away Tab/1 for=away $site/from?a=1", "GET /file Tab/1 for=file $site/from?a=1"), asked.toList())
        assertEquals("a b.zip", heads.single().name(null))
        assertEquals("application/zip", heads.single().type)
        assertEquals(whole.size.toLong(), heads.single().size)
        assertEquals(whole.size.toLong(), counts.last())
        assertEquals(counts.sorted(), counts.toList())
    }

    /** Nobody saw how the engine came there. The page is asked whether it has a link of that very address, and only its yes makes the file its site's own. */
    @Test fun theRequestWaitsForThePagesWord() = runBlocking {
        for ((word, asker) in listOf(true to Asker.ItsSite, false to Asker.AnotherSite, null to null)) {
            asked.clear()
            val (askers, read) = CopyOnWriteArrayList<Asker>() to CopyOnWriteArrayList<Asker>()
            val cookies = object : PageCookies {
                override fun of(address: String, asker: Asker): String? { askers += asker; return null }
                override fun held(firsts: Map<String, Asker>): PageCookies { read += firsts.values; return this }
            }
            val says = CompletableDeferred<Boolean?>()
            val wish = DownloadWish("$site/file", ClientGroup.Profile("one"), WebSource("$site/", "Tab/1", isForeign = true, cookies = cookies), isOfALink = says)
            val bringing = source.accept(wish)
            assertEquals(setOf(Asker.AnotherSite, Asker.ItsSite), read.toSet(), "the session may be over by then")
            val file = async(Dispatchers.IO) { runCatching { bringing.use { it.bring(folder.resolve("staged"), heads::add, counts::add) } } }
            // Nothing reports a request that is not made, so this is a pause in which it would come.
            delay(100)
            assertEquals(0, asked.size)
            val _ = says.complete(word)
            assertEquals(asker == null, file.await().exceptionOrNull() is IOException, "$word")
            assertEquals(listOfNotNull(asker), askers.toList(), "$word")
            assertEquals(askers.size, asked.size, "a page that has closed asks for nothing")
        }
    }

    @Test fun whatDidNotComeWholeIsNoFile() {
        assertThrows(IOException::class.java) { bring("$site/cut") }
        for (path in listOf("gone", "part", "none", "reset")) assertThrows(IOException::class.java, { bring("$site/$path") }, path)
        assertThrows(IOException::class.java) { bring("http://localhost:1/file") }
        assertThrows(IOException::class.java) { bring("no address") }
        assertEquals(5, asked.size, "each once")
    }

    /** The engine had a file there: a link that works once, or a session that is over. */
    @Test fun aPageInThePlaceOfTheFileIsNotSaved() {
        assertThrows(IOException::class.java) { bring("$site/page") }
        assertThrows(IOException::class.java, { bring("$site/page", seenType = null, wasSeen = true) }, "its server named no type then")
        assertEquals(0, heads.size)
        assertEquals("<p>Sign in", bring("$site/page", seenType = "text/html").readText())
        assertEquals("<p>Sign in", bring("$site/page", seenType = null).readText(), "nobody has seen it: the person asked for the page itself")
        assertEquals("<p>Kept", runCatching { bring("$site/page.html").readText() }.getOrNull(), "the server says that it is a file")
    }

    /** A host at home has no certificate, so it is not even tried. */
    @Test fun aLinkAtHomeIsAskedForAsItIs() {
        assertEquals(whole.size.toLong(), bring("$site/file", isDirect = true).length())
        assertEquals(1, asked.size)
    }

    /** The first ones that answer nothing, by what became of them. */
    private fun addresses(address: String, isDirect: Boolean, page: String? = null, vararg failures: HttpFailure.Kind): List<String> {
        val all = mutableListOf<String>()
        val nobody = object : WebContent {
            override fun close(group: ClientGroup) = Unit
            override fun hold(group: ClientGroup) = object : WebHold {
                override fun close() { all += "closed" }
                override suspend fun <T> fetch(address: String, source: WebSource, idle: Duration, read: (WebAnswer) -> T): T {
                    all += address
                    throw HttpFailure(failures[all.size - 1])
                }
            }
        }
        val wish = DownloadWish(address, ClientGroup.Profile("one"), WebSource(page, "Tab/1", cookies = { _, _ -> null }), isDirect = isDirect)
        val end = runCatching { runBlocking { withContext(Dispatchers.IO) { WebDownloads(nobody) { null }.accept(wish).use { it.bring(folder.resolve("staged"), { }, { }) } } } }
        assertEquals(failures.last(), (end.exceptionOrNull() as? HttpFailure)?.kind)
        assertEquals("closed", all.removeAt(all.lastIndex), "one session for both tries")
        return all
    }

    @Test fun aLinkThatWasTappedGoesOverHttpsFirst() {
        val (plain, secure) = "http://a.com/x" to "https://a.com/x"
        val nobody = HttpFailure.Kind.NOT_CONNECTED
        assertEquals(listOf(secure, plain), addresses(plain, isDirect = true, failures = arrayOf(nobody, nobody)))
        assertEquals(listOf(secure), addresses(plain, isDirect = true, failures = arrayOf(HttpFailure.Kind.CLOSED)), "the session is over, and no other way helps")
        assertEquals(listOf(plain), addresses(plain, isDirect = false, failures = arrayOf(nobody)), "the page says where its file is")
        assertEquals(listOf(plain), addresses(plain, isDirect = true, page = "http://a.com/", failures = arrayOf(nobody)), "its page is there without")
        assertEquals(listOf(secure), addresses(secure, isDirect = true, failures = arrayOf(nobody)))
    }

    /** Its answer was there, and then the line went: that server speaks https, and nothing is asked in the clear. */
    @Test fun afterAnAnswerThereIsNoSecondWay() {
        val all = mutableListOf<String>()
        val real = PlainHttp.webContent()
        fun cut(isLater: Boolean) = object : WebContent {
            override fun close(group: ClientGroup) = Unit
            override fun hold(group: ClientGroup): WebHold = object : WebHold by real.hold(group) {
                override suspend fun <T> fetch(address: String, source: WebSource, idle: Duration, read: (WebAnswer) -> T): T {
                    all += address
                    if (!isLater) { val _ = real.fetch(group, "$site/file", source, idle, read) }
                    throw HttpFailure(HttpFailure.Kind.NOT_CONNECTED, isLater)
                }
            }
        }
        val wish = DownloadWish("http://a.com/x", ClientGroup.Profile("one"), WebSource(null, "Tab/1", cookies = { _, _ -> null }), isDirect = true)
        for (isLater in listOf(false, true)) {
            assertThrows(HttpFailure::class.java) { runBlocking { withContext(Dispatchers.IO) { WebDownloads(cut(isLater)) { null }.accept(wish).use { it.bring(folder.resolve("staged"), { }, { }) } } } }
        }
        assertEquals(List(2) { "https://a.com/x" }, all)
    }

    /** @property size what the page says, which need not be true */
    private class Made(private val bytes: ByteArray, private val size: Long = bytes.size.toLong(), private val piece: Int = 100_000) : PagePieces {
        val asked = mutableListOf<Long>()
        override suspend fun open() = PagePieces.Made(size, "application/zip")
        override suspend fun read(from: Long): ByteArray? { asked += from; return bytes.copyOfRange(from.toInt(), minOf(bytes.size, from.toInt() + piece)) }
        override fun close() = Unit
    }

    @Test fun aFileOfAPageComesInPieces() {
        val made = Made(whole)
        assertArrayEquals(whole, bring("blob:$site/1", name = "made", seenType = null, inPage = made).readBytes())
        assertEquals(listOf(0L, 100_000L, 200_000L), made.asked)
        assertEquals(listOf(100_000L, 200_000L, 300_000L), counts.toList())
        assertEquals("made.zip" to whole.size.toLong(), heads.single().run { name(null) to size })
        assertEquals(0L, bring("blob:$site/1", inPage = Made(ByteArray(0))).length())
        assertThrows(IOException::class.java, { bring("blob:$site/1", inPage = Made(whole, size = whole.size + 1L)) }, "the page has less than it says")
        assertThrows(IOException::class.java, { bring("blob:$site/1", inPage = Made(whole, size = 10)) }, "it gives more")
        val gone = object : PagePieces { override suspend fun open() = null; override suspend fun read(from: Long) = null; override fun close() = Unit }
        assertThrows(IOException::class.java) { bring("blob:$site/1", inPage = gone) }
        val before = heads.size
        assertThrows(IOException::class.java, { bring("blob:$site/1", inPage = Made(ByteArray(0), size = -1)) }, "no file has less than nothing")
        assertEquals(before, heads.size)
        assertEquals(0, asked.size)
    }

    /** The page goes in the middle. */
    @Test fun aFileOfAPageThatGoesIsNone() {
        val goes = object : PagePieces {
            override suspend fun open() = PagePieces.Made(10, null)
            override suspend fun read(from: Long) = if (from == 0L) ByteArray(5) else null
            override fun close() = Unit
        }
        assertThrows(IOException::class.java) { bring("blob:$site/1", inPage = goes) }
        assertEquals(listOf(5L), counts.toList())
    }

    /** The last private tab closes before its turn comes, and between two tries. */
    @Test fun whatWasTakenOnComesAfterTheEndOfItsSession() = runBlocking {
        val group = ClientGroup.Private("s")
        val wish = DownloadWish("$site/file", group, WebSource(null, "Tab/1", cookies = { _, _ -> null }))
        val file = folder.resolve("staged")
        val taken = source.accept(wish)
        source.close(group)
        withContext(Dispatchers.IO) { repeat(2) { taken.bring(file, { }, { }) } }
        assertArrayEquals(whole, file.readBytes())
        taken.close()
        val late = source.accept(wish)
        assertEquals(HttpFailure.Kind.CLOSED, runCatching { withContext(Dispatchers.IO) { late.bring(file, { }, { }) } }.exceptionOrNull().let { (it as? HttpFailure)?.kind })
        late.close()
    }

    /** What its first address gets is read at the click, over https too where that is tried first. */
    @Test fun whatTheFirstAddressGetsIsReadWhenTheFileComes() {
        val read = mutableListOf<Map<String, Asker>>()
        val cookies = object : PageCookies {
            override fun of(address: String, asker: Asker) = "asked=anew"
            override fun held(firsts: Map<String, Asker>): PageCookies { read += firsts; return PageCookies { _, _ -> "kept=1" } }
        }
        fun accept(address: String, isDirect: Boolean, inPage: PagePieces? = null) = source.accept(DownloadWish(address, ClientGroup.Profile("one"), WebSource(null, "Tab/1", cookies = cookies), isDirect = isDirect, inPage = inPage))
        accept("http://a.com/x", isDirect = true).close()
        accept("blob:$site/1", isDirect = false, inPage = Made(whole)).close()
        val taken = accept("$site/file", isDirect = false)
        assertEquals(listOf(mapOf("https://a.com/x" to Asker.ItsSite, "http://a.com/x" to Asker.ItsSite), mapOf("$site/file" to Asker.ItsSite)), read)
        runBlocking { withContext(Dispatchers.IO) { taken.use { it.bring(folder.resolve("staged"), { }, { }) } } }
        assertEquals("GET /file Tab/1 kept=1 null", asked.single())
    }

    /** It is read from memory, where no connection ends. */
    @Test fun aCancelStopsWhatStandsInTheAddress() = runBlocking {
        val moved = CompletableDeferred<Unit>()
        val goOn = CountDownLatch(1)
        val wish = DownloadWish("data:," + "x".repeat(1_000_000), ClientGroup.Profile("one"), WebSource(null, "Tab/1", cookies = { _, _ -> null }))
        val run = launch(Dispatchers.IO) { source.accept(wish).use { it.bring(folder.resolve("staged"), { }, { all -> counts += all; moved.complete(Unit); goOn.await() }) } }
        moved.await()
        run.cancel()
        goOn.countDown()
        run.join()
        assertEquals(1, counts.size)
    }

    @Test fun anEmptyFileIsOne() = assertEquals(0L, bring("$site/nothing").length())

    @Test fun aFileThatStandsInItsAddressIsAskedOfNobody() {
        assertEquals("Made from a data URL.", bring("data:text/plain;charset=utf-8,Made%20from%20a%20data%20URL.", name = "notes.txt").readText())
        assertEquals("notes.txt", heads.last().name(null))
        assertEquals("hello", bring("DATA:text/plain;base64,aGVs%0AbG8=").readText())
        assertEquals("download.txt", heads.last().name(null))
        assertArrayEquals(byteArrayOf(-1, 0), bring("data:application/zip,%FF%00").readBytes())
        assertEquals("1+1 100%", bring("data:,1+1 100%").readText())
        assertEquals("%zz é😀 a", bring("data:,%zz é😀%20a").readText(), "one that is none stands beside one that is")
        assertThrows(IOException::class.java) { bring("data:text/plain;base64,====a") }
        assertThrows(IOException::class.java) { bring("data:text/plain") }
        assertEquals(0, asked.size)
    }
}
