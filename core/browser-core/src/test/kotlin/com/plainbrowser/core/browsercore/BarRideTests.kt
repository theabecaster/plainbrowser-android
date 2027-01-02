package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.ChromeRest.Expanded
import com.plainbrowser.core.browsercore.ChromeRest.Hidden
import com.plainbrowser.core.browsercore.ChromeRest.Pill
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The bar that goes with the page's scroll: where it is, and when the page changes its size. */
class BarRideTests {
    /** A shell whose springs wait until [arrive] plays them. */
    private class Screen : BarRide.Shell {
        val ride = BarRide(this).also { it.room = BarRide.Room(whole = 700.0, pill = 750.0, hidden = 770.0, window = 800.0) }
        var bar = 0.0
        val sizes = mutableListOf<ChromeRest>()
        val reasons = mutableListOf<ChromeRevealReason>()
        val stood = mutableListOf<ChromeRest>()
        var rises = 0
        var heading: ChromeRest? = null
        var speed = 0.0
        var y = 0.0
        var content = 5000.0

        override fun place(progress: Double) { bar = progress }
        override fun snap(to: ChromeRest, velocity: Double) { heading = to; speed = velocity }
        override fun stopSnap(): Double { heading = null; return bar }
        override fun size(rest: ChromeRest) { sizes += rest }
        override fun rise() { rises++ }
        override fun revealed(reason: ChromeRevealReason) { reasons += reason }
        override fun stands() { stood += ride.size }

        /** The finger or the coast takes the page [by] further, in steps of [step]. */
        fun scroll(by: Double, step: Double = 4.0, velocity: Double = 0.0) {
            val end = y + by
            while (y != end) {
                y = if (by > 0) minOf(end, y + step) else maxOf(end, y - step)
                ride.scrolled(y, content, velocity)
            }
        }

        fun says(foot: PageFoot) = ride.footSaid(ride.footAsked(), foot)

        fun drag(by: Double, velocity: Double = 0.0, coast: Double = 0.0) {
            hold(by)
            ride.dragEnded(velocity, coast)
        }

        fun hold(by: Double) {
            ride.dragBegan()
            ride.scrolled(y, content)
            scroll(by)
        }

        /** The running spring, to [share] of its way. It is about to arrive in its last tenth. */
        fun play(share: Double = 1.0) {
            val to = heading ?: return
            val from = bar
            for (at in 1..20) {
                if (at / 20.0 > share) return
                if (at == 20) {
                    heading = null
                    return ride.rested(to)
                }
                ride.moved(from + (to.progress - from) * at / 20, arrives = at >= 18)
            }
        }
    }

    private fun screen(act: Screen.() -> Unit) = Screen().run {
        ride.rules(mayHide = true)
        act()
    }

    private fun Screen.hidden() {
        drag(400.0)
        play()
        assertEquals(Hidden, ride.rest)
        sizes.clear()
        reasons.clear()
    }

    private fun Screen.pill() {
        drag(60.0)
        play()
        assertEquals(Pill, ride.rest)
        sizes.clear()
    }

    @Test fun theBarGoesWithTheFingerAndThePageGrowsOnceInTheFirstFrame() = screen {
        ride.dragBegan()
        ride.scrolled(0.0, content)
        scroll(1.0)
        assertEquals(1 / 56.0, bar, 1e-9)
        assertEquals(listOf(Pill), sizes)
        scroll(27.0)
        assertEquals(0.5, bar, 1e-9)
        scroll(28.0)
        assertEquals(1.0, bar, 1e-9)
        assertEquals(listOf(Pill), sizes)
    }

    /** Up and down under one finger the page keeps its size, also with the whole bar back. */
    @Test fun thePageNeverGetsShorterWhileAFingerHoldsTheBar() = screen {
        y = 300.0
        hold(40.0)
        repeat(3) { scroll(-60.0); assertEquals(0.0, bar); scroll(50.0) }
        scroll(-60.0)
        assertEquals(listOf(Pill), sizes)
        ride.dragEnded()
        assertEquals(listOf(Pill, Expanded), sizes)
    }

