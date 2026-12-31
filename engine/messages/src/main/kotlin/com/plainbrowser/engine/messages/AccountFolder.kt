package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote

/** What the folder of Messages says of itself, read in one turn. */
class FolderFacts(
    val session: Session,
    /** An erase was begun and has not ended. Null: it cannot be told now. */
    val isEraseOwed: Boolean?,
    /** Something else than the session and that mark lies there. Null: it cannot be told now. */
    val hasOthers: Boolean?,
) {
    sealed class Session {
        data object Nobody : Session()

        /** [token] is the id of the token. [isOver]: the server has ended it, and the person may sign in again. */
        data class Here(val account: ID16, val token: ID16, val isOver: Boolean = false, val isBanned: Boolean = false) : Session()

        /** The phone is locked, or the disk failed. */
        data object NotNow : Session()

        /** It was read, and it is wrong. It never heals. */
        data object Damaged : Session()

        final override fun toString(): String = javaClass.simpleName
    }

    override fun toString() = "FolderFacts"
}

/** What the server says of the session of whoever signs in, beside its token. */
class NewSession(val account: ID16, val memberNumber: ULong, val createdAtMs: ULong, val method: String, val handle: String?) { override fun toString() = "NewSession" }

/**
 * What [AccountLife] needs of the folder that holds the session and the store (docs/plan/05, M5.2). Each call is one turn of the folder's own gate, and none of them waits for a server.
 *
 * Emptying it takes these away, in this order: what others keep of the account outside it ([AccountTraces]), all its files, and then the secrets of this device
 * ([KeyCustody.signOut]). That it is to go is on the disk before any of it.
 */
interface AccountFolder {
    /** Changes nothing and throws nothing. */
    suspend fun facts(): FolderFacts

    /** The lease of whoever is signed in. Null: nobody, or it cannot be told. */
    suspend fun signedIn(): SessionLease?

    /**
     * [person] signs in with the token whose id is [token]. When nobody was signed in, what nobody owns goes first. The sign-in before ends, and what the same account had stays.
     * [keep] runs after that and before the session is written, in the folder's turn: it asks the folder nothing. When it or the write fails, whoever was signed in still is.
     *
     * @throws StoreOfAnotherAccount
     * @throws java.io.IOException
     */
    suspend fun signIn(person: NewSession, token: ID16, keep: suspend () -> Unit): SessionLease

    /** The server has ended the session, and [reason] is why, if it said so. What it had stays for the same person. */
    suspend fun ended(session: SessionLease, reason: EndReason?)

    /**
     * Empties it. Null: for a session file that is damaged.
     *
     * @throws java.io.IOException something is left. It is owed, or whoever was signed in still is.
     */
    suspend fun signOut(session: SessionLease?)

    /**
     * Ends an erase that is owed, and takes away what nobody owns. An erase that is owed ends whatever the session file says. Else, while somebody is signed in or that cannot be told, only a
     * damaged store that was put aside too long ago goes.
     */
    suspend fun settle()
}

/** What the account of a sign-in left outside the folder of Messages: rows, alarms, jobs, shortcuts, and which chat a tab's post came from. */
fun interface AccountTraces {
    /**
     * Takes all of it away. It may be called again, and when nobody was ever signed in.
     *
     * @throws java.io.IOException something of it may still be there. Nobody signs in then, so it throws for nothing else.
     */
    suspend fun clear()
}

/** What an account's store holds that the server has not taken yet. */
fun interface Unsent {
    /**
     * Null: nothing, or nothing of it can ever be read. It changes nothing in the store, makes neither a store nor a key, and asks no server.
     *
     * What the session writes after this is in no note, so whoever signs somebody out ends the session's stream first.
     *
     * @throws java.io.IOException it may be read later. Nobody is signed out meanwhile, so it throws for nothing else.
     */
    suspend fun take(): OwedNote?
}
