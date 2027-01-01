package com.plainbrowser.uitests

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android ends Plain in the background, and each tab comes back as the page it showed: with its list, its scroll place and its `sessionStorage`.
 * The rules one by one are `TabStates`' and the pool's own tests; here all of it runs together, with the real engine, files and keys.
 */
@OpensPages
@RunWith(AndroidJUnit4::class)
class TabsAfterAnEndTests {
    @After fun end() {
        speak("")
        shell("am force-stop $ID")
    }

    /**
     * A page says where it stands and whether its `sessionStorage` was there. One that finds none fills it and goes to 900. `/never` gets no answer, and the
     * body of `/file` does not come.
     */
    private class Site : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val address = "http://localhost:${socket.localPort}"
        val asked = ConcurrentLinkedQueue<String>()

        /** Nobody else knows them, and one that is forgotten is closed: that would be an answer. */
        private val held = ConcurrentLinkedQueue<java.net.Socket>()

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) try {
                    val connection = socket.accept()
                    thread(isDaemon = true) { try { serve(connection) } catch (_: IOException) { /* The browser went away. */ } }
                } catch (_: IOException) { /* The test is over. */ }
            }
        }

        private fun serve(connection: java.net.Socket) {
            connection.soTimeout = 5_000
            val lines = connection.getInputStream().bufferedReader().run { generateSequence { readLine()?.takeIf(String::isNotEmpty) }.toList() }
            val (method, path) = lines.firstOrNull()?.split(' ') ?: return connection.close()
            asked += "$method $path"
            val name = path.substringBefore('?').drop(1)
            if (name == "never") { val _ = held.add(connection); return }
            val isFile = name == "file"
            val body = if (name == "favicon.ico") "" else PAGE.replace("NAME", name).replace("MORE", MORE[name].orEmpty())
            val head = if (isFile) "Content-Type: application/zip\r\nContent-Disposition: attachment; filename=a.zip\r\nContent-Length: 100000" else "Content-Type: text/html\r\nContent-Length: ${body.length}"
            connection.getOutputStream().write("HTTP/1.1 200 OK\r\n$head\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n${if (isFile) "PK" else body}".toByteArray())
            if (!isFile) connection.close()
        }

        override fun close() {
            socket.close()
            held.forEach { it.close() }
        }

        private companion object {
            const val PAGE = "<!doctype html><meta name=viewport content='width=device-width'><title>NAME</title><body style='height:9000px;margin:0'>" +
                "<div style='position:fixed;top:0;font-size:24px'><p id=p></p>MORE<p id=q></p></div><script>" +
                "const was = sessionStorage.NAME ? 'known' : 'new'; sessionStorage.NAME = 1;" +
                "const say = () => { p.textContent = 'Page NAME, ' + was + ', at ' + Math.round(scrollY / 100) };" +
                "const size = () => [innerWidth, innerHeight, devicePixelRatio].join(), first = size();" +
                "const step = e => { q.append([e.type == 'resize' && size() == first ? 'told again' : e.type, Math.round(performance.now()), Math.round(scrollY), innerWidth, innerHeight, devicePixelRatio, document.visibilityState].join(' ') + '; ') };" +
                "step({type: 'start'}); for (const type of ['load', 'scroll', 'resize', 'visibilitychange']) addEventListener(type, step);" +
                "addEventListener('scroll', say); say(); if (was == 'new') addEventListener('load', () => scrollTo(0, 900))</script>"
            val MORE = mapOf(
                "a" to "<a href=/b>On</a>", "c" to "<button onclick=\"history.pushState(0, '', '/pushed'); this.textContent = 'Done'\">Push</button>",
                "d" to "<a href=/never?d>Wait</a>", "e" to "<a href=/file>File</a>", "f" to "<a href=/twice>Two</a>",
                "twice" to "<script>addEventListener('load', () => setTimeout(() => location.href = '/never?twice'))</script>",
                "form" to "<form method=post action=/answer><button>Send</button></form>", "answer" to "<b>Answered</b>",
            )
        }
    }

    private fun says(words: String, why: String) = device.wait(Until.hasObject(By.pkg(ID).text(words)), IsolatedApp.LAUNCH_MS).let { assertTrue("$why: not \"$words\" but ${seen()}", it) }

    private fun seen() = device.findObjects(By.pkg(ID)).mapNotNull { try { it.text } catch (_: StaleObjectException) { null } }.toString() + " of ${TestDoor.windows().live.map { TestDoor.window(it).tabs }}"
    private fun tap(words: String) = checkNotNull(device.wait(Until.findObject(By.pkg(ID).text(words)), IsolatedApp.LAUNCH_MS)) { "no \"$words\"" }.click()
    private fun Site.isAsked(what: String) = assertTrue("$what: $asked", IsolatedApp.waitFor { true.takeIf { what in asked } } != null)
    private fun pid() = shell("pidof $ID").trim()

    /** The language of Plain alone. None: the phone's. */
    private fun speak(language: String) { val _ = shell("cmd locale set-app-locales $ID --user current" + if (language.isEmpty()) "" else " --locales $language") }

    /** With a store on the disk, and nothing in it. */
    private fun launched(): IsolatedApp {
        fun start(vararg arguments: String) = IsolatedApp(*arguments, store = TestIsolation.TEST_STORE).apply {
            launch()
            waitForStoreReady()
        }
        val _ = start(TestIsolation.RESET)
        return start()
    }

    private fun IsolatedApp.endsAndComesBack() {
        val before = pid()
        IsolatedApp.killInTheBackground()
        IsolatedApp.openFromRecents()
        waitForStoreReady()
        assertNotEquals("another process", before, pid())
        // A window does not write down yet what it showed, so each new process opens to the search, over the page.
        val field = By.res(ID, "browserField")
        assertTrue("the search", device.wait(Until.hasObject(field), IsolatedApp.LAUNCH_MS))
        // The keyboard may take the first one.
        assertTrue("the search is closed", (1..2).any { device.pressBack() && device.wait(Until.gone(field), 3_000) })
    }

    @Test fun eachTabIsThePageItShowed() = Site().use { site ->
        val app = launched()
        fun opens(name: String) {
            openAsALink("${site.address}/$name")
            says("Page $name, new, at 9", "a link")
            assertFalse("the page has its size before it loads, and keeps it: ${seen()}", "resize" in seen())
        }
        opens("a")
        tap("On")
        says("Page b, new, at 9", "the next page")
        opens("c")
        tap("Push")
        says("Done", "the page has made an entry")
        opens("d")
        tap("Wait")
        site.isAsked("GET /never?d")
        opens("e")
        tap("File")
        site.isAsked("GET /file")
        opens("f")
        tap("Two")
        site.isAsked("GET /never?twice")
        app.endsAndComesBack()
        says("Page twice, known, at 9", "the second of two was on its way")
        val window = TestDoor.windows().live.single()
        for ((at, page) in listOf("b", "pushed", "d", "e").withIndex()) {
            TestDoor.chooseTab(window, at)
            // The server knows the pushed address as a page of its own.
            says(if (page == "pushed") "Page pushed, new, at 9" else "Page $page, known, at 9", "tab $at")
        }
        TestDoor.chooseTab(window, 0)
        says("Page b, known, at 9", "the first again")
        check(device.pressBack())
        says("Page a, known, at 0", "Back goes by the list of before")
    }

    /** Its address alone would be another request. So nothing is sent, and Plain says why, in the person's language. */
    @Test fun aPageOfAFormHasExpired() = Site().use { site ->
        val app = launched()
        openAsALink("${site.address}/form")
        tap("Send")
        says("Answered", "the form was sent")
        app.endsAndComesBack()
        fun saysExpired(words: String, back: String) {
            val isThere = device.wait(Until.hasObject(By.res(ID, "pageStateMessage").text(words)), IsolatedApp.LAUNCH_MS)
            assertTrue("not \"$words\" but ${seen()}, asked ${site.asked}", isThere)
            assertTrue(back, device.hasObject(By.res(ID, "pageStateButton").text(back)))
        }
        saysExpired("This page has expired.", "Back")
        speak("es")
        saysExpired("Esta página ha caducado.", "Atrás")
        device.findObject(By.res(ID, "pageStateButton")).click()
        // Nothing of a page that answered a form is written down, so its site's `sessionStorage` is not there either.
        says("Page form, new, at 9", "the page before")
        assertEquals("once", listOf("POST /answer"), site.asked.filter { "answer" in it })
    }
}
