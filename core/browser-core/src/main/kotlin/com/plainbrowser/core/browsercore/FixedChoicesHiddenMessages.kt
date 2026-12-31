package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

// Hidden messages (docs/decisions.md, "Hidden messages").

/**
 * A shown hidden message covers again the moment its chat leaves the screen, its window goes to the background or the device locks: the
 * case is a phone handed over or seen over a shoulder, and a visit is the one stretch the owner chose to look.
 */
val FixedChoices.messagesHiddenCoverOnLeave get() = true
/** No grace period after leaving: coming back asks again, as the private lock does. A few seconds is all an onlooker needs. */
val FixedChoices.messagesHiddenGraceSeconds get() = Duration.ZERO
/**
 * As the app stops being active with a hidden message on show, a cover goes over the window so the app switcher's snapshot never shows it
 * (as `privateCoverInSwitcher`).
 */
val FixedChoices.messagesHiddenCoverInSwitcher get() = true
/**
 * A tap on a cover shows that message alone (owner, 2026-12-10); Show All shows the rest. Pointing at one thing asks for that thing, and
 * someone may be looking over the shoulder. True would make a tap show every hidden message in the chat.
 */
val FixedChoices.messagesHiddenTapShowsAll get() = false
/**
 * The most hidden marks the account's settings record carries. The record is capped at 64 KiB; a mark and its chat's id are about 80
 * bytes, so 500 stay near 40 KB at worst. Past it a mark stays on the phone that made it, never dropped. Hide Media covers a whole chat
 * for anyone who needs more.
 */
val FixedChoices.messagesHiddenSyncedMarks get() = 500
/**
 * The cover's width as a multiple of its height (a one-line bubble's at the text size in use): wide enough to read as a bubble, not a dot,
 * and the same for every covered message, so its size says nothing of what it holds.
 */
val FixedChoices.messagesHiddenCoverAspect get() = 2.2
/**
 * How often a Hide set on this device checks whether the published list and the open thread show it yet. It ends on what they show, never
 * on time; they usually publish within a frame or two, so this only paces a slow one.
 */
val FixedChoices.messagesHiddenAheadSeconds get() = 500.milliseconds
/**
 * Checks an Unhide waits for the published state before the store's word wins (10 s): an Unhide another phone undid meanwhile must not
 * keep showing here. A Hide has no limit: it stays covered until the published state shows it.
 */
val FixedChoices.messagesHiddenUnhideWaits get() = 20
