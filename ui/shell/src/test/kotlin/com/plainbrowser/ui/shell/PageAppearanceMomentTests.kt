package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.DarkPagesPage
import com.plainbrowser.core.browsercore.DarkPagesSuggestion
import com.plainbrowser.core.browsercore.DarkPagesSuggestionRecord
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.ui.shell.PageAppearanceCard.Outcome
import java.util.UUID
import kotlin.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the suggestion of a page appearance shows. */
class PageAppearanceMomentTests {
    private class Phone : PageAppearanceMoment.Host {
        override var record = DarkPagesSuggestionRecord(session = 1)
        override var areSettingsLoaded = true
        override var isBarShowing = true
        override var isBusy = false
        override var isPageCovered = false
        override var isMenuOpen = false
        /** The card: it goes with its offer. */
        var offer: PageAppearanceOffer? = null
        val shown get() = offer?.theme
        var hasRoom = true
        var times = 0
        var default: PageAppearance? = null
        var waiting: (() -> Unit)? = null

        override fun after(time: Duration, run: () -> Unit): () -> Unit {
            assertEquals(FixedChoices.darkPagesSuggestionDelay, time)
            waiting = run
            return { waiting = null }
        }
        override fun show(offer: PageAppearanceOffer): Boolean {
            if (!hasRoom) return false
            check(this.offer == null) { "there is one" }
            this.offer = offer
            offer.left = { this.offer = null }
            times++
            return true
        }
        override fun makeDefault(theme: PageAppearance) { default = theme }

        /** The moment comes, if one is awaited. */
        fun wait() = waiting.also { waiting = null }?.invoke()
    }

    private val phone = Phone()
    private val moment = PageAppearanceMoment(phone)
    private val page = PageAppearanceMoment.Page("https://a.example/", "a.example", "1", DarkPagesPage.Available, PageAppearance.Dark)
    private val other = page.copy(address = "https://b.example/", site = "b.example", document = "2")

    @Test fun aPageThatCouldBeDarkGetsItsMoment() {
        moment.changed(page)
        assertNull("not at once", phone.shown)
        phone.wait()
        assertEquals(PageAppearance.Dark, phone.shown)
        assertEquals("counted as it shows", DarkPagesSuggestion.Ignored("a.example", 1), phone.record.state)
    }

    @Test fun whatIsToldTwiceAsksOnce() {
        moment.changed(page)
        phone.wait()
        moment.changed(page.copy(hasDefault = false))
        phone.wait()
        assertEquals(1, phone.times)
        assertEquals("and the card stays", PageAppearance.Dark, phone.shown)
    }

    @Test fun aChangeThatIsNoOtherPageLeavesTheMomentItsTime() {
        moment.changed(page)
        val first = phone.waiting
        moment.changed(page.copy(hasDefault = false))
        assertSame("the two seconds do not begin again", first, phone.waiting)
    }

    @Test fun thePageIsJudgedLater() {
        moment.changed(page.copy(state = DarkPagesPage.None))
        phone.wait()
        assertNull(phone.shown)
        moment.changed(page)
        phone.wait()
        assertEquals(PageAppearance.Dark, phone.shown)
    }

    @Test fun anotherPageTakesTheCardAndTheMoment() {
        moment.changed(page)
        phone.wait()
        moment.changed(other)
        assertNull("it goes with its page", phone.shown)
        phone.wait()
        assertNull("once in a session", phone.shown)
        phone.record = phone.record.beginSession()
        moment.changed(page)
        phone.wait()
        assertNull("not on the site it was ignored on", phone.shown)
        moment.changed(other)
        moment.changed(null)
        phone.wait()
        assertNull("its page left before its moment", phone.shown)
        moment.changed(other)
        phone.wait()
        assertEquals(PageAppearance.Dark, phone.shown)
    }

    /** Its moment was on its way while the history went, and with it the notes: only a page that is open then is noted. */
    @Test fun aPageThatHasClosedNotesNothing() {
        for (after in listOf(null, other.copy(state = DarkPagesPage.None))) {
            phone.record = DarkPagesSuggestionRecord(session = 1)
            moment.changed(page)
            val late = phone.waiting!!
            phone.record = phone.record.withoutSite()
            moment.changed(after)
            phone.wait()
            late()
            assertNull(phone.shown)
            assertEquals(DarkPagesSuggestion.NeverAsked, phone.record.state)
        }
        moment.changed(page)
        phone.record = phone.record.withoutSite()
        phone.wait()
        assertEquals("the page that is open", DarkPagesSuggestion.Ignored("a.example", 1), phone.record.state)
    }

