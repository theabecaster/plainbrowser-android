package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.externalAppLimit
import com.plainbrowser.core.browsercore.externalAppWindow
import com.plainbrowser.core.browsercore.popupWindow
import com.plainbrowser.core.browsercore.tapWindow
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A page's links out of Plain, through the pool as the shell has it. */
class PageExitsTests {
    private val engine = FakeEngine()
    private val clock = TestTimeSource()
    private val time = FakeTime()
    private val shell = FakeShell()
    private val pool = EnginePool(engine, time, shell, FakeProfiles().gate, clock = clock)
    private val window = pool.window(FakeWindow("A", engine.said))
    private val tab = pool.makeTab(UUID.randomUUID(), "https://a.com/")

    init {
        pool.prepare()
        engine.isThere()
        window.isSeen = true
        window.show(listOf(tab))
        page.comes()
    }

    @AfterEach fun end() = pool.end()

    private val page get() = engine.pages.single()
    private fun link(address: String, isTap: Boolean = true, hasGesture: Boolean = isTap, isMainFrame: Boolean = true) {
        if (isTap) page.events.tapped()
        page.events.leavesPlain(address, hasGesture, isMainFrame)
    }

    @Test fun aTapOpensMailAndIsSpent() {
        link(MAIL)
        page.events.leavesPlain(MAIL, hasGesture = true, isMainFrame = true)
        assertEquals(listOf("opens $MAIL", "asks AsksForAnotherApp"), shell.heard())
    }

    // --- Links of the web that an app owns ---

    private fun goes(address: String, isTap: Boolean = true, isRedirect: Boolean = false, isSameLoad: Boolean = isRedirect): Boolean {
        if (isTap) page.events.tapped()
        return page.events.appTakes(address, hasGesture = isTap, isRedirect, isSameLoad)
    }

    @Test fun aTappedLinkOpensItsAppAndSpendsTheTap() {
        shell.owned += SONG
        assertTrue(goes(SONG))
        assertFalse(page.events.appTakes(SONG, hasGesture = true, isRedirect = false, isSameLoad = false), "one tap, one app")
        assertEquals(listOf("app $SONG"), shell.heard())
        assertEquals("https://a.com/", tab.state.value.address)
        assertEquals(emptyList<EngineTab>(), shell.closing)
    }

    @Test fun withoutAnAppThePageLoads() {
        assertFalse(goes(SONG))
        assertEquals(listOf("no app $SONG"), shell.heard())
    }

    @Test fun whatNobodyTappedOpensNoApp() {
        shell.owned += SONG
        assertFalse(goes(SONG, isTap = false))
        assertFalse(page.events.appTakes(SONG, hasGesture = true, isRedirect = false, isSameLoad = false), "the engine alone says that somebody tapped")
        assertFalse(goes(SONG, isTap = false, isRedirect = true), "a server sends on what a script began")
        assertEquals(emptyList<String>(), shell.heard())
    }

    @Test fun theSameHostAndTheSearchStay() {
        shell.engine = SearchEngine.google
        shell.owned += setOf("https://a.com/two", "https://www.google.com/search?q=x")
        for (address in shell.owned) assertFalse(goes(address), address)
        assertEquals(emptyList<String>(), shell.heard())
    }

    @Test fun whereATappedLinkLeadsOnIsOfferedUntilItsPageIsThere() {
        shell.owned += SONG
        assertFalse(goes("https://t.example/1"))
        assertTrue(goes(SONG, isTap = false, isRedirect = true))
        assertEquals(listOf("no app https://t.example/1", "app $SONG"), shell.heard())
        time.frameEnds()
        assertEquals(emptyList<EngineTab>(), shell.closing, "the page that was tapped stays")
        assertFalse(goes("https://t.example/2"))
        page.events.changed(PageState("https://t.example/2", arrival = 9))
        assertFalse(goes(SONG, isTap = false, isRedirect = true))
    }

