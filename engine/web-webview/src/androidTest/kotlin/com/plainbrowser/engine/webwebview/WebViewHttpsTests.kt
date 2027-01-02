package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProfileStore
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.httpsTryWait
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.PageSecurity
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** An `http:` address goes over https first (docs/plan/02, WE-017), in a real WebView: what the list, the state and the servers have of it. When: `HttpsTryTests`. */
class WebViewHttpsTests {
    private enum class From { Nothing, Page, Link }

    private class Servers(val plain: TestSite, val secure: TestSite, val silent: ServerSocket, val closed: Int) {
        /** By its path an address fails in one way or another. The certificate is good for `localhost` alone. */
        fun over(address: String): String? {
            if (!address.startsWith("http://")) return null
            val path = "/" + address.substringAfterLast('/')
            return when (path) {
                "/good", "/empty", "/hop", "/moved" -> "https://localhost:${secure.port}$path"
                "/untrusted" -> "https://127.0.0.1:${secure.port}$path"
                "/refused", "/away", "/blocked", "/slow", "/file", "/untrusting" -> "https://localhost:$closed$path"
                "/silent" -> "https://localhost:${silent.localPort}$path"
                else -> null
            }
        }
        fun address(path: String) = "http://localhost:${plain.port}/$path"
        fun before(path: String) = "http://127.0.0.1:${plain.port}/to-$path"
    }

    private fun run(rules: PageRules = PageRules.None, act: suspend Stage.(Servers) -> Unit) {
        var servers: Servers? = null
        val here = InetAddress.getByName("127.0.0.1")
        TestSite(answersLate = "/slow", lateness = 2_000, onward = { when (it) { "/away" -> 302 to "/landed"; "/blocked" -> 302 to "/listed"; "/file" -> 204 to "/"; "/untrusting" -> 302 to "https://127.0.0.1:${servers!!.secure.port}/there"; else -> null } }) { path -> if (path.startsWith("/to-")) "<title>before</title><meta name=viewport content='width=device-width'><a href='${servers!!.address(path.drop(4))}' style='position:fixed;inset:0'>Go</a>" else "<title>${path.drop(1)}</title><p>Plain." }.use { plain ->
            TestSite(isSecure = true, answersLate = "/late", lateness = (FixedChoices.httpsTryWait + 1.seconds).inWholeMilliseconds, onward = { when (it) { "/empty" -> 204 to "/"; "/hop" -> 302 to servers!!.address("landed"); "/moved" -> 302 to "/late"; else -> null } }) { "<title>${it.drop(1)}, secure</title><p>Secure." }.use { secure ->
                ServerSocket(0, 50, here).use { silent ->
                    val all = Servers(plain, secure, silent, closed = ServerSocket(0, 50, here).use { it.localPort })
                    servers = all
                    onStage(limit = 100.seconds, rules = rules, secure = all::over) { act(all) }
                }
            }
        }
    }

    private suspend fun Stage.goes(to: String, from: From, servers: Servers, title: String) {
        val what = "$to from $from"
        val told = Told()
        val page = page(told)
        // Each way asks the servers itself.
        (page.view as WebView).clearCache(true)
        if (from != From.Nothing) {
            page.load(servers.before(to))
            until("$what: the page before") { told.now.run { this.title == "before" && !isLoading } }
        }
        val began = told.states.size
        val clock = TimeSource.Monotonic.markNow()
        if (from == From.Link) page.touch() else page.load(servers.address(to))
        try { until("$what is there") { told.now.run { this.title == title && !isLoading } } } catch (never: AssertionError) { throw AssertionError("${never.message}: ${told.states.drop(began)}") }
        InstrumentationRegistry.getInstrumentation().tell("$what: ${clock.elapsedNow().inWholeMilliseconds} ms")
        val states = told.states.drop(began)
        assertEquals("$what: one entry", if (from == From.Nothing) 0 else 1, page.historySteps(forward = false, limit = 9).size)
        assertEquals("$what: nothing after it", 0, page.historySteps(forward = true, limit = 9).size)
        assertTrue("$what: nothing of the try shows: $states", states.none { "not available" in it.title || "about:" in it.address.orEmpty() || "chrome-error" in it.address.orEmpty() })
        assertTrue("$what: the try is no failure: $states", states.none { it.failure != null })
        val first = states.indexOfFirst { it.isLoading }
        assertTrue("$what: one load, not two: ${states.map { it.isLoading }}", states.drop(first).dropLastWhile { !it.isLoading }.all { it.isLoading })
        val inTheClear = states.filter { !it.isOnItsWay && it.address == servers.address(to) }
        assertTrue("$what: the bar never calls it anything but not secure: ${inTheClear.map { it.security }}", inTheClear.all { it.security == PageSecurity.NotSecure })
        assertTrue("$what: nothing is said of its connection before: $states", states.filter { it.isOnItsWay }.all { it.security == PageSecurity.None })
        assertEquals("$what: nothing covers it", null, page.view.foreground)
        if (from != From.Nothing) {
            page.goBack()
            until("$what: Back") { told.now.run { this.title == "before" && !isLoading } }
        }
        end(page)
    }

