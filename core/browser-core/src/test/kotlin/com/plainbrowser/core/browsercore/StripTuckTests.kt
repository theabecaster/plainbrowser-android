package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * The tab strip under a top bar collapses with the address field, on the field's own progress,
 * and tucks under the row band's line (docs/research/strip-collapse.md).
 */
class StripTuckTests {
    private val strip = 34.0

    /**
     * The Duo's inner screen (status zone), a full-width status bar (the simulator's window) and
     * an iPad Pro 13" in landscape, each with a strip.
     */
    private fun geometry(screen: String): TopChromeGeometry = when (screen) {
        "duo" -> device(strip = strip)
        "simulator" -> simulator(strip = strip)
        else -> TopChromeGeometry(width = 1376.0, safeTop = 24.0, stripHeight = strip)
    }

    @Test fun followsTheFieldExactlyWhileUnlatched() {
        val tuck = StripTuck()
        for (step in 0..20) {
            val p = step.toDouble() / 20.0
            // From the page's top down the page's own share runs out sooner than the field's
            // collapse: the strip still follows the field, not the page.
            val reveal = max(0.0, 1.0 - p * 1.3)
            val strip = tuck.update(collapse = p, reveal = reveal)
            expect(abs(strip - p) < 0.0001)
        }
        expect(tuck.isLatched, "fully collapsed with the page's top out of view")
    }

    @Test fun latchKeepsTheStripTuckedMidPageAndReleasesAtTheTop() {
        val tuck = StripTuck()
        expect(tuck.update(collapse = 1.0, reveal = 1.0) == 1.0)
        expect(!tuck.isLatched, "collapsed at the page's top: no header to keep clear of")
        tuck.update(collapse = 1.0, reveal = 0.2)
        expect(tuck.isLatched)
        // The bar comes back mid-page: the strip stays under, then comes out with the page's top.
        expect(tuck.update(collapse = 0.4, reveal = 0.0) == 1.0)
        expect(tuck.update(collapse = 0.0, reveal = 0.0) == 1.0)
        expect(abs(tuck.update(collapse = 0.0, reveal = 0.25) - 0.75) < 0.0001)
        expect(tuck.update(collapse = 0.0, reveal = 1.0) == 0.0)
        expect(!tuck.isLatched)
        // The next collapse from the top follows the field again.
        expect(tuck.update(collapse = 0.3, reveal = 0.5) == 0.3)
    }

    @Test fun releaseFromCollapsedHasNoJumpAndStaysReleased() {
        val tuck = StripTuck()
        tuck.update(collapse = 0.5, reveal = 0.0)
        tuck.update(collapse = 1.0, reveal = 0.0)
        expect(tuck.isLatched)
        // A tap on the slim band releases it at p = 1: the strip starts from tucked...
        tuck.release(current = 1.0, collapse = 1.0)
        expect(tuck.update(collapse = 1.0, reveal = 0.0) == 1.0, "and the next frame at 1 does not latch it again")
        expect(!tuck.isLatched)
        // ...and rides out with the bar's spring.
        expect(tuck.update(collapse = 0.5, reveal = 0.0) == 0.5)
        expect(tuck.update(collapse = 0.0, reveal = 0.0) == 0.0)
        // Reading again latches it again.
        tuck.update(collapse = 1.0, reveal = 0.0)
        expect(tuck.isLatched)
    }

    @Test fun releasePartWayStartsWhereTheStripIs() {
        // Latched, the bar part way back (the band still the address at 0.75): released there, the
        // strip starts tucked and arrives out with the field, never ahead of where it was.
        val tuck = StripTuck()
        tuck.update(collapse = 0.9, reveal = 0.0)
        tuck.update(collapse = 1.0, reveal = 0.0)
        val before = tuck.update(collapse = 0.75, reveal = 0.0)
        expect(before == 1.0)
        tuck.release(current = before, collapse = 0.75)
        expect(tuck.update(collapse = 0.75, reveal = 0.0) == 1.0)
        var last = 1.0
        for (index in 15 downTo 0) {
            val step = index.toDouble() / 20.0
            val strip = tuck.update(collapse = step, reveal = 0.0)
            expect(strip <= last + 0.0001 && strip >= step - 0.0001)
            last = strip
        }
        expect(last < 0.0001)
        expect(tuck.update(collapse = 0.0, reveal = 0.0) == 0.0, "out with the field")
    }