    @Test fun aLongDragHasTwoSizesAndNoMore() = screen {
        hold(400.0)
        assertEquals(Hidden, heading)
        play()
        scroll(300.0)
        ride.dragEnded()
        assertEquals(listOf(Pill, Hidden), sizes)
        assertEquals(2.0, bar)
    }

    @Test fun aBarThatComesBackShortensThePageOnceAsItArrives() = screen {
        hidden()
        ride.reveal(ChromeRevealReason.EdgeTap)
        play(0.8)
        assertEquals(emptyList<ChromeRest>(), sizes)
        play()
        assertEquals(listOf(Expanded), sizes)
        assertEquals(0.0, bar)
        assertEquals(listOf(ChromeRevealReason.EdgeTap), reasons)
        ride.reveal(ChromeRevealReason.EdgeTap)
        assertEquals(1, reasons.size, "it is there")
    }

    /** Also where a finger had held the bar at its rest and nothing moves any more, and after a footer that came late. */
    @Test fun eachRestIsToldOnceThePageHasItsSize() = screen {
        ride.room = ride.room.copy(full = 800.0)
        says(PageFoot.None)
        stood.clear()
        drag(60.0)
        assertEquals(listOf(Pill), stood)
        drag(400.0)
        play()
        assertEquals(listOf(Pill, Hidden), stood)
        says(PageFoot.Stands)
        assertEquals(listOf(Pill, Hidden, Hidden), stood)
        ride.reveal(ChromeRevealReason.EdgeTap)
        play()
        assertEquals(listOf(Pill, Hidden, Hidden, Expanded), stood)
    }

    @Test fun letGoItSettlesAtTheNearerRestOrFollowsTheFlick() {
        for ((way, velocity, to) in listOf(
            Triple(20.0, 0.0, Expanded), Triple(36.0, 0.0, Pill), Triple(20.0, 0.3, Pill), Triple(36.0, -0.3, Expanded)
        )) screen {
            drag(way, velocity)
            assertEquals(to, heading, "$way $velocity")
            play()
            assertEquals(to, ride.size)
        }
    }

    @Test fun aFlickThatCarriesFarEnoughHidesItInOneMotion() = screen {
        drag(30.0, velocity = 2.0, coast = 900.0)
        assertEquals(Hidden, heading)
        play()
        assertEquals(listOf(Pill, Hidden), sizes)
    }

    @Test fun aCoastGoesOnCountingFromThePill() = screen {
        pill()
        drag(10.0, velocity = 0.5, coast = 90.0)
        scroll(90.0)
        assertEquals(null, heading)
        drag(10.0, velocity = 0.5, coast = 100.0)
        scroll(100.0)
        assertEquals(Hidden, heading)
    }

    /** A script, an anchor, a place that comes back. */
    @Test fun whatNobodyScrolledLeavesTheBar() = screen {
        scroll(900.0)
        ride.scrolled(0.0, content)
        ride.scrolled(2000.0, content)
        assertEquals(0.0, bar)
        y = 2000.0
        drag(30.0, velocity = 0.3, coast = 20.0)
        play()
        ride.coastEnded()
        scroll(900.0)
        assertEquals(Pill, ride.rest)
        // The next drag does not count the way that the page went alone.
        hold(8.0)
        assertEquals(null, heading)
    }

    @Test fun aNewFingerTakesABarOnItsWay() = screen {
        y = 300.0
        drag(20.0)
        play(0.5)
        val there = bar
        ride.dragBegan()
        assertEquals(null, heading)
        ride.scrolled(y, content)
        scroll(8.0)
        assertEquals(there + 8 / 56.0, bar, 1e-9)
        assertEquals(listOf(Pill), sizes)
    }

    @Test fun oneThatGoesOffFinishesAndCanBeTurnedRound() = screen {
        y = 300.0
        drag(400.0)
        play(0.3)
        hold(-20.0)
        assertEquals(Hidden, heading)
        scroll(-8.0)
        assertEquals(Expanded, heading)
        play()
        ride.dragEnded()
        assertEquals(Expanded, ride.size)
        assertEquals(0.0, bar)
    }