    /** The tapped link brought no page, and then the page there sends a form that is sent on. */
    @Test fun whereAnotherLoadLeadsIsNotOffered() {
        shell.owned += SONG
        assertFalse(goes("https://t.example/1"))
        assertFalse(goes(SONG, isTap = false, isRedirect = true, isSameLoad = false))
        assertFalse(goes(SONG, isTap = false, isRedirect = true), "and that was the end of it")
        assertEquals(listOf("no app https://t.example/1"), shell.heard())
    }

    @Test fun anAppThatTookTheLinkEndsItsRedirects() {
        shell.owned += setOf(SONG, "https://t.example/1")
        assertTrue(goes("https://t.example/1"))
        assertFalse(goes(SONG, isTap = false, isRedirect = true))
        assertEquals(listOf("app https://t.example/1"), shell.heard())
    }

    /** Also one that stays in Plain, on the same site or for want of an app. */
    @Test fun aTapIsSpentByItsLink() {
        shell.owned += SONG
        for (first in listOf("https://a.com/two", "https://t.example/1")) {
            assertFalse(goes(first))
            shell.heard()
            assertFalse(page.events.appTakes(SONG, hasGesture = true, isRedirect = false, isSameLoad = false))
            link(MAIL, isTap = false, hasGesture = true)
            assertEquals(listOf("asks AsksForAnotherApp"), shell.heard(), "not at once")
        }
    }

    /** `preventDefault`, and then `location = …`: the first word of the engine is that of the script. */
    @Test fun aTapThatAScriptAnswersOpensOnce() {
        shell.owned += SONG
        page.events.tapped()
        assertTrue(page.events.appTakes(SONG, hasGesture = true, isRedirect = false, isSameLoad = false))
        link(MAIL)
        assertEquals(listOf("app $SONG", "opens $MAIL"), shell.heard())
    }

    @Test fun aPageThatComesWhileNobodyLooksEndsTheRedirects() {
        shell.owned += SONG
        goes("https://t.example/1")
        window.show(listOf(null))
        page.events.changed(PageState("https://t.example/2", arrival = 9))
        window.show(listOf(tab))
        assertFalse(goes(SONG, isTap = false, isRedirect = true))
    }

    /** The tab lives on without its view, and loads anew when it is shown again: nobody tapped for that. */
    @Test fun aViewThatGoesTakesTheRedirectsWithIt() {
        shell.owned += SONG
        goes("https://t.example/1")
        window.show(listOf(null))
        pool.giveBackMemory()
        window.show(listOf(tab))
        assertFalse(engine.pages.last().events.appTakes(SONG, hasGesture = false, isRedirect = true, isSameLoad = true))
    }

    @Test fun aTabMadeForALinkClosesWhenAnAppTakesWhereItLeads() {
        shell.owned += SONG
        val made = pool.makeTab(UUID.randomUUID(), "https://t.example/1", isNew = true).also { it.offersRedirects() }
        window.show(listOf(made))
        val events = engine.pages.last().events
        assertFalse(events.appTakes("https://t.example/2", hasGesture = false, isRedirect = true, isSameLoad = true))
        assertTrue(events.appTakes(SONG, hasGesture = false, isRedirect = true, isSameLoad = true))
        assertEquals(emptyList<EngineTab>(), shell.closing, "the engine still stands on the view")
        time.frameEnds()
        assertEquals(listOf(made), shell.closing)
    }

    @Test fun aNewWindowForAnAppCloses() {
        shell.owned += SONG
        page.events.tapped()
        page.events.opensWindow()
        val (child, _) = shell.windows.single()
        window.show(listOf(child))
        val events = engine.pages.last().events
        shell.heard()
        events.tapped()
        assertTrue(events.appTakes(SONG, hasGesture = true, isRedirect = false, isSameLoad = false))
        time.frameEnds()
        assertEquals(listOf(child), shell.closing)
    }

    @Test fun whoeverGoesElsewhereIsNotSentToAnApp() {
        shell.owned += SONG
        for (act in listOf<(EngineTab) -> Unit>({ it.load("https://b.example/") }, { it.stop() }, { it.reload() }, { it.goBack() })) {
            goes("https://t.example/1")
            act(tab)
            assertFalse(goes(SONG, isTap = false, isRedirect = true))
        }
    }

