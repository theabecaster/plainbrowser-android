package com.plainbrowser.engine.webwebview

import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebView
import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Desktop pages (docs/plan/02, WE-048), with a real WebView. Two names of this phone are two sites: what is chosen here is chosen for `localhost`. */
class WebViewModeTests {
    private var isDesktop = true
    private val viewports = mapOf("/phone" to "width=device-width, initial-scale=1", "/fixed" to "width=600", "/strict" to "width=device-width, minimum-scale=1, maximum-scale=1, user-scalable=no")

    private fun words(path: String) = "<!doctype html><head><title>${path.drop(1)}</title>${viewports[path.substringBefore('?')]?.let { "<meta name=viewport content='$it'>" }.orEmpty()}" +
        "<script>window.seen = [innerWidth]; requestAnimationFrame(() => seen.push(innerWidth)); onpageshow = (e) => { window.isKept = e.persisted }</script></head><body><p>words"

    private inner class Tab(val stage: Stage, val site: TestSite) {
        val told = Told()
        val page = stage.page(told)
        fun here(path: String) = "http://localhost:${site.port}$path"
        fun there(path: String) = "http://127.0.0.1:${site.port}$path"

        suspend fun isAt(address: String) = until("$address is there, and not ${told.now}") { told.now.run { this.address == address && !isLoading && !isOnItsWay } }

        suspend fun load(address: String) {
            page.load(address)
            isAt(address)
        }

        suspend fun says(script: String): String {
            until("the page takes scripts") { page.scripts.mainFrame != null }
            val answer = page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, script, 5.seconds)
            return (answer as? ScriptAnswer.Value)?.json ?: "$answer"
        }

        fun does(script: String) = (page.view as WebView).evaluateJavascript(script, null)
        fun isDesktop(path: String) = "X11" in site.header(path, "User-Agent")

