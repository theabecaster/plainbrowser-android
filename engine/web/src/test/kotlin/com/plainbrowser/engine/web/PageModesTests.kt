package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageModesTests {
    private val desktop = hashSetOf<String>()
    private val turns = mutableListOf<Boolean>()
    private val modes = PageModes<String>({ address -> if (address.startsWith("http")) desktop.any { address.startsWith(it) } else null }, { isDesktop, _ -> turns += isDesktop })

    private var way: Set<String?>? = null
    private fun comes(address: String, page: String = address, mayComeAgain: Boolean = true, isForm: Boolean = false, isStep: Boolean = false): Boolean {
        way = modes.committed(address, page, mayComeAgain, isForm, isStep)
        return way != null
    }
    private fun again(address: String) = modes.again(address, way!!)
    private fun loads(address: String): Boolean {
        modes.before(address)
        return comes(address)
    }

    @Test fun aSiteWithoutAChoiceIsAskedAsAPhone() {
        assertFalse(loads(PHONES))
        assertEquals(emptyList<Boolean>(), turns)
        assertFalse(modes.showsDesktop)
    }

    @Test fun theModeIsTurnedBeforeTheLoadAndOnlyWhereItIsAnother() {
        desktop += WIDE
        modes.before(WIDE)
        assertEquals(listOf(true), turns, "before anything has come")
        assertFalse(comes(WIDE), "it came as it was to")
        assertTrue(modes.showsDesktop)
        assertFalse(loads("$WIDE/2"))
        assertEquals(listOf(true), turns)
        assertFalse(loads(PHONES))
        assertEquals(listOf(true, false), turns)
        assertFalse(modes.showsDesktop)
    }

    @Test fun aLinkFitsOrNot() {
        desktop += WIDE
        loads(PHONES)
        assertTrue(modes.fits("$PHONES/2"))
        assertFalse(modes.fits(WIDE))
        assertTrue(modes.fits("about:blank"), "what has no site comes as the view asks now")
        loads(WIDE)
        assertTrue(modes.fits("about:blank"))
        assertFalse(modes.fits(PHONES))
    }

    @Test fun aLoadThatCameToNothingLeavesThePageItsOwnMode() {
        desktop += WIDE
        loads(PHONES)
        modes.before(WIDE)
        assertFalse(modes.showsDesktop, "the page there is still the phone's")
        modes.rests()
        assertEquals(listOf(true, false), turns)
        modes.rests()
        assertEquals(listOf(true, false), turns, "once")
    }

    @Test fun withoutAPageThereIsNothingToGoBackTo() {
        desktop += WIDE
        modes.before(WIDE)
        modes.rests()
        assertEquals(listOf(true), turns)
        assertTrue(modes.asksDesktop(WIDE) && !modes.asksDesktop(PHONES))
        assertTrue(modes.showsDesktop, "what the switch beside a page that failed says")
    }

    @Test fun aPageThatCameInTheWrongModeComesAgain() {
        desktop += WIDE
        modes.before(PHONES)
        assertTrue(comes(WIDE), "sent on from another site")
        again(WIDE)
        assertEquals(listOf(true), turns)
        assertFalse(comes(WIDE, "again"))
        modes.before(WIDE)
        assertTrue(comes(PHONES), "and the other way round")
    }

    @Test fun aFormsPageStays() {
        desktop += WIDE
        loads(PHONES)
        assertFalse(comes(WIDE, mayComeAgain = false), "an error page")
        assertFalse(comes(WIDE, "answer", isForm = true))
        assertFalse(modes.showsDesktop)
        modes.rests()
        assertEquals(emptyList<Boolean>(), turns, "what it asks for goes out as it did")
        modes.reloads(WIDE, sendsForm = false)
        assertEquals(emptyList<Boolean>(), turns, "the form does not go out again, so its page stays as it is")
        loads(PHONES)
        modes.reloads(PHONES, sendsForm = false)
        modes.before(WIDE)
        assertEquals(listOf(true), turns, "a step to where it was is a load like others")
        modes.rests()
        assertFalse(comes(WIDE, "answer"), "the same page")
        modes.gone("answer")
        modes.reloads(WIDE, sendsForm = false)
        assertEquals(listOf(true, false, true), turns)
    }

    @Test fun aFormThatIsSentAgainGoesOutInTheModeOfItsSite() {
        desktop += WIDE
        loads(PHONES)
        assertFalse(comes(WIDE, "answer", isForm = true))
        modes.reloads(WIDE, sendsForm = true)
        assertEquals(listOf(true), turns)
        assertFalse(comes(WIDE, "its answer", isForm = true))
        assertTrue(modes.showsDesktop)
    }

    @Test fun noPageComesAgainTwice() {
        desktop += WIDE
        modes.before(PHONES)
        assertTrue(comes(WIDE))
        again(WIDE)
        assertTrue(comes(PHONES, "sent back"), "another site has its own mode")
        again(PHONES)
        assertFalse(comes(WIDE, "and sent on once more"))
        assertFalse(modes.showsDesktop)
        assertTrue(comes(WIDE, "the page's own step back"), "another way")
    }

    @Test fun aPageThatWasToComeAgainMayDoSoLater() {
        desktop += WIDE
        modes.before(PHONES)
        assertTrue(comes(WIDE))
        again(WIDE)
        modes.before(PHONES)
        assertTrue(comes(WIDE, "the one before never came"))
        again(WIDE)
        modes.rests()
        assertTrue(comes(WIDE, "of a form's answer, which nobody tells of"))
    }

    @Test fun aWayIsHandedOnThoughNothingIsOnItsWayBetween() {
        desktop += WIDE
        modes.before(PHONES)
        assertTrue(comes(WIDE))
        modes.rests()
        again(WIDE)
        assertTrue(comes(PHONES, "sent back"))
        modes.rests()
        again(PHONES)
        assertFalse(comes(WIDE, "and sent on"))
    }

    @Test fun theWindowOfAPageBeginsAsThatPage() {
        modes.begins(isDesktop = true)
        assertEquals(listOf(true), turns)
        desktop += WIDE
        assertTrue(modes.fits(WIDE))
    }

    @Test fun theHostThatADesktopIsSentToKeepsTheMode() {
        desktop += "https://m.shop.example.com"
        modes.before("https://m.shop.example.com/a")
        assertFalse(comes("https://www.example.com/a"))
        assertTrue(modes.showsDesktop)
        modes.before("https://www.example.com/a")
        assertTrue(comes("https://m.shop.example.com/a", "phone"), "a phone's page is not what the person chose for that host")
        modes.before("https://m.shop.example.com/a")
        assertTrue(comes("https://another.test/"), "another site")
        modes.before("https://m.shop.example.com/a")
        assertTrue(comes("https://www.example.com/b", "a step past it", isStep = true))
        modes.leads("https://m.shop.example.com/b")
        assertFalse(comes("https://example.com/b", "by a link"))
        loads("https://www.example.com/c")
        desktop += "https://www.example.com"
        modes.before("https://m.shop.example.com/c")
        assertTrue(comes("https://www.example.com/c"), "a phone's page that was kept")
    }

    @Test fun aPageOfTheCacheIsKnownByHowItCame() {
        loads(PHONES)
        desktop += WIDE
        loads(WIDE)
        assertFalse(comes(PHONES), "the page's own step back, with the agent of the other")
        assertFalse(modes.showsDesktop)
        modes.rests()
        assertEquals(listOf(true, false), turns)
        modes.gone(WIDE)
        assertTrue(comes(WIDE), "gone and come anew, as a phone's")
    }

    @Test fun aChoiceMadeSinceCountsForAPageThatComesBack() {
        loads(PHONES)
        loads("https://third.test/")
        desktop += PHONES
        assertTrue(comes(PHONES))
    }

    private companion object {
        const val PHONES = "https://phones.test"
        const val WIDE = "https://wide.test"
    }
}
