package com.plainbrowser.core.browsercore

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// What the Messages interface decides. Sizes are dp.

/**
 * A bubble takes at most this share of the conversation's width: lines stay a comfortable length and the side a message is on reads at a
 * glance (iMessage and Signal sit near 75%).
 */
val FixedChoices.messagesBubbleWidthShare get() = 0.76
/** A bubble never grows wider than this on a wide screen: a line of text past about 60 characters is hard to read. */
val FixedChoices.messagesBubbleMaxWidth get() = 420.0
/** A card's width on wide screens: a post reads at the size it has in a phone's conversation. */
val FixedChoices.messagesCardMaxWidth get() = 300.0
/**
 * A card's picture is never taller than this: a tall video narrows its card instead, so one post does not take the whole conversation and
 * what was said about it stays on screen.
 */
val FixedChoices.messagesCardPictureMaxHeight get() = 340.0
/**
 * A profile's picture on its card (a person's or a page's address, not a post): a small square beside the words, so a face does not take
 * the room a post's picture does (design round, 2026-12-07).
 */
val FixedChoices.messagesCardProfilePictureSide get() = 64.0
/**
 * A friend request's card picture in Add Friends is a preview beside other rows: about a third of a phone screen at most, so the request's
 * Accept and the next request stay near.
 */
val FixedChoices.messagesRequestCardPictureMaxHeight get() = 220.0
/**
 * The conversation's column on a wide screen: messages and the composer share its edges, centered, so neither side's messages sit a screen
 * away from the other's.
 */
val FixedChoices.messagesColumnMaxWidth get() = 680.0
/**
 * The bubble's corner. Rounder than Plain's controls (6 to 10 pt), as every messenger's bubbles are: the shape says "a message", not "a
 * button".
 */
val FixedChoices.messagesBubbleRadius get() = 18.0
/** Messages from one person less than this apart read as one run: one name, one tail of space, one time. */
val FixedChoices.messagesGroupingSeconds get() = 2.minutes
/** Past this long with no message, the next one gets a time line above it, as a day does. */
val FixedChoices.messagesTimeBreakSeconds get() = 1.hours
/** The composer grows to this many lines, then scrolls (placement §3, "a field that grows to 5 lines"). */
val FixedChoices.messagesComposerMaxLines get() = 5
/**
 * The composer shows how many characters are left once this few remain of the 4,000 a message holds (protocol §9): early enough to trim
 * before Send turns off, late enough that nobody writing a normal message ever sees a number.
 */
val FixedChoices.messagesComposerCountdownFrom get() = 200
/** A swipe on a bubble arms Reply after this travel; it follows the finger at half speed past it. */
val FixedChoices.messagesReplySwipeArm get() = 56.0
/**
 * A reply swipe begins only when the finger comes down on the message itself, grown by this much on every side: a thumb on a one-word
 * bubble's rounded corner still catches it, and the empty row beside it stays Back's (owner, 2026-12-07).
 */
val FixedChoices.messagesReplySwipeSlop get() = 4.0
/**
 * From the press that lifts a message until its menu has closed, no row of the conversation comes or goes, so the message lands in the row
 * it left. Should the system never report the close (about 1 s after it begins), the rows that waited show this long after it began.
 */
val FixedChoices.messagesMenuRowsHold get() = 3.seconds
/**
 * A press let go before its menu shows is never reported: the rows stop waiting this long after the press began, unless the menu is up by
 * then (it shows about 0.5 s into a press).
 */
val FixedChoices.messagesMenuPressWait get() = 1500.milliseconds
/** How far the conversation slides to show its times. */
val FixedChoices.messagesTimestampReveal get() = 64.0
/** Jump to Latest shows once the newest message is further below than this. */
val FixedChoices.messagesJumpThreshold get() = 320.0
/**
 * A scroll that comes to rest this close to the newest message leaves the conversation following it: what arrives next shows over the
 * composer. About a line and its footer: a finger that stops a hair short of the end still follows, and a person reading the message
 * before the last does not have it pulled away.
 */
