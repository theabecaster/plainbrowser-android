package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.popupLimit
import com.plainbrowser.core.browsercore.popupWindow
import com.plainbrowser.core.browsercore.tapWindow
import com.plainbrowser.core.http.ReferrerPolicy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Windows that a tap in a page opens. */
class PageWindowsTests {
    private val engine = FakeEngine()
    private val clock = TestTimeSource()
    private val shell = FakeShell()
    private val time = FakeTime()
    private val pool = EnginePool(engine, time, shell, FakeProfiles().gate, mostPages = 2, clock = clock)
    private val parent = FakeWindow("A", engine.said)
    private val window = pool.window(parent)
    private val opener = pool.makeTab(address = "https://a.com/")

    init {
        pool.prepare()
        engine.isThere()
        window.isSeen = true
        window.show(listOf(opener))
        page.comes()
    }

    @AfterEach fun end() = pool.end()

    @Test fun aFileThatAPageLedToGoesWithWhatItsPageHas() {
        page.events.brings(PageFile("https://b.com/a.zip", mayAsk = false, page = "https://a.com/"))
        assertEquals(listOf("brings https://b.com/a.zip for https://a.com/ by Profile false"), shell.heard())
    }

    @Test fun aWindowForAFileAloneClosesWhenThatIsThere() {
        val _ = page.events.opensWindow()
        val child = shell.windows.single().first
        val its = engine.pages.last()
        its.events.brings(PageFile("https://b.com/a.zip"))
        time.pass(1.milliseconds)
        time.frameEnds()
        assertEquals(emptyList<EngineTab>(), shell.closing, "a second try needs it")
        pool.fileCame(child.id)
        time.frameEnds()
        assertEquals(listOf(child), shell.closing)
        // The view of a window says where it is before anything is there.
        engine.pages.last().events.changed(PageState("about:blank", isEmpty = true))
        pool.fileCame(child.id)
        time.frameEnds()
        assertEquals(listOf(child, child), shell.closing)
        // One that has shown a page stays.
        pool.fileCame(opener.id)
        time.frameEnds()
        assertEquals(2, shell.closing.size)
    }

    /** As on the iPhone: a file that a page leads to begins, whoever looks at the page. */
    @Test fun aPageThatNobodySeesHasItsFilesToo() {
        window.show(listOf(pool.makeTab(address = "https://c.com/")))
        page.events.brings(PageFile("https://b.com/1"))
        window.isSeen = false
        page.events.brings(PageFile("https://b.com/2"))
        assertEquals(listOf("1", "2"), shell.wishes.map { it.address.substringAfterLast('/') })
    }

    /** What the second request says is what the engine's first one said, and no more. */
    @Test fun aFileIsAskedForAsTheEngineAsked() {
        fun wish(file: PageFile): DownloadWish { page.events.brings(file); return shell.wishes.last() }
        val seen = wish(PageFile("https://b.com/1", "a/b", page = "https://a.com/x", userAgent = "Tab/1", languages = "es", referrer = "", isForeign = true, isInFrame = true, cookies = { to, asker -> "$to $asker" }))
        assertTrue(seen.wasSeen)
        assertEquals("a/b", seen.seenType)
        seen.source.run { assertEquals(listOf("https://a.com/x", "Tab/1", "es", "", true, ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN, "c AnotherSite", true, true), listOf(page, userAgent, languages, referrer, isForeign, policy, cookies.of("c", Asker.AnotherSite), isInFrame, setsCookies)) }
        val unseen = wish(PageFile("https://b.com/2", page = "https://a.com/x"))
        assertTrue(unseen.wasSeen, "its server named no type")
        unseen.source.run { assertEquals(listOf("", false, false), listOf(referrer, isForeign, isInFrame), "what its page allows another site nobody knows") }
        for (own in listOf("https://a.com/2", "https://files.a.com/2")) wish(PageFile(own, page = "https://a.com/x")).source.run { assertEquals(listOf(null, ReferrerPolicy.STRICT_ORIGIN), listOf(referrer, policy), own) }
        assertEquals("", wish(PageFile("http://a.com/2", page = "https://a.com/x")).source.referrer)
        assertEquals("", wish(PageFile("https://a.com/2", page = "about:blank")).source.referrer)
    }

