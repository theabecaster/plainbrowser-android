package com.plainbrowser.core.messagescore

/** The state of a chat for this account, as the server names it (wire 7). */
enum class ConversationState(val wireName: String) {
    Accepted("accepted"), Request("request"), Deleted("deleted");

    companion object {
        fun named(wireName: String): ConversationState? = entries.firstOrNull { it.wireName == wireName }
    }
}

/**
 * One row of this device's queue (wire 6), from a page or from the stream. Reading it checks the JSON alone. What is sealed or signed in it stays
 * bytes until someone asks, so that a row that cannot be used still has its place [q] and can be passed.
 */
sealed class QueueRow(val q: ULong, val kind: String) {
    final override fun toString(): String = javaClass.simpleName

    /** [notify] may be `normal` where the header says `ping`. */
    class Envelope internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "envelope") {
        val at = o.int("at")
        val fields = QueueRowFields(
            q, o.int("seq"), o.id("conversation_id"), o.id("sender_account"), o.id("sender_device"), o.id("client_id"),
            EnvelopeClass.named(o.string("class")) ?: throw MemberException("class"), Notify.named(o.string("notify")) ?: throw MemberException("notify"),
            o.nullable("retract_seq", o::int),
        )
        private val packed = Packed(o)

        /** Which of this device's prekeys opens it. */
        fun prekey(): ID16 = packed.prekey()
        fun sealed(): SealedEnvelope = packed.sealed()
    }

    class Commit internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "commit") {
        val seq = o.int("seq")
        val at = o.int("at")
        val conversationID = o.id("conversation_id")
        private val c = o.data("commit")
        private val sig = o.data("sig")

        fun signed() = SignedCommit(c, sig)
    }

    /** An account has a new list of its devices. */
    class DeviceList internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "device_list") {
        val at = o.int("at")
        val accountID = o.id("account_id")
        private val dl: ByteArray
        private val sig: ByteArray

        init {
            val list = o.obj("list")
            dl = list.data("dl")
            sig = list.data("sig")
        }

        fun signed() = SignedDeviceList(dl, sig)
    }

    class AccountDeleted internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "account_deleted") {
        val at = o.int("at")
        val accountID = o.id("account_id")
    }

    /** Another device of the account, or the server, changed it. [generation] is there for a request alone. */
    class State internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "conversation_state") {
        val at = o.int("at")
        val conversationID = o.id("conversation_id")
        val state = ConversationState.named(o.string("state")) ?: throw MemberException("state")
        val generation = o.nullable("generation", o::int)
        val mutedUntil = o.nullable("muted_until", o::int)
    }

    class RequestAccepted internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "request_accepted") {
        val at = o.int("at")
        val conversationID = o.id("conversation_id")
        val accountID = o.id("account_id")
        val proof = AcceptProof.read(o)
    }

    class Block internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "block") {
        val at = o.int("at")
        val accountID = o.id("account_id")
        val blocked = o.bool("blocked")
    }

    /** Taken back after it was queued: there is nothing to do but to pass it. */
    class Void internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), "void") {
        val at = o.int("at")
    }

    /** Of a newer server. It is acknowledged and passed. */
    class Unknown internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"), o.string("kind"))

    /**
     * Of a kind that is known here, with a member that nobody can read, as a value of a newer server is. It came whole, so it reads no better the next time. [message]: of an envelope what
     * names its message, when that reads.
     */
    class Unreadable internal constructor(o: JSONObjectReader, val message: QueueRowFields?) : QueueRow(o.int("q"), o.string("kind")) {
        val at = if (message == null) 0u else o.int("at")
    }

    companion object {
        /** A row as it came. One that has no place is refused, and its page or its stream with it: a later row would move the place past it. */
        fun received(value: JSONValue): QueueRow = try { read(value) } catch (_: MessagesRefusal) {
            val o = JSONObjectReader(value)
            val message = if (o.string("kind") != "envelope") null else try {
                val _ = o.int("at")
                QueueRowFields(
                    o.int("q"), o.int("seq"), o.id("conversation_id"), o.id("sender_account"), o.id("sender_device"), o.id("client_id"),
                    EnvelopeClass.named(o.string("class")) ?: throw MemberException("class"), Notify.None, null,
                )
            } catch (_: MessagesRefusal) { null }
            Unreadable(o, message)
        }

        /** Refuses a known kind without its members, and any kind without its place. */
        fun read(value: JSONValue): QueueRow {
            val o = JSONObjectReader(value)
            return when (o.string("kind")) {
                "envelope" -> Envelope(o)
                "commit" -> Commit(o)
                "device_list" -> DeviceList(o)
                "account_deleted" -> AccountDeleted(o)
                "conversation_state" -> State(o)
                "request_accepted" -> RequestAccepted(o)
                "block" -> Block(o)
                "void" -> Void(o)
                else -> Unknown(o)
            }
        }
    }
}

/** What the queue holds after a place, the oldest first. [head] is its last number, and all up to [expiredThrough] is gone for good. */
class QueuePage private constructor(o: JSONObjectReader) {
    val rows: List<QueueRow> = java.util.List.copyOf(o.array("rows").map(QueueRow::received))
    val head = o.int("head")
    val expiredThrough = o.int("expired_through")
    val retiredPrekeys = RetiredPrekey.list(o)
    override fun toString() = "QueuePage"

    companion object {
        fun read(o: JSONObjectReader) = QueuePage(o)
    }
}

/** A prekey that is not made any more, and the place in the queue below which rows may still use it. */
class RetiredPrekey internal constructor(o: JSONObjectReader) {
    private val id = o.data("prekey_id")
    val watermark = o.int("watermark")

    fun prekey(): ID16 = ID16.of(id) ?: throw CanonicalException(CanonicalError.BadLength)
    override fun toString() = "RetiredPrekey"

    internal companion object {
        fun list(o: JSONObjectReader): List<RetiredPrekey> = java.util.List.copyOf(o.array("retired_prekeys").map { RetiredPrekey(JSONObjectReader(it)) })
    }
}

/** The three members that every sealed envelope of the wire has. Their lengths are asked for when they are used. */
internal class Packed(o: JSONObjectReader) {
    private val id = o.data("prekey_id")
    private val enc = o.data("enc")
    private val ct = o.data("ct")

    fun prekey(): ID16 = ID16.of(id) ?: throw CanonicalException(CanonicalError.BadLength)
    fun sealed() = SealedEnvelope(Bytes32.of(enc) ?: throw CanonicalException(CanonicalError.BadLength), ct)
    override fun toString() = "Packed"
}
