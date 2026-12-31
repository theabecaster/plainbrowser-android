package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds

// A chat's gallery (docs/research/chat-gallery-design.md).

/**
 * The most gallery pins the account's settings record carries. A pin is about 50 bytes in the sealed JSON, so 200 are about 10 KB of the
 * record's 64 KiB, beside up to 500 hidden marks and the trust entries. Past it a pin stays on the phone that made it, never dropped.
 */
val FixedChoices.messagesGalleryPinsSynced get() = 200
/**
 * A gallery tile is at most this wide: columns are the fewest that keep every tile under it, three at least (the SE: 3 of 124 pt; most
 * phones: 4 of about 100; a 580 pt sheet: 5). From the bounds, never the device.
 */
val FixedChoices.messagesGalleryTileMaxWidth get() = 132.0
val FixedChoices.messagesGalleryMinColumns get() = 3
/** The gap between tiles, as the Photos app's grid. */
val FixedChoices.messagesGalleryTileGap get() = 2.0
/**
 * Pictures decoded at once while scrolling: enough to keep ahead of a fling, few enough that the decoder never takes the cores the scroll
 * needs.
 */
val FixedChoices.messagesGalleryDecodes get() = 4
/** How far ahead of the screen the next page is asked for, in screen heights. */
val FixedChoices.messagesGalleryPageAhead get() = 2.0
/**
 * Pages the viewer reads, at most, to find its next photo or video when the pages it reads bring only ones not here yet; after that it
 * ends where it is, and the next swipe near the end tries again. Bounds the reads one swipe can cause.
 */
val FixedChoices.messagesGalleryViewerPageTries get() = 5
/**
 * Pages read in a row at once when each brings only items the visit covers (nothing on screen asks for the next): 10 pages are 400
 * messages; past that the tab's cover waits for a scroll to it. Keeps a covered chat from being read to its end for nothing.
 */
val FixedChoices.messagesGalleryCoveredReads get() = 10
/** Info's first height shows the first row of tiles and this share of the next: the list reads as going on below (lead, 2026-12-10). */
val FixedChoices.messagesGalleryFoldNextRow get() = 0.3
/**
 * Show in Chat or a card's tap while the chat is already reading an earlier page: it waits for that page, checking every 100 ms, at most
 * this many times (5 s), then gives up.
 */
val FixedChoices.messagesGalleryRevealWaits get() = 50
/**
 * A window shorter than this (the Duo's inner screen in landscape, its outer screen, the SE) puts its header in one row, picture beside
 * the name, so the tabs and a full row of tiles show at the first height (lead, 2026-12-11).
 */
val FixedChoices.messagesInfoCompactHeaderBelowHeight get() = 700.0
/**
 * A Pin's move waits for the hold menu's close (its preview goes back to the tile's place first). The close takes about 0.4 s; if its end
 * never comes, the move starts after this, so a pin is never left unmoved.
 */
val FixedChoices.messagesGalleryMenuCloseWait get() = 800.milliseconds
/**
 * Reads of an action's one item at the gate while the chat keeps changing under it (each read is one message, about a millisecond): three
 * cover a burst of changes; past them the action is refused rather than run on an answer older than the model.
 */
val FixedChoices.messagesGalleryGateReads get() = 3
