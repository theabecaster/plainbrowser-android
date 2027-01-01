package com.plainbrowser.engine.webwebview

import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.PageDecisions
import com.plainbrowser.engine.web.PageFailure
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page rules in a real WebView (docs/plan/02, 2.4), with a rule of the test's own: a page whose path begins with /listed is stopped. */
class WebViewDecisionsTests {
    private val asked = CopyOnWriteArrayList<String>()

    /** A rule thinks about /slow and /listedslow until this is open. */
    private val thought = CountDownLatch(1)
    @Volatile private var thinksLonger = false

    /** All views have one thread to ask on: a test that failed must not hold up the next one. */
    @After fun thoughtIsOver() = thought.countDown()
    private val rules = object : PageRules {
        override val hasAny = true
        override fun stops(address: String): Boolean {
            asked += address
            if (address.substringAfter("//").substringAfter('/') in setOf("slow", "listedslow")) thought.await(20, TimeUnit.SECONDS)
            // Longer than a frame of the screen: a cover that comes meanwhile is seen.
            if (thinksLonger) CountDownLatch(1).await(50, TimeUnit.MILLISECONDS)
            return address.substringAfter("//").substringAfter('/').startsWith("listed")
        }
    }

    private fun site() = TestSite(onward = { path -> Regex("/(\\d+)/(.*)").matchEntire(path)?.let { it.groupValues[1].toInt() to "/${it.groupValues[2]}" } }) { path ->
        when {
            path.startsWith("/form") -> "<title>form</title><meta name=viewport content='width=device-width'><form id=form method=post action='/${path.substringAfter('?')}'><input type=hidden name=a value=1><button style='position:fixed;inset:0;width:100%'>Send</button></form>"
            path.startsWith("/ran") -> ""
            else -> "<title>${path.drop(1)}</title><script>new Image().src = '/ran' + location.pathname</script><p>A page."
        }
    }