    /** The turn comes after the page got its shorter size: it grows again in the first frame that frees something. */
    @Test fun aBarThatTurnsAfterThePageGotShorterMakesItLargerAgain() = screen {
        y = 300.0
        drag(20.0)
        play(0.9)
        assertEquals(listOf(Pill, Expanded), sizes)
        hold(1.0)
        assertEquals(listOf(Pill, Expanded, Pill), sizes)
        ride.dragEnded(velocity = 0.5)
        play()
        assertEquals(Pill, ride.size)
        assertEquals(3, sizes.size)
    }

    @Test fun aSpringThatGoesALittleBeyondThePillFreesNothing() = screen {
        drag(40.0)
        ride.moved(1.02, arrives = false)
        assertEquals(listOf(Pill), sizes)
    }

    @Test fun upwardItComesBackWhole() = screen {
        hidden()
        hold(-20.0)
        assertEquals(null, heading)
        scroll(-4.0)
        assertEquals(Expanded, heading)
        assertEquals(listOf(ChromeRevealReason.ScrollUp), reasons)
    }

    @Test fun aFastMoveUpIsEnoughAfterEight() = screen {
        hidden()
        ride.dragBegan()
        ride.scrolled(y, content)
        scroll(-4.0, velocity = -0.3)
        assertEquals(null, heading)
        scroll(-4.0, velocity = -0.3)
        assertEquals(Expanded, heading)
    }

    /** By the finger, and by a coast. The last lines rise over the bar once the finger is off. */
    @Test fun atThePagesEndTheBarIsBackAndThePageRises() {
        for (byFinger in listOf(true, false)) screen {
            hidden()
            y = 4000.0
            hold(100.0)
            if (!byFinger) ride.dragEnded(velocity = 1.0, coast = 130.0)
            scroll(5000.0 - 770 - y)
            assertEquals(Expanded, heading)
            assertEquals(listOf(ChromeRevealReason.PageEnd), reasons)
            play()
            assertEquals(Expanded, ride.size)
            assertEquals(if (byFinger) 0 else 1, rises)
            ride.dragEnded()
            assertEquals(1, rises)
        }
    }

    @Test fun itDoesNotGoInTheLastWayBeforeTheEnd() = screen {
        y = 5000.0 - 770 - 50
        hold(30.0)
        assertEquals(0.0, bar)
        assertEquals(emptyList<ChromeRest>(), sizes)
    }

    @Test fun aPageWithLittleToScrollLeavesIt() {
        for ((room, moves) in listOf(0.0 to false, 112.0 to false, 200.0 to true)) screen {
            content = 700 + room
            hold(minOf(room, 8.0))
            assertEquals(moves, bar > 0, "$room")
        }
    }

    /** The finger moves it no more, and once it has left the bar is whole. */
    @Test fun aPageThatGotShortUnderASmallBarLeavesItToo() = screen {
        pill()
        content = 800.0
        y = 45.0
        hold(-20.0)
        assertEquals(1.0, bar)
        ride.dragEnded()
        assertEquals(Expanded, heading)
    }

    /** The page is larger from the first frame on and has less to scroll. */
    @Test fun aPageJustLongEnoughStaysSoOnceItHasGrown() = screen {
        content = 700.0 + 150
        hold(20.0)
        assertEquals(20 / 56.0, bar, 1e-9)
        assertEquals(listOf(Pill), sizes)
    }

    /** Each page from none to two screens: dragged to its end and left alone, the bar ends whole and moves once. */
    @Test fun noPageMakesTheBarComeAndGo() {
        for (more in 0..1000 step 10) screen {
            content = 700.0 + more
            ride.dragBegan()
            ride.scrolled(0.0, content)
            // The engine lets a page no further than to the end that its size leaves.
            fun end() = content - ride.height(ride.size)
            while (y < end()) { y = minOf(end(), y + 4); ride.scrolled(y, content) }
            ride.dragEnded()
            play()
            if (rises > 0) { y = end(); ride.scrolled(y, content) }
            assertEquals(0.0, bar, "$more")
            assertEquals(Expanded, ride.size, "$more")
            expect(sizes.size in listOf(0, 2, 3) && sizes.count { it == Expanded } <= 1, "$more: $sizes")
            assertEquals(null, heading)
        }
    }

