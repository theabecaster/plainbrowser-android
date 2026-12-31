package com.plainbrowser.core.browsercore

// Group mentions (docs/research/group-mentions-design.md).

/**
 * Rows the suggestions show before they scroll: four people read at a glance and leave the conversation visible above them on a 17; the
 * SE, the Duo's outer screen and the accessibility sizes show fewer (`messagesMentionListShare`).
 */
val FixedChoices.messagesMentionRows get() = 4
/**
 * The most of the conversation's height (between its header and the keyboard) the suggestions take: the message being answered stays in
 * view.
 */
val FixedChoices.messagesMentionListShare get() = 0.4
/**
 * Characters typed after `@` before the suggestions stop looking: longer than any name a person types to find someone, short of a
 * sentence.
 */
val FixedChoices.messagesMentionQueryMax get() = 32
/** A suggestion's avatar, in points (a sender's avatar in a group is 28 too). */
val FixedChoices.messagesMentionAvatar get() = 28.0
/**
 * No switch for mentions in muted chats (owner decision D1 open; recommended none): a muted group still alerts for a mention of you, as
 * WhatsApp and Telegram do, within the server's per-sender caps (3 a minute, 10 an hour).
 */
val FixedChoices.messagesMentionsBreakGroupMute get() = true
/** `@` only, never a bare name, opens the suggestions (design §3.1). */
val FixedChoices.messagesMentionTrigger get() = '@'
