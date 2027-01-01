package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.LinkMenuItem
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.WebAnswer
import com.plainbrowser.core.http.WebContent
import com.plainbrowser.core.http.WebHold
import com.plainbrowser.core.http.WebSource
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow

/** What the lines of the link menu do, through the pool as the shell has it. Which lines there are: `LinkMenuRulesTests`. */
class LinkMenuTests {
    private val engine = FakeEngine()
    private val shell = FakeShell()
    private val pool = EnginePool(engine, FakeTime(), shell, FakeProfiles().gate)
    private val window = pool.window(FakeWindow("A", engine.said))
    private val tab = pool.makeTab(address = "https://a.com/")

    init {
        pool.prepare()
        engine.isThere()
        window.isSeen = true
        window.show(listOf(tab))
        engine.pages.first().comes()
    }

    @AfterEach fun end() = pool.end()

    private val said = mutableListOf<String>()
    private val host = object : LinkMenuHost {
        override fun open(address: String, how: LinkMenuItem, from: EngineTab) { said += "$how $address" }
        override fun copyLink(address: String, from: EngineTab) { said += "copy $address" }
        override fun share(address: String, from: EngineTab) { said += "share $address" }
        override fun download(address: String, from: EngineTab) { said += "download $address" }
        override suspend fun save(picture: PagePicture) = true.also { said += "save ${picture.type} with $running running" }
        override suspend fun copy(picture: PagePicture, from: EngineTab) = false.also { said += "copy ${picture.type} with $running running" }
    }

    /** No site here has a picture; those that stand in the page need none. */
    private val nothing = object : WebContent {
        override fun close(group: ClientGroup) = Unit
        override fun hold(group: ClientGroup) = object : WebHold {
            override fun close() = Unit
            override suspend fun <T> fetch(address: String, source: WebSource, idle: Duration, read: (WebAnswer) -> T): T {
                said += "asks $address for ${source.page} by $group as ${source.userAgent} with ${source.cookies.of(address, Asker.ItsSite)}"
                MainThreadGuard.check()
                assertEquals(1, running, "while it is fetched")
                throw HttpFailure(HttpFailure.Kind.CLOSED)
            }
        }
    }
    private var running = 0
    private val work = object : UnseenWork {
        override fun begins(work: Any) { running++ }
        override fun ends(work: Any) { running-- }
    }
    private val menu = LinkMenu(host, PagePictures(nothing), work) { ClientGroup.Profile("one") }
    private fun does(item: LinkMenuItem, link: String? = LINK, image: String? = null) = runBlocking { menu.perform(item, PressedElement(link, image), tab) }
    private fun said() = said.toList().also { said.clear() }

    /** As on the iPhone: what other people get is clean, and what opens is as the page wrote it. */
    @Test fun onlyWhatGoesToOthersIsCleaned() {
        assertTrue(does(LinkMenuItem.CopyLink) && does(LinkMenuItem.Share))
        assertEquals(listOf("copy https://b.com/x?id=7", "share https://b.com/x?id=7"), said())
        val opening = listOf(LinkMenuItem.OpenInNewTab, LinkMenuItem.OpenInPrivateTab, LinkMenuItem.OpenInBackground, LinkMenuItem.OpenInOtherPane, LinkMenuItem.OpenInNewWindow)
        for (item in opening) assertTrue(does(item))
        assertEquals(opening.map { "$it $LINK" }, said())
        assertTrue(does(LinkMenuItem.DownloadFile))
        assertEquals(listOf("download $LINK"), said())
    }

    @Test fun whatIsNotThereDoesNothing() {
        for (item in LinkMenuItem.entries) assertFalse(does(item, link = null, image = null))
        assertFalse(does(LinkMenuItem.SaveImage, image = "blob:https://a.com/1"))
        assertEquals(emptyList<String>(), said())
    }

    @Test fun aPictureIsAskedForAsThePageDoes() {
        assertFalse(does(LinkMenuItem.SaveImage, image = "https://b.com/a.png"))
        assertEquals(listOf("asks https://b.com/a.png for https://a.com/ by Profile as agent with for=https://b.com/a.png"), said())
        assertTrue(does(LinkMenuItem.SaveImage, image = "data:image/gif;base64,R0lGODlh"))
        assertFalse(does(LinkMenuItem.CopyImage, image = "data:image/gif;base64,R0lGODlh"), "the host's word is the answer")
        assertEquals(listOf("save image/gif with 1 running", "copy image/gif with 1 running"), said())
        assertEquals(0, running, "each ends, also the one that found nothing")
    }

    @Test fun aPressReachesTheShellOnlyFromAPageThatIsSeen() {
        val press = PressedElement(LINK, null)
        engine.pages.first().events.pressed(press)
        window.show(listOf(null))
        engine.pages.first().events.pressed(press)
        assertEquals(listOf("pressed $LINK null"), shell.heard())
    }

    private fun written(address: String, limit: Int = 1 shl 20) = runBlocking { PagePictures(nothing, limit).fetch(address, ClientGroup.Profile("one"), WebSource(null, "agent") { _, _ -> null }) }

