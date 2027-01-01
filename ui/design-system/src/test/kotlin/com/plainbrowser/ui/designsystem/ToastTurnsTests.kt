package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one toast's turns (DesignSystemTests/ToastTests.swift, ToastViewTests), on a clock and a display of the test's own. */
class ToastTurnsTests {
    private val stage = TestStage()
    private val later = TestLater(stage)
    private val events = mutableListOf<String>()

    private inner class Paper : ToastPaper {
        var isVisible = false; private set
        var ink = 0f; private set
        var lift = 0f; private set
        var words = 0f; private set
        var shape = 0f; private set
        var filled: String? = null
        var crossfades = 0
        override fun fill(toast: Toast) { filled = toast.text; isCleared = false }
        override fun setVisible(isVisible: Boolean) { this.isVisible = isVisible }
        override fun setInk(ink: Float) { this.ink = ink }
        override fun setLift(lift: Float) { this.lift = lift }
        override fun setWords(ink: Float) { words = ink }
        override fun setShape(share: Float) { shape = share }
        override fun crossfade(change: () -> Unit) { crossfades++; change() }
        /** What TalkBack finds on it. */
        var sentence: String? = null; private set
        var isCleared = true; private set
        override fun clear() { filled = null; isCleared = true }
        override fun feel(haptic: HapticKind) { said += "felt $haptic"; onFeel?.invoke() }
        override fun say(words: String?, isAloud: Boolean) {
            sentence = words
            if (isAloud) said += words!!
        }
    }

    private val paper = Paper()
    /** What was heard and felt. */
    private val said = mutableListOf<String>()
    private var onFeel: (() -> Unit)? = null
    private val floor = SpeechFloor(stage::now)
    private var isRead = false
    private var stretch: (Toast, Duration) -> Duration = { _, asked -> asked }
    private val turns = ToastTurns(paper, stage, later, ToastVoice(floor, later) { isRead }) { toast, asked -> stretch(toast, asked) }.apply {
        willShow = { events += "will" }
        placementChanged = { events += "place" }
        didLeave = { events += "left" }
    }

    private fun toast(
        text: String = "Tab closed", button: Boolean = false, stay: Toast.Stay = Toast.Stay.Timed(), id: String? = null, hangs: Boolean = false,
        onlyButton: Boolean = false, haptic: HapticKind? = null, menu: List<Toast.Choice> = emptyList(), action: () -> Unit = {},
    ) = Toast(
        text, button = if (button) Toast.Button("Reopen") else null, stay = stay, id = id, hangsUnderBar = hangs, takesOnlyItsButton = onlyButton, haptic = haptic, menu = menu,
        swiped = { events += "swiped $text" }, ended = { events += "ended $text" }, action = action,
    )

    private fun rest() = later.pass(600.milliseconds)

    @Test fun itRisesIntoPlaceAndStandsThere() {
        turns.show(toast())
        assertTrue(turns.isShowing && paper.isVisible)
        assertEquals("Tab closed", turns.message)
        assertEquals(0f, paper.ink, 0f)
        assertEquals(12f, paper.lift, 0f)
        assertEquals("its words are there from the start", 1f, paper.words, 0f)
        assertEquals(1f, paper.shape, 0f)
        later.pass(100.milliseconds)
        assertTrue(paper.ink in 0.2f..0.99f && paper.lift in 0.1f..9f)
        rest()
        assertEquals(1f, paper.ink, 0f)
        assertEquals(0f, paper.lift, 0f)
        assertFalse("nothing at rest", stage.asksForFrames)
        assertEquals(0, stage.running)
        assertEquals(listOf("will", "place"), events)
    }

    @Test fun underABarItComesFromAbove() {
        turns.show(toast(hangs = true))
        assertEquals(-12f, paper.lift, 0f)
        rest()
        turns.hide(animated = true)
        later.pass(100.milliseconds)
        assertTrue(paper.lift < 0)
    }

    @Test fun withoutAnAnimationItStandsAtOnce() {
        turns.show(toast(), animated = false)
        assertEquals(1f, paper.ink, 0f)
        assertEquals(0f, paper.lift, 0f)
        assertFalse(stage.asksForFrames)
    }

