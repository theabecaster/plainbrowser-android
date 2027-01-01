package com.plainbrowser.engine.web

import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.Signposter
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageCoverTests {
    private val ends = mutableListOf<String?>()
    private val engine = FakeEngine()
    private val time = FakeTime()
    private val cover = PageCover(time)
    private var gone = 0
    private var mayMove = true
    private var putBack = 0

    private val page = engine.view(object : EngineViewEvents {
        override fun changed(state: PageState) = Unit
        override fun progressed(value: Double) = Unit
        override fun died() = Unit
    }, "regular")

    init {
        Signposter.install(object : SignpostSink {
            override val isRecording = true
            override fun begin(name: String, cookie: Int) = Unit
            override fun end(name: String, cookie: Int, detail: String?) { if (name == "tab.cover") ends += detail }
            override fun event(name: String, detail: String?) = Unit
        })
    }

    private fun move() = mayMove.also { if (it) putBack++ }

    @AfterEach fun nobodyRecords() = Signposter.install(SignpostSink.None)

    @Test fun itGoesOnTheWord() {
        cover.up(page, ::move) { gone++ }
        time.pass(499.milliseconds)
        assertEquals(0, gone)
        page.words.single()()
        time.pass(5.seconds)
        assertEquals(1, gone)
        assertEquals(listOf<String?>("Drawn"), ends)
        assertEquals(emptyList<String>(), engine.said)
    }

    @Test fun aPageWithoutAWordIsAskedToDrawOnceMore() {
        cover.up(page, ::move) { gone++ }
        time.pass(500.milliseconds)
        assertEquals(listOf("page 0 draws again"), engine.said)
        assertEquals(0, gone)
        page.words.single()()
        assertEquals(1, gone)
        assertEquals(listOf<String?>("DrawnWhenAsked"), ends)
    }

    @Test fun aPageThatNeverAnswersIsPutBackOnceAndThenShown() {
        cover.up(page, ::move) {
            assertEquals(1, putBack)
            gone++
        }
        time.pass(999.milliseconds)
        assertEquals(listOf(0, 0), listOf(putBack, gone))
        time.pass(1.milliseconds)
        page.words.single()()
        time.pass(5.seconds)
        assertEquals(listOf(1, 1), listOf(putBack, gone))
        assertEquals(listOf<String?>("PutBack"), ends)
    }

    @Test fun oneThatIsInUseIsShownAsItIs() {
        mayMove = false
        cover.up(page, ::move) { gone++ }
        time.pass(1.seconds)
        assertEquals(1, gone)
        assertEquals(listOf<String?>("NoWord"), ends)
    }

    @Test fun theWordOfAPageThatLeftIsNobodys() {
        cover.up(page, ::move) { gone++ }
        cover.up(page, ::move) { gone += 10 }
        assertEquals(1, gone)
        page.words[0]()
        assertEquals(1, gone)
        page.words[1]()
        assertEquals(11, gone)
        assertEquals(listOf<String?>("Left", "Drawn"), ends)
    }

    @Test fun beforeItsPageIsThereNobodyAsksForTheWord() {
        cover.up(page, ::move, isEmpty = true) { gone++ }
        time.pass(30.seconds)
        assertEquals(listOf(0, 0), listOf(gone, page.words.size))
        cover.came()
        cover.came()
        page.words.single()()
        assertEquals(1, gone)
        assertEquals(listOf<String?>("Drawn"), ends)
    }

    @Test fun aNewPageWithoutAWordIsNotPutBack() {
        cover.up(page, { error("a page that never was there is put back") }, isEmpty = true) { gone++ }
        cover.came()
        time.pass(1.seconds)
        assertEquals(1, gone)
        assertEquals(listOf<String?>("NoWord"), ends)
    }

    /** One that waits for its style has nothing to draw yet: until its load is over, what is under the cover is the empty view's white. */
    @Test fun aNewPageHasTimeForItsWordUntilItsLoadIsOver() {
        cover.up(page, ::move, isEmpty = true) { gone++ }
        cover.came(isLoading = true)
        time.pass(30.seconds)
        assertEquals(listOf(0, 1), listOf(gone, page.words.size))
        cover.came(isLoading = false)
        time.pass(900.milliseconds)
        // Another load begins: the end of the last one says nothing about it.
        cover.came(isLoading = true)
        time.pass(30.seconds)
        cover.came(isLoading = false)
        cover.came(isLoading = false)
        time.pass(999.milliseconds)
        assertEquals(listOf(0, 1), listOf(gone, page.words.size))
        time.pass(1.milliseconds)
        assertEquals(1, gone)
        assertEquals(listOf<String?>("NoWord"), ends)
    }

    @Test fun aNewPageThatIsDrawnWhileItLoadsIsShown() {
        cover.up(page, ::move, isEmpty = true) { gone++ }
        cover.came(isLoading = true)
        page.words.single()()
        assertEquals(1, gone)
        time.pass(5.seconds)
        assertEquals(emptyList<String>(), engine.said)
    }

    @Test fun aWordIsThatOfItsDocument() {
        cover.up(page, ::move, isEmpty = true) { gone++ }
        cover.came(isLoading = true)
        cover.came(isLoading = true)
        cover.another()
        page.words[0]()
        assertEquals(listOf(0, 1), listOf(gone, page.words.size), "also before anything is told of the next one")
        cover.came(isLoading = true)
        page.words[0]()
        assertEquals(listOf(0, 2), listOf(gone, page.words.size))
        page.words[1]()
        assertEquals(1, gone)
    }

    @Test fun anotherDocumentHasAWholeTimeOfItsOwn() {
        cover.up(page, ::move, isEmpty = true) { gone++ }
        cover.came()
        time.pass(999.milliseconds)
        cover.another()
        time.pass(5.seconds)
        assertEquals(0, gone, "nothing is told of it yet")
        cover.came()
        time.pass(600.milliseconds)
        cover.came()
        time.pass(399.milliseconds)
        assertEquals(0, gone)
        time.pass(1.milliseconds)
        assertEquals(1, gone, "the same one told again keeps its time")
    }

    @Test fun anotherDocumentIsDrawnWithoutBeingAskedTwice() {
        cover.up(page, ::move, isEmpty = true) { gone++ }
        cover.came()
        time.pass(500.milliseconds)
        cover.another()
        cover.came()
        page.words.last()()
        assertEquals(listOf<String?>("Drawn"), ends)
        cover.another()
        assertEquals(1, gone)
    }

    /** Nothing is drawn unseen, and a load may never end: the word is asked for again when somebody looks. */
    @Test fun aNewPageThatStillLoadsIsAskedAgainAtTheReturn() {
        cover.up(page, ::move, isEmpty = true) { gone++ }
        cover.isSeen = false
        cover.isSeen = true
        assertEquals(0, page.words.size, "an empty view is not asked")
        cover.came(isLoading = true)
        cover.isSeen = false
        time.pass(30.seconds)
        cover.isSeen = true
        assertEquals(listOf("page 0 draws again"), engine.said)
        page.words[1]()
        assertEquals(1, gone)
        page.words[0]()
        assertEquals(1, gone)
        cover.isSeen = false
        cover.isSeen = true
        assertEquals(2, page.words.size, "one that is drawn is not asked")
    }

    /** It was drawn before, so it has something to draw, whatever it loads. */
    @Test fun aPageThatIsBackIsNotWaitedForWhileItLoads() {
        cover.up(page, ::move) { gone++ }
        cover.came(isLoading = true)
        time.pass(1.seconds)
        assertEquals(1, gone)
    }

    /** Nothing is drawn while nobody sees the window, so no time counts. */
    @Test fun theWaitStandsWhileNobodySeesTheWindow() {
        cover.up(page, ::move) { gone++ }
        time.pass(499.milliseconds)
        cover.isSeen = false
        time.pass(30.seconds)
        assertEquals(listOf(0, 0), listOf(gone, putBack))
        cover.isSeen = true
        assertEquals(listOf("page 0 draws again"), engine.heard(), "asked anew")
        time.pass(499.milliseconds)
        assertEquals(emptyList<String>(), engine.said)
        time.pass(1.milliseconds)
        assertEquals(listOf("page 0 draws again"), engine.heard(), "the time is over")
        cover.isSeen = false
        time.pass(30.seconds)
        assertEquals(listOf(0, 0), listOf(gone, putBack))
        cover.isSeen = true
        time.pass(999.milliseconds)
        assertEquals(listOf(0, 0), listOf(gone, putBack), "the word that is asked anew has the whole time")
        time.pass(1.milliseconds)
        assertEquals(listOf(1, 1), listOf(gone, putBack))
    }

    @Test fun oneThatIsOverStartsNoWaitWhenItsWindowIsSeen() {
        cover.up(page, ::move) { gone++ }
        cover.isSeen = false
        page.words.single()()
        cover.isSeen = true
        time.pass(5.seconds)
        assertEquals(emptyList<String>(), engine.said)
        assertEquals(1, gone)
    }

    /** The word may never come, and the engine then keeps what it was given for it. */
    @Test fun nothingIsHeldForAWordThatDoesNotCome() {
        val window = coverOfAWindow()
        cover.end()
        assertEquals(1, page.words.size, "the word is still owed")
        assertTrue(generateSequence(0) { it + 1 }.take(50).any {
            System.gc()
            // The interval of a bounded wait: nothing says when the collector is done.
            Thread.sleep(20)
            window.get() == null
        })
    }

    /** In a function of its own, so that no variable of the test holds the window. */
    private fun coverOfAWindow(): WeakReference<Any> {
        val window = Any()
        cover.up(page, ::move) { check(window.toString().isNotEmpty()) }
        return WeakReference(window)
    }

    @Test fun aWordAtOnceLeavesNoWaitBehind() {
        val quick = object : EngineView by page { override fun whenDrawn(then: () -> Unit) = then() }
        cover.up(quick, ::move) { gone++ }
        time.pass(5.seconds)
        assertEquals(1, gone)
        assertEquals(emptyList<String>(), engine.said)
    }
}
