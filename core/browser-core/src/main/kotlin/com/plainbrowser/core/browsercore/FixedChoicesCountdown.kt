package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Countdowns on messages (docs/research/chat-timer-plan.md §4, §14). The protocol's own bounds (60 s to 4 h, +5 min three times, 4 an hour
// per chat) are `MessagesRules`. The 4 an hour stay even with one running countdown per chat (owner, 2026-12-14): without them, Cancel
// then start again would push a new card to every member each time. No daily limit across chats (owner, 2026-12-15).

/**
 * The times offered when Send is held or under + › Countdown (§4.1): game nights are minutes away; no custom time, no date picker (owner,
 * 2026-12-09: opinionated and simple).
 */
val FixedChoices.messagesCountdownPresets get() = messagesCountdownPresetsValue
private val messagesCountdownPresetsValue = listOf(5.minutes, 10.minutes, 20.minutes, 30.minutes, 1.hours)
/** "Now" becomes the quiet record 15 minutes after zero (§4.1), long enough to see who came. */
val FixedChoices.messagesCountdownSettle get() = 15.minutes
/**
 * A card's longest life, from its start: a Live Activity's 8 hours (server `countdowns.Life`). A record with no end of its own (written
 * before ends were kept) is over after this.
 */
val FixedChoices.messagesCountdownCardLife get() = 8.hours
/** One +5 Min (server `countdowns.ExtendStep`): an extension push moves a record's end by it. */
val FixedChoices.messagesCountdownExtendStep get() = 5.minutes
/** The +5s one countdown takes (server `countdowns.MaxExtensions`). */
val FixedChoices.messagesCountdownMaxExtensions get() = 3
/** The ring's line, as a share of its side: thin, the bubble's text leads (§4.1). */
val FixedChoices.messagesCountdownRingLine get() = 0.14
/**
 * How many frames a second the ring's fill may ask for: Apple's range for a clock or a progress bar. It fills for minutes, a fraction of a
 * point a second, so the picture is the same as at the full rate and the screen may rest (heat, battery; owner, 2026-12-21).
 */
val FixedChoices.messagesCountdownRingRate get() = messagesCountdownRingRateValue
private val messagesCountdownRingRateValue = RateRange(minimum = 8, maximum = 15)
/**
 * The most characters of a countdown's message its card shows (owner, 2026-12-14). 32 fit one line of the expanded Dynamic Island's title
 * on the narrowest iPhone; a longer message is shortened by the on-device model, or cut at a word.
 */
val FixedChoices.messagesCountdownCardLabelMax get() = 32
/**
 * The on-device model's answer cap for that short text: 32 characters are about 8 to 12 tokens in the languages Plain ships; 24 leaves
 * room without letting it ramble.
 */
val FixedChoices.messagesCountdownShortenTokens get() = 24
/**
 * A Live Activity answer button at touch-down (owner, 2026-12-15: "the tap itself feels like nothing was pressed"): it sinks to 94% and
 * its fill deepens at once, before the answer's own slower change. 94% reads as a press on a 36 pt capsule without the row shifting.
 */
val FixedChoices.messagesCountdownCardPressScale get() = 0.94
/**
 * How long that press takes to show: the system's own quick press (ui-motion `Motion.quick`, 0.15 s), so a held finger sees it under it.
 */
val FixedChoices.messagesCountdownCardPressSeconds get() = 150.milliseconds
/**
 * An answer waiting for Plain (owner, 2026-12-19): the tapped answer's thin bar fills over this long by itself. A card answer settles in 1
 * to 3 s; 6 s keeps the bar visibly moving the whole time without filling first.
 */
val FixedChoices.messagesCountdownAnswerPendingSeconds get() = 6.seconds
/**
 * How long a refused answer shows its Coral mark before the card goes back to how it was: long enough to be seen on a glance at the Lock
 * Screen, short of reading as a lasting state.
 */
val FixedChoices.messagesCountdownAnswerFailedSeconds get() = 2500.milliseconds
/**
 * In the chat: an answer the bubble has not shown after this long goes back with the failed cue. Plain's own answer is local first (the
 * countdown's journal) and shows in well under a second; 8 s is only ever reached when something stopped it.
 */
val FixedChoices.messagesCountdownAnswerPendingLimit get() = 8.seconds
/**
 * The first countdown a person can answer (owner, 2026-12-16): one sweep of light crosses its three buttons once, slow enough to follow
 * with the eye, and half a second after the row is on screen, so it reads as "these are for you" and never as loading.
 */
val FixedChoices.messagesCountdownIntroSweepSeconds get() = 900.milliseconds
val FixedChoices.messagesCountdownIntroSweepDelay get() = 500.milliseconds
/** What the one-time moment is remembered as, in the account's settings record (`taught`): once per account, on every phone of it. */
val FixedChoices.messagesCountdownIntroTopic get() = "countdown-answers"
/**
 * While the line may show, how often a chat asks again whether the account has had it (another phone may have): 30 s, a store read, never
 * a network call.
 */
val FixedChoices.messagesCountdownIntroRecheck get() = 30.seconds
/**
 * The Lock Screen card's ring, which holds the sender's photo (owner, 2026-12-15: "in the middle of the countdown progress circle put the
 * senders plain profile image"): 48 pt, so the photo inside it is a face at a glance and the ring still reads as the time going.
 */
val FixedChoices.messagesCountdownCardRingSide get() = 48.0
/**
 * The expanded Dynamic Island's ring: 44 pt, the most its leading region gives without pushing the name and message into fewer characters.
 */
val FixedChoices.messagesCountdownCardIslandRingSide get() = 44.0
/**
 * The compact and minimal island's ring: 24 pt, the region's own height less its margins; the photo inside it is 16 pt, the smallest a
 * face still reads as a person.
 */
val FixedChoices.messagesCountdownCardCompactRingSide get() = 24.0
/**
 * The ring's line on the card, points: 3 pt reads on the Lock Screen and the island alike; 2 pt on the compact ring, where 3 would cover a
 * third of the photo.
 */
val FixedChoices.messagesCountdownCardRingLine get() = 3.0
val FixedChoices.messagesCountdownCardCompactRingLine get() = 2.0
/**
 * The gap between the ring and the photo inside it: 1.5 pt keeps the photo off the moving line, so the ring still reads as progress, not a
 * frame.
 */
val FixedChoices.messagesCountdownCardPhotoGap get() = 1.5
/**
 * The card's outline, points: 2, the address bar's focus rim (its mask's line), so the card and the focused pill read as one mark (owner,
 * 2026-12-15: "I like the outline").
 */
val FixedChoices.messagesCountdownCardOutlineLine get() = 2.0
/**
 * The card's photo, a square thumbnail: 120 px is the biggest photo the card draws (39 pt at 3x), rounded up. Nothing larger: the system
 * may refuse a card whose image is bigger than its place, and the widget's process has little memory (decoded, 57.6 KB).
 */
val FixedChoices.messagesCountdownCardPhotoPixels get() = 120
/** The thumbnail's JPEG quality: 0.8 keeps a face clean at 120 px in about 5 KB. */
val FixedChoices.messagesCountdownCardPhotoQuality get() = 0.8
/**
 * A group's name after the sender's on the card's first line, only when both fit in this many characters (owner: "only if it fits on the
 * same line without crowding"). 30 is one line of the narrowest Lock Screen card; the island's center is narrower: 22. Counted, not
 * measured: a measuring layout has drawn blank cards on a device.
 */
val FixedChoices.messagesCountdownCardGroupLineChars get() = 30
val FixedChoices.messagesCountdownCardIslandGroupLineChars get() = 22
