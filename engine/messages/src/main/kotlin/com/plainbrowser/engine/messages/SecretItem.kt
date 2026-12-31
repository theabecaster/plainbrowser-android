package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.Hex
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.storage.SecretClass

/**
 * The secrets that Messages keeps on this phone, 32 bytes each (docs/plan/05, 2.3). [name] is the name of the file. It may hold an account's id, so it is in no log, and
 * [toString] does not have it.
 */
sealed class SecretItem(val name: String, val kind: SecretClass) {
    data object DeviceKey : SecretItem("device-key", SecretClass.Device)
    data object Session : SecretItem("session", SecretClass.Device)
    data object PushSecret : SecretItem("push-secret", SecretClass.Device)
    data object CountdownTagKey : SecretItem("countdown-tag-key", SecretClass.Device)

    /** The token of a session that the server has ended, until it has said why. */
    data object EndedSession : SecretItem("ended-session", SecretClass.Device)
    class Prekey(val id: ID16) : SecretItem("prekey.${id.hex}", SecretClass.Device)

    /** The token of a session whose end the server has yet to be told of. */
    class SignOutToken(val id: ID16) : SecretItem("sign-out-token.${id.hex}", SecretClass.Device)

    /**
     * The token of an ended session that proves a Start Fresh to have been the person's ([isProof]), or one that is still to be asked about. [keptAtMs]: when the
     * server ended it, or when this phone kept it.
     */
    class ResetProof(val isProof: Boolean, val account: ID16, val keptAtMs: ULong, val id: ID16) :
        SecretItem("${if (isProof) "reset-proof" else "reset-ask"}.${account.hex}.${keptAtMs.toString(16).padStart(16, '0')}.${id.hex}", SecretClass.Device)

    /** What opens a note of what a Sign Out could not send ([OwedNotes]), and nothing else. [id] is the note's, and names no account. Without it nobody reads the note again. */
    class NoteKey(val id: ID16) : SecretItem("note-key.${id.hex}", SecretClass.Device)

    /** Copies in Block Store that must go, and may be there still: that of [key], or every one of [account]. It holds no secret; that it is there says it all. */
    class OwedRemoval(val account: ID16, val key: Bytes32?) : SecretItem("owed-removal.${account.hex}${key?.let { ".${it.hex}" }.orEmpty()}", SecretClass.Device)

    /** The same for the copy of a key that came by a scan, after Sign Out. One that stands there as made on a phone is not meant. */
    class OwedJoinedRemoval(val account: ID16, val key: Bytes32) : SecretItem("owed-joined-removal.${account.hex}.${key.hex}", SecretClass.Device)

    /**
     * An account's key. Its public key is in the name, so no key is ever written over another one, and so is where it came from: the two cannot disagree, and
     * one write says it all. [replaces]: the key that a Start Fresh put it in the place of. Null: none, or it is not known which.
     */
    class Account(val origin: Origin, val account: ID16, val key: Bytes32, val replaces: Bytes32? = null) :
        SecretItem("${origin.word}.${account.hex}.${key.hex}${replaces?.let { ".${it.hex}" }.orEmpty()}", SecretClass.Account) {
        init { require(replaces == null || origin != Origin.Joined) }
    }

    /** [number] is in the entries of Block Store. */
    enum class Origin(internal val word: String, internal val number: Int) {
        /** On a phone or in a Start Fresh of this account. It outlives Sign Out. */
        Made("account-key", 1),

        /** By a scan. It leaves with Sign Out. */
        Joined("local-account-key", 2),

        /** By a Start Fresh that the server has not said yes to. */
        Pending("pending-account-key", 3),
    }

    override fun equals(other: Any?) = other is SecretItem && other.name == name
    override fun hashCode() = name.hashCode()
    override fun toString(): String = javaClass.simpleName

    companion object {
        /** Null for a name that this Plain does not know. */
        fun named(name: String): SecretItem? {
            val parts = name.split('.')
            fun id(at: Int) = parts.getOrNull(at)?.let(Hex::decode)?.let(ID16::of)
            fun key(at: Int) = parts.getOrNull(at)?.let(Hex::decode)?.let(Bytes32::of)
            val item = when (parts[0]) {
                "device-key" -> DeviceKey
                "session" -> Session
                "push-secret" -> PushSecret
                "countdown-tag-key" -> CountdownTagKey
                "ended-session" -> EndedSession
                "prekey" -> id(1)?.let(::Prekey)
                "sign-out-token" -> id(1)?.let(::SignOutToken)
                "reset-proof", "reset-ask" -> {
                    val (account, at, id) = Triple(id(1), parts.getOrNull(2)?.toULongOrNull(16), id(3))
                    if (account == null || at == null || id == null) null else ResetProof(parts[0] == "reset-proof", account, at, id)
                }
                "note-key" -> id(1)?.let(::NoteKey)
                "owed-removal" -> id(1)?.let { OwedRemoval(it, key(2)) }
                "owed-joined-removal" -> id(1)?.let { account -> key(2)?.let { OwedJoinedRemoval(account, it) } }
                else -> Origin.entries.firstOrNull { it.word == parts[0] }?.let { origin ->
                    val (account, key) = id(1) to key(2)
                    val replaces = key(3)
                    if (account == null || key == null || replaces != null && origin == Origin.Joined) null else Account(origin, account, key, replaces)
                }
            }
            // Whatever else stood in it: only what we write is ours.
            return item?.takeIf { it.name == name }
        }
    }
}