    @Test fun aDragDuringTheReleasesSpringTakesOverFromWhereTheStripIs() {
        // Mid-page, the bar out and the strip latched all the way under; another tab shown
        // releases it with the field out: its own spring (the carry) brings it out.
        val tuck = StripTuck()
        tuck.update(collapse = 1.0, reveal = 0.0)
        expect(tuck.update(collapse = 0.0, reveal = 0.0) == 1.0)
        tuck.release(current = 1.0, collapse = 0.0)
        tuck.releaseCarry = 1.0
        expect(tuck.update(collapse = 0.0, reveal = 1.0) == 1.0, "the release starts where the strip is")
        tuck.releaseCarry = 0.6
        expect(abs(tuck.update(collapse = 0.0, reveal = 1.0) - 0.6) < 0.0001, "and is the spring's on screen")
        // A drag starts collapsing the field while the spring is still running: the strip never
        // jumps toward the field, and once the field passes the spring it follows the field.
        var last = 0.6
        for (step in 1..20) {
            val p = step.toDouble() / 20.0
            tuck.releaseCarry = max(0.0, 0.6 - step.toDouble() * 0.05)
            val strip = tuck.update(collapse = p, reveal = 1.0)
            expect(abs(strip - last) <= 0.1 + 0.0001, "no step")
            expect(strip >= p - 0.0001 && strip >= tuck.releaseCarry - 0.0001)
            last = strip
        }
        tuck.releaseCarry = 0.0
        expect(tuck.update(collapse = 0.0, reveal = 1.0) == 0.0, "out once the spring is done and the field is out")
    }

    @Test fun aCollapsedBarWhosePageLeavesItsTopLatches() {
        // Collapsed with the page's top still in view (a short scroll), then reading on.
        val tuck = StripTuck()
        expect(tuck.update(collapse = 1.0, reveal = 1.0) == 1.0)
        expect(!tuck.isLatched)
        tuck.update(collapse = 1.0, reveal = 0.4)
        expect(tuck.isLatched)
    }

    @Test fun aPageThatArrivesScrolledWithTheBarOutTucksTheStrip() {
        // Back to a page left mid-page, or a reload that keeps its place: the bar is out (a new
        // page), the page's top is not there, and nobody asked for the strip.
        val tuck = StripTuck()
        expect(tuck.update(collapse = 0.0, reveal = 1.0, pageAlone = true) == 0.0)
        expect(tuck.update(collapse = 0.0, reveal = 0.0, pageAlone = true) == 1.0, "tucked: it would cover the page's header")
        expect(tuck.isLatched)
        expect(tuck.update(collapse = 0.0, reveal = 0.0, pageAlone = true) == 1.0)
        // The page's top brings it back, 1:1.
        expect(abs(tuck.update(collapse = 0.0, reveal = 0.5, pageAlone = true) - 0.5) < 0.0001)
        expect(tuck.update(collapse = 0.0, reveal = 1.0, pageAlone = true) == 0.0)
        expect(!tuck.isLatched)
    }

    @Test fun aPageThatScrollsItselfAwayFromItsTopTakesTheStripUnderWithIt() {
        // The page scrolls itself (a link within the page, its own script) with the bar out: the
        // strip goes under with the page's top, from the first point, without a jump.
        val tuck = StripTuck()
        tuck.update(collapse = 0.0, reveal = 1.0, pageAlone = true)
        var last = 0.0
        for (step in 1..10) {
            val strip = tuck.update(collapse = 0.0, reveal = 1.0 - step.toDouble() / 10.0, pageAlone = true)
            expect(abs(strip - step.toDouble() / 10.0) < 0.0001 && strip - last < 0.1001)
            last = strip
        }
        expect(last == 1.0)
    }