    @Test fun itGoesAfterItsTimeAndSaysSoOnceItIsGone() {
        turns.show(toast())
        later.pass(FixedChoices.toastDuration - 1.milliseconds)
        assertTrue(turns.isShowing)
        events.clear()
        later.pass(2.milliseconds)
        assertFalse(turns.isShowing)
        assertTrue("its fade included", turns.isOnScreen)
        assertEquals(listOf("ended Tab closed"), events)
        rest()
        assertFalse(turns.isOnScreen || paper.isVisible || stage.asksForFrames)
        assertEquals(listOf("ended Tab closed", "place", "left"), events)
        assertNull(turns.message)
        assertEquals(0, later.waiting)
    }

    @Test fun aToastThatInstructsStaysLonger() {
        turns.show(toast(stay = Toast.Stay.Timed(FixedChoices.toastInstructionDuration)))
        later.pass(7.seconds)
        assertTrue(turns.isShowing)
        later.pass(1.seconds)
        assertFalse(turns.isShowing)
    }

    /** A person who asked the phone for more time gets it. */
    @Test fun thePhoneCanLengthenItsTimeAndNeverShortenIt() {
        stretch = { _, asked -> asked * 3 }
        turns.show(toast())
        later.pass(11.seconds)
        assertTrue(turns.isShowing)
        later.pass(1.seconds)
        assertFalse(turns.isShowing)
        rest()
        stretch = { _, _ -> 1.seconds }
        turns.show(toast())
        later.pass(3.seconds)
        assertTrue(turns.isShowing)
    }

    @Test fun aSecondToastWaitsForTheOldWordsToGo() {
        turns.show(toast())
        rest()
        events.clear()
        turns.show(toast("Added to Favorites"))
        assertEquals("Added to Favorites", turns.message)
        assertEquals("the old words are still leaving", "Tab closed", paper.filled)
        assertEquals(listOf("will", "ended Tab closed", "place"), events)
        later.pass(40.milliseconds)
        assertTrue(paper.words in 0.1f..0.9f)
        assertEquals("Tab closed", paper.filled)
        later.pass(60.milliseconds)
        assertEquals("Added to Favorites", paper.filled)
        assertEquals("the paper goes first", 0f, paper.words, 0f)
        assertTrue(paper.shape < 1f)
        later.pass(150.milliseconds)
        assertEquals(0f, paper.words, 0f)
        later.pass(80.milliseconds)
        assertTrue(paper.words in 0.1f..0.95f)
        rest()
        assertEquals(1f, paper.words, 0f)
        assertEquals(1f, paper.shape, 0f)
        assertEquals("the paper itself never left", 1f, paper.ink, 0f)
        assertFalse(stage.asksForFrames)
    }

    @Test fun aThirdToastMeanwhileOnlyChangesWhichWordsCome() {
        turns.show(toast("One"))
        rest()
        turns.show(toast("Two"))
        later.pass(50.milliseconds)
        val ink = paper.words
        turns.show(toast("Three"))
        assertEquals("the fade is not begun again", ink, paper.words, 0f)
        later.pass(40.milliseconds)
        assertEquals("Three", paper.filled)
    }

    private fun left() = turns.ends?.let { (it - stage.now()).nanoseconds }

    @Test fun itKnowsWhenItGoes() {
        assertNull(left())
        turns.show(toast())
        later.pass(1.seconds)
        assertEquals(FixedChoices.toastDuration - 1.seconds, left())
        turns.touchDown(turns.met)
        assertEquals("held, it gets its whole time again", FixedChoices.toastDuration, left())
        turns.touchCancelled()
        later.pass(FixedChoices.toastDuration + 1.milliseconds)
        assertNull("it is over while it still fades", left())
        rest()
        turns.show(toast(stay = Toast.Stay.UntilTouched))
        assertNull(left())
    }

    /** As in a window that is made anew: another paper, and the phone's wish for a longer time is in the end already. */
    @Test fun whatGoesOnInAnotherPlaceKeepsItsEnd() {
        stretch = { _, asked -> asked * 5 }
        turns.show(toast())
        later.pass(FixedChoices.toastDuration * 4)
        val end = turns.ends!!
        assertEquals(FixedChoices.toastDuration, left())
        turns.hide(animated = false)
        turns.show(toast(stay = Toast.Stay.Until(end)))
        assertEquals(end, turns.ends)
        later.pass(FixedChoices.toastDuration - 1.milliseconds)
        assertTrue(turns.isShowing)
        turns.touchDown(turns.met)
        later.pass(2.milliseconds)
        assertTrue("held", turns.isShowing)
        assertNull("nothing is left of it", turns.ends)
        turns.touchCancelled()
        later.pass(1.milliseconds)
        assertFalse("no second helping", turns.isShowing)
    }