    /** Its address answers with a file by now. The person has opened Plain, and not a file. */
    @Test fun aTabThatComesBackSavesNothing() {
        val old = pool.makeTab(address = "https://b.com/a.zip")
        window.show(listOf(old))
        engine.pages.last().events.brings(PageFile("https://b.com/a.zip"))
        assertEquals(emptyList<String>(), shell.heard())
        old.load("https://b.com/a.zip")
        engine.pages.last().events.brings(PageFile("https://b.com/a.zip"))
        assertEquals(1, shell.heard().size)
    }

    private val page get() = engine.pages.first()

    @Test fun aWindowIsATabBesideItsOpener() {
        shell.whenOpened = { window.show(listOf(it)) }
        val view = page.events.opensWindow()
        val (child, from) = shell.windows.single()
        assertSame(engine.pages[1], view)
        assertSame(opener, from)
        assertEquals(opener.id, child.opener)
        assertEquals(PageState(isLoading = true), child.state.value, "on its way, and nobody knows where to")
        assertEquals(Tier.Live, child.tier.value)
        assertNull(engine.pages[1].address, "the engine loads it, not Plain")
        assertEquals(setOf(0), parent.covered, "nothing white before its page")
        engine.pages[1].events.changed(PageState(isLoading = true))
        assertTrue(child.state.value.isLoading)
        engine.pages[1].events.changed(PageState("https://b.com/", "B"))
        assertEquals("https://b.com/", child.state.value.address)
    }

    /** Its first document is a page with an address, and white: also in a private tab. */
    @Test fun anEmptyWindowLiesUnderPaperUntilSomebodyWritesIntoIt() {
        for (next in listOf(PageState("about:blank"), PageState("https://b.com/"))) {
            page.events.opensWindow()
            val child = shell.windows.last().first
            val view = engine.pages.last()
            window.show(listOf(child))
            val empty = PageState("about:blank", isEmpty = true)
            view.events.changed(empty)
            time.pass(30.seconds)
            assertEquals(0, parent.cover(child))
            assertEquals(0, view.words.size, "nobody asks whether nothing is drawn")
            window.show(listOf(opener))
            window.show(listOf(child))
            time.pass(30.seconds)
            assertEquals(0, parent.cover(child), "nor when it comes back")
            val elsewhere = FakeWindow("B", engine.said)
            val other = pool.window(elsewhere)
            other.isSeen = true
            other.show(listOf(child))
            time.pass(30.seconds)
            assertEquals(0, elsewhere.cover(child), "nor in another window")
            window.show(listOf(child))
            other.leave(isForGood = true)
            view.events.changed(empty.copy(address = "https://b.com/", isLoading = true, isOnItsWay = true))
            assertEquals(0, parent.cover(child), "a page is on its way")
            view.events.changed(next)
            view.words.toList().forEach { it() }
            assertNull(parent.cover(child), "${next.address}")
            pool.close(child)
            window.show(listOf(opener))
        }
    }

    /** The opener writes into an empty window, and into no other. */
    @Test fun aWindowSpeaksForItsOpenerOnlyWhileItIsEmpty() {
        page.events.opensWindow()
        val child = shell.windows.last().first
        val view = engine.pages.last()
        assertEquals("https://a.com", child.speaker(null))
        view.events.changed(PageState("about:blank"))
        assertEquals("https://a.com", child.speaker(null))
        view.events.opensWindow()
        assertEquals("https://a.com", shell.windows.last().first.speaker(null), "and so does one that it opens")
        view.events.changed(PageState("https://b.com/", isLoading = true, isOnItsWay = true))
        assertEquals("https://a.com", child.speaker(null), "the empty page is there until the other comes")
        assertEquals("https://c.com", child.speaker("https://c.com"), "a frame has its own name")
        view.events.changed(PageState("https://b.com/", failure = PageFailure("https://b.com/", LoadFailure.TimedOut, false, 1)))
        assertEquals("https://a.com", child.speaker(null), "nor does one that never came")
        view.events.changed(PageState("https://b.com/"))
        assertEquals("https://b.com", child.speaker(null))
        view.events.changed(PageState("https://c.com/", isLoading = true, isOnItsWay = true))
        assertEquals("https://b.com", child.speaker(null))
        view.events.changed(PageState("blob:https://b.com/6a1f"))
        assertEquals("https://b.com", child.speaker(null))
        for (none in listOf("about:blank", "data:text/html,x")) {
            view.events.changed(PageState(none))
            assertNull(child.speaker(null), none)
        }
    }

