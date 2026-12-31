package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Site Comments (docs/research/site-comments.md).

/** A comment's longest text, in Unicode scalars: room for a thought, not an article. The server refuses more. */
val FixedChoices.commentBodyLimit get() = 500
/** The counter shows from here: the last 50 characters, when the limit starts to matter. */
val FixedChoices.commentCounterFrom get() = 450
/** A report's note, as a Messages report's. */
val FixedChoices.commentNoteLimit get() = 280
/** Top-level comments a page, and replies a page: the server's sizes. A screen or two each. */
val FixedChoices.commentsPageSize get() = 30
val FixedChoices.commentRepliesPageSize get() = 20
/** Nothing shows for this long while a thread loads: a fast answer never flashes a spinner. */
val FixedChoices.commentsLoadingDelay get() = 500.milliseconds
/** A read gives up after this long: the sheet then says it couldn't load, with Try Again. */
val FixedChoices.commentsReadTimeout get() = 15.seconds
/**
 * The account's liked comments are fetched again at most this often when Plain comes to the front (and at every sign-in): hearts follow
 * the account to a new phone within the hour without a call on every switch back to the app.
 */
val FixedChoices.commentsLikesRefresh get() = 1.hours
/** The launch's fetch waits this long, so it never competes with the first page load. */
val FixedChoices.commentsLikesLaunchDelay get() = 5.seconds
/**
 * Likes lift a comment by 6 hours per doubling, at most 2 days: a much-liked comment stays near the top for a while, and a few accounts'
 * likes cannot pin anything.
 */
val FixedChoices.commentLikeRankStep get() = 6.hours
val FixedChoices.commentLikeRankCap get() = 2.days
/** A friend's comment reads as if it were a day newer: it rises, it is not pinned. */
val FixedChoices.commentFriendRankShift get() = 1.days
/**
 * The first page's index of older comments holds at most this many, and the friends lookup always asks for this many comments of distinct
 * authors, so the request says nothing.
 */
val FixedChoices.commentIndexLimit get() = 1000
val FixedChoices.commentFriendsLookup get() = 8
/** The field grows to this many lines, or this share of the sheet, whichever is less. */
val FixedChoices.commentComposerLines get() = 5
val FixedChoices.commentComposerShare get() = 0.25
/** A link shows as its host and this much of its path. */
val FixedChoices.commentLinkPathLength get() = 24
/**
 * Two links to one site are told apart for VoiceOver by their path's last part, read as words, up to this many: enough to name an article,
 * short enough to hear in passing.
 */
val FixedChoices.commentLinkSpokenWords get() = 6
/** A comment opened from a card keeps the accent on its ground for this long, at this strength. */
val FixedChoices.commentSharedTintHold get() = 1.seconds
val FixedChoices.commentSharedTintOpacity get() = 0.12
/**
 * A card's comment whose Delete was refused after the sheet said it was gone is read again until a read answers: first after this wait,
 * then twice as long each time up to the cap, so an offline phone asks rarely and a short outage still ends with the comment back.
 */
val FixedChoices.commentRestoreRetryFirst get() = 2.seconds
val FixedChoices.commentRestoreRetryCap get() = 1.minutes
/** Your Name in Comments shows the system spinner only once its first page has taken this long: a quick answer never flashes a spinner. */
val FixedChoices.commentNamesSpinnerDelay get() = 300.milliseconds
/** A pending comment's opacity until the server answers. */
val FixedChoices.commentPendingOpacity get() = 0.6
/** The text column's widest, as the summary's: a line a reader's eye can follow on an iPad. */
val FixedChoices.commentReadingWidth get() = 680.0
/** A sub-thread's indent (`Spacing.l`). */
val FixedChoices.commentReplyIndent get() = 16.0
/** Under this window height the sheet opens large: at medium the thread would be a few lines (the SE, the Duo's outer screen). */
val FixedChoices.commentsShortWindow get() = 700.0

// Site claims (docs/research/site-claim-design.md).
/**
 * The claim screen's first look at a new record. DNS services remember "no such record" for minutes, so a look before the record can exist
 * only makes it show later: nobody has added one two minutes after they first saw its value. Coming back to Plain after Copy or Send looks
 * at once.
 */
val FixedChoices.siteClaimFirstLook get() = 2.minutes
/**
 * Then a look this often while the screen is open: the server's own shortest gap, so the record is seen within half a minute of being
 * there.
 */
val FixedChoices.siteClaimLookGap get() = 30.seconds
/** After this many looks the gap grows: someone who leaves the screen open for an hour keeps inside the server's 20 looks an hour. */
val FixedChoices.siteClaimQuickLooks get() = 10
val FixedChoices.siteClaimSlowLookGap get() = 6.minutes
/**
 * "Waiting for the record." becomes "Still waiting." after this long: most records show within minutes, so an hour says something may be
 * wrong.
 */
val FixedChoices.siteClaimStillWaiting get() = 1.hours
/** How long the server looks for a new claim's record: its end less this is when it began. */
val FixedChoices.siteClaimLife get() = 7.days