    @Test fun aNewToastHasItsWholeTime() {
        turns.show(toast("One"))
        later.pass(3.seconds)
        turns.show(toast("Two"))
        later.pass(3.seconds)
        assertTrue(turns.isShowing)
        later.pass(1.seconds)
        assertFalse(turns.isShowing)
    }

    @Test fun theButtonRunsItsActionOnce() {
        var runs = 0
        turns.show(toast(button = true) { runs++ })
        val on = turns.met
        turns.press(on)
        turns.press(on)
        assertEquals("the second press is on a toast that is leaving", 1, runs)
        assertFalse(turns.isShowing)
    }

    /** The finger came down on Reopen, and another toast took the place before it lifted. */
    @Test fun aPressBegunOnAnotherToastDoesNothing() {
        var runs = 0
        turns.show(toast("One", button = true))
        val begun = turns.met
        turns.touchDown(begun)
        turns.show(toast("Two", button = true) { runs++ })
        rest()
        turns.press(begun)
        assertEquals(0, runs)
        assertTrue(turns.isShowing)
        turns.touchDown(turns.met)
        turns.press(turns.met)
        assertEquals(1, runs)
    }

    @Test fun aFingerHoldsIt() {
        turns.show(toast())
        later.pass(3.seconds)
        turns.touchDown(turns.met)
        later.pass(10.seconds)
        assertTrue(turns.isShowing)
        turns.touchUp(turns.met)
        later.pass(3.seconds)
        assertTrue("its whole time again", turns.isShowing)
        later.pass(1.seconds)
        assertFalse(turns.isShowing)
    }

    @Test fun aFingerBringsBackOneWhoseTimeRanOut() {
        turns.show(toast(button = true))
        later.pass(4.seconds + 80.milliseconds)
        val ink = paper.ink
        assertTrue(ink in 0.05f..0.95f)
        assertEquals(ToastHit.Button, turns.hit(isOnPaper = true, isOnButton = true))
        turns.touchDown(turns.met)
        assertTrue(turns.isShowing)
        assertEquals("from what is on the screen", ink, paper.ink, 0f)
        rest()
        assertEquals(1f, paper.ink, 0f)
        assertEquals(0f, paper.lift, 0f)
        turns.touchUp(turns.met)
        later.pass(4.seconds)
        assertFalse(turns.isShowing)
    }

    @Test fun aFingerDoesNotBringBackOneThatWasSentAway() {
        turns.show(toast(button = true))
        rest()
        turns.swipedDown(turns.met)
        later.pass(50.milliseconds)
        turns.touchDown(turns.met)
        assertFalse(turns.isShowing)
        assertEquals("a late tap stops here, and does nothing", ToastHit.Paper, turns.hit(isOnPaper = true, isOnButton = true))
    }

    /** Its time ran out, and while it faded something came over it: neither a finger nor the queue gets the place. */
    @Test fun aCoverOverOneThatLeavesTakesTheWayBack() {
        turns.show(toast())
        later.pass(4.seconds + 50.milliseconds)
        turns.hide(animated = true)
        turns.touchDown(turns.met)
        assertFalse(turns.isShowing)
        events.clear()
        rest()
        assertEquals("nothing comes after it", listOf("place"), events)
    }

    @Test fun aSwipeSendsItAway() {
        turns.show(toast())
        rest()
        events.clear()
        turns.swipedDown(turns.met)
        assertEquals(listOf("swiped Tab closed", "ended Tab closed"), events)
        turns.swipedDown(turns.met)
        assertEquals("once", 2, events.size)
    }

    @Test fun escapeSendsItAway() {
        assertFalse(turns.escape())
        turns.show(toast())
        assertTrue(turns.escape())
        assertFalse(turns.isShowing)
        assertFalse(turns.escape())
    }

    @Test fun oneThatWaitsForATouchGoesWithIt() {
        turns.show(toast(stay = Toast.Stay.UntilTouched))
        later.pass(1.seconds * 600)
        assertTrue(turns.isShowing)
        turns.touchDown(turns.met)
        turns.touchCancelled()
        assertTrue("a touch that was taken away is none", turns.isShowing)
        turns.touchDown(turns.met)
        turns.touchUp(turns.met)
        assertFalse(turns.isShowing)
    }