        /** What its server saw, and what the page shows. */
        suspend fun check(path: String, count: Int, isDesktop: Boolean) {
            val what = "$path, ${told.now}"
            assertEquals("asked for so often: $what", count, site.count(path))
            assertEquals("the agent: $what", isDesktop, isDesktop(path))
            assertEquals("the hint: $what", if (isDesktop) "?0" else "?1", site.header(path, "Sec-CH-UA-Mobile"))
            assertEquals("the system: $what", if (isDesktop) "\"Linux\"" else "\"Android\"", site.header(path, "Sec-CH-UA-Platform"))
            assertEquals("the switch: $what", isDesktop, told.now.isDesktop)
            assertEquals("the page itself: $what", "$isDesktop", says("navigator.userAgent.includes('X11')"))
        }
    }

    private fun on(site: TestSite = TestSite { words(it) }, act: suspend Tab.() -> Unit) = site.use {
        onStage(wantsDesktop = { address -> if (address.startsWith("http")) isDesktop && "//localhost" in address else null }) { Tab(this, it).run { act(); end(page) } }
    }

    @Test fun aDesktopPageIsWideFromItsFirstScriptOn() = on {
        for (path in listOf("/phone", "/fixed", "/strict", "/none")) {
            load(here(path))
            check(path, 1, isDesktop = true)
            still()
            val wide = says("JSON.stringify([...seen, document.documentElement.clientWidth, Math.round(visualViewport.scale * 980) <= screen.width + 1])")
            assertEquals("$path, of its whole: ${says("visualViewport.scale * 980 / screen.width")}", "\"[980,980,980,true]\"", wide)
        }
        load(there("/phone"))
        check("/phone", 2, isDesktop = false)
        // The phone is not a whole number of them wide, and the two are rounded in other ways.
        assertEquals("a phone's page is as wide as the phone", "true", says("Math.abs(innerWidth - screen.width) <= 1"))
    }

    /** Until a moment after its load (`wide.js`). Then it is a person's zoom. */
    @Test fun aDesktopPageThatLosesItsScaleIsWholeAgain() = on {
        suspend fun isWhole() = says("visualViewport.scale * 980 <= screen.width + 1") == "true"
        suspend fun zooms() = (page.view as WebView).zoomBy(1 / says("visualViewport.scale").toFloat())
        for (path in listOf("/fixed", "/strict", "/none")) {
            load(here(path))
            until("$path is whole") { isWhole() }
            does("window.changes = 0; visualViewport.addEventListener('resize', () => changes++)")
            zooms()
            until("its scale has changed") { says("changes > 0") == "true" }
            until("$path is whole again") { isWhole() }
            assertEquals("its own tags, $path", if (path in viewports) "1" else "0", says("document.querySelectorAll('meta[name=viewport]').length"))
        }
        repeat(4) { still() }
        zooms()
        still()
        assertFalse("a person's own zoom", isWhole())
    }

    @Test fun everythingOfThePageAsksTheSame() = on(TestSite { if (it == "/all") "<title>all</title><iframe src=/frame></iframe><script src=/some.js></script>" else words(it) }) {
        load(here("/all"))
        for (path in listOf("/all", "/frame", "/some.js")) {
            assertTrue(path, isDesktop(path))
            assertEquals(path, "?0", site.header(path, "Sec-CH-UA-Mobile"))
        }
        assertEquals("\"false Linux\"", says("navigator.userAgentData.mobile + ' ' + navigator.userAgentData.platform"))
    }

    @Test fun theChoiceLoadsThePageAnewPastTheCache() = on {
        isDesktop = false
        load(here("/a"))
        check("/a", 1, isDesktop = false)
        for ((count, choice) in listOf(2 to true, 3 to false)) {
            isDesktop = choice
            page.reloadFromOrigin()
            until("it comes again") { site.count("/a") == count && !told.now.isLoading }
            still()
            check("/a", count, choice)
        }
        assertEquals("one entry", "1", says("history.length"))
    }

    @Test fun aReloadAtTheTopInTheOtherModeTakesNothingFromTheCache() = on(TestSite { if (it == "/a") "<title>a</title><script src=/some.js></script>" else words(it) }) {
        isDesktop = false
        load(here("/a"))
        isDesktop = true
        page.reloadAtTop()
        until("it comes again") { site.count("/a") == 2 && !told.now.isLoading }
        still()
        assertEquals("what it consists of", 2, site.count("/some.js"))
        assertTrue(isDesktop("/some.js"))
    }

    @Test fun theChoiceInTheMiddleOfALoadCountsForIt() = on {
        isDesktop = false
        load(there("/a"))
        page.load(here("/hold"))
        until("it is asked for") { site.held == 1 }
        isDesktop = true
        page.load(here("/hold"))
        until("and once more") { site.held == 2 }
        repeat(2) { site.letGo() }
        isAt(here("/hold"))
        until("both are answered") { site.count("/hold") == 2 }
        check("/hold", 2, isDesktop = true)
        assertEquals("the page before is not loaded again", 1, site.count("/a"))
    }

    @Test fun aLinkToAnotherModeGoesOutOnceAndNamesWhoLeads() = on {
        load(there("/a"))
        does("location.href = '${here("/b")}'")
        isAt(here("/b"))
        check("/b", 1, isDesktop = true)
        assertEquals("the page it leads from stays", 1, site.count("/a"))
        assertEquals("http://127.0.0.1:${site.port}/", site.header("/b", "Referer"))
        assertEquals("\"http://127.0.0.1:${site.port}/\"", says("document.referrer"))
        does("location.href = '${there("/c")}'")
        isAt(there("/c"))
        check("/c", 1, isDesktop = false)
        assertEquals("3", says("history.length"))
        assertEquals(1, site.count("/b"))
    }

    /** The server of the other mode hears what it would from the browser alone, and never more. */
    @Test fun aLinkInAnotherModeNamesWhoLeadsAsItSays() {
        val makes = "const a = document.createElement('a'); a.href = there;"
        val ways = listOf(
            Triple("plain", "document.body.append(a); a.click()", true),
            Triple("noreferrer", "a.rel = 'noreferrer'; document.body.append(a); a.click()", false),
            Triple("no-referrer", "a.referrerPolicy = 'no-referrer'; document.body.append(a); a.click()", false),
            Triple("same-origin", "a.referrerPolicy = 'same-origin'; document.body.append(a); a.click()", false),
            Triple("unsafe-url", "a.referrerPolicy = 'unsafe-url'; document.body.append(a); a.click()", true),
            Triple("in no document", "a.rel = 'noreferrer'; a.click()", false),
            Triple("in a closed tree", "a.rel = 'noreferrer'; const host = document.createElement('p'); document.body.append(host); host.attachShadow({ mode: 'closed' }).append(a); a.click()", false),
            Triple("a form", "const f = document.createElement('form'); f.action = there; f.rel = 'noreferrer'; document.body.append(f); f.submit()", false),
            Triple("a form's button", "const f = document.createElement('form'); f.action = there; f.rel = 'noreferrer'; const b = document.createElement('button'); f.append(b); document.body.append(f); b.click()", false),
            Triple("a script", "location.href = there", true),
        )
        for (page in listOf("", "meta", "header")) on(TestSite(answer = { if (it != "/header") null else "<p>words".let { all -> "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nReferrer-Policy: no-referrer\r\nContent-Length: ${all.length}\r\nConnection: close\r\n\r\n$all" } }) { (if (it == "/meta") "<meta name=referrer content=no-referrer>" else "") + words(it) }) {
            for ((number, way) in ways.withIndex()) {
                val (name, goes, isNamed) = way
                load(there("/$page"))
                does("{ const there = '${here("/to$number")}'; $makes $goes }")
                until("$page, $name: it is there, and not ${told.now}") { site.count("/to$number") + site.count("/to$number?") > 0 && "/to$number" in told.now.address.orEmpty() && !told.now.isLoading && !told.now.isOnItsWay }
                val path = if (site.count("/to$number") > 0) "/to$number" else "/to$number?"
                assertEquals("$page, $name: once", 1, site.count(path))
                assertTrue("$page, $name", isDesktop(path))
                // A policy of the link's own goes before that of its page.
                val isTold = isNamed && (page.isEmpty() || name == "unsafe-url")
                assertEquals("$page, $name", if (isTold) "http://127.0.0.1:${site.port}/" else "", site.header(path, "Referer"))
            }
        }
    }

    /** Where a server leads to a site of the other mode, its page is asked for twice: both hear the same. */
    @Test fun aPageThatComesAgainHearsNoMoreOfWhoLeads() = TestSite { words(it) }.use { other ->
        on(TestSite(onward = { if (it.startsWith("/go")) 302 to "http://localhost:${other.port}/end${it.drop(3)}" else null }) { words(it) }) {
            for ((number, rel) in listOf("noreferrer", "").withIndex()) {
                load(there("/a"))
                does("{ const a = document.createElement('a'); a.href = '/go$number'; a.rel = '$rel'; document.body.append(a); a.click() }")
                until("it came again, and not ${told.now}") { other.count("/end$number") == 2 && !told.now.isLoading }
                val referrer = other.header("/end$number", "Referer")
                assertTrue("$rel: $referrer", if (rel.isEmpty()) referrer in listOf("", "http://127.0.0.1:${site.port}/") else referrer.isEmpty())
            }
        }
    }

    /** A page that leads on by itself is no page to go back to, whether it does so at once or a little later. */
    @Test fun backPassesAPageThatLedOnInItsOwnPlace() {
        for (wait in listOf(0, 400)) on(TestSite { if (it == "/leads") "<title>leads</title><script>setTimeout(() => location.replace('http://localhost:' + location.port + '/b'), $wait)</script>" else words(it) }) {
            load(there("/a"))
            page.touch()
            page.load(there("/leads"))
            isAt(here("/b"))
            check("/b", 1, isDesktop = true)
            assertEquals("$wait: in its place", "2", says("history.length"))
            page.goBack()
            isAt(there("/a"))
            still()
            assertEquals("$wait", there("/a"), told.now.address)
            assertEquals("$wait", listOf(1, 1), listOf("/leads", "/b").map(site::count))
        }
    }

    /** The engine still has its bytes, and nobody is asked for them. */
    @Test fun backToTheAnswerOfAFormSendsNothing() = on {
        load(there("/a"))
        does("document.body.innerHTML = '<form method=post action=\"${here("/sent")}\"><input name=a value=1></form>'; document.forms[0].submit()")
        isAt(here("/sent"))
        page.touch()
        load(there("/c"))
        page.goBack()
        isAt(here("/sent"))
        repeat(2) { still() }
        assertEquals("\"words\"", says("document.body.textContent.trim()"))
        assertEquals(1, site.count("/sent"))
        assertEquals("the switch and the page say the same", "${told.now.isDesktop}", says("navigator.userAgent.includes('X11')"))
    }

    @Test fun aLinkOfAPageThatNamesNobodyDoesNotEither() = on(TestSite { (if (it == "/a") "<meta name=referrer content=no-referrer>" else "") + words(it) }) {
        load(there("/a"))
        does("location.href = '${here("/b")}'")
        isAt(here("/b"))
        check("/b", 1, isDesktop = true)
        assertEquals("", site.header("/b", "Referer"))
    }

    @Test fun aLinkFromAPageThatStillLoadsGoesOutOnce() = on(TestSite { if (it == "/a") "<title>a</title><p>words<script src=/hold.js></script>" else words(it) }) {
        page.load(there("/a"))
        until("it waits for its script") { site.held == 1 }
        does("location.href = '${here("/b")}'")
        isAt(here("/b"))
        check("/b", 1, isDesktop = true)
        assertEquals(1, site.count("/a"))
    }

    @Test fun aPageThatWasSentOnComesAgainInItsMode() = TestSite { words(it) }.use { other ->
        on(TestSite(onward = { if (it == "/go") 302 to "http://localhost:${other.port}/b" else null }) { words(it) }) {
            load(there("/a"))
            page.load(there("/go"))
            val end = "http://localhost:${other.port}/b"
            until("it came again, and not ${told.now}") { other.count("/b") == 2 && told.now.address == end && !told.now.isLoading }
            still()
            assertEquals("and not once more", 2, other.count("/b"))
            assertTrue("X11" in other.header("/b", "User-Agent"))
            assertTrue(told.now.isDesktop)
            assertEquals("2", says("history.length"))
        }
    }

    @Test fun aFormIsSentOnceAndItsPageStays() = on {
        load(there("/a"))
        does("document.body.innerHTML = '<form method=post action=\"${here("/sent")}\"><input name=a value=1></form>'; document.forms[0].submit()")
        isAt(here("/sent"))
        still()
        check("/sent", 1, isDesktop = false)
        assertTrue(site.last("/sent").startsWith("POST"))
        does("location.href = '/b'")
        isAt(here("/b"))
        check("/b", 1, isDesktop = true)
    }

    /** A server of another site leads on from a form. 303 asks for a page, which may come again; 307 sends the form itself on. */
    @Test fun aFormThatIsSentOnIsSentOnce() {
        for (status in listOf(303, 307)) TestSite { words(it) }.use { other ->
            val end = "http://localhost:${other.port}/end"
            on(TestSite(onward = { if (it == "/send") status to end else null }) { words(it) }) {
                load(there("/a"))
                does("document.body.innerHTML = '<form method=post action=/send><input name=a value=1></form>'; document.forms[0].submit()")
                isAt(end)
                if (status == 303) until("it comes as its site is to") { other.count("/end") == 2 && !told.now.isLoading }
                still()
                assertEquals("$status: the form", 1, site.count("/send"))
                assertEquals("$status: its answer", if (status == 303) 2 else 1, other.count("/end"))
                assertEquals("$status", if (status == 303) "GET" else "POST", other.last("/end").substringBefore(' '))
                assertEquals("$status", status == 303, told.now.isDesktop)
            }
        }
    }

    /** What somebody typed stays with its page while the next one is loaded twice. */
    @Test fun aTypedInPageBeforeIsNotLoadedForIt() = TestSite { words(it) }.use { other ->
        val end = "http://localhost:${other.port}/end"
        on(TestSite(onward = { if (it == "/go") 302 to end else null }) { if (it == "/a") "<!doctype html><title>a</title><form><input id=typed></form>" else words(it) }) {
            load(there("/a"))
            page.touch()
            // By the browser's own typing: only that counts as a person's.
            assertEquals("\"heron\"", says("typed.focus(); document.execCommand('insertText', false, 'heron'); typed.value"))
            // The engine writes it down for its list a moment later.
            repeat(3) { still() }
            does("location.href = '/go'")
            until("it came again, and not ${told.now}") { other.count("/end") == 2 && told.now.address == end && !told.now.isLoading }
            assertEquals(listOf(1, 1), listOf("/a", "/go").map(site::count))
            page.goBack()
            isAt(there("/a"))
            assertEquals("\"heron\"", says("typed.value"))
        }
    }

    /** A file is fetched once more by Plain: with what its page said, also where that page is gone back to by then. */
    @Test fun aFileNamesTheAgentItWasAskedForWith() = on(TestSite(answer = { if (it == "/file") "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment\r\nContent-Length: 2\r\nConnection: close\r\n\r\nab" else null }) { words(it) }) {
        load(there("/a"))
        does("location.href = '${here("/file")}'")
        until("the file") { told.files.isNotEmpty() }
        assertTrue(told.files.single().userAgent, "X11" in told.files.single().userAgent)
        still()
        assertFalse("the page there", told.now.isDesktop)
        does("fetch('/asked')")
        until("it asks") { site.count("/asked") == 1 }
        assertFalse(isDesktop("/asked"))
    }

    /** A restored tab: what was chosen is read beside the engine's start, and the first load waits for it as it does for the rules. */
    @Test fun theFirstLoadWaitsForTheChoices() = TestSite { words(it) }.use { site ->
        val read = CountDownLatch(1)
        val late = object : PageRules {
            override val hasAny get() = true
            override fun stops(address: String): Boolean? = if (Looper.getMainLooper().isCurrentThread) null else false.also { read.await() }
        }
        onStage(rules = late, wantsDesktop = { if (it.startsWith("http")) read.count == 0L else null }) {
            val told = Told()
            val page = page(told)
            page.load("http://localhost:${site.port}/phone", isReturn = true)
            still()
            assertEquals("nothing goes out before", 0, site.count("/phone"))
            read.countDown()
            until("it is there, and not ${told.now}") { told.now.run { title == "phone" && !isLoading } }
            still()
            assertEquals(1, site.count("/phone"))
            assertTrue("X11" in site.header("/phone", "User-Agent"))
            assertTrue(told.now.isDesktop)
            end(page)
        }
    }

    /** Two requests at the most for each site, and each ends in its own mode. */
    @Test fun aWayOverThreeSitesEndsInTheModeOfTheLast() = TestSite { words(it) }.use { last ->
        val end = "http://127.0.0.1:${last.port}/end"
        // The desktop page alone is sent on.
        lateinit var wide: TestSite
        wide = TestSite(onward = { if (it == "/b" && "X11" in wide.header("/b", "User-Agent")) 302 to end else null }) { words(it) }
        wide.use {
            on(TestSite(onward = { if (it == "/go") 302 to "http://localhost:${wide.port}/b" else null }) { words(it) }) {
                load(there("/a"))
                page.load(there("/go"))
                until("it is there as the phone's, and not ${told.now}") { last.count("/end") == 2 && told.now.address == end && !told.now.isLoading }
                still()
                assertEquals(listOf(2, 2), listOf(wide.count("/b"), last.count("/end")))
                assertFalse("X11" in last.header("/end", "User-Agent"))
                assertFalse(told.now.isDesktop)
                assertEquals("false", says("navigator.userAgent.includes('X11')"))
            }
        }
    }

    /** The second load of a page that came in the wrong mode is off as well. */
    @Test fun aStopAsThePageComesInTheWrongModeEndsIt() = TestSite { words(it) }.use { other ->
        val end = "http://localhost:${other.port}/b"
        on(TestSite(onward = { if (it == "/go") 302 to end else null }) { words(it) }) {
            load(there("/a"))
            // Between the page and its second load, which goes out a turn later.
            told.atPage = { page.view.post { page.stop() } }
            page.load(there("/go"))
            until("it is there, and not ${told.now}") { told.now.address == end && !told.now.isOnItsWay }
            repeat(2) { still() }
            assertEquals(1, other.count("/b"))
        }
    }

    /** The first of two loads is called off before the engine has told of it. */
    @Test fun theSecondOfTwoLoadsAtOnceLeavesThePageAlone() = on {
        load(there("/a"))
        page.load(there("/b"))
        page.load(here("/c"))
        isAt(here("/c"))
        still()
        check("/c", 1, isDesktop = true)
        assertEquals("the page before is not loaded again", 1, site.count("/a"))
        assertEquals("2", says("history.length"))
    }

    /** The tab is not on the screen, and its view in no window. */
    @Test fun aPageThatNobodySeesGoesOnInTheOtherMode() = TestSite { words(it) }.use { other ->
        on(TestSite(onward = { if (it == "/go") 302 to "http://localhost:${other.port}/end" else null }) { words(it) }) {
            load(there("/a"))
            (page.view.parent as ViewGroup).removeView(page.view)
            does("location.href = '${here("/b")}'")
            isAt(here("/b"))
            check("/b", 1, isDesktop = true)
            load(there("/c"))
            does("location.href = '/go'")
            until("it came again, and not ${told.now}") { other.count("/end") == 2 && told.now.isDesktop && !told.now.isLoading }
        }
    }

    /** What the page begins last counts, also where the one before was to go out once more. */
    @Test fun aPageThatGoesElsewhereAtOnceGoesThere() = on {
        load(there("/a"))
        does("location.href = '${here("/b")}'; location.href = '${there("/c")}'")
        isAt(there("/c"))
        repeat(2) { still() }
        check("/c", 1, isDesktop = false)
        assertEquals(there("/c"), told.now.address)
        assertEquals(0, site.count("/b"))
    }

    /** The page lets itself go to a place once, and refuses the second time. */
    @Test fun aPageThatRefusesToGoOnceMoreStaysAsItWas() = on {
        load(there("/a"))
        does("let times = 0; navigation.addEventListener('navigate', (e) => { if (e.destination.url.endsWith('/b') && ++times === 2) e.preventDefault() }); location.href = '${here("/b")}'")
        until("it has refused") { says("times") == "2" }
        var asked = 0
        until("it asks as before") {
            does("fetch('/asked${++asked}')")
            still()
            site.count("/asked$asked") == 1 && !isDesktop("/asked$asked")
        }
        assertEquals(listOf(1, 0), listOf("/a", "/b").map(site::count))
        assertEquals(there("/a"), told.now.address)
        assertFalse(told.now.isDesktop || told.now.isLoading)
    }

    /** It refused what Plain asked of it, so nothing of that comes late. */
    @Test fun afterARefusalAndAStopTheSameLinkIsANewOne() = on {
        load(there("/a"))
        does("let times = 0; navigation.addEventListener('navigate', (e) => { if (e.destination.url.endsWith('/b') && ++times === 2) e.preventDefault() }); location.href = '${here("/b")}'")
        until("it has refused") { says("times") == "2" }
        page.stop()
        does("location.href = '${here("/b")}'")
        isAt(here("/b"))
        check("/b", 1, isDesktop = true)
    }

    /** A link that goes by itself while its page still loads may take the place of that page, and names nobody all the same. */
    @Test fun aLinkInThePlaceOfItsPageNamesNobodyEither() =
        on(TestSite { if (it == "/early") "<title>early</title><a id=on rel=noreferrer>on</a><script>on.href = 'http://localhost:' + location.port + '/b'; on.click()</script>" else words(it) }) {
            load(there("/a"))
            page.load(there("/early"))
            isAt(here("/b"))
            check("/b", 1, isDesktop = true)
            assertEquals("", site.header("/b", "Referer"))
            assertEquals("\"\"", says("document.referrer"))
        }

    /** The engine may hold the page for one that still loads then, and would load it again for the other agent. */
    @Test fun aPageThatLeadsOnAsItIsReadIsAskedForOnce() {
        for (click in listOf("on.click()", "onload = () => on.click()", "setTimeout(() => on.click())"))
            on(TestSite { if (it == "/early") "<title>early</title><a id=on>on</a><script>on.href = 'http://localhost:' + location.port + '/b'; $click</script>" else words(it) }) {
                load(there("/a"))
                page.load(there("/early"))
                isAt(here("/b"))
                check("/b", 1, isDesktop = true)
                assertEquals(click, 1, site.count("/early"))
            }
    }

    /** The page is busy as it is told to go there in the other mode, and hears of no stop. */
    @Test fun aLinkThatWasStoppedDoesNotComeLater() = on {
        load(there("/a"))
        does("location.href = '${here("/b")}'; setTimeout(() => { const end = Date.now() + 1500; while (Date.now() < end); document.title = 'awake' })")
        still()
        page.stop()
        until("the page is awake") { says("document.title") == "\"awake\"" }
        repeat(2) { still() }
        assertEquals(listOf(0, 1), listOf("/b", "/a").map(site::count))
        assertEquals(there("/a"), told.now.address)
        assertFalse(told.now.isDesktop)
        does("location.href = '${here("/b")}'")
        isAt(here("/b"))
        check("/b", 1, isDesktop = true)
    }

    /** A form is not sent again, so the choice counts from the next page on. */
    @Test fun aChoiceOnTheAnswerToAFormLeavesItAsItIs() = on {
        isDesktop = false
        load(here("/a"))
        does("document.body.innerHTML = '<form method=post action=/sent><input name=a value=1></form>'; document.forms[0].submit()")
        isAt(here("/sent"))
        isDesktop = true
        page.reload(maySendForm = false)
        repeat(2) { still() }
        check("/sent", 1, isDesktop = false)
        does("fetch('/asked')")
        until("it asks") { site.count("/asked") == 1 }
        assertFalse(isDesktop("/asked"))
        does("location.href = '/b'")
        isAt(here("/b"))
        check("/b", 1, isDesktop = true)
    }

    /** The person's own Reload sends it again, and then the choice counts. */
    @Test fun aReloadOfTheAnswerToAFormAsksInTheModeOfItsSite() = on {
        isDesktop = false
        load(here("/a"))
        does("document.body.innerHTML = '<form method=post action=/sent><input name=a value=1></form>'; document.forms[0].submit()")
        isAt(here("/sent"))
        isDesktop = true
        page.reload()
        until("it is sent again") { site.count("/sent") == 2 && !told.now.isLoading }
        still()
        check("/sent", 2, isDesktop = true)
    }

    @Test fun aFormByGetGoesOutOnceInTheModeOfItsSite() = on {
        load(there("/a"))
        does("document.body.innerHTML = '<form action=\"${here("/found")}\"><input name=q value=1></form>'; document.forms[0].submit()")
        isAt(here("/found?q=1"))
        still()
        check("/found?q=1", 1, isDesktop = true)
    }

    @Test fun backAndForwardEachInItsMode() = on {
        load(there("/a"))
        page.touch()
        load(here("/b"))
        page.touch()
        load(here("/c"))
        page.goBack()
        isAt(here("/b"))
        assertEquals("in one mode a page is kept", "true", says("isKept"))
        assertTrue(told.now.isDesktop)
        page.goBack()
        isAt(there("/a"))
        still()
        assertFalse(told.now.isDesktop)
        assertEquals("false", says("navigator.userAgent.includes('X11')"))
        page.goForward()
        isAt(here("/b"))
        still()
        assertTrue(told.now.isDesktop)
        assertEquals("true", says("navigator.userAgent.includes('X11')"))
        assertEquals("980", says("innerWidth"))
    }

    @Test fun thePagesOwnStepBackEndsInTheRightMode() = on {
        load(there("/a"))
        page.touch()
        load(here("/b"))
        page.touch()
        does("history.back()")
        isAt(there("/a"))
        still()
        assertFalse(told.now.isDesktop)
        does("fetch('/asked')")
        until("it asks") { site.count("/asked") == 1 }
        assertFalse("what the page asks for now", isDesktop("/asked"))
    }

    /** A page that is kept was told of the next one's agent as it was left. Plain's own step reads it anew from what the network left, and the page's own finds the kept one. */
    @Test fun aPageThatIsGoneBackToHasItsOwnAgent() {
        for (isPlains in listOf(true, false)) on {
            load(there("/a"))
            page.touch()
            does("location.href = '${here("/b")}'")
            isAt(here("/b"))
            check("/b", 1, isDesktop = true)
            page.touch()
            if (isPlains) page.goBack() else does("history.back()")
            isAt(there("/a"))
            still()
            assertEquals("$isPlains: kept, or loaded anew", "${!isPlains} 1", "${says("isKept")} ${site.count("/a")}")
            assertEquals("$isPlains", "false", says("navigator.userAgent.includes('X11')"))
            does("fetch('/asked')")
            until("it asks") { site.count("/asked") == 1 }
            assertFalse("$isPlains: what it asks for", isDesktop("/asked"))
            does("location.href = '/next'")
            isAt(there("/next"))
            check("/next", 1, isDesktop = false)
        }
    }

    /** What the next site's choice may not leave on the page there: by a stop, an answer without a page, and a site that is not there. */
    @Test fun aLoadThatNeverArrivesLeavesThePageItsMode() {
        for (way in listOf("stop", "no page", "nobody")) on(TestSite(answer = { if (it == "/nothing") "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n" else null }) { words(it) }) {
            load(there("/a"))
            when (way) {
                "stop" -> {
                    page.load(here("/hold"))
                    until("it is asked for") { site.held == 1 }
                    assertFalse("the page there still asks as it came", "X11" in page.source()!!.userAgent)
                    page.stop()
                    site.letGo()
                }
                "no page" -> {
                    page.load(here("/nothing"))
                    until("it is asked for") { site.count("/nothing") == 1 }
                }
                else -> {
                    page.load("http://localhost:1/")
                    until("it failed, and not ${told.now}") { told.now.failure != null && !told.now.isLoading }
                    if (told.now.canGoBack) page.goBack()
                }
            }
            still()
            isAt(there("/a"))
            assertEquals("$way: the page there is not loaded again", 1, site.count("/a"))
            assertFalse(way, told.now.isDesktop)
            does("fetch('/asked')")
            until("it asks") { site.count("/asked") == 1 }
            assertFalse("$way: its next request", isDesktop("/asked"))
            page.reload()
            until("it comes again") { site.count("/a") == 2 && !told.now.isLoading }
            still()
            check("/a", 2, isDesktop = false)
        }
    }

    @Test fun theWindowOfAPageAsksInItsSitesModeFromTheFirst() = on(TestSite { if (it == "/opens") "<title>opens</title><body onclick=\"window.open('/child')\" style='height:100vh'>" else words(it) }) {
        val child = Told()
        lateinit var window: WebViewPage
        told.window = { stage.page(child).also { window = it } }
        load(here("/opens"))
        page.touch()
        until("the window is there, and not ${child.now}") { child.now.address == here("/child") && !child.now.isLoading }
        still()
        assertEquals(1, site.count("/child"))
        assertTrue(isDesktop("/child"))
        assertEquals("it hears who opened it", here("/opens"), site.header("/child", "Referer"))
        assertTrue(child.now.isDesktop)
        stage.end(window)
    }

    /** What is let through on one site stays so after a load to another one that was stopped as it set out. The page names nobody in what it asks for. */
    @Test fun aStoppedLoadLeavesThePageItsRules() = TestSite(answersLate = "/late", lateness = 1000) { "<title>a</title><meta name=referrer content=no-referrer><p>words" }.use { site ->
        val open = object : PageRules {
            override val hasAny get() = true
            override fun stops(address: String) = false
            override fun hasException(page: PageOrigin) = page.host == "127.0.0.1"
            override fun stopsLoad(address: String, method: String, headers: Map<String, String>, source: PageOrigin?, counts: (BlockedLoad) -> Unit) = source?.host != "127.0.0.1"
        }
        onStage(rules = open) {
            val told = Told()
            val page = page(told)
            page.load("http://127.0.0.1:${site.port}/a")
            until("it is there, and not ${told.now}") { told.now.run { title == "a" && !isLoading } }
            repeat(20) { round ->
                page.load("http://localhost:${site.port}/late")
                // Each time a little later: the engine's own threads are to be met on their way.
                repeat(round) { yield() }
                page.stop()
                (page.view as WebView).evaluateJavascript("fetch('/asked$round', { mode: 'no-cors' })", null)
                until("round $round: what the page asks for goes out") { site.count("/asked$round") == 1 }
            }
            end(page)
        }
    }

    /** What its page asks for goes out as a desktop's, and is let through. On `localhost` both are so, and elsewhere neither. */
    private data class Settings(val isDesktop: Boolean, val isOpen: Boolean)

    private val own = Settings(isDesktop = false, isOpen = false)
    private val elsewhere = Settings(isDesktop = true, isOpen = true)

    private val opensOneSite = object : PageRules {
        override val hasAny get() = true
        override fun stops(address: String) = "/refused" in address
        override fun hasException(page: PageOrigin) = page.host == "localhost"
        override fun stopsLoad(address: String, method: String, headers: Map<String, String>, source: PageOrigin?, counts: (BlockedLoad) -> Unit) = "/blocked" in address && source?.host != "localhost"
    }

    private var looks = 0

    /** As the page on screen has them now. */
    private suspend fun Tab.settings(): Settings {
        val look = ++looks
        does("fetch('/blocked$look').catch(() => 0).finally(() => fetch('/asked$look'))")
        until("look $look: it asks") { site.count("/asked$look") == 1 }
        return Settings(isDesktop("/asked$look"), site.count("/blocked$look") == 1)
    }

    private suspend fun Tab.follow(address: String) {
        until("the page takes scripts") { page.scripts.mainFrame != null }
        does("location.href = '$address'")
    }

    private suspend fun Tab.rests(what: String) {
        until("$what: the load is over, and not ${told.now}") { !told.now.isLoading && !told.now.isOnItsWay }
        still()
    }

    /** A connection that [TestSite.letGo] ends has no answer. The tab shows `/a` of a site without a choice, and came from one that has both. */
    private fun withBoth(act: suspend Tab.() -> Unit) = TestSite(
        onward = { if (it == "/hop") 302 to "http://localhost:$port/hold" else null },
        answer = {
            when {
                it == "/empty" -> "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
                it == "/file" -> "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment\r\nContent-Length: 2\r\nConnection: close\r\n\r\nab"
                it.startsWith("/hold") -> ""
                else -> null
            }
        },
    ) { words(it) }.use { site ->
        port = site.port
        onStage(rules = opensOneSite, wantsDesktop = { address -> if (address.startsWith("http")) "//localhost" in address else null }) {
            Tab(this, site).run {
                load(here("/b"))
                page.touch()
                load(there("/a"))
                page.touch()
                act()
                end(page)
            }
        }
    }

    private var port = 0

    private fun endsWithoutAPage(end: String, goes: suspend Tab.() -> Unit) = withBoth {
        assertEquals("$end: before it", own, settings())
        goes()
        rests(end)
        if (told.now.failure != null) {
            if (!page.leaveFailure()) page.goBack()
            rests("$end: back from its failure")
        }
        isAt(there("/a"))
        assertFalse("$end: the switch", told.now.isDesktop)
        assertEquals("$end: the page's own again", own, settings())
        assertEquals("$end: it is not loaded again", 1, site.count("/a"))
        load(here("/next"))
        still()
        assertTrue("$end: the next load", isDesktop("/next"))
        assertEquals("$end: the next page", elsewhere, settings())
    }

    private suspend fun Tab.isOnItsWay() {
        follow(here("/hold"))
        until("it is asked for") { site.held == 1 }
        assertTrue("its request", isDesktop("/hold"))
    }

    @Test fun aLinkStoppedAsItSetsOutLeavesThePagesSettings() = endsWithoutAPage("stopped at once") {
        follow(here("/hold"))
        until("it is decided") { here("/hold") + ", a link" in told.offered }
        page.stop()
    }

    @Test fun aLinkStoppedOnItsWayLeavesThePagesSettings() = endsWithoutAPage("stopped") {
        isOnItsWay()
        page.stop()
        site.letGo()
    }

    @Test fun aLinkThatThePageStopsLeavesItsSettings() = endsWithoutAPage("stopped by the page") {
        isOnItsWay()
        does("window.stop()")
        still()
        site.letGo()
    }

    @Test fun aLostConnectionLeavesThePagesSettings() = endsWithoutAPage("lost") {
        isOnItsWay()
        site.letGo()
        until("it failed, and not ${told.now}") { told.now.failure != null }
    }

    @Test fun aConnectionLostAfterARedirectLeavesThePagesSettings() = endsWithoutAPage("lost after a redirect") {
        follow(there("/hop"))
        until("it is asked for") { site.held == 1 }
        site.letGo()
        until("it failed, and not ${told.now}") { told.now.failure != null }
    }

    @Test fun aFileLeavesThePagesSettings() = endsWithoutAPage("a file") {
        follow(here("/file"))
        until("the file") { told.files.isNotEmpty() }
    }

    @Test fun anAnswerWithoutAPageLeavesThePagesSettings() = endsWithoutAPage("no page") {
        follow(here("/empty"))
        until("it is asked for") { site.count("/empty") == 1 }
    }

    /** What stands for it lies over the page, which goes on. */
    @Test fun aRefusedLinkLeavesThePagesSettings() = withBoth {
        follow(here("/refused"))
        until("it is refused") { told.refused.isNotEmpty() }
        still()
        assertEquals(0, site.count("/refused"))
        assertEquals(own, settings())
        load(here("/next"))
        still()
        assertEquals("the next page", elsewhere, settings())
    }

    @Test fun whatAnAppTakesLeavesThePagesSettings() = endsWithoutAPage("an app") {
        told.takes = { it == here("/hold") }
        page.load(there("/hop"))
        until("it is offered") { told.offered.any { here("/hold") in it } }
    }

    @Test fun whatAnAppTakesInsteadOfALinkLeavesThePagesSettings() = endsWithoutAPage("an app, and a link before it") {
        told.takes = { it == there("/taken") }
        follow("${here("/hold")}'; location.href = '${there("/taken")}")
        until("it is offered") { told.offered.any { there("/taken") in it } }
    }

    /** The end of the load that it replaced is told late. */
    @Test fun aSecondLoadKeepsItsOwnSettings() {
        for (isFirstDesktop in listOf(false, true)) withBoth {
            fun to(isDesktop: Boolean, path: String) = if (isDesktop) here(path) else there(path)
            follow(to(isFirstDesktop, "/hold1"))
            until("the first is asked for") { site.held == 1 }
            follow(to(!isFirstDesktop, "/hold2"))
            until("the second is asked for") { site.held == 2 }
            assertEquals("its request", !isFirstDesktop, isDesktop("/hold2"))
            still()
            assertEquals("while it is on its way", !isFirstDesktop, settings().isDesktop)
            page.stop()
            repeat(2) { site.letGo() }
            rests("stopped")
            assertEquals("first as a desktop: $isFirstDesktop", own, settings())
        }
    }

    @Test fun aSecondLoadThatShowsItsPageKeepsItsSettings() = withBoth {
        follow(there("/hold1"))
        until("the first is asked for") { site.held == 1 }
        follow(here("/second"))
        isAt(here("/second"))
        still()
        assertEquals(elsewhere, settings())
        // They are the page's own now.
        follow(there("/hold3"))
        until("the third is asked for") { site.held == 2 }
        assertFalse("its request", isDesktop("/hold3"))
        page.stop()
        repeat(2) { site.letGo() }
        rests("stopped")
        assertEquals("the page's own again", elsewhere, settings())
    }

    /** By Plain's step and by the page's own, and after a load from there that was stopped. */
    @Test fun aPageThatComesBackHasItsOwnSettings() {
        for (isPages in listOf(false, true)) withBoth {
            suspend fun back(address: String) {
                if (isPages) does("history.back()") else page.goBack()
                isAt(address)
                still()
            }
            val what = "its own step: $isPages"
            load(there("/c"))
            page.touch()
            back(there("/a"))
            assertEquals("$what: in one mode it is kept", "true", says("isKept"))
            assertEquals("$what: kept", own, settings())
            follow(here("/hold1"))
            until("it is asked for") { site.held == 1 }
            assertTrue("$what: its request", isDesktop("/hold1"))
            page.stop()
            site.letGo()
            rests("stopped")
            assertEquals("$what: after the stop", own, settings())
            page.touch()
            back(here("/b"))
            assertEquals("$what: of the other site", elsewhere, settings())
            assertTrue("$what: the switch", told.now.isDesktop)
            follow(there("/hold2"))
            until("it is asked for") { site.held == 2 }
            assertFalse("$what: its request", isDesktop("/hold2"))
            page.stop()
            site.letGo()
            rests("stopped")
            assertEquals("$what: and after that stop", elsewhere, settings())
        }
    }
}
