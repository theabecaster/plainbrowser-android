package com.plainbrowser.engine.webwebview

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebViewCompat
import com.plainbrowser.engine.web.HistoryStep
import com.plainbrowser.engine.web.PageSecurity
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** What a tab tells of its list, its progress and its connection, and the two ways to load anew, with a real WebView. */
class WebViewTabStateTests {
    private class Tab(private val stage: Stage) {
        val told = Told()
        val page = stage.page(told)
        val web get() = page.view as WebView

        val index get() = web.copyBackForwardList().currentIndex

        /** The steps within the list that began, by the engine's word: also one that something else overtook at once. */
        val moves = mutableListOf<String>()

        /** Every word of the engine, in order, with the list as it was then: what a failure shows. */
        val trace = mutableListOf<String>()

        fun note(what: String) {
            val list = web.copyBackForwardList()
            trace += "$what | at ${list.currentIndex} of " + List(list.size) { list.getItemAtIndex(it).url.substringAfterLast('/') } + " way back ${web.canGoBackOrForward(-list.currentIndex)}"
        }

        init {
            fun Navigation.kind() = listOf("page" to wasInitiatedByPage(), "history" to isHistory, "inside" to isSameDocument, "reload" to isReload).filter { it.second }.joinToString(" ") { it.first }
            WebViewCompat.addNavigationListener(web, object : NavigationListener {
                override fun onNavigationStarted(navigation: Navigation) {
                    if (navigation.isHistory) moves += navigation.url.substringAfterLast('/')
                    note("started ${navigation.url.substringAfterLast('/')} (${navigation.kind()})")
                }

                override fun onNavigationCompleted(navigation: Navigation) =
                    note("${if (navigation.didCommit()) "came" else "came to nothing"} ${navigation.url.substringAfterLast('/')} (${navigation.kind()})")
            })
        }

        /**
         * The page's thread is held until [TestSite.letGo], and then does [script]. It is held when this returns. A script for the page's own world goes to a new document
         * a round later than one of ours (it says hello first), so only the page's own word counts.
         */
        suspend fun isHeld(site: TestSite, script: String = "") {
            val before = site.held
            stage.launch { does("${site.holdScript()} $script") }
            until("the page is held") { site.held > before }
            note("the page is held")
        }

        suspend fun load(address: String) {
            page.load(address)
            isAt(address)
        }

        suspend fun isAt(address: String) = until("$address is there, and not ${told.now}") { told.now.address == address && !told.now.isLoading && !told.now.isOnItsWay }

        /** As the page itself would do it, with nobody's finger on it. */
        suspend fun does(script: String) {
            until("the page takes scripts") { page.scripts.mainFrame != null }
            page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, script, 5.seconds)
        }

        fun row(offset: Int): HistoryStep = page.historySteps(forward = offset > 0, limit = 99).single { it.offset == offset }

        suspend fun staysAt(address: String) {
            still()
            assertEquals(address, told.now.address)
        }

