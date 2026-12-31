package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Instant

// The sticker's rules (Messages/Notifications/InAppNotice.swift, and `NotificationRows` in NotificationProcessor.swift; docs/plan/03, 2.9.9): what
// Plain shows, in a card of its own, for a message that arrives while it is in front, with the words it would have had on the lock screen. These
// rules only take away from that. No clock, no files, no views. What kind a push is, Messages reads from it.

/** What a card says. The two neutral lines are Plain's own words, so a rule can compare them without a language. */
sealed interface NoticeWords {
    /** The message's own words, or a row Plain wrote. */
    data class Said(val text: String) : NoticeWords {
        override fun toString() = "Said"
    }

    /** "New message" */
    data object NewMessage : NoticeWords

    /** "New friend request" */
    data object NewRequest : NoticeWords
}

/** What a chat hides now: Hide Media, and its messages marked hidden (their ids). */
@ConsistentCopyVisibility
data class NoticeHiding private constructor(val media: Boolean, val marks: Set<String>, val marked: Boolean) {
    override fun toString() = "NoticeHiding"

    /** Anything at all: a notice that cannot say what it shows is held back only in such a chat. */
    val any: Boolean get() = media || marked

    companion object {
        /** @param marked a message here is marked hidden, even when [marks] cannot name it */
        operator fun invoke(media: Boolean, marks: Set<String>, marked: Boolean = false) = NoticeHiding(media, marks, marked || marks.isNotEmpty())
    }
}

/** What a notice was made with: enough to judge again whether it shows what its chat hides now. */
data class NoticeMade(
    val messageID: String? = null,
    val sender: String? = null,
    val carriesMedia: Boolean = false,
    val hidingMedia: Boolean = false,
    val hidden: Boolean = false,
    val rebuilt: Boolean = false,
) {
    override fun toString() = "NoticeMade"

    companion object {
        /**
         * It shows something its chat hides now: media made before Hide Media went on, a message made before its Hide, a row rebuilt from a message
         * that may be a hidden one. One that cannot say what it shows ([made] null) counts as showing it in a chat that hides anything.
         */
        fun reveals(made: NoticeMade?, under: NoticeHiding): Boolean = when {
            made == null -> under.any
            under.media && made.carriesMedia && !made.hidingMedia -> true
            made.messageID in under.marks && !made.hidden -> true
            else -> made.rebuilt && under.any
        }
    }
}

/** One message's push, or its twin from the live stream, as plain values. */
data class InAppPush(
    val identifier: String,
    val kind: Kind,
    val title: String,
    /** Null for one without words. */
    val body: NoticeWords?,
    /** Its notification would have played a sound. */
    val sounds: Boolean,
    val conversation: String?,
    val originAccount: String?,
    /** The conversation's opaque ref, which names a row that could not be opened. */
    val thread: String,
    val made: NoticeMade? = null,
    /** The place in the chat of the message it is about. */
    val seq: Long? = null,
    /** A site claim's: the site it names. */
    val site: String? = null,
    val deliveredAt: Instant,
) {
    override fun toString() = "InAppPush"

    enum class Kind {
        /** A message, a reaction, a countdown and its changes. */
        Message,

        /** A mention of the person or a reply to them. */
        Mention,
        Request,

        /** Has its own toast. */
        AccountUpdate,

        /** A countdown at zero: the system shows it, with its sound and its buttons. */
        Reminder,

        /** A row Plain wrote itself: words, and no chat. */
        Other,

        /** One that was emptied (a clear, an unsend, a blocked asker). */
        Empty,
    }

    /** It could not be opened: "New message", and no chat named. */
    val isUnopened: Boolean get() = (kind == Kind.Message || kind == Kind.Mention) && conversation == null

    internal fun isSame(other: InAppPush): Boolean = identifier == other.identifier && deliveredAt == other.deliveredAt && seq == other.seq
}

/** The message a push is about, found in the store by its chat and its place there: that one, never another unread one. */
sealed interface PushedMessage {
    /** Not here yet. */
    data object Missing : PushedMessage

    /**
     * The app is past its place and has no message of someone else's there it can put into words: a reaction, a countdown's change, one that could
     * not be opened.
     */
    data object Unnamed : PushedMessage

    /** Read, unsent, or from someone blocked here. */
    data object Over : PushedMessage

    /** [line]: its line in the list, or null: it is hidden here. */
    data class Found(val id: String, val line: String?, val carriesMedia: Boolean) : PushedMessage {
        override fun toString() = "Found"
    }
}