val FixedChoices.messagesFollowDistance get() = 60.0
/**
 * Upward movement up to this many points counts as a still press, not a scroll away from the newest message: a resting thumb jitters a few
 * points. Past this the person meant to scroll up, and the history rests where they let go, even within `messagesFollowDistance` of the
 * end. Around the system's own drag slop.
 */
val FixedChoices.messagesDragSlop get() = 8.0
/**
 * The @ suggestions order members by who wrote last among this many of the newest messages: two pages, enough for any active group's
 * recent voices, and a member who never wrote does not make a 3,000-message history be walked to its start on every message that comes in.
 */
val FixedChoices.messagesMentionRecentMessages get() = 120
/**
 * A long history let go of is held this long on a background task before its last reference goes, so the freeing of thousands of rows
 * never lands on the main thread. A quarter second is many frames of margin and keeps no history alive long.
 */
val FixedChoices.messagesRetireDelay get() = 250.milliseconds
/**
 * A quote looked for further back waits for a page the scroll asked for this often: short enough to start the moment that page is in, long
 * enough to cost nothing while it waits.
 */
val FixedChoices.messagesSearchWaitStep get() = 50.milliseconds
/** A draft is written this long after the last keystroke, not on every one. */
val FixedChoices.messagesDraftSaveDelay get() = 400.milliseconds
/** A link must sit unchanged in the composer this long before its card is built: no fetch for half-typed addresses. */
val FixedChoices.messagesLinkSettle get() = 350.milliseconds
/**
 * Send, tapped while a link's card is still being read, waits this long for it and then sends what is ready. 1.5 s is the card build's own
 * budget for its text and the longest a tap on Send can go unanswered without reading as stuck (owner, 2026-12-07).
 */
val FixedChoices.messagesCardSendWait get() = 1500.milliseconds
/**
 * A link shared from another app: its card is read within this long, starting while the person picks, so Send rarely waits. Longer than
 * the composer's Send wait: the share's own title and picture fill a card the page did not give in time.
 */
val FixedChoices.messagesShareCardWait get() = 4.seconds
/**
 * The quick reactions in a message's menu (`messages.md` §5: "six quick ones"). They are the row's defaults: a new account starts with
 * them, and they give way, one slot at a time from the right, to the emoji the person reacts with (`ReactionUses.quickRow`).
 */
val FixedChoices.messagesQuickReactions get() = messagesQuickReactionsValue
private val messagesQuickReactionsValue = listOf("❤️", "👍", "👎", "😂", "‼️", "❓")
/**
 * The quick row's rule (owner, 2026-12-19): each emoji scores the sum of its recent uses, each worth 1 when new and half that every
 * half-life. A default also scores `messagesReactionDefaultWeight`, less `messagesReactionDefaultStep` for each place to its right. The
 * six best stay; a default that stays keeps its slot, and the best newcomer takes the leftmost free one, so the row changes a slot at a
 * time and only between opens. 14 days: one use stays 16 days, daily use keeps an emoji for good, a phase of a week fades within a month.
 */
val FixedChoices.messagesReactionHalfLife get() = 14.days
/**
 * The message menu's quick reactions at most: five, then the emoji button, in the six slots the menu held before (UIKit's menu is about
 * 250 pt wide; a seventh was cut off, first capture 2026-12-19). The same rule as the six, with the six's lowest-ranked left out (❓ at
 * first).
 */
val FixedChoices.messagesMenuQuickReactions get() = 5
/**
 * A default's head start: under one fresh use (1), so a single reaction with a new emoji enters the row, as iMessage's suggestions take
 * the emoji used last.
 */
val FixedChoices.messagesReactionDefaultWeight get() = 0.5
/**
 * How much less each default to the right starts with: below any one use's decay between two reactions, so it only breaks ties among
 * unused defaults.
 */
