package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

// Comment mentions (docs/research/comment-mentions-design.md, sections 1, 2 and 6, "Limits"). The server keeps its own copies of the
// shared limits (`maxMentions`, `mentionNameScalars`).

/**
 * People one comment can mention: a comment to more is a broadcast, and Send in Messages exists for that. The server refuses more
 * (`malformed`).
 */
val FixedChoices.commentMentionsPerComment get() = 5
/**
 * Mention cards one friend gets from this phone in `commentMentionWindow`: bounds how often one friend is told; past it the comment still
 * posts and the name shows, with no card. Approximate by design: it bounds an honest client's slips, not an attacker.
 */
val FixedChoices.commentMentionsPerFriendPerDay get() = 5
/**
 * The span the per-friend count looks back over, how long a delivered card can still be taken back (recipients accept an `unsend` this
 * long, protocol §9), how long finished delivery rows are kept, and the age past which a card arrives as a passive, silent row: a late
 * card must not wake anyone.
 */
val FixedChoices.commentMentionWindow get() = 1.days
/**
 * A post whose answer never came is settled by reading the comment (`one`); "not there" is believed only once the last attempt is this
 * old, so a request still in flight cannot land after it. The same span paces the reads while online.
 */
val FixedChoices.commentMentionUnknownAfter get() = 10.minutes
/**
 * A Delete within this long of the comment's own time takes its mention cards back (owner decision D5): the same 2 minutes as Unsend in
 * Messages, which is what the writer means.
 */
val FixedChoices.commentMentionDeleteWindow get() = 2.minutes
/**
 * After a Delete with an unknown outcome is refused or never leaves, the comment's own state (`GET /v1/comments/{id}/mine`) is asked only
 * once the last DELETE is this old, so no earlier request is still in flight to change the answer.
 */
val FixedChoices.commentMentionDeleteSettleAfter get() = 10.minutes
/**
 * How many times a mention row's tap looks its card up again when the card's chat changed while the route waited for the window: a chat
 * that keeps changing past this sends the tap down the chat path rather than holding it.
 */
val FixedChoices.commentMentionRelookups get() = 3
/** A mention's name, in Unicode scalars: the profile name's own limit, so any name a friend can set fits. */
val FixedChoices.commentMentionNameScalars get() = 64
/** The page address a card carries, in UTF-8 bytes: the card `url`'s own limit (protocol §9). */
val FixedChoices.commentMentionPageBytes get() = 2048
/**
 * The page capsule's most lines, in footnote: an address longer than this at the current width and text size is never sent, so the writer
 * sees every character that leaves (D3).
 */
val FixedChoices.commentMentionPageLines get() = 3