    @Test fun aPageUnderTwoScreensKeepsThePill() = screen {
        content = 1599.0
        hold(400.0)
        assertEquals(1.0, bar)
        content = 1600.0
        scroll(4.0)
        assertEquals(Hidden, heading)
    }

    /** What the page said before decides its size with the bar away. Later it can only get shorter, once, and keeps that until the bar is back. */
    @Test fun thePageReachesTheEdgeWhenNothingStandsThere() {
        fun Screen.high() = ride.height(Hidden)
        for (foot in PageFoot.entries) screen {
            ride.room = ride.room.copy(full = 800.0)
            val above = ride.room.hidden
            assertEquals(above, high(), "until it says so")
            says(foot)
            hidden()
            assertEquals(if (foot == PageFoot.Stands) above else 800.0, high(), "$foot")
            says(PageFoot.None)
            assertEquals(emptyList<ChromeRest>(), sizes, "$foot: never larger while the bar is away")
        }
        for (late in PageFoot.entries) screen {
            ride.room = ride.room.copy(full = 800.0)
            val above = ride.room.hidden
            says(PageFoot.Lifts)
            hidden()
            says(late)
            val isCovered = late == PageFoot.Stands || late == PageFoot.Lifts
            repeat(2) { says(PageFoot.Stands.takeIf { isCovered } ?: late) }
            assertEquals(if (isCovered) listOf(Hidden) else emptyList(), sizes, "$late")
            assertEquals(if (isCovered) above else 800.0, high(), "$late")
            ride.reveal(ChromeRevealReason.EdgeTap)
            play()
            assertEquals(above, high(), "the next page, or the next drag, says it anew")
        }
    }

    /**
     * Every order of up to seven of these: the page is asked, the oldest and the newest question is answered, the bar leaves and returns, another tab. The page runs to the
     * window's edge only if the last question before the bar left was of this page and was answered, with nothing in the way.
     */
    @Test fun onlyTheLastQuestionOfThisPageCounts() {
        val acts = "aonsht"
        var orders = 0
        fun walk(order: String) {
            orders++
            screen {
                ride.room = ride.room.copy(full = 800.0)
                // Of each question that waits: its number, and whether it is the last of the tab that is there.
                val waiting = ArrayDeque<Int>()
                var last: Int? = null
                var isClear = false
                var isAway = false
                var high = ride.room.hidden
                fun answers(ask: Int?, foot: PageFoot) {
                    ride.footSaid(ask ?: return, foot)
                    waiting -= ask
                    if (ask != last) return
                    if (!isAway) isClear = foot != PageFoot.Stands else if (foot == PageFoot.Stands) high = ride.room.hidden
                }
                for (act in order) when (act) {
                    'a' -> {
                        last = ride.footAsked().also(waiting::addLast)
                        if (!isAway) isClear = false
                    }
                    'o' -> answers(waiting.firstOrNull(), PageFoot.None)
                    'n' -> answers(waiting.lastOrNull(), PageFoot.None)
                    's' -> answers(waiting.firstOrNull(), PageFoot.Stands)
                    'h' -> if (isAway) { ride.reveal(ChromeRevealReason.EdgeTap); play(); isAway = false; isClear = false } else {
                        y = 1000.0
                        drag(400.0)
                        play()
                        isAway = true
                        high = if (isClear) 800.0 else ride.room.hidden
                    }
                    't' -> { ride.stand(); last = null; isAway = false; isClear = false }
                }
                assertEquals(if (isAway) Hidden else Expanded, ride.rest, order)
                if (isAway) assertEquals(high, ride.height(Hidden), order)
            }
            if (order.length < 7) for (act in acts) walk(order + act)
        }
        walk("")
        assertEquals((0..7).sumOf { at -> generateSequence(1) { it * acts.length }.elementAt(at) }, orders)
    }

