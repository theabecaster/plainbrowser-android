package com.plainbrowser.engine.webwebview

import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.engine.web.DownloadWish
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.PageWord
import com.plainbrowser.engine.web.PopupNotice
import com.plainbrowser.engine.web.SiteList
import com.plainbrowser.engine.web.SiteLists
import com.plainbrowser.engine.web.TabShell
import com.plainbrowser.engine.web.Tier
import com.plainbrowser.engine.web.WindowEngines
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The pool over a real engine, with room for one page. A process has one pool, so the tests share it. */
class WebViewPoolTests {
    internal class Shell : TabShell {
        override fun privateSessionEnded() = Unit
        val said = mutableListOf<String>()
        lateinit var window: WindowEngines
        var child: EngineTab? = null
        override fun opened(tab: EngineTab, from: EngineTab): Boolean {
            child = tab
            window.show(listOf(tab))
            return true
        }
        override fun isInFront(tab: EngineTab) = true
        override fun wantsToClose(tab: EngineTab) { said += "closes ${if (tab === child) "the window" else "another"}" }
        override fun openOutside(tab: EngineTab, address: String) = true.also { said += "opens $address" }
        override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit = {}.also { said += "asks ${question.word}"; answer(question.unasked) }
        override fun tell(tab: EngineTab, word: PageWord) { said += "tells $word" }
        override fun pressed(tab: EngineTab, element: PressedElement) { said += "pressed" }
        override val searchEngine = null
        var owned: String? = null
        override fun openInApp(tab: EngineTab, address: String) = (address == owned).also { if (it) said += "app $address" }
        override val permissions = NoShell.permissions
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
        override fun brings(tab: EngineTab, file: DownloadWish, mayAsk: Boolean) { said += "brings a file" }
    }

