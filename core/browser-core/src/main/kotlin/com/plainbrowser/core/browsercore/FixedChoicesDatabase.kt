package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.seconds

// How long the databases wait. Android's own: iOS does not close a database in use, and its durable checkpoint does not wait.

/**
 * How long a checkpoint that must survive a loss of power waits for readers with an older view. New writes wait behind it, so it is short;
 * after it only this step is due again. A person's read ends in milliseconds: two seconds pass only when an export runs beside it.
 */
val FixedChoices.durableCheckpointWait get() = 2.seconds
/**
 * A profile's database that nobody used for this long is closed. A minute keeps it open while someone goes back and forth between two
 * profiles, and still gives its memory back soon. Not measured yet (docs/plan/04, D6).
 */
val FixedChoices.idleDatabaseClose get() = 60.seconds
/** An observer whose read failed for a passing reason (a lock, no memory, a file that cannot be read now) reads again after this long. */
val FixedChoices.observerRetryWait get() = 1.seconds
