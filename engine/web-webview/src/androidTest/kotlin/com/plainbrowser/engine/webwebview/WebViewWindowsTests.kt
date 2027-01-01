package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebViewCompat
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Windows that a page opens (docs/plan/02, WE-018), from a real WebView. How many, and where they stand: `PageWindowsTests`. */
class WebViewWindowsTests {
    private fun site() = TestSite { path ->
        val head = "<title>${path.substringBefore('?').drop(1)}</title><meta name=viewport content='width=device-width'>"
        // `window.` everywhere: in an attribute `open` and `close` are the document's.
        fun tap(script: String) = "$head<body style='height:100vh' onclick=\"$script\">"
        when (path.substringBefore('?')) {
            "/link" -> "$head<a href=/child target=_blank rel=opener style='position:fixed;inset:0'>Go</a>"
            "/plainlink" -> "$head<a href=/child target=_blank style='position:fixed;inset:0'>Go</a>"
            "/mail" -> "$head<a href='mailto:heron@example.com' target=_blank style='position:fixed;inset:0'>Go</a>"
            "/script" -> tap("window.w = window.open('/child')")
            "/written" -> tap("window.w = window.open(''); w.document.write('<title>written</title><p>Hello')")
            "/empty" -> tap("window.w = window.open('')")
            "/later" -> tap("window.w = window.open(''); setTimeout(() => { w.location = '/child' }, 300)")
            "/untouched" -> "$head<script>onload = () => { document.title = 'got ' + open('/child') }</script>"
            "/child" -> "$head<body style='height:100vh' onclick='window.close()'><script>document.title = 'child of ' + (opener ? opener.document.title : 'nobody')</script>"
            else -> "$head<p>A page."
        }
    }

    private inner class Opened(private val stage: Stage) {
        val trace = mutableListOf<String>()
        val told = Told()
        lateinit var page: WebViewPage
        val isThere get() = ::page.isInitialized

        fun make(): WebViewPage {
            page = stage.page(told)
            WebViewCompat.addNavigationListener(page.view as WebView, object : NavigationListener {
                override fun onNavigationStarted(navigation: Navigation) { trace += "started ${navigation.url}${if (navigation.wasInitiatedByPage()) " by the page" else ""}" }
                override fun onNavigationCompleted(navigation: Navigation) { trace += "${if (navigation.didCommit()) "came" else "came to nothing"} ${navigation.url}" }
            })
            return page
        }
    }

    /** Taps the page called [name], which opens a window. */
    private suspend fun Stage.opens(name: String, site: TestSite, act: suspend (opener: WebViewPage, from: Told, child: Opened) -> Unit) {
        val from = Told()
        val child = Opened(this)
        from.window = child::make
        val opener = page(from)
        opener.load("http://localhost:${site.port}/$name")
        until("$name is there") { from.now.run { title == name && !isLoading } }
        opener.touch()
        until("$name opens a window") { child.isThere }
        try {
            act(opener, from, child)
        } catch (fault: AssertionError) {
            throw AssertionError("$name: ${fault.message}\n${child.trace}\n${child.told.states}", fault)
        }
        InstrumentationRegistry.getInstrumentation().tell("$name: ${child.trace}, ${child.told.states.map { "${it.address} '${it.title}'${if (it.isLoading) " loading" else ""}" }}")
        end(child.page)
        end(opener)
    }

