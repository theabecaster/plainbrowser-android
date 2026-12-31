package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.days

// Package tracking codes (docs/research/tracking-codes.md).

/**
 * Words that make a digits-only code believable: a 10, 12 or 15 digit run is also a phone, order or account number, so it counts only when
 * the system's detector found it too and one of these words is in the same message or on the page. English and Spanish; compared without
 * case or accents.
 */
val FixedChoices.packageCueWords get() = packageCueWordsValue
private val packageCueWordsValue = listOf(
    "tracking", "track", "shipment", "shipping", "package", "parcel", "delivery", "guia", "rastreo", "rastrear", "seguimiento", "envio",
    "paquete", "pedido", "entrega",
)
/**
 * Codes drawn as chips inside one message's text, at most (owner, 2026-12-19): a chip replaces the code where it is written. Past this a
 * pasted list keeps its codes as underlined text (a tap still tracks), and a long list never costs a view per code.
 */
val FixedChoices.packageChipsPerMessage get() = 8
/**
 * What Packages takes as a code typed by hand that none of Plain's rules know: one run of letters and digits this long, with at least
 * `packageTypedMinimumDigits` digits. Carriers without a rule use 8 to 35 characters; a word or a sentence is not a code.
 */
val FixedChoices.packageTypedLength get() = packageTypedLengthValue
private val packageTypedLengthValue = 8..40
val FixedChoices.packageTypedMinimumDigits get() = 4
/**
 * Captioned chips one row of More's page sheet holds on the narrowest phone (the SE): five places fit with each caption whole
 * (`PageSheet`, "Five places chips: measured"); six do not, so with Packages always a place, New Tab takes a row of its own
 * (packages-polish).
 */
val FixedChoices.placesChipsPerRow get() = 5
/**
 * The most text Add Package reads for a code: a pasted message is a few lines; past this it is a page's text, and no code is looked for in
 * it.
 */
val FixedChoices.packageTypedInputLimit get() = 2000
/**
 * A received package stays in Packages' Received section this long, then goes: a delivered package is clutter, and the chat still has the
 * code.
 */
val FixedChoices.packageReceivedKeep get() = 30.days
/**
 * Digits a text needs before any rule runs (the prefilter): every code Plain knows has at least nine (an S10 code), so a message with
 * fewer skips recognition at once.
 */
val FixedChoices.packageMinimumDigits get() = 9
/**
 * The longest value a carrier's tracking address may hold for the pill's package glyph (`PackagePages`): a code is at most
 * `packageTypedLength`'s 40 letters and digits, written with a few spaces or dashes; a longer value is something else and is not read.
 */
val FixedChoices.packagePageValueLimit get() = 64
/** Saved packages a list reads at most: years of parcels, one cheap indexed read. */
val FixedChoices.packagesLimit get() = 1000

/**
 * Apple's answers on weak package codes kept by message text, at most: a chat's worth and more, small next to the measure cache; past it
 * the cache starts over (a re-ask is cheap).
 */
val FixedChoices.packageAgreementsKept get() = 512

/**
 * Pieces of a page's text (each with six digits in a row) read for its package codes, at most: an order page lists a few shipments; a long
 * table is not a shipping page.
 */
val FixedChoices.packagePagePieces get() = 30
/**
 * Characters of a page's text walked for those pieces, at most: an order page's whole text, a long article's first part, in the page's own
 * process at load.
 */
val FixedChoices.packagePageReadLength get() = 200_000
