package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a sheet rests and where it goes from a finger, in pixels from the window's top. A window 1000 high, the sheet's room from 100 down, density 1. */
class SheetStopsTests {
    private val both = SheetStops(window = 1000f, top = 100f, kinds = listOf(SheetStop.Medium, SheetStop.Large), content = null, density = 1f)
    private val fitted = SheetStops(window = 1000f, top = 100f, kinds = listOf(SheetStop.Fitted), content = 300f, density = 1f)

    @Test fun itsStops() {
        assertEquals(listOf(500f, 100f), listOf(SheetStop.Medium, SheetStop.Large).map(both::place))
        assertEquals(700f, fitted.place(SheetStop.Fitted), 0f)
        assertEquals("no higher than its room", 100f, SheetStops(1000f, 100f, listOf(SheetStop.Fitted), 5000f, 1f).place(SheetStop.Fitted), 0f)
        assertEquals("the view is as high as its highest stop", 900f, both.height, 0f)
        assertEquals(300f, fitted.height, 0f)
    }

    /** Between two pixels every line and letter in it would be blurred. */
    @Test fun itRestsOnAWholePixel() {
        val uneven = SheetStops(window = 1001f, top = 100.25f, kinds = listOf(SheetStop.Medium, SheetStop.Large), content = null, density = 2.625f)
        assertEquals(listOf(501f, 100f), listOf(SheetStop.Medium, SheetStop.Large).map(uneven::place))
        assertEquals(901f, uneven.height, 0f)
        assertEquals("a card", 100f, SheetStops(1001f, 100.25f, listOf(SheetStop.Large), 300f, 2.625f, isCard = true).place(SheetStop.Large), 0f)
    }

    @Test fun aSlowReleaseGoesToTheNearestStop() {
        assertEquals(SheetStop.Medium, both.release(at = 480f, speed = 0f, canClose = true))
        assertEquals(SheetStop.Large, both.release(at = 250f, speed = 0f, canClose = true))
        assertEquals("under the lowest stop it comes back up to half way", SheetStop.Medium, both.release(at = 740f, speed = 0f, canClose = true))
        assertNull("past half way it closes", both.release(at = 760f, speed = 0f, canClose = true))
    }

    @Test fun aFlickGoesTheWayItWent() {
        assertEquals(SheetStop.Large, both.release(at = 480f, speed = -900f, canClose = true))
        assertEquals("one stop at a time", SheetStop.Medium, both.release(at = 120f, speed = 1500f, canClose = true))
        assertNull(both.release(at = 520f, speed = 1500f, canClose = true))
        assertEquals("up from under the lowest", SheetStop.Medium, both.release(at = 760f, speed = -900f, canClose = true))
        assertEquals("up from past the highest", SheetStop.Large, both.release(at = 60f, speed = -900f, canClose = true))
        assertNull("a slow finger is no flick", both.release(at = 760f, speed = -100f, canClose = true))
    }

    @Test fun aStrongPullFromTheTopClosesIt() = assertNull(both.release(at = 300f, speed = 6000f, canClose = true))

    @Test fun oneThatMayNotCloseComesBack() {
        assertEquals(SheetStop.Fitted, fitted.release(at = 990f, speed = 9000f, canClose = false))
        assertEquals(SheetStop.Medium, both.release(at = 300f, speed = 6000f, canClose = false))
    }

    @Test fun pastItsEndsItFollowsLessAndLess() {
        assertEquals("up to its highest stop it is the finger's", 100f, both.follow(100f, canClose = true), 0f)
        val little = 100f - both.follow(60f, canClose = true)
        val much = 100f - both.follow(-300f, canClose = true)
        assertTrue("$little", little in 1f..30f)
        assertTrue("$much", much > little && much < 100f)
        assertEquals("downward it is the finger's", 900f, both.follow(900f, canClose = true), 0f)
        assertTrue("one that may not close resists", both.follow(900f, canClose = false) < 700f)
    }

    private val floating = SheetStops(window = 1000f, top = 100f, kinds = listOf(SheetStop.Fitted), content = 300f, density = 1f, form = SheetForm.Floating, gap = 8f)

    @Test fun aFloatingOneRestsOverItsGap() {
        assertEquals(692f, floating.place(SheetStop.Fitted), 0f)
        assertEquals("its paper ends over the gap", 300f, floating.height, 0f)
        assertEquals("no higher than its room", 892f, SheetStops(1000f, 100f, listOf(SheetStop.Fitted), 5000f, 1f, form = SheetForm.Floating, gap = 8f).height, 0f)
    }

    /** Upward its foot stays and it grows; downward it goes as it is. */
    @Test fun aFloatingOneGrowsUpward() {
        assertEquals(300f, floating.shown(692f), 0f)
        assertEquals(351f, floating.shown(641f), 0f)
        assertEquals(300f, floating.shown(900f), 0f)
    }

    /** The iPhone's, as filmed: a finger that goes up by 41, 81, 121 and 150 takes it up by 21, 36, 46 and 51, read to about one. Every other sheet gives less. */
    @Test fun aFloatingOneGivesAsOnTheIPhone() {
        fun up(by: Float) = 692f - floating.follow(692f - by, canClose = true)
        for ((finger, paper) in listOf(41f to 21f, 81f to 36f, 121f to 46f, 150f to 51f)) assertEquals("$finger", paper, up(finger), 1.5f)
        assertEquals(42f, 700f - fitted.follow(550f, canClose = true), 0.5f)
        // Caught there it stays under the finger, and leaves with the paper's own speed.
        val at = floating.follow(542f, canClose = true)
        assertEquals(542f, floating.wanted(at, canClose = true), 0.01f)
        assertEquals((floating.follow(541f, canClose = true) - at) * 1000, floating.speed(542f, -1000f, canClose = true), 2f)
    }

