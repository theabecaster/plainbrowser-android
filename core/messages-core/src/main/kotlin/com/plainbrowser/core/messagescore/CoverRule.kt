package com.plainbrowser.core.messagescore

/**
 * What hiding asks of one line of a chat.
 *
 * @property isMessage only a message can be hidden: no notice, and none that still waits to be opened
 * @property isMarked hidden by the account, which every device of it knows
 * @property carriesMedia a photo, a video, a file or a card: what Hide Media hides
 */
data class Hideable(val isMessage: Boolean, val isMarked: Boolean, val carriesMedia: Boolean) {
    override fun toString() = "Hideable"

    fun isHidden(hidesMedia: Boolean): Boolean = isMessage && (isMarked || isHiddenByChat(hidesMedia))

    /** By the chat's Hide Media: Unhide on the message has nothing to take away. */
    fun isHiddenByChat(hidesMedia: Boolean): Boolean = isMessage && hidesMedia && carriesMedia
}

/**
 * The one answer to whether a message is covered in this visit to its chat, for the thread, the gallery, quotes, search, copy and all else that could
 * show it. Two answers would drift apart, and one of them would show what is hidden.
 *
 * @param I what names a message
 * @param marks what the person hid (true) or unhid (false) in this visit, before the store says so
 * @param shown what the person had shown to them in this visit
 * @param sentHere what this visit sent: seen under Hide Media, without being a hidden message that was shown
 */
class CoverRule<I : Any>(marks: Map<I, Boolean>, shown: Set<I>, sentHere: Set<I>, private val hidesMedia: Boolean) {
    private val marks: Map<I, Boolean> = java.util.Map.copyOf(marks)
    private val open: Set<I> = java.util.Set.copyOf(shown + sentHere)

    override fun toString() = "CoverRule"

    fun isCovered(id: I, message: Hideable): Boolean = message.copy(isMarked = marks[id] ?: message.isMarked).isHidden(hidesMedia) && id !in open
}