    @Test fun oneThatWorksStaysThroughATouch() {
        turns.show(toast(stay = Toast.Stay.WhileWorking))
        turns.touchDown(turns.met)
        turns.touchUp(turns.met)
        later.pass(600.seconds)
        assertTrue(turns.isShowing)
    }

    @Test fun anOpenMenuHoldsIt() {
        turns.show(toast(button = true))
        val on = turns.met
        assertNotNull(turns.openMenu(on))
        later.pass(60.seconds)
        turns.touchUp(turns.met)
        later.pass(60.seconds)
        assertTrue(turns.isShowing)
        turns.menuClosed(on)
        later.pass(4.seconds)
        assertFalse(turns.isShowing)
    }

    @Test fun aChoiceClosesItFirst() {
        var shown: Boolean? = null
        val choice = Toast.Choice("Show") { shown = turns.isShowing }
        turns.show(toast(button = true, menu = listOf(choice)))
        turns.choose(choice)
        assertEquals(false, shown)
    }

    @Test fun oneThatStaysComesBackAfterAnother() {
        turns.show(toast("Plain closed your account", stay = Toast.Stay.UntilTouched, id = "notice"))
        assertFalse(turns.isBusy)
        turns.show(toast())
        assertTrue(turns.isBusy)
        turns.hide(animated = false)
        assertFalse(turns.isFree)
        turns.goOn(isCovered = false, isSearchOpen = false) { false }
        assertEquals("Plain closed your account", turns.message)
        turns.hideOffer()
        assertTrue("it is nobody's offer", turns.isShowing)
        turns.hide(animated = false)
        turns.remove("notice")
        turns.goOn(isCovered = false, isSearchOpen = false) { false }
        assertFalse(turns.isShowing)
        assertTrue(turns.isFree)
    }

    @Test fun theResultTakesTheWorksPlace() {
        turns.show(toast("Saving as PDF…", stay = Toast.Stay.WhileWorking, id = "pdf"))
        turns.show(toast("Couldn't save the PDF", id = "pdf"))
        turns.hide(animated = false)
        turns.goOn(isCovered = false, isSearchOpen = false) { false }
        assertFalse("the work is over", turns.isShowing)
    }

    @Test fun whatIsOverGoesWhereverItWaits() {
        turns.show(toast("Saving as PDF…", stay = Toast.Stay.WhileWorking, id = "pdf"))
        turns.remove("other")
        assertTrue(turns.isShowing)
        turns.remove("pdf")
        assertFalse(turns.isShowing)
        rest()
        assertEquals("what waited may come", "left", events.last())
    }

    @Test fun anOfferGoesWithTheNextAct() {
        turns.show(toast())
        turns.hideOffer()
        assertFalse(turns.isShowing)
        rest()
        assertEquals("left", events.last())
    }

    @Test fun hiddenAtOnceItIsGoneAtOnce() {
        turns.show(toast())
        later.pass(100.milliseconds)
        turns.hide(animated = false)
        assertFalse(turns.isOnScreen || paper.isVisible)
        assertEquals(0, stage.running)
        assertEquals(0f, paper.ink, 0f)
        assertFalse("nothing comes after it", "left" in events)
        rest()
        assertEquals(0, later.waiting)
    }

    @Test fun oneThatComesAsAnotherLeavesTakesItsPlace() {
        turns.show(toast("One"))
        rest()
        turns.escape()
        later.pass(80.milliseconds)
        val ink = paper.ink
        turns.show(toast("Two"))
        assertEquals("at once, there are no words to wait for", "Two", paper.filled)
        assertEquals(ink, paper.ink, 0f)
        rest()
        assertEquals(1f, paper.ink, 0f)
        assertTrue(turns.isShowing)
        assertFalse("the first one's end is no end", "left" in events)
    }

    /** The words of a toast that is gone do not come back with the next one. */
    @Test fun aChangeOfWordsEndsWithTheToast() {
        turns.show(toast("One"))
        rest()
        turns.show(toast("Two"))
        later.pass(30.milliseconds)
        turns.hide(animated = false)
        turns.show(toast("Three"))
        assertEquals("Three", paper.filled)
        assertEquals(1f, paper.words, 0f)
        rest()
        assertEquals("Three", paper.filled)
        assertEquals(1f, paper.words, 0f)
    }

