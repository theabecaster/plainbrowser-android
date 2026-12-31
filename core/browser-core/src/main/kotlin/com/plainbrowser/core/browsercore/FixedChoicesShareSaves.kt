package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

// Read Later and Add to Favorites from another app's share sheet (docs/decisions.md, "Share sheet: Read Later and Add to Favorites").

/**
 * A `.tmp-` save older than this was left by an extension iOS ended mid-write: it is never renamed into place, so it goes. A write takes
 * milliseconds; an hour leaves room for a phone whose clock moved, as Messages' handoff folder does.
 */
val FixedChoices.shareSaveTempLife get() = 1.hours
/**
 * After the app opens its database, how long the first import of the extension's saves waits: none. It is one folder listing when nothing
 * waits, and a page someone just shared should be in the reading list when they open it seconds later.
 */
val FixedChoices.shareSaveImportDelay get() = Duration.ZERO