    @Test fun anOldTapOpensNothingByItself() {
        page.events.tapped()
        clock += FixedChoices.tapWindow + 1.milliseconds
        link(MAIL, isTap = false, hasGesture = true)
        assertEquals(listOf("asks AsksForAnotherApp"), shell.heard())
    }

    @Test fun aYesOpensAndANoDoesNot() {
        link(APP)
        shell.answers(true)
        link(APP)
        shell.answers(false)
        assertEquals(listOf("asks AsksForAnotherApp", "opens $APP", "asks AsksForAnotherApp"), shell.heard())
    }

    @Test fun afterANoThePageIsQuietUntilThePersonGoesOn() {
        link(APP, isTap = false)
        shell.answers(false)
        link(APP, isTap = false)
        assertEquals(listOf("asks AsksForAnotherApp"), shell.heard())
        tab.reload()
        link(APP, isTap = false)
        assertEquals(listOf("asks AsksForAnotherApp"), shell.heard())
    }

    /** The page may ask again, and not for ever. */
    @Test fun aQuestionNobodyAnsweredIsNoCancel() {
        repeat(FixedChoices.externalAppLimit + 2) {
            link(APP, isTap = false)
            if (shell.questions.isNotEmpty()) shell.says(null)
        }
        assertEquals(List(FixedChoices.externalAppLimit) { "asks AsksForAnotherApp" }, shell.heard())
    }

    @Test fun aTappedLinkOfTheWebIsGoingOn() {
        link(APP, isTap = false)
        shell.answers(false)
        page.events.followsLink()
        link(APP, isTap = false)
        assertEquals(2, shell.heard().size)
    }

    @Test fun thereAreNotManyQuestions() {
        repeat(5) { link(APP) }
        assertEquals(FixedChoices.externalAppLimit, shell.heard().size)
        clock += FixedChoices.externalAppWindow
        link(APP)
        assertEquals(1, shell.heard().size)
    }

    @Test fun aViewThatComesBackBeginsNoNewCount() {
        repeat(FixedChoices.externalAppLimit) { link(APP) }
        window.show(listOf(null))
        pool.giveBackMemory()
        window.show(listOf(tab))
        shell.heard()
        engine.pages.last().events.tapped()
        engine.pages.last().events.leavesPlain(APP, hasGesture = true, isMainFrame = true)
        assertEquals(emptyList<String>(), shell.heard())
    }

    @Test fun thePageOfAnIntentComesWithANo() {
        link(INTENT)
        engine.heard()
        shell.answers(false)
        assertEquals(listOf("page 0 loads https://b.com/x"), engine.heard())
        assertEquals("https://b.com/x", tab.state.value.address)
    }

    /** The page that came by the no, and by no wish of the person, does not ask at once either. */
    @Test fun thatPageAsksForNothingWithoutATap() {
        link(INTENT)
        shell.answers(false)
        shell.heard()
        link(APP, isTap = false)
        assertEquals(emptyList<String>(), shell.heard())
    }

    @Test fun itComesAlsoWhenNoAppIsThereAndWhenThereWereTooManyQuestions() {
        shell.hasApps = false
        link(INTENT)
        engine.heard()
        shell.answers(true)
        assertEquals(listOf("page 0 loads https://b.com/x"), engine.heard())
        page.comes()
        link(INTENT)
        shell.answers(true)
        page.comes()
        engine.heard()
        link(INTENT)
        assertEquals(listOf("page 0 loads https://b.com/x"), engine.heard())
        assertEquals(0, shell.heard().count { it.startsWith("tells") })
    }

    @Test fun aFailureIsToldOnceForAPage() {
        shell.hasApps = false
        link(MAIL)
        link(MAIL)
        assertEquals(listOf("opens $MAIL", "tells NothingOpened", "opens $MAIL"), shell.heard())
        page.events.changed(PageState("https://a.com/2", arrival = 7))
        link(MAIL)
        assertEquals(listOf("opens $MAIL", "tells NothingOpened"), shell.heard())
    }