val FixedChoices.messagesReactionDefaultStep get() = 0.01
/**
 * The uses kept per emoji (the newest): eight recent uses rank daily favourites above a one-off, and an emoji used more often than that
 * scores the same as one used eight times lately. Kept in the account's settings record (`reaction_uses`, protocol §9B).
 */
val FixedChoices.messagesReactionUsesPerEmoji get() = 8
/**
 * The emoji kept in the record, those used last: four rows' worth, more than any row needs, and about 2.5 KB of the record's 64 KB at
 * most.
 */
val FixedChoices.messagesReactionEmojiKept get() = 24

/**
 * A message menu's quick reactions stay in one row, the emoji button always last: as many as fit the menu's width, up to
 * `messagesMenuQuickReactions` (lead, 2026-12-19; they wrapped into two rows of three in the Duo's side pane). The menu is at
 * most `messagesMenuMaxWidth` wide and narrower in a narrow pane (its side margins, `messagesMenuSideMargin`), and one emoji
 * takes `messagesMenuPaletteSlot` inside the palette's insets (`messagesMenuPaletteInset`), as measured on the iPhone.
 */
fun FixedChoices.messagesMenuReactionCount(width: Double): Int {
    val menu = min(messagesMenuMaxWidth, width - 2 * messagesMenuSideMargin)
    val slots = floor((menu - 2 * messagesMenuPaletteInset) / messagesMenuPaletteSlot).toInt()
    return max(1, min(messagesMenuQuickReactions, slots - 1))
}

val FixedChoices.messagesMenuMaxWidth get() = 250.0
val FixedChoices.messagesMenuSideMargin get() = 16.0
val FixedChoices.messagesMenuPaletteInset get() = 8.0
val FixedChoices.messagesMenuPaletteSlot get() = 38.0
/**
 * How often the Messages list looks again at an order that waits for the person's hands (a finger resting on the list ends with no scroll
 * callback): a third of a second, soon enough that the move reads as an answer to letting go, rare enough to cost nothing.
 */
val FixedChoices.messagesReorderRecheck get() = 330.milliseconds
/** How many conversations may be pinned (`messages.md` §5). */
val FixedChoices.messagesMaxPinned get() = 9
/**
 * How long the pinned grid keeps the order a drop made over a model that still shows the old one. The move comes back from the store
 * within a frame or two; a list published in between must not put the tiles back and forth. Past this the model's order is the truth
 * again.
 */
val FixedChoices.messagesPinMoveHold get() = 2.seconds
/**
 * A pinned chat's tile under a finger: dimmed as a press. Undimmed again once the hold lifts its face (the menu, a drag), so the face
 * carried is the face that lands.
 */
val FixedChoices.messagesPinnedPressAlpha get() = 0.55
/**
 * A carried pinned face's size against its resting size: up enough to read as lifted off the grid under the finger, as the menu lifted it,
 * not so much that it covers its neighbours.
 */
val FixedChoices.messagesPinCarryScale get() = 1.1
/**
 * The carried face's shadow (opacity, blur radius and drop, points): a soft lift off the paper, as a dragged item's, gone when it lands.
 */
val FixedChoices.messagesPinCarryShadowOpacity get() = 0.22f
val FixedChoices.messagesPinCarryShadowRadius get() = 10.0
val FixedChoices.messagesPinCarryShadowOffset get() = 6.0
/**
 * An avatar up to this wide (points) is a row's: its photo is decoded at `messagesRowAvatarPixels`; a wider one (a pinned face, Info's
 * header) at the photo's own size (`profilePhotoSide`). Two sizes cover every place.
 */
val FixedChoices.messagesRowAvatarMaxSide get() = 48.0
/** A row's avatar photo, in pixels: 48 points at 3x. */
val FixedChoices.messagesRowAvatarPixels get() = 144
/**
 * The most rows a conversation's window holds, however far up its screens read (lead, 2026-12-11): 6,000 messages are about 10 to 25 MB
 * with their bubbles' rows, and 100 pages of scrolling back, past which search is faster. At the cap with messages still coming, the
 * oldest goes.
 */