        fun end() = stage.end(page)
    }

    private fun with(act: suspend Stage.(TestSite) -> Unit) = TestSite { path -> if (path.startsWith("/")) "<title>${path.drop(1)}</title><p>$path" else null }
        .use { site -> onStage { act(site) } }

    private fun TestSite.at(path: String) = "http://localhost:$port/$path"

    // --- Who goes on ---

    /** A state that did not open is written over by the person's own step alone, and the engine's words say whose each one is. */
    @Test fun eachNavigationSaysWhoseItIsAsItBegins() {
        fun whole(what: String) = "position:fixed;inset:0;width:100%;height:100%;$what"
        val bodies = mapOf(
            "link" to "<a href='a' style='${whole("")}'>a</a>", "part" to "<a href='#part' style='${whole("")}'>a</a><p id='part'>",
            "form" to "<form action='a' method='post'><button style='${whole("")}'>a</button></form>", "button" to "<button onclick='history.pushState(null, \"\", \"pushed\")' style='${whole("")}'>a</button>",
        )
        TestSite { path -> if (path.startsWith("/")) "<title>${path.drop(1)}</title>${bodies[path.drop(1)] ?: path}" else null }.use { site ->
            onStage {
                val tab = Tab(this)
                suspend fun begun(what: String, to: String, act: suspend () -> Unit): List<String> {
                    tab.told.begun.clear()
                    act()
                    tab.isAt(site.at(to))
                    still()
                    return tab.told.begun.toList().also { println("$what: $it") }
                }
                assertEquals(listOf("Plain"), begun("the address bar", "link") { tab.page.load(site.at("link")) })
                // The engine says of a link before its navigation begins, or after: the view knows which.
                val link = begun("a link", "a") { tab.page.touch() }
                assertTrue("$link", link == listOf("a link", "the page") || link == listOf("the page", "a link that had begun"))
                assertEquals(listOf("the page"), begun("a script", "b") { tab.does("location.href = 'b'") })
                assertEquals(listOf("the page inside"), begun("pushState", "c") { tab.does("history.pushState(null, '', 'c')") })
                assertEquals(listOf("the page reload"), begun("a script loads it again", "c") { tab.does("location.reload()") })
                assertEquals(listOf("Plain reload"), begun("Reload", "c") { tab.page.reload() })
                tab.page.touch()
                assertEquals(listOf("Plain inside step"), begun("Back within the page", "b") { tab.page.goBack() })
                tab.load(site.at("part"))
                assertEquals(listOf("the page inside"), begun("a place in the page", "part#part") { tab.page.touch() })
                tab.load(site.at("button"))
                assertEquals(listOf("the page inside"), begun("a tap that changes the page", "pushed") { tab.page.touch() })
                tab.load(site.at("form"))
                assertEquals(listOf("the page"), begun("a form", "a") { tab.page.touch() })
                tab.page.touch()
                assertEquals(listOf("the page step"), begun("a script goes back", "form") { tab.does("history.back()") })
                assertEquals(listOf("Plain step"), begun("Forward", "a") { tab.page.goForward() })
                assertEquals(listOf("Plain step"), begun("a pick", "form") { tab.page.go(tab.row(-1)) })
                tab.end()
            }
        }
    }

    // --- The list ---

    @Test fun theRowsNameThePagesAndOpenThem() = with { site ->
        val tab = Tab(this)
        assertEquals("a view without a page has no list", 0, tab.page.historySteps(forward = false, limit = 15).size)
        for (name in listOf("a", "b", "c", "d")) tab.load(site.at(name))
        assertEquals(listOf("-1 c", "-2 b", "-3 a"), tab.page.historySteps(forward = false, limit = 15).map { "${it.offset} ${it.title}" })
        assertEquals(2, tab.page.historySteps(forward = false, limit = 2).size)
        tab.page.go(tab.row(-2))
        tab.isAt(site.at("b"))
        assertEquals(listOf("1 c", "2 d"), tab.page.historySteps(forward = true, limit = 15).map { "${it.offset} ${it.title}" })
        tab.page.go(tab.row(2))
        tab.isAt(site.at("d"))
        tab.end()
    }

    /** [b] went on by itself, and WebView's own step passes it by. */
    private suspend fun Stage.passedBy(site: TestSite) = Tab(this).also { tab ->
        tab.load(site.at("a"))
        tab.load(site.at("b"))
        tab.does("location.href = 'c'")
        tab.isAt(site.at("c"))
        assertFalse("WebView counts past b", tab.web.canGoBackOrForward(-2))
    }

    @Test fun aRowOpensItsPageAlsoWhereTheEngineWouldPassItBy() = with { site ->
        val engine = passedBy(site)
        engine.web.goBackOrForward(-1)
        engine.isAt(site.at("a"))
        engine.end()

        val tab = passedBy(site)
        assertEquals("b", tab.row(-1).title)
        tab.page.go(tab.row(-1))
        tab.isAt(site.at("b"))
        tab.page.go(tab.row(1))
        tab.isAt(site.at("c"))
        tab.page.go(tab.row(-2))
        tab.isAt(site.at("a"))
        tab.page.go(tab.row(2))
        tab.isAt(site.at("c"))
        tab.end()
    }

    @Test fun aPageThatAddsToItsListWhileTheMenuIsOpenLeavesTheRowsWithoutAPage() = with { site ->
        val tab = Tab(this)
        for (name in listOf("a", "b")) tab.load(site.at(name))
        val row = tab.row(-1)
        tab.does("history.pushState(null, '', 'b2')")
        tab.isAt(site.at("b2"))
        tab.page.go(row)
        tab.staysAt(site.at("b2"))
        // The same address again: only the entry itself tells them apart.
        fun size() = tab.web.copyBackForwardList().size
        tab.does("history.pushState(null, '')")
        until("there is another entry") { size() == 4 }
        val same = tab.row(-1)
        assertEquals(site.at("b2"), same.address)
        tab.does("history.pushState(null, '')")
        until("and one more") { size() == 5 }
        tab.page.go(same)
        still()
        assertEquals(4, tab.index)
        assertEquals("the one between them may be a frame's, and is not offered", listOf(-2, -3, -4), tab.page.historySteps(forward = false, limit = 99).map { it.offset })
        tab.end()
    }

    @Test fun aPageThatRewritesItsAddressWhileTheMenuIsOpenLeavesTheRowsGood() = with { site ->
        val tab = Tab(this)
        for (name in listOf("a", "b", "c")) tab.load(site.at(name))
        val row = tab.row(-2)
        tab.does("history.replaceState(null, '', 'c2')")
        tab.isAt(site.at("c2"))
        tab.page.go(row)
        tab.isAt(site.at("a"))
        tab.end()
    }

    /** The way of our own script, and a page that is busy: it does something else before the script can run. */
    @Test fun aPickThatThePageOvertakesOpensNothing() = with { site ->
        val changes = mapOf(
            "history.pushState(null, '', 'x')" to (3 to "x"), "history.pushState(null, '')" to (3 to "c"),
            "history.replaceState(null, '', 'x')" to (2 to "x"),
        )
        // The hardest one some times more: the same address and as long a list as before, so that the entry's own name alone tells it.
        val cases = changes.keys.flatMap { listOf(it to false, it to true) } + List(5) { "history.pushState(null, '')" to true }
        for ((change, isPageAhead) in cases) {
            val place = changes.getValue(change)
            val tab = passedBy(site)
            if (isPageAhead) {
                // A new entry takes its place, and the list is as long as before.
                tab.load(site.at("d"))
                tab.page.go(tab.row(-1))
                tab.isAt(site.at("c"))
            }
            assertFalse("WebView still counts past b, a page ahead: $isPageAhead", tab.web.canGoBackOrForward(-2))
            val row = tab.row(-1)
            tab.moves.clear()
            tab.isHeld(site, change)
            tab.page.go(row)
            tab.note("${row.title} was picked")
            site.letGo()
            try {
                until("$change is in the list") { tab.index == place.first && tab.web.url == site.at(place.second) }
            } catch (never: AssertionError) {
                throw AssertionError("${never.message}, a page ahead: $isPageAhead: ${tab.trace.joinToString("; ")}")
            }
            still()
            assertEquals("$change, a page ahead: $isPageAhead: ${tab.trace.joinToString("; ")} ", place to emptyList<String>(), (tab.index to tab.told.now.address!!.substringAfterLast('/')) to tab.moves)
            tab.end()
        }
    }

    /** The page's own load and the person's pick at once: either may win, and the row still opens its own page or none. */
    @Test fun aPickBesideALoadOfThePageOpensItsOwnPageOrNone() = with { site ->
        val tab = passedBy(site)
        tab.isHeld(site, "location.href = 'x'")
        tab.moves.clear()
        tab.page.go(tab.row(-1))
        site.letGo()
        until("one of them came") { tab.told.now.address in listOf(site.at("b"), site.at("x")) && !tab.told.now.isLoading }
        still()
        val end = Triple(tab.index, tab.told.now.address!!.substringAfterLast('/'), tab.moves.toList())
        assertTrue("$end: ${tab.trace.joinToString("; ")}", end in listOf(Triple(1, "b", listOf("b")), Triple(3, "x", emptyList())))
        tab.end()
    }

    @Test fun aPickWaitsForABusyPageAndDiesWithEveryNewerCommand() = with { site ->
        suspend fun ends(what: String, at: String, moves: List<String>, act: Tab.() -> Unit) {
            val tab = passedBy(site)
            tab.isHeld(site)
            tab.page.go(tab.row(-1))
            tab.act()
            site.letGo()
            still()
            tab.isAt(site.at(at))
            assertEquals(what, moves, tab.moves)
            tab.end()
        }
        ends("nothing newer", at = "b", moves = listOf("b")) { }
        ends("a load", at = "d", moves = emptyList()) { page.load(site.at("d")) }
        ends("a reload", at = "c", moves = emptyList()) { page.reload() }
        ends("a reload from the origin", at = "c", moves = emptyList()) { page.reloadFromOrigin() }
        ends("a stop", at = "c", moves = emptyList()) { page.stop() }
        ends("Back", at = "a", moves = listOf("a")) { page.goBack() }
        ends("Forward, which has no page", at = "c", moves = emptyList()) { page.goForward() }
        ends("another pick", at = "a", moves = listOf("a")) { page.go(row(-2)) }

        val tab = passedBy(site)
        tab.isHeld(site)
        tab.page.go(tab.row(-1))
        tab.end()
        site.letGo()
        still()
        assertEquals("a view that was closed", emptyList<String>(), tab.moves)
    }

    /** A frame's step is an entry of the list, and the engine says nothing of it. */
    @Test fun aFramesOwnStepIsNoticed() = TestSite { path -> if (path == "/frame") "<iframe src=inner></iframe>" else "<p>$path" }.use { site ->
        onStage {
            val tab = Tab(this)
            tab.load(site.at("a"))
            tab.load(site.at("frame"))
            val row = tab.row(-1)
            tab.does("frames[0].location.href = 'other'")
            until("the frame's step is in the list") { tab.web.copyBackForwardList().size == 3 }
            tab.page.go(row)
            tab.staysAt(site.at("frame"))
            assertEquals(2, tab.web.copyBackForwardList().currentIndex)
            tab.page.go(tab.row(-2))
            tab.isAt(site.at("a"))
            tab.end()
        }
    }

    /** 50 entries of one address: which one stands where cannot be known. */
    @Test fun aFullListOfAFramesStepsOffersNoRow() = TestSite { path -> if (path == "/frame") "<iframe src=inner></iframe>" else "<p>$path" }.use { site ->
        onStage {
            val tab = Tab(this)
            tab.load(site.at("frame"))
            tab.does("for (let n = 0; n < 60; n++) frames[0].history.pushState(null, '', 'n' + n)")
            until("the list is full") { tab.web.copyBackForwardList().size == 50 && tab.index == 49 }
            still()
            assertEquals(0, tab.page.historySteps(forward = false, limit = 99).size)
            tab.end()
        }
    }

    @Test fun aFullListDropsItsFirstEntry() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("a"))
        tab.does("for (let n = 0; n < 60; n++) history.pushState(null, '', 'n' + n)")
        tab.isAt(site.at("n59"))
        until("the list is full") { tab.web.copyBackForwardList().size == 50 }
        val row = tab.row(-3)
        assertEquals(site.at("n56"), row.address)
        tab.does("history.pushState(null, '', 'n60')")
        tab.isAt(site.at("n60"))
        assertEquals(50, tab.web.copyBackForwardList().size)
        tab.page.go(row)
        tab.staysAt(site.at("n60"))
        tab.page.go(tab.row(-3))
        tab.isAt(site.at("n57"))
        tab.end()
    }

    // --- Progress ---

    @Test fun theProgressGoesForwardAndEndsWithTheLoad() = with { site ->
        val tab = Tab(this)
        for (name in listOf("a", "b")) {
            tab.told.parts.clear()
            tab.load(site.at(name))
            isOneLoad(tab.told.parts)
        }
        tab.told.parts.clear()
        tab.page.load("${server.origin}/nothing")
        until("a load that comes to nothing ends") { tab.told.parts.lastOrNull() == 1.0 }
        isOneLoad(tab.told.parts)
        tab.told.parts.clear()
        tab.does("location.href = 'c'")
        tab.isAt(site.at("c"))
        isOneLoad(tab.told.parts)
        tab.told.parts.clear()
        tab.page.load(site.at("d"))
        tab.page.stop()
        still()
        isOneLoad(tab.told.parts)
        tab.end()
    }

    @Test fun aPlaceInAPageThatStillLoadsTakesNothingBack() {
        val gate = CountDownLatch(1)
        TestSite { path -> if (path == "/late.svg") null.also { gate.await() } else "<title>$path</title><p>$path<img src=late.svg>" }.use { site ->
            onStage {
                val tab = Tab(this)
                tab.page.load(site.at("a"))
                until("the page is there, and its picture is not") { tab.told.now.address == site.at("a") && !tab.told.now.isOnItsWay && tab.told.parts.last() > 0 }
                tab.page.load(site.at("a#place"))
                until("it is at the place") { tab.told.now.address == site.at("a#place") && !tab.told.now.isOnItsWay }
                still()
                assertTrue("it still loads", tab.told.now.isLoading)
                gate.countDown()
                tab.isAt(site.at("a#place"))
                isOneLoad(tab.told.parts)
                tab.end()
            }
        }
    }

    private fun isOneLoad(parts: List<Double>) {
        assertEquals("$parts", listOf(0.0, 1.0), listOf(parts.first(), parts.last()))
        assertEquals("$parts", parts.sorted().distinct(), parts)
    }

    // --- The connection ---

    @Test fun theVerdictIsThatOfTheAddress() = with { site ->
        TestSite(isSecure = true) { path -> "<title>$path</title><p>$path" }.use { secure ->
            val tab = Tab(this)
            val (safe, open) = "https://localhost:${secure.port}/safe" to site.at("open")
            tab.load(safe)
            assertEquals(PageSecurity.Secure, tab.told.now.security)
            tab.load(open)
            assertEquals(PageSecurity.NotSecure, tab.told.now.security)
            tab.load(safe)
            tab.does("location.href = '$open'")
            tab.isAt(open)
            // Back would pass the secure page by: nobody touched it.
            tab.page.go(tab.row(-1))
            tab.isAt(safe)
            assertEquals(PageSecurity.Secure, tab.told.now.security)
            tab.page.load("${server.origin}/nothing")
            until("it comes to nothing") { tab.told.now.address == safe && !tab.told.now.isLoading }
            assertEquals(PageSecurity.Secure, tab.told.now.security)
            for (state in tab.told.states) {
                val right = when {
                    state.isOnItsWay || state.address == null -> PageSecurity.None
                    state.address == safe -> PageSecurity.Secure
                    else -> PageSecurity.NotSecure
                }
                assertEquals("$state", right, state.security)
            }
            tab.end()
        }
    }

    /** The certificate is for `localhost`, and nobody listens at the second address: the engine's own page stands there. */
    @Test fun aSecurePageThatDidNotComeHasNoVerdictAndNoBadCertificateIsAccepted() = onStage {
        TestSite(isSecure = true) { "<p>secret" }.use { secure ->
            val nobody = ServerSocket(0).use { it.localPort }
            for (address in listOf("https://127.0.0.1:${secure.port}/", "https://localhost:$nobody/")) {
                val tab = Tab(this)
                tab.page.load(address)
                until("$address is over") { !tab.told.now.isLoading }
                still()
                assertEquals(address, setOf(PageSecurity.None), tab.told.states.map { it.security }.toSet())
                tab.end()
            }
            assertEquals(0, secure.count("/"))
        }
    }

    /** So a page that is secure has no insecure part, and no word of one is missing. */
    @Test fun aSecurePageGetsNoInsecurePicture() {
        val here = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull()
        assumeTrue("this device has an address in a network: its own addresses count as secure", here != null)
        TestSite(isOnTheNetwork = true) { null }.use { pictures ->
            val page = "<img src='http://${here!!.hostAddress}:${pictures.port}/PLACE.svg' onload=\"document.title='came'\" onerror=\"document.title='refused'\">"
            TestSite { page.replace("PLACE", "open") }.use { open ->
                TestSite(isSecure = true) { page.replace("PLACE", "safe") }.use { secure ->
                    onStage {
                        val tab = Tab(this)
                        tab.load("http://localhost:${open.port}/")
                        until("the picture came to the open page") { tab.told.now.title == "came" }
                        assertEquals(1, pictures.count("/open.svg"))
                        tab.load("https://localhost:${secure.port}/")
                        until("and not to the secure one") { tab.told.now.title == "refused" }
                        assertEquals(0, pictures.count("/safe.svg"))
                        assertEquals(PageSecurity.Secure, tab.told.now.security)
                        tab.end()
                    }
                }
            }
        }
    }

    // --- Anew ---

    @Test fun aReloadFromTheOriginAsksForEverythingOfThisPageAndOfNoOther() =
        TestSite { path -> if (path == "/a" || path == "/other") "<title>$path</title><img src=$path.svg><script src=$path.js></script>" else null }.use { site ->
            onStage {
                fun isPassedBy(what: String) = assertEquals(what, "no-cache", site.lastWish("/a"))
                fun counts(name: String) = listOf("", ".svg", ".js").map { site.count("/$name$it") }
                val tab = Tab(this)
                tab.load(site.at("other"))
                tab.load(site.at("a"))
                assertEquals(listOf(1, 1, 1), counts("a"))
                tab.page.reload()
                until("an ordinary reload is over") { counts("a")[0] == 2 && !tab.told.now.isLoading }
                assertEquals("an ordinary reload asks for the page alone", listOf(2, 1, 1), counts("a"))
                tab.page.reloadFromOrigin()
                until("the reload from the origin is over") { counts("a")[0] == 3 && !tab.told.now.isLoading }
                assertEquals(listOf(3, 2, 2), counts("a"))
                isPassedBy("the page itself is not compared with what is kept, but asked for anew")
                tab.load(site.at("other"))
                assertEquals("what was kept of another page is still there", listOf(1, 1, 1), counts("other"))
                tab.load(site.at("a"))
                assertEquals("and the next load takes what the reload brought", listOf(3, 2, 2), counts("a"))
                tab.end()

                val new = Tab(this)
                new.page.loadFromOrigin(site.at("a"))
                new.isAt(site.at("a"))
                assertEquals(listOf(4, 3, 3), counts("a"))
                isPassedBy("also in a new view")
                new.end()
            }
        }

    /** The cache is passed by for that reload alone, whatever becomes of it. */
    @Test fun theCacheIsBackAtEveryEndOfAReloadFromTheOrigin() {
        val gate = CountDownLatch(1)
        var isDown = false
        TestSite { path ->
            when {
                path == "/form" -> "<form method=post action=posted></form>"
                path == "/late.svg" -> null.also { gate.await() }
                path == "/late" -> "<title>late</title><img src=late.svg>"
                path == "/down" && isDown -> throw IOException("no answer")
                path.endsWith(".svg") -> null
                else -> "<title>$path</title><p>$path"
            }
        }.use { site ->
            onStage {
                val tab = Tab(this)
                fun mode() = tab.web.settings.cacheMode
                suspend fun isBack(what: String, isErrorPage: Boolean = false) {
                    until("$what: the cache is back, and not ${mode()}") { mode() == WebSettings.LOAD_DEFAULT && !tab.told.now.isLoading }
                    val before = site.count("/kept")
                    if (isErrorPage) tab.page.load(site.at("kept")) else tab.does("location.href = 'kept'")
                    tab.isAt(site.at("kept"))
                    assertEquals("$what: the next page comes from the cache", before, site.count("/kept"))
                }
                tab.load(site.at("kept"))

                tab.page.reloadFromOrigin()
                until("it asked again") { site.count("/kept") == 2 }
                isBack("all of it came")

                tab.load(site.at("form"))
                tab.does("document.forms[0].submit()")
                tab.isAt(site.at("posted"))
                tab.page.reloadFromOrigin()
                still()
                assertEquals("declined", WebSettings.LOAD_DEFAULT, mode())
                assertEquals("the form is not sent again", 1, site.count("/posted"))
                isBack("declined")

                tab.load(site.at("down"))
                isDown = true
                tab.page.reloadFromOrigin()
                still()
                isBack("failed", isErrorPage = true)

                tab.page.load(site.at("late"))
                until("the page is there") { tab.told.now.title == "late" }
                tab.page.reloadFromOrigin()
                until("it is under way") { mode() == WebSettings.LOAD_NO_CACHE }
                tab.page.stop()
                isBack("stopped")

                tab.page.reloadFromOrigin()
                tab.page.load(site.at("other"))
                tab.isAt(site.at("other"))
                isBack("another load first")

                tab.page.reloadFromOrigin()
                tab.end()
                val next = Tab(this)
                assertEquals("a view after a closed one", WebSettings.LOAD_DEFAULT, next.web.settings.cacheMode)
                next.end()
                gate.countDown()
            }
        }
    }
}
