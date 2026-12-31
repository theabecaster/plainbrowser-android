package com.plainbrowser.core.browsercore

// The side pane's section picker (owner, 2026-12-07: "the tab switcher titles looks squished"; docs/decisions.md, "The side pane's
// picker"). Sizes are dp.

/**
 * The track's inset around the segments: the selection's pill sits this far inside it, as the system's segmented control draws its thumb.
 */
val FixedChoices.sidePanePickerInset get() = 3.0
/** Each side of a glyph's segment: a 24 pt glyph gets the 44 pt target. */
val FixedChoices.sidePanePickerGlyphPadding get() = 10.0
/** The selected segment's ends around its glyph and word: the pill wraps both evenly. */
val FixedChoices.sidePanePickerLabelPadding get() = 12.0
/** Between the selected segment's glyph and its word. */
val FixedChoices.sidePanePickerLabelGap get() = 5.0
/** A segment's width where the room allows (docs/ui-reference.md: 44 pt targets). */
val FixedChoices.sidePanePickerTarget get() = 44.0
/**
 * The least room each side of a glyph when the pane is at its narrowest (250 pt beside Expand and Close leaves 157 pt for four): the
 * glyphs share the room equally (about 37 pt each, targets as tall as the header's 44 pt), and even at the largest text size (a 30 pt
 * glyph) four still fit.
 */
val FixedChoices.sidePanePickerGlyphClearance get() = 1.0