    @Test fun anAnswerForAPageThatIsGoneDoesNothing() {
        link(APP)
        page.events.changed(PageState("https://a.com/2", arrival = 7))
        shell.answers(true)
        assertEquals(listOf("asks AsksForAnotherApp"), shell.heard())
    }

    /** The question goes with the page that asked, and that is no answer: the page of an intent does not come in the place of what is there now. */
    @Test fun aQuestionGoesWithItsPageAndWithItsTab() {
        for (leaves in listOf({ page.events.pageHasGone() }, { window.show(listOf(null)) }, { tab.reload() })) {
            link(INTENT)
            engine.heard()
            shell.heard()
            leaves()
            assertEquals(listOf("takes AsksForAnotherApp away"), shell.heard())
            assertEquals(0, engine.heard().count { "https://b.com/x" in it })
            window.show(listOf(tab))
            clock += FixedChoices.externalAppWindow
        }
    }

    @Test fun aWindowForThatLinkAloneClosesWhenNobodyAnswers() {
        page.events.tapped()
        page.events.opensWindow()
        val (child, _) = shell.windows.single()
        window.show(listOf(child))
        val events = engine.pages.last().events
        events.tapped()
        events.leavesPlain(APP, hasGesture = true, isMainFrame = true)
        time.frameEnds()
        assertEquals(emptyList<EngineTab>(), shell.closing)
        window.show(listOf(tab))
        time.frameEnds()
        assertEquals(listOf(child), shell.closing)
    }

    /** The empty document has an address and commits like a page; what the opener wrote into it has the same one. */
    @Test fun aWindowClosesForItsLinkOnlyIfNothingWasEverThere() {
        val opener = this.page
        val empty = PageState("about:blank", isEmpty = true)
        val page = PageState("https://b.com/")
        val failed = page.copy(failure = PageFailure("https://b.com/", LoadFailure.TimedOut, false, 1))
        // Plain's rules are asked only when it is there, and refuse it.
        val covered = page.copy(isCovered = true)
        val stopped = covered.copy(failure = PageFailure("https://b.com/", LoadFailure.BlockedByPlain, false, 1))
        for ((states, closes) in listOf(
            listOf<PageState>() to true, listOf(empty) to true, listOf(empty, failed) to true, listOf(empty, covered, stopped) to true, listOf(empty, covered, page) to false, listOf(page, failed) to false,
            listOf(empty, empty.copy(isEmpty = false)) to false, listOf(empty, page) to false, listOf(page, PageState("about:blank")) to false,
        )) {
            opener.events.tapped()
            opener.events.opensWindow()
            val child = shell.windows.last().first
            window.show(listOf(child))
            val events = engine.pages.last().events
            states.forEach(events::changed)
            assertEquals(!closes, child.hasShown)
            events.tapped()
            events.leavesPlain(MAIL, hasGesture = true, isMainFrame = true)
            time.frameEnds()
            assertEquals(if (closes) listOf(child) else emptyList(), shell.closing, "$states")
            shell.closing.clear()
            pool.close(child)
            window.show(listOf(tab))
            clock += FixedChoices.popupWindow
        }
    }

    @Test fun aTabThatNobodySeesOpensNothing() {
        window.show(listOf(null))
        link(MAIL)
        link(APP)
        assertEquals(emptyList<String>(), shell.heard())
    }

    @Test fun plainsOwnLinkNeedsATap() {
        link("plainbrowser://tabs", isTap = false, hasGesture = true)
        link("plainbrowser://tabs")
        assertEquals(listOf("follows plainbrowser://tabs"), shell.heard())
    }

    private companion object {
        const val SONG = "https://song.example/1"
        const val MAIL = "mailto:a@b.c"
        const val APP = "market://details?id=a"
        const val INTENT = "intent://x#Intent;scheme=a;S.browser_fallback_url=https%3A%2F%2Fb.com%2Fx;end"
    }
}