    @Test fun aReloadIsAnotherPageFromItsStart() {
        moment.changed(page)
        phone.wait()
        moment.changed(page.copy(isLoading = true))
        assertNull(phone.shown)
    }

    @Test fun whateverIsInTheWayAtTheMomentEndsIt() {
        val ways = listOf<Pair<String, () -> Unit>>(
            "something is up" to { phone.isBusy = true }, "the bar is away" to { phone.isBarShowing = false }, "the settings are not read" to { phone.areSettingsLoaded = false },
            "the page loads" to { moment.changed(page.copy(isLoading = true)) }, "a default is there" to { moment.changed(page.copy(hasDefault = true)) },
            "a post stands there" to { moment.changed(page.copy(showsPost = true)) }, "the page is dark now" to { moment.changed(page.copy(state = DarkPagesPage.Converted)) },
        )
        for ((what, comes) in ways) {
            moment.changed(null)
            phone.isBusy = false; phone.isBarShowing = true; phone.areSettingsLoaded = true
            moment.changed(page)
            comes()
            phone.wait()
            assertNull(what, phone.shown)
            assertEquals("$what: not counted", DarkPagesSuggestion.NeverAsked, phone.record.state)
        }
    }

    @Test fun neverInAPrivateTabNorWithoutASite() {
        moment.changed(page.copy(isPrivate = true))
        assertNull("nothing is even awaited", phone.waiting)
        moment.changed(page.copy(site = null, document = "3"))
        phone.wait()
        assertNull(phone.shown)
    }

    @Test fun aMenuHoldsTheMoment() {
        moment.changed(page)
        phone.isMenuOpen = true
        phone.wait()
        assertNull(phone.shown)
        phone.isMenuOpen = false
        moment.menuClosed()
        assertNull("its whole moment again", phone.shown)
        phone.wait()
        assertEquals(PageAppearance.Dark, phone.shown)
    }

    @Test fun whatCoversThePageHoldsTheMoment() {
        moment.changed(page)
        phone.isPageCovered = true
        moment.coverChanged()
        phone.wait()
        assertNull(phone.shown)
        phone.isPageCovered = false
        moment.coverChanged()
        phone.wait()
        assertEquals(PageAppearance.Dark, phone.shown)
        phone.isPageCovered = true
        moment.coverChanged()
        assertNull("a card that is up goes", phone.shown)
        phone.isPageCovered = false
        moment.coverChanged()
        phone.wait()
        assertEquals("and was counted", 1, phone.times)
    }

    /** The moment may come between the cover and the word of it. */
    @Test fun whatCoversThePageUnannouncedHoldsTheMomentToo() {
        moment.changed(page)
        phone.isPageCovered = true
        phone.wait()
        assertNull(phone.shown)
        assertEquals("not counted", DarkPagesSuggestion.NeverAsked, phone.record.state)
        phone.isPageCovered = false
        moment.coverChanged()
        phone.wait()
        assertEquals(PageAppearance.Dark, phone.shown)
    }

    @Test fun noThanksIsAnAnswer() {
        moment.changed(page)
        phone.wait()
        phone.offer!!.end(Outcome.NoThanks)
        assertEquals(DarkPagesSuggestion.Declined to null, phone.record.state to phone.default)
    }

    @Test fun whatComesAfterTheEndDoesNothing() {
        moment.changed(page)
        phone.wait()
        val offer = phone.offer!!
        offer.end(Outcome.TimedOut)
        offer.end(Outcome.TurnOn)
        assertEquals(DarkPagesSuggestion.Ignored("a.example", 1) to null, phone.record.state to phone.default)
    }

    @Test fun oneWithoutRoomIsNotCounted() {
        phone.hasRoom = false
        moment.changed(page)
        phone.wait()
        assertEquals(DarkPagesSuggestion.NeverAsked, phone.record.state)
        phone.hasRoom = true
        moment.changed(other)
        phone.wait()
        assertEquals(PageAppearance.Dark, phone.shown)
    }

