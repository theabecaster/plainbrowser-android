package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// The Passport (docs/research/messages-share-profile.md §10, docs/research/share-plain.md, docs/messages-auth.md).

// The code

/**
 * A fresh sign-in's code alert asked again (a code that didn't match) waits this long after the last one: the system alert's dismissal
 * takes about 0.3 s, and an alert asked for while the last is still leaving is not shown.
 */
val FixedChoices.passportCodeAskAgainAfter get() = 450.milliseconds

/**
 * How long a card's one-time number stays live, from the moment it was drawn: long enough for a slow check, short enough that a posted
 * screenshot soon does nothing.
 */
val FixedChoices.metCodeLife get() = 10.minutes
/** Live one-time numbers kept at once: few codes are shown in ten minutes, and it bounds memory. */
val FixedChoices.metCodesMax get() = 4
/** The QR's error correction: 25 % recovery for glare and scratched protectors, at version 8. */
val FixedChoices.qrCorrectionLevel get() = "Q"
/** The QR standard's quiet zone, in modules, on every side. */
val FixedChoices.qrQuietZoneModules get() = 4
/** The check after a scan gives up after this long. */
val FixedChoices.scanCheckTimeout get() = 10.seconds
/** Try Again after a failed check, per scanner session: enough for a signal gap, bounded against the 60-an-hour lookup limit. */
val FixedChoices.scanRetryMax get() = 3
/** "Checking…" shows only when the wait is noticeable. */
val FixedChoices.slowLineDelay get() = 1.seconds
/** A scanner line stays this long: enough to read four words. */
val FixedChoices.scanLineDuration get() = 2.seconds
/**
 * A code is handled again only after it has been out of the viewfinder this long, so a code dismissed with Done can be scanned again by
 * moving away and back.
 */
val FixedChoices.scanRearmDelay get() = 500.milliseconds
/** The Passport card's widest: the Duo's outer screen at full width; larger reads as a poster. */
val FixedChoices.passportCardMaxWidth get() = 400.0
/** The card's shape: ID-1, a bank card's, so it reads as a card to carry. */
val FixedChoices.passportCardAspect get() = 1.586

// The handle

/** Resend Code turns on this long after a code is sent: the server's own wait (auth §4A), long enough for a slow email to arrive first. */
val FixedChoices.emailResendDelay get() = 30.seconds
/** A sign-in code works this long (the server's, auth §4A): a closed Passport reopens on its code step only within it. */
val FixedChoices.emailCodeLife get() = 10.minutes
/**
 * The new account's card stays on screen this long after its stamp lands, then the sheet goes on to Messages by itself: the moment is
 * seen, and costs no tap.
 */
val FixedChoices.passportPrintHold get() = 900.milliseconds
/**
 * The sign-in page scrolls the field that took the keyboard clear of it this long after the focus moved: the keyboard's own rise (about
 * 0.25 to 0.3 s) is over, so the room it left is known and the scroll runs once, not against the rise.
 */
val FixedChoices.passportKeyboardSettle get() = 300.milliseconds

/** A handle's length (docs/messages-auth.md §6.4, rule 1). */
val FixedChoices.handleLength get() = handleLengthValue
private val handleLengthValue = 3..20
/**
 * The handle field asks the server this long after the last keystroke: one request per pause, not per letter (the server allows 30 checks
 * a minute).
 */
val FixedChoices.handleCheckDelay get() = 350.milliseconds

// Invites and sharing

/** Share Plain's link: one fixed address on Plain's own host; the server sends it on to the store, so the app never names it. */
fun FixedChoices.sharePlainURL(webHost: String): String = "https://$webHost/get"

// Hosts (docs/messages-auth.md §3)

/**
 * The link scheme of Plain Dev. A build with this scheme talks to the `dev` service; every other build to `prod`. The scheme follows the
 * bundle suffix, so no runtime switch exists.
 */
val FixedChoices.messagesDevScheme get() = "plainbrowser.dev"
val FixedChoices.messagesDevWebHost get() = "dev.plainbrowser.com"
val FixedChoices.messagesProdWebHost get() = "plainbrowser.com"

// The print

/**
 * The Passport's print, once after sign-up: the card rises, the handle types itself, the stamp lands. Short enough to watch, and a tap
 * ends it at its end state.
 */
val FixedChoices.passportPrintRise get() = 500.milliseconds
/**
 * A new account's card waits this long after the username field opens before it shows, so it arrives once the keyboard has risen (a
 * keyboard's rise is about 0.35 s) and only where it still fits: never for a moment only to step aside (owner, 2026-12-08).
 */
val FixedChoices.passportCardSettle get() = 450.milliseconds
/**
 * The longest the sign-in page stays blank for the keyboard when a new account's profile replaces the start (`PassportSignUpView.cross`):
 * about a keyboard's rise; past it the page comes anyway (a hardware keyboard raises none).
 */
val FixedChoices.passportKeyboardWait get() = 600.milliseconds
val FixedChoices.passportPrintLetter get() = 70.milliseconds
val FixedChoices.passportPrintStampDelay get() = 250.milliseconds
/**
 * How long a sign-in tapped in the intro waits for the engine's first Keychain read. The read takes well under a second; past this the
 * Keychain is not answering (locked, restoring) and the step says Messages can't be reached.
 */
val FixedChoices.passportSessionWait get() = 5.seconds
/**
 * Start Fresh tapped on the Messages list opens the Passport with its confirmation up, this long after the Passport's home appears: a
 * dialog asked for while the sheet still arrives is dropped by the system, and a beat later it reads as the sheet's answer.
 */
val FixedChoices.passportStartFreshAskDelay get() = 600.milliseconds
/**
 * The profile photo as stored and sent: a square this many pixels wide, JPEG at this quality. Avatars draw at 44 to 96 pt, so 320 px holds
 * at 3x, and the file stays near 30 KB.
 */
val FixedChoices.profilePhotoSide get() = 320
/**
 * Whether the profile offers a photo. On since friends receive it (a sealed attachment per conversation, sent again before the server's 30
 * days end, docs/decisions.md "Messages: profile photos"); off, only a photo already set could be removed.
 */
val FixedChoices.profilePhotoToFriends get() = true
val FixedChoices.profilePhotoQuality get() = 0.8
/**
 * A picked or taken photo is decoded at most this many pixels on its long side for the crop circle: a 4x zoom still gives the 320-pixel
 * square from real pixels, and the bitmap stays near 16 MB.
 */
val FixedChoices.profilePhotoSourceMax get() = 2048
/** How far the crop circle zooms in: a face in a group photo, not single pixels. */
val FixedChoices.profilePhotoMaxZoom get() = 4.0
/**
 * The crop circle opens at least this long after a photo was picked or taken: the picker's or the camera's own dismissal (about 0.35 s) is
 * over, so the two presentations never meet.
 */
val FixedChoices.profilePhotoCoverSettle get() = 450.milliseconds
/** A profile name's longest, in characters: a full name fits, a paragraph does not. */
val FixedChoices.profileNameMax get() = 40

/**
 * Update Plain, under "Update Plain to use Messages.": Plain's page in the store's app, else on the web, for every install. On the
 * iPhone that is the App Store, here Google Play (docs/plan/05, MS-116).
 */
val FixedChoices.passportUpdateURLs get() = passportUpdateURLsValue
private val passportUpdateURLsValue = StoreLinks(
    first = "market://details?id=com.plainbrowser.android",
    fallback = "https://play.google.com/store/apps/details?id=com.plainbrowser.android",
)