    @Test fun aStripAskedForStaysOutMidPageUntilReadingResumes() {
        val tuck = StripTuck()
        tuck.update(collapse = 1.0, reveal = 0.0)
        tuck.release(current = 1.0, collapse = 1.0)
        tuck.update(collapse = 0.5, reveal = 0.0)
        expect(tuck.update(collapse = 0.0, reveal = 0.0) == 0.0)
        // Resting out mid-page, the page moving under it (another tab shown there, a jump).
        expect(tuck.update(collapse = 0.0, reveal = 0.0, pageAlone = true) == 0.0)
        tuck.release(current = 0.0, collapse = 0.0)
        expect(tuck.update(collapse = 0.0, reveal = 0.6, pageAlone = true) == 0.0)
        expect(tuck.update(collapse = 0.0, reveal = 0.2, pageAlone = true) == 0.0, "asked for: it stays")
        expect(!tuck.isLatched)
        // Reading again takes it under with the field and latches it.
        expect(tuck.update(collapse = 0.5, reveal = 0.0) == 0.5)
        expect(tuck.update(collapse = 1.0, reveal = 0.0) == 1.0)
        expect(tuck.isLatched)
        // The bar back mid-page: tucked, and no longer asked for.
        expect(tuck.update(collapse = 0.0, reveal = 0.0) == 1.0)
    }

    @Test fun aNudgeLetGoNearTheTopLeavesTheStripWhereItIs() {
        // A short drag from the top that the bar's snap undoes: the field springs back out with
        // the page a little off its top. The strip stays where the finger left it (part under,
        // as the page's top is part gone), it does not come back out over the page.
        val tuck = StripTuck()
        tuck.update(collapse = 0.0, reveal = 1.0)
        expect(tuck.update(collapse = 0.3, reveal = 0.6) == 0.3)
        for (p in listOf(0.2, 0.1, 0.0, 0.0)) {
            expect(tuck.update(collapse = p, reveal = 0.6, pageAlone = true) == 0.3)
        }
        // The page moves on down without the field: the strip goes under with it from there,
        // never in one step.
        var last = 0.3
        for (reveal in listOf(0.5, 0.4, 0.3, 0.2, 0.1, 0.0)) {
            val strip = tuck.update(collapse = 0.0, reveal = reveal, pageAlone = true)
            expect(strip >= last && strip - last < 0.2)
            last = strip
        }
        expect(last == 1.0)
        // And comes back with the page's top, all out at the top.
        expect(abs(tuck.update(collapse = 0.0, reveal = 0.5) - 0.5) < 0.0001)
        expect(tuck.update(collapse = 0.0, reveal = 1.0) == 0.0)
    }

    @Test fun nudgeAfterNudgeEndsTuckedNeverOutMidPage() {
        // Short drags, each let go at rest before the field is half way (it springs back each
        // time), add up to more than the strip's height: the strip goes under step by step and
        // stays under, it never ends out over the page (Codex code review 6).
        val tuck = StripTuck()
        tuck.update(collapse = 0.0, reveal = 1.0, pageAlone = true)
        var offset = 0.0
        var field = 0.0
        var last = 0.0
        repeat(3) {
            repeat(11) {
                offset += 2.0
                val reveal = max(0.0, 1.0 - offset / 44.0)
                // As the scroll callback does: the page's position first, then the field's.
                tuck.update(collapse = field, reveal = reveal)
                field = min(1.0, field + 2.0 / 56.0)
                val strip = tuck.update(collapse = field, reveal = reveal)
                expect(strip >= last - 0.0001 && strip - last < 0.1)
                last = strip
            }
            expect(field < 0.5)
            for (p in listOf(field * 0.5, 0.0, 0.0)) {
                val strip = tuck.update(collapse = p, reveal = max(0.0, 1.0 - offset / 44.0), pageAlone = true)
                expect(abs(strip - last) < 0.0001, "the snap back leaves the strip where it is")
            }
            field = 0.0
        }
        expect(last == 1.0 && tuck.isLatched)
    }

