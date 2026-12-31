package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// AutoFill for addresses and cards (docs/decisions.md, "AutoFill"; docs/research/autofill.md).

/**
 * AutoFill has no switch: with nothing saved it shows nothing, and it never fills without a tap. Saved addresses and cards are in Settings
 * > AutoFill, where deleting them turns it off.
 */
val FixedChoices.autoFillHasNoSwitch get() = true
/**
 * The card's security code is never stored and never filled: the user types it. PCI DSS forbids keeping it after a payment is authorized,
 * and a card that is stolen from a phone without it is worth far less. After a card fill the keyboard moves to that field.
 */
val FixedChoices.autoFillNeverStoresSecurityCode get() = true
/**
 * A card fills only after Face ID, Touch ID or the passcode, every time: the Keychain itself asks (`SecAccessControl`, `.userPresence`),
 * so no code path of Plain's reads a number without it. Safari and Chrome ask the same.
 */
val FixedChoices.autoFillCardsNeedUserPresence get() = true
/**
 * Cards stay on this device: never in a backup, never in the cloud. The Keychain can guard an item with Face ID or sync it, not both, and
 * for a card the guard matters more. Addresses need no guard and follow the user, end-to-end encrypted.
 */
val FixedChoices.autoFillCardsStayOnDevice get() = true
val FixedChoices.autoFillAddressesSyncWithKeychain get() = true
/** Cards fill only on HTTPS pages, in HTTPS frames: on HTTP anyone on the network reads them. */
val FixedChoices.autoFillCardsNeedHTTPS get() = true
/**
 * A frame from another site than the page's (a payment provider's card fields) gets a card only, never an address, and the suggestion
 * names that site before the tap.
 */
val FixedChoices.autoFillOtherSiteFramesGetCardsOnly get() = true
/** Private tabs fill and never offer to save. */
val FixedChoices.autoFillSavesInPrivate get() = false

/**
 * Words alone make a contact field only beside two other kinds of contact field (Chromium's rule), so a search box named "name" is never
 * offered an address.
 */
val FixedChoices.autoFillContactFieldsNeeded get() = 3
/**
 * A frame with this many fields or fewer can hold one part of a card (a payment provider puts the expiry or the code in a frame of its
 * own), so its words need no card number.
 */
val FixedChoices.autoFillCardFrameFields get() = 3
/**
 * The most fields read from one form: a checkout has 10 to 30; past this it is a spreadsheet, and reading it on every focus would cost the
 * page.
 */
val FixedChoices.autoFillFieldsRead get() = 80
/** The most characters kept of anything a page wrote about a field, and of a submitted value. */
val FixedChoices.autoFillTextLimit get() = 200
/** A list's first options are read to tell months from years and two digits from four. */
val FixedChoices.autoFillOptionsRead get() = 24
/** Addresses and cards kept at most: a person has a handful, and the bar shows them in a row. */
val FixedChoices.autoFillAddressLimit get() = 10
val FixedChoices.autoFillCardLimit get() = 10
/**
 * The offer to save stays this long, twice a toast's: it asks for a decision, and it comes as a page loads, when the eye is on the page.
 * Then it goes for good; no second ask for the same details this launch.
 */
val FixedChoices.autoFillSaveOfferDuration get() = 8.seconds
/**
 * How long an offer to save may wait behind a sheet or the tab switcher before it is dropped: half a minute. Later it would be about a
 * page the user has left behind, and what the form held (a card's number) should not sit in memory waiting.
 */
val FixedChoices.autoFillSaveOfferWait get() = 30.seconds
/**
 * Save offers the user let pass before Plain stops offering to save that kind: three in a row with no Save is a no. Settings > AutoFill
 * still adds one by hand, and a save there starts the offers again.
 */
val FixedChoices.autoFillSaveOffersBeforeQuiet get() = 3
/**
 * A submitted form waits this long for its page to move on (a new page, or the form gone) before the offer to save is dropped: a form that
 * stays put was not accepted.
 */
val FixedChoices.autoFillSubmitWait get() = 20.seconds
/**
 * A tapped suggestion's form is kept this long while the system asks who holds the phone: long enough to type a passcode twice, short
 * enough that a fill never lands on a page the user has stopped thinking about. A new page drops it at once.
 */
val FixedChoices.autoFillHold get() = 90.seconds
/**
 * The longest the suggestion bar waits for the keyboard to rest before it measures the page and arrives. Placed earlier, while the page
 * still scrolls to the field, it sat on the next field or the Pay button. The keyboard's rest ends the wait at once (about 0.35 s after
 * the tap); this bound is for a hardware keyboard, which may show none.
 */
val FixedChoices.autoFillKeyboardWait get() = 600.milliseconds