    @Test fun onlyThePaperTakesTouches() {
        assertEquals(ToastHit.None, turns.hit(isOnPaper = true, isOnButton = true))
        turns.show(toast(button = true))
        assertEquals(ToastHit.Button, turns.hit(isOnPaper = true, isOnButton = true))
        assertEquals(ToastHit.Paper, turns.hit(isOnPaper = true, isOnButton = false))
        assertEquals(ToastHit.None, turns.hit(isOnPaper = false, isOnButton = false))
        rest()
        turns.show(toast("Two", button = true))
        assertEquals("neither button is on the screen", ToastHit.Paper, turns.hit(isOnPaper = true, isOnButton = true))
        turns.hide(animated = false)
        turns.show(toast())
        assertEquals("it has none", ToastHit.Paper, turns.hit(isOnPaper = true, isOnButton = true))
    }

    @Test fun oneThatOnlyTellsLeavesThePageUnderTheFinger() {
        turns.show(toast(button = true, onlyButton = true))
        assertEquals(ToastHit.None, turns.hit(isOnPaper = true, isOnButton = false))
        assertEquals(ToastHit.Button, turns.hit(isOnPaper = true, isOnButton = true))
    }

    @Test fun withLessMovementItOnlyFades() {
        stage.reducesMotion = true
        turns.show(toast())
        assertEquals(0f, paper.lift, 0f)
        later.pass(100.milliseconds)
        assertEquals("half way", 0.5f, paper.ink, 0.1f)
        assertEquals(0f, paper.lift, 0f)
        rest()
        assertEquals(1f, paper.ink, 0f)
        turns.show(toast("Added to Favorites"))
        later.pass(130.milliseconds)
        assertEquals("Added to Favorites", paper.filled)
        assertEquals(1, paper.crossfades)
        assertEquals("its new shape at once", 1f, paper.shape, 0f)
        assertNotEquals("its words do not wait for it", 0f, paper.words)
        rest()
        turns.escape()
        later.pass(100.milliseconds)
        assertEquals(0.5f, paper.ink, 0.1f)
        assertEquals(0f, paper.lift, 0f)
        rest()
        assertFalse(turns.isOnScreen)
        assertEquals("left", events.last())
    }

    /** The window went away in the middle: nothing is left waiting, and no frame is asked for. */
    @Test fun outOfSightItEnds() {
        turns.show(toast("One"))
        later.pass(50.milliseconds)
        turns.show(toast("Two"))
        stage.isShown = false
        later.pass(50.milliseconds)
        assertEquals("Two", paper.filled)
        assertEquals(1f, paper.words, 0f)
        assertEquals(1f, paper.ink, 0f)
        assertFalse(stage.asksForFrames)
        turns.escape()
        assertFalse(turns.isOnScreen)
        assertEquals("left", events.last())
    }

    /** Its act hears of its end before the queue goes on, also where it is gone at once; and one that its end shows is not taken down with it. */
    @Test fun anEndComesBeforeWhatWaits() {
        stage.isShown = false
        turns.show(toast("One"))
        events.clear()
        turns.escape()
        assertEquals(listOf("ended One", "place", "left"), events)
        stage.isShown = true
        turns.show(Toast("Two", ended = { turns.show(toast("Three")) }))
        rest()
        turns.escape()
        assertEquals("Three", turns.message)
        rest()
        assertEquals(1f, paper.ink, 0f)
        assertEquals("Three", turns.message)
    }

    /** What an end does may take the next one down before it shows. */
    @Test fun anEndMayCloseThePlace() {
        turns.show(Toast("One", ended = { turns.hide(animated = false) }))
        rest()
        events.clear()
        turns.show(toast("Two"))
        assertFalse(turns.isOnScreen || paper.isVisible)
        assertEquals("nothing moves for it", 0, stage.running)
        assertEquals(listOf("will", "place", "ended Two"), events)
    }

    /** What an end does may be the next toast. */
    @Test fun anEndMayShowTheNext() {
        turns.show(Toast("One", ended = { turns.show(toast("Three")) }))
        turns.show(toast("Two"))
        assertEquals("Three", turns.message)
        rest()
        assertEquals("Three", paper.filled)
        later.pass(4.seconds)
        assertFalse(turns.isShowing)
    }