val FixedChoices.messagesThreadCap get() = 6000
/**
 * How many times a read is made again, a page larger each time, when a message a screen shows slid out of it (messages came in meanwhile):
 * past that, the screen's anchor gives way to the oldest message read, so a burst never keeps the window reading.
 */
val FixedChoices.messagesLeaseRereads get() = 2
/**
 * How many newest messages the first rows measure on the main thread when a conversation opens (`messages.md` §8: "windows of about 200
 * messages"), so a chat never opens blank; longer histories measure whole off the main thread right after.
 */
val FixedChoices.messagesMeasureWindow get() = 200
/**
 * Largest history whose arrivals measure on the main thread (lead, 2026-12-13). None: on it, an arrival took about twice as long, 9.5 ms
 * against 3.6 at 180 messages, so every arrival measures off the main thread; the first rows on open still measure on it,
 * `messagesMeasureWindow`.
 */
val FixedChoices.messagesMeasureOnMainLimit get() = 0
/**
 * The most trailing messages measured on the main thread when the user sends, so their own bubble shows in the same frame at any history
 * size (lead, 2026-12-13). Twelve covers a send or a full attachment batch, the last shown message, and one message of context before
 * them.
 */
val FixedChoices.messagesSendTailLimit get() = 12
/**
 * A tap on a quote of a message older than what is loaded reads back this many pages (`MessagesThread.pageSize` each, about 600 messages)
 * looking for it before it says the original is not available: weeks of a busy chat, without reading a whole history.
 */
val FixedChoices.messagesQuoteSearchPages get() = 10
/**
 * Review under "Not delivered to Leo" reads back this many pages (about 6,000 messages) for the key change row that holds the message.
 * Unlike a quote, the row must be found, or Accept is nowhere on screen. Further back, one line says to scroll up for it.
 */
val FixedChoices.messagesKeyChangeSearchPages get() = 100
/** Older messages are asked for when the top of the history is this close. */
val FixedChoices.messagesLoadEarlierDistance get() = 800.0
/**
 * Decoded card pictures kept in memory, in bytes: about a screen and a half of cards at 3x. The rest decode again when scrolled back to
 * (off the main thread).
 */
val FixedChoices.messagesPictureCacheBytes get() = 48L * 1024 * 1024
/**
 * Decoded avatars kept in memory: a long list's rows and a few headers (about 8 MB at row size). The rest decode again when they show (off
 * the main thread).
 */
val FixedChoices.messagesAvatarCacheCount get() = 120
/**
 * Plain Team's picture is the app icon (owner, 2026-12-16), drawn as one: a rounded square with this share of its side as the corner, as
 * Settings > App Icon gives its 48 pt tiles (11 pt). A circle would cut the icon and read as a person's photo; the square says "Plain
 * itself" beside friends' round faces.
 */
val FixedChoices.plainTeamAvatarCornerShare get() = 11.0 / 48
/**
 * Send in Plain says "Sent" once its messages have left; this long without that (no network), it says "Waiting to send" instead. A send
 * online takes well under a second.
 */
val FixedChoices.messagesSendConfirmWait get() = 4.seconds
/**
 * After Retry, how long "Sending…" shows at the least before a message still "Not sent" is shown as failed again. A refusal on the phone
 * comes back within milliseconds; this keeps "Sending…" readable and never leaves the tap without an answer (owner, 2026-12-07). A send
 * that goes shows Sent at once.
 */
val FixedChoices.messagesRetrySettle get() = 1200.milliseconds
/**
 * A reaction shows from the tap until the history holds it. Should the store keep something else (another phone's newer one), its word
 * shows this long after the write: a read takes milliseconds.
 */
val FixedChoices.messagesReactionSettle get() = 2.seconds
/**
 * Between a footer's clock ("Sends when Ana accepts") and its words: a caption's word space, so the clock reads as the line's first word,
 * not a mark beside it.
 */