    @Test fun aTapThatOpensAWindow() = TestSite(onward = { if (it == "/on") 303 to "/done" else null }) { path ->
        "<title>${path.drop(1)}</title><meta name=viewport content='width=device-width'>" + when (path) {
            "/mail" -> "<a href='mailto:heron@example.com' target=_blank style='position:fixed;inset:0'>Go</a>"
            "/link" -> "<a href=/child target=_blank style='position:fixed;inset:0'>Go</a>"
            "/pay", "/signin" -> "<form method=post target=_blank action=${if (path == "/pay") "/child" else "/on"}><input name=word value=heron><button style='position:fixed;inset:0'>Go</button></form>"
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

            // As sign-in windows do it.
            for ((name, title, kind) in listOf(Triple("pay", "child", PageEntry.Kind.Form), Triple("signin", "done", PageEntry.Kind.Page))) {
                val from = taps(name)
                until("$name: the page of the window") { shell.child?.state?.value?.run { this.title == title && !isLoading } == true }
                assertEquals(name, kind, shell.child!!.restoration()!!.run { entries[current].kind })
                pool.close(shell.child!!)
                pool.close(from)
                shell.child = null
            }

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
        suspend fun does(script: String) { val _ = says(script) }

        /** As JSON. */
        suspend fun says(script: String): String {
            until("the page takes scripts") { last.scripts.mainFrame != null }
            return when (val answer = last.scripts.evaluate(last.scripts.mainFrame!!, ScriptWorld.PAGE, script, 5.seconds)) {
                is ScriptAnswer.Value -> answer.json
                else -> "$answer"
            }
        }

        /** The engine puts a page on a whole pixel of the screen, which may be none of the page's. */
        suspend fun hasTold(y: Int) {
            does("scrollTo(0, $y)")
            try { until("the page has told its place") { tab.restoration()?.scroll?.y?.roundToInt() == y } } catch (_: AssertionError) {
                fail("the app has ${tab.restoration()?.scroll?.y}, and the page is at ${says("scrollY")}")
            }
        }

        /** The page looks at each frame. */
        suspend fun comesToBe(script: String) {
            does("(function look() { if ($script) document.title = 'so'; else requestAnimationFrame(look); })(); 0")
            try { until(script) { tab.state.value.title == "so" } } catch (_: AssertionError) {
                fail("never: $script, but ${says("[scrollY, document.documentElement.scrollHeight, sessionStorage.length, window.wasKept, document.readyState, document.visibilityState, window.steps]")}")
            }
        }

        /** There is room for one page, so this one goes, and comes back with nothing but Plain's list. */
        suspend fun loses() {
            window.show(listOf(other))
            other.load(at("other"))
            until("the other is there") { other.state.value.run { address == at("other") && !isLoading } }
            assertEquals(Tier.Discarded, tab.tier.value)
            window.show(listOf(tab))
        }

        /** The tab of a start of Plain, whose file is not read yet. */
        fun comesBack(name: String) = pool.makeTab(address = at(name), isAwaited = true).also { window.show(listOf(it)) }
        fun leaves(back: EngineTab) {
            pool.close(back)
            end()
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

    /** It is the person's own Reload. Its site counts every request for that address, whatever its method. */
    @Test fun aPullSendsTheFormOfItsPageOnceMore() = listed { site ->
        load("a")
        does("document.forms[0].submit()")
        isAt("sent")
        assertEquals("the person sent it", 1, site.count("/sent"))
        tab.reloadAtTop()
        until("it is sent again") { site.count("/sent") == 2 }
        isAt("sent")
        still()
        assertEquals("once, and as a form", 2 to "POST", site.count("/sent") to site.last("/sent").substringBefore(' '))
        assertEquals(listOf("-1 a"), list(forward = false))
    }

    /** The answer may be there before the main thread has a turn. */
    @Test fun aFormIsKnownAsOneHoweverQuickItsAnswer() = listed {
        for (round in 1..12) {
            load("a$round")
            does("document.forms[0].submit()")
            isAt("sent")
            assertEquals("round $round", PageEntry.Kind.Form, tab.restoration()!!.run { entries[current].kind })
        }
    }

    /** Each page that comes says in its title how it was asked for. The engine may put the page of a link in the place of the form's. */
    @Test fun noPageOfAFormCountsAsAnOrdinaryOne() {
        lateinit var site: TestSite
        site = TestSite { path -> "<!doctype html><title>${if (path == "/sent") "sent ${site.isForm}" else path.drop(1)}</title><form method=post action='/sent'></form>" }
        site.use {
            site.isStored = false
            onStage {
                Listed(this, site).run {
                    val wrong = mutableListOf<String>()
                    var pages = 0
                    val looking = launch {
                        tab.state.collect { now ->
                            if (now.isLoading || now.isOnItsWay || !now.title.startsWith("sent ")) return@collect
                            val entry = tab.restoration()!!.run { entries[current] }
                            pages++
                            if (entry.title == "sent true" && entry.kind != PageEntry.Kind.Form) wrong += "$entry"
                        }
                    }
                    fun kind() = tab.restoration()!!.run { entries[current].kind }
                    load("sent")
                    assertEquals("before any form", PageEntry.Kind.Page, kind())
                    for (round in 1..6) {
                        load("a$round")
                        assertEquals("another address", PageEntry.Kind.Page, kind())
                        does("document.forms[0].submit(); setTimeout(() => { location.href = '/sent' }, ${round - 1})")
                        isAt("sent")
                        does("location.href = '/sent'")
                        until("round $round: the page of the link") { tab.state.value.run { !isLoading && title == "sent false" } }
                        does("document.forms[0].submit()")
                        until("round $round: the page of the form") { tab.state.value.run { !isLoading && title == "sent true" } }
                    }
                    looking.cancel()
                    assertEquals(emptyList<String>(), wrong)
                    assertTrue("$pages", pages >= 12)
                    end()
                }
            }
        }
    }

    /** Whatever became of the form: a link elsewhere leads to an ordinary page. */
    @Test fun aFormThatCameToNothingLeavesNothingForTheNextPage() {
        val nothing = "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
        val file = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=a.bin\r\nContent-Length: 1\r\nConnection: close\r\n\r\na"
        for ((what, answer) in listOf("nothing" to nothing, "a download" to file, "stopped" to null)) {
            val path = if (answer == null) "/hold-form" else "/sent"
            TestSite(answer = { if (it == path) answer else null }, onward = { if (it == "/back") 303 to "/a" else null }) { "<title>${it.drop(1)}</title><form method=post action='$path'><input name=word value=heron></form>" }.use { site ->
                site.isStored = false
                onStage {
                    Listed(this, site).run {
                        fun kind() = tab.restoration()!!.run { entries[current].kind }
                        load("a")
                        does("document.forms[0].submit()")
                        until("$what: the form is there") { site.last(path).startsWith("POST") }
                        if (answer == null) last.stop()
                        until("$what: it is over") { !tab.state.value.isLoading }
                        if (answer == null) site.letGo()
                        does("location.href = '/b'")
                        isAt("b")
                        assertEquals(what, PageEntry.Kind.Page, kind())
                        // Sent back to the page with the form, as after a sign-in that failed.
                        does("document.forms[0].action = '/back'; document.forms[0].submit()")
                        isAt("a")
                        assertEquals(what, PageEntry.Kind.Page, kind())
                        last.reload()
                        until("$what: loaded again") { site.count("/a") == 3 && !tab.state.value.isLoading }
                        assertEquals(what, PageEntry.Kind.Page, kind())
                        end()
                    }
                }
            }
        }
    }

    @Test fun aPageToWhichAFormWasSentOnIsAPageLikeAnyOther() = listed { site ->
        load("a")
        does("document.forms[1].submit()")
        isAt("done")
        loses()
        isAt("done")
        assertEquals(1, site.count("/on"))
    }

    /** No connection as Plain starts, and the tab's file comes only after its page has failed. */
    @Test fun aFormWhosePageFailedBeforeTheFileCameIsNeverAskedForAgain() {
        // No page comes from the engine's cache, so that the server counts each.
        fun site(at: Int = 0) = TestSite(at = at) { "<title>${it.drop(1)}</title><form method=post action=/sent><input name=word value=heron></form>" }.also { it.isStored = false }
        val first = site()
        val there = first.port
        onStage {
            Listed(this, first).run {
                load("a")
                does("document.forms[0].submit()")
                isAt("sent")
                val stored = tab.restoration()!!
                first.close()
                val back = comesBack("sent")
                back.waitsNoLonger()
                until("it has failed, and not ${back.state.value}") { back.state.value.run { failure != null && !isLoading } }
                back.comesBack(stored)
                site(there).use { again ->
                    fun hasExpired(now: String) = assertEquals(now, listOf(true, at("sent"), 0), listOf(back.state.value.isExpired, back.state.value.address, again.count("/sent")))
                    back.reload()
                    hasExpired("Reload")
                    back.goBack()
                    until("a is there, and not ${back.state.value}") { back.state.value.run { address == at("a") && !isLoading && !isOnItsWay } }
                    back.goForward()
                    hasExpired("Forward")
                    back.reload()
                    hasExpired("Reload of what has expired")
                    assertEquals(1, again.count("/a"))
                }
                leaves(back)
            }
        }
    }

    /** The server keeps the method (307, 308), and may still send on to a page after that. */
    @Test fun aFormThatIsSentOnAsAFormStaysOne() = TestSite(onward = { path ->
        when (path) { "/keep307" -> 307 to "/sent"; "/keep308" -> 308 to "/sent"; "/keep" -> 307 to "/on"; "/on" -> 303 to "/done"; else -> null }
    }) { path -> "<title>${path.drop(1)}</title><form method=post><input name=word value=heron></form>" }.use { site ->
        onStage {
            Listed(this, site).run {
                site.isStored = false
                for ((way, to) in listOf("keep307" to "sent", "keep308" to "sent", "keep" to "done")) {
                    load("a")
                    does("document.forms[0].action = '/$way'; document.forms[0].submit()")
                    isAt(to)
                    assertEquals(way, if (to == "sent") "POST" else "GET", site.last("/$to").substringBefore(' '))
                    assertEquals(way, if (to == "sent") PageEntry.Kind.Form else PageEntry.Kind.Page, tab.restoration()!!.run { entries[current].kind })
                }
                end()
            }
        }
    }

    @Test fun aFormThatRewritesItsAddressIsNotAskedForAgain() = listed { site ->
        load("a")
        does("document.forms[0].submit()")
        isAt("sent")
        does("history.replaceState(null, '', '/receipt')")
        isAt("receipt")
        loses()
        until("it has expired, and not ${tab.state.value}") { tab.state.value.isExpired }
        assertEquals(at("receipt") to 0, tab.state.value.address to site.count("/receipt"))
        load("b")
        does("document.forms[0].submit()")
        isAt("sent")
        does("history.pushState(null, '', '/added')")
        isAt("added")
        assertEquals(listOf(PageEntry.Kind.Form, PageEntry.Kind.Page), tab.restoration()!!.entries.takeLast(2).map { it.kind })
    }

    /** The engine goes from one to the other without a load. */
    @Test fun aStepWithinOnePageKeepsTheList() = listed {
        load("a", "b#one", "b#two", "b#three")
        val before = tab.restoration()!!.entries.map { it.address }
        loses()
        isAt("b#three")
        for ((name, back) in listOf("b#two" to 2, "b#one" to 1)) {
            tab.goBack()
            isAt(name)
            assertEquals(name, back, tab.historySteps(forward = false).size)
            assertEquals(name, before, tab.restoration()!!.entries.map { it.address })
        }
        tab.goForward()
        isAt("b#two")
        assertEquals(before to 2, tab.restoration()!!.run { entries.map { it.address } to current })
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

    // --- What a page gets back ---

    private fun tall(act: suspend Listed.(TestSite) -> Unit) = TestSite { path ->
        "<!doctype html><title>${path.drop(1)}</title><script>const steps = window.steps = []; const step = what => steps.push([what, Math.round(performance.now()), Math.round(scrollY), innerHeight, document.visibilityState].join(' ')); step('start'); for (const type of ['load', 'scroll', 'resize', 'visibilitychange']) addEventListener(type, () => step(type)); addEventListener('pageshow', e => { window.wasKept = e.persisted })</script><body style='height:9000px;margin:0'><p>A page."
    }.use { site -> onStage { Listed(this, site).run { act(site); end() } } }

    @Test fun thePlaceAndTheStorageComeBackWithTheView() = tall {
        load("a")
        does("sessionStorage.bird = 'heron'")
        hasTold(1200)
        assertEquals("""[["bird","heron"]]""", tab.freshRestoration(5.seconds)!!.storage?.values)
        loses()
        isAt("a")
        comesToBe("Math.round(scrollY) === 1200 && sessionStorage.bird === 'heron'")
        // They were for that page and that time alone.
        does("sessionStorage.clear()")
        load("b")
        assertEquals("[0,0]", says("[scrollY, sessionStorage.length]"))
        load("a")
        assertEquals("[0,0]", says("[scrollY, sessionStorage.length]"))
    }

    @Test fun theyComeBackAlsoWhenThePageIsSlow() = tall { site ->
        site.isStored = false
        load("a")
        does("sessionStorage.bird = 'heron'")
        hasTold(1200)
        val _ = tab.freshRestoration(5.seconds)
        site.holdsBodyOf = "/a"
        loses()
        until("the engine is on the page") { tab.state.value.run { address == at("a") && !isOnItsWay } && site.count("/a") == 2 }
        site.letBodyGo()
        isAt("a")
        comesToBe("Math.round(scrollY) === 1200 && sessionStorage.bird === 'heron'")
    }

    /** An answer without a page, none at all, and a page that Plain refuses. */
    @Test fun whatWasKeptEndsWithTheLoadThatItWasFor() {
        for ((answer, isReloaded) in listOf("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n", "", null).flatMap { listOf(it to false, it to true) }) {
            val isGone = AtomicBoolean()
            val refusals = AtomicInteger()
            if (answer == null) rules = object : PageRules {
                override val hasAny = true
                override fun stops(address: String) = (isGone.get() && address.endsWith("/a")).also { if (it) refusals.incrementAndGet() }
            }
            try {
                TestSite(answer = { if (isGone.get() && it == "/a") answer else null }) { path -> "<!doctype html><title>${path.drop(1)}</title><body style='height:9000px;margin:0'><p>A page." }.use { site ->
                    site.isStored = false
                    onStage {
                        Listed(this, site).run {
                            load("a")
                            does("sessionStorage.bird = 'heron'")
                            hasTold(1200)
                            val _ = tab.freshRestoration(5.seconds)
                            isGone.set(true)
                            loses()
                            until("nothing came") { (if (answer == null) refusals.get() > 0 else site.count("/a") == 2) && !tab.state.value.isLoading }
                            val asked = site.count("/a")
                            assertEquals(if (answer == null) 1 else 2, asked)
                            isGone.set(false)
                            if (isReloaded) {
                                tab.reload()
                                until("it is there") { site.count("/a") > asked && !tab.state.value.isLoading && tab.state.value.title == "a" }
                            } else load("a")
                            assertEquals("$answer, $isReloaded", "[0,0]", says("[Math.round(scrollY), sessionStorage.length]"))
                            end()
                        }
                    }
                }
            } finally {
                rules = PageRules.None
            }
        }
    }

    @Test fun whatIsKeptIsAsOfNow() = tall {
        load("a")
        does("sessionStorage.bird = 'heron'")
        assertEquals("""[["bird","heron"]]""", tab.freshRestoration(5.seconds)!!.storage!!.values)
        does("sessionStorage.bird = 'ibis'")
        load("b")
        assertEquals("""[["bird","ibis"]]""", tab.freshRestoration(5.seconds)!!.storage!!.values)
        does("sessionStorage.clear()")
        assertEquals(null, tab.freshRestoration(5.seconds)!!.storage)
    }

    @Test fun aPageThatWasScrolledIsStillKeptForBack() = tall {
        load("a")
        hasTold(700)
        load("b")
        until("and the next one has none") { tab.restoration()?.scroll?.y?.roundToInt() != 700 }
        tab.goBack()
        isAt("a")
        comesToBe("window.wasKept && Math.round(scrollY) === 700")
        until("the app has its place again: ${tab.restoration()?.scroll?.y}") { tab.restoration()?.scroll?.y?.roundToInt() == 700 }
    }

    private companion object {
        private val shell = Shell()
        private var one: EnginePool? = null

        /** Of the case that runs. The pool keeps the engine of the first one, and its rules with it. */
        @Volatile private var rules: PageRules = PageRules.None
        private val ofTheCase = object : PageRules {
            override val hasAny get() = rules.hasAny
            override fun stops(address: String) = rules.stops(address)
        }

        private fun onStage(act: suspend Stage.() -> Unit) = onStage(rules = ofTheCase, act = act)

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