    @Test fun whatWaitedComesOneAfterAnother() {
        val queue = ToastQueue(turns, { (stage.time / 1_000_000).milliseconds })
        val shown = mutableListOf<String>()
        fun wait(text: String, isFailure: Boolean = false, id: String? = null) = queue.show(isCovered = true, id = id, isFailure = isFailure) { shown += text; turns.show(toast(text, id = id)) }
        wait("Saved")
        wait("Couldn't save", isFailure = true)
        wait("Copied", id = "copy")
        assertTrue(shown.isEmpty())
        assertFalse(queue.isFree)
        queue.goOn(isCovered = true, isSearchOpen = false)
        assertTrue(shown.isEmpty())
        queue.goOn(isCovered = false, isSearchOpen = false)
        assertEquals("failures first, one at a time", listOf("Couldn't save"), shown)
        queue.remove("copy")
        turns.didLeave = { queue.goOn(isCovered = false, isSearchOpen = false) }
        later.pass(10.seconds)
        assertEquals(listOf("Couldn't save", "Saved"), shown)
        assertTrue(queue.isFree)
        queue.show(isCovered = false) { shown += "now" }
        assertEquals("now", shown.last())
    }

    /** The page that it told about has gone: the next one comes. */
    @Test fun oneThatShowsNothingHoldsNobodyUp() {
        val queue = ToastQueue(turns, { (stage.time / 1_000_000).milliseconds })
        queue.show(isCovered = true) {}
        queue.show(isCovered = true) { turns.show(toast("Saved")) }
        queue.goOn(isCovered = false, isSearchOpen = false)
        assertEquals("Saved", turns.message)
        assertTrue(!queue.isFree)
    }

    /** Its act may show a toast of its own, or ask what is on the screen. */
    @Test fun theActComesOnceItHasGone() {
        var was: Boolean? = null
        turns.show(toast(button = true, action = { was = turns.isShowing }))
        rest()
        turns.touchDown(turns.met)
        turns.press(turns.met)
        assertEquals(false, was)
    }

    @Test fun newsTooOldToMatterIsDropped() {
        val queue = ToastQueue(turns, { (stage.time / 1_000_000).milliseconds })
        val shown = mutableListOf<String>()
        queue.show(isCovered = true) { shown += "news" }
        queue.show(isCovered = true, isFailure = true) { shown += "failure" }
        later.pass(121.seconds)
        queue.goOn(isCovered = false, isSearchOpen = true)
        assertEquals(listOf("failure"), shown)
    }

    // --- One time up is one [Showing], and what began on it ends with it ---

    /** The finger is down on Reopen; the toast is taken away, and another comes while the first fades or once it is gone. */
    @Test fun aPressBegunOnAToastThatLeftDoesNothing() {
        for (wait in listOf(40.milliseconds, 600.milliseconds)) {
            var runs = 0
            val choice = Toast.Choice("Reopen all") { runs++ }
            turns.show(toast("One", button = true, id = "one"))
            rest()
            val begun = turns.met
            turns.touchDown(begun)
            turns.remove("one")
            later.pass(wait)
            turns.show(toast("Two", button = true, stay = Toast.Stay.UntilTouched, id = "two", menu = listOf(choice)) { runs++ })
            rest()
            events.clear()
            assertNull("nor does its long press open the other's menu", turns.openMenu(begun))
            turns.swipedDown(begun)
            assertFalse(turns.dismiss(begun))
            turns.press(begun)
            turns.touchUp(begun)
            assertEquals(0, runs)
            assertEquals("Two", turns.message)
            assertEquals(emptyList<String>(), events)
            turns.hide(animated = false)
            turns.remove("two")
        }
    }

    /** A key, TalkBack or a switch presses what the person reads or hears: the old button, until its words have gone. */
    @Test fun whileTheWordsChangeNothingIsPressed() {
        var runs = 0
        val choice = Toast.Choice("Reopen all") { runs++ }
        turns.show(toast("One", button = true) { runs++ })
        rest()
        turns.show(toast("Two", button = true, menu = listOf(choice)) { runs++ })
        later.pass(40.milliseconds)
        assertEquals("One", turns.met?.toast?.text)
        turns.press(turns.met)
        assertNull(turns.openMenu(turns.met))
        assertFalse(turns.dismiss(turns.met))
        assertFalse(turns.owns(turns.met))
        assertEquals(0, runs)
        assertEquals("Two", turns.message)
        later.pass(60.milliseconds)
        assertEquals("Two", turns.met?.toast?.text)
        turns.press(turns.met)
        assertEquals(1, runs)
    }

