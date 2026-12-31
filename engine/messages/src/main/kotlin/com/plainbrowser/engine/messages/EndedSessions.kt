package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.SignOutConfirmation
import com.plainbrowser.core.messagescore.StatusReply

/**
 * What [AccountLife] asks the server (docs/plan/05, M6.4). Each question names the token it is asked with, and it is that of the session it is about, never of whoever is signed in
 * now. None of them throws, and nothing of an answer is shown.
 */
interface EndedSessions {
    /** Null: no answer. [account]: whose session it is, if this phone knows. That it is deleted counts for the account, whoever is asked about. */
    suspend fun status(token: SessionToken, account: ID16? = null): StatusReply?

    /** Null: not confirmed, so it is asked again. */
    suspend fun signOut(token: SessionToken, account: ID16? = null): SignOutConfirmation?

    /** Sends the forgets first, then the records, then the rest. */
    suspend fun send(note: OwedNote, token: SessionToken): NoteAnswer

    /** [request] is the same each time the same deletion is asked for. [isRepeated]: an earlier try may have been done, so only an answer about the deletion itself is a no. */
    suspend fun delete(token: SessionToken, account: ID16, request: ID16, isRepeated: Boolean): DeletionAnswer
}

/** [left]: what the server has not taken. */
sealed class NoteAnswer {
    data object Sent : NoteAnswer()

    /** No verdict. All that is left waits. */
    class Waits(val left: OwedNote) : NoteAnswer()

    /** The session has no device, or is over: it takes nothing more. Another session of the account may. */
    class Refused(val left: OwedNote) : NoteAnswer()

    /** The account is banned: until that is lifted no session of it may send anything. */
    class Banned(val left: OwedNote) : NoteAnswer()

    /** The account is deleted. */
    data object Deleted : NoteAnswer()

    final override fun toString(): String = javaClass.simpleName
}

enum class DeletionAnswer {
    Deleted,

    /** The account is there, and stays. */
    Refused,

    /** Nobody knows whether it is deleted. */
    Unknown,
}