    @Test fun aCoastWhileTheFieldSnapsBackTakesTheStripUnderFromWhereItIs() {
        // A slow nudge from the top, let go: the field springs back out while the page coasts on
        // past the strip's height. The strip goes under from where it was, never out and back.
        val tuck = StripTuck()
        tuck.update(collapse = 0.0, reveal = 1.0)
        var last = tuck.update(collapse = 0.4, reveal = 0.5)
        expect(last == 0.4)
        for ((p, reveal) in listOf(0.3 to 0.4, 0.2 to 0.3, 0.1 to 0.15, 0.0 to 0.05, 0.0 to 0.0)) {
            val strip = tuck.update(collapse = p, reveal = reveal, pageAlone = true)
            expect(strip >= last && strip - last < 0.3)
            last = strip
        }
        expect(last == 1.0 && tuck.isLatched)
        // Back at the top it is all out again, 1:1 with the page from tucked.
        expect(abs(tuck.update(collapse = 0.0, reveal = 0.5, pageAlone = true) - 0.5) < 0.0001)
        expect(tuck.update(collapse = 0.0, reveal = 1.0, pageAlone = true) == 0.0)
    }

    @Test fun aDragReversedAndLetGoMidPageFinishesTheTuckWithTheFieldsWayOut() {
        // Past the strip's height without collapsing the field all the way, then let go moving
        // up: the field springs back out, the page stays mid-page. The strip goes the rest of the
        // way under as the field comes out, it does not stay as a sliver (Codex code review 7).
        val tuck = StripTuck()
        tuck.update(collapse = 0.0, reveal = 1.0)
        var last = tuck.update(collapse = 0.85, reveal = 0.0)
        expect(last == 0.85 && !tuck.isLatched)
        for (p in listOf(0.7, 0.5, 0.2, 0.0, 0.0)) {
            val strip = tuck.update(collapse = p, reveal = 0.0, pageAlone = true)
            expect(strip >= last && strip - last < 0.1)
            last = strip
        }
        expect(last == 1.0 && tuck.isLatched)
        // The same with nothing sliding (Reduce Motion feeds the bar's rest, 0 all along).
        val still = StripTuck()
        still.update(collapse = 0.0, reveal = 1.0)
        expect(still.update(collapse = 0.0, reveal = 0.0) == 0.0)
        expect(still.update(collapse = 0.0, reveal = 0.0, pageAlone = true) == 1.0)
    }

    @Test fun underTheFingerThePageNeverTakesTheStripAheadOfTheField() {
        // A drag from the top: the page's position is fed before the field's progress in each
        // frame. The strip waits for the field (it must not go back to following the page).
        val tuck = StripTuck()
        tuck.update(collapse = 0.0, reveal = 1.0, pageAlone = true)
        expect(tuck.update(collapse = 0.0, reveal = 0.8) == 0.0)
        expect(tuck.update(collapse = 0.15, reveal = 0.8) == 0.15)
        expect(tuck.update(collapse = 0.15, reveal = 0.5) == 0.15)
        expect(!tuck.isLatched)
    }