    @Test fun oneThatIsNoLongerWantedGoes() {
        val ways = listOf(
            "a default was set elsewhere" to page.copy(hasDefault = true), "other colors" to page.copy(theme = PageAppearance.Light), "another tab" to page.copy(tab = UUID(0, 1)),
            "another profile" to page.copy(profile = UUID(0, 1)), "a private window" to page.copy(isPrivate = true),
        )
        for ((what, next) in ways) {
            phone.record = DarkPagesSuggestionRecord(session = 1)
            moment.changed(null)
            moment.changed(page)
            phone.wait()
            val offer = phone.offer!!
            moment.changed(next)
            assertNull(what, phone.shown)
            offer.end(Outcome.TurnOn)
            assertEquals(what, DarkPagesSuggestion.Ignored("a.example", 1) to null, phone.record.state to phone.default)
        }
    }

    /** Every order of five steps: each offer ends once, and only an answer that comes while it is on the screen counts. */
    @Test fun whateverTheOrderAnOfferEndsOnce() {
        val steps = listOf("show", "turn on", "no thanks", "time", "another page", "detach")
        var walks = 0
        var answers = 0
        fun walk(order: List<String>) {
            walks++
            val phone = Phone()
            val moment = PageAppearanceMoment(phone)
            var last: PageAppearanceOffer? = null
            var expected: DarkPagesSuggestion = DarkPagesSuggestion.NeverAsked
            var default: PageAppearance? = null
            var documents = 0
            for (step in order) {
                val isUp = phone.offer != null
                when (step) {
                    "show" -> {
                        documents++
                        moment.changed(page.copy(document = "$documents"))
                        phone.wait()
                        phone.offer?.let { last = it; expected = DarkPagesSuggestion.Ignored("a.example", 1) }
                    }
                    "turn on" -> { last?.end(Outcome.TurnOn); if (isUp) { expected = DarkPagesSuggestion.Accepted; default = PageAppearance.Dark; answers++ } }
                    "no thanks" -> { last?.end(Outcome.NoThanks); if (isUp) { expected = DarkPagesSuggestion.Declined; answers++ } }
                    "time" -> last?.end(Outcome.TimedOut)
                    "another page" -> { documents++; moment.changed(other.copy(document = "$documents", state = DarkPagesPage.None)) }
                    "detach" -> last?.end(Outcome.Hidden)
                }
                assertEquals("$order at $step", expected to default, phone.record.state to phone.default)
                if (step != "show") assertNull("$order at $step", phone.offer)
            }
            assertTrue("$order", phone.times <= 1)
        }
        fun orders(before: List<String>) { if (before.size == 5) walk(before) else for (step in steps) orders(before + step) }
        orders(emptyList())
        assertEquals(7776, walks)
        assertTrue("$answers answers", answers > 1000)
    }

    @Test fun anAnswerIsFinal() {
        moment.changed(page)
        phone.wait()
        phone.offer!!.end(Outcome.TurnOn)
        assertEquals(DarkPagesSuggestion.Accepted to PageAppearance.Dark, phone.record.state to phone.default)
        phone.record = phone.record.beginSession()
        moment.changed(other)
        phone.wait()
        assertEquals(1, phone.times)
    }

    /** Turned back halfway the card goes on from where it is seen. */
    @Test fun theCardTurnsWithoutAJump() {
        val slide = CardSlide()
        slide.turn(0.0, toInk = 1.0, to = 0.0)
        assertEquals(listOf(12.0, 6.0, 0.0), listOf(0.0, 0.5, 1.0).map(slide::at))
        slide.turn(0.25, toInk = 0.0, to = CardSlide.LEAVING)
        assertEquals("where it was", 9.0, slide.at(0.25), 1e-9)
        assertEquals(CardSlide.LEAVING, slide.at(0.0), 1e-9)
        val before = slide.at(0.1)
        slide.turn(0.1, toInk = 1.0, to = 0.0)
        assertEquals("and back again", before, slide.at(0.1), 1e-9)
        assertEquals(0.0, slide.at(1.0), 1e-9)
    }
}
