package com.plainbrowser.uitests

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.support.TestServer
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The one pool of the process and the browser's own windows, seen from outside: part 2 of the engine contract (docs/plan/01, 2.10). The page counts its loads
 * at the server and says which one it is. What the page itself notices of all this is `PagesOnThePhoneTest`'s to show.
 */
@OpensPages
@RunWith(AndroidJUnit4::class)
class EnginePoolTests {
    @After fun end() { shell("am force-stop $ID") }

    private fun launched() = IsolatedApp().apply {
        launch()
        waitForStoreReady()
    }

    private fun shows(load: Int, why: String) =
        assertTrue("$why: load $load is not on the screen", device.wait(Until.hasObject(By.pkg(ID).text("Load $load")), IsolatedApp.LAUNCH_MS))

    /** The page on the screen is still the first load, and the server gives the next one the number two: nothing was loaded unseen. */
    private fun TestServer.loadedOnce(why: String) {
        shows(1, why)
        open("/count")
        shows(2, "$why, and then the next page")
    }

    @Test fun aPageThroughThePool() = TestServer().use { server ->
        val _ = launched()
        server.open("/count")
        shows(1, "a link")
        assertEquals("http://${server.address("/count")}*", TestDoor.window().tabs)
    }

    @Test fun reattachAfterRecreateWithoutAReload() = TestServer().use { server ->
        val _ = launched()
        server.open("/count")
        shows(1, "before")
        val before = TestDoor.windows()
        TestDoor.recreate(before.live.single())
        assertTrue("another Activity", IsolatedApp.waitFor { true.takeIf { TestDoor.windows().made == before.made + 1 } } != null)
        assertEquals("the same window", before.live, TestDoor.windows().live)
        server.loadedOnce("in the new Activity")
    }

    /** Its tab goes to a second window, which lies over the first: only there can the page be seen. */
    @Test fun aViewFromOneHostToAnother() = TestServer().use { server ->
        val app = launched()
        server.open("/count")
        shows(1, "in the first window")
        val first = TestDoor.windows().live.single()
        app.openBeside()
        val second = TestDoor.windows().live.single { it != first }
        assertTrue("the second window covers the page", device.wait(Until.gone(By.pkg(ID).text("Load 1")), IsolatedApp.waitMs))
        TestDoor.moveTabs(from = first, to = second)
        // It comes without being chosen, as on the iPhone.
        TestDoor.chooseTab(second, at = TestDoor.window(second).tabs.split(' ').indexOfFirst { it.startsWith("http://${server.address("/count")}") })
        server.loadedOnce("in the second window")
        assertEquals(second, TestDoor.windows().live.single())
    }