    @ParameterizedTest
    @ValueSource(strings = ["duo", "simulator", "ipad"])
    fun ridesOnTheBandsBottomEdge(screen: String) {
        val bar = geometry(screen)
        // Following the field, latched under a returning row, and in between: the strip's bottom
        // is the band's bottom less the gap at every frame, so no page shows between them and the
        // strip never hangs below the glass.
        for ((readingScale, stripOffset) in listOf(1.0 to 0.0, 0.0 to 1.0, 0.5 to 0.5)) {
            for (step in 0..20) {
                val t = step.toDouble() / 20.0
                val reading = t * readingScale
                val strip = min(1.0, t + stripOffset)
                val band = bar.expandedBandBottom + bar.bandTranslation(reading = reading, strip = strip)
                val stripBottom = bar.stripTop + bar.stripHeight + bar.stripTranslation(reading = reading, strip = strip)
                expect(abs(band - 4.0 - stripBottom) < 0.0001)
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["duo", "simulator", "ipad"])
    fun allUnderTheLineWhenTuckedAllOutWhenNot(screen: String) {
        val bar = geometry(screen)
        expect(bar.stripVisibleFraction(reading = 0.0, strip = 0.0) == 1.0)
        expect(bar.stripVisibleTop(reading = 0.0, strip = 0.0) == bar.stripTop)
        expect(bar.stripVisibleFraction(reading = 1.0, strip = 1.0) == 0.0)
        expect(bar.stripVisibleFraction(reading = 0.0, strip = 1.0) == 0.0, "latched under an expanded row")
        var last = 1.0
        for (step in 0..20) {
            val p = step.toDouble() / 20.0
            val visible = bar.stripVisibleFraction(reading = p, strip = p)
            expect(visible <= last + 0.0001, "it only ever shrinks on the way in")
            last = visible
            // Nothing of it is ever drawn above the row band's line (over the row or the clock).
            expect(bar.stripVisibleTop(reading = p, strip = p) >= bar.stripClipTop)
        }
    }

    @Test fun softensBeforeTheLastOfItGoesUnder() {
        expect(TopChromeGeometry.stripAlpha(visible = 1.0) == 1.0)
        expect(TopChromeGeometry.stripAlpha(visible = 0.6) == 1.0)
        expect(TopChromeGeometry.stripAlpha(visible = 0.0) == 0.0)
        // Gone while a sixth of it still shows: no cut fragment of a tab under the pill.
        expect(TopChromeGeometry.stripAlpha(visible = 1.0 / 6.0) == 0.0)
        val middle = TopChromeGeometry.stripAlpha(visible = (1.0 / 6.0 + 0.6) / 2.0)
        expect(middle > 0.49 && middle < 0.51)
        var last = 0.0
        for (step in 0..20) {
            val alpha = TopChromeGeometry.stripAlpha(visible = step.toDouble() / 20.0)
            expect(alpha >= last)
            last = alpha
        }
    }

    @Test fun pageRoomGivenBackWhileReading() {
        // The Duo's inner screen: the page starts at 117 at its top, at the slim band (73) while
        // reading; the strip's 44 pt pocket is the page's.
        val duo = device(strip = strip)
        expect(duo.expandedInset == 117.0 && duo.obscuredInset == 45.0)
        expect(duo.stripClipTop == 73.0, "the status row's bottom: the strip never shows over the clock")
        // iPad Pro 13" (a 24 pt status bar across the width): 112 at the top, 54 while reading.
        val iPad = TopChromeGeometry(width = 1376.0, safeTop = 24.0, stripHeight = strip)
        expect(iPad.expandedInset == 112.0 && iPad.obscuredInset == 54.0)
        expect(iPad.stripClipTop == 74.0, "under the row")
    }

    /**
     * The bar coming back mid-page pushes the page down by what the band grows over it, frame by
     * frame, so the first visible line stays just under the band; nothing moves when it goes.
     */
    @ParameterizedTest
    @ValueSource(strings = ["duo", "simulator", "ipad"])
    fun theBandComingBackPushesThePageByItsGrowth(screen: String) {
        val bar = geometry(screen)
        val row = bar.rowBandBottom - bar.collapsedBandBottom
        // Frame by frame over a reveal: the pushes add up to the row's part of the band.
        var total = 0.0
        var last = 1.0
        for (index in 20 downTo 0) {
            val step = index.toDouble() / 20.0
            total += bar.bandGrowth(from = last, to = step)
            last = step
        }
        expect(abs(total - row) < 0.001)
        // The first line under the band stays under it: its distance below the band's bottom
        // never shrinks at any frame.
        fun bandBottom(p: Double) = bar.expandedBandBottom + bar.bandTranslation(reading = p, strip = 1.0)
        var offset = 900.0
        val start = -bar.expandedInset
        val line = 1000.0 // the line's place in the page
        last = 1.0
        for (index in 10 downTo 0) {
            val step = index.toDouble() / 10.0
            offset = TopChromeGeometry.pushedOffset(offset, start = start, growth = bar.bandGrowth(from = last, to = step))
            last = step
            expect((line - offset) - bandBottom(step) >= (line - 900.0) - bandBottom(1.0) - 0.001)
        }
        // Going away it never pulls the page; nor past the page's top; nor a page at its top.
        expect(bar.bandGrowth(from = 0.0, to = 1.0) == 0.0)
        expect(TopChromeGeometry.pushedOffset(start + 5.0, start = start, growth = 20.0) == start)
        expect(TopChromeGeometry.pushedOffset(start, start = start, growth = 20.0) == start)
    }

    /**
     * A move up mid-page (owner, 2026-12-18), the shell's own sequence frame by frame
     * (`followUpwardDrag`): the field follows the finger 1:1 over 56 pt; after 8 pt up the strip
     * joins where it is drawn, and from there the band's bottom moves exactly with the page under
     * the finger (`strip(forBandBottom:reading:)`), never ahead of it, with no jump at the join. A
     * turn back down takes the strip back under with the finger, and the field arriving collapsed
     * latches it again; up again, the strip comes all the way out and stays out at the top end.
     */
    @ParameterizedTest
    @ValueSource(strings = ["duo", "simulator", "ipad"])
    fun aMoveUpMidPageBringsTheStripWithTheFinger(screen: String) {
        val bar = geometry(screen)
        val distance = 56.0
        val join = 8.0
        val tuck = StripTuck()
        tuck.update(collapse = 0.5, reveal = 0.0)
        var strip = tuck.update(collapse = 1.0, reveal = 0.0)
        expect(tuck.isLatched)
        var field = 1.0
        var travel = 0.0
        var target: Double? = null
        fun drawn() = bar.expandedBandBottom + bar.bandTranslation(reading = field, strip = strip)
        // One scroll callback: the field's step, then the strip's part, then one draw.
        fun step(delta: Double) {
            val before = drawn()
            val underFinger = target != null
            field = min(max(field + delta / distance, 0.0), 1.0)
            val bottom = target
            if (bottom != null) {
                if (tuck.isLatched || tuck.fingerStrip == null) {
                    target = null
                } else {
                    val s = bar.strip(forBandBottom = bottom - delta, reading = field)
                    target = bar.expandedBandBottom + bar.bandTranslation(reading = field, strip = s)
                    tuck.follow(s)
                }
            } else if (delta < 0.0) {
                val was = travel
                travel -= delta
                if (was < join && travel >= join && tuck.isLatched) {
                    target = drawn()
                    tuck.follow(strip)
                }
            } else {
                travel = 0.0
            }
            strip = tuck.update(collapse = field, reveal = 0.0)
            // The band never runs ahead of the page under the finger and never grows on a move
            // down. Under the finger it shrinks no faster than the collapse itself does (where the
            // field passes the strip, the field leads, as in any collapse: that only uncovers).
            val moved = drawn() - before
            if (delta < 0.0) {
                expect(moved <= -delta + 0.01 && moved >= -0.01, "band $moved for a ${-delta} pt move up")
            } else {
                expect(moved <= 0.01, "band $moved for a $delta pt move down")
                val collapseRate = (bar.expandedBandBottom - bar.collapsedBandBottom) / distance
                if (underFinger) { expect(moved >= -delta * collapseRate - 0.01, "band $moved under the finger for a $delta pt move down") }
            }
        }
        // Up 6 pt: the field moves, the strip stays under.
        repeat(4) { step(-1.5) }
        expect(strip == 1.0 && tuck.isLatched)
        // On up: joined, then out with the finger.
        repeat(80) { step(-1.5) }
        expect(field == 0.0 && strip == 0.0 && !tuck.isLatched)
        // Further up past the end: nothing kept, so a turn answers at once.
        repeat(20) { step(-1.5) }
        step(1.5)
        expect(strip > 0.0, "the turn takes the strip back under at once")
        // Down until the field is collapsed and the strip under (the band follows the finger, so
        // the strip arrives after the field): it latches again.
        repeat(80) { step(1.5) }
        expect(field == 1.0 && strip == 1.0 && tuck.isLatched)
        // The lift with the strip part way out toward an expanded bar: release rides the field.
        travel = 0.0
        repeat(20) { step(-1.5) }
        expect(strip < 1.0 && strip > 0.0)
        tuck.release(current = strip, collapse = field)
        var last = strip
        while (field > 0.0) {
            field = max(0.0, field - 0.05)
            val s = tuck.update(collapse = field, reveal = 0.0)
            expect(s <= last + 0.0001)
            last = s
        }
        expect(last == 0.0)
        strip = last
        target = null
        // Up and joined again from collapsed, then lifted toward the collapsed bar: the strip's
        // own spring (`tuckFingerStrip`) takes the finger's strip to 1 beside the field's snap,
        // never jumping, and it latches once both are there.
        repeat(60) { step(1.5) }
        expect(tuck.isLatched)
        travel = 0.0
        repeat(16) { step(-1.5) }
        expect(field < 1.0 && strip < 1.0 && !tuck.isLatched)
        last = strip
        var finger = tuck.fingerStrip ?: 1.0
        while (field < 1.0 || finger < 1.0) {
            field = min(1.0, field + 0.05)
            finger = min(1.0, finger + 0.04)
            tuck.follow(finger)
            val s = tuck.update(collapse = field, reveal = 0.0)
            expect(s >= last - 0.0001 && s - last <= 0.06)
            last = s
        }
        expect(last == 1.0 && tuck.isLatched && tuck.fingerStrip == null)
    }

    /**
     * The strip coming out mid-page pushes the page by its part of the band, as the row does:
     * the pushes over a whole reveal add up to the strip's height and its gap, and going under
     * pulls nothing.
     */
    @ParameterizedTest
    @ValueSource(strings = ["duo", "simulator", "ipad"])
    fun theStripComingBackPushesThePageByItsGrowth(screen: String) {
        val bar = geometry(screen)
        val part = bar.expandedBandBottom - bar.rowBandBottom
        expect(part > 0.0)
        var total = 0.0
        var last = 1.0
        for (index in 20 downTo 0) {
            val step = index.toDouble() / 20.0
            total += bar.stripGrowth(from = last, to = step)
            last = step
        }
        expect(abs(total - part) < 0.001)
        expect(bar.stripGrowth(from = 0.0, to = 1.0) == 0.0)
        // Row and strip together are the band's whole growth from the slim band to the expanded.
        val whole = bar.bandGrowth(from = 1.0, to = 0.0) + bar.stripGrowth(from = 1.0, to = 0.0)
        expect(abs(whole - (bar.expandedBandBottom - bar.collapsedBandBottom)) < 0.001)
        // No strip, nothing to push.
        expect(TopChromeGeometry(width = 1376.0, safeTop = 24.0, stripHeight = 0.0).stripGrowth(from = 1.0, to = 0.0) == 0.0)
    }

    /**
     * The page's obscured top is the band's visible bottom at every step (owner, 2026-12-02): a
     * fixed header sits just under the bar collapsing, regrowing mid-page with the strip tucked,
     * and with the whole bar out; never above the slim band, never below the expanded bar.
     */
    @ParameterizedTest
    @ValueSource(strings = ["duo", "simulator", "ipad"])
    fun thePagesObscuredTopIsTheBandsVisibleBottom(screen: String) {
        val bar = geometry(screen)
        for (index in 0..20) {
            val p = index.toDouble() / 20.0
            for (strip in listOf(p, 1.0)) {
                val drawn = bar.expandedBandBottom + bar.bandTranslation(reading = p, strip = strip)
                expect(abs(bar.pageObscuredTop(reading = p, strip = strip) - drawn) < 0.001)
            }
        }
        expect(bar.pageObscuredTop(reading = 0.0, strip = 0.0) == bar.expandedBandBottom)
        expect(bar.pageObscuredTop(reading = 0.0, strip = 1.0) == bar.rowBandBottom, "mid-page, the strip tucked: the row's band")
        expect(bar.pageObscuredTop(reading = 1.0, strip = 1.0) == bar.obscuredInset, "reading: the slim band")
        expect(bar.pageObscuredTop(reading = 1.4, strip = 1.0) == bar.obscuredInset)
    }
}
