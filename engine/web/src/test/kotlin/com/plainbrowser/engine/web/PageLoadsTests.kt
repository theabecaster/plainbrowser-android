package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageLoadsTests {
    private val loads = PageLoads<String, String>()

    /** A page that is there and read to its end. */
    private fun first() {
        loads.asked("https://a/")
        loads.started("one")
        loads.committed("one", "https://a/", "page a")
        loads.read("page a")
    }

    @Test fun aNewViewHasNoAddress() {
        assertEquals(null, loads.address)
        assertFalse(loads.isLoading)
    }

    @Test fun aLoadOfTheAppShowsItsAddressAtOnce() {
        first()
        loads.asked("https://b/")
        assertEquals("https://b/" to true, loads.address to loads.isLoading)
        loads.started("two")
        assertEquals("https://b/" to true, loads.address to loads.isLoading)
        loads.committed("two", "https://b/home", "page b")
        assertEquals("https://b/home" to true, loads.address to loads.isLoading)
        loads.read("page b")
        assertEquals("https://b/home" to false, loads.address to loads.isLoading)
    }

    /** The way to a file took it away from a page that was still reading. */
    @Test fun aPageThatIsStoppedOnTheWayToNothingLoadsNoMore() {
        loads.asked("https://a/")
        loads.started("one")
        loads.committed("one", "https://a/", "page a")
        assertTrue(loads.isLoading)
        loads.pageStops()
        loads.started("two", isByApp = false)
        assertTrue(loads.isLoading)
        loads.ended("two")
        assertEquals("https://a/" to false, loads.address to loads.isLoading)
    }

    /** A server that asks for a password asks for this page or for the next one, and an address that Plain only shows is neither. */
    @Test fun thePageThatIsThereKeepsItsAddress() {
        loads.asked("http://a/")
        assertEquals(null, loads.addressOfPage)
        first()
        loads.asked("http://b/")
        assertEquals("https://a/", loads.addressOfPage)
    }

    /** Back, while a rule still thinks about the address that was typed. */
    @Test fun aLoadThatNeverBeganIsCalledOff() {
        first()
        loads.asked("https://b/")
        assertTrue(loads.calledOff())
        assertEquals("https://a/" to false, loads.address to loads.isLoading)
        loads.started("back", isByApp = false)
        loads.committed("back", "https://z/", null)
        loads.asked("https://b/")
        loads.started("two")
        assertFalse(loads.calledOff(), "it has begun, and another one ends it")
        assertEquals("https://b/" to true, loads.address to loads.isLoading)
    }

    /** Https has failed it. In the clear it is the same load, and there is one end. */
    @Test fun aLoadThatGoesOnInAnotherWayEndsOnce() {
        first()
        loads.started("over https")
        loads.goesOn("over https")
        assertTrue(loads.isLoading)
        loads.started("in the clear")
        loads.ended("in the clear")
        assertFalse(loads.isLoading)
    }

    @Test fun aLinkShowsItsAddressOnceThePageIsThere() {
        first()
        loads.started("two")
        assertEquals("https://a/" to true, loads.address to loads.isLoading)
        loads.committed("two", "https://b/", "page b")
        assertEquals("https://b/", loads.address)
    }

    @Test fun onlyALoadThatWasNotAskedForIsNew() {
        loads.asked("https://a/")
        assertFalse(loads.started("one"), "it began when it was asked for")
        assertFalse(loads.started("a step inside", isInside = true))
        assertTrue(loads.started("a link"))
        loads.asked("https://b/")
        assertTrue(loads.started("a link of the page before", isByApp = false))
        assertFalse(loads.started("two"))
    }

    @Test fun aLinkAfterALoadOfTheAppTakesItsAddressAway() {
        first()
        loads.asked("https://b/")
        loads.started("two")
        loads.started("three")
        assertEquals("https://a/" to true, loads.address to loads.isLoading)
    }

    @Test fun aLoadWithNothingLeavesThePage() {
        first()
        loads.asked("https://b/")
        loads.started("two")
        loads.ended("two")
        assertEquals("https://a/" to false, loads.address to loads.isLoading)
    }

    @Test fun theEndOfAnOlderLoadIsNotTheEndOfTheNewOne() {
        first()
        loads.started("two")
        loads.asked("https://c/")
        loads.ended("two")
        assertEquals("https://c/" to true, loads.address to loads.isLoading)
        loads.started("three")
        loads.ended("two")
        assertEquals("https://c/" to true, loads.address to loads.isLoading)
    }

    @Test fun aPageThatComesWhileTheNextIsOnItsWay() {
        first()
        loads.started("two")
        loads.asked("https://c/")
        loads.started("three")
        loads.committed("two", "https://b/", "page b")
        loads.read("page b")
        assertEquals("https://c/" to true, loads.address to loads.isLoading)
        loads.ended("three")
        assertEquals("https://b/" to false, loads.address to loads.isLoading)
    }

    @Test fun theLastWordOfThePageBeforeIsNotThisOnes() {
        first()
        loads.started("two")
        loads.committed("two", "https://b/", "page b")
        loads.read("page a")
        assertTrue(loads.isLoading)
    }

    /** From the engine's cache for Back: it was read before it went to sleep, and nobody says so again. */
    @Test fun aPageThatComesBackAsItWasIsRead() {
        first()
        loads.started("two")
        loads.committed("two", "https://b/", "page b")
        loads.started("back")
        loads.committed("back", "https://a/", "page a")
        assertEquals("https://a/" to false, loads.address to loads.isLoading)
        loads.started("forward")
        loads.committed("forward", "https://b/", "page b")
        assertTrue(loads.isLoading, "it was left before everything on it was there")
    }

    @Test fun aPageThatWasStoppedComesBackStopped() {
        loads.started("one")
        loads.committed("one", "https://a/", "page a")
        loads.stopped()
        loads.started("two")
        loads.committed("two", "https://b/", "page b")
        loads.started("back")
        loads.committed("back", "https://a/", "page a")
        assertFalse(loads.isLoading)
    }

    @Test fun aPageThatIsGoneIsNotRemembered() {
        first()
        loads.started("two")
        loads.committed("two", "https://b/", "page b")
        loads.gone("page a")
        loads.started("back")
        loads.committed("back", "https://a/", "page a")
        assertTrue(loads.isLoading)
    }

    @Test fun aMoveInsideThePageLoadsNothing() {
        first()
        loads.started("in", isByApp = false, isInside = true)
        loads.moved("in", "https://a/#part")
        assertEquals("https://a/#part" to false, loads.address to loads.isLoading)
    }

    @Test fun aLoadThatStaysInThePageEndsWithTheMove() {
        first()
        loads.asked("https://a/#part")
        assertTrue(loads.isOnItsWay)
        loads.started("in", isInside = true)
        loads.moved("in", "https://a/#part")
        assertEquals("https://a/#part" to false, loads.address to loads.isLoading)
        assertFalse(loads.isOnItsWay)
        loads.started("page", isByApp = false, isInside = true)
        loads.moved("page", "https://a/#other")
        assertEquals("https://a/#other" to false, loads.address to loads.isLoading)
    }

    @Test fun aMoveIsNotTheEndOfWhatWasAskedForSince() {
        first()
        loads.asked("https://a/#part")
        loads.started("in", isInside = true)
        loads.asked("https://b/")
        loads.moved("in", "https://a/#part")
        assertEquals("https://b/" to true, loads.address to loads.isLoading)
    }

    @Test fun thePagesOwnMoveIsNotTheLoadThatWasAskedFor() {
        first()
        loads.asked("https://b/")
        loads.started("in", isByApp = false, isInside = true)
        loads.moved("in", "https://a/#part")
        assertEquals("https://b/" to true, loads.address to loads.isLoading)
        loads.started("link", isByApp = false)
        loads.ended("link")
        assertEquals("https://b/" to true, loads.address to loads.isLoading)
        loads.started("two")
        loads.ended("two")
        assertEquals("https://a/#part" to false, loads.address to loads.isLoading)
    }

    @Test fun aLoadIsOnItsWayUntilItsPageIsThere() {
        assertFalse(loads.isOnItsWay)
        loads.asked("https://a/")
        loads.started("one")
        assertTrue(loads.isOnItsWay)
        loads.committed("one", "https://a/", "page a")
        assertFalse(loads.isOnItsWay)
        loads.started("link", isByApp = false)
        assertFalse(loads.isOnItsWay)
    }

    @Test fun stopEndsItAndLeavesThePage() {
        first()
        loads.asked("https://b/")
        loads.started("two")
        loads.stopped()
        assertEquals("https://a/" to false, loads.address to loads.isLoading)
        loads.started("three")
        loads.committed("three", "https://c/", "page c")
        loads.stopped()
        assertEquals("https://c/" to false, loads.address to loads.isLoading)
    }

    /** The engine may have its page in hand by then: it comes, and nobody ever says that it is whole. */
    @Test fun aPageThatComesAfterItsStopLoadsNoMore() {
        first()
        loads.asked("https://b/")
        loads.started("two")
        loads.engineStops()
        loads.stopped()
        loads.committed("two", "https://b/", "page b")
        assertEquals("https://b/" to false, loads.address to loads.isLoading)
        loads.started("three", isByApp = false)
        loads.committed("three", "https://c/", "page c")
        assertTrue(loads.isLoading, "the next one is not stopped")
        loads.started("back", isByApp = false)
        loads.committed("back", "https://b/", "page b")
        assertFalse(loads.isLoading, "nor does it when the engine brings it back")
    }

    /** A link of the page was refused before, and nothing counted as loading since. */
    @Test fun aStopEndsWhatARefusalLeftUnderWay() {
        first()
        loads.asked("https://b/")
        loads.started("two")
        loads.stopped()
        loads.engineStops()
        loads.stopped()
        loads.committed("two", "https://b/", "page b")
        assertFalse(loads.isLoading, "the engine says no more of it")
    }

    /** The rules have refused a link of the page while another one is on its way. */
    @Test fun aPageThatNobodyStoppedLoadsToItsEnd() {
        first()
        loads.asked("https://b/")
        loads.started("two")
        loads.stopped()
        loads.committed("two", "https://b/", "page b")
        assertTrue(loads.isLoading)
        loads.read("page b")
        assertFalse(loads.isLoading)
    }

    /** What is asked for after the Stop goes on, whatever comes of the load before. */
    @Test fun aStopEndsNoLaterLoad() {
        first()
        loads.asked("https://b/")
        loads.started("two")
        loads.stopped()
        loads.asked("https://c/")
        loads.committed("two", "https://b/", "page b")
        assertEquals("https://c/" to true, loads.address to loads.isLoading)
    }

    @Test fun aWindowLoadsBeforeAnybodyKnowsWhereTo() {
        loads.opens()
        assertEquals(null to true, loads.address to loads.isLoading)
        loads.started("one", isByApp = false)
        loads.opened()
        assertEquals(null to true, loads.address to loads.isLoading)
        loads.committed("one", "https://b/", "page b")
        loads.read("page b")
        assertEquals("https://b/" to false, loads.address to loads.isLoading)
    }

    @Test fun aWindowThatSetsOutForNowhereIsEmpty() {
        loads.opens()
        loads.opened()
        assertEquals("about:blank" to false, loads.address to loads.isLoading)
        loads.started("one", isByApp = false)
        assertEquals("about:blank" to true, loads.address to loads.isLoading)
    }

    @Test fun aWindowThatIsStoppedHasNothing() {
        loads.opens()
        loads.stopped()
        loads.opened()
        assertEquals(null to false, loads.address to loads.isLoading)
    }

    /** The engine's error page stays after all, and was the end of what was to take its place. */
    @Test fun anEndThatWasToldIsNoNews() {
        loads.settled("two")
        assertTrue(loads.isNews("one"))
        assertFalse(loads.isNews("two"))
        assertTrue(loads.isNews("two"), "the engine ends each once")
    }
}
