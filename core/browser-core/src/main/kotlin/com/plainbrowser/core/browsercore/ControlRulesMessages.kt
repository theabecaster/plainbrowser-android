package com.plainbrowser.core.browsercore

// Messages' place in the shell (ControlRules+Messages.swift).

/** Messages shows beside the page where the side pane can, and as a full-screen paper surface elsewhere. */
val ControlRules.messagesInSidePane: Boolean get() = state.canShowSidePane

/**
 * Send in Plain: on a regular page that can be shared. Never in a private tab: a private page's address leaves only through the system's
 * Share, by the user's own hand. The shell adds what the rules cannot see: signed in, with someone to send to.
 */
val ControlRules.sendInPlain: Boolean get() = shareAndCopy && !state.isPrivate

/** Never: the bar's own Messages button is the way in everywhere (owner, 2026-12-07). Kept, as on iOS, so that nobody brings the glyph back. */
@Suppress("UnusedReceiverParameter", "UNUSED_PARAMETER")
fun ControlRules.pillMessages(unread: MessagesUnread): PillMessagesFace = PillMessagesFace.Hidden

/** Never: the page sheet no longer holds Messages, and the bar's Messages button carries the unread itself. */
@Suppress("UnusedReceiverParameter", "UNUSED_PARAMETER")
fun ControlRules.moreShowsUnread(unread: MessagesUnread): Boolean = false

/**
 * The bar's Messages button (owner, 2026-12-07): in every bar Plain draws, on pages and the start screen, in private tabs too (Messages is a
 * place, not a page: nothing of the tab reaches it).
 */
val ControlRules.messagesButton: ControlVisibility get() = if (state.offersMessages) ControlVisibility.Shown else ControlVisibility.Hidden

/** The button is selected while Messages is on screen. A tap then goes back to the page. */
val ControlRules.messagesButtonSelected: Boolean get() = state.isMessagesInPane || state.isMessagesSurfaceOpen

/**
 * Messages fills the window beside the iPhone Duo's vertical bar, whose page buttons then rest. Always false on Android, which has no such
 * bar (MS-387): here full-window Messages covers the phone bar, and a top bar's buttons keep working.
 */
val ControlRules.barRestsForMessages: Boolean get() = state.isMessagesSurfaceOpen && state.usesVerticalBar

/** What a page button of the bar shows, given its own rule: at rest, dim in its place. A hidden one stays hidden. */
fun ControlRules.resting(rule: ControlVisibility): ControlVisibility =
    if (barRestsForMessages && rule.isVisible) ControlVisibility.Dimmed else rule

/** The Messages glyph in the pill ([pillMessages]). */
enum class PillMessagesFace { Shown, Selected, Hidden }

/**
 * Unread messages as the entry points show them: a red dot, a count, and the words TalkBack reads. The count is the app icon's: muted
 * conversations don't raise it. Never below zero.
 */
class MessagesUnread(count: Int) {
    val count: Int = maxOf(0, count)

    /** A red dot shows: anything unread. */
    val showsDot: Boolean get() = count > 0

    /** The count, "99+" past `FixedChoices.messagesBadgeCap`. */
    val badge: String?
        get() = when {
            count == 0 -> null
            count > FixedChoices.messagesBadgeCap -> "${FixedChoices.messagesBadgeCap}+"
            else -> "$count"
        }

    /** What TalkBack says after the name: the real count. Null with nothing unread. */
    val spoken: Localized? get() = if (count > 0) Localized("%lld unread", count) else null

    /** More's value (More alone does not say what is unread). */
    val spokenOnMore: Localized? get() = if (count > 0) Localized("%lld unread messages", count) else null

    override fun equals(other: Any?): Boolean = other is MessagesUnread && other.count == count
    override fun hashCode(): Int = count
    override fun toString(): String = "MessagesUnread($count)"

    companion object {
        val none = MessagesUnread(0)
    }
}