    /** Its time ran out while the words of the one before were still there. */
    @Test fun aLeavingToastsButtonIsNotTheOneBefore() {
        turns.show(toast("One", button = true))
        rest()
        turns.show(toast("Two", button = true, id = "two"))
        turns.hide(animated = true)
        assertEquals(ToastHit.Paper, turns.hit(isOnPaper = true, isOnButton = true))
    }

    @Test fun aLateEndOfOneMenuDoesNotEndAnother() {
        turns.show(toast("One", button = true, stay = Toast.Stay.WhileWorking, id = "one"))
        val first = turns.met
        turns.openMenu(first)
        turns.remove("one")
        rest()
        turns.show(toast("Two", button = true))
        val second = turns.met
        turns.openMenu(second)
        turns.menuClosed(first)
        later.pass(60.seconds)
        assertTrue(turns.isShowing)
        turns.menuClosed(second)
        later.pass(4.seconds)
        assertFalse(turns.isShowing)
    }

    /** What a person chose in a menu that is still open happens, and the toast that came meanwhile stays. */
    @Test fun aChoiceOfAnEarlierMenuLeavesTheNextToastAlone() {
        var runs = 0
        val choice = Toast.Choice("Show") { runs++ }
        turns.show(toast("One", button = true, menu = listOf(choice)))
        turns.openMenu(turns.met)
        turns.show(toast("Two"))
        turns.choose(choice)
        assertEquals(1, runs)
        assertEquals("Two", turns.message)
    }

    @Test fun itIsFeltAndHeardAsItComes() {
        turns.show(toast(haptic = HapticKind.Drop))
        assertEquals(listOf("felt Drop", "Tab closed"), said)
        assertEquals("Tab closed", paper.sentence)
        turns.show(Toast("Two", announcement = "Two tabs are closed"))
        assertEquals("Two tabs are closed", said.last())
    }

    /** What the end of one shows is heard, and the one it came before is not. */
    @Test fun oneThatNeverShowedIsNotHeard() {
        turns.show(Toast("One", ended = { turns.show(toast("Three", haptic = HapticKind.Tap)) }))
        said.clear()
        turns.show(toast("Two", haptic = HapticKind.Threshold))
        assertEquals(listOf("felt Tap", "Three"), said)
        assertEquals("Three", paper.sentence)
        said.clear()
        onFeel = { onFeel = null; turns.show(toast("Five")) }
        turns.show(toast("Four", haptic = HapticKind.Tap))
        assertEquals("nor one that its own haptic replaced", listOf("felt Tap", "Five"), said)
    }

    /** A message's card is being read, and the toast has gone before it ends. */
    @Test fun oneThatHasGoneIsNotHeard() {
        for (leave in listOf<() -> Unit>({ turns.escape() }, { turns.hide(animated = false) }, { later.pass(4.seconds) })) {
            floor.take(6.seconds)
            turns.show(toast(haptic = HapticKind.Tap))
            assertNull("until it is heard there is nothing to read", paper.sentence)
            leave()
            later.pass(10.seconds)
            assertEquals(emptyList<String>(), said)
            assertEquals(0, later.waiting)
        }
    }

    /** One that stayed comes back: TalkBack finds its own sentence, and it is not told again. */
    @Test fun oneThatComesBackHasItsOwnSentence() {
        turns.show(toast("Saving as PDF…", stay = Toast.Stay.WhileWorking, haptic = HapticKind.Tap))
        turns.didLeave = { turns.goOn(isCovered = false, isSearchOpen = false) { false } }
        turns.show(toast())
        said.clear()
        later.pass(5.seconds)
        assertEquals("Saving as PDF…", turns.message)
        assertEquals("Saving as PDF…", paper.sentence)
        assertEquals(emptyList<String>(), said)
    }

    @Test fun oneThatWasPutAsideBeforeItWasHeardIsHeardLater() {
        floor.take(1.seconds)
        turns.show(toast("Saving as PDF…", stay = Toast.Stay.WhileWorking))
        turns.hide(animated = false)
        later.pass(2.seconds)
        turns.goOn(isCovered = false, isSearchOpen = false) { false }
        assertEquals(listOf("Saving as PDF…"), said)
    }

