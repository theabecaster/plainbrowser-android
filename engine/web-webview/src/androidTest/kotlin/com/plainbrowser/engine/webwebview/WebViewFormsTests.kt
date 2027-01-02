package com.plainbrowser.engine.webwebview

import android.os.SystemClock
import android.webkit.WebView
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.Page
import androidx.webkit.WebViewCompat
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.Collections
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A form is sent once, and once more for each Reload of the person. The site counts. */
class WebViewFormsTests {
    private fun site(answersLate: String? = null) = TestSite(answersLate = answersLate, lateness = 3_000) { path -> "<title>${path.drop(1)}</title><p>A page.<form method=post action=/sent><input name=word value=heron></form>" }

    private suspend fun WebViewPage.does(script: String) { val _ = scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, "setTimeout(() => { $script }); 0", 5.seconds) }

    private inner class AtForm(val stage: Stage, val site: TestSite) {
        val told = Told()
        val page = stage.page(told)
        fun at(path: String) = "http://127.0.0.1:${site.port}/$path"
        val sent get() = site.count("/sent")

        suspend fun isAt(path: String, what: String = path) = until("$what: $path is there: ${told.now}") { told.now.run { title == path && address == at(path) && !isLoading && failure == null } }

        suspend fun sends() {
            page.load(at("before"))
            isAt("before")
            // Else the engine's Back passes the page by.
            page.touch()
            page.does("document.forms[0].submit()")
            isAt("sent")
            assertEquals("the person sent it", 1, sent)
        }

        /** Nothing more goes out, and what is there stays. */
        suspend fun staysAt(what: String, count: Int) {
            still()
            assertEquals("$what: how often it was sent", count, sent)
            assertFalse("$what: ${told.now}", told.now.isLoading)
        }
    }

    private fun atForm(isStored: Boolean = true, act: suspend AtForm.() -> Unit) = site().use { site ->
        site.isStored = isStored
        onStage { AtForm(this, site).run { sends(); act(); stage.end(page) } }
    }

    @Test fun eachReloadOfThePersonSendsItOnce() {
        for (isStored in listOf(true, false)) atForm(isStored) {
            for ((round, way) in listOf<() -> Unit>({ page.reload() }, { page.reload() }, page::reloadFromOrigin).withIndex()) {
                way()
                until("reload $round: it is sent") { sent == round + 2 }
                isAt("sent", "reload $round")
                staysAt("reload $round", round + 2)
                assertEquals("with what the person wrote", "[word=heron]", site.last("/sent").substringAfterLast(' '))
            }
            assertEquals("one place in the list", listOf("before"), page.historySteps(forward = false, limit = 9).map { it.title })
        }
    }

    /** A switch in Plain, over a page that nobody took for a form's. */
    @Test fun aReloadThatIsNotThePersonsSendsNothing() = atForm {
        page.reload(maySendForm = false)
        staysAt("a switch", 1)
        assertEquals("the page is there still", at("sent"), told.now.address)
        page.reload()
        until("the person's") { sent == 2 }
        isAt("sent")
        staysAt("and once", 2)
    }

    /** The engine keeps one Reload that waits for its yes, the last. */
    @Test fun reloadsOneAfterTheOtherSendItOnce() {
        for ((what, between) in listOf<Pair<String, AtForm.() -> Unit>>("with a Stop" to { page.stop() }, "at once" to { }, "with another page" to { page.load(at("after")); page.stop() })) atForm {
            page.reload()
            between()
            page.reload()
            until("$what: it is there again: ${told.now}") { sent == 2 && !told.now.isLoading }
            assertEquals(what, at("sent"), told.now.address)
            reloadsByItself()
            staysAt("$what, and no yes is left", 2)
        }
    }

    /** Status 307 keeps the form, 302 asks for the next address alone. */
    @Test fun aFormThatIsSentOnAtItsReloadIsKnownAsOne() {
        for ((status, isForms) in listOf(307 to true, 302 to null)) {
            var isOnward = false
            TestSite(onward = { if (isOnward && it == "/sent") status to "/after" else null }) { path -> "<title>${path.drop(1)}</title><form method=post action=/sent><input name=word value=heron></form>" }.use { site ->
                site.isStored = false
                onStage {
                    AtForm(this, site).run {
                        sends()
                        isOnward = true
                        page.reload()
                        isAt("after", "$status")
                        assertEquals("$status: ${site.last("/after")}", if (isForms == true) "POST" else "GET", site.last("/after").substringBefore(' '))
                        assertEquals("$status", isForms, told.answersForm)
                        staysAt("$status", 2)
                        stage.end(page)
                    }
                }
            }
        }
    }

    /** The page does it itself: what it is sent on to answers the form all the same. */
    @Test fun aFormThatIsSentOnAsItsPageLoadsItselfIsKnownAsOne() {
        var isOnward = false
        TestSite(onward = { if (isOnward && it == "/sent") 307 to "/after" else null }) { path -> "<title>${path.drop(1)}</title><form method=post action=/sent><input name=word value=heron></form>" }.use { site ->
            site.isStored = false
            onStage {
                AtForm(this, site).run {
                    sends()
                    isOnward = true
                    page.does("location.reload()")
                    isAt("after")
                    assertEquals("POST" to true, site.last("/after").substringBefore(' ') to told.answersForm)
                    staysAt("once", 2)
                    stage.end(page)
                }
            }
        }
    }

    /** Its address alone did not bring it, so nobody may ask for it by that, and no form went there before. */
    @Test fun aFileThatAnswersAReloadIsTheForms() {
        var isFile = false
        TestSite(
            onward = { if (isFile && it == "/sent") 307 to "/file" else null },
            answer = { if (it == "/file") "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename=a.zip\r\nContent-Length: 4\r\nConnection: close\r\n\r\nfile" else null },
        ) { path -> "<title>${path.drop(1)}</title><form method=post action=/sent><input name=word value=heron></form>" }.use { site ->
            site.isStored = false
            onStage {
                AtForm(this, site).run {
                    sends()
                    isFile = true
                    page.reload()
                    until("the file is told") { told.files.isNotEmpty() }
                    staysAt("the page before the file", 2)
                    assertEquals(listOf(at("file") to false), told.files.map { it.address to it.mayAsk })
                    assertEquals("the form alone went there", 1 to "POST", site.count("/file") to site.last("/file").substringBefore(' '))
                    stage.end(page)
                }
            }
        }
    }

    /** Each may send it, and no more than once for each. */
    @Test fun aReloadOfThePageAndOneOfThePersonAtATime() {
        for (isPersonsFirst in listOf(true, false)) atForm {
            if (isPersonsFirst) page.reload()
            page.does("location.reload()")
            if (!isPersonsFirst) page.reload()
            until("it is there again: ${told.now}") { sent >= 2 && !told.now.isLoading }
            still()
            val count = sent
            println("the person first $isPersonsFirst: sent $count times")
            assertTrue("the person first $isPersonsFirst: $count", count in 2..3)
            reloadsByItself()
            staysAt("no yes is left, the person first $isPersonsFirst", count)
        }
    }

    /** Whoever else loads the view again. */
    private fun AtForm.reloadsByItself() = (page.view as WebView).reload()

    @Test fun aReloadThatNobodyAskedForIsNoYes() = atForm {
        reloadsByItself()
        staysAt("before the person's", 1)
        page.reload()
        until("the person's") { sent == 2 }
        isAt("sent")
        reloadsByItself()
        staysAt("after the person's", 2)
    }

    /** A page's own reload is the page's doing. It is one request, and leaves no yes behind. */
    @Test fun aPageThatLoadsItselfAgainSendsItOnce() = atForm {
        page.does("location.reload()")
        until("the page's own") { sent == 2 }
        isAt("sent")
        reloadsByItself()
        staysAt("after it", 2)
    }

    @Test fun backAndForwardNeverSendIt() {
        for (isStored in listOf(true, false)) atForm(isStored) {
            page.load(at("after"))
            isAt("after")
            page.goBack()
            still()
            until("Back has ended") { !told.now.isLoading }
            staysAt("Back, kept $isStored", 1)
            println("Back, kept $isStored: ${told.now}")
            if (isStored) assertEquals("Back brought it", at("sent"), told.now.address)
            page.goBack()
            isAt("before")
            page.goForward()
            still()
            until("Forward has ended") { !told.now.isLoading }
            staysAt("Forward, kept $isStored", 1)
            println("Forward, kept $isStored: ${told.now}")
            if (isStored) assertEquals("Forward brought it", at("sent"), told.now.address)
        }
    }

    /** What the person wants next takes the Reload back. */
    @Test fun aReloadThatIsCalledOffLeavesNoYes() {
        for ((what, next) in listOf<Pair<String, AtForm.() -> Unit>>("Stop" to { page.stop() }, "another page" to { page.load(at("after")) }, "Back" to { page.goBack() })) atForm {
            page.reload()
            next()
            until("$what: it has ended: ${told.now}") { !told.now.isLoading }
            still()
            assertEquals("$what: the engine had not asked yet", 1, sent)
            if (what != "Stop") {
                if (what == "Back") page.goForward() else page.goBack()
                still()
                until("$what: at the form again") { !told.now.isLoading }
            }
            assertEquals("$what: at the form: ${told.now}", at("sent"), told.now.address)
            reloadsByItself()
            staysAt("$what, then a reload that nobody asked for", 1)
        }
    }

    @Test fun aFormIsNotSentAgainAfterACrash() = atForm {
        page.reload()
        until("it is sent") { sent == 2 }
        isAt("sent")
        checkNotNull(WebViewCompat.getWebViewRenderProcess(page.view as WebView)).terminate()
        until("its process is gone") { told.deaths == 1 }
        staysAt("after it", 2)
    }

    /** The server has it and is slow with its answer: Stop ends the load at once, and nobody sends it a second time. */
    @Test fun stopWhileItIsSentSendsNothingMore() = site(answersLate = "/sent").use { site ->
        onStage {
            AtForm(this, site).run {
                page.load(at("before"))
                isAt("before")
                page.does("document.forms[0].submit()")
                until("it is on its way") { told.now.isLoading && site.last("/sent").startsWith("POST") }
                page.stop()
                assertFalse("at once: ${told.now}", told.now.isLoading)
                assertEquals("the page that is there", at("before"), told.now.address)
                until("the server has answered") { sent == 1 }
                staysAt("after the answer", 1)
                assertEquals("still there", at("before"), told.now.address)
                stage.end(page)
            }
        }
    }

    /** Early or late, before the load has begun, on its way through a redirect, or as its page comes: it ends at once, and what is there then stays, with what the person wrote. */
    @Test fun stopEndsALoadAtEveryMoment() = TestSite(answersLate = "/after", lateness = 60, onward = { if (it == "/on") 302 to "/after" else null }) { path -> "<title>${path.drop(1)}</title><input value=''>${"<p>A line.".repeat(2_000)}" }.use { site ->
        // The engine asks each time.
        site.isStored = false
        onStage {
            var stayed = 0
            var came = 0
            for (path in listOf("after", "on")) for (wait in listOf(0, 10, 20, 40, 60, 70, 80, 100, 130, 180)) AtForm(this, site).run {
                val what = "/$path, Stop after $wait ms"
                page.load(at("before"))
                isAt("before", what)
                page.does("document.querySelector('input').value = 'heron'")
                val said = Collections.synchronizedList(ArrayList<String>())
                val from = SystemClock.uptimeMillis()
                fun says(word: String) { said += "${SystemClock.uptimeMillis() - from} $word" }
                val hears = object : NavigationListener {
                    override fun onNavigationStarted(navigation: Navigation) = says("start ${navigation.url}")
                    override fun onNavigationRedirected(navigation: Navigation) = says("led to ${navigation.url}")
                    override fun onNavigationCompleted(navigation: Navigation) = says("end ${navigation.url} ${navigation.didCommit()}")
                    override fun onPageLoadEvent(page: Page) = says("whole")
                }
                WebViewCompat.addNavigationListener(page.view as WebView, hears)
                page.load(at(path))
                // The moment is the case.
                if (wait > 0) delay(wait.milliseconds)
                says("Stop, and the engine has ${(page.view as WebView).run { "$url $progress" }}")
                page.stop()
                assertFalse("$what: at once: ${told.now}", told.now.isLoading)
                val there = told.now.address
                still()
                println("$what: $said")
                assertFalse("$what: nothing loads late: ${told.now}, $said", told.now.isLoading)
                // The engine calls off no page that it has in hand: it comes, and is at rest.
                val isLate = there != told.now.address
                if (isLate) {
                    came++
                    assertEquals("$what: $said", at("after"), told.now.address)
                }
                assertEquals("$what: the engine has the same, $said", told.now.address, (page.view as WebView).url)
                if (!isLate && there == at("before")) {
                    stayed++
                    assertEquals("$what: what the person wrote", "\"heron\"", (page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, "document.querySelector('input').value", 5.seconds) as ScriptAnswer.Value).json)
                }
                stage.end(page)
            }
            println("stayed $stayed, came late $came")
            assertTrue("some were stopped before their page came", stayed >= 4)
        }
    }
}