    /** Nothing could bring it back. */
    @Test fun aWindowWithoutAnAddressIsNotGivenBack() {
        page.events.opensWindow()
        val child = shell.windows.single().first
        pool.giveBackMemory()
        val others = List(2) { pool.makeTab(address = "https://$it.com/") }
        others.forEach { window.show(listOf(it)) }
        assertEquals(Tier.Hidden, child.tier.value)
        engine.pages[1].events.changed(PageState("https://b.com/"))
        pool.giveBackMemory()
        assertEquals(Tier.Discarded, child.tier.value)
    }

    @Test fun oneThatLoadsNothingIsAnEmptyTab() {
        page.events.opensWindow()
        engine.pages[1].events.changed(PageState())
        assertEquals(PageState(), shell.windows.single().first.state.value)
    }

    @Test fun noMoreThanAFewAtOnce() {
        repeat(FixedChoices.popupLimit) { assertNotNull(page.events.opensWindow()) }
        assertNull(page.events.opensWindow())
        assertEquals(FixedChoices.popupLimit, shell.windows.size)
        clock += FixedChoices.popupWindow
        assertNotNull(page.events.opensWindow())
    }

    @Test fun aViewThatComesBackBeginsNoNewCount() {
        repeat(FixedChoices.popupLimit) { page.events.opensWindow() }
        shell.windows.toList().forEach { (child) -> pool.close(child) }
        window.show(listOf(null))
        pool.giveBackMemory()
        assertTrue(page.isClosed)
        window.show(listOf(opener))
        assertNull(engine.pages.last().events.opensWindow())
    }

    /** The engine still stands on both views, and one that goes then takes the app with it. */
    @Test fun neitherViewGoesBeforeTheWindowIsInItsView() {
        val others = List(2) { pool.makeTab(address = "https://$it.com/") }
        shell.whenOpened = {
            others.forEach { other -> window.show(listOf(other)) }
            pool.giveBackMemory()
            window.show(listOf(it))
        }
        page.events.opensWindow()
        pool.giveBackMemory()
        assertFalse(page.isClosed)
        val child = shell.windows.single().first
        assertEquals(Tier.Live, child.tier.value)
        engine.pages[1].events.changed(PageState(isLoading = true))
        pool.giveBackMemory()
        assertTrue(page.isClosed, "from then on it is a page like others")
        assertEquals("https://a.com/", opener.state.value.address)
    }

    @Test fun aWindowThatIsClosedAtOnceLetsItsOpenerGo() {
        shell.whenOpened = pool::close
        assertNull(page.events.opensWindow())
        window.show(listOf(null))
        pool.giveBackMemory()
        assertTrue(page.isClosed)
    }

    /** The empty page of a window has an address, and is no page to go back to. What somebody wrote into it is one. */
    @Test fun aWindowWhosePageIsStoppedHasNothingBefore() {
        val stopped = PageState("https://b.com/", canGoBack = true, failure = PageFailure("https://b.com/", LoadFailure.BlockedByPlain, isOverPage = true, number = 1))
        val empty = PageState("about:blank", isEmpty = true)
        for ((before, goesBack) in listOf(listOf<PageState>() to false, listOf(empty) to false, listOf(empty, empty.copy(isEmpty = false)) to true, listOf(empty, PageState("https://c.com/")) to true)) {
            page.events.tapped()
            page.events.opensWindow()
            val child = shell.windows.last().first
            window.show(listOf(child))
            (before + stopped).forEach(engine.pages.last().events::changed)
            assertEquals(goesBack, child.state.value.canGoBack, "$before")
            pool.close(child)
            window.show(listOf(opener))
            clock += FixedChoices.popupWindow
        }
    }

