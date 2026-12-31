package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.seconds

// Add Friends (docs/research/add-friends-redesign.md §3.9).

/**
 * A typed username is looked up after typing pauses this long: long enough that a word in the middle of typing is not looked up, short
 * enough to feel like it answers.
 */
val FixedChoices.addFriendsLookupPause get() = 1.seconds
/**
 * Lookups without Return per Add Friends screen: the server allows 60 an hour (api §4), and Return still looks up after these are spent.
 */
val FixedChoices.addFriendsAutoLookups get() = 10
/** The shortest username looked up without Return: shorter prefixes are rarely whole names. */
val FixedChoices.addFriendsLookupMinLength get() = 3
/**
 * Friend requests shown before Show All: enough to answer at a glance, few enough that Nearby and the in-person ways stay on the first
 * screen.
 */
val FixedChoices.addFriendsRequestsShown get() = 3
/** Add's spinner shows only when the wait is noticeable (the slow line's rule). */
val FixedChoices.addFriendsSpinnerDelay get() = 1.seconds