    /** Says what it finds of the visits before, and leaves something itself. */
    private class Visited : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val address = "http://localhost:${socket.localPort}/"

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) try {
                    socket.accept().use {
                        it.soTimeout = 5_000
                        val lines = it.getInputStream().bufferedReader().run { generateSequence { readLine()?.takeIf(String::isNotEmpty) }.toList() }
                        val isPage = lines.firstOrNull()?.startsWith("GET / ") == true
                        val body = if (isPage) PAGE.replace("SENT", if (lines.any { it.startsWith("Cookie:", ignoreCase = true) }) "known" else "new") else ""
                        it.getOutputStream().write("HTTP/1.1 ${if (isPage) "200 OK" else "404 No"}\r\nContent-Type: text/html\r\nCache-Control: no-store\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    }
                } catch (_: IOException) { /* The browser went away, or the test is over. */ }
            }
        }

        override fun close() = socket.close()

        private companion object {
            const val PAGE = "<title>Visit</title><p id=p></p><script>p.textContent = 'Server SENT, page ' + (localStorage.a ? 'known' : 'new'); localStorage.a = 1; document.cookie = 'a=1; max-age=9999'</script>"
        }
    }

    private fun says(words: String, why: String) = assertTrue("$why: not \"$words\"", device.wait(Until.hasObject(By.pkg(ID).text(words)), IsolatedApp.LAUNCH_MS))

    /** What a private tab leaves is there for the next one of the same session, and for nobody after its end or after the end of Plain. */
    @Test fun privateWipeAlsoAtTheNextLaunch() = Visited().use { site ->
        fun opens(why: String, words: String) {
            TestDoor.openPrivateTab(TestDoor.windows().live.single(), site.address)
            says(words, why)
        }
        val app = launched()
        opens("the first private tab", "Server new, page new")
        opens("the second of the same session", "Server known, page known")
        TestDoor.closePrivateTabs(TestDoor.windows().live.single())
        assertTrue("no page of it is left", device.wait(Until.gone(By.pkg(ID).text("Server known, page known")), IsolatedApp.waitMs))
        opens("after its last tab", "Server new, page new")
        opens("the control", "Server known, page known")
        app.launch()
        app.waitForStoreReady()
        opens("after the end of Plain", "Server new, page new")
        openAsALink(site.address)
        says("Server new, page new", "an ordinary tab")
    }

    /** The sentence has to be true: closing Plain ends the process that can open no more private sessions, and no other one. */
    @Test fun closingPlainBringsPrivateTabsBack() = Visited().use { site ->
        fun launched(vararg arguments: String) = IsolatedApp(*arguments, store = TestIsolation.TEST_STORE).apply {
            launch()
            waitForStoreReady()
        }
        fun isPrivate(address: String) = TestDoor.openPrivateTab(TestDoor.windows().live.single(), address)
        val _ = launched(TestIsolation.RESET)
        val _ = launched()
        isPrivate(site.address)
        says("Server new, page new", "the control")
        val before = pid()
        TestDoor.close(TestDoor.windows().live.single())
        assertTrue("the window is gone", IsolatedApp.waitFor { true.takeIf { TestDoor.windows().live.isEmpty() } } != null)
        assertEquals("an ordinary process stays", before, pid())

        val _ = launched("-PlainEngine", "full")
        openAsALink(site.address)
        assertTrue("ordinary tabs go on", device.wait(Until.hasObject(By.pkg(ID).textStartsWith("Server ")), IsolatedApp.LAUNCH_MS))
        isPrivate(site.address)
        assertTrue("the sentence", device.wait(Until.hasObject(By.res(ID, "pageStateMessage").text("Private tabs work again once you close Plain and open it.")), IsolatedApp.LAUNCH_MS))
        assertFalse("no button could help", device.hasObject(By.res(ID, "pageStateButton")))
        assertTrue("the address stays: ${spoken()}", IsolatedApp.waitFor { spoken()?.takeIf { "localhost" in it } } != null)
        TestDoor.closePrivateTabs(TestDoor.windows().live.single())
        assertTrue("the ordinary page is there again", device.wait(Until.gone(By.res(ID, "pageStateMessage")), IsolatedApp.waitMs))
        val full = pid()
        IsolatedApp.startAsAnotherApp(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://heron.example/a").setPackage(ID).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertTrue("the card for a share", device.wait(Until.hasObject(By.text("Read Later")), IsolatedApp.waitMs))
        TestDoor.close(TestDoor.windows().live.single())
        assertTrue("the window is gone", IsolatedApp.waitFor { true.takeIf { TestDoor.windows().live.isEmpty() } } != null)
        assertEquals("the card keeps the process", null, IsolatedApp.waitFor(3_000) { true.takeIf { pid() != full } })
        device.findObject(By.text("Cancel")).click()
        assertTrue("the card is gone", device.wait(Until.gone(By.text("Read Later")), IsolatedApp.waitMs))
        openAsALink(site.address)
        assertTrue("another window", IsolatedApp.waitFor { TestDoor.windows().live.singleOrNull() } != null)
        assertEquals(full, pid())
        TestDoor.close(TestDoor.windows().live.single())
        assertTrue("this process ends", IsolatedApp.waitFor(IsolatedApp.LAUNCH_MS) { true.takeIf { !IsolatedApp.isRunning } } != null)

        // As a person does it: with the private tab still open, and its card taken out of Recents.
        val _ = launched("-PlainEngine", "full")
        isPrivate(site.address)
        assertTrue("the sentence again", device.wait(Until.hasObject(By.res(ID, "pageStateMessage")), IsolatedApp.LAUNCH_MS))
        val task = TestDoor.window().task
        check(device.pressHome())
        val _ = shell("am stack remove $task")
        assertTrue("it ends behind a card that is taken away", IsolatedApp.waitFor(IsolatedApp.LAUNCH_MS) { true.takeIf { !IsolatedApp.isRunning } } != null)

        val _ = launched()
        isPrivate(site.address)
        says("Server new, page new", "a private tab after it")
    }

    /** What the pill says of the page: it draws its words itself, so it has no text. */
    private fun spoken(): String? {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.clearCache()
        return automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("$ID:id/browserAddress")?.firstOrNull()?.stateDescription?.toString()
    }

    private fun pid() = shell("pidof $ID").trim()

    @Test fun onePoolPerProcess() {
        val _ = launched()
        assertEquals("there is one EnginePool in the process", TestDoor.secondPool())
    }
}
