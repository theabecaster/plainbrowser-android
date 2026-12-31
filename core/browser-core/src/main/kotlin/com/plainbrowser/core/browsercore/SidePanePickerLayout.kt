package com.plainbrowser.core.browsercore

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Where each segment of the side pane's section picker sits for one selection and one width (ShellUI/SidePanePickerLayout.swift): the selected
 * segment carries its word beside its glyph where the room allows, the others keep the glyph alone, and the word is left out (never squeezed) when
 * the room is short.
 *
 * @property spans the segments, in order
 * @property showsLabel the selected segment shows its word
 * @property trackWidth the segments and the track's inset at both ends
 */
data class SidePanePickerLayout(val spans: List<Span>, val showsLabel: Boolean, val trackWidth: Double) {
    /** One segment's span along the track, from the track's leading edge. */
    data class Span(val x: Double, val width: Double) {
        val maxX: Double get() = x + width
    }

    /**
     * Each segment's touch area along the track: its span, with the track's end insets given to the first and the last, so the areas tile the whole
     * track with no dead gap. The picker gives each the header's full height.
     */
    val touchSpans: List<Span>
        get() = spans.mapIndexed { index, span ->
            val start = if (index == 0) 0.0 else span.x
            val end = if (index == spans.lastIndex) trackWidth else span.maxX
            Span(start, end - start)
        }

    companion object {
        /**
         * The layout for [selected] among segments whose glyphs are [glyph] wide (the widest of them, so every slot is the same) with words [labels]
         * wide, in [available] dp.
         */
        operator fun invoke(available: Double, glyph: Double, labels: List<Double>, selected: Int): SidePanePickerLayout {
            val inset = FixedChoices.sidePanePickerInset
            val room = swiftMax(0.0, available - 2 * inset)
            val slot = slot(glyph)
            val chosen = if (selected in labels.indices) selected else 0
            val labelled =
                if (labels.isEmpty()) 0.0
                else swiftMax(slot, ceil(FixedChoices.sidePanePickerLabelPadding * 2 + glyph + FixedChoices.sidePanePickerLabelGap + labels[chosen]))
            val showsLabel = labels.isNotEmpty() && (labels.size - 1) * slot + labelled <= room
            val width = when {
                showsLabel || labels.size * slot <= room -> slot
                // The pane at its narrowest beside Expand and Close: the glyphs share the room equally, never narrower than the glyph itself.
                else -> swiftMax(ceil(glyph + 2 * FixedChoices.sidePanePickerGlyphClearance), floor(room / labels.size))
            }
            var x = inset
            val spans = labels.indices.map { index ->
                Span(x, if (showsLabel && index == chosen) labelled else width).also { x += it.width }
            }
            return SidePanePickerLayout(spans, showsLabel, trackWidth = x + inset)
        }

        /**
         * The narrowest track that gives [count] glyphs their full slot: what the pane's header needs beside the status items to stay on their row.
         */
        fun glyphsWidth(count: Int, glyph: Double): Double = maxOf(count, 0) * slot(glyph) + 2 * FixedChoices.sidePanePickerInset

        /** A glyph's segment: the glyph with its padding on each side, never under the touch target. */
        private fun slot(glyph: Double): Double =
            swiftMax(FixedChoices.sidePanePickerTarget, ceil(glyph + 2 * FixedChoices.sidePanePickerGlyphPadding))
    }
}