/** Writes down what a page wants of the shell. */
internal class FakeShell : TabShell {
    var sessionsEnded = 0
    override fun privateSessionEnded() { sessionsEnded++ }
    private val said = mutableListOf<String>()
    var hasApps = true

    fun heard() = said.toList().also { said.clear() }
    /** The person answers the last question. */
    fun answers(isYes: Boolean) = questions.remove(questions.keys.last())!!(isYes)

    /** The questions that are on the screen or in its line, with the way to answer each. */
    val questions = LinkedHashMap<PageQuestion<*>, (Any?) -> Unit>()
    var answersAtOnce = false

    /** What takes each question off the screen, as long as somebody holds it. */
    val closes = mutableListOf<WeakReference<() -> Unit>>()

    override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit {
        said += "asks ${question.word}"
        if (answersAtOnce) answer(question.unasked) else @Suppress("UNCHECKED_CAST") questions.put(question) { answer(it as A) }
        return { if (questions.remove(question) != null) said += "takes ${question.word} away"; Unit }.also { closes += WeakReference(it) }
    }

    /** The person answers the first question. */
    fun says(what: Any?) = questions.remove(questions.keys.first())!!(what)

    /** The tab that the next window will show; null for the one that asks. */
    var inFront: EngineTab? = null
    override fun isInFront(tab: EngineTab) = inFront.let { it == null || it === tab }

    var takesWindows = true
    val windows = mutableListOf<Pair<EngineTab, EngineTab>>()
    var whenOpened: (EngineTab) -> Unit = {}
    override fun opened(tab: EngineTab, from: EngineTab): Boolean {
        if (takesWindows) {
            windows += tab to from
            whenOpened(tab)
        }
        return takesWindows
    }
    val closing = mutableListOf<EngineTab>()
    override fun wantsToClose(tab: EngineTab) { closing += tab }

    var engine: SearchEngine? = null
    override val searchEngine get() = engine
    /** The links that an app owns. */
    val owned = HashSet<String>()
    override fun openInApp(tab: EngineTab, address: String) = (address in owned).also { said += if (it) "app $address" else "no app $address" }

    override fun pressed(tab: EngineTab, element: PressedElement) { said += "pressed ${element.link} ${element.image}" }

    /** What the phone allows, and what the person answers to Android. */
    val phone = FakePhone(said)
    val answers = FakeAnswers()
    /** Whether a notice has a place on the screen. */
    var showsNotices = true
    override val permissions = SitePermissions(CoroutineScope(Dispatchers.Unconfined), answers, phone) { _, notice -> showsNotices.also { said += "notice ${notice.message?.english}" } }

    override fun tell(tab: EngineTab, word: PageWord) { said += "tells $word" }
    val wishes = mutableListOf<DownloadWish>()
    override fun brings(tab: EngineTab, file: DownloadWish, mayAsk: Boolean) { wishes += file; said += "brings ${file.address} for ${file.source.page} by ${file.group} $mayAsk" }

    /** The tabs that have a file on its way. */
    val downloading = HashSet<TabID>()
    override fun isDownloading(tab: TabID) = tab in downloading
    val readFrom = HashSet<TabID>()
    override fun isReadFrom(tab: TabID) = tab in readFrom
    val closed = mutableListOf<TabID>()
    override fun hasClosed(tab: TabID) { closed += tab }

    /** The sites whose pop-ups the person allowed, in the regular tabs. */
    val allowed = HashSet<String>()
    override val popupSites = SiteLists(object : SiteList {
        override fun contains(site: String) = site in allowed
        override fun set(site: String, isIn: Boolean) { if (isIn) allowed += site else allowed -= site }
    })
    val notices = mutableListOf<PopupNotice>()
    override fun heldBack(tab: EngineTab, notice: PopupNotice): (() -> Unit)? {
        if (!showsNotices) return null
        notices += notice
        return { notices -= notice }
    }
    override fun openOutside(tab: EngineTab, address: String): Boolean { said += "opens $address"; return hasApps }
    override fun followOwn(tab: EngineTab, address: String) { said += "follows $address" }
}
