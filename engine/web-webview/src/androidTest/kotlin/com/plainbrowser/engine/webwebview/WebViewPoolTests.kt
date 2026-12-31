package com.plainbrowser.engine.webwebview

import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageWord
import com.plainbrowser.engine.web.PopupNotice
import com.plainbrowser.engine.web.SiteList
import com.plainbrowser.engine.web.SiteLists
import com.plainbrowser.engine.web.TabShell
import com.plainbrowser.engine.web.Tier
import com.plainbrowser.engine.web.WindowEngines
import com.plainbrowser.engine.web.scripts.ScriptWorld
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pool over a real engine, with room for one page. A process has one pool, so the tests share it. */
class WebViewPoolTests {
    private class Shell : TabShell {
        val said = mutableListOf<String>()
        lateinit var window: WindowEngines
        var child: EngineTab? = null
        override fun opened(tab: EngineTab, from: EngineTab): Boolean {
            child = tab
            window.show(listOf(tab))
            return true
        }
        override fun wantsToClose(tab: EngineTab) { said += "closes ${if (tab === child) "the window" else "another"}" }
        override fun openOutside(tab: EngineTab, address: String) = true.also { said += "opens $address" }
        override fun ask(tab: EngineTab, word: PageWord, answer: (Boolean) -> Unit) { said += "asks $word" }
        override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit = {}.also { answer(question.unasked) }
        override fun tell(tab: EngineTab, word: PageWord) { said += "tells $word" }
        override fun pressed(tab: EngineTab, element: PressedElement) { said += "pressed" }
        override val searchEngine = null
        var owned: String? = null
        override fun openInApp(tab: EngineTab, address: String) = (address == owned).also { if (it) said += "app $address" }
        override val permissions get() = error("no page asks here")
        val allowed = hashSetOf<String>()
        override val popupSites = SiteLists(object : SiteList {
            override fun contains(site: String) = site in allowed
            override fun set(site: String, isIn: Boolean) { if (isIn) allowed += site else allowed -= site }
        })
        var notice: PopupNotice? = null
        override fun heldBack(tab: EngineTab, notice: PopupNotice): () -> Unit {
            this.notice = notice
            return {}
        }
        override fun followOwn(tab: EngineTab, address: String) { said += "follows $address" }
    }

    @Test fun aTapThatOpensAWindow() = TestSite { path ->
        "<title>${path.drop(1)}</title><meta name=viewport content='width=device-width'>" + when (path) {
            "/mail" -> "<a href='mailto:heron@example.com' target=_blank style='position:fixed;inset:0'>Go</a>"
            "/link" -> "<a href=/child target=_blank style='position:fixed;inset:0'>Go</a>"
            else -> "<p>A page."
        }
    }.use { site ->
        onStage {
            val pool = pool()
            lateinit var last: WebViewPage
            shell.window = window { last = it }
            suspend fun taps(name: String): EngineTab {
                val tab = pool.makeTab()
                shell.window.show(listOf(tab))
                tab.load("http://localhost:${site.port}/$name")
                until("$name is there") { tab.state.value.run { title == name && !isLoading } }
                last.touch()
                return tab
            }

            val opener = taps("link")
            until("the page of the window") { shell.child?.state?.value?.run { title == "child" && !isLoading } == true }
            assertEquals("there is room for one", listOf(Tier.Discarded, Tier.Live), listOf(opener, shell.child!!).map { it.tier.value })
            assertEquals("http://localhost:${site.port}/link", opener.state.value.address)
            pool.close(shell.child!!)
            pool.close(opener)
            shell.child = null

            taps("mail")
            until("the window closes: ${shell.said}") { "closes the window" in shell.said }
            assertEquals(listOf("opens mailto:heron@example.com", "closes the window"), shell.said)
            pool.close(shell.child!!)
            shell.window.leave()
        }
    }

    /** The person opens one that was held back and allows its site, whose next one then opens by itself. */
    @Test fun aWindowThatWasHeldBack() = TestSite { path ->
        "<title>${path.substringBefore('?').drop(1)}</title>" +
            if (path.startsWith("/untouched")) "<script>onload = () => window.open(location.href.replace('localhost', '127.0.0.1').replace('untouched', 'child'))</script>" else "<p>A page."
    }.use { site ->
        onStage {
            val pool = pool()
            shell.window = window {}
            shell.notice = null
            for ((way, isOwn) in listOf("none" to true, "cross-site" to false)) {
                shell.child = null
                // An address of its own: a page that is kept asks no server.
                val path = "/child?$way"
                val far = "http://127.0.0.1:${site.port}$path"
                val tab = pool.makeTab()
                shell.window.show(listOf(tab))
                tab.load("http://localhost:${site.port}/untouched?$way")
                if (isOwn) {
                    until("it is told") { shell.notice != null }
                    assertEquals("localhost", shell.notice!!.site)
                    assertEquals(null, shell.child)
                    assertTrue(shell.notice!!.allow())
                }
                until("the window opens") { shell.child != null }
                val child = shell.child!!
                fun isThere() = child.state.value.run { title == "child" && !isLoading && child.tier.value == Tier.Live }
                assertEquals("it shows at once where it goes", far, child.state.value.address)
                until("its page is there") { isThere() }
                assertEquals("$way: asked for once", 1, site.count(path))
                assertEquals(way, site.header(path, "Sec-Fetch-Site"))
                assertEquals("", site.header(path, "Referer"))
                // Its view goes, and Plain's own list brings the page back.
                shell.window.show(listOf(tab))
                until("there is room for one") { child.tier.value == Tier.Discarded }
                shell.window.show(listOf(child))
                until("its page is there again") { isThere() }
                child.state.value.run { assertEquals(listOf(far, false, false), listOf(address, canGoBack, canGoForward)) }
                assertEquals(0, child.historySteps(forward = false).size)
                pool.close(child)
                pool.close(tab)
            }
            shell.window.leave()
        }
    }