    @Test fun whatHasHttpsComesOverIt() = run { servers ->
        for (from in From.entries) goes("good", from, servers, "good, secure")
        assertEquals("nothing went out in the clear", 0, servers.plain.count("/good"))
    }

    /** Nor the one that is asked in the clear after the try. */
    @Test fun aLinkThatNamesNobodyDoesNotOverHttpsEither() = run { servers ->
        val named = "http://127.0.0.1:${servers.plain.port}/"
        // After the browser's own error page nobody knows any more who led there.
        for ((to, rel, referrer) in listOf(Triple("good", "noreferrer", ""), Triple("good", "", named), Triple("silent", "noreferrer", ""), Triple("silent", "", named), Triple("refused", "noreferrer", ""), Triple("refused", "", ""))) {
            val told = Told()
            val page = page(told)
            (page.view as WebView).clearCache(true)
            page.load(servers.before(to))
            until("the page before") { told.now.run { title == "before" && !isLoading } }
            (page.view as WebView).evaluateJavascript("document.links[0].rel = '$rel'; document.links[0].click()", null)
            until("$to is there, and not ${told.now}") { told.now.run { title.startsWith(to) && !isLoading } }
            assertEquals("$to, rel '$rel'", referrer, (if (to == "good") servers.secure else servers.plain).header("/$to", "Referer"))
            end(page)
        }
    }

    /** The server answers at once by sending on, and the page behind that takes longer than the try may. */
    @Test fun aSlowPageBehindARedirectStillComesOverIt() = run { servers ->
        for (from in From.entries) goes("moved", from, servers, "late, secure")
        assertEquals("nothing went out in the clear", 0, servers.plain.count("/moved") + servers.plain.count("/late"))
    }

    /** What comes in the place of the try is sent on at once. */
    @Test fun nobodyAnswersAndThePageHasMoved() = run { servers -> for (from in From.entries) goes("away", from, servers, "landed") }

    private val listed = object : PageRules {
        override val hasAny = true
        override fun stops(address: String) = address.endsWith("/listed")
    }

    private suspend fun Stage.pageBefore(told: Told, servers: Servers) = page(told).also { page ->
        page.load(servers.before("good"))
        until("the page before") { told.now.run { title == "before" && !isLoading } }
    }

    /** The person asks for a page that the rules stop while another one still comes in the place of the error page. */
    @Test fun aStoppedCommandDuringTheWayBackLeavesNoCover() = run(listed) { servers ->
        val told = Told()
        val page = pageBefore(told, servers)
        page.load(servers.address("slow"))
        until("the page comes in the clear, under a cover") { page.view.foreground != null && servers.plain.last("/slow").isNotEmpty() }
        page.load(servers.address("listed"))
        until("it is stopped") { told.refused.size == 1 }
        // Longer than the server takes.
        repeat(3) { still() }
        assertEquals(LoadFailure.BlockedByPlain, told.now.failure?.reason)
        assertEquals("nothing covers it", null, page.view.foreground)
        assertFalse("the engine's error page does not show", page.leaveFailure())
        page.goBack()
        until("Back") { told.now.run { title == "before" && !isLoading && failure == null } }
        end(page)
    }

