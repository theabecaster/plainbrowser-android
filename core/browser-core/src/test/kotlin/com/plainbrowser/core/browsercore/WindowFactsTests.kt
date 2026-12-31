package com.plainbrowser.core.browsercore

import kotlin.math.roundToInt
import org.junit.jupiter.api.Test

/** From what Android says of a window to the layout rule's input (docs/plan/01, 2.16). */
class WindowFactsTests {
    /** The inner screen of a large foldable, as in the row `fold-inner`. */
    private val inner = LayoutSize(852.0, 883.0)
    private fun upright(x: Double, width: Double = 0.0, height: Double = inner.height, isSeparating: Boolean = true) =
        LayoutFold(LayoutRect(x, 0.0, width, height), isSeparating)
    private fun across(y: Double, height: Double = 0.0, isSeparating: Boolean = true) = LayoutFold(LayoutRect(0.0, y, inner.width, height), isSeparating)
    private fun facts(vararg folds: LayoutFold, size: LayoutSize = inner) = WindowFacts(size, folds = folds.toList())

    // The window

    @Test fun thePagesHaveTheWindowLessItsSidesDownToTheEdge() {
        val input = WindowFacts(LayoutSize(900.0, 500.0), WindowSides(left = 30.0, top = 24.0, right = 48.0, bottom = 20.0)).input()
        expect(input.pageArea == LayoutRect(30.0, 24.0, 822.0, 476.0), "${input.pageArea}")
    }

    /** iOS's size classes are the window's, and no side changes them. */
    @Test fun theWindowIsRegularNotThePages() {
        val sides = WindowSides(left = 10.0, top = 24.0, right = 10.0, bottom = 24.0)
        val both = WindowFacts(LayoutSize(600.0, 480.0), sides).input()
        expect(both.isRegularWidth && both.isRegularHeight)
        val neither = WindowFacts(LayoutSize(599.0, 479.0), sides).input()
        expect(!neither.isRegularWidth && !neither.isRegularHeight)
    }

    /** The page area decides on the bar: a cutout's side takes the top bar from a window of 660. */
    @Test fun aSideCountsForTheBar() {
        expect(DuoLayout(WindowFacts(LayoutSize(660.0, 700.0)).input()).chromeOnTop)
        expect(!DuoLayout(WindowFacts(LayoutSize(660.0, 700.0), WindowSides(left = 24.0)).input()).chromeOnTop)
    }

    @Test fun whatCoversTheBarIsHandedOn() {
        val buttons = LayoutRect(860.0, 0.0, 140.0, 40.0)
        val input = WindowFacts(LayoutSize(1000.0, 700.0), occlusions = listOf(buttons)).input().copy(chromeBand = 2.0..46.0)
        expect(DuoLayout(input).chromeLane == 0.0..860.0)
    }

    /** Pixels, dp and pixels again: the bar's sides on a phone are what the system says, to the pixel. */
    @Test fun aPhonesBarStandsWhereItStood() {
        class Phone(val width: Int, val height: Int, val dpi: Int, val left: Int = 0, val right: Int = 0)
        val phones = listOf(
            Phone(720, 1280, 320), Phone(1080, 2424, 420), Phone(1080, 2424, 540), Phone(1344, 2992, 480), Phone(1440, 3168, 640), Phone(1440, 3168, 720),
            Phone(1080, 2364, 390), Phone(1280, 720, 320, right = 96), Phone(2424, 1080, 420, left = 142), Phone(2424, 1080, 420, left = 142, right = 126),
            Phone(2992, 1344, 480, left = 175), Phone(2992, 1344, 480, right = 175)
        )
        for (phone in phones) {
            val density = (phone.dpi / 160f).toDouble()
            // The camera, at the top of an upright phone and at the side of a turned one.
            val camera = if (phone.width < phone.height) LayoutRect(phone.width / 2 / density - 20, 0.0, 40.0, 50.0) else LayoutRect(0.0, phone.height / 2 / density - 20, 50.0, 40.0)
            val size = LayoutSize(phone.width / density, phone.height / density)
            val input = WindowFacts(size, WindowSides(phone.left / density, 24.0, phone.right / density, 24.0), listOf(camera)).input()
                .copy(chromeBand = size.height - 72..size.height - 24)
            val layout = DuoLayout(input)
            val name = "${phone.width} by ${phone.height} at ${phone.dpi}"
            expect(!layout.chromeOnTop && !layout.showsStrip && layout.paneFrames.size == 1, name)
            expect((layout.chromeLane.start * density).roundToInt() == phone.left, name)
            expect(phone.width - (layout.chromeLane.endInclusive * density).roundToInt() == phone.right, name)
            expect(WindowFacts(size).clearPart(layout) == null, name)
        }
    }

    /** Below the narrowest phone: the phone's bar over the whole width, and a pill in it. */
    @Test fun aNarrowWindowHasThePhonesBar() {
        for (width in listOf(359.0, 320.0, 220.0)) {
            val layout = DuoLayout(WindowFacts(LayoutSize(width, 700.0)).input())
            expect(!layout.chromeOnTop && layout.chromeLane == 0.0..width, "$width")
            val slots = PhoneBarSlots(BarSpan(0.0, width), setOf(BarButtonKind.Back, BarButtonKind.Messages, BarButtonKind.More), isBesidePill = false)
            expect(slots.pill.width >= 48.0, "$width: ${slots.pill}")
        }
    }

    // Folds

