package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.net.ServerSocket
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What history would be told (docs/plan/02, WE-011), with a real WebView. Which words make a visit: `PageVisitsTests`. */
class WebViewVisitsTests {
    private class Tab(private val stage: Stage) {
        val told = Told()
        val page = stage.page(told)
        val web get() = page.view as WebView

        suspend fun isAt(address: String) = until("$address is there, and not ${told.now}") { told.now.run { this.address == address && !isLoading && !isOnItsWay } }

        suspend fun load(address: String) {
            page.load(address)
            isAt(address)
        }

        suspend fun does(script: String) {
            until("the page takes scripts") { page.scripts.mainFrame != null }
            page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, script, 5.seconds)
        }

        /** By the engine's own word: the state of a page that is loaded again looks as before. */
        suspend fun comesAgain(command: WebViewPage.() -> Unit) {
            val before = told.now.arrival
            page.command()
            until("it has come again, and not ${told.now}") { told.now.run { arrival > before && !isLoading } }
        }

        fun end() = stage.end(page)
    }

    private fun with(answer: (String) -> String? = { null }, onward: (String) -> Pair<Int, String>? = { null }, act: suspend Stage.(TestSite) -> Unit) = TestSite(answer = answer, onward = onward) { path ->
        when {
            path.startsWith("/form") -> "<title>form</title><form id=form method=post action='${path.substringAfter('?')}'><input name=a value=1></form>"
            path.startsWith("/bare") -> "<p>No title."
            else -> "<title>${path.drop(1)}</title><p>$path"
        }
    }.use { site -> onStage { act(site) } }

    private fun TestSite.at(path: String) = "http://localhost:$port/$path"

    /** The case of the iPhone's `PoolTests`. */
    @Test fun whatThePageDoesInItself() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("a"))
        assertEquals(listOf("${site.at("a")} [a]"), tab.told.visits)
        tab.does("history.pushState({}, '', '/a?two'); document.title = 'Two'")
        until("the title is told: ${tab.told.visits}") { tab.told.visits.lastOrNull()?.startsWith(site.at("a?two")) == true && tab.told.visits.last().endsWith("[Two]") }
        tab.does("history.replaceState({}, '', '/a?three')")
        tab.isAt(site.at("a?three"))
        tab.does("location.hash = 'here'")
        tab.isAt(site.at("a?three#here"))
        tab.does("history.replaceState({}, '', '/a?four')")
        tab.isAt(site.at("a?four"))
        tab.comesAgain { reload() }
        still()
        assertEquals("a and a?two: ${tab.told.visits}", 2, tab.told.visits.count { "is now" !in it })
        tab.end()
    }

    @Test fun backAndForwardAreVisitsWithTheirOwnTitles() = with { site ->
        val tab = Tab(this)
        for (name in listOf("a", "b")) tab.load(site.at(name))
        tab.page.goBack()
        tab.isAt(site.at("a"))
        tab.page.goForward()
        tab.isAt(site.at("b"))
        still()
        assertEquals(listOf("a", "b", "a", "b").map { "${site.at(it)} [$it]" }, tab.told.visits)
        tab.end()
    }

    @Test fun aPageThatFailedIsNoneUntilItComes() {
        var isBroken = true
        with(answer = { if (it == "/b" && isBroken) "" else null }) { site ->
            val tab = Tab(this)
            tab.load(site.at("a"))
            tab.page.load(site.at("b"))
            until("it failed, and not ${tab.told.now}") { tab.told.now.run { failure != null && !isLoading } }
            still()
            tab.page.goBack()
            tab.isAt(site.at("a"))
            still()
            assertEquals("the page before never left", listOf("${site.at("a")} [a]"), tab.told.visits)
            tab.page.load(site.at("b"))
            until("it failed again") { tab.told.now.run { failure != null && !isLoading } }
            isBroken = false
            tab.page.reload()
            until("it is there, and not ${tab.told.now}") { tab.told.now.run { failure == null && !isLoading && title == "b" } }
            assertEquals(listOf("a", "b").map { "${site.at(it)} [$it]" }, tab.told.visits)
            tab.end()
        }
    }

    /** Nobody answers over https: one visit, to the address that came. */
    /** Three rules hold this together: the failed page, the try that goes on (`isTriedAgain`), and nothing being told while a page loads. Each looks unused without the others. */
    @Test fun aTryOverHttpsIsNone() {
        val closed = ServerSocket(0).use { it.localPort }
        TestSite { path -> "<title>${path.drop(1)}</title><p>$path" }.use { site ->
            onStage(secure = { if (it.startsWith("http://")) "https://localhost:$closed/" + it.substringAfterLast('/') else null }) {
                val tab = Tab(this)
                for (name in listOf("a", "b")) tab.load(site.at(name))
                still()
                assertEquals(listOf("a", "b").map { "${site.at(it)} [$it]" }, tab.told.visits)
                tab.end()
            }
        }
    }

    /** The answer to a form that nothing kept: WebView asks for it again only if it may, and it may not. */
    @Test fun aPageThatExpiredIsNone() = with(answer = { if (it == "/sent") "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nCache-Control: no-store\r\nContent-Length: 19\r\nConnection: close\r\n\r\n<title>sent</title>" else null }) { site ->
        val tab = Tab(this)
        WebSettingsCompat.setBackForwardCacheEnabled(tab.web.settings, false)
        tab.load(site.at("form?/sent"))
        tab.does("form.submit()")
        tab.isAt(site.at("sent"))
        tab.load(site.at("b"))
        val before = tab.told.visits.toList()
        assertEquals("the form, its answer and b: $before", 3, before.size)
        tab.page.goBack()
        until("it has expired, and not ${tab.told.now}") { tab.told.now.run { failure != null && !isLoading } }
        still()
        assertEquals(before, tab.told.visits)
        assertEquals("and was not sent again", 1, site.count("/sent"))
        tab.end()
    }

    @Test fun aFormToAPlaceInAPageIsOneVisit() = with(onward = { if (it == "/hop") 303 to "/landed" else null }) { site ->
        val tab = Tab(this)
        tab.load(site.at("form?/sent"))
        tab.does("form.action = '/sent#part'; form.submit()")
        tab.isAt(site.at("sent#part"))
        assertTrue(site.last("/sent"), site.last("/sent").startsWith("POST"))
        tab.load(site.at("form?/hop"))
        tab.does("form.submit()")
        tab.isAt(site.at("landed"))
        still()
        assertEquals(listOf("sent", "landed"), tab.told.visits.filter { "form" !in it }.map { it.substringAfter('[').dropLast(1) })
        assertEquals(4, tab.told.visits.size)
        tab.end()
    }

    /** Its letters do not come back in the address: whoever reads history or compares sites has one form. */
    @Test fun anInternationalHostIsToldAsItGoesOut() = with { site ->
        val tab = Tab(this)
        val address = "http://xn--bcher-kva.localhost:${site.port}/bare"
        tab.page.load("http://b\u00fccher.localhost:${site.port}/bare")
        until("it is there, and not ${tab.told.now}") { tab.told.now.run { !isLoading && !isOnItsWay && this.address != null } }
        assertEquals("and without a title it has none", listOf("$address []"), tab.told.visits)
        assertEquals(address, tab.told.now.address)
        tab.end()
    }

    @Test fun anAddressIsNoTitle() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("bare?a=b%20c#d"))
        assertEquals("", tab.told.now.title)
        tab.load(site.at("bare"))
        assertEquals(listOf("bare?a=b%20c#d", "bare").map { "${site.at(it)} []" }, tab.told.visits)
        tab.end()
    }

    @Test fun aFullListTellsAsAShortOne() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("a"))
        tab.does("for (let n = 0; n < 60; n++) history.pushState(null, '', 'n' + n)")
        tab.isAt(site.at("n59"))
        until("the list is full") { tab.web.copyBackForwardList().size == 50 }
        still()
        tab.told.visits.clear()
        tab.does("history.replaceState(null, '', 'other')")
        tab.isAt(site.at("other"))
        tab.comesAgain { reload() }
        still()
        assertEquals(emptyList<String>(), tab.told.visits.filter { "is now" !in it })
        tab.does("history.pushState(null, '', 'n60')")
        tab.isAt(site.at("n60"))
        tab.load(site.at("b"))
        assertEquals(listOf("n60", "b"), tab.told.visits.filter { "is now" !in it }.map { it.substringBefore(' ').substringAfterLast('/') })
        tab.end()
    }

    @Test fun aPageThatIsBroughtBackIsNone() = with { site ->
        val tab = Tab(this)
        tab.page.load(site.at("a"), isReturn = true)
        tab.isAt(site.at("a"))
        still()
        tab.load(site.at("b"))
        assertEquals(listOf("${site.at("b")} [b]"), tab.told.visits.filter { "is now" !in it })
        tab.end()
    }
}