    private suspend fun WebViewPage.ask(script: String) =
        (scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, script, 5.seconds) as? ScriptAnswer.Value)?.json

    private suspend fun WebViewPage.isAt(told: Told, title: String, address: String) {
        load(address)
        until("$title is there") { told.now.run { this.title == title && !isLoading } }
    }

    private val WebViewPage.isCovered get() = (view as WebView).foreground != null

    @Test fun aLoadALinkAndARedirectAreStoppedBeforeTheyGoOut() = onStage(rules = rules) {
        site().use { site ->
            val here = "http://localhost:${site.port}"
            val told = Told()
            val page = page(told)
            page.load("$here/listed")
            until("the load is stopped") { told.refused.size == 1 }
            assertEquals(PageFailure("$here/listed", LoadFailure.BlockedByPlain, isOverPage = true, number = 1), told.now.failure)
            assertFalse("nothing is there to go back to", page.leaveFailure())
            page.isAt(told, "a", "$here/a")
            page.ask("setTimeout(() => { location.href = '/listed'; }); 0")
            until("the link is stopped") { told.refused.size == 2 }
            page.ask("setTimeout(() => { location.href = '/302/listed'; }); 0")
            until("the redirect is stopped") { told.refused.size == 3 }
            assertEquals(List(3) { "$here/listed" to false }, told.refused)
            still()
            assertEquals("no request went out", 0, site.count("/listed"))
            assertEquals("", told.now.title)
            assertTrue("the page before is still there", page.leaveFailure())
            assertEquals("a", told.now.title)
            assertFalse(told.now.isLoading || page.isCovered)
            end(page)
        }
    }

    /** What the server sends a form on to. With 307 and 308 the form goes along, and WebView shows no such hop. */
    @Test fun aFormThatIsSentOnIsStopped() = onStage(rules = rules) {
        site().use { site ->
            val here = "http://localhost:${site.port}"
            for (status in listOf(302, 303, 307, 308)) {
                val told = Told()
                val page = page(told)
                page.isAt(told, "a", "$here/a")
                page.isAt(told, "form", "$here/form?$status/listed$status")
                page.touch()
                until("$status: the page is stopped") { told.refused.isNotEmpty() }
                still()
                val (address, isThere) = told.refused.single()
                assertEquals("$here/listed$status", address)
                assertEquals("$status: a refused page that is there lies under a cover", isThere, page.isCovered)
                assertTrue("$status: and never said that it may be seen", told.states.none { it.address == address && it.failure == null && !it.isOnItsWay && !it.isCovered })
                InstrumentationRegistry.getInstrumentation().tell("$status: stopped ${if (isThere) "at its commit" else "on the way"}, its request went out ${site.count("/listed$status")}, its script ran ${site.count("/ran/listed$status")}")
                assertEquals("$status", PageFailure(address, LoadFailure.BlockedByPlain, !isThere, number = 1), told.now.failure)
                page.goBack()
                until("$status: Back shows a page") { !told.now.isLoading && !page.isCovered }
                InstrumentationRegistry.getInstrumentation().tell("$status: Back leads to \"${told.now.title}\"")
                assertTrue("$status: Back leads to ${told.now.title}", told.now.title == "form")
                assertEquals("$status: history hears nothing of the stopped page", listOf("a", "form"), told.visits.map { it.substringAfter('[').dropLast(1) })
                end(page)
            }
        }
    }

    /** Asked in the interceptor: its empty answer is a page. */
    @Test fun aFormToAStoppedPageNeverGoesOut() = onStage(rules = rules) {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.isAt(told, "form", "http://localhost:${site.port}/form?listed")
            page.touch()
            until("it is stopped") { told.refused.isNotEmpty() }
            still()
            assertEquals("no request went out", 0, site.count("/listed"))
            assertEquals(listOf(true), told.refused.map { it.second })
            assertTrue("the empty page is covered", page.isCovered)
            page.goBack()
            until("the form is back") { told.now.title == "form" && !told.now.isLoading && !page.isCovered }
            end(page)
        }
    }

    private fun WebViewPage.finger(action: Int) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, view.width / 2f, view.height / 2f, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    /** What nobody sees nobody can mean. */
    @Test fun aCoveredPageTakesNoFinger() = onStage(rules = rules) {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.isAt(told, "form", "http://localhost:${site.port}/form?listed")
            page.finger(MotionEvent.ACTION_DOWN)
            page.ask("setTimeout(() => document.getElementById('form').submit()); 0")
            until("it is stopped") { told.refused.isNotEmpty() && page.isCovered }
            page.finger(MotionEvent.ACTION_UP)
            assertEquals("the finger was down as the cover came", emptyList<String>(), told.moves.filter { it == "tap" })
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) page.finger(action)
            assertEquals(emptyList<String>(), told.moves.filter { it == "tap" })
            page.isAt(told, "a", "http://localhost:${site.port}/a")
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) page.finger(action)
            assertEquals(listOf("tap"), told.moves.filter { it == "tap" })
            end(page)
        }
    }

    /** A form that a page sends by itself. No rule, only what the engine does. */
    @Test fun whereBackLeadsFromAFormThatNobodyTouched() = onStage(rules = rules) {
        site().use { site ->
            val here = "http://localhost:${site.port}"
            for (before in listOf(null, "a")) {
                val told = Told()
                val page = page(told)
                if (before != null) page.isAt(told, before, "$here/$before")
                page.isAt(told, "form", "$here/form?listed")
                page.ask("setTimeout(() => document.getElementById('form').submit()); 0")
                until("it is stopped") { told.refused.isNotEmpty() }
                still()
                val leaves = page.canGo(forward = false)
                if (leaves) page.goBack()
                still()
                InstrumentationRegistry.getInstrumentation().tell("nobody touched the form, before it ${before ?: "nothing"}: leaves $leaves, then \"${told.now.title}\", covered ${page.isCovered}")
                assertEquals("there is a page before the form, or none", before != null, leaves)
                if (before != null) until("$before is there") { told.now.title == before && !told.now.isLoading && !page.isCovered }
                end(page)
            }
        }
    }

    @Test fun anOrdinaryPageIsAskedOnceAndNeverCovered() = onStage(rules = rules) {
        site().use { site ->
            val here = "http://localhost:${site.port}"
            val told = Told()
            val page = page(told)
            var covers = 0
            page.view.viewTreeObserver.addOnPreDrawListener { true.also { if (page.isCovered) covers++ } }
            page.isAt(told, "a", "$here/a")
            page.isAt(told, "b", "$here/302/b")
            assertEquals(listOf("$here/a", "$here/302/b", "$here/b"), asked.toList())
            asked.clear()
            thinksLonger = true
            page.goBack()
            until("a is back and asked about") { told.now.title == "a" && !told.now.isLoading && asked.toList() == listOf("$here/a") }
            page.goForward()
            until("b is back and asked about") { told.now.title == "b" && !told.now.isLoading && asked.toList() == listOf("$here/a", "$here/b") }
            still()
            assertEquals(0, covers)
            assertEquals(0, told.refused.size)
            end(page)
        }
    }

    /** The load that waits is off, and with it its address. */
    @Test fun backWhileARuleStillThinksShowsThePageBefore() = onStage(rules = rules) {
        site().use { site ->
            val here = "http://localhost:${site.port}"
            val told = Told()
            val page = page(told)
            page.isAt(told, "a", "$here/a")
            page.touch()
            page.isAt(told, "b", "$here/b")
            page.load("$here/slow")
            assertEquals("$here/slow" to true, told.now.address to told.now.isLoading)
            page.goBack()
            until("a is back and nothing loads") { told.now.run { title == "a" && address == "$here/a" && !isLoading } }
            thought.countDown()
            still()
            assertEquals("$here/a" to false, told.now.address to told.now.isLoading)
            assertEquals("the load never went out", 0, site.count("/slow"))
            end(page)
        }
    }

    /** The page that a form came to by an unseen hop is refused after the person has asked for another. */
    @Test fun aLateRefusalLeavesTheNewerLoadAlone() = onStage(rules = rules) {
        site().use { site ->
            val here = "http://localhost:${site.port}"
            val told = Told()
            val page = page(told)
            page.isAt(told, "form", "$here/form?307/listedslow")
            page.touch()
            until("the page is there and asked about") { told.now.address == "$here/listedslow" && asked.count { it == "$here/listedslow" } == 1 }
            page.load("$here/a")
            thought.countDown()
            until("a is there") { told.now.run { title == "a" && !isLoading } }
            assertEquals("nothing is told of the page before", emptyList<Pair<String, Boolean>>(), told.refused)
            assertFalse(page.isCovered)
            end(page)
        }
    }

    /** WebView names the part behind the # in the request too, so the address is the same all the way. A move inside the page is a load for us, and over at once. */
    @Test fun aPlaceInAPageIsAskedOnceAndLeavesNoRecord() = onStage(rules = rules) {
        site().use { site ->
            val here = "http://localhost:${site.port}"
            val told = Told()
            val page = page(told)
            var covers = 0
            page.view.viewTreeObserver.addOnPreDrawListener { true.also { if (page.isCovered) covers++ } }
            thinksLonger = true
            page.isAt(told, "a", "$here/a#one")
            assertEquals(listOf("$here/a#one"), asked.toList())
            assertEquals(0, covers)
            page.load("$here/a#two")
            until("it is at the other place") { told.now.run { address == "$here/a#two" && !isLoading } }
            asked.clear()
            // By the page itself: a command of the person begins with an empty record.
            page.ask("setTimeout(() => { location.reload(); }); 0")
            until("the reload is asked about") { asked.isNotEmpty() && !told.now.isLoading }
            end(page)
        }
    }

    /** Two loads in a row: the first page may still come while the second is asked about, or never go out. */
    @Test fun ofTwoLoadsTheSecondIsThereInTheEnd() = onStage(rules = rules) {
        site().use { site ->
            val told = Told()
            val page = page(told)
            repeat(20) { n ->
                page.load("http://localhost:${site.port}/x$n")
                if (n % 2 == 0) until("x$n has gone out") { site.count("/x$n") > 0 }
                page.isAt(told, "y$n", "http://localhost:${site.port}/y$n")
            }
            still()
            assertEquals("y19", told.now.title)
            end(page)
        }
    }

    /** What no rule costs a load: the work of [PageDecisions] on the main thread and on the engine's, with nothing to ask. */
    @Test fun costOfNoRule() = onStage {
        val decisions = PageDecisions(PageRules.None, MainLater(), { it() }, { it() }, object : PageDecisions.Page {
            override fun cover(isOn: Boolean) = Unit
            override fun stopLoading() = Unit
            override fun sendsNothing() = Unit
            override val isLeaving = false
            override fun refused(address: String, isThere: Boolean) = Unit
        })
        val each = List(5) {
            val since = System.nanoTime()
            repeat(1_000) { n ->
                val address = "https://heron.example/story/$n?from=a"
                decisions.load(address) {}
                decisions.request(address)
                decisions.committed(address)
            }
            (System.nanoTime() - since) / 1_000_000.0
        }
        InstrumentationRegistry.getInstrumentation().tell("a load without a rule, microseconds: ${each.joinToString { "%.1f".format(it) }}")
    }
}