    @Test fun aBookDividesAndAFlatScreenDoesNot() {
        val book = facts(upright(426.0)).input()
        expect(book.division == LayoutRect(426.0, 0.0, 0.0, 883.0) && book.isDivisionActive)
        expect(DuoLayout(book).chromeLane == 0.0..414.0, "${DuoLayout(book).chromeLane}")
        val flat = facts(upright(426.0, isSeparating = false)).input()
        expect(flat.division?.minX == 426.0 && !flat.isDivisionActive && DuoLayout(flat).chromeLane == 0.0..852.0)
        val laptop = facts(across(441.0)).input()
        expect(laptop.division == null && DuoLayout(laptop).chromeLane == 0.0..852.0)
    }

    /** In split screen the fold can lie in the other window, or on the line between the two. The library checks a fold's length, not its place. */
    @Test fun aFoldOutsideTheWindowIsNone() {
        for (x in listOf(-300.0, 0.0, 852.0, 1200.0)) expect(facts(upright(x)).input().division == null, "$x")
        for (y in listOf(-300.0, 0.0, 883.0, 1200.0)) {
            val window = facts(across(y))
            expect(window.clearPart(DuoLayout(window.input())) == null, "$y")
        }
        expect(facts(upright(1200.0, width = 34.0)).input().division == null && facts(upright(-34.0, width = 34.0)).input().division == null)
        // It neither divides nor takes the place of the one that is inside.
        val both = facts(upright(-10.0), upright(700.0)).input()
        expect(both.division?.minX == 700.0 && both.gutters.isEmpty())
    }

    /** The other half of a hinge belongs to the window beside. */
    @Test fun aHingeCountsAsFarAsItIsInside() {
        expect(facts(upright(835.0, width = 34.0)).input().division == LayoutRect(835.0, 0.0, 17.0, 883.0))
        val left = facts(upright(-17.0, width = 34.0))
        expect(left.input().division == LayoutRect(0.0, 0.0, 17.0, 883.0))
        expect(DuoLayout(left.input()).chromeLane == 29.0..852.0)
    }

    /** After a turn or a new size the last fold is still the old window's: it is as long as that one was. */
    @Test fun aFoldOfTheWindowAsItWasIsNone() {
        val turned = LayoutSize(883.0, 852.0)
        expect(facts(upright(426.0), size = turned).input().division == null)
        val laptop = facts(across(441.0), size = turned)
        expect(laptop.clearPart(DuoLayout(laptop.input())) == null)
        // A pixel lost on the way to dp is not another window.
        expect(facts(upright(426.0, height = 882.6)).input().division != null)
    }

    // The sheet's part

    private fun part(facts: WindowFacts, focused: Int = 0) = facts.clearPart(DuoLayout(facts.input().copy(paneCount = 2, focusedPane = focused)))

    @Test fun aBooksSheetStandsOnThePagesSide() {
        val book = facts(upright(426.0))
        expect(part(book) == LayoutRect(0.0, 0.0, 426.0, 883.0))
        expect(part(book, focused = 1) == LayoutRect(426.0, 0.0, 426.0, 883.0))
        val hinge = facts(upright(409.0, width = 34.0))
        expect(part(hinge) == LayoutRect(0.0, 0.0, 409.0, 883.0) && part(hinge, focused = 1) == LayoutRect(443.0, 0.0, 409.0, 883.0))
        // One page over both: where its bar went.
        val one = facts(upright(300.0))
        expect(one.clearPart(DuoLayout(one.input())) == LayoutRect(300.0, 0.0, 552.0, 883.0))
    }

    @Test fun aLaptopsSheetStandsInTheLowerHalf() {
        expect(part(facts(across(441.0))) == LayoutRect(0.0, 441.0, 852.0, 442.0))
        expect(part(facts(across(424.0, height = 34.0))) == LayoutRect(0.0, 458.0, 852.0, 425.0))
    }

    @Test fun aFlatScreensSheetHasTheWindow() {
        expect(part(facts()) == null)
        expect(part(facts(upright(426.0, isSeparating = false))) == null && part(facts(across(441.0, isSeparating = false))) == null)
        expect(part(facts(upright(409.0, width = 34.0, isSeparating = false))) == null)
    }

    @Test fun betweenTwoFoldsASheetStandsBetweenThem() {
        val size = LayoutSize(1100.0, 883.0)
        val three = facts(upright(300.0), upright(800.0), size = size)
        val layout = DuoLayout(three.input())
        expect(layout.chromeLane == 312.0..788.0, "${layout.chromeLane}")
        expect(three.clearPart(layout) == LayoutRect(300.0, 0.0, 500.0, 883.0))
    }

    // What asks for a layout

    @Test fun onlyWhatIsNewAsksForALayout() {
        var asked = 0
        val input = WindowInput { asked += 1 }
        val sides = WindowSides(top = 24.0, bottom = 24.0)
        val folds = listOf(upright(426.0))
        input.covered(sides, emptyList())
        input.covered(sides, emptyList())
        expect(asked == 1, "$asked")
        input.folded(emptyList())
        expect(asked == 1, "a phone that does not fold is told so, and nothing moves")
        input.folded(folds)
        input.folded(folds.toList())
        expect(asked == 2, "$asked")
        // The layout is under way when the size comes.
        input.sized(inner)
        expect(asked == 2 && input.facts == WindowFacts(inner, sides, emptyList(), folds))
    }

    /** A window made anew stands right at once, and hears the same again. */
    @Test fun aWindowMadeAnewKnowsItsFold() {
        var asked = 0
        val folds = listOf(upright(426.0))
        val input = WindowInput(folds) { asked += 1 }
        input.sized(inner)
        expect(DuoLayout(input.facts.input()).chromeLane == 0.0..414.0)
        input.folded(folds)
        expect(asked == 0)
    }
}
