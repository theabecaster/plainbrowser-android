package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// The card for a message that arrives while Plain is in front (docs/research/in-app-notices.md).

/** How long the card stays: a name and a short line are read in about 4 s (a toast's time). */
val FixedChoices.inAppNoticeDuration get() = 4.seconds
/** A second line of words gets 2 s more. */
val FixedChoices.inAppNoticeLongDuration get() = 6.seconds
/** Words past this many characters take the second line on a phone. */
val FixedChoices.inAppNoticeLongText get() = 40
/** With VoiceOver on, time to hear the announcement and move to the card. */
val FixedChoices.inAppNoticeVoiceOverDuration get() = 12.seconds
/** With another chat waiting, the card gives way after this: long enough to read a name. */
val FixedChoices.inAppNoticeMinimum get() = 2500.milliseconds
/**
 * The next chat's sticker waits for the last corner of the one before it, at most this long: with the look that finds it free, a message
 * is never held a second by a falling one.
 */
val FixedChoices.inAppNoticeNextWait get() = 700.milliseconds
/**
 * Chats that may wait behind the card. More than two would keep the top of the page busy for half a minute; the unread mark has the rest.
 */
val FixedChoices.inAppNoticeWaiting get() = 2
/** How long a card waits for the caret to leave its place before the unread mark is enough. */
val FixedChoices.inAppNoticeTypingWait get() = 20.seconds
/** How often the card looks at the screen under it, only while one is up or waiting. */
val FixedChoices.inAppNoticeCheck get() = 250.milliseconds
/** How long an unopened push waits for the app to have its message. */
val FixedChoices.inAppNoticeMessageWait get() = 2.seconds
/**
 * How long its message is followed after that, for its late words, a read or an unsend: as long as one that waited for its turn or the
 * caret can be up.
 */
val FixedChoices.inAppNoticeFollowed get() = 40.seconds
/** The widest the card gets: a phone's width, so it reads the same on an iPad. */
val FixedChoices.inAppNoticeMaxWidth get() = 420.0
/**
 * The first notice waits this long for the sticker's pipelines, out of sight: a second's delay is not seen. Past it, the same sticker
 * shows as a still view.
 */
val FixedChoices.inAppNoticeKitWait get() = 2.seconds
/** And each one this long for its words to be on their paper. */
val FixedChoices.inAppNoticePictureWait get() = 1.seconds
/** The sticker's first edge touching the page, soft: a thumb on paper, firm but not a click. */
val FixedChoices.inAppNoticeStickerTouch get() = 0.8
/** Its last corner sticking, rigid: lighter and crisper, so the two read as one press. */
val FixedChoices.inAppNoticeStickerEdge get() = 0.45
