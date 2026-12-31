package com.plainbrowser.core.messagescore

import java.io.File
import java.io.IOException

/**
 * Whether the server's bare word that a friend accepted no longer counts (protocol 10A). From [requiredFromMs] on, by **this phone's own clock**,
 * an accept needs a proof. It goes one way: the first yes makes [file], and a phone that has it stays past the date, whatever its clock says
 * later. The file belongs to the phone and not to an account: it is beside the store, not in it, and nothing deletes it at Sign Out.
 *
 * One of these for the whole app. It reads and writes the disk, so not on the main thread.
 */
class AcceptMark(private val file: File, private val requiredFromMs: Long = REQUIRED_FROM_MS, private val clock: () -> Long = System::currentTimeMillis) {
    private var looked = false
    private var isSet = false
    private var kept = false

    @Synchronized fun needsProof(): Boolean {
        if (!looked) {
            looked = true
            isSet = file.exists()
            kept = isSet
        }
        if (!isSet) {
            if (clock() < requiredFromMs) return false
            isSet = true
        }
        // Until it is there: a write that failed goes again at the next question.
        if (!kept) kept = write()
        return true
    }

    private fun write(): Boolean = try {
        file.createNewFile()
        true
    } catch (_: IOException) {
        false
    }

    companion object {
        /** 2027-03-15, 00:00 UTC. */
        const val REQUIRED_FROM_MS = 1_805_068_800_000L
        const val FILE_NAME = "accept-proof-required"
    }
}

/** What the server's news that a friend accepted is worth. */
enum class AcceptVerdict {
    /** A device of the friend signed the accept of this very request. */
    Proven,

    /** No statement came. */
    Bare,

    /** A statement came and does not hold. Never an accept, on any date. */
    Refused,

    /**
     * The statement answers the request, but no list this phone has names its device. The caller fetches the friend's lists, the present one and
     * then the earlier ones, and asks once more. No accept until then, and none if it says so again.
     */
    UnknownDevice,

    /**
     * The statement answers the request, but the friend's own key waits for a person, so nobody can say who signed. No accept until the change is
     * settled; then the caller asks once more, and the same statement may be right.
     */
    KeyInQuestion;

    /** Asks the [mark] whatever this is, so that every news of an accept after the date sets it. */
    fun isAccept(mark: AcceptMark): Boolean {
        val needsProof = mark.needsProof()
        return this == Proven || this == Bare && !needsProof
    }
}

/** What a message in the store is. The numbers are stored, so they never change. */
enum class StoredMessageKind(val raw: Int) {
    Text(0), Media(1), Card(2), System(3), Undecryptable(4), Unsupported(5), File(6);

    /** Whether it shows that its author wrote here. Not a line of the app, nor a placeholder, whose author only the server names. */
    val isAuthorsWord: Boolean get() = this != System && this != Undecryptable
}

/** What this phone's store knows of a chat, for the question whether it waits for the friend's accept. Computed when asked, never stored. */
data class StoredChat(
    val isGroup: Boolean,
    /** The server's word that a request of this account is pending. */
    val serverSaysWaiting: Boolean,
    /** A statement that held was seen once. */
    val proven: Boolean,
    /** There is a message by the friend that has a place and [StoredMessageKind.isAuthorsWord]. */
    val friendWrote: Boolean,
    /** The first commit of the chat is the friend's. A later one says nothing. */
    val friendMadeIt: Boolean,
) {
    /** A chat of two in which nothing shows that the friend accepted. */
    val isUnproven: Boolean get() = !isGroup && !proven && !friendWrote && !friendMadeIt
    fun waits(needsProof: Boolean): Boolean = serverSaysWaiting || needsProof && isUnproven

    override fun toString() = "StoredChat"
}

object AcceptRules {
    /**
     * What [proof] is worth for the chat [conversation], in which the server says that [peer] accepted. [create] is the first commit of that chat
     * as this phone accepted it, null when it has none. [pin] is what this phone knows of [peer]: only a list that it accepted says whose key a
     * device has, also a device that was removed since, and nothing counts from a pin whose own key is the question.
     */
    fun judge(proof: AcceptProof?, conversation: ID16, create: SignedCommit?, own: ID16, peer: ID16, nowMs: ULong, pin: ContactTrust?): AcceptVerdict {
        if (own == peer || conversation != Identifiers.dmConversationID(own, peer)) return AcceptVerdict.Refused
        val friend = pin?.takeIf { it.accountID == peer }
        // An account that is gone accepts nothing, whatever a list says of it.
        if (friend?.deleted == true) return AcceptVerdict.Refused
        if (proof == null) return AcceptVerdict.Bare
        if (proof !is SignedAccept || create == null || !proof.answers(create, own, peer, nowMs)) return AcceptVerdict.Refused
        if (friend == null) return AcceptVerdict.UnknownDevice
        if (isInQuestion(friend)) return AcceptVerdict.KeyInQuestion
        val key = friend.bootstrapDeviceKey(proof.statement.acceptorDevice) ?: return AcceptVerdict.UnknownDevice
        return if (proof.isSignedBy(key)) AcceptVerdict.Proven else AcceptVerdict.Refused
    }

    /** The friend's own key waits for a person: it is held for review, or it was held for a change that the store has lost. */
    private fun isInQuestion(friend: ContactTrust) = friend.isHeldForReview || friend.state == KeyState.Changed && friend.candidate == null

    /**
     * This device's statement that its person accepted the request [create], made anew for every try. Null where nobody asked this account: a
     * group, a chat it made itself, one it is not in, and one whose first commit nobody may make.
     */
    fun accept(create: SignedCommit, own: ID16, device: ID16, key: DeviceKey, nowMs: ULong): SignedAccept? {
        val c = create.commit
        if (c.kind != ConversationKind.Dm || !CommitRules.isValid(c, null) || c.actorAccount == own || c.role(own) == null) return null
        return SignedAccept.signing(AcceptStatement(c.conversationID, create.commitHash, c.actorAccount, own, device, nowMs), key)
    }

    /**
     * The one gate, asked just before each post of the outbox, whatever happened to the item before. What may not go stays and waits. Held are
     * one's own name and photo for a chat that waits, unless they go [withMessage], since a request shows who wrote; and, past the date, a photo
     * or a file for a chat without proof, whose keys are in the message. [body] is null when it cannot be read.
     *
     * [chat] is asked only where it matters. Null, when the store cannot be read, holds the item back.
     */
    inline fun mayPost(body: Body?, withMessage: Boolean, mark: AcceptMark, chat: () -> StoredChat?): Boolean = when (body) {
        is Body.Profile -> withMessage || chat()?.let { it.isGroup || !it.waits(mark.needsProof()) } == true
        is Body.Media, is Body.File -> !mark.needsProof() || chat()?.isUnproven == false
        else -> true
    }
}
