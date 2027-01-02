package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import com.plainbrowser.engine.web.Found
import com.plainbrowser.engine.web.PageFind
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Find on Page with a real WebView. */
class WebViewFindTests {
    private val far = "<div style='height: 4000px'></div>"
    /** Until then "/slow" has come in part, and loads. */
    private val rest = CountDownLatch(1)
    private val sites: Map<String, () -> String> = mapOf(
        "/long" to { "<!doctype html><meta name=viewport content='width=device-width'><title>long</title><p>Paper$far<p>two papers$far<p id=last>wallPAPER$far" },
        "/other" to { "<!doctype html><title>other</title><p>paper" },
        "/keys" to { "<!doctype html><title>keys</title><input id=i><p>paper$far<p>paper<script>onscroll = () => i.focus()</script>" },
        "/quiet" to { "<!doctype html><title>keys</title><input id=i><p>paper$far<p>paper" },
        "/slow" to { "<!doctype html><title>slow</title><p id=start>start<script src='/rest.js'></script><p>paper$far<p>paper" },
        "/rest.js" to { rest.await(20, TimeUnit.SECONDS); ";" },
        "/frames" to { "<!doctype html><title>frames</title><p>paper<iframe src='http://127.0.0.1:${port()}/other'></iframe>" },
    )
    private var port: () -> Int = { 0 }

    private class Tab(private val stage: Stage) {
        val told = Told()
        val page = stage.page(told)
        val numbers = mutableListOf<Found?>()
        var ends = 0
        lateinit var find: PageFind

        suspend fun load(address: String) {
            page.load(address)
            until("$address, and not ${told.now}") { told.now.address == address && !told.now.isLoading }
        }

        fun open() { find = page.find({ numbers += it }, { ends++ }) }

        suspend fun says(at: Int, of: Int) = answers("$at of $of") { it == Found(at, of) }

        /** From where the page stands: after a tap in it that need not be its first one. */
        suspend fun counts(of: Int) = answers("some of $of") { it?.of == of && it.at in 1..of }

        suspend fun answers(what: String, isIt: (Found?) -> Boolean) = try {
            until(what) { isIt(numbers.lastOrNull()) }
        } catch (never: AssertionError) { throw AssertionError("$what: it said $numbers, and ended $ends times", never) }

