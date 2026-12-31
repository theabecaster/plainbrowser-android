package com.plainbrowser.core.browsercore

// Who has read a group's message (docs/decisions.md, "Messages: who has read a group message"; docs/research/group-seen.md).

/**
 * Faces under one message, before "+N": four read at a glance at 16 pt and leave the row's other half free on the SE; Instagram and
 * Messenger cap their face pile the same way.
 */
val FixedChoices.messagesSeenFaces get() = 4
/**
 * A face's side at the default text size: a third smaller than a sender's 28 pt avatar, so it reads as a mark about the message, yet big
 * enough for an initial. It grows with the text and is never smaller than a line of the footer beside it.
 */
val FixedChoices.messagesSeenFaceSide get() = 16.0
/** How far each face overlaps the one before it, as a share of a face: a quarter, so a pile of four still shows every initial. */
val FixedChoices.messagesSeenFaceOverlap get() = 0.25
/**
 * No new setting: a group's faces follow Read Receipts. Off sends no position and shows nobody's, as DMs' Read and typing already do
 * (docs/decisions.md).
 */
val FixedChoices.messagesSeenFollowsReadReceipts get() = true