val FixedChoices.messagesFooterGlyphGap get() = 3.0
/** The page sheet's Send row shows this many recent people (placement, "up to four"). */
val FixedChoices.messagesSendRowPeople get() = 4
/**
 * A key change row's card ("Ana's identity changed." with Accept) on a wide screen: about a phone's width, so its two lines and buttons
 * stay together in the middle of the column.
 */
val FixedChoices.messagesKeyChangeMaxWidth get() = 360.0
/**
 * Info opens at full height in a window shorter than this: half of a short window held only the avatar, with the group's name and its
 * members under the fold. Taller windows open it at half height, where the name and the first rows show, and it can be pulled up.
 */
val FixedChoices.messagesInfoTallBelowHeight get() = 800.0

/**
 * One photo's bubble: at most this wide (a phone's bubble width caps it first) and this tall; a tall photo narrows to keep its shape,
 * never under `messagesMediaMinWidth`.
 */
val FixedChoices.messagesMediaMaxWidth get() = 260.0
val FixedChoices.messagesMediaMaxHeight get() = 320.0
val FixedChoices.messagesMediaMinWidth get() = 140.0
/** Shapes a photo's bubble keeps, width over height: past these it crops (a panorama, a screenshot of a long page), as Messages does. */
val FixedChoices.messagesMediaAspects get() = messagesMediaAspectsValue
private val messagesMediaAspectsValue = 0.5..2.0
/**
 * Two or more photos stack as cards, Messages' way since iOS 17: the stack's box, and how far the cards behind turn and peek out, so it
 * reads as a pile at a glance.
 */
val FixedChoices.messagesStackWidth get() = 220.0
val FixedChoices.messagesStackHeight get() = 250.0
val FixedChoices.messagesStackTurn get() = 4.0
/**
 * A sideways swipe of this many points on the stack's top card sends it to the back (or a flick faster than `messagesStackFlick` points a
 * second).
 */
val FixedChoices.messagesStackSwipe get() = 60.0
val FixedChoices.messagesStackFlick get() = 400.0
/** The stack opened as a grid: two columns, the gap between tiles. */
val FixedChoices.messagesGridColumns get() = 2
val FixedChoices.messagesGridGap get() = 3.0
/** A file's bubble: at most this wide; its icon's side. */
val FixedChoices.messagesFileMaxWidth get() = 280.0
val FixedChoices.messagesFileIcon get() = 40.0
/**
 * The × that cancels a send, in the top left corner of the user's own photo or video: a small disc, dark enough to read on a white
 * picture, so the picture plays from its middle while the bar under it fills (owner, 2026-12-22).
 */
val FixedChoices.messagesSendingCancel get() = 24.0
/**
 * The darkness of that disc, and of the play sign's on every video: sent, received and picked. At 0.38 the play sign was lost on a busy
 * picture (2026-12-24).
 */
val FixedChoices.messagesSendingCancelShade get() = 0.55
/**
 * How often, 0.1 s apart, a video that would not open looks for its file's new place before the viewer says so: the model has it well
 * within a second of the move.
 */
val FixedChoices.messagesViewerFileTries get() = 20
/** A playing video's controls leave this long after the last touch. */
val FixedChoices.messagesVideoControlsStay get() = 3.seconds
/** A double tap on a playing video's side, and VoiceOver's step on its time line. */
val FixedChoices.messagesVideoSkip get() = 10.seconds
/** The video row at its widest: past this a time line on a wide screen is a long reach. */
val FixedChoices.messagesVideoRowWidth get() = 520.0
/** The composer's tray: a file's row, in points. */
val FixedChoices.messagesTrayFile get() = 64.0
/**
 * A picked photo or video in the tray: this high, as wide as its shape makes it within these widths, so the picture is worth looking at,
 * and its × and its play sign are each easy to hit (owner, 2026-12-23). An upright one stays upright; a panorama leaves room for the next.
 */
