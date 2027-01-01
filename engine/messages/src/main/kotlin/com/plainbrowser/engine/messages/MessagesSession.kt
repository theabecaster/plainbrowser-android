package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.StreamEvent
import java.io.IOException
import kotlin.time.Duration

/** What stands behind `Bearer`: 32 bytes as base64url. It prints only its name, and two are equal when they are the same. */
class SessionToken private constructor(internal val text: String) {
    override fun equals(other: Any?) = other is SessionToken && other.text == text
    override fun hashCode() = text.hashCode()
    override fun toString() = "SessionToken"

    companion object {
        /** Null for anything the server cannot have given. */
        fun of(text: String): SessionToken? = SessionToken(text).takeIf { Base64URL.decode(text)?.size == Bytes32.SIZE }
    }
}

/** Who is signed in on this phone, as it is stored. */
data class SavedSession(
    val account: ID16, val token: SessionToken, val hasHandle: Boolean = true, val isEnrolled: Boolean = true, val isBanned: Boolean = false, val rule: Int? = null,
) {
    override fun toString() = "SavedSession"
}

/** Who is signed in here, as the disk has it. */
sealed class Loaded {
    class Here(val session: SavedSession) : Loaded()
    data object Nobody : Loaded()

    /** The server has ended the session, or its token is gone: the person signs in again. */
    class Over(val account: ID16, val why: SessionEnd?, val isBanned: Boolean = false, val rule: Int? = null) : Loaded()

    /** It cannot be read now, and nothing says that a session is over. [isKnown]: only the token is missing, and somebody is signed in. */
    class NotNow(val isKnown: Boolean) : Loaded()

    /** Whoever was here has left or is to go, or the session is damaged, and that waits. No session is open meanwhile. */
    data object Waits : Loaded()

    final override fun toString(): String = javaClass.simpleName
}

/** Where the session is kept ([LifeVault]). Each write is for the session it names, and does nothing when another one is stored by then. */
interface SessionVault {
    /** Grows whenever somebody has come or gone. */
    val changes: Int

    suspend fun load(): Loaded

    /** Does what a start could not do because something could not be read. [isLocalDone] runs once, when all of it that needs no server is done. False: something still could not be read. It throws nothing of its own. */
    suspend fun makeUp(isLocalDone: suspend () -> Unit): Boolean { isLocalDone(); return true }

    /** The key of a scan serves this session no more, from now on. It waits for nobody and nothing, and [refused] or [ended] writes it down. */
    fun stops(session: SavedSession)

    /** The server has not taken its token, or has revoked its stream, and nobody knows yet what that means. What must not wait for the answer happens now. It throws nothing. */
    suspend fun refused(session: SavedSession)

    /** The server has ended it. That it is over is on the disk before the token goes. [SessionEnd.DELETED]: all of the account goes, its key too. [word]: what it says of the token. */
    suspend fun ended(session: SavedSession, why: SessionEnd?, word: ProofWord)

    /**
     * Whoever holds the phone is to read that its account was deleted elsewhere. Asked before the end is written, for after that nobody can tell.
     *
     * @throws IOException it cannot be told now
     */
    suspend fun isNews(session: SavedSession): Boolean

    /** Whether it is banned now, and by which rule. */
    suspend fun banned(session: SavedSession, isBanned: Boolean, rule: Int?)
}

/** Asks the server in the name of whoever is signed in. */
interface AccountCalls {
    /**
     * An answer of 200 to 299, or a [ServerError]. What a refusal means for the session is seen to before it is thrown. An answer to a session that is
     * over by then is [ServerError.NoAnswer]: nothing of one account may reach the next.
     */
    suspend fun ask(limit: Int = ServerCalls.SMALL, call: (token: String) -> ApiCall): ApiAnswer

    /** Whether every question is refused with [ServerError.AtRest] now. Whoever asks again and again by itself stops then. */
    suspend fun isAtRest(): Boolean = false
}

/** Whether the queue was read to its head. [wait]: what the server asked for. */
sealed interface Drained {
    data object Whole : Drained
    data class Failed(val wait: Duration?) : Drained
}

/** Opens the store of a session and gives what fills it. Asked once for each session, when its stream first begins, and again after a pause as long as it throws: the disk may refuse. */
fun interface QueueReceivers { suspend fun of(session: SavedSession): QueueReceiver }

/** Takes in what the queue and the stream bring (docs/plan/05, M5.3). Except for [acknowledge] it is called by one at a time, and the next call comes when the last one has returned. */
interface QueueReceiver {
    /** Reads the queue from [cursor] to its head. */
    suspend fun drain(calls: AccountCalls): Drained

    /** The place of the last row whose effect is stored. */
    suspend fun cursor(): ULong

    /** The server has never given such a place: the queue of this phone began anew. */
    suspend fun restart()

    /** A row of the stream. False: it could not be stored, so the queue brings it again. */
    suspend fun take(calls: AccountCalls, row: QueueRow): Boolean

    /**
     * Tells the server what is stored, for as long as it is left running. It runs beside all the others, so that no row waits for it. True: the server said
     * that the queue has begun anew, so it must be read again.
     */
    suspend fun acknowledge(calls: AccountCalls): Boolean

    /** Everything else that asks for something. It may not wait for the network. */
    suspend fun told(event: StreamEvent)

    /**
     * There is a new connection, and what it repairs (MS-188) may begin. It comes before the first row of that connection, and the rows wait for its
     * return, so it does not wait for the network either. [isAgain]: not the first of this run.
     */
    suspend fun connected(isAgain: Boolean)
}