    // --- A link in a new window that leads out of Plain ---

    private fun taps(link: String, after: Duration = Duration.ZERO, hasGesture: Boolean = true): EngineTab {
        shell.whenOpened = { window.show(listOf(it)) }
        page.events.tapped()
        page.events.opensWindow()
        engine.pages[1].events.changed(PageState(isLoading = true))
        clock += after
        engine.pages[1].events.leavesPlain(link, hasGesture, isMainFrame = true)
        return shell.windows.single().first
    }

    @Test fun theTapGoesAlongOnceAndNoEmptyTabStays() {
        val child = taps("mailto:a@b.c")
        assertEquals(listOf("opens mailto:a@b.c"), shell.heard())
        engine.pages[1].events.changed(PageState("about:blank", isEmpty = true))
        assertEquals(emptyList<EngineTab>(), shell.closing, "the engine still stands on the view")
        time.frameEnds()
        assertEquals(listOf(child), shell.closing)
        engine.pages[1].events.leavesPlain("mailto:a@b.c", hasGesture = true, isMainFrame = true)
        assertEquals(listOf("asks AsksForAnotherApp"), shell.heard(), "one tap opens one thing")
        window.show(listOf(opener))
        page.events.leavesPlain("mailto:a@b.c", hasGesture = true, isMainFrame = true)
        assertEquals(listOf("takes AsksForAnotherApp away", "asks AsksForAnotherApp"), shell.heard(), "and its own page has spent it")
    }

    @Test fun aTapKeepsItsFirstTime() {
        taps("mailto:a@b.c", after = FixedChoices.tapWindow + 1.milliseconds)
        assertEquals(listOf("asks AsksForAnotherApp"), shell.heard())
        time.frameEnds()
        assertEquals(emptyList<EngineTab>(), shell.closing, "the question stands over it")
        shell.answers(false)
        time.frameEnds()
        assertEquals(1, shell.closing.size)
    }

    @Test fun thePageOfAnIntentStays() {
        val child = taps("intent://x#Intent;scheme=a;S.browser_fallback_url=https%3A%2F%2Fb.com%2Fx;end")
        shell.answers(false)
        time.frameEnds()
        assertEquals(emptyList<EngineTab>(), shell.closing)
        assertEquals("https://b.com/x", child.state.value.address)
    }

    /** What a page wrote into its window stays, and so does a page. */
    @Test fun aWindowWithAPageStays() {
        shell.whenOpened = { window.show(listOf(it)) }
        page.events.opensWindow()
        engine.pages[1].events.changed(PageState("about:blank"))
        engine.pages[1].events.tapped()
        engine.pages[1].events.leavesPlain("mailto:a@b.c", hasGesture = true, isMainFrame = true)
        time.frameEnds()
        assertEquals(listOf("opens mailto:a@b.c"), shell.heard())
        assertEquals(emptyList<EngineTab>(), shell.closing)
    }

    @Test fun withoutAPlaceThereIsNoWindow() {
        shell.takesWindows = false
        assertNull(page.events.opensWindow())
        assertTrue(engine.pages[1].isClosed)
        assertEquals(1, pool.pageCount)
    }

    @Test fun onlyAWindowOfAPageClosesItself() {
        page.events.closesWindow()
        assertEquals(emptyList<EngineTab>(), shell.closing)
        page.events.opensWindow()
        engine.pages[1].events.closesWindow()
        assertEquals(listOf(shell.windows.single().first), shell.closing)
    }

    @Test fun aPageThatIsOverOpensNothing() {
        pool.close(opener)
        assertNull(page.events.opensWindow())
    }
}