val FixedChoices.messagesTrayHeight get() = 112.0
val FixedChoices.messagesTrayWidths get() = messagesTrayWidthsValue
private val messagesTrayWidthsValue = 84.0..150.0
/** Where the chat has little room the tile goes down to this. The narrowest still keeps the ×'s 44 pt target off the play sign's middle. */
val FixedChoices.messagesTrayShortHeight get() = 72.0
val FixedChoices.messagesTrayShortWidths get() = messagesTrayShortWidthsValue
private val messagesTrayShortWidthsValue = 76.0..112.0
/**
 * Lower still where the field would not fit under it: an iPhone 17 on its side has 120 pt from the header to the keyboard (measured
 * 2026-12-23).
 */
val FixedChoices.messagesTrayLeast get() = 40.0
/**
 * Under this height a tile has its low face (the lead, 2026-12-23): play at the leading end and × at the other, both in the middle of the
 * height, and no length. ×, play and the length already nearly touch at 72 pt.
 */
val FixedChoices.messagesTrayLowFace get() = 56.0
/** The low tile's widths. The narrowest keeps its middle out of the ×'s 44 pt, so a tap there, VoiceOver's too, opens it. */
val FixedChoices.messagesTrayLowWidths get() = messagesTrayLowWidthsValue
private val messagesTrayLowWidthsValue = 96.0..112.0
/** The play sign's disc on a low tile, and from its leading edge. */
val FixedChoices.messagesTrayLowPlay get() = 28.0
/**
 * From 112 down to 72 pt the tile's height follows the room from the header's foot to the composer's, less the field's row and two
 * messages of one line: these points, and this many lines of text. The closed Duo upright has 316 pt with the keyboard up and keeps the
 * full tile (measured 2026-12-23).
 */
val FixedChoices.messagesTrayLeaves get() = 96.0
val FixedChoices.messagesTrayLeavesLines get() = 2.5
/**
 * The play sign's disc on a picked video: as dark as the ×'s (`messagesSendingCancelShade`) and a size over its 24 pt, so the two read as
 * one family and Play as the main one, on a busy picture and on a white one (2026-12-23).
 */
val FixedChoices.messagesTrayPlay get() = 34.0
/** A picked item's small picture, in pixels on its long side: the widest tile at 3x. */
val FixedChoices.messagesTrayPixels get() = 450
/**
 * Decoded media pictures kept in memory (bubbles and grid tiles), in bytes: two screens of photos at 3x. The rest decode again off the
 * main thread when scrolled back to.
 */
val FixedChoices.messagesMediaCacheBytes get() = 64L * 1024 * 1024
/**
 * A bubble's picture is decoded at most this many pixels on its long side: a 260 pt bubble at 3x. The viewer decodes the full file itself.
 */
val FixedChoices.messagesMediaBubblePixels get() = 800
/**
 * The viewer's swipe down: past this share of the screen's height, or faster than `messagesViewerDismissFlick` points a second, it closes;
 * the picture shrinks to at most this scale as it is pulled (ui-motion §4.1, rule 7).
 */
val FixedChoices.messagesViewerDismissShare get() = 0.28
val FixedChoices.messagesViewerDismissFlick get() = 500.0
val FixedChoices.messagesViewerMinScale get() = 0.8
/** The viewer's deepest zoom, and a double tap's. */
val FixedChoices.messagesViewerMaxZoom get() = 4.0
val FixedChoices.messagesViewerDoubleTapZoom get() = 2.5
/**
 * A typing bubble that ends holds its place this long for its person's message, so it turns into the message instead of closing its room
 * and opening it again. Under a third of a second: a bubble that ends with no message still leaves as it should.
 */
val FixedChoices.messagesTypingHandoff get() = 300.milliseconds
/**
 * A group's typing bubble shows at most this many faces beside it: three read at a glance, and more would push the bubble across the
 * screen.
 */
val FixedChoices.messagesTypingFaces get() = 3