    /** The next tab's page stands elsewhere, and a turned window is another height: whatever this one knew, the page is made for the whole bar, and is not scrolled. */
    @Test fun atOnceThePageHasItsSizeWhereverItStood() {
        for (at in listOf(300.0, 4000.0, 4230.0, 4300.0)) for (isPill in listOf(true, false)) screen {
            if (isPill) pill() else hidden()
            ride.scrolled(at, content)
            sizes.clear()
            ride.room = BarRide.Room(whole = 1400.0, pill = 1450.0, hidden = 1470.0, window = 1500.0)
            ride.stand()
            assertEquals(listOf(Expanded), sizes, "$at $isPill")
            assertEquals(Expanded to 0, ride.size to rises, "$at $isPill")
        }
    }

    /** A page that got shorter than the place it stands at has given no size back, and gets one at the next rest. */
    @Test fun aPageBeyondItsEndHasTheSizeOfTheRest() = screen {
        y = 3000.0
        hold(60.0)
        content = 3500.0
        ride.scrolled(y, content)
        ride.dragEnded()
        play()
        ride.reveal(ChromeRevealReason.EdgeTap)
        play()
        ride.scrolled(2000.0, content)
        assertEquals(ride.rest, ride.size)
    }

    @Test fun aFooterThatComesUnderAFingerWaitsForItsEnd() = screen {
        ride.room = ride.room.copy(full = 800.0)
        says(PageFoot.None)
        hidden()
        val ask = ride.footAsked()
        hold(20.0)
        ride.footSaid(ask, PageFoot.Stands)
        scroll(20.0)
        assertEquals(emptyList<ChromeRest>() to 800.0, sizes to ride.height(Hidden))
        ride.dragEnded()
        assertEquals(listOf(Hidden) to ride.room.hidden, sizes to ride.height(Hidden))
        // One whose page has left by then shortens nothing.
        ride.stand()
        says(PageFoot.None)
        hidden()
        hold(20.0)
        ride.footSaid(ride.footAsked(), PageFoot.Stands)
        ride.pageLeaves()
        ride.dragEnded()
        assertEquals(800.0, ride.height(Hidden))
    }

    /** It has not scrolled the page yet, and may never. */
    @Test fun aFooterThatComesUnderAFingerThatRestsWaitsToo() = screen {
        ride.room = ride.room.copy(full = 800.0)
        says(PageFoot.None)
        hidden()
        val ask = ride.footAsked()
        ride.held(true)
        ride.footSaid(ask, PageFoot.Stands)
        assertEquals(emptyList<ChromeRest>() to 800.0, sizes to ride.height(Hidden))
        hold(20.0)
        ride.dragEnded()
        assertEquals(800.0, ride.height(Hidden), "the finger has not left")
        ride.held(false)
        assertEquals(listOf(Hidden) to ride.room.hidden, sizes to ride.height(Hidden))
    }

    @Test fun nothingMovesItWhileSomethingElseStandsInItsPlace() {
        for (before in listOf<Screen.() -> Unit>({}, { pill() }, { hidden() }, { hold(28.0) })) screen {
            before()
            ride.rules(mayHide = false, mayMove = false)
            play()
            sizes.clear()
            drag(400.0, velocity = 1.0, coast = 900.0)
            play()
            ride.rules(mayHide = false, mayMove = false)
            assertEquals(Triple(Expanded, 0.0, Expanded), Triple(ride.rest, bar, ride.size))
            assertEquals(emptyList<ChromeRest>(), sizes)
            // What it was before counts for nothing: the scroll since then has it small, and never away.
            ride.rules(mayHide = true)
            assertEquals(Triple(Pill, 1.0, listOf(Pill)), Triple(ride.rest, bar, sizes))
        }
    }

    /** It is whole from the moment that something else takes its place, and nobody has scrolled since. */
    @Test fun aSmallBarIsWholeAfterwards() = screen {
        pill()
        ride.rules(mayHide = false, mayMove = false)
        play()
        ride.rules(mayHide = true)
        assertEquals(Triple(Expanded, 0.0, null), Triple(ride.rest, bar, heading))
    }

