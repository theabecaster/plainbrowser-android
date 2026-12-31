package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebViewCompat
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** No page lends its name to another address, whichever the engine tells first: the title or that the page is there. */
class WebViewTitleTests {
    private class Tab(private val stage: Stage) {
        val told = Told()
        val page = stage.page(told)
        private val web = page.view as WebView
        private var onTheirWay = 0

        /** How often the view had another title while its page was not there yet. */
        var early = 0
        private var last = ""

        init {
            WebViewCompat.addNavigationListener(web, object : NavigationListener {
                override fun onNavigationStarted(navigation: Navigation) { if (onTheirWay++ == 0) last = web.title.orEmpty() }
                override fun onNavigationCompleted(navigation: Navigation) { onTheirWay-- }
            })
        }

        /** The title is read between any two words of the engine, so no order of them is left to chance. */
        private val reader: Job = stage.launch {
            while (isActive) {
                if (onTheirWay > 0 && web.title.orEmpty() != last) {
                    last = web.title.orEmpty()
                    early++
                }
                web.webChromeClient?.onReceivedTitle(web, web.title.orEmpty())
                yield()
            }
        }

        suspend fun does(script: String) {
            until("the page takes scripts") { page.scripts.mainFrame != null }
            page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, script, 5.seconds)
        }

        suspend fun isAt(address: String, title: String) =
            until("$title at $address, and not ${told.now}") { told.now.run { this.address == address && this.title == title && !isLoading && !isOnItsWay } }

        /** Every page here begins its title with its own name. A page without one yet has its address for a title. */
        fun end() {
            reader.cancel()
            val wrong = told.states.filterNot { state -> state.address.orEmpty().endsWith(state.title) || state.title.startsWith(state.address.orEmpty().substringAfterLast('/')) }
            assertEquals("a title beside another page's address", emptyList<String>(), wrong.map { "${it.title} at ${it.address}" }.distinct())
            stage.end(page)
        }
    }

    private fun TestSite.at(path: String) = "http://localhost:$port/$path"
    private fun titled(path: String) = "<title>${path.drop(1)}</title><script>onpageshow = e => { if (e.persisted) document.title += ' kept' }</script><p>$path"

    /** A port where nobody answers: the engine's error page has a title of its own. */
    private val nobody = "http://localhost:1/nobody"

    @Test fun theTitleComesBeforeThePage() = TestSite { titled(it) }.use { site ->
        onStage {
            val tab = Tab(this)
            tab.page.load(site.at("a"))
            tab.isAt(site.at("a"), "a")
            tab.does("location.href = 'b'")
            tab.isAt(site.at("b"), "b")
            tab.does("location.href = '$nobody'")
            until("nobody answers") { tab.told.now.run { failure != null && !isLoading } }
            assertTrue("the view had the next title early, or this test shows nothing", tab.early > 0)
            tab.end()
        }
    }

    @Test fun theTitleComesAfterThePage() = TestSite { path -> if (path == "/late") "<p>$path" else titled(path) }.use { site ->
        onStage {
            val tab = Tab(this)
            tab.page.load(site.at("a"))
            tab.isAt(site.at("a"), "a")
            tab.does("location.href = 'late'")
            until("the page is there") { tab.told.now.run { address == site.at("late") && !isLoading } }
            tab.does("document.title = 'late, and named'")
            tab.isAt(site.at("late"), "late, and named")
            tab.end()
        }
    }

    @Test fun backFromTheCache() = TestSite { titled(it) }.use { site ->
        onStage {
            val tab = Tab(this)
            for (name in listOf("a", "b")) {
                tab.page.load(site.at(name))
                tab.isAt(site.at(name), name)
            }
            tab.page.goBack()
            tab.isAt(site.at("a"), "a kept")
            tab.page.goForward()
            tab.isAt(site.at("b"), "b kept")
            tab.end()
        }
    }

    @Test fun aLoadThatIsStopped() {
        val gate = CountDownLatch(1)
        TestSite { path -> if (path == "/slow") gate.await(); titled(path) }.use { site ->
            onStage {
                val tab = Tab(this)
                tab.page.load(site.at("a"))
                tab.isAt(site.at("a"), "a")
                tab.does("setTimeout(() => { document.title = 'a, renamed' }, 0); location.href = 'slow'")
                until("the next load is on its way") { tab.told.now.isLoading }
                still()
                tab.page.stop()
                tab.isAt(site.at("a"), "a, renamed")
                gate.countDown()
                still()
                assertEquals("a, renamed", tab.told.now.title)
                tab.end()
            }
        }
    }
}