/** What the card says and what a tap opens. */
data class InAppNotice(
    val push: InAppPush,
    /** Whose it is. */
    val account: String,
    /** The chat, once known (an unopened push's is found by its thread). */
    val conversation: String?,
    /** The person's or the group's name. */
    val title: String,
    /** One message's words: the card is about the message that just came, and the unread mark counts. */
    val body: NoticeWords,
    /** The words with nothing of anyone in them, for a private or shared screen; null where there are none: then nothing shows there. */
    val neutralBody: NoticeWords?,
    /** Show Previews is Never: the neutral words everywhere. */
    val alwaysNeutral: Boolean = false,
    /** The push's message is not known yet: "New message" for now. */
    val awaitsWords: Boolean = false,
    /** Brings the words of one that shows or waits already, and shows nothing by itself. */
    val isLate: Boolean = false,
) {
    override fun toString() = "InAppNotice"

    /** Notices with the same key share one card. */
    val key: String get() = if (push.kind == InAppPush.Kind.Request) REQUEST_KEY else conversation?.lowercase() ?: push.site ?: push.thread

    private companion object {
        /** The category of a request's push (`NotificationChoices.requestCategory`), never its thread: a push without a chat goes by that. */
        const val REQUEST_KEY = "req"
    }
}

object InAppNoticeRules {
    /** The chat as the app has it now. */
    data class Chat(
        val title: String,
        val isGroup: Boolean,
        val isMuted: Boolean,
        val unread: Int,
        val hiding: NoticeHiding,
        /** The other person of a DM is blocked. */
        val isBlocked: Boolean = false,
    ) {
        override fun toString() = "Chat"
    }

    /** What the app knows as the push arrives. */
    data class App(
        val account: String?,
        /** Notifications are off for Plain in the system's settings. */
        val alertsOff: Boolean = false,
        /** Show Previews: Never. */
        val previewsOff: Boolean = false,
        val activeSince: Instant = Instant.DISTANT_PAST,
        val conversation: String? = null,
        val chat: Chat? = null,
        /** For a push that could not be opened. */
        val message: PushedMessage = PushedMessage.Missing,
        /** This chat is on screen, in any window. */
        val isOnScreen: Boolean = false,
    ) {
        override fun toString() = "App"
    }

    /** The card for a [push], or null: nothing shows. It can only say less than the push did. */
    fun notice(push: InAppPush, app: App): InAppNotice? {
        val account = app.account ?: return null
        val said = push.body?.takeIf { it != NoticeWords.Said("") } ?: return null
        // Made for another account, or delivered before this return to Plain (the unread mark already says it).
        val isAnothers = push.originAccount != null && !push.originAccount.equals(account, ignoreCase = true)
        if (app.alertsOff || isAnothers || push.deliveredAt < app.activeSince) return null
        return when (push.kind) {
            InAppPush.Kind.AccountUpdate, InAppPush.Kind.Reminder, InAppPush.Kind.Empty -> null
            // Titled "Plain" on the lock screen; inside Plain the name says nothing.
            InAppPush.Kind.Other -> InAppNotice(
                push, account, conversation = null, title = if (push.title == "Plain") "" else push.title, body = said, neutralBody = null,
                alwaysNeutral = app.previewsOff
            )
            InAppPush.Kind.Request -> InAppNotice(
                push, account, conversation = push.conversation, title = "", body = said, neutralBody = NoticeWords.NewRequest,
                alwaysNeutral = app.previewsOff
            )
            InAppPush.Kind.Message, InAppPush.Kind.Mention -> aboutAMessage(push, account, said, app)
        }
    }

    private fun aboutAMessage(push: InAppPush, account: String, said: NoticeWords, app: App): InAppNotice? {
        val chat = app.chat
        // Muted since: only a group's mention or reply.
        if (app.isOnScreen || chat != null && isSilenced(chat, push)) return null
        val notice = InAppNotice(
            push, account, conversation = app.conversation ?: push.conversation, title = chat?.title?.ifEmpty { null } ?: push.title, body = said,
            neutralBody = NoticeWords.NewMessage, alwaysNeutral = app.previewsOff
        )
        if (!push.isUnopened) {
            // Hidden, or Hide Media, since it was judged.
            return if (chat != null && NoticeMade.reveals(push.made, chat.hiding)) notice.copy(body = NoticeWords.NewMessage) else notice
        }
        // Its own message's words, checked by the app's engine, or "New message" under the chat's name: never another message's words.
        if (chat == null || chat.isBlocked || app.message == PushedMessage.Over) return null
        // A push that names no message: only a chat with something unread has a new one.
        if (push.seq == null && chat.unread <= 0) return null
        val message = app.message as? PushedMessage.Found ?: return notice.copy(body = NoticeWords.NewMessage, awaitsWords = true)
        val made = NoticeMade(messageID = message.id, carriesMedia = message.carriesMedia)
        val mayShow = !message.line.isNullOrEmpty() && !NoticeMade.reveals(made, chat.hiding)
        return notice.copy(push = push.copy(made = made), body = if (mayShow) NoticeWords.Said(message.line) else NoticeWords.NewMessage)
    }