        suspend fun does(script: String): String {
            until("the page takes scripts") { page.scripts.mainFrame != null }
            return (page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, script, 5.seconds) as ScriptAnswer.Value).json
        }
    }

    private fun with(act: suspend Stage.(String) -> Unit) = TestSite { path -> sites[path]?.invoke() }.use { site ->
        port = { site.port }
        onStage { act("http://localhost:${site.port}") }
    }

    @Test fun itCountsAndGoesAround() = with { site ->
        Tab(this).run {
            load("$site/long")
            open()
            find.seek("paper")
            says(1, 3)
            find.step(isForward = true)
            says(2, 3)
            until("the page went there") { page.view.scrollY > 0 }
            find.step(isForward = true)
            says(3, 3)
            find.step(isForward = true)
            says(1, 3)
            find.step(isForward = false)
            says(3, 3)
            find.seek("papyrus")
            says(0, 0)
            find.seek("")
            until("no number, and not $numbers") { numbers.last() == null }
            end(page)
        }
    }

    /** What is found stands in what is seen of the page, also when that is a part of the window. */
    @Test fun theMatchIsInSight() = with { site ->
        Tab(this).run {
            load("$site/long")
            val whole = page.view.height
            page.view.bottom = page.view.top + whole / 3
            open()
            find.seek("wallpaper")
            says(1, 1)
            until("in sight: ${does("JSON.stringify([last.getBoundingClientRect().top, innerHeight])")}") { page.view.scrollY > 0 }
            still()
            val isSeen = does("(() => { const at = last.getBoundingClientRect(); return at.top >= 0 && at.bottom <= innerHeight })()")
            assertEquals("seen, with a view of ${page.view.height} of $whole: ${does("last.getBoundingClientRect().top + ' of ' + innerHeight")}", "true", isSeen)
            end(page)
        }
    }

    @Test fun framesOfOtherSitesCount() = with { site ->
        Tab(this).run {
            load("$site/frames")
            open()
            find.seek("paper")
            says(1, 2)
            end(page)
        }
    }

    @Test fun anotherDocumentEndsItAndAStepInsideDoesNot() = with { site ->
        Tab(this).run {
            load("$site/long")
            page.touch()
            open()
            find.seek("paper")
            counts(3)
            val _ = does("history.pushState({}, '', '/inside')")
            val _ = does("location.hash = 'last'")
            until("inside") { told.now.address == "$site/inside#last" }
            still()
            assertEquals("a step inside", 0, ends)
            find.step(isForward = true)
            until("it goes on, and not $numbers") { numbers.last()?.of == 3 }
            page.load("$site/other")
            until("another document") { ends == 1 }
            assertTrue(find.isOver)
            until("there") { told.now.address == "$site/other" && !told.now.isLoading }
            open()
            find.seek("paper")
            says(1, 1)
            page.reload()
            until("a reload too") { ends == 2 }
            end(page)
            assertEquals("the end of the view tells no second time", 2, ends)
        }
    }

    @Test fun theEndOfTheViewEndsIt() = with { site ->
        Tab(this).run {
            load("$site/other")
            open()
            find.seek("paper")
            end(page)
            assertEquals(1, ends)
        }
    }

    @Test fun theDeathOfThePagesProcessEndsIt() = with { site ->
        Tab(this).run {
            load("$site/long")
            open()
            find.seek("paper")
            says(1, 3)
            (page.view as WebView).webViewRenderProcess!!.terminate()
            until("it has died") { told.deaths > 0 }
            find.step(isForward = true)
            find.seek("wall")
            end(page)
            assertEquals(1, ends)
        }
    }

    /** The search itself takes no keys, whatever the page does as it moves. */
    @Test fun itLeavesTheKeysWhereTheyAre() = with { site ->
        Tab(this).run {
            load("$site/other")
            val root = page.view.rootView
            root.isFocusableInTouchMode = true
            page.view.clearFocus()
            assertFalse("the page has no keys before", page.view.hasFocus())
            open()
            find.seek("paper")
            says(1, 1)
            find.step(isForward = true)
            still()
            assertFalse("nor after", page.view.hasFocus())
            load("$site/keys")
            page.view.clearFocus()
            open()
            find.seek("paper")
            counts(2)
            val first = numbers.last()
            find.step(isForward = true)
            until("the other one") { numbers.last() != first }
            end(page)
        }
    }

    /** The engine keeps a search beyond its document: its answer for an empty page must not count for the full one. */
    @Test fun theSameWordsAreFoundInTheNextDocument() = with { site ->
        Tab(this).run {
            load("$site/other")
            for (way in listOf("another page", "a reload", "before it has loaded", "another page", "a reload", "before it has loaded")) {
                open()
                find.seek("paper")
                answers("an answer, before $way") { it != null && it.of > 0 }
                numbers.clear()
                val before = ends
                if (way == "a reload") page.reload() else page.load(if (told.now.address == "$site/long") "$site/quiet" else "$site/long")
                until("the end of Find, by $way") { ends == before + 1 }
                if (way != "before it has loaded") until("loaded, by $way") { !told.now.isLoading }
                open()
                find.seek("paper")
                answers("the words again, after $way") { it != null && it.at > 0 && it.of == if (told.now.address == "$site/long") 3 else 2 }
                find.close()
            }
            end(page)
        }
    }

    /** The words of the page before, letter by letter: what the engine holds of them from the empty page must not come back with the last one. */
    @Test fun theWordsOfBeforeCountLetterByLetter() = with { site ->
        Tab(this).run {
            load("$site/other")
            for (words in listOf("paper", "pap", "p")) for (isPatient in listOf(true, false)) {
                open()
                find.seek(words)
                answers("an answer for $words") { it != null && it.of > 0 }
                val before = ends
                page.load(if (told.now.address == "$site/long") "$site/quiet" else "$site/long")
                until("the end of Find") { ends == before + 1 && !told.now.isLoading }
                val all = if (told.now.address == "$site/long") 3 else 2
                numbers.clear()
                open()
                for (end in 1.."paper".length) {
                    find.seek("paper".take(end))
                    if (isPatient) answers("${"paper".take(end)} after $words") { it != null && it.of >= all }
                }
                still()
                assertEquals("after $words, patient: $isPatient: $numbers", all, numbers.last()?.of)
                assertFalse("never nothing, after $words, patient: $isPatient: $numbers", Found(0, 0) in numbers)
                find.close()
            }
            end(page)
        }
    }

    /** Find is open, and the page has more words than at the answer before. */
    @Test fun whatComesLaterIsFound() = with { site ->
        Tab(this).run {
            page.load("$site/slow")
            until("its first part") { told.now.address == "$site/slow" && page.scripts.mainFrame != null }
            open()
            find.seek("pap")
            answers("nothing yet") { it == Found(0, 0) }
            assertTrue("it still loads", told.now.isLoading)
            rest.countDown()
            until("loaded") { !told.now.isLoading }
            find.seek("pape")
            answers("the rest of the page") { it?.of == 2 }
            find.seek("pulp")
            answers("no pulp") { it == Found(0, 0) }
            val _ = does("document.body.append('pulpit')")
            find.seek("pulpi")
            answers("what a script added") { it?.of == 1 }
            find.seek("tree")
            answers("no tree") { it == Found(0, 0) }
            val _ = does("document.body.innerHTML = '<p>trees'")
            find.seek("trees")
            answers("what a script put in its place") { it?.of == 1 }
            find.seek("leaf")
            answers("no leaf") { it == Found(0, 0) }
            val _ = does("document.open(); document.write('<p>leaflet'); document.close()")
            if (find.isOver) open()
            find.seek("leafl")
            answers("a document written anew") { it?.of == 1 }
            end(page)
        }
    }

    /** With Find closed by the new document nobody could take its marks away. */
    @Test fun theMarksDoNotComeToTheNextDocument() = with { site ->
        Tab(this).run {
            load("$site/other")
            open()
            find.seek("paper")
            says(1, 1)
            page.load("$site/long")
            until("the end of Find") { ends == 1 }
            val late = mutableListOf<String>()
            (page.view as WebView).setFindListener { at, of, _ -> late += "$at of $of" }
            until("loaded") { !told.now.isLoading }
            still()
            assertEquals("the engine seeks no more", emptyList<String>(), late.filterNot { it == "0 of 0" })
            end(page)
        }
    }
}
