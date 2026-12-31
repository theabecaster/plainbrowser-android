package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * The side pane's picker on the model (owner, 2026-12-07: "the tab switcher titles looks
 * squished"): the selected segment holds its glyph and word at their own sizes, or drops the
 * word, and nothing is ever laid out narrower than what it holds.
 */
class SidePanePickerLayoutTests {
    /**
     * The four glyphs (about 24 pt) and words at the default text size: Reader, Find, History,
     * Messages.
     */
    private val glyph = 24.0
    private val labels: List<Double> = listOf(46.0, 28.0, 47.0, 63.0)

    @Test fun theSelectedSegmentWrapsItsGlyphAndWordEvenly() {
        val layout = SidePanePickerLayout(available = 400.0, glyph = glyph, labels = labels, selected = 3)
        expect(layout.showsLabel)
        expect(layout.spans[3].width == 116.0)
        for (i in 0 until 3) { expect(layout.spans[i].width == 44.0, "the others keep the glyph's 44 pt target") }
    }

    /**
     * The touch areas tile the whole track with no dead gap, at every width and selection: the
     * 37 pt segments of the narrowest pane meet their neighbours, and the first and last take
     * the track's end insets (design review, 2026-12-07). The picker gives them the header's full
     * 44 pt height.
     */
    @Test fun touchAreasTileTheTrackEdgeToEdge() {
        for (selected in 0 until 4) {
            for (available in 150..600 step 7) {
                val layout = SidePanePickerLayout(available = available.toDouble(), glyph = glyph, labels = labels, selected = selected)
                val touch = layout.touchSpans
                expect(touch.size == layout.spans.size)
                expect(touch.firstOrNull()?.x == 0.0)
                expect(touch.lastOrNull()?.maxX == layout.trackWidth)
                for (i in 1 until touch.size) { expect(touch[i].x == touch[i - 1].maxX, "no gap at $available") }
                for ((area, span) in touch.zip(layout.spans)) {
                    expect(area.x <= span.x && area.maxX >= span.maxX, "each covers its own segment")
                }
            }
        }
    }

    @Test fun segmentsSitEdgeToEdgeInsideTheTrack() {
        val layout = SidePanePickerLayout(available = 400.0, glyph = glyph, labels = labels, selected = 1)
        val inset = 3.0
        expect(layout.spans.firstOrNull()?.x == inset)
        for (i in 1 until layout.spans.size) { expect(layout.spans[i].x == layout.spans[i - 1].maxX) }
        expect(layout.trackWidth == layout.spans.last().maxX + inset)
    }

    /**
     * Every section selected, at every width from the pane's narrowest to the widest: the track
     * never passes the room it has once the glyphs fit, and the word shows only when whole.
     */
    @Test fun theWordIsDroppedNeverSqueezed() {
        for (selected in 0 until 4) {
            for (available in 150..600) {
                val layout = SidePanePickerLayout(available = available.toDouble(), glyph = glyph, labels = labels, selected = selected)
                val whole = 12.0 * 2.0 + glyph + 5.0 + labels[selected]
                if (layout.showsLabel) {
                    expect(layout.spans[selected].width >= whole, "the word fits whole at $available")
                }
                if (available >= 182) {
                    expect(layout.trackWidth <= available, "inside the room at $available")
                }
                for (span in layout.spans) {
                    expect(span.width >= glyph + 2.0 * 1.0, "a glyph is never cut")
                }
            }
        }
    }

    /**
     * The pane at its narrowest (250 pt) leaves 157 pt beside Expand and Close: four glyphs share
     * it, no word.
     */
    @Test fun theNarrowestPaneSharesTheRoomBetweenTheGlyphs() {
        val layout = SidePanePickerLayout(available = 157.0, glyph = glyph, labels = labels, selected = 2)
        expect(!layout.showsLabel)
        expect(layout.spans.map { it.width }.toSet().size == 1, "equal glyph segments")
        expect(layout.trackWidth <= 157.0)
    }

    /**
     * Room for Find's word but not for Messages': the word depends on the section, the glyphs
     * stay put.
     */
    @Test fun aShortWordShowsWhereALongOneWouldNot() {
        val available: Double = 3.0 * 44.0 + 2.0 * 3.0 + 90.0
        val find = SidePanePickerLayout(available = available, glyph = glyph, labels = labels, selected = 1)
        val messages = SidePanePickerLayout(available = available, glyph = glyph, labels = labels, selected = 3)
        expect(find.showsLabel)
        expect(!messages.showsLabel)
    }

    /**
     * The narrowest pane at the largest text size the picker takes (a 30 pt glyph): four glyphs
     * still fit beside Expand and Close.
     */
    @Test fun theNarrowestPaneHoldsTheLargestGlyphs() {
        val layout = SidePanePickerLayout(available = 157.0, glyph = 30.0, labels = labels.map { it * 1.5 }, selected = 3)
        expect(!layout.showsLabel)
        expect(layout.trackWidth <= 157.0)
        for (span in layout.spans) { expect(span.width >= 32.0) }
    }

    @Test fun theLargestTextSizesKeepTheirTargets() {
        // At AX sizes the glyph is about 30 pt and the words about half again as wide.
        val layout = SidePanePickerLayout(available = 300.0, glyph = 30.0, labels = labels.map { it * 1.5 }, selected = 0)
        for (span in layout.spans.drop(1)) {
            expect(span.width == 50.0)
        }
    }
}