    /** TalkBack never finds the sentence of the one before under the words of the next. */
    @Test fun untilItIsHeardThereIsNoSentenceOfTheOneBefore() {
        turns.show(toast("One"))
        floor.take(1.seconds)
        turns.show(toast("Two"))
        assertNull(paper.sentence)
        later.pass(1.seconds)
        assertEquals("Two", paper.sentence)
    }

    @Test fun onceGoneNothingOfItIsKept() {
        turns.show(toast(button = true))
        rest()
        assertFalse(paper.isCleared)
        turns.escape()
        assertFalse("it still shows", paper.isCleared)
        rest()
        assertTrue(paper.isCleared)
        assertNull(paper.sentence)
        assertNull(turns.met)
        assertNull(turns.toast)
    }

    // --- Its time ---

    /** With TalkBack its time begins when it is heard, not while a message is still being read. */
    @Test fun readAloudItsTimeBeginsWithItsWords() {
        isRead = true
        floor.take(6.seconds)
        turns.show(toast(button = true))
        later.pass(6.seconds)
        assertEquals(listOf("Tab closed"), said)
        later.pass(4.seconds - 1.milliseconds)
        assertTrue(turns.isShowing)
        later.pass(1.milliseconds)
        assertFalse(turns.isShowing)
    }

    /** Without it the words are on the screen from the start. */
    @Test fun notReadAloudItsTimeBeginsAtOnce() {
        floor.take(1.seconds)
        turns.show(toast())
        later.pass(4.seconds)
        assertEquals(listOf("Tab closed"), said)
        assertFalse(turns.isShowing)
    }

    /** TalkBack stands on it: the person is reading it, or about to press its button. */
    @Test fun itWaitsWhileTalkBackIsOnIt() {
        turns.show(toast(button = true))
        turns.isFocused = true
        later.pass(60.seconds)
        assertTrue(turns.isShowing)
        turns.isFocused = false
        later.pass(4.seconds)
        assertFalse(turns.isShowing)
        rest()
        turns.show(toast())
        turns.isFocused = true
        turns.hide(animated = false)
        turns.show(toast())
        later.pass(4.seconds)
        assertFalse("a focus went with its toast", turns.isShowing)
    }

    /** The app went to the background: nothing counts down, nothing is felt there, and what waits stays until somebody can see it. */
    @Test fun inTheBackgroundItWaits() {
        val queue = ToastQueue(turns, { (stage.time / 1_000_000).milliseconds })
        turns.didLeave = { queue.goOn(isCovered = false, isSearchOpen = false) }
        queue.show(isCovered = true) { turns.show(toast("Next", haptic = HapticKind.Tap)) }
        turns.show(toast("One", id = "one"))
        rest()
        said.clear()
        turns.isSeen = false
        stage.isShown = false
        later.pass(60.seconds)
        assertEquals("One", turns.message)
        turns.remove("one")
        assertFalse(turns.isOnScreen)
        queue.goOn(isCovered = false, isSearchOpen = false)
        assertFalse("the next waits too", turns.isOnScreen || queue.isFree)
        stage.isShown = true
        turns.isSeen = true
        assertEquals("Next", turns.message)
        assertEquals(listOf("felt Tap", "Next"), said)
        later.pass(4.seconds)
        assertFalse(turns.isShowing)
    }

    /** A download ends while nobody looks. */
    @Test fun oneThatComesInTheBackgroundBeginsWhenItIsSeen() {
        turns.isSeen = false
        turns.show(toast(haptic = HapticKind.Tap))
        later.pass(60.seconds)
        assertTrue(turns.isShowing)
        assertEquals(emptyList<String>(), said)
        turns.isSeen = true
        assertEquals(listOf("felt Tap", "Tab closed"), said)
        turns.isSeen = false
        later.pass(60.seconds)
        turns.isSeen = true
        assertEquals("heard once", 2, said.size)
        later.pass(4.seconds)
        assertFalse("its whole time", turns.isShowing)
    }

    @Test fun oneThatWaitsForItsTurnToSpeakIsSilentInTheBackground() {
        floor.take(1.seconds)
        turns.show(toast())
        turns.isSeen = false
        later.pass(5.seconds)
        assertEquals(emptyList<String>(), said)
        turns.isSeen = true
        assertEquals(listOf("Tab closed"), said)
    }
}
