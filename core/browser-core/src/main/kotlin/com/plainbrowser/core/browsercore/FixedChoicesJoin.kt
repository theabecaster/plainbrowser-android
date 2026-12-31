package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Use Another Device (docs/research/key-recovery-design.md §4.2, §4.4).

/**
 * Reset proofs a phone keeps (docs/messages-auth.md §7.8), all accounts together, the newest by the server's time: only the newest run's
 * first matters, and eight covers a phone signed out by several runs in a row.
 */
val FixedChoices.messagesResetProofLimit get() = 8
/**
 * Tokens a Start Fresh sends: the proofs (at most `messagesResetProofLimit`), then the newest not asked about yet, so the current run's
 * token, asked about or not, is always among them. The server reads no more.
 */
val FixedChoices.messagesResetProofSendLimit get() = 16
/**
 * How often the new device asks for its answer while the code shows, and the old device looks for the new device in the account's list.
 * Matches the iCloud Keychain search's 2 s, so both ways in feel equally quick; the server allows 40 reads a minute.
 */
val FixedChoices.messagesJoinPoll get() = 2.seconds
/**
 * A new code is shown this long before the server's 10 minutes end, so the code on screen is always live; the one it replaced stays
 * readable, so a scan made just before still lands.
 */
val FixedChoices.messagesJoinRenewEarly get() = 30.seconds
/**
 * A code's life as the server states it is held to this range: never past the protocol's 10 minutes (a server answering a longer life, or
 * one the arithmetic cannot hold, gets the 10), and never under a minute, so renewing early still leaves a code to scan.
 */
val FixedChoices.messagesJoinLifeRange get() = messagesJoinLifeRangeValue
private val messagesJoinLifeRangeValue = 1.minutes..10.minutes
/**
 * Enrollment tries after the key arrived (network, server): the key is already here, so a failure retries instead of asking the person to
 * scan again.
 */
val FixedChoices.messagesJoinEnrollTries get() = 3
/**
 * How long the old device waits, after Allow, for the new device to join the list before it says the new device did not finish. Enrollment
 * takes seconds; two minutes covers a slow network without leaving the person watching a spinner for long.
 */
val FixedChoices.messagesJoinAllowWait get() = 2.minutes
/**
 * The narrowest the Messages list's empty and setup words get while there is room: beside the page (a column of about 230) the margins
 * give way down to 16 first, so "Use Another Device" wraps between words. Every phone keeps its 48-point margins.
 */
val FixedChoices.messagesSetupMinColumn get() = 200.0