    private suspend fun WebViewPage.says(script: String) = (scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, script, 5.seconds) as? ScriptAnswer.Value)?.json

    @Test fun aWindowHasItsPageAndKnowsWhoOpenedIt() = onStage {
        site().use { site ->
            for ((name, title) in listOf("link" to "child of link", "script" to "child of script", "plainlink" to "child of nobody")) opens(name, site) { opener, from, child ->
                until("its page is there") { child.told.now.run { this.title == title && !isLoading } }
                assertEquals("http://localhost:${site.port}/child", child.told.now.address)
                assertEquals("one visit", listOf("http://localhost:${site.port}/child [$title]"), child.told.visits)
                assertNotNull("Plain's scripts are in it", child.page.scripts.mainFrame)
                assertEquals("it is the browser that the opener is", site.header("/$name", "User-Agent"), site.header("/child", "User-Agent"))
                assertEquals("true", child.page.says("navigator.userAgent === ${opener.says("navigator.userAgent")}"))
                assertEquals("the opener stays", name, from.now.title)
                assertEquals(0, child.page.historySteps(forward = false, limit = 9).size)
                // Its settings are those of a tab: a page that is kept comes back as it was.
                child.page.touch()
            }
        }
    }

    /** Pages open one to have it by the tap, and fill it later. */
    @Test fun anEmptyWindowIsThePageThatOpenedIt() = onStage {
        site().use { site ->
            opens("written", site) { _, _, child ->
                until("the empty page is there") { child.told.now.run { address == "about:blank" && !isLoading } }
                until("its title") { child.told.now.title == "written" }
                until("something is in it") { !child.told.now.isEmpty }
                assertEquals(emptyList<String>(), child.told.visits)
            }
            opens("later", site) { _, _, child ->
                until("its page is there") { child.told.now.run { title == "child of later" && !isLoading } }
                assertTrue("and until then nothing was", child.told.states.filter { it.address != child.told.now.address || it.isOnItsWay }.all { it.isEmpty })
                assertFalse(child.told.now.isEmpty)
                assertEquals("http://localhost:${site.port}/child", child.told.now.address)
                assertEquals(0, child.page.historySteps(forward = false, limit = 9).size)
            }
        }
    }

    /** No load tells of what the opener writes. */
    @Test fun anEmptyWindowIsEmptyUntilSomebodyWritesIntoIt() = onStage {
        site().use { site ->
            val ways = listOf(
                "w.document.write('<p>Hello')", "w.document.body.append('Hello')", "w.document.body.style.background = 'red'", "w.document.head.append(Object.assign(w.document.createElement('style'), { textContent: 'html { background: red }' }))",
            )
            for (way in ways) opens("empty", site) { opener, _, child ->
                until("the empty page is there") { child.told.now.run { address == "about:blank" && !isLoading } }
                still()
                assertTrue("nobody has written", child.told.now.isEmpty)
                opener.says("{ $way; 1 }")
                until("something is in it: $way") { !child.told.now.isEmpty }
            }
        }
    }

    @Test fun aWindowThatPlainRefusesIsClosedForItsPage() = onStage {
        site().use { site ->
            val from = Told()
            val opener = page(from)
            opener.load("http://localhost:${site.port}/script")
            until("it is there") { from.now.run { title == "script" && !isLoading } }
            opener.touch()
            until("it asks") { "window" in from.moves }
            still()
            assertEquals("true", opener.says("!window.w || w.closed"))
            assertEquals("script", from.now.title)
            assertEquals(0, site.count("/child"))
            end(opener)
        }
    }

    @Test fun withoutATapThereIsNoWindow() = onStage {
        site().use { site ->
            val from = Told()
            val opener = page(from)
            opener.load("http://localhost:${site.port}/untouched")
            until("the script ran") { from.now.title == "got null" }
            assertEquals(emptyList<String>(), from.moves)
            end(opener)
        }
    }

    @Test fun aWindowClosesItself() = onStage {
        site().use { site ->
            opens("script", site) { opener, from, child ->
                until("its page is there") { child.told.now.run { title == "child of script" && !isLoading } }
                child.page.touch()
                until("it closes") { "closes" in child.told.moves }
                assertEquals("its page knows at once", "true", opener.says("w.closed"))
                assertTrue("its opener stays", "closes" !in from.moves)
            }
        }
    }

    @Test fun aLinkToAnAppInANewWindow() = onStage {
        site().use { site ->
            opens("mail", site) { _, _, child ->
                until("the link is told") { child.told.moves.any { it.startsWith("mailto:") } }
                until("the empty page is there") { child.told.now.run { address == "about:blank" && !isLoading } }
                assertNull(child.told.now.failure)
            }
        }
    }

    /** From the empty page of the window, which has nobody of ours. */
    @Test fun aWindowGoesOverHttpsToo() {
        TestSite(isSecure = true) { "<title>${it.drop(1)}, secure</title><script>document.title += ', ' + !!opener</script>" }.use { secure ->
            site().use { site ->
                onStage(secure = { if (it.endsWith("/child")) "https://localhost:${secure.port}/child" else null }) {
                    opens("link", site) { _, _, child ->
                        until("the page is there") { child.told.now.run { title.startsWith("child, secure") && !isLoading } }
                        assertEquals("child, secure, true", child.told.now.title)
                        assertEquals(0, site.count("/child"))
                        // The way over HTTPS starts from the empty page, which has no address to tell.
                        assertEquals("", secure.header("/child", "Referer"))
                        assertEquals(0, child.page.historySteps(forward = false, limit = 9).size)
                    }
                }
                onStage(secure = { if (it.endsWith("/child")) "https://127.0.0.1:${secure.port}/child" else null }) {
                    opens("link", site) { _, _, child -> until("the page comes in the clear") { child.told.now.run { title == "child of link" && !isLoading } } }
                }
            }
        }
    }
}
