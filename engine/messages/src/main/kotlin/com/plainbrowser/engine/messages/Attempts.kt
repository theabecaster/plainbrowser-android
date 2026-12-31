package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.ID16
import kotlin.time.Duration

/** How a work that goes on by itself ended ([RowWork.ended]). */
internal enum class WorkEnd {
    /** All of it is on the disk. */
    Stored,
    /** The store refuses its values for good, and what [RowWork.refused] leaves is on the disk. */
    Refused,
    /** The server has answered, and the answer does not lead on. */
    Answered,
    /** Nobody answered, or the store failed, or something that nobody expects. It says nothing of what the work is about. */
    Cut,
}

/**
 * When each chat that waits had its turn, in this process alone, which has to try it before its age counts. One attempt is all that is done for one chat at once, in as many
 * transactions as it takes. Nothing but an attempt says that a chat was tried: with its beginning the turn before it counts no more, and only when each of its steps has come to an end the chat has
 * had this one. So a step that fails, or never runs, leaves a chat that is tried again with the next reading. All of it is used in line with the queue ([QueueDrain]).
 */
internal class Attempts(private val pause: Duration) {
    private val last = HashMap<ID16, Attempt>()
    /** Those of which something is remembered. */
    val chats: Set<ID16> get() = last.keys
    private var count = 0L
    /** Attempts up to this one are of an earlier drain. */
    private var drain = 0L
    /** Chats whose last attempt is not after this one have a turn, whatever the time says. */
    private var turn = 0L

    /** One look at all that waits in [chat]. */
    inner class Attempt(private val chat: ID16) {
        var number = 0L
            private set
        private var open = 0
        private var isCut = false
        /** When its last step ran. */
        private var at = 0L
        var isEnded = false
            private set

        /** The transaction that lets [chat] go on is on the disk. Its steps are told of after it ([adds]). */
        fun begins() {
            number = ++count
            last[chat] = this
        }

        fun adds() { open += 1 }
        fun runs(nowMs: Long) { at = nowMs }

        /** One step came to its end, and those that it left were told of before. [isDecided]: something is known by it. */
        fun ends(isDecided: Boolean) {
            open -= 1
            if (!isDecided) isCut = true
            if (open == 0 && !isCut) isEnded = true
        }

        /** A clock that was set back makes nobody wait longer. */
        fun isDue(nowMs: Long) = !isEnded || number <= turn || nowMs - at !in 0 until pause.inWholeMilliseconds
    }

    /** From now on an attempt of before says nothing of a chat's age. */
    fun drainBegins() { drain = count }

    /** Nothing waits in [chats] any more. */
    fun forget(chats: Collection<ID16>) { val _ = last.keys.removeAll(chats.toSet()) }

    /** Only [chats] wait still. [isAll]: each of them has a turn, some of them later. */
    fun keep(chats: Collection<ID16>, isAll: Boolean) {
        val _ = last.keys.retainAll(chats.toSet())
        if (isAll) turn = count
    }

    /** Those of [chats] whose turn it is, in the order of their last attempts: one that is always cut off keeps no other back. */
    fun due(chats: Collection<ID16>, nowMs: Long, isAll: Boolean): List<ID16> =
        chats.filter { isAll || last[it]?.isDue(nowMs) != false }.sortedBy { last[it]?.number ?: 0L }

    /** [chat] was tried in this drain, to the end. */
    fun hasEnded(chat: ID16) = last[chat].let { it != null && it.isEnded && it.number > drain }
}
