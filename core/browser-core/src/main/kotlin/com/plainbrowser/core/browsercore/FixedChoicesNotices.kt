package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Moderation notices and appeals (docs/research/mod-notices-design.md §7, docs/messages-api.md §12b). Every number is the server's; the
// app only mirrors it, so a person is never told something the server would refuse.

/**
 * An appeal says, after trimming, at least 10 characters: enough for "Not spam, my own site". The server refuses fewer (`400
 * bad_request`); the send arrow stays off below it.
 */
val FixedChoices.moderationAppealMinCharacters get() = 10
/**
 * At most 1,000 characters (Unicode scalars, after the server's cleaning): long enough to make a case, short enough for one person to read
 * whole.
 */
val FixedChoices.moderationAppealMaxCharacters get() = 1000
/** And at most 4,000 UTF-8 bytes, the server's second bound. */
val FixedChoices.moderationAppealMaxBytes get() = 4000
/**
 * The counter shows only in the last 100 characters: a number nobody needs earlier is noise (owner, 2026-12-04: every string earns its
 * place).
 */
val FixedChoices.moderationAppealCounterFrom get() = 900
/**
 * Once past the limit by this many characters, the counter stops counting further (it still shows red past the limit, without cleaning an
 * uncapped paste on every keystroke; review 133-7).
 */
val FixedChoices.moderationAppealCounterOverLimit get() = 100
/**
 * Inside the app (the Passport and Notices opening) the list is read again at most this often: each read costs one of the account's 120 an
 * hour, and a decision is never minutes-urgent. Each activation reads once whatever this says (design §7).
 */
val FixedChoices.noticesRefreshInterval get() = 30.seconds
/**
 * The acknowledgment names at most 50 entries a call (the server's bound), and a page holds at most as many: a page with more is not used.
 */
val FixedChoices.noticesSeenBatch get() = 50
/**
 * A Notices answer is read up to this many bytes and refused past it, as it arrives: the read runs unasked, so a broken answer must never
 * take the memory. A full page (50 entries) is at most about 1 MB.
 */
val FixedChoices.noticesAnswerBytes get() = 2L shl 20
/**
 * A comment's words show at most this many characters (Unicode scalars), the server's own bound on a comment: anything longer is not the
 * server's and is clipped there.
 */
val FixedChoices.noticesTextScalars get() = 500
/** A moderator's note to an appeal, at most this many (the server's bound). */
val FixedChoices.noticesNoteScalars get() = 280
/**
 * An entry's id is at most this many characters: the server's ids are UUIDs (36), so this only refuses what no server sends, without tying
 * the app to one id format (review 120-2).
 */
val FixedChoices.noticesIDMaxLength get() = 64
/**
 * An acknowledgment can answer a newer revision of the same entry, which is acknowledged in turn; this many rounds at most, so a server
 * that keeps moving never holds the screen.
 */
val FixedChoices.noticesSeenRounds get() = 3
/**
 * The open's toast reads on until every unseen entry is read, this many pages at most: the server lists every unseen entry first, 50 a
 * page, and nothing caps how many there are, so a removal can sit past any fixed few pages. Twenty pages are a thousand unseen entries,
 * more than any account gathers in the year they are kept; each page is one of the account's 120 reads an hour.
 */
val FixedChoices.noticesToastPages get() = 20
/**
 * A row on screen the list no longer places is looked for this many pages deep, then read on its own, so a broken server that answers with
 * nothing new under a new cursor never spends the account's reads. Five pages are 250 entries, past any row a person scrolled to.
 */
val FixedChoices.noticesPlacePages get() = 5
/**
 * The list's end stops at Try Again after this many pages in a row that placed nothing new: a broken server would otherwise have it ask
 * forever, spending the 120 reads an hour that appeals need too. Three is past any real list, and Try Again asks one page each tap.
 */
val FixedChoices.noticesBarrenPages get() = 3
/**
 * A limit's wait (429) is taken from the server only up to a day, its longest limit; a missing, broken or larger value waits a minute or a
 * day, never a wait the app cannot count.
 */
val FixedChoices.noticesLimitWaitMax get() = 1.days
/** The person's own comment shows this many lines on an entry; a tap shows it whole. */
val FixedChoices.noticesTextLines get() = 6
/**
 * An appeal draft is kept across a quit up to this many characters, ten times what an appeal may hold: the words are saved after a pause,
 * and a huge paste (which cannot be sent before it is cut down) must not make saves write it whole (review 125-3).
 */
val FixedChoices.noticesDraftKeptCharacters get() = 10_000
/**
 * Appeal drafts are written this long after the last keystroke: a pause in typing is when a draft is worth keeping, and a kill within half
 * a second of a keystroke loses at most that keystroke's change. Backgrounding, sending, clearing and signing out write at once.
 */
val FixedChoices.noticesDraftSaveDelay get() = 500.milliseconds
/**
 * Even without a pause in typing, dirty appeal drafts are written at least this often: continuous typing across a crash or kill loses at
 * most two seconds of words (review 135-5).
 */
val FixedChoices.noticesDraftSaveMaxInterval get() = 2.seconds