    /** The address or the site need not say the kind: the picture does. */
    @Test fun aPictureThatNobodyNamesIsKnownByItsBeginning() {
        val begins = mapOf("GIF89a" to "image/gif", "\u0089PNG\r\n\u001a\n" to "image/png", "\u00ff\u00d8\u00ff\u00e0" to "image/jpeg", "RIFF1234WEBPVP8 " to "image/webp", "RIFF1234WAVE" to null, "<html>" to null)
        for ((begin, type) in begins) {
            val address = "data:;base64," + java.util.Base64.getEncoder().encodeToString(begin.toByteArray(Charsets.ISO_8859_1))
            assertEquals(type, written(address)?.type, begin)
        }
    }

    @Test fun thePictureItselfSaysItsKind() {
        assertEquals("image/gif", written("data:image/png,GIF89a")?.type)
        assertEquals("image/gif", written("data:text/html,GIF89a")?.type)
        assertEquals("image/avif", written("data:image/avif,anything else")?.type)
    }

    /** A little more than there may be, in each way to write it. */
    @Test fun aPictureInThePageMayNotBeTooLarge() {
        fun base64(size: Int) = "data:image/gif;base64," + Base64.getEncoder().encodeToString(ByteArray(size))
        fun percent(size: Int) = "data:image/gif," + "%00".repeat(size)
        fun plain(size: Int) = "data:image/gif," + "a".repeat(size)
        for (write in listOf(::base64, ::percent, ::plain)) {
            assertEquals(300, written(write(300), limit = 300)?.bytes?.size)
            assertNull(written(write(303), limit = 300))
        }
        // It is judged before it is decoded, so what the decoder would leave out counts too.
        assertNull(written("data:image/gif;base64," + " ".repeat(500) + "R0lGODlh", limit = 300))
    }

    @Test fun picturesThatStandInThePage() {
        val bytes = byteArrayOf(-119, 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, -5, -1)
        val text = Base64.getEncoder().encodeToString(bytes)
        for (address in listOf("data:image/png;base64,$text", "DATA:image/PNG;Base64,${text.replace("+", "%2B").replace("/", "%2F")}", "data:;base64,$text")) {
            val picture = written(address)!!
            assertEquals("image/png", picture.type, address)
            assertArrayEquals(bytes, picture.bytes, address)
        }
        assertEquals("<svg>\u2713\u00e9\u00e9</svg>", written("data:image/svg+xml;utf8,<svg>\u2713\u00e9%C3%A9</svg>")!!.bytes.decodeToString())
        assertEquals("<svg a='1+1'/>", written("data:image/svg+xml;utf8,<svg a='1+1'/>")!!.bytes.decodeToString())
        for (address in listOf("data:text/html,<p>", "data:image/png;base64,", "data:image/png;base64,%%", "data:image/png", "data:,x")) assertNull(written(address), address)
        assertEquals(emptyList<String>(), said())
    }

    /** From a site, over the client that ships: this thread is the main one, and the guard of a debug build is on. */
    @Test fun aSiteThatHasThePictureAndSitesThatDoNot() = Site().use { site ->
        MainThreadGuard.check()
        val pictures = PagePictures(content, limit = 300)
        fun get(status: Int, type: String?, body: ByteArray): PagePicture? {
            site.answer = "HTTP/1.1 $status x\r\n${type?.let { "Content-Type: $it\r\n" }.orEmpty()}Content-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body
            isMain = Thread.currentThread()
            return try { runBlocking { pictures.fetch("http://127.0.0.1:${site.port}/a", ClientGroup.Profile("one"), WebSource("http://a.com/", "agent") { _, _ -> "a=1" }) } } finally { isMain = null }
        }
        val gif = "GIF89a, and more".toByteArray()
        val picture = get(200, "image/gif", gif)!!
        assertEquals("image/gif", picture.type)
        assertArrayEquals(gif, picture.bytes)
        assertTrue("User-Agent: agent" in site.asked && "Cookie: a=1" in site.asked, site.asked)
        assertEquals("image/gif", get(200, null, gif)?.type)
        assertEquals("image/avif", get(200, "image/avif; x=y", ByteArray(300))?.type)
        assertNull(get(200, "image/avif", ByteArray(301)), "too large")
        assertNull(get(404, "image/gif", gif))
        assertNull(get(200, "text/html", "<html>".toByteArray()))
        assertNull(get(200, "image/gif", ByteArray(0)))
    }

    @Test fun aPictureInThePageIsReadBesideToo() {
        isMain = Thread.currentThread()
        try { assertEquals("image/gif", assertDoesNotThrow<PagePicture?> { written("data:,GIF89a") }?.type) } finally { isMain = null }
    }

    /** One that says the same to everybody. */
    private class Site : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port get() = socket.localPort
        @Volatile var answer = ByteArray(0)
        @Volatile var asked = ""

        init {
            thread(isDaemon = true) {
                while (true) {
                    val connection = try { socket.accept() } catch (_: IOException) { break }
                    connection.use {
                        val lines = it.getInputStream().bufferedReader()
                        asked = generateSequence(lines::readLine).takeWhile(String::isNotEmpty).joinToString("\n")
                        it.getOutputStream().run { write(answer); flush() }
                    }
                }
            }
        }
        override fun close() = socket.close()
    }

    private companion object {
        const val LINK = "https://b.com/x?id=7&utm_source=a&fbclid=b"
        /** The guard stays for the process: it holds while a test names its main thread. */
        @Volatile var isMain: Thread? = null
        init { MainThreadGuard.install { Thread.currentThread() === isMain } }
        val content = PlainHttp.webContent()
    }
}