    @Test fun theScrimFollowsTheSheetUnderItsLowestStop() {
        assertEquals(1f, both.dim(100f), 0f)
        assertEquals(1f, both.dim(500f), 0f)
        assertEquals(0.5f, both.dim(750f), 0f)
        assertEquals(0f, both.dim(1000f), 0f)
        assertEquals(0f, both.dim(1200f), 0f)
    }

    @Test fun backTakesItAQuarterOfItsHeightDown() {
        assertEquals(700f, fitted.back(700f, 0f), 0f)
        assertEquals(700f + 0.25f * 300f, fitted.back(700f, 1f), 0f)
        assertEquals(500f + 0.5f * 0.25f * 500f, both.back(500f, 0.5f), 0f)
    }

    /** Of the content, which is as high as at the highest stop, this much lies under the window's edge. */
    @Test fun whatLiesUnderTheEdgeAtAStop() {
        assertEquals(listOf(400f, 0f), listOf(SheetStop.Medium, SheetStop.Large).map(both::under))
        assertEquals(0f, fitted.under(SheetStop.Fitted), 0f)
        assertEquals("a card ends in the window", 0f, SheetStops(1000f, 200f, listOf(SheetStop.Medium), 500f, 1f, isCard = true).under(SheetStop.Medium), 0f)
    }

    @Test fun aCardHasOnePlace() {
        val card = SheetStops(window = 1000f, top = 200f, kinds = listOf(SheetStop.Medium, SheetStop.Large), content = 500f, density = 1f, isCard = true)
        assertEquals(listOf(200f, 200f), listOf(SheetStop.Medium, SheetStop.Large).map(card::place))
        assertEquals(500f, card.height, 0f)
        assertEquals("a quarter of the card", 325f, card.back(200f, 1f), 0f)
    }

    /** The spring that a release takes, run from half to large: past its stop by 0.6 of 400, or not at all. */
    @Test fun onlyAFlickBounces() {
        fun highest(speed: Float): Double { val spring = both.spring(speed); return (0..1000).minOf { 500 + spring.value(-400.0, speed.toDouble(), it / 1000.0) } }
        assertTrue("${highest(-900f)}", highest(-900f) < 99.5)
        assertEquals(100.0, highest(-200f), 0.01)
        assertFalse(both.isFlick(200f))
        assertTrue(both.isFlick(-900f))
    }

    /** A finger that catches the sheet past an end takes it where it is: what the finger wants is found back from what it sees. */
    @Test fun aSheetCaughtPastItsEndStaysUnderTheFinger() {
        for (wanted in listOf(-300f, 40f, 99f, 100f, 400f, 900f)) for (canClose in listOf(true, false)) {
            val at = both.follow(wanted, canClose)
            assertEquals("$wanted $canClose", at, both.follow(both.wanted(at, canClose), canClose), 0.05f)
        }
        assertEquals("the finger's where nothing resists", 400f, both.wanted(400f, canClose = true), 0f)
    }

    /** A spring may throw it further than any finger pulls. Caught there it stays, comes down with the finger, and resists from there on. */
    @Test fun caughtFarOutItStaysUnderTheFinger() {
        val at = 100f - 120f
        val out = both.farOut(at, canClose = true)
        assertEquals(at, both.wanted(at, canClose = true, out), 0f)
        assertEquals(at, both.follow(at, canClose = true, out), 0f)
        assertEquals("down with the finger", at + 50, both.follow(at + 50, canClose = true, out), 0f)
        assertEquals("over its stop too", 300f, both.follow(300f, canClose = true, out), 0f)
        assertTrue("up less and less", both.follow(at - 50, canClose = true, out) in at - 30..at - 5)
        assertEquals(1000f, both.speed(at + 50, 1000f, canClose = true, out), 0f)
        assertEquals("as far as a finger goes the way back is that of the pull", 0f, both.farOut(both.follow(-300f, canClose = true), canClose = true), 0f)
        val low = 500f + 120f
        assertEquals("below, where it may not go", low, both.follow(low, canClose = false, both.farOut(low, canClose = false)), 0f)
        assertEquals(0f, both.farOut(low, canClose = true), 0f)
    }

    /** The paper goes slower than the finger where it resists, so that is the speed it goes on with. */
    @Test fun itLeavesTheFingerAtItsOwnSpeed() {
        assertEquals(-3000f, both.speed(300f, -3000f, canClose = true), 0f)
        for ((wanted, canClose) in listOf(60f to true, -300f to true, 800f to false)) {
            val step = 1f
            val went = both.follow(wanted + step, canClose) - both.follow(wanted, canClose)
            assertEquals("$wanted", went / step * 1000, both.speed(wanted, 1000f, canClose), 5f)
        }
        assertEquals("down, where it may go", 900f, both.speed(900f, 900f, canClose = true), 0f)
    }

    @Test fun onlyAnotherPlaceIsAMove() {
        assertTrue(both.differs(SheetStop.Medium, SheetStop.Large))
        assertFalse(SheetStops(1000f, 200f, listOf(SheetStop.Medium, SheetStop.Large), 500f, 1f, isCard = true).differs(SheetStop.Medium, SheetStop.Large))
        assertFalse("one it does not have", fitted.differs(SheetStop.Fitted, SheetStop.Large))
    }
}