    private fun isSilenced(chat: Chat, push: InAppPush): Boolean = chat.isMuted && !(chat.isGroup && push.kind == InAppPush.Kind.Mention)

    /** How long a card with these [words] stays, from the moment it is seen. */
    fun readingTime(words: NoticeWords, usesAssistiveTech: Boolean): Duration = when {
        usesAssistiveTech -> FixedChoices.inAppNoticeVoiceOverDuration
        words is NoticeWords.Said && !words.text.hasFewerCharactersThan(FixedChoices.inAppNoticeLongText + 1) -> FixedChoices.inAppNoticeLongDuration
        else -> FixedChoices.inAppNoticeDuration
    }

    /** What has become of a notice that waits or shows. */
    enum class Standing {
        /** Signed out, or hidden since: its words may not show a moment longer. */
        Gone,

        /** Muted since. */
        Over,

        /** Read or unsent, or the app does not have the message yet. */
        Read,
        Unread,
    }

    fun standing(notice: InAppNotice, account: String?, chat: Chat?): Standing = when {
        account != notice.account -> Standing.Gone
        notice.conversation == null || notice.push.kind != InAppPush.Kind.Message && notice.push.kind != InAppPush.Kind.Mention -> Standing.Unread
        chat == null -> Standing.Read
        notice.body != NoticeWords.NewMessage && NoticeMade.reveals(notice.push.made, chat.hiding) -> Standing.Gone
        isSilenced(chat, notice.push) -> Standing.Over
        else -> if (chat.unread > 0) Standing.Unread else Standing.Read
    }

    /** The window in front, as the card would find it. */
    data class Screen(
        /** Active, with nothing of the system over it. */
        val isFront: Boolean = true,
        /** The first run, an update intro, the private lock, a covering screen. */
        val isCovered: Boolean = false,
        /** A video. */
        val isFullScreen: Boolean = false,
        val isPrivate: Boolean = false,
        /** Recorded, mirrored or shared ([ScreenRecording]). */
        val isCaptured: Boolean = false,
        val showsChat: Boolean = false,
        val showsList: Boolean = false,
        /** An address is being typed, or the caret is where the card would be ([mustWait]). */
        val mustWait: Boolean = false,
    )

    enum class Form { Nothing, Wait, Neutral, Full }

    fun form(notice: InAppNotice, on: Screen): Form {
        val neutral = notice.alwaysNeutral || on.isPrivate || on.isCaptured
        return when {
            !on.isFront || on.isCovered || on.isFullScreen || on.showsChat -> Form.Nothing
            // The list draws the row, or the request, as it arrives.
            on.showsList && notice.push.kind != InAppPush.Kind.Other -> Form.Nothing
            neutral && notice.neutralBody == null -> Form.Nothing
            on.mustWait -> Form.Wait
            else -> if (neutral) Form.Neutral else Form.Full
        }
    }

    /**
     * Whether a card has to wait for what is typed: an address or a search has the screen to itself; any other field keeps its [caret] clear of the
     * [card]'s place, and 8 dp over and under it.
     */
    fun mustWait(isEditingAddress: Boolean, caret: LayoutRect?, card: LayoutRect?): Boolean {
        if (isEditingAddress) return true
        if (caret == null || card == null) return false
        // Written out: a caret may have no width.
        return caret.minX < card.maxX && caret.maxX > card.minX && caret.minY < card.maxY + CARET_ROOM && caret.maxY > card.minY - CARET_ROOM
    }

    private const val CARET_ROOM = 8.0
}

/**
 * One card at a time: a chat's newer message takes its card over in place, other chats follow one by one, and past [limit] the oldest waiting goes
 * (the unread mark has it).
 */
class InAppNoticeQueue(private val limit: Int = FixedChoices.inAppNoticeWaiting) {
    enum class Change { Show, Update, Wait, TooLate }

    var shown: InAppNotice? = null
        private set

    private val line = mutableListOf<InAppNotice>()

    val waiting: List<InAppNotice> get() = line

    fun add(notice: InAppNotice): Change {
        val current = shown
        if (notice.isLate) {
            if (current != null && current.push.isSame(notice.push)) {
                shown = notice
                return Change.Update
            }
            val index = line.indexOfFirst { it.push.isSame(notice.push) }
            if (index < 0) return Change.TooLate
            line[index] = notice
            return Change.Wait
        }
        if (current == null || current.key == notice.key) {
            shown = notice
            return if (current == null) Change.Show else Change.Update
        }
        line.removeAll { it.key == notice.key }
        line += notice
        while (line.size > limit) line.removeAt(0)
        return Change.Wait
    }

    /** The card left: the next one, if any. */
    fun next(): InAppNotice? {
        shown = line.removeFirstOrNull()
        return shown
    }

    fun removeAll() {
        shown = null
        line.clear()
    }
}
