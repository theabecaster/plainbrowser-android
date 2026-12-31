package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.SignOutConfirmation
import com.plainbrowser.core.messagescore.StatusReply

/**
 * What Plain's server says of sessions that are over, or that a person ends. Each question has a client of its own, and never that of whoever is signed in: a shared connection would tell the
 * server that two accounts are one person's. [notes] sends what a session had not sent.
 *
 * [hears] is [LiveMessages.hears]: what one of them is refused with means the same as when the session itself had asked.
 */
internal class AccountServer(
    private val connect: () -> PlainApi, private val log: MessagesLog, private val version: ThisVersion, private val hears: suspend (ID16, SessionToken) -> (suspend (ServerError) -> Unit),
    private val notes: suspend (OwedNote, SessionToken) -> NoteAnswer,
) : EndedSessions {
    /** Null: it said yes. */
    private suspend fun ask(call: ApiCall): ServerError? = ServerCalls(connect(), log, version).use { calls ->
        try {
            val _ = calls.send(call)
            null
        } catch (error: ServerError) {
            error
        }
    }

    override suspend fun status(token: SessionToken, account: ID16?): StatusReply? {
        val error = ask(ApiCall("GET", "/v1/account/status", token.text)) ?: return StatusReply.Live
        if (error !is ServerError.Refused || !error.isOfToken) return null
        tells(account, token, error)
        val reason = error.reason?.asEndReason
        // The token itself was asked about, so a no without a reason is an answer.
        val word = error.word(bare = ProofWord.No)
        return StatusReply.SessionInvalid(isAccountDeleted = reason == EndReason.AccountDeleted, isBareNo = reason == null && word == ProofWord.No, word = word, reason = reason)
    }

    override suspend fun signOut(token: SessionToken, account: ID16?): SignOutConfirmation? {
        val error = ask(ApiCall("POST", "/v1/auth/sign-out", token.text, EMPTY)) ?: return SignOutConfirmation(ProofWord.CannotSay)
        tells(account, token, error)
        return if (error is ServerError.Refused && error.status == 401) SignOutConfirmation(error.word(bare = ProofWord.No)) else null
    }

    /** Of a session that is over anyway, only this is news. */
    private suspend fun tells(account: ID16?, token: SessionToken, error: ServerError) {
        if (account != null && error is ServerError.Refused && error.isOfToken && error.reason == SessionEnd.DELETED) hears(account, token)(error)
    }

    override suspend fun send(note: OwedNote, token: SessionToken) = notes(note, token)

    override suspend fun delete(token: SessionToken, account: ID16, request: ID16, isRepeated: Boolean): DeletionAnswer {
        val hears = hears(account, token)
        // A yes ends the session with the same word as a refusal that comes after it.
        val error = ask(ApiCall("POST", "/v1/account/delete", token.text, EMPTY)) ?: ServerError.Refused(401, ServerError.SESSION_INVALID, null, SessionEnd.DELETED, EMPTY)
        hears(error)
        if (error is ServerError.Refused && error.isOfToken && error.reason == SessionEnd.DELETED) return DeletionAnswer.Deleted
        return if (error.isUnknown || isRepeated && error is ServerError.Refused && error.isPutOff) DeletionAnswer.Unknown else DeletionAnswer.Refused
    }

    private companion object { val EMPTY = "{}".toByteArray() }
}
