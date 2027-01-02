package com.plainbrowser.engine.webwebview

import android.content.ContextWrapper
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.Closed
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.tell
import java.net.ServerSocket
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** What only a real WebView can show of [WebViewPage] and [WebViewFactory]. The pool's own rules have their tests on the JVM (`EnginePoolTests`). */
class WebViewPageTests {
    @Test fun aPageTellsItsAddressAndItsEndAndGoesBack() = onStage {
        val told = Told()
        val page = page(told)
        val (first, second) = listOf("child.html?1", "child.html?2").map { "${server.origin}/$it" }
        page.load(first)
        assertEquals("its address at once", first to true, told.now.address to told.now.isLoading)
        until("the first page is read") { !told.now.isLoading }
        assertFalse("nothing before the first page", told.now.canGoBack)
        page.load(second)
        until("the second page is read") { told.now.address == second && !told.now.isLoading }
        assertTrue(told.now.canGoBack)
        page.goBack()
        until("the first page is back") { told.now.address == first && !told.now.isLoading }
        assertTrue(told.now.canGoForward)
        page.load("${server.origin}/nothing")
        until("a load with nothing leaves the page") { told.now.address == first && !told.now.isLoading }
        end(page)
    }

    /** What a Back gesture is bound to: the entry it began on. */
    @Test fun everyArrivalAtAnEntryIsCounted() = onStage {
        val told = Told()
        val page = page(told)
        suspend fun act(script: String) = page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, "$script; 0", 5.seconds)
        suspend fun counts(what: String, act: suspend () -> Unit) {
            val before = told.now.arrival
            act()
            until("$what counts") { told.now.arrival > before && !told.now.isLoading }
            assertEquals(what, before + 1, told.now.arrival)
        }
        val (first, second) = listOf("child.html?1", "child.html?2").map { "${server.origin}/$it" }
        assertEquals("before anything", 0, told.now.arrival)
        counts("a load") { page.load(first) }
        counts("pushState with the same address") { act("history.pushState(1, '')") }
        counts("a move behind the #") { act("location.hash = 'there'") }
        // The next word of the page is behind the rewriting: had that counted, the number would be two more.
        counts("a rewritten entry does not, a new one behind it") { act("history.replaceState(2, '', '?rewritten'); history.pushState(3, '')") }
        counts("a reload") { page.reload() }
        counts("another page") { page.load(second) }
        counts("Back") { page.goBack() }
        counts("Forward") { page.goForward() }
        val before = told.now.arrival
        page.load("${server.origin}/nothing")
        until("a load with nothing is over") { told.now.address == second && !told.now.isLoading }
        assertEquals("a load with nothing", before, told.now.arrival)
        end(page)
    }

    /** Its state is that of the page that was left, not of one that was loaded again, and it does not count as one that loads. */
    @Test fun backShowsThePageAsItWas() = onStage {
        assumeTrue("this WebView keeps no page", WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE))
        val told = Told()
        val page = page(told)
        suspend fun mark(script: String) = (page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, script, 5.seconds) as? ScriptAnswer.Value)?.json
        val (first, second) = listOf("child.html?1", "child.html?2").map { "${server.origin}/$it" }
        page.load(first)
        until("the first page is read") { told.now.address == first && !told.now.isLoading }
        mark("globalThis.mark = 'kept'; 0")
        page.load(second)
        until("the second page is read") { told.now.address == second && !told.now.isLoading }
        page.goBack()
        until("the first page is back, and read") { told.now.address == first && !told.now.isLoading }
        until("its script answers") { page.scripts.mainFrame != null }
        assertEquals("\"kept\"", mark("globalThis.mark"))
        end(page)
    }

    /**
     * A page that the engine did not keep is loaded anew. What somebody had typed is there again all the same: in the page, and in a frame of another origin that
     * stands in it. How it is in a frame that a script made goes into the log.
     */
    @Test fun backGivesTypedTextAgainWithoutTheCache() = onStage {
        TestSite { path ->
            val (name, port) = path.removePrefix("/").split('?') + ""
            val frame = "http://127.0.0.1:$port/frame"
            "<!doctype html><title>$name</title><form><input id=name></form>" + when (name) {
                "written" -> "<iframe src='$frame'></iframe>"
                "scripted" -> "<script>document.body.append(Object.assign(document.createElement('iframe'), { src: '$frame' }))</script>"
                else -> ""
            }
        }.use { site ->
            for (kind in listOf("written", "scripted")) {
                val told = Told()
                val page = page(told)
                WebSettingsCompat.setBackForwardCacheEnabled((page.view as WebView).settings, false)
                suspend fun ask(document: FrameDocument, script: String) = (page.scripts.evaluate(document, ScriptWorld.PAGE, script, 5.seconds) as? ScriptAnswer.Value)?.json
                suspend fun both(): List<FrameDocument> {
                    until("the page and its frame are there") { !told.now.isLoading && told.now.title == kind && page.scripts.documents.size == 2 }
                    withTimeout(5.seconds) { while (page.scripts.documents.count { ask(it, "document.readyState") == "\"complete\"" } != 2) yield() }
                    return page.scripts.documents.sortedBy { !it.isMainFrame }
                }
                page.load("http://localhost:${site.port}/$kind?${site.port}")
                // By the browser's own typing: only that counts as a person's.
                for (document in both()) ask(document, "document.getElementById('name').focus(); document.execCommand('insertText', false, 'zoe'); globalThis.mark = 'kept'; 0")
                assertEquals("typed", listOf("\"zoe\"", "\"zoe\""), both().map { ask(it, "document.getElementById('name').value") })
                page.load("http://localhost:${site.port}/next")
                until("the next page is read") { told.now.title == "next" && !told.now.isLoading }
                page.goBack()
                val again = both()
                assertEquals("the page was kept, so this proves nothing", listOf("null", "null"), again.map { ask(it, "globalThis.mark") })
                val texts = again.map { ask(it, "document.getElementById('name').value") }
                InstrumentationRegistry.getInstrumentation().tell("$kind: after Back without the cache the page and its frame hold $texts")
                assertEquals("$kind: the page's own field", "\"zoe\"", texts[0])
                if (kind == "written") assertEquals("the frame's field", "\"zoe\"", texts[1])
                end(page)
            }
        }
    }

    /** The test process would die of a `false`. Two views share one process, and each hears of its end. */
    @Test fun theEndOfAProcessIsToldOnceToEachOfItsPagesAndTheAppLives() = onStage {
        val told = listOf(Told(), Told())
        val pages = told.map { page(it) }
        pages.forEach { it.load("${server.origin}/child.html?1") }
        until("both are read") { told.all { it.now.address != null && !it.now.isLoading } }
        (pages[0].view as WebView).webViewRenderProcess!!.terminate()
        until("both have heard") { told.all { it.deaths > 0 } }
        assertEquals(listOf(1, 1), told.map { it.deaths })
        pages.forEach { end(it) }
        val next = Told()
        val page = page(next)
        page.load("${server.origin}/child.html?2")
        until("a new view loads") { next.now.address != null && !next.now.isLoading }
        end(page)
    }

    @Test fun aPageOutOfItsWindowHoldsNoneOfIt() = onStage {
        val page = page(Told())
        ground.remove(page)
        page.hostIn(null)
        var context = page.view.context
        while (context is ContextWrapper) {
            assertNotSame(ground.windowContext, context)
            context = context.baseContext
        }
        page.stand(PageLook.Invisible)
        end(page)
    }

    /** Time enough for a fault to say whether the page only came late. */
    @Test fun aClosedPageSaysNothingAndIsLetGoOf() = onStage(limit = 150.seconds) {
        val told = Told()
        val closed = closed(told)
        val said = told.states.size
        assertEquals(null, closed.fault(6.seconds, InstrumentationRegistry.getInstrumentation().targetContext.filesDir))
        assertEquals(said, told.states.size)
    }

    /** In a function of its own: a local of the test would hold what it looks for. */
    private suspend fun Stage.closed(told: Told): Closed {
        val page = page(told)
        page.load("${server.origin}/child.html?1")
        until("it is read") { told.now.address != null && !told.now.isLoading }
        return Closed("a page", mapOf("its view" to page.view, "its scripts" to page.scripts, "the page" to page)).also {
            end(page)
            // A navigation of the engine leads to its view, and the recorder keeps each one. A tab drops its own as its view goes (`TabFile.viewIsGone`).
            told.ends.clear()
        }
    }

    @Test fun aLoadThatStaysInThePageEnds() = onStage {
        val told = Told()
        val page = page(told)
        val address = "${server.origin}/child.html?1"
        page.load(address)
        until("the page is read") { told.now.address == address && !told.now.isLoading }
        for (part in listOf("#one", "#two")) {
            page.load(address + part)
            until("$part is there") { told.now.address == address + part && !told.now.isLoading && !told.now.isOnItsWay }
        }
        end(page)
    }

    @Test fun aNewViewWhoseLoadComesToNothingHasNoAddress() = onStage {
        val told = Told()
        val page = page(told)
        page.load("${server.origin}/nothing")
        assertTrue(told.now.isOnItsWay)
        until("it is over") { told.now == PageState() }
        assertEquals(1, server.nothings)
        page.load("${server.origin}/child.html?1")
        page.stop()
        until("a stop leaves nothing either") { told.now == PageState() }
        end(page)
    }

    /** The engine's own page then stands there, under the address that was asked for. */
    @Test fun anAddressThatNobodyAnswersKeepsItsPlace() = onStage {
        val address = ServerSocket(0).use { "http://127.0.0.1:${it.localPort}/" }
        val told = Told()
        val page = page(told)
        page.load(address)
        until("it is over") { !told.now.isLoading }
        assertEquals(address to false, told.now.address to told.now.isOnItsWay)
        end(page)
    }

    @Test fun theTitleOfThePageBeforeIsNotThatOfTheNext() = onStage {
        val told = Told()
        val page = page(told)
        page.load("data:text/html,<title>Heron</title>")
        until("the page has its title") { told.now.title == "Heron" && !told.now.isLoading }
        page.load("${server.origin}/child.html?1")
        assertEquals("" to true, told.now.title to told.now.isOnItsWay)
        page.stop()
        until("the page that stays has its own") { told.now.title == "Heron" }
        end(page)
    }

    /** The reader's: no script of a tab, its own world, and the end only when it is out of its window. */
    @Test fun aViewThatIsNoTabsHasItsOwnWorldAlone() = onStage {
        var deaths = 0
        val reader = factory.auxiliary(ScriptView.READER, factory.testProfile(), isPrivate = false) { deaths++ }
        val parent = ground.windowContext.let { (it as ContractActivity).ground }
        reader.hostIn(ground)
        parent.addView(reader.view)
        (reader.view as WebView).loadUrl("data:text/html,<title>Heron</title><p>x")
        until("its page is there") { reader.scripts.mainFrame != null && (reader.view as WebView).title == "Heron" }
        val page = reader.scripts.mainFrame!!
        assertEquals(ScriptAnswer.Value("\"Heron\""), reader.scripts.evaluate(page, ScriptWorld.TRANSLATE, "document.title", 5.seconds))
        assertEquals(ScriptAnswer.Why.NO_WORLD, (reader.scripts.evaluate(page, ScriptWorld.ENGINE, "1", 5.seconds) as ScriptAnswer.Failed).why)
        var ends = 0
        reader.close { ends++ }
        still()
        assertTrue("it stands until the pane takes it out", reader.view.isAttachedToWindow)
        assertEquals("and nobody is told that it is gone", 0, ends)
        parent.removeView(reader.view)
        reader.close()
        still()
        assertEquals(1, ends)
        assertEquals(0, deaths)
    }

    @Test fun timersStopAndGoWithoutAView() = onStage {
        factory.pauseTimers(true)
        factory.pauseTimers(false)
        val first = page(Told())
        factory.pauseTimers(true)
        end(first)
        factory.pauseTimers(false)
        val told = Told()
        val page = page(told)
        page.load("data:text/html,<title>0</title><script>let n = 0; setInterval(() => document.title = ++n, 50)</script>")
        // Without its timers it is read all the same.
        until("a page of the next view counts") { (told.now.title.toIntOrNull() ?: 0) > 5 }
        end(page)
    }
}