    // --- The one list of a tab (docs/plan/02, 2.7) ---

    private class Listed(private val stage: Stage, private val site: TestSite) {
        private val pool = stage.pool()
        lateinit var last: WebViewPage
        private val window = stage.window { last = it }
        val tab = pool.makeTab()
        private val other = pool.makeTab()

        init { window.show(listOf(tab)) }

        fun at(name: String) = "http://localhost:${site.port}/$name"
        suspend fun isAt(name: String) = until("$name is there, and not ${tab.state.value}") { tab.state.value.run { address == at(name) && !isLoading && !isOnItsWay && !isExpired } }
        suspend fun load(vararg names: String) = names.forEach {
            tab.load(at(it))
            isAt(it)
        }
        suspend fun does(script: String) {
            until("the page takes scripts") { last.scripts.mainFrame != null }
            last.scripts.evaluate(last.scripts.mainFrame!!, ScriptWorld.PAGE, script, 5.seconds)
        }

        /** There is room for one page, so this one goes, and comes back with nothing but Plain's list. */
        suspend fun loses() {
            window.show(listOf(other))
            other.load(at("other"))
            until("the other is there") { other.state.value.run { address == at("other") && !isLoading } }
            assertEquals(Tier.Discarded, tab.tier.value)
            window.show(listOf(tab))
        }

        fun list(forward: Boolean) = tab.historySteps(forward).map { "${it.offset} ${it.title}" }
        fun end() {
            pool.close(tab)
            pool.close(other)
            window.leave()
        }
    }

    private fun listed(act: suspend Listed.(TestSite) -> Unit) = TestSite(onward = { if (it == "/on") 303 to "/done" else null }) { path ->
        "<title>${path.drop(1)}</title><p>A page.<form method=post action=/sent><input name=word value=heron></form><form method=post action=/on><input name=word value=bittern></form>"
    }.use { site -> onStage { Listed(this, site).run { act(site); end() } } }

    @Test fun aTabThatComesBackGoesByItsOwnListAndNeverSendsAForm() = listed { site ->
        load("a", "b")
        does("document.forms[0].submit()")
        isAt("sent")
        load("d", "e")
        assertEquals(listOf("-1 d", "-2 sent", "-3 b", "-4 a"), list(forward = false))
        loses()
        isAt("e")
        assertEquals(listOf("-1 d", "-2 sent", "-3 b", "-4 a"), list(forward = false))
        tab.goBack()
        isAt("d")
        assertEquals(listOf("1 e"), list(forward = true))
        tab.goBack()
        assertTrue("${tab.state.value}", tab.state.value.run { isExpired && address == at("sent") && canGoBack && canGoForward })
        tab.goBack()
        isAt("b")
        for (name in listOf("sent", "d", "e")) {
            tab.goForward()
            if (name == "sent") assertTrue(tab.state.value.isExpired) else isAt(name)
        }
        assertEquals("one form, and no request for its answer", 1, site.count("/sent"))
        tab.go(tab.historySteps(forward = false).last())
        isAt("a")
        assertEquals(listOf("1 b", "2 sent", "3 d", "4 e"), list(forward = true))
        // A new page from here cuts them off, and the engine has the one before it.
        load("x")
        assertEquals(emptyList<String>(), list(forward = true))
        tab.goBack()
        isAt("a")
        assertEquals(listOf("1 x"), list(forward = true))
    }

    @Test fun aPageToWhichAFormWasSentOnIsAPageLikeAnyOther() = listed { site ->
        load("a")
        does("document.forms[1].submit()")
        isAt("done")
        loses()
        isAt("done")
        assertEquals(1, site.count("/on"))
    }

    @Test fun backWhereNobodyTouchedAPageStillGoesBack() = listed {
        load("a")
        does("location.href = 'b'")
        isAt("b")
        assertFalse("the engine would not go", last.canGo(forward = false))
        assertTrue(tab.state.value.canGoBack)
        tab.goBack()
        isAt("a")
        assertEquals(listOf("1 b"), list(forward = true))
        tab.goForward()
        isAt("b")
    }

    @Test fun aStepThatIsStoppedLeavesThePage() = listed { site ->
        load("a", "b")
        loses()
        isAt("b")
        tab.goBack()
        tab.stop()
        isAt("b")
        assertEquals(listOf("-1 a"), list(forward = false))
        does("history.pushState(null, '', 'b2')")
        isAt("b2")
        assertEquals(2, tab.historySteps(forward = false).size)
        assertTrue(site.count("/b") <= 2)
    }

    private companion object {
        private val shell = Shell()
        private var one: EnginePool? = null

        /** Its engine outlives the window of the test that made it. */
        private fun Stage.pool() = one ?: EnginePool(factory, MainLater(), shell, factory.testGate(), mostPages = 1).also {
            one = it
            it.prepare()
        }

        private fun Stage.window(added: (WebViewPage) -> Unit) = pool().window(object : PageParent by ground {
            override fun add(page: EngineView, pane: Int, below: Boolean) {
                added(page as WebViewPage)
                ground.add(page, pane, below)
            }
        }).also { it.isSeen = true }
    }
}