    /** Then it is where the page's scroll has it by then, in one step and without a motion. */
    @Test fun afterwardsItIsWhereTheScrollHasIt() {
        val ways = mapOf<String, Pair<ChromeRest, Screen.() -> Unit>>(
            "nobody scrolled" to (Expanded to {}),
            "down" to (Pill to { drag(200.0) }),
            "a little" to (Expanded to { drag(20.0) }),
            "a flick" to (Pill to { drag(20.0, velocity = 1.0, coast = 300.0) }),
            "down and up in one" to (Expanded to { hold(200.0); scroll(-60.0); ride.dragEnded() }),
            "down, then up" to (Expanded to { drag(200.0); drag(-60.0) }),
            "the page's own" to (Expanded to { scroll(500.0) }),
            "back at the top" to (Expanded to { drag(200.0); drag(-700.0) }),
            "a coast to the top" to (Expanded to { drag(200.0); drag(-10.0, coast = -490.0); scroll(-490.0) }),
            "the page's end" to (Expanded to { drag(200.0); drag(5000.0) }),
            "a short page" to (Expanded to { content = 750.0; drag(50.0) }),
            "down, then a question" to (Expanded to { drag(200.0); ride.reveal(ChromeRevealReason.Alert) }),
            "down, then another page" to (Expanded to { drag(200.0); ride.pageArrives() }),
            "another page under the finger" to (Expanded to { hold(200.0); ride.pageArrives(); ride.dragEnded() }),
            "down, then another tab" to (Expanded to { drag(200.0); ride.stand() }),
        )
        for ((name, way) in ways) screen {
            y = 300.0
            ride.rules(mayHide = false, mayMove = false)
            way.second(this)
            assertEquals(0.0, bar, name)
            sizes.clear()
            ride.rules(mayHide = true)
            assertEquals(Triple(way.first, way.first.progress, null), Triple(ride.rest, bar, heading), name)
            assertEquals(if (way.first == Pill) listOf(Pill) else emptyList(), sizes, name)
        }
    }

    @Test fun aFingerThatIsStillThereGoesOnWithIt() = screen {
        y = 300.0
        ride.rules(mayHide = false, mayMove = false)
        hold(28.0)
        ride.rules(mayHide = true)
        assertEquals(0.5, bar, 1e-9)
        scroll(14.0)
        assertEquals(0.75, bar, 1e-9)
        ride.dragEnded()
        play()
        assertEquals(Pill to listOf(Pill), ride.rest to sizes)
    }

    @Test fun aPageThatGotShortLeavesItUnseenToo() = screen {
        y = 300.0
        ride.rules(mayHide = false, mayMove = false)
        drag(200.0)
        content = 800.0
        y = 45.0
        hold(-20.0)
        ride.rules(mayHide = true)
        assertEquals(1.0, bar)
    }

    @Test fun itIsAtRestOnlyWhereItStays() = screen {
        val seen = mutableListOf(ride.isAtRest)
        hold(28.0)
        seen += ride.isAtRest
        ride.dragEnded()
        seen += ride.isAtRest
        play()
        seen += ride.isAtRest
        assertEquals(listOf(true, false, false, true), seen)
    }

    /** What the iPhone's covers of a page, held at each opacity of the signs. Ours is the glow with the glass over it, whose own tint lets 0.03 through. */
    @Test fun theGlassOfTheSideButtonsStaysLonger() {
        for ((signs, covered) in listOf(1.0 to 1.0, 0.73 to 0.909, 0.45 to 0.812, 0.30 to 0.763, 0.18 to 0.721, 0.14 to 0.709, 0.05 to 0.678, 0.0 to 0.0)) {
            val open = (1 - 0.97 * ChromeGeometry.phoneBarGlassAlpha(signs)) * (1 - FixedChoices.chromeGlowOpacity.dark * signs)
            assertEquals(covered, 1 - open, 0.004, "$signs")
        }
    }