    @Test fun anAnswerWithoutAPageOnTheWayBackLeavesNoCover() = run { servers ->
        // What is said is why https failed, or why the next address did.
        for ((path, reason) in listOf("file" to LoadFailure.Refused, "untrusting" to LoadFailure.NotPrivate)) {
            val told = Told()
            val page = pageBefore(told, servers)
            page.load(servers.address(path))
            until("$path: the server has answered") { servers.plain.count("/$path") == 1 }
            until("$path: nothing covers it") { page.view.foreground == null && !told.now.isLoading }
            assertEquals(path, reason to false, told.now.failure?.run { this.reason to isOverPage })
            assertFalse("$path: the engine's error page does not show", page.leaveFailure())
            if (path == "untrusting") {
                val before = checkNotNull(told.now.failure)
                page.reload()
                until("$path: the reload has ended") { told.now.run { !isLoading && failure != null && failure?.number != before.number } }
                assertEquals("$path: it asks for the address that failed, and not for the error page's", before.copy(number = 0), told.now.failure?.copy(number = 0))
                assertEquals("$path: nothing covers it after the reload", null, page.view.foreground)
            }
            page.goBack()
            until("$path: Back") { told.now.run { title == "before" && !isLoading && failure == null } }
            end(page)
        }
    }

    private suspend fun WebViewPage.sendsAForm(address: String) {
        val _ = scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, "setTimeout(() => { const form = document.createElement('form'); form.method = 'post'; form.action = '$address'; document.body.append(form); form.submit(); }); 0", 5.seconds)
    }

    /** What is there is the engine's error page, or a page behind the cover of the rules. Back from the next failure leads to the page before, as on the iPhone. */
    @Test fun aFailureAfterAFailureLeadsBackToThePage() = run(listed) { servers ->
        val untrusted = "https://127.0.0.1:${servers.secure.port}/there"
        for (isStoppedThere in listOf(false, true)) for ((next, reason) in listOf(servers.address("listed") to LoadFailure.BlockedByPlain, untrusted to LoadFailure.NotPrivate)) {
            val what = "${if (isStoppedThere) "a stopped page" else "an error page"}, then $next"
            val told = Told()
            val page = page(told)
            // The engine's Back passes a page by that sent its form without a touch.
            val back = if (isStoppedThere) "landed" else "before"
            for (address in listOf(servers.address("landed"), servers.before("good"))) {
                page.load(address)
                until("$what: $address") { told.now.run { !isLoading && this.address == address && failure == null } }
            }
            if (isStoppedThere) page.sendsAForm(servers.address("listed")) else page.load("http://localhost:${servers.closed}/first")
            until("$what: the first failure") { told.now.run { !isLoading && failure?.reason == if (isStoppedThere) LoadFailure.BlockedByPlain else LoadFailure.Refused } }
            val first = checkNotNull(told.now.failure)
            assertFalse("$what: the first has an entry", first.isOverPage)
            for (way in listOf<() -> Unit>({ page.load(next) }, { page.reload() })) {
                val before = told.now.failure?.number
                way()
                until("$what: the next failure") { told.now.run { !isLoading && failure?.reason == reason && failure?.number != before } }
                assertEquals("$what: its address", next, told.now.failure?.address)
                assertFalse("$what: nothing to show lies under it", page.leaveFailure())
            }
            assertTrue("$what: there is a way back", told.now.canGoBack)
            page.goBack()
            until("$what: Back") { told.now.run { title == back && !isLoading && failure == null } }
            assertEquals("$what: nothing covers it", null, page.view.foreground)
            end(page)
        }
    }

    /** The page under the error page of a try has the address at which the rules stop what comes in its place. Reload asks for that one, and not for the error page's. */
    @Test fun aReloadAfterATryAsksForTheAddressThatIsSaid() = run(listed) { servers ->
        val told = Told()
        val page = pageBefore(told, servers)
        page.sendsAForm(servers.address("listed"))
        until("the page before is a stopped one: ${told.now}") { told.now.run { !isLoading && address == servers.address("listed") && failure?.isOverPage == false } }
        page.load(servers.address("blocked"))
        until("what comes instead is stopped there too: ${told.now}") { servers.plain.count("/blocked") == 1 && told.now.run { !isLoading && address == servers.address("listed") && failure != null } }
        for (way in listOf<() -> Unit>({ page.reload() }, page::reloadFromOrigin)) {
            val before = told.now.failure?.number
            way()
            until("it is asked for again: ${told.now}") { told.now.run { !isLoading && failure != null && failure?.number != before } }
            still()
            assertEquals(Triple(servers.address("listed"), LoadFailure.BlockedByPlain, 1), Triple(told.now.failure?.address, told.now.failure?.reason, servers.plain.count("/blocked")))
            assertEquals("nothing covers it", null, page.view.foreground)
        }
        end(page)
    }

    /** A page that answered a form sends it again, and one that failed to is not asked for. Of one that the rules refused the address is, and nobody who led there hears of it. */
    @Test fun aReloadAfterAFormAsksForTheAnswerOrForWhatTheRulesRefused() {
        val isListed = AtomicBoolean(true)
        val rules = object : PageRules {
            override val hasAny = true
            override fun stops(address: String) = isListed.get() && address.endsWith("/listed")
        }
        TestSite(onward = { if (it == "/on") 307 to "/listed" else null }) { path -> if (path == "/broken") throw IOException("no answer") else "<title>${path.drop(1)}</title><p>Plain." }.use { site ->
            fun at(path: String) = "http://127.0.0.1:${site.port}/$path"
            onStage(rules = rules) {
                suspend fun sends(path: String, told: Told) = page(told).also { page ->
                    page.load(at("before"))
                    until("$path: the page before") { told.now.run { title == "before" && !isLoading } }
                    page.sendsAForm(at(path))
                }
                for (path in listOf("answered", "broken")) {
                    val told = Told()
                    val page = sends(path, told)
                    until("$path: it has ended: ${told.now}") { told.now.run { !isLoading && address == at(path) && (failure != null) == (path == "broken") } }
                    val asked = site.count("/$path")
                    for ((round, way) in listOf<() -> Unit>({ page.reload() }, page::reloadFromOrigin).withIndex()) {
                        way()
                        still()
                        assertEquals("$path: how often it is asked for", "POST" to asked + if (path == "answered") round + 1 else 0, site.last("/$path").substringBefore(' ') to site.count("/$path"))
                    }
                    end(page)
                }
                val told = Told()
                val page = sends("on", told)
                until("it is refused where it was sent on to") { told.now.run { !isLoading && failure?.address == at("listed") && failure?.reason == LoadFailure.BlockedByPlain } }
                val asked = site.count("/listed")
                for (way in listOf<() -> Unit>({ page.reload() }, page::reloadFromOrigin)) {
                    val before = told.now.failure?.number
                    way()
                    until("it is refused again") { told.now.run { !isLoading && failure?.address == at("listed") && failure?.number != before } }
                    assertEquals("nobody is asked", 1 to asked, site.count("/on") to site.count("/listed"))
                }
                isListed.set(false)
                page.reload()
                until("the rules let it through now") { told.now.run { !isLoading && title == "listed" && failure == null } }
                assertEquals("by its address", Triple(1, asked + 1, "GET"), Triple(site.count("/on"), site.count("/listed"), site.last("/listed").substringBefore(' ')))
                end(page)
            }
        }
    }

    /** Another app takes the address that was to come in the place of the error page, and the person asks for a step that there is not. */
    @Test fun anAppThatTakesThePageOnTheWayBackLeavesNoCover() = run { servers ->
        val told = Told()
        val page = pageBefore(told, servers)
        told.takes = { it == servers.address("refused") }
        page.load(servers.address("refused"))
        until("the app is asked") { told.offered.isNotEmpty() }
        page.goForward()
        still()
        assertEquals("nothing covers it", null, page.view.foreground)
        assertEquals(LoadFailure.Refused, told.now.failure?.reason)
        assertFalse(told.now.isLoading)
        end(page)
    }

    /** A form of the page under the sentence, which nobody announces: how it fails is told. */
    @Test fun aFormThatFailsAfterAStopSaysWhy() = run(listed) { servers ->
        for ((address, reason) in listOf("https://127.0.0.1:${servers.secure.port}/form" to LoadFailure.NotPrivate, "http://localhost:${servers.closed}/form" to LoadFailure.Refused)) {
            val told = Told()
            val page = pageBefore(told, servers)
            page.tellsOrder(told)
            page.load(servers.address("listed"))
            until("it is stopped") { told.refused.size == 1 && told.now.failure != null }
            page.sendsAForm(address)
            try { until("$address: why it failed") { told.now.failure?.reason == reason } } catch (never: AssertionError) { throw AssertionError("${never.message}: ${told.now.failure}, ${told.order}") }
            InstrumentationRegistry.getInstrumentation().tell("a form that fails: ${told.order}")
            end(page)
        }
    }

    /** What comes in the place of the try is sent on to a page that the rules stop: nothing waits for it any more. */
    @Test fun nobodyAnswersAndThePageIsStopped() {
        run(listed) { servers ->
            for (from in From.entries) {
                val told = Told()
                val page = page(told)
                if (from != From.Nothing) {
                    page.load(servers.before("blocked"))
                    until("$from: the page before") { told.now.run { title == "before" && !isLoading } }
                }
                if (from == From.Link) page.touch() else page.load(servers.address("blocked"))
                until("$from: it is stopped") { told.refused.isNotEmpty() }
                still()
                assertEquals("$from", listOf(servers.address("listed") to false), told.refused)
                assertEquals("$from: ${told.states.takeLast(4)}", LoadFailure.BlockedByPlain, told.now.failure?.reason)
                assertFalse("$from: nothing loads", told.now.isLoading)
                assertEquals("$from: nothing covers it", null, page.view.foreground)
                assertFalse("$from: the engine's error page does not show", page.leaveFailure())
                if (from != From.Nothing) {
                    page.goBack()
                    until("$from: Back") { told.now.run { title == "before" && !isLoading && failure == null } }
                }
                end(page)
            }
        }
    }

    @Test fun nobodyAnswers() = run { servers -> for (from in From.entries) goes("refused", from, servers, "refused") }

    /** The error page of the try is in the view before its replacement is, and nobody is told of a failure. A certificate that Plain turns down ends the try without one. */
    @Test fun theErrorPageOfATryIsToldAtOnce() = run { servers ->
        for (path in listOf("refused", "untrusted")) {
            val told = Told()
            val page = page(told)
            page.load(servers.before("good"))
            until("$path: the page before") { told.now.run { title == "before" && !isLoading } }
            val (gone, states) = told.pagesGone to told.states.size
            page.load(servers.address(path))
            until("$path: in the clear") { told.now.run { title == path && !isLoading } }
            val errors = told.errorPages.toList()
            assertEquals("$path: its error page", if (path == "refused") 1 else 0, errors.size)
            assertEquals("$path: that, and the page", errors.size + 1, told.pagesGone - gone)
            for (at in errors) assertTrue("$path: the load is told of before it and after it, $at of ${told.states.size}", at in states + 1 until told.states.size)
            assertEquals("$path: one load", listOf(true, false), told.states.drop(states).map { it.isLoading }.zipWithNext().filter { (one, next) -> one != next }.let { ends -> listOf(told.states[states].isLoading) + ends.map { it.second } })
            assertEquals("$path: no failure", emptyList<Any>(), told.states.drop(states).mapNotNull { it.failure })
            end(page)
        }
    }

    private suspend fun Stage.endsOnce(what: String, told: Told, page: WebViewPage) {
        until("$what: it loads no more: ${told.now}") { !told.now.isLoading }
        // Longer than the slow server takes.
        repeat(3) { still() }
        InstrumentationRegistry.getInstrumentation().tell("$what: ${told.ends.values}, ${told.begun}")
        assertEquals("$what: one end for each: ${told.ends.values}", emptyList<List<String>>(), told.ends.values.filter { it.size != 1 })
        end(page)
    }

    /** The engine's error page stays, and that is the end of what was to take its place: the engine's own word of it comes after that. */
    @Test fun whatWasToReplaceTheErrorPageEndsOnce() = run { servers ->
        for (path in listOf("slow", "file")) {
            val told = Told()
            val page = pageBefore(told, servers)
            page.load(servers.address(path))
            until("$path: it is asked for in the clear") { servers.plain.count("/$path") == 1 }
            if (path == "slow") page.stop()
            endsOnce(path, told, page)
        }
    }

    /** The person's next command comes while the address in the clear is on its way: the error page is a page of the list by then, and the late answer is nobody's. */
    @Test fun theNextCommandFindsTheErrorPage() {
        for ((what, goes) in listOf<Pair<String, (WebViewPage) -> Unit>>("Back" to { it.goBack() }, "Forward" to { it.goForward() }, "Reload" to { it.reload() })) run { servers ->
            val told = Told()
            val page = pageBefore(told, servers)
            page.load(servers.address("slow"))
            // The server has heard it, and takes its time.
            until("$what: it is asked for in the clear") { servers.plain.last("/slow").isNotEmpty() }
            assertEquals("$what: no answer yet", true to 0, told.now.isLoading to servers.plain.count("/slow"))
            page.settles()
            assertFalse("$what: nothing is to come: ${told.now}", told.now.isLoading)
            assertEquals("$what: the page before lies behind it", listOf("before"), page.historySteps(forward = false, limit = 9).map { it.title })
            goes(page)
            until("$what: it has come to its end: ${told.now}") { told.now.run { !isLoading && (what != "Back" || title == "before") } }
            // Longer than the server takes.
            repeat(3) { still() }
            assertEquals("$what: where it stands", what == "Back", told.now.title == "before")
            assertEquals("$what: nothing more in the clear", 1, servers.plain.count("/slow"))
            endsOnce(what, told, page)
        }
    }

    @Test fun aLinkThatGoesOverHttpsEndsOnce() = run { servers ->
        for (path in listOf("good", "refused", "untrusted")) {
            val told = Told()
            val page = page(told)
            page.load(servers.before(path))
            until("$path: the page before") { told.now.run { title == "before" && !isLoading } }
            page.touch()
            until("$path: it is there") { told.now.run { title.startsWith(path) && !isLoading } }
            assertTrue("$path: it went over https first: ${told.begun}", "over https" in told.begun)
            endsOnce(path, told, page)
        }
    }

    /** Whether the engine tells of its start before it asks about the address is a race, so a script leads there many times. */
    @Test fun aScriptThatGoesOverHttpsEndsOnce() = run { servers ->
        var early = 0
        for (path in listOf("good", "refused")) repeat(10) { round ->
            val told = Told()
            val page = pageBefore(told, servers)
            val _ = page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, "setTimeout(() => { location.href = '${servers.address(path)}' }); 0", 5.seconds)
            until("$path $round: it is there: ${told.now}") { told.now.run { title.startsWith(path) && !isLoading } }
            still()
            if (told.ends.values.any { "over https" in it }) early++
            assertEquals("$path $round: one end for each: ${told.ends.values}", emptyList<List<String>>(), told.ends.values.filter { it.size != 1 })
            end(page)
        }
        InstrumentationRegistry.getInstrumentation().tell("told of before it was asked about: $early of 20")
    }

    /** The tab says so of a form's address: https has failed, and the view neither asks in the clear nor shows the engine's error page. */
    @Test fun whatMayNotBeAskedForAgainGoesNowhere() = run { servers ->
        for (path in listOf("refused", "untrusted")) {
            val told = Told()
            val page = pageBefore(told, servers)
            told.mayGoOn = false
            page.load(servers.address(path))
            until("$path: https has failed") { told.ends.values.any { "not again" in it } }
            repeat(3) { still() }
            assertEquals("$path: nobody asks in the clear", 0, servers.plain.count("/$path"))
            assertTrue("$path: a cover lies over the error page", page.view.foreground != null)
            assertEquals("$path: no failure is told", null, told.now.failure)
            endsOnce(path, told, page)
        }
    }

    @Test fun aWrongCertificate() = run { servers -> for (from in From.entries) goes("untrusted", from, servers, "untrusted") }

    @Test fun aSilentServer() = run { servers -> for (from in From.entries) goes("silent", from, servers, "silent") }

    /** Whoever asks for https gets that or an error: a person, and a link. Nothing goes out in the clear. */
    @Test fun whatWasAskedForOverHttpsNeverFallsBack() = run { servers ->
        for (address in listOf("https://127.0.0.1:${servers.secure.port}/untrusted", "https://localhost:${servers.closed}/refused")) {
            val told = Told()
            val page = page(told)
            page.load(address)
            until("it has set out") { told.now.isLoading }
            until("it is over") { !told.now.isLoading }
            still()
            assertEquals(address, 0, servers.plain.count("/untrusted") + servers.plain.count("/refused"))
            assertTrue("$address: ${told.now}", told.now.security == PageSecurity.None)
            end(page)
        }
    }

    /** Nor on another way to such an address, whose certificate may have gone bad since: a link, a redirect, a reload, a step back and a tab that comes back. */
    @Test fun aBadCertificateEndsAtItsPageOnEveryWay() {
        var isWell = true
        TestSite(isSecure = true, certificate = { if (isWell) "page" else "stranger" }) { "<title>${it.drop(1)}</title>" }.use { site ->
            site.isStored = false
            val bad = "https://localhost:${site.port}/bad"
            val inTheClear = bad.replace("https:", "http:")
            TestSite(onward = { if (it == "/onward") 302 to bad else null }) {
                "<title>${it.drop(1)}</title><meta name=viewport content='width=device-width'><a href='${if (it == "/link") bad else "/onward"}' style='position:fixed;inset:0'>Go</a>"
            }.use { plain ->
                fun at(path: String) = "http://localhost:${plain.port}/$path"
                // As the rule is, but for a port of its own: only what asks for http is tried.
                onStage(limit = 100.seconds, secure = { asked -> asked.takeIf { it == inTheClear }?.let { bad } }) {
                    for (way in listOf("command", "link", "redirect", "link to a redirect", "reload", "step", "tab")) {
                        val told = Told()
                        val page = page(told)
                        (page.view as WebView).clearCache(true)
                        suspend fun comes(address: String, title: String) {
                            page.load(address)
                            until("$way: $title") { told.now.run { this.title == title && !isLoading } }
                        }
                        isWell = true
                        when (way) {
                            "link" -> comes(at("link"), "link")
                            "link to a redirect" -> comes(at("before"), "before")
                            "reload" -> comes(bad, "bad")
                            "step" -> { comes(bad, "bad"); comes(at("before"), "before") }
                        }
                        page.tellsOrder(told)
                        isWell = false
                        val served = site.count("/bad")
                        val began = told.states.size
                        when (way) {
                            "command" -> page.load(bad)
                            "link", "link to a redirect" -> page.touch()
                            "redirect" -> page.load(at("onward"))
                            "reload" -> page.reload()
                            "step" -> page.goBack()
                            "tab" -> page.load(bad, isReturn = true)
                        }
                        try { until("$way: it has failed") { told.now.failure != null && !told.now.isLoading } } catch (never: AssertionError) { throw AssertionError("${never.message}: ${told.now}, ${told.order}") }
                        // Longer than a page in the clear would take to come.
                        repeat(3) { still() }
                        assertEquals("$way: what is said", LoadFailure.NotPrivate to bad, told.now.failure?.run { reason to address })
                        assertEquals("$way: nothing is told of its connection", PageSecurity.None, told.now.security)
                        assertEquals("$way: nobody asks for it in the clear: ${told.order}", emptyList<String>(), told.order.filter { inTheClear in it })
                        assertTrue("$way: nor says so: ${told.states.drop(began)}", told.states.drop(began).none { it.address == inTheClear })
                        assertEquals("$way: no page was given", served, site.count("/bad"))
                        end(page)
                    }
                    // And the first half in the same place: asked for in the clear it is tried, and goes back there, where this site says nothing.
                    isWell = false
                    val told = Told()
                    val page = page(told)
                    page.tellsOrder(told)
                    page.load(inTheClear)
                    until("the way back") { told.order.any { "started $inTheClear" in it } }
                    assertTrue("the try was first: ${told.order}", told.order.indexOfFirst { "started $bad" in it } in 0 until told.order.indexOfFirst { "started $inTheClear" in it })
                    end(page)
                }
            }
        }
    }

    /**
     * Asked for again in the clear it is a request of its own: a GET, without the cookies that a site keeps for its secure pages. At this device's address in the
     * network, because its own names count as secure. And a form is sent as its page says, once: it makes no try, and nothing typed goes another way.
     */
    @Test fun nothingOfTheTryGoesOutInTheClear() {
        val here = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress
        assumeTrue("this device has an address in a network", here != null)
        TestSite(isOnTheNetwork = true) { path ->
            if (path == "/form") "<title>form</title><form method=post action=/sent><input name=word value=bittern></form>" else "<title>${path.drop(1)}</title><p>Plain."
        }.use { plain ->
            TestSite(isSecure = true, isOnTheNetwork = true) { "<title>secure</title>" }.use { secure ->
                onStage(secure = { if (it.startsWith("http://") && !it.endsWith("/form")) "https://$here:${secure.port}/${it.substringAfterLast('/')}" else null }) {
                    val cookies = ProfileStore.getInstance().getOrCreateProfile(factory.testProfile()).cookieManager
                    try {
                        cookies.setCookie("https://$here/", "kept=secret; Secure; Path=/")
                        cookies.setCookie("http://$here/", "open=yes; Path=/")
                        val told = Told()
                        val page = page(told)
                        page.load("http://$here:${plain.port}/page")
                        until("the page is there") { told.now.run { title == "page" && !isLoading } }
                        assertEquals("GET [open=yes] []", plain.last("/page"))
                        page.load("http://$here:${plain.port}/form")
                        until("the form is there") { told.now.run { title == "form" && !isLoading } }
                        page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, "document.forms[0].submit(); 0", 5.seconds)
                        until("it is sent") { told.now.run { title == "sent" && !isLoading } }
                        assertEquals("POST [open=yes] [word=bittern]", plain.last("/sent"))
                        assertEquals("once, and nowhere else", 1 to 0, plain.count("/sent") to secure.count("/sent"))
                        end(page)
                    } finally {
                        for (name in listOf("kept", "open")) cookies.setCookie("https://$here/", "$name=; Max-Age=0; Path=/")
                    }
                }
            }
        }
    }

    /** The server has answered: with nothing, and by sending the view back to `http:`. No second try, and no loop. */
    @Test fun anAnswerIsNoFault() = run { servers ->
        goes("hop", From.Page, servers, "landed")
        val told = Told()
        val page = page(told)
        page.load(servers.before("empty"))
        until("the page before") { told.now.run { title == "before" && !isLoading } }
        page.load(servers.address("empty"))
        until("the answer without a page") { servers.secure.count("/empty") == 1 && !told.now.isLoading }
        still()
        assertEquals("before", told.now.title)
        assertEquals(0, servers.plain.count("/empty"))
        end(page)
    }

    /** What failed stays as it came: the reload asks nobody a second time, and a stop on the way ends the try and what would follow it. */
    @Test fun afterwardsAndWhenStopped() = run { servers ->
        val told = Told()
        val page = page(told)
        page.load(servers.address("silent"))
        until("the try is on its way") { told.now.isLoading }
        still()
        page.stop()
        still()
        assertEquals("a stopped try asks for nothing", 0, servers.plain.count("/silent"))
        page.load(servers.address("refused"))
        until("the page is there") { told.now.run { title == "refused" && !isLoading } }
        page.reloadFromOrigin()
        until("it is asked for again") { servers.plain.count("/refused") == 2 && !told.now.isLoading }
        assertEquals("refused", told.now.title)
        end(page)
    }

    /** A page that hangs cannot go on when the try has failed. The bar ends, the page stands, and once it wakes it does not run off after all. */
    @Test fun aPageThatHangsEndsTheLoad() = run { servers ->
        val told = Told()
        val page = page(told)
        page.load(servers.before("silent"))
        until("the page before") { told.now.run { title == "before" && !isLoading } }
        page.touch()
        until("the try is on its way") { told.now.isLoading }
        launch { page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, servers.plain.holdScript() + " 0", 40.seconds) }
        until("the page hangs") { servers.plain.held == 1 }
        until("the bar ends", limit = 20.seconds) { !told.now.isLoading }
        assertEquals("before" to servers.before("silent"), told.now.title to told.now.address)
        servers.plain.letGo()
        still()
        assertEquals("before" to 0, told.now.title to servers.plain.count("/silent"))
        page.touch()
        until("the next tap goes there") { told.now.run { title == "silent" && !isLoading } }
        end(page)
    }
}