    /** Whichever way leads to a rest, the shell hears of it there. */
    @Test fun everyWayToARestIsTold() {
        val ways = mapOf<String, Pair<ChromeRest, Screen.() -> Unit>>(
            "a spring" to (Pill to { drag(40.0); play() }),
            "a finger that leaves it there" to (Pill to { drag(60.0) }),
            "a finger that brought it back" to (Expanded to { y = 300.0; hold(40.0); scroll(-60.0); stood.clear(); ride.dragEnded() }),
            "at once" to (Expanded to { hidden(); stood.clear(); ride.stand() }),
        )
        for ((name, way) in ways) screen {
            way.second(this)
            assertEquals(listOf(way.first), stood, name)
            assertEquals(way.first, ride.rest, name)
        }
    }

    @Test fun whereItMayNotHideItComesBack() {
        for (assists in listOf(false, true)) screen {
            hidden()
            ride.rules(mayHide = false, assists = assists)
            assertEquals(Expanded, heading)
            assertEquals(listOf(if (assists) ChromeRevealReason.Accessibility else ChromeRevealReason.State), reasons)
            play()
            hold(400.0)
            assertEquals(1.0, bar, "the pill is allowed")
            assertEquals(null, heading)
        }
        screen {
            hidden()
            content = 1500.0
            hold(-4.0)
            assertEquals(listOf(ChromeRevealReason.ShortPage), reasons)
        }
    }

    @Test fun anotherPageWaitsForTheFinger() = screen {
        y = 300.0
        hold(40.0)
        ride.pageArrives()
        assertEquals(null, heading)
        ride.dragEnded(velocity = 1.0, coast = 500.0)
        assertEquals(Expanded, heading)
        play()
        pill()
        ride.pageArrives()
        assertEquals(Expanded, heading)
    }

    @Test fun atTheTopItIsOut() = screen {
        y = 100.0
        pill()
        hold(-y)
        assertEquals(0.0, bar)
        ride.dragEnded()
        assertEquals(Expanded, ride.size)
        hidden()
        ride.dragBegan()
        ride.dragEnded(velocity = -0.1, coast = -5000.0)
        scroll(-y)
        assertEquals(Expanded, heading)
        play()
        // The page went there by itself, and a finger that only rests on it brings the bar.
        pill()
        scroll(-y)
        ride.dragBegan()
        ride.dragEnded()
        assertEquals(Expanded, heading)
    }

    @Test fun anotherTabStandsAtOnce() = screen {
        hidden()
        ride.stand()
        assertEquals(0.0, bar)
        assertEquals(listOf(Expanded), sizes)
        assertEquals(emptyList<ChromeRevealReason>(), reasons)
    }

    /** A shell without motion is there before [BarRide.Shell.snap] returns. */
    @Test fun withoutMotionThePageChangesOnceToo() {
        lateinit var ride: BarRide
        val sizes = mutableListOf<ChromeRest>()
        ride = BarRide(object : BarRide.Shell {
            override fun place(progress: Double) {}
            override fun snap(to: ChromeRest, velocity: Double) = ride.rested(to)
            override fun stopSnap() = ride.progress
            override fun size(rest: ChromeRest) { sizes += rest }
            override fun rise() {}
        })
        ride.room = BarRide.Room(700.0, 750.0, 770.0, 800.0)
        ride.rules(mayHide = true)
        ride.dragBegan()
        for (y in 0..400 step 4) ride.scrolled(y.toDouble(), 5000.0)
        ride.dragEnded()
        ride.reveal(ChromeRevealReason.EdgeTap)
        assertEquals(listOf(Pill, Hidden, Expanded), sizes)
    }

    /** With three buttons the small pill and the strip stand above them; with gestures nothing changes. */
    @Test fun overThreeButtons() {
        val buttons = ChromeGeometry(viewHeight = 800.0, safeBottom = 48.0, hasButtonBar = false, systemButtons = 48.0)
        assertEquals(listOf(752.0, 744.0, 736.0), listOf(buttons.restBottom, buttons.collapsedBottom, buttons.hiddenTop))
        val gestures = ChromeGeometry(viewHeight = 800.0, safeBottom = 32.0, hasButtonBar = false)
        assertEquals(listOf(768.0, 782.0, 768.0), listOf(gestures.restBottom, gestures.collapsedBottom, gestures.hiddenTop))
    }
}
